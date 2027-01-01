package com.serkka.tracker

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Link
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

// ── Homeserver (own training log server) ─────────────────────────────────────
// The homeserver is a self-hosted training log. With its address saved in Settings → Backup & data, every
// session goes there by itself (again when it's edited), and "Send to homeserver" shows up in the share
// sheet for .fit, .gpx and .tcx files, e.g. a run exported from a watch's app. Off by default.
// Everything else on the server (watch activities, older history) comes the other way and fills the log
// here, read-only. Deleting a session here doesn't delete it there.

internal object HomeserverSync {
    private const val WORK_NAME = "HomeserverSync"
    private const val PREF_URL = "homeserver_url"         // in tracker_prefs: a setting
    private const val STATE_FILE = "homeserver_sync"      // what has been sent from this phone
    private const val SKIP_BEFORE = "skip_before_ms"
    private const val LAST_OK = "last_ok_ms"
    private const val LAST_ERROR = "last_error"
    private const val MAX_FILE = 64 * 1024 * 1024

    fun url(context: Context): String? =
        PreferencesManager.getInstance(context).tracker.getString(PREF_URL, null)?.takeIf { it.isNotBlank() }

    internal fun statePrefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(STATE_FILE, Context.MODE_PRIVATE)

    private val mutex = Mutex()   // a replaced worker may still be finishing its last request

    private fun outbox(context: Context) = File(context.filesDir, "homeserver_outbox")

    /** One line for the settings row. */
    fun summary(context: Context): String {
        if (url(context) == null) return "Send sessions to your own training log"
        val s = statePrefs(context)
        s.getString(LAST_ERROR, null)?.let { return it }
        val last = s.getLong(LAST_OK, 0L)
        if (last == 0L) return "Connected"
        return "Connected · updated " + android.text.format.DateUtils.getRelativeTimeSpanString(last)
    }

    /** Checks and saves the address ("" turns it off). Returns what to tell the user. */
    suspend fun connect(context: Context, typed: String): String = withContext(Dispatchers.IO) {
        val prefs = PreferencesManager.getInstance(context).tracker
        val address = typed.trim().trimEnd('/')
        if (address.isEmpty()) {
            prefs.edit().remove(PREF_URL).apply()
            WorkoutDatabase.getDatabase(context).workoutSessionDao().deleteRemote()
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
            updateShareTarget(context)
            return@withContext "Homeserver is off"
        }
        if (address.startsWith("http://")) return@withContext "The address has to start with https://"
        val full = if (address.startsWith("https://")) address else "https://$address"
        try {
            val (code, body) = request("$full/api/status", "GET")
            if (code != 200 || !JSONObject(body).has("activities")) return@withContext "That address isn't a suitable server"
        } catch (e: IOException) {
            Log.w("HomeserverSync", "Connect failed", e)
            return@withContext "Couldn't reach that address, so it wasn't saved"
        } catch (e: org.json.JSONException) {
            return@withContext "That address isn't a suitable server"
        }
        // Another server hasn't got anything yet
        if (url(context) != full) {
            forgetSent(context)
            WorkoutDatabase.getDatabase(context).workoutSessionDao().deleteRemote()
        }
        prefs.edit().putString(PREF_URL, full).apply()
        start(context)
        "Connected. Your sessions are on their way."
    }

    /** Sends whatever hasn't been sent, now or as soon as the server can be reached. Cheap when there's nothing to do. */
    fun start(context: Context) {
        updateShareTarget(context)
        if (url(context) == null) return
        val request = OneTimeWorkRequestBuilder<HomeserverWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
            .build()
        // REPLACE: a new session shouldn't wait for an old retry. Sending twice is harmless, the server
        // updates a session it already has.
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }

    /**
     * After the database is cleared or replaced. Session ids then start over, and a remembered id would
     * make a new session overwrite an old one on the server.
     */
    fun forgetSent(context: Context) {
        statePrefs(context).edit().clear().commit()
    }

    /** Demo sessions stay on the phone: nothing that started before now is sent. Call before seeding. */
    fun skipUntilNow(context: Context) {
        statePrefs(context).edit().putLong(SKIP_BEFORE, System.currentTimeMillis()).commit()
    }

    /** "Send to homeserver" is in the share sheet only while there's a server to send to. */
    private fun updateShareTarget(context: Context) {
        val wanted = if (url(context) != null) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                     else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        val target = ComponentName(context, ShareToHomeserverActivity::class.java)
        val pm = context.packageManager
        if (pm.getComponentEnabledSetting(target) != wanted) {
            pm.setComponentEnabledSetting(target, wanted, PackageManager.DONT_KILL_APP)
        }
    }

    // ── Sending ──────────────────────────────────────────────────────────────

    /** False when the server can't be reached and it should be tried again later. */
    suspend fun syncAll(context: Context): Boolean = withContext(Dispatchers.IO) { mutex.withLock { sync(context) } }

    private suspend fun sync(context: Context): Boolean {
        val base = url(context) ?: return true
        val state = statePrefs(context)
        var problem: String? = null
        try {
            val skipBefore = state.getLong(SKIP_BEFORE, 0L)
            val dao = WorkoutDatabase.getDatabase(context).workoutSessionDao()
            for (session in dao.getAllOnce()) {
                if (session.remoteId != null || session.date < skipBefore) continue
                // "id it was sent as|hash of what was sent|activity on the server". The first stays the same
                // when the date is edited; the last is 0 when the server didn't keep it.
                val key = "s${session.id}"
                val known = state.getString(key, null)?.split('|')
                val hash = (session.hashCode() * 31 + (HomeserverData.chosenGear(context, session.date) ?: -1L).hashCode()).toString()
                if (known?.size == 3 && known[1] == hash) continue
                val id = known?.get(0) ?: "overclock:${session.id}-${session.date}"
                val route = if (session.distanceMeters != null) dao.getRoute(session.id)?.let { RoutePoint.unpack(it.points) } else null
                val (code, body) = request("$base/api/record", "PUT", recordJson(id, session, route, HomeserverData.chosenGear(context, session.date)).toByteArray())
                if (code >= 500) throw IOException("The server answered $code")
                if (code != 200) problem = "\"${session.name}\" wasn't accepted: ${message(body, code)}"
                val activity = if (code == 200) JSONObject(body).optLong("id") else 0L
                state.edit().putString(key, "$id|$hash|$activity").apply()
            }
            outbox(context).listFiles()?.sortedBy { it.name }?.forEach { file ->
                val (code, body) = request("$base/api/upload?filename=${Uri.encode(file.name)}", "POST", file.readBytes())
                if (code >= 500) throw IOException("The server answered $code")
                if (code != 200) problem = "A shared file wasn't accepted: ${message(body, code)}"
                file.delete()
            }
            fetch(context, base, dao, state)
            // Sets, body weight, steps, the checklist, the accent colour and gear (HomeserverData.kt)
            HomeserverData.sync(context, base)
        } catch (e: IOException) {
            Log.w("HomeserverSync", "Sending failed", e)
            state.edit().putString(LAST_ERROR, "Can't reach the server, trying again later").apply()
            return false
        } catch (e: org.json.JSONException) {
            Log.w("HomeserverSync", "Unexpected answer", e)
            problem = "The server gave an answer Overclock doesn't understand"
        }
        state.edit().apply {
            if (problem != null) putString(LAST_ERROR, problem) else remove(LAST_ERROR)
            if (problem == null) putLong(LAST_OK, System.currentTimeMillis())
        }.apply()
        return true
    }

    /**
     * The rest of the server's log. Activities that came from this phone are left out, also when their session
     * was deleted here since; a session without a strap gets the watch's heart rate if the server has it.
     */
    private suspend fun fetch(context: Context, base: String, dao: WorkoutSessionDao, state: SharedPreferences) {
        // Demo data stays by itself
        if (context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE).getBoolean("demo_seeded", false)) return
        val (code, body) = request("$base/api/summary", "GET")
        if (code != 200) throw IOException("The server answered $code")
        val own = HashMap<Long, Int>()   // activity on the server → session here
        for ((key, value) in state.all) {
            val session = key.removePrefix("s").toIntOrNull() ?: continue
            val activity = (value as? String)?.split('|')?.getOrNull(2)?.toLongOrNull() ?: continue
            if (activity > 0) own[activity] = session
        }
        val all = dao.getAllOnce()
        val byId = all.associateBy { it.id }
        val old = all.filter { it.remoteId != null }.associateBy { it.remoteId }
        val new = ArrayList<WorkoutSession>()
        val changed = ArrayList<WorkoutSession>()
        val kept = HashSet<Long>()
        val list = JSONArray(body)
        for (i in 0 until list.length()) {
            val a = list.getJSONObject(i)
            val id = a.getLong("id")
            val avgHr = a.optInt("avgHr").takeIf { it > 0 }
            val maxHr = a.optInt("maxHr").takeIf { it > 0 }
            if (id in own) {
                val session = byId[own[id]] ?: continue
                if (session.avgHr == null && avgHr != null) changed += session.copy(avgHr = avgHr, maxHr = maxHr)
                continue
            }
            kept += id
            val session = WorkoutSession(
                id = old[id]?.id ?: 0,
                name = a.getString("name"),
                type = a.getString("sport"),
                date = a.getLong("start") * 1000,
                durationSeconds = a.optInt("moving").takeIf { it > 0 } ?: a.getInt("elapsed"),
                avgHr = avgHr,
                maxHr = maxHr,
                distanceMeters = a.optDouble("distance", 0.0).toInt().takeIf { it > 0 },
                remoteId = id
            )
            if (session.id == 0) new += session else if (session != old[id]) changed += session
        }
        val gone = old.values.filter { it.remoteId !in kept }
        if (new.isNotEmpty() || changed.isNotEmpty() || gone.isNotEmpty()) dao.apply(new, changed, gone)
    }

    /** An activity's page on the server: map, charts, splits. Null when no server is set. */
    fun pageOf(context: Context, session: WorkoutSession): Uri? {
        val id = session.remoteId ?: return null
        return url(context)?.let { Uri.parse("$it/#/a/$id") }
    }

    private fun message(body: String, code: Int) =
        runCatching { JSONObject(body).getString("message") }.getOrDefault("error $code")

    /** One array per measure, seconds since the start. Times without a reading are null. */
    private fun recordJson(id: String, session: WorkoutSession, route: List<RoutePoint>?, gear: Long?): String {
        val time = JSONArray()
        val hr = JSONArray()
        val json = JSONObject()
        var elapsed = session.durationSeconds
        if (route != null) {
            // A route keeps its own heart rate: its clock also runs while paused, the samples' doesn't
            val lat = JSONArray(); val lon = JSONArray(); val ele = JSONArray()
            for (p in route) {
                time.put(p.second); lat.put(p.lat); lon.put(p.lon)
                ele.put(p.ele ?: JSONObject.NULL)
                hr.put(if (p.hr > 0) p.hr else JSONObject.NULL)
            }
            json.put("lat", lat).put("lon", lon).put("ele", ele)
            // What was moved while paused doesn't count there either
            val resumed = route.filter { it.resumed }.map { it.second }
            if (resumed.isNotEmpty()) json.put("resumed", JSONArray(resumed))
            elapsed = maxOf(elapsed, route.lastOrNull()?.second ?: 0)
        } else session.hrSampleList().forEachIndexed { i, bpm ->
            val offset = (i + 1) * HeartRateMonitor.SAMPLE_SECONDS
            if (offset <= session.durationSeconds) {
                time.put(offset)
                hr.put(if (bpm > 0) bpm else JSONObject.NULL)
            }
        }
        return json
            .put("id", id)
            .put("name", session.name)
            .put("sport", session.type)
            .put("start", session.date / 1000)
            .put("elapsed", elapsed)
            .put("notes", session.notes)
            .apply { if (gear != null) put("gear", gear) }
            .put("time", time)
            .put("hr", hr)
            .toString()
    }

    internal fun request(url: String, method: String, body: ByteArray? = null, json: Boolean = false): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 10_000
            c.readTimeout = 60_000
            c.instanceFollowRedirects = false
            c.setRequestProperty("X-Homeserver", "1")       // the server asks for it on every change
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", if (json) "application/json" else "application/octet-stream")
                c.setFixedLengthStreamingMode(body.size)
                c.outputStream.use { it.write(body) }
            }
            val code = c.responseCode
            val stream = if (code < 400) c.inputStream else c.errorStream
            return code to (stream?.use { it.readBytes().decodeToString() } ?: "")
        } finally {
            c.disconnect()
        }
    }

    // ── Shared files ─────────────────────────────────────────────────────────

    /** Keeps a copy to send; the right to read [uri] ends with the share. Returns what to tell the user. */
    suspend fun takeShared(context: Context, uri: Uri?): String = withContext(Dispatchers.IO) {
        // Only files other apps hand over, never a path into this app's own storage
        if (uri?.scheme != "content" || uri.authority?.startsWith(context.packageName) == true) return@withContext "No file to send"
        try {
            val data = context.contentResolver.openInputStream(uri)?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    if (out.size() > MAX_FILE) return@withContext "That file is too big"
                }
                out.toByteArray()
            } ?: return@withContext "Couldn't read the file"
            val type = fileType(data) ?: return@withContext "Only .fit, .gpx and .tcx files can be sent"
            val dir = outbox(context).apply { mkdirs() }
            // Written under another name first, so a half-written file is never sent
            val part = File.createTempFile("part", null, context.cacheDir)
            part.writeBytes(data)
            val target = File(dir, "${System.currentTimeMillis()}-${System.nanoTime() % 1000}.$type")
            if (!part.renameTo(target)) return@withContext "Couldn't save the file"
            start(context)
            "Sending to homeserver"
        } catch (e: Exception) {
            Log.w("HomeserverSync", "Share failed", e)
            "Couldn't read the file"
        }
    }

    /** By what's inside: apps often share these without a proper name or type. */
    private fun fileType(data: ByteArray): String? {
        if (data.size > 12 && String(data, 8, 4, Charsets.US_ASCII) == ".FIT") return "fit"
        val head = String(data, 0, minOf(data.size, 2000), Charsets.UTF_8)
        return when {
            "<gpx" in head -> "gpx"
            "<TrainingCenterDatabase" in head -> "tcx"
            else -> null
        }
    }
}

class HomeserverWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        if (HomeserverSync.syncAll(applicationContext)) Result.success() else Result.retry()
}

/** "Send to homeserver" in the share sheet. Has no screen: takes the file, says so and closes. */
class ShareToHomeserverActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = if (intent?.action == Intent.ACTION_SEND)
            IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) else null
        lifecycleScope.launch {
            val text = HomeserverSync.takeShared(applicationContext, uri)
            Toast.makeText(applicationContext, text, Toast.LENGTH_SHORT).show()
            setResult(Activity.RESULT_OK)
            finish()
        }
    }
}

/** Settings → Backup & data → Homeserver: the server's address. */
@Composable
internal fun HomeserverSheet(primaryColor: Color, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    val context = LocalContext.current
    var address by rememberSaveable { mutableStateOf(HomeserverSync.url(context).orEmpty()) }
    FormSheet(
        title = "Homeserver",
        primaryColor = primaryColor,
        onDismiss = onDismiss,
        onConfirm = { onSave(address) }
    ) {
        Text(
            "Connect your training log to your own server. Every session is sent there with its route and heart rate, " +
                "and everything else in it, like runs from your watch, shows up in Sessions and the Calendar here. " +
                "You can also share .fit, .gpx and .tcx files to it from other apps.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        TrackerTextField(
            value = address,
            onValueChange = { address = it },
            label = "Server address",
            primaryColor = primaryColor,
            leadingIcon = Icons.Default.Link,
            placeholder = "https://",
            supportingText = "Leave empty to turn it off and take its activities out of the log here. Deleting a session here keeps it there.",
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false)
        )
        // Outdoor workouts show on the server's map while they go on (HomeserverData.kt)
        var live by rememberSaveable { mutableStateOf(LiveShare.enabled(context)) }
        Text("Live position", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        androidx.compose.foundation.layout.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
            listOf(true to "Share", false to "Don't share").forEach { (on, label) ->
                FilterChip(
                    selected = live == on,
                    onClick = {
                        live = on
                        PreferencesManager.getInstance(context).tracker.edit().putBoolean("homeserver_live", on).apply()
                    },
                    label = { Text(label) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = primaryColor.copy(alpha = 0.2f),
                        selectedLabelColor = primaryColor
                    )
                )
            }
        }
        Text(
            "During a run, ride or walk, where you are goes to the server about once a minute, so it can be followed there.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
