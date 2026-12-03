package com.scrollguard.ui.motivation

import android.content.Context
import com.scrollguard.ParentalControlState
import com.scrollguard.motivation.MotivationPrefs
import com.scrollguard.motivation.MotivationRepository

/**
 * UI-facing motivation API. Settings keeps its own switches (enabled + category), and selection is
 * delegated to the core engine (MotivationRepository): offline TSV library, non-repeating
 * rotation, a message that stays the same for one block event (also across recreation), and
 * child-safe filtering on paired child devices. Messages live in assets/motivation/messages.tsv.
 */
object MotivationalLibrary {

    private const val PREFS_NAME = "minutemine_motivation_prefs"
    private const val KEY_ENABLED = "motivation_enabled"
    private const val KEY_CATEGORY = "motivation_category"

    /** Settings label -> core category id. */
    val CATEGORIES: Map<String, String> = linkedMapOf(
        "Growth" to "growth", "Study" to "study", "Career" to "career",
        "Entrepreneurship" to "entrepreneurship", "Discipline" to "discipline",
        "Calm" to "calm", "General wellbeing" to "wellbeing"
    )

    /**
     * @param blockKey identifies one block event (e.g. package + unblock time) so the message is
     *   stable while that block lasts and changes for the next one.
     */
    fun pickForBlock(context: Context, packageName: String?, blockKey: String = packageName.orEmpty()): String? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val label = prefs.getString(KEY_CATEGORY, "Growth") ?: "Growth"
        val core = MotivationPrefs(
            enabled = prefs.getBoolean(KEY_ENABLED, true),
            categories = setOfNotNull(CATEGORIES[label]),
            childSafeOnly = ParentalControlState.isPaired && ParentalControlState.role == "child"
        )
        return MotivationRepository.messageForBlock(context, blockKey, core)?.text
    }
}
