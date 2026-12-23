package com.scrollguard.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class ReopenDetectorTest {
    private val self = "com.scrollguard"; private val sysui = "com.android.systemui"
    private val launcher = "launcher"; private val yt = "yt"; private val ig = "ig"
    private fun d() = ReopenDetector(setOf(self, sysui))

    @Test fun firstOpenIsOneAttempt() {
        val r = d()
        assertEquals(setOf(yt), r.observe(setOf(yt), true))
        repeat(5) { assertEquals(emptySet<String>(), r.observe(setOf(yt), true)) } // event burst
    }

    @Test fun blockerShadeAndLockAreNotExits() {
        val r = d(); r.observe(setOf(yt), true)
        assertEquals(emptySet<String>(), r.observe(setOf(self), true))        // our blocker in front
        assertEquals(emptySet<String>(), r.observe(setOf(sysui, yt), true))   // notification shade
        assertEquals(emptySet<String>(), r.observe(emptySet(), true))         // unknown window list
        assertEquals(emptySet<String>(), r.observe(setOf(launcher), false))   // screen off: ignored
        assertEquals(emptySet<String>(), r.observe(setOf(yt), true))
    }

    @Test fun genuineExitThenReopenCountsAgain() {
        val r = d(); r.observe(setOf(yt), true)
        r.observe(setOf(launcher), true)
        assertEquals(setOf(yt), r.observe(setOf(yt), true))
        r.observe(setOf(ig), true)
        assertEquals(setOf(yt), r.observe(setOf(yt), true))
    }

    @Test fun splitScreenKeepsBothEpisodes() {
        val r = d()
        assertEquals(setOf(yt, ig), r.observe(setOf(yt, ig), true))
        assertEquals(emptySet<String>(), r.observe(setOf(ig, yt), true))
    }

    @Test fun restoredEpisodeSurvivesProcessDeath() {
        val a = d(); a.observe(setOf(yt), true)
        val b = d(); b.restore(a.snapshot())
        assertEquals(emptySet<String>(), b.observe(setOf(yt), true))
    }
}
