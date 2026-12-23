package com.scrollguard.ui.promise

import android.content.Context

/**
 * Local-only storage for the user's optional Future Me personal promise.
 * Stored exclusively in private app SharedPreferences on this device.
 * Never transmitted over any network and never shown in ordinary lock-screen notifications.
 */
object PersonalPromiseStore {
    private const val PREFS = "minutemine_personal_promise_local"
    private const val KEY_PROMISE = "promise_text"
    const val MAX_CHARS = 240

    fun get(context: Context): String? {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_PROMISE, null)
            ?.trim()
        return if (raw.isNullOrEmpty()) null else raw
    }

    fun save(context: Context, text: String): Boolean {
        val trimmed = text.trim().take(MAX_CHARS)
        if (trimmed.isEmpty()) return clear(context)
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_PROMISE, trimmed)
            .commit()
    }

    fun clear(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(KEY_PROMISE)
            .commit()
}
