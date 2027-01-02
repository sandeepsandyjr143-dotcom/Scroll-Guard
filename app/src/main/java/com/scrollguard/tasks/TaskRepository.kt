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

/**
 * UI and notification actions use this same local operation boundary: every revision check,
 * state change, alarm change and notification post for a task happens inside [operationMutex],
 * so an old notification action or alarm can never act on a newer revision, and nothing is
 * posted for a task that was deleted, completed or superseded in the meantime.
 */
class TaskRepository(context: Context, scheduler: TaskAlarmScheduler? = null) {
    private val appContext = context.applicationContext
    private val database = ScrollGuardDatabase.getDatabase(appContext)
    private val dao = database.taskDao()
    private val scheduler = scheduler ?: TaskAlarmScheduler(appContext)

    companion object {
        private val operationMutex = Mutex()
        val presetSnoozeMinutes = listOf(5, 10, 15, 30, 60)
    }

    fun observeAll(): Flow<List<TaskEntity>> = dao.observeAll()
    suspend fun get(id: Long): TaskEntity? = dao.get(id)
    fun observe(id: Long): Flow<TaskEntity?> = dao.observe(id)
    suspend fun all(): List<TaskEntity> = dao.all()

    suspend fun create(input: TaskInput, now: Long = System.currentTimeMillis()): TaskSaveResult = operationMutex.withLock {
        if (!com.scrollguard.data.DataDeletionGate.writesAllowed) return@withLock TaskSaveResult.Rejected("Deleting app data")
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
        if (!com.scrollguard.data.DataDeletionGate.writesAllowed) return@withLock TaskSaveResult.Rejected("Deleting app data")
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
            val restored = rollback(old, now)
            return@withLock TaskSaveResult.Rejected(failureReason(result.reason ?: "Could not reschedule reminder", restored), result.capability)
        }
        TaskNotifier.cancel(appContext, id)
        TaskSaveResult.Saved(updated, result)
    }

    /** [expectedRevision]: set by notification actions; a newer revision rejects the action. */
    suspend fun snooze(id: Long, minutes: Int, now: Long = System.currentTimeMillis(), expectedRevision: Long? = null): TaskSaveResult = operationMutex.withLock {
        if (!com.scrollguard.data.DataDeletionGate.writesAllowed) return@withLock TaskSaveResult.Rejected("Deleting app data")
        val old = dao.get(id) ?: return@withLock TaskSaveResult.Rejected("Task not found")
        if (expectedRevision != null && old.scheduleRevision != expectedRevision)
            return@withLock TaskSaveResult.Rejected("This reminder was changed")
        val updated = try { TaskLifecycle.snooze(old, now, minutes) }
        catch (error: IllegalArgumentException) { return@withLock TaskSaveResult.Rejected(error.message ?: "Invalid snooze") }
        val capability = scheduler.capability(updated.modeValue())
        if (capability == SchedulingCapability.NOTIFICATIONS_DISABLED || capability == SchedulingCapability.ALARMS_UNAVAILABLE)
            return@withLock TaskSaveResult.Rejected("Task notifications are unavailable", capability)
        dao.update(updated)
        scheduler.cancelOverdue(id)
        val result = scheduler.schedule(updated)
        if (!result.isScheduled) {
            // The reminder on screen stays: its notification is not cancelled on failure.
            val restored = rollback(old, now)
            return@withLock TaskSaveResult.Rejected(failureReason(result.reason ?: "Could not schedule snooze", restored), result.capability)
        }
        TaskNotifier.cancel(appContext, id)
        TaskSaveResult.Saved(updated, result)
    }

    suspend fun acknowledge(id: Long, now: Long = System.currentTimeMillis(), expectedRevision: Long? = null): TaskEntity? = operationMutex.withLock {
        if (!com.scrollguard.data.DataDeletionGate.writesAllowed) return@withLock null
        val old = dao.get(id)?.takeIf { expectedRevision == null || it.scheduleRevision == expectedRevision } ?: return@withLock null
        val updated = runCatching { TaskLifecycle.acknowledge(old, now) }.getOrNull() ?: return@withLock null
        dao.update(updated)
        scheduler.cancel(id)
        TaskNotifier.cancel(appContext, id)
        updated
    }

    suspend fun complete(id: Long, now: Long = System.currentTimeMillis(), expectedRevision: Long? = null): TaskEntity? = operationMutex.withLock {
        if (!com.scrollguard.data.DataDeletionGate.writesAllowed) return@withLock null
        val old = dao.get(id)?.takeIf { expectedRevision == null || it.scheduleRevision == expectedRevision } ?: return@withLock null
        val updated = runCatching { TaskLifecycle.complete(old, now) }.getOrNull() ?: return@withLock null
        dao.update(updated)
        scheduler.cancel(id)
        TaskNotifier.cancel(appContext, id)
        updated
    }

    suspend fun cancel(id: Long): TaskEntity? = operationMutex.withLock {
        if (!com.scrollguard.data.DataDeletionGate.writesAllowed) return@withLock null
        val old = dao.get(id) ?: return@withLock null
        val updated = runCatching { TaskLifecycle.cancel(old) }.getOrNull() ?: return@withLock null
        dao.update(updated)
        scheduler.cancel(id)
        TaskNotifier.cancel(appContext, id)
        updated
    }

    suspend fun delete(id: Long): Boolean = operationMutex.withLock {
        if (!com.scrollguard.data.DataDeletionGate.writesAllowed) return@withLock false
        val deleted = dao.delete(id) > 0
        if (deleted) {
            scheduler.cancel(id)
            TaskNotifier.cancel(appContext, id)
        }
        deleted
    }

    suspend fun clearHistory(): Int = operationMutex.withLock { dao.clearHistory() }

    /**
     * "Delete all app data": the gate is already closed, so every later task operation is a
     * no-op; taking the lock once waits for an operation that is already running (an alarm
     * delivery or a notification action) to finish before its rows and alarms are erased.
     */
    suspend fun awaitIdleForDeletion() = operationMutex.withLock { }

    /** A due task becomes overdue after 15 minutes if still unacknowledged. */
    suspend fun refreshOverdue(now: Long = System.currentTimeMillis()): Int = operationMutex.withLock {
        if (!com.scrollguard.data.DataDeletionGate.writesAllowed) return@withLock 0
        val due = dao.dueBefore(now - 15 * 60_000L)
        due.forEach { dao.update(TaskLifecycle.overdue(it)) }
        due.size
    }

    /** Legacy overdue alarm: records OVERDUE and re-posts in the same protected operation. */
    suspend fun markOverdueAndNotify(id: Long, revision: Long, now: Long = System.currentTimeMillis()): TaskEntity? = operationMutex.withLock {
        if (!com.scrollguard.data.DataDeletionGate.writesAllowed) return@withLock null
        markOverdueLocked(id, revision, now)?.also { TaskNotifier(appContext).post(it, newDelivery = false) }
    }

    suspend fun markOverdue(id: Long, revision: Long, now: Long = System.currentTimeMillis()): TaskEntity? =
        operationMutex.withLock { markOverdueLocked(id, revision, now) }

    private suspend fun markOverdueLocked(id: Long, revision: Long, now: Long): TaskEntity? =
        database.withTransaction {
            val task = dao.get(id) ?: return@withTransaction null
            if (task.scheduleRevision != revision || task.statusValue() != TaskStatus.DUE ||
                task.lastDeliveredAt == null || task.lastDeliveredAt > now - 15 * 60_000L) return@withTransaction null
            TaskLifecycle.overdue(task).also { dao.update(it) }
        }

    /**
     * Unlock re-surfacing: re-posts [id] only if it is still a delivered, unhandled attention
     * reminder at the moment of posting (never for a task deleted, completed or edited since).
     */
    suspend fun repostPending(id: Long): Boolean = operationMutex.withLock {
        if (!com.scrollguard.data.DataDeletionGate.writesAllowed) return@withLock false
        val task = dao.get(id) ?: return@withLock false
        if (TaskAttention.toSurfaceOnUnlock(listOf(task)).isEmpty()) return@withLock false
        TaskNotifier(appContext).post(task, newDelivery = false)
    }

    /**
     * Alarm fired: record DUE, post, and if Android refused the notification record
     * DELIVERY_FAILED (never a silent "due"). Returns the persisted final state, or null for a
     * stale callback.
     */
    suspend fun deliver(id: Long, revision: Long, now: Long = System.currentTimeMillis()): TaskEntity? = operationMutex.withLock {
        if (!com.scrollguard.data.DataDeletionGate.writesAllowed) return@withLock null
        val due = recordDeliveryLocked(id, revision, now) ?: return@withLock null
        if (TaskNotifier(appContext).post(due)) return@withLock due
        recordDeliveryFailureLocked(id, revision) ?: due
    }

    suspend fun recordDeliveryFailure(id: Long, revision: Long): TaskEntity? =
        operationMutex.withLock { recordDeliveryFailureLocked(id, revision) }

    private suspend fun recordDeliveryFailureLocked(id: Long, revision: Long): TaskEntity? =
        database.withTransaction {
            val task = dao.get(id) ?: return@withTransaction null
            if (task.scheduleRevision != revision || task.statusValue() != TaskStatus.DUE) return@withTransaction null
            TaskLifecycle.deliveryFailed(task).also { dao.update(it) }
        }

    /** Rejects stale alarm callbacks after edits, snoozes, cancellation, and deletion. */
    suspend fun recordDelivery(id: Long, revision: Long, now: Long = System.currentTimeMillis()): TaskEntity? =
        operationMutex.withLock { recordDeliveryLocked(id, revision, now) }

    private suspend fun recordDeliveryLocked(id: Long, revision: Long, now: Long): TaskEntity? {
        val due = database.withTransaction {
            val old = dao.get(id) ?: return@withTransaction null
            if (old.scheduleRevision != revision || old.nextReminderAt == null || old.nextReminderAt > now ||
                old.statusValue() !in setOf(TaskStatus.SCHEDULED, TaskStatus.SNOOZED)) return@withTransaction null
            val due = TaskLifecycle.due(old, now)
            dao.update(due)
            due
        }
        return due
    }

    /** Recreates alarms lost on reboot, app update, clock changes, or exact-alarm access changes. */
    suspend fun recover(now: Long = System.currentTimeMillis()): List<SchedulingResult> = operationMutex.withLock {
        if (!com.scrollguard.data.DataDeletionGate.writesAllowed) return@withLock emptyList()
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

    /**
     * A reschedule failed after the new revision was stored and possibly written into the task's
     * PendingIntent. Restores [old] and re-registers its alarm, so the previous reminder still
     * fires with a revision that matches the row. Returns false if the old alarm could not be
     * restored (the caller reports it; the task row is still the old one).
     */
    private suspend fun rollback(old: TaskEntity, now: Long): Boolean {
        dao.update(old)
        val awaiting = old.statusValue() in setOf(TaskStatus.SCHEDULED, TaskStatus.SNOOZED) &&
            (old.nextReminderAt ?: Long.MIN_VALUE) > now
        if (!awaiting) { scheduler.cancelDelivery(old.id); return true }
        return scheduler.schedule(old).isScheduled
    }

    private fun failureReason(reason: String, restored: Boolean): String =
        if (restored) "$reason. Your previous reminder is unchanged."
        else "$reason. The previous reminder could not be restored either: open the task and save it again."

    private fun validate(input: TaskInput, now: Long): String? = when {
        input.title.isBlank() -> "Enter a task title"
        input.title.trim().length > 200 -> "Task title is too long"
        (input.notes?.length ?: 0) > 4000 -> "Task notes are too long"
        input.scheduledAt <= now + 5_000 -> "Choose a future reminder time"
        else -> null
    }
}
