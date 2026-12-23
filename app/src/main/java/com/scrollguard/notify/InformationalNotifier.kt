package com.scrollguard.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.scrollguard.R
import com.scrollguard.engine.sleep.SleepPhase
import com.scrollguard.sleep.SleepModeController
import java.time.ZonedDateTime

/**
 * Posts at most the policy's budget of optional informational notifications. Runs from the
 * existing enforcement tick (rate-limited to one check per 5 minutes): no alarms, workers or
 * wakeups of its own. Silent, no vibration, low importance, one stable id (replaces itself).
 */
object InformationalNotifier {
    const val CHANNEL = "mm_info"
    private const val NOTIFICATION_ID = 7601
    const val QUIET_PREFS = "minutemine_quiet_notif_prefs"
    private const val STATE = "mm_notif_policy"
    private const val CHECK_EVERY_MS = 5 * 60_000L
    @Volatile private var lastCheck = Long.MIN_VALUE / 2

    fun maybePost(context: Context) {
        val up = SystemClock.elapsedRealtime()
        if (up - lastCheck < CHECK_EVERY_MS) return
        lastCheck = up
        val app = context.applicationContext
        val q = app.getSharedPreferences(QUIET_PREFS, Context.MODE_PRIVATE)
        val keepQuiet = q.getBoolean("keep_quiet", true)
        val now = ZonedDateTime.now()
        val nowMs = now.toInstant().toEpochMilli()
        val st = app.getSharedPreferences(STATE, Context.MODE_PRIVATE)
        val history = (st.getString("history", "") ?: "").split(',').mapNotNull { it.toLongOrNull() }
        val inSleep = SleepModeController.currentNight()?.phase(nowMs)?.let { it != SleepPhase.OFF } == true
        if (!NotificationPolicy.mayPost(history, now, inSleep, keepQuiet)) return
        if (!canNotify(app)) return

        val ui = app.getSharedPreferences(SleepModeController.UI_PREFS, Context.MODE_PRIVATE)
        val reportTs = ui.getLong("report_ts", 0L)
        val text: String = when {
            q.getBoolean("morning_summary", false) && ui.contains("report_status") &&
                reportTs > st.getLong("morningNotifiedTs", 0L) && nowMs - reportTs in 0..12 * 3_600_000L -> {
                st.edit().putLong("morningNotifiedTs", reportTs).apply()
                morningText(app, ui) ?: return
            }
            q.getBoolean("privacy_trust", false) -> {
                val i = st.getInt("trustIndex", 0)
                st.edit().putInt("trustIndex", i + 1).apply()
                TrustMessages.ALL[i % TrustMessages.ALL.size]
            }
            q.getBoolean("daily_motivation", false) -> app.getString(R.string.core_info_motivation)
            else -> return
        }
        post(app, text)
        st.edit().putString("history", (NotificationPolicy.prune(history, nowMs) + nowMs).joinToString(",")).apply()
    }

    /** Measured values only (master brief §11): never claims extra sleep. */
    private fun morningText(app: Context, ui: android.content.SharedPreferences): String? =
        when (ui.getString("report_status", null)) {
            "RECORDED", "ZERO_ALLOWANCE" -> app.getString(R.string.core_info_morning,
                ui.getInt("report_used_min", 0), ui.getInt("report_allowance_min", 0))
            "PARTIAL_COVERAGE" -> app.getString(R.string.core_info_morning_partial)
            else -> null
        }

    private fun canNotify(app: Context): Boolean =
        NotificationManagerCompat.from(app).areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    private fun post(app: Context, text: String) {
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, app.getString(R.string.core_info_channel),
            NotificationManager.IMPORTANCE_LOW).apply { enableVibration(false); setSound(null, null) })
        val open = PendingIntent.getActivity(app, NOTIFICATION_ID,
            Intent(app, com.scrollguard.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_minutemine_notif)
            .setContentTitle(app.getString(R.string.app_name))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .build()
        try { NotificationManagerCompat.from(app).notify(NOTIFICATION_ID, n) } catch (e: SecurityException) { /* permission revoked */ }
    }
}
