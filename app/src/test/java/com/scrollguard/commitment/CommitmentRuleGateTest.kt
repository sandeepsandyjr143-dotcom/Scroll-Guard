package com.scrollguard.commitment

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.scrollguard.data.ScrollGuardDatabase
import com.scrollguard.data.rules.RuleMapper
import com.scrollguard.engine.AppRule
import com.scrollguard.engine.RuleSource
import com.scrollguard.engine.RuleType
import com.scrollguard.engine.SourcedRule
import com.scrollguard.rules.AppRulesRepository
import com.scrollguard.rules.RuleWriteResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * DEC22 owner P0 regression: "An enabled Instagram restriction can be switched OFF and saved
 * directly without completing commitment verification." Root cause: every personal write path
 * asked for verification only while the rule was blocking at that instant, and the edited value
 * lived only in the open editor. These tests drive the real repository, challenge and Room.
 */
@RunWith(RobolectricTestRunner::class)
class CommitmentRuleGateTest {
    private lateinit var ctx: Context
    private val insta = "com.instagram.android"
    private val yt = "com.google.android.youtube"
    private val rule = AppRule.UsageCycle(10 * 60_000L, 5 * 60_000L)

    @Before fun setUp() = runBlocking {
        ctx = ApplicationProvider.getApplicationContext()
        ctx.getSharedPreferences("mm_commitment", Context.MODE_PRIVATE).edit().clear().commit()
        CommitmentRepository.clearPersisted(ctx)
        val dao = ScrollGuardDatabase.getDatabase(ctx).ruleDao()
        (RuleSource.values().map { it.name } + "PARENT").forEach { dao.deleteAllForSource(it) }
        // A legacy row from the combined build (source PARENT): ignored by the engine, and no
        // personal path may touch it (MIGRATION_6_7 removes such rows on upgrade).
        dao.upsertRule(com.scrollguard.data.rules.AppRuleEntity(yt, "PARENT", "DAILY_ALLOWANCE", "YouTube", dailyAllowanceMs = 30 * 60_000L, updatedAtWallMs = 0L))
        assertFalse("fresh install: no silent enrolment", CommitmentSettings.isEnabled(ctx))
        // The user picks the arithmetic challenge in the first-rule prompt.
        assertEquals(CommitmentSettings.ChangeResult.Changed, CommitmentSettings.setMode(ctx, CommitmentSettings.Mode.ARITHMETIC))
        assertTrue(CommitmentSettings.isEnabled(ctx))
        val r = AppRulesRepository.applySelection(ctx, linkedMapOf(insta to "Instagram"), mapOf(insta to rule))
        assertTrue(r.ok)
    }

    private fun personal(pkg: String = insta): List<AppRule> = runBlocking {
        ScrollGuardDatabase.getDatabase(ctx).ruleDao().getRulesFor(pkg)
            .filter { it.source == RuleSource.PERSONAL.name }.mapNotNull { RuleMapper.toSourced(it)?.rule }
    }

    /** The legacy row is untouched by personal paths, and the engine never reads it as a rule. */
    private fun parentIntact() = runBlocking {
        val rows = ScrollGuardDatabase.getDatabase(ctx).ruleDao().getRulesFor(yt)
        assertEquals(listOf("PARENT" to 30 * 60_000L), rows.map { it.source to it.dailyAllowanceMs })
        assertEquals(emptyList<Any>(), rows.mapNotNull { RuleMapper.toSourced(it) })
    }

    /** Answers all five stages correctly through the repository (as PinActivity does). */
    private fun completeChallenge(op: CommitmentOperation): ChallengeState = runBlocking {
        var s = CommitmentRepository.startOrResume(ctx, op)
        assertEquals(5, s.total)
        repeat(5) { s = CommitmentRepository.submit(ctx, s, s.current!!.correctIndex).first }
        assertEquals(ChallengeStatus.COMPLETED, s.status)
        s
    }

    @Test fun everyUnverifiedWeakeningIsRefusedWhileTheAppIsAllowed() = runBlocking {
        // Instagram is "Allowed" (nothing used yet), exactly the device scenario.
        assertEquals(RuleWriteResult.RequiresVerification, AppRulesRepository.disablePersonalRules(ctx, insta))
        assertEquals(RuleWriteResult.RequiresVerification, AppRulesRepository.removePersonalRule(ctx, insta, RuleType.USAGE_CYCLE))
        assertEquals(RuleWriteResult.RequiresVerification,
            AppRulesRepository.setPersonalRule(ctx, insta, "Instagram", AppRule.UsageCycle(20 * 60_000L, 5 * 60_000L)))
        assertEquals("shorter cooldown", RuleWriteResult.RequiresVerification,
            AppRulesRepository.setPersonalRule(ctx, insta, "Instagram", AppRule.UsageCycle(10 * 60_000L, 1 * 60_000L)))
        assertEquals("type swap drops the cycle", RuleWriteResult.RequiresVerification,
            AppRulesRepository.setPersonalRule(ctx, insta, "Instagram", AppRule.DailyAllowance(10 * 60_000L)))
        val sel = AppRulesRepository.applySelection(ctx, linkedMapOf(), emptyMap<String, AppRule.UsageCycle>())
        assertTrue(sel.ok)
        assertEquals(listOf(insta), sel.keptPendingVerification)
        assertTrue(sel.removed.isEmpty())
        assertEquals("nothing was written by any refused path", listOf<AppRule>(rule), personal())
        parentIntact()
    }

    @Test fun tighteningAndSameValuesNeedNoVerification() = runBlocking {
        assertEquals(RuleWriteResult.Saved, AppRulesRepository.setPersonalRule(ctx, insta, "Instagram", rule))
        val tighter = AppRule.UsageCycle(5 * 60_000L, 10 * 60_000L)
        assertEquals(RuleWriteResult.Saved, AppRulesRepository.setPersonalRule(ctx, insta, "Instagram", tighter))
        assertEquals(listOf<AppRule>(tighter), personal())
    }

    @Test fun keepMyLimitAfterAllFiveAnswersKeepsTheRule() = runBlocking {
        val s = completeChallenge(CommitmentOperation.DisablePersonalRule(insta))
        CommitmentRepository.cancel(ctx, s) // Keep my limit / Back on the final screen
        assertNull("a declined change is never replayed", CommitmentRepository.executePendingIfAny(ctx))
        assertEquals(CommitmentRepository.ExecResult.NotCompleted, CommitmentRepository.confirmAndExecute(ctx))
        assertEquals(listOf<AppRule>(rule), personal())
    }

    @Test fun processDeathOnTheFinalScreenIsNotConsent() = runBlocking {
        completeChallenge(CommitmentOperation.DisablePersonalRule(insta))
        // Process restarts: no Confirm tap happened.
        assertNull(CommitmentRepository.executePendingIfAny(ctx))
        assertEquals(listOf<AppRule>(rule), personal())
        // The screen is restored on the same request and the final step resumes.
        assertEquals(ChallengeStatus.COMPLETED,
            CommitmentRepository.startOrResume(ctx, CommitmentOperation.DisablePersonalRule(insta)).status)
    }

    @Test fun confirmedDisableAppliesExactlyOnceAndOnlyToThePersonalRule() = runBlocking {
        completeChallenge(CommitmentOperation.DisablePersonalRule(insta))
        assertEquals(CommitmentRepository.ExecResult.Done, CommitmentRepository.confirmAndExecute(ctx))
        assertTrue(personal().isEmpty())
        assertEquals("duplicate tap / callback", CommitmentRepository.ExecResult.AlreadyExecuted, CommitmentRepository.confirmAndExecute(ctx))
        assertNull(CommitmentRepository.executePendingIfAny(ctx))
        parentIntact()
    }

    @Test fun pendingLoosenSurvivesProcessDeathBetweenConfirmAndApply() = runBlocking {
        val wanted = AppRule.UsageCycle(30 * 60_000L, 2 * 60_000L)
        val op = CommitmentOperation.LoosenPersonalRule(insta, "Instagram", wanted)
        val s = completeChallenge(op)
        // Confirm was persisted, then the process died before the write.
        CommitmentRepository.save(ctx, CommitmentChallenge.authorize(s))
        assertEquals(listOf<AppRule>(rule), personal())
        assertEquals(CommitmentRepository.ExecResult.Done, CommitmentRepository.executePendingIfAny(ctx))
        assertEquals(listOf<AppRule>(wanted), personal())
        assertNull("applied once", CommitmentRepository.executePendingIfAny(ctx))
    }

    @Test fun deselectedAppsAreRemovedOnlyThroughTheChallenge() = runBlocking {
        val sel = AppRulesRepository.applySelection(ctx, linkedMapOf(), emptyMap<String, AppRule.UsageCycle>())
        completeChallenge(CommitmentOperation.DeselectPersonalApps(sel.keptPendingVerification))
        assertEquals(CommitmentRepository.ExecResult.Done, CommitmentRepository.confirmAndExecute(ctx))
        assertTrue(personal().isEmpty())
        parentIntact()
    }

    @Test fun verificationCannotBeSwitchedOffAroundTheGate() = runBlocking {
        assertEquals(CommitmentSettings.ChangeResult.RefusedCommitmentActive,
            CommitmentSettings.setMode(ctx, CommitmentSettings.Mode.OFF))
        assertTrue(CommitmentSettings.isEnabled(ctx))
        // Switching between the two verifying modes stays free.
        assertEquals(CommitmentSettings.ChangeResult.Changed, CommitmentSettings.setMode(ctx, CommitmentSettings.Mode.ACCESSIBLE))
        completeChallenge(CommitmentOperation.TurnOffVerification)
        assertEquals(CommitmentRepository.ExecResult.Done, CommitmentRepository.confirmAndExecute(ctx))
        assertEquals(CommitmentSettings.Mode.OFF, CommitmentSettings.mode(ctx))
        assertEquals(listOf<AppRule>(rule), personal())
    }

    @Test fun ruleChangeGateIsPure() {
        val g = RuleChangeGate
        assertTrue(g.weakens(listOf(rule), null))
        assertTrue(g.weakens(listOf(rule), AppRule.UsageCycle(11 * 60_000L, 5 * 60_000L)))
        assertTrue(g.weakens(listOf(rule), AppRule.UsageCycle(10 * 60_000L, 4 * 60_000L)))
        assertTrue(g.weakens(listOf(AppRule.DailyAllowance(60_000L)), AppRule.DailyAllowance(120_000L)))
        assertTrue(!g.weakens(listOf(rule), rule))
        assertTrue(!g.weakens(listOf(rule), AppRule.UsageCycle(9 * 60_000L, 6 * 60_000L)))
        assertTrue(!g.weakens(emptyList(), null))
    }
}
