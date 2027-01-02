package com.scrollguard

import android.app.Application
import android.app.Activity
import android.os.Bundle
import android.util.Log
import com.scrollguard.ui.theme.ThemeManager
import com.scrollguard.tasks.TaskRepository
import com.scrollguard.tasks.TasksActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

class MinuteMineApplication : Application() {
    private val taskRecoveryStarted = AtomicBoolean(false)

    override fun onCreate() {
        super.onCreate()
        // One cheap deferred health check per process start (DEC22 P0 §4); the worker exits
        // immediately when nothing is configured to enforce.
        runCatching { AccessibilityHealthWorker.probeSoon(this) }
        ThemeManager.applySavedTheme(this)
        // Existing installs keep the arithmetic challenge they were enrolled in by the old
        // default, as an explicit choice; fresh installs choose before their first rule.
        runCatching {
            com.scrollguard.commitment.CommitmentSettings.migrateImplicitDefault(this, WelcomeActivity.hasSeenWelcome(this))
        }
        // Alarm delivery or AccessibilityService may start this process in the background.
        // Reopening Room and re-registering every reminder there wastes work. Reconcile once
        // when the user launches a visible surface, covering force-stop and alarm revocation.
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private var started = 0
            override fun onActivityStarted(activity: Activity) {
                started++
                if (activity !is MainActivity && activity !is TasksActivity) return
                if (!taskRecoveryStarted.compareAndSet(false, true)) return
                CoroutineScope(Dispatchers.IO).launch {
                    runCatching { TaskRepository(this@MinuteMineApplication).recover() }
                        .onFailure {
                            taskRecoveryStarted.set(false)
                            Log.e("MinuteMineApplication", "Visible-launch task recovery failed", it)
                        }
                }
            }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) {
                // App went to the background: re-arm the protection watchdog (KEEP = no-op when
                // already scheduled). It cancels itself when nothing is configured to enforce.
                started = (started - 1).coerceAtLeast(0)
                if (started == 0) runCatching { AccessibilityHealthWorker.schedule(this@MinuteMineApplication) }
            }
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }
}
