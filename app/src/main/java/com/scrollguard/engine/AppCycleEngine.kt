package com.scrollguard.engine

import java.time.DayOfWeek
import java.time.ZonedDateTime

/**
 * Ordered by precedence: the lowest ordinal among simultaneous blocks is the reported reason.
 * Sleep reasons come last on purpose: Sleep free time cannot lift a personal rule or focus
 * session, so when one of those also blocks, the block screen must explain that one (and must not
 * offer "Use my free time", which would not help).
 */
enum class BlockReason {
    PERSONAL_SCHEDULE, PERSONAL_DAILY_LIMIT, PERSONAL_CYCLE_COOLDOWN, FOCUS_TIMER,
    MORNING_PROTECTION, SLEEP_MODE
}

sealed class PolicyDecision {
    abstract val packageName: String

    data class Allowed(override val packageName: String) : PolicyDecision()

    data class Blocked(
        override val packageName: String,
        val reason: BlockReason,
        /** Wall ms when every active restriction is expected to have lifted; null = unknown/indefinite. */
        val unblockAtWallMs: Long?
    ) : PolicyDecision()
}

/** One row per package with at least one per-app rule (contract §4). */
data class AppRuleStatus(
    val packageName: String,
    val appName: String,
    val rules: List<SourcedRule>,
    /** Per-source cycle progress; absent if that source has no UsageCycle rule. */
    val cycles: List<CycleProgress>,
    /** PERSONAL daily usage today (ms); null if no PERSONAL daily rule. */
    val personalDailyUsedMs: Long?,
    val decision: PolicyDecision
)

/** One active restriction as seen by the engine (before cross-engine precedence is applied). */
data class BlockCandidate(val reason: BlockReason, val unblockAtWallMs: Long?)

data class CycleProgress(
    val source: RuleSource,
    val usedMs: Long,
    val allowanceMs: Long,
    val inCooldown: Boolean,
    val cooldownEndsAtWallMs: Long?,
    val cycleIndex: Int
) {
    val remainingMs: Long get() = if (inCooldown) 0 else (allowanceMs - usedMs).coerceAtLeast(0)
}

/** Persistable counters for one (package, source). Mirrors the Room `app_usage_state` row. */
data class UsageCounters(
    val packageName: String,
    val source: RuleSource,
    val cycleUsedMs: Long = 0L,
    val cycleIndex: Int = 0,
    val cooldownStartElapsedMs: Long? = null,
    val cooldownEndElapsedMs: Long? = null,
    val cooldownEndWallMs: Long? = null,
    val cooldownBootCount: Int? = null,
    val dailyUsedMs: Long = 0L,
    val dailyEpochDay: Long = 0L,
    /** One More Minute: time added to the CURRENT cooldown (cleared when it ends). */
    val penaltyAddedMs: Long = 0L,
    /** Genuine reopening attempts during the current cooldown (cleared when it ends). */
    val penaltyAttempts: Int = 0
) {
    val inCooldown: Boolean get() = cooldownEndElapsedMs != null
}

/** One More Minute settings for one app (docs/architecture/ONE_MORE_MINUTE.md). */
data class PenaltyConfig(
    val stepMs: Long = 60_000L,
    val firstAttemptWarningOnly: Boolean = true,
    val capMs: Long = 15 * 60_000L
)

sealed class PenaltyResult {
    /** Not in a personal cooldown (or not tracked): nothing recorded. */
    object NotApplicable : PenaltyResult()
    data class Warning(val attempt: Int) : PenaltyResult()
    data class Added(val attempt: Int, val addedMs: Long, val totalAddedMs: Long, val reachedCap: Boolean) : PenaltyResult()
    /** Cap already reached: the attempt is counted, no time added. */
    data class AtCap(val attempt: Int, val totalAddedMs: Long) : PenaltyResult()
}

/** Emitted when a cycle enters or leaves cooldown — callers persist immediately on these. */
sealed class CycleTransition {
    abstract val packageName: String
    abstract val source: RuleSource
    data class CooldownStarted(override val packageName: String, override val source: RuleSource) : CycleTransition()
    data class Replenished(override val packageName: String, override val source: RuleSource) : CycleTransition()
}

/**
 * Independent per-package usage cycles, personal daily allowances and schedules.
 *
 * Pure Kotlin, thread-safe (all public methods synchronize on the instance), no I/O. Time comes
 * only from [clock] (monotonic) and [trusted] (tamper-resistant wall clock), so behaviour is fully
 * deterministic under test.
 */
class AppCycleEngine(private val clock: EngineClock, private val trusted: TrustedClock) {

    private data class Key(val packageName: String, val source: RuleSource)

    private val rulesByPackage = HashMap<String, List<SourcedRule>>()
    private val counters = HashMap<Key, UsageCounters>()

    /** Set whenever counters change; the persistence layer clears it after writing. */
    @Volatile var dirty: Boolean = false
        private set(value) {
            if (value) version++
            field = value
        }

    /**
     * Incremented on every counter change. Persistence acknowledges a write with [markCleanIf]
     * using the version it snapshotted, so a write that fails — or completes after newer changes
     * — never marks unsaved state clean.
     */
    @Volatile var version: Long = 0L
        private set

    // ── Rules ────────────────────────────────────────────────────────────────────────────────

    @Synchronized
    fun replaceAllRules(rules: Map<String, List<SourcedRule>>) {
        val old = HashMap(rulesByPackage)
        rulesByPackage.clear()
        rules.forEach { (pkg, list) -> if (list.isNotEmpty()) rulesByPackage[pkg] = list }
        reconcileCounters(old)
    }

    @Synchronized
    fun setRules(packageName: String, rules: List<SourcedRule>) {
        val old = HashMap(rulesByPackage)
        if (rules.isEmpty()) rulesByPackage.remove(packageName) else rulesByPackage[packageName] = rules
        reconcileCounters(old)
    }

    @Synchronized
    fun rulesFor(packageName: String): List<SourcedRule> = rulesByPackage[packageName].orEmpty()

    @Synchronized
    fun packagesWithRules(): Set<String> = rulesByPackage.keys.toSet()

    /** Applies config-change semantics (contract §9) and drops counters for removed rules. */
    private fun reconcileCounters(old: Map<String, List<SourcedRule>>) {
        val iter = counters.entries.iterator()
        while (iter.hasNext()) {
            val (key, c) = iter.next()
            val rules = rulesByPackage[key.packageName].orEmpty().filter { it.source == key.source }
            val cycle = rules.firstNotNullOfOrNull { it.rule as? AppRule.UsageCycle }
            val daily = rules.any { it.rule is AppRule.DailyAllowance }
            if (cycle == null && !daily) {
                iter.remove(); dirty = true; continue
            }
            var updated = c
            if (cycle == null && c.cycleUsedMs + (c.cooldownEndElapsedMs ?: 0) != 0L) {
                updated = updated.copy(cycleUsedMs = 0, cooldownStartElapsedMs = null,
                    cooldownEndElapsedMs = null, cooldownEndWallMs = null, cooldownBootCount = null,
                    penaltyAddedMs = 0L, penaltyAttempts = 0)
            }
            val oldCycle = old[key.packageName].orEmpty()
                .filter { it.source == key.source }.firstNotNullOfOrNull { it.rule as? AppRule.UsageCycle }
            val runStart = updated.cooldownStartElapsedMs
            val runEnd = updated.cooldownEndElapsedMs
            if (cycle != null && oldCycle != null && cycle.cooldownMs < oldCycle.cooldownMs &&
                runStart != null && runEnd != null
            ) {
                // A shortened cooldown shortens one already running; a lengthened one never extends it.
                // One More Minute time already added stays added (it was earned by reopening).
                val newEnd = runStart + cycle.cooldownMs + updated.penaltyAddedMs
                val shrinkBy = (runEnd - newEnd).coerceAtLeast(0)
                updated = updated.copy(
                    cooldownEndElapsedMs = runEnd - shrinkBy,
                    cooldownEndWallMs = updated.cooldownEndWallMs?.minus(shrinkBy)
                )
            }
            // Master brief §21: a RAISED allowance (a weakening the user verified or confirmed) during
            // a cooldown makes the app available at once for exactly the difference; after that
            // much measured use the cooldown starts again. Re-saving the same allowance never does.
            if (cycle != null && oldCycle != null && cycle.usageAllowanceMs > oldCycle.usageAllowanceMs &&
                updated.inCooldown && updated.cycleUsedMs < cycle.usageAllowanceMs
            ) {
                updated = updated.copy(cooldownStartElapsedMs = null, cooldownEndElapsedMs = null,
                    cooldownEndWallMs = null, cooldownBootCount = null, penaltyAddedMs = 0L, penaltyAttempts = 0)
            }
            if (updated != c) { counters[key] = updated; dirty = true }
        }
        // A lowered allowance may already be exhausted: start cooldown now.
        rulesByPackage.keys.forEach { pkg -> rulesByPackage[pkg].orEmpty().forEach { sr ->
            val cycle = sr.rule as? AppRule.UsageCycle ?: return@forEach
            val key = Key(pkg, sr.source)
            val c = counters[key] ?: return@forEach
            if (!c.inCooldown && c.cycleUsedMs >= cycle.usageAllowanceMs) {
                counters[key] = startCooldown(c, cycle, overshootMs = 0L); dirty = true
            }
        } }
    }

    // ── Persistence ─────────────────────────────────────────────────────────────────────────

    @Synchronized
    fun restore(saved: List<UsageCounters>) {
        counters.clear()
        saved.forEach { counters[Key(it.packageName, it.source)] = it }
        dirty = false
    }

    @Synchronized
    fun snapshot(): List<UsageCounters> = counters.values.toList()

    /** Counters plus the [version] they correspond to, taken atomically. */
    @Synchronized
    fun versionedSnapshot(): Pair<Long, List<UsageCounters>> = version to counters.values.toList()

    @Synchronized
    fun markClean() { dirty = false }

    /** Clears [dirty] only if nothing changed since the snapshot at [snapshotVersion] was taken. */
    @Synchronized
    fun markCleanIf(snapshotVersion: Long): Boolean {
        if (version != snapshotVersion) return false
        dirty = false
        return true
    }

    // ── Usage ───────────────────────────────────────────────────────────────────────────────

    /**
     * Credits [durationMs] of genuine foreground use to every cycle / personal-daily counter of
     * [packageName] that is not currently cooling down. Call with intervals produced by
     * [ForegroundAccountant] (non-overlapping by construction), at the moment the interval ends.
     */
    @Synchronized
    fun recordUsage(packageName: String, durationMs: Long): List<CycleTransition> {
        if (durationMs <= 0) return emptyList()
        val rules = rulesByPackage[packageName] ?: return emptyList()
        val transitions = mutableListOf<CycleTransition>()
        val today = trusted.today().toEpochDay()

        for (source in RuleSource.values()) {
            val sourceRules = rules.filter { it.source == source }
            val cycle = sourceRules.firstNotNullOfOrNull { it.rule as? AppRule.UsageCycle }
            val daily = sourceRules.firstNotNullOfOrNull { it.rule as? AppRule.DailyAllowance }
            if (cycle == null && daily == null) continue

            val key = Key(packageName, source)
            var c = advance(counters[key] ?: UsageCounters(packageName, source), cycle, transitions)

            if (daily != null && source == RuleSource.PERSONAL) {
                val base = if (c.dailyEpochDay == today) c.dailyUsedMs else 0L
                c = c.copy(dailyUsedMs = base + durationMs, dailyEpochDay = today)
            }
            if (cycle != null && !c.inCooldown) {
                val used = c.cycleUsedMs + durationMs
                if (used >= cycle.usageAllowanceMs) {
                    c = startCooldown(c.copy(cycleUsedMs = cycle.usageAllowanceMs), cycle,
                        overshootMs = used - cycle.usageAllowanceMs)
                    transitions += CycleTransition.CooldownStarted(packageName, source)
                } else {
                    c = c.copy(cycleUsedMs = used)
                }
            }
            counters[key] = c
            dirty = true
        }
        return transitions
    }

    /**
     * Expires finished cooldowns (replenishing the allowance) for every package. Cheap; call on
     * each tick so replenishment happens even when the app is not opened.
     */
    @Synchronized
    fun tick(): List<CycleTransition> {
        val transitions = mutableListOf<CycleTransition>()
        counters.keys.toList().forEach { key ->
            val cycle = rulesByPackage[key.packageName].orEmpty()
                .filter { it.source == key.source }.firstNotNullOfOrNull { it.rule as? AppRule.UsageCycle }
            val before = counters.getValue(key)
            val after = advance(before, cycle, transitions)
            if (after != before) { counters[key] = after; dirty = true }
        }
        return transitions
    }

    private fun startCooldown(c: UsageCounters, cycle: AppRule.UsageCycle, overshootMs: Long): UsageCounters {
        // The threshold was crossed overshootMs ago (intervals are flushed at their end), so the
        // cooldown is anchored to the crossing point, not to "now".
        val crossedAtElapsed = clock.elapsedRealtimeMs() - overshootMs.coerceIn(0, cycle.cooldownMs)
        val crossedAtWall = trusted.nowWallMs() - overshootMs.coerceIn(0, cycle.cooldownMs)
        return c.copy(
            cooldownStartElapsedMs = crossedAtElapsed,
            cooldownEndElapsedMs = crossedAtElapsed + cycle.cooldownMs,
            cooldownEndWallMs = crossedAtWall + cycle.cooldownMs,
            cooldownBootCount = clock.bootCount()
        )
    }

    /** Rebases a cooldown recorded in a previous boot and expires it if due. */
    private fun advance(c: UsageCounters, cycle: AppRule.UsageCycle?, out: MutableList<CycleTransition>): UsageCounters {
        val endElapsed = c.cooldownEndElapsedMs ?: return c
        val startElapsed = c.cooldownStartElapsedMs ?: endElapsed
        val nowElapsed = clock.elapsedRealtimeMs()
        var cur = c
        if (!trusted.isSameBoot(c.cooldownBootCount, startElapsed)) {
            // Different boot: the monotonic deadline is meaningless. Use the wall deadline, clamped
            // so a clock change can never make it longer than the configured cooldown.
            val maxMs = cycle?.let { it.cooldownMs + c.penaltyAddedMs } ?: (endElapsed - startElapsed)
            val remaining = ((c.cooldownEndWallMs ?: 0L) - trusted.nowWallMs()).coerceIn(0L, maxMs)
            cur = c.copy(
                cooldownStartElapsedMs = nowElapsed - (maxMs - remaining),
                cooldownEndElapsedMs = nowElapsed + remaining,
                cooldownBootCount = clock.bootCount()
            )
        }
        if (nowElapsed >= (cur.cooldownEndElapsedMs ?: Long.MAX_VALUE)) {
            out += CycleTransition.Replenished(c.packageName, c.source)
            return cur.copy(
                cycleUsedMs = 0L, cycleIndex = cur.cycleIndex + 1,
                cooldownStartElapsedMs = null, cooldownEndElapsedMs = null,
                cooldownEndWallMs = null, cooldownBootCount = null,
                penaltyAddedMs = 0L, penaltyAttempts = 0
            )
        }
        return cur
    }

    /**
     * One More Minute: a GENUINE reopening attempt (ReopenDetector) of [packageName] while its
     * personal usage cycle is cooling down. Extends the current deadline by [PenaltyConfig.stepMs]
     * (never restarts the cooldown; elapsed time keeps counting) up to [PenaltyConfig.capMs] per
     * cooldown. The caller persists immediately: the penalty and the new deadline are one row.
     */
    @Synchronized
    fun applyReopenPenalty(packageName: String, config: PenaltyConfig): PenaltyResult {
        val key = Key(packageName, RuleSource.PERSONAL)
        val cycle = rulesByPackage[packageName].orEmpty()
            .filter { it.source == RuleSource.PERSONAL }.firstNotNullOfOrNull { it.rule as? AppRule.UsageCycle }
            ?: return PenaltyResult.NotApplicable
        val before = counters[key] ?: return PenaltyResult.NotApplicable
        val c = advance(before, cycle, mutableListOf())
        if (!c.inCooldown) { if (c != before) { counters[key] = c; dirty = true }; return PenaltyResult.NotApplicable }
        val attempt = c.penaltyAttempts + 1
        val room = (config.capMs - c.penaltyAddedMs).coerceAtLeast(0L)
        val add = minOf(config.stepMs.coerceAtLeast(0L), room)
        val result: PenaltyResult
        val next = when {
            config.firstAttemptWarningOnly && attempt == 1 -> {
                result = PenaltyResult.Warning(attempt); c.copy(penaltyAttempts = attempt)
            }
            add <= 0L -> {
                result = PenaltyResult.AtCap(attempt, c.penaltyAddedMs); c.copy(penaltyAttempts = attempt)
            }
            else -> {
                val total = c.penaltyAddedMs + add
                result = PenaltyResult.Added(attempt, add, total, reachedCap = total >= config.capMs)
                c.copy(
                    penaltyAttempts = attempt, penaltyAddedMs = total,
                    cooldownEndElapsedMs = c.cooldownEndElapsedMs?.plus(add),
                    cooldownEndWallMs = c.cooldownEndWallMs?.plus(add)
                )
            }
        }
        counters[key] = next
        dirty = true
        return result
    }

    /** Current cooldown cycle number of the personal cycle, for arming One More Minute. */
    @Synchronized
    fun personalCycleIndex(packageName: String): Int? = counters[Key(packageName, RuleSource.PERSONAL)]?.cycleIndex

    // ── Evaluation ──────────────────────────────────────────────────────────────────────────

    /** Every engine-owned restriction currently blocking [packageName], unsorted. */
    @Synchronized
    fun blockCandidates(packageName: String): List<BlockCandidate> {
        val rules = rulesByPackage[packageName] ?: return emptyList()
        val out = mutableListOf<BlockCandidate>()
        val transitions = mutableListOf<CycleTransition>()
        val now = trusted.now()
        val nowWall = now.toInstant().toEpochMilli()
        val today = now.toLocalDate().toEpochDay()

        for (sr in rules) {
            when (val rule = sr.rule) {
                is AppRule.Schedule -> activeWindowEnd(rule.windows, now)?.let { end ->
                    out += BlockCandidate(BlockReason.PERSONAL_SCHEDULE, end)
                }
                is AppRule.DailyAllowance -> {
                    val c = counters[Key(packageName, sr.source)]
                    val used = if (c != null && c.dailyEpochDay == today) c.dailyUsedMs else 0L
                    if (used >= rule.allowanceMs) {
                        out += BlockCandidate(BlockReason.PERSONAL_DAILY_LIMIT, trusted.nextMidnightWallMs())
                    }
                }
                is AppRule.UsageCycle -> {
                    val key = Key(packageName, sr.source)
                    val c0 = counters[key] ?: continue
                    val c = advance(c0, rule, transitions)
                    if (c != c0) { counters[key] = c; dirty = true }
                    val end = c.cooldownEndElapsedMs
                    if (end != null) {
                        val remaining = (end - clock.elapsedRealtimeMs()).coerceAtLeast(0)
                        out += BlockCandidate(BlockReason.PERSONAL_CYCLE_COOLDOWN, nowWall + remaining)
                    }
                }
            }
        }
        return out
    }

    @Synchronized
    fun cycleProgress(packageName: String): List<CycleProgress> {
        val rules = rulesByPackage[packageName] ?: return emptyList()
        val nowWall = trusted.nowWallMs()
        return rules.mapNotNull { sr ->
            val cycle = sr.rule as? AppRule.UsageCycle ?: return@mapNotNull null
            val c = counters[Key(packageName, sr.source)] ?: UsageCounters(packageName, sr.source)
            val end = c.cooldownEndElapsedMs
            CycleProgress(
                source = sr.source,
                usedMs = c.cycleUsedMs,
                allowanceMs = cycle.usageAllowanceMs,
                inCooldown = end != null,
                cooldownEndsAtWallMs = end?.let { nowWall + (it - clock.elapsedRealtimeMs()).coerceAtLeast(0) },
                cycleIndex = c.cycleIndex
            )
        }
    }

    @Synchronized
    fun personalDailyUsedMs(packageName: String): Long? {
        val hasRule = rulesByPackage[packageName].orEmpty()
            .any { it.source == RuleSource.PERSONAL && it.rule is AppRule.DailyAllowance }
        if (!hasRule) return null
        val c = counters[Key(packageName, RuleSource.PERSONAL)] ?: return 0L
        return if (c.dailyEpochDay == trusted.today().toEpochDay()) c.dailyUsedMs else 0L
    }

    companion object {
        /**
         * Wall ms at which the window containing [now] ends, or null if [now] is in no window.
         * Overnight windows (end < start) belong to the day they start on.
         */
        fun activeWindowEnd(windows: List<ScheduleWindow>, now: ZonedDateTime): Long? {
            val minute = now.hour * 60 + now.minute
            val today: DayOfWeek = now.dayOfWeek
            val yesterday: DayOfWeek = today.minus(1)
            val midnight = now.toLocalDate().atStartOfDay(now.zone)
            var latestEnd: Long? = null
            for (w in windows) {
                val end: ZonedDateTime? = if (w.startMinute < w.endMinute) {
                    if (today in w.days && minute >= w.startMinute && minute < w.endMinute)
                        midnight.plusMinutes(w.endMinute.toLong()) else null
                } else {
                    when {
                        today in w.days && minute >= w.startMinute ->
                            midnight.plusDays(1).plusMinutes(w.endMinute.toLong())
                        yesterday in w.days && minute < w.endMinute ->
                            midnight.plusMinutes(w.endMinute.toLong())
                        else -> null
                    }
                }
                val endMs = end?.toInstant()?.toEpochMilli() ?: continue
                if (latestEnd == null || endMs > latestEnd) latestEnd = endMs
            }
            return latestEnd
        }
    }
}
