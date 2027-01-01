package com.serkka.tracker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

class TimerForegroundService : Service() {

    private val handler   = Handler(Looper.getMainLooper())
    // v3 = IMPORTANCE_LOW (still silent) so the notification and its Start rest / Pause buttons show
    // on the lock screen. A channel's importance can't be raised in place, hence the new ID.
    private val channelId = "timer_channel_v3"
    private val notifId   = 42

    private var elapsedSeconds = 0L
    private var isRunning      = false

    // Wall-clock anchors for accurate timing
    private var wallClockBase = 0L
    private var elapsedAtBase = 0L

    // Current lap, mirrored from WorkoutTimerViewModel (ACTION_LAP) with the same anchors, so the
    // notification shows the same countdown / "+m:ss over" as the ring.
    private var lapSeconds = 0L
    private var lapAtBase = 0L
    private var lapWallBase = 0L          // 0 = lap not ticking (paused)
    private var lapDuration = 60L
    // False until the first rest is started (ring tap / Start rest): no countdown, no alert
    private var lapActive = false

    // Outdoor workout: its activity type. Records the route (RouteRecorder.kt) and has no rests.
    private var outdoorType: String? = null
    private var mayUseLocation = false    // the system lets this service use location in the background

    private fun currentLap(now: Long = System.currentTimeMillis()) = when {
        !lapActive -> 0L
        isRunning && lapWallBase > 0L -> lapAtBase + (now - lapWallBase) / 1000
        else -> lapAtBase
    }

    private val timerPrefs by lazy {
        getSharedPreferences("timer_state", MODE_PRIVATE)
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (isRunning) {
                val now = System.currentTimeMillis()
                elapsedSeconds = elapsedAtBase + (now - wallClockBase) / 1000
                val lap = currentLap(now)
                // The ring ran out since the last tick: buzz + headphone beep (RingAlert.kt), once per
                // lap (not again every ring length while the rest time counts up). Lives here, not in
                // the screen, so it also fires with the screen off or the app swiped away.
                if (lapActive && lapSeconds < lapDuration && lap >= lapDuration) {
                    RingAlert.fire(this@TimerForegroundService)
                }
                lapSeconds = lap
                LiveShare.seconds = elapsedSeconds.toInt()
                updateNotification()
                saveTimerState()
                // Next tick just after the lap's next whole second, so the alert lands on 0:00
                val anchor = if (lapWallBase > 0L) lapWallBase else wallClockBase
                handler.postDelayed(this, 1000L - (now - anchor) % 1000L + 20L)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                elapsedSeconds = intent.getLongExtra(EXTRA_ELAPSED, 0L)
                elapsedAtBase = elapsedSeconds
                wallClockBase = System.currentTimeMillis()
                isRunning = true
                lapSeconds = 0L; lapAtBase = 0L; lapWallBase = wallClockBase   // ACTION_LAP follows with exact anchors
                lapActive = false   // a new workout waits for its first rest
                outdoorType = intent.getStringExtra(EXTRA_OUTDOOR_TYPE)
                createChannel()
                goForeground()
                if (outdoorType != null) {
                    RouteRecorder.begin(this)
                    // Where it is, on the homeserver's Live page (HomeserverData.kt); same id when picked up again
                    val start = wallClockBase - elapsedSeconds * 1000
                    timerPrefs.edit().putLong(PREF_LIVE_START, start).apply()
                    LiveShare.start(this, outdoorType!!, start)
                }
                handler.removeCallbacks(ticker)
                handler.postDelayed(ticker, 1000)
                saveTimerState()
            }
            ACTION_PAUSE -> pauseHere()
            ACTION_RESUME -> {
                elapsedSeconds = intent.getLongExtra(EXTRA_ELAPSED, elapsedSeconds)
                elapsedAtBase = elapsedSeconds
                wallClockBase = System.currentTimeMillis()
                isRunning = true
                outdoorType = intent.getStringExtra(EXTRA_OUTDOOR_TYPE)
                resumeRoute()
                handler.removeCallbacks(ticker)
                handler.postDelayed(ticker, 1000)
                updateNotification()
                saveTimerState()
            }
            ACTION_LAP -> {
                // A fresh instance (the old one was killed, or the workout already ended): pick the
                // saved workout back up first, or stop if there isn't one, so a late lap update
                // can't bring back a timer that was already stopped.
                if (wallClockBase == 0L && !recoverFromPrefs()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                lapAtBase = intent.getLongExtra(EXTRA_LAP_AT_BASE, 0L)
                lapWallBase = intent.getLongExtra(EXTRA_LAP_WALL_BASE, 0L)
                lapDuration = intent.getLongExtra(EXTRA_LAP_DURATION, lapDuration).coerceAtLeast(1L)
                lapActive = intent.getBooleanExtra(EXTRA_LAP_ACTIVE, true)
                lapSeconds = currentLap()
                resumeRoute()   // the app was just opened again after being killed: location works again
                updateNotification()
                saveTimerState()
            }
            // Notification buttons. While the app's timer (WorkoutTimerViewModel) is alive it handles
            // them, exactly like tapping the ring / pause button, and syncs back here. With the app
            // swiped away the service does it itself; the app picks the state up when reopened.
            ACTION_NOTIF_REST, ACTION_NOTIF_TOGGLE -> {
                if (wallClockBase == 0L && !recoverFromPrefs()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                val rest = intent.action == ACTION_NOTIF_REST
                if (TimerRemote.hasListener()) {
                    TimerRemote.send(if (rest) TimerRemote.Command.Rest else TimerRemote.Command.Toggle)
                } else if (rest) {
                    restHere()
                } else if (isRunning) {
                    pauseHere()
                    HeartRateMonitor.pauseRecording()
                } else {
                    resumeHere()
                    HeartRateMonitor.resumeRecording()
                }
            }
            ACTION_STOP -> {
                LiveShare.stop(this)
                isRunning = false
                handler.removeCallbacks(ticker)
                clearTimerState()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            null -> {
                // Service restarted by the system — recover state
                if (!recoverFromPrefs()) stopSelf()
            }
        }
        return START_STICKY
    }

    /** Shows the notification as a foreground service, which may use location during an outdoor workout. */
    private fun goForeground() {
        // Always with an explicit type: without one Android takes every type in the manifest, and
        // starting with "location" fails while its permission isn't granted.
        val timer = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        mayUseLocation = false
        if (outdoorType != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && RouteRecorder.hasPermission(this)) {
            try {
                ServiceCompat.startForeground(
                    this, notifId, buildNotification(), timer or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                )
                mayUseLocation = true
                return
            } catch (e: RuntimeException) {
                // Restarted by the system in the background: no location until the app is opened again
                android.util.Log.w("TimerService", "No location in the background", e)
            }
        }
        ServiceCompat.startForeground(this, notifId, buildNotification(), timer)
    }

    private fun resumeRoute() {
        if (outdoorType == null || !isRunning) return
        LiveShare.paused = false
        if (!mayUseLocation) goForeground()
        RouteRecorder.resume(this)
    }

    private fun pauseHere() {
        // Snapshot accurate elapsed before pausing
        if (isRunning && wallClockBase > 0L) {
            elapsedSeconds = elapsedAtBase + (System.currentTimeMillis() - wallClockBase) / 1000
            lapSeconds = currentLap()
            lapAtBase = lapSeconds
            lapWallBase = 0L
        }
        isRunning = false
        if (outdoorType != null) RouteRecorder.pause()
        LiveShare.paused = true
        handler.removeCallbacks(ticker)
        updateNotification()
        saveTimerState()
    }

    /** Resume without the app (notification button): continue from the current total and lap. */
    private fun resumeHere() {
        elapsedAtBase = elapsedSeconds
        wallClockBase = System.currentTimeMillis()
        lapAtBase = lapSeconds
        lapWallBase = wallClockBase
        isRunning = true
        resumeRoute()
        handler.removeCallbacks(ticker)
        handler.postDelayed(ticker, 1000)
        updateNotification()
        saveTimerState()
    }

    /** Start a new rest without the app (notification button), same as tapping the ring. */
    private fun restHere() {
        if (!isRunning || outdoorType != null) return
        RingAlert.vibrate(this)
        lapActive = true
        val now = System.currentTimeMillis()
        lapWallBase = now - (now - wallClockBase) % 1000L   // tick in step with the total
        lapAtBase = 0L
        lapSeconds = 0L
        handler.removeCallbacks(ticker)
        handler.postDelayed(ticker, 1000L - (now - lapWallBase) % 1000L + 20L)
        updateNotification()
        saveTimerState()
    }

    /** Restores a workout saved by [saveTimerState] and shows its notification. False if none. */
    private fun recoverFromPrefs(): Boolean {
        val saved = timerPrefs
        if (!saved.getBoolean("active", false)) return false
        val savedElapsed = saved.getLong("elapsed_seconds", 0L)
        val savedTimestamp = saved.getLong("timestamp", 0L)
        val wasRunning = saved.getBoolean("running", false)
        val drift = if (wasRunning && savedTimestamp > 0L)
            (System.currentTimeMillis() - savedTimestamp) / 1000 else 0L
        elapsedSeconds = savedElapsed + drift
        elapsedAtBase = elapsedSeconds
        wallClockBase = System.currentTimeMillis()
        isRunning = wasRunning
        lapDuration = saved.getLong("lap_duration", lapDuration)
        lapActive = saved.getBoolean("lap_active", true)   // older saves: a rest was always running
        lapSeconds = if (lapActive) saved.getLong("lap_seconds", 0L) + drift else 0L
        lapAtBase = lapSeconds
        lapWallBase = if (wasRunning) wallClockBase else 0L
        outdoorType = saved.getString(PREF_OUTDOOR_TYPE, null)
        createChannel()
        goForeground()
        outdoorType?.let { type -> timerPrefs.getLong(PREF_LIVE_START, 0L).takeIf { it > 0 }?.let { LiveShare.start(this, type, it) } }
        if (isRunning) {
            if (outdoorType != null) RouteRecorder.resume(this)
            handler.removeCallbacks(ticker)
            handler.postDelayed(ticker, 1000)
        }
        return true
    }

    private fun saveTimerState() {
        timerPrefs.edit()
            .putBoolean("active", true)
            .putBoolean("running", isRunning)
            .putLong("elapsed_seconds", elapsedSeconds)
            .putLong("lap_seconds", lapSeconds)          // WorkoutTimerViewModel recovers the lap from these
            .putLong("lap_duration", lapDuration)
            .putBoolean("lap_active", lapActive)
            .putString(PREF_OUTDOOR_TYPE, outdoorType)
            .putLong("timestamp", System.currentTimeMillis())
            .apply()
    }

    private fun clearTimerState() {
        timerPrefs.edit().clear().apply()
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0,
            packageManager.getLaunchIntentForPackage(packageName) ?: Intent(),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val timeString = formatElapsed(elapsedSeconds)
        // This base time is used by the Chronometer to show live ticking
        val baseTime = System.currentTimeMillis() - (elapsedSeconds * 1000)
        // Same as the ring: count down the set time, then count up how long past it you've rested
        val outdoor = outdoorType
        val route = RouteRecorder.live.value
        val lapText = when {
            outdoor != null -> listOfNotNull("${formatKm(route.meters)} km", formatPace(outdoor, route.speed)).joinToString(" · ")
            !lapActive -> "Rest ${formatElapsed(lapDuration)} · not started"   // before the first ring tap
            lapSeconds >= lapDuration -> "+${formatElapsed(lapSeconds - lapDuration)} over"
            else -> "${formatElapsed(lapDuration - lapSeconds)} left"
        }

        fun button(action: String, requestCode: Int) = PendingIntent.getService(
            this, requestCode,
            Intent(this, TimerForegroundService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val builder = NotificationCompat.Builder(this, channelId)
        // Buttons: Start rest (not outdoors) + Pause while running, Resume while paused
        if (isRunning) {
            if (outdoor == null) builder.addAction(R.drawable.ic_stat_timer, "Start rest", button(ACTION_NOTIF_REST, 1))
            builder.addAction(R.drawable.ic_stat_timer, "Pause", button(ACTION_NOTIF_TOGGLE, 2))
        } else {
            builder.addAction(R.drawable.ic_stat_timer, "Resume", button(ACTION_NOTIF_TOGGLE, 2))
        }

        // Status bar chip (Android 16 "Live Update"): the system shows promoted ongoing notifications
        // as a pill in the status bar. Short text only: the rest countdown, the time over it, or
        // (before the first rest / while paused) the total time.
        val chipText = when {
            !isRunning || !lapActive -> timeString
            lapSeconds >= lapDuration -> "+${formatElapsed(lapSeconds - lapDuration)}"
            else -> formatElapsed(lapDuration - lapSeconds)
        }

        return builder
            .setRequestPromotedOngoing(true)
            .setShortCriticalText(chipText)
            .setContentTitle(lapText)
            .setContentText((if (isRunning) "" else "Paused · ") + "Total $timeString")
            .setSmallIcon(R.drawable.ic_stat_timer)
            .setTicker("Workout")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setWhen(baseTime)
            .setShowWhen(isRunning)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openIntent)
            .build()
    }

    private fun updateNotification() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(notifId, buildNotification())
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        // Remove the older timer channels (v2 was MIN, which hid it from the lock screen)
        manager.deleteNotificationChannel("timer_channel")
        manager.deleteNotificationChannel("timer_channel_v2")
        val channel = NotificationChannel(
            channelId,
            "Workout Timer",
            NotificationManager.IMPORTANCE_LOW   // silent: no sound, vibration or pop-up
        ).apply {
            description = "Shows elapsed workout time"
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(ticker)
    }

    companion object {
        const val ACTION_START  = "com.serkka.tracker.TIMER_START"
        const val ACTION_PAUSE  = "com.serkka.tracker.TIMER_PAUSE"
        const val ACTION_RESUME = "com.serkka.tracker.TIMER_RESUME"
        const val ACTION_STOP   = "com.serkka.tracker.TIMER_STOP"
        const val ACTION_LAP    = "com.serkka.tracker.TIMER_LAP"
        const val ACTION_NOTIF_REST   = "com.serkka.tracker.TIMER_NOTIF_REST"
        const val ACTION_NOTIF_TOGGLE = "com.serkka.tracker.TIMER_NOTIF_TOGGLE"
        const val EXTRA_ELAPSED = "elapsed"
        const val EXTRA_LAP_AT_BASE    = "lap_at_base"
        const val EXTRA_LAP_WALL_BASE  = "lap_wall_base"
        const val EXTRA_LAP_DURATION   = "lap_duration"
        const val EXTRA_LAP_ACTIVE     = "lap_active"
        const val EXTRA_OUTDOOR_TYPE   = "outdoor_type"
        const val PREF_LIVE_START      = "live_start"     // in timer_state: the outdoor workout's id on the Live page
        const val PREF_OUTDOOR_TYPE    = "outdoor_type"   // in timer_state, next to the running workout
    }
}

/**
 * Notification buttons → the app's timer. WorkoutTimerViewModel collects [commands] while it's
 * alive; with no collector (app swiped away) the service handles the button itself.
 */
internal object TimerRemote {
    enum class Command { Rest, Toggle }

    private val _commands = MutableSharedFlow<Command>(extraBufferCapacity = 4)
    val commands: SharedFlow<Command> = _commands.asSharedFlow()

    fun hasListener() = _commands.subscriptionCount.value > 0
    fun send(command: Command) { _commands.tryEmit(command) }
}
