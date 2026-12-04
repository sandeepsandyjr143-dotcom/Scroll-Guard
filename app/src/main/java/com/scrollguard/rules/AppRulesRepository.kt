package com.scrollguard.rules

import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import com.scrollguard.AccessibilityUtils
import com.scrollguard.ParentalControlState
import com.scrollguard.data.ScrollGuardDatabase
import com.scrollguard.data.rules.RuleMapper
import com.scrollguard.engine.AppRule
import com.scrollguard.engine.AppRuleStatus
import com.scrollguard.engine.AppRuleValidator
import com.scrollguard.engine.BlockReason
import com.scrollguard.engine.PolicyDecision
import com.scrollguard.engine.RuleError
import com.scrollguard.engine.RuleSource
import com.scrollguard.engine.RuleType
import com.scrollguard.engine.SourcedRule
import com.scrollguard.engine.android.EnforcementCoordinator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Protection health contract (UI reads it via [AppRulesRepository.health]):
 * INITIALIZING — service up, rules still loading (startup snapshot enforced meanwhile);
 * ACTIVE — accessibility running and rules loaded; DEGRADED — working, but something reduces
 * reliability or accuracy (battery optimization on, Usage Access off); INACTIVE — accessibility
 * off / not running (= Disabled); RECOVERY_REQUIRED — rules could not be loaded after retries.
 * "Display over other apps" is no longer required: every block surface is either BlockActivity
 * (started by the bound accessibility service) or a TYPE_ACCESSIBILITY_OVERLAY.
 */
enum class EnforcementLevel { ACTIVE, DEGRADED, INACTIVE, INITIALIZING, RECOVERY_REQUIRED }

data class EnforcementHealth(
    val level: EnforcementLevel,
    /** AccessibilityUtils.ProtectionState name. */
    val accessibilityState: String,
    val overlayPermission: Boolean,
    val batteryOptimizationIgnored: Boolean,
    val usageAccessGranted: Boolean,
    /** Last successful parent-policy pull on a paired child; null otherwise. */
    val lastPolicySyncWallMs: Long?,
    val isPairedChild: Boolean,
    /** DEC04 §14: explicit, non-inferred protection state. Prefer this over [level] in new UI. */
    val status: com.scrollguard.engine.ProtectionStatus? = null
) {
    companion object {
        val UNKNOWN = EnforcementHealth(EnforcementLevel.INACTIVE, "DISABLED", false, false, false, null, false)
    }
}

sealed class RuleWriteResult {
    object Saved : RuleWriteResult()
    data class Invalid(val errors: List<RuleError>) : RuleWriteResult()
    /** Removing/loosening a PERSONAL rule that is blocking right now needs force=true behind PinActivity. */
    object RequiresVerification : RuleWriteResult()
    data class Failed(val message: String) : RuleWriteResult()
}

/**
 * UI-facing entry point for per-app rules (contract §5.1). Main-safe; never throws.
 * PARENT rules are read-only here — they arrive through SyncEngine.pullConfig.
 */
object AppRulesRepository {
    private const val TAG = "AppRulesRepository"

    private val _health = MutableStateFlow(EnforcementHealth.UNKNOWN)
    val health: StateFlow<EnforcementHealth> = _health.asStateFlow()

    val appStatuses: StateFlow<List<AppRuleStatus>> get() = EnforcementCoordinator.statuses

    fun init(context: Context) {
        EnforcementCoordinator.init(context)
        refreshHealth(context)
    }

    fun statusFor(packageName: String): AppRuleStatus? =
        appStatuses.value.firstOrNull { it.packageName == packageName }

    suspend fun getRules(packageName: String): List<SourcedRule> = withContext(Dispatchers.IO) {
        EnforcementCoordinator.engine.rulesFor(packageName)
    }

    suspend fun setPersonalRule(
        context: Context, packageName: String, appName: String, rule: AppRule, force: Boolean = false
    ): RuleWriteResult = withContext(Dispatchers.IO) {
        init(context)
        val errors = AppRuleValidator.validate(rule, RuleSource.PERSONAL)
        if (errors.isNotEmpty()) return@withContext RuleWriteResult.Invalid(errors)
        if (!force && loosensActivePersonalBlock(packageName, rule)) return@withContext RuleWriteResult.RequiresVerification
        try {
            val entity = RuleMapper.toEntity(packageName, appName, SourcedRule(RuleSource.PERSONAL, rule),
                EnforcementCoordinator.trusted.nowWallMs())
            ScrollGuardDatabase.getDatabase(context).ruleDao().upsertRule(entity)
            RuleWriteResult.Saved
        } catch (e: Exception) {
            Log.e(TAG, "setPersonalRule failed", e)
            RuleWriteResult.Failed(e.message ?: "write failed")
        }
    }

    suspend fun removePersonalRule(
        context: Context, packageName: String, ruleType: RuleType, force: Boolean = false
    ): RuleWriteResult = withContext(Dispatchers.IO) {
        init(context)
        if (!force && personalBlockActive(packageName)) return@withContext RuleWriteResult.RequiresVerification
        try {
            ScrollGuardDatabase.getDatabase(context).ruleDao()
                .deleteRule(packageName, RuleSource.PERSONAL.name, ruleType.name)
            RuleWriteResult.Saved
        } catch (e: Exception) {
            Log.e(TAG, "removePersonalRule failed", e)
            RuleWriteResult.Failed(e.message ?: "delete failed")
        }
    }

    /**
     * The rule editor's "Restriction" switch turned OFF: removes EVERY personal rule of the
     * package (it used to delete only the type of the selected radio button, leaving e.g. a daily
     * allowance active behind a cycle). Parent rules and Focus Session membership are untouched;
     * use [AppPolicyRepository.view] afterwards to tell the user what still restricts the app.
     */
    suspend fun disablePersonalRules(
        context: Context, packageName: String, force: Boolean = false
    ): RuleWriteResult = withContext(Dispatchers.IO) {
        init(context)
        if (!force && personalBlockActive(packageName)) return@withContext RuleWriteResult.RequiresVerification
        try {
            ScrollGuardDatabase.getDatabase(context).ruleDao()
                .deleteRulesFor(packageName, RuleSource.PERSONAL.name)
            RuleWriteResult.Saved
        } catch (e: Exception) {
            Log.e(TAG, "disablePersonalRules failed", e)
            RuleWriteResult.Failed(e.message ?: "delete failed")
        }
    }

    /** A PERSONAL rule is blocking right now (independent of any focus-session or parent block). */
    private fun personalBlockActive(packageName: String): Boolean =
        com.scrollguard.engine.PolicyResolver.Source.PERSONAL_RULE in EnforcementCoordinator.restrictionSources(packageName)

    /** Tightening a rule mid-block is always allowed; anything else during an active block is not. */
    private fun loosensActivePersonalBlock(packageName: String, rule: AppRule): Boolean {
        if (!personalBlockActive(packageName)) return false
        val existing = EnforcementCoordinator.engine.rulesFor(packageName)
            .firstOrNull { it.source == RuleSource.PERSONAL && it.rule.type == rule.type }?.rule ?: return false
        return when {
            existing is AppRule.UsageCycle && rule is AppRule.UsageCycle ->
                rule.usageAllowanceMs > existing.usageAllowanceMs || rule.cooldownMs < existing.cooldownMs
            existing is AppRule.DailyAllowance && rule is AppRule.DailyAllowance ->
                rule.allowanceMs > existing.allowanceMs
            else -> true
        }
    }

    private fun protectionStatus(
        app: Context, a11y: AccessibilityUtils.ProtectionState, battery: Boolean, usageAccess: Boolean, pairedChild: Boolean
    ): com.scrollguard.engine.ProtectionStatus {
        val coordinatorUp = EnforcementCoordinator.isInitialized
        val rulePkgs = if (coordinatorUp) EnforcementCoordinator.engine.packagesWithRules() else emptySet()
        val personalPkgs = rulePkgs.count { p -> EnforcementCoordinator.engine.rulesFor(p).any { it.source == RuleSource.PERSONAL } }
        com.scrollguard.TimerState.load(app)
        val parentPkgs = if (pairedChild && ParentalControlState.globalEnabled)
            ParentalControlState.getAllRestrictions().keys.filter { ParentalControlState.isParentallyRestricted(it) }.toSet()
        else emptySet()
        val candidates = rulePkgs + com.scrollguard.TimerState.monitoredApps + parentPkgs
        val sources = if (coordinatorUp) candidates.associateWith { EnforcementCoordinator.restrictionSources(it) } else emptyMap()
        return com.scrollguard.engine.ProtectionStatusResolver.resolve(
            com.scrollguard.engine.ProtectionStatusResolver.Inputs(
                accessibilityEnabled = a11y == AccessibilityUtils.ProtectionState.ACTIVE ||
                    a11y == AccessibilityUtils.ProtectionState.ENABLED_BUT_NOT_RUNNING,
                serviceConnected = a11y == AccessibilityUtils.ProtectionState.ACTIVE,
                hydrating = coordinatorUp && EnforcementCoordinator.hydration == EnforcementCoordinator.Hydration.INITIALIZING,
                recoveryRequired = coordinatorUp && EnforcementCoordinator.hydration == EnforcementCoordinator.Hydration.RECOVERY_REQUIRED,
                focusSessionMembers = com.scrollguard.TimerState.monitoredApps.size,
                focusSessionActive = com.scrollguard.TimerState.isRunning(),
                personalRulePackages = personalPkgs,
                parentPolicyApplied = parentPkgs.isNotEmpty() || (pairedChild && ParentalControlState.globalEnabled &&
                    rulePkgs.any { p -> EnforcementCoordinator.engine.rulesFor(p).any { it.source == RuleSource.PARENT } }),
                personalRestrictionActive = sources.values.any { com.scrollguard.engine.PolicyResolver.Source.PERSONAL_RULE in it },
                blockedAppCount = sources.values.count { it.isNotEmpty() },
                batteryOptimizationIgnored = battery,
                usageAccessGranted = usageAccess
            )
        )
    }

    fun refreshHealth(context: Context) {
        val app = context.applicationContext
        val a11y = AccessibilityUtils.getProtectionState(app)
        val overlay = Settings.canDrawOverlays(app)
        val battery = (app.getSystemService(Context.POWER_SERVICE) as? PowerManager)
            ?.isIgnoringBatteryOptimizations(app.packageName) ?: false
        val pairedChild = ParentalControlState.isPaired && ParentalControlState.role == "child"
        val usageAccess = EnforcementCoordinator.hasUsageAccess(app)
        val level = when {
            a11y != AccessibilityUtils.ProtectionState.ACTIVE -> EnforcementLevel.INACTIVE
            EnforcementCoordinator.isInitialized &&
                EnforcementCoordinator.hydration == EnforcementCoordinator.Hydration.RECOVERY_REQUIRED ->
                EnforcementLevel.RECOVERY_REQUIRED
            EnforcementCoordinator.isInitialized &&
                EnforcementCoordinator.hydration == EnforcementCoordinator.Hydration.INITIALIZING ->
                EnforcementLevel.INITIALIZING
            !battery -> EnforcementLevel.DEGRADED
            else -> EnforcementLevel.ACTIVE
        }
        val status = runCatching { protectionStatus(app, a11y, battery, usageAccess, pairedChild) }.getOrNull()
        _health.value = EnforcementHealth(
            status = status,
            level = level,
            accessibilityState = a11y.name,
            overlayPermission = overlay,
            batteryOptimizationIgnored = battery,
            usageAccessGranted = usageAccess,
            lastPolicySyncWallMs = if (pairedChild) ParentalControlState.lastSuccessfulSyncWallMs else null,
            isPairedChild = pairedChild
        )
    }
}
