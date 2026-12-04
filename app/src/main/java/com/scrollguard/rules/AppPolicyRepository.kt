package com.scrollguard.rules

import android.content.Context
import com.scrollguard.ParentalControlState
import com.scrollguard.TimerState
import com.scrollguard.engine.AppRule
import com.scrollguard.engine.PolicyDecision
import com.scrollguard.engine.PolicyResolver
import com.scrollguard.engine.RuleSource
import com.scrollguard.engine.android.EnforcementCoordinator

/**
 * One authoritative per-app view for the UI (DEC04 §9, §11): it separates the three independent
 * things that were being conflated on screen —
 *  - membership of the global Focus Session app list (TimerState.monitoredApps),
 *  - individual personal rules (Room app_rules, source PERSONAL),
 *  - parent-managed restrictions (source PARENT / parental daily quota),
 * and reports which of them is blocking right now. A personal rule switched OFF during a focus
 * session therefore shows as "no personal rule, still restricted by FOCUS_SESSION".
 */
data class AppPolicyView(
    val packageName: String,
    val inFocusSession: Boolean,
    val personalRules: List<AppRule>,
    val parentRules: List<AppRule>,
    val parentManaged: Boolean,
    val decision: PolicyDecision,
    /** Policies blocking right now; empty = the app is usable. */
    val activeRestrictions: Set<PolicyResolver.Source>
) {
    val currentlyBlocked: Boolean get() = decision is PolicyDecision.Blocked
    val hasPersonalRule: Boolean get() = personalRules.isNotEmpty()
}

object AppPolicyRepository {

    fun view(context: Context, packageName: String): AppPolicyView {
        AppRulesRepository.init(context.applicationContext)
        val rules = if (EnforcementCoordinator.isInitialized) EnforcementCoordinator.engine.rulesFor(packageName) else emptyList()
        val parentRules = rules.filter { it.source == RuleSource.PARENT }.map { it.rule }
        return AppPolicyView(
            packageName = packageName,
            inFocusSession = packageName in TimerState.monitoredApps,
            personalRules = rules.filter { it.source == RuleSource.PERSONAL }.map { it.rule },
            parentRules = parentRules,
            parentManaged = parentRules.isNotEmpty() || ParentalControlState.isParentallyRestricted(packageName),
            decision = EnforcementCoordinator.decide(packageName),
            activeRestrictions = EnforcementCoordinator.restrictionSources(packageName)
        )
    }

    /** Views for every app the user manages in any way (session member, rule, or parent). */
    fun managedApps(context: Context): List<AppPolicyView> {
        AppRulesRepository.init(context.applicationContext)
        val pkgs = LinkedHashSet<String>()
        pkgs += TimerState.monitoredApps
        if (EnforcementCoordinator.isInitialized) pkgs += EnforcementCoordinator.engine.packagesWithRules()
        return pkgs.map { view(context, it) }
    }
}
