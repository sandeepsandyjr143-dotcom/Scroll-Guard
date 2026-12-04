package com.scrollguard.engine

/**
 * Monotonic per-episode latency trace for the blocking path (DEC04 P0, "one-second gap").
 *
 * An *episode* starts when a pass first finds a restricted package visible without a blocking
 * surface, and ends when every surface for it is removed. Each stage is stamped once, with the
 * caller's monotonic clock (SystemClock.uptimeMillis on device, the same base as
 * AccessibilityEvent.getEventTime(), so platform delivery delay and MinuteMine's own processing
 * are separable):
 *
 *  ANDROID_EVENT     – event time stamped by the platform (event.eventTime), when the pass was
 *                      triggered by an accessibility event; absent for tick / burst passes.
 *  EVENT_RECEIVED    – onAccessibilityEvent / tick / burst pass started in MinuteMine.
 *  RESTRICTED_DETECTED – window list enumerated; restricted window identified.
 *  POLICY_EVALUATED  – WindowPlanner plan computed (all decisions made).
 *  BLOCK_REQUESTED   – overlay add / BlockActivity start issued.
 *  SURFACE_ATTACHED  – WindowManager.addView returned for the cover overlay.
 *  FIRST_OPAQUE_FRAME – the cover overlay's first frame was committed.
 *  FULL_UI_RENDERED  – BlockActivity's first frame was committed.
 *  REMOVED           – last surface for the episode removed.
 *
 * Pure JVM and allocation-light; the Android side only feeds it timestamps.
 */
class EnforcementTrace(private val capacity: Int = 256) {

    enum class Stage {
        ANDROID_EVENT, EVENT_RECEIVED, RESTRICTED_DETECTED, POLICY_EVALUATED, BLOCK_REQUESTED,
        SURFACE_ATTACHED, FIRST_OPAQUE_FRAME, FULL_UI_RENDERED, REMOVED
    }

    class Episode(val id: Long, val pkg: String) {
        val stamps = LongArray(Stage.values().size) { -1L }
        fun at(s: Stage): Long? = stamps[s.ordinal].takeIf { it >= 0 }
        /** [to] − [from] in ms, or null if either stage is missing or out of order. */
        fun delta(from: Stage, to: Stage): Long? {
            val a = at(from) ?: return null
            val b = at(to) ?: return null
            return (b - a).takeIf { it >= 0 }
        }
        val closed: Boolean get() = at(Stage.REMOVED) != null
    }

    data class Stats(val count: Int, val medianMs: Long, val p95Ms: Long, val maxMs: Long) {
        override fun toString() = "n=$count median=${medianMs}ms p95=${p95Ms}ms max=${maxMs}ms"
    }

    private var nextId = 1L
    private val open = LinkedHashMap<String, Episode>()
    private val done = ArrayDeque<Episode>()

    @Synchronized fun isOpen(pkg: String): Boolean = open.containsKey(pkg)

    @Synchronized fun openPackages(): List<String> = open.keys.toList()

    /** Opens an episode for [pkg] if none is open; returns it either way. */
    @Synchronized
    fun begin(pkg: String, passStartMs: Long, androidEventMs: Long?): Episode =
        open.getOrPut(pkg) {
            Episode(nextId++, pkg).also { e ->
                e.stamps[Stage.EVENT_RECEIVED.ordinal] = passStartMs
                if (androidEventMs != null && androidEventMs in 1..passStartMs) {
                    e.stamps[Stage.ANDROID_EVENT.ordinal] = androidEventMs
                }
            }
        }

    /** Stamps [stage] for the open episode of [pkg] the first time only. */
    @Synchronized
    fun mark(pkg: String, stage: Stage, atMs: Long) {
        val e = open[pkg] ?: return
        if (e.stamps[stage.ordinal] < 0) e.stamps[stage.ordinal] = atMs
    }

    /** Closes the episode of [pkg]; returns it so the caller can log it. */
    @Synchronized
    fun end(pkg: String, atMs: Long): Episode? {
        val e = open.remove(pkg) ?: return null
        e.stamps[Stage.REMOVED.ordinal] = atMs
        done.addLast(e)
        while (done.size > capacity) done.removeFirst()
        return e
    }

    @Synchronized fun completed(): List<Episode> = done.toList()

    /** Latency statistics of [to] − [from] over completed episodes that have both stamps. */
    @Synchronized
    fun stats(from: Stage, to: Stage): Stats? = statsOf(done.mapNotNull { it.delta(from, to) })

    companion object {
        /** Nearest-rank percentiles over [samples]; null when empty. */
        fun statsOf(samples: List<Long>): Stats? {
            if (samples.isEmpty()) return null
            val s = samples.sorted()
            fun rank(p: Double): Long = s[(Math.ceil(p * s.size).toInt() - 1).coerceIn(0, s.size - 1)]
            return Stats(s.size, rank(0.50), rank(0.95), s.last())
        }

        fun format(e: Episode): String {
            val base = e.at(Stage.EVENT_RECEIVED) ?: return "#${e.id} ${e.pkg} (no start)"
            val parts = Stage.values().filter { it != Stage.EVENT_RECEIVED }.mapNotNull { s ->
                e.at(s)?.let { "${s.name.lowercase()}=${it - base}" }
            }
            return "#${e.id} ${e.pkg} " + parts.joinToString(" ")
        }
    }
}
