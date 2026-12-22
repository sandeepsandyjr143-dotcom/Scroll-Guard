package com.scrollguard.engine.android

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process
import android.util.Log
import com.scrollguard.ParentalControlState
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
    private lateinit var appContext: Context
    lateinit var clock: EngineClock; private set
    lateinit var trusted: TrustedClock; private set
    lateinit var engine: AppCycleEngine; private set

    private val accountant = ForegroundAccountant()
    private val appNames = ConcurrentHashMap<String, String>()
    private val parentalRemainderMs = HashMap<String, Long>()
    private val parentalPendingSeconds = HashMap<String, Long>()
    /** Epoch day the pending parental seconds were accrued on (they never cross a rollover). */
    private var parentalPendingDay = -1L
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
        ParentalControlState.todayProvider = { trusted.today().toEpochDay() }
        ParentalControlState.nextMidnightProvider = { trusted.nextMidnightWallMs() }
        ParentalControlState.exemptionChecker = { InstalledAppRepository.isExempt(appContext, it) }
        val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        lastSavedSnapshot = prefs.getString(KEY_STARTUP_SNAPSHOT, null)
        startupSnapshot = com.scrollguard.engine.StartupBlockSnapshot.decode(lastSavedSnapshot, trusted.nowWallMs())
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
            // Any rule write (personal via repository, parent via SyncEngine pull) lands in Room and
            // propagates here, in-process, with no Activity involved.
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

    /** Every policy restricting [packageName] right now (focus session, personal rule, parent). */
    fun restrictionSources(packageName: String): Set<PolicyResolver.Source> {
        if (!initialized) return emptySet()
        return PolicyResolver.activeSources(inputsFor(packageName))
    }

    private fun inputsFor(packageName: String): PolicyResolver.Inputs {
        val focusBlocked = TimerState.isAppBlocked(packageName)
        return PolicyResolver.Inputs(
                packageName = packageName,
                exempt = InstalledAppRepository.isExempt(appContext, packageName),
                parentControlsActive = parentControlsActive(),
                engineCandidates = if (hydrated) engine.blockCandidates(packageName)
                    else startupSnapshot[packageName].orEmpty().filter { c ->
                        c.unblockAtWallMs == null || c.unblockAtWallMs > trusted.nowWallMs()
                    },
                parentDailyExhausted = ParentalControlState.isAppQuotaExhausted(packageName),
                parentDailyResetsAtWallMs = trusted.nextMidnightWallMs(),
                focusTimerBlocked = focusBlocked,
                focusTimerUnblockAtWallMs = if (focusBlocked)
                    trusted.nowWallMs() + TimerState.getRemainingSeconds() * 1000 else null
            )
    }

    private fun parentControlsActive(): Boolean =
        ParentalControlState.isPaired && ParentalControlState.globalEnabled && ParentalControlState.role != "parent"

    /** Whether time in [packageName] should be credited right now. */
    private fun isCountable(packageName: String): Boolean {
        if (InstalledAppRepository.isExempt(appContext, packageName)) return false
        val tracked = packageName in engine.packagesWithRules() ||
            ParentalControlState.isParentallyRestricted(packageName)
        return tracked && decide(packageName) is PolicyDecision.Allowed
    }

    // ── Accounting ─────────────────────────────────────────────────────────────────────────

    /** Main thread. Called on every foreground change and every tick with current screen state. */
    fun onObservation(foregroundPackage: String?, screenInteractive: Boolean, keyguardLocked: Boolean) {
        if (!initialized || !hydrated) return
        val obs = ForegroundAccountant.Observation(foregroundPackage, screenInteractive, keyguardLocked,
            clock.elapsedRealtimeMs())
        accountant.observe(obs, ::isCountable)?.let(::credit)
    }

    private fun credit(interval: UsageInterval) {
        val transitions = engine.recordUsage(interval.packageName, interval.durationMs)
        creditParental(interval.packageName, interval.durationMs)
        if (transitions.isNotEmpty() || parentalReportUrgent) persist(force = true)
    }

    @Volatile private var parentalReportUrgent = false

    private fun creditParental(pkg: String, durationMs: Long) {
        if (!ParentalControlState.isParentallyRestricted(pkg)) return
        synchronized(parentalPendingSeconds) {
            val total = (parentalRemainderMs[pkg] ?: 0L) + durationMs
            val seconds = total / 1000
            parentalRemainderMs[pkg] = total % 1000
            if (seconds > 0) {
                val wasExhausted = ParentalControlState.isAppQuotaExhausted(pkg)
                ParentalControlState.addConsumedSeconds(pkg, seconds)
                // Allowance just ran out: the parent should see it now (flushed + reported below).
                if (!wasExhausted && ParentalControlState.isAppQuotaExhausted(pkg)) parentalReportUrgent = true
                val today = trusted.today().toEpochDay()
                if (parentalPendingDay != today) { parentalPendingSeconds.clear(); parentalPendingDay = today }
                parentalPendingSeconds[pkg] = (parentalPendingSeconds[pkg] ?: 0L) + seconds
            }
        }
    }

    /** Main thread, ~1 s. Rolls the day, replenishes cooldowns, persists, publishes UI state. */
    fun tick() {
        if (!initialized || !hydrated) return
        if (ParentalControlState.resetDayIfNeeded(appContext)) {
            synchronized(parentalPendingSeconds) { parentalPendingSeconds.clear(); parentalRemainderMs.clear() }
            val today = trusted.today().toEpochDay()
            // Same serialized queue as flushes, so yesterday's in-flight flush cannot land after it.
            CoreScope.io.launch {
                persistMutex.withLock {
                    try { ScrollGuardDatabase.getDatabase(appContext).parentalDao().resetConsumedForNewDay(today) }
                    catch (e: Exception) { Log.e(TAG, "Failed to persist parental day reset", e) }
                }
            }
        }
        val transitions = engine.tick()
        persist(force = transitions.isNotEmpty())
        publishStatuses()
    }

    /** Service stopping: credit the open span and flush on a scope that is never cancelled. */
    fun shutdown() {
        if (!initialized || !hydrated) return
        accountant.close(clock.elapsedRealtimeMs())?.let(::credit)
        persist(force = true)
    }

    /**
     * Snapshots engine counters and pending parental seconds and writes them on [CoreScope.io],
     * strictly one write at a time (persistMutex). Guarantees:
     *  - counters are marked clean only after Room confirms the write, and only if nothing changed
     *    since the snapshot (markCleanIf) — a failed write is retried on the next interval;
     *  - a snapshot older than one already written is skipped (no stale overwrite);
     *  - the reconciliation checkpoint advances only when counters are durable, so time credited
     *    after a failed write is re-derived from usage events after process death, never lost;
     *  - parental seconds go in one transaction; on failure all of them are re-queued (none were
     *    applied), and only if still the same day — no double counting, no cross-day leakage.
     */
    private fun persist(force: Boolean) {
        val now = clock.elapsedRealtimeMs()
        if (!force && now - lastPersistElapsed < PERSIST_INTERVAL_MS) return
        lastPersistElapsed = now
        val nowWall = trusted.nowWallMs()
        val snap = if (engine.dirty || force) engine.versionedSnapshot() else null
        val usage = snap?.let { (v, list) -> v to list.map { RuleMapper.toEntity(it, nowWall) } }
        val (parental, parentalDay) = synchronized(parentalPendingSeconds) {
            (HashMap(parentalPendingSeconds) to parentalPendingDay).also { parentalPendingSeconds.clear() }
        }
        CoreScope.io.launch {
            persistMutex.withLock {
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
                if (parental.isNotEmpty()) try {
                    db.parentalDao().incrementConsumedAll(parental, parentalDay)
                    // DEC22 P0 §3: change-based report (≤ 1/min while restricted apps are used,
                    // immediately when an allowance is exhausted). Never per second.
                    val urgent = parentalReportUrgent.also { parentalReportUrgent = false }
                    com.scrollguard.parental.ChildStatusReporter.request(appContext, urgent)
                } catch (e: Exception) {
                    synchronized(parentalPendingSeconds) {
                        if (parentalPendingDay == parentalDay || parentalPendingSeconds.isEmpty()) {
                            parentalPendingDay = parentalDay
                            parental.forEach { (pkg, secs) ->
                                parentalPendingSeconds[pkg] = (parentalPendingSeconds[pkg] ?: 0L) + secs
                            }
                        }
                    }
                    Log.e(TAG, "Failed to persist parental consumption; will retry", e)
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
            val totals = UsageEventReconciler.intervals(list, from, to)
            totals.forEach { (pkg, ms) ->
                if (InstalledAppRepository.isExempt(appContext, pkg)) return@forEach
                engine.recordUsage(pkg, ms)
                creditParental(pkg, ms)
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

    private fun saveStartupSnapshotIfChanged() {
        val encoded = com.scrollguard.engine.StartupBlockSnapshot.encode(
            engine.packagesWithRules().associateWith { engine.blockCandidates(it) }
        )
        if (encoded == lastSavedSnapshot) return
        lastSavedSnapshot = encoded
        appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_STARTUP_SNAPSHOT, encoded).apply()
    }
}
