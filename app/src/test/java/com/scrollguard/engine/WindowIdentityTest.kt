package com.scrollguard.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Device recordings 2026-12-24 (POCO F6 / HyperOS): a restricted window whose root node is
 *  unreadable must keep its identity, so its cover is never dropped for a pass. */
class WindowIdentityTest {

    @Test fun rootReadIsLearnedAndSurvivesNullRoot() {
        val id = WindowIdentity()
        assertEquals("com.instagram.android", id.resolve(7, "com.instagram.android", true, null))
        // 1 s tick pass: no event, root momentarily unreadable, window no longer active.
        assertEquals("com.instagram.android", id.resolve(7, null, false, null))
    }

    @Test fun stateChangeEventNamesWindowWhoseRootIsNeverReadable() {
        // Dual App clone: events are delivered, content retrieval refused.
        val id = WindowIdentity()
        id.onStateChanged(42, "com.whatsapp")
        repeat(10) { assertEquals("com.whatsapp", id.resolve(42, null, false, null)) }
    }

    @Test fun activeWindowFallsBackToLatestStateChange() {
        val id = WindowIdentity()
        id.onStateChanged(-1, "com.instagram.android") // platform gave no window id
        assertEquals("com.instagram.android", id.resolve(3, null, true, null))
        assertNull("inactive unknown window stays unknown", id.resolve(4, null, false, null))
    }

    @Test fun departedWindowsAreForgotten() {
        val id = WindowIdentity()
        id.resolve(1, "com.google.android.youtube", false, null)
        id.retain(setOf(2))
        assertNull(id.known(1))
        assertNull("a recycled id is never attributed to the old app", id.resolve(1, null, false, null))
    }

    @Test fun freshRootReadWinsOverLearnedIdentity() {
        val id = WindowIdentity()
        id.onStateChanged(5, "com.a")
        assertEquals("com.b", id.resolve(5, "com.b", false, null))
        assertEquals("com.b", id.resolve(5, null, false, null))
    }

    @Test fun plannerKeepsCoverWhenIdentityResolvesUnreadableWindow() {
        val id = WindowIdentity()
        id.onStateChanged(9, "com.instagram.android")
        val screen = WindowPlanner.Box(0, 0, 1080, 2400)
        val pkg = id.resolve(9, null, false, null)
        val plan = WindowPlanner.plan(
            listOf(WindowPlanner.Window(9, pkg, screen, 1, true)), screen, "com.scrollguard",
            { p -> PolicyDecision.Blocked(p, BlockReason.PERSONAL_CYCLE_COOLDOWN, null) })
        assertEquals(1, plan.covers.size)
        assertEquals("com.instagram.android", plan.fullScreen?.packageName)
    }
}
