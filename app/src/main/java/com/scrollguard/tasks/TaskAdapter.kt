package com.scrollguard.tasks

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.scrollguard.R
import com.scrollguard.databinding.ItemTaskCardBinding

class TaskAdapter(
    private val onCardClick: (TaskEntity) -> Unit,
    private val onPrimaryAction: (TaskEntity) -> Unit,
    private val onMoreClick: (TaskEntity, View) -> Unit
) : ListAdapter<TaskEntity, TaskAdapter.VH>(DIFF) {

    class VH(val binding: ItemTaskCardBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemTaskCardBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val task = getItem(position)
        val b = holder.binding
        val ctx = b.root.context

        b.tvTaskTitle.text = task.title
        val timeMs = task.nextReminderAt ?: task.scheduledAt
        b.tvTaskTime.text = TaskTimeFormatter.formatDateTime(timeMs)

        if (!task.notes.isNullOrBlank()) {
            b.tvTaskNotes.text = task.notes
            b.tvTaskNotes.visibility = View.VISIBLE
        } else {
            b.tvTaskNotes.visibility = View.GONE
        }

        val status = task.statusValue()
        val (label, bgColorRes, textColorRes) = when (status) {
            TaskStatus.SCHEDULED -> Triple("Upcoming", R.color.sg_surface_subtle, R.color.sg_text_secondary)
            TaskStatus.SNOOZED -> Triple("Snoozed", R.color.sg_surface_subtle, R.color.sg_text_secondary)
            TaskStatus.DUE -> Triple("Due now", R.color.mm_orange_container, R.color.mm_on_orange_container)
            TaskStatus.OVERDUE -> Triple("Overdue", R.color.mm_orange, R.color.sg_white)
            TaskStatus.IN_PROGRESS -> Triple("In progress", R.color.mm_orange_container, R.color.mm_on_orange_container)
            TaskStatus.COMPLETED -> Triple("Completed", R.color.sg_surface_subtle, R.color.sg_success)
            TaskStatus.CANCELLED -> Triple("Cancelled", R.color.sg_surface_subtle, R.color.sg_text_secondary)
            TaskStatus.DELIVERY_FAILED -> Triple("Reminder not shown", R.color.mm_orange, R.color.sg_white)
        }
        b.tvTaskStatusBadge.text = label
        b.tvTaskStatusBadge.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, bgColorRes))
        b.tvTaskStatusBadge.setTextColor(ContextCompat.getColor(ctx, textColorRes))

        when (status) {
            TaskStatus.DUE, TaskStatus.OVERDUE, TaskStatus.DELIVERY_FAILED -> {
                b.layoutTaskQuickActions.visibility = View.VISIBLE
                b.btnTaskPrimaryAction.text = "Start now"
            }
            TaskStatus.IN_PROGRESS, TaskStatus.SCHEDULED, TaskStatus.SNOOZED -> {
                b.layoutTaskQuickActions.visibility = View.VISIBLE
                b.btnTaskPrimaryAction.text = "Mark complete"
            }
            TaskStatus.COMPLETED, TaskStatus.CANCELLED -> {
                b.layoutTaskQuickActions.visibility = View.GONE
            }
        }

        b.root.setOnClickListener { onCardClick(task) }
        b.btnTaskPrimaryAction.setOnClickListener { onPrimaryAction(task) }
        b.btnTaskMore.setOnClickListener { onMoreClick(task, it) }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<TaskEntity>() {
            override fun areItemsTheSame(oldItem: TaskEntity, newItem: TaskEntity) = oldItem.id == newItem.id
            override fun areContentsTheSame(oldItem: TaskEntity, newItem: TaskEntity) = oldItem == newItem
        }
    }
}
