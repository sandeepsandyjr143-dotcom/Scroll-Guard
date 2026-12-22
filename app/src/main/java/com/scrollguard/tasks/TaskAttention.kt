package com.scrollguard.tasks

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * How a due ATTENTION task can interrupt (owner P0, DEC22). Only supported Android mechanisms:
 *  - FULL_SCREEN: a full-screen intent. Android shows the reminder screen over the lock screen /
 *    screen-off; while the phone is in use it shows a heads-up, and the user taps it.
 *  - HEADS_UP: full-screen access not granted (Android 14+ special access): high-importance
 *    heads-up notification only — the reliable fallback.
 *  - NOTIFICATIONS_OFF: nothing can be shown; the Tasks screen says so.
 * MinuteMine never starts the reminder from the background itself (no AccessibilityService or
 * overlay workaround around background-activity-launch or full-screen-intent restrictions).
 */
enum class AttentionCapability { FULL_SCREEN, HEADS_UP, NOTIFICATIONS_OFF }

/** Distinct user operations on a reminder; none implies another. */
enum class ReminderAction { START_NOW, SNOOZE, COMPLETE }

/** Authoritative reminder state for the UI (Antigravity contract, DEC22 §tasks). */
data class TaskReminderState(
    val taskId: Long,
    val title: String,
    val notes: String?,
    val scheduledAt: Long,
    val status: TaskStatus,
    val mode: ReminderMode,
    /** Actions valid right now. COMPLETE is also offered while IN_PROGRESS. */
    val actions: Set<ReminderAction>,
    val capability: AttentionCapability
) {
    /** The reminder still wants attention (shown on unlock, kept across process death/reboot). */
    val pending: Boolean get() = status == TaskStatus.DUE || status == TaskStatus.OVERDUE
}

object TaskAttention {
    private const val TAG = "TaskAttention"

    fun capability(context: Context): AttentionCapability {
        if (TaskAlarmScheduler(context).capability(ReminderMode.ATTENTION) == SchedulingCapability.NOTIFICATIONS_DISABLED)
            return AttentionCapability.NOTIFICATIONS_OFF
        return if (canUseFullScreenIntent(context)) AttentionCapability.FULL_SCREEN else AttentionCapability.HEADS_UP
    }

    fun canUseFullScreenIntent(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 34) context.getSystemService(NotificationManager::class.java)?.canUseFullScreenIntent() == true
        else true // declared install-time permission below Android 14

    /** Settings page where the user can grant full-screen reminders (Android 14+), else null. */
    fun fullScreenSettings(context: Context): Intent? =
        if (Build.VERSION.SDK_INT >= 34 && !canUseFullScreenIntent(context))
            Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${context.packageName}"))
        else null

    /** Pure: which actions a task in [status] accepts. */
    fun actionsFor(status: TaskStatus): Set<ReminderAction> = when (status) {
        TaskStatus.DUE, TaskStatus.OVERDUE, TaskStatus.DELIVERY_FAILED ->
            setOf(ReminderAction.START_NOW, ReminderAction.SNOOZE, ReminderAction.COMPLETE)
        TaskStatus.IN_PROGRESS -> setOf(ReminderAction.SNOOZE, ReminderAction.COMPLETE)
        TaskStatus.SCHEDULED, TaskStatus.SNOOZED -> setOf(ReminderAction.COMPLETE)
        TaskStatus.COMPLETED, TaskStatus.CANCELLED -> emptySet()
    }

    fun state(context: Context, task: TaskEntity): TaskReminderState = TaskReminderState(
        task.id, task.title, task.notes, task.scheduledAt, task.statusValue(), task.modeValue(),
        actionsFor(task.statusValue()), capability(context)
    )

    /** Pure: tasks to surface again after an unlock (attention, delivered, not yet handled). */
    fun toSurfaceOnUnlock(tasks: List<TaskEntity>): List<TaskEntity> = tasks.filter {
        it.modeValue() == ReminderMode.ATTENTION && it.lastDeliveredAt != null &&
            (it.statusValue() == TaskStatus.DUE || it.statusValue() == TaskStatus.OVERDUE)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lastSurfaced = HashMap<Long, Long>()
    private const val RESURFACE_MIN_GAP_MS = 60_000L

    /**
     * Phone unlocked (ACTION_USER_PRESENT, delivered to the accessibility service's existing
     * screen receiver; no polling): re-post each pending attention reminder so Android alerts again —
     * heads-up, or the full-screen screen where the user granted it. Rate-limited per task.
     */
    fun onUserPresent(context: Context) {
        val app = context.applicationContext
        scope.launch {
            try {
                val now = System.currentTimeMillis()
                val repo = TaskRepository(app)
                repo.refreshOverdue(now)
                for (t in toSurfaceOnUnlock(repo.all())) {
                    val last = synchronized(lastSurfaced) { lastSurfaced[t.id] }
                    if (last != null && now - last < RESURFACE_MIN_GAP_MS) continue
                    if (TaskNotifier(app).post(t)) synchronized(lastSurfaced) { lastSurfaced[t.id] = now }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Unlock resurfacing failed", e)
            }
        }
    }
}
