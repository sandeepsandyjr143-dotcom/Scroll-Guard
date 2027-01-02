package com.scrollguard.tasks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Hardening brief §11: interrupt only when the current surface is known and safe; bounded returns. */
class ReminderInterruptPolicyTest {
    @Test fun unknownForegroundNeverCountsAsSafe() {
        assertFalse("unknown app on an interactive screen", TaskAttention.mayInterrupt(true, null, null))
        assertFalse("dialer", TaskAttention.mayInterrupt(true, "com.google.android.dialer", "com.google.android.dialer"))
        assertFalse("Settings", TaskAttention.mayInterrupt(true, "com.android.settings", null))
        assertFalse("permission dialog", TaskAttention.mayInterrupt(true, "com.google.android.permissioncontroller", null))
        assertTrue("known ordinary app", TaskAttention.mayInterrupt(true, "com.google.android.youtube", null))
        assertTrue("screen off: nobody is using a surface", TaskAttention.mayInterrupt(false, null, null))
    }

    @Test fun budgetIsPerDeliveryAndRepostsNeverResetIt() {
        var stored: String? = TaskAttention.budgetOnDelivery(null, 1_000L)
        val slots = ArrayList<Int>()
        repeat(TaskAttention.MAX_RESURFACE + 3) {
            // An unlock re-post of the SAME delivery keeps the budget (the old code reset it here).
            stored = TaskAttention.budgetOnDelivery(stored, 1_000L)
            TaskAttention.claimFromBudget(stored, 1_000L)?.let { (slot, next) -> slots += slot; stored = next }
        }
        assertEquals((0 until TaskAttention.MAX_RESURFACE).toList(), slots)
        assertNull("spent", TaskAttention.claimFromBudget(stored, 1_000L))
        // A genuinely new delivery (new stamp) gets a fresh budget.
        stored = TaskAttention.budgetOnDelivery(stored, 2_000L)
        assertEquals(0, TaskAttention.claimFromBudget(stored, 2_000L)?.first)
    }

    @Test fun corruptStoredBudgetFailsClosed() {
        assertNull(TaskAttention.claimFromBudget("1000:garbage", 1_000L))
    }
}
