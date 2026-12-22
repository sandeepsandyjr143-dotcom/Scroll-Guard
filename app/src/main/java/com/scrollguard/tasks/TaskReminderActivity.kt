package com.scrollguard.tasks

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.lifecycleScope
import com.scrollguard.applyEdgeToEdge
import com.scrollguard.databinding.ActivityTaskReminderBinding
import kotlinx.coroutines.launch

/**
 * Full-screen MinuteMine attention interruption & trust-based completion flow.
 * Opened from high-importance task notifications or directly from the Tasks dashboard.
 */
class TaskReminderActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTaskReminderBinding
    private lateinit var repository: TaskRepository
    private var taskId: Long = -1L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTaskReminderBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyEdgeToEdge(binding.root)

        repository = TaskRepository(this)
        taskId = intent.getLongExtra(EXTRA_TASK_ID, -1L)
        if (taskId <= 0L) {
            finish()
            return
        }

        binding.swipeAcknowledge.onAcknowledged = { acknowledgeTask() }
        binding.btnAccessibleAcknowledge.setOnClickListener { acknowledgeTask() }
        binding.btnRemindLater.setOnClickListener { showSnoozePicker() }
        binding.btnCompleteTask.setOnClickListener { completeTask() }
        binding.btnBackToTasksInProgress.setOnClickListener { openTasksAndFinish() }
        binding.btnCreateAnother.setOnClickListener { openTasksAndFinish() }
        binding.btnBackToTasksDone.setOnClickListener { openTasksAndFinish() }

        loadTask()
    }

    private fun loadTask() {
        lifecycleScope.launch {
            val task = repository.get(taskId)
            if (task == null) {
                finish()
                return@launch
            }
            renderTask(task)
        }
    }

    private fun renderTask(task: TaskEntity) {
        binding.tvReminderTaskTitle.text = task.title.uppercase()
        binding.tvReminderScheduledFor.text = "Scheduled for ${TaskTimeFormatter.formatTimeOnly(task.scheduledAt)}."
        if (!task.notes.isNullOrBlank()) {
            binding.tvReminderNotes.text = task.notes
            binding.tvReminderNotes.visibility = View.VISIBLE
        } else {
            binding.tvReminderNotes.visibility = View.GONE
        }
        binding.tvInProgressTitle.text = task.title

        when (task.statusValue()) {
            TaskStatus.IN_PROGRESS -> showStage(inProgress = true)
            TaskStatus.COMPLETED -> showStage(completed = true)
            else -> showStage(due = true)
        }
    }

    private fun acknowledgeTask() {
        lifecycleScope.launch {
            val updated = repository.acknowledge(taskId)
            NotificationManagerCompat.from(this@TaskReminderActivity).cancel(taskId.toInt())
            if (updated != null) {
                renderTask(updated)
            } else {
                showStage(inProgress = true)
            }
        }
    }

    private fun completeTask() {
        lifecycleScope.launch {
            repository.complete(taskId)
            NotificationManagerCompat.from(this@TaskReminderActivity).cancel(taskId.toInt())
            showStage(completed = true)
        }
    }

    private fun showSnoozePicker() {
        val options = arrayOf("5 minutes", "15 minutes", "30 minutes", "1 hour")
        val minutes = intArrayOf(5, 15, 30, 60)
        AlertDialog.Builder(this)
            .setTitle("Remind me later")
            .setItems(options) { _, which ->
                lifecycleScope.launch {
                    val res = repository.snooze(taskId, minutes[which])
                    NotificationManagerCompat.from(this@TaskReminderActivity).cancel(taskId.toInt())
                    if (res is TaskSaveResult.Rejected) {
                        Toast.makeText(this@TaskReminderActivity, res.reason, Toast.LENGTH_LONG).show()
                    } else {
                        Toast.makeText(this@TaskReminderActivity, "We'll remind you in ${options[which]}.", Toast.LENGTH_SHORT).show()
                        finish()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showStage(due: Boolean = false, inProgress: Boolean = false, completed: Boolean = false) {
        binding.layoutStageDue.visibility = if (due) View.VISIBLE else View.GONE
        binding.layoutStageInProgress.visibility = if (inProgress) View.VISIBLE else View.GONE
        binding.layoutStageCompleted.visibility = if (completed) View.VISIBLE else View.GONE
    }

    private fun openTasksAndFinish() {
        startActivity(Intent(this, TasksActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        })
        finish()
    }

    companion object {
        const val EXTRA_TASK_ID = "extra_task_id"

        fun createIntent(context: Context, taskId: Long): Intent =
            Intent(context, TaskReminderActivity::class.java).putExtra(EXTRA_TASK_ID, taskId)
    }
}
