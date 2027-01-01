package com.serkka.tracker

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ScheduleItemDao {
    @Query("SELECT * FROM schedule_items ORDER BY position ASC, id ASC")
    fun getAll(): Flow<List<ScheduleItem>>

    @Insert
    suspend fun insert(item: ScheduleItem)

    @Update
    suspend fun update(item: ScheduleItem)

    @Delete
    suspend fun delete(item: ScheduleItem)

    @Query("SELECT * FROM schedule_items ORDER BY position ASC, id ASC")
    suspend fun getAllOnce(): List<ScheduleItem>

    @Query("DELETE FROM schedule_items")
    suspend fun deleteAll()

    @Insert
    suspend fun insertAll(items: List<ScheduleItem>)

    /** The whole list at once, as the homeserver has it (HomeserverData.kt). */
    @Transaction
    suspend fun replaceAll(items: List<ScheduleItem>) {
        deleteAll(); insertAll(items)
    }

    /** Untick every item (manual "reset" action). */
    @Query("UPDATE schedule_items SET isDone = 0")
    suspend fun resetAll()

    /** Highest current position, or -1 when the list is empty (used to append). */
    @Query("SELECT COALESCE(MAX(position), -1) FROM schedule_items")
    suspend fun maxPosition(): Int
}
