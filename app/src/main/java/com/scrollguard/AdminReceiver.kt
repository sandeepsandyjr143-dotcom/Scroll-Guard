package com.scrollguard

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.Toast
import com.scrollguard.data.ScrollGuardDatabase
import com.scrollguard.parental.SyncEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class AdminReceiver : DeviceAdminReceiver() {

    companion object {
        private const val TAG = "AdminReceiver"
    }

    override fun onEnabled(context: Context, intent: Intent) {
        Toast.makeText(context, context.getString(R.string.toast_protection_enabled), Toast.LENGTH_SHORT).show()
        com.scrollguard.protection.UninstallProtection.onAdminEnabled(context)
    }

    override fun onDisabled(context: Context, intent: Intent) {
        Toast.makeText(context, context.getString(R.string.toast_protection_disabled), Toast.LENGTH_SHORT).show()
        // Removing Device Admin is a legitimate Android control (it re-enables uninstall) and is
        // always honoured — but it must not double as a way to END a Focus session: it used to call
        // TimerState.reset(), so toggling Strict Mode off (or removing admin in Settings) skipped
        // the math-puzzle gate entirely. The session itself never depended on admin, so it simply
        // continues; only the uninstall-protection flag changes.
        TimerState.load(context)
        if (TimerState.strictMode) {
            TimerState.strictMode = false
            TimerState.save(context)
        }

        // Tamper signal: if this is a paired child device, a parent-authorized protection layer
        // being removed is exactly the kind of event the parent should learn about immediately,
        // not up to ~10-15 minutes later via generic staleness (see SyncEngine.pushTamperAlert's
        // doc). goAsync() extends this receiver's lifetime long enough for the async Firestore
        // write to actually complete before the system is free to kill the process — a plain
        // fire-and-forget launch from a BroadcastReceiver callback has no such guarantee.
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val appContext = context.applicationContext
                val dao = ScrollGuardDatabase.getDatabase(appContext).parentalDao()
                ParentalControlState.hydrateFromRoom(appContext, dao)
                val nearbyOnly = com.scrollguard.nearby.FamilyLinkStore.mode(appContext) ==
                    com.scrollguard.nearby.FamilyLinkMode.NEARBY_ONLY
                if (ParentalControlState.isPaired && ParentalControlState.role == "child" && !nearbyOnly) {
                    SyncEngine(appContext).pushTamperAlert("device_admin_disabled")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to push device-admin-disabled tamper alert", e)
            } finally {
                pendingResult.finish()
            }
        }
    }
}