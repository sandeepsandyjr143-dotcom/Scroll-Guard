package com.scrollguard.tasks

import android.content.Context
import androidx.core.app.NotificationManagerCompat
import androidx.room.withTransaction
import com.scrollguard.data.ScrollGuardDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class TaskInput(val title: String, val notes: String?, val scheduledAt: Long, val mode: ReminderMode)

sealed class TaskSaveResult {
    data class Saved(val task: TaskEntity, val scheduling: SchedulingResult) : TaskSaveResult()
    data class Rejected(val reason: String, val capability: SchedulingCapability? = null) : TaskSaveResult()
}

/** UI and notification actions use this same local operation boundary. */
class TaskRepository(context: Context) {
    private val appContext = context.applicationContext
    private val database = ScrollGuardDatabase.getDatabase(appContext)
    private val dao = database.taskDao()
    private val scheduler = TaskAlarmScheduler(appContext)

    companion object {
        private val operationMutex = Mutex()
        val presetSnoozeMinutes = listOf(5, 10, 15, 30, 60)
    }

    fun observeAll(): Flow<List<TaskEntity>> = dao.observeAll()
    suspend fun get(id: Long): TaskEntity? = dao.get(id)
    suspend fun all(): List<TaskEntity> = dao.all()

    suspend fun create(input: TaskInput, now: Long = System.currentTimeMillis()): TaskSaveResult = operationMutex.withLock {
        validate(input, now)?.let { return@withLock TaskSaveResult.Rejected(it) }
        val capability = scheduler.capability(input.mode)
        if (capability == SchedulingCapability.NOTIFICATIONS_DISABLED || capability == SchedulingCapability.ALARMS_UNAVAILABLE)
            return@withLock TaskSaveResult.Rejected("Task notifications are unavailable", capability)
        val task = TaskEntity(title = input.title.trim(), notes = input.notes?.trim()?.ifEmpty { null },
            createdAt = now, scheduledAt = input.scheduledAt, originalScheduledAt = input.scheduledAt,
            nextReminderAt = input.scheduledAt, status = TaskStatus.SCHEDULED.name, reminderMode = input.mode.name)
        val id = dao.insert(task)
        val stored = task.copy(id = id)
        val result = scheduler.schedule(stored)
        if (!result.isScheduled) {
            dao.delete(id)
            return@withLock TaskSaveResult.Rejected(result.reason ?: "Could not schedule reminder", result.capability)
        }
        TaskSaveResult.Saved(stored, result)
    }

    suspend fun edit(id: Long, input: TaskInput, now: Long = System.currentTimeMillis()): TaskSaveResult = operationMutex.withLock {
        validate(input, now)?.let { return@withLock TaskSaveResult.Rejected(it) }
        val old = dao.get(id) ?: return@withLock TaskSaveResult.Rejected("Task not found")
        if (old.statusValue() in setOf(TaskStatus.COMPLETED, TaskStatus.CANCELLED))
            return@withLock TaskSaveResult.Rejected("Task is already closed")
        val capability = scheduler.capability(input.mode)
        if (capability == SchedulingCapability.NOTIFICATIONS_DISABLED || capability == SchedulingCapability.ALARMS_UNAVAILABLE)
            return@withLock TaskSaveResult.Rejected("Task notifications are unavailable", capability)
        val updated = old.copy(title = input.title.trim(), notes = input.notes?.trim()?.ifEmpty { null },
            scheduledAt = input.scheduledAt, nextReminderAt = input.scheduledAt,
            reminderMode = input.mode.name, status = TaskStatus.SCHEDULED.name,
            scheduleRevision = old.scheduleRevision + 1)
        dao.update(updated)
        scheduler.cancelOverdue(id)
        val result = scheduler.schedule(updated) // same PendingIntent identity replaces the old alarm
        if (!result.isScheduled) {
            dao.update(old)
            return@withLock TaskSaveResult.Rejected(result.reason ?: "Could not reschedule reminder", result.capability)
        }
        NotificationManagerCompat.from(appContext).cancel(id.toInt())
        TaskSaveResult.Saved(updated, result)
    }

    suspend fun snooze(id: Long, minutes: Int, now: Long = System.currentTimeMillis()): TaskSaveResult = operationMutex.withLock {
        val old = dao.get(id) ?: return@withLock TaskSaveResult.Rejected("Task not found")
        val updated = try { TaskLifecycle.snooze(old, now, minutes) }
        catch (error: IllegalArgumentException) { return@withLock TaskSaveResult.Rejected(error.message ?: "Invalid snooze") }
        val capability = scheduler.capability(updated.modeValue())
        if (capability == SchedulingCapability.NOTIFICATIONS_DISABLED || capability == SchedulingCapability.ALARMS_UNAVAILABLE)
            return@withLock TaskSaveResult.Rejected("Task notifications are unavailable", capability)
        dao.update(updated)
        scheduler.cancelOverdue(id)
        val result = scheduler.schedule(updated)
        if (!result.isScheduled) {
            dao.update(old)
            return@withLock TaskSaveResult.Rejected(result.reason ?: "Could not schedule snooze", result.capability)
        }
        NotificationManagerCompat.from(appContext).cancel(id.toInt())
        TaskSaveResult.Saved(updated, result)
    }

    suspend fun acknowledge(id: Long, now: Long = System.currentTimeMillis()): TaskEntity? = operationMutex.withLock {
        val old = dao.get(id) ?: return@withLock null
        val updated = runCatching { TaskLifecycle.acknowledge(old, now) }.getOrNull() ?: return@withLock null
        dao.update(updated)
        scheduler.cancel(id)
        NotificationManagerCompat.from(appContext).cancel(id.toInt())
        updated
    }

    suspend fun complete(id: Long, now: Long = System.currentTimeMillis()): TaskEntity? = operationMutex.withLock {
        val old = dao.get(id) ?: return@withLock null
        val updated = runCatching { TaskLifecycle.complete(old, now) }.getOrNull() ?: return@withLock null
        dao.update(updated)
        scheduler.cancel(id)
        NotificationManagerCompat.from(appContext).cancel(id.toInt())
        updated
    }

    suspend fun cancel(id: Long): TaskEntity? = operationMutex.withLock {
        val old = dao.get(id) ?: return@withLock null
        val updated = runCatching { TaskLifecycle.cancel(old) }.getOrNull() ?: return@withLock null
        dao.update(updated)
        scheduler.cancel(id)
        NotificationManagerCompat.from(appContext).cancel(id.toInt())
        updated
    }

    suspend fun delete(id: Long): Boolean = operationMutex.withLock {
        val deleted = dao.delete(id) > 0
        if (deleted) {
            scheduler.cancel(id)
            NotificationManagerCompat.from(appContext).cancel(id.toInt())
        }
        deleted
    }

    suspend fun clearHistory(): Int = operationMutex.withLock { dao.clearHistory() }

    /** A due task becomes overdue after 15 minutes if still unacknowledged. */
    suspend fun refreshOverdue(now: Long = System.currentTimeMillis()): Int = operationMutex.withLock {
        val due = dao.dueBefore(now - 15 * 60_000L)
        due.forEach { dao.update(TaskLifecycle.overdue(it)) }
        due.size
    }

    suspend fun markOverdue(id: Long, revision: Long, now: Long = System.currentTimeMillis()): TaskEntity? = operationMutex.withLock {
        database.withTransaction {
            val task = dao.get(id) ?: return@withTransaction null
            if (task.scheduleRevision != revision || task.statusValue() != TaskStatus.DUE ||
                task.lastDeliveredAt == null || task.lastDeliveredAt > now - 15 * 60_000L) return@withTransaction null
            TaskLifecycle.overdue(task).also { dao.update(it) }
        }
    }

    /**
     * Alarm fired: record DUE, post, and if Android refused the notification record
     * DELIVERY_FAILED (never a silent "due"). Returns the persisted final state, or null for a
     * stale callback.
     */
    suspend fun deliver(id: Long, revision: Long, now: Long = System.currentTimeMillis()): TaskEntity? {
        val due = recordDelivery(id, revision, now) ?: return null
        if (TaskNotifier(appContext).post(due)) return due
        return recordDeliveryFailure(id, revision) ?: due
    }

    suspend fun recordDeliveryFailure(id: Long, revision: Long): TaskEntity? = operationMutex.withLock {
        database.withTransaction {
            val task = dao.get(id) ?: return@withTransaction null
            if (task.scheduleRevision != revision || task.statusValue() != TaskStatus.DUE) return@withTransaction null
            TaskLifecycle.deliveryFailed(task).also { dao.update(it) }
        }
    }

    /** Rejects stale alarm callbacks after edits, snoozes, cancellation, and deletion. */
    suspend fun recordDelivery(id: Long, revision: Long, now: Long = System.currentTimeMillis()): TaskEntity? = operationMutex.withLock {
        val due = database.withTransaction {
            val old = dao.get(id) ?: return@withTransaction null
            if (old.scheduleRevision != revision || old.nextReminderAt == null || old.nextReminderAt > now ||
                old.statusValue() !in setOf(TaskStatus.SCHEDULED, TaskStatus.SNOOZED)) return@withTransaction null
            val due = TaskLifecycle.due(old, now)
            dao.update(due)
            due
        }
        due
    }

    /** Recreates alarms lost on reboot, app update, clock changes, or exact-alarm access changes. */
    suspend fun recover(now: Long = System.currentTimeMillis()): List<SchedulingResult> = operationMutex.withLock {
        dao.dueBefore(Long.MAX_VALUE).forEach { task ->
            scheduler.cancelOverdue(task.id)
            if (task.lastDeliveredAt != null && task.lastDeliveredAt <= now - 15 * 60_000L)
                dao.update(TaskLifecycle.overdue(task))
        }
        dao.awaitingReminder().map { task ->
            if ((task.nextReminderAt ?: Long.MAX_VALUE) <= now) {
                val due = recordDueDuringRecovery(task, now)
                val posted = if (due != null) {
                    TaskNotifier(appContext).post(due).also { ok ->
                        if (!ok) database.withTransaction {
                            dao.get(due.id)?.takeIf { it.scheduleRevision == due.scheduleRevision && it.statusValue() == TaskStatus.DUE }
                                ?.let { dao.update(TaskLifecycle.deliveryFailed(it)) }
                        }
                    }
                } else false
                SchedulingResult(if (posted) SchedulingCapability.APPROXIMATE else SchedulingCapability.NOTIFICATIONS_DISABLED,
                    task.nextReminderAt ?: now, if (posted) "Delivered after recovery" else "Notification unavailable after recovery")
            } else scheduler.schedule(task)
        }
    }

    private suspend fun recordDueDuringRecovery(task: TaskEntity, now: Long): TaskEntity? = database.withTransaction {
        val current = dao.get(task.id) ?: return@withTransaction null
        if (current.scheduleRevision != task.scheduleRevision || current.nextReminderAt == null || current.nextReminderAt > now)
            return@withTransaction null
        TaskLifecycle.due(current, now).also { dao.update(it) }
    }

    private fun validate(input: TaskInput, now: Long): String? = when {
        input.title.isBlank() -> "Enter a task title"
        input.title.trim().length > 200 -> "Task title is too long"
        (input.notes?.length ?: 0) > 4000 -> "Task notes are too long"
        input.scheduledAt <= now + 5_000 -> "Choose a future reminder time"
        else -> null
    }
}
