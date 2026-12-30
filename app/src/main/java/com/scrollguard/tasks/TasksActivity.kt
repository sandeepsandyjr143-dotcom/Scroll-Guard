package com.scrollguard.tasks

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.PopupMenu
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.scrollguard.R
import com.scrollguard.applyEdgeToEdge
import com.scrollguard.databinding.ActivityTasksBinding
import com.scrollguard.databinding.DialogTaskFormBinding
import com.scrollguard.onboarding.OnboardingRepository
import kotlinx.coroutines.launch
import java.util.Calendar

class TasksActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTasksBinding
    private lateinit var repository: TaskRepository
    private lateinit var adapter: TaskAdapter
    private var currentTasks: List<TaskEntity> = emptyList()
    private var activeFilter: TaskFilter = TaskFilter.ALL

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTasksBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyEdgeToEdge(binding.root)

        repository = TaskRepository(this)

        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.toolbar.setOnMenuItemClickListener { item ->
            if (item.itemId == R.id.action_clear_history) {
                confirmClearHistory()
                true
            } else false
        }

        binding.tvTodayDate.text = TaskTimeFormatter.formatHeaderDate()
        binding.tvTasksMotivation.text = OnboardingRepository(this).messageContext()

        adapter = TaskAdapter(
            onCardClick = { task ->
                if (task.statusValue() in setOf(TaskStatus.DUE, TaskStatus.OVERDUE, TaskStatus.IN_PROGRESS, TaskStatus.DELIVERY_FAILED)) {
                    startActivity(TaskReminderActivity.createIntent(this, task.id))
                } else {
                    showActionsDialog(task)
                }
            },
            onPrimaryAction = { task ->
                if (task.statusValue() in setOf(TaskStatus.DUE, TaskStatus.OVERDUE, TaskStatus.DELIVERY_FAILED)) {
                    startActivity(TaskReminderActivity.createIntent(this, task.id))
                } else {
                    lifecycleScope.launch { completeAndReport(task.id) }
                }
            },
            onMoreClick = { task, anchor -> showOverflowMenu(task, anchor) }
        )

        binding.rvTasks.layoutManager = LinearLayoutManager(this)
        binding.rvTasks.adapter = adapter

        binding.fabAddTask.setOnClickListener { showForm(null) }
        binding.btnCreateFirstTask.setOnClickListener { showForm(null) }

        binding.chipGroupFilter.setOnCheckedStateChangeListener { _, checkedIds ->
            activeFilter = when (checkedIds.firstOrNull()) {
                R.id.chipToday -> TaskFilter.TODAY
                R.id.chipUpcoming -> TaskFilter.UPCOMING
                R.id.chipInProgress -> TaskFilter.IN_PROGRESS
                R.id.chipCompleted -> TaskFilter.COMPLETED
                R.id.chipOverdue -> TaskFilter.OVERDUE
                else -> TaskFilter.ALL
            }
            renderTasks()
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                repository.observeAll().collect { tasks ->
                    currentTasks = tasks
                    renderTasks()
                    intent.getLongExtra(TaskNotifier.EXTRA_OPEN_TASK_ID, -1).takeIf { it > 0 }?.let { id ->
                        intent.removeExtra(TaskNotifier.EXTRA_OPEN_TASK_ID)
                        tasks.firstOrNull { it.id == id }?.let {
                            startActivity(TaskReminderActivity.createIntent(this@TasksActivity, it.id))
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val id = intent.getLongExtra(TaskNotifier.EXTRA_OPEN_TASK_ID, -1)
        if (id > 0) {
            intent.removeExtra(TaskNotifier.EXTRA_OPEN_TASK_ID)
            startActivity(TaskReminderActivity.createIntent(this, id))
        }
    }

    override fun onResume() {
        super.onResume()
        if (::repository.isInitialized) {
            lifecycleScope.launch { repository.refreshOverdue() }
        }
        // Back from a Settings screen opened by the readiness walk: offer the next step.
        if (reminderSetupWalking) showReminderSetupStep()
    }

    // ── Attention reminder readiness walk (backend contract: TaskAttention.readiness) ─────
    private var reminderSetupWalking = false
    private val reminderSetupVisited = HashSet<ReadinessStep>()
    private var reminderSetupDialog: AlertDialog? = null

    private fun showReminderSetupStep() {
        reminderSetupWalking = false
        if (reminderSetupDialog?.isShowing == true) return
        val readiness = TaskAttention.readiness(this)
        val prefs = getSharedPreferences("mm_task_block", MODE_PRIVATE)
        val step = readiness.missing.firstOrNull { s ->
            s !in reminderSetupVisited && (s != ReadinessStep.OEM_BACKGROUND_POPUP ||
                readiness.launch == LaunchHealth.NOT_RENDERED || !prefs.getBoolean("xiaomi_popup_explained", false))
        } ?: return
        val intent = TaskAttention.recoveryIntent(this, step) ?: run { reminderSetupVisited += step; showReminderSetupStep(); return }
        val (title, body, allow, keep) = when (step) {
            ReadinessStep.NOTIFICATIONS -> listOf(getString(R.string.task_ready_notifications_title), getString(R.string.task_ready_notifications_body),
                getString(R.string.task_fullscreen_allow), getString(android.R.string.cancel))
            ReadinessStep.ATTENTION_CHANNEL -> listOf(getString(R.string.task_ready_channel_title), getString(R.string.task_ready_channel_body),
                getString(R.string.task_fullscreen_allow), getString(android.R.string.cancel))
            ReadinessStep.DISPLAY_OVER_APPS -> listOf(getString(R.string.task_block_title), getString(R.string.task_block_body),
                getString(R.string.task_fullscreen_allow), getString(R.string.task_fullscreen_keep))
            ReadinessStep.OEM_BACKGROUND_POPUP -> {
                prefs.edit().putBoolean("xiaomi_popup_explained", true).apply()
                listOf(getString(R.string.task_block_title),
                    if (readiness.launch == LaunchHealth.NOT_RENDERED) getString(R.string.task_ready_popup_blocked_body) else getString(R.string.task_block_xiaomi_body),
                    getString(R.string.task_block_open_popup), getString(android.R.string.cancel))
            }
            ReadinessStep.EXACT_ALARMS -> listOf("Precise reminders",
                "Android may deliver reminders slightly late. You can allow precise alarms in system settings; approximate reminders still work if you decline.",
                "Open settings", "Keep approximate")
        }
        reminderSetupVisited += step
        reminderSetupDialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(body)
            .setNegativeButton(keep, null) // declining ends the walk; nothing is forced
            .setPositiveButton(allow) { _, _ ->
                if (runCatching { startActivity(intent) }.isSuccess) reminderSetupWalking = true
            }
            .show()
    }

    private fun renderTasks() {
        val upcomingCount = currentTasks.count { it.statusValue() in setOf(TaskStatus.SCHEDULED, TaskStatus.SNOOZED) }
        val inProgressCount = currentTasks.count { it.statusValue() in setOf(TaskStatus.DUE, TaskStatus.OVERDUE, TaskStatus.IN_PROGRESS, TaskStatus.DELIVERY_FAILED) }
        val completedCount = currentTasks.count { it.statusValue() == TaskStatus.COMPLETED }

        binding.tvCountUpcoming.text = upcomingCount.toString()
        binding.tvCountInProgress.text = inProgressCount.toString()
        binding.tvCountCompleted.text = completedCount.toString()

        val visible = TaskHistory.filter(currentTasks, activeFilter, System.currentTimeMillis())
        adapter.submitList(visible)
        val isEmpty = visible.isEmpty()
        binding.layoutEmptyTasks.visibility = if (isEmpty) View.VISIBLE else View.GONE
        binding.rvTasks.visibility = if (isEmpty) View.GONE else View.VISIBLE
    }

    /** Deleting a task is permanent (it exists only on this phone), so ask first. */
    private fun confirmDelete(taskId: Long) {
        AlertDialog.Builder(this)
            .setTitle("Delete task?")
            .setMessage("This permanently deletes the task and its reminder from this device.")
            .setNegativeButton("Keep task", null)
            .setPositiveButton("Delete") { _, _ -> lifecycleScope.launch { repository.delete(taskId) } }
            .show()
    }

    private fun confirmClearHistory() {
        AlertDialog.Builder(this)
            .setTitle("Clear completed history")
            .setMessage("Delete completed and cancelled task history from this device?")
            .setNegativeButton("Keep history", null)
            .setPositiveButton("Clear") { _, _ ->
                lifecycleScope.launch { repository.clearHistory() }
            }
            .show()
    }

    private fun showForm(existing: TaskEntity?) {
        val sheet = BottomSheetDialog(this)
        val formBinding = DialogTaskFormBinding.inflate(layoutInflater)
        sheet.setContentView(formBinding.root)

        formBinding.tvFormTitle.text = if (existing == null) "Plan a task" else "Edit task"
        formBinding.etTaskTitle.setText(existing?.title.orEmpty())
        formBinding.etTaskNotes.setText(existing?.notes.orEmpty())

        val calendar = Calendar.getInstance().apply {
            timeInMillis = existing?.nextReminderAt ?: (System.currentTimeMillis() + 3_600_000L)
        }

        fun refreshDateTimeButtons() {
            formBinding.btnPickDate.text = TaskTimeFormatter.formatDayLabel(calendar.timeInMillis)
            formBinding.btnPickTime.text = TaskTimeFormatter.formatTimeOnly(calendar.timeInMillis)
        }
        refreshDateTimeButtons()

        formBinding.btnPickDate.setOnClickListener {
            DatePickerDialog(
                this,
                { _, year, month, day ->
                    calendar.set(year, month, day)
                    refreshDateTimeButtons()
                },
                calendar.get(Calendar.YEAR),
                calendar.get(Calendar.MONTH),
                calendar.get(Calendar.DAY_OF_MONTH)
            ).show()
        }

        formBinding.btnPickTime.setOnClickListener {
            TimePickerDialog(
                this,
                { _, hour, minute ->
                    calendar.set(Calendar.HOUR_OF_DAY, hour)
                    calendar.set(Calendar.MINUTE, minute)
                    calendar.set(Calendar.SECOND, 0)
                    calendar.set(Calendar.MILLISECOND, 0)
                    refreshDateTimeButtons()
                },
                calendar.get(Calendar.HOUR_OF_DAY),
                calendar.get(Calendar.MINUTE),
                false
            ).show()
        }

        val initialAttention = existing?.modeValue() != ReminderMode.GENTLE
        formBinding.toggleReminderMode.check(
            if (initialAttention) R.id.btnModeAttention else R.id.btnModeGentle
        )
        fun updateModeDesc() {
            val isAttention = formBinding.toggleReminderMode.checkedButtonId == R.id.btnModeAttention
            formBinding.tvModeDescription.text = if (isAttention) {
                "High-importance reminder that opens the MinuteMine attention screen."
            } else {
                "Quiet standard notification at the scheduled time."
            }
        }
        updateModeDesc()
        formBinding.toggleReminderMode.addOnButtonCheckedListener { _, _, _ -> updateModeDesc() }

        formBinding.btnCancelForm.setOnClickListener { sheet.dismiss() }

        formBinding.btnSaveForm.setOnClickListener {
            val titleText = formBinding.etTaskTitle.text?.toString().orEmpty()
            val notesText = formBinding.etTaskNotes.text?.toString()
            val mode = if (formBinding.toggleReminderMode.checkedButtonId == R.id.btnModeAttention) {
                ReminderMode.ATTENTION
            } else {
                ReminderMode.GENTLE
            }
            val input = TaskInput(titleText, notesText, calendar.timeInMillis, mode)

            lifecycleScope.launch {
                val result = if (existing == null) repository.create(input) else repository.edit(existing.id, input)
                when (result) {
                    is TaskSaveResult.Saved -> {
                        sheet.dismiss()
                        val timeLabel = TaskTimeFormatter.formatTimeOnly(calendar.timeInMillis)
                        val msg = if (result.scheduling.capability == SchedulingCapability.PRECISE) {
                            "It's on your schedule. We'll remind you at $timeLabel."
                        } else {
                            "It's on your schedule for $timeLabel (approximate delivery under current Android settings)."
                        }
                        Toast.makeText(this@TasksActivity, msg, Toast.LENGTH_LONG).show()
                        if (mode == ReminderMode.ATTENTION) {
                            // Brief P2 E: one readiness walk (next missing step, continued on return
                            // from Settings) instead of a different dialog after each saved task.
                            reminderSetupVisited.clear()
                            showReminderSetupStep()
                        } else if (result.scheduling.capability == SchedulingCapability.APPROXIMATE) {
                            TaskPermissionContract.exactAlarmSettings(this@TasksActivity)?.let { settings ->
                                AlertDialog.Builder(this@TasksActivity)
                                    .setTitle("Precise reminders")
                                    .setMessage("Android may deliver this reminder slightly after $timeLabel. You can allow precise alarms in system settings; approximate reminders still work if you decline.")
                                    .setNegativeButton("Keep approximate", null)
                                    .setPositiveButton("Open settings") { _, _ -> startActivity(settings) }
                                    .show()
                            }
                        }
                    }
                    is TaskSaveResult.Rejected -> showSaveFailure(result)
                }
            }
        }

        sheet.show()
    }

    private fun showSaveFailure(failure: TaskSaveResult.Rejected) {
        val settings = when (failure.capability) {
            SchedulingCapability.NOTIFICATIONS_DISABLED -> TaskPermissionContract.notificationSettings(this)
            SchedulingCapability.APPROXIMATE -> TaskPermissionContract.exactAlarmSettings(this)
            else -> null
        }
        AlertDialog.Builder(this)
            .setMessage(failure.reason)
            .setPositiveButton(if (settings == null) "OK" else "Open settings") { _, _ ->
                settings?.let { startActivity(it) }
            }
            .show()
    }

    private fun showOverflowMenu(task: TaskEntity, anchor: View) {
        val popup = PopupMenu(this, anchor)
        val status = task.statusValue()
        if (status !in setOf(TaskStatus.COMPLETED, TaskStatus.CANCELLED)) {
            popup.menu.add(0, 1, 0, "Edit reminder")
            if (status in setOf(TaskStatus.DUE, TaskStatus.OVERDUE, TaskStatus.IN_PROGRESS, TaskStatus.SNOOZED, TaskStatus.DELIVERY_FAILED)) {
                popup.menu.add(0, 2, 1, "Remind me later")
            }
            popup.menu.add(0, 3, 2, "Cancel reminder")
        }
        popup.menu.add(0, 4, 3, "Delete task")
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> { showForm(task); true }
                2 -> { showSnoozeDialog(task); true }
                3 -> { lifecycleScope.launch { repository.cancel(task.id) }; true }
                4 -> { confirmDelete(task.id); true }
                else -> false
            }
        }
        popup.show()
    }

    private fun showActionsDialog(task: TaskEntity) {
        val actions = mutableListOf<Pair<String, suspend () -> Unit>>()
        if (task.statusValue() !in setOf(TaskStatus.COMPLETED, TaskStatus.CANCELLED)) {
            actions += "I've completed my task" to { completeAndReport(task.id) }
            if (task.statusValue() in setOf(TaskStatus.DUE, TaskStatus.OVERDUE, TaskStatus.IN_PROGRESS, TaskStatus.SNOOZED, TaskStatus.DELIVERY_FAILED)) {
                actions += "Remind me later" to { showSnoozeDialog(task) }
            }
            actions += "Edit reminder" to { showForm(task) }
            actions += "Cancel reminder" to { repository.cancel(task.id); Unit }
        }
        actions += "Delete task" to { confirmDelete(task.id) }
        AlertDialog.Builder(this)
            .setTitle(task.title)
            .setMessage(task.notes?.takeIf { it.isNotBlank() } ?: TaskTimeFormatter.formatDateTime(task.nextReminderAt ?: task.scheduledAt))
            .setItems(actions.map { it.first }.toTypedArray()) { _, choice ->
                lifecycleScope.launch { actions[choice].second() }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showSnoozeDialog(task: TaskEntity) {
        SnoozePicker.show(this) { minutes ->
            lifecycleScope.launch {
                val result = repository.snooze(task.id, minutes)
                if (result is TaskSaveResult.Rejected) showSaveFailure(result)
                else Toast.makeText(this@TasksActivity, "We'll remind you in ${SnoozePicker.label(minutes)}.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    /** Success copy only after the completion is actually persisted. */
    private suspend fun completeAndReport(id: Long) {
        val done = repository.complete(id)
        Toast.makeText(this,
            if (done != null) "I trust you got it done. One more thing accomplished."
            else "Could not mark this task complete. Please try again.",
            Toast.LENGTH_SHORT).show()
    }
}
