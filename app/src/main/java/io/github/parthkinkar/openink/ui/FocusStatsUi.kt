package io.github.parthkinkar.openink.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.text.format.DateFormat
import android.widget.Toast
import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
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
import io.github.parthkinkar.openink.focus.FocusHistory
import io.github.parthkinkar.openink.focus.FocusSession
import io.github.parthkinkar.openink.focus.FocusStats
import kotlinx.coroutines.delay
import java.time.DayOfWeek
import java.time.LocalDate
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
            DayCard(history, day, names, onDelete = { app.focus.deleteSession(it.id); deleted = it })
        }
        val range = @Composable {
            RangeCard(history, day, today, firstDay, byMonth, settings.goalMinutes, names, onByMonth = { byMonth = it }, onDay = ::pick)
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
            Tiles(history, today, firstDay, inOneRow = roomy)
            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) { calendar(); dayCard() }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) { range(); goal() }
            } else { calendar(); dayCard(); range(); goal() }
        }
        deleted?.let { s ->
            UndoBar(
                "Session deleted", { app.focus.restoreSession(s); deleted = null },
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 24.dp),
            )
        }
    }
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

// ---- Totals ----------------------------------------------------------------------------------------

@Composable
private fun Tiles(h: FocusHistory, today: LocalDate, first: DayOfWeek, inOneRow: Boolean) {
    val streak = FocusStats.streak(h, today)
    fun of(label: String, t: FocusStats.Total) = Triple(label, FocusStats.span(t.minutes), FocusStats.sessions(t.sessions))
    val tiles = listOf(
        of("Today", FocusStats.total(h, today)),
        of("This week", FocusStats.total(h, FocusStats.week(today, first))),
        of("This month", FocusStats.total(h, FocusStats.month(today))),
        of("Total", FocusStats.all(h)),
        Triple("Streak", if (streak == 1) "1 day" else "$streak days", if (streak == 0) "finish a session to start" else "in a row"),
    )
    val c = Oi.colors
    val shape = RoundedCornerShape(18.dp)
    tiles.chunked(if (inOneRow) 5 else 2).forEach { row ->
        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            row.forEach { (label, value, sub) ->
                Column(
                    Modifier.weight(1f).fillMaxHeight().clip(shape).background(c.card).border(1.dp, c.outline, shape).padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (label == "Streak") SymIcon(Sym.LocalFireDepartment, size = 16.dp, tint = if (streak > 0) c.primary else c.textFaint, filled = true)
                        Text(label, style = aiText(13f, FontWeight.Medium), color = c.textMuted)
                    }
                    Text(value, style = OiType.Section.copy(fontSize = 20.sp), color = c.text)
                    Text(sub, style = aiText(12.5f), color = c.textMuted)
                }
            }
        }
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
private fun DayCard(h: FocusHistory, day: LocalDate, names: FocusStats.Names, onDelete: (FocusSession) -> Unit) {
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
        sessions.forEach { s ->
            key(s.id) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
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

// ---- Week or month ---------------------------------------------------------------------------------

@Composable
private fun RangeCard(
    h: FocusHistory, day: LocalDate, today: LocalDate, first: DayOfWeek, byMonth: Boolean, goal: Int, names: FocusStats.Names,
    onByMonth: (Boolean) -> Unit, onDay: (LocalDate) -> Unit,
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
        BarChart(days.map { it to FocusStats.total(h, it).minutes }, day, today, goal, byMonth, onDay)
        Breakdown("By notebook", rows(h, days, names))
        val tasks = FocusStats.tasks(h, days).mapNotNull { (id, m) -> names.task(id)?.let { it to m * 60 } }
        Breakdown("By task", tasks)
    }
}

/** Seconds per notebook name; the locked and the deleted ones each share one row, older totals come last. */
private fun rows(h: FocusHistory, days: List<LocalDate>, names: FocusStats.Names): List<Pair<String, Int>> {
    val shared = setOf("Locked notebook", "Deleted notebook")
    val named = FocusStats.books(h, days).map { (id, s) -> Triple(id, id?.let(names.book) ?: "No notebook", s) }
    val list = named.groupBy { (id, name, _) -> if (name in shared) name else id }.values
        .map { l -> l.first().second to l.sumOf { it.third } }.sortedByDescending { it.second }
    val old = FocusStats.oldMinutes(h, days)
    return if (old > 0) list + (FocusStats.OLD to old * 60) else list
}

@Composable
private fun BarChart(bars: List<Pair<LocalDate, Int>>, picked: LocalDate, today: LocalDate, goal: Int, byMonth: Boolean, onDay: (LocalDate) -> Unit) {
    val c = Oi.colors
    val max = maxOf(bars.maxOf { it.second }, goal, 20)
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
                    bars.forEach { (d, m) ->
                        Box(
                            Modifier.weight(1f).fillMaxHeight()
                                .clickable(remember { MutableInteractionSource() }, null, enabled = d <= today) { onDay(d) }
                                .semantics { contentDescription = "${FocusStats.long(d)}, ${FocusStats.span(m)}"; selected = d == picked },
                            contentAlignment = Alignment.BottomCenter,
                        ) {
                            if (m > 0) Box(
                                Modifier.fillMaxWidth(if (byMonth) 0.72f else 0.5f).widthIn(max = 36.dp).fillMaxHeight((m / top.toFloat()).coerceAtLeast(0.015f))
                                    .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)).background(if (d == picked) c.primary else c.primary.copy(alpha = 0.5f)),
                            )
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
                bars.forEach { (d, _) ->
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
private fun Breakdown(title: String, rows: List<Pair<String, Int>>) {
    if (rows.isEmpty()) return
    val c = Oi.colors
    var all by remember { mutableStateOf(false) }
    val most = rows.maxOf { it.second }.coerceAtLeast(1)
    val spans = FocusStats.spans(rows)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = aiText(13f, FontWeight.SemiBold), color = c.text)
        (if (all || rows.size <= 7) rows else rows.take(6)).forEachIndexed { i, (name, seconds) ->
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(name, style = aiText(13.5f), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(spans[i].second, style = aiText(13f, FontWeight.Medium), color = c.textMuted)
                }
                Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(c.field)) {
                    Box(Modifier.fillMaxWidth(seconds / most.toFloat()).fillMaxHeight().clip(CircleShape).background(c.primary))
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
