package com.scrollguard.protection

import com.scrollguard.protection.UninstallProtection.Inputs
import com.scrollguard.protection.UninstallProtection.Status
import org.junit.Assert.assertEquals
import org.junit.Test

/** DEC22 item 5: every real uninstall-protection state, and never a false "Enabled". */
class UninstallProtectionStatusTest {
    private fun r(feature: Boolean = true, family: Boolean = false, admin: Boolean = false, owner: Boolean = false,
                  expected: Boolean = false, failed: Boolean = false) =
        UninstallProtection.resolve(Inputs(feature, family, admin, owner, expected, failed))

    @Test fun personalModeIsDisabledAndStaysRemovable() {
        assertEquals(Status.DISABLED, r())
        assertEquals("an old failure flag does not matter in Personal Mode", Status.DISABLED, r(failed = true))
    }

    @Test fun familyNeedsAndroidAuthorization() = assertEquals(Status.AUTHORIZATION_REQUIRED, r(family = true))

    @Test fun enabledOnlyWhenAndroidReportsIt() {
        assertEquals(Status.ENABLED, r(family = true, admin = true))
        assertEquals(Status.ENABLED, r(owner = true))
        // Expected on, admin missing: never shown as enabled.
        assertEquals(Status.RECOVERY_REQUIRED, r(family = true, expected = true))
    }

    @Test fun failedAttemptIsReported() = assertEquals(Status.FAILED, r(family = true, failed = true))

    @Test fun unsupportedDevice() {
        assertEquals(Status.UNSUPPORTED, r(feature = false, family = true))
        assertEquals(Status.UNSUPPORTED, r(feature = false))
    }
}
