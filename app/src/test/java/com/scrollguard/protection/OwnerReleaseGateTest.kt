package com.scrollguard.protection

import com.scrollguard.protection.OwnerReleaseGate.Decision
import com.scrollguard.protection.OwnerReleaseGate.Inputs
import org.junit.Assert.assertEquals
import org.junit.Test

/** DEC04 §7: arithmetic is never an input; a paired child can never release locally. */
class OwnerReleaseGateTest {
    @Test fun pairedChildIsAlwaysRefusedEvenWithCredential() {
        assertEquals(Decision.REFUSED_PAIRED_CHILD, OwnerReleaseGate.decide(Inputs(true, true, true)))
        assertEquals(Decision.REFUSED_PAIRED_CHILD, OwnerReleaseGate.decide(Inputs(true, false, false)))
    }

    @Test fun secureDeviceRequiresRecentCredential() {
        assertEquals(Decision.REQUIRES_DEVICE_CREDENTIAL, OwnerReleaseGate.decide(Inputs(false, true, false)))
        assertEquals(Decision.ALLOWED, OwnerReleaseGate.decide(Inputs(false, true, true)))
    }

    @Test fun insecurePersonalDeviceAllowedAfterCallerConfirmation() {
        assertEquals(Decision.ALLOWED, OwnerReleaseGate.decide(Inputs(false, false, false)))
    }
}
