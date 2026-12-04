package com.scrollguard.tasks

import android.text.format.DateUtils
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Human-readable date/time formatting for Tasks UI (never raw seconds/technical timestamps). */
object TaskTimeFormatter {

    fun formatDateTime(timeMs: Long): String {
        val timeFmt = SimpleDateFormat("h:mm a", Locale.getDefault())
        val timePart = timeFmt.format(Date(timeMs))
        val dayPart = formatDayLabel(timeMs)
        return "$dayPart, $timePart"
    }

    fun formatDayLabel(timeMs: Long): String {
        val now = Calendar.getInstance()
        val target = Calendar.getInstance().apply { timeInMillis = timeMs }
        return when {
            isSameDay(now, target) -> "Today"
            isRelativeDay(now, target, 1) -> "Tomorrow"
            isRelativeDay(now, target, -1) -> "Yesterday"
            else -> SimpleDateFormat("EEE, MMM d", Locale.getDefault()).format(Date(timeMs))
        }
    }

    fun formatTimeOnly(timeMs: Long): String =
        SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(timeMs))

    fun formatHeaderDate(nowMs: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("EEEE, MMM d", Locale.getDefault()).format(Date(nowMs))

    private fun isSameDay(a: Calendar, b: Calendar): Boolean =
        a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
            a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)

    private fun isRelativeDay(base: Calendar, target: Calendar, offsetDays: Int): Boolean {
        val shifted = (base.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, offsetDays) }
        return isSameDay(shifted, target)
    }

    fun isToday(timeMs: Long): Boolean = DateUtils.isToday(timeMs)
}
