package com.scrollguard.commitment

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Hardening brief §7/§9: ten questions (4/4/2) for Sleep, five (2/2/1) everywhere else. */
class ChallengeSpecTest {

    @Test fun sleepSetIsTenQuestionsFourFourTwo() {
        repeat(300) { seed ->
            val set = ArithmeticQuestions.challengeSet(ChallengeSpec.SLEEP, Random(seed))
            assertEquals(10, set.size)
            val math = set.filter { it.operation.isMath }
            assertEquals(4, math.size)
            assertEquals("all three maths operations used", 3, math.map { it.operation }.toSet().size)
            assertEquals(4, set.count { it.operation == Operation.LOGICAL_REASONING })
            assertEquals(2, set.count { it.operation == Operation.GENERAL_KNOWLEDGE })
            assertEquals("no prompt repeated within a challenge", 10, set.map { it.expression }.toSet().size)
            set.forEach { q ->
                assertEquals(4, q.choices.size)
                assertEquals("exactly one correct choice", 1, q.choices.count { it == q.answer })
            }
        }
    }

    @Test fun standardSetUnchanged() {
        repeat(100) { seed ->
            val set = ArithmeticQuestions.challengeSet(ChallengeSpec.STANDARD, Random(seed))
            assertEquals(5, set.size)
            assertEquals(set, ArithmeticQuestions.challengeSet(Random(seed)))
        }
    }

    @Test fun specPerOperation() {
        val sleep = CommitmentOperation.ApplySleepSettings("x", "y")
        assertEquals(ChallengeSpec.SLEEP, ChallengeSpec.forOperation(sleep))
        assertEquals(ChallengeSpec.SLEEP, ChallengeSpec.forOperation(CommitmentOperation.ApplySleepChangeTonight))
        assertEquals(ChallengeSpec.STANDARD, ChallengeSpec.forOperation(CommitmentOperation.EndFocusSession))
        assertEquals(ChallengeSpec.STANDARD, ChallengeSpec.forOperation(CommitmentOperation.DisablePersonalRule("a")))
    }

    @Test fun applySleepSettingsRoundTripsExactPayload() {
        val op = CommitmentOperation.ApplySleepSettings("false~1380~420~1,2,3~10~15~0~com.x%7Cy", "ab12")
        assertEquals(op, CommitmentOperation.decode(op.encode()))
        assertNull(CommitmentOperation.decode("SLEEP_SET:only-one-part"))
    }

    private val pick: MessagePicker = { _, ex, _ ->
        (1..200).map { "m$it" }.firstOrNull { it !in ex }?.let { PickedMessage(it, "c") }
    }

    @Test fun sleepChallengeSurvivesProcessDeathAndAppliesOnlyAfterConfirm() {
        val op = CommitmentOperation.ApplySleepSettings("payload", "fp")
        var s = CommitmentChallenge.start("id", op, Random(3), 1, pick)
        assertEquals(10, s.total)
        s = CommitmentChallenge.decode(CommitmentChallenge.encode(s))!! // process death
        assertEquals(op, s.operation)
        repeat(10) { s = CommitmentChallenge.submit(s, s.current!!.correctIndex, 0, 0, Random(1), { "c" }, pick).first }
        assertEquals(ChallengeStatus.COMPLETED, s.status)
        assertNull("completed but not confirmed is not consent", CommitmentChallenge.claim(s).second)
        val cancelled = CommitmentChallenge.cancel(s)
        assertNull(CommitmentChallenge.claim(CommitmentChallenge.authorize(cancelled)).second)
        val (claimed, out) = CommitmentChallenge.claim(CommitmentChallenge.authorize(s))
        assertNotNull(out)
        assertNull("exactly once", CommitmentChallenge.claim(claimed).second)
        assertTrue(claimed.executed)
    }
}
