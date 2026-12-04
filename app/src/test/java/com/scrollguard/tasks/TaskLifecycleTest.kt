package com.scrollguard.tasks

import org.junit.Assert.*
import org.junit.Test

class TaskLifecycleTest {
    private val task = TaskEntity(id = 7, title = "Book tickets", notes = null,
        createdAt = 100, scheduledAt = 200, originalScheduledAt = 200,
        nextReminderAt = 200, status = TaskStatus.SCHEDULED.name,
        reminderMode = ReminderMode.ATTENTION.name)

    @Test fun dueAcknowledgeAndCompleteRemainDistinct() {
        val due = TaskLifecycle.due(task, 200)
        assertEquals(TaskStatus.DUE, due.statusValue())
        val acknowledged = TaskLifecycle.acknowledge(due, 210)
        assertEquals(TaskStatus.IN_PROGRESS, acknowledged.statusValue())
        assertNull(acknowledged.completedAt)
        val completed = TaskLifecycle.complete(acknowledged, 250)
        assertEquals(250L, completed.completedAt)
        assertEquals(2L, completed.scheduleRevision)
    }

    @Test fun snoozePreservesOriginalTimeAndIncrementsRevision() {
        val due = TaskLifecycle.due(task, 200)
        val snoozed = TaskLifecycle.snooze(due, 200, 5)
        assertEquals(300_200L, snoozed.nextReminderAt)
        assertEquals(200L, snoozed.originalScheduledAt)
        assertEquals(1, snoozed.snoozeCount)
        assertEquals(2L, snoozed.scheduleRevision)
    }

    @Test fun invalidTransitionsAndSnoozeBoundsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { TaskLifecycle.acknowledge(task, 300) }
        assertThrows(IllegalArgumentException::class.java) { TaskLifecycle.snooze(TaskLifecycle.due(task, 200), 200, 0) }
        assertThrows(IllegalArgumentException::class.java) { TaskLifecycle.complete(TaskLifecycle.complete(task, 300), 400) }
    }

    @Test fun overdueHistoryUsesPersistedState() {
        val due = TaskLifecycle.due(task, 200)
        assertTrue(TaskHistory.filter(listOf(due), TaskFilter.OVERDUE, 201).isEmpty())
        val overdue = TaskLifecycle.overdue(due)
        assertEquals(listOf(overdue), TaskHistory.filter(listOf(overdue), TaskFilter.OVERDUE, 201))
    }
}
