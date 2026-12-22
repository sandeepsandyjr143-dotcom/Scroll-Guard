package com.scrollguard.tasks

/** One-time task state transitions. Every caller must persist the returned entity. */
object TaskLifecycle {
    fun due(task: TaskEntity, now: Long): TaskEntity {
        require(task.statusValue() in setOf(TaskStatus.SCHEDULED, TaskStatus.SNOOZED))
        require(task.nextReminderAt != null && task.nextReminderAt <= now)
        return task.copy(status = TaskStatus.DUE.name, lastDeliveredAt = now, nextReminderAt = null)
    }

    fun acknowledge(task: TaskEntity, now: Long): TaskEntity {
        require(task.statusValue() in setOf(TaskStatus.DUE, TaskStatus.OVERDUE, TaskStatus.DELIVERY_FAILED))
        return task.copy(status = TaskStatus.IN_PROGRESS.name, acknowledgedAt = now, nextReminderAt = null)
    }

    fun complete(task: TaskEntity, now: Long): TaskEntity {
        require(task.statusValue() !in setOf(TaskStatus.COMPLETED, TaskStatus.CANCELLED))
        return task.copy(status = TaskStatus.COMPLETED.name, completedAt = now, nextReminderAt = null,
            scheduleRevision = task.scheduleRevision + 1)
    }

    fun snooze(task: TaskEntity, now: Long, minutes: Int): TaskEntity {
        require(task.statusValue() in setOf(TaskStatus.DUE, TaskStatus.OVERDUE, TaskStatus.IN_PROGRESS,
            TaskStatus.SNOOZED, TaskStatus.DELIVERY_FAILED))
        require(minutes in 1..1440) { "Snooze must be between 1 minute and 24 hours" }
        val next = Math.addExact(now, Math.multiplyExact(minutes.toLong(), 60_000L))
        return task.copy(status = TaskStatus.SNOOZED.name, nextReminderAt = next,
            snoozeCount = task.snoozeCount + 1, scheduleRevision = task.scheduleRevision + 1)
    }

    fun cancel(task: TaskEntity): TaskEntity {
        require(task.statusValue() !in setOf(TaskStatus.CANCELLED, TaskStatus.COMPLETED))
        return task.copy(status = TaskStatus.CANCELLED.name, nextReminderAt = null,
            scheduleRevision = task.scheduleRevision + 1)
    }

    /** The notification for a just-due task could not be posted. */
    fun deliveryFailed(task: TaskEntity): TaskEntity {
        require(task.statusValue() == TaskStatus.DUE)
        return task.copy(status = TaskStatus.DELIVERY_FAILED.name)
    }

    fun overdue(task: TaskEntity): TaskEntity {
        require(task.statusValue() == TaskStatus.DUE)
        return task.copy(status = TaskStatus.OVERDUE.name)
    }
}
