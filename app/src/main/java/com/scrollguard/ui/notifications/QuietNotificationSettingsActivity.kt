package com.scrollguard.ui.notifications

import android.os.Bundle
import android.view.HapticFeedbackConstants
import androidx.appcompat.app.AppCompatActivity
import com.scrollguard.applyEdgeToEdge
import com.scrollguard.databinding.ActivityQuietNotificationsBinding

/**
 * Quiet-by-default notification preference screen for MinuteMine Personal Edition.
 * Optional informational messages default to OFF.
 */
class QuietNotificationSettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityQuietNotificationsBinding
    private val prefs by lazy { getSharedPreferences("minutemine_quiet_notif_prefs", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityQuietNotificationsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyEdgeToEdge(binding.root)

        binding.toolbar.setNavigationOnClickListener { finish() }

        bindSwitch(binding.switchKeepQuiet, "keep_quiet", default = true)
        bindSwitch(binding.switchTaskReminders, "task_reminders", default = true)
        bindSwitch(binding.switchReminderSound, "reminder_sound", default = true)
        bindSwitch(binding.switchReminderVibration, "reminder_vibration", default = true)
        bindSwitch(binding.switchBedtimeReminder, "bedtime_reminder", default = true) // §9: on (15 min) by default
        bindSwitch(binding.switchMorningSummary, "morning_summary", default = false)
        bindSwitch(binding.switchPrivacyMessages, "privacy_trust", default = false)
        bindSwitch(binding.switchDailyMotivation, "daily_motivation", default = false)

        updateQuietDimming(binding.switchKeepQuiet.isChecked)
        binding.switchKeepQuiet.setOnCheckedChangeListener { v, checked ->
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            prefs.edit().putBoolean("keep_quiet", checked).apply()
            if (checked) {
                binding.switchMorningSummary.isChecked = false
                binding.switchPrivacyMessages.isChecked = false
                binding.switchDailyMotivation.isChecked = false
            }
            updateQuietDimming(checked)
        }
    }

    private fun bindSwitch(
        sw: com.google.android.material.materialswitch.MaterialSwitch,
        key: String,
        default: Boolean
    ) {
        sw.isChecked = prefs.getBoolean(key, default)
        sw.setOnCheckedChangeListener { v, checked ->
            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            prefs.edit().putBoolean(key, checked).apply()
        }
    }

    private fun updateQuietDimming(keepQuiet: Boolean) {
        val alpha = if (keepQuiet) 0.55f else 1f
        binding.switchMorningSummary.alpha = alpha
        binding.switchPrivacyMessages.alpha = alpha
        binding.switchDailyMotivation.alpha = alpha
    }
}
