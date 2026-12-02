package com.scrollguard.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupBlockSnapshotTest {
    @Test fun roundTripKeepsActiveAndIndefiniteCandidates() {
        val snap = mapOf(
            "yt" to listOf(BlockCandidate(BlockReason.PERSONAL_CYCLE_COOLDOWN, 5_000L)),
            "ig" to listOf(BlockCandidate(BlockReason.PARENT_IMMEDIATE, null))
        )
        assertEquals(snap, StartupBlockSnapshot.decode(StartupBlockSnapshot.encode(snap), nowWallMs = 1_000L))
    }

    @Test fun expiredCandidatesAreDropped_soRestartNeverExtendsARestriction() {
        val text = StartupBlockSnapshot.encode(mapOf("yt" to listOf(BlockCandidate(BlockReason.PERSONAL_DAILY_LIMIT, 5_000L))))
        assertTrue(StartupBlockSnapshot.decode(text, nowWallMs = 5_000L).isEmpty())
    }

    @Test fun malformedAndFocusEntriesAreIgnored() {
        val d = StartupBlockSnapshot.decode("yt:BOGUS@1,FOCUS_TIMER@-1;:x;ig:PARENT_SCHEDULE@abc", 0L)
        assertTrue(d.isEmpty())
    }

    @Test fun snapshotFeedsResolverWithParentPrecedence() {
        val cs = StartupBlockSnapshot.decode("yt:PERSONAL_CYCLE_COOLDOWN@9000,PARENT_SCHEDULE@8000", 0L)["yt"]!!
        val d = PolicyResolver.resolve(PolicyResolver.Inputs("yt", false, true, cs, false, null, false, null))
        assertEquals(BlockReason.PARENT_SCHEDULE, (d as PolicyDecision.Blocked).reason)
        assertEquals(9000L, d.unblockAtWallMs)
    }
}
