package com.scrollguard

import android.app.Application
import com.scrollguard.ui.theme.ThemeManager
import com.scrollguard.tasks.TaskRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MinuteMineApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        ThemeManager.applySavedTheme(this)
        // Exact-alarm revocation cancels alarms without a revocation broadcast. Reconcile the
        // local task schedule on the next process start; ordinary alarms survive process death.
        CoroutineScope(Dispatchers.IO).launch { runCatching { TaskRepository(this@MinuteMineApplication).recover() } }
    }
}
