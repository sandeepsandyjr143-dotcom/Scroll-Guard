package com.scrollguard.engine

/**
 * Pure (JVM-only) enforcement planner for one accessibility pass. Given the on-screen windows,
 * it decides exactly which restricted windows must be covered and whether the full-screen block
 * screen is needed — one authoritative decision per package per pass, consumed by every blocker
 * presentation (full-screen BlockActivity and per-window overlays).
 *
 * Device findings this replaces (Recent Apps / floating-window bypass, HyperOS):
 *  - Floating (freeform) windows overlap the full-screen app behind them, so the old
 *    "non-intersecting bounds = multi-window" test said "single window" and only the active
 *    window was checked: a floating YouTube kept playing once focus moved to the launcher.
 *  - Re-entering a task from Recents relied on startActivity(BlockActivity) alone; Android defers
 *    background activity starts for a few seconds after Home/Recents, leaving the restricted
 *    content usable for ~4 s. Every visible restricted window is now covered by an overlay in the
 *    same pass (no activity start involved); BlockActivity follows for the full-screen case and
 *    the overlay is dropped as soon as the block screen hides the window.
 *  - Overlays keyed by bounds survived on stale enumerations; plans are recomputed from scratch
 *    every pass and keyed by window id, so nothing outlives the window it covers.
 */
object WindowPlanner {

    data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width: Int get() = right - left
        val height: Int get() = bottom - top
        val area: Long get() = if (isEmpty) 0L else width.toLong() * height.toLong()
        val isEmpty: Boolean get() = right <= left || bottom <= top
        fun intersects(o: Box) = left < o.right && o.left < right && top < o.bottom && o.top < bottom
    }

    data class Window(
        val id: Int,
        /** Package owning the window's content, or null when the root node is unavailable. */
        val pkg: String?,
        val bounds: Box,
        /** Higher = closer to the user. */
        val layer: Int,
        /** AccessibilityWindowInfo.TYPE_APPLICATION — only these hide windows beneath them. */
        val isApplication: Boolean,
        val pip: Boolean = false
    )

    /**
     * A restricted window to cover. [fragments] are its visible parts only, so a covering overlay
     * never hides an unrelated window stacked above it (e.g. a floating calculator over YouTube).
     */
    data class Cover(
        val windowId: Int,
        val pkg: String,
        val bounds: Box,
        val fragments: List<Box>,
        val decision: PolicyDecision.Blocked,
        /** Kept only until the block screen that now hides this window has drawn its first frame. */
        val handoff: Boolean = false
    ) {
        /** The fragment that carries the message/countdown/Go-home controls. */
        val primary: Box get() = fragments.maxByOrNull { it.area } ?: bounds
    }

    data class Plan(
        /** Every visible restricted window: covered immediately by an overlay. */
        val covers: List<Cover>,
        /** Set when the top visible app window is a restricted full-screen app: show BlockActivity. */
        val fullScreen: PolicyDecision.Blocked?,
        /** Visible app packages in z-order (diagnostics). */
        val visiblePackages: List<String>
    )

    /** Fraction of the screen (each axis) a window must span to count as full screen. */
    private const val FULL_SCREEN_RATIO = 0.85
    /** Visible slivers smaller than this share of the window (shadows, rounding) are ignored. */
    private const val MIN_VISIBLE_FRACTION = 0.02

    /**
     * @param holdForHandoff packages whose BlockActivity was requested but has not drawn yet. A
     *   restricted window of such a package that is hidden *only because our own block screen's
     *   window is now above it* keeps its cover: the block window is listed as soon as it is added,
     *   before its first frame, and dropping the cover then exposed the app for a frame or more.
     *   A window hidden by anything else (user went Home, launcher, another app) is never held,
     *   so a held cover can never sit over the launcher or wallpaper.
     */
    fun plan(
        windows: List<Window>,
        screen: Box,
        ownPackage: String,
        decide: (String) -> PolicyDecision,
        holdForHandoff: Set<String> = emptySet()
    ): Plan {
        val decisions = HashMap<String, PolicyDecision>()
        fun decisionFor(pkg: String) = decisions.getOrPut(pkg) { decide(pkg) }

        val coverers = ArrayList<Box>()
        val ownAbove = ArrayList<Box>()
        val covers = ArrayList<Cover>()
        val visible = ArrayList<String>()
        var topVisibleSeen = false
        var fullScreen: PolicyDecision.Blocked? = null

        for (w in windows.filter { it.isApplication }.sortedByDescending { it.layer }) {
            if (w.bounds.isEmpty) continue
            val fragments = visibleFragments(w.bounds, coverers)
            val visibleArea = fragments.sumOf { it.area }
            coverers += w.bounds
            if (visibleArea <= 0L || visibleArea < w.bounds.area * MIN_VISIBLE_FRACTION) {
                val pkg = w.pkg
                if (pkg != null && pkg != ownPackage && pkg in holdForHandoff &&
                    visibleFragments(w.bounds, ownAbove).sumOf { it.area } < w.bounds.area * MIN_VISIBLE_FRACTION
                ) {
                    (decisionFor(pkg) as? PolicyDecision.Blocked)?.let { d ->
                        covers += Cover(w.id, pkg, w.bounds, listOf(w.bounds), d, handoff = true)
                    }
                }
                continue
            }
            if (w.pkg == ownPackage) ownAbove += w.bounds

            val isTop = !topVisibleSeen
            topVisibleSeen = true
            val pkg = w.pkg ?: continue
            visible += pkg
            if (pkg == ownPackage) continue // our own block screen is already in front of it

            val d = decisionFor(pkg) as? PolicyDecision.Blocked ?: continue
            covers += Cover(w.id, pkg, w.bounds, fragments, d)
            if (isTop && !w.pip && isFullScreen(w.bounds, screen)) fullScreen = d
        }
        return Plan(covers, fullScreen, visible)
    }

    fun isFullScreen(b: Box, screen: Box): Boolean =
        !screen.isEmpty &&
            b.width >= screen.width * FULL_SCREEN_RATIO &&
            b.height >= screen.height * FULL_SCREEN_RATIO

    /** The parts of [target] not hidden by any rectangle in [above] (non-overlapping). */
    fun visibleFragments(target: Box, above: List<Box>): List<Box> {
        var fragments = listOf(target)
        for (c in above) {
            if (fragments.isEmpty()) break
            fragments = fragments.flatMap { subtract(it, c) }
        }
        return fragments
    }

    fun visibleArea(target: Box, above: List<Box>): Long = visibleFragments(target, above).sumOf { it.area }

    /** [a] minus [b] as up to four non-overlapping rectangles. */
    private fun subtract(a: Box, b: Box): List<Box> {
        if (!a.intersects(b)) return listOf(a)
        val out = ArrayList<Box>(4)
        if (b.top > a.top) out += Box(a.left, a.top, a.right, b.top)
        if (b.bottom < a.bottom) out += Box(a.left, b.bottom, a.right, a.bottom)
        val midTop = maxOf(a.top, b.top)
        val midBottom = minOf(a.bottom, b.bottom)
        if (b.left > a.left) out += Box(a.left, midTop, b.left, midBottom)
        if (b.right < a.right) out += Box(b.right, midTop, a.right, midBottom)
        return out.filterNot { it.isEmpty }
    }
}
