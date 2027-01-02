package com.scrollguard.engine.android

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process
import android.util.Log
import com.scrollguard.TimerState
import com.scrollguard.apps.InstalledAppRepository
import com.scrollguard.data.ScrollGuardDatabase
import com.scrollguard.data.rules.RuleMapper
import com.scrollguard.engine.AppCycleEngine
import com.scrollguard.engine.AppRuleStatus
import com.scrollguard.engine.EngineClock
import com.scrollguard.engine.ForegroundAccountant
import com.scrollguard.engine.PolicyDecision
import com.scrollguard.engine.PolicyResolver
import com.scrollguard.engine.TrustedClock
import com.scrollguard.engine.UsageEventReconciler
import com.scrollguard.engine.UsageInterval
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import com.scrollguard.sleep.SleepModeController
import java.util.concurrent.ConcurrentHashMap

/**
 * Process-wide owner of per-app enforcement state. Lives independently of every Activity:
 * BlockerAccessibilityService drives it (observations + 1 s tick), Room is its offline source of
 * truth, and UI only reads [statuses] through AppRulesRepository.
 *
 * Threading: [onObservation], [tick], [decide] are called on the main thread by the service;
 * the engine itself is internally synchronized; all I/O goes through [CoreScope.io].
 */
object EnforcementCoordinator {
    private const val TAG = "EnforcementCoordinator"
    private const val PERSIST_INTERVAL_MS = 15_000L
    private const val MAX_RECONCILE_GAP_MS = 24 * 60 * 60_000L
    private const val PREFS = "sg_enforcement"
    private const val KEY_LAST_ACCOUNTED_WALL = "lastAccountedWallMs"

    @Volatile private var initialized = false
    /** Last observed foreground package (null without Accessibility). Read-only for other features
     *  (task reminders never resurface over the phone, Settings or permission screens). */
    @Volatile var lastForegroundPackage: String? = null
        private set
    /** elapsedRealtime of the observation that set [lastForegroundPackage]. */
    @Volatile private var lastForegroundAtElapsed: Long = Long.MIN_VALUE

    /** [lastForegroundPackage] only if observed within [maxAgeMs] of [nowElapsed], else null. */
    fun foregroundIfFresh(nowElapsed: Long, maxAgeMs: Long): String? {
        val at = lastForegroundAtElapsed
        if (at == Long.MIN_VALUE || nowElapsed < at || nowElapsed - at > maxAgeMs) return null
        return lastForegroundPackage
    }
    private lateinit var appContext: Context
    lateinit var clock: EngineClock; private set
    lateinit var trusted: TrustedClock; private set
    lateinit var engine: AppCycleEngine; private set

    private val accountant = ForegroundAccountant()
    private val appNames = ConcurrentHashMap<String, String>()
    private var lastPersistElapsed = 0L

    /** Serializes every Room write from this object, in submission order. */
    private val persistMutex = kotlinx.coroutines.sync.Mutex()
    /** Highest engine version durably written; older snapshots are never written after it. */
    @Volatile private var lastWrittenVersion = -1L
    @Volatile private var hydrated = false

    /** Startup / recovery state of per-app enforcement (surfaced in protection health). */
    enum class Hydration { INITIALIZING, READY, RECOVERY_REQUIRED }
    @Volatile var hydration: Hydration = Hydration.INITIALIZING
        private set

    private const val KEY_STARTUP_SNAPSHOT = "startupBlockSnapshot"
    /** Engine block candidates from before this process started; used only until hydration. */
    @Volatile private var startupSnapshot: Map<String, List<com.scrollguard.engine.BlockCandidate>> = emptyMap()
    private var lastSavedSnapshot: String? = null

    private val _statuses = MutableStateFlow<List<AppRuleStatus>>(emptyList())
    val statuses: StateFlow<List<AppRuleStatus>> = _statuses.asStateFlow()

    val isInitialized: Boolean get() = initialized

    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        appContext = context.applicationContext
        clock = AndroidEngineClock(appContext)
        trusted = TrustedClock(clock, SharedPrefsClockAnchorStore(appContext))
        engine = AppCycleEngine(clock, trusted)
        val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        lastSavedSnapshot = prefs.getString(KEY_STARTUP_SNAPSHOT, null)
        startupSnapshot = com.scrollguard.engine.StartupBlockSnapshot.decode(lastSavedSnapshot, trusted.nowWallMs())
        // Sleep Mode needs no Room hydration: it enforces from its own persisted night at once.
        SleepModeController.init(appContext) { trusted.nowWallMs() }
        initialized = true

        CoreScope.io.launch {
            val dao = ScrollGuardDatabase.getDatabase(appContext).ruleDao()
            // Retry recoverable failures with bounded backoff. Previously a failure marked the
            // engine "hydrated" with EMPTY rules, silently lifting every restriction. While
            // retrying, the startup snapshot keeps enforcing what was blocked before.
            var attempt = 0
            while (!hydrated) {
                try {
                    val rows = dao.getAllRules()
                    rows.forEach { appNames[it.packageName] = it.appName }
                    engine.replaceAllRules(RuleMapper.group(rows))
                    engine.restore(dao.getAllUsage().mapNotNull(RuleMapper::toCounters))
                    engine.replaceAllRules(RuleMapper.group(rows)) // re-run config reconciliation on restored counters
                    hydrated = true
                    hydration = Hydration.READY
                    startupSnapshot = emptyMap()
                    reconcileFromUsageEvents()
                    publishStatuses()
                } catch (e: Exception) {
                    attempt++
                    Log.e(TAG, "Hydration attempt $attempt failed", e)
                    if (attempt >= 5) hydration = Hydration.RECOVERY_REQUIRED
                    kotlinx.coroutines.delay(minOf(60_000L, 1_000L shl minOf(attempt, 6)))
                }
            }
            // Any rule write (AppRulesRepository) lands in Room and propagates here, in-process,
            // with no Activity involved.
            dao.observeRules().collect { rows ->
                rows.forEach { appNames[it.packageName] = it.appName }
                engine.replaceAllRules(RuleMapper.group(rows))
                publishStatuses()
            }
        }
    }

    // ── Decisions ──────────────────────────────────────────────────────────────────────────

    /** The merged verdict for [packageName] (contract §3.2). Before hydration, per-app rules come
     *  from the persisted startup snapshot (never extended past their own deadlines). */
    fun decide(packageName: String): PolicyDecision {
        if (!initialized) return PolicyDecision.Allowed(packageName)
        return PolicyResolver.resolve(inputsFor(packageName))
    }

    /** Every policy restricting [packageName] right now (focus session, personal rule). */
    fun restrictionSources(packageName: String): Set<PolicyResolver.Source> {
        if (!initialized) return emptySet()
        return PolicyResolver.activeSources(inputsFor(packageName))
    }

    private fun inputsFor(packageName: String): PolicyResolver.Inputs {
        val focusBlocked = TimerState.isAppBlocked(packageName)
        return PolicyResolver.Inputs(
                packageName = packageName,
                exempt = InstalledAppRepository.isExempt(appContext, packageName),
                engineCandidates = if (hydrated) engine.blockCandidates(packageName)
                    else startupSnapshot[packageName].orEmpty().filter { c ->
                        c.unblockAtWallMs == null || c.unblockAtWallMs > trusted.nowWallMs()
                    },
                focusTimerBlocked = focusBlocked,
                focusTimerUnblockAtWallMs = if (focusBlocked)
                    trusted.nowWallMs() + TimerState.getRemainingSeconds() * 1000 else null,
                sleepCandidate = SleepModeController.candidateFor(packageName,
                    hasPersonalRule = packageName in engine.packagesWithRules() || packageName in startupSnapshot)
            )
    }

    /** Whether time in [packageName] should be credited right now. */
    private fun isCountable(packageName: String): Boolean {
        if (InstalledAppRepository.isExempt(appContext, packageName)) return false
        val relevant = packageName in engine.packagesWithRules() || SleepModeController.spends(packageName)
        return relevant && decide(packageName) is PolicyDecision.Allowed
    }

    // ── Accounting ─────────────────────────────────────────────────────────────────────────

    /** Main thread. Called on every foreground change and every tick with current screen state. */
    fun onObservation(foregroundPackage: String?, screenInteractive: Boolean, keyguardLocked: Boolean) {
        lastForegroundPackage = foregroundPackage
        lastForegroundAtElapsed = android.os.SystemClock.elapsedRealtime() // clock may not be set yet
        if (!initialized || !hydrated || !com.scrollguard.data.DataDeletionGate.writesAllowed) return
        val obs = ForegroundAccountant.Observation(foregroundPackage, screenInteractive, keyguardLocked,
            clock.elapsedRealtimeMs())
        accountant.observe(obs, ::isCountable)?.let(::credit)
        // After the span is closed and credited: an app switch / screen-off ends a free-time grant.
        SleepModeController.onForeground(foregroundPackage, screenInteractive, keyguardLocked)
    }

    private fun credit(interval: UsageInterval) {
        SleepModeController.credit(interval.packageName, interval.durationMs)
        if (interval.packageName !in engine.packagesWithRules()) return
        val transitions = engine.recordUsage(interval.packageName, interval.durationMs)
        transitions.filterIsInstance<com.scrollguard.engine.CycleTransition.CooldownStarted>().forEach {
            com.scrollguard.omm.OneMoreMinute.onCooldownStarted(appContext, it.packageName,
                engine.personalCycleIndex(it.packageName) ?: 0)
        }
        if (transitions.isNotEmpty()) persist(force = true)
    }

    /**
     * A GENUINE reopening attempt of [packageName] (ReopenDetector; never raw events). Applies
     * One More Minute to a running personal cooldown, or counts a Sleep reopening attempt.
     * Main thread; the penalty is persisted (same row as the cooldown) before this returns.
     */
    fun onGenuineAttempt(packageName: String): com.scrollguard.engine.PenaltyResult {
        if (!initialized || !hydrated || !com.scrollguard.data.DataDeletionGate.writesAllowed) return com.scrollguard.engine.PenaltyResult.NotApplicable
        val decision = decide(packageName) as? PolicyDecision.Blocked
            ?: return com.scrollguard.engine.PenaltyResult.NotApplicable
        return when (decision.reason) {
            com.scrollguard.engine.BlockReason.SLEEP_MODE -> {
                SleepModeController.recordAttempt()
                com.scrollguard.engine.PenaltyResult.NotApplicable
            }
            com.scrollguard.engine.BlockReason.PERSONAL_CYCLE_COOLDOWN -> {
                if (!com.scrollguard.omm.OneMoreMinute.isActive(appContext, packageName, engine.personalCycleIndex(packageName)))
                    return com.scrollguard.engine.PenaltyResult.NotApplicable
                val r = engine.applyReopenPenalty(packageName, com.scrollguard.omm.OneMoreMinute.DEFAULT_CONFIG)
                if (r != com.scrollguard.engine.PenaltyResult.NotApplicable) { persist(force = true); publishStatuses() }
                r
            }
            // Not applied to schedules, daily limits, focus sessions or morning protection (§12).
            else -> com.scrollguard.engine.PenaltyResult.NotApplicable
        }
    }

    /** Main thread, ~1 s. Replenishes cooldowns, persists, publishes UI state. */
    fun tick() {
        if (!initialized || !hydrated || !com.scrollguard.data.DataDeletionGate.writesAllowed) return
        SleepModeController.refresh()
        com.scrollguard.notify.InformationalNotifier.maybePost(appContext) // self rate-limited (5 min)
        val transitions = engine.tick()
        persist(force = transitions.isNotEmpty())
        publishStatuses()
    }

    /** Service stopping: credit the open span and flush on a scope that is never cancelled. */
    fun shutdown() {
        if (!initialized || !hydrated || !com.scrollguard.data.DataDeletionGate.writesAllowed) return
        accountant.close(clock.elapsedRealtimeMs())?.let(::credit)
        persist(force = true)
    }

    /**
     * Snapshots engine counters and writes them on [CoreScope.io],
     * strictly one write at a time (persistMutex). Guarantees:
     *  - counters are marked clean only after Room confirms the write, and only if nothing changed
     *    since the snapshot (markCleanIf) — a failed write is retried on the next interval;
     *  - a snapshot older than one already written is skipped (no stale overwrite);
     *  - the reconciliation checkpoint advances only when counters are durable, so time credited
     *    after a failed write is re-derived from usage events after process death, never lost.
     */
    private fun persist(force: Boolean) {
        val now = clock.elapsedRealtimeMs()
        if (!force && now - lastPersistElapsed < PERSIST_INTERVAL_MS) return
        lastPersistElapsed = now
        val nowWall = trusted.nowWallMs()
        val snap = if (engine.dirty || force) engine.versionedSnapshot() else null
        val usage = snap?.let { (v, list) -> v to list.map { RuleMapper.toEntity(it, nowWall) } }
        CoreScope.io.launch {
            persistMutex.withLock {
                if (!com.scrollguard.data.DataDeletionGate.writesAllowed) return@withLock // deletion started: never write old counters back
                val db = ScrollGuardDatabase.getDatabase(appContext)
                var durable = !engine.dirty
                if (usage != null) {
                    val (version, rows) = usage
                    if (version <= lastWrittenVersion) {
                        durable = !engine.dirty
                    } else try {
                        db.ruleDao().replaceUsage(rows)
                        lastWrittenVersion = version
                        engine.markCleanIf(version)
                        durable = true
                    } catch (e: Exception) {
                        durable = false
                        Log.e(TAG, "Failed to persist usage counters; will retry", e)
                    }
                }
                if (durable) {
                    appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                        .putLong(KEY_LAST_ACCOUNTED_WALL, nowWall).apply()
                }
            }
        }
    }

    // ── Recovery ───────────────────────────────────────────────────────────────────────────

    /**
     * After process death / reboot, credits foreground use that happened while nothing was
     * observing (from the last persisted accounting point to now), using UsageStatsManager events
     * — only if the user granted Usage Access; otherwise that window is simply not charged.
     */
    private fun reconcileFromUsageEvents() {
        // Screen/keyguard usage events only exist from API 28; without them screen-off time could
        // not be excluded, so older devices simply aren't charged for the unobserved window.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || !hasUsageAccess(appContext)) return
        val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val from = prefs.getLong(KEY_LAST_ACCOUNTED_WALL, 0L)
        val to = System.currentTimeMillis()
        if (from <= 0L || to - from < 10_000L || to - from > MAX_RECONCILE_GAP_MS) return
        try {
            val usm = appContext.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val events = usm.queryEvents(from - 60 * 60_000L, to)
            val list = ArrayList<UsageEventReconciler.Event>()
            val e = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(e)
                val kind = when (e.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED -> UsageEventReconciler.Kind.RESUMED
                    UsageEvents.Event.ACTIVITY_PAUSED -> UsageEventReconciler.Kind.PAUSED
                    UsageEvents.Event.SCREEN_INTERACTIVE -> UsageEventReconciler.Kind.SCREEN_INTERACTIVE
                    UsageEvents.Event.SCREEN_NON_INTERACTIVE -> UsageEventReconciler.Kind.SCREEN_NON_INTERACTIVE
                    UsageEvents.Event.KEYGUARD_SHOWN -> UsageEventReconciler.Kind.KEYGUARD_SHOWN
                    UsageEvents.Event.KEYGUARD_HIDDEN -> UsageEventReconciler.Kind.KEYGUARD_HIDDEN
                    else -> null
                } ?: continue
                list += UsageEventReconciler.Event(e.packageName, kind, e.timeStamp)
            }
            // Only time on the current local day is credited: earlier days' allowances have already
            // reset, so yesterday's use must not reduce today's allowance (or start a cooldown now).
            val now = trusted.now()
            val startOfToday = now.toLocalDate().atStartOfDay(now.zone).toInstant().toEpochMilli()
            val totals = UsageEventReconciler.intervals(list, UsageEventReconciler.creditableFrom(from, startOfToday), to)
            totals.forEach { (pkg, ms) ->
                if (InstalledAppRepository.isExempt(appContext, pkg)) return@forEach
                engine.recordUsage(pkg, ms)
            }
            if (totals.isNotEmpty()) Log.i(TAG, "Reconciled ${totals.size} packages from usage events")
            persist(force = true)
        } catch (e: Exception) {
            Log.w(TAG, "Usage-event reconciliation skipped", e)
        }
    }

    fun hasUsageAccess(context: Context): Boolean = try {
        val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        else @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        mode == AppOpsManager.MODE_ALLOWED
    } catch (e: Exception) { false }

    // ── UI state ───────────────────────────────────────────────────────────────────────────

    fun appNameFor(packageName: String): String? = appNames[packageName]

    fun publishStatuses() {
        if (!initialized) return
        val rows = engine.packagesWithRules().map { pkg ->
            AppRuleStatus(
                packageName = pkg,
                appName = appNames[pkg] ?: pkg,
                rules = engine.rulesFor(pkg),
                cycles = engine.cycleProgress(pkg),
                personalDailyUsedMs = engine.personalDailyUsedMs(pkg),
                decision = decide(pkg)
            )
        }.sortedWith(compareBy<AppRuleStatus> { it.decision is PolicyDecision.Allowed }.thenBy { it.appName.lowercase() })
        _statuses.value = rows
        if (hydrated) saveStartupSnapshotIfChanged()
    }

    /**
     * "Delete all app data": the gate is already closed, so no new write starts; this waits for
     * a Room write that is already running to finish before tables are cleared.
     */
    suspend fun quiesceForDeletion() {
        persistMutex.withLock { }
    }

    private fun saveStartupSnapshotIfChanged() {
        if (!com.scrollguard.data.DataDeletionGate.writesAllowed) return
        val encoded = com.scrollguard.engine.StartupBlockSnapshot.encode(
            engine.packagesWithRules().associateWith { engine.blockCandidates(it) }
        )
        if (encoded == lastSavedSnapshot) return
        lastSavedSnapshot = encoded
        appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_STARTUP_SNAPSHOT, encoded).apply()
    }
}
