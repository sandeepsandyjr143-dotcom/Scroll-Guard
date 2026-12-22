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
    val batteryOptimizationIgnored: Boolean,
    val usageAccessGranted: Boolean,
    /** Last successful parent-policy pull on a paired child; null otherwise. */
    val lastPolicySyncWallMs: Long?,
    val isPairedChild: Boolean,
    /** DEC04 §14: explicit, non-inferred protection state. Prefer this over [level] in new UI. */
    val status: com.scrollguard.engine.ProtectionStatus? = null
) {
    companion object {
        val UNKNOWN = EnforcementHealth(EnforcementLevel.INACTIVE, "DISABLED", false, false, null, false)
    }
}

sealed class RuleWriteResult {
    object Saved : RuleWriteResult()
    data class Invalid(val errors: List<RuleError>) : RuleWriteResult()
    /**
     * Weakening a PERSONAL rule needs verification first: with commitment verification on, any
     * removal/loosening (see [com.scrollguard.commitment.RuleChangeGate]); with it off, only one
     * that is blocking right now (plain confirmation). Nothing was written.
     */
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
        if (!force && requiresVerification(context, packageName, rule)) return@withContext RuleWriteResult.RequiresVerification
        try {
            val entity = RuleMapper.toEntity(packageName, appName, SourcedRule(RuleSource.PERSONAL, rule),
                EnforcementCoordinator.trusted.nowWallMs())
            ScrollGuardDatabase.getDatabase(context).ruleDao().replacePersonalRule(entity)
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
        if (!force && requiresVerification(context, packageName, null)) return@withContext RuleWriteResult.RequiresVerification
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
        if (!force && requiresVerification(context, packageName, null)) return@withContext RuleWriteResult.RequiresVerification
        try {
            ScrollGuardDatabase.getDatabase(context).ruleDao()
                .deleteRulesFor(packageName, RuleSource.PERSONAL.name)
            RuleWriteResult.Saved
        } catch (e: Exception) {
            Log.e(TAG, "disablePersonalRules failed", e)
            RuleWriteResult.Failed(e.message ?: "delete failed")
        }
    }

    /** Outcome of [applySelection]; the UI reports exactly these numbers. */
    data class SelectionResult(
        val added: List<String>,
        val removed: List<String>,
        /** Deselected, but their personal rule is blocking right now: kept, never silently dropped. */
        val keptWhileBlocking: List<String>,
        val failure: String? = null,
        /**
         * Deselected, but commitment verification is on: kept until the user completes the
         * challenge for [com.scrollguard.commitment.CommitmentOperation.DeselectPersonalApps].
         */
        val keptPendingVerification: List<String> = emptyList()
    ) {
        val ok: Boolean get() = failure == null
    }

    /** Packages that currently have a PERSONAL rule (the "selected" state of Choose apps). */
    suspend fun personalPackages(context: Context): Set<String> = withContext(Dispatchers.IO) {
        try { ScrollGuardDatabase.getDatabase(context).ruleDao().packagesFor(RuleSource.PERSONAL.name).toSet() }
        catch (e: Exception) { Log.e(TAG, "personalPackages failed", e); emptySet() }
    }

    /**
     * Authoritative "Choose apps" contract (DEC22 §3). [selected] (package -> label) becomes the
     * set of apps with a personal rule: newly selected apps get [newAppRule]; apps that already
     * had a personal rule keep their configured limits; deselected apps lose their personal
     * rules, except one that is blocking right now (reported in keptWhileBlocking). Parent rules
     * are never touched. One Room transaction; the engine picks it up through observeRules().
     */
    suspend fun applySelection(
        context: Context, selected: Map<String, String>, newAppRule: AppRule.UsageCycle
    ): SelectionResult = applySelection(context, selected, selected.keys.associateWith { newAppRule })

    /**
     * Final UI/UX handoff ("Individual limits" / "Review"): every newly selected app carries its
     * own reviewed rule from [rulesForNew] — no silent apply-to-all. A newly selected app without
     * a rule, or any invalid rule, fails the whole save before anything is written.
     */
    suspend fun applySelection(
        context: Context, selected: Map<String, String>, rulesForNew: Map<String, AppRule.UsageCycle>
    ): SelectionResult = withContext(Dispatchers.IO) {
        init(context)
        try {
            val dao = ScrollGuardDatabase.getDatabase(context).ruleDao()
            val existing = dao.packagesFor(RuleSource.PERSONAL.name).toSet()
            val added = selected.keys.filter { it !in existing }
            val missing = added.filter { it !in rulesForNew }
            if (missing.isNotEmpty()) return@withContext SelectionResult(emptyList(), emptyList(), emptyList(),
                "MISSING_RULE:" + missing.joinToString())
            val errors = added.flatMap { AppRuleValidator.validate(rulesForNew.getValue(it), RuleSource.PERSONAL) }
            val outOfEditorRange = added.filter { !inEditorRange(rulesForNew.getValue(it)) }
            if (outOfEditorRange.isNotEmpty()) return@withContext SelectionResult(emptyList(), emptyList(), emptyList(),
                "OUT_OF_RANGE:" + outOfEditorRange.joinToString())
            if (errors.isNotEmpty()) return@withContext SelectionResult(emptyList(), emptyList(), emptyList(),
                errors.joinToString { it.name })
            val deselected = existing.filter { it !in selected.keys }
            // Verification on: every deselected app keeps its rule until a challenge authorizes the
            // removal (DEC22 owner P0: an "Allowed" rule is still a commitment). Off: only a rule
            // that is blocking right now is kept.
            val committed = com.scrollguard.commitment.CommitmentSettings.isEnabled(context)
            val pending = if (committed) deselected else emptyList()
            val (kept, removed) = (deselected - pending.toSet()).partition { personalBlockActive(it) }
            val now = EnforcementCoordinator.trusted.nowWallMs()
            val entities = added.map { pkg ->
                RuleMapper.toEntity(pkg, selected.getValue(pkg), SourcedRule(RuleSource.PERSONAL, rulesForNew.getValue(pkg)), now)
            }
            dao.applyPersonalSelection(entities, removed)
            SelectionResult(added, removed, kept, keptPendingVerification = pending)
        } catch (e: Exception) {
            Log.e(TAG, "applySelection failed", e)
            SelectionResult(emptyList(), emptyList(), emptyList(), e.message ?: "write failed")
        }
    }

    /** New picks use whole minutes 1..180 (DEC22 §2); older saved rules keep their values. */
    private fun inEditorRange(r: AppRule.UsageCycle): Boolean {
        fun ok(ms: Long) = ms % 60_000L == 0L &&
            ms / 60_000L in com.scrollguard.ui.rules.MinuteDuration.MIN..com.scrollguard.ui.rules.MinuteDuration.EDITOR_MAX
        return ok(r.usageAllowanceMs) && ok(r.cooldownMs)
    }

    private const val MIGRATION_PREFS = "mm_rule_migrations"
    private const val KEY_FOCUS_TO_RULES = "focus_apps_to_rules_v1"

    /**
     * One-time DEC22 §2 migration: apps in the legacy global Focus list (TimerState.monitoredApps,
     * configured under Gentle/Nuclear) become independent per-app UsageCycle rules, taking the
     * legacy free/lock durations clamped to 1..180 minutes. Nothing is deleted: the legacy list
     * and any running session are left as they are; apps that already have a personal rule keep
     * it; parent rules are untouched. Marked done only after the write commits, so a failure is
     * retried on the next launch. Returns the number of rules created.
     */
    suspend fun migrateLegacyFocusApps(context: Context): Int = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(MIGRATION_PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_FOCUS_TO_RULES, false)) return@withContext 0
        try {
            com.scrollguard.TimerState.load(app)
            val legacy = HashSet(com.scrollguard.TimerState.monitoredApps)
            val dao = ScrollGuardDatabase.getDatabase(app).ruleDao()
            val existing = dao.packagesFor(RuleSource.PERSONAL.name).toSet()
            val todo = legacy.filter { it !in existing }
            val usageMin = (com.scrollguard.TimerState.freeDuration / 60).coerceIn(1L, 180L)
            val coolMin = (com.scrollguard.TimerState.lockDuration / 60).coerceIn(1L, 180L)
            val rule = AppRule.UsageCycle(usageMin * 60_000L, coolMin * 60_000L)
            val now = System.currentTimeMillis()
            val entities = todo.map { pkg ->
                val label = runCatching {
                    app.packageManager.getApplicationLabel(app.packageManager.getApplicationInfo(pkg, 0)).toString()
                }.getOrDefault(pkg)
                RuleMapper.toEntity(pkg, label, SourcedRule(RuleSource.PERSONAL, rule), now)
            }
            if (entities.isNotEmpty()) dao.applyPersonalSelection(entities, emptyList())
            prefs.edit().putBoolean(KEY_FOCUS_TO_RULES, true).apply()
            entities.size
        } catch (e: Exception) {
            Log.e(TAG, "Legacy focus-app migration failed; will retry", e)
            0
        }
    }

    /** The app's PERSONAL rules as stored (Room is authoritative; the engine may lag a write). */
    private suspend fun storedPersonalRules(context: Context, packageName: String): List<AppRule> =
        ScrollGuardDatabase.getDatabase(context).ruleDao().getRulesFor(packageName)
            .filter { it.source == RuleSource.PERSONAL.name }
            .mapNotNull { RuleMapper.toSourced(it)?.rule }

    /**
     * Single authoritative gate for every personal write path (editor switch, editor save,
     * delete, Choose apps). [proposed] null = removal. Parent rules never reach here.
     */
    internal suspend fun requiresVerification(context: Context, packageName: String, proposed: AppRule?): Boolean =
        if (com.scrollguard.commitment.CommitmentSettings.isEnabled(context)) {
            com.scrollguard.commitment.RuleChangeGate.weakens(storedPersonalRules(context, packageName), proposed)
        } else if (proposed == null) personalBlockActive(packageName)
        else loosensActivePersonalBlock(packageName, proposed)

    /** Force-apply the change a completed challenge authorized (called by CommitmentRepository only). */
    internal suspend fun applyVerifiedLoosen(context: Context, packageName: String, appName: String, rule: AppRule): RuleWriteResult =
        setPersonalRule(context, packageName, appName, rule, force = true)

    internal suspend fun applyVerifiedRemoval(context: Context, packageNames: List<String>): RuleWriteResult = withContext(Dispatchers.IO) {
        init(context)
        try {
            ScrollGuardDatabase.getDatabase(context).ruleDao().applyPersonalSelection(emptyList(), packageNames)
            RuleWriteResult.Saved
        } catch (e: Exception) {
            Log.e(TAG, "applyVerifiedRemoval failed", e)
            RuleWriteResult.Failed(e.message ?: "delete failed")
        }
    }

    /** Whether any PERSONAL rule is stored (turning verification off would release them). */
    suspend fun hasPersonalRules(context: Context): Boolean = personalPackages(context).isNotEmpty()

    /** A PERSONAL rule is blocking right now (independent of any focus-session or parent block). */
    private fun personalBlockActive(packageName: String): Boolean =
        com.scrollguard.engine.PolicyResolver.Source.PERSONAL_RULE in EnforcementCoordinator.restrictionSources(packageName)

    /** Tightening a rule mid-block is always allowed; anything else during an active block is not. */
    private fun loosensActivePersonalBlock(packageName: String, rule: AppRule): Boolean {
        if (!personalBlockActive(packageName)) return false
        val personal = EnforcementCoordinator.engine.rulesFor(packageName).filter { it.source == RuleSource.PERSONAL }
        if (personal.isEmpty()) return false
        // Saving replaces every personal rule of the app; a different type swaps out the one
        // that is blocking right now, which is a loosening.
        if (personal.any { it.rule.type != rule.type }) return true
        val existing = personal.first().rule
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
            batteryOptimizationIgnored = battery,
            usageAccessGranted = usageAccess,
            lastPolicySyncWallMs = if (pairedChild) ParentalControlState.lastSuccessfulSyncWallMs else null,
            isPairedChild = pairedChild
        )
    }
}
