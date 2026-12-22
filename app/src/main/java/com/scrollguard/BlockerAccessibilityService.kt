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
import com.scrollguard.engine.WindowPlanner
import com.scrollguard.engine.EnforcementTrace.Stage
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
        /**
         * Battery (DEC22 item 8): heartbeat while nothing in front can change state — an app with
         * no personal/parent rule, no session, no cover. Usage of untracked apps is never credited,
         * so nothing is lost; any window change re-arms the 1 s tick in the same pass.
         */
        private const val IDLE_TICK_INTERVAL_MS = 15_000L
        private const val HEALTH_REFRESH_TICKS = 5

        /**
         * True only between a real `onServiceConnected()` and the matching `onUnbind()`/
         * `onDestroy()` in *this* process — the runtime half of [AccessibilityUtils]'s check.
         * Deliberately in-memory only, so it can never report a stale "true" after a process kill.
         */
        @Volatile
        var isRuntimeConnected: Boolean = false
            private set

        /** Blocking-path latency trace (see EnforcementTrace); read by tests and debug dumps. */
        val trace = com.scrollguard.engine.EnforcementTrace()

        /** Re-evaluation schedule after any change of plan, so covers follow windows that are
         *  still moving (Recents/Home animations) instead of waiting for the next 1 s tick. */
        private val SETTLE_BURST_MS = longArrayOf(16L, 50L, 120L, 250L, 500L)
        /** A held handoff cover is dropped after this even if the block screen never reports. */
        private const val HANDOFF_TIMEOUT_MS = 1_000L

        @Volatile private var instance: java.lang.ref.WeakReference<BlockerAccessibilityService>? = null

        /**
         * BlockActivity's first frame for [pkg] was committed: release the handoff cover now.
         * [token] identifies the launch; a late callback from an older BlockActivity instance
         * (different token) never releases a newer handoff. -1 = no token (legacy launch).
         * A frame-commit callback is not proof of on-screen presentation; the handoff timeout
         * bounds the cover either way.
         */
        fun onBlockScreenRendered(pkg: String?, token: Long = -1L) {
            val now = SystemClock.uptimeMillis()
            if (pkg != null) trace.mark(pkg, Stage.FULL_UI_RENDERED, now)
            val svc = instance?.get() ?: return
            svc.tickHandler.post {
                when {
                    pkg == null -> svc.handoffPending.clear()
                    token == -1L || svc.handoffPending[pkg] == token -> svc.handoffPending.remove(pkg)
                    else -> return@post // stale callback from an earlier launch
                }
                svc.checkAndBlockCurrentApp()
            }
        }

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
    /**
     * DEC22 §12: the 1 s fallback tick runs only while the screen is interactive. With the screen
     * off nothing can be seen or used, accounting is closed by the SCREEN_OFF pass, and cooldowns,
     * day resets and the Focus Timer are deadline-based, so the first tick after SCREEN_ON
     * catches up exactly. Restarted by [screenReceiver].
     */
    private val tickRunnable = object : Runnable {
        override fun run() {
            onTick()
            if (!::powerManager.isInitialized || powerManager.isInteractive) {
                slowTicking = !needsFastTick(TimerState.currentForegroundPackage)
                tickHandler.postDelayed(this, if (slowTicking) IDLE_TICK_INTERVAL_MS else TICK_INTERVAL_MS)
            }
        }
    }

    /** The scheduled tick is the slow heartbeat. */
    private var slowTicking = false

    /** Pure decision lives in [com.scrollguard.engine.TickPolicy]; this gathers live state. */
    private fun needsFastTick(foreground: String?): Boolean = com.scrollguard.engine.TickPolicy.needsFastTick(
        foreground = foreground,
        ownPackage = packageName,
        coversShowing = overlays.isNotEmpty() || handoffPending.isNotEmpty(),
        focusSessionRunning = TimerState.isRunning(),
        tracked = { p -> p in EnforcementCoordinator.engine.packagesWithRules() || ParentalControlState.isParentallyRestricted(p) }
    )

    /** An event brought something that needs 1 s accounting in front: re-arm now, not in 15 s. */
    private fun rearmFastTickIfNeeded(foreground: String?) {
        if (!slowTicking || !needsFastTick(foreground)) return
        slowTicking = false
        tickHandler.removeCallbacks(tickRunnable)
        tickHandler.postDelayed(tickRunnable, TICK_INTERVAL_MS)
    }

    private lateinit var powerManager: PowerManager
    private lateinit var keyguardManager: KeyguardManager

    /** Screen on/off and user-present broadcasts: re-evaluate immediately instead of waiting a tick. */
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) TimerState.currentForegroundPackage = null
            // Unlocked: surface any pending attention task reminder again (notification re-post;
            // Android decides heads-up vs full screen). No activity is started from here.
            if (intent.action == Intent.ACTION_USER_PRESENT) {
                com.scrollguard.tasks.TaskAttention.onUserPresent(context)
                com.scrollguard.parental.ChildMonitoringNotice.sync(context)
            }
            checkAndBlockCurrentApp()
            tickHandler.removeCallbacks(tickRunnable)
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                // Credit/flush the closed span now rather than on a tick that will not come.
                EnforcementCoordinator.tick()
            } else {
                tickHandler.post(tickRunnable)
            }
        }
    }

    /** New/removed apps must reach the parent's selector without waiting for SyncWorker. */
    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = pushCatalogIfPairedChild()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        isRuntimeConnected = true
        instance = java.lang.ref.WeakReference(this)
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
                // Reconnected (e.g. user re-enabled it after HyperOS stopped it): clear the
                // warning and tell the parent protection is back, now.
                AccessibilityHealthAlert.cancel(applicationContext)
                com.scrollguard.parental.ChildStatusReporter.request(applicationContext, urgent = true)
                com.scrollguard.parental.ChildMonitoringNotice.sync(applicationContext)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to hydrate parental state from Room", e)
            }
        }
        observePairingState()
        serviceScope.launch(Dispatchers.IO) {
            runCatching { com.scrollguard.motivation.MotivationRepository.library(applicationContext) }
        }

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
                    com.scrollguard.nearby.NearbyChild.stopHosting()
                    if (familyId == null) {
                        // A nearby child that is set up but not yet bound still has to be
                        // reachable so the parent's first policy can arrive.
                        if (com.scrollguard.nearby.NearbyChild.isPaired(applicationContext)) {
                            withContext(Dispatchers.IO) { com.scrollguard.nearby.NearbyChild.startHosting(applicationContext) }
                        }
                        return@collect
                    }
                    if (com.scrollguard.nearby.FamilyLinkStore.mode(applicationContext) !=
                        com.scrollguard.nearby.FamilyLinkMode.REMOTE) {
                        // Nearby / hybrid child: host the encrypted local link. Enforcement already
                        // runs from Room, so it continues with no connection at all.
                        withContext(Dispatchers.IO) { com.scrollguard.nearby.NearbyChild.startHosting(applicationContext) }
                        if (com.scrollguard.nearby.FamilyLinkStore.mode(applicationContext) ==
                            com.scrollguard.nearby.FamilyLinkMode.NEARBY_ONLY) return@collect // never Firebase
                    }
                    withContext(Dispatchers.IO) {
                        try { ParentalControlState.hydrateFromRoom(applicationContext, dao) }
                        catch (e: Exception) { Log.e(TAG, "Re-hydrate on pairing change failed", e) }
                    }
                    // Hybrid without parent-authorized remote fallback: nearby only, no Firestore.
                    if (!com.scrollguard.parental.FirebaseGate.remoteAllowed(applicationContext)) return@collect
                    val engine = SyncEngine(applicationContext)
                    liveConfigListeners = engine.attachLiveConfigListener(familyId, serviceScope) {
                        releaseRemovedFamily(familyId)
                    }
                    Log.i(TAG, "Live parental config listener attached")
                    pushCatalogIfPairedChild()
                }
        }
    }

    /** The parent unpaired / deleted their account: drop local parental state (Room-driven, so
     *  observePairingState detaches the listeners and enforcement lifts on the next pass). */
    private fun releaseRemovedFamily(familyId: String) {
        serviceScope.launch(Dispatchers.IO) {
            try {
                val dao = ScrollGuardDatabase.getDatabase(applicationContext).parentalDao()
                if (dao.getConfig()?.familyId != familyId) return@launch
                dao.clearConfig()
                dao.clearAllRestrictions()
                ParentalControlState.clear()
                com.scrollguard.parental.SyncWorker.cancel(applicationContext)
                com.scrollguard.parental.ParentalAuthManager.signOut()
                deleteSharedPreferences("sg_icons_$familyId")
                com.scrollguard.reporting.UsageHistoryStore.clear(applicationContext)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to release removed family", e)
            }
        }
    }

    private fun pushCatalogIfPairedChild() {
        if (liveListenerFamilyId == null) return
        // Nearby-only: the catalog travels in the nearby exchange instead; never Firestore.
        if (com.scrollguard.nearby.FamilyLinkStore.mode(applicationContext) ==
            com.scrollguard.nearby.FamilyLinkMode.NEARBY_ONLY) return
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
        if (instance?.get() === this) instance = null
        tickHandler.removeCallbacks(burstRunnable)
        TimerState.accessibilityHealthy = false
        tickHandler.removeCallbacks(tickRunnable)
        tickHandler.removeCallbacks(recheckRunnable)
        // Credits the open interval and flushes on CoreScope (never cancelled) — previously the
        // flush was launched on serviceScope and cancelled on the next line, losing up to 15 s.
        EnforcementCoordinator.shutdown()
        runCatching { unregisterReceiver(screenReceiver) }
        runCatching { unregisterReceiver(packageReceiver) }
        removeAllPaneOverlays()
        releaseAudioFocus()
        liveConfigListeners.forEach { it.remove() }
        com.scrollguard.nearby.NearbyChild.stopHosting()
        serviceJob.cancel()
        super.onDestroy()
    }

    private val recheckRunnable = Runnable { checkAndBlockCurrentApp() }
    private var transientNullRetries = 0

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val eventPkg = if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            event.packageName?.toString()
        } else null
        // event.eventTime is SystemClock.uptimeMillis-based: receipt − eventTime is the platform's
        // delivery delay, separate from MinuteMine's own processing measured from receipt on.
        checkAndBlockCurrentApp(eventPkg, event.eventTime)
    }

    /** Packages whose BlockActivity was requested (uptime ms) and has not drawn its first frame. */
    private val handoffPending = HashMap<String, Long>()
    private var burstIndex = 0
    private val burstRunnable = object : Runnable {
        override fun run() {
            checkAndBlockCurrentApp(fromBurst = true)
            if (++burstIndex < SETTLE_BURST_MS.size) {
                tickHandler.postDelayed(this, SETTLE_BURST_MS[burstIndex] - SETTLE_BURST_MS[burstIndex - 1])
            }
        }
    }

    /** (Re)starts the bounded settle burst: at most 5 extra passes over 0.5 s per change. */
    private fun startSettleBurst() {
        tickHandler.removeCallbacks(burstRunnable)
        burstIndex = 0
        tickHandler.postDelayed(burstRunnable, SETTLE_BURST_MS[0])
    }

    private fun activeHandoffs(now: Long): Set<String> {
        handoffPending.entries.removeAll { now - it.value > HANDOFF_TIMEOUT_MS }
        return handoffPending.keys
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

    private fun checkAndBlockCurrentApp(
        eventPkg: String? = null, androidEventMs: Long? = null, fromBurst: Boolean = false
    ) {
        val passStart = SystemClock.uptimeMillis()
        val activeRoot = rootInActiveWindow
        val activePkg = activeRoot?.packageName?.toString() ?: eventPkg
        val (interactive, keyguardLocked) = isScreenUsable()
        val usable = interactive && !keyguardLocked

        // Shared foreground signal for the Focus Timer's usage-metered ALLOWED phase: screen-off
        // and lockscreen time must not deplete it.
        TimerState.currentForegroundPackage = if (usable) activePkg else null

        // Accounting first (closes the span for whatever was in front until now), then let the
        // Focus Timer self-heal its phase from real elapsed time before deciding.
        EnforcementCoordinator.onObservation(activePkg, interactive, keyguardLocked)
        TimerState.tick(applicationContext)
        if (usable) rearmFastTickIfNeeded(activePkg)

        if (!usable) {
            tickHandler.removeCallbacks(recheckRunnable)
            transientNullRetries = 0
            applyCovers(emptyList())
            return
        }

        // One authoritative plan per pass (WindowPlanner): every visible restricted window is
        // covered in this same pass by a focus-less overlay, and the full-screen block screen is
        // requested when a restricted app is the top full-screen window. See WindowPlanner's KDoc
        // for the Recent Apps / floating-window bypasses this closes. All entry points (events,
        // 1 s tick, screen broadcasts) run on the main looper, so passes are serialized and each
        // one rebuilds state from the live window list — no delayed callback can resurrect a
        // removed overlay.
        val snapshots = snapshotWindows(activePkg)
        val hasTransientNullAppWindow = snapshots.any { it.isApplication && it.pkg == null && !it.bounds.isEmpty }
        if (hasTransientNullAppWindow && transientNullRetries < 6) {
            transientNullRetries++
            tickHandler.removeCallbacks(recheckRunnable)
            tickHandler.postDelayed(recheckRunnable, 75L)
        } else {
            tickHandler.removeCallbacks(recheckRunnable)
            transientNullRetries = 0
        }

        if (snapshots.none { it.isApplication && it.pkg != null }) {
            // Window list unavailable (OEM quirk / transient): fall back to the active window.
            applyCovers(emptyList())
            val activeDecision = activePkg?.let { EnforcementCoordinator.decide(it) }
            if (activeDecision is PolicyDecision.Blocked) triggerBlock(activeDecision)
            rearmFastTickIfNeeded(activePkg)
            return
        }
        val detectedAt = SystemClock.uptimeMillis()
        val plan = WindowPlanner.plan(snapshots, screenBox(), packageName,
            { EnforcementCoordinator.decide(it) }, activeHandoffs(detectedAt))
        val evaluatedAt = SystemClock.uptimeMillis()
        // Episode bookkeeping: a restricted package newly needing a surface starts an episode.
        for (c in plan.covers) {
            if (c.handoff) continue
            if (!trace.isOpen(c.pkg)) {
                trace.begin(c.pkg, passStart, androidEventMs)
                trace.mark(c.pkg, Stage.RESTRICTED_DETECTED, detectedAt)
                trace.mark(c.pkg, Stage.POLICY_EVALUATED, evaluatedAt)
            }
        }
        logRawIfChanged(snapshots)
        val changed = logPlanIfChanged(plan)
        applyCovers(plan.covers)
        plan.fullScreen?.let { triggerBlock(it) }
        rearmFastTickIfNeeded(activePkg)
        // Any change of plan (cover added/moved/removed, block requested): keep re-evaluating for
        // 0.5 s so covers track windows that are still animating. Burst passes do not re-arm it
        // unless they themselves observe a further change.
        if (changed || (!fromBurst && plan.covers.isNotEmpty())) startSettleBurst()
    }

    private fun snapshotWindows(activePkg: String?): List<WindowPlanner.Window> {
        val list = try { windows } catch (e: Exception) { emptyList<AccessibilityWindowInfo>() }
        return list.map { w ->
            val r = Rect().also { w.getBoundsInScreen(it) }
            val isApp = w.type == AccessibilityWindowInfo.TYPE_APPLICATION
            val resolvedPkg = if (isApp) {
                runCatching { w.root?.packageName?.toString() }.getOrNull()
                    ?: if ((w.isActive || w.isFocused) && !activePkg.isNullOrEmpty()) activePkg else null
            } else null
            WindowPlanner.Window(
                id = w.id,
                pkg = resolvedPkg,
                bounds = WindowPlanner.Box(r.left, r.top, r.right, r.bottom),
                layer = w.layer,
                isApplication = isApp,
                pip = w.isInPictureInPictureMode
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun screenBox(): WindowPlanner.Box {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.currentWindowMetrics.bounds
            WindowPlanner.Box(b.left, b.top, b.right, b.bottom)
        } else {
            val p = android.graphics.Point().also { wm.defaultDisplay.getRealSize(it) }
            WindowPlanner.Box(0, 0, p.x, p.y)
        }
    }

    private var lastRawSignature = ""

    /** Debuggable builds only: the raw window list (type/pkg/layer/bounds) on change. */
    private fun logRawIfChanged(ws: List<WindowPlanner.Window>) {
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0) return
        val sig = ws.sortedByDescending { it.layer }.joinToString(" | ") {
            "${if (it.isApplication) "APP" else "SYS"}:${it.pkg ?: "-"}:L${it.layer}:${it.bounds.left},${it.bounds.top},${it.bounds.right},${it.bounds.bottom}"
        }
        if (sig != lastRawSignature) { lastRawSignature = sig; Log.d("SG-WINRAW", sig) }
    }

    private var lastPlanSignature = ""

    /** Debuggable builds only: one line per *change* of plan, for device enforcement tests. */
    /** Returns true when the plan differs from the previous pass (covers, bounds or full screen). */
    private fun logPlanIfChanged(plan: WindowPlanner.Plan): Boolean {
        val sig = "visible=${plan.visiblePackages} covers=${plan.covers.map { c ->
            "${c.pkg}#${c.windowId}${if (c.handoff) "H" else ""}:" + c.fragments.joinToString("/") { "${it.left},${it.top},${it.right},${it.bottom}" }
        }} full=${plan.fullScreen?.packageName}"
        if (sig == lastPlanSignature) return false
        lastPlanSignature = sig
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) Log.d("SG-WIN", sig)
        return true
    }

    // ── Restricted-window cover overlays ─────────────────────────────────

    private class CoverOverlay(
        val key: String,
        val pkg: String,
        val view: View,
        var bounds: WindowPlanner.Box,
        val primary: Boolean,
        val icon: android.widget.ImageView?,
        val title: TextView?,
        val message: TextView?,
        val countdown: TextView?,
        val home: Button?
    )

    private val overlays = LinkedHashMap<String, CoverOverlay>()
    private val labelCache = HashMap<String, String>()
    private var audioFocusRequest: AudioFocusRequest? = null

    /**
     * Reconciles on-screen cover overlays with [covers]: one opaque, touch-consuming,
     * NOT_FOCUSABLE TYPE_ACCESSIBILITY_OVERLAY per visible fragment of each restricted window
     * (draws over PiP/freeform without SYSTEM_ALERT_WINDOW and never becomes the active window).
     * Overlays whose window disappeared are removed in the same pass; moved windows are updated in
     * place. While anything is covered, transient audio focus pauses the hidden app's playback.
     */
    private fun applyCovers(covers: List<WindowPlanner.Cover>) {
        data class Want(val box: WindowPlanner.Box, val primary: Boolean, val cover: WindowPlanner.Cover)
        val wanted = LinkedHashMap<String, Want>()
        covers.forEach { c ->
            val primary = c.primary
            c.fragments.forEachIndexed { i, f -> wanted["${c.windowId}:${c.pkg}:$i"] = Want(f, f == primary, c) }
        }
        overlays.keys.filter { k -> wanted[k]?.primary != overlays[k]?.primary }.forEach(::removeOverlay)
        val nowWall = EnforcementCoordinator.trusted.nowWallMs()
        for ((key, w) in wanted) {
            val o = overlays[key] ?: run {
                trace.mark(w.cover.pkg, Stage.BLOCK_REQUESTED, SystemClock.uptimeMillis())
                addOverlay(key, w.box, w.primary, w.cover.pkg)
            } ?: continue
            if (o.bounds != w.box) moveOverlay(o, w.box)
            if (o.primary) bindCover(o, w.cover, nowWall)
        }
        if (overlays.isEmpty()) releaseAudioFocus() else holdAudioFocus()
        endEpisodesWithoutSurface()
    }

    /** Closes trace episodes for packages that no longer have any overlay or pending handoff. */
    private fun endEpisodesWithoutSurface() {
        val covered = overlays.values.mapTo(HashSet()) { it.pkg }
        val now = SystemClock.uptimeMillis()
        for (e in trace.openPackages()) {
            if (e in covered || e in handoffPending || e == BlockActivity.visibleFor) continue
            trace.end(e, now)?.let { ep ->
                if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
                    Log.d("SG-LAT", com.scrollguard.engine.EnforcementTrace.format(ep))
                    if (trace.completed().size % 10 == 0) logLatencySummary()
                }
            }
        }
    }

    private fun logLatencySummary() {
        Log.d("SG-LAT", "platform(event->received) ${trace.stats(Stage.ANDROID_EVENT, Stage.EVENT_RECEIVED)}")
        Log.d("SG-LAT", "app(received->attached) ${trace.stats(Stage.EVENT_RECEIVED, Stage.SURFACE_ATTACHED)}")
        Log.d("SG-LAT", "app(received->firstFrame) ${trace.stats(Stage.EVENT_RECEIVED, Stage.FIRST_OPAQUE_FRAME)}")
        Log.d("SG-LAT", "app(received->fullUi) ${trace.stats(Stage.EVENT_RECEIVED, Stage.FULL_UI_RENDERED)}")
        Log.d("SG-LAT", "total(event->firstFrame) ${trace.stats(Stage.ANDROID_EVENT, Stage.FIRST_OPAQUE_FRAME)}")
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun overlayParams(b: WindowPlanner.Box) = WindowManager.LayoutParams(
        b.width, b.height,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.OPAQUE
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = b.left
        y = b.top
    }

    private fun addOverlay(key: String, b: WindowPlanner.Box, primary: Boolean, pkg: String): CoverOverlay? = try {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        fun tv(sizeSp: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
            setTextColor(color)
            gravity = Gravity.CENTER
            if (bold) typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(4), 0, dp(4))
            maxLines = 3
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val bgColor = androidx.core.content.ContextCompat.getColor(this, R.color.sg_background)
        val primaryTextColor = androidx.core.content.ContextCompat.getColor(this, R.color.sg_text_primary)
        val secondaryTextColor = androidx.core.content.ContextCompat.getColor(this, R.color.sg_text_secondary)
        val orangeColor = androidx.core.content.ContextCompat.getColor(this, R.color.mm_orange)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(16), dp(16), dp(16))
            setBackgroundColor(bgColor)
            isClickable = true // consume touches meant for the covered window
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        var icon: android.widget.ImageView? = null
        var title: TextView? = null; var message: TextView? = null
        var countdown: TextView? = null; var home: Button? = null
        if (primary) {
            icon = android.widget.ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply { bottomMargin = dp(8) }
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            title = tv(18f, primaryTextColor, bold = true)
            message = tv(14f, secondaryTextColor)
            countdown = tv(14f, orangeColor, bold = true)
            home = Button(this).apply {
                setText(R.string.core_pane_go_home)
                isAllCaps = false
                setTextColor(Color.WHITE)
                setBackgroundColor(orangeColor)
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
            root.addView(icon); root.addView(title); root.addView(message); root.addView(countdown); root.addView(home)
        }
        markFirstFrame(root, pkg)
        wm.addView(root, overlayParams(b))
        trace.mark(pkg, Stage.SURFACE_ATTACHED, SystemClock.uptimeMillis())
        CoverOverlay(key, pkg, root, b, primary, icon, title, message, countdown, home).also { overlays[key] = it }
    } catch (e: Exception) {
        Log.e(TAG, "Failed to show cover overlay", e)
        null
    }

    /** Stamps FIRST_OPAQUE_FRAME when the overlay's first frame is committed (draw on API < 29). */
    private fun markFirstFrame(view: View, pkg: String) {
        val stamp = { trace.mark(pkg, Stage.FIRST_OPAQUE_FRAME, SystemClock.uptimeMillis()) }
        val vto = view.viewTreeObserver
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            vto.registerFrameCommitCallback { stamp() }
        } else {
            vto.addOnDrawListener(object : android.view.ViewTreeObserver.OnDrawListener {
                override fun onDraw() {
                    stamp()
                    view.post { runCatching { view.viewTreeObserver.removeOnDrawListener(this) } }
                }
            })
        }
    }

    private fun moveOverlay(o: CoverOverlay, b: WindowPlanner.Box) {
        try {
            (getSystemService(WINDOW_SERVICE) as WindowManager).updateViewLayout(o.view, overlayParams(b))
            o.bounds = b
        } catch (e: Exception) {
            Log.e(TAG, "Failed to move cover overlay", e)
            removeOverlay(o.key)
        }
    }

    /** Same reason/deadline as the full-screen block screen; layout adapts to small windows. */
    private fun bindCover(o: CoverOverlay, c: WindowPlanner.Cover, nowWall: Long) {
        val label = labelCache.getOrPut(c.pkg) {
            runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(c.pkg, 0)).toString() }
                .getOrDefault(c.pkg)
        }
        val compact = o.bounds.height < dp(360) || o.bounds.width < dp(280)
        val tiny = o.bounds.height < dp(170) || o.bounds.width < dp(200)
        o.icon?.let { iv ->
            if (tiny) {
                iv.visibility = View.GONE
            } else {
                // bindCover runs on every pass (~1 s): load the icon once per overlay, not per pass.
                if (iv.tag != c.pkg) {
                    // Decoded after the first frame: the opaque cover must not wait for an icon.
                    iv.tag = c.pkg
                    val pkg = c.pkg
                    iv.post {
                        if (iv.tag != pkg) return@post
                        val d = com.scrollguard.apps.InstalledAppRepository.loadIcon(this, pkg)
                        if (d != null) iv.setImageDrawable(d) else iv.setImageResource(android.R.drawable.sym_def_app_icon)
                    }
                }
                iv.visibility = View.VISIBLE
            }
        }
        o.title?.text = getString(R.string.core_pane_blocked_title, label)
        o.title?.maxLines = if (compact) 2 else 3
        o.message?.setText(BlockActivity.messageFor(c.decision.reason))
        o.message?.visibility = if (compact) View.GONE else View.VISIBLE
        val until = c.decision.unblockAtWallMs
        val countdownText = if (until != null && until > nowWall)
            getString(R.string.core_cover_unlocks_in, TimerState.fmtTime((until - nowWall + 999) / 1000)) else ""
        o.countdown?.text = countdownText
        o.countdown?.visibility = if (countdownText.isEmpty() || tiny) View.GONE else View.VISIBLE
        o.home?.visibility = if (tiny) View.GONE else View.VISIBLE
    }

    private fun removeOverlay(key: String) {
        val o = overlays.remove(key) ?: return
        try { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(o.view) }
        catch (e: Exception) { Log.e(TAG, "Failed to remove cover overlay", e) }
    }

    private fun removeAllPaneOverlays() {
        overlays.keys.toList().forEach(::removeOverlay)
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
        // Already showing for this package: no relaunch (onNewIntent churn), no new handoff.
        if (BlockActivity.visibleFor == packageName) return
        lastLaunch = now
        lastLaunchedPackage = packageName
        val up = SystemClock.uptimeMillis()
        handoffPending[packageName] = up
        trace.mark(packageName, Stage.BLOCK_REQUESTED, up)

        val intent = Intent(this, BlockActivity::class.java).apply {
            putExtra(BlockActivity.EXTRA_BLOCKED_PACKAGE, packageName)
            putExtra(BlockActivity.EXTRA_HANDOFF_TOKEN, up)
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
