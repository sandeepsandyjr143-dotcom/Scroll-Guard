package com.scrollguard.tasks

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.scrollguard.R

/** Attention mode uses a high-importance heads-up channel when Android permits it. */
class TaskNotifier(private val context: Context) {
    /**
     * [newDelivery] false = a re-post of a reminder already delivered (unlock, legacy overdue):
     * it may only take the screen by spending its delivery's bounded re-show budget.
     */
    fun post(task: TaskEntity, newDelivery: Boolean = true): Boolean {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            return false
        val scheduler = TaskAlarmScheduler(context)
        // Same checks as scheduling (app notifications and this mode's channel): notify() on a
        // blocked channel is a silent no-op, which must count as a failed delivery.
        if (scheduler.capability(task.modeValue()) == SchedulingCapability.NOTIFICATIONS_DISABLED) return false
        val attention = task.modeValue() == ReminderMode.ATTENTION
        // User choices from Settings › Notifications (task reminders are never budget-limited).
        val quiet = context.getSharedPreferences(com.scrollguard.notify.InformationalNotifier.QUIET_PREFS, Context.MODE_PRIVATE)
        val soundOn = quiet.getBoolean("reminder_sound", true)
        val vibrationOn = quiet.getBoolean("reminder_vibration", true)
        val channel = if (attention) "personal_tasks_attention" else "personal_tasks_gentle"
        // Owner DEC22 Fix 1: a tap always opens the dedicated reminder screen, never the Tasks
        // dashboard (gentle reminders too; only attention ones interrupt automatically).
        val targetIntent = reminderIntent(context, task.id)
        // Two reminders due together: only the first sounds/vibrates (no overlapping alerts).
        val alertNow = TaskAttention.claimAlert(System.currentTimeMillis())
        val open = PendingIntent.getActivity(
            context, 0, targetIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_minutemine_notif)
            .setContentTitle(if (attention) "It's time for your task" else "Task reminder")
            .setContentText(task.title)
            .setStyle(NotificationCompat.BigTextStyle().bigText("${task.title}\nYou planned this earlier. Give it your attention now."))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(if (attention) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setSilent(!soundOn || !alertNow)
            .setOnlyAlertOnce(true)
            .addAction(0, "Start now", action(task, TaskReminderReceiver.ACTION_ACK))
            .addAction(0, "Snooze 5 min", action(task, TaskReminderReceiver.ACTION_SNOOZE_5))
            .addAction(0, "Completed", action(task, TaskReminderReceiver.ACTION_COMPLETE))
        // 1.0: no full-screen intent (Play limits USE_FULL_SCREEN_INTENT to calling and alarm
        // apps). The heads-up above is the record and fallback; with "Display over other apps"
        // the reminder screen opens itself (TaskAttention.showBlockingReminder).
        val notification = builder.build()
        return try {
            NotificationManagerCompat.from(context).notify(notificationId(task.id), notification)
            vibrateOnce(task, vibrationOn && alertNow)
            // Attention + "Display over other apps": the reminder takes the screen (the
            // notification stays as the record and as the fallback).
            if (attention) {
                val takeScreen = if (newDelivery) { TaskAttention.onDelivered(context, task); true }
                    else TaskAttention.claimResurface(context, task) != null
                if (takeScreen) TaskAttention.showBlockingReminder(context, task.id)
            }
            true
        } catch (_: SecurityException) { false }
    }

    private fun action(task: TaskEntity, action: String): PendingIntent = PendingIntent.getBroadcast(context, 0,
        Intent(context, TaskReminderReceiver::class.java).apply {
            this.action = action
            data = Uri.parse("minutemine://task/${task.id}/$action/${task.scheduleRevision}")
            putExtra(TaskReminderReceiver.EXTRA_TASK_ID, task.id)
            putExtra(TaskReminderReceiver.EXTRA_REVISION, task.scheduleRevision)
        }, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /** §25: one noticeable double vibration per delivery (task + revision), bounded (< 1 s); a
     *  re-surfaced reminder never vibrates again, so nothing overlaps or repeats. */
    private fun vibrateOnce(task: TaskEntity, enabled: Boolean) {
        val p = context.getSharedPreferences("mm_task_vibrated", Context.MODE_PRIVATE)
        val key = "${task.id}:${task.scheduleRevision}:${task.nextReminderAt}"
        if (p.getString("t${task.id}", null) == key) return
        p.edit().putString("t${task.id}", key).apply()
        com.scrollguard.feedback.Haptics.play(context, com.scrollguard.feedback.Haptics.Pattern.REMINDER, enabled)
    }

    companion object {
        const val EXTRA_OPEN_TASK_ID = "com.scrollguard.tasks.OPEN_TASK_ID"
        const val ACTION_ATTENTION = "com.scrollguard.tasks.ATTENTION"

        /**
         * Task reminders live in their own notification-id range. They used `task.id.toInt()`,
         * so task #1 replaced — and on completion cancelled — the foreground-service notification
         * (id 1), and task #2 the accessibility health alert (id 2).
         */
        private const val ID_BASE = 1_000_000
        /** Ids owned by other notifications; a legacy task id equal to one is never cancelled. */
        val RESERVED_IDS = setOf(1, 2, 7_401, 7_601, 7_602)

        fun notificationId(taskId: Long): Int = ID_BASE + (taskId % 1_000_000_000L).toInt()

        /** Removes a task's reminder (and one posted under the pre-1.0 id by an older build). */
        fun cancel(context: Context, taskId: Long) {
            val nm = NotificationManagerCompat.from(context)
            nm.cancel(notificationId(taskId))
            taskId.toInt().takeIf { taskId in 1..Int.MAX_VALUE && it !in RESERVED_IDS && it < ID_BASE }?.let(nm::cancel)
        }

        /** Tap target for every reminder: the dedicated reminder screen, never the Tasks dashboard. */
        fun reminderIntent(context: Context, taskId: Long): Intent =
            TaskReminderActivity.createIntent(context, taskId).apply {
                action = ACTION_ATTENTION
                data = Uri.parse("minutemine://task/$taskId/attention")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
    }
}
