package com.scrollguard

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Region
import android.graphics.Typeface
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import androidx.core.content.ContextCompat
import com.google.firebase.firestore.ListenerRegistration
import com.scrollguard.apps.InstalledAppRepository
import com.scrollguard.data.ScrollGuardDatabase
import com.scrollguard.engine.BlockReason
import com.scrollguard.engine.PolicyDecision
import com.scrollguard.engine.android.EnforcementCoordinator
import com.scrollguard.parental.SyncEngine
import com.scrollguard.rules.AppRulesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class BlockerAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "BlockerAccessibilityService"

        /** Block modes passed to BlockActivity via EXTRA_BLOCK_MODE. */
        const val BLOCK_MODE_FOCUS_TIMER = "FOCUS_TIMER"
        const val BLOCK_MODE_PARENTAL_LIMIT = "PARENTAL_LIMIT"
        /** Per-app rule (cycle cooldown, schedule, immediate block, personal daily). */
        const val BLOCK_MODE_APP_RULE = "APP_RULE"

        /** Accounting/enforcement tick. */
        private const val TICK_INTERVAL_MS = 1_000L
        private const val HEALTH_REFRESH_TICKS = 5

        /**
         * True only between a real `onServiceConnected()` and the matching `onUnbind()`/
         * `onDestroy()` in *this* process — the runtime half of [AccessibilityUtils]'s check.
         * Deliberately in-memory only, so it can never report a stale "true" after a process kill.
         */
        @Volatile
        var isRuntimeConnected: Boolean = false
            private set

        fun blockModeFor(reason: BlockReason): String = when (reason) {
            BlockReason.FOCUS_TIMER -> BLOCK_MODE_FOCUS_TIMER
            BlockReason.PARENT_DAILY_LIMIT -> BLOCK_MODE_PARENTAL_LIMIT
            else -> BLOCK_MODE_APP_RULE
        }
    }

    private var lastLaunch = 0L
    private var lastLaunchedPackage: String? = null

    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.Main.immediate + serviceJob)
    private var tickCollectJob: Job? = null
    private var pairingObserverJob: Job? = null

    /**
     * Live Firestore listeners for parental config. ROOT-CAUSE FIX (parental enforcement only
     * working while the Parental Control screen was open): these used to be attached once, in
     * onServiceConnected, and only if the device was *already* a paired child at that moment. The
     * normal setup order (enable accessibility first, pair afterwards) therefore never attached
     * them, so parent changes only reached the child when ParentalControlActivity's one-shot
     * syncOnAppOpen() ran — i.e. when that screen was opened — or after the ≥15-min SyncWorker.
     * They are now driven by the Room pairing state (see [observePairingState]) and attach/detach
     * whenever this device becomes / stops being a paired child, with no Activity involved.
     */
    private var liveConfigListeners: List<ListenerRegistration> = emptyList()
    private var liveListenerFamilyId: String? = null

    private val tickHandler = Handler(Looper.getMainLooper())
    private var tickCount = 0
    private val tickRunnable = object : Runnable {
        override fun run() {
            onTick()
            tickHandler.postDelayed(this, TICK_INTERVAL_MS)
        }
    }

    private lateinit var powerManager: PowerManager
    private lateinit var keyguardManager: KeyguardManager

    /** Screen on/off and user-present broadcasts: re-evaluate immediately instead of waiting a tick. */
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) TimerState.currentForegroundPackage = null
            checkAndBlockCurrentApp()
        }
    }

    /** New/removed apps must reach the parent's selector without waiting for SyncWorker. */
    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = pushCatalogIfPairedChild()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        isRuntimeConnected = true
        TimerState.accessibilityHealthy = true
        powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        keyguardManager = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager

        AppRulesRepository.init(applicationContext)

        // The device's home/launcher must never be blockable (spec Issue I).
        try {
            val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val resolveInfo = packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
            ParentalControlState.registerLauncherPackage(resolveInfo?.activityInfo?.packageName)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to resolve launcher package", e)
        }

        ContextCompat.registerReceiver(this, screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_USER_PRESENT)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        ContextCompat.registerReceiver(this, packageReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REMOVED); addDataScheme("package")
        }, ContextCompat.RECEIVER_NOT_EXPORTED)

        serviceScope.launch(Dispatchers.IO) {
            try {
                val dao = ScrollGuardDatabase.getDatabase(applicationContext).parentalDao()
                ParentalControlState.hydrateFromRoom(applicationContext, dao)
                Log.i(TAG, "Parental state hydrated from Room on service connect")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to hydrate parental state from Room", e)
            }
        }
        observePairingState()

        tickCollectJob = serviceScope.launch {
            TimerState.tickSignal.collect { checkAndBlockCurrentApp() }
        }
        tickHandler.postDelayed(tickRunnable, TICK_INTERVAL_MS)
    }

    /**
     * Follows the Room pairing row for the lifetime of the service. Every transition into
     * "paired child of family X" (fresh pairing, re-pair, cold start) re-hydrates enforcement
     * state, attaches the live listeners, and pulls once; every transition out detaches them.
     */
    private fun observePairingState() {
        pairingObserverJob?.cancel()
        val dao = ScrollGuardDatabase.getDatabase(applicationContext).parentalDao()
        pairingObserverJob = serviceScope.launch {
            dao.observeConfig()
                .map { c -> if (c != null && c.isPaired && c.role == "child") c.familyId else null }
                .distinctUntilChanged()
                .collect { familyId ->
                    liveConfigListeners.forEach { it.remove() }
                    liveConfigListeners = emptyList()
                    liveListenerFamilyId = familyId
                    if (familyId == null) return@collect
                    withContext(Dispatchers.IO) {
                        try { ParentalControlState.hydrateFromRoom(applicationContext, dao) }
                        catch (e: Exception) { Log.e(TAG, "Re-hydrate on pairing change failed", e) }
                    }
                    val engine = SyncEngine(applicationContext)
                    liveConfigListeners = engine.attachLiveConfigListener(familyId, serviceScope)
                    Log.i(TAG, "Live parental config listener attached")
                    pushCatalogIfPairedChild()
                }
        }
    }

    private fun pushCatalogIfPairedChild() {
        if (liveListenerFamilyId == null) return
        serviceScope.launch(Dispatchers.IO) {
            SyncEngine(applicationContext).pushCatalogIfChanged()
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        isRuntimeConnected = false
        TimerState.accessibilityHealthy = false
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        isRuntimeConnected = false
        TimerState.accessibilityHealthy = false
        tickHandler.removeCallbacks(tickRunnable)
        // Credits the open interval and flushes on CoreScope (never cancelled) — previously the
        // flush was launched on serviceScope and cancelled on the next line, losing up to 15 s.
        EnforcementCoordinator.shutdown()
        runCatching { unregisterReceiver(screenReceiver) }
        runCatching { unregisterReceiver(packageReceiver) }
        removeAllPaneOverlays()
        releaseAudioFocus()
        liveConfigListeners.forEach { it.remove() }
        serviceJob.cancel()
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        checkAndBlockCurrentApp()
    }

    private fun onTick() {
        checkAndBlockCurrentApp()
        EnforcementCoordinator.tick()
        if (++tickCount % HEALTH_REFRESH_TICKS == 0) AppRulesRepository.refreshHealth(applicationContext)
    }

    private fun isScreenUsable(): Pair<Boolean, Boolean> {
        val interactive = ::powerManager.isInitialized && powerManager.isInteractive
        val locked = ::keyguardManager.isInitialized && keyguardManager.isKeyguardLocked
        return interactive to locked
    }

    // ── Blocking logic ──────────────────────────────────────────────────

    private fun checkAndBlockCurrentApp() {
        val activeRoot = rootInActiveWindow
        val activePkg = activeRoot?.packageName?.toString()
        val (interactive, keyguardLocked) = isScreenUsable()
        val usable = interactive && !keyguardLocked

        // Shared foreground signal for the Focus Timer's usage-metered ALLOWED phase: screen-off
        // and lockscreen time must not deplete it.
        TimerState.currentForegroundPackage = if (usable) activePkg else null

        // Accounting first (closes the span for whatever was in front until now), then let the
        // Focus Timer self-heal its phase from real elapsed time before deciding.
        EnforcementCoordinator.onObservation(activePkg, interactive, keyguardLocked)
        TimerState.tick(applicationContext)

        if (!usable) { updatePaneOverlays(emptyList()); return }

        // Visible app windows, excluding ScrollGuard's own. Device finding (HyperOS 3, split
        // screen): the old full-screen overlay was focusable, became the active window, made
        // activePkg == com.scrollguard, and the next pass removed it, so the blocked pane flashed
        // black and then stayed usable.
        // Only windows not fully hidden behind a higher app window count (device finding: with
        // BlockActivity full screen, HyperOS still enumerated YouTube's window behind it, which
        // was mistaken for a second pane). Our overlays are not TYPE_APPLICATION, so they never
        // hide the pane they cover.
        val covered = Region()
        val appWindows = mutableListOf<PaneWindow>()
        for (w in windows.sortedByDescending { it.layer }) {
            if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            val b = Rect().also { w.getBoundsInScreen(it) }
            if (b.isEmpty) continue
            val visible = Region(b).apply { op(covered, Region.Op.DIFFERENCE) }
            covered.op(b, Region.Op.UNION)
            if (visible.isEmpty) continue
            val pkg = w.root?.packageName?.toString() ?: continue
            if (pkg == packageName) continue
            appWindows += PaneWindow(pkg, b, w.isInPictureInPictureMode)
        }

        if (isMultiWindow(appWindows)) {
            // Split screen or PiP: a full-screen, non-resizeable BlockActivity cannot reliably cover
            // one pane, so cover exactly the blocked pane(s) and leave the other pane usable.
            val blockedPanes = appWindows.mapNotNull { pw ->
                (EnforcementCoordinator.decide(pw.pkg) as? PolicyDecision.Blocked)?.let { pw to it }
            }
            updatePaneOverlays(blockedPanes)
        } else {
            updatePaneOverlays(emptyList())
            val activeDecision = activePkg?.let { EnforcementCoordinator.decide(it) }
            if (activeDecision is PolicyDecision.Blocked) triggerBlock(activeDecision)
        }
    }

    private data class PaneWindow(val pkg: String, val bounds: Rect, val pip: Boolean)

    /**
     * True only for genuinely concurrent app windows: real PiP, or two panes of a real split
     * screen (non-overlapping bounds). Not a background app's window that some OEM window managers
     * keep enumerable while it is fully covered (those overlap the foreground window).
     */
    private fun isMultiWindow(ws: List<PaneWindow>): Boolean {
        if (ws.any { it.pip }) return true
        for (i in ws.indices) for (j in i + 1 until ws.size) {
            if (!Rect.intersects(ws[i].bounds, ws[j].bounds)) return true
        }
        return false
    }

    // ── Split-screen / PiP pane overlays ────────────────────────────────

    private class PaneOverlay(val key: String, val view: View, val message: TextView, val countdown: TextView)

    private val paneOverlays = mutableListOf<PaneOverlay>()
    private var audioFocusRequest: AudioFocusRequest? = null

    /**
     * Covers exactly each blocked pane with an opaque, touch-consuming TYPE_ACCESSIBILITY_OVERLAY
     * (reserved for bound accessibility services; draws over PiP without SYSTEM_ALERT_WINDOW).
     * NOT_FOCUSABLE so it never becomes the active window. While any pane is covered, transient
     * audio focus is held so the hidden app's playback pauses.
     */
    private fun updatePaneOverlays(blocked: List<Pair<PaneWindow, PolicyDecision.Blocked>>) {
        val keys = blocked.map { (pw, _) -> "${pw.pkg}@${pw.bounds.flattenToString()}" }
        if (keys != paneOverlays.map { it.key }) {
            removeAllPaneOverlays()
            blocked.forEachIndexed { i, (pw, _) -> addPaneOverlay(keys[i], pw) }
        }
        if (paneOverlays.isNotEmpty()) {
            val nowWall = EnforcementCoordinator.trusted.nowWallMs()
            blocked.forEachIndexed { i, (_, d) ->
                val o = paneOverlays.getOrNull(i) ?: return@forEachIndexed
                o.message.setText(BlockActivity.messageFor(d.reason))
                val until = d.unblockAtWallMs
                o.countdown.text = if (until != null && until > nowWall)
                    getString(R.string.core_unblock_in_format, TimerState.fmtTime((until - nowWall + 999) / 1000))
                else ""
            }
            holdAudioFocus()
        } else {
            releaseAudioFocus()
        }
    }

    private fun addPaneOverlay(key: String, pw: PaneWindow) {
        try {
            val wm = getSystemService(WINDOW_SERVICE) as WindowManager
            fun tv(sizeSp: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
                setTextColor(color)
                gravity = Gravity.CENTER
                if (bold) typeface = Typeface.DEFAULT_BOLD
                setPadding(0, 8, 0, 8)
            }
            val label = runCatching {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(pw.pkg, 0)).toString()
            }.getOrDefault(pw.pkg)
            val title = tv(20f, Color.WHITE, bold = true).apply { text = getString(R.string.core_pane_blocked_title, label) }
            val message = tv(15f, Color.rgb(200, 200, 200))
            val countdown = tv(15f, Color.rgb(242, 140, 40), bold = true)
            val home = Button(this).apply {
                setText(R.string.core_pane_go_home)
                // A plain launcher intent, not performGlobalAction: the service performs no
                // accessibility actions (docs/compliance/ACCESSIBILITY_SERVICE_COMPLIANCE.md).
                setOnClickListener {
                    runCatching {
                        startActivity(
                            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }
            }
            val root = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(48, 48, 48, 48)
                setBackgroundColor(Color.rgb(17, 17, 17))
                isClickable = true // consume touches meant for the covered pane
                addView(title); addView(message); addView(countdown); addView(home)
            }
            val params = WindowManager.LayoutParams(
                pw.bounds.width(), pw.bounds.height(),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.OPAQUE
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = pw.bounds.left
                y = pw.bounds.top
            }
            wm.addView(root, params)
            paneOverlays += PaneOverlay(key, root, message, countdown)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to show pane block overlay", e)
        }
    }

    private fun removeAllPaneOverlays() {
        if (paneOverlays.isEmpty()) return
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        paneOverlays.forEach { o ->
            try { wm.removeView(o.view) } catch (e: Exception) { Log.e(TAG, "Failed to remove pane overlay", e) }
        }
        paneOverlays.clear()
    }

    private fun holdAudioFocus() {
        if (audioFocusRequest != null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val am = getSystemService(AUDIO_SERVICE) as AudioManager
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .setOnAudioFocusChangeListener { }
            .build()
        if (am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) audioFocusRequest = req
    }

    private fun releaseAudioFocus() {
        val req = audioFocusRequest ?: return
        audioFocusRequest = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            (getSystemService(AUDIO_SERVICE) as AudioManager).abandonAudioFocusRequest(req)
        }
    }

    // ── Block trigger ───────────────────────────────────────────────────

    private fun triggerBlock(decision: PolicyDecision.Blocked) {
        val packageName = decision.packageName
        val now = SystemClock.elapsedRealtime()
        // Flood guard against rapid duplicate events for the same package — not the GENTLE
        // dismiss loop guard (that's TimerState's grace window).
        if (packageName == lastLaunchedPackage && now - lastLaunch < 500) return
        lastLaunch = now
        lastLaunchedPackage = packageName

        val intent = Intent(this, BlockActivity::class.java).apply {
            putExtra(BlockActivity.EXTRA_BLOCKED_PACKAGE, packageName)
            putExtra(BlockActivity.EXTRA_BLOCK_MODE, blockModeFor(decision.reason))
            putExtra(BlockActivity.EXTRA_BLOCK_REASON, decision.reason.name)
            putExtra(BlockActivity.EXTRA_UNBLOCK_AT_WALL_MS, decision.unblockAtWallMs ?: -1L)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION or
                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
        }
        startActivity(intent)
    }

    override fun onInterrupt() {}
}
