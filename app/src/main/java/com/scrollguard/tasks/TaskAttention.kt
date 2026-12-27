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
enum class AttentionCapability { BLOCKING_SCREEN, FULL_SCREEN, HEADS_UP, NOTIFICATIONS_OFF }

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
        return when {
            canBlockScreen(context) -> AttentionCapability.BLOCKING_SCREEN
            canUseFullScreenIntent(context) -> AttentionCapability.FULL_SCREEN
            else -> AttentionCapability.HEADS_UP
        }
    }

    // ── Blocking reminder (owner decision 2026-12-27) ─────────────────────────────────────
    //
    // With "Display over other apps" granted by the user, Android exempts the app from its
    // background-activity-launch limits, so a due ATTENTION reminder opens TaskReminderActivity
    // directly — over whatever app is in use, and over (never instead of) the lock screen. The
    // screen stays until the user swipes it complete, snoozes it or starts the task: Back is
    // ignored, and leaving via Home/Recents brings it back after RESURFACE_DELAY_MS, at most
    // MAX_RESURFACE times per reminder, and never during a phone call.

    fun canBlockScreen(context: Context): Boolean = Settings.canDrawOverlays(context)

    /** "Display over other apps" settings for this app when not yet granted, else null. */
    fun blockScreenSettings(context: Context): Intent? =
        if (canBlockScreen(context)) null
        else Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))

    /**
     * Xiaomi / Redmi / POCO additionally gate background screens behind "Display pop-up windows
     * while running in the background" (MIUI/HyperOS permission editor). Null on other phones or
     * when the editor cannot be resolved.
     */
    fun xiaomiPopupSettings(context: Context): Intent? {
        if (!Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)) return null
        val editor = Intent("miui.intent.action.APP_PERM_EDITOR").putExtra("extra_pkgname", context.packageName)
        return editor.takeIf { it.resolveActivity(context.packageManager) != null }
            ?: Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
    }

    /** A call is ringing or in progress: the reminder never covers the call screen. */
    fun inCall(context: Context): Boolean {
        val mode = (context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager)?.mode
        return mode == android.media.AudioManager.MODE_IN_CALL || mode == android.media.AudioManager.MODE_RINGTONE ||
            mode == android.media.AudioManager.MODE_IN_COMMUNICATION
    }

    const val RESURFACE_DELAY_MS = 1_500L
    const val MAX_RESURFACE = 30
    private val resurfaced = HashMap<Long, Int>()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    /** Pure: whether a reminder in [status]/[mode] still holds the screen. */
    fun holdsScreen(status: TaskStatus, mode: ReminderMode): Boolean =
        mode == ReminderMode.ATTENTION && (status == TaskStatus.DUE || status == TaskStatus.OVERDUE)

    /** Opens the blocking reminder screen now. False when not permitted or a call is active. */
    fun showBlockingReminder(context: Context, taskId: Long): Boolean {
        val app = context.applicationContext
        if (!canBlockScreen(app) || inCall(app)) return false
        return runCatching { app.startActivity(TaskNotifier.reminderIntent(app, taskId)); true }
            .onFailure { Log.w(TAG, "Blocking reminder could not open", it) }
            .getOrDefault(false)
    }

    /** A new delivery: the re-show budget starts again. */
    fun onDelivered(taskId: Long) = synchronized(resurfaced) { resurfaced.remove(taskId) }

    /** The user left the reminder without handling it: bring it back shortly (bounded). */
    fun scheduleResurface(context: Context, taskId: Long) {
        val app = context.applicationContext
        val count = synchronized(resurfaced) { (resurfaced[taskId] ?: 0).also { resurfaced[taskId] = it + 1 } }
        if (count >= MAX_RESURFACE || !canBlockScreen(app)) return
        main.postDelayed({
            scope.launch {
                val t = runCatching { TaskRepository(app).get(taskId) }.getOrNull() ?: return@launch
                if (holdsScreen(t.statusValue(), t.modeValue())) showBlockingReminder(app, taskId)
            }
        }, RESURFACE_DELAY_MS)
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
