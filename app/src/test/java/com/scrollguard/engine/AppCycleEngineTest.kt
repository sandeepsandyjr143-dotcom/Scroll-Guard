package com.scrollguard.engine

import com.scrollguard.engine.FakeClock.Companion.HOUR
import com.scrollguard.engine.FakeClock.Companion.MIN
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDateTime

class AppCycleEngineTest {

    private val yt = "com.google.android.youtube"
    private val chrome = "com.android.chrome"
    private lateinit var clock: FakeClock
    private lateinit var trusted: TrustedClock
    private lateinit var engine: AppCycleEngine

    @Before
    fun setUp() {
        clock = FakeClock()
        trusted = TrustedClock(clock, InMemoryClockAnchorStore())
        engine = AppCycleEngine(clock, trusted)
    }

    private fun cycle(pkg: String, useMin: Long, coolMin: Long, source: RuleSource = RuleSource.PERSONAL) =
        engine.setRules(pkg, engine.rulesFor(pkg).filter { it.source != source || it.rule !is AppRule.UsageCycle } +
            SourcedRule(source, AppRule.UsageCycle(useMin * MIN, coolMin * MIN)))

    /** Simulates foreground use: time passes AND is credited (as the accountant would, per second). */
    private fun use(pkg: String, ms: Long) {
        var left = ms
        while (left > 0) { val step = minOf(1_000L, left); clock.advance(step); engine.recordUsage(pkg, step); left -= step }
    }

    private fun blocked(pkg: String) = engine.blockCandidates(pkg).isNotEmpty()
    private fun remaining(pkg: String, source: RuleSource = RuleSource.PERSONAL) =
        engine.cycleProgress(pkg).first { it.source == source }.remainingMs

    @Test
    fun youtubeScenario_pausesWhileClosed_thenCooldownOnElapsedTime_thenReplenishes() {
        cycle(yt, 10, 2)
        use(yt, 4 * MIN)                      // use 4 minutes
        clock.advance(1 * HOUR)               // closed for an hour — nothing credited
        engine.tick()
        assertEquals(6 * MIN, remaining(yt))  // remaining stays 6 minutes
        assertFalse(blocked(yt))

        use(yt, 6 * MIN)                      // use the remaining 6
        assertTrue(blocked(yt))
        val c = engine.blockCandidates(yt).single()
        assertEquals(BlockReason.PERSONAL_CYCLE_COOLDOWN, c.reason)
        assertEquals(trusted.nowWallMs() + 2 * MIN, c.unblockAtWallMs)

        clock.advance(2 * MIN - 1)            // cooldown is elapsed time, no usage needed
        assertTrue(blocked(yt))
        clock.advance(1)
        assertFalse(blocked(yt))
        assertEquals(10 * MIN, remaining(yt)) // fresh 10-minute allowance
        assertEquals(1, engine.cycleProgress(yt).single().cycleIndex)
    }

    /** DEC22 item 6, the owner's example: 10 min use -> 5 min blocked -> 10 min -> repeat. */
    @Test
    fun ownerScenario_tenOnFiveOff_repeats_savesUnusedAllowance_neverNegative() {
        cycle(yt, 10, 5)
        repeat(3) { round ->
            use(yt, 3 * MIN); clock.advance(20 * MIN); engine.tick()   // leave mid-allowance
            assertEquals("unused allowance kept (round $round)", 7 * MIN, remaining(yt))
            use(yt, 7 * MIN)
            assertTrue(blocked(yt))
            assertEquals(0L, remaining(yt))
            use(yt, 30_000L)                                            // foreground during cooldown
            assertEquals("never negative", 0L, remaining(yt))
            clock.advance(5 * MIN - 30_000L)
            assertFalse(blocked(yt))
            assertEquals(10 * MIN, remaining(yt))
        }
        assertEquals(3, engine.cycleProgress(yt).single().cycleIndex)
    }

    /** Re-saving the same rule, or a verified increase, must not reset the running timer. */
    @Test
    fun ruleResaveOrIncreaseNeverResetsUsedTime() {
        cycle(yt, 10, 5)
        use(yt, 4 * MIN)
        cycle(yt, 10, 5)
        assertEquals(6 * MIN, remaining(yt))
        cycle(yt, 15, 5)
        assertEquals(11 * MIN, remaining(yt))
        use(yt, 11 * MIN)
        assertTrue(blocked(yt))
        cycle(yt, 15, 5) // re-save mid-cooldown: still blocked, cooldown not restarted or lifted
        assertTrue(blocked(yt))
        clock.advance(5 * MIN)
        assertFalse(blocked(yt))
    }

    @Test
    fun independentCountersPerPackage() {
        cycle(yt, 10, 2)
        cycle(chrome, 15, 3)
        use(yt, 10 * MIN)
        assertTrue(blocked(yt))
        assertFalse(blocked(chrome))
        assertEquals(15 * MIN, remaining(chrome))
        use(chrome, 14 * MIN)
        assertEquals(1 * MIN, remaining(chrome))
        // YouTube cooldown (2 min) has long expired after 14 minutes of Chrome use.
        engine.tick()
        assertFalse(blocked(yt))
        use(chrome, 1 * MIN)
        assertTrue(blocked(chrome))
        assertEquals(trusted.nowWallMs() + 3 * MIN, engine.blockCandidates(chrome).single().unblockAtWallMs)
    }

    @Test
    fun usageDuringCooldownIsNotCredited() {
        cycle(yt, 1, 2)
        use(yt, 1 * MIN)
        assertTrue(blocked(yt))
        engine.recordUsage(yt, 30_000L) // e.g. a stray interval while the block screen opens
        clock.advance(2 * MIN)
        assertFalse(blocked(yt))
        assertEquals(1 * MIN, remaining(yt))
    }

    @Test
    fun cooldownAnchoredToThresholdCrossing_notFlushTime() {
        cycle(yt, 1, 2)
        clock.advance(70_000L)
        engine.recordUsage(yt, 70_000L) // one late flush covering 10 s past the threshold
        val unblock = engine.blockCandidates(yt).single().unblockAtWallMs!!
        assertEquals(trusted.nowWallMs() - 10_000L + 2 * MIN, unblock)
    }

    @Test
    fun cooldownSurvivesRebootUsingWallDeadline() {
        cycle(yt, 1, 10)
        use(yt, 1 * MIN)
        val saved = engine.snapshot()
        clock.reboot(offMs = 3 * MIN, uptimeAfterBootMs = 30_000L) // 3.5 min of the 10 have passed
        val fresh = AppCycleEngine(clock, TrustedClock(clock, InMemoryClockAnchorStore()))
        fresh.setRules(yt, engine.rulesFor(yt))
        fresh.restore(saved)
        assertTrue(fresh.blockCandidates(yt).isNotEmpty())
        clock.advance(6 * MIN + 29_000L)
        assertTrue(fresh.blockCandidates(yt).isNotEmpty())
        clock.advance(1_000L)
        assertTrue(fresh.blockCandidates(yt).isEmpty())
    }

    @Test
    fun clockSetBackwardsAcrossRebootCannotLengthenCooldownBeyondConfigured() {
        cycle(yt, 1, 2)
        use(yt, 1 * MIN)
        val saved = engine.snapshot()
        clock.reboot(offMs = 0, uptimeAfterBootMs = 1_000L)
        clock.setWallBy(-5 * HOUR) // wall deadline now looks 5 h away
        val fresh = AppCycleEngine(clock, TrustedClock(clock, InMemoryClockAnchorStore()))
        fresh.setRules(yt, engine.rulesFor(yt)); fresh.restore(saved)
        fresh.tick() // the service ticks on connect, right after boot: rebases the cooldown here
        assertTrue(fresh.blockCandidates(yt).isNotEmpty())
        clock.advance(2 * MIN) // at most one configured cooldown from the rebase, never 5 h
        assertTrue(fresh.blockCandidates(yt).isEmpty())
    }

    @Test
    fun wallClockChangeWithinBootDoesNotAffectCooldown() {
        cycle(yt, 1, 10)
        use(yt, 1 * MIN)
        clock.setWallBy(+3 * HOUR)
        assertTrue(blocked(yt))
        clock.advance(10 * MIN)
        assertFalse(blocked(yt))
    }

    @Test
    fun processRecreation_restoresRemainingAllowance() {
        cycle(yt, 10, 2)
        use(yt, 4 * MIN)
        val saved = engine.snapshot()
        val fresh = AppCycleEngine(clock, trusted)
        fresh.setRules(yt, engine.rulesFor(yt))
        fresh.restore(saved)
        assertEquals(6 * MIN, fresh.cycleProgress(yt).single().remainingMs)
    }

    @Test
    fun parentAndPersonalCyclesCountIndependently() {
        cycle(yt, 10, 2, RuleSource.PERSONAL)
        cycle(yt, 5, 30, RuleSource.PARENT)
        use(yt, 5 * MIN)
        val reasons = engine.blockCandidates(yt).map { it.reason }
        assertEquals(listOf(BlockReason.PARENT_CYCLE_COOLDOWN), reasons)
        // The same 5 minutes counted toward the personal cycle too, independently.
        assertEquals(5 * MIN, remaining(yt, RuleSource.PERSONAL))
    }

    @Test
    fun loweringAllowanceBelowUsageStartsCooldownImmediately() {
        cycle(yt, 10, 2)
        use(yt, 6 * MIN)
        cycle(yt, 5, 2)
        assertTrue(blocked(yt))
    }

    @Test
    fun shorteningCooldownShortensRunningOne_lengtheningDoesNotExtend() {
        cycle(yt, 1, 10)
        use(yt, 1 * MIN)
        cycle(yt, 1, 3)
        clock.advance(3 * MIN)
        assertFalse(blocked(yt))

        use(yt, 1 * MIN)
        cycle(yt, 1, 30)
        clock.advance(3 * MIN)
        assertFalse(blocked(yt))
    }

    @Test
    fun removingRuleClearsCounters() {
        cycle(yt, 10, 2)
        use(yt, 4 * MIN)
        engine.setRules(yt, emptyList())
        assertTrue(engine.snapshot().isEmpty())
        cycle(yt, 10, 2)
        assertEquals(10 * MIN, remaining(yt))
    }

    @Test
    fun personalDailyAllowance_blocksUntilMidnight_andResets() {
        engine.setRules(yt, listOf(SourcedRule(RuleSource.PERSONAL, AppRule.DailyAllowance(30 * MIN))))
        use(yt, 30 * MIN)
        val c = engine.blockCandidates(yt).single()
        assertEquals(BlockReason.PERSONAL_DAILY_LIMIT, c.reason)
        assertEquals(trusted.nextMidnightWallMs(), c.unblockAtWallMs)
        clock.advance(14 * HOUR) // 10:30 -> 00:30 next day
        assertFalse(blocked(yt))
        assertEquals(0L, engine.personalDailyUsedMs(yt))
    }

    @Test
    fun personalDailyAllowance_notResetByManualClockChange() {
        engine.setRules(yt, listOf(SourcedRule(RuleSource.PERSONAL, AppRule.DailyAllowance(30 * MIN))))
        use(yt, 30 * MIN)
        clock.setWallBy(+24 * HOUR)
        assertTrue(blocked(yt))
        clock.setWallBy(-48 * HOUR)
        assertTrue(blocked(yt))
    }

    @Test
    fun immediateBlockOnlyHonouredFromParent() {
        engine.setRules(yt, listOf(SourcedRule(RuleSource.PARENT, AppRule.ImmediateBlock)))
        assertEquals(BlockReason.PARENT_IMMEDIATE, engine.blockCandidates(yt).single().reason)
        assertNull(engine.blockCandidates(yt).single().unblockAtWallMs)
        engine.setRules(yt, listOf(SourcedRule(RuleSource.PERSONAL, AppRule.ImmediateBlock)))
        assertTrue(engine.blockCandidates(yt).isEmpty())
    }

    @Test
    fun scheduleWindows_sameDayAndOvernight() {
        val zone = clock.zone
        val wd = setOf(DayOfWeek.MONDAY) // 2026-11-30 is a Monday
        val windows = listOf(ScheduleWindow(wd, 9 * 60, 11 * 60))
        val at1030 = LocalDateTime.of(2026, 11, 30, 10, 30).atZone(zone)
        assertEquals(LocalDateTime.of(2026, 11, 30, 11, 0).atZone(zone).toInstant().toEpochMilli(),
            AppCycleEngine.activeWindowEnd(windows, at1030))
        assertNull(AppCycleEngine.activeWindowEnd(windows, LocalDateTime.of(2026, 11, 30, 11, 0).atZone(zone)))
        assertNull(AppCycleEngine.activeWindowEnd(windows, LocalDateTime.of(2026, 12, 1, 10, 0).atZone(zone)))

        val night = listOf(ScheduleWindow(wd, 22 * 60, 7 * 60)) // Mon 22:00 -> Tue 07:00
        assertEquals(LocalDateTime.of(2026, 12, 1, 7, 0).atZone(zone).toInstant().toEpochMilli(),
            AppCycleEngine.activeWindowEnd(night, LocalDateTime.of(2026, 11, 30, 23, 0).atZone(zone)))
        assertEquals(LocalDateTime.of(2026, 12, 1, 7, 0).atZone(zone).toInstant().toEpochMilli(),
            AppCycleEngine.activeWindowEnd(night, LocalDateTime.of(2026, 12, 1, 6, 59).atZone(zone)))
        assertNull(AppCycleEngine.activeWindowEnd(night, LocalDateTime.of(2026, 12, 1, 22, 30).atZone(zone)))
    }

    @Test
    fun snapshotMarksDirtyOnlyOnChange() {
        cycle(yt, 10, 2)
        engine.markClean()
        engine.tick()
        assertFalse(engine.dirty)
        use(yt, 1_000L)
        assertTrue(engine.dirty)
    }
}
