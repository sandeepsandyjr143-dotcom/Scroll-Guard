package com.scrollguard.tasks

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Owner decision 2026-12-27: only a due/overdue ATTENTION reminder holds the screen. */
class TaskBlockingPolicyTest {
    @Test fun onlyPendingAttentionRemindersHoldTheScreen() {
        assertTrue(TaskAttention.holdsScreen(TaskStatus.DUE, ReminderMode.ATTENTION))
        assertTrue(TaskAttention.holdsScreen(TaskStatus.OVERDUE, ReminderMode.ATTENTION))
        for (s in TaskStatus.values().filter { it != TaskStatus.DUE && it != TaskStatus.OVERDUE })
            assertFalse(s.name, TaskAttention.holdsScreen(s, ReminderMode.ATTENTION))
        for (m in ReminderMode.values().filter { it != ReminderMode.ATTENTION })
            assertFalse(m.name, TaskAttention.holdsScreen(TaskStatus.DUE, m))
    }

    @Test fun resurfaceIsBounded() {
        assertTrue(TaskAttention.MAX_RESURFACE in 1..60)
        assertTrue(TaskAttention.RESURFACE_DELAY_MS >= 1_000L)
    }
}
