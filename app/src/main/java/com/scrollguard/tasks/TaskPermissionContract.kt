package com.scrollguard.tasks

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings

/** Contextual settings launches for the UI. Ask only after the user creates a timed task. */
object TaskPermissionContract {
    fun notificationSettings(context: Context): Intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    }

    fun exactAlarmSettings(context: Context): Intent? {
        if (Build.VERSION.SDK_INT < 31) return null
        val alarms = context.getSystemService(AlarmManager::class.java)
        if (alarms.canScheduleExactAlarms()) return null
        return Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
            Uri.parse("package:${context.packageName}"))
    }

    fun explanation(capability: SchedulingCapability): String = when (capability) {
        SchedulingCapability.PRECISE -> "A precise alarm is scheduled. Device power settings may still affect delivery."
        SchedulingCapability.APPROXIMATE -> "The reminder is scheduled approximately. Android may deliver it later than the selected time."
        SchedulingCapability.NOTIFICATIONS_DISABLED -> "Enable task notifications to receive reminders."
        SchedulingCapability.ALARMS_UNAVAILABLE -> "This device cannot schedule the reminder right now."
    }
}
