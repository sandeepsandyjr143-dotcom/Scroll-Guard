package com.scrollguard.reporting

/**
 * Bounded per-app daily usage history (seconds), keyed by epoch day. Pure — serialization is a
 * tiny line format (package names contain only [A-Za-z0-9_.]) so it is testable on the JVM and
 * needs no Room migration.
 */
object UsageHistory {
    const val RETENTION_DAYS = 7  // owner decision 2026-12-03: 7 days of Insights history

    /** Merges [values] into [history] for [day], keeping the larger figure per package (a day's
     *  counter only grows), then drops days older than the retention window ending at [today]. */
    fun merge(
        history: Map<Long, Map<String, Long>>,
        day: Long,
        values: Map<String, Long>,
        today: Long
    ): Map<Long, Map<String, Long>> {
        val out = HashMap(history)
        val existing = out[day] ?: emptyMap()
        val merged = HashMap(existing)
        values.forEach { (pkg, secs) ->
            if (secs >= 0 && validPackage(pkg)) merged[pkg] = maxOf(secs, existing[pkg] ?: 0L)
        }
        out[day] = merged
        return prune(out, today)
    }

    fun prune(history: Map<Long, Map<String, Long>>, today: Long): Map<Long, Map<String, Long>> =
        history.filterKeys { it in (today - RETENTION_DAYS + 1)..today }

    fun encode(history: Map<Long, Map<String, Long>>): String =
        history.toSortedMap().entries.joinToString(";") { (day, apps) ->
            "$day:" + apps.entries.joinToString(",") { (pkg, s) -> "$pkg=$s" }
        }

    fun decode(text: String?): Map<Long, Map<String, Long>> {
        if (text.isNullOrBlank()) return emptyMap()
        val out = HashMap<Long, Map<String, Long>>()
        text.split(';').forEach { dayPart ->
            val day = dayPart.substringBefore(':', "").toLongOrNull() ?: return@forEach
            val apps = HashMap<String, Long>()
            dayPart.substringAfter(':', "").split(',').forEach { kv ->
                val pkg = kv.substringBefore('=', "")
                val secs = kv.substringAfter('=', "").toLongOrNull()
                if (secs != null && secs >= 0 && validPackage(pkg)) apps[pkg] = secs
            }
            out[day] = apps
        }
        return out
    }

    private fun validPackage(p: String) = p.isNotEmpty() && p.length <= 255 && p.all { it.isLetterOrDigit() || it == '.' || it == '_' }
}
