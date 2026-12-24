package com.scrollguard.engine

/**
 * Stable window → package identity for the accessibility window list (pure JVM, main thread).
 *
 * Device finding (POCO F6, HyperOS, 2026-12-24 owner recordings): `AccessibilityWindowInfo.root`
 * is intermittently null for a restricted app's window — transiently during transitions and
 * persistently for some windows (e.g. Dual App clones running in another user, where content
 * retrieval is refused while events are still delivered). The old resolution used the root's
 * package, falling back to the *event's* package only for the active window. On every 1 s tick
 * pass (no event) the window's package became null, the window got no cover, and the fallback
 * path removed every overlay: the Sleep cover flickered and exposed WhatsApp, and Instagram stayed
 * fully usable during an active cooldown.
 *
 * Identity now comes from three sources, in order:
 *  1. the window's root node package, when retrievable;
 *  2. the package learned for that window id — from an earlier root read or from a
 *     TYPE_WINDOW_STATE_CHANGED event whose `windowId` names the window. A window id is unique for
 *     the window's lifetime, so this mapping can never be attributed to a different window;
 *  3. for the active/focused app window only, the package of the latest state-change event.
 * Ids that leave the window list are forgotten in the same pass ([retain]), so nothing outlives
 * the window it describes.
 */
class WindowIdentity {
    private val byId = HashMap<Int, String>()

    /** Package of the latest TYPE_WINDOW_STATE_CHANGED event (any window), or null. */
    var lastStatePackage: String? = null
        private set

    /** A state-change event: [windowId] < 0 when the platform did not report one. */
    fun onStateChanged(windowId: Int, pkg: String?) {
        if (pkg.isNullOrEmpty()) return
        lastStatePackage = pkg
        if (windowId >= 0) byId[windowId] = pkg
    }

    /** Resolves one application window's package for this pass, learning from a root read. */
    fun resolve(windowId: Int, rootPkg: String?, activeOrFocused: Boolean, activePkg: String?): String? {
        if (!rootPkg.isNullOrEmpty()) {
            byId[windowId] = rootPkg
            return rootPkg
        }
        byId[windowId]?.let { return it }
        if (activeOrFocused) {
            val fallback = activePkg?.takeIf { it.isNotEmpty() } ?: lastStatePackage
            if (!fallback.isNullOrEmpty()) return fallback
        }
        return null
    }

    /** Forgets every window id not in [liveIds] (call once per pass with the full window list). */
    fun retain(liveIds: Set<Int>) {
        byId.keys.retainAll(liveIds)
    }

    fun known(windowId: Int): String? = byId[windowId]

    fun clear() {
        byId.clear()
        lastStatePackage = null
    }
}
