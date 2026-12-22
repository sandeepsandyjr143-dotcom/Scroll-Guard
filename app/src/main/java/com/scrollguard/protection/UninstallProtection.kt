package com.scrollguard.protection

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.util.Log
import com.scrollguard.AdminReceiver

/**
 * Uninstall-protection state, using only supported Android mechanisms (stable contract for the UI):
 *
 *  - [Level.NONE]: ordinary install. MinuteMine can always be uninstalled and its permissions
 *    revoked; Personal Mode adds only voluntary in-app friction (math / PIN) before restrictions
 *    are turned off.
 *  - [Level.ADMIN_FRICTION]: Device Admin ("Strict Mode") is active. Android requires the user to
 *    deactivate admin in Settings before uninstalling. This is friction, NOT prevention: anyone
 *    with the device can deactivate it, and Android always allows that.
 *  - [Level.DEVICE_OWNER_BLOCKED]: MinuteMine is the device owner AND uninstall is blocked via
 *    DevicePolicyManager.setUninstallBlocked. Only possible on a device deliberately provisioned
 *    for it (factory reset / QR provisioning, or `adb shell dpm set-device-owner` on a device with
 *    no accounts). Removal requires the parent-authorized [releaseDeviceOwner] path or a factory
 *    reset (always available as the system recovery path). Authorization: [OwnerReleaseGate].
 *
 * Never presented as impossible to bypass. No overlays, accessibility tricks or hidden settings
 * manipulation are used to stop removal.
 */
object UninstallProtection {
    private const val TAG = "UninstallProtection"
    private const val PREFS = "mm_uninstall_protection"
    /** Set when protection was enabled on a family-managed device; cleared only by authorized paths. */
    private const val KEY_EXPECTED = "expected_on"
    private const val KEY_LAST_FAILED = "last_attempt_failed"

    /**
     * Owner-facing status (DEC22 item 5). Never "ENABLED" unless Android reports it.
     *  - UNSUPPORTED: the device does not offer Device Admin (FEATURE_DEVICE_ADMIN missing).
     *  - DISABLED: Personal Mode. MinuteMine stays legitimately removable; nothing to configure.
     *  - AUTHORIZATION_REQUIRED: family-managed (the parent paired this device with their account
     *    or pairing code) and Android's own Device Admin consent has not been given yet.
     *  - ENABLED: Device Admin active (uninstall needs admin deactivation first) or, on a
     *    provisioned device, device-owner uninstall block.
     *  - FAILED: the last activation attempt did not take effect.
     *  - RECOVERY_REQUIRED: it was enabled on this family-managed device and has since been
     *    removed outside an authorized path (e.g. in Android Settings): the parent must re-enable.
     */
    enum class Status { UNSUPPORTED, AUTHORIZATION_REQUIRED, ENABLED, DISABLED, FAILED, RECOVERY_REQUIRED }

    data class Inputs(
        val featureSupported: Boolean,
        val familyManaged: Boolean,
        val adminActive: Boolean,
        val deviceOwnerBlocked: Boolean,
        val expectedOn: Boolean,
        val lastAttemptFailed: Boolean
    )

    /** Pure, unit-tested. */
    fun resolve(i: Inputs): Status = when {
        i.deviceOwnerBlocked || i.adminActive -> Status.ENABLED
        !i.featureSupported -> Status.UNSUPPORTED
        !i.familyManaged -> Status.DISABLED
        i.expectedOn -> Status.RECOVERY_REQUIRED
        i.lastAttemptFailed -> Status.FAILED
        else -> Status.AUTHORIZATION_REQUIRED
    }

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun status(context: Context): Status {
        val app = context.applicationContext
        val st = state(app)
        val family = OwnerReleaseGate.isPairedChild(app)
        // The parent removed this device from the family: the expectation ends with the pairing.
        if (!family && prefs(app).getBoolean(KEY_EXPECTED, false)) prefs(app).edit().putBoolean(KEY_EXPECTED, false).apply()
        return resolve(Inputs(
            featureSupported = app.resources.getBoolean(com.scrollguard.R.bool.uninstall_protection_available) &&
                app.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_DEVICE_ADMIN),
            familyManaged = family,
            adminActive = st.deviceAdminActive,
            deviceOwnerBlocked = st.level == Level.DEVICE_OWNER_BLOCKED,
            expectedOn = family && prefs(app).getBoolean(KEY_EXPECTED, false),
            lastAttemptFailed = prefs(app).getBoolean(KEY_LAST_FAILED, false)
        ))
    }

    /**
     * Android's own consent screen for Device Admin — only for a family-managed device (Personal
     * Mode is never offered a removal trap). Null when not applicable.
     */
    fun activationIntent(context: Context, explanation: String): android.content.Intent? {
        if (!OwnerReleaseGate.isPairedChild(context)) return null
        if (status(context) == Status.ENABLED || status(context) == Status.UNSUPPORTED) return null
        return android.content.Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
            .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin(context))
            .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, explanation)
    }

    /** After the consent screen returns: record the real outcome (never assumed). */
    fun recordActivationOutcome(context: Context): Status {
        val active = state(context).deviceAdminActive
        prefs(context).edit().putBoolean(KEY_LAST_FAILED, !active).apply()
        if (active) onAdminEnabled(context)
        return status(context)
    }

    /** AdminReceiver.onEnabled: on a family-managed device, removal from now on needs recovery. */
    fun onAdminEnabled(context: Context) {
        val e = prefs(context).edit().putBoolean(KEY_LAST_FAILED, false)
        if (OwnerReleaseGate.isPairedChild(context)) e.putBoolean(KEY_EXPECTED, true)
        e.apply()
    }

    /** Device credential / parent-authorized release paths call this after succeeding. */
    fun onAuthorizedRelease(context: Context) {
        prefs(context).edit().putBoolean(KEY_EXPECTED, false).putBoolean(KEY_LAST_FAILED, false).apply()
    }

    enum class Level { NONE, ADMIN_FRICTION, DEVICE_OWNER_BLOCKED }

    data class State(
        val level: Level,
        val deviceAdminActive: Boolean,
        val isDeviceOwner: Boolean,
        val uninstallBlocked: Boolean
    )

    private fun admin(c: Context) = ComponentName(c, AdminReceiver::class.java)
    private fun dpm(c: Context) = c.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager

    fun state(context: Context): State {
        val dpm = dpm(context)
        val active = runCatching { dpm.isAdminActive(admin(context)) }.getOrDefault(false)
        val owner = runCatching { dpm.isDeviceOwnerApp(context.packageName) }.getOrDefault(false)
        val blocked = owner && runCatching { dpm.isUninstallBlocked(admin(context), context.packageName) }.getOrDefault(false)
        val level = when {
            owner && blocked -> Level.DEVICE_OWNER_BLOCKED
            active -> Level.ADMIN_FRICTION
            else -> Level.NONE
        }
        return State(level, active, owner, blocked)
    }

    /**
     * Blocks/unblocks uninstalling MinuteMine. Only works when MinuteMine is device owner; returns
     * false otherwise (ordinary Device Admin cannot do this). Callers must have verified parent
     * authorization (parent PIN / parent account) first.
     */
    fun setUninstallBlocked(context: Context, blocked: Boolean): Boolean {
        if (!state(context).isDeviceOwner) return false
        if (!blocked && OwnerReleaseGate.evaluate(context) != OwnerReleaseGate.Decision.ALLOWED) {
            Log.w(TAG, "Refused to unblock uninstall: not authorized (${OwnerReleaseGate.evaluate(context)})")
            return false
        }
        return runCatching {
            dpm(context).setUninstallBlocked(admin(context), context.packageName, blocked); true
        }.onFailure { Log.w(TAG, "setUninstallBlocked failed", it) }.getOrDefault(false)
    }

    /**
     * Parent-authorized exit from device-owner mode: unblocks uninstall and gives up device
     * ownership so the device returns to an ordinary configuration.
     */
    @Suppress("DEPRECATION") // clearDeviceOwnerApp is the supported self-release API
    fun releaseDeviceOwner(context: Context): Boolean {
        if (!state(context).isDeviceOwner) return false
        // DEC04 §7: authorization is decided here from verifiable state, never by the caller and
        // never by arithmetic verification. See OwnerReleaseGate.
        val decision = OwnerReleaseGate.evaluate(context)
        if (decision != OwnerReleaseGate.Decision.ALLOWED) {
            Log.w(TAG, "Refused device-owner release: $decision")
            return false
        }
        setUninstallBlocked(context, false)
        return runCatching { dpm(context).clearDeviceOwnerApp(context.packageName); true }
            .onFailure { Log.w(TAG, "clearDeviceOwnerApp failed", it) }.getOrDefault(false)
            .also { if (it) onAuthorizedRelease(context) }
    }
}
