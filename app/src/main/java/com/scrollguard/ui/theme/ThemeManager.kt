package com.scrollguard.ui.theme

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate

/**
 * Persists and applies MinuteMine's appearance preference (System default, Light, or Dark).
 */
object ThemeManager {

    private const val PREFS_NAME = "minutemine_ui_prefs"
    private const val KEY_THEME_MODE = "theme_mode"

    enum class ThemeMode(val value: Int, val nightMode: Int) {
        SYSTEM(0, AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM),
        LIGHT(1, AppCompatDelegate.MODE_NIGHT_NO),
        DARK(2, AppCompatDelegate.MODE_NIGHT_YES);

        companion object {
            fun fromValue(value: Int): ThemeMode =
                entries.firstOrNull { it.value == value } ?: SYSTEM
        }
    }

    fun getSavedMode(context: Context): ThemeMode {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return ThemeMode.fromValue(prefs.getInt(KEY_THEME_MODE, ThemeMode.SYSTEM.value))
    }

    fun setMode(context: Context, mode: ThemeMode) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_THEME_MODE, mode.value)
            .apply()
        AppCompatDelegate.setDefaultNightMode(mode.nightMode)
    }

    fun applySavedTheme(context: Context) {
        AppCompatDelegate.setDefaultNightMode(getSavedMode(context).nightMode)
    }
}
