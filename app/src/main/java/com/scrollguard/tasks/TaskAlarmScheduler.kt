package com.scrollguard.tasks

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

enum class SchedulingCapability { PRECISE, APPROXIMATE, NOTIFICATIONS_DISABLED, ALARMS_UNAVAILABLE }

data class SchedulingResult(val capability: SchedulingCapability, val scheduledAt: Long, val reason: String? = null) {
    val isScheduled: Boolean get() = capability == SchedulingCapability.PRECISE || capability == SchedulingCapability.APPROXIMATE
}

/** Event-driven one-shot alarms. The PendingIntent identity is stable per task. */
class TaskAlarmScheduler(private val context: Context) {
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)

    fun capability(mode: ReminderMode? = null): SchedulingCapability {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled() ||
            (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED))
            return SchedulingCapability.NOTIFICATIONS_DISABLED
        ensureChannels()
        val channelId = if (mode == ReminderMode.ATTENTION) "personal_tasks_attention" else "personal_tasks_gentle"
        if (mode != null && notifications.getNotificationChannel(channelId)?.importance == NotificationManager.IMPORTANCE_NONE)
            return SchedulingCapability.NOTIFICATIONS_DISABLED
        if (alarms == null) return SchedulingCapability.ALARMS_UNAVAILABLE
        return if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms())
            SchedulingCapability.PRECISE else SchedulingCapability.APPROXIMATE
    }

    fun schedule(task: TaskEntity): SchedulingResult {
        val at = task.nextReminderAt ?: return SchedulingResult(SchedulingCapability.ALARMS_UNAVAILABLE, 0, "No next reminder")
        val capability = capability(task.modeValue())
        if (capability == SchedulingCapability.NOTIFICATIONS_DISABLED || capability == SchedulingCapability.ALARMS_UNAVAILABLE)
            return SchedulingResult(capability, at, "Notifications or alarms unavailable")
        if (at <= System.currentTimeMillis()) return SchedulingResult(SchedulingCapability.ALARMS_UNAVAILABLE, at, "Reminder time has passed")
        val pending = alarmIntent(task.id, task.scheduleRevision, PendingIntent.FLAG_UPDATE_CURRENT)
            ?: return SchedulingResult(SchedulingCapability.ALARMS_UNAVAILABLE, at, "Could not create alarm intent")
        return try {
            if (capability == SchedulingCapability.PRECISE) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
            } else {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
            }
            SchedulingResult(capability, at)
        } catch (error: SecurityException) {
            // Access may be revoked between the capability check and scheduling.
            try {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
                SchedulingResult(SchedulingCapability.APPROXIMATE, at, "Precise access was revoked")
            } catch (fallback: Exception) {
                SchedulingResult(SchedulingCapability.ALARMS_UNAVAILABLE, at, fallback.message)
            }
        } catch (error: Exception) {
            SchedulingResult(SchedulingCapability.ALARMS_UNAVAILABLE, at, error.message)
        }
    }

    fun cancel(taskId: Long) {
        alarmIntent(taskId, 0, PendingIntent.FLAG_NO_CREATE)?.let { pending ->
            alarms?.cancel(pending)
            pending.cancel()
        }
        cancelOverdue(taskId)
    }

    fun scheduleOverdue(task: TaskEntity) {
        val delivered = task.lastDeliveredAt ?: return
        val at = delivered + 15 * 60_000L
        if (at <= System.currentTimeMillis()) return
        overdueIntent(task.id, task.scheduleRevision, PendingIntent.FLAG_UPDATE_CURRENT)?.let {
            runCatching { alarms?.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, it) }
        }
    }

    fun cancelOverdue(taskId: Long) {
        overdueIntent(taskId, 0, PendingIntent.FLAG_NO_CREATE)?.let { pending ->
            alarms?.cancel(pending)
            pending.cancel()
        }
    }

    private fun overdueIntent(id: Long, revision: Long, flag: Int): PendingIntent? = PendingIntent.getBroadcast(context, 0,
        Intent(context, TaskReminderReceiver::class.java).apply {
            action = TaskReminderReceiver.ACTION_OVERDUE
            data = Uri.parse("minutemine://task/$id/overdue")
            putExtra(TaskReminderReceiver.EXTRA_TASK_ID, id)
            putExtra(TaskReminderReceiver.EXTRA_REVISION, revision)
        }, flag or PendingIntent.FLAG_IMMUTABLE)

    private fun alarmIntent(id: Long, revision: Long, flag: Int): PendingIntent? {
        val intent = Intent(context, TaskReminderReceiver::class.java).apply {
            action = TaskReminderReceiver.ACTION_DELIVER
            data = Uri.parse("minutemine://task/$id/deliver")
            putExtra(TaskReminderReceiver.EXTRA_TASK_ID, id)
            putExtra(TaskReminderReceiver.EXTRA_REVISION, revision)
        }
        return PendingIntent.getBroadcast(context, 0, intent, flag or PendingIntent.FLAG_IMMUTABLE)
    }

    fun ensureChannels() {
        notifications.createNotificationChannel(NotificationChannel("personal_tasks_gentle", "Task reminders", NotificationManager.IMPORTANCE_DEFAULT))
        notifications.createNotificationChannel(NotificationChannel("personal_tasks_attention", "Attention reminders", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Stronger heads-up alerts for tasks you marked as attention reminders"
        })
    }
}
