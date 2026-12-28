package com.scrollguard.notify

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.scrollguard.R
import com.scrollguard.engine.sleep.SleepSchedule
import com.scrollguard.engine.sleep.SleepWindows
import java.time.Instant
import java.time.ZoneId

/**
 * Bedtime preparation reminder (master brief §9). One alarm at a time, for the next night only;
 * every schedule change re-plans it (an obsolete alarm is replaced or cancelled, never left
 * behind). Delivered at most once per night (night id), silently and without vibration.
 */
object BedtimeReminder {
    private const val TAG = "BedtimeReminder"
    const val CHANNEL = "mm_bedtime"
    private const val NOTIFICATION_ID = 7602
    private const val STATE = "mm_bedtime"
    const val EXTRA_NIGHT = "night"
    const val EXTRA_MINUTES = "minutes"

    /** Pure: when to remind for [s], or null. */
    fun nextReminder(s: SleepSchedule, nowMs: Long, zone: ZoneId): Pair<String, Long>? {
        if (!s.enabled || s.bedtimeReminderMinutes <= 0) return null
        var from = Instant.ofEpochMilli(nowMs).atZone(zone)
        repeat(3) {
            val w = SleepWindows.next(s, from) ?: return null
            val at = w.startWallMs - s.bedtimeReminderMinutes * 60_000L
            if (at > nowMs) return w.id to at
            from = Instant.ofEpochMilli(w.startWallMs).atZone(zone) // this night's reminder already passed
        }
        return null
    }

    /** Cancels a scheduled bedtime reminder, if any ("Delete all app data"). */
    fun cancel(context: Context) {
        val app = context.applicationContext
        val alarms = app.getSystemService(AlarmManager::class.java) ?: return
        pending(app, null, null, PendingIntent.FLAG_NO_CREATE)?.let { alarms.cancel(it); it.cancel() }
    }

    fun reschedule(context: Context, s: SleepSchedule, userAllows: Boolean) {
        val app = context.applicationContext
        val alarms = app.getSystemService(AlarmManager::class.java) ?: return
        val next = if (userAllows) nextReminder(s, System.currentTimeMillis(), ZoneId.systemDefault()) else null
        val existing = pending(app, null, null, PendingIntent.FLAG_NO_CREATE)
        if (next == null) {
            existing?.let { alarms.cancel(it); it.cancel() }
            return
        }
        val pi = pending(app, next.first, s.bedtimeReminderMinutes, PendingIntent.FLAG_UPDATE_CURRENT) ?: return
        try {
            // Inexact is fine for a heads-up; exact only when the user already granted it.
            if (Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms())
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.second, pi)
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.second, pi)
        } catch (e: SecurityException) {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.second, pi)
        }
    }

    private fun pending(app: Context, night: String?, minutes: Int?, flag: Int): PendingIntent? =
        PendingIntent.getBroadcast(app, NOTIFICATION_ID, Intent(app, Receiver::class.java).apply {
            night?.let { putExtra(EXTRA_NIGHT, it) }
            minutes?.let { putExtra(EXTRA_MINUTES, it) }
        }, flag or PendingIntent.FLAG_IMMUTABLE)

    class Receiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val app = context.applicationContext
            val night = intent.getStringExtra(EXTRA_NIGHT) ?: return
            val minutes = intent.getIntExtra(EXTRA_MINUTES, 15)
            val st = app.getSharedPreferences(STATE, Context.MODE_PRIVATE)
            if (st.getString("lastNight", null) != night) {
                st.edit().putString("lastNight", night).apply()
                post(app, minutes)
            }
            com.scrollguard.sleep.SleepModeController.rescheduleBedtime(app) // plan the next night
        }
    }

    /** Boot, app update, clock or time-zone change: alarms are gone or stale, plan again. */
    class RescheduleReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            com.scrollguard.sleep.SleepModeController.rescheduleBedtime(context)
        }
    }

    private fun post(app: Context, minutes: Int) {
        if (!NotificationManagerCompat.from(app).areNotificationsEnabled()) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, app.getString(R.string.core_bedtime_channel),
            NotificationManager.IMPORTANCE_DEFAULT).apply { enableVibration(false); setSound(null, null) })
        val open = PendingIntent.getActivity(app, NOTIFICATION_ID,
            Intent(app, com.scrollguard.ui.sleep.SleepModeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val text = app.getString(R.string.core_bedtime_body)
        val n = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_minutemine_notif)
            .setContentTitle(app.resources.getQuantityString(R.plurals.core_bedtime_title, minutes, minutes))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setTimeoutAfter(minutes * 60_000L) // gone by bedtime: never stale
            .setContentIntent(open)
            .build()
        try { NotificationManagerCompat.from(app).notify(NOTIFICATION_ID, n) }
        catch (e: SecurityException) { Log.w(TAG, "Notification permission revoked", e) }
    }
}
