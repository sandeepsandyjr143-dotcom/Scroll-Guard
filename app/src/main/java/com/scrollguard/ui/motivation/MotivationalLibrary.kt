package com.scrollguard.ui.motivation

import android.content.Context

/**
 * Provides calm, intentional motivational messages for the MinuteMine blocking screen.
 * Respects user preferences in SettingsActivity and avoids rotating messages mid-block.
 */
object MotivationalLibrary {

    private val defaultMessages = listOf(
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
        "Study" to listOf(
            "One focused chapter now beats an hour of rushed cramming later.",
            "Deep understanding takes quiet, uninterrupted minutes.",
            "Close the feed. Open your notes."
        ),
        "Career" to listOf(
            "Your craft grows in the minutes others spend scrolling.",
            "Do the work that moves your goals forward today.",
            "Create before you consume."
        ),
        "Entrepreneurship" to listOf(
            "Stop scrolling. Start building.",
            "Builders guard their attention fiercely.",
            "Give your project the next ten minutes."
        ),
        "Calm" to listOf(
            "Take a slow breath. Notice how quiet your mind feels.",
            "Rest your eyes and step away from the screen for a moment.",
            "You do not need to catch up on everything right now."
        ),
        "Discipline" to listOf(
            "Consistency is built one small choice at a time.",
            "Every focused minute is an investment in yourself.",
            "Keep the promise you made to yourself."
        )
    )

    fun pickForBlock(context: Context, packageName: String?): String? {
        val prefs = context.getSharedPreferences("minutemine_motivation_prefs", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("motivation_enabled", true)) return null
        val category = prefs.getString("motivation_category", "Growth") ?: "Growth"
        val pool = categoryMessages[category] ?: defaultMessages
        val seed = ((packageName?.hashCode() ?: 0) xor (System.currentTimeMillis() / 60_000L).toInt())
        val index = (seed and Int.MAX_VALUE) % pool.size
        return pool[index]
    }
}
