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
    }
}
