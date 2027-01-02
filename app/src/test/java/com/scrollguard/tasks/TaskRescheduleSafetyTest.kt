package com.scrollguard.tasks

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

/**
 * Hardening brief §10 Fix A/B: a failed edit or snooze must leave the previous reminder working
 * (row AND alarm), and an old notification action must never act on a newer revision.
 */
@RunWith(RobolectricTestRunner::class)
class TaskRescheduleSafetyTest {
    private lateinit var app: Application
    private var failAt: Long = -1
    private val scheduler by lazy {
        TaskAlarmScheduler(app) { am, at, pi, exact ->
            if (at == failAt) throw IllegalStateException("simulated AlarmManager failure")
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }
    private val alarms get() = Shadows.shadowOf(app.getSystemService(AlarmManager::class.java))

    @Before fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun scheduledRevision(): Pair<Long, Long> {
        val alarm = alarms.scheduledAlarms.single()
        val intent = Shadows.shadowOf(alarm.operation).savedIntent
        return alarm.triggerAtTime to intent.getLongExtra(TaskReminderReceiver.EXTRA_REVISION, -99)
    }

    @Test fun failedEditRestoresThePreviousRowAndAlarm() = runBlocking {
        val repo = TaskRepository(app, scheduler)
        val now = System.currentTimeMillis()
        val firstAt = now + 60 * 60_000L
        val created = repo.create(TaskInput("Call bank", null, firstAt, ReminderMode.GENTLE), now) as TaskSaveResult.Saved
        assertEquals(firstAt to created.task.scheduleRevision, scheduledRevision())

        val editedAt = now + 2 * 60 * 60_000L
        failAt = editedAt
        val result = repo.edit(created.task.id, TaskInput("Call bank", null, editedAt, ReminderMode.GENTLE), now)

        assertTrue(result.toString(), result is TaskSaveResult.Rejected)
        assertTrue("reports the previous reminder is kept", (result as TaskSaveResult.Rejected).reason.contains("previous reminder is unchanged"))
        val row = repo.get(created.task.id)!!
        assertEquals(created.task.scheduleRevision, row.scheduleRevision)
        assertEquals(firstAt, row.nextReminderAt)
        // The old alarm fires at the old time WITH the old revision, so it is not discarded as stale.
        assertEquals(firstAt to created.task.scheduleRevision, scheduledRevision())
        assertNotNull("the restored alarm still delivers", repo.recordDelivery(row.id, row.scheduleRevision, firstAt))
    }

    @Test fun failedSnoozeKeepsTheVisibleReminderAndState() = runBlocking {
        val repo = TaskRepository(app, scheduler)
        val now = System.currentTimeMillis()
        val dueAt = now + 60 * 60_000L
        val created = repo.create(TaskInput("Stretch", null, dueAt, ReminderMode.GENTLE), now) as TaskSaveResult.Saved
        val due = repo.deliver(created.task.id, created.task.scheduleRevision, dueAt)!!
        val nm = Shadows.shadowOf(app.getSystemService(NotificationManager::class.java))
        assertEquals(1, nm.allNotifications.size)

        failAt = dueAt + 1 + 5 * 60_000L
        val result = repo.snooze(due.id, 5, dueAt + 1)

        assertTrue(result is TaskSaveResult.Rejected)
        assertEquals(TaskStatus.DUE, repo.get(due.id)?.statusValue())
        assertEquals(due.scheduleRevision, repo.get(due.id)?.scheduleRevision)
        assertEquals("notification not cancelled on failure", 1, nm.allNotifications.size)
        assertTrue("no alarm left carrying the rejected revision", alarms.scheduledAlarms.isEmpty())
    }

    @Test fun oldNotificationActionsCannotActOnANewerRevision() = runBlocking {
        val repo = TaskRepository(app, scheduler)
        val now = System.currentTimeMillis()
        val dueAt = now + 60 * 60_000L
        val created = repo.create(TaskInput("Pay rent", null, dueAt, ReminderMode.GENTLE), now) as TaskSaveResult.Saved
        val oldRevision = created.task.scheduleRevision
        val edited = repo.edit(created.task.id, TaskInput("Pay rent", null, dueAt + 60_000L, ReminderMode.GENTLE), now) as TaskSaveResult.Saved
        assertTrue(edited.task.scheduleRevision > oldRevision)

        assertNull("stale complete", repo.complete(created.task.id, now, expectedRevision = oldRevision))
        assertNull("stale acknowledge", repo.acknowledge(created.task.id, now, expectedRevision = oldRevision))
        assertTrue("stale snooze", repo.snooze(created.task.id, 5, now, expectedRevision = oldRevision) is TaskSaveResult.Rejected)
        assertEquals(TaskStatus.SCHEDULED, repo.get(created.task.id)?.statusValue())
        assertEquals(edited.task.scheduleRevision, repo.get(created.task.id)?.scheduleRevision)
        assertNotNull("the current revision is accepted", repo.complete(created.task.id, now, expectedRevision = edited.task.scheduleRevision))
    }

    @Test fun deletedTaskIsNeverRepostedOrDelivered() = runBlocking {
        val repo = TaskRepository(app, scheduler)
        val now = System.currentTimeMillis()
        val dueAt = now + 60 * 60_000L
        val created = repo.create(TaskInput("Water plants", null, dueAt, ReminderMode.ATTENTION), now) as TaskSaveResult.Saved
        assertTrue(repo.delete(created.task.id))
        assertNull("late alarm for a deleted task", repo.deliver(created.task.id, created.task.scheduleRevision, dueAt))
        assertFalse("unlock repost for a deleted task", repo.repostPending(created.task.id))
        assertTrue(Shadows.shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.isEmpty())
    }
}
