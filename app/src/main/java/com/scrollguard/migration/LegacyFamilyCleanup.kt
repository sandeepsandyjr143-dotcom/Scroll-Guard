package com.scrollguard.migration

import android.app.NotificationManager
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.work.WorkManager
import java.io.File
import java.security.KeyStore

/**
 * One-time cleanup when a device that ran the combined (Personal + Family) build is updated to
 * Personal Edition (docs/release/PERSONAL_DATA_MIGRATION.md). Family code no longer exists in this
 * build, so everything it left behind is inert; this removes it so nothing keeps alerting, waking
 * or occupying storage:
 *
 *  - the "This phone is managed by MinuteMine Family" notification (id 7401, channel
 *    family_managed) — the owner-reported repeated notification — and its channel;
 *  - Family WorkManager jobs (parental_sync, mm_nearby_parent_sync), whose worker classes no
 *    longer exist;
 *  - Family preferences, pairing secrets, cached parent/child data and icon caches;
 *  - Firebase Auth / Firestore local caches (nothing is deleted from any server);
 *  - Family Android Keystore keys;
 *  - a lingering Device Admin / device-owner registration from uninstall protection, so the
 *    user can uninstall and manage the app normally.
 *
 * Personal data (rules, usage, tasks, onboarding, commitments, motivation history, theme) is never
 * touched here; the Family Room tables are removed by ScrollGuardDatabase.MIGRATION_6_7.
 * Idempotent and crash-safe: each step is independent, and the done-flag is written last.
 */
object LegacyFamilyCleanup {
    private const val TAG = "LegacyFamilyCleanup"
    private const val PREFS = "mm_personal_edition"
    private const val KEY_DONE = "familyCleanupV1"
    private const val KEY_NOTICE = "familyNoticePending"

    const val FAMILY_NOTICE_ID = 7_401
    val FAMILY_CHANNELS = listOf("family_managed")
    val FAMILY_WORK = listOf("parental_sync", "mm_nearby_parent_sync")
    /** SharedPreferences files written only by Family code in the combined build. */
    val FAMILY_PREFS = listOf(
        "mm_family_link", "mm_nearby_child", "mm_sync_health", "sg_status_push", "sg_catalog",
        "mm_uninstall_protection"
    )
    /** Prefix-matched files: per-family icon fingerprints and Firebase SDK local state. */
    val FAMILY_PREF_PREFIXES = listOf(
        "sg_icons_", "com.google.firebase.", "FirebaseHeartBeat", "FirebaseAppHeartBeat",
        "com.google.android.gms.signin", "com.google.android.gms.appid"
    )
    val FAMILY_KEY_ALIASES = listOf("mm_nearby_wrap_v1", "mm_owner_release_gate_v1")

    /** Pure: whether any leftover Family state exists among [prefNames] (shared_prefs file stems). */
    fun hadFamilyState(prefNames: Collection<String>): Boolean = prefNames.any { name ->
        name in setOf("mm_family_link", "mm_nearby_child", "mm_sync_health", "sg_catalog", "sg_status_push") ||
            name.startsWith("sg_icons_")
    }

    /** Pure: which shared_prefs stems this cleanup deletes. Never matches personal files. */
    fun prefsToDelete(prefNames: Collection<String>): List<String> = prefNames.filter { n ->
        n in FAMILY_PREFS || FAMILY_PREF_PREFIXES.any { n.startsWith(it) }
    }

    fun isDone(context: Context) = prefs(context).getBoolean(KEY_DONE, false)

    /** Cheap; call from Application.onCreate. Runs the cleanup on a background thread once. */
    fun runOnceAsync(context: Context) {
        val app = context.applicationContext
        if (isDone(app)) return
        Thread({ runCatching { run(app) }.onFailure { Log.e(TAG, "Cleanup failed; will retry next start", it) } },
            "family-cleanup").start()
    }

    /** [force] is for tests only (the Application's own start-up run may already have finished). */
    @Synchronized
    fun run(context: Context, force: Boolean = false) {
        if (!force && isDone(context)) return
        val prefDir = File(context.applicationInfo.dataDir, "shared_prefs")
        val stems = prefDir.listFiles().orEmpty().filter { it.name.endsWith(".xml") }.map { it.name.removeSuffix(".xml") }
        val hadFamily = hadFamilyState(stems)

        step("notification") {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm?.cancel(FAMILY_NOTICE_ID)
            if (Build.VERSION.SDK_INT >= 26) FAMILY_CHANNELS.forEach { nm?.deleteNotificationChannel(it) }
        }
        step("work") {
            val wm = WorkManager.getInstance(context)
            FAMILY_WORK.forEach { wm.cancelUniqueWork(it) }
        }
        step("prefs") {
            prefsToDelete(stems).forEach { stem ->
                if (Build.VERSION.SDK_INT >= 24) context.deleteSharedPreferences(stem) else File(prefDir, "$stem.xml").delete()
            }
        }
        step("files") {
            File(context.filesDir, "nearby_parent").deleteRecursively()
            File(context.cacheDir, "remote_icons").deleteRecursively()
            context.databaseList().filter { it.startsWith("firestore.") || it.startsWith("com.google.firebase") }
                .forEach { context.deleteDatabase(it) }
        }
        step("keystore") {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            FAMILY_KEY_ALIASES.forEach { if (ks.containsAlias(it)) ks.deleteEntry(it) }
        }
        step("deviceAdmin") { releaseDeviceAdmin(context) }

        prefs(context).edit().putBoolean(KEY_NOTICE, hadFamily).putBoolean(KEY_DONE, true).apply()
        Log.i(TAG, "Family cleanup complete (hadFamily=$hadFamily)")
    }

    /**
     * Uninstall protection is not part of Personal Edition. The AdminReceiver component is gone, so
     * Android drops a plain device-admin registration with the update; a device-owner registration
     * (the old "strong" level, set up via adb) is released here so the app can be uninstalled.
     */
    private fun releaseDeviceAdmin(context: Context) {
        val dpm = context.getSystemService(DevicePolicyManager::class.java) ?: return
        if (dpm.isDeviceOwnerApp(context.packageName)) {
            runCatching { dpm.setUninstallBlocked(null, context.packageName, false) }
            @Suppress("DEPRECATION")
            runCatching { dpm.clearDeviceOwnerApp(context.packageName) }
                .onFailure { Log.w(TAG, "Device owner could not be cleared", it) }
        }
        dpm.activeAdmins.orEmpty().filter { it.packageName == context.packageName }
            .forEach { runCatching { dpm.removeActiveAdmin(it) } }
    }

    /** True once, after an upgrade from a build where Family was set up; the UI explains the change. */
    fun consumeNotice(context: Context): Boolean {
        val p = prefs(context)
        if (!p.getBoolean(KEY_NOTICE, false)) return false
        p.edit().putBoolean(KEY_NOTICE, false).apply()
        return true
    }

    private inline fun step(name: String, block: () -> Unit) {
        try { block() } catch (e: Exception) { Log.w(TAG, "Cleanup step '$name' failed", e) }
    }

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
