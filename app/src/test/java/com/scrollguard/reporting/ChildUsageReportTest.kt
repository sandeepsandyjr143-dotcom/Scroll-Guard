package com.scrollguard.reporting

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChildUsageReportTest {
    private val ig = "com.instagram.android"
    private val yt = "com.google.android.youtube"
    private val day = 20_000L
    private val now = 1_000_000_000L

    private fun policy(pkg: String, allowanceMin: Long = 60, daily: Boolean = true, enabled: Boolean = true,
                       blockNow: Boolean = false, bonusMin: Long = 0, bonusDay: Long = 0) =
        ChildUsageReport.AppPolicy(pkg, pkg, enabled, daily, allowanceMin * 60, bonusMin * 60, bonusDay, blockNow)

    @Test fun todayLimitRemainingAndStatus() {
        val r = ChildUsageReport.build(
            listOf(policy(ig, 30), policy(yt, 60, bonusMin = 15, bonusDay = day)),
            consumedToday = mapOf(ig to 30 * 60L, yt to 20 * 60L), childDay = day,
            history = emptyMap(), lastSyncMs = now - 60_000, nowMs = now
        )
        val igRow = r.rows.first { it.packageName == ig }
        assertEquals(0L, igRow.remainingSeconds)
        assertEquals(ChildUsageReport.Status.LIMIT_REACHED, igRow.status)
        val ytRow = r.rows.first { it.packageName == yt }
        assertEquals(75 * 60L, ytRow.limitSeconds) // today's approved extra time included
        assertEquals(55 * 60L, ytRow.remainingSeconds)
        assertFalse(r.stale)
    }

    @Test fun bonusFromAnotherDayIsIgnored_blockNowAndRuleOffStatuses() {
        val r = ChildUsageReport.build(
            listOf(policy(ig, 30, bonusMin = 60, bonusDay = day - 1), policy(yt, blockNow = true),
                policy("a.b", enabled = false)),
            mapOf(ig to 0L), day, emptyMap(), now, now
        )
        assertEquals(30 * 60L, r.rows.first { it.packageName == ig }.limitSeconds)
        assertEquals(ChildUsageReport.Status.BLOCKED_BY_PARENT, r.rows.first { it.packageName == yt }.status)
        assertEquals(ChildUsageReport.Status.RULE_OFF, r.rows.first { it.packageName == "a.b" }.status)
    }

    @Test fun periodsReportRealCoverageOnly() {
        val history = mapOf(day - 1 to mapOf(ig to 600L), day - 3 to mapOf(ig to 300L))
        val r = ChildUsageReport.build(listOf(policy(ig)), mapOf(ig to 100L), day, history, now, now)
        assertTrue(r.yesterday.complete)
        assertEquals(600L, r.yesterday.secondsByPackage[ig])
        assertEquals(3, r.last7Days.coveredDays) // today + two recorded days, not 7
        assertFalse(r.last7Days.complete)
        assertEquals(1000L, r.last7Days.secondsByPackage[ig])
    }

    @Test fun neverSynced_isStaleWithNoInventedNumbers() {
        val r = ChildUsageReport.build(listOf(policy(ig)), emptyMap(), null, emptyMap(), null, now)
        assertTrue(r.stale)
        assertNull(r.childDay)
        assertFalse(r.last30Days.hasData)
        assertEquals(0L, r.rows.single().todaySeconds)
    }
}
