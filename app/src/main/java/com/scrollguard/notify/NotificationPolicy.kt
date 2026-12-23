package com.scrollguard.notify

import java.time.ZonedDateTime

/**
 * Central budget for OPTIONAL informational notifications (morning summary, privacy and trust
 * messages, daily motivation). Task reminders, the bedtime reminder the user configured, the
 * foreground-service notification and protection warnings are not informational and never pass
 * through here.
 *
 * Defaults: at most 1 per day (absolute maximum 2), at least 8 hours apart, never during quiet
 * hours (21:00–08:00) or a Sleep night, none at all with "Keep MinuteMine quiet". Pure.
 */
object NotificationPolicy {
    const val DEFAULT_PER_DAY = 1
    const val ABSOLUTE_MAX_PER_DAY = 2
    const val MIN_SPACING_MS = 8 * 60 * 60_000L
    const val QUIET_START_MIN = 21 * 60
    const val QUIET_END_MIN = 8 * 60
    private const val DAY_MS = 24 * 60 * 60_000L

    fun inQuietHours(now: ZonedDateTime): Boolean {
        val m = now.hour * 60 + now.minute
        return m >= QUIET_START_MIN || m < QUIET_END_MIN
    }

    /** @param history wall-clock times of informational notifications already posted. */
    fun mayPost(
        history: List<Long>, now: ZonedDateTime, inSleep: Boolean, keepQuiet: Boolean,
        perDay: Int = DEFAULT_PER_DAY
    ): Boolean {
        if (keepQuiet || inSleep || inQuietHours(now)) return false
        val nowMs = now.toInstant().toEpochMilli()
        val cap = perDay.coerceIn(0, ABSOLUTE_MAX_PER_DAY)
        // A clock moved backwards makes "future" entries: treat them as recent (conservative).
        val recent = history.filter { nowMs - it < DAY_MS }
        if (recent.size >= cap) return false
        val last = recent.maxOrNull() ?: return true
        return nowMs - last >= MIN_SPACING_MS
    }

    /** History pruned to the last day (what needs persisting). */
    fun prune(history: List<Long>, nowMs: Long): List<Long> = history.filter { nowMs - it < DAY_MS }
}
