package com.scrollguard.engine

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Every time source the enforcement engine reads. Injected so the engine is deterministic under
 * plain JVM tests; [com.scrollguard.engine.android.AndroidEngineClock] is the production binding.
 */
interface EngineClock {
    /** Monotonic, includes deep sleep, resets to ~0 on reboot (SystemClock.elapsedRealtime). */
    fun elapsedRealtimeMs(): Long
    /** User-changeable wall clock (System.currentTimeMillis). */
    fun wallTimeMs(): Long
    /** Settings.Global.BOOT_COUNT, or null where the platform/OEM doesn't expose it. */
    fun bootCount(): Int?
    /** True when the wall clock is network-controlled (Settings.Global.AUTO_TIME). */
    fun isAutoTimeEnabled(): Boolean
    fun zoneId(): ZoneId
}

/** Persisted anchor that ties the wall clock to the monotonic clock for one boot session. */
data class ClockAnchor(val bootCount: Int?, val anchorWallMs: Long, val anchorElapsedMs: Long)

interface ClockAnchorStore {
    fun load(): ClockAnchor?
    fun save(anchor: ClockAnchor)
}

class InMemoryClockAnchorStore(private var anchor: ClockAnchor? = null) : ClockAnchorStore {
    override fun load(): ClockAnchor? = anchor
    override fun save(anchor: ClockAnchor) { this.anchor = anchor }
}

/**
 * A wall clock that cannot be moved by the user within a single boot session.
 *
 * Why: the previous parental clock-tamper check compared "boot-time estimates" (wall − elapsed),
 * but that estimate is exactly the quantity a manual clock change moves — so any clock change
 * looked like a reboot and was trusted, resetting daily quotas in both directions.
 *
 * Rules:
 *  - When the wall clock is network-controlled (auto time ON) it is trusted directly and the
 *    anchor follows it — a user cannot set it by hand without first turning auto time off.
 *  - Otherwise, within one boot, trusted time = anchorWall + (elapsed − anchorElapsed): wall-clock
 *    edits have no effect until the next reboot.
 *  - A reboot (BOOT_COUNT change, or elapsed going backwards when BOOT_COUNT is unavailable) is the
 *    only point at which the raw wall clock is re-adopted with auto time off. That residual gap
 *    (reboot + manual clock change) is a documented platform limitation.
 */
class TrustedClock(
    private val clock: EngineClock,
    private val store: ClockAnchorStore,
    /** Re-anchor to an auto-time wall clock only when it drifts more than this from projection. */
    private val reanchorToleranceMs: Long = 2_000L
) {
    @Volatile private var cached: ClockAnchor? = null

    @Synchronized
    fun nowWallMs(): Long {
        val elapsed = clock.elapsedRealtimeMs()
        val wall = clock.wallTimeMs()
        val boot = clock.bootCount()
        val anchor = cached ?: store.load()

        if (anchor == null || isDifferentBoot(anchor, boot, elapsed)) {
            return reanchor(ClockAnchor(boot, wall, elapsed))
        }
        val projected = anchor.anchorWallMs + (elapsed - anchor.anchorElapsedMs)
        if (clock.isAutoTimeEnabled() && kotlin.math.abs(wall - projected) > reanchorToleranceMs) {
            return reanchor(ClockAnchor(boot, wall, elapsed))
        }
        cached = anchor
        return projected
    }

    fun today(): LocalDate = Instant.ofEpochMilli(nowWallMs()).atZone(clock.zoneId()).toLocalDate()

    fun now(): ZonedDateTime = Instant.ofEpochMilli(nowWallMs()).atZone(clock.zoneId())

    /** Wall ms of the next local midnight according to trusted time. */
    fun nextMidnightWallMs(): Long =
        today().plusDays(1).atStartOfDay(clock.zoneId()).toInstant().toEpochMilli()

    /** True if [storedBootCount]/[storedElapsedMs] were recorded during the current boot. */
    fun isSameBoot(storedBootCount: Int?, storedElapsedMs: Long): Boolean {
        val boot = clock.bootCount()
        val elapsed = clock.elapsedRealtimeMs()
        return if (boot != null && storedBootCount != null) boot == storedBootCount
        else elapsed >= storedElapsedMs
    }

    private fun isDifferentBoot(anchor: ClockAnchor, boot: Int?, elapsed: Long): Boolean =
        if (boot != null && anchor.bootCount != null) boot != anchor.bootCount
        else elapsed < anchor.anchorElapsedMs

    private fun reanchor(anchor: ClockAnchor): Long {
        cached = anchor
        store.save(anchor)
        return anchor.anchorWallMs
    }
}
