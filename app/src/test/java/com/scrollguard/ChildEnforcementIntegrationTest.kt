package com.scrollguard

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.scrollguard.data.ScrollGuardDatabase
import com.scrollguard.data.parental.ParentalAppRestriction
import com.scrollguard.data.parental.ParentalConfig
import com.scrollguard.data.rules.RuleMapper
import com.scrollguard.engine.AppRule
import com.scrollguard.engine.BlockReason
import com.scrollguard.engine.PolicyDecision
import com.scrollguard.engine.RuleSource
import com.scrollguard.engine.SourcedRule
import com.scrollguard.engine.android.EnforcementCoordinator
import com.scrollguard.rules.AppRulesRepository
import com.scrollguard.rules.RuleWriteResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/**
 * Phase A / G acceptance, through the real production path (Room → EnforcementCoordinator →
 * PolicyResolver, ForegroundAccountant fed like the accessibility service feeds it):
 *  - no Activity is ever created,
 *  - Firestore is never touched (the state is exactly what a previous successful sync left in Room),
 * so this is the "child navigated away from the Parental Control screen, phone offline" case.
 *
 * Single test method on purpose: EnforcementCoordinator and the Room instance are process
 * singletons, so splitting this would make tests order-dependent.
 */
@RunWith(RobolectricTestRunner::class)
class ChildEnforcementIntegrationTest {

    private val yt = "com.google.android.youtube"
    private val chrome = "com.android.chrome"
    private val tiktok = "com.zhiliaoapp.musically"
    private val launcher = "com.example.home"

    private fun waitUntil(what: String, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!cond()) {
            if (System.currentTimeMillis() > deadline) throw AssertionError("Timed out waiting for: $what")
            Thread.sleep(25)
        }
    }

    /** Foreground use exactly as BlockerAccessibilityService reports it: one observation per second. */
    private fun foreground(pkg: String?, seconds: Int, screenOn: Boolean = true, locked: Boolean = false) {
        repeat(seconds) {
            EnforcementCoordinator.onObservation(pkg, screenOn, locked)
            ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
            EnforcementCoordinator.tick()
        }
        EnforcementCoordinator.onObservation(pkg, screenOn, locked)
    }

    private fun cycleRemainingMs(pkg: String) =
        EnforcementCoordinator.engine.cycleProgress(pkg).single { it.source == RuleSource.PERSONAL }.remainingMs

    @Test
    fun parentAndPersonalRulesEnforcedWithNoActivityAndNoNetwork() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = ScrollGuardDatabase.getDatabase(ctx)

        // State left behind by an earlier successful pull (SyncEngine.pullConfig writes exactly these).
        db.parentalDao().upsertConfig(ParentalConfig(isPaired = true, familyId = "fam", role = "child",
            globalEnabled = true, parentUid = "parent"))
        db.parentalDao().upsertRestriction(ParentalAppRestriction(chrome, "Chrome", enabled = true,
            allowanceSeconds = 60, consumedSeconds = 0, consumedEpochDay = 0))
        db.ruleDao().replaceParentRules(listOf(
            RuleMapper.toEntity(tiktok, "TikTok", SourcedRule(RuleSource.PARENT, AppRule.ImmediateBlock), 0L)))

        AppRulesRepository.init(ctx)
        ParentalControlState.hydrateFromRoom(ctx, db.parentalDao())

        // 1. Parent immediate block, from Room alone.
        waitUntil("parent immediate block hydrated") { EnforcementCoordinator.decide(tiktok) is PolicyDecision.Blocked }
        assertEquals(BlockReason.PARENT_IMMEDIATE, (EnforcementCoordinator.decide(tiktok) as PolicyDecision.Blocked).reason)

        // 2. Parent daily limit (60 s) counted from real foreground observations.
        foreground(chrome, 63)
        val chromeDecision = EnforcementCoordinator.decide(chrome)
        assertTrue("Chrome should hit its parent daily limit: $chromeDecision", chromeDecision is PolicyDecision.Blocked)
        assertEquals(BlockReason.PARENT_DAILY_LIMIT, (chromeDecision as PolicyDecision.Blocked).reason)

        // 3. Personal YouTube cycle 10 min / 2 min — the required release scenario.
        val write = AppRulesRepository.setPersonalRule(ctx, yt, "YouTube", AppRule.UsageCycle(10 * 60_000L, 2 * 60_000L))
        assertEquals(RuleWriteResult.Saved, write)
        waitUntil("personal rule propagated from Room") { yt in EnforcementCoordinator.engine.packagesWithRules() }

        foreground(yt, 4 * 60)                         // use 4 min
        foreground(launcher, 30 * 60)                  // closed for 30 min
        foreground(yt, 30, screenOn = false)           // screen off: never counted
        foreground(yt, 30, locked = true)              // lockscreen: never counted
        assertEquals(6 * 60_000L, cycleRemainingMs(yt))

        foreground(yt, 6 * 60)                         // remaining 6 min
        val ytDecision = EnforcementCoordinator.decide(yt)
        assertTrue("YouTube should be cooling down: $ytDecision", ytDecision is PolicyDecision.Blocked)
        assertEquals(BlockReason.PERSONAL_CYCLE_COOLDOWN, (ytDecision as PolicyDecision.Blocked).reason)

        foreground(launcher, 2 * 60)                   // cooldown is elapsed time, not usage
        assertTrue(EnforcementCoordinator.decide(yt) is PolicyDecision.Allowed)
        assertEquals(10 * 60_000L, cycleRemainingMs(yt))

        // 4. Exempt packages are never blocked, regardless of rules.
        assertTrue(EnforcementCoordinator.decide(ctx.packageName) is PolicyDecision.Allowed)
        assertTrue(EnforcementCoordinator.decide("com.android.settings") is PolicyDecision.Allowed)

        // 5. Parent disables controls globally: parent reasons lift, personal rules remain.
        ParentalControlState.refreshFromSync(
            ParentalConfig(isPaired = true, familyId = "fam", role = "child", globalEnabled = false),
            db.parentalDao().getAllRestrictions())
        assertTrue(EnforcementCoordinator.decide(tiktok) is PolicyDecision.Allowed)
        assertTrue(EnforcementCoordinator.decide(chrome) is PolicyDecision.Allowed)

        // 6. Usage counters were persisted to Room (process-death recovery source).
        waitUntil("usage persisted") { runBlocking { db.ruleDao().getAllUsage() }.any { it.packageName == yt } }

        // 7. Editing an existing rule (same primary key) reaches the engine and the UI statuses
        //    (device finding, HyperOS 3: an edited allowance stayed at its old value).
        //    15 min is MORE allowance: with verification on (fresh-install default, DEC22) the
        //    unverified write is refused and nothing changes; the verified write (force, as the
        //    completed challenge applies it) then reaches the engine.
        assertEquals(RuleWriteResult.RequiresVerification,
            AppRulesRepository.setPersonalRule(ctx, yt, "YouTube", AppRule.UsageCycle(15 * 60_000L, 3 * 60_000L)))
        assertEquals(10 * 60_000L, (runBlocking { db.ruleDao().getRulesFor(yt) }.single { it.source == "PERSONAL" }
            .let { RuleMapper.toSourced(it)!!.rule } as AppRule.UsageCycle).usageAllowanceMs)
        assertEquals(RuleWriteResult.Saved,
            AppRulesRepository.setPersonalRule(ctx, yt, "YouTube", AppRule.UsageCycle(15 * 60_000L, 3 * 60_000L), force = true))
        waitUntil("edited rule reached the engine") {
            (EnforcementCoordinator.engine.rulesFor(yt).single { it.source == RuleSource.PERSONAL }.rule
                as AppRule.UsageCycle).usageAllowanceMs == 15 * 60_000L
        }
        waitUntil("edited rule reached the UI statuses") {
            AppRulesRepository.statusFor(yt)?.cycles?.any { it.allowanceMs == 15 * 60_000L } == true
        }
    }
}
