package com.scrollguard.commitment

import android.content.Context

enum class RequestedOperation(val contextTag: String) {
    END_FOCUS_SESSION("end_focus_session"),
    DISABLE_PERSONAL_RULE("disable_app_rule"),
    DELETE_PERSONAL_RULE("delete_app_rule"),
    REDUCE_COMMITMENT("reduce_commitment"),
    RELEASE_DEVICE_OWNER("general"),
    VERIFY_GENERIC("general")
}

data class ApplicableCommitment(
    val operation: RequestedOperation,
    val packageName: String? = null,
    val ruleType: String? = null,
    val description: String = ""
) {
    fun matches(other: ApplicableCommitment): Boolean =
        operation == other.operation &&
            packageName == other.packageName &&
            ruleType == other.ruleType
}

enum class ChallengeCompletionStatus {
    IN_PROGRESS,
    COMPLETED,
    CANCELLED,
    EXPIRED_NATURALLY
}

sealed class AnswerValidationResult {
    object Idle : AnswerValidationResult()
    object Correct : AnswerValidationResult()
    data class Incorrect(val failureCount: Int, val retryDelaySeconds: Long) : AnswerValidationResult()
    data class CooldownActive(val secondsRemaining: Long) : AnswerValidationResult()
}

/**
 * Voluntary user-selected commitment verification mode.
 * Never forced on users who did not choose it; provides an accessible non-arithmetic
 * alternative; never used to bypass parent-managed restrictions.
 */
enum class CommitmentVerificationMode {
    ARITHMETIC_FIVE_STEP,
    ACCESSIBLE_MINDFUL_PAUSE,
    OFF
}

object CommitmentVerificationPrefs {
    private const val PREFS = "minutemine_commitment_prefs"
    private const val KEY_MODE = "verification_mode"
    private const val KEY_EXPLAINED = "verification_explained"

    fun getMode(context: Context): CommitmentVerificationMode {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_MODE, CommitmentVerificationMode.ARITHMETIC_FIVE_STEP.name)
        return runCatching { CommitmentVerificationMode.valueOf(raw!!) }
            .getOrDefault(CommitmentVerificationMode.ARITHMETIC_FIVE_STEP)
    }

    fun setMode(context: Context, mode: CommitmentVerificationMode) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_MODE, mode.name)
            .putBoolean(KEY_EXPLAINED, true)
            .apply()
    }

    fun hasExplainedAndSelected(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_EXPLAINED, false)

    fun markExplained(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_EXPLAINED, true)
            .apply()
    }
}

/**
 * Progressive retry delay:
 * - Failures 1 & 2: 0s
 * - Failure 3: 10s, Failure 4: 20s, ..., capped at 60s (recommended maximum).
 */
object RetryPolicy {
    const val MAX_RETRY_DELAY_SECONDS = 60L

    fun delaySecondsForFailure(failureCount: Int): Long {
        if (failureCount < 3) return 0L
        return minOf(MAX_RETRY_DELAY_SECONDS, (failureCount - 2) * 10L)
    }
}

/**
 * Shared Antigravity UI interface contract for the 5-stage commitment verification flow.
 */
data class CommitmentChallengeUiState(
    val questionNumber: Int = 1,
    val totalQuestions: Int = 5,
    val currentExpression: String = "",
    val expectedAnswerLength: Int = 2,
    val currentHeadline: String = "",
    val currentSupportingMessage: String = "",
    val currentReflectionQuestion: String? = null,
    val messageCategory: String = "",
    val remainingFocusDurationSeconds: Long? = null,
    val currentInput: String = "",
    val answerValidationResult: AnswerValidationResult = AnswerValidationResult.Idle,
    val incorrectSubmissionCount: Int = 0,
    val retryDeadlineElapsedMs: Long = 0L,
    val retrySecondsRemaining: Long = 0L,
    val completionState: ChallengeCompletionStatus = ChallengeCompletionStatus.IN_PROGRESS,
    val requestedOperation: RequestedOperation = RequestedOperation.END_FOCUS_SESSION,
    val applicableCommitment: ApplicableCommitment = ApplicableCommitment(RequestedOperation.END_FOCUS_SESSION),
    val completedQuestions: Int = 0,
    val isAccessibleMode: Boolean = false
) {
    companion object {
        val EMPTY = CommitmentChallengeUiState()
    }
}
