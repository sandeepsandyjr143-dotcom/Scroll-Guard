package com.scrollguard.sleep

import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

/**
 * Writes the latest submitted value off the caller's thread, one write at a time.
 *
 * - [submit] never blocks: the caller (the accessibility main thread, ~1 s ticks) only records the
 *   value; [write] runs on [executor].
 * - Writes are serialized and coalesced: if several values arrive while one is being written,
 *   only the newest is written next, so an older state can never overwrite a newer one.
 * - [write] returns whether the value is durable (SharedPreferences.commit()). A failed write is
 *   not reported as success: [lastWriteFailed] is set and the value stays pending; it is retried
 *   with the next [submit] or [flush], unless a newer value has replaced it.
 * - [discardPending] drops anything not yet written (data deletion).
 */
class LatestValueWriter<T>(
    private val executor: Executor,
    private val write: (T) -> Boolean,
    private val onError: (Throwable) -> Unit = {}
) {
    private val lock = Object()
    private var pending: Pair<Long, T>? = null
    private var version = 0L
    private var running = false

    /** Version of the newest value known to be durable (0 = none yet). */
    @Volatile var writtenVersion = 0L
        private set
    @Volatile var lastWriteFailed = false
        private set

    /** Records [value] as the newest state and schedules its write. Returns its version. */
    fun submit(value: T): Long = synchronized(lock) {
        version++
        pending = version to value
        scheduleLocked()
        version
    }

    /** Whether every submitted value has been written. */
    val isDurable: Boolean get() = synchronized(lock) { pending == null && !running && !lastWriteFailed }

    fun discardPending() = synchronized(lock) { pending = null }

    /**
     * Writes anything pending on the calling thread's behalf and waits until the writer is idle,
     * up to [timeoutMs]. Returns whether everything submitted so far is durable.
     */
    fun flush(timeoutMs: Long = 2_000L): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        synchronized(lock) {
            scheduleLocked()
            while ((running || pending != null) && !lastWriteFailedForPendingLocked()) {
                val left = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
                if (left <= 0) return false
                lock.wait(left)
            }
            return pending == null && !running && !lastWriteFailed
        }
    }

    private fun lastWriteFailedForPendingLocked(): Boolean = lastWriteFailed && !running

    private fun scheduleLocked() {
        if (running || pending == null) return
        running = true
        executor.execute(::drain)
    }

    private fun drain() {
        while (true) {
            val (v, value) = synchronized(lock) {
                val p = pending
                if (p == null) { running = false; lock.notifyAll(); return }
                pending = null
                p
            }
            val ok = try { write(value) } catch (t: Throwable) { onError(t); false }
            synchronized(lock) {
                if (ok) {
                    if (v > writtenVersion) writtenVersion = v
                    lastWriteFailed = false
                } else {
                    lastWriteFailed = true
                    if (pending == null) pending = v to value // retried by the next submit/flush
                    running = false
                    lock.notifyAll()
                    return
                }
            }
        }
    }
}
