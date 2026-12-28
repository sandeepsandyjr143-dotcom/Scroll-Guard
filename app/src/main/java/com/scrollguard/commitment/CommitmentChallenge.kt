package com.scrollguard.commitment

import kotlin.random.Random

/** Challenge context tags shared with the bundled library (assets/motivation/commitment_messages.jsonl). */
object Contexts {
    const val END_SESSION = "end_focus_session"
    const val DISABLE_RULE = "disable_app_rule"
    const val DELETE_RULE = "delete_app_rule"
    /** Loosening a limit and removing an app from a running session both weaken a commitment. */
    const val LOOSEN_RULE = "reduce_commitment"
    const val REMOVE_APP = "reduce_commitment"
}

/** A selected message as the engine needs it: identity and category (for per-challenge diversity). */
data class PickedMessage(val id: String, val categoryId: String)

/**
 * The single operation a challenge authorizes; nothing else is ever executed on completion.
 * Rule operations carry the exact requested change, persisted with the challenge, so the change
 * stays pending through recreation, process death and reboot, and is applied by the repository
 * (never re-submitted by a UI callback) exactly once after verification succeeds.
 */
sealed class CommitmentOperation {
    abstract val context: String
    object EndFocusSession : CommitmentOperation() { override val context = Contexts.END_SESSION }
    /** Turn the app's restriction off: every PERSONAL rule of the package is removed. */
    data class DisablePersonalRule(val packageName: String) : CommitmentOperation() { override val context = Contexts.DISABLE_RULE }
    /**
     * Replace the app's PERSONAL rule with [rule] (more allowance, shorter cooldown or a different
     * type). [rule] is null only for a state written by an older build, which carried no payload:
     * that request cannot be applied and must be made again.
     */
    data class LoosenPersonalRule(
        val packageName: String,
        val appName: String = packageName,
        val rule: com.scrollguard.engine.AppRule? = null
    ) : CommitmentOperation() { override val context = Contexts.LOOSEN_RULE }
    data class RemoveFromFocusSession(val packageName: String) : CommitmentOperation() { override val context = Contexts.REMOVE_APP }
    /** Choose apps: these deselected packages lose their PERSONAL rules. */
    data class DeselectPersonalApps(val packageNames: List<String>) : CommitmentOperation() { override val context = Contexts.DELETE_RULE }
    /** Settings: switch commitment verification off while personal limits are in force. */
    object TurnOffVerification : CommitmentOperation() { override val context = Contexts.LOOSEN_RULE }
    /**
     * Sleep: the user saved weaker settings during a protected night (off, earlier wake-up, more
     * free time, more allowed apps). The saved settings already apply from the next night; this
     * verified operation makes them apply tonight (SleepModeController.applyVerifiedChange).
     */
    object ApplySleepChangeTonight : CommitmentOperation() { override val context = Contexts.LOOSEN_RULE }

    /**
     * Sleep: save exactly [encodedSettings] (SleepSettingsGate codec) — a change that weakens the
     * saved Sleep settings. [baseFingerprint] identifies the settings it replaces; if they changed
     * after the challenge started, the approval is stale and nothing is applied.
     */
    data class ApplySleepSettings(val encodedSettings: String, val baseFingerprint: String) : CommitmentOperation() {
        override val context = Contexts.LOOSEN_RULE
    }

    /** Sleep-weakening operations use the ten-question [ChallengeSpec.SLEEP]. */
    open val isSleepWeakening: Boolean get() = this is ApplySleepChangeTonight || this is ApplySleepSettings

    fun encode(): String = when (this) {
        EndFocusSession -> "END"
        is DisablePersonalRule -> "DISABLE:$packageName"
        is LoosenPersonalRule -> when (val r = rule) {
            null -> "LOOSEN:$packageName"
            is com.scrollguard.engine.AppRule.UsageCycle ->
                "LOOSEN2:" + listOf(packageName, appName, "CYCLE", r.usageAllowanceMs.toString(), r.cooldownMs.toString()).joinToString("|") { enc(it) }
            is com.scrollguard.engine.AppRule.DailyAllowance ->
                "LOOSEN2:" + listOf(packageName, appName, "DAILY", r.allowanceMs.toString(), "0").joinToString("|") { enc(it) }
            // The personal editor offers only the two types above; anything else is not encodable.
            else -> "LOOSEN:$packageName"
        }
        is RemoveFromFocusSession -> "REMOVE:$packageName"
        is DeselectPersonalApps -> "DESELECT:" + packageNames.joinToString(",") { enc(it) }
        TurnOffVerification -> "VERIFY_OFF"
        ApplySleepChangeTonight -> "SLEEP_TONIGHT"
        is ApplySleepSettings -> "SLEEP_SET:" + enc(encodedSettings) + "|" + enc(baseFingerprint)
    }

    companion object {
        private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")
        private fun dec(s: String) = java.net.URLDecoder.decode(s, "UTF-8")

        fun decode(s: String): CommitmentOperation? = try {
            val (k, v) = s.split(':', limit = 2).let { it[0] to it.getOrNull(1) }
            when (k) {
                "END" -> EndFocusSession
                "DISABLE" -> v?.let(::DisablePersonalRule)
                "LOOSEN" -> v?.let { LoosenPersonalRule(it) }
                "LOOSEN2" -> v?.split('|')?.map(::dec)?.let { p ->
                    require(p.size == 5)
                    val rule = when (p[2]) {
                        "CYCLE" -> com.scrollguard.engine.AppRule.UsageCycle(p[3].toLong(), p[4].toLong())
                        "DAILY" -> com.scrollguard.engine.AppRule.DailyAllowance(p[3].toLong())
                        else -> throw IllegalArgumentException(p[2])
                    }
                    LoosenPersonalRule(p[0], p[1], rule)
                }
                "REMOVE" -> v?.let(::RemoveFromFocusSession)
                "DESELECT" -> v?.split(',')?.filter { it.isNotEmpty() }?.map(::dec)
                    ?.takeIf { it.isNotEmpty() }?.let(::DeselectPersonalApps)
                "VERIFY_OFF" -> TurnOffVerification
                "SLEEP_TONIGHT" -> ApplySleepChangeTonight
                "SLEEP_SET" -> v?.split('|')?.takeIf { it.size == 2 }?.let { ApplySleepSettings(dec(it[0]), dec(it[1])) }
                else -> null
            }
        } catch (e: Exception) { null }
    }
}

/**
 * Pure decision (DEC22 owner P0): with commitment verification on, any change that WEAKENS an
 * existing personal rule needs a completed challenge — whether or not the app is blocked at that
 * moment (the old "only while blocking" gate let an "Allowed" Instagram rule be switched off with
 * one tap). Tightening or saving the same values is always free. [proposed] null = removal.
 */
object RuleChangeGate {
    fun weakens(existing: List<com.scrollguard.engine.AppRule>, proposed: com.scrollguard.engine.AppRule?): Boolean {
        if (existing.isEmpty()) return false
        if (proposed == null) return true
        // Saving replaces every personal rule of the app; dropping any other type is a removal.
        if (existing.any { it.type != proposed.type }) return true
        return existing.any { old ->
            when {
                old is com.scrollguard.engine.AppRule.UsageCycle && proposed is com.scrollguard.engine.AppRule.UsageCycle ->
                    proposed.usageAllowanceMs > old.usageAllowanceMs || proposed.cooldownMs < old.cooldownMs
                old is com.scrollguard.engine.AppRule.DailyAllowance && proposed is com.scrollguard.engine.AppRule.DailyAllowance ->
                    proposed.allowanceMs > old.allowanceMs
                else -> old != proposed
            }
        }
    }
}

/**
 * IN_PROGRESS → COMPLETED (all five answered; final "trust" screen) → AUTHORIZED (the user tapped
 * Confirm change) → executed once. Keep my limit / Back / Continue Focusing on any state before
 * AUTHORIZED → CANCELLED, so a declined change can never be applied later.
 */
enum class ChallengeStatus { IN_PROGRESS, COMPLETED, CANCELLED, EXPIRED, AUTHORIZED }

/**
 * Authoritative, persistable challenge state. Times: [retryUntilElapsed] is monotonic
 * (elapsedRealtime of [bootCount]); [retryUntilWall] only re-derives a bounded deadline after a
 * reboot. Five multiple-choice questions (2 maths, 2 logical reasoning, 1 general knowledge, in
 * random order), one per stage, each with its own message.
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
    /**
     * Execution journal, step 1: true once the authorized operation was claimed for execution.
     * Claimed but not [applied] means the process may have died mid-apply: the operation is
     * re-run (every operation is idempotent) on the next [CommitmentRepository.executePendingIfAny].
     */
    val executed: Boolean,
    /** Every message id shown in this challenge (never repeated within it). */
    val shownIds: List<String>,
    /** Execution journal, step 2: the operation finished (applied, or failed with a message). */
    val applied: Boolean = false,
    /** Execution attempts started (bounded by [CommitmentChallenge.MAX_APPLY_ATTEMPTS]). */
    val attempts: Int = 0
) {
    val total: Int get() = questions.size
    val current: Question? get() = questions.getOrNull(index)
    val currentMessageId: String? get() = messageIds.getOrNull(index)
    val completedCount: Int get() =
        if (status == ChallengeStatus.COMPLETED || status == ChallengeStatus.AUTHORIZED) total else index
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
        id: String, operation: CommitmentOperation, random: Random, bootCount: Int, pick: MessagePicker,
        recentPrompts: Set<String> = emptySet(), spec: ChallengeSpec = ChallengeSpec.forOperation(operation)
    ): ChallengeState {
        val questions = ArithmeticQuestions.challengeSet(spec, random, recentPrompts)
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
     * operation (distribution stays 2 maths + 2 logic + 1 GK, no prompt repeated within the challenge) and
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

    /** Continue Focusing / Keep my limit / Back: nothing is executed, also after the questions. */
    fun cancel(s: ChallengeState) =
        if (s.status == ChallengeStatus.IN_PROGRESS || s.status == ChallengeStatus.COMPLETED) s.copy(status = ChallengeStatus.CANCELLED) else s

    /** Confirm change on the final screen: the only transition that makes the operation executable. */
    fun authorize(s: ChallengeState) = if (s.status == ChallengeStatus.COMPLETED) s.copy(status = ChallengeStatus.AUTHORIZED) else s

    /** The restriction ended on its own while the challenge was open: no verification needed. */
    fun expire(s: ChallengeState) = if (s.status == ChallengeStatus.IN_PROGRESS) s.copy(status = ChallengeStatus.EXPIRED) else s

    /**
     * Hands out the authorized operation exactly once. Returns null unless the user completed the
     * questions AND confirmed, or if it was already executed (duplicate callback / recreation).
     */
    fun claim(s: ChallengeState): Pair<ChallengeState, CommitmentOperation?> =
        if (s.status == ChallengeStatus.AUTHORIZED && !s.executed) s.copy(executed = true) to s.operation
        else s to null

    /** A crash-looping operation is retried at most this many times, then reported as failed. */
    const val MAX_APPLY_ATTEMPTS = 3

    sealed class ExecutionStep {
        /** Not authorized (questions unfinished, not confirmed, cancelled, expired). */
        object NotAuthorized : ExecutionStep()
        /** Already finished: never applied twice. */
        object AlreadyApplied : ExecutionStep()
        /** Persist [journal] FIRST, then apply [operation]; [recovering] = an earlier attempt died. */
        data class Run(val journal: ChallengeState, val operation: CommitmentOperation, val recovering: Boolean) : ExecutionStep()
        /** Earlier attempts kept dying: stop retrying, persist [journal] and report a failure. */
        data class GiveUp(val journal: ChallengeState) : ExecutionStep()
    }

    /**
     * Crash-recoverable execution (write-ahead journal). The claim is persisted before the change,
     * the completion after it, so a process death at any point either re-runs the (idempotent)
     * operation on the next launch or finds it finished — an approved change is never silently lost
     * and never applied twice.
     */
    fun beginExecution(s: ChallengeState): ExecutionStep = when {
        s.applied -> ExecutionStep.AlreadyApplied
        s.status != ChallengeStatus.AUTHORIZED -> ExecutionStep.NotAuthorized
        s.attempts >= MAX_APPLY_ATTEMPTS -> ExecutionStep.GiveUp(s.copy(executed = true, applied = true))
        else -> ExecutionStep.Run(s.copy(executed = true, attempts = s.attempts + 1), s.operation, recovering = s.executed)
    }

    /** Journal step 2, persisted once the operation returned (success or a reported failure). */
    fun finishExecution(s: ChallengeState): ChallengeState = s.copy(executed = true, applied = true)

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
        "v3", s.id, s.operation.encode(),
        s.questions.joinToString(L.toString()) {
            listOf(it.format.name, it.expression, it.answer, it.choices.joinToString(C.toString())).joinToString(Q.toString())
        },
        s.messageIds.joinToString(L.toString()), s.index.toString(), s.failures.toString(),
        s.retryUntilElapsed.toString(), s.retryUntilWall.toString(), s.bootCount.toString(),
        s.status.name, s.executed.toString(), s.shownIds.joinToString(L.toString()),
        s.applied.toString(), s.attempts.toString()
    ).joinToString(F.toString())

    fun decode(raw: String?): ChallengeState? = try {
        val f = raw!!.split(F)
        // v1 (keypad arithmetic) states are not resumable as multiple choice: start afresh.
        // v2 (before the execution journal): its executed flag meant "handed out", treated as finished.
        require((f[0] == "v2" && f.size == 13) || (f[0] == "v3" && f.size == 15))
        val v3 = f[0] == "v3"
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
            shownIds = if (f[12].isEmpty()) emptyList() else f[12].split(L),
            applied = if (v3) f[13].toBooleanStrict() else f[11].toBoolean(),
            attempts = if (v3) f[14].toInt() else 0
        ).also { require(it.questions.size == it.messageIds.size && it.index in 0..it.questions.size) }
    } catch (e: Exception) { null }
}
