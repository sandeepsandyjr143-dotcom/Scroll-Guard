package com.scrollguard.engine

/** A closed, credited span of genuine foreground use. Non-overlapping across one accountant. */
data class UsageInterval(val packageName: String, val startElapsedMs: Long, val endElapsedMs: Long) {
    val durationMs: Long get() = endElapsedMs - startElapsedMs
}

/**
 * Event-driven foreground accounting.
 *
 * Feed it an [Observation] on every foreground change (accessibility event) and on every tick
 * (≈1 s) with the current screen/keyguard state. Each observation closes the span since the
 * previous one and credits it to the package that was *qualifying* during that span — so:
 *
 *  - closing / switching apps pauses the old package immediately (next observation),
 *  - screen-off and keyguard time is never credited (the package stops qualifying),
 *  - blocked packages are never credited ([isCountable] returns false for them),
 *  - spans are half-open [prev, now) with a strictly increasing cursor, so nothing is counted twice,
 *  - delayed/out-of-order callbacks (timestamp earlier than the cursor) credit nothing and never
 *    move the cursor backwards,
 *  - a gap longer than [maxUnverifiedGapMs] between observations (process frozen, CPU suspended,
 *    a missed screen-off broadcast) is credited only up to that cap: unverifiable time is not
 *    charged to the user.
 *
 * Not thread-safe by itself; the owner serializes calls (main thread).
 */
class ForegroundAccountant(private val maxUnverifiedGapMs: Long = 5_000L) {

    data class Observation(
        val packageName: String?,
        val screenInteractive: Boolean,
        val keyguardLocked: Boolean,
        val atElapsedMs: Long
    )

    private var creditedPackage: String? = null
    private var cursorElapsedMs: Long? = null

    val currentlyCredited: String? get() = creditedPackage

    fun observe(obs: Observation, isCountable: (String) -> Boolean): UsageInterval? {
        val cursor = cursorElapsedMs
        var closed: UsageInterval? = null

        if (cursor != null && obs.atElapsedMs > cursor) {
            val pkg = creditedPackage
            if (pkg != null) {
                val end = minOf(obs.atElapsedMs, cursor + maxUnverifiedGapMs)
                closed = UsageInterval(pkg, cursor, end)
            }
        }
        if (cursor == null || obs.atElapsedMs >= cursor) {
            cursorElapsedMs = obs.atElapsedMs
            creditedPackage = obs.packageName?.takeIf {
                obs.screenInteractive && !obs.keyguardLocked && isCountable(it)
            }
        }
        return closed?.takeIf { it.durationMs > 0 }
    }

    /** Stop crediting (service shutting down). Returns the final open span, if any. */
    fun close(atElapsedMs: Long): UsageInterval? {
        val interval = observe(Observation(null, false, true, atElapsedMs)) { false }
        cursorElapsedMs = null
        return interval
    }
}

/**
 * Rebuilds foreground intervals from platform usage events (UsageStatsManager) for a window in
 * which the live accountant was not running (process dead / service unbound). Pure so it can be
 * tested without Android; the Android layer maps UsageEvents.Event types to [Kind].
 */
object UsageEventReconciler {
    enum class Kind { RESUMED, PAUSED, SCREEN_INTERACTIVE, SCREEN_NON_INTERACTIVE, KEYGUARD_SHOWN, KEYGUARD_HIDDEN }

    data class Event(val packageName: String?, val kind: Kind, val atWallMs: Long)

    /**
     * Start of the window whose recovered use may be credited now: never before the start of the
     * current local day ([startOfTodayWallMs]). Use before it belongs to days whose counters have
     * already reset. Events before this point are still replayed for state (which app was open).
     */
    fun creditableFrom(lastAccountedWallMs: Long, startOfTodayWallMs: Long): Long = maxOf(lastAccountedWallMs, startOfTodayWallMs)

    /** Foreground spans (wall ms, clipped to [fromWallMs, toWallMs)) per package, screen on and unlocked only. */
    fun intervals(
        events: List<Event>,
        fromWallMs: Long,
        toWallMs: Long,
        initiallyInteractive: Boolean = true
    ): Map<String, Long> {
        if (toWallMs <= fromWallMs) return emptyMap()
        val totals = HashMap<String, Long>()
        var resumed: String? = null
        var interactive = initiallyInteractive
        var keyguard = false
        var spanStart: Long? = null
        var spanPkg: String? = null

        fun closeSpan(at: Long) {
            val pkg = spanPkg; val start = spanStart
            if (pkg != null && start != null) {
                val s = maxOf(start, fromWallMs); val e = minOf(at, toWallMs)
                if (e > s) totals[pkg] = (totals[pkg] ?: 0L) + (e - s)
            }
            spanPkg = null; spanStart = null
        }
        fun reopen(at: Long) {
            if (resumed != null && interactive && !keyguard) { spanPkg = resumed; spanStart = at }
        }

        for (ev in events.sortedBy { it.atWallMs }) {
            if (ev.atWallMs >= toWallMs) break
            closeSpan(ev.atWallMs)
            when (ev.kind) {
                Kind.RESUMED -> resumed = ev.packageName
                Kind.PAUSED -> if (ev.packageName == resumed) resumed = null
                Kind.SCREEN_INTERACTIVE -> interactive = true
                Kind.SCREEN_NON_INTERACTIVE -> interactive = false
                Kind.KEYGUARD_SHOWN -> keyguard = true
                Kind.KEYGUARD_HIDDEN -> keyguard = false
            }
            reopen(ev.atWallMs)
        }
        closeSpan(toWallMs)
        return totals
    }
}
