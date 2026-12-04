package com.scrollguard

import android.app.Application
import com.scrollguard.ui.theme.ThemeManager

class MinuteMineApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // No Firebase initialization here: FirebaseInitProvider is removed and Firebase starts lazily
        // only on a Remote Family path (DEC04 §8).
        com.scrollguard.parental.FirebaseGate.install(this)
        ThemeManager.applySavedTheme(this)
    }
}
