package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import kotlin.math.roundToInt

/*
 * Focus timer UI (FigCraft page "Focus", Dark + Light, Landscape + Portrait).
 * Pure stateless composables + callback lambdas ready for wiring into FocusManager,
 * Settings, Editor, Library Home/Sidebar/Rail, and Tasks.
 */

enum class FocusPhase(val label: String, val shortLabel: String, val sym: String) {
    FOCUS("Focus", "Focus", Sym.Timer),
    SHORT_BREAK("Short break", "Short", Sym.Coffee),
    LONG_BREAK("Long break", "Long", Sym.SelfImprovement),
}

enum class FocusStatus {
    IDLE,
    RUNNING,
    PAUSED,
    FOCUS_DONE,
    BREAK_OVER,
}

@Immutable
data class FocusTaskOption(
    val id: String,
    val title: String,
    val listColorArgb: Int? = null,
    val done: Boolean = false,
)

@Immutable
data class FocusTimerUi(
    val status: FocusStatus = FocusStatus.IDLE,
    val phase: FocusPhase = FocusPhase.FOCUS,
    val remainingSeconds: Int = 25 * 60,
    val totalSeconds: Int = 25 * 60,
    val sessionIndex: Int = 1,
    val sessionsPerCycle: Int = 4,
    val focusMinutes: Int = 25,
    val shortBreakMinutes: Int = 5,
    val longBreakMinutes: Int = 15,
    val nextBreakMinutes: Int = 5,
    val linkTasksEnabled: Boolean = false,
    val linkedTask: FocusTaskOption? = null,
    val availableTasks: List<FocusTaskOption> = emptyList(),
)

@Immutable
data class FocusSettingsUi(
    val focusMinutes: Int = 25,
    val shortBreakMinutes: Int = 5,
    val longBreakMinutes: Int = 15,
    val longBreakEvery: Int = 4,
    val autoStartBreaks: Boolean = false,
    val autoStartFocus: Boolean = false,
    val keepScreenOnFocus: Boolean = true,
    val alertSound: Boolean = true,
    val alertVibrate: Boolean = true,
    val linkTasks: Boolean = false,
    val todaySessions: Int = 0,
    val todayMinutes: Int = 0,
)

private object FocusAccentColors {
    val ShortBreak = Color(0xFF3DD68C)
    val LongBreak = Color(0xFFB86EF0)
    val Paused = Color(0xFFF59E42)
    val ShortBreakTextLight = Color(0xFF15803D)
    val LongBreakTextLight = Color(0xFF7E22CE)
    val PausedTextLight = Color(0xFFB45309)
}

private data class PhasePalette(val accent: Color, val soft: Color, val onSoft: Color)

@Composable
private fun phasePalette(phase: FocusPhase, status: FocusStatus): PhasePalette {
    val c = Oi.colors
    val dark = LocalDarkUi.current
    if (status == FocusStatus.PAUSED) {
        return PhasePalette(
            accent = FocusAccentColors.Paused,
            soft = FocusAccentColors.Paused.copy(alpha = 0.16f),
            onSoft = if (dark) FocusAccentColors.Paused else FocusAccentColors.PausedTextLight,
        )
    }
    return when (phase) {
        FocusPhase.FOCUS -> PhasePalette(c.primary, c.primarySoft, c.onPrimarySoft)
        FocusPhase.SHORT_BREAK -> PhasePalette(
            accent = FocusAccentColors.ShortBreak,
            soft = FocusAccentColors.ShortBreak.copy(alpha = 0.16f),
            onSoft = if (dark) FocusAccentColors.ShortBreak else FocusAccentColors.ShortBreakTextLight,
        )
        FocusPhase.LONG_BREAK -> PhasePalette(
            accent = FocusAccentColors.LongBreak,
            soft = FocusAccentColors.LongBreak.copy(alpha = 0.16f),
            onSoft = if (dark) FocusAccentColors.LongBreak else FocusAccentColors.LongBreakTextLight,
        )
    }
}

internal fun formatFocusClock(seconds: Int): String {
    val clamped = seconds.coerceAtLeast(0)
    val h = clamped / 3600
    val m = (clamped % 3600) / 60
    val s = clamped % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

internal fun formatFocusTotal(sessions: Int, minutes: Int): String {
    val sessLabel = if (sessions == 1) "session" else "sessions"
    val dur = formatMinutesSpan(minutes)
    return "Today: $sessions $sessLabel · $dur"
}

private fun formatMinutesSpan(minutes: Int): String {
    val m = minutes.coerceAtLeast(0)
    val h = m / 60
    val rem = m % 60
    return when {
        h == 0 -> "$rem min"
        rem == 0 -> "$h h"
        else -> "$h h $rem min"
    }
}

private fun phaseLengthMinutes(state: FocusTimerUi): Int = when (state.phase) {
    FocusPhase.FOCUS -> state.focusMinutes
    FocusPhase.SHORT_BREAK -> state.shortBreakMinutes
    FocusPhase.LONG_BREAK -> state.longBreakMinutes
}

// ---- Timer Card Popover & States ---------------------------------------------------------------

/** Anchored 360-dp Focus timer popover placed directly below its trigger. */
@Composable
fun FocusTimerPopup(
    expanded: Boolean,
    state: FocusTimerUi,
    onDismiss: () -> Unit,
    onPickPhase: (FocusPhase) -> Unit,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onAddFiveMinutes: () -> Unit,
    onSkip: () -> Unit,
    onReset: () -> Unit,
    onPickTask: (String?) -> Unit = {},
    onToggleTaskDone: (String) -> Unit = {},
    alignEnd: Boolean = true,
) {
    if (!expanded) return
    val density = LocalDensity.current
    val room = 20.dp
    val provider = remember(alignEnd, density) {
        FocusPopupPosition(alignEnd, gap = with(density) { 8.dp.roundToPx() }, pad = with(density) { room.roundToPx() })
    }
    val maxH = (LocalConfiguration.current.screenHeightDp - 32).dp - room * 2
    Popup(
        popupPositionProvider = provider,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        Box(Modifier.padding(room).heightIn(max = maxH)) {
            FocusTimerCard(
                state = state,
                onClose = onDismiss,
                onPickPhase = onPickPhase,
                onStart = onStart,
                onPause = onPause,
                onResume = onResume,
                onAddFiveMinutes = onAddFiveMinutes,
                onSkip = onSkip,
                onReset = onReset,
                onPickTask = onPickTask,
                onToggleTaskDone = onToggleTaskDone,
            )
        }
    }
}

private class FocusPopupPosition(val alignEnd: Boolean, val gap: Int, val pad: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val w = popupContentSize.width - 2 * pad
        val h = popupContentSize.height - 2 * pad
        val x = (if (alignEnd) anchorBounds.right - w else anchorBounds.left)
            .coerceIn(gap, (windowSize.width - w - gap).coerceAtLeast(gap))
        val belowY = anchorBounds.bottom + gap
        val y = if (belowY + h <= windowSize.height - gap) belowY
        else (anchorBounds.top - h - gap).coerceAtLeast(gap)
        return IntOffset(x - pad, y - pad)
    }
}

/** The 360-dp Focus timer card shared by Editor, Library Home, Sidebar, and Rail. */
@Composable
fun FocusTimerCard(
    state: FocusTimerUi,
    onClose: () -> Unit,
    onPickPhase: (FocusPhase) -> Unit,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onAddFiveMinutes: () -> Unit,
    onSkip: () -> Unit,
    onReset: () -> Unit,
    onPickTask: (String?) -> Unit = {},
    onToggleTaskDone: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val c = Oi.colors
    val shape = RoundedCornerShape(24.dp)
    val pal = phasePalette(state.phase, state.status)
    var pickingTask by remember { mutableStateOf(false) }

    Column(
        modifier
            .width(360.dp)
            .shadow(20.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
            .clip(shape)
            .background(c.card)
            .border(1.dp, c.outline, shape),
    ) {
        // Header (matches ToolSettingsCard)
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(start = 18.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(c.primarySoft),
                contentAlignment = Alignment.Center,
            ) { SymIcon(Sym.Timer, size = 20.dp, tint = c.onPrimarySoft) }
            Text("Focus timer", style = OiType.Section.copy(fontSize = 16.sp), color = c.text, modifier = Modifier.weight(1f))
            OiIconButton(Sym.Close, "Close focus timer", onClose, size = 34.dp, iconSize = 18.dp, background = c.field)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.outline))

        // Scrollable card body; extra bottom space is kept free for future Sound controls.
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            when (state.status) {
                FocusStatus.IDLE -> {
                    SettingsSegmented(
                        options = FocusPhase.entries.map { it.shortLabel },
                        selected = FocusPhase.entries.indexOf(state.phase).coerceAtLeast(0),
                        fontSize = 13f,
                    ) { onPickPhase(FocusPhase.entries[it]) }
                }
                FocusStatus.RUNNING, FocusStatus.PAUSED -> {
                    val badgeLabel = if (state.status == FocusStatus.PAUSED) {
                        "Paused · ${state.phase.label}"
                    } else {
                        "${state.phase.label} · ${phaseLengthMinutes(state)} min"
                    }
                    Row(
                        Modifier.height(28.dp).clip(RoundedCornerShape(14.dp)).background(pal.soft).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        if (state.status == FocusStatus.RUNNING && state.phase != FocusPhase.FOCUS) {
                            SymIcon(state.phase.sym, size = 14.dp, tint = pal.onSoft)
                        } else {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(pal.accent))
                        }
                        Text(badgeLabel, style = OiType.Button.copy(fontSize = 12.5.sp), color = pal.onSoft)
                    }
                }
                FocusStatus.FOCUS_DONE, FocusStatus.BREAK_OVER -> Unit
            }

            // Progress Ring + Clock
            val progress = when (state.status) {
                FocusStatus.IDLE, FocusStatus.FOCUS_DONE, FocusStatus.BREAK_OVER -> 1f
                FocusStatus.RUNNING, FocusStatus.PAUSED -> {
                    if (state.totalSeconds <= 0) 0f
                    else (state.remainingSeconds.toFloat() / state.totalSeconds.toFloat()).coerceIn(0f, 1f)
                }
            }
            FocusRingDisplay(state = state, progress = progress, palette = pal)

            // Session dots ("2 of 4")
            if (state.status != FocusStatus.FOCUS_DONE && state.status != FocusStatus.BREAK_OVER) {
                SessionDotsRow(state)
            }

            // Prompt messaging for finished phases
            when (state.status) {
                FocusStatus.FOCUS_DONE -> {
                    Text(
                        "Focus done: take a ${state.nextBreakMinutes}-min break",
                        style = OiType.Section.copy(fontSize = 16.sp),
                        color = c.text,
                        textAlign = TextAlign.Center,
                    )
                }
                FocusStatus.BREAK_OVER -> {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Break over", style = OiType.Section.copy(fontSize = 16.sp), color = c.text)
                        Text(
                            "Up next: Session ${state.sessionIndex} of ${state.sessionsPerCycle} · ${state.focusMinutes} min",
                            style = OiType.Meta,
                            color = c.textMuted,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                else -> Unit
            }

            // Linked task row (shown only when enabled in Settings)
            if (state.linkTasksEnabled && state.status != FocusStatus.BREAK_OVER) {
                Box(Modifier.fillMaxWidth()) {
                    FocusLinkedTaskRow(
                        task = state.linkedTask,
                        showMarkHint = state.status == FocusStatus.FOCUS_DONE,
                        onToggleDone = { state.linkedTask?.let { onToggleTaskDone(it.id) } },
                        onOpenPicker = { pickingTask = true },
                    )
                    FocusTaskPickerMenu(
                        expanded = pickingTask,
                        tasks = state.availableTasks,
                        selectedId = state.linkedTask?.id,
                        onDismiss = { pickingTask = false },
                        onPick = { id ->
                            pickingTask = false
                            onPickTask(id)
                        },
                    )
                }
            }

            // Actions
            FocusCardActions(
                state = state,
                onStart = onStart,
                onPause = onPause,
                onResume = onResume,
                onAddFiveMinutes = onAddFiveMinutes,
                onSkip = onSkip,
                onReset = onReset,
            )
        }
    }
}

@Composable
private fun FocusRingDisplay(state: FocusTimerUi, progress: Float, palette: PhasePalette) {
    val c = Oi.colors
    Box(Modifier.size(148.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val strokePx = 8.dp.toPx()
            val inset = strokePx / 2f
            val arcSize = Size(size.width - strokePx, size.height - strokePx)
            drawArc(
                color = c.field,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokePx),
            )
            when (state.status) {
                FocusStatus.FOCUS_DONE -> {
                    drawArc(
                        color = palette.accent,
                        startAngle = -90f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = strokePx, cap = StrokeCap.Round),
                    )
                    val innerInset = inset + 6.dp.toPx()
                    val innerSize = Size(size.width - innerInset * 2, size.height - innerInset * 2)
                    drawArc(
                        color = FocusAccentColors.ShortBreak,
                        startAngle = -90f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = Offset(innerInset, innerInset),
                        size = innerSize,
                        style = Stroke(width = 2.5.dp.toPx()),
                    )
                }
                FocusStatus.BREAK_OVER -> {
                    drawArc(
                        brush = Brush.sweepGradient(listOf(FocusAccentColors.ShortBreak, FocusAccentColors.LongBreak, FocusAccentColors.ShortBreak)),
                        startAngle = -90f,
                        sweepAngle = 360f,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = strokePx, cap = StrokeCap.Round),
                    )
                }
                else -> {
                    drawArc(
                        color = palette.accent,
                        startAngle = -90f,
                        sweepAngle = 360f * progress,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = strokePx, cap = StrokeCap.Round),
                    )
                }
            }
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            when (state.status) {
                FocusStatus.FOCUS_DONE -> {
                    SymIcon(Sym.Check, size = 26.dp, tint = FocusAccentColors.ShortBreak)
                    Text(
                        "00:00",
                        style = OiType.DialogTitle.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
                        color = c.text,
                    )
                    Text("Session ${state.sessionIndex} complete", style = OiType.Meta.copy(fontSize = 11.sp), color = c.textMuted)
                }
                FocusStatus.BREAK_OVER -> {
                    Text(
                        "00:00",
                        style = OiType.ScreenTitle.copy(fontSize = 32.sp, fontFeatureSettings = "tnum"),
                        color = c.text,
                    )
                    Text("Break finished", style = OiType.Meta, color = c.textMuted)
                }
                else -> {
                    val elapsed = (state.totalSeconds - state.remainingSeconds).coerceAtLeast(0)
                    val subtitle = when {
                        state.status == FocusStatus.IDLE -> "${state.phase.label} · ${phaseLengthMinutes(state)} min"
                        state.status == FocusStatus.PAUSED -> "Paused"
                        state.phase == FocusPhase.FOCUS && elapsed > 0 -> "${formatFocusClock(elapsed)} elapsed"
                        else -> state.phase.label
                    }
                    Text(
                        formatFocusClock(state.remainingSeconds),
                        style = OiType.ScreenTitle.copy(fontSize = 34.sp, fontFeatureSettings = "tnum"),
                        color = c.text,
                    )
                    Text(subtitle, style = OiType.Meta, color = c.textMuted)
                }
            }
        }
    }
}

@Composable
private fun SessionDotsRow(state: FocusTimerUi) {
    val c = Oi.colors
    val count = state.sessionsPerCycle.coerceIn(1, 8)
    val completed = state.sessionIndex.coerceIn(0, count)
    val label = when {
        state.phase == FocusPhase.LONG_BREAK -> "$count of $count sessions done"
        state.phase == FocusPhase.SHORT_BREAK -> "Break after $completed of $count"
        else -> "Session $completed of $count"
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            for (i in 1..count) {
                val active = i <= completed
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(if (active) c.primary else c.field)
                        .then(if (!active) Modifier.border(1.dp, c.outline, CircleShape) else Modifier),
                )
            }
        }
        Text(label, style = OiType.Meta, color = c.textMuted)
    }
}

@Composable
private fun FocusLinkedTaskRow(
    task: FocusTaskOption?,
    showMarkHint: Boolean,
    onToggleDone: () -> Unit,
    onOpenPicker: () -> Unit,
) {
    val c = Oi.colors
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("FOCUSING ON", style = OiType.Caps.copy(fontSize = 11.sp), color = c.textFaint)
        Row(
            Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(c.field)
                .clickable(onClick = onOpenPicker)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (task != null) {
                Box(Modifier.size(28.dp).clip(CircleShape).clickable(onClick = onToggleDone), contentAlignment = Alignment.Center) {
                    if (task.done) {
                        Box(Modifier.size(20.dp).clip(CircleShape).background(c.primary), contentAlignment = Alignment.Center) {
                            SymIcon(Sym.Check, size = 14.dp, tint = c.onPrimary)
                        }
                    } else {
                        Box(Modifier.size(20.dp).border(2.dp, c.textFaint, CircleShape))
                    }
                }
                Text(
                    task.title,
                    style = OiType.Label.copy(
                        fontSize = 13.5.sp,
                        textDecoration = if (task.done) TextDecoration.LineThrough else null,
                    ),
                    color = if (task.done) c.textFaint else c.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (showMarkHint && !task.done) {
                    Text("Mark done?", style = OiType.Meta.copy(fontSize = 11.5.sp), color = c.textFaint)
                } else {
                    SymIcon(Sym.ExpandMore, size = 18.dp, tint = c.textMuted)
                }
            } else {
                SymIcon(Sym.Checklist, size = 18.dp, tint = c.textMuted)
                Text("Link a task…", style = OiType.Label.copy(fontSize = 13.5.sp), color = c.textMuted, modifier = Modifier.weight(1f))
                SymIcon(Sym.ExpandMore, size = 18.dp, tint = c.textMuted)
            }
        }
    }
}

@Composable
private fun FocusTaskPickerMenu(
    expanded: Boolean,
    tasks: List<FocusTaskOption>,
    selectedId: String?,
    onDismiss: () -> Unit,
    onPick: (String?) -> Unit,
) {
    OiMenu(expanded = expanded, onDismiss = onDismiss, width = 320.dp) {
        OiMenuLabel("Pick a task")
        OiMenuItem("No task linked", Sym.LinkOff, onClick = { onPick(null) }, selected = selectedId == null)
        if (tasks.isNotEmpty()) OiMenuDivider()
        tasks.forEach { t ->
            OiMenuItem(
                label = t.title,
                sym = if (t.listColorArgb != null) Sym.Circle else Sym.TaskAlt,
                iconTint = t.listColorArgb?.let { Color(it) },
                selected = t.id == selectedId,
                onClick = { onPick(t.id) },
            )
        }
    }
}

@Composable
private fun FocusCardActions(
    state: FocusTimerUi,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onAddFiveMinutes: () -> Unit,
    onSkip: () -> Unit,
    onReset: () -> Unit,
) {
    val c = Oi.colors
    when (state.status) {
        FocusStatus.IDLE -> {
            val startLabel = when (state.phase) {
                FocusPhase.FOCUS -> "Start focus"
                FocusPhase.SHORT_BREAK -> "Start short break"
                FocusPhase.LONG_BREAK -> "Start long break"
            }
            OiButton(startLabel, onStart, Modifier.fillMaxWidth(), sym = Sym.PlayArrow)
        }
        FocusStatus.RUNNING, FocusStatus.PAUSED -> {
            val paused = state.status == FocusStatus.PAUSED
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OiButton(
                    label = if (paused) "Resume" else "Pause",
                    onClick = if (paused) onResume else onPause,
                    modifier = Modifier.weight(1f),
                    sym = if (paused) Sym.PlayArrow else Sym.Pause,
                )
                OiPill(onClick = onAddFiveMinutes, height = 44.dp, background = c.field, padding = PaddingValues(horizontal = 14.dp)) {
                    Text("+5 min", style = OiType.Button.copy(fontSize = 13.5.sp), color = c.text)
                }
                OiIconButton(Sym.SkipNext, "Skip phase", onSkip, size = 44.dp, iconSize = 20.dp, tint = c.textMuted)
                OiIconButton(Sym.RestartAlt, "Reset timer", onReset, size = 44.dp, iconSize = 20.dp, tint = c.textMuted)
            }
        }
        FocusStatus.FOCUS_DONE -> {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OiButton("Start break", onStart, Modifier.weight(1f), sym = Sym.Coffee)
                OiButton("Skip break", onSkip, kind = OiButtonKind.Secondary)
            }
        }
        FocusStatus.BREAK_OVER -> {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OiButton("Start focus", onStart, Modifier.weight(1f), sym = Sym.PlayArrow)
                OiButton("Skip", onSkip, kind = OiButtonKind.Secondary)
            }
        }
    }
}

// ---- Editor Chip & Trigger ---------------------------------------------------------------------

/** Compact live Focus pill for the Editor's RightCluster (visible in edit & view-only modes). */
@Composable
fun EditorFocusChip(
    state: FocusTimerUi,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pal = phasePalette(state.phase, state.status)
    Row(
        modifier
            .height(36.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(pal.soft)
            .border(1.dp, pal.accent, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(start = 10.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(pal.accent))
        Text(
            formatFocusClock(state.remainingSeconds),
            style = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, fontFeatureSettings = "tnum"),
            color = pal.onSoft,
            maxLines = 1,
        )
    }
}

/** Shows the live [EditorFocusChip] while a timer is active, or the 40-dp timer icon when idle. */
@Composable
internal fun EditorFocusTrigger(
    state: FocusTimerUi,
    open: Boolean,
    onClick: () -> Unit,
) {
    if (state.status == FocusStatus.IDLE) {
        ClusterButton(Sym.Timer, "Focus timer", on = open, onClick = onClick)
    } else {
        EditorFocusChip(state, onClick)
    }
}

// ---- Library Home, Sidebar & Portrait Rail -----------------------------------------------------

/** Library Home TopBar pill: shows "Focus" when idle, or phase-tinted live countdown when active. */
@Composable
fun LibraryFocusTopButton(
    state: FocusTimerUi,
    compact: Boolean = false,
    onClick: () -> Unit,
) {
    val c = Oi.colors
    val active = state.status != FocusStatus.IDLE
    val pal = phasePalette(state.phase, state.status)
    val h = if (compact) 44.dp else 46.dp
    Row(
        Modifier
            .height(h)
            .clip(RoundedCornerShape(h / 2))
            .background(if (active) pal.soft else c.field)
            .then(if (active) Modifier.border(1.dp, pal.accent, RoundedCornerShape(h / 2)) else Modifier)
            .clickable(onClick = onClick)
            .padding(start = if (compact) 10.dp else 12.dp, end = if (compact) 12.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        SymIcon(Sym.Timer, size = 18.dp, tint = if (active) pal.onSoft else c.textMuted)
        Text(
            if (active) formatFocusClock(state.remainingSeconds) else "Focus",
            style = OiType.Button.copy(fontSize = 13.5.sp, fontFeatureSettings = "tnum"),
            color = if (active) pal.onSoft else c.text,
            maxLines = 1,
        )
    }
}

/** Slim active Focus strip placed inside [LibrarySidebar] above Google Drive. */
@Composable
fun SidebarFocusBar(
    state: FocusTimerUi,
    onOpenCard: () -> Unit,
    onPauseResume: () -> Unit,
    onSkip: () -> Unit,
) {
    val c = Oi.colors
    val pal = phasePalette(state.phase, state.status)
    val paused = state.status == FocusStatus.PAUSED
    val title = "${if (paused) "Paused" else state.phase.label} · ${formatFocusClock(state.remainingSeconds)}"
    val sub = buildString {
        append("${state.sessionIndex} of ${state.sessionsPerCycle}")
        state.linkedTask?.title?.takeIf { state.linkTasksEnabled && it.isNotBlank() }?.let {
            append(" · ")
            append(it)
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .height(50.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(pal.soft)
            .border(1.dp, pal.accent, RoundedCornerShape(14.dp))
            .clickable(onClick = onOpenCard)
            .padding(start = 12.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(pal.accent))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, style = OiType.Button.copy(fontSize = 13.sp, fontFeatureSettings = "tnum"), color = pal.onSoft, maxLines = 1)
            Text(sub, style = OiType.Meta.copy(fontSize = 11.sp), color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        OiIconButton(
            sym = if (paused) Sym.PlayArrow else Sym.Pause,
            contentDescription = if (paused) "Resume focus" else "Pause focus",
            onClick = onPauseResume,
            size = 28.dp,
            iconSize = 16.dp,
            background = c.card,
            tint = c.text,
        )
        OiIconButton(
            sym = Sym.SkipNext,
            contentDescription = "Skip phase",
            onClick = onSkip,
            size = 28.dp,
            iconSize = 16.dp,
            background = c.card,
            tint = c.textMuted,
        )
    }
}

/** Compact countdown badge for the 88-dp [LibraryRail] above Google Drive & Settings. */
@Composable
fun RailFocusBadge(
    state: FocusTimerUi,
    onClick: () -> Unit,
) {
    val pal = phasePalette(state.phase, state.status)
    Column(
        Modifier
            .size(width = 64.dp, height = 46.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(pal.soft)
            .border(1.dp, pal.accent, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
    ) {
        SymIcon(Sym.Timer, size = 16.dp, tint = pal.onSoft)
        Text(
            formatFocusClock(state.remainingSeconds),
            style = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, fontFeatureSettings = "tnum"),
            color = pal.onSoft,
            maxLines = 1,
        )
    }
}

// ---- Settings → Focus --------------------------------------------------------------------------

/**
 * Full Settings → Focus section (placed under To-do in [LibrarySettingsScreen]):
 * daily stat line, duration sliders, flow/screen switches, alert toggles, and task linking.
 */
@Composable
fun FocusSettingsSection(
    state: FocusSettingsUi,
    onFocusMinutes: (Int) -> Unit,
    onShortBreakMinutes: (Int) -> Unit,
    onLongBreakMinutes: (Int) -> Unit,
    onLongBreakEvery: (Int) -> Unit,
    onAutoStartBreaks: (Boolean) -> Unit,
    onAutoStartFocus: (Boolean) -> Unit,
    onKeepScreenOnFocus: (Boolean) -> Unit,
    onAlertSound: (Boolean) -> Unit,
    onAlertVibrate: (Boolean) -> Unit,
    onLinkTasks: (Boolean) -> Unit,
) {
    val c = Oi.colors
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("FOCUS", style = OiType.Caps, color = c.primary, modifier = Modifier.weight(1f))
            Text(formatFocusTotal(state.todaySessions, state.todayMinutes), style = aiText(12f, FontWeight.Medium), color = c.textMuted)
        }

        // Card 1: Durations
        AiCard(padding = PaddingValues(0.dp), gap = 0.dp) {
            FocusSliderRow("Focus length", "${state.focusMinutes} min", state.focusMinutes, 5..90, step = 5, onChange = onFocusMinutes)
            SettingsRule()
            FocusSliderRow("Short break", "${state.shortBreakMinutes} min", state.shortBreakMinutes, 1..30, step = 1, onChange = onShortBreakMinutes)
            SettingsRule()
            FocusSliderRow("Long break", "${state.longBreakMinutes} min", state.longBreakMinutes, 5..60, step = 5, onChange = onLongBreakMinutes)
            SettingsRule()
            val sessWord = if (state.longBreakEvery == 1) "session" else "sessions"
            FocusSliderRow("Long break after", "${state.longBreakEvery} $sessWord", state.longBreakEvery, 2..8, step = 1, onChange = onLongBreakEvery)
        }

        // Card 2: Automation & screen
        AiCard(padding = PaddingValues(0.dp), gap = 0.dp) {
            SettingsSwitchRow(
                "Start breaks automatically",
                "Begin short or long break as soon as focus ends",
                state.autoStartBreaks,
                onAutoStartBreaks,
            )
            SettingsRule()
            SettingsSwitchRow(
                "Start the next focus automatically",
                "Continue straight into the next focus session after a break",
                state.autoStartFocus,
                onAutoStartFocus,
            )
            SettingsRule()
            SettingsSwitchRow(
                "Keep screen awake during Focus",
                "Don't dim or lock while a Focus timer runs",
                state.keepScreenOnFocus,
                onKeepScreenOnFocus,
            )
        }

        // Card 3: Alert at the end
        AiCard(padding = PaddingValues(0.dp), gap = 0.dp) {
            Text(
                "ALERT AT THE END",
                style = OiType.Caps.copy(fontSize = 11.5.sp),
                color = c.textFaint,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 2.dp),
            )
            SettingsSwitchRow(
                "Notification sound",
                "Play system alert chime when a phase finishes",
                state.alertSound,
                onAlertSound,
            )
            SettingsRule()
            SettingsSwitchRow(
                "Vibrate",
                "Brief vibration at phase transitions",
                state.alertVibrate,
                onAlertVibrate,
            )
        }

        // Card 4: Link sessions to tasks
        AiCard(padding = PaddingValues(0.dp), gap = 0.dp) {
            SettingsSwitchRow(
                "Link sessions to tasks",
                "Pick a task in the Focus card and count completed sessions (off by default)",
                state.linkTasks,
                onLinkTasks,
            )
        }
    }
}

@Composable
private fun FocusSliderRow(
    title: String,
    valueLabel: String,
    value: Int,
    range: IntRange,
    step: Int,
    onChange: (Int) -> Unit,
) {
    val c = Oi.colors
    val span = (range.last - range.first).coerceAtLeast(1)
    val clamped = value.coerceIn(range.first, range.last)
    val fraction = (clamped - range.first).toFloat() / span.toFloat()
    val stepsCount = (span / step).let { if (it > 1) it - 1 else 0 }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = aiText(14.5f, FontWeight.Medium), color = c.text, modifier = Modifier.weight(1f))
            Box(
                Modifier.height(24.dp).clip(RoundedCornerShape(12.dp)).background(c.field).padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) { Text(valueLabel, style = aiText(12f, FontWeight.SemiBold), color = c.text) }
        }
        StepSlider(
            fraction = fraction,
            onChange = { f ->
                val raw = range.first + f * span
                val snapped = (range.first + ((raw - range.first) / step).roundToInt() * step).coerceIn(range.first, range.last)
                onChange(snapped)
            },
            onMinus = { onChange((clamped - step).coerceAtLeast(range.first)) },
            onPlus = { onChange((clamped + step).coerceAtMost(range.last)) },
            minusEnabled = clamped > range.first,
            plusEnabled = clamped < range.last,
            steps = stepsCount,
        )
    }
}

// ---- Tasks Additions (when Link sessions to tasks = ON) ----------------------------------------

/** Compact "3 ×" badge rendered inside [TaskMetaLine] when task linking is on and count > 0. */
@Composable
fun TaskFocusCountBadge(count: Int) {
    if (count <= 0) return
    val c = Oi.colors
    Row(
        Modifier.height(22.dp).clip(RoundedCornerShape(11.dp)).background(c.field).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        SymIcon(Sym.Timer, size = 13.dp, tint = c.textMuted)
        Text("$count ×", style = OiType.Count.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold), color = c.textMuted)
    }
}

/** "FOCUS" row inside [TaskDetailSheet] with session summary + "Focus on this" button. */
@Composable
fun TaskDetailFocusSection(
    sessions: Int,
    totalMinutes: Int,
    onFocusOnThis: () -> Unit,
) {
    val c = Oi.colors
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("FOCUS", style = OiType.Caps, color = c.textFaint, modifier = Modifier.padding(top = 10.dp))
        Row(
            Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(16.dp)).background(c.field).padding(start = 14.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SymIcon(Sym.Timer, size = 20.dp, tint = c.primary)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                val sessText = if (sessions <= 0) "No focus sessions yet"
                else "$sessions focus ${if (sessions == 1) "session" else "sessions"}"
                Text(sessText, style = OiType.LabelStrong.copy(fontSize = 13.5.sp), color = c.text, maxLines = 1)
                if (totalMinutes > 0) {
                    Text("${formatMinutesSpan(totalMinutes)} logged", style = OiType.Meta.copy(fontSize = 11.5.sp), color = c.textMuted, maxLines = 1)
                }
            }
            Row(
                Modifier.height(36.dp).clip(RoundedCornerShape(18.dp)).background(c.primarySoft).clickable(onClick = onFocusOnThis).padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SymIcon(Sym.PlayArrow, size = 16.dp, tint = c.onPrimarySoft)
                Text("Focus on this", style = OiType.Button.copy(fontSize = 13.sp), color = c.onPrimarySoft, maxLines = 1)
            }
        }
    }
}
