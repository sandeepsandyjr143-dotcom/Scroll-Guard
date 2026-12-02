package com.scrollguard.reporting

/**
 * Parent-side reporting model (stable contract for the UI layer). Built only from what the child
 * actually reported — never estimated. Periods are returned with their real coverage so the UI
 * can show "based on 4 of 7 days" or an insufficient-data state instead of a fabricated total.
 */
data class ChildUsageReport(
    val rows: List<Row>,
    /** Child's epoch day the "today" figures belong to; null if the child never reported. */
    val childDay: Long?,
    /** Server time of the child's last successful status push (ms), null if never. */
    val lastSyncMs: Long?,
    /** True when the last sync is older than [STALE_AFTER_MS] — show figures as possibly outdated. */
    val stale: Boolean,
    val yesterday: Period,
    val last7Days: Period,
    val last30Days: Period
) {
    enum class Status { ALLOWED, LIMIT_REACHED, BLOCKED_BY_PARENT, RULE_OFF }

    data class Row(
        val packageName: String,
        val label: String,
        val todaySeconds: Long,
        /** Effective daily limit incl. today's approved extra time; null = no daily cap. */
        val limitSeconds: Long?,
        val remainingSeconds: Long?,
        val status: Status
    )

    /** Totals over [requestedDays] days ending at the child's day (inclusive for multi-day). */
    data class Period(
        val requestedDays: Int,
        val coveredDays: Int,
        val secondsByPackage: Map<String, Long>
    ) {
        val complete: Boolean get() = coveredDays == requestedDays
        val hasData: Boolean get() = coveredDays > 0
    }

    data class AppPolicy(
        val packageName: String,
        val label: String,
        val enabled: Boolean,
        val dailyLimitEnabled: Boolean,
        val allowanceSeconds: Long,
        val bonusSeconds: Long,
        val bonusEpochDay: Long,
        val blockNow: Boolean
    )

    companion object {
        const val STALE_AFTER_MS = 30 * 60_000L

        fun build(
            policies: List<AppPolicy>,
            consumedToday: Map<String, Long>,
            childDay: Long?,
            history: Map<Long, Map<String, Long>>,
            lastSyncMs: Long?,
            nowMs: Long
        ): ChildUsageReport {
            val rows = policies.map { p ->
                val today = if (childDay != null) consumedToday[p.packageName] ?: 0L else 0L
                val bonus = if (childDay != null && p.bonusEpochDay == childDay) p.bonusSeconds else 0L
                val limit = if (p.dailyLimitEnabled) p.allowanceSeconds + bonus else null
                val remaining = limit?.let { (it - today).coerceAtLeast(0L) }
                val status = when {
                    !p.enabled -> Status.RULE_OFF
                    p.blockNow -> Status.BLOCKED_BY_PARENT
                    remaining == 0L -> Status.LIMIT_REACHED
                    else -> Status.ALLOWED
                }
                Row(p.packageName, p.label, today, limit, remaining, status)
            }.sortedByDescending { it.todaySeconds }

            fun period(days: Int, includeToday: Boolean): Period {
                if (childDay == null) return Period(days, 0, emptyMap())
                val range = if (includeToday) (childDay - days + 1)..childDay else (childDay - days)..(childDay - 1)
                val totals = HashMap<String, Long>()
                var covered = 0
                for (d in range) {
                    val dayMap = if (d == childDay) consumedToday else history[d] ?: continue
                    covered++
                    dayMap.forEach { (pkg, s) -> totals[pkg] = (totals[pkg] ?: 0L) + s }
                }
                return Period(days, covered, totals)
            }

            return ChildUsageReport(
                rows = rows,
                childDay = childDay,
                lastSyncMs = lastSyncMs,
                stale = lastSyncMs == null || nowMs - lastSyncMs > STALE_AFTER_MS,
                yesterday = period(1, includeToday = false),
                last7Days = period(7, includeToday = true),
                last30Days = period(30, includeToday = true)
            )
        }
    }
}
