package com.scrollguard.tasks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Task reminders never share a notification id with the foreground service (1), the
 *  accessibility alert (2) or the bedtime/info/Family notices. */
class TaskNotificationIdTest {
    @Test fun idsNeverCollideWithReservedIds() {
        for (id in 1L..20_000L) {
            val n = TaskNotifier.notificationId(id)
            assertFalse("task $id", n in TaskNotifier.RESERVED_IDS)
            assertTrue(n > 0)
        }
        assertEquals(1_000_001, TaskNotifier.notificationId(1))
    }

    @Test fun distinctTasksGetDistinctIds() {
        val ids = (1L..5_000L).map(TaskNotifier::notificationId)
        assertEquals(ids.size, ids.toSet().size)
    }
}
