@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.serkka.tracker

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.time.ZoneId

data class WorkoutActivityType(
    val label: String,
    val typeId: String      // stored on WorkoutSession.type; drives getIconForActivity
)

val workoutActivityTypes = listOf(
    WorkoutActivityType("Weight Training", "WeightTraining"),
    WorkoutActivityType("Cardio",          "Cardio"),
    WorkoutActivityType("Other",           "Workout"),
)

@Composable
fun WorkoutTimerScreen(
    timerViewModel: WorkoutTimerViewModel,
    bottomPadding: Dp = 0.dp,
    topPadding: Dp,
    onSaveLocally: (name: String, type: String, startEpochMs: Long, durationSeconds: Int, hrSamples: List<Int>, routeFile: java.io.File?, meters: Double?) -> Unit = { _, _, _, _, _, _, _ -> }
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current

    val elapsedSeconds by timerViewModel.elapsedSeconds.collectAsState()
    val currentLapSeconds by timerViewModel.currentLapSeconds.collectAsState()
    val lapDurationSeconds by timerViewModel.lapDurationSeconds.collectAsState()
    val isRunning by timerViewModel.isRunning.collectAsState()
    val hasStarted by timerViewModel.hasStarted.collectAsState()
    val restStarted by timerViewModel.restStarted.collectAsState()
    val selectedType by timerViewModel.selectedType.collectAsState()
    val showUploadDialog by timerViewModel.showUploadDialog.collectAsState()
    val activityName by timerViewModel.activityName.collectAsState()
    val startDateTime by timerViewModel.startDateTime.collectAsState()
    val outdoorType by timerViewModel.outdoorType.collectAsState()
    val route by RouteRecorder.live.collectAsState()


    val timeString = formatElapsed(elapsedSeconds)
    // Lap time counts down from the ring length; once it's up (the buzz) it counts up as "+0:12",
    // showing how long you've rested past the set time, until the next lap tap.
    // Before the first ring tap the rest hasn't started: the ring stays empty and still, showing
    // the set rest time, until you tap it after your first set.
    val lapOvertime = restStarted && currentLapSeconds >= lapDurationSeconds
    val lapTimeString = when {
        !restStarted -> formatElapsed(lapDurationSeconds)
        lapOvertime -> "+" + formatElapsed(currentLapSeconds - lapDurationSeconds)
        else -> formatElapsed(lapDurationSeconds - currentLapSeconds)
    }

    // The ring fills only while counting down, then stays full while the rest time counts up
    // (it used to wrap round and refill every ring length). A lap tap empties it again.
    val rawProgress = when {
        !restStarted -> 0f
        lapOvertime -> 1f
        else -> currentLapSeconds / lapDurationSeconds.toFloat()
    }

    // Briefly show the new lap duration when the user adjusts it
    var showDurationHint by remember { mutableStateOf(false) }
    var firstDurationEmit by remember { mutableStateOf(true) }
    LaunchedEffect(lapDurationSeconds) {
        if (firstDurationEmit) {
            firstDurationEmit = false
            return@LaunchedEffect
        }
        showDurationHint = true
        kotlinx.coroutines.delay(2500L)   // long enough to read while tapping +/- (was 1.2 s)
        showDurationHint = false
    }
    val headAnim = remember { Animatable(rawProgress) }
    val tailAnim = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var prevLapSeconds by remember { mutableStateOf(currentLapSeconds) }
    var animatingOverride by remember { mutableStateOf(false) }

    // Normal per-second tick: smoothly tween head to rawProgress, but only when no
    // override animation is running. This prevents the override from fighting the tween.
    LaunchedEffect(rawProgress, animatingOverride) {
        if (!animatingOverride) {
            headAnim.animateTo(
                rawProgress,
                animationSpec = tween(durationMillis = 1000, easing = LinearEasing)
            )
        }
    }

    LaunchedEffect(currentLapSeconds) {
        val prev = prevLapSeconds
        val now = currentLapSeconds
        val lapReset = prev > 0L && now == 0L

        when {
            lapReset -> {
                animatingOverride = true
                scope.launch {
                    // Head is already at ~prev/60 from the continuous tween; just ease it to 0.
                    headAnim.animateTo(
                        0f,
                        animationSpec = tween(durationMillis = 650, easing = FastOutSlowInEasing)
                    )
                    animatingOverride = false
                }
            }
        }
        prevLapSeconds = now
    }

    val animatedProgress = (headAnim.value - tailAnim.value).coerceAtLeast(0f)
    val startAngle = -90f + tailAnim.value * 360f
    // Rest over: when the countdown reaches 0:00 the ring gives one soft glow pulse (with the buzz).
    // Only on the change itself, not when coming back to the screen while already over time.
    val restPulse = remember { Animatable(0f) }
    var wasOvertime by remember { mutableStateOf(lapOvertime) }
    LaunchedEffect(lapOvertime) {
        if (lapOvertime && !wasOvertime && hasStarted) {
            restPulse.snapTo(0f)
            restPulse.animateTo(1f, tween(180, easing = FastOutSlowInEasing))
            restPulse.animateTo(0f, tween(900, easing = LinearOutSlowInEasing))
        }
        wasOvertime = lapOvertime
    }
    val ringScale = 1f + 0.035f * restPulse.value
    val ringAppearance by animateFloatAsState(
        targetValue = if (hasStarted) 1f else 0f,
        animationSpec = tween(durationMillis = 650, easing = FastOutSlowInEasing),
        label = "timerRingAppearance"
    )
    val primaryColor = MaterialTheme.colorScheme.primary
    val trackColor = MaterialTheme.colorScheme.surfaceVariant

    // Bluetooth heart rate: reconnect the remembered strap whenever the timer is shown
    var showHeartRateSheet by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { HeartRateMonitor.reconnectSaved(context) }
    if (showHeartRateSheet) {
        HeartRateSheet(primaryColor = primaryColor, onDismiss = { showHeartRateSheet = false })
    }


    // Start asks what you're going to do. The gym starts right away; an outdoor activity first shows its
    // own screen, so GPS can find you before you press Start again.
    var showKindSheet by remember { mutableStateOf(false) }
    val pickOutdoor = rememberLocationGate(onReady = timerViewModel::setOutdoorType)
    if (showKindSheet) {
        WorkoutKindSheet(
            primaryColor = primaryColor,
            onPick = { type -> if (type == null) timerViewModel.start() else pickOutdoor(type) },
            onDismiss = { showKindSheet = false }
        )
    }

    // ── Layout ────────────────────────────────────────────────────────────────
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp)
            .padding(top = topPadding, bottom = 80.dp + bottomPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        // 12 dp (was 20): the saved space pays for the heart rate slot below the ring
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {

        Spacer(modifier = Modifier.weight(0.25f))

        val outdoor = outdoorType
        Box(contentAlignment = Alignment.Center) {
            Text(
                // Always there, so nothing below moves; outdoors the time is one of the stats
                text = if (hasStarted && outdoor == null) timeString else "",
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.ExtraBold,
                fontSize = if (hasStarted) 50.sp else 50.sp,
                letterSpacing = if (hasStarted) 2.sp else 0.sp,
                color = if (hasStarted) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface
            )
            if (outdoor != null) Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    getIconForActivity(outdoor.typeId, outdoor.label),
                    contentDescription = null,
                    tint = primaryColor,
                    modifier = Modifier.size(28.dp)
                )
                Spacer(Modifier.width(12.dp))
                Text(outdoor.label, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            }
            // Extra line for marathon sessions (Extras.kt). Offset overlay, so the ring doesn't move.
            if (elapsedSeconds >= 3 * 3600 && outdoor == null) {
                Text(
                    "Did you move in here?",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.TopCenter).offset(y = 64.dp)
                )
            }
        }


        Spacer(modifier = Modifier.weight(0.25f))

        // ── Ring + time display, or the outdoor stats in the same space ───────
        val screenHeight = LocalConfiguration.current.screenHeightDp.dp
        val ringSize = (screenHeight * 0.38f).coerceIn(200.dp, 320.dp)
        if (outdoor != null) OutdoorStats(
            type = outdoor,
            elapsedSeconds = elapsedSeconds,
            hasStarted = hasStarted,
            onHeartRateClick = { showHeartRateSheet = true },
            modifier = Modifier.fillMaxWidth().height(ringSize)
        )
        else Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(ringSize)
                .scale(ringScale)
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = ripple(bounded = false, radius = ringSize / 2),
                    onClick = {
                        if (timerViewModel.isRunning.value) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        timerViewModel.lap()
                    },
                    // Long press: stop the rest; the ring waits for the next tap
                    onLongClick = {
                        if (timerViewModel.stopRest()) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                    },
                    onLongClickLabel = "Stop rest"
                )
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val stroke = 14.dp.toPx()
                val inset = stroke / 2f
                val arcSize = Size(size.width - stroke, size.height - stroke)
                val topLeft = Offset(inset, inset)

                // Rest-over glow: a wide, fading halo on the ring's line
                if (restPulse.value > 0f) {
                    drawArc(
                        color = primaryColor.copy(alpha = 0.35f * restPulse.value),
                        startAngle = -90f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = stroke + 22.dp.toPx() * restPulse.value)
                    )
                }

                drawArc(
                    color = trackColor,
                    startAngle = -90f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )

                if (ringAppearance > 0f) {
                    // Always-visible dot at the 12 o'clock start so the ring never
                    // feels empty. Rounded stroke cap makes a tiny arc read as a dot.
                    drawArc(
                        color = primaryColor,
                        startAngle = -90f,
                        sweepAngle = 0.1f * ringAppearance,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = stroke, cap = StrokeCap.Round)
                    )

                    if (animatedProgress > 0f) {
                        drawArc(
                            color = primaryColor,
                            startAngle = startAngle,
                            sweepAngle = animatedProgress * 360f * ringAppearance,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = stroke, cap = StrokeCap.Round)
                        )
                    }
                }
            }

            // Faint live heart rate graph under the lap time (HeartRateUi.kt); drawing only
            RingHeartRateGraph(color = primaryColor, ringStroke = 14.dp, modifier = Modifier.fillMaxSize())

            // Over time: the counting-up rest time turns the accent colour
            val lapColor by animateColorAsState(
                targetValue = if (hasStarted && lapOvertime) primaryColor else MaterialTheme.colorScheme.onSurface,
                animationSpec = tween(Motion.MEDIUM),
                label = "lapOvertimeColor"
            )
            Text(
                text = if (hasStarted) lapTimeString else timeString,
                fontSize = if (elapsedSeconds >= 3600) 60.sp else 70.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 2.sp,
                color = lapColor
            )
            // Floating hint — overlays above the lap time without shifting layout
            val hintAlpha by animateFloatAsState(
                targetValue = if (showDurationHint) 1f else 0f,
                animationSpec = tween(durationMillis = Motion.SHORT),
                label = "durationHintAlpha"
            )
            if (hintAlpha > 0f) {
                Text(
                    text = "Ring: ${formatElapsed(lapDurationSeconds)}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary,
                    letterSpacing = 1.sp,
                    modifier = Modifier
                        .offset(y = (-58).dp)
                        .alpha(hintAlpha)
                )
            }
        }

        // Live heart rate (outdoors: GPS accuracy) between the ring and the controls, outside the ring so it doesn't catch
        // lap taps. Its own fixed slot: with the music widget showing, the weighted spacers are
        // close to zero, so a weighted slot left the chip squeezed against the ring and buttons.
        Row(
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.height(48.dp).fillMaxWidth()
        ) {
            if (outdoor != null) GpsAccuracy(hasStarted, isRunning, primaryColor)
            else if (hasStarted) HeartRateChip(   // before the start: only the ring, the time and Start
                primaryColor = primaryColor,
                onClick = { showHeartRateSheet = true }
            )
        }

        // ── Controls ──────────────────────────────────────────────────────────
        Row(
            // Nudged 16 dp lower (user request). An offset, so the ring and heart rate don't move
            modifier = Modifier.fillMaxWidth().offset(y = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Fixed-width left slot — Stop (paused) / -30 (running) / back from outdoors (not started) /
            // empty. Pure alpha fade.
            val stopAlpha by animateFloatAsState(
                targetValue = if (hasStarted && !isRunning) 1f else 0f,
                animationSpec = tween(Motion.SHORT),
                label = "stopAlpha"
            )
            val minusAlpha by animateFloatAsState(
                targetValue = if (isRunning && outdoorType == null) 1f else 0f,
                animationSpec = tween(Motion.SHORT),
                label = "minusAlpha"
            )
            Box(
                modifier = Modifier.size(80.dp),
                contentAlignment = Alignment.Center
            ) {
                if (outdoor != null && !hasStarted) {
                    FilledTonalIconButton(
                        onClick = { timerViewModel.setOutdoorType(null) },
                        modifier = Modifier.size(56.dp)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Back to the timer", modifier = Modifier.size(24.dp))
                    }
                }
                if (stopAlpha > 0f) {
                    val stopInteractionSource = remember { MutableInteractionSource() }
                    FilledTonalIconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            timerViewModel.requestStop()
                        },
                        interactionSource = stopInteractionSource,
                        modifier = Modifier
                            .size(65.dp)
                            .alpha(stopAlpha)
                            .bounceClick(stopInteractionSource),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer
                        )
                    ) {
                        Icon(
                            Icons.Default.Stop,
                            contentDescription = "Stop",
                            modifier = Modifier.size(32.dp)
                        )
                    }
                }
                if (minusAlpha > 0f) {
                    val decreaseInteractionSource = remember { MutableInteractionSource() }
                    FilledTonalIconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            timerViewModel.adjustLapDuration(-30L)
                        },
                        enabled = lapDurationSeconds > 30L,
                        interactionSource = decreaseInteractionSource,
                        modifier = Modifier
                            .size(56.dp)
                            .alpha(minusAlpha)
                            .bounceClick(decreaseInteractionSource)
                    ) {
                        Icon(
                            Icons.Default.Remove,
                            contentDescription = "Decrease ring duration by 30 seconds",
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }

            // Start / Pause — anchored at center, never shifts
            val startInteractionSource = remember { MutableInteractionSource() }
            FloatingActionButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    if (!hasStarted && outdoorType == null) showKindSheet = true
                    else timerViewModel.toggleRunning()
                },
                interactionSource = startInteractionSource,
                modifier = Modifier.size(80.dp).bounceClick(startInteractionSource),
                containerColor = if (isRunning) MaterialTheme.colorScheme.secondary
                else MaterialTheme.colorScheme.primary,
                shape = CircleShape
            ) {
                Icon(
                    imageVector = if (isRunning) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (isRunning) "Pause" else "Start",
                    modifier = Modifier.size(40.dp),
                    tint = MaterialTheme.colorScheme.surface
                )
            }

            // Fixed-width right slot — +30 when running, empty otherwise
            val plusAlpha by animateFloatAsState(
                targetValue = if (isRunning && outdoorType == null) 1f else 0f,
                animationSpec = tween(Motion.SHORT),
                label = "plusAlpha"
            )
            Box(
                modifier = Modifier.size(80.dp),
                contentAlignment = Alignment.Center
            ) {
                if (plusAlpha > 0f) {
                    val increaseInteractionSource = remember { MutableInteractionSource() }
                    FilledTonalIconButton(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            timerViewModel.adjustLapDuration(30L)
                        },
                        interactionSource = increaseInteractionSource,
                        modifier = Modifier
                            .size(56.dp)
                            .alpha(plusAlpha)
                            .bounceClick(increaseInteractionSource)
                    ) {
                        Icon(
                            Icons.Default.Add,
                            contentDescription = "Increase ring duration by 30 seconds",
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.weight(0.5f))

        // ── Upload dialog ─────────────────────────────────────────────────────────
        if (showUploadDialog) {
            // Shoes or a bike from the homeserver's gear (HomeserverData.kt): null = the sport's usual
            val gear = remember { if (outdoorType != null) HomeserverData.gearList(context) else emptyList() }
            var gearChoice by remember { mutableStateOf<Long?>(null) }
            val usualGear = gear.firstOrNull { HomeserverData.groupOf(selectedType.typeId) in it.usualFor }?.id
            UploadWorkoutDialog(
                activityName = activityName,
                onNameChange = { timerViewModel.setActivityName(it) },
                selectedType = selectedType,
                onTypeChange = { timerViewModel.setSelectedType(it) },
                types = if (outdoorType != null) outdoorActivityTypes else workoutActivityTypes,
                distanceMeters = route.meters.takeIf { outdoorType != null },
                elapsedSeconds = elapsedSeconds,
                gear = gear,
                gearId = gearChoice ?: usualGear ?: 0L,
                onGearChange = { gearChoice = it },
                onSaveLocally = {
                    val dt = startDateTime ?: LocalDateTime.now().minusSeconds(elapsedSeconds)
                    val startMs = dt.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    // Take the heart rate samples and the route before discard() resets the recording
                    val hrSamples = HeartRateMonitor.finishRecording()
                    val meters = route.meters.takeIf { outdoorType != null }   // finish() clears it
                    val routeFile = if (outdoorType != null) RouteRecorder.finish(context) else null
                    if (gear.isNotEmpty()) HomeserverData.chooseGear(context, startMs, gearChoice ?: usualGear ?: 0L)
                    onSaveLocally(activityName, selectedType.typeId, startMs, elapsedSeconds.toInt(), hrSamples, routeFile, meters)
                    timerViewModel.discard()
                },
                onDismiss = { timerViewModel.dismissUploadDialog() },
                onDiscard = { timerViewModel.discard() }
            )
        }

    }
}

@Composable
private fun UploadWorkoutDialog(
    activityName: String,
    onNameChange: (String) -> Unit,
    selectedType: WorkoutActivityType,
    onTypeChange: (WorkoutActivityType) -> Unit,
    types: List<WorkoutActivityType>,
    distanceMeters: Double?,   // null = gym
    elapsedSeconds: Long,
    gear: List<HomeserverData.Gear>,
    gearId: Long,              // 0 = none
    onGearChange: (Long) -> Unit,
    onSaveLocally: () -> Unit,
    onDismiss: () -> Unit,
    onDiscard: () -> Unit
) {
    // Form sheet: Save, swipe-down / "Resume" goes back to the running timer,
    // and the delete icon next to the title discards the session.
    FormSheet(
        title = "Save Workout",
        primaryColor = MaterialTheme.colorScheme.primary,
        onDismiss = onDismiss,
        onConfirm = onSaveLocally,
        confirmEnabled = activityName.isNotBlank(),
        dismissLabel = "Resume",
        onDelete = onDiscard
    ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Timer, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Duration: ${formatElapsed(elapsedSeconds)}" + (distanceMeters?.let { " · ${formatKm(it)} km" } ?: ""), style = MaterialTheme.typography.bodyMedium)
                }

                TrackerTextField(
                    value = activityName,
                    onValueChange = onNameChange,
                    label = "Activity name",
                    leadingIcon = Icons.Default.Edit,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words)
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    types.forEach { type ->
                        FilterChip(
                            selected = selectedType == type,
                            onClick = { onTypeChange(type) },
                            label = { Text(type.label) },
                            leadingIcon = {
                                Icon(getIconForActivity(type.typeId, type.label), contentDescription = null, modifier = Modifier.size(19.dp))
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                                selectedLabelColor = MaterialTheme.colorScheme.primary,
                                selectedLeadingIconColor = MaterialTheme.colorScheme.primary
                            )
                        )
                    }
                }

                if (gear.isNotEmpty()) {
                    GearChoice(gear, gearId, onGearChange)
                }
    }
}

/** Which shoes (or bike) this was in: their kilometres so far, in red once past the limit set for them. */
@Composable
private fun GearChoice(gear: List<HomeserverData.Gear>, gearId: Long, onGearChange: (Long) -> Unit) {
    Text("Gear", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        val chipColors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
            selectedLabelColor = MaterialTheme.colorScheme.primary
        )
        gear.forEach { g ->
            FilterChip(
                selected = g.id == gearId,
                onClick = { onGearChange(g.id) },
                label = { Text("${g.name} · ${g.km.toInt()} km") },
                colors = chipColors
            )
        }
        FilterChip(selected = gearId == 0L, onClick = { onGearChange(0L) }, label = { Text("None") }, colors = chipColors)
    }
    gear.firstOrNull { it.id == gearId }?.let { g ->
        val limit = g.limitKm
        if (limit != null && g.km >= limit) {
            Text(
                "${g.name} have gone past the $limit km you set. Time for new ones?",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error
            )
        } else if (limit != null && g.km >= limit * 0.9) {
            Text("${(limit - g.km).toInt()} km left before the $limit km you set.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
