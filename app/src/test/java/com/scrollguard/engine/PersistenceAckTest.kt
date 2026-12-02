package com.scrollguard.engine

import com.scrollguard.engine.FakeClock.Companion.MIN
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The persistence layer may only acknowledge the exact state it wrote. */
class PersistenceAckTest {
    private val yt = "com.google.android.youtube"

    private fun engine(): AppCycleEngine {
        val clock = FakeClock()
        val e = AppCycleEngine(clock, TrustedClock(clock, InMemoryClockAnchorStore()))
        e.setRules(yt, listOf(SourcedRule(RuleSource.PERSONAL, AppRule.UsageCycle(10 * MIN, 2 * MIN))))
        return e
    }

    @Test fun ackOfCurrentSnapshot_marksClean() {
        val e = engine()
        e.recordUsage(yt, 5_000L)
        assertTrue(e.dirty)
        val (v, _) = e.versionedSnapshot()
        assertTrue(e.markCleanIf(v))
        assertFalse(e.dirty)
    }

    @Test fun usageAfterSnapshot_isNotLostByLateAck() {
        val e = engine()
        e.recordUsage(yt, 5_000L)
        val (v, _) = e.versionedSnapshot()
        e.recordUsage(yt, 3_000L) // arrives while the write for v is in flight
        assertFalse("stale ack must not clear newer changes", e.markCleanIf(v))
        assertTrue(e.dirty)
    }

    @Test fun failedWrite_leavesStateDirtyForRetry() {
        val e = engine()
        e.recordUsage(yt, 5_000L)
        e.versionedSnapshot() // write attempted, failed: no ack
        assertTrue(e.dirty)
    }
}
