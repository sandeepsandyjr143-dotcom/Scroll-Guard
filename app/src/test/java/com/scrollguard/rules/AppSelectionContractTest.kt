package com.scrollguard.rules

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.scrollguard.TimerState
import com.scrollguard.data.ScrollGuardDatabase
import com.scrollguard.data.rules.RuleMapper
import com.scrollguard.engine.AppRule
import com.scrollguard.engine.RuleSource
import com.scrollguard.engine.RuleType
import com.scrollguard.engine.SourcedRule
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * DEC22 §2-§4 through the real Room path. One method: Room and EnforcementCoordinator are
 * process singletons (see ChildEnforcementIntegrationTest).
 */
@RunWith(RobolectricTestRunner::class)
class AppSelectionContractTest {

    private val chrome = "com.android.chrome"
    private val insta = "com.instagram.android"
    private val yt = "com.google.android.youtube"
    private val legacy = "com.example.legacyfocus"

    @Test
    fun selectionReplacementAndMigration() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val dao = ScrollGuardDatabase.getDatabase(ctx).ruleDao()
        // Room is a process singleton shared with other Robolectric classes in this JVM fork
        // (e.g. PolicyApplierAtomicityTest leaves a PARENT cycle on Chrome): start from no rules.
        RuleSource.values().forEach { dao.deleteAllForSource(it.name) }
        // This contract covers the user's explicit "Off (No Verification)" choice. The default
        // (verification on) path is covered by CommitmentRuleGateTest.
        assertTrue(com.scrollguard.commitment.CommitmentSettings.setEnabled(ctx, false))
        // A parent rule on YouTube must survive everything a child-side picker does.
        dao.upsertRule(RuleMapper.toEntity(yt, "YouTube",
            SourcedRule(RuleSource.PARENT, AppRule.DailyAllowance(30 * 60_000L)), 0L))

        // 1. Select Chrome + Instagram: both get the chosen cycle.
        val cycle = AppRule.UsageCycle(10 * 60_000L, 5 * 60_000L)
        var r = AppRulesRepository.applySelection(ctx, linkedMapOf(chrome to "Chrome", insta to "Instagram"), cycle)
        assertTrue(r.ok)
        assertEquals(setOf(chrome, insta), r.added.toSet())
        assertEquals(setOf(chrome, insta), AppRulesRepository.personalPackages(ctx))

        // 2. Instagram gets its own limits; reselecting must not overwrite them with defaults.
        val instaRule = AppRule.UsageCycle(25 * 60_000L, 40 * 60_000L)
        assertEquals(RuleWriteResult.Saved, AppRulesRepository.setPersonalRule(ctx, insta, "Instagram", instaRule))
        r = AppRulesRepository.applySelection(ctx, linkedMapOf(chrome to "Chrome", insta to "Instagram"), cycle)
        assertTrue(r.added.isEmpty() && r.removed.isEmpty())
        val instaRows = dao.getRulesFor(insta).mapNotNull(RuleMapper::toSourced)
        assertEquals(listOf(SourcedRule(RuleSource.PERSONAL, instaRule)), instaRows)

        // 3. Changing type replaces, never accumulates.
        assertEquals(RuleWriteResult.Saved,
            AppRulesRepository.setPersonalRule(ctx, chrome, "Chrome", AppRule.DailyAllowance(45 * 60_000L)))
        val chromeTypes = dao.getRulesFor(chrome).mapNotNull(RuleMapper::toSourced).map { it.rule.type }
        assertEquals(listOf(RuleType.DAILY_ALLOWANCE), chromeTypes)

        // 4. Deselect Chrome: its personal rule goes; Instagram and the parent rule stay.
        r = AppRulesRepository.applySelection(ctx, linkedMapOf(insta to "Instagram"), cycle)
        assertEquals(listOf(chrome), r.removed)
        assertTrue(dao.getRulesFor(chrome).isEmpty())
        assertEquals(1, dao.getRulesFor(yt).size)

        // 5. Switch off on the editor removes every personal type; parent rule untouched.
        assertEquals(RuleWriteResult.Saved, AppRulesRepository.disablePersonalRules(ctx, insta))
        assertTrue(dao.getRulesFor(insta).isEmpty())
        assertEquals(RuleSource.PARENT.name, dao.getRulesFor(yt).single().source)

        // 6. Legacy Focus list -> per-app rules, once, durations clamped to 1..180 min.
        TimerState.load(ctx)
        TimerState.monitoredApps.add(legacy)
        TimerState.freeDuration = 15 * 60L
        TimerState.lockDuration = 600 * 60L
        TimerState.save(ctx)
        assertEquals(1, AppRulesRepository.migrateLegacyFocusApps(ctx))
        val migrated = dao.getRulesFor(legacy).mapNotNull(RuleMapper::toSourced).single()
        assertEquals(SourcedRule(RuleSource.PERSONAL, AppRule.UsageCycle(15 * 60_000L, 180 * 60_000L)), migrated)
        assertTrue(legacy in TimerState.monitoredApps) // nothing deleted
        assertEquals(0, AppRulesRepository.migrateLegacyFocusApps(ctx)) // idempotent
    }
}
