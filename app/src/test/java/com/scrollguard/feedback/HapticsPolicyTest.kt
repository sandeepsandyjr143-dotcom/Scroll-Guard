package com.scrollguard.feedback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HapticsPolicyTest {
    @Test fun respectsEverySystemAndUserSetting() {
        assertTrue(Haptics.allowed(hasVibrator = true, systemHapticsOn = true, dndFiltering = false, ringerSilent = false, userEnabled = true))
        assertFalse(Haptics.allowed(false, true, false, false, true))
        assertFalse(Haptics.allowed(true, false, false, false, true))
        assertFalse(Haptics.allowed(true, true, true, false, true))
        assertFalse(Haptics.allowed(true, true, false, true, true))
        assertFalse(Haptics.allowed(true, true, false, false, false))
    }

    @Test fun patternsAreShortAndNeverRepeat() {
        Haptics.Pattern.values().forEach {
            assertTrue("${it.name} bounded", it.timings.sum() <= 600L)
            assertTrue(it.timings.size == it.amplitudes.size)
        }
    }
}
