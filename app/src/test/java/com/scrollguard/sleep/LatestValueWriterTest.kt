package com.scrollguard.sleep

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Hardening brief §12: Sleep wallet persistence off the main thread, serialized, checked. */
class LatestValueWriterTest {
    @Test fun olderStateNeverOverwritesNewerAndWritesAreCoalesced() {
        val gate = CountDownLatch(1)
        val started = CountDownLatch(1)
        val written = ArrayList<Int>()
        val exec = Executors.newSingleThreadExecutor()
        val w = LatestValueWriter<Int>(exec, { v ->
            if (v == 1) { started.countDown(); gate.await(2, TimeUnit.SECONDS) }
            synchronized(written) { written += v }; true
        })
        w.submit(1)
        assertTrue(started.await(2, TimeUnit.SECONDS)) // 1 is now being written
        (2..50).forEach { w.submit(it) } // arrive while 1 is being written
        gate.countDown()
        assertTrue(w.flush())
        assertEquals("first, then only the newest", listOf(1, 50), written)
        assertTrue(w.isDurable)
        exec.shutdown()
    }

    @Test fun failedWriteIsReportedAndRetriedNotSwallowed() {
        var fail = true
        val disk = ArrayList<String>()
        val w = LatestValueWriter<String>(Runnable::run, { v -> if (fail) false else { disk += v; true } })
        w.submit("wallet=10")
        assertTrue("failure visible", w.lastWriteFailed)
        assertFalse("not durable", w.isDurable)
        assertFalse(w.flush(200))
        fail = false
        assertTrue("retried on flush", w.flush())
        assertEquals(listOf("wallet=10"), disk)
        assertFalse(w.lastWriteFailed)
    }

    @Test fun exceptionsCountAsFailures() {
        val errors = ArrayList<Throwable>()
        val w = LatestValueWriter<String>(Runnable::run, { throw IllegalStateException("disk full") }, { errors += it })
        w.submit("x")
        assertTrue(w.lastWriteFailed)
        assertEquals(1, errors.size)
    }

    @Test fun discardDropsUnwrittenStateForDeletion() {
        val disk = ArrayList<String>()
        var fail = true
        val w = LatestValueWriter<String>(Runnable::run, { v -> if (fail) false else { disk += v; true } })
        w.submit("old night")
        w.discardPending()
        fail = false
        w.flush()
        assertTrue("deleted state is not written back", disk.isEmpty())
    }
}
