package com.scrollguard.ui.sleep

import android.content.Context
import android.text.format.DateFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * UI-facing contract for Sleep Mode Personal Edition.
 *
 * NOTE (Agent Coordination):
 * This file defines ONLY the UI state model and lightweight local preference persistence
 * so Antigravity's Sleep Mode screens work end-to-end immediately without creating any
 * competing blocking engine, AccessibilityService logic, or timer loop.
 *
 * When Claude Code ships the authoritative backend Sleep Mode enforcement & Free Time Wallet
 * engine, bind [SleepDataSourceProvider.active] to the backend implementation and keep every
 * Activity/View unchanged. See docs/agent-coordination/SLEEP_UI_CONTRACT.md.
 */
data class SleepScheduleConfig(
    val enabled: Boolean = false,
    val bedtimeMinutes: Int = 23 * 60,     // 11:00 PM
    val wakeMinutes: Int = 7 * 60,         // 7:00 AM
    val activeDays: Set<Int> = setOf(1, 2, 3, 4, 5, 6, 7), // ISO DayOfWeek 1=Mon..7=Sun
    val freeTimeAllowanceMin: Int = 10,    // 0..120
    val bedtimeReminderMinBefore: Int = 15, // 0=Off, 5, 10, 15, 30
    val morningProtectionMin: Int = 0,     // 0=Off, 5, 15, 30, 45, 60
    val extraAllowedPackages: Set<String> = emptySet(),
    val onboardingSeen: Boolean = false
) {
    val isOvernight: Boolean get() = wakeMinutes <= bedtimeMinutes

    fun durationMinutes(): Int {
        val raw = if (wakeMinutes > bedtimeMinutes) {
            wakeMinutes - bedtimeMinutes
        } else {
            (24 * 60 - bedtimeMinutes) + wakeMinutes
        }
        return raw.coerceIn(0, 24 * 60)
    }

    fun isValid(): Boolean = activeDays.isNotEmpty() && durationMinutes() >= 30 && bedtimeMinutes != wakeMinutes

    fun effectiveUnblockMinutes(): Int = (wakeMinutes + morningProtectionMin) % (24 * 60)
}

enum class MorningReportDataStatus {
    RECORDED,
    NO_DATA,
    ZERO_ALLOWANCE,
    PARTIAL_COVERAGE,
    EARLY_EXIT,
    SCHEDULE_DISABLED
}

data class SleepMorningReport(
    val status: MorningReportDataStatus = MorningReportDataStatus.NO_DATA,
    val bedtimeMinutes: Int = 23 * 60,
    val wakeMinutes: Int = 7 * 60,
    val allowanceMinutes: Int = 0,
    val usedMinutes: Int = 0,
    val recordedAtWallMs: Long = 0L,
    val reopenAttempts: Int = 0
) {
    val unusedMinutes: Int get() = (allowanceMinutes - usedMinutes).coerceAtLeast(0)
    val usedPercent: Int
        get() = if (allowanceMinutes <= 0) 0 else ((usedMinutes * 100f) / allowanceMinutes).toInt().coerceIn(0, 100)
}

data class SleepActiveSession(
    val active: Boolean = false,
    val endsAtMinutesOfDay: Int = 7 * 60,
    val allowanceMinutes: Int = 10,
    val usedMinutes: Int = 0,
    val remainingUnblockMs: Long = 0L
) {
    val remainingMinutes: Int get() = (allowanceMinutes - usedMinutes).coerceAtLeast(0)
    val exhausted: Boolean get() = active && remainingMinutes <= 0
}

object SleepTimeFormatter {
    fun formatMinutes(context: Context, minutesOfDay: Int): String {
        val safe = ((minutesOfDay % 1440) + 1440) % 1440
        val time = LocalTime.of(safe / 60, safe % 60)
        val pattern = if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a"
        return time.format(DateTimeFormatter.ofPattern(pattern, Locale.getDefault()))
    }

    fun formatDuration(durationMinutes: Int): String {
        val h = durationMinutes / 60
        val m = durationMinutes % 60
        return when {
            h > 0 && m > 0 -> "${h}h ${m}m"
            h > 0 -> if (h == 1) "1 hour" else "$h hours"
            else -> "$m min"
        }
    }

    fun dayShortLabel(isoDay: Int): String = when (isoDay) {
        1 -> "M"
        2 -> "T"
        3 -> "W"
        4 -> "T"
        5 -> "F"
        6 -> "S"
        7 -> "S"
        else -> ""
    }

    fun dayFullLabel(isoDay: Int): String =
        DayOfWeek.of(isoDay.coerceIn(1, 7)).getDisplayName(java.time.format.TextStyle.FULL, Locale.getDefault())

    fun presetLabel(days: Set<Int>): String = when {
        days.size == 7 -> "Every day"
        days == setOf(1, 2, 3, 4, 5) -> "Weekdays"
        days == setOf(6, 7) -> "Weekends"
        days.isEmpty() -> "No days selected"
        else -> days.sorted().joinToString(", ") {
            DayOfWeek.of(it).getDisplayName(java.time.format.TextStyle.SHORT, Locale.getDefault())
        }
    }
}

/**
 * Local UI preference store for Sleep Mode settings until Claude Code attaches the authoritative
 * backend repository. Stores only the user's own local settings on this device.
 */
object SleepPreferencesStore {
    private const val PREFS = "minutemine_sleep_ui_prefs"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_BEDTIME = "bedtime_min"
    private const val KEY_WAKE = "wake_min"
    private const val KEY_DAYS = "active_days"
    private const val KEY_FREE_MIN = "free_time_min"
    private const val KEY_REMINDER = "reminder_min_before"
    private const val KEY_MORNING_PROT = "morning_protection_min"
    private const val KEY_EXTRA_APPS = "extra_allowed_pkgs"
    private const val KEY_ONBOARDING = "onboarding_seen"

    // Optional real report slots written ONLY by authoritative backend (never fabricated!)
    private const val KEY_REPORT_STATUS = "report_status"
    private const val KEY_REPORT_USED = "report_used_min"
    private const val KEY_REPORT_ALLOW = "report_allowance_min"
    private const val KEY_REPORT_BED = "report_bed_min"
    private const val KEY_REPORT_WAKE = "report_wake_min"
    private const val KEY_REPORT_TS = "report_ts"
    private const val KEY_REPORT_ATTEMPTS = "report_attempts"

    const val MIN_FREE_TIME = 0
    const val MAX_FREE_TIME = 60

    fun load(context: Context): SleepScheduleConfig {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val dayStr = p.getString(KEY_DAYS, "1,2,3,4,5,6,7") ?: "1,2,3,4,5,6,7"
        val days = dayStr.split(",")
            .mapNotNull { it.trim().toIntOrNull() }
            .filter { it in 1..7 }
            .toSet()
        val extra = p.getStringSet(KEY_EXTRA_APPS, emptySet())?.toSet() ?: emptySet()
        return SleepScheduleConfig(
            enabled = p.getBoolean(KEY_ENABLED, false),
            bedtimeMinutes = p.getInt(KEY_BEDTIME, 23 * 60).coerceIn(0, 1439),
            wakeMinutes = p.getInt(KEY_WAKE, 7 * 60).coerceIn(0, 1439),
            activeDays = days,
            freeTimeAllowanceMin = p.getInt(KEY_FREE_MIN, 10).coerceIn(MIN_FREE_TIME, MAX_FREE_TIME),
            bedtimeReminderMinBefore = p.getInt(KEY_REMINDER, 15),
            morningProtectionMin = p.getInt(KEY_MORNING_PROT, 0),
            extraAllowedPackages = extra,
            onboardingSeen = p.getBoolean(KEY_ONBOARDING, false)
        )
    }

    fun save(context: Context, config: SleepScheduleConfig): Boolean {
        if (!config.isValid()) return false
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, config.enabled)
            .putInt(KEY_BEDTIME, config.bedtimeMinutes)
            .putInt(KEY_WAKE, config.wakeMinutes)
            .putString(KEY_DAYS, config.activeDays.sorted().joinToString(","))
            .putInt(KEY_FREE_MIN, config.freeTimeAllowanceMin.coerceIn(MIN_FREE_TIME, MAX_FREE_TIME))
            .putInt(KEY_REMINDER, config.bedtimeReminderMinBefore)
            .putInt(KEY_MORNING_PROT, config.morningProtectionMin)
            .putStringSet(KEY_EXTRA_APPS, config.extraAllowedPackages)
            .putBoolean(KEY_ONBOARDING, config.onboardingSeen)
            .commit()
    }

    fun setOnboardingSeen(context: Context, seen: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ONBOARDING, seen)
            .apply()
    }

    fun loadLastReport(context: Context): SleepMorningReport {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val cfg = load(context)
        val statusName = p.getString(KEY_REPORT_STATUS, null)
        if (statusName == null) {
            return SleepMorningReport(
                status = if (!cfg.enabled) MorningReportDataStatus.SCHEDULE_DISABLED
                else if (cfg.freeTimeAllowanceMin == 0) MorningReportDataStatus.ZERO_ALLOWANCE
                else MorningReportDataStatus.NO_DATA,
                bedtimeMinutes = cfg.bedtimeMinutes,
                wakeMinutes = cfg.wakeMinutes,
                allowanceMinutes = cfg.freeTimeAllowanceMin,
                usedMinutes = 0,
                recordedAtWallMs = 0L
            )
        }
        val status = runCatching { MorningReportDataStatus.valueOf(statusName) }
            .getOrDefault(MorningReportDataStatus.NO_DATA)
        return SleepMorningReport(
            status = status,
            bedtimeMinutes = p.getInt(KEY_REPORT_BED, cfg.bedtimeMinutes),
            wakeMinutes = p.getInt(KEY_REPORT_WAKE, cfg.wakeMinutes),
            allowanceMinutes = p.getInt(KEY_REPORT_ALLOW, cfg.freeTimeAllowanceMin),
            usedMinutes = p.getInt(KEY_REPORT_USED, 0),
            recordedAtWallMs = p.getLong(KEY_REPORT_TS, 0L),
            reopenAttempts = p.getInt(KEY_REPORT_ATTEMPTS, 0).coerceAtLeast(0)
        )
    }

    /** True only when the current local wall-clock time falls inside an active scheduled window. */
    fun isWithinScheduleWindow(cfg: SleepScheduleConfig, now: LocalTime = LocalTime.now(), today: LocalDate = LocalDate.now()): Boolean {
        if (!cfg.enabled || cfg.activeDays.isEmpty()) return false
        val nowMin = now.hour * 60 + now.minute
        val todayIso = today.dayOfWeek.value
        val yesterdayIso = today.minusDays(1).dayOfWeek.value
        return if (cfg.isOvernight) {
            (nowMin >= cfg.bedtimeMinutes && todayIso in cfg.activeDays) ||
                (nowMin < cfg.wakeMinutes && yesterdayIso in cfg.activeDays)
        } else {
            todayIso in cfg.activeDays && nowMin in cfg.bedtimeMinutes until cfg.wakeMinutes
        }
    }
}
