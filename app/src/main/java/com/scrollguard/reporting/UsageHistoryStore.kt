package com.scrollguard.reporting

import android.content.Context

/** On-device persistence for [UsageHistory] (SharedPreferences; pruned to the retention window on
 *  every write, cleared by Privacy Centre and by "Delete all app data"). */
object UsageHistoryStore {
    private const val PREFS = "sg_usage_history"
    private const val KEY = "h"

    @Synchronized
    fun read(context: Context): Map<Long, Map<String, Long>> =
        UsageHistory.decode(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))

    @Synchronized
    fun record(context: Context, day: Long, values: Map<String, Long>, today: Long) {
        if (!com.scrollguard.data.DataDeletionGate.writesAllowed) return
        val merged = UsageHistory.merge(read(context), day, values, today)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, UsageHistory.encode(merged)).apply()
    }

    /** Synchronous so [com.scrollguard.data.LocalDataEraser] can report a failed delete. */
    fun clear(context: Context) {
        check(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().commit()) { PREFS }
    }
}
