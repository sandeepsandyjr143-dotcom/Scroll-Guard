package com.scrollguard.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtectionStatusResolverTest {
    private fun inputs(
        enabled: Boolean = true, connected: Boolean = true, hydrating: Boolean = false, recovery: Boolean = false,
        members: Int = 0, running: Boolean = false, personal: Int = 0, parent: Boolean = false,
        personalActive: Boolean = false, blocked: Int = 0, battery: Boolean = true, usage: Boolean = true
    ) = ProtectionStatusResolver.Inputs(enabled, connected, hydrating, recovery, members, running, personal, parent,
        personalActive, blocked, battery, usage)

    @Test fun permissionMissingIsNeverProtected() {
        val s = ProtectionStatusResolver.resolve(inputs(enabled = false, connected = false, members = 3, blocked = 2))
        assertEquals(ProtectionHeadline.PERMISSION_REQUIRED, s.headline)
        assertFalse(s.enforcementAvailable)
        assertEquals(0, s.blockedAppCount)
    }

    @Test fun enabledButDisconnectedIsServiceUnavailable() {
        val s = ProtectionStatusResolver.resolve(inputs(connected = false, personal = 1, blocked = 1, personalActive = true))
        assertEquals(ProtectionHeadline.SERVICE_UNAVAILABLE, s.headline)
        assertFalse(s.enforcementAvailable)
        assertFalse(s.personalRestrictionActive)
    }

    @Test fun nothingConfiguredIsNotReportedAsProtecting() {
        val s = ProtectionStatusResolver.resolve(inputs())
        assertEquals(ProtectionHeadline.READY_NOTHING_CONFIGURED, s.headline)
        assertFalse(s.rulesConfigured)
        assertTrue(s.enforcementAvailable)
    }

    @Test fun configuredButNothingBlockedIsReady() {
        assertEquals(ProtectionHeadline.READY, ProtectionStatusResolver.resolve(inputs(members = 2)).headline)
        assertEquals(ProtectionHeadline.READY, ProtectionStatusResolver.resolve(inputs(parent = true)).headline)
    }

    @Test fun blockedAppMeansProtecting() {
        val s = ProtectionStatusResolver.resolve(inputs(personal = 1, personalActive = true, blocked = 1))
        assertEquals(ProtectionHeadline.PROTECTING, s.headline)
        assertTrue(s.personalRestrictionActive)
    }

    @Test fun recoveryAndStartingTakePrecedenceOverConfiguration() {
        assertEquals(ProtectionHeadline.RECOVERY_REQUIRED, ProtectionStatusResolver.resolve(inputs(recovery = true, members = 1)).headline)
        assertEquals(ProtectionHeadline.STARTING, ProtectionStatusResolver.resolve(inputs(hydrating = true, members = 1)).headline)
    }

    @Test fun degradedReasonsAreReportedWithoutChangingHeadline() {
        val s = ProtectionStatusResolver.resolve(inputs(members = 1, battery = false, usage = false))
        assertEquals(ProtectionHeadline.READY, s.headline)
        assertEquals(setOf(DegradedReason.BATTERY_OPTIMIZATION, DegradedReason.NO_USAGE_ACCESS), s.degraded)
    }
}
