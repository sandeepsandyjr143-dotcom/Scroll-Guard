package com.scrollguard.sleep

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.Telephony
import android.util.Log
import androidx.core.content.ContextCompat
import com.scrollguard.apps.InstalledAppRepository
import com.scrollguard.commitment.CommitmentSettings
import com.scrollguard.engine.BlockCandidate
import com.scrollguard.engine.sleep.LiveSleep
import com.scrollguard.engine.sleep.SleepNight
import com.scrollguard.engine.sleep.SleepNightPolicy
import com.scrollguard.engine.sleep.SleepPhase
import com.scrollguard.engine.sleep.SleepPolicy
import com.scrollguard.engine.sleep.SleepSchedule
import com.scrollguard.engine.sleep.SleepWindows
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId

/**
 * Authoritative Sleep Mode engine state on Android (docs/architecture/SLEEP_MODE.md).
 *
 * - Settings are the user's, written by the Sleep UI to `minutemine_sleep_ui_prefs`
 *   (docs/architecture/PERSONAL_UI_CONTRACT.md). This object only reads them.
 * - The night (and its shared free-time wallet) is persisted in `mm_sleep_core` on every change,
 *   so Recent Apps, process death and reboot never reset the balance.
 * - "Use my free time" is an explicit, in-memory grant for one package, set only by the
 *   package-scoped broadcast from BlockActivity. It ends on screen-off/lock or when another real
 *   app comes to the front, so the wallet is never spent by an app the user did not choose.
 *
 * All calls come from the main thread (accessibility service / coordinator) except the receiver.
 */
object SleepModeController {
    private const val TAG = "SleepMode"

    const val UI_PREFS = "minutemine_sleep_ui_prefs"
    private const val CORE_PREFS = "mm_sleep_core"
    private const val KEY_NIGHT = "night"
    private const val KEY_LAST_SEEN = "lastSeenWallMs"

    /**
     * The night (with its free-time wallet) is written off the accessibility main thread, one
     * write at a time, newest state only, with commit() results checked (see [LatestValueWriter]).
     * The in-memory [night] stays authoritative for enforcement meanwhile.
     */
    private val nightWriter = LatestValueWriter<String?>(
        java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "mm-sleep-writer").apply { isDaemon = true } },
        write = { payload -> app.getSharedPreferences(CORE_PREFS, Context.MODE_PRIVATE).edit().putString(KEY_NIGHT, payload).commit() },
        onError = { Log.e(TAG, "Sleep night write failed", it) }
    )

    /** False while the latest night/wallet state could not be written (it is retried). */
    fun nightPersisted(): Boolean = !nightWriter.lastWriteFailed

    /**
     * "Delete all app data": stop Sleep persistence before files are erased. Drops unwritten
     * state, waits for an in-flight write, and forgets the night in memory. Writes stay closed
     * ([com.scrollguard.data.DataDeletionGate]) until the app restarts.
     */
    @Synchronized
    fun quiesceForDeletion(): Boolean {
        nightWriter.discardPending()
        night = null
        grantedPackage = null
        return nightWriter.flush()
    }

    /** Same string as BlockActivity.ACTION_USE_SLEEP_FREE_TIME in the UI contract. */
    const val ACTION_USE_FREE_TIME = "com.scrollguard.action.USE_SLEEP_FREE_TIME"
    const val EXTRA_PACKAGE = "extra_blocked_package"

    /** A restart after this long without a heartbeat during a night marks it partially covered. */
    private const val COVERAGE_GAP_MS = 10 * 60_000L
    private const val HEARTBEAT_PERSIST_MS = 60_000L
    private const val ESSENTIAL_CACHE_MS = 10 * 60_000L

    /** System surfaces that must stay reachable at night in addition to InstalledAppRepository's
     *  exemptions (launcher, System UI, Settings, installer, default dialer, MinuteMine). */
    private val STATIC_ESSENTIAL = setOf(
        "android", "com.android.systemui", "com.android.settings",
        "com.android.phone", "com.android.server.telecom", "com.android.incallui",
        "com.android.emergency", "com.google.android.apps.safetyhub",
        "com.android.permissioncontroller", "com.google.android.permissioncontroller",
        "com.android.packageinstaller", "com.google.android.packageinstaller",
        "com.android.deskclock", "com.google.android.deskclock", "com.sec.android.app.clockpackage",
        "com.miui.securitycenter", "com.lbe.security.miui"
    )

    private lateinit var app: Context
    @Volatile private var initialized = false
    @Volatile private var schedule: SleepSchedule = SleepSchedule()
    @Volatile private var night: SleepNight? = null
    @Volatile private var grantedPackage: String? = null
    @Volatile private var essentialCache: Set<String> = emptySet()
    @Volatile private var essentialAt = Long.MIN_VALUE
    private var lastHeartbeatPersist = 0L
    private var coverageChecked = false
    private var nowWall: () -> Long = System::currentTimeMillis

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key?.startsWith("report_") == true) return@OnSharedPreferenceChangeListener // our own writes
        schedule = readSchedule()
        essentialAt = Long.MIN_VALUE
        refresh()
        rescheduleBedtime(app)
    }
    private val quietListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "bedtime_reminder") rescheduleBedtime(app)
    }

    private val freeTimeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val pkg = intent.getStringExtra(EXTRA_PACKAGE) ?: return
            useFreeTime(pkg)
        }
    }

    @Synchronized
    fun init(context: Context, trustedNowWallMs: () -> Long) {
        if (initialized) return
        app = context.applicationContext
        nowWall = trustedNowWallMs
        schedule = readSchedule()
        night = decodeNight(app.getSharedPreferences(CORE_PREFS, Context.MODE_PRIVATE).getString(KEY_NIGHT, null))
        app.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE).registerOnSharedPreferenceChangeListener(prefListener)
        app.getSharedPreferences(com.scrollguard.notify.InformationalNotifier.QUIET_PREFS, Context.MODE_PRIVATE)
            .registerOnSharedPreferenceChangeListener(quietListener)
        // NOT_EXPORTED: only MinuteMine's own BlockActivity can grant free time.
        ContextCompat.registerReceiver(app, freeTimeReceiver, IntentFilter(ACTION_USE_FREE_TIME),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        initialized = true
        refresh()
        rescheduleBedtime(app)
    }

    /** Re-plans the single bedtime-reminder alarm from the stored settings. Safe without init. */
    fun rescheduleBedtime(context: Context) {
        val c = context.applicationContext
        val allow = c.getSharedPreferences(com.scrollguard.notify.InformationalNotifier.QUIET_PREFS, Context.MODE_PRIVATE)
            .getBoolean("bedtime_reminder", true)
        com.scrollguard.notify.BedtimeReminder.reschedule(c, readSchedule(c), allow)
    }

    // ── Settings ───────────────────────────────────────────────────────────────────────────

    /** Maps the UI's stored settings (SleepPreferencesStore keys) to the engine schedule. */
    private fun readSchedule(): SleepSchedule = readSchedule(app)

    fun readSchedule(context: Context): SleepSchedule {
        val p = context.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE)
        val days = (p.getString("active_days", "1,2,3,4,5,6,7") ?: "")
            .split(',').mapNotNull { it.trim().toIntOrNull() }.filter { it in 1..7 }
            .map { DayOfWeek.of(it) }.toSet()
        val reminder = p.getInt("reminder_min_before", 15)
        val morning = p.getInt("morning_protection_min", 0)
        return SleepSchedule(
            enabled = p.getBoolean("enabled", false),
            startMinute = p.getInt("bedtime_min", 23 * 60).coerceIn(0, 1439),
            endMinute = p.getInt("wake_min", 7 * 60).coerceIn(0, 1439),
            days = days,
            freeAllowanceMs = p.getInt("free_time_min", 10).coerceIn(0, 60) * 60_000L,
            bedtimeReminderMinutes = reminder.takeIf { it in SleepSchedule.REMINDER_OPTIONS } ?: 15,
            morningProtectionMinutes = morning.takeIf { it in SleepSchedule.MORNING_OPTIONS } ?: 0,
            allowedPackages = p.getStringSet("extra_allowed_pkgs", emptySet())?.toSet() ?: emptySet()
        )
    }

    fun currentSchedule(): SleepSchedule = schedule

    private fun live(nowMs: Long): LiveSleep {
        val s = schedule
        val window = SleepWindows.current(s, Instant.ofEpochMilli(nowMs).atZone(ZoneId.systemDefault()))
        return LiveSleep(window, s.freeAllowanceMs, s.allowedPackages)
    }

    // ── Night lifecycle ────────────────────────────────────────────────────────────────────

    /** Re-evaluates the night; writes the morning report for a finished night. Cheap; ~1 s. */
    @Synchronized
    fun refresh() {
        if (!initialized) return
        val now = nowWall()
        val before = night
        val protect = CommitmentSettings.isEnabled(app)
        var next = SleepNightPolicy.reconcile(before, live(now), now, protect)

        // Coverage: a restart (first refresh in this process) long after the last heartbeat
        // inside an active night means protection was interrupted. Reported, never hidden.
        if (!coverageChecked) {
            coverageChecked = true
            val lastSeen = app.getSharedPreferences(CORE_PREFS, Context.MODE_PRIVATE).getLong(KEY_LAST_SEEN, 0L)
            if (next != null && next.phase(now) == SleepPhase.SLEEP && lastSeen in 1 until now - COVERAGE_GAP_MS &&
                lastSeen < next.endWallMs) next = next.copy(partialCoverage = true)
        }

        // A night replaced by a new one, or simply over, gets its report exactly once.
        if (before != null && !before.reported && (next?.id != before.id || before.isOver(now))) {
            writeReport(before)
            if (next?.id == before.id) next = next.copy(reported = true)
        }
        if (next?.phase(now) != SleepPhase.SLEEP) grantedPackage = null
        if (next != before) save(next)
        heartbeat(now)
    }

    private fun heartbeat(now: Long) {
        val up = SystemClock.elapsedRealtime()
        if (up - lastHeartbeatPersist < HEARTBEAT_PERSIST_MS) return
        lastHeartbeatPersist = up
        if (!com.scrollguard.data.DataDeletionGate.writesAllowed) return
        app.getSharedPreferences(CORE_PREFS, Context.MODE_PRIVATE).edit().putLong(KEY_LAST_SEEN, now).apply()
    }

    /** A verified change (commitment challenge passed): tonight follows the current settings. */
    @Synchronized
    fun applyVerifiedChange() {
        if (!initialized) return
        val now = nowWall()
        save(SleepNightPolicy.applyVerified(night, live(now), now))
        refresh()
    }

    /** True when saved settings are weaker than tonight's protected night and so wait for the
     *  next night (or a verified ApplySleepChangeTonight). */
    @Synchronized
    fun hasDeferredChangesTonight(): Boolean {
        if (!changesNeedVerificationTonight()) return false
        val now = nowWall()
        val n = night ?: return false
        return SleepNightPolicy.applyVerified(n, live(now), now) != n
    }

    /** Whether editing Sleep settings now needs verification to take effect tonight. */
    fun changesNeedVerificationTonight(): Boolean =
        initialized && CommitmentSettings.isEnabled(app) && night?.phase(nowWall()) == SleepPhase.SLEEP

    // ── Decisions ──────────────────────────────────────────────────────────────────────────

    fun isEssential(packageName: String): Boolean =
        InstalledAppRepository.isExempt(app, packageName) || packageName in essentialPackages() ||
            !isLaunchable(packageName)

    /**
     * Sleep restricts only apps a person can open from the launcher. A package with no launcher
     * entry is a system component (launcher search / "App finder", keyboards, OEM services) and is
     * never blocked at night — device finding on HyperOS, where Sleep paused the launcher's App
     * finder. Package visibility comes from the manifest's LAUNCHER `<queries>`.
     */
    private fun isLaunchable(packageName: String): Boolean = launchableCache.getOrPut(packageName) {
        runCatching { app.packageManager.getLaunchIntentForPackage(packageName) != null }.getOrDefault(false)
    }
    private val launchableCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    private fun essentialPackages(): Set<String> {
        val now = SystemClock.elapsedRealtime()
        if (now - essentialAt < ESSENTIAL_CACHE_MS && essentialCache.isNotEmpty()) return essentialCache
        val pm = app.packageManager
        launchableCache.clear() // same refresh window: newly installed apps are re-checked
        val out = HashSet(STATIC_ESSENTIAL)
        try { Telephony.Sms.getDefaultSmsPackage(app)?.let(out::add) } // no SMS permission needed
        catch (e: Exception) { Log.w(TAG, "Default SMS resolution failed", e) }
        for (action in listOf(AlarmClock.ACTION_SHOW_ALARMS, AlarmClock.ACTION_SET_ALARM, AlarmClock.ACTION_SHOW_TIMERS)) {
            try {
                pm.queryIntentActivities(Intent(action), PackageManager.MATCH_DEFAULT_ONLY)
                    .mapNotNullTo(out) { it.activityInfo?.packageName }
            } catch (e: Exception) { Log.w(TAG, "Clock resolution failed for $action", e) }
        }
        essentialCache = out
        essentialAt = now
        return out
    }

    /** The Sleep restriction for [packageName], if any. */
    fun candidateFor(packageName: String, hasPersonalRule: Boolean): BlockCandidate? {
        if (!initialized) return null
        val n = night ?: return null
        val now = nowWall()
        if (n.phase(now) == SleepPhase.OFF) return null
        return SleepPolicy.candidate(n, now, packageName, isEssential(packageName), hasPersonalRule,
            freeTimeChosen = grantedPackage == packageName)
    }

    /** True while Sleep needs the 1 s tick: a night is running or about to start. */
    fun needsFastTick(): Boolean {
        if (!initialized || !schedule.enabled) return false
        val now = nowWall()
        if (night?.phase(now)?.let { it != SleepPhase.OFF } == true) return true
        val next = SleepWindows.next(schedule, Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()))
        return next != null && next.startWallMs - now in 0..16_000L
    }

    // ── Free-time wallet ───────────────────────────────────────────────────────────────────

    /** Only via the user's explicit "Use my free time" on the block screen. */
    @Synchronized
    fun useFreeTime(packageName: String) {
        if (!initialized) return
        val n = night ?: return
        if (n.phase(nowWall()) != SleepPhase.SLEEP || n.remainingMs() <= 0 || isEssential(packageName)) return
        grantedPackage = packageName
        Log.i(TAG, "Free time chosen")
    }

    /**
     * Foreground observation (after accounting has closed the previous span). The grant ends when
     * the screen is off/locked or a different real app is in front. MinuteMine's own screens and
     * System UI (notification shade) do not end it.
     */
    fun onForeground(foreground: String?, interactive: Boolean, keyguardLocked: Boolean) {
        val g = grantedPackage ?: return
        if (!interactive || keyguardLocked) { grantedPackage = null; return }
        if (foreground == null || foreground == g || foreground == app.packageName ||
            foreground == "com.android.systemui") return
        grantedPackage = null
    }

    /** Whether time in [packageName] right now is eligible to spend the wallet. */
    fun spends(packageName: String): Boolean =
        initialized && SleepPolicy.spends(night, nowWall(), packageName, isEssential(packageName),
            freeTimeChosen = grantedPackage == packageName)

    /** Credits [durationMs] of real foreground use of [packageName] against the shared wallet. */
    @Synchronized
    fun credit(packageName: String, durationMs: Long) {
        if (!spends(packageName)) return
        val n = night ?: return
        val spent = SleepNightPolicy.spend(n, durationMs, nowWall())
        if (spent != n) save(spent)
        if (spent.remainingMs() <= 0) grantedPackage = null
    }

    /** A genuine reopening attempt of a sleep-restricted app (for the morning report). */
    @Synchronized
    fun recordAttempt() {
        val n = night ?: return
        if (n.phase(nowWall()) != SleepPhase.SLEEP) return
        save(n.copy(attempts = n.attempts + 1))
    }

    /**
     * Settings › Clear local data: deletes Sleep history (the last morning report). A night that
     * is still running is kept — clearing it would hand out a fresh allowance mid-night.
     */
    @Synchronized
    fun clearHistory(context: Context) {
        val c = context.applicationContext
        c.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE).edit().apply {
            listOf("report_status", "report_allowance_min", "report_used_min", "report_bed_min",
                "report_wake_min", "report_ts", "report_attempts").forEach { remove(it) }
        }.commit().let { check(it) { "Sleep report" } }
        if (!initialized) return
        val n = night ?: return
        if (n.isOver(nowWall())) save(null)
    }

    /** Values for the block screen (UI contract §2). */
    data class BlockInfo(val allowanceMin: Int, val remainingMin: Int, val endsAtMinuteOfDay: Int, val remainingMs: Long)

    fun blockInfo(): BlockInfo? {
        val n = night ?: return null
        val end = Instant.ofEpochMilli(n.endWallMs).atZone(ZoneId.systemDefault())
        // Remaining rounds UP: 30 s left is "1 min", never a false "exhausted".
        return BlockInfo((n.allowanceMs / 60_000L).toInt(), ((n.remainingMs() + 59_999L) / 60_000L).toInt(),
            end.hour * 60 + end.minute, n.remainingMs())
    }

    fun currentNight(): SleepNight? = night

    // ── Morning report (UI contract §3: measured values only) ──────────────────────────────

    private fun writeReport(n: SleepNight) {
        if (!com.scrollguard.data.DataDeletionGate.writesAllowed) return
        val zone = ZoneId.systemDefault()
        val start = Instant.ofEpochMilli(n.startWallMs).atZone(zone)
        val end = Instant.ofEpochMilli(n.endWallMs).atZone(zone)
        val status = when {
            n.exitedEarly -> "EARLY_EXIT"
            n.partialCoverage -> "PARTIAL_COVERAGE"
            n.allowanceMs == 0L -> "ZERO_ALLOWANCE"
            else -> "RECORDED"
        }
        app.getSharedPreferences(UI_PREFS, Context.MODE_PRIVATE).edit()
            .putString("report_status", status)
            .putInt("report_allowance_min", (n.allowanceMs / 60_000L).toInt())
            .putInt("report_used_min", ((n.usedMs + 30_000L) / 60_000L).toInt())
            .putInt("report_bed_min", start.hour * 60 + start.minute)
            .putInt("report_wake_min", end.hour * 60 + end.minute)
            .putLong("report_ts", n.endWallMs)
            .putInt("report_attempts", n.attempts)
            .apply()
    }

    // ── Persistence ────────────────────────────────────────────────────────────────────────

    private fun save(n: SleepNight?) {
        night = n
        if (!com.scrollguard.data.DataDeletionGate.writesAllowed) return
        nightWriter.submit(n?.let(::encodeNight))
    }

    internal fun encodeNight(n: SleepNight): String = JSONObject()
        .put("id", n.id).put("start", n.startWallMs).put("end", n.endWallMs).put("morningEnd", n.morningEndWallMs)
        .put("allowance", n.allowanceMs).put("allowed", JSONArray(n.allowedPackages.toList()))
        .put("used", n.usedMs).put("endedEarlyAt", n.endedEarlyAtWallMs ?: -1L)
        .put("exitedEarly", n.exitedEarly).put("partial", n.partialCoverage).put("reported", n.reported)
        .put("attempts", n.attempts)
        .toString()

    internal fun decodeNight(s: String?): SleepNight? = try {
        s?.let {
            val o = JSONObject(it)
            val allowed = o.getJSONArray("allowed").let { a -> (0 until a.length()).map(a::getString).toSet() }
            SleepNight(o.getString("id"), o.getLong("start"), o.getLong("end"), o.getLong("morningEnd"),
                o.getLong("allowance"), allowed, o.getLong("used"),
                o.getLong("endedEarlyAt").takeIf { e -> e >= 0 }, o.getBoolean("exitedEarly"),
                o.getBoolean("partial"), o.getBoolean("reported"), o.optInt("attempts", 0))
        }
    } catch (e: Exception) {
        Log.e(TAG, "Unreadable stored night; starting clean", e)
        null
    }
}
