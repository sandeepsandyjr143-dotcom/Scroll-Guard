package com.scrollguard.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The ONE implementation of local data deletion (hardening brief §19). Privacy Centre and
 * Settings both call this; neither touches tables or preference files directly any more (the
 * Privacy Centre used raw SQL on two tables and left the usage-history store and Sleep report
 * behind, so "clear history" did not clear the history the Insights screen shows).
 *
 * Everything is on this device only; nothing is sent anywhere. Each part runs independently and
 * failures are reported back, never hidden: the caller tells the user if anything could not be
 * deleted.
 */
object LocalDataEraser {
    private const val TAG = "LocalDataEraser"

    enum class Scope {
        /** Usage and block history, usage summaries and the Sleep morning report. Rules stay. */
        HISTORY,
        /**
         * "Delete all app data": everything MinuteMine stored on this device — rules, tasks and
         * their alarms, focus session, Sleep settings and history, commitment settings, personal
         * promise, onboarding state, preferences and caches. Afterwards the caller restarts the
         * app ([restartClean]) so no in-memory state writes old values back.
         */
        ALL
    }

    data class Result(val failedParts: List<String>) {
        val ok: Boolean get() = failedParts.isEmpty()
    }

    /** Pure: which named parts a scope deletes (documentation + tests). */
    fun partsFor(scope: Scope): List<String> = when (scope) {
        Scope.HISTORY -> listOf("history_tables", "usage_history", "sleep_history", "reopen_episodes")
        Scope.ALL -> listOf("quiesce", "focus_session", "background_work", "task_alarms", "bedtime_alarm",
            "notifications", "all_tables", "usage_history", "sleep_history", "reopen_episodes", "commitment",
            "engine_prefs", "all_preferences", "caches", "verify")
    }

    /** Engine bookkeeping preference files cleared by [Scope.ALL]. */
    val ENGINE_PREFS = listOf("mm_notif_policy", "mm_omm_core", "mm_question_deadline", "mm_task_vibrated")

    /**
     * [Scope.ALL] runs in this order (hardening brief §15):
     *  1. close [DataDeletionGate], so no background writer starts a new write;
     *  2. quiesce: wait for an engine Room write, a Sleep wallet write and a task operation that
     *     are already running, and drop unwritten Sleep state;
     *  3. stop the focus session and its foreground service; cancel WorkManager work and wait;
     *  4. cancel task and bedtime alarms (while task rows still say what to cancel) and
     *     notifications;
     *  5. clear Room, usage history, Sleep, reopen episodes, commitment state, engine and all
     *     other preferences, and caches;
     *  6. verify that no table row and no preference file is left.
     * Any failed part is reported by name; success is never reported for incomplete deletion.
     */
    suspend fun erase(context: Context, scope: Scope): Result = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val failed = ArrayList<String>()
        fun part(name: String, block: () -> Unit) {
            if (name !in partsFor(scope)) return
            try { block() } catch (e: Exception) { failed += name; Log.w(TAG, "Could not delete $name", e) }
        }
        val db = ScrollGuardDatabase.getDatabase(app)
        if (scope == Scope.ALL) DataDeletionGate.close()
        part("quiesce") {
            kotlinx.coroutines.runBlocking {
                if (com.scrollguard.engine.android.EnforcementCoordinator.isInitialized)
                    com.scrollguard.engine.android.EnforcementCoordinator.quiesceForDeletion()
                com.scrollguard.tasks.TaskRepository(app).awaitIdleForDeletion()
            }
            check(com.scrollguard.sleep.SleepModeController.quiesceForDeletion()) { "sleep writer busy" }
        }
        // Scheduled work first, while the task rows still say what to cancel.
        part("task_alarms") {
            val scheduler = com.scrollguard.tasks.TaskAlarmScheduler(app)
            kotlinx.coroutines.runBlocking { com.scrollguard.tasks.TaskRepository(app).all() }.forEach {
                scheduler.cancel(it.id); scheduler.cancelOverdue(it.id); com.scrollguard.tasks.TaskNotifier.cancel(app, it.id)
            }
        }
        part("bedtime_alarm") { com.scrollguard.notify.BedtimeReminder.cancel(app) }
        part("background_work") {
            androidx.work.WorkManager.getInstance(app).cancelAllWork().result.get(10, java.util.concurrent.TimeUnit.SECONDS)
        }
        part("notifications") { androidx.core.app.NotificationManagerCompat.from(app).cancelAll() }
        part("history_tables") {
            db.runInTransaction {
                db.openHelper.writableDatabase.execSQL("DELETE FROM block_events")
                db.openHelper.writableDatabase.execSQL("DELETE FROM usage_records")
            }
        }
        part("all_tables") { db.clearAllTables() }
        part("usage_history") { com.scrollguard.reporting.UsageHistoryStore.clear(app) }
        part("sleep_history") { com.scrollguard.sleep.SleepModeController.clearHistory(app) }
        part("reopen_episodes") { check(app.getSharedPreferences("mm_reopen", Context.MODE_PRIVATE).edit().clear().commit()) }
        part("focus_session") {
            com.scrollguard.TimerState.reset(app)
            // stopService, not a RESET start: a start from the background can be refused.
            app.stopService(android.content.Intent(app, com.scrollguard.TimerService::class.java))
        }
        part("commitment") { com.scrollguard.commitment.CommitmentRepository.clearPersisted(app) }
        part("engine_prefs") {
            ENGINE_PREFS.forEach { check(app.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit()) { it } }
        }
        // Last: every preference file (settings, Sleep, commitment mode, onboarding, promise...).
        part("all_preferences") {
            val dir = java.io.File(app.applicationInfo.dataDir, "shared_prefs")
            dir.listFiles().orEmpty().filter { it.name.endsWith(".xml") }.map { it.name.removeSuffix(".xml") }.forEach { name ->
                app.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
                check(app.deleteSharedPreferences(name)) { name }
            }
        }
        part("caches") { app.cacheDir.listFiles().orEmpty().forEach { check(it.deleteRecursively()) { it.name } } }
        part("verify") { verifyErased(app, db) }
        Result(failed)
    }

    /** Library bookkeeping that holds no user data and may be rewritten by the library itself. */
    private fun isLibraryInternal(prefsName: String) = prefsName.startsWith("androidx.work") || prefsName.startsWith("WebView")

    /** Throws naming what survived: a table with rows, or a MinuteMine preference file. */
    private fun verifyErased(app: Context, db: ScrollGuardDatabase) {
        val sql = db.openHelper.readableDatabase
        val tables = sql.query("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' " +
            "AND name NOT IN ('android_metadata','room_master_table')").use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0)) }
        }
        val nonEmpty = tables.filter { t -> sql.query("SELECT COUNT(*) FROM `$t`").use { c -> c.moveToFirst() && c.getLong(0) > 0 } }
        check(nonEmpty.isEmpty()) { "rows left in ${nonEmpty.joinToString()}" }
        val left = java.io.File(app.applicationInfo.dataDir, "shared_prefs").listFiles().orEmpty()
            .map { it.name.removeSuffix(".xml") }.filterNot(::isLibraryInternal)
        check(left.isEmpty()) { "preference files left: ${left.joinToString()}" }
    }

    /**
     * After [Scope.ALL]: reopen MinuteMine from its first screen in a fresh process, so caches in
     * memory (rules, engine, Sleep, focus) cannot write deleted values back. Android re-binds the
     * Accessibility service if the user left it on; with no rules it blocks nothing.
     */
    fun restartClean(activity: android.app.Activity) {
        val launch = activity.packageManager.getLaunchIntentForPackage(activity.packageName)
            ?.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)
        launch?.let(activity::startActivity)
        activity.finishAffinity()
        android.os.Process.killProcess(android.os.Process.myPid())
    }
}
