package com.scrollguard.engine

/**
 * Merges every restriction source into one decision using the contract §3.2 precedence.
 *
 * All rules are restrictive, so the result is the union: if anything blocks, the package is
 * blocked. The reported [PolicyDecision.Blocked.reason] is the highest-precedence active block,
 * and [PolicyDecision.Blocked.unblockAtWallMs] is when *all* active blocks are expected to have
 * lifted (null if any of them is indefinite), so the UI never promises an unblock time that a
 * second, longer restriction would contradict.
 */
object PolicyResolver {

    /** Which independent policies currently restrict a package (DEC04 contract: the UI must be
     *  able to say "rule off, but still blocked by your focus session / your parent"). */
    enum class Source { FOCUS_SESSION, PERSONAL_RULE, PARENT }

    /** Every source that is blocking right now (same filtering as [resolve]); empty = allowed. */
    fun activeSources(i: Inputs): Set<Source> {
        if (i.exempt) return emptySet()
        val out = LinkedHashSet<Source>()
        if (i.focusTimerBlocked) out += Source.FOCUS_SESSION
        i.engineCandidates.forEach { c ->
            if (!c.reason.isParent && c.reason != BlockReason.FOCUS_TIMER) out += Source.PERSONAL_RULE
            if (c.reason.isParent && i.parentControlsActive) out += Source.PARENT
        }
        if (i.parentDailyExhausted && i.parentControlsActive) out += Source.PARENT
        return out
    }

    data class Inputs(
        val packageName: String,
        /** Self, launcher, System UI, Settings, installer, dialer — never blocked. */
        val exempt: Boolean,
        /** Paired child with parent controls globally enabled. Gates every PARENT_* reason. */
        val parentControlsActive: Boolean,
        val engineCandidates: List<BlockCandidate>,
        val parentDailyExhausted: Boolean,
        val parentDailyResetsAtWallMs: Long?,
        val focusTimerBlocked: Boolean,
        val focusTimerUnblockAtWallMs: Long?
    )

    fun resolve(i: Inputs): PolicyDecision {
        if (i.exempt) return PolicyDecision.Allowed(i.packageName)

        val active = buildList {
            addAll(i.engineCandidates)
            if (i.parentDailyExhausted) add(BlockCandidate(BlockReason.PARENT_DAILY_LIMIT, i.parentDailyResetsAtWallMs))
            if (i.focusTimerBlocked) add(BlockCandidate(BlockReason.FOCUS_TIMER, i.focusTimerUnblockAtWallMs))
        }.filter { !it.reason.isParent || i.parentControlsActive }

        if (active.isEmpty()) return PolicyDecision.Allowed(i.packageName)

        val top = active.minByOrNull { it.reason.ordinal }!!
        val unblockAt = if (active.any { it.unblockAtWallMs == null }) null
        else active.maxOf { it.unblockAtWallMs!! }
        return PolicyDecision.Blocked(i.packageName, top.reason, unblockAt)
    }
}
