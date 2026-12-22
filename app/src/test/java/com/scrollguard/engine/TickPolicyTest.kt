package com.scrollguard.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TickPolicyTest {
    private val tracked = setOf("com.instagram.android")
    private fun fast(fg: String?, covers: Boolean = false, session: Boolean = false) =
        TickPolicy.needsFastTick(fg, "com.scrollguard", covers, session) { it in tracked }

    @Test fun slowOnlyWhenNothingCanChange() {
        assertFalse(fast("com.whatsapp"))
        assertTrue("tracked app in front", fast("com.instagram.android"))
        assertTrue("block cover showing", fast("com.whatsapp", covers = true))
        assertTrue("focus session running", fast("com.whatsapp", session = true))
        assertTrue("own countdown UI", fast("com.scrollguard"))
        assertTrue("unknown foreground is never slowed", fast(null))
    }
}
