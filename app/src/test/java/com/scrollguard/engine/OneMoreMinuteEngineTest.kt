package com.scrollguard.engine

import com.scrollguard.engine.FakeClock.Companion.MIN
import com.scrollguard.omm.OneMoreMinute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Master brief §12: penalty extends the CURRENT deadline, capped, cleared at expiry. */
class OneMoreMinuteEngineTest {
    private val ig = "com.instagram.android"
    private lateinit var clock: FakeClock
    private lateinit var trusted: TrustedClock
    private lateinit var engine: AppCycleEngine
    private val cfg = PenaltyConfig()

    @Before fun setUp() {
        clock = FakeClock(); trusted = TrustedClock(clock, InMemoryClockAnchorStore()); engine = AppCycleEngine(clock, trusted)
    }

    private fun rule(useMin: Long, coolMin: Long) =
        engine.setRules(ig, listOf(SourcedRule(RuleSource.PERSONAL, AppRule.UsageCycle(useMin * MIN, coolMin * MIN))))
    private fun use(ms: Long) { var l = ms; while (l > 0) { val s = minOf(1000L, l); clock.advance(s); engine.recordUsage(ig, s); l -= s } }
    private fun unblockAt() = engine.blockCandidates(ig).single().unblockAtWallMs!!
    private fun remaining() = unblockAt() - trusted.nowWallMs()

    @Test fun ownerExample_warningThenOneMinuteEach_neverReset() {
        rule(10, 5); use(10 * MIN)
        clock.advance(2 * MIN + 40_000L)                         // 2:20 left
        assertEquals(2 * MIN + 20_000L, remaining())
        assertEquals(PenaltyResult.Warning(1), engine.applyReopenPenalty(ig, cfg))
        assertEquals(2 * MIN + 20_000L, remaining())             // warning adds nothing
        val r = engine.applyReopenPenalty(ig, cfg) as PenaltyResult.Added
        assertEquals(60_000L, r.addedMs)
        assertEquals(3 * MIN + 20_000L, remaining())             // 3:20, not 6:00, not a fresh 5:00
        engine.applyReopenPenalty(ig, cfg)
        assertEquals(4 * MIN + 20_000L, remaining())
        clock.advance(30_000L)                                   // elapsed time keeps counting
        assertEquals(3 * MIN + 50_000L, remaining())
    }

    @Test fun capIsCumulativePerCooldown_thenClearedAtExpiry() {
        rule(10, 5); use(10 * MIN)
        engine.applyReopenPenalty(ig, cfg)                       // warning
        var last: PenaltyResult = PenaltyResult.NotApplicable
        repeat(15) { last = engine.applyReopenPenalty(ig, cfg) }
        assertTrue((last as PenaltyResult.Added).reachedCap)
        assertEquals(15 * MIN, last.let { (it as PenaltyResult.Added).totalAddedMs })
        assertTrue(engine.applyReopenPenalty(ig, cfg) is PenaltyResult.AtCap)
        assertEquals(20 * MIN, remaining())                      // 5 base + 15 cap, nothing more
        clock.advance(20 * MIN); engine.tick()
        assertFalse(engine.blockCandidates(ig).isNotEmpty())
        val counters = engine.snapshot().single()
        assertEquals(0L, counters.penaltyAddedMs); assertEquals(0, counters.penaltyAttempts)
        use(10 * MIN)                                            // next cycle: warning again first
        assertEquals(PenaltyResult.Warning(1), engine.applyReopenPenalty(ig, cfg))
    }

    @Test fun notApplicableOutsideACooldownOrWithoutACycle() {
        rule(10, 5); use(3 * MIN)
        assertEquals(PenaltyResult.NotApplicable, engine.applyReopenPenalty(ig, cfg))
        engine.setRules(ig, listOf(SourcedRule(RuleSource.PERSONAL, AppRule.DailyAllowance(1 * MIN))))
        use(2 * MIN)
        assertEquals(PenaltyResult.NotApplicable, engine.applyReopenPenalty(ig, cfg))
    }

    @Test fun penaltySurvivesRestoreAndReboot() {
        rule(10, 5); use(10 * MIN)
        engine.applyReopenPenalty(ig, cfg); engine.applyReopenPenalty(ig, cfg)  // +1 min
        val saved = engine.snapshot()
        val e2 = AppCycleEngine(clock, trusted).apply {
            setRules(ig, listOf(SourcedRule(RuleSource.PERSONAL, AppRule.UsageCycle(10 * MIN, 5 * MIN)))); restore(saved)
        }
        assertEquals(6 * MIN, e2.blockCandidates(ig).single().unblockAtWallMs!! - trusted.nowWallMs())
        clock.reboot(0)                                         // 30 s of boot uptime pass
        // The wall-deadline clamp after a reboot includes the penalty (not just the 5 min base).
        assertEquals(6 * MIN - 30_000L, e2.blockCandidates(ig).single().unblockAtWallMs!! - trusted.nowWallMs())
    }

    @Test fun shorteningCooldownKeepsEarnedPenalty() {
        rule(10, 5); use(10 * MIN)
        engine.applyReopenPenalty(ig, cfg); engine.applyReopenPenalty(ig, cfg)  // +1
        rule(10, 3)
        assertEquals(4 * MIN, remaining())
    }

    @Test fun raisedAllowanceDuringCooldownUnblocksForTheDifference() {
        rule(10, 5); use(10 * MIN)
        assertTrue(engine.blockCandidates(ig).isNotEmpty())
        rule(15, 5)                                              // verified increase
        assertTrue(engine.blockCandidates(ig).isEmpty())         // available at once
        use(5 * MIN - 1000)
        assertTrue(engine.blockCandidates(ig).isEmpty())
        use(1000)
        assertTrue(engine.blockCandidates(ig).isNotEmpty())      // after exactly the difference
        rule(15, 5)                                              // re-save mid-cooldown: still blocked
        assertTrue(engine.blockCandidates(ig).isNotEmpty())
    }

    @Test fun armingRule() {
        assertTrue(OneMoreMinute.isActive(enabledNow = true, commitmentOn = false, armedCycle = null, currentCycle = 0))
        assertFalse(OneMoreMinute.isActive(false, commitmentOn = false, armedCycle = 0, currentCycle = 0))
        // Committed: switching it off mid-cooldown does not release this cooldown...
        assertTrue(OneMoreMinute.isActive(false, commitmentOn = true, armedCycle = 3, currentCycle = 3))
        // ...but does from the next cycle.
        assertFalse(OneMoreMinute.isActive(false, commitmentOn = true, armedCycle = 3, currentCycle = 4))
    }
}
