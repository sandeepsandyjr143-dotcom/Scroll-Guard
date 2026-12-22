package com.scrollguard.data.rules

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.scrollguard.engine.AppRule
import com.scrollguard.engine.RuleSource
import com.scrollguard.engine.RuleType
import com.scrollguard.engine.ScheduleCodec
import com.scrollguard.engine.SourcedRule
import com.scrollguard.engine.UsageCounters
import kotlinx.coroutines.flow.Flow

/**
 * One per-app rule. PERSONAL rows are written by the user via AppRulesRepository; PARENT rows are
 * a local mirror of the parent's Firestore config (replaced atomically on every successful pull)
 * so enforcement works offline. Only the columns relevant to [ruleType] are non-null.
 */
@Entity(tableName = "app_rules", primaryKeys = ["packageName", "source", "ruleType"])
data class AppRuleEntity(
    val packageName: String,
    val source: String,
    val ruleType: String,
    val appName: String,
    val usageAllowanceMs: Long? = null,
    val cooldownMs: Long? = null,
    val dailyAllowanceMs: Long? = null,
    val scheduleSpec: String? = null,
    val updatedAtWallMs: Long
)

/** Persisted engine counters — see [UsageCounters]. */
@Entity(tableName = "app_usage_state", primaryKeys = ["packageName", "source"])
data class AppUsageStateEntity(
    val packageName: String,
    val source: String,
    val cycleUsedMs: Long,
    val cycleIndex: Int,
    val cooldownStartElapsedMs: Long?,
    val cooldownEndElapsedMs: Long?,
    val cooldownEndWallMs: Long?,
    val cooldownBootCount: Int?,
    val dailyUsedMs: Long,
    val dailyEpochDay: Long,
    val updatedAtWallMs: Long
)

@Dao
interface RuleDao {
    @Query("SELECT * FROM app_rules")
    fun observeRules(): Flow<List<AppRuleEntity>>

    @Query("SELECT * FROM app_rules")
    suspend fun getAllRules(): List<AppRuleEntity>

    @Query("SELECT * FROM app_rules WHERE packageName = :packageName")
    suspend fun getRulesFor(packageName: String): List<AppRuleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRule(rule: AppRuleEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRules(rules: List<AppRuleEntity>)

    @Query("DELETE FROM app_rules WHERE packageName = :packageName AND source = :source AND ruleType = :ruleType")
    suspend fun deleteRule(packageName: String, source: String, ruleType: String)

    @Query("DELETE FROM app_rules WHERE packageName = :packageName AND source = :source")
    suspend fun deleteRulesFor(packageName: String, source: String)

    @Query("DELETE FROM app_rules WHERE source = :source")
    suspend fun deleteAllForSource(source: String)

    /**
     * One app has at most one PERSONAL rule: saving a new type replaces the old one in a single
     * transaction (one Flow emission), so switching cycle -> daily never leaves the cycle active.
     * Usage counters live in app_usage_state and are untouched.
     */
    @Transaction
    suspend fun replacePersonalRule(rule: AppRuleEntity) {
        deleteRulesFor(rule.packageName, RuleSource.PERSONAL.name)
        upsertRule(rule)
    }

    /** "Choose apps" Save: adds and removals of PERSONAL rules commit together or not at all. */
    @Transaction
    suspend fun applyPersonalSelection(add: List<AppRuleEntity>, removePackages: List<String>) {
        removePackages.forEach { deleteRulesFor(it, RuleSource.PERSONAL.name) }
        if (add.isNotEmpty()) upsertRules(add)
    }

    @Query("SELECT DISTINCT packageName FROM app_rules WHERE source = :source")
    suspend fun packagesFor(source: String): List<String>

    /** Atomically replaces every PARENT rule with the freshly pulled set. */
    @Transaction
    suspend fun replaceParentRules(rules: List<AppRuleEntity>) {
        deleteAllForSource(RuleSource.PARENT.name)
        if (rules.isNotEmpty()) upsertRules(rules)
    }

    @Query("SELECT * FROM app_usage_state")
    suspend fun getAllUsage(): List<AppUsageStateEntity>

    @Query("DELETE FROM app_usage_state")
    suspend fun clearUsage()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertUsage(rows: List<AppUsageStateEntity>)

    /** The engine snapshot is authoritative: rows for removed rules disappear too. */
    @Transaction
    suspend fun replaceUsage(rows: List<AppUsageStateEntity>) {
        clearUsage()
        if (rows.isNotEmpty()) upsertUsage(rows)
    }
}

/** Pure mapping between Room rows and engine types (unit-tested). */
object RuleMapper {

    fun toSourced(e: AppRuleEntity): SourcedRule? {
        val source = runCatching { RuleSource.valueOf(e.source) }.getOrNull() ?: return null
        val rule: AppRule = when (runCatching { RuleType.valueOf(e.ruleType) }.getOrNull()) {
            RuleType.USAGE_CYCLE -> AppRule.UsageCycle(e.usageAllowanceMs ?: return null, e.cooldownMs ?: return null)
            RuleType.DAILY_ALLOWANCE -> AppRule.DailyAllowance(e.dailyAllowanceMs ?: return null)
            RuleType.SCHEDULE -> AppRule.Schedule(ScheduleCodec.decode(e.scheduleSpec).ifEmpty { return null })
            RuleType.IMMEDIATE_BLOCK -> AppRule.ImmediateBlock
            null -> return null
        }
        return SourcedRule(source, rule)
    }

    fun toEntity(packageName: String, appName: String, sr: SourcedRule, nowWallMs: Long): AppRuleEntity {
        val base = AppRuleEntity(packageName, sr.source.name, sr.rule.type.name, appName, updatedAtWallMs = nowWallMs)
        return when (val r = sr.rule) {
            is AppRule.UsageCycle -> base.copy(usageAllowanceMs = r.usageAllowanceMs, cooldownMs = r.cooldownMs)
            is AppRule.DailyAllowance -> base.copy(dailyAllowanceMs = r.allowanceMs)
            is AppRule.Schedule -> base.copy(scheduleSpec = ScheduleCodec.encode(r.windows))
            AppRule.ImmediateBlock -> base
        }
    }

    fun group(entities: List<AppRuleEntity>): Map<String, List<SourcedRule>> =
        entities.groupBy { it.packageName }.mapValues { (_, rows) -> rows.mapNotNull(::toSourced) }
            .filterValues { it.isNotEmpty() }

    fun toCounters(e: AppUsageStateEntity): UsageCounters? {
        val source = runCatching { RuleSource.valueOf(e.source) }.getOrNull() ?: return null
        return UsageCounters(e.packageName, source, e.cycleUsedMs, e.cycleIndex, e.cooldownStartElapsedMs,
            e.cooldownEndElapsedMs, e.cooldownEndWallMs, e.cooldownBootCount, e.dailyUsedMs, e.dailyEpochDay)
    }

    fun toEntity(c: UsageCounters, nowWallMs: Long) = AppUsageStateEntity(
        c.packageName, c.source.name, c.cycleUsedMs, c.cycleIndex, c.cooldownStartElapsedMs,
        c.cooldownEndElapsedMs, c.cooldownEndWallMs, c.cooldownBootCount, c.dailyUsedMs, c.dailyEpochDay, nowWallMs
    )
}
