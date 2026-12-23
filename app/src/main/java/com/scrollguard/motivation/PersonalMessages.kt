package com.scrollguard.motivation

import android.content.Context

/**
 * Original Personal Edition messages for the moments the engine now creates
 * (assets/motivation/personal_messages.jsonl, same schema as the 5,000-message library):
 * `reopen_penalty` (One More Minute), `sleep_block` (Sleep Mode), `morning_protection`.
 * Rotation walks a per-context shuffled order, so no message repeats until all have been shown.
 * Counts are validated by PersonalMessagesTest; never report numbers that aren't in the asset.
 */
object PersonalMessages {
    const val ASSET = "motivation/personal_messages.jsonl"
    const val REOPEN = "reopen_penalty"
    const val SLEEP = "sleep_block"
    const val MORNING = "morning_protection"
    private const val PREFS = "mm_personal_messages"

    @Volatile private var cache: List<CommitmentMessage>? = null

    fun all(context: Context): List<CommitmentMessage> = cache ?: synchronized(this) {
        cache ?: CommitmentMessageLibrary.parseJsonl(
            context.assets.open(ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() }, requireKnownCategory = false
        ).also { cache = it }
    }

    /** Next message for [ctx] in a stable shuffled rotation, or null if none exist. */
    fun next(context: Context, ctx: String): CommitmentMessage? {
        val pool = all(context).filter { ctx in it.applicableContexts }.sortedBy { it.id }
        if (pool.isEmpty()) return null
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val i = p.getInt(ctx, 0)
        p.edit().putInt(ctx, i + 1).apply()
        val order = pool.indices.shuffled(java.util.Random((ctx.hashCode().toLong() shl 8) + i / pool.size))
        return pool[order[i % pool.size]]
    }
}
