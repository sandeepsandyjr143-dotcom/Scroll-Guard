package com.scrollguard.data.parental

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Parent-defined per-app daily limit, mirrored from Firestore (config/current/apps/{pkg}).
 * consumedSeconds/consumedEpochDay are child-owned local accounting.
 *
 * v5: [bonusSeconds] is extra time a parent granted for one day only ([bonusEpochDay]); it never
 * changes [allowanceSeconds]. [dailyLimitEnabled] = false means the app has other parent rules
 * (cycle/schedule/block) but no daily cap.
 */
@Entity(tableName = "parental_app_restrictions")
data class ParentalAppRestriction(
    @PrimaryKey val packageName: String,
    val appName: String,
    val enabled: Boolean = true,
    val allowanceSeconds: Int = 3600,
    val consumedSeconds: Long = 0L,
    val consumedEpochDay: Long = 0L,
    @ColumnInfo(defaultValue = "0") val bonusSeconds: Int = 0,
    @ColumnInfo(defaultValue = "0") val bonusEpochDay: Long = 0L,
    @ColumnInfo(defaultValue = "1") val dailyLimitEnabled: Boolean = true
) {
    val remainingSeconds: Long
        get() = (allowanceSeconds - consumedSeconds).coerceAtLeast(0)
}
