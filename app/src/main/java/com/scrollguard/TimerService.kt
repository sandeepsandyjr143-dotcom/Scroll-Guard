package com.scrollguard

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

class TimerService : Service() {

    companion object {
        private const val TAG = "TimerService"
        private const val CHANNEL = "scrollguard_channel"
        private const val NOTIF_ID = 1

        /** Accessibility health is checked every N ticks (not every second) — a
         *  system-settings lookup every second for the life of a session is wasteful. */
        private const val HEALTH_CHECK_INTERVAL_TICKS = 5
    }

    private val handler = Handler(Looper.getMainLooper())
    private var tickCount = 0

    /** User swiped the notification away (allowed for FGS notifications on Android 14+). We keep
     *  running — enforcement must not depend on a dismissible UI element — but stop re-posting it
     *  every second until something meaningful changes (phase or health). */
    private var notificationDismissed = false
    private var lastNotifiedPhase: TimerState.Phase? = null

    /** What the posted notification currently shows. The countdown itself is drawn by the system
     *  (a chronometer counting down to [lastPostedEndWall]), so the notification is re-posted only
     *  when the phase, the protection health or the end time actually changes — not every second.
     *  The 1 s tick below still drives TimerState and enforcement unchanged. */
    private var lastPostedHealthy: Boolean? = null
    private var lastPostedEndWall = 0L

    private val tickRunnable = object : Runnable {
        override fun run() {
            TimerState.tick(applicationContext)
            updateNotification()
            // Replaces the old "com.scrollguard.TICK" system broadcast with a direct,
            // in-process StateFlow update (see TimerState.tickSignal / publishTick).
            TimerState.publishTick()

            tickCount++
            if (tickCount % HEALTH_CHECK_INTERVAL_TICKS == 0) {
                checkAccessibilityHealth()
            }

            if (TimerState.isRunning()) {
                handler.postDelayed(this, 1000)
            } else {
                ServiceCompat.stopForeground(this@TimerService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                cancelHealthAlert()
                stopSelf()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
        TimerState.load(applicationContext)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            "START" -> {
                TimerState.start(applicationContext)
                tickCount = 0
                // Independent of this service's own in-process health check below — see
                // AccessibilityHealthWorker's doc for why a session needs a watchdog that can
                // survive the same OEM process-kill that would take the in-process check out too.
                AccessibilityHealthWorker.schedule(applicationContext)
                // Check immediately rather than waiting up to HEALTH_CHECK_INTERVAL_TICKS
                // seconds — the very first notification a session posts must already reflect
                // real protection state, not the optimistic default.
                checkAccessibilityHealth()
            }
            "RESUME" -> {
                // Reconnect only — state is already loaded in onCreate. Still re-check
                // immediately: this process may have just been restarted (reboot, OEM kill),
                // and the notification must not show stale health from before that happened.
                checkAccessibilityHealth()
            }
            "RESET" -> {
                TimerState.reset(applicationContext)
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                cancelHealthAlert()
                stopSelf()
                return START_NOT_STICKY
            }
            "DISMISS_NOTIF" -> {
                // Previously this stopped the whole service, silently halting the timer tick and
                // the health check whenever a user swiped the notification on Android 14+.
                notificationDismissed = true
                lastNotifiedPhase = TimerState.phase
                return START_STICKY
            }
        }

        // FIX #8: Use FOREGROUND_SERVICE_TYPE_SPECIAL_USE on Android 14+ (API 34).
        // DATA_SYNC was semantically wrong and requires extra permissions on API 34+.
        // Also declared in AndroidManifest: android:foregroundServiceType="specialUse".
        // API 34+: explicit specialUse type (declared in the manifest). Below 34 the 2-arg form
        // uses the manifest type. The previous DATA_SYNC branch for API 29-33 passed a type that is
        // NOT declared in the manifest (only specialUse is), which those releases reject with
        // IllegalArgumentException ("not a subset of foregroundServiceType attribute") — i.e.
        // starting a Focus session crashed on Android 10-13.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, buildNotification())
        }

        handler.removeCallbacks(tickRunnable)
        handler.post(tickRunnable)
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(tickRunnable)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /** Best-effort health check for the enforcement mechanism. This can only detect that the
     *  accessibility service has been disabled (by the user or the OS) — it cannot prevent an
     *  OEM from killing it in the first place. See README's Reliability Notes. */
    private fun checkAccessibilityHealth() {
        val healthy = AccessibilityUtils.isProtectionActive(applicationContext)
        val wasHealthy = TimerState.accessibilityHealthy
        TimerState.accessibilityHealthy = healthy
        if (!healthy && wasHealthy) {
            postHealthAlert()
        } else if (healthy && !wasHealthy) {
            cancelHealthAlert()
        }
        if (!healthy) updateNotification()
    }

    private fun postHealthAlert() = AccessibilityHealthAlert.post(applicationContext)

    private fun cancelHealthAlert() = AccessibilityHealthAlert.cancel(applicationContext)

    private fun updateNotification() {
        if (notificationDismissed) {
            if (TimerState.phase == lastNotifiedPhase && TimerState.accessibilityHealthy) return
            notificationDismissed = false // phase changed or protection degraded: worth surfacing again
        }
        val endWall = endWallFor(TimerState.getRemainingSeconds())
        val unchanged = TimerState.phase == lastNotifiedPhase &&
            TimerState.accessibilityHealthy == lastPostedHealthy &&
            kotlin.math.abs(endWall - lastPostedEndWall) < END_DRIFT_TOLERANCE_MS
        if (unchanged) return
        lastNotifiedPhase = TimerState.phase
        val manager = getSystemService(NotificationManager::class.java)
        manager?.notify(NOTIF_ID, buildNotification())
    }

    /** Integer-second remaining time jitters by < 1 s per tick; only a real jump (added time, a new
     *  cycle, a clock correction) moves the end time by more than this. */
    private val END_DRIFT_TOLERANCE_MS = 2_500L

    private fun endWallFor(remainingSeconds: Long): Long = System.currentTimeMillis() + remainingSeconds * 1000L

    private fun buildNotification(): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), flags
        )
        val remaining = TimerState.getRemainingSeconds()
        val endWall = endWallFor(remaining)
        // Static phase text; the system chronometer shows the live countdown.
        val statusText = when (TimerState.phase) {
            TimerState.Phase.FREE    -> getString(R.string.notif_phase_free_live)
            TimerState.Phase.LOCKED  -> getString(R.string.notif_phase_locked_live)
            TimerState.Phase.ALLOWED -> getString(R.string.notif_phase_open_live)
            TimerState.Phase.IDLE    -> getString(R.string.notif_phase_idle)
        }
        val counting = TimerState.phase != TimerState.Phase.IDLE && remaining > 0
        lastPostedHealthy = TimerState.accessibilityHealthy
        lastPostedEndWall = endWall
        val healthy = TimerState.accessibilityHealthy
        val title = if (healthy) getString(R.string.notif_title_active) else getString(R.string.notif_title_action_needed)
        val text = if (healthy) statusText else getString(R.string.notif_health_warning_prefix, statusText)
        // A single, unambiguous small icon communicates the health state instead of stacking
        // an emoji on top of the phase text — the icon changes, the text stays plain.
        val icon = if (healthy) R.drawable.ic_minutemine_notif else android.R.drawable.ic_dialog_alert
        // Intent for when the user swipes away the notification (Android 14+)
        val deleteIntent = PendingIntent.getService(
            this, 1, Intent(this, TimerService::class.java).apply { action = "DISMISS_NOTIF" }, flags
        )

        return NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(icon)
            .setContentIntent(open)
            .setDeleteIntent(deleteIntent)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOnlyAlertOnce(true)
            .setShowWhen(counting)
            .setWhen(if (counting) endWall else System.currentTimeMillis())
            .setUsesChronometer(counting)
            .setChronometerCountDown(counting)
            .build()
    }

    private fun createNotificationChannels() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "MinuteMine Timer", NotificationManager.IMPORTANCE_LOW).apply {
                description = "App usage timer"
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        )
        AccessibilityHealthAlert.ensureChannel(applicationContext)
    }
}
