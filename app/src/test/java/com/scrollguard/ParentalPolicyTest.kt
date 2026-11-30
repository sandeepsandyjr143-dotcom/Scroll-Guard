package com.scrollguard

import com.scrollguard.data.parental.ParentalAppRestriction
import com.scrollguard.data.parental.ParentalConfig
import com.scrollguard.data.rules.AppRuleEntity
import com.scrollguard.data.rules.RuleMapper
import com.scrollguard.engine.AppRule
import com.scrollguard.engine.RuleSource
import com.scrollguard.engine.ScheduleWindow
import com.scrollguard.engine.SourcedRule
import com.scrollguard.parental.parseParentRuleList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

/** Parent daily limit with same-day bonus, trusted-day rollover, Firebase field parsing, Room mapping. */
class ParentalPolicyTest {

    private val pkg = "com.google.android.youtube"
    private var today = 20_000L

    @Before
    fun setUp() {
        ParentalControlState.clear()
        ParentalControlState.todayProvider = { today }
    }

    @After
    fun tearDown() {
        ParentalControlState.todayProvider = { LocalDate.now().toEpochDay() }
        ParentalControlState.clear()
    }

    private fun sync(allowance: Int, consumed: Long, bonus: Int = 0, bonusDay: Long = 0, dailyEnabled: Boolean = true) {
        ParentalControlState.refreshFromSync(
            ParentalConfig(isPaired = true, globalEnabled = true, familyId = "f", role = "child"),
            listOf(ParentalAppRestriction(pkg, "YouTube", true, allowance, consumed, today, bonus, bonusDay, dailyEnabled))
        )
    }

    @Test
    fun bonusAppliesOnlyOnItsDay() {
        sync(allowance = 600, consumed = 700, bonus = 600, bonusDay = today)
        assertFalse(ParentalControlState.isAppQuotaExhausted(pkg))     // 700 < 1200 + 2
        sync(allowance = 600, consumed = 700, bonus = 600, bonusDay = today - 1)
        assertTrue(ParentalControlState.isAppQuotaExhausted(pkg))      // yesterday's bonus ignored
    }

    @Test
    fun dailyLimitDisabledNeverExhausts() {
        sync(allowance = 60, consumed = 10_000, dailyEnabled = false)
        assertFalse(ParentalControlState.isAppQuotaExhausted(pkg))
        assertTrue(ParentalControlState.isParentallyRestricted(pkg))   // still counted for other parent rules
    }

    @Test
    fun addConsumedSecondsAccumulatesAndTriggers() {
        sync(allowance = 60, consumed = 0)
        ParentalControlState.addConsumedSeconds(pkg, 61)
        assertFalse(ParentalControlState.isAppQuotaExhausted(pkg))
        ParentalControlState.addConsumedSeconds(pkg, 1)
        assertTrue(ParentalControlState.isAppQuotaExhausted(pkg))
    }

    @Test
    fun systemDateIsIrrelevant_onlyTheTrustedDayProviderDecides() {
        // Provider pinned to a day far from the real system date: quota still evaluated against it.
        today = 1L
        sync(allowance = 60, consumed = 100)
        assertTrue(ParentalControlState.isAppQuotaExhausted(pkg))
    }

    @Test
    fun rolloverResetsConsumption() {
        sync(allowance = 60, consumed = 100)
        today += 1
        // Even without resetDayIfNeeded having run yet, a stale counter is not treated as today's.
        assertFalse(ParentalControlState.isAppQuotaExhausted(pkg))
        ParentalControlState.addConsumedSeconds(pkg, 5)
        assertEquals(5L, ParentalControlState.getRestriction(pkg)!!.consumedSeconds)
    }

    @Test
    fun parseParentRules_allFieldsAndInvalidDropped() {
        val rules = parseParentRuleList(mapOf(
            "blockNow" to true,
            "cycleUsageSeconds" to 600L, "cycleCooldownSeconds" to 120L,
            "schedule" to listOf(
                mapOf("days" to listOf(1L, 2L), "startMinute" to 1260L, "endMinute" to 420L),
                mapOf("days" to listOf(9L), "startMinute" to 1L, "endMinute" to 2L) // invalid day: dropped
            )
        ))
        assertEquals(listOf(
            AppRule.ImmediateBlock,
            AppRule.UsageCycle(600_000, 120_000),
            AppRule.Schedule(listOf(ScheduleWindow(setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY), 1260, 420)))
        ), rules)
        assertEquals(emptyList<AppRule>(), parseParentRuleList(mapOf("cycleUsageSeconds" to 0L, "cycleCooldownSeconds" to 5L)))
        assertEquals(emptyList<AppRule>(), parseParentRuleList(mapOf("cycleUsageSeconds" to 600L))) // needs both
    }

    @Test
    fun ruleMapperRoundTrip_andCorruptRowsIgnored() {
        val rules = listOf(
            SourcedRule(RuleSource.PERSONAL, AppRule.UsageCycle(600_000, 120_000)),
            SourcedRule(RuleSource.PARENT, AppRule.DailyAllowance(3_600_000)),
            SourcedRule(RuleSource.PARENT, AppRule.ImmediateBlock),
            SourcedRule(RuleSource.PERSONAL, AppRule.Schedule(listOf(ScheduleWindow(setOf(DayOfWeek.SUNDAY), 0, 60))))
        )
        val entities = rules.map { RuleMapper.toEntity(pkg, "YouTube", it, 1L) }
        assertEquals(rules, entities.mapNotNull(RuleMapper::toSourced))
        assertNull(RuleMapper.toSourced(AppRuleEntity(pkg, "ALIEN", "USAGE_CYCLE", "x", 1, 1, updatedAtWallMs = 0)))
        assertNull(RuleMapper.toSourced(AppRuleEntity(pkg, "PERSONAL", "USAGE_CYCLE", "x", null, 1, updatedAtWallMs = 0)))
        assertEquals(mapOf(pkg to rules), RuleMapper.group(entities))
    }
}
