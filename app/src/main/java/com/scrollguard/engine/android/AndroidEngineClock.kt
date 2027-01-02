package com.scrollguard.engine.android

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import com.scrollguard.engine.ClockAnchor
import com.scrollguard.engine.ClockAnchorStore
import com.scrollguard.engine.EngineClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.time.ZoneId

class AndroidEngineClock(context: Context) : EngineClock {
    private val resolver = context.applicationContext.contentResolver

    override fun elapsedRealtimeMs(): Long = SystemClock.elapsedRealtime()
    override fun wallTimeMs(): Long = System.currentTimeMillis()

    /** Settings.Global.BOOT_COUNT (API 24+); some OEM builds omit it — then null. */
    override fun bootCount(): Int? = try {
        Settings.Global.getInt(resolver, Settings.Global.BOOT_COUNT, -1).takeIf { it >= 0 }
    } catch (e: Exception) { null }

    override fun isAutoTimeEnabled(): Boolean = try {
        Settings.Global.getInt(resolver, Settings.Global.AUTO_TIME, 0) == 1
    } catch (e: Exception) { false }

    override fun zoneId(): ZoneId = ZoneId.systemDefault()
}

class SharedPrefsClockAnchorStore(context: Context) : ClockAnchorStore {
    private val prefs = context.applicationContext.getSharedPreferences("sg_trusted_clock", Context.MODE_PRIVATE)

    override fun load(): ClockAnchor? {
        if (!prefs.contains("anchorWall")) return null
        val boot = prefs.getInt("bootCount", -1)
        return ClockAnchor(boot.takeIf { it >= 0 }, prefs.getLong("anchorWall", 0L), prefs.getLong("anchorElapsed", 0L))
    }

    override fun save(anchor: ClockAnchor) {
        if (!com.scrollguard.data.DataDeletionGate.writesAllowed) return
        prefs.edit()
            .putInt("bootCount", anchor.bootCount ?: -1)
            .putLong("anchorWall", anchor.anchorWallMs)
            .putLong("anchorElapsed", anchor.anchorElapsedMs)
            .apply()
    }
}

/**
 * Process-lifetime scope for persistence work that must outlive the component that triggered it
 * (e.g. the final usage flush in AccessibilityService.onDestroy — previously launched on the
 * service's own scope and then cancelled on the very next line, silently losing up to 15 s of
 * counted time on every service stop).
 */
object CoreScope {
    val io: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
}
