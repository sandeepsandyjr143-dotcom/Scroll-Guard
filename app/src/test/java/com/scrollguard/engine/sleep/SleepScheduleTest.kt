package com.scrollguard.engine.sleep

import com.scrollguard.engine.PolicyResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

class SleepScheduleTest {
    private val utc = ZoneId.of("UTC")
    private val on = SleepSchedule(enabled = true)
    private fun at(s: String, z: ZoneId = utc): ZonedDateTime = LocalDateTime.parse(s).atZone(z)
    private fun ms(s: String, z: ZoneId = utc) = at(s, z).toInstant().toEpochMilli()

    @Test fun defaultsMatchSpec() {
        val d = SleepSchedule()
        assertEquals(false, d.enabled)
        assertEquals(23 * 60, d.startMinute); assertEquals(7 * 60, d.endMinute)
        assertEquals(7, d.days.size)
        assertEquals(10 * 60_000L, d.freeAllowanceMs)
        assertEquals(15, d.bedtimeReminderMinutes); assertEquals(0, d.morningProtectionMinutes)
        assertTrue(SleepScheduleValidator.validate(d).isEmpty())
    }

    @Test fun validatorRejectsBadValues() {
        val e = SleepScheduleValidator.validate(on.copy(startMinute = 60, endMinute = 60, days = emptySet(),
            freeAllowanceMs = -1, bedtimeReminderMinutes = 7, morningProtectionMinutes = 20))
        assertTrue(e.containsAll(listOf(SleepScheduleError.SAME_START_AND_END, SleepScheduleError.NO_DAYS,
            SleepScheduleError.ALLOWANCE_OUT_OF_RANGE, SleepScheduleError.BAD_REMINDER, SleepScheduleError.BAD_MORNING)))
        assertTrue(SleepScheduleValidator.validate(on.copy(freeAllowanceMs = 0)).isEmpty()) // zero allowed
    }

    @Test fun disabledHasNoWindow() {
        assertNull(SleepWindows.current(SleepSchedule(enabled = false), at("2026-03-02T23:30")))
    }

    @Test fun crossesMidnightAndBelongsToStartDay() {
        val w = SleepWindows.current(on, at("2026-03-03T02:00"))!! // Tue 02:00 → Monday's night
        assertEquals("2026-03-02@1380", w.id)
        assertEquals(ms("2026-03-02T23:00"), w.startWallMs)
        assertEquals(ms("2026-03-03T07:00"), w.endWallMs)
        assertEquals(SleepPhase.SLEEP, SleepWindows.phase(w, ms("2026-03-03T02:00")))
        assertNull(SleepWindows.current(on, at("2026-03-03T07:00"))) // end exclusive
        assertNull(SleepWindows.current(on, at("2026-03-02T22:59")))
    }

    @Test fun sameDayWindow() {
        val s = on.copy(startMinute = 13 * 60, endMinute = 15 * 60)
        val w = SleepWindows.current(s, at("2026-03-02T14:00"))!!
        assertEquals(ms("2026-03-02T15:00"), w.endWallMs)
    }

    @Test fun onlySelectedDaysStartANight() {
        val s = on.copy(days = setOf(DayOfWeek.FRIDAY))
        assertNull(SleepWindows.current(s, at("2026-03-02T23:30"))) // Monday
        // Friday's night still covers Saturday morning
        assertEquals("2026-03-06@1380", SleepWindows.current(s, at("2026-03-07T03:00"))!!.id)
    }

    @Test fun weekendTimesApplyToWeekendNights() {
        val s = on.copy(weekendSeparate = true)
        assertNull(SleepWindows.current(s, at("2026-03-06T23:10"))) // Friday starts 23:30
        val w = SleepWindows.current(s, at("2026-03-07T07:30"))!!   // ends 08:00 Saturday
        assertEquals(ms("2026-03-07T08:00"), w.endWallMs)
    }

    @Test fun morningProtectionPhase() {
        val s = on.copy(morningProtectionMinutes = 30)
        val w = SleepWindows.current(s, at("2026-03-03T07:10"))!!
        assertEquals(SleepPhase.MORNING, SleepWindows.phase(w, ms("2026-03-03T07:10")))
        assertNull(SleepWindows.current(s, at("2026-03-03T07:30")))
    }

    @Test fun dstSpringForwardNightIsShorterByAnHour() {
        val ny = ZoneId.of("America/New_York") // 2026-03-08 02:00 → 03:00
        val w = SleepWindows.windowStartingOn(on, LocalDate.parse("2026-03-07"), ny)!!
        assertEquals(7 * 3_600_000L, w.durationMs)
        val fall = SleepWindows.windowStartingOn(on, LocalDate.parse("2026-10-31"), ny)!! // 11-01 fall back
        assertEquals(9 * 3_600_000L, fall.durationMs)
    }

    @Test fun nextWindow() {
        assertEquals("2026-03-02@1380", SleepWindows.next(on, at("2026-03-02T12:00"))!!.id)
        assertNull(SleepWindows.next(SleepSchedule(), at("2026-03-02T12:00")))
    }

    // ---- night / wallet ----

    private val w1 = SleepWindow("2026-03-02@1380", ms("2026-03-02T23:00"), ms("2026-03-03T07:00"), ms("2026-03-03T07:00"))
    private val w2 = SleepWindow("2026-03-03@1380", ms("2026-03-03T23:00"), ms("2026-03-04T07:00"), ms("2026-03-04T07:00"))
    private val tenMin = 10 * 60_000L
    private fun live(w: SleepWindow?, allowance: Long = tenMin, allowed: Set<String> = emptySet()) = LiveSleep(w, allowance, allowed)
    private fun start(at: String = "2026-03-02T23:30") = SleepNightPolicy.reconcile(null, live(w1), ms(at), false)!!

    @Test fun walletSurvivesReloadAndMidnight() {
        val used = SleepNightPolicy.spend(start(), 4 * 60_000L, ms("2026-03-02T23:40"))
        // Same night after midnight / process death / reboot: same wallet, same balance.
        val again = SleepNightPolicy.reconcile(used, live(w1), ms("2026-03-03T01:00"), false)!!
        assertEquals(6 * 60_000L, again.remainingMs())
        assertEquals(used.id, again.id)
    }

    @Test fun newNightGetsFreshWalletNoCarryOver() {
        val drained = SleepNightPolicy.spend(start(), 3 * 60_000L, ms("2026-03-02T23:40"))
        val next = SleepNightPolicy.reconcile(drained, live(w2), ms("2026-03-03T23:05"), false)!!
        assertEquals(w2.id, next.id)
        assertEquals(tenMin, next.remainingMs()) // full, not 10 + 7
    }

    @Test fun relabelledNightKeepsBalanceNoDuplicateAllowance() {
        // Schedule edit / time-zone change mid-night produces a different window id.
        val used = SleepNightPolicy.spend(start(), tenMin, ms("2026-03-02T23:40"))
        val edited = w1.copy(id = "2026-03-02@1350", endWallMs = ms("2026-03-03T07:30"), morningEndWallMs = ms("2026-03-03T07:30"))
        val r = SleepNightPolicy.reconcile(used, live(edited), ms("2026-03-03T02:00"), false)!!
        assertEquals(0L, r.remainingMs())
        assertEquals(used.id, r.id)
        assertEquals(edited.endWallMs, r.endWallMs)
    }

    @Test fun protectedNightOnlyTightens() {
        val n = start()
        val earlier = w1.copy(endWallMs = ms("2026-03-03T05:00"), morningEndWallMs = ms("2026-03-03T05:00"))
        val r = SleepNightPolicy.reconcile(n.copy(allowedPackages = setOf("a")),
            live(earlier, allowance = 30 * 60_000L, allowed = setOf("a", "b")), ms("2026-03-03T01:00"), true)!!
        assertEquals(w1.endWallMs, r.endWallMs)           // earlier wake-up refused tonight
        assertEquals(tenMin, r.allowanceMs)               // more free time refused tonight
        assertEquals(setOf("a"), r.allowedPackages)       // new allowed app refused tonight
        val tighter = SleepNightPolicy.reconcile(n, live(w1, allowance = 2 * 60_000L), ms("2026-03-03T01:00"), true)!!
        assertEquals(2 * 60_000L, tighter.allowanceMs)    // tightening applies at once
        // Switching Sleep off is ignored while protected...
        val off = SleepNightPolicy.reconcile(n, live(null), ms("2026-03-03T01:00"), true)!!
        assertEquals(SleepPhase.SLEEP, off.phase(ms("2026-03-03T01:00")))
        // ...unless verified.
        val verified = SleepNightPolicy.applyVerified(n, live(null), ms("2026-03-03T01:00"))!!
        assertEquals(SleepPhase.OFF, verified.phase(ms("2026-03-03T01:00")))
        assertTrue(verified.exitedEarly)
    }

    @Test fun unprotectedOffEndsEarlyAndCanResume() {
        val off = SleepNightPolicy.reconcile(start(), live(null), ms("2026-03-03T01:00"), false)!!
        assertTrue(off.exitedEarly)
        assertEquals(SleepPhase.OFF, off.phase(ms("2026-03-03T01:00")))
        val back = SleepNightPolicy.reconcile(off, live(w1), ms("2026-03-03T01:30"), false)!!
        assertEquals(SleepPhase.SLEEP, back.phase(ms("2026-03-03T01:30")))
        assertTrue(back.exitedEarly) // still reported honestly
    }

    @Test fun spendNeverNegativeAndOnlyDuringSleep() {
        val n = start()
        val over = SleepNightPolicy.spend(n, 99 * 60_000L, ms("2026-03-02T23:40"))
        assertEquals(0L, over.remainingMs()); assertEquals(tenMin, over.usedMs)
        assertEquals(n, SleepNightPolicy.spend(n, -5, ms("2026-03-02T23:40")))
        assertEquals(n, SleepNightPolicy.spend(n, 60_000L, ms("2026-03-03T07:10"))) // after wake-up
        val zero = SleepNightPolicy.reconcile(null, live(w1, allowance = 0), ms("2026-03-02T23:30"), false)!!
        assertEquals(0L, SleepNightPolicy.spend(zero, 1000, ms("2026-03-02T23:40")).remainingMs())
    }

    @Test fun windowIdsAreStableAcrossEvaluations() {
        val a = SleepWindows.current(on, at("2026-03-02T23:01"))!!
        val b = SleepWindows.current(on, at("2026-03-03T06:59"))!!
        assertEquals(a.id, b.id)
        assertNotEquals(a.id, SleepWindows.current(on, at("2026-03-03T23:01"))!!.id)
    }

    // ---- policy ----

    @Test fun sharedWalletPolicy() {
        val n = start(); val t = ms("2026-03-02T23:40")
        assertEquals(com.scrollguard.engine.BlockReason.SLEEP_MODE,
            SleepPolicy.candidate(n, t, "yt", essential = false, hasPersonalRule = false, freeTimeChosen = false)!!.reason)
        assertNull(SleepPolicy.candidate(n, t, "yt", false, false, freeTimeChosen = true))
        assertNull(SleepPolicy.candidate(n, t, "dialer", essential = true, hasPersonalRule = false, freeTimeChosen = false))
        assertNull(SleepPolicy.candidate(n.copy(allowedPackages = setOf("bank")), t, "bank", false, false, false))
        // Exhausted: free time no longer lifts the block.
        val empty = n.copy(usedMs = tenMin)
        assertTrue(SleepPolicy.candidate(empty, t, "yt", false, false, freeTimeChosen = true) != null)
        assertTrue(!SleepPolicy.spends(empty, t, "yt", false, true))
        assertTrue(SleepPolicy.spends(n, t, "yt", false, true))
        assertTrue(!SleepPolicy.spends(n, t, "yt", false, freeTimeChosen = false)) // never without choice
        assertTrue(!SleepPolicy.spends(n, t, "launcher", essential = true, freeTimeChosen = true))
    }

    @Test fun morningProtectionOnlyForRuleApps() {
        val n = start().copy(morningEndWallMs = ms("2026-03-03T07:30"))
        val t = ms("2026-03-03T07:10")
        assertEquals(com.scrollguard.engine.BlockReason.MORNING_PROTECTION,
            SleepPolicy.candidate(n, t, "yt", false, hasPersonalRule = true, freeTimeChosen = false)!!.reason)
        assertNull(SleepPolicy.candidate(n, t, "maps", false, hasPersonalRule = false, freeTimeChosen = false))
    }

    @Test fun personalRuleOutranksSleepAndFreeTimeCannotLiftIt() {
        val rule = com.scrollguard.engine.BlockCandidate(com.scrollguard.engine.BlockReason.PERSONAL_CYCLE_COOLDOWN, 5L)
        val sleep = com.scrollguard.engine.BlockCandidate(com.scrollguard.engine.BlockReason.SLEEP_MODE, 9L)
        val both = PolicyResolver.resolve(PolicyResolver.Inputs("yt", false, listOf(rule), false, null, sleep))
        assertEquals(com.scrollguard.engine.BlockReason.PERSONAL_CYCLE_COOLDOWN,
            (both as com.scrollguard.engine.PolicyDecision.Blocked).reason)
        assertEquals(9L, both.unblockAtWallMs) // until both have lifted
        // Free time chosen removes only the sleep candidate: the rule still blocks.
        assertTrue(PolicyResolver.resolve(PolicyResolver.Inputs("yt", false, listOf(rule), false, null, null)) is com.scrollguard.engine.PolicyDecision.Blocked)
        assertEquals(setOf(PolicyResolver.Source.PERSONAL_RULE, PolicyResolver.Source.SLEEP), PolicyResolver.activeSources(PolicyResolver.Inputs("yt", false, listOf(rule), false, null, sleep)))
    }
}
