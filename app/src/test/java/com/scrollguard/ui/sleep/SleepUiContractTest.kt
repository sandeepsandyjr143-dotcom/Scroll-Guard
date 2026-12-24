package com.scrollguard.ui.sleep

import com.scrollguard.ui.promise.PersonalPromiseStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SleepUiContractTest {

    @Test
    fun overnightDurationAndValidation() {
        val cfg = SleepScheduleConfig(
            enabled = true,
            bedtimeMinutes = 23 * 60,
            wakeMinutes = 7 * 60,
            activeDays = setOf(1, 2, 3, 4, 5, 6, 7),
            morningProtectionMin = 30
        )
        assertTrue(cfg.isOvernight)
        assertEquals(8 * 60, cfg.durationMinutes())
        assertTrue(cfg.isValid())
        assertEquals(7 * 60 + 30, cfg.effectiveUnblockMinutes())
    }

    @Test
    fun invalidSchedulesRejected() {
        assertFalse(SleepScheduleConfig(bedtimeMinutes = 23 * 60, wakeMinutes = 23 * 60).isValid())
        assertFalse(SleepScheduleConfig(activeDays = emptySet()).isValid())
        assertFalse(SleepScheduleConfig(bedtimeMinutes = 23 * 60, wakeMinutes = 23 * 60 + 15).isValid())
    }

    @Test
    fun scheduleWindowRespectsOvernightDays() {
        val weekdays = SleepScheduleConfig(
            enabled = true,
            bedtimeMinutes = 23 * 60,
            wakeMinutes = 7 * 60,
            activeDays = setOf(1, 2, 3, 4, 5)
        )
        // Monday 23:30 -> inside
        assertTrue(SleepPreferencesStore.isWithinScheduleWindow(weekdays, LocalTime.of(23, 30), LocalDate.of(2026, 12, 21)))
        // Saturday 06:30 (Friday night spillover) -> inside
        assertTrue(SleepPreferencesStore.isWithinScheduleWindow(weekdays, LocalTime.of(6, 30), LocalDate.of(2026, 12, 26)))
        // Saturday 23:30 -> outside (Saturday not selected)
        assertFalse(SleepPreferencesStore.isWithinScheduleWindow(weekdays, LocalTime.of(23, 30), LocalDate.of(2026, 12, 26)))
        // Sunday 06:30 -> outside (Saturday night not selected)
        assertFalse(SleepPreferencesStore.isWithinScheduleWindow(weekdays, LocalTime.of(6, 30), LocalDate.of(2026, 12, 27)))
    }

    @Test
    fun preferencesPersistAndHonestEmptyReport() {
        val ctx = RuntimeEnvironment.getApplication()
        val cfg = SleepScheduleConfig(
            enabled = true,
            bedtimeMinutes = 22 * 60 + 30,
            wakeMinutes = 6 * 60 + 45,
            activeDays = setOf(1, 2, 3, 4, 5),
            freeTimeAllowanceMin = 12,
            bedtimeReminderMinBefore = 30,
            morningProtectionMin = 15,
            extraAllowedPackages = setOf("com.example.bank")
        )
        assertTrue(SleepPreferencesStore.save(ctx, cfg))
        val loaded = SleepPreferencesStore.load(ctx)
        assertEquals(cfg.bedtimeMinutes, loaded.bedtimeMinutes)
        assertEquals(cfg.wakeMinutes, loaded.wakeMinutes)
        assertEquals(12, loaded.freeTimeAllowanceMin)
        assertEquals(30, loaded.bedtimeReminderMinBefore)
        assertEquals(15, loaded.morningProtectionMin)
        assertEquals(setOf("com.example.bank"), loaded.extraAllowedPackages)

        val report = SleepPreferencesStore.loadLastReport(ctx)
        assertEquals(MorningReportDataStatus.NO_DATA, report.status)
    }

    @Test
    fun personalPromiseSaveAndClear() {
        val ctx = RuntimeEnvironment.getApplication()
        assertNull(PersonalPromiseStore.get(ctx))
        assertTrue(PersonalPromiseStore.save(ctx, "I want to stay focused for my family."))
        assertEquals("I want to stay focused for my family.", PersonalPromiseStore.get(ctx))
        assertTrue(PersonalPromiseStore.clear(ctx))
        assertNull(PersonalPromiseStore.get(ctx))
    }

    @Test
    fun reportPercentagesClampSafely() {
        val r = SleepMorningReport(
            status = MorningReportDataStatus.RECORDED,
            allowanceMinutes = 10,
            usedMinutes = 2
        )
        assertEquals(20, r.usedPercent)
        assertEquals(8, r.unusedMinutes)

        val zero = SleepMorningReport(
            status = MorningReportDataStatus.ZERO_ALLOWANCE,
            allowanceMinutes = 0,
            usedMinutes = 0
        )
        assertEquals(0, zero.usedPercent)
        assertEquals(0, zero.unusedMinutes)
    }

    @Test
    fun reportAttemptsLoadedFromPrefs() {
        val ctx = RuntimeEnvironment.getApplication()
        ctx.getSharedPreferences("minutemine_sleep_ui_prefs", android.content.Context.MODE_PRIVATE).edit()
            .putString("report_status", "RECORDED")
            .putInt("report_allowance_min", 10)
            .putInt("report_used_min", 2)
            .putInt("report_attempts", 3)
            .putLong("report_ts", 123456L)
            .commit()
        val report = SleepPreferencesStore.loadLastReport(ctx)
        assertEquals(MorningReportDataStatus.RECORDED, report.status)
        assertEquals(3, report.reopenAttempts)
        assertEquals(20, report.usedPercent)
    }
}
