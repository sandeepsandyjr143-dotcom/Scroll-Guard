package com.scrollguard.engine

/**
 * Genuine-reopening state machine (docs/architecture/ONE_MORE_MINUTE.md §2). Pure and deterministic.
 *
 * Android emits many accessibility events for one app opening (window state, content, IME,
 * rotation, activity recreation, our own cover/BlockActivity handoff). Counting events would charge
 * several penalties for one attempt. Instead each package has an *episode*: it starts when the
 * package becomes visible while it was not in an episode, and ends only on a **genuine exit** —
 * the package is no longer visible AND something real (launcher/recents or another app) is.
 *
 * Not exits: our own blocker/cover/challenge in front, System UI (notification shade, keyguard,
 * status bar), an unknown/empty window list, or the screen being off. So the block screen
 * replacing the app, pulling the shade, locking and unlocking, rotating or resizing a split
 * window never produce a second attempt. Episode membership is persisted by the caller
 * ([snapshot]/[restore]) so process recreation cannot replay an attempt either.
 */
class ReopenDetector(private val transient: Set<String>) {

    private val inEpisode = LinkedHashSet<String>()

    /**
     * @param visible packages with a visible application window (WindowPlanner), unordered.
     * @param interactive screen on and unlocked. While false nothing starts or ends.
     * @return packages for which a NEW genuine attempt began in this observation.
     */
    @Synchronized
    fun observe(visible: Set<String>, interactive: Boolean): Set<String> {
        if (!interactive) return emptySet()
        val real = visible.filterTo(HashSet()) { it !in transient }
        if (real.isEmpty()) return emptySet() // only our surfaces / System UI / nothing: no change
        inEpisode.retainAll { it in real }    // genuine exit for everything no longer visible
        val started = real.filterTo(LinkedHashSet()) { it !in inEpisode }
        inEpisode.addAll(started)
        return started
    }

    @Synchronized fun snapshot(): Set<String> = inEpisode.toSet()

    @Synchronized fun restore(saved: Set<String>) { inEpisode.clear(); inEpisode.addAll(saved) }
}
