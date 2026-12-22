package com.scrollguard.parental

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.scrollguard.ParentalControlState
import com.scrollguard.engine.android.CoreScope
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Event-driven child → parent status reports for Remote (and authorized Hybrid) families
 * (DEC22 P0 §3). Previously status only went up on the ~15 min SyncWorker, so the parent's
 * dashboard showed assumed state for up to a quarter of an hour after a policy change.
 *
 * Reports are pushed after: a policy was applied (acknowledgement of the applied version), an
 * allowance was exhausted, the service health changed (urgent, short throttle); and while
 * restricted apps are in use, at most once a minute (never per second). [SyncEngine.pushStatus]
 * is itself change-based, so an unchanged payload costs nothing. Nearby-only families never
 * reach Firebase from here: [FirebaseGate.remoteAllowed] is checked first.
 */
object ChildStatusReporter {
    private const val TAG = "ChildStatusReporter"
    internal const val ROUTINE_MIN_GAP_MS = 60_000L
    internal const val URGENT_MIN_GAP_MS = 3_000L

    @Volatile private var lastPushElapsed = -1L
    private val inFlight = AtomicBoolean(false)
    @Volatile private var urgentQueued = false

    /** Pure, unit-tested: whether a report may go now. */
    fun due(urgent: Boolean, nowElapsed: Long, lastElapsed: Long): Boolean =
        lastElapsed < 0 || nowElapsed - lastElapsed >= if (urgent) URGENT_MIN_GAP_MS else ROUTINE_MIN_GAP_MS

    /**
     * @param allowInit start Firebase if this process has not yet (cold-start health worker only).
     *   The enforcement hot path never starts Firebase; the live listener already has in Remote.
     */
    fun request(context: Context, urgent: Boolean, allowInit: Boolean = false) {
        if (!ParentalControlState.isPaired || ParentalControlState.role != "child") return
        val app = context.applicationContext
        if (!FirebaseGate.remoteAllowed(app)) return
        if (!allowInit && !FirebaseGate.isInitialized(app)) return
        if (!due(urgent, SystemClock.elapsedRealtime(), lastPushElapsed)) {
            if (urgent) urgentQueued = true
            return
        }
        if (!inFlight.compareAndSet(false, true)) { if (urgent) urgentQueued = true; return }
        lastPushElapsed = SystemClock.elapsedRealtime()
        CoreScope.io.launch {
            try {
                val r = SyncEngine(app).pushStatus()
                SyncHealth.record(app, mapOf(SyncHealth.Op.PUSH_STATUS to r.isSuccess))
                if (r.isFailure) Log.w(TAG, "Status report failed; SyncWorker retries", r.exceptionOrNull())
            } finally {
                inFlight.set(false)
                if (urgentQueued) {
                    urgentQueued = false
                    kotlinx.coroutines.delay(URGENT_MIN_GAP_MS)
                    request(app, urgent = true, allowInit = allowInit)
                }
            }
        }
    }
}
