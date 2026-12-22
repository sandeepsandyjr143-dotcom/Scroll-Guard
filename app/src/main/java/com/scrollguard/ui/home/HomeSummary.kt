package com.scrollguard.ui.home

import android.app.usage.UsageStatsManager
import android.content.Context
import com.scrollguard.engine.android.EnforcementCoordinator
import com.scrollguard.tasks.TaskEntity
import com.scrollguard.tasks.TaskRepository
import com.scrollguard.tasks.TaskStatus
import java.util.Calendar

/**
 * Real data for the Home cards (Final UI/UX Page_Matrix "Home"): never a placeholder number.
 * Screen time is Android's own foreground total since local midnight and is null when Usage
 * Access is not granted, so the card can say so instead of showing 0.
 */
object HomeSummary {

    /** Foreground time today across apps (this app excluded), or null without Usage Access. */
    fun screenTimeTodayMs(context: Context): Long? {
        if (!EnforcementCoordinator.hasUsageAccess(context)) return null
        return try {
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val start = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            usm.queryAndAggregateUsageStats(start, System.currentTimeMillis())
                .filterKeys { it != context.packageName }
                .values.sumOf { it.totalTimeInForeground.coerceAtLeast(0L) }
        } catch (e: Exception) {
            null
        }
    }

    private val OPEN = setOf(TaskStatus.SCHEDULED, TaskStatus.SNOOZED, TaskStatus.DUE,
        TaskStatus.IN_PROGRESS, TaskStatus.OVERDUE, TaskStatus.DELIVERY_FAILED)

    /** The next open task (soonest reminder/schedule first) and how many are open. */
    suspend fun upcomingTasks(context: Context): Pair<TaskEntity?, Int> {
        val open = TaskRepository(context).all().filter { runCatching { it.statusValue() }.getOrNull() in OPEN }
        return open.firstOrNull() to open.size
    }
}
