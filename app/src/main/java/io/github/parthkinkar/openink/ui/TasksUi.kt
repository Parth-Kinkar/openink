package io.github.parthkinkar.openink.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.model.TaskItem
import io.github.parthkinkar.openink.model.TaskLink
import io.github.parthkinkar.openink.model.TaskList
import io.github.parthkinkar.openink.model.TaskRepeat
import io.github.parthkinkar.openink.storage.TaskStore
import io.github.parthkinkar.openink.tasks.TaskFormat
import io.github.parthkinkar.openink.tasks.TaskReminders
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

// ---- Jumping from a task to its page ---------------------------------------------------------

/** A task's page to show when its notebook opens (set by the Tasks page, taken by the editor). */
object TaskJump {
    var pending: TaskLink? = null
    /** The Tasks page to show next (a view, e.g. from Home's "See all" or a reminder) and a task to open there. */
    var openPage by mutableStateOf<String?>(null)
    var openTask: String? = null
    fun take(notebookId: String): TaskLink? = pending?.takeIf { it.notebookId == notebookId }?.also { pending = null }
}

// ---- Which tasks a view shows ----------------------------------------------------------------

/** The Tasks page's places: smart lists, or one of the user's lists ("list:<id>"). */
internal object TaskViews {
    const val INBOX = "inbox"
    const val TODAY = "today"
    const val UPCOMING = "upcoming"
    const val COMPLETED = "completed"
    fun list(id: String) = "list:$id"
    fun listId(view: String) = view.removePrefix("list:").takeIf { view.startsWith("list:") }

    fun title(view: String, s: TaskStore.State) = when (view) {
        INBOX -> "Inbox"; TODAY -> "Today"; UPCOMING -> "Upcoming"; COMPLETED -> "Completed"
        else -> s.list(listId(view))?.name ?: "List"
    }

    /** Open tasks in this view (in order), and its finished ones (newest first). */
    fun tasks(view: String, s: TaskStore.State, today: LocalDate = LocalDate.now()): Pair<List<TaskItem>, List<TaskItem>> {
        val t = today.toEpochDay()
        val byPos = compareBy<TaskItem>({ it.position }, { it.createdAt })
        val byDue = compareBy<TaskItem>({ it.dueDay ?: Long.MAX_VALUE }, { it.dueMinute ?: Int.MAX_VALUE }, { it.position })
        val finished = s.tasks.filter { it.done }.sortedByDescending { it.doneAt }
        return when (view) {
            INBOX -> s.open.filter { it.listId == null }.sortedWith(byPos) to finished.filter { it.listId == null }
            TODAY -> s.open.filter { it.dueDay != null && it.dueDay <= t }.sortedWith(byDue) to
                finished.filter { LocalDate.ofInstant(java.time.Instant.ofEpochMilli(it.doneAt), java.time.ZoneId.systemDefault()) == today }
            UPCOMING -> s.open.filter { it.dueDay != null && it.dueDay > t }.sortedWith(byDue) to emptyList()
            COMPLETED -> emptyList<TaskItem>() to finished
            else -> { val id = listId(view); s.open.filter { it.listId == id }.sortedWith(byPos) to finished.filter { it.listId == id } }
        }
    }

    fun count(view: String, s: TaskStore.State) = if (view == COMPLETED) s.tasks.count { it.done } else tasks(view, s).first.size
}

// ---- Small pieces ----------------------------------------------------------------------------

/** The round tick of a task: empty ring, or filled with a check. */
@Composable
internal fun TaskCircle(done: Boolean, onClick: () -> Unit, size: Dp = 26.dp, enabled: Boolean = true) {
    val c = Oi.colors
    Box(
        Modifier.size(size + 14.dp).clip(CircleShape).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (done) Box(Modifier.size(size).clip(CircleShape).background(c.primary), contentAlignment = Alignment.Center) {
            SymIcon(Sym.Check, size = size * 0.7f, tint = c.onPrimary)
        } else Box(Modifier.size(size).border(2.dp, c.textFaint, CircleShape))
    }
}

/** "Physics notes · p. 12" pill: tap opens the page. */
@Composable
internal fun TaskLinkPill(label: String, onClick: () -> Unit) {
    val c = Oi.colors
    Row(
        Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).background(c.primarySoft).clickable(onClick = onClick).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SymIcon(Sym.Description, size = 16.dp, tint = c.onPrimarySoft)
        Text(label, style = OiType.Button.copy(fontSize = OiType.Count.fontSize), color = c.onPrimarySoft, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun MetaItem(sym: String?, text: String, color: Color, dot: Color? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (sym != null) SymIcon(sym, size = 15.dp, tint = color)
        if (dot != null) Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
        Text(text, style = OiType.Meta.copy(fontSize = OiType.Count.fontSize), color = color, maxLines = 1)
    }
}

/** Due date, repeat, subtasks and (outside its own list) the list, under a task's title. */
@Composable
internal fun TaskMetaLine(task: TaskItem, list: TaskList?, showList: Boolean, extra: String? = null, focusCount: Int = 0) {
    val c = Oi.colors
    val today = LocalDate.now()
    val due = TaskFormat.due(task, today)
    val dueColor = when {
        task.done -> c.textFaint
        task.overdue(today) -> c.danger
        task.dueDay != null && task.dueDay <= today.toEpochDay() + 0 -> c.primary
        else -> c.textMuted
    }
    val items = mutableListOf<@Composable () -> Unit>()
    if (due != null) items += { MetaItem(Sym.CalendarToday, due, dueColor) }
    if (task.repeat != TaskRepeat.NONE) items += { MetaItem(Sym.Repeat, task.repeat.label, c.textMuted) }
    if (task.subtasks.isNotEmpty()) items += { MetaItem(Sym.Checklist, "${task.subtasks.count { it.done }}/${task.subtasks.size}", c.textMuted) }
    if (showList && list != null) items += { MetaItem(null, list.name, c.textMuted, dot = Color(list.colorArgb)) }
    if (extra != null) items += { MetaItem(null, extra, c.textMuted) }
    if (focusCount > 0) items += { TaskFocusCountBadge(focusCount) }
    if (items.isEmpty()) return
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) { items.forEach { it() } }
}

/** One task: tick, title, meta line, page pill and ⋮ menu. */
@Composable
internal fun TaskRow(
    task: TaskItem,
    list: TaskList?,
    showList: Boolean,
    linkLabel: String?,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
    onLink: () -> Unit,
    menu: (@Composable (close: () -> Unit) -> Unit)? = null,
    compact: Boolean = false,
    dragHandle: Boolean = false,
    focusCount: Int = LocalFocusCounts.current[task.id] ?: 0,
    modifier: Modifier = Modifier,
) {
    val c = Oi.colors
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        modifier.fillMaxWidth().heightIn(min = if (compact) 64.dp else 72.dp).clickable(onClick = onOpen)
            .padding(start = if (dragHandle) 4.dp else 8.dp, end = if (menu != null) 4.dp else 14.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (dragHandle) SymIcon(Sym.DragIndicator, size = 18.dp, tint = c.textFaint)
        TaskCircle(task.done, onToggle)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                task.title.ifEmpty { "Untitled task" },
                style = OiType.Label.copy(fontSize = if (compact) OiType.Label.fontSize else OiType.Label.fontSize * 1.07f, textDecoration = if (task.done) TextDecoration.LineThrough else null),
                color = if (task.done) c.textFaint else c.text, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            TaskMetaLine(task, list, showList, focusCount = focusCount)
        }
        if (linkLabel != null) Box(Modifier.padding(start = 8.dp)) { TaskLinkPill(linkLabel, onLink) }
        if (menu != null) Box {
            OiIconButton(Sym.MoreVert, "Task menu", { menuOpen = true }, size = 40.dp, background = Color.Transparent)
            OiMenu(menuOpen, { menuOpen = false }, width = 220.dp) { menu { menuOpen = false } }
        }
    }
}

/** A row that swipes left to delete (with a red Delete strip behind it). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SwipeToDelete(key: Any, onDelete: () -> Unit, content: @Composable () -> Unit) {
    val c = Oi.colors
    // Keyed by the task, so a swiped-away row's state never carries over to the row that moves up.
    key(key) {
        val state = rememberSwipeToDismissBoxState(confirmValueChange = { v ->
            if (v == SwipeToDismissBoxValue.EndToStart) { onDelete(); true } else false
        })
        SwipeToDismissBox(
            state = state,
            enableDismissFromStartToEnd = false,
            backgroundContent = {
                Box(Modifier.fillMaxSize().background(OiAccent.DeleteRed), contentAlignment = Alignment.CenterEnd) {
                    Column(Modifier.padding(end = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        SymIcon(Sym.Delete, size = 20.dp, tint = Color.White)
                        Text("Delete", style = OiType.Meta.copy(fontWeight = FontWeight.SemiBold), color = Color.White)
                    }
                }
            },
        ) { Box(Modifier.background(c.card)) { content() } }
    }
}

/** "Task deleted · Undo" bar (5 s). */
@Composable
internal fun UndoBar(text: String, onUndo: () -> Unit, modifier: Modifier = Modifier) {
    val c = Oi.colors
    Row(
        modifier.width(420.dp).height(52.dp).shadow(16.dp, RoundedCornerShape(16.dp)).clip(RoundedCornerShape(16.dp)).background(c.field)
            .border(1.dp, c.outline, RoundedCornerShape(16.dp)).padding(start = 20.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = OiType.Label, color = c.text, modifier = Modifier.weight(1f))
        OiButton("Undo", onUndo, kind = OiButtonKind.Text)
    }
}

/** Remembers a deleted task for 5 s, so it can be put back. */
internal class TaskUndo {
    var task by mutableStateOf<TaskItem?>(null)
    private var job: Job? = null
    fun deleted(t: TaskItem, scope: kotlinx.coroutines.CoroutineScope) {
        task = t
        job?.cancel()
        job = scope.launch { delay(5000); task = null }
    }
}

// ---- Add a task -------------------------------------------------------------------------------

/** Quick due choices under the add field. */
private enum class QuickDue(val label: String) { TODAY("Today"), TOMORROW("Tomorrow"), NEXT_WEEK("Next week") }

private fun QuickDue.day(today: LocalDate = LocalDate.now()) = when (this) {
    QuickDue.TODAY -> today
    QuickDue.TOMORROW -> today.plusDays(1)
    QuickDue.NEXT_WEEK -> today.with(java.time.temporal.TemporalAdjusters.next(DayOfWeek.MONDAY))
}

/** A plain text field in our look (single line, placeholder, Done adds). */
@Composable
internal fun TaskTextField(
    value: String,
    onValue: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    onDone: (() -> Unit)? = null,
    singleLine: Boolean = true,
    style: androidx.compose.ui.text.TextStyle = OiType.Label,
    focus: FocusRequester = remember { FocusRequester() },
) {
    val c = Oi.colors
    Box(modifier, contentAlignment = Alignment.CenterStart) {
        if (value.isEmpty()) Text(placeholder, style = style, color = c.textFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
        BasicTextField(
            value = value, onValueChange = onValue, singleLine = singleLine,
            textStyle = style.copy(color = c.text), cursorBrush = SolidColor(c.primary),
            keyboardOptions = KeyboardOptions(imeAction = if (onDone != null) ImeAction.Done else ImeAction.Default, capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences),
            keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
    }
}

/** The "Add a task…" card: field, Add button, due chips and the list it goes into. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AddTaskCard(
    lists: List<TaskList>,
    /** The list new tasks go into (null = Inbox). */
    defaultListId: String?,
    /** The due day picked to start with (e.g. Today on the Today view). */
    defaultDue: LocalDate?,
    onAdd: (title: String, due: LocalDate?, minute: Int?, listId: String?) -> Unit,
    focus: FocusRequester = remember { FocusRequester() },
) {
    val c = Oi.colors
    var text by rememberSaveable { mutableStateOf("") }
    var due by remember(defaultDue) { mutableStateOf(defaultDue) }
    var minute by remember { mutableStateOf<Int?>(null) }
    var listId by remember(defaultListId) { mutableStateOf(defaultListId) }
    var picking by remember { mutableStateOf(false) }
    var listMenu by remember { mutableStateOf(false) }
    fun add() {
        if (text.isBlank()) return
        onAdd(text, due, minute, listId)
        text = ""; minute = null
    }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.card).border(1.dp, c.outline, RoundedCornerShape(20.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.padding(start = 4.dp).size(26.dp).border(2.dp, c.textFaint.copy(alpha = 0.6f), CircleShape))
            TaskTextField(text, { text = it }, "Add a task… (type or write with stylus)", Modifier.weight(1f).padding(start = 6.dp), onDone = ::add, focus = focus)
            OiButton("Add", ::add, enabled = text.isNotBlank())
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                QuickDue.entries.forEach { q ->
                    val on = due == q.day() && minute == null
                    DueChip(q.label, on, if (q == QuickDue.TODAY) Sym.CalendarToday else null) { due = if (on) null else q.day(); minute = null }
                }
                val custom = due != null && (QuickDue.entries.none { it.day() == due } || minute != null)
                DueChip(if (custom) dueText(due!!, minute) else "Pick date", custom, Sym.CalendarToday) { picking = true }
            }
            Box {
                val list = lists.firstOrNull { it.id == listId }
                Row(
                    Modifier.height(38.dp).clip(RoundedCornerShape(19.dp)).border(1.dp, c.outline, RoundedCornerShape(19.dp)).clickable { listMenu = true }.padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (list != null) Box(Modifier.size(9.dp).clip(CircleShape).background(Color(list.colorArgb))) else SymIcon(Sym.Inbox, size = 16.dp, tint = c.textMuted)
                    Text(list?.name ?: "Inbox", style = OiType.Label.copy(fontSize = OiType.Body.fontSize), color = c.text, maxLines = 1)
                    SymIcon(Sym.ExpandMore, size = 18.dp, tint = c.textMuted)
                }
                OiMenu(listMenu, { listMenu = false }, width = 220.dp) {
                    ListMenuItems(lists, listId) { listId = it; listMenu = false }
                }
            }
        }
    }
    if (picking) DuePickerDialog(due, minute, onDone = { d, m -> due = d; minute = m; picking = false }, onDismiss = { picking = false })
}

internal fun dueText(d: LocalDate, minute: Int?) = TaskFormat.day(d) + (minute?.let { " · " + TaskFormat.time(it) } ?: "")

@Composable
private fun DueChip(label: String, selected: Boolean, sym: String?, onClick: () -> Unit) {
    val c = Oi.colors
    Row(
        Modifier.height(38.dp).clip(RoundedCornerShape(19.dp)).background(if (selected) c.primarySoft else c.field).clickable(onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (sym != null) SymIcon(sym, size = 17.dp, tint = if (selected) c.onPrimarySoft else c.textMuted)
        Text(label, style = if (selected) OiType.Button.copy(fontSize = OiType.Body.fontSize) else OiType.Label.copy(fontSize = OiType.Body.fontSize), color = if (selected) c.onPrimarySoft else c.textMuted)
    }
}

/** Inbox + the user's lists, for "which list" menus. */
@Composable
internal fun ListMenuItems(lists: List<TaskList>, selected: String?, onPick: (String?) -> Unit) {
    OiMenuItem("Inbox", Sym.Inbox, { onPick(null) }, selected = selected == null)
    if (lists.isNotEmpty()) OiMenuDivider()
    lists.forEach { l -> OiMenuItem(l.name, Sym.Circle, { onPick(l.id) }, iconTint = Color(l.colorArgb), selected = selected == l.id) }
}

// ---- The Tasks page (library) ------------------------------------------------------------------

/** What the Tasks page asks the library screen to do. */
internal class TasksPageActions(
    val openLink: (TaskLink) -> Unit,
)

@Composable
internal fun TasksPage(wide: Boolean, pad: Dp, initialView: String, actions: TasksPageActions) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val store = app.tasks
    val s by store.state.collectAsState()
    val lib by app.library.state.collectAsState()
    val c = Oi.colors
    val scope = rememberCoroutineScope()
    var view by rememberSaveable { mutableStateOf(initialView) }
    LaunchedEffect(initialView) { view = initialView }
    // A list deleted (here or by sync) falls back to Inbox.
    if (TaskViews.listId(view) != null && s.list(TaskViews.listId(view)) == null) view = TaskViews.INBOX
    var query by rememberSaveable { mutableStateOf("") }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { TaskJump.openTask?.let { openId = it; TaskJump.openTask = null } }
    var newList by remember { mutableStateOf(false) }
    var editList by remember { mutableStateOf<TaskList?>(null) }
    var moveTask by remember { mutableStateOf<TaskItem?>(null) }
    val undo = remember { TaskUndo() }
    val askPermission = rememberNotificationAsk()
    val taskFocus = rememberTaskFocus()
    val lists = s.sortedLists
    BackHandler(enabled = query.isNotEmpty() || searchOpen) { query = ""; searchOpen = false }

    fun linkLabel(t: TaskItem) = t.link?.let { l -> lib.notebook(l.notebookId)?.let { TaskFormat.linkLabel(it.title, l) } }
    fun delete(t: TaskItem) { store.delete(t.id); undo.deleted(t, scope) }
    fun toggle(t: TaskItem) = store.setDone(t.id, !t.done)

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            // ---- Title bar ----------------------------------------------------------------
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(start = pad, end = pad, top = 22.dp, bottom = 18.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Tasks", style = OiType.ScreenTitle, color = c.text)
                    val open = s.open.size
                    if (open > 0) Text("$open", style = OiType.Section.copy(fontWeight = FontWeight.Medium), color = c.textFaint, modifier = Modifier.padding(bottom = 4.dp))
                }
                TasksSyncPill(compact = !wide)
                if (wide || searchOpen) {
                    OiSearchField(query, { query = it }, "Search tasks", Modifier.width(if (wide) 300.dp else 240.dp))
                } else {
                    OiIconButton(Sym.Search, "Search tasks", { searchOpen = true })
                }
            }
            Row(Modifier.weight(1f).padding(horizontal = pad), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                if (wide) ListsColumn(view, s, lists, onView = { view = it; query = "" }, onNewList = { newList = true }, onEditList = { editList = it })
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    if (!wide) ViewChips(view, s, lists, onView = { view = it; query = "" }, onNewList = { newList = true }, onEditList = { editList = it })
                    val (open, finished) = if (query.isNotBlank()) {
                        val q = query.trim()
                        s.open.filter { it.title.contains(q, true) || it.notes.contains(q, true) }.sortedBy { it.position } to
                            s.tasks.filter { it.done && it.title.contains(q, true) }
                    } else TaskViews.tasks(view, s)
                    TaskListBody(
                        view = view, query = query.trim(), s = s, lists = lists, open = open, finished = finished,
                        linkLabel = ::linkLabel,
                        onAdd = { title, due, minute, listId ->
                            store.add(title, due?.toEpochDay(), minute, listId)
                            if (due != null) askPermission()
                        },
                        onToggle = ::toggle,
                        onOpen = { openId = it.id },
                        onLink = { t -> t.link?.let(actions.openLink) },
                        onDelete = ::delete,
                        onDuplicate = { store.duplicate(it.id) },
                        onMove = { moveTask = it },
                        onReorder = { store.reorder(it) },
                        onClearCompleted = { store.clearCompleted(it.map { t -> t.id }) },
                    )
                }
            }
        }
        undo.task?.let { t ->
            UndoBar("Task deleted", { store.restore(t); undo.task = null }, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 24.dp))
        }
        openId?.let { id ->
            val t = s.task(id)
            if (t == null) openId = null else TaskDetailSheet(
                task = t, lists = lists, wide = wide,
                linkLabel = linkLabel(t),
                onOpenLink = { t.link?.let { openId = null; actions.openLink(it) } },
                onDelete = { openId = null; delete(t) },
                onClose = { openId = null },
                onDueSet = { askPermission() },
                focusSessions = taskFocus?.sessions(t.id) ?: 0,
                focusMinutes = taskFocus?.minutes(t.id) ?: 0,
                onFocusOnThis = taskFocus?.let { h -> { h.focusOn(t.id) } },
            )
        }
    }
    if (newList) ListDialog(null, onDone = { name, color -> val l = store.addList(name, color); view = TaskViews.list(l.id); newList = false }, onDismiss = { newList = false })
    editList?.let { l ->
        ListDialog(l, onDone = { name, color -> store.updateList(l.id) { it.copy(name = name.trim(), colorArgb = color) }; editList = null },
            onDelete = { store.deleteList(l.id); editList = null }, onDismiss = { editList = null })
    }
    moveTask?.let { t ->
        OiDialog(onDismiss = { moveTask = null }, width = 360.dp, gap = 8.dp) {
            DlgTitle("Move to list", Sym.DriveFileMove)
            ListMenuItems(lists, t.listId) { id -> store.update(t.id) { it.copy(listId = id) }; moveTask = null }
        }
    }
}

/** "Synced with Google Drive · 2 min ago" (nothing while Drive sync is off). */
@Composable
private fun TasksSyncPill(compact: Boolean) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val st by app.sync.status.collectAsState()
    if (!st.enabled || st.lastSync <= 0) return
    val c = Oi.colors
    Row(
        Modifier.height(46.dp).clip(RoundedCornerShape(23.dp)).background(c.field).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SymIcon(if (st.running) Sym.CloudSync else Sym.CloudDone, size = 20.dp, tint = if (st.running) c.primary else OiAccent.SyncGreen)
        val text = when {
            st.running -> "Syncing…"
            compact -> "Synced · " + relativeTime(st.lastSync).replaceFirstChar { it.lowercase() }
            else -> "Synced with Google Drive · " + relativeTime(st.lastSync).replaceFirstChar { it.lowercase() }
        }
        Text(text, style = OiType.Label.copy(fontSize = OiType.Body.fontSize), color = c.textMuted, maxLines = 1)
    }
}

private val SmartViews = listOf(
    Triple(TaskViews.INBOX, "Inbox", Sym.Inbox),
    Triple(TaskViews.TODAY, "Today", Sym.CalendarToday),
    Triple(TaskViews.UPCOMING, "Upcoming", Sym.EventUpcoming),
    Triple(TaskViews.COMPLETED, "Completed", Sym.CheckCircle),
)

/** Landscape: smart lists and the user's lists in a card beside the tasks. */
@Composable
private fun ListsColumn(view: String, s: TaskStore.State, lists: List<TaskList>, onView: (String) -> Unit, onNewList: () -> Unit, onEditList: (TaskList) -> Unit) {
    val c = Oi.colors
    Column(
        Modifier.width(300.dp).clip(RoundedCornerShape(20.dp)).background(c.card).border(1.dp, c.outline, RoundedCornerShape(20.dp))
            .verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("SMART LISTS", style = OiType.Caps, color = c.textFaint, modifier = Modifier.padding(start = 14.dp, bottom = 6.dp))
        SmartViews.forEach { (id, label, sym) -> ListNavRow(label, TaskViews.count(id, s), view == id, onClick = { onView(id) }) { tint -> SymIcon(sym, tint = tint, filled = view == id) } }
        Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp).height(1.dp).background(c.outline))
        Text("LISTS", style = OiType.Caps, color = c.textFaint, modifier = Modifier.padding(start = 14.dp, bottom = 6.dp))
        lists.forEach { l ->
            val id = TaskViews.list(l.id)
            ListNavRow(l.name, TaskViews.count(id, s), view == id, onClick = { onView(id) }, onLongClick = { onEditList(l) }) {
                Box(Modifier.padding(horizontal = 6.dp).size(10.dp).clip(CircleShape).background(Color(l.colorArgb)))
            }
        }
        Row(
            Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onNewList).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SymIcon(Sym.Add, size = 20.dp, tint = c.primary)
            Text("New list", style = OiType.LabelStrong, color = c.primary)
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ListNavRow(label: String, count: Int, selected: Boolean, onClick: () -> Unit, onLongClick: (() -> Unit)? = null, icon: @Composable (Color) -> Unit) {
    val c = Oi.colors
    Row(
        Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(12.dp)).background(if (selected) c.primarySoft else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        icon(if (selected) c.onPrimarySoft else c.textMuted)
        Text(label, style = if (selected) OiType.LabelStrong else OiType.Label, color = if (selected) c.onPrimarySoft else c.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (count > 0) Text("$count", style = OiType.Count, color = if (selected) c.onPrimarySoft else c.textFaint)
    }
}

/** Portrait: the same places as a chip row. A long press on a list's chip edits it. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ViewChips(view: String, s: TaskStore.State, lists: List<TaskList>, onView: (String) -> Unit, onNewList: () -> Unit, onEditList: (TaskList) -> Unit) {
    val c = Oi.colors
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        @Composable
        fun chip(id: String, label: String, onLong: (() -> Unit)? = null, lead: @Composable (Color) -> Unit) {
            val on = view == id
            val n = TaskViews.count(id, s)
            Row(
                Modifier.height(40.dp).clip(RoundedCornerShape(20.dp)).background(if (on) c.primarySoft else Color.Transparent)
                    .then(if (on) Modifier else Modifier.border(1.dp, c.outline, RoundedCornerShape(20.dp)))
                    .combinedClickable(onClick = { onView(id) }, onLongClick = onLong).padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                lead(if (on) c.onPrimarySoft else c.textMuted)
                Text(if (n > 0 && id != TaskViews.COMPLETED) "$label ($n)" else label, style = if (on) OiType.LabelStrong else OiType.Label, color = if (on) c.onPrimarySoft else c.text, maxLines = 1)
            }
        }
        SmartViews.forEach { (id, label, sym) -> chip(id, label) { t -> SymIcon(sym, size = 18.dp, tint = t, filled = view == id) } }
        lists.forEach { l -> chip(TaskViews.list(l.id), l.name, onLong = { onEditList(l) }) { Box(Modifier.size(9.dp).clip(CircleShape).background(Color(l.colorArgb))) } }
        Row(
            Modifier.height(40.dp).clip(RoundedCornerShape(20.dp)).clickable(onClick = onNewList).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SymIcon(Sym.Add, size = 18.dp, tint = c.primary)
            Text("New list", style = OiType.LabelStrong, color = c.primary)
        }
    }
}

/** The add card, the open tasks (drag to reorder), and the collapsed Completed section. */
@Composable
private fun TaskListBody(
    view: String,
    query: String,
    s: TaskStore.State,
    lists: List<TaskList>,
    open: List<TaskItem>,
    finished: List<TaskItem>,
    linkLabel: (TaskItem) -> String?,
    onAdd: (String, LocalDate?, Int?, String?) -> Unit,
    onToggle: (TaskItem) -> Unit,
    onOpen: (TaskItem) -> Unit,
    onLink: (TaskItem) -> Unit,
    onDelete: (TaskItem) -> Unit,
    onDuplicate: (TaskItem) -> Unit,
    onMove: (TaskItem) -> Unit,
    onReorder: (List<String>) -> Unit,
    onClearCompleted: (List<TaskItem>) -> Unit,
) {
    val c = Oi.colors
    var showDone by rememberSaveable(view) { mutableStateOf(view == TaskViews.COMPLETED) }
    val addFocus = remember { FocusRequester() }
    val listId = TaskViews.listId(view)
    val reorderable = query.isEmpty() && (view == TaskViews.INBOX || listId != null)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (view != TaskViews.COMPLETED && query.isEmpty()) {
            AddTaskCard(
                lists = lists, defaultListId = listId,
                defaultDue = when (view) { TaskViews.TODAY -> LocalDate.now(); TaskViews.UPCOMING -> LocalDate.now().plusDays(1); else -> null },
                onAdd = onAdd, focus = addFocus,
            )
        }
        val title = if (query.isNotEmpty()) "Results" else TaskViews.title(view, s)
        if (open.isNotEmpty() || (view != TaskViews.COMPLETED && finished.isEmpty())) Row(Modifier.padding(start = 6.dp, top = 4.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = OiType.Section, color = c.text)
            if (open.isNotEmpty()) Text("${open.size} ${if (open.size == 1) "task" else "tasks"}", style = OiType.Body, color = c.textFaint)
        }
        val showList = listId == null
        if (open.isNotEmpty()) {
            TaskCard {
                ReorderableColumn(open, enabled = reorderable, onReorder = { onReorder(it.map { t -> t.id }) }) { t, dragging ->
                    SwipeToDelete(t.id, { onDelete(t) }) {
                        TaskRow(
                            t, s.list(t.listId), showList, linkLabel(t),
                            onToggle = { onToggle(t) }, onOpen = { onOpen(t) }, onLink = { onLink(t) },
                            menu = { close -> TaskMenu(close, { onMove(t) }, { onDuplicate(t) }, { onDelete(t) }) },
                            dragHandle = reorderable,
                            modifier = Modifier.padding(start = 8.dp).alpha(if (dragging) 0.9f else 1f),
                        )
                    }
                }
            }
        } else if (query.isNotEmpty()) {
            EmptyBlock(Sym.Search, c.field, c.textMuted, "No tasks match “$query”", "Try other words.", Modifier.fillMaxWidth())
        } else when {
            s.tasks.isEmpty() -> EmptyBlock(Sym.Checklist, c.primarySoft, c.onPrimarySoft, "No tasks yet",
                "Add one above, or circle handwriting in any notebook with the lasso → Make task.", Modifier.fillMaxWidth()) {
                OiButton("Add a task", { runCatching { addFocus.requestFocus() } }, sym = Sym.Add)
            }
            view == TaskViews.TODAY -> EmptyBlock(Sym.CheckCircle, OiAccent.SyncGreen.copy(alpha = 0.18f), OiAccent.SyncGreen, "All caught up for today",
                if (finished.isEmpty()) "Nothing is due today." else "${finished.size} completed ${if (finished.size == 1) "task" else "tasks"} today.", Modifier.fillMaxWidth())
            view == TaskViews.COMPLETED -> if (finished.isEmpty()) EmptyBlock(Sym.CheckCircle, c.field, c.textMuted, "Nothing completed yet", "Ticked tasks gather here.", Modifier.fillMaxWidth())
            else -> EmptyBlock(Sym.Inbox, c.field, c.textMuted, "Nothing in ${TaskViews.title(view, s)}", "Tasks added to this list will appear here.", Modifier.fillMaxWidth())
        }
        if (finished.isNotEmpty() && query.isEmpty()) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.card).border(1.dp, c.outline, RoundedCornerShape(20.dp)),
            ) {
                Row(
                    Modifier.fillMaxWidth().height(60.dp).clickable { showDone = !showDone }.padding(start = 18.dp, end = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SymIcon(if (showDone) Sym.ExpandMore else Sym.ChevronRight, size = 22.dp, tint = c.textMuted)
                    Text("Completed (${finished.size})", style = OiType.LabelStrong, color = c.textMuted, modifier = Modifier.weight(1f))
                    if (showDone) OiButton("Clear completed", { onClearCompleted(finished) }, kind = OiButtonKind.Text)
                }
                if (showDone) finished.forEach { t ->
                    SwipeToDelete(t.id, { onDelete(t) }) {
                        TaskRow(t, s.list(t.listId), showList, linkLabel(t), onToggle = { onToggle(t) }, onOpen = { onOpen(t) }, onLink = { onLink(t) },
                            menu = { close -> TaskMenu(close, { onMove(t) }, { onDuplicate(t) }, { onDelete(t) }) }, modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
        }
    }
}

@Composable
internal fun TaskCard(content: @Composable ColumnScope.() -> Unit) {
    val c = Oi.colors
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.card).border(1.dp, c.outline, RoundedCornerShape(20.dp)), content = content)
}

@Composable
private fun TaskMenu(close: () -> Unit, onMove: () -> Unit, onDuplicate: () -> Unit, onDelete: () -> Unit) {
    OiMenuItem("Move to list", Sym.DriveFileMove, { close(); onMove() })
    OiMenuItem("Duplicate", Sym.ContentCopy, { close(); onDuplicate() })
    OiMenuDivider()
    OiMenuItem("Delete", Sym.Delete, { close(); onDelete() }, danger = true)
}

/**
 * Rows that can be dragged into a new order after a long press (lines between rows; the dragged
 * row follows the finger). [onReorder] gets the new order when the finger lifts.
 */
@Composable
internal fun ReorderableColumn(
    items: List<TaskItem>,
    enabled: Boolean,
    onReorder: (List<TaskItem>) -> Unit,
    row: @Composable (TaskItem, dragging: Boolean) -> Unit,
) {
    val c = Oi.colors
    val heights = remember { mutableStateMapOf<String, Int>() }
    var dragId by remember { mutableStateOf<String?>(null) }
    var dragY by remember { mutableFloatStateOf(0f) }
    val order = items.map { it.id }
    // Where the dragged row would land: count the rows whose middle is above its middle.
    fun target(): Int {
        val id = dragId ?: return -1
        val from = order.indexOf(id)
        var y = 0f
        for (i in 0 until from) y += heights[order[i]] ?: 0
        val mid = y + dragY + (heights[id] ?: 0) / 2f
        var acc = 0f
        var idx = 0
        for (oid in order) {
            if (oid == id) continue
            val h = heights[oid] ?: 0
            if (mid > acc + h / 2f) idx++ else break
            acc += h
        }
        return idx
    }
    Column {
        items.forEachIndexed { i, t ->
            val dragging = t.id == dragId
            if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(c.outline))
            Box(
                Modifier
                    .onGloballyPositioned { heights[t.id] = it.size.height }
                    .then(if (dragging) Modifier.zIndex(1f).offset { IntOffset(0, dragY.roundToInt()) }.shadow(12.dp, RoundedCornerShape(14.dp)) else Modifier)
                    .then(if (enabled) Modifier.pointerInput(t.id, order) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = { dragId = t.id; dragY = 0f },
                            onDrag = { change, amount -> change.consume(); dragY += amount.y },
                            onDragEnd = {
                                val to = target()
                                val from = order.indexOf(t.id)
                                if (to >= 0 && to != from) onReorder(items.toMutableList().apply { add(to, removeAt(from)) })
                                dragId = null; dragY = 0f
                            },
                            onDragCancel = { dragId = null; dragY = 0f },
                        )
                    } else Modifier),
            ) {
                Box(if (dragging) Modifier.border(1.5.dp, c.primary, RoundedCornerShape(14.dp)).clip(RoundedCornerShape(14.dp)) else Modifier) { row(t, dragging) }
            }
        }
    }
}

// ---- Task details -------------------------------------------------------------------------------

/** Side sheet (landscape) or bottom sheet (portrait) with everything about one task. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TaskDetailSheet(
    task: TaskItem,
    lists: List<TaskList>,
    wide: Boolean,
    linkLabel: String?,
    onOpenLink: () -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit,
    onDueSet: () -> Unit,
    focusSessions: Int = 0,
    focusMinutes: Int = 0,
    onFocusOnThis: (() -> Unit)? = null,
) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val store = app.tasks
    val c = Oi.colors
    val focus = LocalFocusManager.current
    // Title and notes are saved as you type, a moment after the last key.
    var title by remember(task.id) { mutableStateOf(task.title) }
    var notes by remember(task.id) { mutableStateOf(task.notes) }
    LaunchedEffect(title, notes) {
        delay(500)
        if (title.trim() != task.title || notes != task.notes) store.update(task.id) { it.copy(title = title.trim().ifEmpty { it.title }, notes = notes) }
    }
    fun closeSaving() {
        if (title.trim().isNotEmpty() && (title.trim() != task.title || notes != task.notes)) store.update(task.id) { it.copy(title = title.trim(), notes = notes) }
        focus.clearFocus()
        onClose()
    }
    BackHandler { closeSaving() }
    var picking by remember { mutableStateOf(false) }
    var listMenu by remember { mutableStateOf(false) }
    var newSub by remember(task.id) { mutableStateOf("") }

    Box(
        Modifier.fillMaxSize().background(c.scrim).clickable(remember { MutableInteractionSource() }, null) { closeSaving() },
        contentAlignment = if (wide) Alignment.CenterEnd else Alignment.BottomCenter,
    ) {
        val shape = if (wide) RoundedCornerShape(topStart = 26.dp, bottomStart = 26.dp) else RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
        Column(
            (if (wide) Modifier.width(460.dp).fillMaxHeight() else Modifier.fillMaxWidth().fillMaxHeight(0.86f))
                .shadow(24.dp, shape).clip(shape).background(c.card).border(1.dp, c.outline, shape)
                .clickable(remember { MutableInteractionSource() }, null) {}
                .imePadding(),
        ) {
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                TaskCircle(task.done, { store.setDone(task.id, !task.done) })
                Text("Task details", style = OiType.DialogTitle, color = c.text, modifier = Modifier.weight(1f).padding(start = 6.dp))
                OiIconButton(Sym.Close, "Close", ::closeSaving, size = 44.dp)
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(c.outline))
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FieldBox { TaskTextField(title, { title = it }, "Title", style = OiType.LabelStrong.copy(fontSize = OiType.Section.fontSize), singleLine = false) }
                SheetCaps("Notes")
                FieldBox(Modifier.heightIn(min = 110.dp), Alignment.TopStart) { TaskTextField(notes, { notes = it }, "Add notes", singleLine = false, style = OiType.Body.copy(fontSize = OiType.Label.fontSize)) }
                SheetCaps("Schedule")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val d = task.dueDate
                    if (d != null) {
                        Row(
                            Modifier.height(44.dp).clip(RoundedCornerShape(22.dp)).background(c.primarySoft).clickable { picking = true }.padding(start = 14.dp, end = 6.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            SymIcon(Sym.CalendarToday, size = 18.dp, tint = c.onPrimarySoft)
                            Text(dueText(d, task.dueMinute), style = OiType.LabelStrong, color = c.onPrimarySoft)
                            OiIconButton(Sym.Close, "Remove the date", { store.update(task.id) { it.copy(dueDay = null, dueMinute = null, repeat = TaskRepeat.NONE) } }, size = 32.dp, iconSize = 18.dp, background = Color.Transparent, tint = c.onPrimarySoft)
                        }
                    } else DueChip("Pick date", false, Sym.CalendarToday) { picking = true }
                    if (d != null && task.dueMinute == null) DueChip("Pick time", false, Sym.Schedule) { picking = true }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TaskRepeat.entries.forEach { r ->
                        val on = task.repeat == r
                        DueChip(r.label, on, if (on && r != TaskRepeat.NONE) Sym.Repeat else null) {
                            store.update(task.id) { it.copy(repeat = r, dueDay = it.dueDay ?: if (r != TaskRepeat.NONE) LocalDate.now().toEpochDay() else null) }
                        }
                    }
                }
                SheetCaps("List")
                Box {
                    val list = lists.firstOrNull { it.id == task.listId }
                    Row(
                        Modifier.height(46.dp).clip(RoundedCornerShape(23.dp)).background(c.field).clickable { listMenu = true }.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (list != null) Box(Modifier.size(10.dp).clip(CircleShape).background(Color(list.colorArgb))) else SymIcon(Sym.Inbox, size = 18.dp, tint = c.textMuted)
                        Text(list?.name ?: "Inbox", style = OiType.LabelStrong, color = c.text)
                        SymIcon(Sym.ExpandMore, size = 20.dp, tint = c.textMuted)
                    }
                    OiMenu(listMenu, { listMenu = false }, width = 240.dp) {
                        ListMenuItems(lists, task.listId) { id -> store.update(task.id) { it.copy(listId = id) }; listMenu = false }
                    }
                }
                SheetCaps(if (task.subtasks.isEmpty()) "Subtasks" else "Subtasks (${task.subtasks.count { it.done }}/${task.subtasks.size})")
                task.subtasks.forEach { sub ->
                    key(sub.id) {
                        var subText by remember(sub.id) { mutableStateOf(sub.title) }
                        LaunchedEffect(subText) { delay(500); if (subText.isNotBlank() && subText != sub.title) store.setSubtask(task.id, sub.id) { it.copy(title = subText.trim()) } }
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(14.dp)).background(c.field).padding(start = 4.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TaskCircle(sub.done, { store.setSubtask(task.id, sub.id) { it.copy(done = !it.done) } }, size = 22.dp)
                            TaskTextField(subText, { subText = it }, "Subtask", Modifier.weight(1f),
                                style = OiType.Label.copy(textDecoration = if (sub.done) TextDecoration.LineThrough else null))
                            OiIconButton(Sym.Close, "Remove subtask", { store.removeSubtask(task.id, sub.id) }, size = 36.dp, iconSize = 18.dp, background = Color.Transparent)
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(14.dp)).background(c.field).padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SymIcon(Sym.Add, size = 20.dp, tint = c.primary)
                    TaskTextField(newSub, { newSub = it }, "Add subtask", Modifier.weight(1f), onDone = {
                        if (newSub.isNotBlank()) { store.addSubtask(task.id, newSub); newSub = "" }
                    })
                }
                if (task.link != null && linkLabel != null) {
                    SheetCaps("Linked page")
                    Row(
                        Modifier.fillMaxWidth().height(60.dp).clip(RoundedCornerShape(16.dp)).background(c.field).padding(start = 16.dp, end = 10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        SymIcon(Sym.Description, size = 22.dp, tint = c.primary)
                        Text(linkLabel, style = OiType.Label, color = c.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(
                            Modifier.height(40.dp).clip(RoundedCornerShape(20.dp)).background(c.primarySoft).clickable { closeSaving(); onOpenLink() }.padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text("Open page", style = OiType.Button, color = c.onPrimarySoft)
                            SymIcon(Sym.ArrowForward, size = 18.dp, tint = c.onPrimarySoft)
                        }
                    }
                }
                if (onFocusOnThis != null) {
                    TaskDetailFocusSection(focusSessions, focusMinutes) {
                        closeSaving()
                        onFocusOnThis()
                    }
                }
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(c.outline))
            Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp), horizontalArrangement = Arrangement.End) {
                Row(
                    Modifier.height(48.dp).clip(RoundedCornerShape(24.dp)).background(c.field).clickable(onClick = onDelete).padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SymIcon(Sym.Delete, size = 20.dp, tint = c.danger)
                    Text("Delete task", style = OiType.Button, color = c.danger)
                }
            }
        }
    }
    if (picking) DuePickerDialog(task.dueDate, task.dueMinute, onDone = { d, m ->
        store.update(task.id) { it.copy(dueDay = d?.toEpochDay(), dueMinute = m.takeIf { d != null }, repeat = if (d == null) TaskRepeat.NONE else it.repeat) }
        picking = false
        if (d != null) onDueSet()
    }, onDismiss = { picking = false })
}

@Composable
private fun SheetCaps(text: String) {
    Text(text.uppercase(), style = OiType.Caps, color = Oi.colors.textFaint, modifier = Modifier.padding(top = 10.dp))
}

@Composable
private fun FieldBox(modifier: Modifier = Modifier, align: Alignment = Alignment.CenterStart, content: @Composable () -> Unit) {
    val c = Oi.colors
    Box(
        modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(16.dp)).background(c.field).border(1.dp, c.outline, RoundedCornerShape(16.dp)).padding(horizontal = 18.dp, vertical = 16.dp),
        contentAlignment = align,
    ) { content() }
}

// ---- Due date picker ------------------------------------------------------------------------------

/** "Pick due date": quick chips, a month calendar, an optional time; Clear removes the date. */
@Composable
internal fun DuePickerDialog(start: LocalDate?, startMinute: Int?, onDone: (LocalDate?, Int?) -> Unit, onDismiss: () -> Unit) {
    val c = Oi.colors
    val today = LocalDate.now()
    var day by remember { mutableStateOf(start ?: today) }
    var month by remember { mutableStateOf(YearMonth.from(start ?: today)) }
    var minute by remember { mutableStateOf(startMinute) }
    var timeOpen by remember { mutableStateOf(false) }
    OiDialog(onDismiss = onDismiss, width = 380.dp, gap = 14.dp) {
        Text("Pick due date", style = OiType.Section.copy(fontSize = OiType.Section.fontSize * 1.1f), color = c.text)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickDue.entries.forEach { q -> DueChip(q.label, day == q.day(), null) { day = q.day(); month = YearMonth.from(day) } }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OiIconButton(Sym.ChevronLeft, "Previous month", { month = month.minusMonths(1) }, size = 40.dp, background = Color.Transparent)
            Text(month.month.getDisplayName(TextStyle.FULL, Locale.getDefault()) + " " + month.year, style = OiType.LabelStrong.copy(fontSize = OiType.Section.fontSize * 0.95f), color = c.text,
                modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            OiIconButton(Sym.ChevronRight, "Next month", { month = month.plusMonths(1) }, size = 40.dp, background = Color.Transparent)
        }
        // Weeks start on Monday, like the design (and most of the world).
        Row(Modifier.fillMaxWidth()) {
            DayOfWeek.entries.forEach { d ->
                Text(d.getDisplayName(TextStyle.NARROW, Locale.getDefault()), style = OiType.Caps, color = c.textFaint, modifier = Modifier.weight(1f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
        val first = month.atDay(1)
        val gridStart = first.minusDays((first.dayOfWeek.value - 1).toLong())
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (week in 0 until 6) {
                val weekStart = gridStart.plusWeeks(week.toLong())
                if (week == 5 && weekStart.month != month.month) break
                Row(Modifier.fillMaxWidth()) {
                    for (i in 0 until 7) {
                        val d = weekStart.plusDays(i.toLong())
                        val inMonth = d.month == month.month
                        val on = d == day
                        Box(Modifier.weight(1f).height(40.dp), contentAlignment = Alignment.Center) {
                            Box(
                                Modifier.size(38.dp).clip(CircleShape)
                                    .background(if (on) c.primary else Color.Transparent)
                                    .then(if (d == today && !on) Modifier.border(1.dp, c.primary, CircleShape) else Modifier)
                                    .clickable { day = d; if (!inMonth) month = YearMonth.from(d) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("${d.dayOfMonth}", style = if (on) OiType.LabelStrong else OiType.Label,
                                    color = when { on -> c.onPrimary; inMonth -> c.text; else -> c.textFaint.copy(alpha = 0.5f) })
                            }
                        }
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(16.dp)).background(c.field).clickable { timeOpen = true }.padding(start = 16.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SymIcon(Sym.Schedule, size = 22.dp, tint = if (minute != null) c.primary else c.textMuted)
            Text(minute?.let { TaskFormat.time(it) } ?: "Add a time", style = OiType.Label, color = if (minute != null) c.text else c.textMuted, modifier = Modifier.weight(1f))
            if (minute != null) OiIconButton(Sym.Close, "Remove the time", { minute = null }, size = 40.dp, iconSize = 18.dp, background = Color.Transparent)
        }
        OiDialogActions(start = { OiButton("Clear", { onDone(null, null) }, kind = OiButtonKind.Text) }) {
            OiButton("Done", { onDone(day, minute) })
        }
    }
    if (timeOpen) TimeDialog(minute ?: 17 * 60, onDone = { minute = it; timeOpen = false }, onDismiss = { timeOpen = false })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(start: Int, onDone: (Int) -> Unit, onDismiss: () -> Unit) {
    val c = Oi.colors
    val state = rememberTimePickerState(start / 60, start % 60, is24Hour = TaskFormat.use24h)
    OiDialog(onDismiss = onDismiss, width = 360.dp, gap = 16.dp) {
        Text("Due time", style = OiType.Section, color = c.text)
        TimeInput(
            state, colors = TimePickerDefaults.colors(
                timeSelectorSelectedContainerColor = c.primarySoft, timeSelectorSelectedContentColor = c.onPrimarySoft,
                timeSelectorUnselectedContainerColor = c.field, timeSelectorUnselectedContentColor = c.text,
                periodSelectorSelectedContainerColor = c.primarySoft, periodSelectorSelectedContentColor = c.onPrimarySoft,
                periodSelectorUnselectedContentColor = c.textMuted, periodSelectorBorderColor = c.outline,
            ),
        )
        OiDialogActions {
            OiButton("Cancel", onDismiss, kind = OiButtonKind.Text)
            OiButton("Set", { onDone(state.hour * 60 + state.minute) })
        }
    }
}

// ---- New / edit list -------------------------------------------------------------------------------

@Composable
internal fun ListDialog(list: TaskList?, onDone: (String, Int) -> Unit, onDismiss: () -> Unit, onDelete: (() -> Unit)? = null) {
    val c = Oi.colors
    var name by remember { mutableStateOf(TextFieldValue(list?.name ?: "", TextRange((list?.name ?: "").length))) }
    var color by remember { mutableStateOf(list?.colorArgb ?: FolderColors[0].toArgb()) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    OiDialog(onDismiss = onDismiss, width = 440.dp, gap = 18.dp) {
        OiDialogTitle(if (list == null) "New list" else "Edit list")
        OiTextField(name, { name = it }, placeholder = "List name", focusRequester = focus, onDone = { if (name.text.isNotBlank()) onDone(name.text, color) })
        Text("COLOUR", style = OiType.Caps, color = c.textFaint)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FolderColors.forEach { col ->
                val on = col.toArgb() == color
                Box(
                    Modifier.size(40.dp).clip(CircleShape).then(if (on) Modifier.border(2.dp, col, CircleShape) else Modifier).clickable { color = col.toArgb() }.padding(if (on) 5.dp else 0.dp)
                        .clip(CircleShape).background(col),
                )
            }
        }
        OiDialogActions(start = onDelete?.let { { OiButton("Delete list", it, kind = OiButtonKind.Text) } }) {
            OiButton("Cancel", onDismiss, kind = OiButtonKind.Text)
            OiButton(if (list == null) "Create" else "Save", { onDone(name.text, color) }, enabled = name.text.isNotBlank())
        }
    }
}

// ---- Notification permission ------------------------------------------------------------------------

/**
 * Returns a function that asks for the notification permission (Android 13+) the first time a
 * task gets a due date, never at app start. Asked once; Android remembers a "no".
 */
@Composable
internal fun rememberNotificationAsk(): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    return remember(launcher) {
        {
            val prefs = context.getSharedPreferences("task_reminders_ui", android.content.Context.MODE_PRIVATE)
            if (android.os.Build.VERSION.SDK_INT >= 33 && !TaskReminders.allowed(context) && !prefs.getBoolean("asked", false)) {
                prefs.edit().putBoolean("asked", true).apply()
                launcher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}

// ---- Home: "Today" ---------------------------------------------------------------------------------

/** Home's "Today" section: up to five tasks due today or overdue; hidden when nothing is due. */
@Composable
internal fun HomeTodayTasks(onSeeAll: () -> Unit, onOpenLink: (TaskLink) -> Unit, onOpenTask: (TaskItem) -> Unit) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val s by app.tasks.state.collectAsState()
    val lib by app.library.state.collectAsState()
    val due = TaskViews.tasks(TaskViews.TODAY, s).first
    if (due.isEmpty()) return
    val c = Oi.colors
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        OiSectionHeader("Today", due.size, linkLabel = "See all", onLink = onSeeAll, modifier = Modifier.padding(top = 6.dp))
        TaskCard {
            due.take(5).forEachIndexed { i, t ->
                if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(c.outline))
                val today = LocalDate.now()
                val parts = buildList {
                    when {
                        t.overdue(today) && t.dueDate!!.isBefore(today) -> add(TaskFormat.day(t.dueDate!!) + " · Overdue")
                        t.dueMinute != null -> add(TaskFormat.time(t.dueMinute))
                        else -> add("Today")
                    }
                    t.link?.let { l -> lib.notebook(l.notebookId)?.let { add(TaskFormat.linkLabel(it.title, l)) } }
                }
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 68.dp).clickable { onOpenTask(t) }.padding(start = 10.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TaskCircle(false, { app.tasks.setDone(t.id, true) })
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(t.title, style = OiType.Label.copy(fontSize = OiType.Label.fontSize * 1.07f), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row {
                            parts.forEachIndexed { j, p ->
                                val overdue = j == 0 && t.overdue(today) && t.dueDate!!.isBefore(today)
                                if (j > 0) Text(" · ", style = OiType.Meta.copy(fontSize = OiType.Count.fontSize), color = c.textMuted)
                                Text(p, style = OiType.Meta.copy(fontSize = OiType.Count.fontSize, fontWeight = if (overdue) FontWeight.SemiBold else FontWeight.Normal),
                                    color = if (overdue) c.danger else c.textMuted, maxLines = 1)
                            }
                        }
                    }
                    t.link?.takeIf { lib.notebook(it.notebookId) != null }?.let { l ->
                        OiIconButton(Sym.Description, "Open page", { onOpenLink(l) }, size = 40.dp, iconSize = 20.dp)
                    }
                }
            }
        }
    }
}
