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
 * Idempotent and crash-safe: each step is independent and recorded on its own once it has
 * verifiably succeeded; a failed step is retried on the next start, and the done-flag is written
 * only when every step has succeeded (hardening brief §19 — it used to be set even after a
 * failure, so a failed step was never retried).
 */
object LegacyFamilyCleanup {
    private const val TAG = "LegacyFamilyCleanup"
    private const val PREFS = "mm_personal_edition"
    private const val KEY_DONE = "familyCleanupV1"
    private const val KEY_NOTICE = "familyNoticePending"
    private const val KEY_HAD_FAMILY = "familyStateSeen"
    private const val STEP_PREFIX = "familyCleanupStep_"
    private const val KEY_ATTEMPTS = "familyCleanupAttempts"

    /** Every step; the cleanup is complete only when all have succeeded. */
    val STEPS = listOf("notification", "work", "prefs", "files", "keystore", "deviceAdmin")

    /** Pure: the steps still to run given those already recorded as succeeded. */
    fun pendingSteps(succeeded: Set<String>): List<String> = STEPS.filter { it !in succeeded }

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
        val p = prefs(context)
        // A forced run (tests) behaves like the first run; an ordinary run that is already done
        // returned above.
        val wasDone = !force && p.getBoolean(KEY_DONE, false)
        // Remembered from the first run: later runs no longer see the files they deleted.
        val hadFamily = p.getBoolean(KEY_HAD_FAMILY, false) || hadFamilyState(stems)
        p.edit().putBoolean(KEY_HAD_FAMILY, hadFamily).putInt(KEY_ATTEMPTS, p.getInt(KEY_ATTEMPTS, 0) + 1).apply()
        val succeeded = STEPS.filterTo(HashSet()) { p.getBoolean(STEP_PREFIX + it, false) }
        // force (tests) re-runs every step; otherwise only the ones not yet recorded as succeeded.
        val pending = if (force) STEPS.toSet() else pendingSteps(succeeded).toSet()
        fun step(name: String, block: () -> Unit) {
            if (name !in pending) return
            try {
                block()
                p.edit().putBoolean(STEP_PREFIX + name, true).apply()
                succeeded += name
            } catch (e: Exception) {
                Log.w(TAG, "Cleanup step '$name' failed; retried next start", e)
            }
        }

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
            val failed = prefsToDelete(stems).filterNot { stem ->
                if (Build.VERSION.SDK_INT >= 24) context.deleteSharedPreferences(stem) else File(prefDir, "$stem.xml").delete()
            }
            check(failed.isEmpty()) { "${failed.size} preference file(s) not deleted" }
        }
        step("files") {
            check(File(context.filesDir, "nearby_parent").deleteRecursively()) { "nearby_parent" }
            check(File(context.cacheDir, "remote_icons").deleteRecursively()) { "remote_icons" }
            context.databaseList().filter { it.startsWith("firestore.") || it.startsWith("com.google.firebase") }
                .forEach { check(context.deleteDatabase(it) || it.endsWith("-journal") || it.endsWith("-wal") || it.endsWith("-shm")) { "database" } }
        }
        step("keystore") {
            // No AndroidKeyStore provider (never on a device) means no Family keys can exist.
            val ks = try { KeyStore.getInstance("AndroidKeyStore").apply { load(null) } }
                catch (e: java.security.KeyStoreException) { return@step }
            FAMILY_KEY_ALIASES.forEach { if (ks.containsAlias(it)) ks.deleteEntry(it) }
            check(FAMILY_KEY_ALIASES.none { ks.containsAlias(it) }) { "key alias still present" }
        }
        step("deviceAdmin") { releaseDeviceAdmin(context) }

        val remaining = pendingSteps(succeeded)
        if (remaining.isEmpty()) {
            // The one-time explanation is raised only by the run that completes the cleanup.
            p.edit().apply { if (!wasDone) putBoolean(KEY_NOTICE, hadFamily) }.putBoolean(KEY_DONE, true).apply()
            Log.i(TAG, "Family cleanup complete (hadFamily=$hadFamily)")
        } else {
            Log.w(TAG, "Family cleanup incomplete; pending steps: $remaining")
        }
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
        // removeActiveAdmin is asynchronous; a still-listed admin is retried on the next start.
        check(!dpm.isDeviceOwnerApp(context.packageName)) { "still device owner" }
    }

    /** True once, after an upgrade from a build where Family was set up; the UI explains the change. */
    fun consumeNotice(context: Context): Boolean {
        val p = prefs(context)
        if (!p.getBoolean(KEY_NOTICE, false)) return false
        p.edit().putBoolean(KEY_NOTICE, false).apply()
        return true
    }

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
