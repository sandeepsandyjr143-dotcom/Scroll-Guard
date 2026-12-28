package com.scrollguard.sleep

import com.scrollguard.ui.sleep.SleepScheduleConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Hardening brief §8: one Sleep weakening gate. */
class SleepSettingsGateTest {
    private val base = SleepScheduleConfig(enabled = true, bedtimeMinutes = 23 * 60, wakeMinutes = 7 * 60,
        activeDays = setOf(1, 2, 3, 4, 5, 6, 7), freeTimeAllowanceMin = 10, bedtimeReminderMinBefore = 15,
        morningProtectionMin = 30, extraAllowedPackages = setOf("com.spotify.music"))
    private fun w(c: SleepScheduleConfig) = SleepSettingsGate.weakens(base, c)

    @Test fun weakeningChanges() {
        assertTrue("off", w(base.copy(enabled = false)))
        assertTrue("earlier wake-up", w(base.copy(wakeMinutes = 6 * 60 + 30)))
        assertTrue("later bedtime (shorter schedule)", w(base.copy(bedtimeMinutes = 23 * 60 + 30)))
        assertTrue("removed day", w(base.copy(activeDays = setOf(1, 2, 3, 4, 5))))
        assertTrue("more free time", w(base.copy(freeTimeAllowanceMin = 11)))
        assertTrue("more allowed apps", w(base.copy(extraAllowedPackages = setOf("com.spotify.music", "com.whatsapp"))))
        assertTrue("less morning protection", w(base.copy(morningProtectionMin = 15)))
        assertTrue("moved window", w(base.copy(bedtimeMinutes = 0, wakeMinutes = 8 * 60)))
    }

    @Test fun tighteningOrNeutralChangesAreFree() {
        assertFalse("same", w(base))
        assertFalse("earlier bedtime", w(base.copy(bedtimeMinutes = 22 * 60)))
        assertFalse("later wake-up", w(base.copy(wakeMinutes = 8 * 60)))
        assertFalse("less free time", w(base.copy(freeTimeAllowanceMin = 0)))
        assertFalse("fewer allowed apps", w(base.copy(extraAllowedPackages = emptySet())))
        assertFalse("more morning protection", w(base.copy(morningProtectionMin = 60)))
        assertFalse("reminder change", w(base.copy(bedtimeReminderMinBefore = 0)))
        assertFalse("onboarding flag", w(base.copy(onboardingSeen = true)))
    }

    @Test fun nothingWeakensWhenSleepWasOff() {
        val off = base.copy(enabled = false)
        assertFalse(SleepSettingsGate.weakens(off, off.copy(freeTimeAllowanceMin = 60, wakeMinutes = 5 * 60)))
    }

    @Test fun overnightWrapsAcrossSundayToMonday() {
        val sundayOnly = base.copy(activeDays = setOf(7))
        val m = SleepSettingsGate.protectedMinutes(sundayOnly)
        assertTrue("Sun 23:30", m[6 * 1440 + 23 * 60 + 30])
        assertTrue("Mon 06:59 (wrapped)", m[6 * 60 + 59])
        assertFalse("Mon 07:00", m[7 * 60])
        assertEquals(8 * 60, m.cardinality())
    }

    @Test fun codecRoundTripAndFingerprint() {
        val c = base.copy(extraAllowedPackages = setOf("a.b", "c|d~e"))
        assertEquals(c, SleepSettingsGate.decode(SleepSettingsGate.encode(c)))
        assertEquals(SleepSettingsGate.fingerprint(base), SleepSettingsGate.fingerprint(base.copy(bedtimeReminderMinBefore = 5)))
        assertNotEquals(SleepSettingsGate.fingerprint(base), SleepSettingsGate.fingerprint(base.copy(freeTimeAllowanceMin = 9)))
        assertEquals(null, SleepSettingsGate.decode("garbage"))
    }

    /** P5: a verified apply re-run after a process death finishes instead of reporting Stale. */
    @Test fun applyDecisionIsIdempotent() {
        val weaker = base.copy(freeTimeAllowanceMin = base.freeTimeAllowanceMin + 10)
        val fp = SleepSettingsGate.fingerprint(base)
        assertEquals(SleepSettingsGate.ApplyDecision.APPLY, SleepSettingsGate.applyDecision(base, weaker, fp))
        assertEquals(SleepSettingsGate.ApplyDecision.ALREADY_APPLIED, SleepSettingsGate.applyDecision(weaker, weaker, fp))
        val other = base.copy(bedtimeMinutes = 22 * 60)
        assertEquals(SleepSettingsGate.ApplyDecision.STALE, SleepSettingsGate.applyDecision(other, weaker, fp))
    }
}
