package com.scrollguard.engine

import com.scrollguard.engine.EnforcementTrace.Stage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EnforcementTraceTest {

    @Test fun stagesStampedOncePerEpisode_platformDelaySeparateFromProcessing() {
        val t = EnforcementTrace()
        t.begin("yt", passStartMs = 1_000, androidEventMs = 960)
        t.mark("yt", Stage.SURFACE_ATTACHED, 1_004)
        t.mark("yt", Stage.SURFACE_ATTACHED, 1_900) // later re-attach must not overwrite
        t.mark("yt", Stage.FIRST_OPAQUE_FRAME, 1_020)
        val e = t.end("yt", 3_000)!!
        assertEquals(40L, e.delta(Stage.ANDROID_EVENT, Stage.EVENT_RECEIVED))
        assertEquals(4L, e.delta(Stage.EVENT_RECEIVED, Stage.SURFACE_ATTACHED))
        assertEquals(20L, e.delta(Stage.EVENT_RECEIVED, Stage.FIRST_OPAQUE_FRAME))
        assertFalse(t.isOpen("yt"))
    }

    @Test fun tickPassHasNoAndroidEventStamp() {
        val t = EnforcementTrace()
        t.begin("yt", 1_000, null)
        assertNull(t.end("yt", 1_100)!!.at(Stage.ANDROID_EVENT))
    }

    @Test fun eventTimeAfterReceiptIsRejected() {
        val t = EnforcementTrace()
        t.begin("yt", 1_000, 1_500)
        assertNull(t.end("yt", 1_100)!!.at(Stage.ANDROID_EVENT))
    }

    @Test fun markWithoutOpenEpisodeIsIgnored() {
        val t = EnforcementTrace()
        t.mark("yt", Stage.FULL_UI_RENDERED, 5)
        assertTrue(t.completed().isEmpty())
    }

    @Test fun nearestRankPercentiles() {
        val s = EnforcementTrace.statsOf((1L..100L).toList())!!
        assertEquals(100, s.count); assertEquals(50L, s.medianMs); assertEquals(95L, s.p95Ms); assertEquals(100L, s.maxMs)
        assertNull(EnforcementTrace.statsOf(emptyList()))
    }

    @Test fun capacityBoundsHistory() {
        val t = EnforcementTrace(capacity = 3)
        repeat(10) { t.begin("p$it", it.toLong(), null); t.end("p$it", it + 1L) }
        assertEquals(3, t.completed().size)
    }
}
