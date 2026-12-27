package com.scrollguard.tasks

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import com.scrollguard.R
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
        // Reached through the notification's full-screen intent when the phone is locked or the
        // screen is off: show over the lock screen and wake the display (Android's alarm pattern).
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
        else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        binding = ActivityTaskReminderBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyEdgeToEdge(binding.root)

        repository = TaskRepository(this)
        taskId = intent.getLongExtra(EXTRA_TASK_ID, -1L)
        if (taskId <= 0L) {
            finish()
            return
        }

        // DEC22 owner decision: the swipe control means "Task completed" (never snooze, never
        // "start"). Start now stays a separate button; Remind me later is the only snooze.
        binding.swipeAcknowledge.label = getString(R.string.task_swipe_completed)
        binding.swipeAcknowledge.onAcknowledged = { completeFromSwipe() }
        binding.btnAccessibleAcknowledge.setOnClickListener { acknowledgeTask() }
        binding.btnRemindLater.setOnClickListener { showSnoozePicker() }
        binding.btnCompleteTask.setOnClickListener { completeTask() }
        binding.btnBackToTasksInProgress.setOnClickListener { openTasksAndFinish() }
        binding.btnCreateAnother.setOnClickListener { openTasksAndFinish() }
        binding.btnBackToTasksDone.setOnClickListener { openTasksAndFinish() }

        // Blocking reminder: Back never dismisses a due attention reminder (swipe, snooze or start).
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val t = current
                if (t != null && TaskAttention.holdsScreen(t.statusValue(), t.modeValue())) {
                    Toast.makeText(this@TaskReminderActivity, R.string.task_block_swipe_hint, Toast.LENGTH_SHORT).show()
                } else {
                    finish()
                }
            }
        })

        loadTask()
    }

    /** The task as last rendered (null until loaded). */
    private var current: TaskEntity? = null

    /** Left via Home/Recents without handling a due attention reminder: it comes back (bounded). */
    override fun onStop() {
        super.onStop()
        val t = current ?: return
        if (isFinishing || isChangingConfigurations) return
        if (TaskAttention.holdsScreen(t.statusValue(), t.modeValue())) TaskAttention.scheduleResurface(this, t.id)
    }

    /** singleTop: a second reminder while this one is open replaces it (never stacks). */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val id = intent.getLongExtra(EXTRA_TASK_ID, -1L)
        if (id > 0L) { taskId = id; completing = false; binding.swipeAcknowledge.resetSlider(); loadTask() }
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
        current = task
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

    /**
     * Swipe / accessible acknowledge: dismisses the reminder and moves the task to IN_PROGRESS,
     * never to completed or snoozed. The stage changes only after the write is persisted; a
     * task that is already in progress just re-renders.
     */
    private fun acknowledgeTask() {
        com.scrollguard.feedback.Haptics.cancel(this) // stop at once (§25)
        lifecycleScope.launch {
            val updated = repository.acknowledge(taskId)
            if (updated != null) {
                TaskNotifier.cancel(this@TaskReminderActivity, taskId)
                renderTask(updated)
                return@launch
            }
            val current = repository.get(taskId)
            if (current?.statusValue() == TaskStatus.IN_PROGRESS) renderTask(current)
            else {
                binding.swipeAcknowledge.resetSlider()
                Toast.makeText(this@TaskReminderActivity, "Could not update this task. Please try again.", Toast.LENGTH_LONG).show()
                current?.let(::renderTask) ?: finish()
            }
        }
    }

    /** Opened from the notification / full-screen intent (its own task) rather than from Tasks. */
    private val fromNotification: Boolean
        get() = intent.action == TaskNotifier.ACTION_ATTENTION

    /**
     * Swipe to complete: persist COMPLETED (revision bump + alarm cancel: no duplicate reminder),
     * dismiss immediately and return to whatever the user was doing. Nothing is inspected in other
     * apps; completion is the user's word.
     */
    private var completing = false
    private fun completeFromSwipe() {
        com.scrollguard.feedback.Haptics.cancel(this)
        if (completing) return
        completing = true
        lifecycleScope.launch {
            val done = repository.complete(taskId)
            val current = done ?: repository.get(taskId)
            if (current?.statusValue() == TaskStatus.COMPLETED) {
                TaskNotifier.cancel(this@TaskReminderActivity, taskId)
                Toast.makeText(this@TaskReminderActivity, R.string.task_completed_toast, Toast.LENGTH_SHORT).show()
                // Our own task (notification launch): removing it returns to the previous app.
                if (fromNotification) finishAndRemoveTask() else finish()
            } else {
                completing = false
                binding.swipeAcknowledge.resetSlider()
                Toast.makeText(this@TaskReminderActivity, "Could not mark this task complete. Please try again.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun completeTask() {
        com.scrollguard.feedback.Haptics.cancel(this)
        lifecycleScope.launch {
            val done = repository.complete(taskId)
            if (done != null) {
                TaskNotifier.cancel(this@TaskReminderActivity, taskId)
                showStage(completed = true)
            } else {
                Toast.makeText(this@TaskReminderActivity, "Could not mark this task complete. Please try again.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showSnoozePicker() {
        com.scrollguard.feedback.Haptics.cancel(this)
        SnoozePicker.show(this) { minutes ->
            lifecycleScope.launch {
                val res = repository.snooze(taskId, minutes)
                if (res is TaskSaveResult.Rejected) {
                    Toast.makeText(this@TaskReminderActivity, res.reason, Toast.LENGTH_LONG).show()
                } else {
                    TaskNotifier.cancel(this@TaskReminderActivity, taskId)
                    Toast.makeText(this@TaskReminderActivity, "We'll remind you in ${SnoozePicker.label(minutes)}.", Toast.LENGTH_SHORT).show()
                    finish()
                }
            }
        }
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
