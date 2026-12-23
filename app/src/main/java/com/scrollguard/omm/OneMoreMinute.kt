package com.scrollguard.omm

import android.content.Context
import com.scrollguard.commitment.CommitmentSettings
import com.scrollguard.engine.PenaltyConfig
import com.scrollguard.engine.PenaltyResult
import com.scrollguard.feedback.Haptics

/**
 * One More Minute settings and feedback (docs/architecture/ONE_MORE_MINUTE.md).
 *
 * Per-app settings are written by the rule editor to `minutemine_one_more_minute_prefs`
 * (`enabled_<pkg>` default OFF, `vib_<pkg>` default ON). The engine owns the penalty itself.
 *
 * Commitment (master brief §20 "disable applicable penalty protections"): the penalty is ARMED
 * when a cooldown starts with the setting on. With verification on, switching it off does not
 * release the cooldown already running — it takes effect from the next cycle.
 */
object OneMoreMinute {
    const val UI_PREFS = "minutemine_one_more_minute_prefs"
    private const val CORE_PREFS = "mm_omm_core"

    val DEFAULT_CONFIG = PenaltyConfig()

    fun enabledSetting(context: Context, pkg: String): Boolean =
        context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE).getBoolean("enabled_$pkg", false)

    fun vibrationSetting(context: Context, pkg: String): Boolean =
        context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE).getBoolean("vib_$pkg", true)

    /** Called when [pkg]'s personal cooldown starts (cycle [cycleIndex]). */
    fun onCooldownStarted(context: Context, pkg: String, cycleIndex: Int) {
        val core = context.getSharedPreferences(CORE_PREFS, Context.MODE_PRIVATE)
        if (enabledSetting(context, pkg)) core.edit().putInt("armed_$pkg", cycleIndex).apply()
        else core.edit().remove("armed_$pkg").apply()
    }

    /** Pure: whether the penalty applies in the current cooldown. */
    fun isActive(enabledNow: Boolean, commitmentOn: Boolean, armedCycle: Int?, currentCycle: Int?): Boolean =
        enabledNow || (commitmentOn && armedCycle != null && armedCycle == currentCycle)

    fun isActive(context: Context, pkg: String, currentCycle: Int?): Boolean {
        val core = context.getSharedPreferences(CORE_PREFS, Context.MODE_PRIVATE)
        val armed = if (core.contains("armed_$pkg")) core.getInt("armed_$pkg", -1) else null
        return isActive(enabledSetting(context, pkg), CommitmentSettings.isEnabled(context), armed, currentCycle)
    }

    /** Feedback for a persisted result: exactly one bounded haptic per genuine attempt. */
    fun feedback(context: Context, pkg: String, result: PenaltyResult) {
        val pattern = when (result) {
            is PenaltyResult.Warning -> Haptics.Pattern.WARNING
            is PenaltyResult.Added -> if (result.reachedCap) Haptics.Pattern.CAP else Haptics.Pattern.PENALTY
            is PenaltyResult.AtCap, PenaltyResult.NotApplicable -> return
        }
        Haptics.play(context, pattern, userEnabled = vibrationSetting(context, pkg))
    }
}
