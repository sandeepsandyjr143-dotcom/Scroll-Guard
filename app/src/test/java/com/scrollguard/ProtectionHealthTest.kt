package com.scrollguard

import com.scrollguard.AccessibilityUtils.ProtectionHealth
import com.scrollguard.engine.android.EnforcementCoordinator.Hydration
import org.junit.Assert.assertEquals
import org.junit.Test

/** Brief P8: every protection state is distinct, and only one of them reports ACTIVE. */
class ProtectionHealthTest {
    private fun h(cfg: Boolean, conn: Boolean, restricted: Boolean = false, hyd: Hydration = Hydration.READY, since: Long = 60_000L) =
        AccessibilityUtils.resolveHealth(cfg, conn, restricted, hyd, since)

    @Test fun states() {
        assertEquals(ProtectionHealth.DISABLED, h(false, false))
        assertEquals(ProtectionHealth.RESTRICTED_POSSIBLE, h(false, false, restricted = true))
        assertEquals("just restarted: Android is re-binding", ProtectionHealth.CONNECTING, h(true, false, since = 2_000L))
        assertEquals("killed / disconnected", ProtectionHealth.CONFIGURED_DISCONNECTED, h(true, false, since = AccessibilityUtils.CONNECT_GRACE_MS))
        assertEquals(ProtectionHealth.INITIALIZING, h(true, true, hyd = Hydration.INITIALIZING))
        assertEquals(ProtectionHealth.RECOVERY_REQUIRED, h(true, true, hyd = Hydration.RECOVERY_REQUIRED))
        assertEquals(ProtectionHealth.ACTIVE, h(true, true))
        assertEquals("a stale connected flag never beats Settings", ProtectionHealth.DISABLED, h(false, true))
    }
}
