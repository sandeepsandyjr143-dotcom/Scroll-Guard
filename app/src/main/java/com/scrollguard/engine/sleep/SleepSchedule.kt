package com.scrollguard.engine.sleep

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZonedDateTime

/**
 * Smart Sleep Mode configuration (docs/architecture/SLEEP_MODE.md). Pure data, no Android.
 *
 * A window belongs to the day it STARTS on: "Mon 23:00 → 07:00" is Monday's window even though
 * most of it is on Tuesday. Weekdays and weekend days can have different times.
 */
data class SleepSchedule(
    val enabled: Boolean = false,
    /** Minutes from local midnight, 0..1439. */
    val startMinute: Int = 23 * 60,
    val endMinute: Int = 7 * 60,
    /** Days whose evening starts a window. Default: every day. */
    val days: Set<DayOfWeek> = DayOfWeek.values().toSet(),
    /** Optional separate times for [weekendDays]; when false, [startMinute]/[endMinute] apply to all [days]. */
    val weekendSeparate: Boolean = false,
    val weekendStartMinute: Int = 23 * 60 + 30,
    val weekendEndMinute: Int = 8 * 60,
    val weekendDays: Set<DayOfWeek> = setOf(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY),
    /** Shared nightly free-time wallet, ms of actual eligible foreground use. 0 = strict night. */
    val freeAllowanceMs: Long = 10 * 60_000L,
    /** Minutes before bedtime for the preparation reminder; 0 = off. One of [REMINDER_OPTIONS]. */
    val bedtimeReminderMinutes: Int = 15,
    /** Minutes after wake-up during which the user's rule-managed apps stay restricted; 0 = off. */
    val morningProtectionMinutes: Int = 0,
    /** Extra apps the user always allows at night (medical, banking, authenticator, work...). */
    val allowedPackages: Set<String> = emptySet(),
    val motivationalMessages: Boolean = true,
    val haptics: Boolean = true,
    /** Turning Sleep Mode off / weakening it during an active night requires the commitment challenge. */
    val requireVerification: Boolean = false,
    /** Bumped on every saved edit, so an in-flight verification can detect a stale base. */
    val revision: Long = 0L
) {
    companion object {
        val REMINDER_OPTIONS = listOf(0, 5, 10, 15, 30)
        val MORNING_OPTIONS = listOf(0, 5, 15, 30, 45, 60)
        const val MAX_FREE_MS = 60 * 60_000L
    }
}

enum class SleepScheduleError { SAME_START_AND_END, MINUTE_OUT_OF_RANGE, NO_DAYS, ALLOWANCE_OUT_OF_RANGE, BAD_REMINDER, BAD_MORNING }

object SleepScheduleValidator {
    fun validate(s: SleepSchedule): List<SleepScheduleError> = buildList {
        val minutes = listOf(s.startMinute, s.endMinute, s.weekendStartMinute, s.weekendEndMinute)
        if (minutes.any { it !in 0..1439 }) add(SleepScheduleError.MINUTE_OUT_OF_RANGE)
        if (s.startMinute == s.endMinute || (s.weekendSeparate && s.weekendStartMinute == s.weekendEndMinute))
            add(SleepScheduleError.SAME_START_AND_END)
        if (s.days.isEmpty()) add(SleepScheduleError.NO_DAYS)
        if (s.freeAllowanceMs !in 0..SleepSchedule.MAX_FREE_MS) add(SleepScheduleError.ALLOWANCE_OUT_OF_RANGE)
        if (s.bedtimeReminderMinutes !in SleepSchedule.REMINDER_OPTIONS) add(SleepScheduleError.BAD_REMINDER)
        if (s.morningProtectionMinutes !in SleepSchedule.MORNING_OPTIONS) add(SleepScheduleError.BAD_MORNING)
    }
}

/**
 * One concrete night. [id] is stable for the life of that night — it depends only on the start
 * date and start minute, never on when it is computed — so process death, reboot or a repeated
 * evaluation can never mint a second wallet for the same night.
 */
data class SleepWindow(
    val id: String,
    val startWallMs: Long,
    val endWallMs: Long,
    /** End of morning protection (== [endWallMs] when it is off). */
    val morningEndWallMs: Long
) {
    val durationMs: Long get() = endWallMs - startWallMs
}

enum class SleepPhase { OFF, SLEEP, MORNING }

object SleepWindows {

    private fun timesFor(s: SleepSchedule, day: DayOfWeek): Pair<Int, Int> =
        if (s.weekendSeparate && day in s.weekendDays) s.weekendStartMinute to s.weekendEndMinute
        else s.startMinute to s.endMinute

    private fun startsOn(s: SleepSchedule, day: DayOfWeek): Boolean =
        day in s.days || (s.weekendSeparate && day in s.weekendDays)

    /** The window that starts on [date], or null if none does. DST-safe: built with zoned arithmetic. */
    fun windowStartingOn(s: SleepSchedule, date: LocalDate, zone: java.time.ZoneId): SleepWindow? {
        if (!s.enabled || !startsOn(s, date.dayOfWeek)) return null
        val (startMin, endMin) = timesFor(s, date.dayOfWeek)
        if (startMin == endMin) return null
        // Local wall-clock times resolved in the zone (a time inside a DST gap moves forward), NOT
        // elapsed minutes from midnight, so "07:00" stays 07:00 on a DST night.
        val start = date.atTime(java.time.LocalTime.of(startMin / 60, startMin % 60)).atZone(zone)
        val endDate = if (endMin > startMin) date else date.plusDays(1)
        val end = endDate.atTime(java.time.LocalTime.of(endMin / 60, endMin % 60)).atZone(zone)
        val morning = end.plusMinutes(s.morningProtectionMinutes.toLong())
        return SleepWindow("$date@$startMin", start.toInstant().toEpochMilli(), end.toInstant().toEpochMilli(),
            morning.toInstant().toEpochMilli())
    }

    /**
     * The window whose sleep-or-morning span contains [now], if any. Only today's and yesterday's
     * windows can contain now (a window is < 24 h, morning protection ≤ 60 min).
     */
    fun current(s: SleepSchedule, now: ZonedDateTime): SleepWindow? {
        val nowMs = now.toInstant().toEpochMilli()
        val today = now.toLocalDate()
        return listOf(today, today.minusDays(1)).mapNotNull { windowStartingOn(s, it, now.zone) }
            .firstOrNull { nowMs >= it.startWallMs && nowMs < it.morningEndWallMs }
    }

    fun phase(w: SleepWindow?, nowMs: Long): SleepPhase = when {
        w == null -> SleepPhase.OFF
        nowMs >= w.startWallMs && nowMs < w.endWallMs -> SleepPhase.SLEEP
        nowMs >= w.endWallMs && nowMs < w.morningEndWallMs -> SleepPhase.MORNING
        else -> SleepPhase.OFF
    }

    /** The next window starting strictly after [now] (looks ahead up to 8 days). */
    fun next(s: SleepSchedule, now: ZonedDateTime): SleepWindow? {
        val nowMs = now.toInstant().toEpochMilli()
        for (d in 0..8) {
            val w = windowStartingOn(s, now.toLocalDate().plusDays(d.toLong()), now.zone) ?: continue
            if (w.startWallMs > nowMs) return w
        }
        return null
    }
}

/**
 * One night of Sleep Mode with its shared free-time wallet (docs/architecture/FREE_TIME_WALLET.md).
 * Pure state; the Android layer persists it. The parameters are captured when the night starts so
 * that an edit made at 2 a.m. cannot quietly weaken the night (see [SleepNightPolicy.reconcile]).
 *
 * Only genuine eligible foreground use, credited while the user has intentionally chosen
 * "Use my free time" for that app, is ever deducted ([SleepNightPolicy.spend]).
 */
data class SleepNight(
    val id: String,
    val startWallMs: Long,
    val endWallMs: Long,
    val morningEndWallMs: Long,
    val allowanceMs: Long,
    /** User-allowed extra apps in force tonight (essential system apps are resolved separately). */
    val allowedPackages: Set<String>,
    val usedMs: Long = 0L,
    /** Set while the night is switched off before its end; cleared if it is switched back on. */
    val endedEarlyAtWallMs: Long? = null,
    /** The night was ended early at some point (reported honestly; never hidden). */
    val exitedEarly: Boolean = false,
    /** Protection was interrupted (process restarted after a long gap) during this night. */
    val partialCoverage: Boolean = false,
    /** The morning report for this night has been written. */
    val reported: Boolean = false,
    /** Genuine reopening attempts of sleep-restricted apps (ReopenDetector), for the report. */
    val attempts: Int = 0
) {
    fun remainingMs(): Long = (allowanceMs - usedMs).coerceAtLeast(0L)
    fun isOver(nowWallMs: Long): Boolean = nowWallMs >= morningEndWallMs

    fun phase(nowWallMs: Long): SleepPhase = when {
        endedEarlyAtWallMs != null -> SleepPhase.OFF
        nowWallMs >= startWallMs && nowWallMs < endWallMs -> SleepPhase.SLEEP
        nowWallMs >= endWallMs && nowWallMs < morningEndWallMs -> SleepPhase.MORNING
        else -> SleepPhase.OFF
    }
}

/** What the user's current settings say right now. [window] is the live window containing now. */
data class LiveSleep(val window: SleepWindow?, val allowanceMs: Long, val allowedPackages: Set<String>)

object SleepNightPolicy {

    /**
     * The night in force at [nowWallMs] (a trusted wall clock, so manual clock changes cannot
     * shorten it).
     *
     * - A running night is never replaced by a "new" one: a time-zone change or schedule edit that
     *   re-labels it keeps the same wallet (no duplicate allowance). Unused balance never carries
     *   into a genuinely new night, which starts only after the stored one is over.
     * - [protectTonight] (commitment verification is on): edits during the night can only tighten
     *   it — later end, smaller allowance, fewer allowed apps. Switching Sleep off, an earlier end,
     *   more allowance or more allowed apps wait for the next night unless applied through a
     *   verified change ([applyVerified]).
     * - Otherwise edits apply immediately, and switching Sleep off ends the night early (recorded).
     */
    fun reconcile(stored: SleepNight?, live: LiveSleep, nowWallMs: Long, protectTonight: Boolean): SleepNight? {
        val w = live.window
        if (stored != null && !stored.isOver(nowWallMs)) {
            if (w == null) {
                return when {
                    protectTonight || stored.endedEarlyAtWallMs != null -> stored
                    else -> stored.copy(endedEarlyAtWallMs = nowWallMs, exitedEarly = true)
                }
            }
            val running = stored.copy(endedEarlyAtWallMs = null)
            return if (protectTonight) running.copy(
                endWallMs = maxOf(stored.endWallMs, w.endWallMs),
                morningEndWallMs = maxOf(stored.morningEndWallMs, w.morningEndWallMs),
                allowanceMs = minOf(stored.allowanceMs, live.allowanceMs),
                allowedPackages = stored.allowedPackages intersect live.allowedPackages
            ) else running.copy(
                endWallMs = w.endWallMs,
                morningEndWallMs = w.morningEndWallMs,
                allowanceMs = live.allowanceMs,
                allowedPackages = live.allowedPackages
            )
        }
        if (w == null || (stored != null && stored.id == w.id)) return stored
        return SleepNight(w.id, w.startWallMs, w.endWallMs, w.morningEndWallMs,
            live.allowanceMs.coerceIn(0L, SleepSchedule.MAX_FREE_MS), live.allowedPackages)
    }

    /** A verified change (commitment challenge passed) takes effect tonight as if unprotected. */
    fun applyVerified(stored: SleepNight?, live: LiveSleep, nowWallMs: Long): SleepNight? =
        reconcile(stored, live, nowWallMs, protectTonight = false)

    /** Deducts [durationMs] of eligible use, never below zero; nothing outside the SLEEP phase. */
    fun spend(n: SleepNight, durationMs: Long, nowWallMs: Long): SleepNight {
        if (durationMs <= 0 || n.phase(nowWallMs) != SleepPhase.SLEEP) return n
        return n.copy(usedMs = (n.usedMs + durationMs).coerceAtMost(maxOf(n.allowanceMs, n.usedMs)))
    }
}

/**
 * Whether Sleep Mode blocks [packageName] right now. Sleep free time only lifts the SLEEP
 * restriction itself; any personal rule or focus session keeps blocking (PolicyResolver union).
 */
object SleepPolicy {
    fun candidate(
        night: SleepNight?,
        nowWallMs: Long,
        packageName: String,
        essential: Boolean,
        hasPersonalRule: Boolean,
        freeTimeChosen: Boolean
    ): com.scrollguard.engine.BlockCandidate? {
        if (night == null || essential || packageName in night.allowedPackages) return null
        return when (night.phase(nowWallMs)) {
            SleepPhase.SLEEP ->
                if (freeTimeChosen && night.remainingMs() > 0) null
                else com.scrollguard.engine.BlockCandidate(com.scrollguard.engine.BlockReason.SLEEP_MODE, night.endWallMs)
            // Morning protection applies to the apps the user already limits, not to every app.
            SleepPhase.MORNING ->
                if (hasPersonalRule) com.scrollguard.engine.BlockCandidate(
                    com.scrollguard.engine.BlockReason.MORNING_PROTECTION, night.morningEndWallMs) else null
            SleepPhase.OFF -> null
        }
    }

    /** Whether use of [packageName] now would spend the shared wallet. */
    fun spends(night: SleepNight?, nowWallMs: Long, packageName: String, essential: Boolean, freeTimeChosen: Boolean): Boolean =
        night != null && freeTimeChosen && !essential && packageName !in night.allowedPackages &&
            night.phase(nowWallMs) == SleepPhase.SLEEP && night.remainingMs() > 0
}
