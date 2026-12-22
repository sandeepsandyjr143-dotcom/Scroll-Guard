package com.scrollguard.parental

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.scrollguard.data.ScrollGuardDatabase
import com.scrollguard.data.parental.ParentalAppRestriction
import com.scrollguard.data.parental.ParentalConfig
import com.scrollguard.data.rules.RuleMapper
import com.scrollguard.engine.RuleSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** DEC22 §8A: concurrent transports, version monotonicity, counters preserved, idempotent retry. */
@RunWith(RobolectricTestRunner::class)
class PolicyApplierAtomicityTest {

    private fun snapshot(v: Long, allowance: Int) = PolicySnapshot(
        familyId = "fam", globalEnabled = true, configVersion = v, parentBound = true, parentUid = "parent",
        apps = mapOf("com.android.chrome" to mapOf<String, Any?>(
            "enabled" to true, "label" to "Chrome", "allowanceSeconds" to allowance,
            "cycleUsageSeconds" to allowance, "cycleCooldownSeconds" to 300))
    )

    @Test
    fun concurrentDeliveriesConvergeOnHighestVersion() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = ScrollGuardDatabase.getDatabase(ctx)
        val dao = db.parentalDao()
        dao.upsertConfig(ParentalConfig(isPaired = true, familyId = "fam", role = "child",
            globalEnabled = true, parentUid = "parent", configVersion = 1))
        val today = com.scrollguard.ParentalControlState.todayProvider()
        dao.upsertRestriction(ParentalAppRestriction("com.android.chrome", "Chrome", enabled = true,
            allowanceSeconds = 600, consumedSeconds = 123, consumedEpochDay = today))

        // Nearby and Firestore deliver different versions at the same moment, in both orders.
        val outcomes = (2L..9L).map { v ->
            async(Dispatchers.IO) { PolicyApplier.apply(ctx, snapshot(v, (v * 60).toInt())) }
        }.awaitAll()

        val config = dao.getConfig()!!
        assertEquals(9L, config.configVersion)
        // The stored rule must be the one from version 9: version and rules never diverge.
        val rule = db.ruleDao().getRulesFor("com.android.chrome")
            .mapNotNull(RuleMapper::toSourced).single { it.source == RuleSource.PARENT }
        assertEquals(9 * 60_000L, (rule.rule as com.scrollguard.engine.AppRule.UsageCycle).usageAllowanceMs)
        assertTrue(outcomes.contains(PolicyApplier.Outcome.Applied))
        // Usage counters survive policy application.
        assertEquals(123L, dao.getAllRestrictions().single { it.packageName == "com.android.chrome" }.consumedSeconds)

        // Retrying the same delivery is a Duplicate; an older one is Stale.
        assertEquals(PolicyApplier.Outcome.Duplicate, PolicyApplier.apply(ctx, snapshot(9, 540)))
        assertEquals(PolicyApplier.Outcome.Stale, PolicyApplier.apply(ctx, snapshot(4, 240)))
    }
}
