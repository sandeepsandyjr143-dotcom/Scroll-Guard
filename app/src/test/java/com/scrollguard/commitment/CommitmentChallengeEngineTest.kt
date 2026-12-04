package com.scrollguard.commitment

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Random

@RunWith(RobolectricTestRunner::class)
class CommitmentChallengeEngineTest {

    private lateinit var context: Context
    private var fakeElapsed = 10_000L
    private var fakeWall = 1_700_000_000_000L
    private var fakeBootCount = 1
    private var restrictionActive = true
    private var parentManaged = false
    private var focusRemainingSec: Long? = 600L
    private var executedCount = 0
    private var lastExecutedCommitment: ApplicableCommitment? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        CommitmentChallengeEngine.clearPersisted(context)
        fakeElapsed = 10_000L
        fakeWall = 1_700_000_000_000L
        fakeBootCount = 1
        restrictionActive = true
        parentManaged = false
        focusRemainingSec = 600L
        executedCount = 0
        lastExecutedCommitment = null

        CommitmentChallengeEngine.elapsedNowProvider = { fakeElapsed }
        CommitmentChallengeEngine.wallNowProvider = { fakeWall }
        CommitmentChallengeEngine.bootCountProvider = { fakeBootCount }
        CommitmentChallengeEngine.delegate = object : CommitmentOperationDelegate {
            override fun isRestrictionStillActive(context: Context, commitment: ApplicableCommitment) = restrictionActive
            override fun remainingFocusSeconds(context: Context) = focusRemainingSec
            override fun isParentManaged(context: Context, commitment: ApplicableCommitment) = parentManaged
            override fun executeAuthorizedOperation(context: Context, commitment: ApplicableCommitment): Boolean {
                executedCount++
                lastExecutedCommitment = commitment
                return true
            }
        }
    }

    @After
    fun tearDown() {
        CommitmentChallengeEngine.clearPersisted(context)
        CommitmentChallengeEngine.delegate = DefaultCommitmentOperationDelegate
    }

    @Test
    fun mathGeneratorProducesExact2Add2Sub1MulAndValidAnswers() {
        val random = Random(123)
        repeat(50) {
            val qs = MathQuestionGenerator.generateChallengeSet(random)
            assertEquals(5, qs.size)
            assertEquals(2, qs.count { it.operation == MathOperation.ADDITION })
            assertEquals(2, qs.count { it.operation == MathOperation.SUBTRACTION })
            assertEquals(1, qs.count { it.operation == MathOperation.MULTIPLICATION })
            qs.forEach { q ->
                assertTrue("Answer must be positive: ${q.expression} = ${q.answer}", q.answer > 0)
                assertEquals("Expression mismatch for ${q.expression}", q.answer, solveExpression(q.expression))
            }
        }
    }

    @Test
    fun retryPolicyProgressiveDelaysAndCapAt60s() {
        assertEquals(0L, RetryPolicy.delaySecondsForFailure(1))
        assertEquals(0L, RetryPolicy.delaySecondsForFailure(2))
        assertEquals(10L, RetryPolicy.delaySecondsForFailure(3))
        assertEquals(20L, RetryPolicy.delaySecondsForFailure(4))
        assertEquals(30L, RetryPolicy.delaySecondsForFailure(5))
        assertEquals(40L, RetryPolicy.delaySecondsForFailure(6))
        assertEquals(50L, RetryPolicy.delaySecondsForFailure(7))
        assertEquals(60L, RetryPolicy.delaySecondsForFailure(8))
        assertEquals(60L, RetryPolicy.delaySecondsForFailure(12))
    }

    @Test
    fun sequentialFiveQuestionFlowWithUniqueMessagesAndSingleExecution() {
        val commitment = ApplicableCommitment(RequestedOperation.END_FOCUS_SESSION)
        val initial = CommitmentChallengeEngine.startOrRestore(context, commitment, forceNew = true, random = Random(7))
        assertEquals(1, initial.questionNumber)
        assertEquals(5, initial.totalQuestions)
        assertEquals(ChallengeCompletionStatus.IN_PROGRESS, initial.completionState)

        val seenHeadlines = mutableSetOf<String>()
        val seenCategories = mutableSetOf<String>()

        for (stage in 1..5) {
            val st = CommitmentChallengeEngine.state.value
            assertEquals(stage, st.questionNumber)
            assertTrue("Headline repeated at stage $stage", seenHeadlines.add(st.currentHeadline))
            seenCategories.add(st.messageCategory)

            val ans = solveExpression(st.currentExpression)
            CommitmentChallengeEngine.setInput(context, ans.toString())
            val res = CommitmentChallengeEngine.submitAnswer(context, Random(7))
            assertTrue(res is AnswerValidationResult.Correct)
        }

        val done = CommitmentChallengeEngine.state.value
        assertEquals(ChallengeCompletionStatus.COMPLETED, done.completionState)
        assertEquals(5, done.completedQuestions)
        assertEquals(5, seenCategories.size)
        assertEquals(1, executedCount)
        assertEquals(RequestedOperation.END_FOCUS_SESSION, lastExecutedCommitment?.operation)

        // Duplicate submit cannot execute twice
        CommitmentChallengeEngine.submitAnswer(context)
        assertEquals(1, executedCount)
    }

    @Test
    fun incorrectAnswerPreservesProgressAppliesCooldownAndRefreshesMessage() {
        val commitment = ApplicableCommitment(RequestedOperation.DISABLE_PERSONAL_RULE, packageName = "com.example.app")
        CommitmentChallengeEngine.startOrRestore(context, commitment, forceNew = true, random = Random(11))

        // Solve question 1 correctly
        val ans1 = solveExpression(CommitmentChallengeEngine.state.value.currentExpression)
        CommitmentChallengeEngine.setInput(context, ans1.toString())
        CommitmentChallengeEngine.submitAnswer(context, Random(11))
        assertEquals(2, CommitmentChallengeEngine.state.value.questionNumber)
        assertEquals(1, CommitmentChallengeEngine.state.value.completedQuestions)

        // Fail 3 times on question 2 -> 3rd failure triggers 10s delay
        repeat(3) { attempt ->
            val st = CommitmentChallengeEngine.state.value
            val prevHeadline = st.currentHeadline
            val wrong = solveExpression(st.currentExpression) + 1
            CommitmentChallengeEngine.setInput(context, wrong.toString())
            val res = CommitmentChallengeEngine.submitAnswer(context, Random(11L + attempt))
            assertTrue(res is AnswerValidationResult.Incorrect)
            assertNotEquals(prevHeadline, CommitmentChallengeEngine.state.value.currentHeadline)
        }

        val after3 = CommitmentChallengeEngine.state.value
        assertEquals(2, after3.questionNumber) // progress preserved!
        assertEquals(1, after3.completedQuestions)
        assertEquals(3, after3.incorrectSubmissionCount)
        assertEquals(10L, after3.retrySecondsRemaining)

        // Submitting during cooldown is blocked
        val duringCooldown = CommitmentChallengeEngine.submitAnswer(context)
        assertTrue(duringCooldown is AnswerValidationResult.CooldownActive)

        // Advance clock past 10s cooldown -> can solve question 2
        fakeElapsed += 11_000L
        fakeWall += 11_000L
        val ans2 = solveExpression(CommitmentChallengeEngine.state.value.currentExpression)
        CommitmentChallengeEngine.setInput(context, ans2.toString())
        val afterCooldown = CommitmentChallengeEngine.submitAnswer(context)
        assertTrue(afterCooldown is AnswerValidationResult.Correct)
        assertEquals(3, CommitmentChallengeEngine.state.value.questionNumber)
    }

    @Test
    fun stateRestoresAcrossRecreationAndDeviceReboot() {
        val commitment = ApplicableCommitment(RequestedOperation.END_FOCUS_SESSION)
        CommitmentChallengeEngine.startOrRestore(context, commitment, forceNew = true, random = Random(5))

        // Solve Q1, then fail 3 times on Q2 to create a 10s cooldown
        CommitmentChallengeEngine.setInput(context, solveExpression(CommitmentChallengeEngine.state.value.currentExpression).toString())
        CommitmentChallengeEngine.submitAnswer(context, Random(5))
        repeat(3) { attempt ->
            val wrong = solveExpression(CommitmentChallengeEngine.state.value.currentExpression) + 1
            CommitmentChallengeEngine.setInput(context, wrong.toString())
            CommitmentChallengeEngine.submitAnswer(context, Random(5L + attempt))
        }
        val expectedExpr = CommitmentChallengeEngine.state.value.currentExpression

        // Simulate reboot: bootCount increments, elapsedRealtime resets to 500ms, wall clock +4s
        fakeBootCount = 2
        fakeElapsed = 500L
        fakeWall += 4_000L

        val restored = CommitmentChallengeEngine.startOrRestore(context, commitment, forceNew = false)
        assertEquals(2, restored.questionNumber)
        assertEquals(1, restored.completedQuestions)
        assertEquals(3, restored.incorrectSubmissionCount)
        assertEquals(expectedExpr, restored.currentExpression)
        assertEquals(6L, restored.retrySecondsRemaining)
    }

    @Test
    fun naturalRestrictionExpiryCancelsChallengeWithoutExecuting() {
        val commitment = ApplicableCommitment(RequestedOperation.END_FOCUS_SESSION)
        CommitmentChallengeEngine.startOrRestore(context, commitment, forceNew = true)

        restrictionActive = false
        CommitmentChallengeEngine.tick(context)

        assertEquals(ChallengeCompletionStatus.EXPIRED_NATURALLY, CommitmentChallengeEngine.state.value.completionState)
        assertEquals(0, executedCount)
    }

    @Test
    fun continueFocusingPreservesRestrictionAndCancelsChallenge() {
        val commitment = ApplicableCommitment(RequestedOperation.END_FOCUS_SESSION)
        CommitmentChallengeEngine.startOrRestore(context, commitment, forceNew = true)
        CommitmentChallengeEngine.continueFocusing(context)

        assertEquals(ChallengeCompletionStatus.CANCELLED, CommitmentChallengeEngine.state.value.completionState)
        assertEquals(0, executedCount)
        assertTrue(restrictionActive)
    }

    @Test
    fun parentPolicyCannotBeBypassedByChallenge() {
        parentManaged = true
        val commitment = ApplicableCommitment(RequestedOperation.DISABLE_PERSONAL_RULE, packageName = "com.parent.blocked")
        val st = CommitmentChallengeEngine.startOrRestore(context, commitment, forceNew = true)
        assertEquals(ChallengeCompletionStatus.CANCELLED, st.completionState)
        assertEquals(0, executedCount)
    }

    @Test
    fun accessibleModeCompletes5StagesWithoutArithmetic() {
        val commitment = ApplicableCommitment(RequestedOperation.END_FOCUS_SESSION)
        val st = CommitmentChallengeEngine.startOrRestore(context, commitment, forceNew = true, accessibleMode = true)
        assertTrue(st.isAccessibleMode)
        repeat(5) {
            CommitmentChallengeEngine.completeAccessibleStage(context)
        }
        assertEquals(ChallengeCompletionStatus.COMPLETED, CommitmentChallengeEngine.state.value.completionState)
        assertEquals(1, executedCount)
    }

    private fun solveExpression(expr: String): Int {
        val norm = expr.replace("−", "-").replace("×", "*").trim()
        if (!norm.contains("=")) {
            val parts = norm.split(" ")
            return when {
                parts.size == 3 && parts[1] == "+" -> parts[0].toInt() + parts[2].toInt()
                parts.size == 5 && parts[1] == "+" && parts[3] == "+" -> parts[0].toInt() + parts[2].toInt() + parts[4].toInt()
                parts.size == 3 && parts[1] == "-" -> parts[0].toInt() - parts[2].toInt()
                parts.size == 5 && parts[1] == "-" && parts[3] == "-" -> parts[0].toInt() - parts[2].toInt() - parts[4].toInt()
                parts.size == 3 && parts[1] == "*" -> parts[0].toInt() * parts[2].toInt()
                else -> error("Unsupported expr: $expr")
            }
        }
        val (lhs, rhs) = norm.split("=").map { it.trim() }
        if (rhs == "?") return solveExpression(lhs)
        val target = rhs.toInt()
        val p = lhs.split(" ")
        return when (p[1]) {
            "+" -> if (p[0] == "?") target - p[2].toInt() else target - p[0].toInt()
            "-" -> if (p[0] == "?") target + p[2].toInt() else p[0].toInt() - target
            "*" -> if (p[0] == "?") target / p[2].toInt() else target / p[0].toInt()
            else -> error("Unsupported eq: $expr")
        }
    }
}
