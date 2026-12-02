package com.scrollguard.engine

/**
 * The per-app engine block candidates last observed, persisted (by the Android layer) whenever
 * they change and used ONLY until Room hydration completes after process start / reboot / app
 * update. Closes the startup window in which every restricted app was allowed because
 * decide() ran before rules were loaded. Expired candidates are dropped at read time, so a stale
 * snapshot can never extend a restriction past its own deadline.
 */
object StartupBlockSnapshot {
    fun encode(byPackage: Map<String, List<BlockCandidate>>): String =
        byPackage.toSortedMap().entries.filter { it.value.isNotEmpty() }.joinToString(";") { (pkg, cs) ->
            pkg + ":" + cs.joinToString(",") { "${it.reason.name}@${it.unblockAtWallMs ?: -1}" }
        }

    fun decode(text: String?, nowWallMs: Long): Map<String, List<BlockCandidate>> {
        if (text.isNullOrBlank()) return emptyMap()
        val out = HashMap<String, List<BlockCandidate>>()
        text.split(';').forEach { part ->
            val pkg = part.substringBefore(':', "")
            if (pkg.isEmpty()) return@forEach
            val cs = part.substringAfter(':', "").split(',').mapNotNull { c ->
                val reason = runCatching { BlockReason.valueOf(c.substringBefore('@')) }.getOrNull() ?: return@mapNotNull null
                if (reason == BlockReason.FOCUS_TIMER) return@mapNotNull null // owned by TimerState
                val until = c.substringAfter('@', "").toLongOrNull() ?: return@mapNotNull null
                when {
                    until < 0 -> BlockCandidate(reason, null)
                    until > nowWallMs -> BlockCandidate(reason, until)
                    else -> null // expired
                }
            }
            if (cs.isNotEmpty()) out[pkg] = cs
        }
        return out
    }
}
