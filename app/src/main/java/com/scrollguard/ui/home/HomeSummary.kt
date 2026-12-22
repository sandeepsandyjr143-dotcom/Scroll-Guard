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

    private fun startOfToday(): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    /** Foreground ms per package since [sinceMs] for [packages]; null without Usage Access. */
    fun appUsageSince(context: Context, packages: Set<String>, sinceMs: Long): Map<String, Long>? {
        if (!EnforcementCoordinator.hasUsageAccess(context)) return null
        return try {
            val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val all = usm.queryAndAggregateUsageStats(sinceMs, System.currentTimeMillis())
            packages.associateWith { (all[it]?.totalTimeInForeground ?: 0L).coerceAtLeast(0L) }
        } catch (e: Exception) {
            null
        }
    }

    /** Today, last 7 days and last 30 days (each from local midnight) for [packages]. */
    fun appUsageWindows(context: Context, packages: Set<String>): Triple<Map<String, Long>, Map<String, Long>, Map<String, Long>>? {
        val day = 24 * 60 * 60_000L
        val today = startOfToday()
        val t = appUsageSince(context, packages, today) ?: return null
        val w = appUsageSince(context, packages, today - 6 * day) ?: return null
        val m = appUsageSince(context, packages, today - 29 * day) ?: return null
        return Triple(t, w, m)
    }

    private val OPEN = setOf(TaskStatus.SCHEDULED, TaskStatus.SNOOZED, TaskStatus.DUE,
        TaskStatus.IN_PROGRESS, TaskStatus.OVERDUE, TaskStatus.DELIVERY_FAILED)

    /** The next open task (soonest reminder/schedule first) and how many are open. */
    suspend fun upcomingTasks(context: Context): Pair<TaskEntity?, Int> {
        val open = TaskRepository(context).all().filter { runCatching { it.statusValue() }.getOrNull() in OPEN }
        return open.firstOrNull() to open.size
    }
}
