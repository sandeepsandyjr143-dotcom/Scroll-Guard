package com.scrollguard.feedback

import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.util.Log

/**
 * Bounded, policy-respecting haptics (master brief §14, §25). Every pattern is short and finite:
 * no repeating vibration, no continuous processing. Nothing vibrates when the device has no
 * vibrator, system touch feedback is off, Do Not Disturb is filtering, or the ringer is silent.
 * Intensity is "where supported": amplitudes are ignored on devices without amplitude control.
 */
object Haptics {
    private const val TAG = "Haptics"

    enum class Pattern(val timings: LongArray, val amplitudes: IntArray) {
        /** One More Minute first attempt: light warning. */
        WARNING(longArrayOf(0, 25), intArrayOf(0, 70)),
        /** Penalty applied: medium double. */
        PENALTY(longArrayOf(0, 40, 90, 40), intArrayOf(0, 150, 0, 150)),
        /** Cap reached: distinct, bounded (short-short-long). */
        CAP(longArrayOf(0, 30, 70, 30, 70, 120), intArrayOf(0, 120, 0, 120, 0, 200)),
        /** Task reminder: noticeable double. */
        REMINDER(longArrayOf(0, 180, 150, 180), intArrayOf(0, 200, 0, 200)),
        /** Acknowledged / success: light tick. */
        SUCCESS(longArrayOf(0, 20), intArrayOf(0, 60));
    }

    /** Pure gate, unit-tested: whether a vibration may play now. */
    fun allowed(hasVibrator: Boolean, systemHapticsOn: Boolean, dndFiltering: Boolean, ringerSilent: Boolean,
                userEnabled: Boolean): Boolean =
        userEnabled && hasVibrator && systemHapticsOn && !dndFiltering && !ringerSilent

    fun play(context: Context, pattern: Pattern, userEnabled: Boolean = true): Boolean {
        val vibrator = vibrator(context) ?: return false
        val systemOn = try {
            Settings.System.getInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0
        } catch (e: Exception) { true }
        val nm = context.getSystemService(NotificationManager::class.java)
        val dnd = nm != null && nm.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL
        val audio = context.getSystemService(AudioManager::class.java)
        val silent = audio?.ringerMode == AudioManager.RINGER_MODE_SILENT
        if (!allowed(vibrator.hasVibrator(), systemOn, dnd, silent, userEnabled)) return false
        return try {
            val effect = if (vibrator.hasAmplitudeControl())
                VibrationEffect.createWaveform(pattern.timings, pattern.amplitudes, -1)
            else VibrationEffect.createWaveform(pattern.timings, -1)
            vibrator.vibrate(effect)
            true
        } catch (e: SecurityException) {
            Log.w(TAG, "Vibration refused", e); false
        }
    }

    fun cancel(context: Context) { vibrator(context)?.cancel() }

    private fun vibrator(context: Context): Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        else @Suppress("DEPRECATION") context.getSystemService(Vibrator::class.java)
}
