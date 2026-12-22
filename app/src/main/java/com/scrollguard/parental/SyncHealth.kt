package com.scrollguard.parental

import android.content.Context

/**
 * Per-operation Remote Family sync health (DEC22 §8C), persisted so it survives process death.
 * Only timestamps and booleans: no usage data, identifiers or error text.
 */
object SyncHealth {
    enum class Op { PULL_CONFIG, PUSH_STATUS, PUSH_CATALOG }

    data class OpHealth(val lastSuccessWallMs: Long?, val lastAttemptWallMs: Long?, val lastOk: Boolean?)

    private const val PREFS = "mm_sync_health"

    fun record(context: Context, results: Map<Op, Boolean>, nowWallMs: Long = System.currentTimeMillis()) {
        val e = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        results.forEach { (op, ok) ->
            e.putLong("${op.name}_attempt", nowWallMs).putBoolean("${op.name}_ok", ok)
            if (ok) e.putLong("${op.name}_success", nowWallMs)
        }
        e.apply()
    }

    fun read(context: Context, op: Op): OpHealth {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        fun long(k: String) = if (p.contains(k)) p.getLong(k, 0L) else null
        return OpHealth(long("${op.name}_success"), long("${op.name}_attempt"),
            if (p.contains("${op.name}_ok")) p.getBoolean("${op.name}_ok", false) else null)
    }

    /** True only when every operation has been attempted and the last attempt of each succeeded. */
    fun allHealthy(context: Context): Boolean = Op.values().all { read(context, it).lastOk == true }

    fun clear(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
}
