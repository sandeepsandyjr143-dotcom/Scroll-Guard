package com.scrollguard.engine

import com.scrollguard.engine.ForegroundAccountant.Observation
import com.scrollguard.engine.UsageEventReconciler.Event
import com.scrollguard.engine.UsageEventReconciler.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ForegroundAccountantTest {

    private val yt = "com.google.android.youtube"
    private val chrome = "com.android.chrome"
    private val all: (String) -> Boolean = { true }

    private fun ForegroundAccountant.run(vararg obs: Observation, countable: (String) -> Boolean = all) =
        obs.mapNotNull { observe(it, countable) }

    private fun on(pkg: String?, t: Long) = Observation(pkg, screenInteractive = true, keyguardLocked = false, atElapsedMs = t)

    @Test
    fun countsForegroundAndSplitsOnAppSwitch() {
        val a = ForegroundAccountant()
        val out = a.run(on(yt, 0), on(yt, 1000), on(chrome, 2500), on(chrome, 3000))
        assertEquals(listOf(UsageInterval(yt, 0, 1000), UsageInterval(yt, 1000, 2500), UsageInterval(chrome, 2500, 3000)), out)
    }

    @Test
    fun pausesWhenAppCloses() {
        val a = ForegroundAccountant()
        val out = a.run(on(yt, 0), on("com.launcher", 1000), on("com.launcher", 60_000), on(yt, 61_000), on(yt, 62_000))
        assertEquals(1000L + 1000L, out.filter { it.packageName == yt }.sumOf { it.durationMs })
    }

    @Test
    fun screenOffAndLockscreenNotCounted() {
        val a = ForegroundAccountant()
        val out = a.run(
            on(yt, 0),
            Observation(yt, screenInteractive = false, keyguardLocked = false, atElapsedMs = 1000), // screen off
            Observation(yt, false, false, 2000),
            Observation(yt, true, true, 3000),   // screen on, still on keyguard
            Observation(yt, true, true, 4000),
            on(yt, 5000),                        // unlocked
            on(yt, 6000)
        )
        assertEquals(listOf(UsageInterval(yt, 0, 1000), UsageInterval(yt, 5000, 6000)), out)
    }

    @Test
    fun blockedPackageNotCounted() {
        val a = ForegroundAccountant()
        val out = a.run(on(yt, 0), on(yt, 1000), on(yt, 2000)) { false }
        assertEquals(emptyList<UsageInterval>(), out)
    }

    @Test
    fun delayedOutOfOrderCallbackNeitherCreditsNorRewinds() {
        val a = ForegroundAccountant()
        val out = a.run(on(yt, 0), on(yt, 2000), on(chrome, 1500), on(yt, 3000))
        assertEquals(listOf(UsageInterval(yt, 0, 2000), UsageInterval(yt, 2000, 3000)), out)
        val total = out.sumOf { it.durationMs }
        assertEquals(3000L, total)
    }

    @Test
    fun unverifiedGapIsCapped() {
        val a = ForegroundAccountant(maxUnverifiedGapMs = 5000)
        val out = a.run(on(yt, 0), on(yt, 600_000))
        assertEquals(listOf(UsageInterval(yt, 0, 5000)), out)
    }

    @Test
    fun noDoubleCountingAcrossManyObservations() {
        val a = ForegroundAccountant()
        val obs = (0..100).map { on(yt, it * 1000L) } + (0..100).map { on(yt, it * 1000L) } // replays ignored
        val total = a.run(*obs.toTypedArray()).sumOf { it.durationMs }
        assertEquals(100_000L, total)
    }

    @Test
    fun closeCreditsFinalSpan() {
        val a = ForegroundAccountant()
        a.observe(on(yt, 0), all)
        assertEquals(UsageInterval(yt, 0, 800), a.close(800))
        assertNull(a.close(900))
    }

    @Test
    fun reconcilerBuildsIntervalsFromUsageEvents() {
        val events = listOf(
            Event(yt, Kind.RESUMED, 1_000),
            Event(null, Kind.SCREEN_NON_INTERACTIVE, 5_000),
            Event(null, Kind.SCREEN_INTERACTIVE, 9_000),
            Event(null, Kind.KEYGUARD_SHOWN, 9_000),
            Event(null, Kind.KEYGUARD_HIDDEN, 10_000),
            Event(yt, Kind.PAUSED, 12_000),
            Event(chrome, Kind.RESUMED, 12_000),
            Event(chrome, Kind.PAUSED, 20_000)
        )
        val totals = UsageEventReconciler.intervals(events, fromWallMs = 2_000, toWallMs = 15_000)
        assertEquals(mapOf(yt to (3_000L + 2_000L), chrome to 3_000L), totals)
    }

    /** Brief §8: recovered use from before midnight must not reduce today's allowance. */
    @Test
    fun recoveredUsageAcrossMidnightCreditsOnlyToday() {
        val midnight = 1_000_000_000L
        val lastAccounted = midnight - 30 * 60_000L          // process died 23:30
        val events = listOf(
            Event("com.video", Kind.RESUMED, midnight - 20 * 60_000L), // 23:40 opened
            Event("com.video", Kind.PAUSED, midnight + 10 * 60_000L)   // 00:10 closed
        )
        val from = UsageEventReconciler.creditableFrom(lastAccounted, midnight)
        assertEquals(midnight, from)
        val today = UsageEventReconciler.intervals(events, from, midnight + 60 * 60_000L)
        assertEquals("only the 10 minutes after midnight", mapOf("com.video" to 10 * 60_000L), today)
        // Same day: nothing is clipped.
        assertEquals(lastAccounted, UsageEventReconciler.creditableFrom(lastAccounted, lastAccounted - 1))
    }
}
