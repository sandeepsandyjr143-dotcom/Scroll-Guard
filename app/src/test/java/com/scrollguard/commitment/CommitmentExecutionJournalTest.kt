package com.scrollguard.commitment

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/**
 * Personal Edition brief P5: "CommitmentRepository currently claims an operation as executed
 * before applying the requested settings change. If the process dies between claim and execution,
 * an approved change may be silently lost." A process death is simulated by an exception thrown
 * from the apply stage (nothing after it runs, exactly like a kill) followed by reading the
 * journal back from SharedPreferences, as a fresh process would.
 */
@RunWith(RobolectricTestRunner::class)
class CommitmentExecutionJournalTest {
    private lateinit var ctx: Context
    private val applied = AtomicInteger()
    private val noMessage: MessagePicker = { _, _, _ -> null }

    private class ProcessDeath : RuntimeException("simulated process death")

    @Before fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        CommitmentRepository.clearPersisted(ctx)
        CommitmentRepository.applyOverride = null
        applied.set(0)
    }

    @After fun tearDown() { CommitmentRepository.applyOverride = null }

    private fun authorized(op: CommitmentOperation = CommitmentOperation.EndFocusSession): ChallengeState {
        var s = CommitmentChallenge.start("c1", op, Random(7), 1, noMessage)
        while (s.status == ChallengeStatus.IN_PROGRESS) {
            s = CommitmentChallenge.submit(s, s.current!!.correctIndex, 0, 0, Random(1), { null }, noMessage).first
        }
        return CommitmentChallenge.authorize(s).also { CommitmentRepository.save(ctx, it) }
    }

    private fun counting() { CommitmentRepository.applyOverride = { _, _ -> applied.incrementAndGet(); CommitmentRepository.ExecResult.Done } }

    private fun journal() = CommitmentRepository.load(ctx)!!

    @Test fun deathAfterAuthorizeBeforeClaim_recoveredOnNextLaunch() = runBlocking {
        authorized()
        counting()
        assertEquals(CommitmentRepository.ExecResult.Done, CommitmentRepository.executePendingIfAny(ctx))
        assertEquals(1, applied.get())
        assertTrue(journal().applied)
    }

    @Test fun deathAfterClaimBeforeApply_changeIsNotLost() = runBlocking {
        authorized()
        CommitmentRepository.applyOverride = { _, _ -> throw ProcessDeath() }
        runCatching { CommitmentRepository.confirmAndExecute(ctx) }.also { assertTrue(it.exceptionOrNull() is ProcessDeath) }
        val j = journal()
        assertTrue("claim persisted before the change", j.executed)
        assertFalse("but not finished", j.applied)
        counting()
        assertEquals(CommitmentRepository.ExecResult.Done, CommitmentRepository.executePendingIfAny(ctx))
        assertEquals("approved change applied after restart", 1, applied.get())
        assertTrue(journal().applied)
    }

    @Test fun deathAfterApplyBeforeFinish_rerunIsIdempotentAndThenFinal() = runBlocking {
        authorized()
        CommitmentRepository.applyOverride = { _, _ -> applied.incrementAndGet(); throw ProcessDeath() }
        runCatching { CommitmentRepository.executeCompleted(ctx) }
        assertFalse(journal().applied)
        counting()
        assertEquals(CommitmentRepository.ExecResult.Done, CommitmentRepository.executePendingIfAny(ctx))
        assertEquals("re-run once (operations are idempotent)", 2, applied.get())
        assertNull("finished: nothing pending", CommitmentRepository.executePendingIfAny(ctx))
        assertEquals(CommitmentRepository.ExecResult.AlreadyExecuted, CommitmentRepository.confirmAndExecute(ctx))
        assertEquals(2, applied.get())
    }

    @Test fun deathAfterFinish_neverAppliedAgain() = runBlocking {
        authorized()
        counting()
        CommitmentRepository.confirmAndExecute(ctx)
        val restarted = CommitmentChallenge.decode(CommitmentChallenge.encode(journal()))!!
        assertTrue(restarted.applied)
        assertNull(CommitmentRepository.executePendingIfAny(ctx))
        assertEquals(CommitmentRepository.ExecResult.AlreadyExecuted, CommitmentRepository.executeCompleted(ctx))
        assertEquals(1, applied.get())
    }

    @Test fun crashLoopIsBoundedAndReported() = runBlocking {
        authorized()
        CommitmentRepository.applyOverride = { _, _ -> applied.incrementAndGet(); throw ProcessDeath() }
        repeat(CommitmentChallenge.MAX_APPLY_ATTEMPTS) { runCatching { CommitmentRepository.executePendingIfAny(ctx) } }
        assertEquals(CommitmentChallenge.MAX_APPLY_ATTEMPTS, applied.get())
        val r = CommitmentRepository.executePendingIfAny(ctx)
        assertTrue("reported, not silent: $r", r is CommitmentRepository.ExecResult.Failed)
        assertTrue(journal().applied)
        assertNull(CommitmentRepository.executePendingIfAny(ctx))
        assertEquals(CommitmentChallenge.MAX_APPLY_ATTEMPTS, applied.get())
    }

    @Test fun notConfirmedIsNeverExecuted() = runBlocking {
        var s = CommitmentChallenge.start("c2", CommitmentOperation.EndFocusSession, Random(2), 1, noMessage)
        while (s.status == ChallengeStatus.IN_PROGRESS) {
            s = CommitmentChallenge.submit(s, s.current!!.correctIndex, 0, 0, Random(1), { null }, noMessage).first
        }
        CommitmentRepository.save(ctx, s) // COMPLETED, final screen, process died
        counting()
        assertNull(CommitmentRepository.executePendingIfAny(ctx))
        assertEquals(CommitmentRepository.ExecResult.NotCompleted, CommitmentRepository.executeCompleted(ctx))
        assertEquals(0, applied.get())
    }

    @Test fun concurrentCallersApplyOnce() = runBlocking {
        authorized()
        counting()
        val results = (1..8).map { async(kotlinx.coroutines.Dispatchers.IO) { CommitmentRepository.executeCompleted(ctx) } }.awaitAll()
        assertEquals(1, applied.get())
        assertEquals(1, results.count { it == CommitmentRepository.ExecResult.Done })
        assertEquals(7, results.count { it == CommitmentRepository.ExecResult.AlreadyExecuted })
    }

    @Test fun newChallengeNeverOverwritesAnInterruptedOne() = runBlocking {
        authorized()
        CommitmentRepository.applyOverride = { _, _ -> throw ProcessDeath() }
        runCatching { CommitmentRepository.executeCompleted(ctx) }
        counting()
        val next = CommitmentRepository.startOrResume(ctx, CommitmentOperation.TurnOffVerification)
        assertEquals("interrupted change finished before the new challenge", 1, applied.get())
        assertEquals(CommitmentOperation.TurnOffVerification, next.operation)
    }

    @Test fun realOperationIsIdempotentOnRerun() = runBlocking {
        ctx.getSharedPreferences("mm_commitment", Context.MODE_PRIVATE).edit().clear().commit()
        CommitmentSettings.setMode(ctx, CommitmentSettings.Mode.ARITHMETIC)
        authorized(CommitmentOperation.TurnOffVerification)
        // Real apply, then a death before the journal finishes: simulated by restoring the claimed,
        // unfinished journal after the real run.
        assertEquals(CommitmentRepository.ExecResult.Done, CommitmentRepository.executeCompleted(ctx))
        CommitmentRepository.save(ctx, journal().copy(applied = false))
        assertEquals(CommitmentSettings.Mode.OFF, CommitmentSettings.mode(ctx))
        assertEquals(CommitmentRepository.ExecResult.Done, CommitmentRepository.executePendingIfAny(ctx))
        assertEquals(CommitmentSettings.Mode.OFF, CommitmentSettings.mode(ctx))
    }

    @Test fun v2JournalsDecodeSafely() {
        val s = authorized()
        val v3 = CommitmentChallenge.encode(s.copy(executed = true))
        val f = v3.split('\u001F').toMutableList()
        val v2 = (listOf("v2") + f.subList(1, 13)).joinToString("\u001F")
        val old = CommitmentChallenge.decode(v2)!!
        assertTrue("a v2 handed-out operation is treated as finished (never applied twice)", old.applied)
        val pendingV2 = (listOf("v2") + f.subList(1, 11) + "false" + f[12]).joinToString("\u001F")
        assertFalse(CommitmentChallenge.decode(pendingV2)!!.applied)
        assertEquals(s.copy(executed = true), CommitmentChallenge.decode(v3))
    }
}
