package com.scrollguard.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class AnalyticsCalculatorTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 12, 2)
    private fun at(d: LocalDate) = d.atStartOfDay(zone).plusHours(12).toInstant().toEpochMilli()

    @Test fun noRecords_noScore() {
        val s = AnalyticsCalculator.summarize(emptyList(), today, 7, zone)
        assertNull(s.consistencyPercent)
        assertEquals(0, s.cyclesCompleted)
    }

    @Test fun recordsWithZeroCompletedCycles_scoreZeroNotSeventy() {
        val s = AnalyticsCalculator.summarize(listOf(AnalyticsCalculator.DayRecord(at(today), 120, 0)), today, 7, zone)
        assertEquals(0, s.consistencyPercent)
    }

    @Test fun consistencyCountsOnlyObservedDays() {
        val recs = listOf(
            AnalyticsCalculator.DayRecord(at(today.minusDays(3)), 600, 2),
            AnalyticsCalculator.DayRecord(at(today.minusDays(1)), 300, 1),
            AnalyticsCalculator.DayRecord(at(today.minusDays(20)), 900, 5) // outside the window
        )
        val s = AnalyticsCalculator.summarize(recs, today, 7, zone)
        assertEquals(4, s.observedDays)       // first record 3 days ago → 4 days observed
        assertEquals(2, s.activeDays)
        assertEquals(50, s.consistencyPercent)
        assertEquals(900L, s.lockedSeconds)
        assertEquals(3, s.cyclesCompleted)
    }
}
