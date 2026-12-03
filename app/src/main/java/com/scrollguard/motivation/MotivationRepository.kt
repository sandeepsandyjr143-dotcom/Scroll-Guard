package com.scrollguard.motivation

import android.content.Context
import android.util.Log
import com.scrollguard.ParentalControlState

/**
 * Android entry point for the UI layer:
 *   val msg = MotivationRepository.messageForBlock(context, blockKey)
 * returns the same message for the same [blockKey] (one block event — e.g. package + start time),
 * and a different, non-repeating message for the next block. Null = disabled / nothing to show.
 * Paired child devices only ever get child-safe messages.
 */
object MotivationRepository {
    private const val TAG = "Motivation"
    private const val ASSET = "motivation/messages.tsv"
    private const val PREFS = "sg_motivation"

    @Volatile private var cache: List<Message>? = null

    /** Built-in fallback if the asset is missing or unreadable (original wording). */
    private val FALLBACK = listOf(
        Message("fallback-1", "build", Tone.CALM, true, "Protect the minutes that build your future."),
        Message("fallback-2", "growth", Tone.CALM, true, "Every minute belongs to you.")
    )

    fun library(context: Context): List<Message> = cache ?: synchronized(this) {
        cache ?: try {
            context.assets.open(ASSET).bufferedReader(Charsets.UTF_8).use { MessageLibrary.parse(it.readText()) }
                .ifEmpty { FALLBACK }
        } catch (e: Exception) {
            Log.w(TAG, "Message library unavailable, using fallback", e)
            FALLBACK
        }.also { cache = it }
    }

    fun prefs(context: Context): MotivationPrefs {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val isChild = ParentalControlState.isPaired && ParentalControlState.role == "child"
        return MotivationPrefs(
            enabled = p.getBoolean("enabled", true),
            tone = p.getString("tone", null)?.let { runCatching { Tone.valueOf(it) }.getOrNull() },
            categories = p.getStringSet("categories", emptySet()) ?: emptySet(),
            childSafeOnly = isChild || p.getBoolean("childSafeOnly", false)
        )
    }

    fun savePrefs(context: Context, prefs: MotivationPrefs) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("enabled", prefs.enabled)
            .putString("tone", prefs.tone?.name)
            .putStringSet("categories", prefs.categories)
            .putBoolean("childSafeOnly", prefs.childSafeOnly)
            .apply()
    }

    fun messageForBlock(context: Context, blockKey: String): Message? =
        messageForBlock(context, blockKey, prefs(context))

    @Synchronized
    fun messageForBlock(context: Context, blockKey: String, prefs: MotivationPrefs): Message? {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val all = library(context)
        if (p.getString("blockKey", null) == blockKey) {
            p.getString("blockMessageId", null)?.let { id -> all.firstOrNull { it.id == id }?.let { return it } }
        }
        val state = MessageRotation.State(
            order = p.getString("order", "")!!.split(',').filter { it.isNotEmpty() },
            index = p.getInt("index", 0),
            filterKey = p.getString("filterKey", "")!!,
            lastId = p.getString("lastId", null)
        )
        val (msg, next) = MessageRotation(java.util.Random()).next(all, prefs, state) ?: return null
        p.edit()
            .putString("order", next.order.joinToString(","))
            .putInt("index", next.index)
            .putString("filterKey", next.filterKey)
            .putString("lastId", next.lastId)
            .putString("blockKey", blockKey)
            .putString("blockMessageId", msg.id)
            .apply()
        return msg
    }
}
