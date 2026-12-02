package com.scrollguard.reporting

import android.content.Context

/** Child-device persistence for [UsageHistory] (SharedPreferences, cleared on unpair). */
object UsageHistoryStore {
    private const val PREFS = "sg_usage_history"
    private const val KEY = "h"

    @Synchronized
    fun read(context: Context): Map<Long, Map<String, Long>> =
        UsageHistory.decode(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))

    @Synchronized
    fun record(context: Context, day: Long, values: Map<String, Long>, today: Long) {
        val merged = UsageHistory.merge(read(context), day, values, today)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, UsageHistory.encode(merged)).apply()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }

    /** Parent side: parses the status document's `history` field defensively. */
    fun parseRemote(raw: Any?): Map<Long, Map<String, Long>> {
        val outer = raw as? Map<*, *> ?: return emptyMap()
        val out = HashMap<Long, Map<String, Long>>()
        outer.entries.take(UsageHistory.RETENTION_DAYS + 1).forEach { (k, v) ->
            val day = (k as? String)?.toLongOrNull() ?: return@forEach
            val apps = (v as? Map<*, *>)?.entries?.mapNotNull { (p, s) ->
                val pkg = p as? String ?: return@mapNotNull null
                val secs = (s as? Number)?.toLong()?.takeIf { it >= 0 } ?: return@mapNotNull null
                pkg to secs
            }?.toMap() ?: emptyMap()
            out[day] = apps
        }
        return out
    }
}
