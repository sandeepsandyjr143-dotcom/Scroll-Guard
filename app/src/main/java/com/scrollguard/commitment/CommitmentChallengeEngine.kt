package com.scrollguard.commitment

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import com.scrollguard.TimerService
import com.scrollguard.TimerState
import com.scrollguard.engine.BlockReason
import com.scrollguard.engine.PolicyDecision
import com.scrollguard.engine.android.EnforcementCoordinator
import com.scrollguard.motivation.CommitmentCategory
import com.scrollguard.motivation.CommitmentMessage
import com.scrollguard.motivation.MotivationRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Random

/**
 * Abstraction for checking whether the target restriction is still active and
 * executing only the authorized operation upon 5-stage completion.
 * Injectable for unit tests.
 */
interface CommitmentOperationDelegate {
    fun isRestrictionStillActive(context: Context, commitment: ApplicableCommitment): Boolean
    fun remainingFocusSeconds(context: Context): Long?
    fun isParentManaged(context: Context, commitment: ApplicableCommitment): Boolean
    fun executeAuthorizedOperation(context: Context, commitment: ApplicableCommitment): Boolean
}

object DefaultCommitmentOperationDelegate : CommitmentOperationDelegate {
    private const val TAG = "CommitmentOpDelegate"

    override fun isRestrictionStillActive(context: Context, commitment: ApplicableCommitment): Boolean {
        return when (commitment.operation) {
            RequestedOperation.END_FOCUS_SESSION -> {
                TimerState.load(context.applicationContext)
                TimerState.isRunning()
            }
            RequestedOperation.DISABLE_PERSONAL_RULE,
            RequestedOperation.DELETE_PERSONAL_RULE,
            RequestedOperation.REDUCE_COMMITMENT -> {
                val pkg = commitment.packageName ?: return true
                val d = EnforcementCoordinator.decide(pkg)
                d is PolicyDecision.Blocked && !d.reason.isParent && d.reason != BlockReason.FOCUS_TIMER
            }
            RequestedOperation.RELEASE_DEVICE_OWNER,
            RequestedOperation.VERIFY_GENERIC -> true
        }
    }

    override fun remainingFocusSeconds(context: Context): Long? {
        return if (TimerState.isRunning()) TimerState.getRemainingSeconds() else null
    }

    override fun isParentManaged(context: Context, commitment: ApplicableCommitment): Boolean {
        val pkg = commitment.packageName ?: return false
        val d = EnforcementCoordinator.decide(pkg)
        return d is PolicyDecision.Blocked && d.reason.isParent
    }

    override fun executeAuthorizedOperation(context: Context, commitment: ApplicableCommitment): Boolean {
        if (isParentManaged(context, commitment)) {
            Log.w(TAG, "Refused to execute math-verified operation on parent-managed policy")
            return false
        }
        return when (commitment.operation) {
            RequestedOperation.END_FOCUS_SESSION -> {
                val app = context.applicationContext
                TimerState.load(app)
                if (!TimerState.isRunning()) return false
                val stopIntent = Intent(app, TimerService::class.java).apply { action = "RESET" }
                runCatching { app.startService(stopIntent) }
                TimerState.reset(app)
                true
            }
            // Rule/DeviceOwner operations return RESULT_OK to their specific caller (MainActivity/SettingsActivity)
            // which executes only that single pending operation.
            RequestedOperation.DISABLE_PERSONAL_RULE,
            RequestedOperation.DELETE_PERSONAL_RULE,
            RequestedOperation.REDUCE_COMMITMENT,
            RequestedOperation.RELEASE_DEVICE_OWNER,
            RequestedOperation.VERIFY_GENERIC -> true
        }
    }
}

/**
 * Authoritative local state machine for the 5-stage psychological commitment engine.
 * Owns question generation, message selection, progressive retry delays, persistence
 * across process death / reboot, natural expiry detection, and single-shot authorization.
 */
object CommitmentChallengeEngine {
    private const val PREFS = "sg_commitment_challenge"
    private const val TOTAL_QUESTIONS = 5

    private const val KEY_ACTIVE = "active"
    private const val KEY_OP = "op"
    private const val KEY_PKG = "pkg"
    private const val KEY_RULE_TYPE = "rule_type"
    private const val KEY_DESC = "desc"
    private const val KEY_INDEX = "q_index"
    private const val KEY_COMPLETED_COUNT = "completed_count"
    private const val KEY_QUESTIONS = "questions"
    private const val KEY_MSG_ID = "msg_id"
    private const val KEY_USED_MSG_IDS = "used_msg_ids"
    private const val KEY_USED_CATS = "used_cats"
    private const val KEY_FAILURES = "failures"
    private const val KEY_RETRY_ELAPSED = "retry_elapsed"
    private const val KEY_RETRY_WALL = "retry_wall"
    private const val KEY_BOOT_COUNT = "boot_count"
    private const val KEY_STATUS = "status"
    private const val KEY_OP_EXECUTED = "op_executed"
    private const val KEY_INPUT = "input"
    private const val KEY_ACCESSIBLE = "accessible"

    @Volatile
    var delegate: CommitmentOperationDelegate = DefaultCommitmentOperationDelegate

    @Volatile
    var elapsedNowProvider: () -> Long = { SystemClock.elapsedRealtime() }

    @Volatile
    var wallNowProvider: () -> Long = { System.currentTimeMillis() }

    @Volatile
    var bootCountProvider: (Context) -> Int = { ctx ->
        try {
            Settings.Global.getInt(ctx.contentResolver, Settings.Global.BOOT_COUNT, -1)
        } catch (_: Exception) {
            -1
        }
    }

    private val _state = MutableStateFlow(CommitmentChallengeUiState.EMPTY)
    val state: StateFlow<CommitmentChallengeUiState> = _state.asStateFlow()

    private var commitment = ApplicableCommitment(RequestedOperation.END_FOCUS_SESSION)
    private var questions: MutableList<MathQuestion> = mutableListOf()
    private var currentIndex = 0
    private var completedCount = 0
    private var currentMessage: CommitmentMessage? = null
    private val usedMessageIds = LinkedHashSet<String>()
    private val usedCategories = LinkedHashSet<String>()
    private var incorrectCount = 0
    private var retryDeadlineElapsedMs = 0L
    private var retryDeadlineWallMs = 0L
    private var completionStatus = ChallengeCompletionStatus.IN_PROGRESS
    private var operationExecuted = false
    private var currentInput = ""
    private var lastValidation: AnswerValidationResult = AnswerValidationResult.Idle
    private var isAccessibleMode = false

    @Synchronized
    fun startOrRestore(
        context: Context,
        requested: ApplicableCommitment,
        forceNew: Boolean = false,
        accessibleMode: Boolean = CommitmentVerificationPrefs.getMode(context) == CommitmentVerificationMode.ACCESSIBLE_MINDFUL_PAUSE,
        random: Random = Random()
    ): CommitmentChallengeUiState {
        val app = context.applicationContext

        // Never allow math challenge to bypass parent-managed restrictions
        if (delegate.isParentManaged(app, requested)) {
            completionStatus = ChallengeCompletionStatus.CANCELLED
            publishState(app)
            return _state.value
        }

        // Check if restriction already naturally expired before starting
        if (!delegate.isRestrictionStillActive(app, requested)) {
            clearPersisted(app)
            commitment = requested
            completionStatus = ChallengeCompletionStatus.EXPIRED_NATURALLY
            publishState(app)
            return _state.value
        }

        if (!forceNew && restoreIfMatching(app, requested)) {
            // Re-check natural expiry after restore
            if (!delegate.isRestrictionStillActive(app, requested)) {
                clearPersisted(app)
                completionStatus = ChallengeCompletionStatus.EXPIRED_NATURALLY
            }
            publishState(app)
            return _state.value
        }

        // Start a brand-new 5-stage challenge
        commitment = requested
        questions = MathQuestionGenerator.generateChallengeSet(random).toMutableList()
        currentIndex = 0
        completedCount = 0
        usedMessageIds.clear()
        usedCategories.clear()
        incorrectCount = 0
        retryDeadlineElapsedMs = 0L
        retryDeadlineWallMs = 0L
        completionStatus = ChallengeCompletionStatus.IN_PROGRESS
        operationExecuted = false
        currentInput = ""
        lastValidation = AnswerValidationResult.Idle
        isAccessibleMode = accessibleMode

        currentMessage = MotivationRepository.selectNextCommitmentMessage(
            context = app,
            challengeContext = requested.operation.contextTag,
            excludeIds = usedMessageIds,
            excludeCategories = usedCategories
        ).also { msg ->
            usedMessageIds.add(msg.id)
            usedCategories.add(msg.categoryId)
        }

        persist(app)
        publishState(app)
        return _state.value
    }

    @Synchronized
    fun appendDigit(context: Context, digit: Char) {
        if (completionStatus != ChallengeCompletionStatus.IN_PROGRESS || isAccessibleMode) return
        if (!digit.isDigit()) return
        val maxLen = questions.getOrNull(currentIndex)?.answer?.toString()?.length ?: 4
        if (currentInput.length < maxLen) {
            currentInput += digit
            if (lastValidation !is AnswerValidationResult.CooldownActive) {
                lastValidation = AnswerValidationResult.Idle
            }
            persist(context.applicationContext)
            publishState(context.applicationContext)
        }
    }

    @Synchronized
    fun deleteDigit(context: Context) {
        if (completionStatus != ChallengeCompletionStatus.IN_PROGRESS || isAccessibleMode) return
        if (currentInput.isNotEmpty()) {
            currentInput = currentInput.dropLast(1)
            if (lastValidation !is AnswerValidationResult.CooldownActive) {
                lastValidation = AnswerValidationResult.Idle
            }
            persist(context.applicationContext)
            publishState(context.applicationContext)
        }
    }

    @Synchronized
    fun setInput(context: Context, input: String) {
        if (completionStatus != ChallengeCompletionStatus.IN_PROGRESS || isAccessibleMode) return
        currentInput = input.filter { it.isDigit() }.take(6)
        if (lastValidation !is AnswerValidationResult.CooldownActive) {
            lastValidation = AnswerValidationResult.Idle
        }
        persist(context.applicationContext)
        publishState(context.applicationContext)
    }

    @Synchronized
    fun submitAnswer(context: Context, random: Random = Random()): AnswerValidationResult {
        val app = context.applicationContext
        if (completionStatus != ChallengeCompletionStatus.IN_PROGRESS) {
            return lastValidation
        }

        if (!delegate.isRestrictionStillActive(app, commitment)) {
            clearPersisted(app)
            completionStatus = ChallengeCompletionStatus.EXPIRED_NATURALLY
            publishState(app)
            return lastValidation
        }

        val nowElapsed = elapsedNowProvider()
        if (retryDeadlineElapsedMs > nowElapsed) {
            val remSec = ((retryDeadlineElapsedMs - nowElapsed + 999L) / 1000L).coerceAtLeast(1L)
            lastValidation = AnswerValidationResult.CooldownActive(remSec)
            publishState(app)
            return lastValidation
        }

        val q = questions.getOrNull(currentIndex) ?: return AnswerValidationResult.Idle
        val parsed = currentInput.toIntOrNull()
        if (parsed == q.answer) {
            advanceStage(app)
            return AnswerValidationResult.Correct
        } else {
            incorrectCount++
            val delaySec = RetryPolicy.delaySecondsForFailure(incorrectCount)
            if (delaySec > 0L) {
                retryDeadlineElapsedMs = nowElapsed + delaySec * 1000L
                retryDeadlineWallMs = wallNowProvider() + delaySec * 1000L
            } else {
                retryDeadlineElapsedMs = 0L
                retryDeadlineWallMs = 0L
            }
            currentInput = ""
            // Generate fresh question of the same operation to preserve 2+2+1 distribution,
            // and pick a fresh psychological message for the retry.
            questions[currentIndex] = MathQuestionGenerator.generateSingle(q.operation, random)
            pickNextMessageForStage(app)

            lastValidation = AnswerValidationResult.Incorrect(incorrectCount, delaySec)
            persist(app)
            publishState(app)
            return lastValidation
        }
    }

    @Synchronized
    fun completeAccessibleStage(context: Context) {
        val app = context.applicationContext
        if (completionStatus != ChallengeCompletionStatus.IN_PROGRESS || !isAccessibleMode) return
        if (!delegate.isRestrictionStillActive(app, commitment)) {
            clearPersisted(app)
            completionStatus = ChallengeCompletionStatus.EXPIRED_NATURALLY
            publishState(app)
            return
        }
        advanceStage(app)
    }

    @Synchronized
    fun tick(context: Context) {
        val app = context.applicationContext
        if (completionStatus == ChallengeCompletionStatus.IN_PROGRESS &&
            !delegate.isRestrictionStillActive(app, commitment)
        ) {
            clearPersisted(app)
            completionStatus = ChallengeCompletionStatus.EXPIRED_NATURALLY
        }
        publishState(app)
    }

    @Synchronized
    fun continueFocusing(context: Context) {
        val app = context.applicationContext
        completionStatus = ChallengeCompletionStatus.CANCELLED
        clearPersisted(app)
        publishState(app)
    }

    private fun advanceStage(app: Context) {
        completedCount++
        currentInput = ""
        lastValidation = AnswerValidationResult.Correct
        if (currentIndex >= TOTAL_QUESTIONS - 1) {
            completionStatus = ChallengeCompletionStatus.COMPLETED
            if (!operationExecuted && delegate.isRestrictionStillActive(app, commitment)) {
                operationExecuted = delegate.executeAuthorizedOperation(app, commitment)
            }
            clearPersisted(app)
            publishState(app)
        } else {
            currentIndex++
            pickNextMessageForStage(app)
            persist(app)
            publishState(app)
        }
    }

    private fun pickNextMessageForStage(app: Context) {
        val next = MotivationRepository.selectNextCommitmentMessage(
            context = app,
            challengeContext = commitment.operation.contextTag,
            excludeIds = usedMessageIds,
            excludeCategories = usedCategories
        )
        currentMessage = next
        usedMessageIds.add(next.id)
        usedCategories.add(next.categoryId)
    }

    private fun publishState(app: Context) {
        val nowElapsed = elapsedNowProvider()
        val retryRemaining = if (retryDeadlineElapsedMs > nowElapsed) {
            ((retryDeadlineElapsedMs - nowElapsed + 999L) / 1000L).coerceAtLeast(0L)
        } else {
            0L
        }
        val q = questions.getOrNull(currentIndex)
        val msg = currentMessage
        _state.value = CommitmentChallengeUiState(
            questionNumber = (currentIndex + 1).coerceIn(1, TOTAL_QUESTIONS),
            totalQuestions = TOTAL_QUESTIONS,
            currentExpression = q?.expression ?: "",
            expectedAnswerLength = q?.answer?.toString()?.length ?: 2,
            currentHeadline = msg?.headline ?: "",
            currentSupportingMessage = msg?.supportingMessage ?: "",
            currentReflectionQuestion = msg?.reflectionQuestion,
            messageCategory = msg?.let { CommitmentCategory.displayNameFor(it.categoryId) } ?: "",
            remainingFocusDurationSeconds = delegate.remainingFocusSeconds(app),
            currentInput = currentInput,
            answerValidationResult = lastValidation,
            incorrectSubmissionCount = incorrectCount,
            retryDeadlineElapsedMs = retryDeadlineElapsedMs,
            retrySecondsRemaining = retryRemaining,
            completionState = completionStatus,
            requestedOperation = commitment.operation,
            applicableCommitment = commitment,
            completedQuestions = completedCount,
            isAccessibleMode = isAccessibleMode
        )
    }

    private fun persist(app: Context) {
        val serializedQuestions = questions.joinToString(";;") { q ->
            "${q.operation.name}|${q.format.name}|${q.expression}|${q.answer}"
        }
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ACTIVE, completionStatus == ChallengeCompletionStatus.IN_PROGRESS)
            .putString(KEY_OP, commitment.operation.name)
            .putString(KEY_PKG, commitment.packageName)
            .putString(KEY_RULE_TYPE, commitment.ruleType)
            .putString(KEY_DESC, commitment.description)
            .putInt(KEY_INDEX, currentIndex)
            .putInt(KEY_COMPLETED_COUNT, completedCount)
            .putString(KEY_QUESTIONS, serializedQuestions)
            .putString(KEY_MSG_ID, currentMessage?.id)
            .putString(KEY_USED_MSG_IDS, usedMessageIds.joinToString(","))
            .putString(KEY_USED_CATS, usedCategories.joinToString(","))
            .putInt(KEY_FAILURES, incorrectCount)
            .putLong(KEY_RETRY_ELAPSED, retryDeadlineElapsedMs)
            .putLong(KEY_RETRY_WALL, retryDeadlineWallMs)
            .putInt(KEY_BOOT_COUNT, bootCountProvider(app))
            .putString(KEY_STATUS, completionStatus.name)
            .putBoolean(KEY_OP_EXECUTED, operationExecuted)
            .putString(KEY_INPUT, currentInput)
            .putBoolean(KEY_ACCESSIBLE, isAccessibleMode)
            .apply()
    }

    private fun restoreIfMatching(app: Context, requested: ApplicableCommitment): Boolean {
        val p = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!p.getBoolean(KEY_ACTIVE, false)) return false
        val op = runCatching { RequestedOperation.valueOf(p.getString(KEY_OP, "")!!) }.getOrNull() ?: return false
        val savedCommitment = ApplicableCommitment(
            operation = op,
            packageName = p.getString(KEY_PKG, null),
            ruleType = p.getString(KEY_RULE_TYPE, null),
            description = p.getString(KEY_DESC, "") ?: ""
        )
        if (!savedCommitment.matches(requested)) return false

        val rawQs = p.getString(KEY_QUESTIONS, "") ?: ""
        val parsedQs = rawQs.split(";;").mapNotNull { entry ->
            val parts = entry.split('|')
            if (parts.size != 4) return@mapNotNull null
            val qOp = runCatching { MathOperation.valueOf(parts[0]) }.getOrNull() ?: return@mapNotNull null
            val qFmt = runCatching { MathQuestionFormat.valueOf(parts[1]) }.getOrNull() ?: return@mapNotNull null
            val ans = parts[3].toIntOrNull() ?: return@mapNotNull null
            MathQuestion(qOp, qFmt, parts[2], ans)
        }
        if (parsedQs.size != TOTAL_QUESTIONS) return false

        commitment = savedCommitment
        questions = parsedQs.toMutableList()
        currentIndex = p.getInt(KEY_INDEX, 0).coerceIn(0, TOTAL_QUESTIONS - 1)
        completedCount = p.getInt(KEY_COMPLETED_COUNT, 0).coerceIn(0, TOTAL_QUESTIONS)
        incorrectCount = p.getInt(KEY_FAILURES, 0).coerceAtLeast(0)
        operationExecuted = p.getBoolean(KEY_OP_EXECUTED, false)
        currentInput = p.getString(KEY_INPUT, "") ?: ""
        isAccessibleMode = p.getBoolean(KEY_ACCESSIBLE, false)
        completionStatus = ChallengeCompletionStatus.IN_PROGRESS
        lastValidation = AnswerValidationResult.Idle

        usedMessageIds.clear()
        p.getString(KEY_USED_MSG_IDS, "")?.split(',')?.filter { it.isNotEmpty() }?.let { usedMessageIds.addAll(it) }
        usedCategories.clear()
        p.getString(KEY_USED_CATS, "")?.split(',')?.filter { it.isNotEmpty() }?.let { usedCategories.addAll(it) }

        val msgId = p.getString(KEY_MSG_ID, null)
        currentMessage = msgId?.let { MotivationRepository.findCommitmentMessageById(app, it) }
            ?: MotivationRepository.selectNextCommitmentMessage(
                app, commitment.operation.contextTag, usedMessageIds, usedCategories
            )

        // Handle monotonic elapsedRealtime vs reboot
        val savedBoot = p.getInt(KEY_BOOT_COUNT, -1)
        val nowBoot = bootCountProvider(app)
        val savedElapsed = p.getLong(KEY_RETRY_ELAPSED, 0L)
        val savedWall = p.getLong(KEY_RETRY_WALL, 0L)
        val nowElapsed = elapsedNowProvider()
        val nowWall = wallNowProvider()

        if (savedBoot != -1 && nowBoot != -1 && savedBoot != nowBoot) {
            // Device rebooted: re-anchor monotonic deadline from remaining wall-clock time
            val wallRem = (savedWall - nowWall).coerceIn(0L, RetryPolicy.MAX_RETRY_DELAY_SECONDS * 1000L)
            retryDeadlineElapsedMs = if (wallRem > 0L) nowElapsed + wallRem else 0L
            retryDeadlineWallMs = if (wallRem > 0L) nowWall + wallRem else 0L
        } else {
            retryDeadlineElapsedMs = savedElapsed
            retryDeadlineWallMs = savedWall
        }
        return true
    }

    internal fun clearPersisted(app: Context) {
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }
}
