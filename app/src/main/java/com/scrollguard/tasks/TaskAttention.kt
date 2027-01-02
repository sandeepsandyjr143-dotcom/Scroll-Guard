package com.scrollguard.tasks

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * How a due ATTENTION task can interrupt. Only supported Android mechanisms:
 *  - BLOCKING_SCREEN: the user granted "Display over other apps", so the reminder screen opens
 *    over other apps and over (never instead of) the lock screen.
 *  - HEADS_UP: high-importance heads-up notification only — the reliable fallback.
 *  - NOTIFICATIONS_OFF: nothing can be shown; the Tasks screen says so.
 * No full-screen intent (1.0 Play build) and never Accessibility to launch reminders.
 */
enum class AttentionCapability { BLOCKING_SCREEN, HEADS_UP, NOTIFICATIONS_OFF }

/** Distinct user operations on a reminder; none implies another. */
enum class ReminderAction { START_NOW, SNOOZE, COMPLETE }

/** Authoritative reminder state for the UI (Antigravity contract, DEC22 §tasks). */
data class TaskReminderState(
    val taskId: Long,
    val title: String,
    val notes: String?,
    val scheduledAt: Long,
    val status: TaskStatus,
    val mode: ReminderMode,
    /** Actions valid right now. COMPLETE is also offered while IN_PROGRESS. */
    val actions: Set<ReminderAction>,
    val capability: AttentionCapability
) {
    /** The reminder still wants attention (shown on unlock, kept across process death/reboot). */
    val pending: Boolean get() = status == TaskStatus.DUE || status == TaskStatus.OVERDUE
}

object TaskAttention {
    private const val TAG = "TaskAttention"

    fun capability(context: Context): AttentionCapability {
        if (TaskAlarmScheduler(context).capability(ReminderMode.ATTENTION) == SchedulingCapability.NOTIFICATIONS_DISABLED)
            return AttentionCapability.NOTIFICATIONS_OFF
        return when {
            canBlockScreen(context) -> AttentionCapability.BLOCKING_SCREEN
            else -> AttentionCapability.HEADS_UP
        }
    }

    // ── Blocking reminder (owner decision 2026-12-27) ─────────────────────────────────────
    //
    // With "Display over other apps" granted by the user, Android exempts the app from its
    // background-activity-launch limits, so a due ATTENTION reminder opens TaskReminderActivity
    // directly — over whatever app is in use, and over (never instead of) the lock screen. The
    // screen stays until the user swipes it complete, snoozes it or starts the task: Back is
    // ignored. Home/Recents always work; leaving that way brings it back on a bounded, growing
    // schedule (RESURFACE_DELAYS_MS, 5 returns per delivery), never during a call and never over
    // the phone, Settings, permission, Accessibility or notification screens. The user can turn
    // the return off ([setResurfaceEnabled]). startActivity() returning is NOT proof the screen
    // appeared: [ReminderLaunchHealth] records whether it actually rendered.

    fun canBlockScreen(context: Context): Boolean = Settings.canDrawOverlays(context)

    /** "Display over other apps" settings for this app when not yet granted, else null. */
    fun blockScreenSettings(context: Context): Intent? =
        if (canBlockScreen(context)) null
        else Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))

    /**
     * Xiaomi / Redmi / POCO additionally gate background screens behind "Display pop-up windows
     * while running in the background" (MIUI/HyperOS permission editor). Null on other phones or
     * when the editor cannot be resolved.
     */
    fun xiaomiPopupSettings(context: Context): Intent? {
        if (!Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)) return null
        val editor = Intent("miui.intent.action.APP_PERM_EDITOR").putExtra("extra_pkgname", context.packageName)
        return editor.takeIf { it.resolveActivity(context.packageManager) != null }
            ?: Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
    }

    /** A call is ringing or in progress: the reminder never covers the call screen. */
    fun inCall(context: Context): Boolean {
        val mode = (context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager)?.mode
        return mode == android.media.AudioManager.MODE_IN_CALL || mode == android.media.AudioManager.MODE_RINGTONE ||
            mode == android.media.AudioManager.MODE_IN_COMMUNICATION
    }

    /** Growing delays between returns after the user leaves via Home/Recents (bounded: 5). */
    val RESURFACE_DELAYS_MS = longArrayOf(5_000L, 15_000L, 30_000L, 60_000L, 120_000L)
    val MAX_RESURFACE: Int get() = RESURFACE_DELAYS_MS.size
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private const val PREFS_BLOCK = "mm_task_block"
    private const val KEY_RESURFACE = "resurface_enabled"
    private const val KEY_BUDGET_PREFIX = "budget_"

    /** Pure: delay before return number [count] (0-based), or null when the budget is spent. */
    fun resurfaceDelay(count: Int): Long? = RESURFACE_DELAYS_MS.getOrNull(count)

    /** User control (UI contract): bring a left reminder back. Default on. */
    fun resurfaceEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_BLOCK, Context.MODE_PRIVATE).getBoolean(KEY_RESURFACE, true)

    fun setResurfaceEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_BLOCK, Context.MODE_PRIVATE).edit().putBoolean(KEY_RESURFACE, enabled).apply()
    }

    /** Pure: what a reminder must never cover (brief: always keep emergency services, calls,
     *  navigation, permission, Accessibility and notification settings reachable). */
    fun isProtectedSurface(pkg: String?, defaultDialer: String?): Boolean {
        if (pkg == null) return false
        if (pkg == defaultDialer) return true
        return pkg in PROTECTED_PACKAGES || PROTECTED_FRAGMENTS.any { pkg.contains(it) }
    }

    private val PROTECTED_PACKAGES = setOf(
        "com.android.settings", "com.android.systemui", "com.android.phone", "com.android.server.telecom",
        "com.android.incallui", "com.android.emergency", "com.google.android.apps.safetyhub",
        "com.android.permissioncontroller", "com.google.android.permissioncontroller",
        "com.android.packageinstaller", "com.google.android.packageinstaller",
        "com.miui.securitycenter", "com.android.contacts", "com.google.android.contacts"
    )
    private val PROTECTED_FRAGMENTS = listOf("dialer", "emergency", "incallui", "telecom")

    private fun defaultDialer(context: Context): String? = runCatching {
        (context.getSystemService(Context.TELECOM_SERVICE) as? android.telecom.TelecomManager)?.defaultDialerPackage
    }.getOrNull()

    /** Pure: whether a reminder in [status]/[mode] still holds the screen. */
    fun holdsScreen(status: TaskStatus, mode: ReminderMode): Boolean =
        mode == ReminderMode.ATTENTION && (status == TaskStatus.DUE || status == TaskStatus.OVERDUE)

    /** Task id of the reminder screen while it is resumed (main thread), else null. */
    @Volatile var visibleReminderTaskId: Long? = null

    // ── Is it safe to take the screen right now? ──────────────────────────────────────────
    //
    // The reminder only interrupts when MinuteMine actually knows what is on screen. Unknown or
    // stale foreground information (Accessibility off, service disconnected, no recent window
    // event) never counts as "safe": the reminder then stays a heads-up notification.

    /** How old the Accessibility foreground observation may be (idle tick is 15 s). */
    const val FOREGROUND_MAX_AGE_MS = 45_000L

    /**
     * Pure: whether the reminder screen may open. Screen off: nobody is using any surface, so the
     * screen may wake over the lock screen. Screen on: only over a known, unprotected app.
     */
    fun mayInterrupt(screenInteractive: Boolean, foreground: String?, defaultDialer: String?): Boolean =
        if (!screenInteractive) true else foreground != null && !isProtectedSurface(foreground, defaultDialer)

    /** The app on screen from fresh evidence only, else null (unknown). */
    private fun knownForeground(app: Context): String? {
        val fromService = if (com.scrollguard.BlockerAccessibilityService.isRuntimeConnected)
            com.scrollguard.engine.android.EnforcementCoordinator.foregroundIfFresh(
                android.os.SystemClock.elapsedRealtime(), FOREGROUND_MAX_AGE_MS) else null
        return fromService ?: usageStatsForeground(app)
    }

    /**
     * Fallback when Accessibility is off: the last app Android's usage events report as resumed
     * and not paused since (needs Usage access; empty without it). Best effort only.
     */
    private fun usageStatsForeground(app: Context): String? = runCatching {
        val usm = app.getSystemService(android.app.usage.UsageStatsManager::class.java) ?: return null
        val now = System.currentTimeMillis()
        val events = usm.queryEvents(now - 6 * 60 * 60_000L, now)
        val e = android.app.usage.UsageEvents.Event()
        var last: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            when (e.eventType) {
                1 -> last = e.packageName                      // ACTIVITY_RESUMED (MOVE_TO_FOREGROUND)
                2 -> if (e.packageName == last) last = null    // ACTIVITY_PAUSED (MOVE_TO_BACKGROUND)
            }
        }
        last
    }.getOrNull()

    /**
     * Opens the blocking reminder screen now. False when not permitted, a call is active or the
     * user is on a protected screen. While another reminder is on screen it is not replaced: the
     * open screen shows the next one after the current one is handled (deterministic order).
     * True only means the launch was requested; [ReminderLaunchHealth] confirms it rendered.
     */
    fun showBlockingReminder(context: Context, taskId: Long): Boolean {
        val app = context.applicationContext
        if (!canBlockScreen(app) || inCall(app)) return false
        val interactive = (app.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager)?.isInteractive ?: true
        if (!mayInterrupt(interactive, if (interactive) knownForeground(app) else null, defaultDialer(app))) return false
        val visible = visibleReminderTaskId
        if (visible != null && visible != taskId) return true // queued behind the visible reminder
        return runCatching {
            ReminderLaunchHealth.onRequested(app, taskId)
            app.startActivity(TaskNotifier.reminderIntent(app, taskId).putExtra(ReminderLaunchHealth.EXTRA_DIRECT_LAUNCH, true))
            main.postDelayed({ ReminderLaunchHealth.verify(app, taskId) }, ReminderLaunchHealth.RENDER_TIMEOUT_MS)
            true
        }.onFailure { Log.w(TAG, "Blocking reminder could not open", it) }.getOrDefault(false)
    }

    // ── Re-show budget: MAX_RESURFACE returns per delivery ───────────────────────────────
    //
    // Stored per task as "<delivery stamp>:<returns used>" so it survives process death, and so
    // only a genuinely new delivery (a new stamp) starts a new budget. Unlock re-posts and
    // returns after Home/Recents both spend from the same budget; they never reset it.

    /** Pure: identifies one delivery of [task]. */
    fun deliveryStamp(task: TaskEntity): Long = task.lastDeliveredAt ?: task.nextReminderAt ?: task.scheduledAt

    /** Pure: the budget after a delivery with [stamp], given the stored value. */
    fun budgetOnDelivery(stored: String?, stamp: Long): String =
        if (stored?.substringBefore(':') == stamp.toString()) stored else "$stamp:0"

    /** Pure: (slot index to use, new stored value), or null when the budget is spent. */
    fun claimFromBudget(stored: String?, stamp: Long): Pair<Int, String>? {
        val used = if (stored?.substringBefore(':') == stamp.toString()) stored.substringAfter(':').toIntOrNull() ?: MAX_RESURFACE else 0
        if (used >= MAX_RESURFACE) return null
        return used to "$stamp:${used + 1}"
    }

    private fun budgetPrefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS_BLOCK, Context.MODE_PRIVATE)

    /** A new delivery: its own budget starts (a repeated post of the same delivery keeps it). */
    @Synchronized fun onDelivered(context: Context, task: TaskEntity) {
        val p = budgetPrefs(context)
        val key = KEY_BUDGET_PREFIX + task.id
        p.edit().putString(key, budgetOnDelivery(p.getString(key, null), deliveryStamp(task))).apply()
    }

    /** Spends one return for the current delivery; the slot index, or null when none is left. */
    @Synchronized fun claimResurface(context: Context, task: TaskEntity): Int? {
        if (!resurfaceEnabled(context)) return null
        val p = budgetPrefs(context)
        val key = KEY_BUDGET_PREFIX + task.id
        val (slot, next) = claimFromBudget(p.getString(key, null), deliveryStamp(task)) ?: return null
        p.edit().putString(key, next).apply()
        return slot
    }

    /** The user handled or dismissed the reminder: nothing comes back for this delivery. */
    @Synchronized fun onHandled(context: Context, taskId: Long) {
        val p = budgetPrefs(context)
        val key = KEY_BUDGET_PREFIX + taskId
        val stamp = p.getString(key, null)?.substringBefore(':') ?: return
        p.edit().putString(key, "$stamp:$MAX_RESURFACE").apply()
    }

    /** The user left the reminder without handling it: bring it back later (bounded, growing). */
    fun scheduleResurface(context: Context, taskId: Long) {
        val app = context.applicationContext
        if (!resurfaceEnabled(app) || !canBlockScreen(app)) return
        scope.launch {
            val t = runCatching { TaskRepository(app).get(taskId) }.getOrNull() ?: return@launch
            if (!holdsScreen(t.statusValue(), t.modeValue())) return@launch
            val delay = claimResurface(app, t)?.let(::resurfaceDelay) ?: return@launch
            main.postDelayed({
                scope.launch {
                    val now = runCatching { TaskRepository(app).get(taskId) }.getOrNull() ?: return@launch
                    if (holdsScreen(now.statusValue(), now.modeValue()) && resurfaceEnabled(app)) showBlockingReminder(app, taskId)
                }
            }, delay)
        }
    }

    /** Pure: next reminder still holding the screen after [handledId], oldest first, then id. */
    fun nextPending(tasks: List<TaskEntity>, handledId: Long): TaskEntity? =
        toSurfaceOnUnlock(tasks).filter { it.id != handledId }.minWithOrNull(compareBy({ it.scheduledAt }, { it.id }))

    // ── Alert overlap: two reminders due together alert once, not on top of each other ──
    const val ALERT_GAP_MS = 4_000L
    @Volatile private var lastAlertAt = Long.MIN_VALUE

    /** Pure: whether a new sound/vibration may start at [now] after one at [last]. */
    fun alertAllowed(last: Long, now: Long): Boolean = last == Long.MIN_VALUE || now - last >= ALERT_GAP_MS || now < last

    @Synchronized fun claimAlert(now: Long): Boolean = alertAllowed(lastAlertAt, now).also { if (it) lastAlertAt = now }

    // ── Readiness (brief P2 E): one state, one next step, no need to create tasks first ──

    fun readiness(context: Context): ReminderReadiness {
        val app = context.applicationContext
        val scheduler = TaskAlarmScheduler(app)
        val notificationsOn = scheduler.capability(null) != SchedulingCapability.NOTIFICATIONS_DISABLED
        return ReminderReadiness(
            notifications = notificationsOn,
            attentionChannel = !notificationsOn || scheduler.capability(ReminderMode.ATTENTION) != SchedulingCapability.NOTIFICATIONS_DISABLED,
            exactAlarms = TaskPermissionContract.exactAlarmSettings(app) == null,
            overlay = canBlockScreen(app),
            oemPopupGate = xiaomiPopupSettings(app) != null,
            launch = ReminderLaunchHealth.state(app)
        )
    }

    /** Settings screen that fixes [step] (null when Android offers none). */
    fun recoveryIntent(context: Context, step: ReadinessStep): Intent? {
        val pkg = context.packageName
        return when (step) {
            ReadinessStep.NOTIFICATIONS -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
            ReadinessStep.ATTENTION_CHANNEL -> Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, pkg).putExtra(Settings.EXTRA_CHANNEL_ID, "personal_tasks_attention")
            ReadinessStep.DISPLAY_OVER_APPS -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$pkg"))
            ReadinessStep.OEM_BACKGROUND_POPUP -> xiaomiPopupSettings(context)
            ReadinessStep.EXACT_ALARMS -> TaskPermissionContract.exactAlarmSettings(context)
        }
    }

    /** Pure: which actions a task in [status] accepts. */
    fun actionsFor(status: TaskStatus): Set<ReminderAction> = when (status) {
        TaskStatus.DUE, TaskStatus.OVERDUE, TaskStatus.DELIVERY_FAILED ->
            setOf(ReminderAction.START_NOW, ReminderAction.SNOOZE, ReminderAction.COMPLETE)
        TaskStatus.IN_PROGRESS -> setOf(ReminderAction.SNOOZE, ReminderAction.COMPLETE)
        TaskStatus.SCHEDULED, TaskStatus.SNOOZED -> setOf(ReminderAction.COMPLETE)
        TaskStatus.COMPLETED, TaskStatus.CANCELLED -> emptySet()
    }

    fun state(context: Context, task: TaskEntity): TaskReminderState = TaskReminderState(
        task.id, task.title, task.notes, task.scheduledAt, task.statusValue(), task.modeValue(),
        actionsFor(task.statusValue()), capability(context)
    )

    /** Pure: tasks to surface again after an unlock (attention, delivered, not yet handled). */
    fun toSurfaceOnUnlock(tasks: List<TaskEntity>): List<TaskEntity> = tasks.filter {
        it.modeValue() == ReminderMode.ATTENTION && it.lastDeliveredAt != null &&
            (it.statusValue() == TaskStatus.DUE || it.statusValue() == TaskStatus.OVERDUE)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lastSurfaced = HashMap<Long, Long>()
    private const val RESURFACE_MIN_GAP_MS = 60_000L

    /**
     * Phone unlocked (ACTION_USER_PRESENT, delivered to the accessibility service's existing
     * screen receiver; no polling): re-post each pending attention reminder so Android alerts again —
     * heads-up, or the full-screen screen where the user granted it. Rate-limited per task.
     */
    fun onUserPresent(context: Context) {
        val app = context.applicationContext
        scope.launch {
            try {
                val now = System.currentTimeMillis()
                val repo = TaskRepository(app)
                repo.refreshOverdue(now)
                for (t in toSurfaceOnUnlock(repo.all())) {
                    val last = synchronized(lastSurfaced) { lastSurfaced[t.id] }
                    if (last != null && now - last < RESURFACE_MIN_GAP_MS) continue
                    if (repo.repostPending(t.id)) synchronized(lastSurfaced) { lastSurfaced[t.id] = now }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Unlock resurfacing failed", e)
            }
        }
    }
}
