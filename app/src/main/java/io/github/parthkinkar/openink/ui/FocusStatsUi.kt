package io.github.parthkinkar.openink.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.text.format.DateFormat
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.focus.FocusCharts
import io.github.parthkinkar.openink.focus.FocusHistory
import io.github.parthkinkar.openink.focus.FocusSession
import io.github.parthkinkar.openink.focus.FocusStats
import kotlinx.coroutines.delay
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Date
import java.util.Locale

/** The focus stats page, over whatever is open (timer card → Stats, Settings → Focus). */
object FocusStatsPage {
    var open by mutableStateOf(false)
}

@Composable
fun FocusStatsHost() {
    if (FocusStatsPage.open) FocusStatsScreen { FocusStatsPage.open = false }
}

/** Tells the timer which notebook its time belongs to: the one on screen, while Openink is in front. */
@Composable
fun FocusOpenNotebook(notebookId: String?) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    LifecycleStartEffect(notebookId) {
        app.focus.opened(notebookId)
        onStopOrDispose { app.focus.opened(null) }
    }
}

/** Notebook and task names as the stats show them; a locked notebook has none while it's locked. */
@Composable
private fun rememberStatsNames(): FocusStats.Names {
    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    val library by app.library.state.collectAsState()
    val unlocked by app.lock.unlocked.collectAsState()
    val tasks by app.tasks.state.collectAsState()
    return remember(library, unlocked, tasks) {
        val clock = DateFormat.getTimeFormat(context)
        FocusStats.Names(
            book = { id ->
                val n = library.notebook(id)
                when {
                    n == null -> "Deleted notebook"
                    !unlocked && library.isLocked(id) -> "Locked notebook"
                    else -> n.title
                }
            },
            task = { id -> tasks.task(id)?.title },
            time = { clock.format(Date(it)) },
        )
    }
}

/** Checked to stay apart from each other, also for colour-blind eyes, on the cards of each theme. */
private val BookColorsDark = listOf(0xFF338CED, 0xFFE76624, 0xFF00A888, 0xFFD28E05, 0xFFE24D8B, 0xFF0AAC23, 0xFF9887EF).map { Color(it) }
private val BookColorsLight = listOf(0xFF257DE0, 0xFFF47230, 0xFF00B894, 0xFFF2A600, 0xFFEE7FAC, 0xFF008A17, 0xFF6A4CE2).map { Color(it) }

/** The colour of each notebook, the same everywhere on the page; grey for no notebook and those without a colour. */
private class BookColors(private val list: List<Color>, val none: Color, val numberOf: (String) -> Int?) {
    fun of(number: Int?) = number?.let(list::getOrNull) ?: none
    fun book(id: String?) = of(id?.let(numberOf))
}

@Composable
private fun rememberBookColors(): BookColors {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val library by app.library.state.collectAsState()
    val unlocked by app.lock.unlocked.collectAsState()
    val history by app.focus.history.collectAsState()
    val numbers by app.focus.bookColors.collectAsState()
    LaunchedEffect(history, library) { app.focus.refreshBookColors { library.notebook(it) != null } }
    val c = Oi.colors
    val dark = LocalDarkUi.current
    return remember(library, unlocked, numbers, dark, c) {
        // A locked notebook can't be told apart from other locked ones.
        BookColors(if (dark) BookColorsDark else BookColorsLight, lerp(c.card, c.textMuted, 0.6f)) { id ->
            numbers[id]?.takeIf { library.notebook(id) != null && (unlocked || !library.isLocked(id)) }
        }
    }
}

@Composable
private fun rememberToday(): LocalDate {
    var today by remember { mutableStateOf(LocalDate.now()) }
    LaunchedEffect(Unit) { while (true) { today = LocalDate.now(); delay(20_000) } }
    return today
}

@Composable
fun FocusStatsScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    val c = Oi.colors
    val history by app.focus.history.collectAsState()
    val settings by app.focus.settings.collectAsState()
    val names = rememberStatsNames()
    val colors = rememberBookColors()
    // Rings and bars grow once when the page opens (at once with Android's animations off).
    val grown = remember { Animatable(0f) }
    LaunchedEffect(Unit) { grown.animateTo(1f, tween(900, easing = FastOutSlowInEasing)) }
    val grow = { grown.value }
    val today = rememberToday()
    val firstDay = remember { WeekFields.of(Locale.getDefault()).firstDayOfWeek }
    var dayText by rememberSaveable { mutableStateOf(today.toString()) }
    val day = LocalDate.parse(dayText)
    var monthText by rememberSaveable { mutableStateOf(today.withDayOfMonth(1).toString()) }
    fun pick(d: LocalDate) {
        val to = minOf(d, today)
        dayText = to.toString(); monthText = to.withDayOfMonth(1).toString()
    }
    var byMonth by rememberSaveable { mutableStateOf(false) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var settingGoal by rememberSaveable { mutableStateOf(false) }
    var deleted by remember { mutableStateOf<FocusSession?>(null) }
    LaunchedEffect(deleted) { if (deleted != null) { delay(6000); deleted = null } }
    BackHandler(onBack = onClose)

    BoxWithConstraints(Modifier.fillMaxSize().background(c.bg).pointerInput(Unit) {}) {
        val wide = maxWidth >= 900.dp
        val pad = if (wide) 32.dp else if (maxWidth >= 600.dp) 24.dp else 16.dp
        val roomy = maxWidth >= 700.dp
        val calendar = @Composable {
            CalendarCard(history, LocalDate.parse(monthText), day, today, firstDay, settings.goalMinutes, onMonth = { monthText = it.toString() }, onDay = ::pick)
        }
        val dayCard = @Composable {
            DayCard(history, day, names, colors, onDelete = { app.focus.deleteSession(it.id); deleted = it })
        }
        val range = @Composable {
            RangeCard(history, day, today, firstDay, byMonth, settings.goalMinutes, names, colors, grow, onByMonth = { byMonth = it }, onDay = ::pick)
        }
        val goal = @Composable {
            GoalCard(settings.goalMinutes, FocusStats.total(history, today).minutes) { v -> app.focus.updateSettings { it.copy(goalMinutes = v) } }
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = pad).padding(top = 24.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SettingsTopBar("Focus stats", "Your focus time per day, notebook and task", onClose) {
                if (roomy) OiButton("Add time", { adding = true }, kind = OiButtonKind.Secondary, sym = Sym.Add)
                else OiIconButton(Sym.Add, "Add time", { adding = true }, size = 44.dp)
            }
            Hero(history, today, day, firstDay, settings.goalMinutes, colors, grow, wide, roomy, onDay = ::pick, onSetGoal = { settingGoal = true })
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) { range(); HoursCard(history, today, names, grow) }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) { dayCard(); calendar(); goal() }
            } else { range(); dayCard(); calendar(); HoursCard(history, today, names, grow); goal() }
        }
        deleted?.let { s ->
            UndoBar(
                "Session deleted", { app.focus.restoreSession(s); deleted = null },
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 24.dp),
            )
        }
    }
    if (settingGoal) GoalDialog({ settingGoal = false }) { v -> settingGoal = false; app.focus.updateSettings { it.copy(goalMinutes = v) } }
    if (adding) AddTimeDialog(day, today, onDismiss = { adding = false }) { d, minutes, book ->
        adding = false
        app.focus.addByHand(d.toString(), minutes, book)
        pick(d)
    }
}

@Composable
private fun StatCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val c = Oi.colors
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier.fillMaxWidth().clip(shape).background(c.card).border(1.dp, c.outline, shape).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp), content = content,
    )
}

// ---- Today, this week, totals ----------------------------------------------------------------------

/** A ring of coloured parts, each a share of the whole circle. */
@Composable
private fun Ring(parts: List<Pair<Color, Float>>, width: androidx.compose.ui.unit.Dp, grow: () -> Float, modifier: Modifier, content: @Composable BoxScope.() -> Unit) {
    val track = Oi.colors.field
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = width.toPx()
            val at = Offset(w / 2, w / 2)
            val size = Size(size.width - w, size.height - w)
            drawArc(track, 0f, 360f, false, at, size, style = Stroke(w))
            val g = grow()
            // A hairline between the parts.
            val gap = if (parts.size > 1) Math.toDegrees(2.dp.toPx() / (size.width / 2.0)).toFloat() else 0f
            var from = -90f
            for ((color, share) in parts) {
                val sweep = share * 360f * g
                drawArc(color, from, (sweep - gap).coerceAtLeast(0.5f), false, at, size, style = Stroke(w))
                from += sweep
            }
        }
        content()
    }
}

/** The parts of [days] as shares of [whole] minutes, or of their own time when that's more. */
private fun shares(h: FocusHistory, days: List<LocalDate>, whole: Int, colors: BookColors): List<Pair<Color, Float>> {
    val parts = FocusCharts.parts(h, days, colors.numberOf).filter { it.second > 0 }
    val all = maxOf(parts.sumOf { it.second }, whole * 60).toFloat()
    return parts.map { (n, s) -> colors.of(n) to s / all }
}

@Composable
private fun Hero(
    h: FocusHistory, today: LocalDate, picked: LocalDate, first: DayOfWeek, goal: Int, colors: BookColors, grow: () -> Float,
    wide: Boolean, roomy: Boolean, onDay: (LocalDate) -> Unit, onSetGoal: () -> Unit,
) {
    val c = Oi.colors
    val now = FocusStats.total(h, today).minutes
    val ring = @Composable {
        Ring(
            shares(h, listOf(today), goal, colors), 22.dp, grow,
            Modifier.size(212.dp).semantics(mergeDescendants = true) { contentDescription = "Today ${FocusStats.span(now)}" + if (goal > 0) " of ${FocusStats.span(goal)}" else "" },
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (goal in 1..now) SymIcon(Sym.Check, size = 22.dp, tint = c.primary)
                Text(FocusStats.span(now), style = OiType.Section.copy(fontSize = 24.sp), color = c.text, maxLines = 1)
                Text(if (goal > 0) "of ${FocusStats.span(goal)} today" else "today", style = aiText(13.5f), color = c.textMuted)
            }
        }
    }
    val week = @Composable { modifier: Modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Streak(FocusStats.streak(h, today))
            WeekRings(h, today, picked, first, goal, colors, grow, large = roomy, onDay)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(
                    when {
                        goal == 0 -> "Set a daily goal and the rings fill up towards it."
                        now >= goal -> "You reached today's goal."
                        else -> "${FocusStats.span(goal - now)} to go today."
                    },
                    style = aiText(14f, lineHeight = 19f), color = c.textMuted, modifier = Modifier.weight(1f, fill = false),
                )
                if (goal == 0) OiButton("Set a goal", onSetGoal, kind = OiButtonKind.Secondary)
            }
        }
    }
    val totals = listOf(
        Triple("This week", Sym.BarChart, FocusStats.total(h, FocusStats.week(today, first))),
        Triple("This month", Sym.CalendarToday, FocusStats.total(h, FocusStats.month(today))),
        Triple("All time", Sym.Timer, FocusStats.all(h)),
    )
    StatCard {
        if (roomy) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            ring()
            week(Modifier.weight(1f))
            if (wide) Column(Modifier.width(250.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { totals.forEach { (l, s, t) -> TotalTile(l, s, t, Modifier.fillMaxWidth()) } }
        } else Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) { ring(); week(Modifier.fillMaxWidth()) }
        if (!wide && roomy) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { totals.forEach { (l, s, t) -> TotalTile(l, s, t, Modifier.weight(1f)) } }
        else if (!roomy) totals.forEach { (l, s, t) -> TotalTile(l, s, t, Modifier.fillMaxWidth()) }
    }
}

@Composable
private fun TotalTile(label: String, sym: String, t: FocusStats.Total, modifier: Modifier) {
    val c = Oi.colors
    Row(
        modifier.clip(RoundedCornerShape(16.dp)).background(c.field).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(c.primarySoft), contentAlignment = Alignment.Center) { SymIcon(sym, size = 20.dp, tint = c.onPrimarySoft) }
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(FocusStats.span(t.minutes), style = OiType.Section.copy(fontSize = 17.sp), color = c.text, maxLines = 1)
            Text("$label · ${FocusStats.sessions(t.sessions)}", style = aiText(12.5f), color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private val Flame = Color(0xFFF59E42)

@Composable
private fun Streak(days: Int) {
    val c = Oi.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(if (days > 0) Flame.copy(alpha = 0.2f) else c.field), contentAlignment = Alignment.Center) {
            SymIcon(Sym.LocalFireDepartment, size = 26.dp, tint = if (days > 0) Flame else c.textFaint, filled = true)
        }
        Column {
            Text(if (days == 0) "No streak yet" else if (days == 1) "1 day" else "$days days in a row", style = OiType.Section.copy(fontSize = 20.sp), color = c.text)
            Text(if (days == 0) "Finish a session to start one" else "Your streak", style = aiText(13f), color = c.textMuted)
        }
    }
}

/** A ring for each day of this week: filled towards the goal, or without one towards the week's best day. */
@Composable
private fun WeekRings(h: FocusHistory, today: LocalDate, picked: LocalDate, first: DayOfWeek, goal: Int, colors: BookColors, grow: () -> Float, large: Boolean, onDay: (LocalDate) -> Unit) {
    val c = Oi.colors
    val days = FocusStats.week(today, first)
    val whole = if (goal > 0) goal else maxOf(60, days.maxOf { FocusStats.total(h, it).minutes })
    Row(Modifier.widthIn(max = 640.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        days.forEach { d ->
            val m = FocusStats.total(h, d).minutes
            val reached = goal in 1..m
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).then(if (d == picked) Modifier.border(1.5.dp, c.primary, RoundedCornerShape(14.dp)) else Modifier)
                    .clickable(enabled = d <= today) { onDay(d) }
                    .semantics(mergeDescendants = true) {
                        contentDescription = "${FocusStats.long(d)}, ${if (m > 0) FocusStats.span(m) else "no focus time"}${if (reached) ", goal reached" else ""}"
                        selected = d == picked
                    }.padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Ring(shares(h, listOf(d), whole, colors), if (large) 9.dp else 7.dp, grow, Modifier.size(if (large) 54.dp else 42.dp)) {
                    if (reached) SymIcon(Sym.Check, size = if (large) 20.dp else 16.dp, tint = c.text)
                }
                Text(
                    d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH), style = aiText(12f, if (d == today) FontWeight.Bold else FontWeight.Medium),
                    color = if (d == today) c.text else if (d > today) c.textFaint else c.textMuted, maxLines = 1,
                )
            }
        }
    }
}

// ---- When you focus --------------------------------------------------------------------------------

@Composable
private fun HoursCard(h: FocusHistory, today: LocalDate, names: FocusStats.Names, grow: () -> Float) {
    val c = Oi.colors
    val hours = remember(h, today) { FocusCharts.hours(h, FocusCharts.recent(today), ZoneId.systemDefault()) }
    val peak = FocusCharts.peak(hours)
    val most = hours.max().coerceAtLeast(1)
    fun clock(hour: Int) = names.time(today.atStartOfDay(ZoneId.systemDefault()).plusHours(hour.toLong()).toInstant().toEpochMilli())
    StatCard {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("When you focus", style = OiType.Section.copy(fontSize = 16.sp), color = c.text)
            Text(
                if (peak == null) "Your best hours show here after your first sessions" else "Most between ${clock(peak)} and ${clock(peak + 2)}, in the last ${FocusCharts.RECENT_DAYS} days",
                style = aiText(13f, lineHeight = 18f), color = c.textMuted,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                Modifier.fillMaxWidth().height(110.dp).graphicsLayer { scaleY = grow(); transformOrigin = TransformOrigin(0.5f, 1f) },
                horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom,
            ) {
                hours.forEachIndexed { i, m ->
                    val best = peak != null && i in peak..peak + 1
                    Box(
                        Modifier.weight(1f).then(if (m == 0) Modifier.height(4.dp) else Modifier.fillMaxHeight((m / most.toFloat()).coerceAtLeast(0.05f)))
                            .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                            .background(if (m == 0) c.field else if (best) c.primary else lerp(c.card, c.primary, 0.45f))
                            .semantics { contentDescription = "${clock(i)}, ${FocusStats.span(m)}" },
                    )
                }
            }
            ClockLabels(::clock)
        }
    }
}

/** "0:00 … 6:00 … 12:00 … 18:00 … 0:00" under a chart as wide as a day. */
@Composable
private fun ClockLabels(clock: (Int) -> String) {
    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
        for (q in 0..3) Text(clock(q * 6), style = aiText(11.5f), color = Oi.colors.textMuted, maxLines = 1, modifier = Modifier.weight(1f))
    }
}

// ---- Calendar --------------------------------------------------------------------------------------

@Composable
private fun levelColor(level: Int): Color {
    val c = Oi.colors
    return if (level == 0) c.field else lerp(c.card, c.primary, listOf(0.25f, 0.48f, 0.74f, 1f)[level - 1])
}

@Composable
private fun MonthArrows(title: String, onBack: () -> Unit, onNext: () -> Unit, nextEnabled: Boolean, what: String, trailing: @Composable () -> Unit = {}) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = OiType.Section.copy(fontSize = 16.sp), color = Oi.colors.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        trailing()
        OiIconButton(Sym.ChevronLeft, "Previous $what", onBack, size = 40.dp, iconSize = 20.dp)
        OiIconButton(Sym.ChevronRight, "Next $what", onNext, size = 40.dp, iconSize = 20.dp, enabled = nextEnabled)
    }
}

@Composable
private fun CalendarCard(
    h: FocusHistory, month: LocalDate, picked: LocalDate, today: LocalDate, first: DayOfWeek, goal: Int,
    onMonth: (LocalDate) -> Unit, onDay: (LocalDate) -> Unit,
) {
    val c = Oi.colors
    StatCard {
        MonthArrows(FocusStats.monthName(month), { onMonth(month.minusMonths(1)) }, { onMonth(month.plusMonths(1)) }, month.plusMonths(1) <= today, "month")
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                repeat(7) { i ->
                    Text(
                        first.plus(i.toLong()).getDisplayName(TextStyle.SHORT, Locale.ENGLISH), style = aiText(12f, FontWeight.Medium),
                        color = c.textMuted, textAlign = TextAlign.Center, modifier = Modifier.weight(1f),
                    )
                }
            }
            FocusStats.month(month).groupBy { FocusStats.week(it, first).first() }.forEach { (start, _) ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    repeat(7) { i ->
                        val d = start.plusDays(i.toLong())
                        if (d.month != month.month) Spacer(Modifier.weight(1f))
                        else DayCell(d, FocusStats.total(h, d).minutes, d == picked, d == today, d > today, goal, Modifier.weight(1f)) { onDay(d) }
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("None", style = aiText(12f), color = c.textMuted)
            repeat(5) { Box(Modifier.size(14.dp).clip(RoundedCornerShape(4.dp)).background(levelColor(it))) }
            Text("2 h or more", style = aiText(12f), color = c.textMuted)
            if (goal > 0) {
                Spacer(Modifier.width(10.dp))
                SymIcon(Sym.Check, size = 14.dp, tint = c.textMuted)
                Text("Goal reached", style = aiText(12f), color = c.textMuted)
            }
        }
    }
}

@Composable
private fun DayCell(d: LocalDate, minutes: Int, picked: Boolean, today: Boolean, future: Boolean, goal: Int, modifier: Modifier, onClick: () -> Unit) {
    val c = Oi.colors
    val shape = RoundedCornerShape(12.dp)
    val fill = if (future) Color.Transparent else levelColor(FocusStats.level(minutes))
    // Whichever of the two inks reads better on this step.
    fun contrast(ink: Color) = (maxOf(ink.luminance(), fill.luminance()) + 0.05f) / (minOf(ink.luminance(), fill.luminance()) + 0.05f)
    val ink = when {
        future -> c.textFaint
        minutes == 0 -> c.text
        contrast(c.onPrimary) > contrast(c.text) -> c.onPrimary
        else -> c.text
    }
    val reached = goal in 1..minutes
    val says = buildString {
        append(FocusStats.long(d)).append(", ").append(if (minutes > 0) FocusStats.span(minutes) else "no focus time")
        if (reached) append(", goal reached")
    }
    Box(
        modifier.height(46.dp).clip(shape).background(fill)
            .then(if (picked) Modifier.border(2.dp, c.text, shape) else if (today) Modifier.border(1.5.dp, c.primary, shape) else Modifier)
            .clickable(enabled = !future, onClick = onClick)
            .semantics { contentDescription = says; selected = picked },
        contentAlignment = Alignment.Center,
    ) {
        Text("${d.dayOfMonth}", style = aiText(14f, if (today) FontWeight.Bold else FontWeight.Medium), color = ink)
        if (reached) SymIcon(Sym.Check, size = 12.dp, tint = ink, modifier = Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 5.dp))
    }
}

// ---- One day ---------------------------------------------------------------------------------------

@Composable
private fun CopyShare(what: String, text: () -> String) {
    val context = LocalContext.current
    OiIconButton(Sym.ContentCopy, "Copy $what", { copyText(context, text()) }, size = 40.dp, iconSize = 18.dp)
    OiIconButton(Sym.Share, "Share $what", { shareText(context, text()) }, size = 40.dp, iconSize = 18.dp)
}

private fun copyText(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Focus", text))
    // Android 13 and later says so itself.
    if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
}

private fun shareText(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    runCatching { context.startActivity(Intent.createChooser(send, null)) }
}

@Composable
private fun DayCard(h: FocusHistory, day: LocalDate, names: FocusStats.Names, colors: BookColors, onDelete: (FocusSession) -> Unit) {
    val c = Oi.colors
    val total = FocusStats.total(h, day)
    val sessions = h.byDay[day.toString()].orEmpty()
    val old = h.oldDays[day.toString()]
    StatCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(FocusStats.long(day), style = OiType.Section.copy(fontSize = 16.sp), color = c.text)
                Text(
                    if (sessions.isEmpty() && old == null) "No focus time on this day" else "${FocusStats.span(total.minutes)} · ${FocusStats.sessions(total.sessions)}",
                    style = aiText(13f), color = c.textMuted,
                )
            }
            if (sessions.isNotEmpty() || old != null) CopyShare("this day") { FocusStats.dayText(h, day, names) }
        }
        DayLine(h, day, names, colors)
        sessions.forEach { s ->
            key(s.id) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.width(5.dp).height(36.dp).clip(CircleShape)) {
                        FocusStats.split(s).entries.groupBy({ colors.book(it.key) }, { it.value }).forEach { (color, sec) ->
                            Box(Modifier.fillMaxWidth().weight(sec.sum().coerceAtLeast(1).toFloat()).background(color))
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(FocusStats.books(s, names), style = aiText(14.5f, FontWeight.Medium), color = c.text)
                        val meta = listOfNotNull(
                            if (s.byHand) "Added by hand" else "${names.time(s.start)}–${names.time(s.end)}",
                            s.task?.let(names.task),
                            "stopped early".takeIf { s.early },
                        )
                        Text(meta.joinToString(" · "), style = aiText(12.5f, lineHeight = 17f), color = c.textMuted)
                    }
                    Text(FocusStats.span(s.minutes), style = aiText(13.5f, FontWeight.SemiBold), color = c.text)
                    OiIconButton(Sym.Delete, "Delete session", { onDelete(s) }, size = 40.dp, iconSize = 18.dp, background = Color.Transparent)
                }
            }
        }
        if (old != null) Text(
            "${FocusStats.span(old.second)} · ${FocusStats.sessions(old.first)} from before single sessions were kept",
            style = aiText(12.5f, lineHeight = 17f), color = c.textMuted,
        )
    }
}

/** The day from midnight to midnight, each session in the colour of the notebook it mostly went to. */
@Composable
private fun DayLine(h: FocusHistory, day: LocalDate, names: FocusStats.Names, colors: BookColors) {
    val zone = ZoneId.systemDefault()
    val blocks = remember(h, day) { FocusCharts.clock(h, day, zone) }
    if (blocks.isEmpty()) return
    val track = Oi.colors.field
    Column(Modifier.padding(vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.fillMaxWidth().height(28.dp).semantics { contentDescription = "Sessions of the day on a line from midnight to midnight" }) {
            drawRoundRect(track, cornerRadius = CornerRadius(8.dp.toPx()))
            blocks.forEach { b ->
                val x = size.width * b.from / 1440f
                val w = (size.width * (b.to - b.from) / 1440f).coerceAtLeast(3.dp.toPx())
                drawRoundRect(colors.book(FocusCharts.mainBook(b.session)), Offset(minOf(x, size.width - w), 0f), Size(w, size.height), CornerRadius(3.dp.toPx()))
            }
        }
        ClockLabels { names.time(day.atStartOfDay(zone).plusHours(it.toLong()).toInstant().toEpochMilli()) }
    }
}

// ---- Week or month ---------------------------------------------------------------------------------

@Composable
private fun RangeCard(
    h: FocusHistory, day: LocalDate, today: LocalDate, first: DayOfWeek, byMonth: Boolean, goal: Int, names: FocusStats.Names,
    colors: BookColors, grow: () -> Float, onByMonth: (Boolean) -> Unit, onDay: (LocalDate) -> Unit,
) {
    val c = Oi.colors
    val days = if (byMonth) FocusStats.month(day) else FocusStats.week(day, first)
    val title = if (byMonth) FocusStats.monthName(day) else FocusStats.range(days)
    val total = FocusStats.total(h, days)
    val what = if (byMonth) "month" else "week"
    fun move(n: Long) = onDay(if (byMonth) day.plusMonths(n) else day.plusWeeks(n))
    StatCard {
        SettingsSegmented(listOf("Week", "Month"), if (byMonth) 1 else 0, 13f) { onByMonth(it == 1) }
        MonthArrows(title, { move(-1) }, { move(1) }, days.last() < today, what) {
            if (total.minutes > 0) CopyShare("this $what") { FocusStats.rangeText(h, days, title, names) }
        }
        val some = days.any { it == day } && FocusStats.total(h, day).minutes > 0
        Text(
            "${FocusStats.span(total.minutes)} · ${FocusStats.sessions(total.sessions)}" + if (some) "   (${FocusStats.short(day)}: ${FocusStats.span(FocusStats.total(h, day).minutes)})" else "",
            style = aiText(13f), color = c.textMuted,
        )
        Box(contentAlignment = Alignment.Center) {
            BarChart(days.map { Bar(it, FocusStats.total(h, it).minutes, FocusCharts.parts(h, listOf(it), colors.numberOf)) }, day, today, goal, byMonth, colors, grow, onDay)
            if (total.minutes == 0) Text(
                if (today in days) "Start the focus timer and this $what fills up" else "No focus time in this $what",
                style = aiText(14f, FontWeight.Medium), color = c.textMuted, modifier = Modifier.clip(CircleShape).background(c.card).padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
        Breakdown("By notebook", rows(h, days, names, colors))
        val tasks = FocusStats.tasks(h, days).mapNotNull { (id, m) -> names.task(id)?.let { Part(it, m * 60, c.primary) } }
        Breakdown("By task", tasks)
    }
}

private class Part(val name: String, val seconds: Int, val color: Color)

/** Seconds per notebook name; the locked and the deleted ones each share one row, older totals come last. */
private fun rows(h: FocusHistory, days: List<LocalDate>, names: FocusStats.Names, colors: BookColors): List<Part> {
    val shared = setOf("Locked notebook", "Deleted notebook")
    val named = FocusStats.books(h, days).map { (id, s) -> Triple(id, id?.let(names.book) ?: "No notebook", s) }
    val list = named.groupBy { (id, name, _) -> if (name in shared) name else id }.values
        .map { l -> Part(l.first().second, l.sumOf { it.third }, colors.book(l.first().first)) }.sortedByDescending { it.seconds }
    val old = FocusStats.oldMinutes(h, days)
    return if (old > 0) list + Part(FocusStats.OLD, old * 60, colors.none) else list
}

/** One day of the chart; [parts] = seconds per colour number. */
private class Bar(val day: LocalDate, val minutes: Int, val parts: List<Pair<Int?, Int>>)

@Composable
private fun BarChart(bars: List<Bar>, picked: LocalDate, today: LocalDate, goal: Int, byMonth: Boolean, colors: BookColors, grow: () -> Float, onDay: (LocalDate) -> Unit) {
    val c = Oi.colors
    val max = maxOf(bars.maxOf { it.minutes }, goal, 20)
    val step = FocusStats.step(max)
    val lines = (max + step - 1) / step
    val top = lines * step
    val height = 170.dp
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // The names of the lines, each centred on its line.
        Box(Modifier.width(46.dp).height(height + 14.dp)) {
            for (i in 0..lines) Text(
                lineName(i * step),
                style = aiText(11f, lineHeight = 14f), color = c.textMuted, maxLines = 1, textAlign = TextAlign.End,
                modifier = Modifier.fillMaxWidth().offset(y = height * (1f - i / lines.toFloat())),
            )
        }
        Column(Modifier.weight(1f).padding(top = 7.dp)) {
            Box(Modifier.fillMaxWidth().height(height)) {
                Canvas(Modifier.fillMaxSize()) {
                    for (i in 0..lines) (size.height * (1f - i / lines.toFloat())).let { y -> drawLine(c.outline, Offset(0f, y), Offset(size.width, y), 1.dp.toPx()) }
                }
                Row(Modifier.fillMaxSize()) {
                    bars.forEach { bar ->
                        val d = bar.day
                        val m = bar.minutes
                        Box(
                            Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp))
                                .then(if (d == picked) Modifier.background(c.field.copy(alpha = 0.7f)) else Modifier)
                                .clickable(remember { MutableInteractionSource() }, null, enabled = d <= today) { onDay(d) }
                                .semantics { contentDescription = "${FocusStats.long(d)}, ${FocusStats.span(m)}"; selected = d == picked },
                            contentAlignment = Alignment.BottomCenter,
                        ) {
                            val across = Modifier.fillMaxWidth(if (byMonth) 0.72f else 0.5f).widthIn(max = 36.dp)
                            val round = RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)
                            if (m == 0) Box(across.height(4.dp).clip(round).background(c.outline))
                            else Column(
                                across.fillMaxHeight((m / top.toFloat()).coerceAtLeast(0.015f))
                                    .graphicsLayer { scaleY = grow(); transformOrigin = TransformOrigin(0.5f, 1f) }.clip(round),
                                verticalArrangement = Arrangement.spacedBy(if (byMonth) 1.dp else 2.dp),
                            ) {
                                // The first colour at the bottom, the grey rest on top.
                                bar.parts.reversed().forEach { (n, s) -> Box(Modifier.fillMaxWidth().weight(s.coerceAtLeast(1).toFloat()).background(colors.of(n))) }
                            }
                        }
                    }
                }
                if (goal > 0) {
                    Canvas(Modifier.fillMaxSize()) {
                        val y = size.height * (1f - goal / top.toFloat())
                        drawLine(c.text, Offset(0f, y), Offset(size.width, y), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx())))
                    }
                }
            }
            Row(Modifier.padding(top = 6.dp)) {
                bars.forEach { bar ->
                    val d = bar.day
                    val n = d.dayOfMonth
                    val label = if (!byMonth) d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH) else if (n == 1 || n % 5 == 0) "$n" else ""
                    Text(
                        label, style = aiText(11.5f, if (d == picked) FontWeight.Bold else FontWeight.Normal), color = if (d == picked) c.text else c.textMuted,
                        textAlign = TextAlign.Center, maxLines = 1, softWrap = false, overflow = TextOverflow.Visible, modifier = Modifier.weight(1f),
                    )
                }
            }
            if (goal > 0) Text("Dashed line: your goal of ${FocusStats.span(goal)}", style = aiText(12f), color = c.textMuted, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

/** "0", "45 min", "1 h", "1.5 h", "2:15 h". */
private fun lineName(m: Int) = when {
    m == 0 -> "0"
    m < 60 -> "$m min"
    m % 60 == 0 -> "${m / 60} h"
    m % 30 == 0 -> "${m / 60}.5 h"
    else -> "%d:%02d h".format(m / 60, m % 60)
}

@Composable
private fun Breakdown(title: String, rows: List<Part>) {
    if (rows.isEmpty()) return
    val c = Oi.colors
    var all by remember { mutableStateOf(false) }
    val most = rows.maxOf { it.seconds }.coerceAtLeast(1)
    val spans = FocusStats.spans(rows.map { it.name to it.seconds })
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = aiText(13f, FontWeight.SemiBold), color = c.text)
        (if (all || rows.size <= 7) rows else rows.take(6)).forEachIndexed { i, row ->
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    Box(Modifier.size(11.dp).clip(RoundedCornerShape(3.5.dp)).background(row.color))
                    Text(row.name, style = aiText(13.5f), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(spans[i].second, style = aiText(13f, FontWeight.Medium), color = c.textMuted)
                }
                Box(Modifier.fillMaxWidth().height(9.dp).clip(CircleShape).background(c.field)) {
                    Box(Modifier.fillMaxWidth(row.seconds / most.toFloat()).fillMaxHeight().clip(CircleShape).background(row.color))
                }
            }
        }
        if (rows.size > 7) OiButton(if (all) "Show less" else "Show ${rows.size - 6} more", { all = !all }, kind = OiButtonKind.Text)
    }
}

// ---- Goal ------------------------------------------------------------------------------------------

@Composable
private fun GoalCard(goal: Int, today: Int, onGoal: (Int) -> Unit) {
    val c = Oi.colors
    SettingsGroup {
        SettingsSwitchRow("Daily goal", "Days that reach it get a tick in the calendar", goal > 0, { onGoal(if (it) 60 else 0) })
        if (goal > 0) {
            SettingsInsetRule()
            SettingsSliderRow("Focus per day", FocusStats.span(goal), goal, 15..480, step = 15, onChange = onGoal)
            Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    if (today >= goal) "Reached today: ${FocusStats.span(today)}" else "Today: ${FocusStats.span(today)} of ${FocusStats.span(goal)}",
                    style = aiText(13f), color = c.textMuted,
                )
                Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(c.field)) {
                    Box(Modifier.fillMaxWidth((today / goal.toFloat()).coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(c.primary))
                }
            }
        }
    }
}

@Composable
private fun GoalDialog(onDismiss: () -> Unit, onGoal: (Int) -> Unit) {
    var goal by rememberSaveable { mutableIntStateOf(60) }
    OiDialog(onDismiss) {
        OiDialogTitle("Daily goal")
        SettingsGroup { SettingsSliderRow("Focus per day", FocusStats.span(goal), goal, 15..480, step = 15) { goal = it } }
        OiDialogActions {
            OiButton("Cancel", onDismiss, kind = OiButtonKind.Text)
            OiButton("Set goal", { onGoal(goal) })
        }
    }
}

// ---- Add time --------------------------------------------------------------------------------------

@Composable
private fun AddTimeDialog(start: LocalDate, today: LocalDate, onDismiss: () -> Unit, onAdd: (LocalDate, Int, String?) -> Unit) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val c = Oi.colors
    val library by app.library.state.collectAsState()
    val unlocked by app.lock.unlocked.collectAsState()
    // Locked notebooks can't be picked while they're locked; side notes count for their notebook.
    val books = remember(library, unlocked) {
        library.notebooks.filter { it.notesOf == null && (unlocked || !library.isLocked(it.id)) }.sortedByDescending { it.modifiedAt }
    }
    var dayText by rememberSaveable { mutableStateOf(start.toString()) }
    val day = LocalDate.parse(dayText)
    var minutes by rememberSaveable { mutableIntStateOf(30) }
    var book by rememberSaveable { mutableStateOf<String?>(null) }
    OiDialog(onDismiss) {
        OiDialogTitle("Add time")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OiIconButton(Sym.ChevronLeft, "Day before", { dayText = day.minusDays(1).toString() }, size = 44.dp)
            Text(
                when (day) { today -> "Today"; today.minusDays(1) -> "Yesterday"; else -> FocusStats.long(day) },
                style = OiType.LabelStrong, color = c.text, textAlign = TextAlign.Center, modifier = Modifier.weight(1f),
            )
            OiIconButton(Sym.ChevronRight, "Day after", { dayText = day.plusDays(1).toString() }, size = 44.dp, enabled = day < today)
        }
        SettingsGroup { SettingsSliderRow("Focus time", FocusStats.span(minutes), minutes, 5..300, step = 5) { minutes = it } }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 220.dp).clip(RoundedCornerShape(16.dp)).background(c.field).padding(6.dp)) {
            item { OiMenuRow("No notebook", book == null, { book = null }) { SymIcon(Sym.Timer, size = 18.dp, tint = it) } }
            items(books, key = { it.id }) { n ->
                OiMenuRow(n.title, book == n.id, { book = n.id }) { SymIcon(Sym.MenuBook, size = 18.dp, tint = it) }
            }
        }
        OiDialogActions {
            OiButton("Cancel", onDismiss, kind = OiButtonKind.Text)
            OiButton("Add", { onAdd(day, minutes, book) })
        }
    }
}
