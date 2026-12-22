package com.scrollguard.tasks

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * DELIVERY_FAILED: the alarm fired but Android refused the notification (permission revoked,
 * app or channel notifications turned off). Shown explicitly instead of pretending it was due.
 * Appended last: status is stored by name, so no schema change.
 */
enum class TaskStatus { SCHEDULED, DUE, SNOOZED, IN_PROGRESS, COMPLETED, OVERDUE, CANCELLED, DELIVERY_FAILED }
enum class ReminderMode { GENTLE, ATTENTION }

@Entity(tableName = "personal_tasks", indices = [Index(value = ["nextReminderAt"]), Index(value = ["status"])])
data class TaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val notes: String?,
    val createdAt: Long,
    val scheduledAt: Long,
    val originalScheduledAt: Long,
    val nextReminderAt: Long?,
    val status: String,
    val reminderMode: String,
    val snoozeCount: Int = 0,
    /** Reserved for a later recurrence implementation. Null means one-time. */
    val repeatRule: String? = null,
    val acknowledgedAt: Long? = null,
    val completedAt: Long? = null,
    val lastDeliveredAt: Long? = null,
    val scheduleRevision: Long = 1
) {
    fun statusValue(): TaskStatus = TaskStatus.valueOf(status)
    fun modeValue(): ReminderMode = ReminderMode.valueOf(reminderMode)
}
