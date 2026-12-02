package com.scrollguard.analytics

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Focus analytics computed only from stored records (no defaults, no mock values).
 *
 * Score definition ("consistency"): the share of days, from the first recorded day in the window
 * up to today, on which at least one Focus lock cycle completed. Null — shown as "no data yet" —
 * when there is nothing recorded in the window. Replaces the old formula
 * `if (no records) 70 else 70 + 4 × cycles`, which displayed 70 % with zero completed cycles.
 *
 * "lockedSeconds" is time spent in Focus lock phases. It is NOT presented as "time saved": what
 * the user would otherwise have done in that time is not measured.
 */
object AnalyticsCalculator {

    data class DayRecord(val dateMs: Long, val lockedSeconds: Long, val cyclesCompleted: Int)

    data class Summary(
        val days: Int,
        val lockedSeconds: Long,
        val cyclesCompleted: Int,
        val activeDays: Int,
        val observedDays: Int,
        /** 0..100, or null when the window has no data. */
        val consistencyPercent: Int?
    )

    fun summarize(records: List<DayRecord>, today: LocalDate, days: Int, zone: ZoneId): Summary {
        val from = today.minusDays((days - 1).toLong())
        val inWindow = records.filter {
            val d = Instant.ofEpochMilli(it.dateMs).atZone(zone).toLocalDate()
            !d.isBefore(from) && !d.isAfter(today)
        }
        if (inWindow.isEmpty()) return Summary(days, 0, 0, 0, 0, null)
        val byDay = inWindow.groupBy { Instant.ofEpochMilli(it.dateMs).atZone(zone).toLocalDate() }
        val first = byDay.keys.min()
        val observed = (today.toEpochDay() - first.toEpochDay() + 1).toInt().coerceIn(1, days)
        val active = byDay.count { (_, rs) -> rs.sumOf { it.cyclesCompleted } > 0 }
        return Summary(
            days = days,
            lockedSeconds = inWindow.sumOf { it.lockedSeconds },
            cyclesCompleted = inWindow.sumOf { it.cyclesCompleted },
            activeDays = active,
            observedDays = observed,
            consistencyPercent = (active * 100 + observed / 2) / observed
        )
    }
}
