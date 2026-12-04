package com.scrollguard.tasks

import android.Manifest
import android.app.Application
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
        val saved = repository.create(TaskInput("Book tickets", null, now + 600_000, ReminderMode.GENTLE), now)
        assertTrue(saved is TaskSaveResult.Saved)
        val task = (saved as TaskSaveResult.Saved).task
        assertEquals(TaskStatus.SCHEDULED, repository.get(task.id)?.statusValue())
        val due = repository.recordDelivery(task.id, task.scheduleRevision, now + 600_000)
        assertNotNull(due)
        assertNull(repository.recordDelivery(task.id, task.scheduleRevision, now + 600_000))
        val snoozed = repository.snooze(task.id, 5, now + 600_001) as TaskSaveResult.Saved
        assertEquals(task.originalScheduledAt, snoozed.task.originalScheduledAt)
        assertNull(repository.recordDelivery(task.id, task.scheduleRevision, now + 900_001))
        val dueAgain = repository.recordDelivery(task.id, snoozed.task.scheduleRevision, now + 900_001)
        assertNotNull(dueAgain)
        val acknowledged = repository.acknowledge(task.id, now + 900_002)
        assertEquals(TaskStatus.IN_PROGRESS, acknowledged?.statusValue())
        assertNull(acknowledged?.completedAt)
        assertEquals(TaskStatus.COMPLETED, repository.complete(task.id, now + 900_003)?.statusValue())
        assertTrue(repository.delete(task.id))
    }
}
