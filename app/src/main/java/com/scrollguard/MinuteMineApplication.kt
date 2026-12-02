package com.scrollguard

import android.app.Application
import com.scrollguard.ui.theme.ThemeManager

class MinuteMineApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        ThemeManager.applySavedTheme(this)
    }
}
