package com.scrollguard.commitment

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.scrollguard.motivation.CommitmentCategory
import com.scrollguard.motivation.CommitmentMessage
import com.scrollguard.motivation.CommitmentMessageSelector
import com.scrollguard.motivation.CommitmentTone
import com.scrollguard.motivation.OnboardingPreferences
import kotlin.random.Random

class CommitmentChallengeTest {

    private fun msg(id: String, c: CommitmentCategory, tone: CommitmentTone = CommitmentTone.DIRECT,
                    profiles: Set<String> = setOf("general"), contexts: Set<String> = setOf("general")) =
        CommitmentMessage(id, c.id, "H $id", "S $id", tone, profiles, contexts, null, 1)

    private val library = CommitmentCategory.values().flatMap { c -> (1..30).map { n -> msg("${c.id}-$n", c) } }
    private val byId = library.associateBy { it.id }
    private val selector = CommitmentMessageSelector(java.util.Random(7))
    private val random = Random(7)
    private val pick: MessagePicker = { ctx, ex, used ->
        selector.selectNext(library, ctx, OnboardingPreferences(), ex, used)?.let { PickedMessage(it.id, it.categoryId) }
    }
    private val catalogue: (String) -> String? = { id -> byId[id]?.categoryId }

    private fun start(op: CommitmentOperation = CommitmentOperation.EndFocusSession) =
        CommitmentChallenge.start("c1", op, random, bootCount = 3, pick = pick)

    private fun submit(s: ChallengeState, a: Int?, now: Long = 1_000_000L) =
        CommitmentChallenge.submit(s, a, now, 5_000_000L, random, catalogue, pick)

    @Test fun fiveStagesEachWithDistinctMessageAndDistinctCategory() {
        val s = start()
        assertEquals(5, s.total)
        assertEquals(5, s.messageIds.toSet().size)
        assertEquals(5, s.messageIds.mapNotNull(catalogue).toSet().size)
    }

    @Test fun correctAnswersAdvanceOneStageAtATimeThenComplete() {
        var s = start()
        for (i in 0 until 5) {
            assertEquals(i, s.index)
            val (n, r) = submit(s, s.current!!.correctIndex)
            s = n
            if (i < 4) assertEquals(SubmitResult.Correct(i + 1), r) else assertEquals(SubmitResult.Completed, r)
        }
        assertEquals(ChallengeStatus.COMPLETED, s.status)
        assertEquals(5, s.completedCount)
    }

    @Test fun incorrectKeepsProgress_freshQuestionSameOperation_freshMessage() {
        var s = start()
        s = submit(s, s.current!!.correctIndex).first // stage 1 done
        val before = s.current!!
        val beforeMsg = s.currentMessageId
        val (n, r) = submit(s, (before.correctIndex + 1) % before.choices.size)
        assertEquals(SubmitResult.Incorrect(1, 0), r)
        assertEquals(1, n.index)
        assertEquals(before.operation, n.current!!.operation)
        assertNotEquals(beforeMsg, n.currentMessageId)
        assertEquals("message never repeats within a challenge", n.shownIds.size, n.shownIds.toSet().size)
        // distribution stays 2 maths + 2 logic + 1 GK after replacement, no prompt repeated
        assertEquals(s.questions.map { it.operation }, n.questions.map { it.operation })
        assertEquals(2, n.questions.count { it.operation.isMath })
        assertEquals(2, n.questions.count { it.operation == Operation.LOGICAL_REASONING })
        assertEquals(1, n.questions.count { it.operation == Operation.GENERAL_KNOWLEDGE })
        assertEquals(5, n.questions.map { it.expression }.toSet().size)
    }

    @Test fun progressiveRetryLockAppliesFromThirdFailureAndBlocksOnlySubmissions() {
        var s = start()
        var now = 1_000_000L
        val delays = ArrayList<Int>()
        repeat(9) {
            val (n, r) = submit(s, -1, now)
            val inc = r as SubmitResult.Incorrect
            s = n; delays += inc.retryDelaySeconds
            if (inc.retryDelaySeconds > 0) {
                val (same, locked) = submit(s, s.current!!.correctIndex, now + 500)
                assertTrue(locked is SubmitResult.RetryLocked)
                assertEquals(s, same)
                now += inc.retryDelaySeconds * 1000L
            }
        }
        assertEquals(listOf(0, 0, 10, 20, 30, 40, 50, 60, 60), delays)
        assertEquals(0, s.index)
    }

    @Test fun claimHandsOutOperationExactlyOnce() {
        var s = start(CommitmentOperation.RemoveFromFocusSession("com.android.chrome"))
        assertNull(CommitmentChallenge.claim(s).second) // not completed
        repeat(5) { s = submit(s, s.current!!.correctIndex).first }
        assertEquals(ChallengeStatus.COMPLETED, s.status)
        assertNull("answering is not consent: Confirm change is", CommitmentChallenge.claim(s).second)
        s = CommitmentChallenge.authorize(s)
        val (c1, op1) = CommitmentChallenge.claim(s)
        assertEquals(CommitmentOperation.RemoveFromFocusSession("com.android.chrome"), op1)
        val (_, op2) = CommitmentChallenge.claim(c1)
        assertNull(op2)
    }

    @Test fun continueFocusingCancels_andCancelledChallengeAcceptsNothing() {
        val s = CommitmentChallenge.cancel(start())
        assertEquals(ChallengeStatus.CANCELLED, s.status)
        assertEquals(SubmitResult.NotActive, submit(s, s.current!!.correctIndex).second)
        assertNull(CommitmentChallenge.claim(s).second)
    }

    /** DEC22 P0: "Keep my limit" on the final screen after all five answers changes nothing. */
    @Test fun keepMyLimitAfterCompletingCancelsAndNothingCanExecute() {
        var s = start(CommitmentOperation.DisablePersonalRule("com.instagram.android"))
        repeat(5) { s = submit(s, s.current!!.correctIndex).first }
        s = CommitmentChallenge.cancel(s)
        assertEquals(ChallengeStatus.CANCELLED, s.status)
        assertEquals(ChallengeStatus.CANCELLED, CommitmentChallenge.authorize(s).status)
        assertNull(CommitmentChallenge.claim(CommitmentChallenge.authorize(s)).second)
        // Once authorized, a late Back cannot un-authorize, and execution stays exactly-once.
        var t = start(CommitmentOperation.EndFocusSession)
        repeat(5) { t = submit(t, t.current!!.correctIndex).first }
        t = CommitmentChallenge.authorize(t)
        assertEquals(ChallengeStatus.AUTHORIZED, CommitmentChallenge.cancel(t).status)
    }

    @Test fun naturalExpiryClosesChallengeWithoutAuthorizing() {
        val s = CommitmentChallenge.expire(start())
        assertEquals(ChallengeStatus.EXPIRED, s.status)
        assertNull(CommitmentChallenge.claim(s).second)
    }

    @Test fun codecRoundTripPreservesEverything() {
        var s = start(CommitmentOperation.LoosenPersonalRule("com.instagram.android", "Insta|gram, 📸",
            com.scrollguard.engine.AppRule.UsageCycle(30 * 60_000L, 2 * 60_000L)))
        s = submit(s, s.current!!.correctIndex).first
        s = submit(s, -5).first
        val back = CommitmentChallenge.decode(CommitmentChallenge.encode(s))
        assertEquals(s, back)
        assertNull(CommitmentChallenge.decode("garbage"))
        assertNull(CommitmentChallenge.decode(null))
    }

    @Test fun rebootRederivesRetryDeadlineBoundedByMax() {
        var s = start()
        repeat(8) { s = submit(s, -1, 1_000_000L + it * 100_000L).first }
        val wallDeadline = s.retryUntilWall
        val restored = CommitmentChallenge.restoreAfterBoot(s, currentBoot = 4, nowElapsed = 10_000L, nowWall = wallDeadline - 20_000L)
        assertEquals(10_000L + 20_000L, restored.retryUntilElapsed)
        val clamped = CommitmentChallenge.restoreAfterBoot(s.copy(retryUntilWall = 5_000_000L + 10_000_000L), 4, 0L, 5_000_000L)
        assertEquals(RetryPolicy.MAX_SECONDS * 1000L, clamped.retryUntilElapsed)
        assertEquals(s, CommitmentChallenge.restoreAfterBoot(s, 3, 1L, 1L)) // same boot: untouched
    }

    @Test fun operationCodec() {
        listOf(CommitmentOperation.EndFocusSession, CommitmentOperation.DisablePersonalRule("a.b"),
            CommitmentOperation.LoosenPersonalRule("c.d"), CommitmentOperation.RemoveFromFocusSession("e.f"),
            CommitmentOperation.LoosenPersonalRule("c.d", "Name: with | , symbols",
                com.scrollguard.engine.AppRule.UsageCycle(15 * 60_000L, 5 * 60_000L)),
            CommitmentOperation.LoosenPersonalRule("c.d", "Daily", com.scrollguard.engine.AppRule.DailyAllowance(90 * 60_000L)),
            CommitmentOperation.DeselectPersonalApps(listOf("a.b", "c,d")),
            CommitmentOperation.TurnOffVerification)
            .forEach { assertEquals(it, CommitmentOperation.decode(it.encode())) }
        assertNull(CommitmentOperation.decode("NOPE:x"))
        assertNull(CommitmentOperation.decode("LOOSEN2:broken"))
        // A state from the previous build (no payload) still decodes, as a change to make again.
        assertEquals(CommitmentOperation.LoosenPersonalRule("c.d"), CommitmentOperation.decode("LOOSEN:c.d"))
    }

    @Test fun sharedSelectorFavoursProfileAvoidsRecentAndIsChildSafe() {
        val exam = msg("exam-1", CommitmentCategory.STUDENT_EXAM, profiles = setOf("exam_aspirant"))
        val lib = library + exam
        val sel = CommitmentMessageSelector(java.util.Random(11))
        val withProfile = (1..200).mapNotNull {
            sel.selectNext(lib, Contexts.END_SESSION, OnboardingPreferences(profiles = setOf("exam_aspirant")))?.id
        }
        assertTrue(withProfile.all { it == "exam-1" })
        val recent = library.filter { it.categoryId != CommitmentCategory.DISCIPLINE_GROWTH.id }.map { it.id }.toSet()
        repeat(50) {
            val m = sel.selectNext(library, Contexts.END_SESSION, recentIds = recent)
            assertNotNull(m); assertFalse(m!!.id in recent)
        }
        val intense = msg("x", CommitmentCategory.REALITY_CHECKS, tone = CommitmentTone.INTENSE)
        val gentle = msg("y", CommitmentCategory.REALITY_CHECKS, tone = CommitmentTone.GENTLE)
        repeat(50) { assertEquals("y", sel.selectNext(listOf(intense, gentle), Contexts.END_SESSION, childSafeOnly = true)?.id) }
    }

    @Test fun contextTagsMatchTheBundledLibraryVocabulary() {
        val valid = setOf("end_focus_session", "disable_app_rule", "delete_app_rule", "reduce_commitment", "block_interruption", "general")
        listOf(CommitmentOperation.EndFocusSession, CommitmentOperation.DisablePersonalRule("a"),
            CommitmentOperation.LoosenPersonalRule("a"), CommitmentOperation.RemoveFromFocusSession("a"),
            CommitmentOperation.DeselectPersonalApps(listOf("a")), CommitmentOperation.TurnOffVerification)
            .forEach { assertTrue(it.context, it.context in valid) }
    }

    @Test fun accessiblePathNeedsAReadingPausePerStageAndNoArithmetic() {
        var s = start()
        var now = 1_000L
        val d = CommitmentChallenge.ACK_DWELL_SECONDS * 1000L
        var r = CommitmentChallenge.acknowledge(s, now, now)          // arms stage 1
        assertTrue(r.second is SubmitResult.RetryLocked); s = r.first
        r = CommitmentChallenge.acknowledge(s, now + d - 1, now)      // too early
        assertTrue(r.second is SubmitResult.RetryLocked); assertEquals(0, r.first.index)
        for (stage in 0 until 5) {
            now += d
            r = CommitmentChallenge.acknowledge(s, now, now); s = r.first
        }
        assertEquals(SubmitResult.Completed, r.second)
        assertEquals(ChallengeStatus.COMPLETED, s.status)
        assertFalse(s.executed)
        assertEquals(SubmitResult.NotActive, CommitmentChallenge.acknowledge(s, now + d, now).second)
    }
}
