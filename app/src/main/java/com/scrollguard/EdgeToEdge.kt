package com.scrollguard

import android.app.Activity
import android.graphics.Color
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/**
 * Shared edge-to-edge setup for every Activity in the app.
 *
 * Handles:
 * - Status bar & navigation bar insets (`systemBars()`)
 * - Display cutout / OEM hotspot & camera-notch safe area (`displayCutout()`)
 * - Gesture-navigation bottom strip (`systemGestures().bottom`)
 * - Optional IME keyboard bottom inset (`ime()`)
 * - Immediate inset dispatch via `ViewCompat.requestApplyInsets(rootView)`
 */
fun Activity.applyEdgeToEdge(rootView: View, includeIme: Boolean = false) {
    WindowCompat.setDecorFitsSystemWindows(window, false)
    window.statusBarColor = Color.TRANSPARENT
    window.navigationBarColor = Color.TRANSPARENT
    val initialPadding = Rect4(rootView.paddingLeft, rootView.paddingTop, rootView.paddingRight, rootView.paddingBottom)
    ViewCompat.setOnApplyWindowInsetsListener(rootView) { view, insets ->
        val safeMask = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        val safe = insets.getInsets(safeMask)
        val gestureBottom = insets.getInsets(WindowInsetsCompat.Type.systemGestures()).bottom
        val imeBottom = if (includeIme) insets.getInsets(WindowInsetsCompat.Type.ime()).bottom else 0
        view.setPadding(
            initialPadding.left + safe.left,
            initialPadding.top + safe.top,
            initialPadding.right + safe.right,
            initialPadding.bottom + maxOf(safe.bottom, gestureBottom, imeBottom)
        )
        insets
    }
    ViewCompat.requestApplyInsets(rootView)
}

private data class Rect4(val left: Int, val top: Int, val right: Int, val bottom: Int)
