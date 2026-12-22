package com.scrollguard.tasks

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** DEC22 Fix 1: a reminder tap opens the dedicated reminder screen, never the Tasks dashboard. */
@RunWith(RobolectricTestRunner::class)
class TaskNotifierTapTest {

    @Test fun tapTargetIsTheDedicatedReminderNeverTheDashboard() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val i = TaskNotifier.reminderIntent(app, 42L)
        assertEquals(TaskReminderActivity::class.java.name, i.component?.className)
        assertEquals(42L, i.getLongExtra(TaskReminderActivity.EXTRA_TASK_ID, -1L))
        assertEquals(TaskNotifier.ACTION_ATTENTION, i.action)
        assertTrue(i.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }
}
