package com.scrollguard.ui.rules

import com.scrollguard.engine.RuleError

/**
 * Maps engine validation errors to clear, actionable user-facing messages.
 */
fun RuleError.toUserMessage(): String = when (this) {
    RuleError.USAGE_OUT_OF_RANGE -> "Usage allowance must be between 1 and 1440 minutes (24 hours)."
    RuleError.COOLDOWN_OUT_OF_RANGE -> "Cooldown duration must be between 1 and 1440 minutes (24 hours)."
    RuleError.ALLOWANCE_OUT_OF_RANGE -> "Daily allowance must be between 1 and 1440 minutes (24 hours)."
    RuleError.SOURCE_NOT_ALLOWED -> "This restriction is only available for parents."
    RuleError.EMPTY_SCHEDULE -> "Schedule cannot be empty."
    RuleError.TOO_MANY_WINDOWS -> "Maximum of 14 schedule windows allowed."
    RuleError.WINDOW_INVALID -> "Schedule window has invalid times or days."
}
