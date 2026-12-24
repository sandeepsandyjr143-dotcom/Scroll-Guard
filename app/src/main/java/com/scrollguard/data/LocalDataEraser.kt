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
        /** HISTORY plus rules, focus session, tasks, commitment state and engine bookkeeping. */
        ALL
    }

    data class Result(val failedParts: List<String>) {
        val ok: Boolean get() = failedParts.isEmpty()
    }

    /** Pure: which named parts a scope deletes (documentation + tests). */
    fun partsFor(scope: Scope): List<String> = when (scope) {
        Scope.HISTORY -> listOf("history_tables", "usage_history", "sleep_history", "reopen_episodes")
        Scope.ALL -> listOf("all_tables", "usage_history", "sleep_history", "reopen_episodes",
            "focus_session", "commitment", "engine_prefs")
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
        part("focus_session") { com.scrollguard.TimerState.reset(app) }
        part("commitment") { com.scrollguard.commitment.CommitmentRepository.clearPersisted(app) }
        part("engine_prefs") {
            ENGINE_PREFS.forEach { check(app.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit()) { it } }
        }
        Result(failed)
    }
}
