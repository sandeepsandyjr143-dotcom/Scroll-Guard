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
        hidePipBlockOverlay()
        runCatching { unregisterReceiver(screenReceiver) }
        runCatching { unregisterReceiver(packageReceiver) }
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

        if (!usable) { hidePipBlockOverlay(); return }

        // Whether a blocked package was found only via the all-windows scan (PiP, or the
        // non-active pane of split-screen). Platform PiP windows stay on top of BlockActivity, so
        // an accessibility overlay is required as a visual + touch backstop in that case.
        var requiresOverlayBackstop = false
        val activeWindowBounds = activeRoot?.let { root -> Rect().also { root.getBoundsInScreen(it) } }

        val activeDecision = activePkg?.let { EnforcementCoordinator.decide(it) }
        if (activeDecision is PolicyDecision.Blocked) {
            triggerBlock(activeDecision)
        } else {
            for (window in windows) {
                val windowPkg = window.root?.packageName?.toString() ?: continue
                if (windowPkg == activePkg || !isGenuineMultiWindowMatch(window, activeWindowBounds)) continue
                val d = EnforcementCoordinator.decide(windowPkg)
                if (d is PolicyDecision.Blocked) {
                    triggerBlock(d)
                    requiresOverlayBackstop = true
                    break
                }
            }
        }

        if (requiresOverlayBackstop) showPipBlockOverlay() else hidePipBlockOverlay()
    }

    /**
     * True only if [window] is a genuinely, concurrently-visible second window — real PiP, or the
     * non-focused pane of a real split-screen layout — as opposed to a background app's window
     * that getWindows() still reports though nothing of it is on screen (some OEM window managers
     * keep a stopped activity's window enumerable for a while, which used to trigger the opaque
     * overlay on ordinary single-window blocks).
     */
    private fun isGenuineMultiWindowMatch(window: AccessibilityWindowInfo, activeBounds: Rect?): Boolean {
        if (window.isInPictureInPictureMode) return true
        if (activeBounds == null) return true
        val windowBounds = Rect()
        window.getBoundsInScreen(windowBounds)
        if (windowBounds.isEmpty) return false
        return !Rect.intersects(windowBounds, activeBounds)
    }

    // ── PiP/split-screen overlay backstop ───────────────────────────────

    private var pipOverlayView: View? = null

    /**
     * Full-screen, opaque TYPE_ACCESSIBILITY_OVERLAY (reserved for bound accessibility services;
     * draws over PiP windows without SYSTEM_ALERT_WINDOW) shown only while a blocked app is
     * visible in PiP / a split-screen pane.
     */
    private fun showPipBlockOverlay() {
        if (pipOverlayView != null) return
        try {
            val wm = getSystemService(WINDOW_SERVICE) as WindowManager
            val overlay = View(this).apply { setBackgroundColor(Color.BLACK) }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                0,
                PixelFormat.OPAQUE
            )
            wm.addView(overlay, params)
            pipOverlayView = overlay
        } catch (e: Exception) {
            Log.e(TAG, "Failed to show PiP/multi-window block overlay", e)
        }
    }

    private fun hidePipBlockOverlay() {
        val view = pipOverlayView ?: return
        pipOverlayView = null
        try {
            (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(view)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to remove PiP/multi-window block overlay", e)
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
