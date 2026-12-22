package com.scrollguard.parental

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.scrollguard.MainActivity
import com.scrollguard.R
import com.scrollguard.protection.OwnerReleaseGate

/**
 * Transparent monitoring (Google Play Malware policy, monitoring apps: "a persistent notification
 * at all times when the app is running"). On a paired child device a low-importance, ongoing
 * notification says the phone is family-managed and what the parent can see. Personal Mode never
 * shows it. Re-synced on service connect and on unlock, so it returns if the system clears it.
 * No foreground service is started for it.
 */
object ChildMonitoringNotice {
    private const val CHANNEL = "family_managed"
    private const val ID = 7_401

    fun sync(context: Context) {
        val app = context.applicationContext
        if (OwnerReleaseGate.isPairedChild(app)) post(app) else NotificationManagerCompat.from(app).cancel(ID)
    }

    private fun post(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL,
                context.getString(R.string.family_notice_channel), NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
            })
        }
        val open = PendingIntent.getActivity(context, ID, Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_minutemine_notif)
            .setContentTitle(context.getString(R.string.family_notice_title))
            .setContentText(context.getString(R.string.family_notice_text))
            .setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(R.string.family_notice_text)))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(open)
            .build()
        // Without notification permission the in-app Family screen still states the device is managed.
        if (Build.VERSION.SDK_INT >= 33 && androidx.core.content.ContextCompat.checkSelfPermission(context,
                android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) return
        try { NotificationManagerCompat.from(context).notify(ID, n) } catch (e: SecurityException) { /* revoked mid-call */ }
    }
}
