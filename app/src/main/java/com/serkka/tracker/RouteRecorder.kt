package com.serkka.tracker

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileWriter
import java.io.IOException
import java.io.Writer
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

// ── Outdoor route (GPS) ──────────────────────────────────────────────────────
// An outdoor workout is a normal timer workout that also records where you went. TimerForegroundService
// drives the recording, so it goes on with the screen off or the app swiped away. Every point is written
// to a file straight away: if the app is killed mid-run, the route so far is still there.

/** What can be recorded outdoors. Kept out of [workoutActivityTypes], which are the gym's. */
val outdoorActivityTypes = listOf(
    WorkoutActivityType("Run", "Run"),
    WorkoutActivityType("Trail Run", "TrailRun"),
    WorkoutActivityType("Ride", "Ride"),
    WorkoutActivityType("Walk", "Walk"),
    WorkoutActivityType("Mountaineering", "Hike"),   // stored as "Hike" so older ones still match
    WorkoutActivityType("Ski", "NordicSki"),
)

internal object RouteRecorder : LocationListener {
    private const val TAG = "RouteRecorder"
    const val MAX_ERROR_METERS = 25f      // vaguer positions than this aren't used
    private const val FIX_LOST_MS = 10_000L
    private const val SPEED_WINDOW_MS = 20_000L

    /**
     * [hasFix]: a good position came in the last 10 seconds. [speed] in m/s over the last 20 seconds.
     * [accuracy] in metres, of the newest position, also when it's too vague to use. Null without any.
     */
    data class Live(
        val meters: Double = 0.0,
        val speed: Double? = null,
        val hasFix: Boolean = false,
        val accuracy: Float? = null,
        val locationOn: Boolean = true
    )

    private val _live = MutableStateFlow(Live())
    val live: StateFlow<Live> = _live

    private val lock = Any()
    private var recording = false
    private var warming = false
    private var manager: LocationManager? = null  // set while listening
    private var file: File? = null                // the current route, null until begun or picked up again
    private var writer: Writer? = null
    private var counter = DistanceCounter()
    private val recent = ArrayDeque<Pair<Long, Double>>()   // time and metres, for the speed

    private val handler by lazy { Handler(HandlerThread("route").apply { start() }.looper) }
    private val fixLost = Runnable { _live.update { it.copy(hasFix = false, speed = null) } }
    private val signalLost = Runnable { _live.update { it.copy(accuracy = null) } }

    /** Both have to be asked for together; approximate location alone is useless for a route. */
    val permissions = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

    fun hasPermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun currentFile(context: Context) =
        File(File(context.filesDir, "routes").apply { mkdirs() }, "current.csv")

    // ── Control ─────────────────────────────────────────────────────────────

    /** Finds satellites before the workout starts, while the timer is on screen. */
    fun warmUp(context: Context) = synchronized(lock) {
        warming = true
        listen(context)
    }

    fun coolDown() = synchronized(lock) {
        warming = false
        stopListeningIfIdle()
    }

    /** A new workout's route. */
    fun begin(context: Context) = synchronized(lock) {
        discard(context)
        file = currentFile(context)
        resume(context)
    }

    /** Goes on after a pause, or after the app was killed mid-workout. */
    fun resume(context: Context): Unit = synchronized(lock) {
        if (recording) return
        if (file == null) pickUp(currentFile(context))
        recording = true
        listen(context)
    }

    fun pause(): Unit = synchronized(lock) {
        if (!recording) return
        recording = false
        if (file?.exists() == true) write(PAUSED)
        closeWriter()
        counter.gap()
        recent.clear()
        _live.update { it.copy(speed = null) }
        stopListeningIfIdle()
    }

    /** Ends the route and hands over its file for [read]. Null if there was never a position. */
    fun finish(context: Context): File? = synchronized(lock) {
        pause()
        val current = currentFile(context)
        val done = File(current.parentFile, "done-${System.currentTimeMillis()}.csv")
        val out = if (current.exists() && current.renameTo(done)) done else null
        clear()
        out
    }

    fun discard(context: Context): Unit = synchronized(lock) {
        pause()
        currentFile(context).delete()
        clear()
    }

    private fun clear() {
        file = null
        counter = DistanceCounter()
        recent.clear()
        _live.update { it.copy(meters = 0.0, speed = null) }
    }

    /** The app was killed: the distance so far comes from the file. */
    private fun pickUp(saved: File) {
        file = saved
        counter = DistanceCounter()
        forEachPoint(saved, onPause = { counter.gap() }) { counter.add(it.timeMs, it.lat, it.lon) }
        _live.update { it.copy(meters = counter.meters) }
    }

    // ── Positions ───────────────────────────────────────────────────────────

    @SuppressLint("MissingPermission")
    private fun listen(context: Context) {
        if (manager != null || !hasPermission(context)) return
        val m = context.applicationContext.getSystemService(LocationManager::class.java) ?: return
        try {
            m.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1_000L, 0f, this, handler.looper)
            manager = m
            _live.update { it.copy(locationOn = m.isProviderEnabled(LocationManager.GPS_PROVIDER)) }
        } catch (e: RuntimeException) {   // no GPS in this phone, or the permission was just taken away
            Log.w(TAG, "No location", e)
            _live.update { it.copy(locationOn = false) }
        }
    }

    private fun stopListeningIfIdle() {
        if (recording || warming) return
        manager?.removeUpdates(this)
        manager = null
        handler.removeCallbacks(fixLost)
        handler.removeCallbacks(signalLost)
        _live.update { it.copy(hasFix = false, accuracy = null) }
    }

    override fun onLocationChanged(location: Location): Unit = synchronized(lock) {
        if (manager == null) return                                      // a late one, after stopping
        if (!location.hasAccuracy()) return
        handler.removeCallbacks(signalLost)
        handler.postDelayed(signalLost, FIX_LOST_MS)
        _live.update { it.copy(accuracy = location.accuracy) }
        if (location.accuracy > MAX_ERROR_METERS) return
        handler.removeCallbacks(fixLost)
        handler.postDelayed(fixLost, FIX_LOST_MS)
        if (!recording) {
            _live.update { it.copy(hasFix = true) }
            return
        }
        // The phone's clock, which the workout's start also uses
        val age = (SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / 1_000_000
        val now = System.currentTimeMillis() - age
        counter.add(now, location.latitude, location.longitude)
        recent.addLast(now to counter.meters)
        while (now - recent.first().first > SPEED_WINDOW_MS) recent.removeFirst()
        val (since, metersThen) = recent.first()
        val speed = if (now - since >= SPEED_WINDOW_MS / 2) (counter.meters - metersThen) * 1000 / (now - since) else null
        _live.update { it.copy(meters = counter.meters, speed = speed, hasFix = true) }
        LiveShare.onPoint(now, location.latitude, location.longitude)   // HomeserverData.kt

        val seaLevel = if (android.os.Build.VERSION.SDK_INT >= 34 && location.hasMslAltitude()) location.mslAltitudeMeters else null
        write(
            listOf(
                now, location.latitude, location.longitude,
                if (location.hasAltitude()) location.altitude else "", seaLevel ?: "",
                HeartRateMonitor.bpm.value ?: 0
            ).joinToString(",")
        )
    }

    override fun onProviderEnabled(provider: String) = _live.update { it.copy(locationOn = true) }
    override fun onProviderDisabled(provider: String) = _live.update { it.copy(locationOn = false, hasFix = false, accuracy = null) }

    // Android 9 and older still call this one and have no empty version of their own
    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    private fun write(line: String) {
        val target = file ?: return
        try {
            val w = writer ?: FileWriter(target, true).also { writer = it }
            w.write(line + "\n")
            w.flush()
        } catch (e: IOException) {
            Log.w(TAG, "Couldn't write the route", e)
            closeWriter()
        }
    }

    private fun closeWriter() {
        runCatching { writer?.close() }
        writer = null
    }

    // ── Reading back ────────────────────────────────────────────────────────

    private class Line(val timeMs: Long, val lat: Double, val lon: Double, val gpsEle: Double?, val seaEle: Double?, val hr: Int)

    /** Skips a line cut short by the app being killed. */
    private fun forEachPoint(file: File, onPause: () -> Unit, onPoint: (Line) -> Unit) {
        if (!file.exists()) return
        file.forEachLine { text ->
            if (text == PAUSED) return@forEachLine onPause()
            val c = text.split(',')
            if (c.size != 6) return@forEachLine
            onPoint(
                Line(
                    c[0].toLongOrNull() ?: return@forEachLine,
                    c[1].toDoubleOrNull() ?: return@forEachLine,
                    c[2].toDoubleOrNull() ?: return@forEachLine,
                    c[3].toDoubleOrNull(), c[4].toDoubleOrNull(), c[5].toIntOrNull() ?: 0
                )
            )
        }
    }

    /** A finished route, ready for the database. [startMs] is the workout's start. */
    class Finished(val startMs: Long, val meters: Int, val points: ByteArray)

    /** Reads a file from [finish]. Null if it has no route worth keeping. Call off the main thread. */
    fun read(file: File, startMs: Long): Finished? {
        val lines = ArrayList<Line>()
        val distance = DistanceCounter()
        val resumed = HashSet<Int>()   // places in lines with a pause before them
        forEachPoint(file, onPause = { distance.gap(); resumed += lines.size }) {
            lines += it
            distance.add(it.timeMs, it.lat, it.lon)
        }
        if (lines.size < 2) return null
        // After the app was killed mid-workout the start is only an estimate: never later than the route
        val start = minOf(startMs, lines.first().timeMs)
        // GPS height is about 20 m off in Finland; newer phones also give height above sea level. Never
        // mix the two in one route: that would look like climbing.
        val seaLevel = lines.count { it.seaEle != null } > lines.size / 2
        val points = lines.mapIndexed { i, it ->
            RoutePoint(
                ((it.timeMs - start) / 1000).toInt(), it.lat, it.lon,
                if (seaLevel) it.seaEle else it.gpsEle, it.hr, resumed = i in resumed
            )
        }
        return Finished(start, distance.meters.toInt(), RoutePoint.pack(points))
    }
}

/** Adds up distance in steps of at least 5 metres, so GPS wobble while standing still hardly counts. */
internal class DistanceCounter {
    var meters = 0.0
        private set
    private var timeMs = 0L
    private var lat = 0.0
    private var lon = 0.0
    private var started = false
    private val result = FloatArray(1)

    fun add(timeMs: Long, lat: Double, lon: Double) {
        if (started) {
            Location.distanceBetween(this.lat, this.lon, lat, lon, result)
            val step = result[0]
            if (step < 5f) return
            val seconds = (timeMs - this.timeMs) / 1000.0
            if (seconds <= 0 || step / seconds > 40) return   // a jump, not movement
            meters += step
        }
        started = true
        this.timeMs = timeMs; this.lat = lat; this.lon = lon
    }

    /** Paused: whatever is moved until the next point doesn't count. */
    fun gap() { started = false }
}

private const val PAUSED = "|"   // a line in the recorder's file: paused here. At the end of a saved point: after a pause

/** One position: [second]s since the session's start. [hr] 0 = no reading. [resumed]: the first one after a pause. */
internal class RoutePoint(
    val second: Int, val lat: Double, val lon: Double, val ele: Double?, val hr: Int, val resumed: Boolean = false
) {
    companion object {
        /** Zipped lines "second,lat,lon,height,bpm" (and ",|" after a pause), as kept in [SessionRoute.points]. */
        fun pack(points: List<RoutePoint>): ByteArray {
            val out = ByteArrayOutputStream()
            GZIPOutputStream(out).bufferedWriter().use { w ->
                for (p in points) w.write("${p.second},${p.lat},${p.lon},${p.ele ?: ""},${p.hr}${if (p.resumed) ",$PAUSED" else ""}\n")
            }
            return out.toByteArray()
        }

        fun unpack(data: ByteArray): List<RoutePoint> =
            GZIPInputStream(data.inputStream()).bufferedReader().useLines { lines ->
                lines.map { line ->
                    val c = line.split(',')
                    RoutePoint(c[0].toInt(), c[1].toDouble(), c[2].toDouble(), c[3].toDoubleOrNull(), c[4].toInt(), resumed = c.size > 5)
                }.toList()
            }
    }
}

// ── Text ─────────────────────────────────────────────────────────────────────

/** "3.42" */
internal fun formatKm(meters: Double): String = String.format("%.2f", meters / 1000)

/** Rides and skiing go by speed, the rest by pace. */
internal fun showsSpeed(typeId: String) = typeId == "Ride" || typeId == "NordicSki"

/** "5:31 /km", or "24.3 km/h" for rides and skiing. Null when standing still or not known. */
internal fun formatPace(typeId: String, metersPerSecond: Double?): String? {
    if (metersPerSecond == null || metersPerSecond < 0.5) return null
    if (showsSpeed(typeId)) return String.format("%.1f km/h", metersPerSecond * 3.6)
    val seconds = Math.round(1000 / metersPerSecond)
    return String.format("%d:%02d /km", seconds / 60, seconds % 60)
}
