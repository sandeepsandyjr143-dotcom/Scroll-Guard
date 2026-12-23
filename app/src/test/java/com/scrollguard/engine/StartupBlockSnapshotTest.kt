package com.scrollguard.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupBlockSnapshotTest {
    @Test fun roundTripKeepsActiveAndIndefiniteCandidates() {
        val snap = mapOf(
            "yt" to listOf(BlockCandidate(BlockReason.PERSONAL_CYCLE_COOLDOWN, 5_000L)),
            "ig" to listOf(BlockCandidate(BlockReason.PERSONAL_SCHEDULE, null))
        )
        assertEquals(snap, StartupBlockSnapshot.decode(StartupBlockSnapshot.encode(snap), nowWallMs = 1_000L))
    }

    @Test fun expiredCandidatesAreDropped_soRestartNeverExtendsARestriction() {
        val text = StartupBlockSnapshot.encode(mapOf("yt" to listOf(BlockCandidate(BlockReason.PERSONAL_DAILY_LIMIT, 5_000L))))
        assertTrue(StartupBlockSnapshot.decode(text, nowWallMs = 5_000L).isEmpty())
    }

    @Test fun malformedAndFocusEntriesAreIgnored() {
        val d = StartupBlockSnapshot.decode("yt:BOGUS@1,FOCUS_TIMER@-1;:x;ig:PERSONAL_SCHEDULE@abc", 0L)
        assertTrue(d.isEmpty())
    }

    /** A snapshot written by the combined build may hold PARENT_* reasons: they are dropped, so an
     *  upgrade can never resurrect a parent restriction from the startup cache. */
    @Test fun legacyParentReasonsAreDropped() {
        val d = StartupBlockSnapshot.decode("yt:PARENT_IMMEDIATE@-1,PERSONAL_CYCLE_COOLDOWN@9000;ig:PARENT_SCHEDULE@8000", 0L)
        assertEquals(mapOf("yt" to listOf(BlockCandidate(BlockReason.PERSONAL_CYCLE_COOLDOWN, 9000L))), d)
    }

    @Test fun snapshotFeedsResolverWithPrecedence() {
        val cs = StartupBlockSnapshot.decode("yt:PERSONAL_CYCLE_COOLDOWN@9000,PERSONAL_SCHEDULE@8000", 0L)["yt"]!!
        val d = PolicyResolver.resolve(PolicyResolver.Inputs("yt", false, cs, false, null))
        assertEquals(BlockReason.PERSONAL_SCHEDULE, (d as PolicyDecision.Blocked).reason)
        assertEquals(9000L, d.unblockAtWallMs)
    }
}
