package com.scrollguard.engine

import java.time.DayOfWeek

enum class RuleSource { PARENT, PERSONAL }

enum class RuleType { USAGE_CYCLE, DAILY_ALLOWANCE, SCHEDULE, IMMEDIATE_BLOCK }

sealed class AppRule {
    abstract val type: RuleType

    /** Repeating cycle: use [usageAllowanceMs] of foreground time, then blocked for [cooldownMs]. */
    data class UsageCycle(val usageAllowanceMs: Long, val cooldownMs: Long) : AppRule() {
        override val type get() = RuleType.USAGE_CYCLE
    }

    /** Cap of foreground time per local calendar day. */
    data class DailyAllowance(val allowanceMs: Long) : AppRule() {
        override val type get() = RuleType.DAILY_ALLOWANCE
    }

    /** Blocked while local time is inside any window. */
    data class Schedule(val windows: List<ScheduleWindow>) : AppRule() {
        override val type get() = RuleType.SCHEDULE
    }

    /** Blocked unconditionally until removed. PARENT only. */
    object ImmediateBlock : AppRule() {
        override val type get() = RuleType.IMMEDIATE_BLOCK
        override fun toString() = "ImmediateBlock"
    }
}

/**
 * Blocked window. Minutes from local midnight, 0..1439. endMinute < startMinute means the window
 * crosses midnight and belongs to the day it starts on.
 */
data class ScheduleWindow(val days: Set<DayOfWeek>, val startMinute: Int, val endMinute: Int)

data class SourcedRule(val source: RuleSource, val rule: AppRule)

enum class RuleError {
    USAGE_OUT_OF_RANGE, COOLDOWN_OUT_OF_RANGE, ALLOWANCE_OUT_OF_RANGE,
    EMPTY_SCHEDULE, TOO_MANY_WINDOWS, WINDOW_INVALID, SOURCE_NOT_ALLOWED
}

object AppRuleValidator {
    const val MIN_MS = 60_000L
    const val MAX_MS = 24 * 60 * 60_000L
    const val MAX_WINDOWS = 14

    fun validate(rule: AppRule, source: RuleSource): List<RuleError> {
        val errors = mutableListOf<RuleError>()
        when (rule) {
            is AppRule.UsageCycle -> {
                if (rule.usageAllowanceMs !in MIN_MS..MAX_MS) errors += RuleError.USAGE_OUT_OF_RANGE
                if (rule.cooldownMs !in MIN_MS..MAX_MS) errors += RuleError.COOLDOWN_OUT_OF_RANGE
            }
            is AppRule.DailyAllowance ->
                if (rule.allowanceMs !in MIN_MS..MAX_MS) errors += RuleError.ALLOWANCE_OUT_OF_RANGE
            is AppRule.Schedule -> {
                if (rule.windows.isEmpty()) errors += RuleError.EMPTY_SCHEDULE
                if (rule.windows.size > MAX_WINDOWS) errors += RuleError.TOO_MANY_WINDOWS
                if (rule.windows.any { !isValidWindow(it) }) errors += RuleError.WINDOW_INVALID
            }
            AppRule.ImmediateBlock ->
                if (source != RuleSource.PARENT) errors += RuleError.SOURCE_NOT_ALLOWED
        }
        return errors
    }

    private fun isValidWindow(w: ScheduleWindow) =
        w.days.isNotEmpty() && w.startMinute in 0..1439 && w.endMinute in 0..1439 &&
            w.startMinute != w.endMinute
}

/**
 * Compact, stable text encoding for schedules (Room column and Firestore-independent):
 * `MON,TUE@540-1020|SAT@0-1439`. Unknown/garbled segments are dropped rather than throwing —
 * a corrupt row must never crash the enforcement path.
 */
object ScheduleCodec {
    fun encode(windows: List<ScheduleWindow>): String = windows.joinToString("|") { w ->
        w.days.sortedBy { it.value }.joinToString(",") { it.name.take(3) } +
            "@${w.startMinute}-${w.endMinute}"
    }

    fun decode(spec: String?): List<ScheduleWindow> {
        if (spec.isNullOrBlank()) return emptyList()
        return spec.split('|').mapNotNull { seg ->
            val (daysPart, range) = seg.split('@').takeIf { it.size == 2 } ?: return@mapNotNull null
            val days = daysPart.split(',').mapNotNull { d ->
                DayOfWeek.values().firstOrNull { it.name.startsWith(d.trim().uppercase()) && d.length == 3 }
            }.toSet()
            val (s, e) = range.split('-').takeIf { it.size == 2 } ?: return@mapNotNull null
            val start = s.toIntOrNull() ?: return@mapNotNull null
            val end = e.toIntOrNull() ?: return@mapNotNull null
            ScheduleWindow(days, start, end).takeIf { days.isNotEmpty() }
        }
    }
}
