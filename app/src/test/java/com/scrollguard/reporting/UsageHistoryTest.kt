package com.scrollguard.reporting

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageHistoryTest {
    @Test fun mergeKeepsLargerValueAndPrunesOldDays() {
        var h = UsageHistory.merge(emptyMap(), 100, mapOf("a.b" to 50L), today = 100)
        h = UsageHistory.merge(h, 100, mapOf("a.b" to 30L, "c.d" to 5L), today = 100)
        assertEquals(50L, h[100]!!["a.b"])
        assertEquals(5L, h[100]!!["c.d"])
        h = UsageHistory.merge(h, 107, mapOf("a.b" to 1L), today = 107)
        assertTrue(100L !in h.keys)
    }

    @Test fun roundTripsAndRejectsMalformedInput() {
        val h = mapOf(10L to mapOf("com.x_y" to 7L, "a.b" to 0L), 11L to emptyMap())
        assertEquals(h, UsageHistory.decode(UsageHistory.encode(h)))
        val bad = UsageHistory.decode("x:1=2;12:a/b=3,ok.pkg=-1,good.pkg=4;13:;14")
        assertEquals(mapOf("good.pkg" to 4L), bad[12])
        assertTrue(bad[13]!!.isEmpty())
        assertTrue("malformed day without separator is skipped", 14L !in bad.keys)
    }
}
