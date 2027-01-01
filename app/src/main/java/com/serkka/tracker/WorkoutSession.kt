package com.serkka.tracker

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Where an outdoor session went ([RoutePoint.pack]). A table of its own, because the sessions list loads
 * every row of workout_sessions. Stays when its session is deleted, so Undo brings the route back too;
 * left-over routes go at the next app start.
 */
@Entity(tableName = "session_routes")
class SessionRoute(
    @PrimaryKey val sessionId: Int,
    val points: ByteArray
)

@Entity(tableName = "workout_sessions")
data class WorkoutSession(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val name: String,
    val type: String,       // e.g. "WeightTraining", "Workout"
    val date: Long,         // epoch ms (session start time)
    val durationSeconds: Int,
    val notes: String = "",
    // Heart rate from a Bluetooth strap (null = not recorded). DB v10, MIGRATION_9_10.
    val avgHr: Int? = null,
    val maxHr: Int? = null,
    /** BPM every HeartRateMonitor.SAMPLE_SECONDS of active time, comma-separated; 0 = no reading. */
    val hrSamples: String? = null,
    /** Outdoor session with a recorded route (null = none). The route itself: [SessionRoute]. DB v11. */
    val distanceMeters: Int? = null,
    /** From the user's own server (its id there): read-only here, kept up to date by HomeserverSync. DB v12. */
    val remoteId: Long? = null
) {
    /** [hrSamples] as a list (empty when not recorded). */
    fun hrSampleList(): List<Int> =
        hrSamples?.split(',')?.mapNotNull { it.trim().toIntOrNull() } ?: emptyList()
}
