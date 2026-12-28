package com.scrollguard.tasks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Personal Edition brief P2 B-E: ordering, alerts, protected screens, render proof, readiness. */
class ReminderDeliveryPolicyTest {
    private fun task(id: Long, at: Long, status: TaskStatus = TaskStatus.DUE, mode: ReminderMode = ReminderMode.ATTENTION, delivered: Long? = at) =
        TaskEntity(id = id, title = "t$id", notes = null, createdAt = 0, scheduledAt = at, originalScheduledAt = at,
            nextReminderAt = null, status = status.name, reminderMode = mode.name, lastDeliveredAt = delivered)

    @Test fun nextReminderIsOldestThenLowestIdAndSkipsHandled() {
        val list = listOf(task(5, 2_000), task(3, 1_000), task(4, 1_000), task(9, 500, TaskStatus.SNOOZED),
            task(8, 100, mode = ReminderMode.GENTLE), task(7, 50, TaskStatus.IN_PROGRESS), task(6, 10, delivered = null))
        assertEquals(3L, TaskAttention.nextPending(list, handledId = 99)!!.id)
        assertEquals(4L, TaskAttention.nextPending(list, handledId = 3)!!.id)
        assertEquals("deterministic regardless of input order", 4L, TaskAttention.nextPending(list.reversed(), handledId = 3)!!.id)
        assertNull(TaskAttention.nextPending(listOf(task(1, 1)), handledId = 1))
    }

    @Test fun simultaneousRemindersDoNotOverlapAlerts() {
        assertTrue(TaskAttention.alertAllowed(Long.MIN_VALUE, 10_000))
        assertFalse(TaskAttention.alertAllowed(10_000, 10_000))
        assertFalse(TaskAttention.alertAllowed(10_000, 10_000 + TaskAttention.ALERT_GAP_MS - 1))
        assertTrue(TaskAttention.alertAllowed(10_000, 10_000 + TaskAttention.ALERT_GAP_MS))
        assertTrue("clock moved back: never stuck silent", TaskAttention.alertAllowed(10_000, 5_000))
    }

    @Test fun neverCoversCallsSettingsOrPermissionScreens() {
        for (p in listOf("com.android.settings", "com.android.systemui", "com.google.android.dialer", "com.android.incallui",
            "com.android.server.telecom", "com.google.android.permissioncontroller", "com.miui.securitycenter", "com.android.emergency"))
            assertTrue(p, TaskAttention.isProtectedSurface(p, null))
        assertTrue("default dialer of any vendor", TaskAttention.isProtectedSurface("com.vendor.phone", "com.vendor.phone"))
        assertFalse(TaskAttention.isProtectedSurface("com.instagram.android", "com.google.android.dialer"))
        assertFalse(TaskAttention.isProtectedSurface(null, null))
    }

    @Test fun startActivityIsNotProofOfRendering() {
        assertNull("no request", ReminderLaunchHealth.classify(0, 0, 10_000))
        assertNull("still waiting", ReminderLaunchHealth.classify(1_000, 0, 2_000))
        assertEquals(LaunchHealth.NOT_RENDERED, ReminderLaunchHealth.classify(1_000, 0, 1_000 + ReminderLaunchHealth.RENDER_TIMEOUT_MS))
        assertEquals("an older render does not count", LaunchHealth.NOT_RENDERED, ReminderLaunchHealth.classify(5_000, 4_000, 20_000))
        assertEquals(LaunchHealth.CONFIRMED, ReminderLaunchHealth.classify(5_000, 5_300, 20_000))
    }

    private val allGood = ReminderReadiness(notifications = true, attentionChannel = true, exactAlarms = true,
        fullScreen = true, overlay = true, oemPopupGate = false, launch = LaunchHealth.CONFIRMED)

    @Test fun readinessReachAndSteps() {
        assertEquals(ReminderReach.BLOCKING_CONFIRMED, allGood.reach)
        assertTrue(allGood.missing.isEmpty())
        assertNull(allGood.nextStep)

        val off = allGood.copy(notifications = false, attentionChannel = false)
        assertEquals(ReminderReach.NONE, off.reach)
        assertEquals(ReadinessStep.NOTIFICATIONS, off.nextStep)
        assertEquals(ReadinessStep.ATTENTION_CHANNEL, allGood.copy(attentionChannel = false).nextStep)

        val noOverlay = allGood.copy(overlay = false, fullScreen = false, exactAlarms = false, launch = LaunchHealth.UNKNOWN)
        assertEquals(ReminderReach.HEADS_UP, noOverlay.reach)
        assertEquals(listOf(ReadinessStep.DISPLAY_OVER_APPS, ReadinessStep.FULL_SCREEN, ReadinessStep.EXACT_ALARMS), noOverlay.missing)
        assertEquals(ReminderReach.FULL_SCREEN, noOverlay.copy(fullScreen = true).reach)

        val poco = allGood.copy(oemPopupGate = true, launch = LaunchHealth.UNKNOWN)
        assertEquals(ReminderReach.BLOCKING_UNCONFIRMED, poco.reach)
        assertEquals("unreadable vendor gate stays listed until a launch is seen", ReadinessStep.OEM_BACKGROUND_POPUP, poco.nextStep)
        assertTrue(poco.copy(launch = LaunchHealth.CONFIRMED).missing.isEmpty())

        val blocked = allGood.copy(launch = LaunchHealth.NOT_RENDERED)
        assertEquals(ReminderReach.BLOCKING_BLOCKED_BY_SYSTEM, blocked.reach)
        assertEquals("a failed launch is reported on any phone", ReadinessStep.OEM_BACKGROUND_POPUP, blocked.nextStep)
    }
}
