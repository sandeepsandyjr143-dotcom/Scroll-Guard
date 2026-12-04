package com.scrollguard.commitment

import com.scrollguard.commitment.CommitmentSettings.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Voluntary verification modes (Settings): default OFF, legacy flag migration, safe turn-off. */
class CommitmentModeTest {

    @Test fun defaultIsOff() {
        assertEquals(Mode.OFF, CommitmentSettings.resolveMode(null, legacyEnabled = false))
    }

    @Test fun legacyEnabledFlagMeansArithmetic() {
        assertEquals(Mode.ARITHMETIC, CommitmentSettings.resolveMode(null, legacyEnabled = true))
    }

    @Test fun storedModeWinsAndUnknownValuesFallBack() {
        assertEquals(Mode.ACCESSIBLE, CommitmentSettings.resolveMode("ACCESSIBLE", legacyEnabled = false))
        assertEquals(Mode.OFF, CommitmentSettings.resolveMode("OFF", legacyEnabled = true))
        assertEquals(Mode.ARITHMETIC, CommitmentSettings.resolveMode("bogus", legacyEnabled = true))
    }

    @Test fun turningOffIsRefusedWhileACommitmentIsInForce() {
        for (from in listOf(Mode.ARITHMETIC, Mode.ACCESSIBLE)) {
            assertFalse(CommitmentSettings.canChange(from, Mode.OFF, sessionRunning = true, personalBlockActive = false))
            assertFalse(CommitmentSettings.canChange(from, Mode.OFF, sessionRunning = false, personalBlockActive = true))
            assertTrue(CommitmentSettings.canChange(from, Mode.OFF, sessionRunning = false, personalBlockActive = false))
        }
    }

    @Test fun switchingBetweenVerifyingModesOrTurningOnIsAlwaysAllowed() {
        for (busy in listOf(true, false)) {
            assertTrue(CommitmentSettings.canChange(Mode.ARITHMETIC, Mode.ACCESSIBLE, busy, busy))
            assertTrue(CommitmentSettings.canChange(Mode.ACCESSIBLE, Mode.ARITHMETIC, busy, busy))
            assertTrue(CommitmentSettings.canChange(Mode.OFF, Mode.ARITHMETIC, busy, busy))
        }
    }
}
