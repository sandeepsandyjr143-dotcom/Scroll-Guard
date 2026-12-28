package com.scrollguard.tasks

import android.content.Context
import android.os.SystemClock
import android.util.Log

/** One thing the user can fix in Android settings so attention reminders reach them. */
enum class ReadinessStep { NOTIFICATIONS, ATTENTION_CHANNEL, DISPLAY_OVER_APPS, OEM_BACKGROUND_POPUP, FULL_SCREEN, EXACT_ALARMS }

/** What an attention reminder will actually do right now (strongest first). */
enum class ReminderReach {
    /** Takes the screen over other apps; a background launch was seen rendering. */
    BLOCKING_CONFIRMED,
    /** Permissions granted, but no background launch has been seen rendering yet. */
    BLOCKING_UNCONFIRMED,
    /** The last background launch did not render: the phone (e.g. HyperOS pop-up gate) blocked it. */
    BLOCKING_BLOCKED_BY_SYSTEM,
    /** Full screen over the lock screen / screen off; a heads-up while the phone is in use. */
    FULL_SCREEN,
    /** Heads-up notification only. */
    HEADS_UP,
    /** Nothing can be shown. */
    NONE
}

enum class LaunchHealth { UNKNOWN, CONFIRMED, NOT_RENDERED }

/** Brief P2 E: authoritative reminder readiness for the UI (backend contract, see docs/agent-coordination). */
data class ReminderReadiness(
    val notifications: Boolean,
    val attentionChannel: Boolean,
    val exactAlarms: Boolean,
    val fullScreen: Boolean,
    val overlay: Boolean,
    /** The phone has a vendor background pop-up permission MinuteMine cannot read (Xiaomi family). */
    val oemPopupGate: Boolean,
    val launch: LaunchHealth
) {
    val reach: ReminderReach get() = when {
        !notifications || !attentionChannel -> ReminderReach.NONE
        overlay && launch == LaunchHealth.CONFIRMED -> ReminderReach.BLOCKING_CONFIRMED
        overlay && launch == LaunchHealth.NOT_RENDERED -> ReminderReach.BLOCKING_BLOCKED_BY_SYSTEM
        overlay -> ReminderReach.BLOCKING_UNCONFIRMED
        fullScreen -> ReminderReach.FULL_SCREEN
        else -> ReminderReach.HEADS_UP
    }

    /**
     * Every step still open, in the order to fix them. The vendor pop-up step stays listed until
     * a background launch was seen rendering (it cannot be read), and comes back when one fails.
     */
    val missing: List<ReadinessStep> get() = buildList {
        if (!notifications) add(ReadinessStep.NOTIFICATIONS)
        else if (!attentionChannel) add(ReadinessStep.ATTENTION_CHANNEL)
        if (!overlay) add(ReadinessStep.DISPLAY_OVER_APPS)
        if (overlay && launch != LaunchHealth.CONFIRMED && (oemPopupGate || launch == LaunchHealth.NOT_RENDERED)) add(ReadinessStep.OEM_BACKGROUND_POPUP)
        if (!fullScreen) add(ReadinessStep.FULL_SCREEN)
        if (!exactAlarms) add(ReadinessStep.EXACT_ALARMS)
    }

    val nextStep: ReadinessStep? get() = missing.firstOrNull()
}

/**
 * startActivity() returning is not proof the reminder became visible (brief P2 D): HyperOS, for
 * one, silently drops background launches without its pop-up permission. A launch request is
 * recorded, TaskReminderActivity reports when it actually resumed, and [verify] classifies the
 * outcome. Local only; nothing about other apps is recorded.
 */
object ReminderLaunchHealth {
    private const val TAG = "ReminderLaunch"
    private const val PREFS = "mm_task_launch"
    const val RENDER_TIMEOUT_MS = 4_000L

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Pure: the outcome of a request at [requestedAt] given the last render at [renderedAt]. */
    fun classify(requestedAt: Long, renderedAt: Long, now: Long, timeoutMs: Long = RENDER_TIMEOUT_MS): LaunchHealth? = when {
        requestedAt <= 0L -> null
        renderedAt >= requestedAt -> LaunchHealth.CONFIRMED
        now - requestedAt >= timeoutMs -> LaunchHealth.NOT_RENDERED
        else -> null // still waiting
    }

    fun onRequested(context: Context, taskId: Long) {
        prefs(context).edit().putLong("req_$taskId", SystemClock.elapsedRealtime()).apply()
    }

    /** Extra on the intent of a direct (background) launch; a notification tap does not carry it. */
    const val EXTRA_DIRECT_LAUNCH = "com.scrollguard.tasks.DIRECT_LAUNCH"

    /** TaskReminderActivity.onResume for a direct launch it was asked to make. */
    fun onRendered(context: Context, taskId: Long) {
        val p = prefs(context)
        if (p.getLong("req_$taskId", 0L) <= 0L) return
        p.edit().putLong("ren_$taskId", SystemClock.elapsedRealtime()).putString("state", LaunchHealth.CONFIRMED.name).apply()
    }

    fun verify(context: Context, taskId: Long) {
        val p = prefs(context)
        val outcome = classify(p.getLong("req_$taskId", 0L), p.getLong("ren_$taskId", 0L), SystemClock.elapsedRealtime()) ?: return
        if (outcome == LaunchHealth.NOT_RENDERED) Log.w(TAG, "Reminder launch requested but not shown within ${RENDER_TIMEOUT_MS} ms")
        p.edit().putString("state", outcome.name).remove("req_$taskId").remove("ren_$taskId").apply()
    }

    fun state(context: Context): LaunchHealth =
        prefs(context).getString("state", null)?.let { s -> LaunchHealth.values().firstOrNull { it.name == s } } ?: LaunchHealth.UNKNOWN
}
