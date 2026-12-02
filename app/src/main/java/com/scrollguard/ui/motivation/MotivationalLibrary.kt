package com.scrollguard.ui.motivation

import android.content.Context

/**
 * Provides calm, intentional motivational messages for MinuteMine.
 * Guarantees consecutive block sessions do not repeat the same message.
 */
object MotivationalLibrary {

    private const val PREFS_NAME = "minutemine_motivation_prefs"
    private const val KEY_ENABLED = "motivation_enabled"
    private const val KEY_CATEGORY = "motivation_category"
    private const val KEY_LAST_INDEX = "last_quote_index"

    private val growthMessages = listOf(
        "Create before you consume.",
        "Your future needs your attention.",
        "Stop scrolling. Start building.",
        "Give your dreams the next ten minutes.",
        "Every focused minute is an investment in yourself.",
        "Every minute belongs to you.",
        "Scale your life, minute by minute.",
        "Less scrolling. More living.",
        "Protect your attention like it matters—because it does.",
        "Small, steady focus compounds faster than you think."
    )

    private val categoryMessages = mapOf(
        "Growth" to growthMessages,
        "Study" to listOf(
            "One focused chapter now beats an hour of rushed cramming later.",
            "Deep understanding takes quiet, uninterrupted minutes.",
            "Close the feed. Open your notes.",
            "Curiosity rewards the mind that stays with one question.",
            "Learn something today your future self will thank you for."
        ),
        "Career" to listOf(
            "Your craft grows in the minutes others spend scrolling.",
            "Do the work that moves your goals forward today.",
            "Create before you consume.",
            "Mastery is built in quiet, deliberate blocks of time.",
            "Show up for your ambitions right now."
        ),
        "Entrepreneurship" to listOf(
            "Stop scrolling. Start building.",
            "Builders guard their attention fiercely.",
            "Give your project the next ten minutes.",
            "Ship one small improvement instead of watching someone else's.",
            "Momentum belongs to those who protect their focus."
        ),
        "Discipline" to listOf(
            "Consistency is built one small choice at a time.",
            "Every focused minute is an investment in yourself.",
            "Keep the promise you made to yourself.",
            "You chose this boundary for a reason—honor it.",
            "Strength is choosing what you want most over what you want now."
        ),
        "Calm" to listOf(
            "Take a slow breath. Notice how quiet your mind feels.",
            "Rest your eyes and step away from the screen for a moment.",
            "You do not need to catch up on everything right now.",
            "Let your mind settle before reaching for the next screen.",
            "Quiet minutes restore clarity."
        ),
        "General wellbeing" to listOf(
            "Less scrolling. More living.",
            "Step back, stretch, and drink a glass of water.",
            "Real life happens outside the feed.",
            "Every minute belongs to you.",
            "Give your attention to the people and world around you."
        )
    )

    fun pickForBlock(context: Context, packageName: String?): String? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_ENABLED, true)) return null

        val category = prefs.getString(KEY_CATEGORY, "Growth") ?: "Growth"
        val pool = categoryMessages[category] ?: growthMessages
        val lastIndex = prefs.getInt(KEY_LAST_INDEX, -1)

        var nextIndex = ((packageName?.hashCode() ?: 0) xor (System.currentTimeMillis() / 1000L).toInt())
        nextIndex = (nextIndex and Int.MAX_VALUE) % pool.size
        if (pool.size > 1 && nextIndex == lastIndex) {
            nextIndex = (nextIndex + 1) % pool.size
        }
        prefs.edit().putInt(KEY_LAST_INDEX, nextIndex).apply()
        return pool[nextIndex]
    }
}
