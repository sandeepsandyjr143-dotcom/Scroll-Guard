package com.scrollguard.ui.rules

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MinuteDurationTest {
    @Test fun formatsNaturally() {
        assertEquals("1m", MinuteDuration.format(1))
        assertEquals("7m", MinuteDuration.format(7))
        assertEquals("47m", MinuteDuration.format(47))
        assertEquals("1h", MinuteDuration.format(60))
        assertEquals("1h 13m", MinuteDuration.format(73))
        assertEquals("2h 59m", MinuteDuration.format(179))
        assertEquals("3h", MinuteDuration.format(180))
    }

    @Test fun everyWholeMinuteFrom1To180IsValid() {
        for (m in 1..180) assertEquals(m, MinuteDuration.parse(m.toString()))
    }

    @Test fun rejectsOutOfRangeAndGarbage() {
        assertNull(MinuteDuration.parse("0"))
        assertNull(MinuteDuration.parse("181"))
        assertNull(MinuteDuration.parse("-5"))
        assertNull(MinuteDuration.parse("1.5"))
        assertNull(MinuteDuration.parse("abc"))
        assertNull(MinuteDuration.parse(""))
        assertNull(MinuteDuration.parse(null))
    }

    @Test fun legacyLongerRulesAreNotTruncated() {
        assertEquals(240, MinuteDuration.ceilingFor(240))
        assertEquals(240, MinuteDuration.parse("240", MinuteDuration.ceilingFor(240)))
        assertEquals(180, MinuteDuration.ceilingFor(30))
        assertEquals(180, MinuteDuration.clamp(500))
        assertEquals(1, MinuteDuration.clamp(0))
    }
}
