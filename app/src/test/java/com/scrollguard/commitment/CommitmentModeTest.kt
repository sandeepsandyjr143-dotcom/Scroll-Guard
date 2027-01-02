package com.scrollguard.commitment

import com.scrollguard.commitment.CommitmentSettings.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Voluntary verification modes (Settings): default OFF, legacy flag migration, safe turn-off. */
class CommitmentModeTest {

    /** Owner's 1.0 brief §6 (2027-01-02, supersedes DEC22 "on by default"): nothing stored =
     *  no choice yet = OFF, and the UI must ask before the first rule or Focus session. */
    @Test fun freshInstallIsNotSilentlyEnrolled() {
        assertEquals(Mode.OFF, CommitmentSettings.resolveMode(null, legacyEnabled = false, legacyPresent = false))
        assertFalse(CommitmentSettings.hasExplicitChoice(modeStored = false, legacyStored = false))
        assertTrue(CommitmentSettings.hasExplicitChoice(modeStored = true, legacyStored = false))
        assertTrue(CommitmentSettings.hasExplicitChoice(modeStored = false, legacyStored = true))
    }

    /** Upgrade: an install onboarded under the old default keeps the arithmetic challenge it had,
     *  recorded explicitly, exactly once; fresh installs and explicit choices are left alone. */
    @Test fun upgradeKeepsExistingUsersProtectedOnce() {
        assertEquals(Mode.ARITHMETIC, CommitmentSettings.upgradeMode(alreadyChecked = false, hasChoice = false, onboardedBefore = true))
        assertEquals(null, CommitmentSettings.upgradeMode(alreadyChecked = false, hasChoice = false, onboardedBefore = false))
        assertEquals(null, CommitmentSettings.upgradeMode(alreadyChecked = false, hasChoice = true, onboardedBefore = true))
        assertEquals(null, CommitmentSettings.upgradeMode(alreadyChecked = true, hasChoice = false, onboardedBefore = true))
    }

    @Test fun choicePromptOffersAllThreeOptionsOnce() {
        assertEquals(Mode.values().toSet(), CommitmentChoicePrompt.OPTIONS.toSet())
        assertEquals(Mode.values().size, CommitmentChoicePrompt.OPTIONS.size)
    }

    /** An earlier explicit "off" (legacy flag stored as false) is respected. */
    @Test fun storedLegacyOffStaysOff() {
        assertEquals(Mode.OFF, CommitmentSettings.resolveMode(null, legacyEnabled = false, legacyPresent = true))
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
