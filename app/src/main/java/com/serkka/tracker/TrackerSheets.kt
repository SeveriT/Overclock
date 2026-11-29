@file:OptIn(ExperimentalMaterial3Api::class)

package com.serkka.tracker

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

// ── Form sheets ───────────────────────────────────────────────────────────────
// Add/edit forms open as modal bottom sheets instead of floating dialogs: they slide
// up from the bottom edge, keep the fields in thumb reach and resize with the keyboard.
// Small yes/no questions stay as AlertDialogs.

/**
 * Bottom-sheet frame for an add/edit form: title, scrollable [content], and a
 * Cancel / confirm button pair. Cancel and confirm animate the sheet away before
 * calling back, so the parent can simply drop the composable afterwards.
 */
@Composable
internal fun FormSheet(
    title: String,
    primaryColor: Color,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    confirmLabel: String = "Save",
    confirmEnabled: Boolean = true,
    dismissLabel: String = "Cancel",
    onDelete: (() -> Unit)? = null,   // shows a delete icon next to the title (edit mode)
    content: @Composable ColumnScope.() -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    fun closeThen(action: () -> Unit) {
        scope.launch { sheetState.hide() }.invokeOnCompletion { action() }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = PageGutter)
                .padding(bottom = 16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                if (onDelete != null) {
                    IconButton(onClick = { closeThen(onDelete) }) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error)
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(12.dp), content = content)

            Spacer(Modifier.height(24.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val cancelInteraction = remember { MutableInteractionSource() }
                OutlinedButton(
                    onClick = { closeThen(onDismiss) },
                    interactionSource = cancelInteraction,
                    modifier = Modifier.weight(1f).height(48.dp).bounceClick(cancelInteraction)
                ) { Text(dismissLabel) }
                val confirmInteraction = remember { MutableInteractionSource() }
                Button(
                    onClick = { closeThen(onConfirm) },
                    enabled = confirmEnabled,
                    interactionSource = confirmInteraction,
                    modifier = Modifier.weight(1f).height(48.dp).bounceClick(confirmInteraction),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = primaryColor,
                        contentColor = MaterialTheme.colorScheme.surface
                    )
                ) { Text(confirmLabel, fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}

// ── Small dialogs ─────────────────────────────────────────────────────────────

/**
 * The one look for short questions and quick single-value edits (forms use [FormSheet]):
 * plain title, body, text buttons on the right. The confirm button is bold in the accent
 * color, or red when [destructive]. [neutralLabel] adds a third button left of Cancel
 * (e.g. "Auto"); a null [dismissLabel] leaves only the confirm button.
 */
@Composable
internal fun TrackerDialog(
    title: String,
    onDismiss: () -> Unit,
    confirmLabel: String,
    onConfirm: () -> Unit,
    confirmEnabled: Boolean = true,
    destructive: Boolean = false,
    dismissLabel: String? = "Cancel",
    icon: ImageVector? = null,
    neutralLabel: String? = null,
    onNeutral: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    val accent = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    // M3 centres the title under an icon, so icon dialogs (update, delete all, premium) centre
    // their body and buttons too — otherwise they look lopsided. Plain dialogs keep M3's
    // left-aligned body and right-aligned buttons.
    val centered = icon != null
    val confirm: @Composable () -> Unit = {
        TextButton(onClick = onConfirm, enabled = confirmEnabled) {
            Text(
                confirmLabel,
                fontWeight = FontWeight.SemiBold,
                color = if (confirmEnabled) accent else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
            )
        }
    }
    val secondary: @Composable () -> Unit = {
        if (neutralLabel != null) TextButton(onClick = onNeutral) { Text(neutralLabel) }
        if (dismissLabel != null) TextButton(onClick = onDismiss) { Text(dismissLabel) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = icon?.let { { Icon(it, contentDescription = null, tint = accent) } },
        title = { Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold) },
        text = {
            CompositionLocalProvider(
                LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant,
                LocalTextStyle provides if (centered) LocalTextStyle.current.copy(textAlign = TextAlign.Center)
                                        else LocalTextStyle.current
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start,
                    content = content
                )
            }
        },
        // Centred: all buttons in one full-width centred row in the confirm slot (M3's own
        // button row is end-aligned and can't be centred). Otherwise: standard M3 slots.
        confirmButton = if (centered) {
            {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    secondary()
                    confirm()
                }
            }
        } else confirm,
        dismissButton = if (centered || (dismissLabel == null && neutralLabel == null)) null else {
            { Row { secondary() } }
        }
    )
}

/**
 * Fine-adjust slider for a numeric text field: snaps to [step] and covers a [span]-wide
 * window centred on the value (e.g. ±5 kg), while the field's −/+ buttons make the big
 * jumps. The window re-centres whenever the value changes from outside the slider
 * (typed, −/+, picked from history) — never from its own drag — so the thumb doesn't jump.
 */
@Composable
internal fun StepSlider(
    value: String,
    onValueChange: (String) -> Unit,
    step: Float,
    span: Float,
    primaryColor: Color,
    modifier: Modifier = Modifier,
    tickLabel: ((index: Int) -> String?)? = null   // text above tick [index] (value = index × step)
) {
    val haptic = LocalHapticFeedback.current
    val current = value.toLeadFloat() ?: 0f
    fun windowStartFor(v: Float) = (((v - span / 2f) / step).roundToInt() * step).coerceAtLeast(0f)

    // Window bookkeeping lives in a plain holder and is updated during composition, so a −/+
    // press renders the re-centred window in its very first frame. (Doing it in a
    // LaunchedEffect drew one frame with the old window first — thumb pinned to an edge,
    // track full/empty — which showed up as a colour flash on every press.)
    // Compare the exact text the slider sent, not floats: 0.1-steps don't round-trip
    // through text (40.1 → "40.1" → 40.099998), which used to look like an outside change
    // and re-centre mid-drag. A new valueRange also recreates the Slider and kills the drag,
    // so never re-centre while the finger is down.
    val window = remember {
        object {
            var start = windowStartFor(current)
            var seenValue = value
            var lastSentText: String? = null
            var dragging = false
        }
    }
    if (value != window.seenValue) {
        if (!window.dragging && value != window.lastSentText) window.start = windowStartFor(current)
        window.seenValue = value
    }
    val windowStart = window.start

    TickedSlider(
        value = current.coerceIn(windowStart, windowStart + span),
        onValueChange = { raw ->
            window.dragging = true
            // Work in whole step indices so the comparison can't drift
            val index = (raw / step).roundToInt()
            if (index != (current / step).roundToInt()) {
                val text = formatWeight(index * step)
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                window.lastSentText = text
                onValueChange(text)
            }
        },
        onValueChangeFinished = { window.dragging = false },
        valueRange = windowStart..(windowStart + span),
        step = step,
        primaryColor = primaryColor,
        modifier = modifier.padding(top = 14.dp),   // breathing room between the field above and the ticks
        label = formatWeight(current),
        tickLabel = tickLabel
    )
}

/**
 * Settings-style slider (16dp thumb, 4dp track) with little tick marks ABOVE it at every
 * [step] — not in the track. Every [majorEvery]-th tick by absolute value (e.g. each 2.5 kg,
 * or each whole RPE) is taller; ticks up to the thumb take the accent colour like the active
 * track. [active] = false greys thumb/track/ticks for an unset value but stays draggable.
 */
@Composable
private fun TickedSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    step: Float,
    primaryColor: Color,
    modifier: Modifier = Modifier,
    majorEvery: Int = 5,
    active: Boolean = true,
    label: String? = null,     // value shown in the bubble above the handle while touched
    tickLabel: ((index: Int) -> String?)? = null   // small text above each tick, by absolute tick index
) {
    val interactionSource = remember { MutableInteractionSource() }
    val accent = if (active) primaryColor else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
    val colors = if (active) {
        SliderDefaults.colors(thumbColor = accent, activeTrackColor = accent)
    } else {
        SliderDefaults.colors(
            thumbColor = accent,
            activeTrackColor = accent,
            inactiveTrackColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.15f)
        )
    }
    val tickCount = ((valueRange.endInclusive - valueRange.start) / step).roundToInt()  // intervals
    val firstTickIndex = (valueRange.start / step).roundToInt()
    val idleTickColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    val textMeasurer = rememberTextMeasurer()
    val tickLabelStyle = MaterialTheme.typography.labelSmall
    val tickLabelColor = MaterialTheme.colorScheme.onSurfaceVariant

    Column(modifier.fillMaxWidth()) {
        if (tickLabel != null) {
            // Labels centred over their ticks (same inset as the ticks); the one at the handle is
            // accent + bold, whole numbers slightly brighter than the decimals
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = THUMB_SIZE / 2)
                    .height(TICK_LABEL_HEIGHT)
            ) {
                val selected = if (active) ((value - valueRange.start) / step).roundToInt() else -1
                for (i in 0..tickCount) {
                    val isSelected = i == selected
                    val major = (firstTickIndex + i) % majorEvery == 0
                    val text = tickLabel(firstTickIndex + i) ?: continue   // null = unlabelled tick
                    val layout = textMeasurer.measure(
                        text,
                        tickLabelStyle.copy(fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal)
                    )
                    drawText(
                        layout,
                        color = when {
                            isSelected -> primaryColor
                            major -> tickLabelColor
                            else -> tickLabelColor.copy(alpha = 0.7f)
                        },
                        topLeft = Offset(
                            size.width * i / tickCount - layout.size.width / 2f,
                            size.height - layout.size.height - 2.dp.toPx()
                        )
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                // The 48dp Slider leaves 16dp of empty touch area under the 16dp thumb; report
                // 10dp less height so the next field sits closer. Touch area is unchanged.
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    val trim = SLIDER_BOTTOM_TRIM.roundToPx()
                    layout(placeable.width, (placeable.height - trim).coerceAtLeast(0)) {
                        placeable.place(0, 0)
                    }
                }
        ) {
            // Ticks in the empty space above the thumb (the Slider is 48dp tall for touch; the
            // 16dp thumb sits in the middle, so its top is at 16dp). The track runs from half a
            // thumb in from each edge, so the ticks use the same inset to line up with snap points.
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = THUMB_SIZE / 2)
                    .padding(top = 1.dp)
                    .height(8.dp)
            ) {
                val stroke = 1.5.dp.toPx()
                val activeUpTo = if (active) ((value - valueRange.start) / step).roundToInt() else -1
                for (i in 0..tickCount) {
                    val x = size.width * i / tickCount
                    val major = (firstTickIndex + i) % majorEvery == 0
                    val h = if (major) size.height else size.height * 0.5f
                    drawLine(
                        color = if (i <= activeUpTo) primaryColor else idleTickColor,
                        start = Offset(x, size.height - h),
                        end = Offset(x, size.height),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round
                    )
                }
            }

            // Slider after the ticks, so the value bubble on the handle draws on top of them
            Slider(
                value = value,
                onValueChange = onValueChange,
                onValueChangeFinished = onValueChangeFinished,
                valueRange = valueRange,
                colors = colors,
                interactionSource = interactionSource,
                modifier = Modifier.fillMaxWidth(),
                thumb = { TrackerSliderThumb(interactionSource, accent, label) },
                track = { sliderState ->
                    SliderDefaults.Track(
                        sliderState = sliderState,
                        colors = colors,
                        modifier = Modifier.height(4.dp),
                        thumbTrackGapSize = 4.dp
                    )
                }
            )
        }
    }
}

/**
 * Hero number entry for a form sheet: the value in large type with its [unit] after it,
 * round tonal −/+ buttons on each side that step by [step] (never below 0). Tapping the
 * number opens the decimal keyboard.
 */
@Composable
internal fun BigNumberInput(
    value: String,
    onValueChange: (String) -> Unit,
    unit: String,
    step: Float,
    primaryColor: Color,
    modifier: Modifier = Modifier,
    fieldModifier: Modifier = Modifier,      // on the number itself, e.g. a focusRequester
    allowDecimal: Boolean = true,
    imeAction: ImeAction = ImeAction.Done,
    onNext: (() -> Unit)? = null
) {
    val numberStyle = MaterialTheme.typography.displaySmall.copy(
        color = MaterialTheme.colorScheme.onSurface,
        textAlign = TextAlign.Center
    )
    val unitStyle = SpanStyle(
        fontSize = MaterialTheme.typography.titleMedium.fontSize,
        fontWeight = FontWeight.Normal,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    val suffix = remember(unit, unitStyle) { UnitSuffixTransformation(" $unit", unitStyle) }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        BigNumberStepButton(Icons.Default.Remove, "Decrease", primaryColor) {
            val current = value.toLeadFloat() ?: 0f
            if (current > 0f) onValueChange(formatWeight((current - step).coerceAtLeast(0f)))
        }
        BasicTextField(
            value = value,
            onValueChange = { if (allowDecimal || it.none { c -> c == '.' || c == ',' }) onValueChange(it) },
            modifier = Modifier.weight(1f).padding(horizontal = 8.dp).then(fieldModifier),
            singleLine = true,
            textStyle = numberStyle,
            cursorBrush = SolidColor(primaryColor),
            keyboardOptions = KeyboardOptions(
                keyboardType = if (allowDecimal) KeyboardType.Decimal else KeyboardType.Number,
                imeAction = imeAction
            ),
            keyboardActions = KeyboardActions(onNext = { onNext?.invoke() }),
            visualTransformation = suffix,
            decorationBox = { field ->
                Box(contentAlignment = Alignment.Center) {
                    if (value.isEmpty()) {
                        Text(
                            buildAnnotatedString {
                                append("0")
                                withStyle(unitStyle) { append(" $unit") }
                            },
                            style = numberStyle.copy(color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    field()
                }
            }
        )
        BigNumberStepButton(Icons.Default.Add, "Increase", primaryColor) {
            val current = value.toLeadFloat() ?: 0f
            onValueChange(formatWeight(current + step))
        }
    }
}

/**
 * M3 Expressive medium tonal icon button: 56 dp, round at rest, morphs to a 12 dp rounded
 * square while pressed (fast spatial spring). Material3 1.4 keeps the Expressive icon-button
 * API internal, so the shape morph is done here. Tonal container is tinted from the accent
 * (the app's stand-in for secondaryContainer, which doesn't follow the chosen accent).
 */
@Composable
private fun BigNumberStepButton(icon: ImageVector, description: String, primaryColor: Color, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val corner by animateDpAsState(
        targetValue = if (pressed) EXPRESSIVE_ICON_BUTTON_PRESSED_CORNER else EXPRESSIVE_ICON_BUTTON_SIZE / 2,
        animationSpec = spring(dampingRatio = 0.9f, stiffness = 1400f),   // M3 Expressive fast spatial
        label = "iconButtonShape"
    )
    FilledTonalIconButton(
        onClick = onClick,
        interactionSource = interaction,
        shape = RoundedCornerShape(corner),
        modifier = Modifier.size(EXPRESSIVE_ICON_BUTTON_SIZE),
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = primaryColor.copy(alpha = 0.16f),
            contentColor = primaryColor
        )
    ) {
        Icon(icon, contentDescription = description, modifier = Modifier.size(24.dp))
    }
}

private val EXPRESSIVE_ICON_BUTTON_SIZE = 56.dp            // medium
private val EXPRESSIVE_ICON_BUTTON_PRESSED_CORNER = 12.dp  // medium pressed shape (corner medium)

/** Shows [suffix] (e.g. " kg") after the typed text without it being part of the value. */
private class UnitSuffixTransformation(private val suffix: String, private val style: SpanStyle) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        if (text.isEmpty()) return TransformedText(text, OffsetMapping.Identity)
        val length = text.length
        return TransformedText(
            buildAnnotatedString {
                append(text)
                withStyle(style) { append(suffix) }
            },
            object : OffsetMapping {
                override fun originalToTransformed(offset: Int) = offset
                override fun transformedToOriginal(offset: Int) = offset.coerceAtMost(length)
            }
        )
    }
}

/** M3 filled text field colours with the focus state (line, label, icon, cursor) in the accent. */
@Composable
internal fun trackerTextFieldColors(primaryColor: Color = MaterialTheme.colorScheme.primary) =
    TextFieldDefaults.colors(
        focusedIndicatorColor = primaryColor,
        focusedLabelColor = primaryColor,
        focusedLeadingIconColor = primaryColor,
        cursorColor = primaryColor,
        selectionColors = TextSelectionColors(handleColor = primaryColor, backgroundColor = primaryColor.copy(alpha = 0.3f))
    )

/**
 * The one text field look in the app: M3 filled text field (rounded top corners, active
 * indicator line, floating label, optional supporting text) with an optional leading icon.
 * With no [trailingIcon], a clear (⊗) button appears once there's text, unless [clearable]
 * is false (long texts where one tap would wipe a lot). [isError] colours the line, label
 * and supporting text red.
 */
@Composable
internal fun TrackerTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String?,
    modifier: Modifier = Modifier,
    primaryColor: Color = MaterialTheme.colorScheme.primary,
    leadingIcon: ImageVector? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    clearable: Boolean = true,
    placeholder: String? = null,
    suffix: String? = null,
    supportingText: String? = null,
    isError: Boolean = false,
    singleLine: Boolean = false,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default
) {
    TextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        label = label?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        placeholder = placeholder?.let { { Text(it) } },
        leadingIcon = leadingIcon?.let { { Icon(it, contentDescription = null) } },
        trailingIcon = trailingIcon ?: if (clearable && value.isNotEmpty()) {
            {
                IconButton(onClick = { onValueChange("") }) {
                    Icon(Icons.Outlined.Cancel, contentDescription = "Clear ${label ?: placeholder ?: ""}".trim())
                }
            }
        } else null,
        suffix = suffix?.let { { Text(it) } },
        supportingText = supportingText?.let { { Text(it) } },
        isError = isError,
        singleLine = singleLine,
        minLines = minLines,
        maxLines = maxLines,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        colors = trackerTextFieldColors(primaryColor)
    )
}

/** Notes entry for form sheets: [TrackerTextField] with the notes icon and "Optional" under it. */
@Composable
internal fun NoteField(
    value: String,
    onValueChange: (String) -> Unit,
    primaryColor: Color,
    modifier: Modifier = Modifier,
    label: String = "Notes",
    supportingText: String? = "Optional",
    minLines: Int = 1,
    maxLines: Int = 3,
    imeAction: ImeAction = ImeAction.Default
) {
    TrackerTextField(
        value = value,
        onValueChange = onValueChange,
        label = label,
        modifier = modifier,
        primaryColor = primaryColor,
        leadingIcon = Icons.AutoMirrored.Filled.Notes,
        supportingText = supportingText,
        minLines = minLines,
        maxLines = maxLines,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = imeAction)
    )
}

/**
 * The handle used by every slider in the app: a solid circle that, while pressed or dragged,
 * grows a soft halo and shows a value bubble above it (Material 3 style). Pass the SAME
 * [interactionSource] to the Slider, so the handle knows when it is being touched.
 */
@Composable
internal fun TrackerSliderThumb(
    interactionSource: MutableInteractionSource,
    color: Color,
    label: String?
) {
    val pressed by interactionSource.collectIsPressedAsState()
    val dragged by interactionSource.collectIsDraggedAsState()
    val active by animateFloatAsState(
        targetValue = if (pressed || dragged) 1f else 0f,
        animationSpec = tween(Motion.SHORT),
        label = "sliderThumbActive"
    )
    val onAccent = MaterialTheme.colorScheme.surface
    Box(
        modifier = Modifier
            .size(THUMB_SIZE)
            .drawBehind {
                // Halo grows out from the handle while touched
                if (active > 0f) {
                    drawCircle(color.copy(alpha = 0.24f * active), radius = THUMB_HALO_RADIUS.toPx() * (0.5f + 0.5f * active))
                }
                drawCircle(color)
            }
    ) {
        if (label != null && active > 0f) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    // Zero-size node: the bubble sits centred above the halo without changing
                    // the size of the handle or the layout of the slider.
                    .layout { measurable, _ ->
                        val bubble = measurable.measure(Constraints())
                        val aboveHalo = (THUMB_HALO_RADIUS - THUMB_SIZE / 2 + 2.dp).roundToPx()
                        layout(0, 0) {
                            bubble.place((THUMB_SIZE.roundToPx() - bubble.width) / 2, -bubble.height - aboveHalo)
                        }
                    }
                    .graphicsLayer {
                        alpha = active
                        scaleX = 0.7f + 0.3f * active
                        scaleY = 0.7f + 0.3f * active
                        transformOrigin = TransformOrigin(0.5f, 1f)   // pops up from its pointer
                    }
            ) {
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 28.dp)
                        .background(color, TrackerShapes.Pill)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = onAccent)
                }
                // Pointer under the pill
                Canvas(Modifier.size(width = 10.dp, height = 5.dp)) {
                    drawPath(
                        Path().apply { moveTo(0f, 0f); lineTo(size.width, 0f); lineTo(size.width / 2f, size.height); close() },
                        color
                    )
                }
            }
        }
    }
}

// ── RPE ───────────────────────────────────────────────────────────────────────

private const val RPE_MIN = 5f
private const val RPE_MAX = 10f
private const val RPE_STEP = 0.5f

/** RPE → reps in reserve, e.g. 8 → "2 reps left", 8.5 → "1–2 reps left", 10 → "max effort". */
internal fun rpeDescription(rpe: Float): String {
    val rir = RPE_MAX - rpe
    return when {
        rpe >= 10f -> "max effort"
        rpe >= 9.5f -> "maybe 1 more"
        rir >= 5f -> "5+ reps left"
        rir % 1f == 0f -> if (rir == 1f) "1 rep left" else "${rir.toInt()} reps left"
        else -> "${rir.toInt()}–${rir.toInt() + 1} reps left"
    }
}

/** "8" / "8.5" for display. */
internal fun formatRpe(rpe: Float): String = formatWeight(rpe)

/**
 * Optional RPE (rate of perceived exertion) 5–10 in 0.5 steps. Starts unset (greyed,
 * "Not set"); dragging sets it; Clear unsets it again. Label shows reps in reserve.
 */
@Composable
internal fun RpeSlider(
    rpe: Float?,
    onRpeChange: (Float?) -> Unit,
    primaryColor: Color
) {
    val haptic = LocalHapticFeedback.current
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.heightIn(min = 40.dp),   // Clear button height: no jump when it appears
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "RPE",
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.width(8.dp))
            Text(
                if (rpe == null) AnnotatedString("Not set") else buildAnnotatedString {
                    append(formatRpe(rpe))
                    // Description in the accent colour, number stays white
                    withStyle(SpanStyle(color = primaryColor)) { append(" · ${rpeDescription(rpe)}") }
                },
                style = MaterialTheme.typography.bodyLarge,
                color = if (rpe == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            if (rpe != null) {
                TextButton(onClick = { onRpeChange(null) }) { Text("Clear") }
            }
        }
        TickedSlider(
            value = rpe ?: RPE_MIN,
            onValueChange = { raw ->
                val snapped = (raw / RPE_STEP).roundToInt() * RPE_STEP
                if (snapped != rpe) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onRpeChange(snapped)
                }
            },
            onValueChangeFinished = {},
            valueRange = RPE_MIN..RPE_MAX,
            step = RPE_STEP,
            primaryColor = primaryColor,
            majorEvery = 2,          // taller tick on every whole RPE
            active = rpe != null,
            label = formatRpe(rpe ?: RPE_MIN)
        )
    }
}

private val THUMB_SIZE = 16.dp
private val THUMB_HALO_RADIUS = 20.dp   // 40 dp halo while touched, like M3
private val SLIDER_BOTTOM_TRIM = 10.dp
private val TICK_LABEL_HEIGHT = 16.dp

/**
 * Calendar date of a DatePicker value. Picked dates are UTC midnight; untouched defaults
 * (e.g. "now") carry a time of day and are read in the local zone.
 */
internal fun pickerMillisToLocalDate(millis: Long): LocalDate {
    val zone = if (millis % 86_400_000L == 0L) ZoneOffset.UTC else ZoneId.systemDefault()
    return Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
}

/**
 * One-line date picker row: calendar icon + date (tap opens the full picker), with
 * Today / Yesterday quick chips. Quick picks keep the current time of day. A [trailing]
 * slot replaces the quick chips (the workout sheet puts its Personal best chip there).
 */
@Composable
internal fun SheetDateRow(
    state: DatePickerState,
    primaryColor: Color,
    trailing: (@Composable RowScope.() -> Unit)? = null
) {
    var showPicker by remember { mutableStateOf(false) }
    val today = LocalDate.now()
    val selected = pickerMillisToLocalDate(state.selectedDateMillis ?: System.currentTimeMillis())
    val dateText = when (selected) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> selected.format(DateTimeFormatter.ofPattern("EEEE d.M.yyyy"))
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { showPicker = true }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.Default.CalendarToday,
            contentDescription = "Pick date",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(12.dp))
        Text(
            dateText,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        if (trailing != null) {
            trailing()
            return@Row
        }
        val chipColors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = primaryColor.copy(alpha = 0.18f),
            selectedLabelColor = primaryColor
        )
        FilterChip(
            selected = selected == today,
            onClick = { state.selectedDateMillis = System.currentTimeMillis() },
            label = { Text("Today") },
            colors = chipColors
        )
        Spacer(Modifier.width(8.dp))
        FilterChip(
            selected = selected == today.minusDays(1),
            onClick = { state.selectedDateMillis = System.currentTimeMillis() - 86_400_000L },
            label = { Text("Yesterday") },
            colors = chipColors
        )
    }

    if (showPicker) {
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = { TextButton(onClick = { showPicker = false }) { Text("OK") } }
        ) { DatePicker(state = state) }
    }
}
