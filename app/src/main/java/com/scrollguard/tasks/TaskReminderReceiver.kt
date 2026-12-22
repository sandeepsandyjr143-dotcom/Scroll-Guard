package com.scrollguard.tasks

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class TaskReminderReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_DELIVER = "com.scrollguard.tasks.DELIVER"
        const val ACTION_ACK = "com.scrollguard.tasks.ACK"
        const val ACTION_SNOOZE_5 = "com.scrollguard.tasks.SNOOZE_5"
        const val ACTION_OVERDUE = "com.scrollguard.tasks.OVERDUE"
        /** "Completed" on the notification: completes (never snoozes); stale revisions ignored. */
        const val ACTION_COMPLETE = "com.scrollguard.tasks.COMPLETE"
        const val EXTRA_TASK_ID = "task_id"
        const val EXTRA_REVISION = "revision"
    }

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(EXTRA_TASK_ID, -1)
        val revision = intent.getLongExtra(EXTRA_REVISION, -1)
        if (id <= 0 || revision < 0) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val repository = TaskRepository(context)
                when (intent.action) {
                    ACTION_DELIVER -> repository.deliver(id, revision)
                    ACTION_OVERDUE -> repository.markOverdue(id, revision)?.let { TaskNotifier(context).post(it) }
                    ACTION_ACK -> {
                        val task = repository.get(id)
                        if (task?.scheduleRevision == revision) {
                            repository.acknowledge(id)
                            androidx.core.app.NotificationManagerCompat.from(context).cancel(id.toInt())
                        }
                    }
                    ACTION_COMPLETE -> {
                        val task = repository.get(id)
                        if (task?.scheduleRevision == revision) repository.complete(id)
                    }
                    ACTION_SNOOZE_5 -> {
                        val task = repository.get(id)
                        if (task?.scheduleRevision == revision) {
                            repository.snooze(id, 5)
                            androidx.core.app.NotificationManagerCompat.from(context).cancel(id.toInt())
                        }
                    }
                }
            } catch (error: Exception) {
                Log.e("TaskReminderReceiver", "Reminder action failed", error)
            } finally { pending.finish() }
        }
    }
}
