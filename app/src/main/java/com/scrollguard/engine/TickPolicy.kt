package com.scrollguard.engine

/**
 * Battery (DEC22 item 8): whether the accessibility service's accounting tick must run every
 * second. It must while anything visible can change state within seconds — a tracked app (personal
 * or parent rule) in front, a running focus session, a block cover or block-screen handoff, or
 * MinuteMine's own countdown UI. Otherwise only a slow heartbeat is needed: untracked apps are
 * never credited, and every window change triggers an immediate enforcement pass anyway.
 * Unknown foreground (null) is treated as "needs fast" — never trade enforcement for battery.
 */
object TickPolicy {
    fun needsFastTick(
        foreground: String?,
        ownPackage: String,
        coversShowing: Boolean,
        focusSessionRunning: Boolean,
        tracked: (String) -> Boolean
    ): Boolean = coversShowing || focusSessionRunning || foreground == null ||
        foreground == ownPackage || tracked(foreground)
}
