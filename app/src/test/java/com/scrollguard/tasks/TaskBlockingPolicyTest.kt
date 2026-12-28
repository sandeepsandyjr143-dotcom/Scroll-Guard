package com.scrollguard.tasks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    /** Brief P2 C: replaces the 1.5 s x 30 loop with a short, growing, bounded schedule. */
    @Test fun resurfaceIsBoundedAndBacksOff() {
        assertTrue(TaskAttention.MAX_RESURFACE in 1..5)
        val delays = (0 until TaskAttention.MAX_RESURFACE).map { TaskAttention.resurfaceDelay(it)!! }
        assertTrue("first return no sooner than 5 s", delays.first() >= 5_000L)
        assertEquals("growing", delays.sorted(), delays)
        assertTrue(delays.zipWithNext().all { (a, b) -> b > a })
        assertNull("budget spent", TaskAttention.resurfaceDelay(TaskAttention.MAX_RESURFACE))
        assertNull(TaskAttention.resurfaceDelay(1_000))
    }
}
