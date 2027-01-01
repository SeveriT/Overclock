package com.serkka.tracker

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.LocationSearching
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.launch

// ── Before the start: what kind of workout ───────────────────────────────────

/** Asked when the timer is started. [onPick] gets null for the gym. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorkoutKindSheet(
    primaryColor: Color,
    onPick: (WorkoutActivityType?) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    fun pick(type: WorkoutActivityType?) {
        scope.launch { sheetState.hide() }.invokeOnCompletion { onDismiss(); onPick(type) }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Text(
                "What are you going to do?",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = PageGutter).padding(bottom = 8.dp)
            )
            KindRow("WeightTraining", "Gym", primaryColor) { pick(null) }
            outdoorActivityTypes.forEach { type -> KindRow(type.typeId, type.label, primaryColor) { pick(type) } }
        }
    }
}

@Composable
private fun KindRow(typeId: String, label: String, primaryColor: Color, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = PageGutter),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(getIconForActivity(typeId, label), contentDescription = null, tint = primaryColor, modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(16.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
    }
}

/** Hands an outdoor activity on to [onReady] once precise location is allowed, asking for it if needed. */
@Composable
internal fun rememberLocationGate(onReady: (WorkoutActivityType) -> Unit): (WorkoutActivityType) -> Unit {
    val context = LocalContext.current
    var wanted by remember { mutableStateOf<WorkoutActivityType?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (RouteRecorder.hasPermission(context)) wanted?.let(onReady)
        else Toast.makeText(context, "Recording a route needs precise location (Settings → Permissions)", Toast.LENGTH_LONG).show()
        wanted = null
    }
    return { type ->
        if (RouteRecorder.hasPermission(context)) onReady(type)
        else {
            wanted = type
            launcher.launch(RouteRecorder.permissions)
        }
    }
}

// ── Outdoor workout, in place of the ring ────────────────────────────────────

/** Four numbers: time, distance, pace (speed when riding or skiing) and heart rate. */
@Composable
internal fun OutdoorStats(
    type: WorkoutActivityType,
    elapsedSeconds: Long,
    hasStarted: Boolean,
    onHeartRateClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val route by RouteRecorder.live.collectAsState()
    val strap by HeartRateMonitor.state.collectAsState()
    val bpm by HeartRateMonitor.bpm.collectAsState()

    // Find satellites while you get ready, but only with the timer on screen
    val warm = !hasStarted && LocalPageVisible.current
    LifecycleResumeEffect(warm) {
        if (warm) RouteRecorder.warmUp(context)
        onPauseOrDispose { if (warm) RouteRecorder.coolDown() }
    }

    val asSpeed = showsSpeed(type.typeId)
    Column(modifier, verticalArrangement = Arrangement.SpaceEvenly) {
        Row(Modifier.fillMaxWidth()) {
            Stat("Time", formatElapsed(elapsedSeconds), null, Modifier.weight(1f))
            Stat("Distance", formatKm(route.meters), "km", Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth()) {
            Stat(
                if (asSpeed) "Speed" else "Pace",
                // "5:31 /km" → the number only; the unit has its own place
                formatPace(type.typeId, route.speed)?.substringBefore(' ') ?: "–",
                if (asSpeed) "km/h" else "/km",
                Modifier.weight(1f)
            )
            Stat(
                "Heart rate",
                bpm?.toString() ?: "–",
                when (strap) {
                    is HeartRateMonitor.State.Connected -> "bpm"
                    is HeartRateMonitor.State.Idle -> "Tap to connect"
                    else -> "Connecting…"
                },
                Modifier.weight(1f).clip(TrackerShapes.Pill).clickable(onClickLabel = "Heart rate monitor", onClick = onHeartRateClick)
            )
        }
    }
}

@Composable
private fun Stat(label: String, value: String, unit: String?, modifier: Modifier = Modifier) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier.padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = muted, maxLines = 1)
        Text(
            value,
            fontSize = 42.sp,
            lineHeight = 50.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(unit ?: "", style = MaterialTheme.typography.labelLarge, color = muted, maxLines = 1)
    }
}

/** How exactly GPS knows where you are, in metres. Smaller is better. */
@Composable
internal fun GpsAccuracy(hasStarted: Boolean, isRunning: Boolean, primaryColor: Color, modifier: Modifier = Modifier) {
    val route by RouteRecorder.live.collectAsState()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val paused = hasStarted && !isRunning   // GPS rests then too
    val accuracy = route.accuracy
    val good = !paused && accuracy != null && accuracy <= RouteRecorder.MAX_ERROR_METERS
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(
            when {
                !route.locationOn -> Icons.Default.LocationOff
                good || paused -> Icons.Default.LocationOn
                else -> Icons.Default.LocationSearching
            },
            contentDescription = null,
            tint = if (good) primaryColor else muted,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            when {
                !route.locationOn -> "Location is off"
                paused -> "GPS paused"
                accuracy == null -> "Finding GPS…"
                good -> "GPS accuracy ±${Math.round(accuracy)} m"
                else -> "Weak GPS, ±${Math.round(accuracy)} m"   // too vague to be recorded
            },
            style = MaterialTheme.typography.labelLarge,
            color = muted,
            maxLines = 1
        )
    }
}
