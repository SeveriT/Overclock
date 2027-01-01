package com.serkka.tracker

import android.content.Context
import android.util.Log
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId

// ── Homeserver: everything besides sessions ──────────────────────────────────
// Part of HomeserverSync's round. Exercise entries, body weights and daily steps go to the server as
// whole lists, only when they have changed since the last time. The Schedule checklist and the accent
// colour go both ways: whichever side changed last wins. Gear comes this way only, for the choice
// in the Save Workout sheet after an outdoor workout.

internal object HomeserverData {
    private const val TAG = "HomeserverData"

    /** After the sessions, in the same round. IOException means "try again later" to the caller. */
    suspend fun sync(context: Context, base: String) {
        val db = WorkoutDatabase.getDatabase(context)
        val state = HomeserverSync.statePrefs(context)
        sendIfChanged(state, base, "lifts", lifts(db.workoutDao().getAllOnce()))
        sendIfChanged(state, base, "weights", weights(db.bodyWeightDao().getAllOnce()))
        sendIfChanged(state, base, "steps", steps(context))
        plan(db.scheduleItemDao(), state, base)
        accent(context, state, base)
        gear(state, base)
    }

    private fun sendIfChanged(state: android.content.SharedPreferences, base: String, what: String, body: String) {
        val hash = body.hashCode().toString()
        if (state.getString("sent_$what", null) == hash) return
        val (code, answer) = HomeserverSync.request("$base/api/$what", "PUT", body.toByteArray(), json = true)
        if (code >= 500) throw java.io.IOException("The server answered $code")
        if (code != 200) { Log.w(TAG, "$what not accepted: $code $answer"); return }
        state.edit().putString("sent_$what", hash).apply()
    }

    private fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate().toString()

    private fun lifts(list: List<Workout>) = JSONArray().apply {
        for (w in list) put(JSONObject().apply {
            put("id", "w${w.id}"); put("day", day(w.date)); put("name", w.exerciseName)
            put("sets", w.sets); put("reps", w.reps); put("weight", w.weight.toDouble()); put("unit", w.weightUnit)
            put("kind", when { isTimeBasedExercise(w.exerciseName) -> "time"; isHoldExercise(w.exerciseName) -> "hold"; else -> "weight" })
            w.rpe?.let { put("rpe", it.toDouble()) }
            put("pb", w.isPersonalBest); put("notes", w.notes)
        })
    }.toString()

    private fun weights(list: List<BodyWeight>) = JSONArray().apply {
        for (b in list) put(JSONObject().put("id", "b${b.id}").put("at", b.date / 1000).put("kg", b.weight.toDouble()))
    }.toString()

    /** Every day the step counter remembers, today's running total included. */
    private fun steps(context: Context): String {
        val prefs = StepCounterStore.prefs(context)
        val days = java.util.TreeMap<String, Long>()
        for ((key, value) in prefs.all) if (key.startsWith("steps_") && value is Long) days[key.removePrefix("steps_")] = value
        prefs.getString("baseline_date", null)?.let { days[it] = prefs.getLong("today_steps", 0L) }
        return JSONObject().apply { for ((d, n) in days) put(d, n) }.toString()
    }

    // ── Schedule checklist, both ways ────────────────────────────────────────

    private suspend fun plan(dao: ScheduleItemDao, state: android.content.SharedPreferences, base: String) {
        val mine = dao.getAllOnce()
        val hash = mine.joinToString("\n") { "${it.isDone}|${it.text}" }.hashCode().toString()
        val seen = state.getLong("plan_version", -1L)
        val changedHere = state.getString("plan_hash", null) != hash
        val (code, body) = HomeserverSync.request("$base/api/plan", "GET")
        if (code != 200) return
        var server = JSONObject(body)
        if (changedHere || seen < 0) {
            // Changed here since the last round (or the first round with a server that has nothing):
            // this list wins. One that changed there too is overwritten.
            val serverItems = server.optJSONArray("items")
            if (seen < 0 && mine.isEmpty() && (serverItems?.length() ?: 0) > 0) {
                take(dao, state, server); return
            }
            var version = server.optLong("version", 0L)
            repeat(2) {
                val change = JSONObject().put("base", version).put("items", JSONArray().apply {
                    for (item in mine) put(JSONObject().put("text", item.text).put("done", item.isDone))
                })
                val (c, b) = HomeserverSync.request("$base/api/plan", "PUT", change.toString().toByteArray(), json = true)
                if (c == 200) {
                    state.edit().putLong("plan_version", JSONObject(b).optLong("version", 0L)).putString("plan_hash", hash).apply()
                    return
                }
                if (c != 409) return
                version = JSONObject(b).optLong("version", 0L)   // changed there meanwhile: send again on top of it
            }
            return
        }
        if (server.optLong("version", 0L) != seen) take(dao, state, server)
    }

    private suspend fun take(dao: ScheduleItemDao, state: android.content.SharedPreferences, server: JSONObject) {
        val items = server.optJSONArray("items") ?: JSONArray()
        val list = (0 until items.length()).map { i ->
            val o = items.getJSONObject(i)
            ScheduleItem(text = o.getString("text"), isDone = o.optBoolean("done", false), position = i)
        }
        dao.replaceAll(list)
        val hash = list.joinToString("\n") { "${it.isDone}|${it.text}" }.hashCode().toString()
        state.edit().putLong("plan_version", server.optLong("version", 0L)).putString("plan_hash", hash).apply()
    }

    // ── Accent colour, both ways ─────────────────────────────────────────────

    private fun accent(context: Context, state: android.content.SharedPreferences, base: String) {
        val theme = PreferencesManager.getInstance(context).theme
        val mine = theme.getInt("primary_color", Color.White.toArgb())
        val at = theme.getLong("primary_color_at", 0L)
        val hex = "#%06x".format(mine and 0xFFFFFF)
        val (code, body) = HomeserverSync.request("$base/api/accent", "GET")
        val server = if (code == 200) JSONObject(body) else if (code == 204) null else return
        val serverAt = server?.optLong("at") ?: -1L
        when {
            server != null && serverAt > at -> {
                val color = android.graphics.Color.parseColor(server.getString("color"))
                if (color != mine) theme.edit().putInt("primary_color", color).putLong("primary_color_at", serverAt).apply()
                else theme.edit().putLong("primary_color_at", serverAt).apply()
            }
            server == null || at > serverAt -> {
                val change = JSONObject().put("color", hex).put("at", maxOf(at, 1L))
                HomeserverSync.request("$base/api/accent", "PUT", change.toString().toByteArray(), json = true)
            }
        }
    }

    // ── Gear ─────────────────────────────────────────────────────────────────

    /** Shoes and bikes as the server has them, kept for the choice in the Save Workout sheet. */
    class Gear(val id: Long, val name: String, val kind: String, val km: Double, val limitKm: Int?, val usualFor: List<String>)

    private fun gear(state: android.content.SharedPreferences, base: String) {
        val (code, body) = HomeserverSync.request("$base/api/gear", "GET")
        if (code == 200) state.edit().putString("gear", body).apply()
    }

    /** What isn't retired, the latest known. Empty without a server or gear. */
    fun gearList(context: Context): List<Gear> {
        val text = HomeserverSync.statePrefs(context).getString("gear", null) ?: return emptyList()
        return try {
            val list = JSONObject(text).optJSONArray("gear") ?: return emptyList()
            (0 until list.length()).map { list.getJSONObject(it) }.filter { !it.optBoolean("retired", false) }.map { o ->
                val uses = o.optJSONArray("defaultFor")
                Gear(
                    o.getLong("id"), o.getString("name"), o.optString("kind", "shoes"), o.optDouble("km", 0.0),
                    o.optInt("limitKm", 0).takeIf { it > 0 }, (0 until (uses?.length() ?: 0)).map { uses!!.getString(it) }
                )
            }
        } catch (e: org.json.JSONException) { emptyList() }
    }

    /** The server's sport groups, as far as outdoor types go. */
    fun groupOf(type: String): String = when (type) {
        "Run", "TrailRun", "VirtualRun" -> "run"
        "Ride", "MountainBikeRide", "GravelRide", "EBikeRide", "VirtualRide" -> "ride"
        "Walk" -> "walk"
        // Hiking, trekking and mountaineering all count as mountaineering
        "Hike", "Trekking", "Mountaineering" -> "mountain"
        "NordicSki", "AlpineSki", "BackcountrySki" -> "ski"
        "Swim" -> "swim"
        "WeightTraining", "Cardio", "Workout", "Crossfit", "Yoga", "Elliptical", "StairStepper", "Rowing" -> "gym"
        else -> "other"
    }

    /** The gear chosen for the outdoor workout that starts at [startMs]: 0 = none, null = the sport's usual. */
    fun chooseGear(context: Context, startMs: Long, gearId: Long?) {
        HomeserverSync.statePrefs(context).edit().apply {
            if (gearId == null) remove("gear_$startMs") else putLong("gear_$startMs", gearId)
        }.apply()
    }
    fun chosenGear(context: Context, startMs: Long): Long? =
        HomeserverSync.statePrefs(context).let { if (it.contains("gear_$startMs")) it.getLong("gear_$startMs", 0L) else null }
}

// ── Live position during an outdoor workout ──────────────────────────────────
// About once a minute the new points go to the server, which shows them on a map while the workout is
// going on. Nothing is kept there afterwards: the finished session is what counts.

internal object LiveShare {
    private const val TAG = "LiveShare"
    private const val EVERY_MS = 60_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val waiting = ArrayList<Triple<Long, Double, Double>>()
    private var job: Job? = null
    private var id: String? = null

    /** Set by the timer service (TimerForegroundService.kt). */
    @Volatile var paused = false
    /** The workout's time so far, pauses left out: the timer service keeps it up to date. */
    @Volatile var seconds = 0

    /** Off in Settings → Homeserver; on by default. */
    fun enabled(context: Context) = PreferencesManager.getInstance(context).tracker.getBoolean("homeserver_live", true)

    fun start(context: Context, type: String, startMs: Long) {
        val base = HomeserverSync.url(context) ?: return
        if (!enabled(context)) return
        val appContext = context.applicationContext
        synchronized(lock) {
            if (job?.isActive == true && id == "$startMs") return
            job?.cancel(); waiting.clear(); id = "$startMs"; paused = false
        }
        job = scope.launch {
            // The points so far, e.g. when the service starts again mid-run
            send(base, type, startMs)
            while (isActive) {
                delay(EVERY_MS)
                send(base, type, startMs)
            }
        }
        Log.d(TAG, "Sharing $type from $startMs")
    }

    fun onPoint(timeMs: Long, lat: Double, lon: Double) = synchronized(lock) {
        if (id != null && waiting.size < 20_000) waiting += Triple(timeMs, lat, lon)
    }

    /** The workout ended: the server stops showing it. */
    fun stop(context: Context) {
        val base = HomeserverSync.url(context)
        val ended = synchronized(lock) { id.also { id = null; waiting.clear() } }
        job?.cancel(); job = null
        if (base == null || ended == null) return
        scope.launch {
            try { HomeserverSync.request("$base/api/live/end", "POST", JSONObject().put("id", ended).toString().toByteArray(), json = true) }
            catch (e: Exception) { Log.d(TAG, "End not sent: ${e.message}") }
        }
    }

    private fun send(base: String, type: String, startMs: Long) {
        val points = synchronized(lock) { ArrayList(waiting).also { waiting.clear() } }
        val live = RouteRecorder.live.value
        val body = JSONObject()
            .put("id", "$startMs").put("sport", type).put("start", startMs / 1000)
            .put("meters", live.meters).put("moving", seconds)
            .put("paused", paused)
            .put("points", JSONArray().apply { for ((t, lat, lon) in points) put(JSONObject().put("t", t / 1000).put("lat", lat).put("lon", lon)) })
        HeartRateMonitor.bpm.value?.let { if (it > 0) body.put("hr", it) }
        try {
            val (code, _) = HomeserverSync.request("$base/api/live", "POST", body.toString().toByteArray(), json = true)
            if (code != 200) throw java.io.IOException("answered $code")
        } catch (e: Exception) {
            // Kept for the next try: out of coverage for a while, the trail fills in afterwards
            synchronized(lock) { if (id == "$startMs") waiting.addAll(0, points) }
            Log.d(TAG, "Not sent: ${e.message}")
        }
    }
}
