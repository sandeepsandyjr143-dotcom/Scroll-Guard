package com.scrollguard.tasks

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

/** DEC22 owner P0: attention reminders, Swipe to Complete and unlock resurfacing. */
@RunWith(RobolectricTestRunner::class)
class TaskAttentionTest {

    private fun task(status: TaskStatus, mode: ReminderMode = ReminderMode.ATTENTION, delivered: Long? = 1L) =
        TaskEntity(id = 7, title = "Study", notes = null, createdAt = 0, scheduledAt = 0, originalScheduledAt = 0,
            nextReminderAt = null, status = status.name, reminderMode = mode.name, lastDeliveredAt = delivered)

    @Test fun actionsAreDistinctAndCompleteNeverSnoozes() {
        assertEquals(setOf(ReminderAction.START_NOW, ReminderAction.SNOOZE, ReminderAction.COMPLETE),
            TaskAttention.actionsFor(TaskStatus.DUE))
        assertEquals(setOf(ReminderAction.SNOOZE, ReminderAction.COMPLETE), TaskAttention.actionsFor(TaskStatus.IN_PROGRESS))
        assertTrue(TaskAttention.actionsFor(TaskStatus.COMPLETED).isEmpty())
        val done = TaskLifecycle.complete(task(TaskStatus.DUE), 10L)
        assertEquals(TaskStatus.COMPLETED, done.statusValue())
        assertEquals(0, done.snoozeCount)
        assertNull(done.nextReminderAt)
    }

    @Test fun onlyPendingDeliveredAttentionTasksResurfaceOnUnlock() {
        val list = listOf(
            task(TaskStatus.DUE), task(TaskStatus.OVERDUE).copy(id = 8),
            task(TaskStatus.DUE, ReminderMode.GENTLE).copy(id = 9),
            task(TaskStatus.COMPLETED).copy(id = 10), task(TaskStatus.IN_PROGRESS).copy(id = 11),
            task(TaskStatus.SNOOZED).copy(id = 12), task(TaskStatus.DUE, delivered = null).copy(id = 13))
        assertEquals(listOf(7L, 8L), TaskAttention.toSurfaceOnUnlock(list).map { it.id })
    }

    /** Swipe to complete through the notification action: persisted, dismissed, never re-delivered. */
    @Test fun completedTaskGetsNoDuplicateReminder() = runBlocking {
        val app: Application = ApplicationProvider.getApplicationContext()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val repo = TaskRepository(app)
        val now = System.currentTimeMillis()
        val dueAt = now + 60 * 60_000L
        val t = (repo.create(TaskInput("Revise", null, dueAt, ReminderMode.ATTENTION), now) as TaskSaveResult.Saved).task
        val due = repo.deliver(t.id, t.scheduleRevision, dueAt)
        assertEquals(TaskStatus.DUE, due?.statusValue())
        val nm = app.getSystemService(NotificationManager::class.java)
        assertNotNull("reminder posted", Shadows.shadowOf(nm).getNotification(TaskNotifier.notificationId(t.id)))
        val posted = Shadows.shadowOf(nm).getNotification(TaskNotifier.notificationId(t.id))
        assertEquals("Start now / Snooze / Completed", 3, posted.actions.size)

        // A stale revision on the Completed action is ignored.
        app.sendBroadcast(Intent(app, TaskReminderReceiver::class.java).setAction(TaskReminderReceiver.ACTION_COMPLETE)
            .putExtra(TaskReminderReceiver.EXTRA_TASK_ID, t.id).putExtra(TaskReminderReceiver.EXTRA_REVISION, t.scheduleRevision + 5))
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        Thread.sleep(500)
        assertEquals(TaskStatus.DUE, repo.get(t.id)?.statusValue())

        assertEquals(TaskStatus.COMPLETED, repo.complete(t.id, dueAt + 1_000)?.statusValue())
        assertNull("dismissed", Shadows.shadowOf(nm).getNotification(TaskNotifier.notificationId(t.id)))
        // The original alarm firing late (process death, Doze) cannot bring it back.
        assertNull(repo.deliver(t.id, t.scheduleRevision, dueAt + 2_000))
        assertNull(repo.markOverdue(t.id, t.scheduleRevision, dueAt + 30 * 60_000L))
        assertTrue(TaskAttention.toSurfaceOnUnlock(repo.all()).none { it.id == t.id })
        // Survives a "restart": state comes from Room.
        assertEquals(TaskStatus.COMPLETED, TaskRepository(app).get(t.id)?.statusValue())
    }

    @Test fun capabilityIsHonestWhenNotificationsAreOff() {
        val app: Application = ApplicationProvider.getApplicationContext()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = app.getSystemService(NotificationManager::class.java)
        Shadows.shadowOf(nm).setNotificationsEnabled(false)
        assertEquals(AttentionCapability.NOTIFICATIONS_OFF, TaskAttention.capability(app))
        Shadows.shadowOf(nm).setNotificationsEnabled(true)
        assertTrue(TaskAttention.capability(app) != AttentionCapability.NOTIFICATIONS_OFF)
    }
}
