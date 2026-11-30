package com.scrollguard.engine

import java.time.LocalDateTime
import java.time.ZoneId

/** Fully controllable clock: elapsed and wall advance together unless changed independently. */
class FakeClock(
    var elapsed: Long = 1_000_000L,
    var wall: Long = LocalDateTime.of(2026, 11, 30, 10, 0).atZone(ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli(),
    var boot: Int? = 7,
    var autoTime: Boolean = false,
    var zone: ZoneId = ZoneId.of("Asia/Kolkata")
) : EngineClock {
    override fun elapsedRealtimeMs() = elapsed
    override fun wallTimeMs() = wall
    override fun bootCount() = boot
    override fun isAutoTimeEnabled() = autoTime
    override fun zoneId(): ZoneId = zone

    /** Real time passes: both clocks move. */
    fun advance(ms: Long) { elapsed += ms; wall += ms }

    /** Device powered off for [offMs] then booted: elapsed restarts near 0, boot count increments. */
    fun reboot(offMs: Long, uptimeAfterBootMs: Long = 30_000L) {
        wall += offMs + uptimeAfterBootMs
        elapsed = uptimeAfterBootMs
        boot = boot?.plus(1)
    }

    /** User edits the wall clock by hand. */
    fun setWallBy(deltaMs: Long) { wall += deltaMs }

    companion object {
        const val MIN = 60_000L
        const val HOUR = 60 * MIN
    }
}
