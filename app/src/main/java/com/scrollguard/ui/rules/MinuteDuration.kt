package com.scrollguard.ui.rules

/**
 * Per-app timer editing contract (shared with the UI layer): whole minutes, 1..[EDITOR_MAX],
 * 1-minute steps. The engine and Firestore still accept up to 24 h, so rules saved before this
 * limit are never truncated — the editor's ceiling is max(EDITOR_MAX, the rule's saved value).
 */
object MinuteDuration {
    const val MIN = 1
    const val EDITOR_MAX = 180

    /** Upper bound for an editor opened on [savedMinutes] (keeps legacy longer values intact). */
    fun ceilingFor(savedMinutes: Int?): Int = maxOf(EDITOR_MAX, savedMinutes ?: 0)

    fun clamp(value: Int, ceiling: Int = EDITOR_MAX): Int = value.coerceIn(MIN, ceiling)

    /** Parses typed input; null when it is not a whole number within [MIN]..[ceiling]. */
    fun parse(text: String?, ceiling: Int = EDITOR_MAX): Int? =
        text?.trim()?.toIntOrNull()?.takeIf { it in MIN..ceiling }

    /** 7 → "7m", 60 → "1h", 73 → "1h 13m", 179 → "2h 59m". */
    fun format(minutes: Int): String {
        val h = minutes / 60
        val m = minutes % 60
        return when {
            h == 0 -> "${m}m"
            m == 0 -> "${h}h"
            else -> "${h}h ${m}m"
        }
    }
}
