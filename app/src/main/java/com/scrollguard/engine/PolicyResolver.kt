package com.scrollguard.engine

/**
 * Merges every restriction source into one decision (docs/architecture/POLICY_PRECEDENCE.md).
 *
 * All rules are restrictive, so the result is the union: if anything blocks, the package is
 * blocked. The reported [PolicyDecision.Blocked.reason] is the highest-precedence active block,
 * and [PolicyDecision.Blocked.unblockAtWallMs] is when *all* active blocks are expected to have
 * lifted (null if any of them is indefinite), so the UI never promises an unblock time that a
 * second, longer restriction would contradict.
 */
object PolicyResolver {

    /** Which independent policies currently restrict a package, so the UI can say "rule off, but
     *  still blocked by your focus session". */
    enum class Source { FOCUS_SESSION, PERSONAL_RULE, SLEEP }

    /** Every source that is blocking right now (same filtering as [resolve]); empty = allowed. */
    fun activeSources(i: Inputs): Set<Source> {
        if (i.exempt) return emptySet()
        val out = LinkedHashSet<Source>()
        if (i.focusTimerBlocked) out += Source.FOCUS_SESSION
        if (i.engineCandidates.any { it.reason != BlockReason.FOCUS_TIMER }) out += Source.PERSONAL_RULE
        if (i.sleepCandidate != null) out += Source.SLEEP
        return out
    }

    data class Inputs(
        val packageName: String,
        /** Self, launcher, System UI, Settings, installer, dialer — never blocked. */
        val exempt: Boolean,
        val engineCandidates: List<BlockCandidate>,
        val focusTimerBlocked: Boolean,
        val focusTimerUnblockAtWallMs: Long?,
        /** Sleep Mode / morning protection (SleepPolicy), already reduced to one candidate. */
        val sleepCandidate: BlockCandidate? = null
    )

    fun resolve(i: Inputs): PolicyDecision {
        if (i.exempt) return PolicyDecision.Allowed(i.packageName)

        val active = buildList {
            addAll(i.engineCandidates)
            if (i.focusTimerBlocked) add(BlockCandidate(BlockReason.FOCUS_TIMER, i.focusTimerUnblockAtWallMs))
            i.sleepCandidate?.let(::add)
        }

        if (active.isEmpty()) return PolicyDecision.Allowed(i.packageName)

        val top = active.minByOrNull { it.reason.ordinal }!!
        val unblockAt = if (active.any { it.unblockAtWallMs == null }) null
        else active.maxOf { it.unblockAtWallMs!! }
        return PolicyDecision.Blocked(i.packageName, top.reason, unblockAt)
    }
}
