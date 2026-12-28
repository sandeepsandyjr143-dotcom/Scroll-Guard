package com.scrollguard.tasks

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface TaskDao {
    @Insert suspend fun insert(task: TaskEntity): Long
    @Update suspend fun update(task: TaskEntity): Int
    @Query("SELECT * FROM personal_tasks WHERE id = :id") suspend fun get(id: Long): TaskEntity?
    /** Live row (null once deleted): the reminder screen follows changes made anywhere. */
    @Query("SELECT * FROM personal_tasks WHERE id = :id") fun observe(id: Long): Flow<TaskEntity?>
    @Query("SELECT * FROM personal_tasks ORDER BY COALESCE(nextReminderAt, scheduledAt) ASC, id ASC") fun observeAll(): Flow<List<TaskEntity>>
    @Query("SELECT * FROM personal_tasks ORDER BY COALESCE(nextReminderAt, scheduledAt) ASC, id ASC") suspend fun all(): List<TaskEntity>
    @Query("SELECT * FROM personal_tasks WHERE nextReminderAt IS NOT NULL AND status IN ('SCHEDULED','SNOOZED') ORDER BY nextReminderAt ASC") suspend fun awaitingReminder(): List<TaskEntity>
    @Query("SELECT * FROM personal_tasks WHERE status = 'DUE' AND lastDeliveredAt <= :cutoff") suspend fun dueBefore(cutoff: Long): List<TaskEntity>
    @Query("DELETE FROM personal_tasks WHERE id = :id") suspend fun delete(id: Long): Int
    @Query("DELETE FROM personal_tasks WHERE status IN ('COMPLETED','CANCELLED')") suspend fun clearHistory(): Int
}
