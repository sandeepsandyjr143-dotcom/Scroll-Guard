package com.scrollguard.commitment

import kotlin.random.Random

/** Challenge context tags shared with the bundled library (assets/motivation/commitment_messages.jsonl). */
object Contexts {
    const val END_SESSION = "end_focus_session"
    const val DISABLE_RULE = "disable_app_rule"
    /** Loosening a limit and removing an app from a running session both weaken a commitment. */
    const val LOOSEN_RULE = "reduce_commitment"
    const val REMOVE_APP = "reduce_commitment"
}

/** A selected message as the engine needs it: identity and category (for per-challenge diversity). */
data class PickedMessage(val id: String, val categoryId: String)

/** The single operation a challenge authorizes; nothing else is ever executed on completion. */
sealed class CommitmentOperation {
    abstract val context: String
    object EndFocusSession : CommitmentOperation() { override val context = Contexts.END_SESSION }
    data class DisablePersonalRule(val packageName: String) : CommitmentOperation() { override val context = Contexts.DISABLE_RULE }
    data class LoosenPersonalRule(val packageName: String) : CommitmentOperation() { override val context = Contexts.LOOSEN_RULE }
    data class RemoveFromFocusSession(val packageName: String) : CommitmentOperation() { override val context = Contexts.REMOVE_APP }

    fun encode(): String = when (this) {
        EndFocusSession -> "END"
        is DisablePersonalRule -> "DISABLE:$packageName"
        is LoosenPersonalRule -> "LOOSEN:$packageName"
        is RemoveFromFocusSession -> "REMOVE:$packageName"
    }

    companion object {
        fun decode(s: String): CommitmentOperation? {
            val (k, v) = s.split(':', limit = 2).let { it[0] to it.getOrNull(1) }
            return when (k) {
                "END" -> EndFocusSession
                "DISABLE" -> v?.let(::DisablePersonalRule)
                "LOOSEN" -> v?.let(::LoosenPersonalRule)
                "REMOVE" -> v?.let(::RemoveFromFocusSession)
                else -> null
            }
        }
    }
}

enum class ChallengeStatus { IN_PROGRESS, COMPLETED, CANCELLED, EXPIRED }

/**
 * Authoritative, persistable challenge state. Times: [retryUntilElapsed] is monotonic
 * (elapsedRealtime of [bootCount]); [retryUntilWall] only re-derives a bounded deadline after a
 * reboot. Five multiple-choice questions (1 add, 1 sub, 1 mul, 2 general knowledge), one per
 * stage, each with its own message.
 */
data class ChallengeState(
    val id: String,
    val operation: CommitmentOperation,
    val questions: List<Question>,
    /** Message id shown for each stage (same index as [questions]). */
    val messageIds: List<String>,
    val index: Int,
    val failures: Int,
    val retryUntilElapsed: Long,
    val retryUntilWall: Long,
    val bootCount: Int,
    val status: ChallengeStatus,
    /** True once the authorized operation was handed out for execution (exactly once). */
    val executed: Boolean,
    /** Every message id shown in this challenge (never repeated within it). */
    val shownIds: List<String>
) {
    val total: Int get() = questions.size
    val current: Question? get() = questions.getOrNull(index)
    val currentMessageId: String? get() = messageIds.getOrNull(index)
    val completedCount: Int get() = if (status == ChallengeStatus.COMPLETED) total else index
}

sealed class SubmitResult {
    data class Correct(val nextQuestion: Int) : SubmitResult()
    object Completed : SubmitResult()
    data class Incorrect(val failures: Int, val retryDelaySeconds: Int) : SubmitResult()
    data class RetryLocked(val secondsRemaining: Int) : SubmitResult()
    object NotActive : SubmitResult()
}

/** Message picker: (context, ids to exclude, categories already used) -> message. */
typealias MessagePicker = (context: String, exclude: Set<String>, usedCategories: Set<String>) -> PickedMessage?

object CommitmentChallenge {

    fun start(
        id: String, operation: CommitmentOperation, random: Random, bootCount: Int, pick: MessagePicker
    ): ChallengeState {
        val questions = ArithmeticQuestions.challengeSet(random)
        val shown = ArrayList<String>()
        val used = HashSet<String>()
        val messageIds = questions.map {
            val m = pick(operation.context, shown.toSet(), used)
            if (m != null) { shown += m.id; used += m.categoryId }
            m?.id.orEmpty()
        }
        return ChallengeState(id, operation, questions, messageIds, 0, 0, 0L, 0L, bootCount,
            ChallengeStatus.IN_PROGRESS, false, shown)
    }

    fun retrySecondsRemaining(s: ChallengeState, nowElapsed: Long): Int =
        if (s.retryUntilElapsed <= nowElapsed) 0 else ((s.retryUntilElapsed - nowElapsed + 999) / 1000).toInt()

    /**
     * Checks the chosen option index [answer] for the current stage. Correct → next stage
     * (completed stages stay done). Incorrect → failure counted, a fresh question of the same
     * operation (distribution stays 1/1/1 + 2 GK, no GK prompt repeated within the challenge) and
     * a fresh message for the retry, plus the progressive retry delay.
     */
    fun submit(
        s: ChallengeState, answer: Int?, nowElapsed: Long, nowWall: Long, random: Random,
        catalogue: (String) -> String?, pick: MessagePicker
    ): Pair<ChallengeState, SubmitResult> {
        if (s.status != ChallengeStatus.IN_PROGRESS) return s to SubmitResult.NotActive
        val locked = retrySecondsRemaining(s, nowElapsed)
        if (locked > 0) return s to SubmitResult.RetryLocked(locked)
        val q = s.current ?: return s to SubmitResult.NotActive
        if (q.isCorrect(answer)) {
            val next = s.index + 1
            return if (next >= s.total) s.copy(index = s.total, status = ChallengeStatus.COMPLETED) to SubmitResult.Completed
            else s.copy(index = next) to SubmitResult.Correct(next)
        }
        val failures = s.failures + 1
        val delay = RetryPolicy.delaySeconds(failures)
        val used = s.messageIds.mapNotNull(catalogue).toSet()
        val fresh = pick(s.operation.context, s.shownIds.toSet(), used)
        val seenPrompts = s.questions.map { it.expression }.toSet()
        val questions = s.questions.toMutableList().also { it[s.index] = ArithmeticQuestions.generate(q.operation, random, seenPrompts) }
        val messages = s.messageIds.toMutableList().also { if (fresh != null) it[s.index] = fresh.id }
        return s.copy(
            questions = questions, messageIds = messages, failures = failures,
            retryUntilElapsed = if (delay > 0) nowElapsed + delay * 1000L else 0L,
            retryUntilWall = if (delay > 0) nowWall + delay * 1000L else 0L,
            shownIds = if (fresh != null) s.shownIds + fresh.id else s.shownIds
        ) to SubmitResult.Incorrect(failures, delay)
    }

    /** Continue Focusing: closes the challenge; nothing is executed. */
    /** Reading pause per stage on the accessible (non-arithmetic) path. */
    const val ACK_DWELL_SECONDS = 10

    /**
     * Accessible alternative to arithmetic (addendum: "an accessible alternative"). Each stage still
     * shows its own message; instead of answering, the user acknowledges it after a short reading
     * pause. The first call on a stage arms the pause; a call after it has elapsed completes the
     * stage and arms the next one. Same single-shot authorization and persistence as [submit].
     */
    fun acknowledge(s: ChallengeState, nowElapsed: Long, nowWall: Long): Pair<ChallengeState, SubmitResult> {
        if (s.status != ChallengeStatus.IN_PROGRESS) return s to SubmitResult.NotActive
        val locked = retrySecondsRemaining(s, nowElapsed)
        if (locked > 0) return s to SubmitResult.RetryLocked(locked)
        val dwell = ACK_DWELL_SECONDS * 1000L
        if (s.retryUntilElapsed == 0L) {
            return s.copy(retryUntilElapsed = nowElapsed + dwell, retryUntilWall = nowWall + dwell) to
                SubmitResult.RetryLocked(ACK_DWELL_SECONDS)
        }
        val next = s.index + 1
        return if (next >= s.total) s.copy(index = s.total, status = ChallengeStatus.COMPLETED) to SubmitResult.Completed
        else s.copy(index = next, retryUntilElapsed = nowElapsed + dwell, retryUntilWall = nowWall + dwell) to SubmitResult.Correct(next)
    }

    fun cancel(s: ChallengeState) = if (s.status == ChallengeStatus.IN_PROGRESS) s.copy(status = ChallengeStatus.CANCELLED) else s

    /** The restriction ended on its own while the challenge was open: no verification needed. */
    fun expire(s: ChallengeState) = if (s.status == ChallengeStatus.IN_PROGRESS) s.copy(status = ChallengeStatus.EXPIRED) else s

    /**
     * Hands out the authorized operation exactly once. Returns null if the challenge is not
     * completed or the operation was already executed (duplicate callback / recreation).
     */
    fun claim(s: ChallengeState): Pair<ChallengeState, CommitmentOperation?> =
        if (s.status == ChallengeStatus.COMPLETED && !s.executed) s.copy(executed = true) to s.operation
        else s to null

    /** After a reboot elapsedRealtime restarts: re-derive the retry deadline, bounded by the max. */
    fun restoreAfterBoot(s: ChallengeState, currentBoot: Int, nowElapsed: Long, nowWall: Long): ChallengeState {
        if (s.bootCount == currentBoot) return s
        val remaining = (s.retryUntilWall - nowWall).coerceIn(0L, RetryPolicy.MAX_SECONDS * 1000L)
        return s.copy(bootCount = currentBoot, retryUntilElapsed = if (remaining > 0) nowElapsed + remaining else 0L)
    }

    // ── Codec (line based; no JSON dependency so it is testable on the plain JVM) ──────────
    private const val F = '\u001F'
    private const val L = '\u001E'
    private const val Q = '\u001D'
    private const val C = '\u001C'

    fun encode(s: ChallengeState): String = listOf(
        "v2", s.id, s.operation.encode(),
        s.questions.joinToString(L.toString()) {
            listOf(it.format.name, it.expression, it.answer, it.choices.joinToString(C.toString())).joinToString(Q.toString())
        },
        s.messageIds.joinToString(L.toString()), s.index.toString(), s.failures.toString(),
        s.retryUntilElapsed.toString(), s.retryUntilWall.toString(), s.bootCount.toString(),
        s.status.name, s.executed.toString(), s.shownIds.joinToString(L.toString())
    ).joinToString(F.toString())

    fun decode(raw: String?): ChallengeState? = try {
        val f = raw!!.split(F)
        // v1 (keypad arithmetic) states are not resumable as multiple choice: start afresh.
        require(f[0] == "v2" && f.size == 13)
        val questions = f[3].split(L).map { q ->
            val p = q.split(Q); require(p.size == 4)
            Question(QuestionFormat.valueOf(p[0]), p[1], p[2], p[3].split(C))
                .also { require(it.choices.size == ArithmeticQuestions.CHOICES && it.correctIndex >= 0) }
        }
        ChallengeState(
            id = f[1], operation = CommitmentOperation.decode(f[2])!!, questions = questions,
            messageIds = f[4].split(L), index = f[5].toInt(), failures = f[6].toInt(),
            retryUntilElapsed = f[7].toLong(), retryUntilWall = f[8].toLong(), bootCount = f[9].toInt(),
            status = ChallengeStatus.valueOf(f[10]), executed = f[11].toBoolean(),
            shownIds = if (f[12].isEmpty()) emptyList() else f[12].split(L)
        ).also { require(it.questions.size == it.messageIds.size && it.index in 0..it.questions.size) }
    } catch (e: Exception) { null }
}
