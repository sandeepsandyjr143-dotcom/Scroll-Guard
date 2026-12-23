package com.scrollguard.notify

import com.scrollguard.engine.sleep.SleepSchedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class NotificationPolicyTest {
    private val z = ZoneId.of("UTC")
    private fun at(s: String) = LocalDateTime.parse(s).atZone(z)
    private fun ms(s: String) = at(s).toInstant().toEpochMilli()

    @Test fun defaultIsOnePerDay() {
        assertTrue(NotificationPolicy.mayPost(emptyList(), at("2026-03-02T10:00"), false, false))
        assertFalse(NotificationPolicy.mayPost(listOf(ms("2026-03-02T10:00")), at("2026-03-02T19:00"), false, false))
        assertTrue(NotificationPolicy.mayPost(listOf(ms("2026-03-01T10:00")), at("2026-03-02T10:01"), false, false))
    }

    @Test fun absoluteMaxTwoAndEightHoursApart() {
        val one = listOf(ms("2026-03-02T09:00"))
        assertFalse(NotificationPolicy.mayPost(one, at("2026-03-02T16:59"), false, false, perDay = 2))
        assertTrue(NotificationPolicy.mayPost(one, at("2026-03-02T17:00"), false, false, perDay = 2))
        val two = one + ms("2026-03-02T17:00")
        assertFalse(NotificationPolicy.mayPost(two, at("2026-03-02T20:59"), false, false, perDay = 5)) // clamped to 2
    }

    @Test fun quietHoursSleepAndKeepQuiet() {
        assertFalse(NotificationPolicy.mayPost(emptyList(), at("2026-03-02T21:00"), false, false))
        assertFalse(NotificationPolicy.mayPost(emptyList(), at("2026-03-02T07:59"), false, false))
        assertTrue(NotificationPolicy.mayPost(emptyList(), at("2026-03-02T08:00"), false, false))
        assertFalse(NotificationPolicy.mayPost(emptyList(), at("2026-03-02T12:00"), inSleep = true, keepQuiet = false))
        assertFalse(NotificationPolicy.mayPost(emptyList(), at("2026-03-02T12:00"), inSleep = false, keepQuiet = true))
    }

    @Test fun clockMovedBackStaysConservative() {
        // An entry "in the future" (clock set back) still counts against today's budget.
        assertFalse(NotificationPolicy.mayPost(listOf(ms("2026-03-02T15:00")), at("2026-03-02T12:00"), false, false))
    }

    @Test fun trustMessagesMakeNoUnverifiableClaims() {
        val banned = listOf("encrypt", "e2e", "end-to-end", "guarantee", "100%", "never collect", "zero data", "sleep better", "healthier")
        TrustMessages.ALL.forEach { m -> banned.forEach { b -> assertFalse("$b in: $m", m.lowercase().contains(b)) } }
        assertEquals(TrustMessages.ALL.size, TrustMessages.ALL.toSet().size)
    }

    // ---- bedtime reminder ----
    private val on = SleepSchedule(enabled = true)

    @Test fun bedtimeReminderFifteenMinutesBefore() {
        val r = BedtimeReminder.nextReminder(on, ms("2026-03-02T12:00"), z)!!
        assertEquals("2026-03-02@1380", r.first)
        assertEquals(ms("2026-03-02T22:45"), r.second)
    }

    @Test fun passedReminderMovesToNextNight_noDuplicateForTonight() {
        val r = BedtimeReminder.nextReminder(on, ms("2026-03-02T22:50"), z)!!
        assertEquals("2026-03-03@1380", r.first)
    }

    @Test fun disabledOrOffMeansNoAlarm() {
        assertNull(BedtimeReminder.nextReminder(SleepSchedule(), ms("2026-03-02T12:00"), z))
        assertNull(BedtimeReminder.nextReminder(on.copy(bedtimeReminderMinutes = 0), ms("2026-03-02T12:00"), z))
    }
}
