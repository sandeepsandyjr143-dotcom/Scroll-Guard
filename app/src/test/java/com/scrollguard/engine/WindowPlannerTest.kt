package com.scrollguard.engine

import com.scrollguard.engine.WindowPlanner.Box
import com.scrollguard.engine.WindowPlanner.Window
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Window scenarios from the Recent Apps / floating-window device recordings (HyperOS). */
class WindowPlannerTest {
    private val screen = Box(0, 0, 1220, 2712)
    private val own = "com.scrollguard"
    private val yt = "com.google.android.youtube"
    private val ig = "com.instagram.android"
    private val launcher = "com.miui.home"
    private val calc = "com.miui.calculator"

    private val restricted = setOf(yt, ig)
    private var decideCalls = 0
    private val decide: (String) -> PolicyDecision = { pkg ->
        decideCalls++
        if (pkg in restricted) PolicyDecision.Blocked(pkg, BlockReason.FOCUS_TIMER, 1_000L)
        else PolicyDecision.Allowed(pkg)
    }

    private fun app(id: Int, pkg: String?, b: Box, layer: Int, pip: Boolean = false) =
        Window(id, pkg, b, layer, isApplication = true, pip = pip)

    private fun plan(vararg w: Window) = WindowPlanner.plan(w.toList(), screen, own, decide)

    @Test fun fullScreenRestrictedApp_coveredImmediatelyAndBlockScreenRequested() {
        val p = plan(app(1, yt, screen, 10))
        assertEquals(listOf(yt), p.covers.map { it.pkg })
        assertEquals(yt, p.fullScreen?.packageName)
    }

    @Test fun blockScreenInFront_restrictedAppBehindIsNotCoveredTwice() {
        // BlockActivity (own, full screen) above YouTube: no overlay, no second launch.
        val p = plan(app(2, own, screen, 20), app(1, yt, screen, 10))
        assertTrue(p.covers.isEmpty())
        assertNull(p.fullScreen)
    }

    @Test fun launcherOrRecentsInFront_staleRestrictedWindowBehindGetsNoOverlay() {
        // HyperOS keeps enumerating YouTube behind the launcher / Recents: must not be covered.
        val p = plan(app(3, launcher, screen, 30), app(1, yt, screen, 10))
        assertTrue(p.covers.isEmpty())
        assertNull(p.fullScreen)
    }

    @Test fun floatingRestrictedWindowOverLauncher_isCoveredEvenWhenNotActive() {
        val floating = Box(100, 600, 900, 1500)
        val p = plan(app(4, yt, floating, 40), app(3, launcher, screen, 30))
        assertEquals(1, p.covers.size)
        assertEquals(floating, p.covers[0].primary)
        assertNull("floating window is not full screen", p.fullScreen)
    }

    @Test fun unrelatedFloatingAppOverRestrictedFullScreen_isLeftUncovered() {
        val floating = Box(100, 600, 900, 1500)
        val p = plan(app(5, calc, floating, 40), app(1, yt, screen, 10))
        val cover = p.covers.single()
        assertNull("YouTube is not the top window", p.fullScreen)
        // No fragment may overlap the calculator.
        assertTrue(cover.fragments.none { it.intersects(floating) })
        assertEquals(screen.area - floating.area, cover.fragments.sumOf { it.area })
    }

    @Test fun splitScreen_onlyRestrictedPaneCovered() {
        val top = Box(0, 0, 1220, 1340)
        val bottom = Box(0, 1372, 1220, 2712)
        val p = plan(app(6, yt, top, 20), app(7, calc, bottom, 20))
        assertEquals(listOf(yt), p.covers.map { it.pkg })
        assertEquals(top, p.covers[0].primary)
        assertNull(p.fullScreen)
    }

    @Test fun pictureInPicture_coveredButNeverFullScreen() {
        val pip = Box(700, 2000, 1180, 2270)
        val p = plan(app(8, yt, pip, 50, pip = true), app(3, launcher, screen, 30))
        assertEquals(listOf(yt), p.covers.map { it.pkg })
        assertNull(p.fullScreen)
    }

    @Test fun twoRestrictedApps_bothVisible_bothCovered_oneDecisionPerPackage() {
        val left = Box(0, 0, 600, 2712)
        val right = Box(620, 0, 1220, 2712)
        val p = plan(app(9, yt, left, 20), app(10, ig, right, 20), app(11, yt, Box(0, 0, 10, 10), 5))
        assertEquals(setOf(yt, ig), p.covers.map { it.pkg }.toSet())
        assertEquals("decision is computed once per package per pass", 2, decideCalls)
    }

    @Test fun unrestrictedFullScreen_nothingToDo() {
        val p = plan(app(12, calc, screen, 10))
        assertTrue(p.covers.isEmpty())
        assertNull(p.fullScreen)
    }

    @Test fun nonApplicationWindows_neverHideRestrictedContent() {
        // Notification shade / IME are not TYPE_APPLICATION: YouTube behind them stays covered.
        val shade = Window(13, "com.android.systemui", screen, 99, isApplication = false)
        val p = WindowPlanner.plan(listOf(shade, app(1, yt, screen, 10)), screen, own, decide)
        assertNotNull(p.fullScreen)
    }

    @Test fun visibleFragments_exactSubtraction() {
        val a = Box(0, 0, 100, 100)
        assertEquals(0L, WindowPlanner.visibleArea(a, listOf(Box(-5, -5, 200, 200))))
        assertEquals(10_000L - 2_500L, WindowPlanner.visibleArea(a, listOf(Box(50, 50, 150, 150))))
        assertEquals(10_000L - 400L, WindowPlanner.visibleArea(a, listOf(Box(40, 40, 60, 60))))
        assertEquals(10_000L, WindowPlanner.visibleArea(a, listOf(Box(200, 200, 300, 300))))
    }

    // ── Block-screen handoff (DEC04 P0): the cover stays until BlockActivity has drawn ──

    @Test fun handoffPending_coverHeldWhileOwnBlockScreenIsAboveRestrictedWindow() {
        val p = WindowPlanner.plan(
            listOf(app(2, own, screen, 20), app(1, yt, screen, 10)), screen, own, decide, setOf(yt)
        )
        assertEquals(1, p.covers.size)
        assertTrue(p.covers.single().handoff)
        assertNull("no second block-screen launch for a held cover", p.fullScreen)
    }

    @Test fun handoffDone_coverDropped() {
        val p = WindowPlanner.plan(listOf(app(2, own, screen, 20), app(1, yt, screen, 10)), screen, own, decide)
        assertTrue(p.covers.isEmpty())
    }

    @Test fun handoffPending_launcherAboveRestrictedWindow_neverHeld() {
        // User went Home before the block screen drew: holding would paint over the launcher.
        val p = WindowPlanner.plan(
            listOf(app(3, launcher, screen, 30), app(1, yt, screen, 10)), screen, own, decide, setOf(yt)
        )
        assertTrue(p.covers.isEmpty())
    }

    @Test fun handoffPending_unrestrictedAppIsNeverHeld() {
        val p = WindowPlanner.plan(
            listOf(app(2, own, screen, 20), app(1, calc, screen, 10)), screen, own, decide, setOf(calc)
        )
        assertTrue(p.covers.isEmpty())
    }
}
