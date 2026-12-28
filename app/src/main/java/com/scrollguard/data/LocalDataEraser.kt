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
        Scope.ALL -> listOf("task_alarms", "bedtime_alarm", "focus_session", "background_work", "notifications",
            "usage_history", "sleep_history", "reopen_episodes", "commitment", "all_tables",
            "engine_prefs", "all_preferences", "caches")
    }

    /** Engine bookkeeping preference files cleared by [Scope.ALL]. */
    val ENGINE_PREFS = listOf("mm_notif_policy", "mm_omm_core", "mm_question_deadline", "mm_task_vibrated")

    suspend fun erase(context: Context, scope: Scope): Result = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val failed = ArrayList<String>()
        fun part(name: String, block: () -> Unit) {
            if (name !in partsFor(scope)) return
            try { block() } catch (e: Exception) { failed += name; Log.w(TAG, "Could not delete $name", e) }
        }
        val db = ScrollGuardDatabase.getDatabase(app)
        // Scheduled work first, while the task rows still say what to cancel.
        part("task_alarms") {
            val scheduler = com.scrollguard.tasks.TaskAlarmScheduler(app)
            kotlinx.coroutines.runBlocking { com.scrollguard.tasks.TaskRepository(app).all() }.forEach {
                scheduler.cancel(it.id); scheduler.cancelOverdue(it.id); com.scrollguard.tasks.TaskNotifier.cancel(app, it.id)
            }
        }
        part("bedtime_alarm") { com.scrollguard.notify.BedtimeReminder.cancel(app) }
        part("background_work") { androidx.work.WorkManager.getInstance(app).cancelAllWork() }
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
            if (scope == Scope.ALL) runCatching {
                app.startService(android.content.Intent(app, com.scrollguard.TimerService::class.java).apply { action = "RESET" })
            }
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
        Result(failed)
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
