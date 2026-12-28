package com.scrollguard.tasks

import android.app.Application
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

/** Brief P2 A/B: the open reminder follows Room, and a handled reminder opens the next one. */
@RunWith(RobolectricTestRunner::class)
class TaskReminderLiveStateTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val repo by lazy {
        org.robolectric.Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        TaskRepository(app)
    }

    /** The Room singleton outlives a test: start from no tasks (else a leftover DUE one is "next"). */
    @org.junit.Before fun clean() = runBlocking { repo.all().forEach { repo.delete(it.id) } }

    private fun dueTask(title: String, dueAt: Long): TaskEntity = runBlocking {
        val now = dueAt - 60 * 60_000L
        val t = (repo.create(TaskInput(title, null, dueAt, ReminderMode.ATTENTION), now) as TaskSaveResult.Saved).task
        repo.deliver(t.id, t.scheduleRevision, dueAt)!!
    }

    /** Room's Flow and the screen's coroutines run on real threads: let them settle. */
    private fun <T> settle(scenario: ActivityScenario<T>, until: () -> Boolean) where T : android.app.Activity {
        repeat(50) {
            ShadowLooper.idleMainLooper()
            if (until()) return
            Thread.sleep(50)
        }
    }

    @Test fun completedFromTheNotificationClosesTheOpenScreen() {
        val t = dueTask("Revise", System.currentTimeMillis() + 3_600_000L)
        val scenario = ActivityScenario.launch<TaskReminderActivity>(TaskNotifier.reminderIntent(app, t.id))
        settle(scenario) { false }
        runBlocking { repo.complete(t.id) } // as the notification's "Completed" action does
        var finished = false
        settle(scenario) { scenario.state == Lifecycle.State.DESTROYED || run { scenario.onActivity { finished = it.isFinishing }; finished } }
        assertTrue("screen left once the task was completed elsewhere", finished || scenario.state == Lifecycle.State.DESTROYED)
    }

    @Test fun secondReminderWaitsAndOpensNext() {
        val base = System.currentTimeMillis() + 3_600_000L
        val first = dueTask("First", base)
        val second = dueTask("Second", base + 60_000L)
        val scenario = ActivityScenario.launch<TaskReminderActivity>(TaskNotifier.reminderIntent(app, first.id))
        settle(scenario) { false }
        // The second reminder arrives while the first is on screen: it must not replace it.
        scenario.onActivity { it.onNewIntentForTest(TaskNotifier.reminderIntent(app, second.id)) }
        settle(scenario) { false }
        scenario.onActivity { assertEquals(first.id, it.shownTaskIdForTest) }
        runBlocking { repo.complete(first.id) }
        var shown = -1L
        settle(scenario) { scenario.onActivity { shown = it.shownTaskIdForTest }; shown == second.id }
        assertEquals("the waiting reminder opens next", second.id, shown)
        scenario.close()
    }
}
