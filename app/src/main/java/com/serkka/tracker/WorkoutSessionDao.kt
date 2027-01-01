package com.serkka.tracker

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface WorkoutSessionDao {
    @Query("SELECT * FROM workout_sessions ORDER BY date DESC")
    fun getAllSessions(): Flow<List<WorkoutSession>>

    @Insert
    suspend fun insert(session: WorkoutSession): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRoute(route: SessionRoute)

    /** Both or neither, and the sessions list only changes once the route is there too. */
    @Transaction
    suspend fun insertWithRoute(session: WorkoutSession, points: ByteArray) {
        insertRoute(SessionRoute(insert(session).toInt(), points))
    }

    @Query("SELECT * FROM workout_sessions")
    suspend fun getAllOnce(): List<WorkoutSession>

    @Insert
    suspend fun insertAll(sessions: List<WorkoutSession>)

    @Update
    suspend fun updateAll(sessions: List<WorkoutSession>)

    @Delete
    suspend fun deleteAll(sessions: List<WorkoutSession>)

    @Query("DELETE FROM workout_sessions WHERE remoteId IS NOT NULL")
    suspend fun deleteRemote()

    /** All at once, so the sessions list changes at most once. */
    @Transaction
    suspend fun apply(new: List<WorkoutSession>, changed: List<WorkoutSession>, gone: List<WorkoutSession>) {
        insertAll(new); updateAll(changed); deleteAll(gone)
    }

    @Query("SELECT * FROM session_routes WHERE sessionId = :sessionId")
    suspend fun getRoute(sessionId: Int): SessionRoute?

    @Query("DELETE FROM session_routes WHERE sessionId NOT IN (SELECT id FROM workout_sessions)")
    suspend fun deleteLeftOverRoutes()

    @Update
    suspend fun update(session: WorkoutSession)

    @Delete
    suspend fun delete(session: WorkoutSession)
}
