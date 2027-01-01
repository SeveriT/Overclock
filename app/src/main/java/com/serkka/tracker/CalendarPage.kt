@file:OptIn(ExperimentalMaterial3Api::class)

package com.serkka.tracker

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale

// ── Calendar page — the whole history as compact month grids ───────────────────

@Composable
fun CalendarPage(
    workoutSessions: List<WorkoutSession>,
    workouts: List<Workout>,
    primaryColor: Color,
    topPadding: Dp,
    bottomPadding: Dp = 16.dp,
    listState: LazyListState = rememberLazyListState()
) {
    // Sessions (the ones from the homeserver too) + weight-training workout entries.
    val allActivityDates = remember(workoutSessions, workouts) {
        val sessionDates = workoutSessions.map {
            Instant.ofEpochMilli(it.date).atZone(ZoneId.systemDefault()).toLocalDate()
        }
        val workoutDates = workouts.map {
            Instant.ofEpochMilli(it.date).atZone(ZoneId.systemDefault()).toLocalDate()
        }
        (sessionDates + workoutDates).distinct().sortedDescending()
    }
    val activeDates = remember(allActivityDates) { allActivityDates.toHashSet() }

    val streakInfo = remember(allActivityDates) {
        if (allActivityDates.isEmpty()) 0 to 0
        else {
            var count = 0
            var weekStart = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            if (allActivityDates.none { !it.isBefore(weekStart) }) weekStart = weekStart.minusWeeks(1)
            while (allActivityDates.any { !it.isBefore(weekStart) && it.isBefore(weekStart.plusWeeks(1)) }) {
                count++
                weekStart = weekStart.minusWeeks(1)
            }
            count to allActivityDates.size
        }
    }
    // The Sunday that ended each weekly streak: the last day of the first week with nothing in it.
    // This week can still be saved, so it doesn't count yet.
    val streakEnds = remember(allActivityDates, LocalDate.now()) {
        val thisWeek = LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val activeWeeks = allActivityDates.mapTo(HashSet()) { it.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) }
        activeWeeks.map { it.plusWeeks(1) }
            .filter { it !in activeWeeks && it < thisWeek }
            .mapTo(HashSet()) { it.plusDays(6) }
    }
    val streak = streakInfo.first
    val totalActivities = streakInfo.second

    val today = LocalDate.now()
    // Every month from the current one back to the first activity, and always at least 12.
    val thisMonth = YearMonth.from(today)
    val monthsByYear = remember(thisMonth, allActivityDates) {
        val yearBack = thisMonth.minusMonths(11)
        val first = allActivityDates.lastOrNull()?.let { YearMonth.from(it) }?.takeIf { it < yearBack } ?: yearBack
        generateSequence(thisMonth) { it.minusMonths(1) }
            .takeWhile { it >= first }
            .groupBy { it.year }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().padding(top = topPadding),
        contentPadding = PaddingValues(top = 6.dp, start = 16.dp, end = 16.dp, bottom = bottomPadding)
    ) {
            // ── Streak / totals card ──────────────────────────────────────────
            if (allActivityDates.isNotEmpty()) {
                item {
                    // Page already carries the 16dp gutter (month grid needs it).
                    FlatSection(
                        modifier = Modifier.fillMaxWidth().animateContentSize().padding(top = 8.dp, bottom = 16.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val animatedStreak by animateIntAsState(
                                targetValue = streak,
                                animationSpec = tween(durationMillis = Motion.LONG),
                                label = "streak"
                            )
                            val animatedTotal by animateIntAsState(
                                targetValue = totalActivities,
                                animationSpec = tween(durationMillis = Motion.LONG),
                                label = "totalActivities"
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                Column(horizontalAlignment = Alignment.Start) {
                                    Text("Streak", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                                    Text("$animatedStreak Weeks", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                                }
                                Column(horizontalAlignment = Alignment.Start) {
                                    Text("Total activities", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                                    Text("$animatedTotal", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                                }
                            }
                        }
                    }
                }
            }

            // ── Year overview ─────────────────────────────────────────────────
            if (allActivityDates.isEmpty()) {
                item {
                    EmptyState(
                        icon = Icons.Default.CalendarMonth,
                        message = "No activities yet.\nLogged workouts and sessions will show up here.",
                        primaryColor = primaryColor
                    )
                }
            } else {
                monthsByYear.forEach { (year, monthsInYear) ->
                    item(key = "year_$year") {
                        Text(
                            text = year.toString(),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(top = 8.dp, bottom = 12.dp)
                        )
                    }
                    val monthPairs = monthsInYear.chunked(2)
                    items(monthPairs, key = { it.first().toString() }) { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(bottom = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            pair.forEach { ym ->
                                MiniMonth(
                                    month = ym,
                                    activeDates = activeDates,
                                    streakEnds = streakEnds,
                                    today = today,
                                    primaryColor = primaryColor,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(8.dp)) }
        }
}

// ── Compact month grid ────────────────────────────────────────────────────────

/** The red that the weight tracker shows a gain in. */
private val StreakEndRed = TrackerColors.Error.copy(alpha = 0.8f)

@Composable
private fun MiniMonth(
    month: YearMonth,
    activeDates: Set<LocalDate>,
    streakEnds: Set<LocalDate>,
    today: LocalDate,
    primaryColor: Color,
    modifier: Modifier = Modifier
) {
    // Training day circles pop in one after another through the month, with a small overshoot,
    // every time the Calendar page is shown (and as months scroll into view). It waits for the
    // page to be current: the pager composes neighbouring pages early, off-screen.
    val pop = remember { Animatable(0f) }
    val pageVisible = LocalPageVisible.current
    LaunchedEffect(pageVisible) {
        if (pageVisible) {
            pop.snapTo(0f)
            pop.animateTo(1f, tween(750, easing = LinearEasing))
        }
    }
    val overshoot = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)
    val daysInMonth = month.lengthOfMonth()
    val firstOffset = month.atDay(1).dayOfWeek.value - 1   // Monday = 0
    val totalSlots = firstOffset + daysInMonth
    val rows = (totalSlots + 6) / 7

    Column(modifier = modifier) {
        Text(
            text = month.month.getDisplayName(TextStyle.FULL, Locale.getDefault()),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
        )
        Row(modifier = Modifier.fillMaxWidth()) {
            listOf("M", "T", "W", "T", "F", "S", "S").forEach { d ->
                Text(
                    text = d,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    fontSize = 9.sp,   // deliberate exception to the type scale: 2-up mini-month grid
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        for (row in 0 until rows) {
            Row(modifier = Modifier.fillMaxWidth()) {
                for (col in 0 until 7) {
                    val day = row * 7 + col - firstOffset + 1
                    Box(
                        modifier = Modifier.weight(1f).aspectRatio(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        if (day in 1..daysInMonth) {
                            val date = month.atDay(day)
                            val isActive = activeDates.contains(date)
                            val isToday = date == today
                            val streakEnded = date in streakEnds
                            val cellModifier = when {
                                isActive || streakEnded -> Modifier
                                    .graphicsLayer {
                                        // Each day starts a bit after the previous one
                                        val t = ((pop.value - 0.6f * (day - 1) / 30f) / 0.4f).coerceIn(0f, 1f)
                                        val s = overshoot.transform(t)
                                        scaleX = s; scaleY = s
                                    }
                                    .fillMaxSize(0.8f).background(if (isActive) primaryColor else StreakEndRed, CircleShape)
                                    .then(if (isActive) Modifier else Modifier.semantics { contentDescription = "Weekly streak ended" })
                                isToday  -> Modifier.fillMaxSize(0.8f).border(1.5.dp, primaryColor, CircleShape)
                                else     -> Modifier
                            }
                            // Trained on Christmas Eve, Christmas Day or New Year's Day (Extras.kt)
                            val holidayWorkout = isActive && isHolidayDate(date)
                            val context = LocalContext.current
                            Box(
                                modifier = if (holidayWorkout) cellModifier.clickable {
                                    android.widget.Toast.makeText(context, "Gains don't take holidays.", android.widget.Toast.LENGTH_SHORT).show()
                                } else cellModifier,
                                contentAlignment = Alignment.Center
                            ) {
                                if (holidayWorkout) {
                                    Icon(
                                        Icons.Default.AcUnit,
                                        contentDescription = "Trained on a holiday",
                                        tint = MaterialTheme.colorScheme.surface,
                                        modifier = Modifier.fillMaxSize(0.7f)
                                    )
                                } else Text(
                                    text = day.toString(),
                                    fontSize = 10.sp,  // deliberate exception: mini-month day numbers must fit 7 columns
                                    lineHeight = 10.sp,
                                    textAlign = TextAlign.Center,
                                    fontWeight = if (isActive || isToday || streakEnded) FontWeight.Bold else FontWeight.Normal,
                                    color = when {
                                        isActive || streakEnded -> MaterialTheme.colorScheme.surface
                                        else     -> MaterialTheme.colorScheme.onSurface
                                    },
                                    style = LocalTextStyle.current.copy(
                                        platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false),
                                        lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(
                                            alignment = androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center,
                                            trim = androidx.compose.ui.text.style.LineHeightStyle.Trim.Both
                                        )
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
