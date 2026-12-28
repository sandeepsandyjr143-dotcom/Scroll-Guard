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
 * How a due ATTENTION task can interrupt (owner P0, DEC22). Only supported Android mechanisms:
 *  - FULL_SCREEN: a full-screen intent. Android shows the reminder screen over the lock screen /
 *    screen-off; while the phone is in use it shows a heads-up, and the user taps it.
 *  - HEADS_UP: full-screen access not granted (Android 14+ special access): high-importance
 *    heads-up notification only — the reliable fallback.
 *  - NOTIFICATIONS_OFF: nothing can be shown; the Tasks screen says so.
 * MinuteMine never starts the reminder from the background itself (no AccessibilityService or
 * overlay workaround around background-activity-launch or full-screen-intent restrictions).
 */
enum class AttentionCapability { BLOCKING_SCREEN, FULL_SCREEN, HEADS_UP, NOTIFICATIONS_OFF }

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
            canUseFullScreenIntent(context) -> AttentionCapability.FULL_SCREEN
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
    private val resurfaced = HashMap<Long, Int>()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private const val PREFS_BLOCK = "mm_task_block"
    private const val KEY_RESURFACE = "resurface_enabled"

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

    /**
     * Opens the blocking reminder screen now. False when not permitted, a call is active or the
     * user is on a protected screen. While another reminder is on screen it is not replaced: the
     * open screen shows the next one after the current one is handled (deterministic order).
     * True only means the launch was requested; [ReminderLaunchHealth] confirms it rendered.
     */
    fun showBlockingReminder(context: Context, taskId: Long): Boolean {
        val app = context.applicationContext
        if (!canBlockScreen(app) || inCall(app)) return false
        if (isProtectedSurface(com.scrollguard.engine.android.EnforcementCoordinator.lastForegroundPackage, defaultDialer(app))) return false
        val visible = visibleReminderTaskId
        if (visible != null && visible != taskId) return true // queued behind the visible reminder
        return runCatching {
            ReminderLaunchHealth.onRequested(app, taskId)
            app.startActivity(TaskNotifier.reminderIntent(app, taskId).putExtra(ReminderLaunchHealth.EXTRA_DIRECT_LAUNCH, true))
            main.postDelayed({ ReminderLaunchHealth.verify(app, taskId) }, ReminderLaunchHealth.RENDER_TIMEOUT_MS)
            true
        }.onFailure { Log.w(TAG, "Blocking reminder could not open", it) }.getOrDefault(false)
    }

    /** A new delivery: the re-show budget starts again. */
    fun onDelivered(taskId: Long) = synchronized(resurfaced) { resurfaced.remove(taskId) }

    /** The user handled the reminder: no return is pending any more. */
    fun onHandled(taskId: Long) = synchronized(resurfaced) { resurfaced[taskId] = MAX_RESURFACE }

    /** The user left the reminder without handling it: bring it back later (bounded, growing). */
    fun scheduleResurface(context: Context, taskId: Long) {
        val app = context.applicationContext
        if (!resurfaceEnabled(app) || !canBlockScreen(app)) return
        val count = synchronized(resurfaced) { (resurfaced[taskId] ?: 0).also { resurfaced[taskId] = it + 1 } }
        val delay = resurfaceDelay(count) ?: return
        main.postDelayed({
            scope.launch {
                val t = runCatching { TaskRepository(app).get(taskId) }.getOrNull() ?: return@launch
                if (holdsScreen(t.statusValue(), t.modeValue()) && resurfaceEnabled(app)) showBlockingReminder(app, taskId)
            }
        }, delay)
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
            fullScreen = canUseFullScreenIntent(app),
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
            ReadinessStep.FULL_SCREEN -> fullScreenSettings(context)
            ReadinessStep.EXACT_ALARMS -> TaskPermissionContract.exactAlarmSettings(context)
        }
    }

    fun canUseFullScreenIntent(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 34) context.getSystemService(NotificationManager::class.java)?.canUseFullScreenIntent() == true
        else true // declared install-time permission below Android 14

    /** Settings page where the user can grant full-screen reminders (Android 14+), else null. */
    fun fullScreenSettings(context: Context): Intent? =
        if (Build.VERSION.SDK_INT >= 34 && !canUseFullScreenIntent(context))
            Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${context.packageName}"))
        else null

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
                    if (TaskNotifier(app).post(t)) synchronized(lastSurfaced) { lastSurfaced[t.id] = now }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Unlock resurfacing failed", e)
            }
        }
    }
}
