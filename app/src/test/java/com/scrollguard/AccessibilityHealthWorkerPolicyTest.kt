package com.scrollguard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Battery: the 15-minute watchdog only stays scheduled when something is configured to enforce. */
class AccessibilityHealthWorkerPolicyTest {
    @Test fun idleInstallStopsWatching() {
        assertFalse(AccessibilityHealthWorker.shouldWatch(sessionRunning = false, paired = false, personalRulesExist = false))
    }

    @Test fun anyEnforcementSourceKeepsWatching() {
        assertTrue(AccessibilityHealthWorker.shouldWatch(sessionRunning = true, paired = false, personalRulesExist = false))
        assertTrue(AccessibilityHealthWorker.shouldWatch(sessionRunning = false, paired = true, personalRulesExist = false))
        assertTrue(AccessibilityHealthWorker.shouldWatch(sessionRunning = false, paired = false, personalRulesExist = true))
    }
}
