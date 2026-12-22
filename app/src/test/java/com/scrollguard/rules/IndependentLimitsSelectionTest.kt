package com.scrollguard.rules

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.scrollguard.data.ScrollGuardDatabase
import com.scrollguard.data.rules.RuleMapper
import com.scrollguard.engine.AppRule
import com.scrollguard.engine.RuleSource
import com.scrollguard.engine.SourcedRule
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Final UI/UX handoff, Choose apps > Review: each newly selected app is saved with its own
 * reviewed limit, never a value silently copied from another app, and a save with an app that
 * has no reviewed limit writes nothing.
 */
@RunWith(RobolectricTestRunner::class)
class IndependentLimitsSelectionTest {

    private val chrome = "com.android.chrome"
    private val insta = "com.instagram.android"
    private val yt = "com.google.android.youtube"

    @Test
    fun eachNewAppKeepsItsOwnLimit_andAMissingLimitWritesNothing() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val dao = ScrollGuardDatabase.getDatabase(ctx).ruleDao()
        // Process-wide Room singleton shared with other Robolectric classes: start from no rules.
        RuleSource.values().forEach { dao.deleteAllForSource(it.name) }

        val chromeRule = AppRule.UsageCycle(7 * 60_000L, 3 * 60_000L)
        val instaRule = AppRule.UsageCycle(25 * 60_000L, 40 * 60_000L)

        // A missing per-app limit fails the whole save before any write.
        val missing = AppRulesRepository.applySelection(ctx,
            linkedMapOf(chrome to "Chrome", insta to "Instagram"), mapOf(chrome to chromeRule))
        assertFalse(missing.ok)
        assertTrue(AppRulesRepository.personalPackages(ctx).isEmpty())

        // An invalid value (181 min) also fails atomically.
        val invalid = AppRulesRepository.applySelection(ctx,
            linkedMapOf(chrome to "Chrome", insta to "Instagram"),
            mapOf(chrome to chromeRule, insta to AppRule.UsageCycle(181 * 60_000L, 5 * 60_000L)))
        assertFalse(invalid.ok)
        assertTrue(AppRulesRepository.personalPackages(ctx).isEmpty())

        // Independent values are stored exactly per app.
        val ok = AppRulesRepository.applySelection(ctx,
            linkedMapOf(chrome to "Chrome", insta to "Instagram"), mapOf(chrome to chromeRule, insta to instaRule))
        assertTrue(ok.ok)
        assertEquals(setOf(chrome, insta), ok.added.toSet())
        assertEquals(listOf(SourcedRule(RuleSource.PERSONAL, chromeRule)),
            dao.getRulesFor(chrome).mapNotNull(RuleMapper::toSourced))
        assertEquals(listOf(SourcedRule(RuleSource.PERSONAL, instaRule)),
            dao.getRulesFor(insta).mapNotNull(RuleMapper::toSourced))

        // Adding a third app later needs only that app's limit; existing limits are untouched.
        val ytRule = AppRule.UsageCycle(180 * 60_000L, 1 * 60_000L)
        val third = AppRulesRepository.applySelection(ctx,
            linkedMapOf(chrome to "Chrome", insta to "Instagram", yt to "YouTube"), mapOf(yt to ytRule))
        assertTrue(third.ok)
        assertEquals(listOf(yt), third.added)
        assertEquals(listOf(SourcedRule(RuleSource.PERSONAL, instaRule)),
            dao.getRulesFor(insta).mapNotNull(RuleMapper::toSourced))
        assertEquals(listOf(SourcedRule(RuleSource.PERSONAL, ytRule)),
            dao.getRulesFor(yt).mapNotNull(RuleMapper::toSourced))
    }
}
