package com.scrollguard.engine

import com.scrollguard.engine.PolicyResolver.Source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** DEC04 §9: rule OFF during a session / under a parent policy must still report the block. */
class PolicySourcesTest {
    private fun inputs(
        focus: Boolean = false, personal: Boolean = false, parent: Boolean = false,
        parentActive: Boolean = true, parentDaily: Boolean = false, exempt: Boolean = false
    ) = PolicyResolver.Inputs(
        packageName = "com.android.chrome", exempt = exempt, parentControlsActive = parentActive,
        engineCandidates = buildList {
            if (personal) add(BlockCandidate(BlockReason.PERSONAL_CYCLE_COOLDOWN, 10L))
            if (parent) add(BlockCandidate(BlockReason.PARENT_SCHEDULE, 20L))
        },
        parentDailyExhausted = parentDaily, parentDailyResetsAtWallMs = 30L,
        focusTimerBlocked = focus, focusTimerUnblockAtWallMs = if (focus) 40L else null
    )

    @Test fun ruleOffDuringSession_stillBlockedByFocusSessionOnly() {
        val i = inputs(focus = true, personal = false)
        assertEquals(setOf(Source.FOCUS_SESSION), PolicyResolver.activeSources(i))
        assertTrue(PolicyResolver.resolve(i) is PolicyDecision.Blocked)
    }

    @Test fun personalAndFocusBothReported() =
        assertEquals(setOf(Source.FOCUS_SESSION, Source.PERSONAL_RULE), PolicyResolver.activeSources(inputs(focus = true, personal = true)))

    @Test fun parentReportedOnlyWhenParentControlsActive() {
        assertEquals(setOf(Source.PARENT), PolicyResolver.activeSources(inputs(parent = true)))
        assertEquals(setOf(Source.PARENT), PolicyResolver.activeSources(inputs(parentDaily = true)))
        assertTrue(PolicyResolver.activeSources(inputs(parent = true, parentDaily = true, parentActive = false)).isEmpty())
    }

    @Test fun nothingActive_allowedAndNoSources() {
        val i = inputs()
        assertTrue(PolicyResolver.activeSources(i).isEmpty())
        assertTrue(PolicyResolver.resolve(i) is PolicyDecision.Allowed)
    }

    @Test fun exemptNeverRestricted() =
        assertTrue(PolicyResolver.activeSources(inputs(focus = true, personal = true, parent = true, exempt = true)).isEmpty())

    @Test fun sourcesAgreeWithDecisionForEveryCombination() {
        for (mask in 0 until 32) {
            val i = inputs(focus = mask and 1 != 0, personal = mask and 2 != 0, parent = mask and 4 != 0,
                parentActive = mask and 8 != 0, parentDaily = mask and 16 != 0)
            assertEquals("mask=$mask", PolicyResolver.resolve(i) is PolicyDecision.Blocked, PolicyResolver.activeSources(i).isNotEmpty())
        }
    }
}
