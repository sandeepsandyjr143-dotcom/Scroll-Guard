package com.scrollguard.tasks

import android.Manifest
import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.scrollguard.data.ScrollGuardDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

@RunWith(RobolectricTestRunner::class)
class TaskRepositoryTest {
    @Test fun createDueSnoozeAcknowledgementAndCompletionPersist() = runBlocking {
        val app: Application = ApplicationProvider.getApplicationContext()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val repository = TaskRepository(app)
        val now = System.currentTimeMillis()
        val dueAt = now + 24 * 60 * 60_000L
        val saved = repository.create(TaskInput("Book tickets", null, dueAt, ReminderMode.GENTLE), now)
        assertTrue("save result: $saved", saved is TaskSaveResult.Saved)
        val task = (saved as TaskSaveResult.Saved).task
        assertEquals(TaskStatus.SCHEDULED, repository.get(task.id)?.statusValue())
        val due = repository.recordDelivery(task.id, task.scheduleRevision, dueAt)
        assertNotNull(due)
        val obsoleteOverdueIntent = Intent(app, TaskReminderReceiver::class.java).apply {
            action = TaskReminderReceiver.ACTION_OVERDUE
            data = Uri.parse("minutemine://task/${task.id}/overdue")
        }
        assertNull(PendingIntent.getBroadcast(app, 0, obsoleteOverdueIntent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE))
        assertNull(repository.recordDelivery(task.id, task.scheduleRevision, dueAt))
        val snoozed = repository.snooze(task.id, 5, dueAt + 1) as TaskSaveResult.Saved
        assertEquals(task.originalScheduledAt, snoozed.task.originalScheduledAt)
        assertNull(repository.recordDelivery(task.id, task.scheduleRevision, dueAt + 300_001))
        val dueAgain = repository.recordDelivery(task.id, snoozed.task.scheduleRevision, dueAt + 300_001)
        assertNotNull(dueAgain)
        val acknowledged = repository.acknowledge(task.id, dueAt + 300_002)
        assertEquals(TaskStatus.IN_PROGRESS, acknowledged?.statusValue())
        assertNull(acknowledged?.completedAt)
        assertEquals(TaskStatus.COMPLETED, repository.complete(task.id, dueAt + 300_003)?.statusValue())
        assertTrue(repository.delete(task.id))
    }
}
