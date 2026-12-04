package com.scrollguard.engine

/**
 * Authoritative protection state for the UI (DEC04 §14). Never inferred from one permission
 * flag: accessibility *enabled* and *connected* are separate inputs, and "active" requires that
 * something is actually configured. The UI must never say an app is protected when the
 * enforcement mechanism is unavailable.
 */
enum class ProtectionHeadline {
    /** Accessibility service not enabled in Settings: nothing can be enforced. */
    PERMISSION_REQUIRED,
    /** Enabled in Settings but not connected (killed, crashed, restricted): nothing enforced. */
    SERVICE_UNAVAILABLE,
    /** Connected; rules still loading (startup snapshot enforced meanwhile). */
    STARTING,
    /** Rules could not be loaded after retries. */
    RECOVERY_REQUIRED,
    /** Working, but no focus-session app, personal rule or parent policy exists. */
    READY_NOTHING_CONFIGURED,
    /** Working and configured; nothing is blocked right now. */
    READY,
    /** Working, and at least one app is blocked right now. */
    PROTECTING
}

enum class DegradedReason { BATTERY_OPTIMIZATION, NO_USAGE_ACCESS }

data class ProtectionStatus(
    val headline: ProtectionHeadline,
    val accessibilityEnabled: Boolean,
    val serviceConnected: Boolean,
    val rulesConfigured: Boolean,
    val focusSessionActive: Boolean,
    val personalRestrictionActive: Boolean,
    val parentPolicyApplied: Boolean,
    val blockedAppCount: Int,
    /** Reliability/accuracy reductions; enforcement still works. */
    val degraded: Set<DegradedReason>
) {
    /** True only when enforcement can actually run. */
    val enforcementAvailable: Boolean get() = headline >= ProtectionHeadline.READY_NOTHING_CONFIGURED
}

object ProtectionStatusResolver {
    data class Inputs(
        val accessibilityEnabled: Boolean,
        val serviceConnected: Boolean,
        val hydrating: Boolean,
        val recoveryRequired: Boolean,
        val focusSessionMembers: Int,
        val focusSessionActive: Boolean,
        val personalRulePackages: Int,
        val parentPolicyApplied: Boolean,
        val personalRestrictionActive: Boolean,
        val blockedAppCount: Int,
        val batteryOptimizationIgnored: Boolean,
        val usageAccessGranted: Boolean
    )

    fun resolve(i: Inputs): ProtectionStatus {
        val configured = i.focusSessionMembers > 0 || i.personalRulePackages > 0 || i.parentPolicyApplied
        val headline = when {
            !i.accessibilityEnabled -> ProtectionHeadline.PERMISSION_REQUIRED
            !i.serviceConnected -> ProtectionHeadline.SERVICE_UNAVAILABLE
            i.recoveryRequired -> ProtectionHeadline.RECOVERY_REQUIRED
            i.hydrating -> ProtectionHeadline.STARTING
            !configured -> ProtectionHeadline.READY_NOTHING_CONFIGURED
            i.blockedAppCount > 0 -> ProtectionHeadline.PROTECTING
            else -> ProtectionHeadline.READY
        }
        val running = headline >= ProtectionHeadline.STARTING
        return ProtectionStatus(
            headline = headline,
            accessibilityEnabled = i.accessibilityEnabled,
            serviceConnected = i.serviceConnected,
            rulesConfigured = configured,
            focusSessionActive = i.focusSessionActive,
            personalRestrictionActive = running && i.personalRestrictionActive,
            parentPolicyApplied = i.parentPolicyApplied,
            blockedAppCount = if (running) i.blockedAppCount else 0,
            degraded = buildSet {
                if (!i.batteryOptimizationIgnored) add(DegradedReason.BATTERY_OPTIMIZATION)
                if (!i.usageAccessGranted) add(DegradedReason.NO_USAGE_ACCESS)
            }
        )
    }
}
