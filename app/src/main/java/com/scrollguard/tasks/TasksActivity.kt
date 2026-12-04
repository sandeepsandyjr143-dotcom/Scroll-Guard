package com.scrollguard.tasks

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.scrollguard.onboarding.PersonalizationActivity
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Calendar

/** Functional task surface; visual polish and navigation placement remain with the UI team. */
class TasksActivity : AppCompatActivity() {
    private lateinit var repository: TaskRepository
    private lateinit var rows: LinearLayout
    private lateinit var filter: Spinner
    private var currentTasks: List<TaskEntity> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repository = TaskRepository(this)
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20, 24, 20, 20) }
        content.addView(TextView(this).apply { text = "Tasks"; textSize = 26f })
        content.addView(Button(this).apply { text = "Set a reminder"; setOnClickListener { showForm(null) } })
        content.addView(Button(this).apply {
            text = "Personalization settings"
            setOnClickListener {
                startActivity(android.content.Intent(this@TasksActivity, PersonalizationActivity::class.java)
                    .putExtra(PersonalizationActivity.EXTRA_EDIT, true))
            }
        })
        content.addView(Button(this).apply {
            text = "Clear completed history"
            setOnClickListener {
                AlertDialog.Builder(this@TasksActivity).setMessage("Delete completed and cancelled task history from this device?")
                    .setNegativeButton("Keep history", null)
                    .setPositiveButton("Clear") { _, _ -> lifecycleScope.launch { repository.clearHistory() } }
                    .show()
            }
        })
        filter = Spinner(this).apply {
            adapter = ArrayAdapter(this@TasksActivity, android.R.layout.simple_spinner_dropdown_item, TaskFilter.values().map { it.name.replace('_', ' ') })
            onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) = renderRows()
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            }
        }
        content.addView(filter)
        rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(ScrollView(this).apply { addView(rows) }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(content)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                repository.observeAll().collect { tasks ->
                    currentTasks = tasks
                    renderRows()
                    intent.getLongExtra(TaskNotifier.EXTRA_OPEN_TASK_ID, -1).takeIf { it > 0 }?.let { id ->
                        intent.removeExtra(TaskNotifier.EXTRA_OPEN_TASK_ID)
                        tasks.firstOrNull { it.id == id }?.let { showActions(it) }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val id = intent.getLongExtra(TaskNotifier.EXTRA_OPEN_TASK_ID, -1)
        currentTasks.firstOrNull { it.id == id }?.let { showActions(it) }
        intent.removeExtra(TaskNotifier.EXTRA_OPEN_TASK_ID)
    }

    override fun onResume() {
        super.onResume()
        if (::repository.isInitialized) lifecycleScope.launch { repository.refreshOverdue() }
    }

    private fun renderRows() {
        if (!::rows.isInitialized || !::filter.isInitialized) return
        rows.removeAllViews()
        val selected = TaskFilter.values()[filter.selectedItemPosition.coerceAtLeast(0)]
        val visible = TaskHistory.filter(currentTasks, selected, System.currentTimeMillis())
        if (visible.isEmpty()) rows.addView(TextView(this).apply { text = "No tasks here yet."; setPadding(0, 24, 0, 0) })
        visible.forEach { task ->
            rows.addView(Button(this).apply {
                text = "${task.title}\n${task.status.replace('_', ' ')} · ${DateFormat.getDateTimeInstance().format(task.nextReminderAt ?: task.scheduledAt)}"
                setOnClickListener { showActions(task) }
            })
        }
    }

    private fun showForm(existing: TaskEntity?) {
        val title = EditText(this).apply { hint = "Task title"; setText(existing?.title.orEmpty()); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES }
        val notes = EditText(this).apply { hint = "Notes (optional)"; setText(existing?.notes.orEmpty()); minLines = 2 }
        val calendar = Calendar.getInstance().apply { timeInMillis = existing?.nextReminderAt ?: System.currentTimeMillis() + 3_600_000 }
        val time = Button(this)
        fun refreshTime() { time.text = DateFormat.getDateTimeInstance().format(calendar.time) }
        refreshTime()
        time.setOnClickListener {
            DatePickerDialog(this, { _, year, month, day ->
                calendar.set(year, month, day)
                TimePickerDialog(this, { _, hour, minute ->
                    calendar.set(Calendar.HOUR_OF_DAY, hour)
                    calendar.set(Calendar.MINUTE, minute)
                    calendar.set(Calendar.SECOND, 0)
                    calendar.set(Calendar.MILLISECOND, 0)
                    refreshTime()
                }, calendar.get(Calendar.HOUR_OF_DAY), calendar.get(Calendar.MINUTE), false).show()
            }, calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH), calendar.get(Calendar.DAY_OF_MONTH)).show()
        }
        val mode = Spinner(this).apply {
            adapter = ArrayAdapter(this@TasksActivity, android.R.layout.simple_spinner_dropdown_item, listOf("Gentle notification", "Attention notification"))
            setSelection(if (existing?.modeValue() == ReminderMode.ATTENTION) 1 else 0)
        }
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(24, 8, 24, 0)
            addView(title); addView(notes); addView(time); addView(mode)
        }
        AlertDialog.Builder(this).setTitle(if (existing == null) "New task" else "Edit task")
            .setView(form).setNegativeButton("Cancel", null)
            .setPositiveButton("Save", null).create().also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val input = TaskInput(title.text.toString(), notes.text.toString(), calendar.timeInMillis,
                            if (mode.selectedItemPosition == 1) ReminderMode.ATTENTION else ReminderMode.GENTLE)
                        lifecycleScope.launch {
                            val result = if (existing == null) repository.create(input) else repository.edit(existing.id, input)
                            when (result) {
                                is TaskSaveResult.Saved -> {
                                    Toast.makeText(this@TasksActivity, TaskPermissionContract.explanation(result.scheduling.capability), Toast.LENGTH_LONG).show()
                                    dialog.dismiss()
                                    if (result.scheduling.capability == SchedulingCapability.APPROXIMATE) {
                                        TaskPermissionContract.exactAlarmSettings(this@TasksActivity)?.let { settings ->
                                            AlertDialog.Builder(this@TasksActivity)
                                                .setTitle("Precise reminders")
                                                .setMessage("Android may deliver this reminder later than the time you chose. You can allow precise alarms in system settings; approximate reminders still work if you decline.")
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
                }
                dialog.show()
            }
    }

    private fun showSaveFailure(failure: TaskSaveResult.Rejected) {
        val settings = when (failure.capability) {
            SchedulingCapability.NOTIFICATIONS_DISABLED -> TaskPermissionContract.notificationSettings(this)
            SchedulingCapability.APPROXIMATE -> TaskPermissionContract.exactAlarmSettings(this)
            else -> null
        }
        AlertDialog.Builder(this).setMessage(failure.reason)
            .setPositiveButton(if (settings == null) "OK" else "Open settings") { _, _ -> settings?.let { startActivity(it) } }
            .show()
    }

    private fun showActions(task: TaskEntity) {
        val actions = mutableListOf<Pair<String, suspend () -> Unit>>()
        when (task.statusValue()) {
            TaskStatus.DUE, TaskStatus.OVERDUE -> actions += "I'll do it now" to { showAcknowledgement(task) }
            else -> Unit
        }
        if (task.statusValue() !in setOf(TaskStatus.COMPLETED, TaskStatus.CANCELLED)) {
            actions += "I've completed my task" to {
                repository.complete(task.id)
                Toast.makeText(this, "I believe you've completed your task. One more thing accomplished today.", Toast.LENGTH_LONG).show()
            }
            if (task.statusValue() in setOf(TaskStatus.DUE, TaskStatus.OVERDUE, TaskStatus.IN_PROGRESS, TaskStatus.SNOOZED))
                actions += "Remind me again" to { showSnooze(task) }
            actions += "Edit reminder" to { showForm(task) }
            actions += "Cancel reminder" to { repository.cancel(task.id); Unit }
        }
        actions += "Delete task" to { repository.delete(task.id); Unit }
        AlertDialog.Builder(this).setTitle(task.title).setMessage(task.notes ?: task.status.replace('_', ' '))
            .setItems(actions.map { it.first }.toTypedArray()) { _, choice ->
                lifecycleScope.launch { actions[choice].second() }
            }.setNegativeButton("Return to MinuteMine", null).show()
    }

    private fun showAcknowledgement(task: TaskEntity) {
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 12, 24, 8) }
        panel.addView(TextView(this).apply { text = "Slide to start: ${task.title}"; textSize = 18f })
        val slider = SeekBar(this).apply { max = 100; contentDescription = "Slide right to acknowledge task" }
        panel.addView(slider)
        val button = Button(this).apply { text = "I'll do it now"; contentDescription = "Acknowledge task and open details" }
        panel.addView(button)
        val dialog = AlertDialog.Builder(this).setView(panel).setNegativeButton("Not now", null).create()
        var acknowledging = false
        fun acknowledgeOnce() {
            if (acknowledging) return
            acknowledging = true
            lifecycleScope.launch {
                val updated = repository.acknowledge(task.id)
                dialog.dismiss()
                if (updated != null) showActions(updated)
                else Toast.makeText(this@TasksActivity, "This reminder is no longer due.", Toast.LENGTH_SHORT).show()
            }
        }
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) = Unit
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                if (slider.progress >= 90) acknowledgeOnce() else slider.progress = 0
            }
        })
        button.setOnClickListener { acknowledgeOnce() }
        dialog.show()
    }

    private fun showSnooze(task: TaskEntity) {
        val choices = (TaskRepository.presetSnoozeMinutes.map { "$it minutes" } + "Custom duration").toTypedArray()
        AlertDialog.Builder(this).setTitle("Remind me again").setItems(choices) { _, choice ->
            if (choice < TaskRepository.presetSnoozeMinutes.size) saveSnooze(task.id, TaskRepository.presetSnoozeMinutes[choice])
            else {
                val input = EditText(this).apply { hint = "Minutes (1–1440)"; inputType = InputType.TYPE_CLASS_NUMBER }
                AlertDialog.Builder(this).setTitle("Custom snooze").setView(input)
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Set reminder") { _, _ -> saveSnooze(task.id, input.text.toString().toIntOrNull() ?: 0) }
                    .show()
            }
        }.show()
    }

    private fun saveSnooze(id: Long, minutes: Int) {
        lifecycleScope.launch {
            when (val result = repository.snooze(id, minutes)) {
                is TaskSaveResult.Saved -> Toast.makeText(this@TasksActivity,
                    "Next reminder: ${DateFormat.getDateTimeInstance().format(result.scheduling.scheduledAt)}", Toast.LENGTH_LONG).show()
                is TaskSaveResult.Rejected -> showSaveFailure(result)
            }
        }
    }
}
