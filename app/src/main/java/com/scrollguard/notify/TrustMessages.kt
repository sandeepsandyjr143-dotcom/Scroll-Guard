package com.scrollguard.notify

/**
 * Optional privacy and trust messages (default OFF). Each statement is verified against the
 * Personal build: no INTERNET permission in the merged manifest (ManifestPermissionsTest), no
 * account, no ads or analytics SDKs, Accessibility used only for the foreground package
 * (BlockerAccessibilityService), local data deletable from Settings › Clear local data.
 * Keep this list factual: if any of those facts changes, change or remove the message.
 */
object TrustMessages {
    val ALL = listOf(
        "MinuteMine works fully offline. It has no internet permission, so your rules and history stay on this phone.",
        "No account, no ads, no analytics. MinuteMine does not send your usage anywhere.",
        "MinuteMine uses Accessibility only to see which app is in front. It does not read your messages, passwords or what you type.",
        "Your usage history is stored only on this phone. You can delete it at any time in Settings › Clear local data.",
        "Free time, limits and cooldowns are measured on this phone from real screen-on use, not estimated."
    )
}
