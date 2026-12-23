package com.scrollguard.engine

import com.scrollguard.engine.FakeClock.Companion.HOUR
import com.scrollguard.engine.FakeClock.Companion.MIN
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek

class PolicyAndClockTest {

    private val pkg = "com.google.android.youtube"

    private fun inputs(
        candidates: List<BlockCandidate> = emptyList(),
        exempt: Boolean = false,
        focus: Boolean = false
    ) = PolicyResolver.Inputs(pkg, exempt, candidates, focus, 7_000L)

    @Test
    fun exemptAlwaysAllowed() {
        val d = PolicyResolver.resolve(inputs(listOf(BlockCandidate(BlockReason.PERSONAL_SCHEDULE, null)), exempt = true, focus = true))
        assertTrue(d is PolicyDecision.Allowed)
    }

    @Test
    fun precedenceOrder_scheduleBeforeDailyBeforeCycleBeforeFocus() {
        val d = PolicyResolver.resolve(inputs(
            listOf(BlockCandidate(BlockReason.PERSONAL_CYCLE_COOLDOWN, 3_000L), BlockCandidate(BlockReason.PERSONAL_SCHEDULE, 4_000L),
                BlockCandidate(BlockReason.PERSONAL_DAILY_LIMIT, 5_000L)),
            focus = true)) as PolicyDecision.Blocked
        assertEquals(BlockReason.PERSONAL_SCHEDULE, d.reason)
        assertEquals(7_000L, d.unblockAtWallMs) // all must lift: max of 3000/4000/5000/7000
    }

    @Test
    fun personalDailyOutranksPersonalCycle() {
        val d = PolicyResolver.resolve(inputs(listOf(BlockCandidate(BlockReason.PERSONAL_CYCLE_COOLDOWN, 1L),
            BlockCandidate(BlockReason.PERSONAL_DAILY_LIMIT, 2L))))
        assertEquals(BlockReason.PERSONAL_DAILY_LIMIT, (d as PolicyDecision.Blocked).reason)
    }

    @Test
    fun indefiniteBlockMakesUnblockTimeUnknown() {
        val d = PolicyResolver.resolve(inputs(listOf(BlockCandidate(BlockReason.PERSONAL_SCHEDULE, null)), focus = true))
        assertEquals(null, (d as PolicyDecision.Blocked).unblockAtWallMs)
    }

    @Test
    fun noCandidatesAndNoFocus_allowed() {
        assertTrue(PolicyResolver.resolve(inputs()) is PolicyDecision.Allowed)
    }

    @Test
    fun trustedClockIgnoresManualWallChangesWithinBoot() {
        val clock = FakeClock()
        val t = TrustedClock(clock, InMemoryClockAnchorStore())
        val start = t.nowWallMs()
        clock.setWallBy(+2 * 24 * HOUR)
        assertEquals(start, t.nowWallMs())
        clock.advance(MIN)
        assertEquals(start + MIN, t.nowWallMs())
        clock.setWallBy(-3 * 24 * HOUR)
        assertEquals(start + MIN, t.nowWallMs())
    }

    @Test
    fun trustedClockFollowsNetworkTimeWhenAutoTimeOn() {
        val clock = FakeClock(autoTime = true)
        val t = TrustedClock(clock, InMemoryClockAnchorStore())
        t.nowWallMs()
        clock.setWallBy(+HOUR) // NTP correction
        assertEquals(clock.wall, t.nowWallMs())
    }

    @Test
    fun trustedClockReanchorsOnReboot_andPersistsAnchor() {
        val clock = FakeClock()
        val store = InMemoryClockAnchorStore()
        TrustedClock(clock, store).nowWallMs()
        clock.reboot(offMs = HOUR)
        val t2 = TrustedClock(clock, store) // fresh process after reboot
        assertEquals(clock.wall, t2.nowWallMs())
        clock.setWallBy(+HOUR)
        assertEquals(clock.wall - HOUR, t2.nowWallMs())
    }

    @Test
    fun trustedClockFallbackWithoutBootCount_usesElapsedRegression() {
        val clock = FakeClock(boot = null)
        val store = InMemoryClockAnchorStore()
        val t = TrustedClock(clock, store)
        t.nowWallMs()
        clock.setWallBy(+HOUR)
        assertEquals(clock.wall - HOUR, t.nowWallMs()) // same boot (elapsed kept growing)
        clock.reboot(offMs = HOUR) // elapsed regressed -> new boot
        assertEquals(clock.wall, TrustedClock(clock, store).nowWallMs())
    }

    @Test
    fun validatorRanges() {
        val v = AppRuleValidator
        assertEquals(emptyList<RuleError>(), v.validate(AppRule.UsageCycle(10 * MIN, 2 * MIN), RuleSource.PERSONAL))
        assertEquals(listOf(RuleError.USAGE_OUT_OF_RANGE, RuleError.COOLDOWN_OUT_OF_RANGE),
            v.validate(AppRule.UsageCycle(0, 25 * HOUR), RuleSource.PERSONAL))
        assertEquals(listOf(RuleError.EMPTY_SCHEDULE), v.validate(AppRule.Schedule(emptyList()), RuleSource.PERSONAL))
        assertEquals(listOf(RuleError.WINDOW_INVALID),
            v.validate(AppRule.Schedule(listOf(ScheduleWindow(setOf(DayOfWeek.MONDAY), 60, 60))), RuleSource.PERSONAL))
    }

    @Test
    fun scheduleCodecRoundTripAndGarbageTolerance() {
        val w = listOf(
            ScheduleWindow(setOf(DayOfWeek.TUESDAY, DayOfWeek.MONDAY), 540, 1020),
            ScheduleWindow(setOf(DayOfWeek.SATURDAY), 1320, 420)
        )
        val enc = ScheduleCodec.encode(w)
        assertEquals("MON,TUE@540-1020|SAT@1320-420", enc)
        assertEquals(w, ScheduleCodec.decode(enc))
        assertEquals(listOf(w[1]), ScheduleCodec.decode("garbage|XYZ@1-2|SAT@1320-420|MON@a-b"))
    }
}
