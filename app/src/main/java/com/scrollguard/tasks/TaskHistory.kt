package com.scrollguard.tasks

import java.time.Instant
import java.time.ZoneId

enum class TaskFilter { TODAY, UPCOMING, IN_PROGRESS, OVERDUE, SNOOZED, COMPLETED, ALL }

object TaskHistory {
    fun filter(tasks: List<TaskEntity>, selected: TaskFilter, now: Long, zone: ZoneId = ZoneId.systemDefault()): List<TaskEntity> {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return tasks.filter { task ->
            when (selected) {
                TaskFilter.TODAY -> Instant.ofEpochMilli(task.scheduledAt).atZone(zone).toLocalDate() == today
                TaskFilter.UPCOMING -> task.statusValue() == TaskStatus.SCHEDULED && (task.nextReminderAt ?: 0) > now
                TaskFilter.IN_PROGRESS -> task.statusValue() == TaskStatus.IN_PROGRESS
                TaskFilter.OVERDUE -> task.statusValue() == TaskStatus.OVERDUE ||
                    (task.statusValue() == TaskStatus.DUE && task.scheduledAt < now)
                TaskFilter.SNOOZED -> task.statusValue() == TaskStatus.SNOOZED
                TaskFilter.COMPLETED -> task.statusValue() == TaskStatus.COMPLETED
                TaskFilter.ALL -> true
            }
        }.sortedWith(compareBy<TaskEntity> { it.nextReminderAt ?: it.scheduledAt }.thenBy { it.id })
    }
}
