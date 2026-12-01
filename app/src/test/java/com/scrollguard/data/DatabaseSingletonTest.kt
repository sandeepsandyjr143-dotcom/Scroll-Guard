package com.scrollguard.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Concurrent first calls must all get the same Room instance (one invalidation tracker). */
@RunWith(RobolectricTestRunner::class)
class DatabaseSingletonTest {
    @Test
    fun concurrentFirstAccessYieldsOneInstance() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val start = CountDownLatch(1)
        val done = CountDownLatch(16)
        val seen = Collections.synchronizedSet(HashSet<Int>())
        repeat(16) {
            Thread {
                start.await()
                seen += System.identityHashCode(ScrollGuardDatabase.getDatabase(ctx))
                done.countDown()
            }.start()
        }
        start.countDown()
        done.await(30, TimeUnit.SECONDS)
        assertEquals(1, seen.size)
    }
}
