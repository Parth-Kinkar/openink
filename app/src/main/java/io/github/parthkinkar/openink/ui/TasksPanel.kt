package io.github.parthkinkar.openink.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.ai.ModelState
import io.github.parthkinkar.openink.ai.PlacedStroke
import io.github.parthkinkar.openink.model.TaskItem
import io.github.parthkinkar.openink.model.TaskLink
import io.github.parthkinkar.openink.tasks.TaskFormat
import kotlinx.coroutines.CancellationException
import java.time.LocalDate

/**
 * The editor's Tasks panel (right side, like the AI panel): this notebook's tasks or all of them,
 * an add field (new tasks link to the page on screen), and the page pill jumping to a task's page.
 */
@Composable
internal fun EditorTasksPanel(
    notebookId: String,
    notebookTitle: String,
    /** The page on screen (new tasks link to it); null on the infinite canvas. */
    currentRegion: () -> String?,
    regionNumber: (String) -> Int?,
    /** Show a task's page in this notebook. */
    onJump: (TaskLink) -> Unit,
    /** A task of another notebook: open that notebook at the task's page. */
    onOpenOther: (TaskLink) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val store = app.tasks
    val s by store.state.collectAsState()
    val lib by app.library.state.collectAsState()
    val c = Oi.colors
    val scope = rememberCoroutineScope()
    var all by rememberSaveable { mutableStateOf(false) }
    var text by rememberSaveable { mutableStateOf("") }
    var openId by remember { mutableStateOf<String?>(null) }
    var showDone by remember { mutableStateOf(false) }
    val undo = remember { TaskUndo() }
    val askPermission = rememberNotificationAsk()
    val taskFocus = rememberTaskFocus()
    BackHandler(onBack = onClose)

    val mine = s.tasks.filter { all || it.link?.notebookId == notebookId }
    val open = mine.filter { !it.done }.sortedWith(compareBy<TaskItem>({ it.dueDay ?: Long.MAX_VALUE }, { it.dueMinute ?: Int.MAX_VALUE }, { it.position }))
    val finished = mine.filter { it.done }.sortedByDescending { it.doneAt }

    fun add() {
        if (text.isBlank()) return
        val key = currentRegion()
        store.add(text, link = TaskLink(notebookId, key, null, key?.let(regionNumber) ?: 0))
        text = ""
    }
    fun pill(t: TaskItem): String? {
        val l = t.link ?: return null
        if (l.notebookId == notebookId) return TaskFormat.pageLabel(l)
        return lib.notebook(l.notebookId)?.let { TaskFormat.linkLabel(it.title, l) }
    }
    fun jump(t: TaskItem) {
        val l = t.link ?: return
        if (l.notebookId == notebookId) onJump(l) else onOpenOther(l)
    }

    Box(modifier) {
        Column(
            Modifier.width(400.dp).fillMaxHeight().shadow(20.dp, RoundedCornerShape(26.dp)).blockTouches().clip(RoundedCornerShape(26.dp)).background(c.card)
                .border(1.dp, c.outline, RoundedCornerShape(26.dp)),
        ) {
            Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 12.dp, top = 14.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(c.primarySoft), contentAlignment = Alignment.Center) {
                    SymIcon(Sym.Checklist, size = 22.dp, tint = c.onPrimarySoft)
                }
                Text("Tasks", style = OiType.Section.copy(fontSize = OiType.Section.fontSize * 1.1f), color = c.text)
                if (open.isNotEmpty()) Text("${open.size}", style = OiType.Count, color = c.textFaint)
                Spacer(Modifier.weight(1f))
                OiIconButton(Sym.Close, "Close", onClose, size = 40.dp)
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(c.outline))
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // This notebook / All tasks
                Row(Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(23.dp)).background(c.field).padding(4.dp)) {
                    listOf(false to "This notebook", true to "All tasks").forEach { (v, label) ->
                        Box(
                            Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(19.dp)).background(if (all == v) c.primarySoft else Color.Transparent).clickable { all = v },
                            contentAlignment = Alignment.Center,
                        ) { Text(label, style = if (all == v) OiType.LabelStrong else OiType.Label, color = if (all == v) c.onPrimarySoft else c.textMuted) }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(16.dp)).background(c.field).border(1.dp, c.outline, RoundedCornerShape(16.dp)).padding(start = 16.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TaskTextField(text, { text = it }, "Add a task for $notebookTitle…", Modifier.weight(1f), onDone = ::add)
                    Box(
                        Modifier.size(38.dp).clip(CircleShape).background(if (text.isNotBlank()) c.primary else c.outline).clickable(enabled = text.isNotBlank(), onClick = ::add),
                        contentAlignment = Alignment.Center,
                    ) { SymIcon(Sym.Add, size = 22.dp, tint = if (text.isNotBlank()) c.onPrimary else c.textFaint, contentDescription = "Add task") }
                }
                if (open.isEmpty()) {
                    Text(
                        if (all) "No open tasks." else "No tasks for this notebook yet. Add one above, or circle writing with the lasso → Make task.",
                        style = OiType.Body, color = c.textMuted, modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
                    )
                }
                open.forEach { t -> PanelTaskRow(t, s.list(t.listId), all, pill(t), { store.setDone(t.id, !t.done) }, { openId = t.id }, { jump(t) }) }
                if (finished.isNotEmpty()) {
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).border(1.dp, c.outline, RoundedCornerShape(16.dp))) {
                        Row(
                            Modifier.fillMaxWidth().height(52.dp).clickable { showDone = !showDone }.padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            SymIcon(if (showDone) Sym.ExpandMore else Sym.ChevronRight, size = 20.dp, tint = c.textMuted)
                            Text("Completed (${finished.size})", style = OiType.LabelStrong, color = c.textMuted)
                        }
                        if (showDone) finished.forEach { t ->
                            TaskRow(t, s.list(t.listId), all, pill(t), onToggle = { store.setDone(t.id, false) }, onOpen = { openId = t.id }, onLink = { jump(t) }, compact = true)
                        }
                    }
                }
            }
        }
        undo.task?.let { t ->
            UndoBar("Task deleted", { store.restore(t); undo.task = null }, Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp).width(360.dp))
        }
    }
    openId?.let { id ->
        val t = s.task(id)
        if (t == null) openId = null else TaskDetailSheet(
            task = t, lists = s.sortedLists, wide = true,
            linkLabel = t.link?.let { l -> lib.notebook(l.notebookId)?.let { TaskFormat.linkLabel(it.title, l) } },
            onOpenLink = { openId = null; jump(t) },
            onDelete = { openId = null; store.delete(t.id); undo.deleted(t, scope) },
            onClose = { openId = null },
            onDueSet = { askPermission() },
            focusSessions = taskFocus?.sessions(t.id) ?: 0,
            focusMinutes = taskFocus?.minutes(t.id) ?: 0,
            onFocusOnThis = taskFocus?.let { h -> { h.focusOn(t.id) } },
        )
    }
}

/** A compact task card for the panel. */
@Composable
private fun PanelTaskRow(t: TaskItem, list: io.github.parthkinkar.openink.model.TaskList?, showList: Boolean, pill: String?, onToggle: () -> Unit, onOpen: () -> Unit, onPill: () -> Unit) {
    val c = Oi.colors
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.card).border(1.dp, c.outline, RoundedCornerShape(16.dp))) {
        TaskRow(t, list, showList, pill, onToggle = onToggle, onOpen = onOpen, onLink = onPill, compact = true)
    }
}

/**
 * Lasso → Make task: the selected writing read as text (editable), a list and a due day.
 * [onAdd] makes the task and puts its tick beside the writing.
 */
@Composable
internal fun MakeTaskDialog(ink: List<PlacedStroke>, onAdd: (title: String, listId: String?, due: LocalDate?) -> Unit, onDismiss: () -> Unit) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val settings by app.settings.state.collectAsState()
    val ai by app.ai.state.collectAsState()
    val s by app.tasks.state.collectAsState()
    val c = Oi.colors
    var text by remember { mutableStateOf("") }
    var reading by remember { mutableStateOf(false) }
    var listId by remember { mutableStateOf<String?>(null) }
    var due by remember { mutableStateOf<LocalDate?>(null) }
    var listMenu by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val canRead = settings.handwritingOn && ai.handwriting == ModelState.READY && ink.isNotEmpty()
    LaunchedEffect(canRead) {
        if (!canRead) { runCatching { focus.requestFocus() }; return@LaunchedEffect }
        reading = true
        try {
            val read = app.ai.recognise(ink).lines().joinToString(" ").trim()
            if (text.isEmpty()) text = read
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
        reading = false
        runCatching { focus.requestFocus() }
    }
    OiDialog(onDismiss = onDismiss, width = 460.dp, gap = 14.dp) {
        Text("MAKE TASK", style = OiType.Caps, color = c.primary)
        Box(
            Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(14.dp)).background(c.field).border(1.5.dp, c.primary, RoundedCornerShape(14.dp)).padding(horizontal = 16.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            TaskTextField(text, { text = it }, if (reading) "Reading your writing…" else "What needs doing?", onDone = { if (text.isNotBlank()) onAdd(text, listId, due) }, focus = focus)
        }
        if (!settings.handwritingOn && ink.isNotEmpty()) {
            Text("Turn on handwriting recognition in Settings to fill this in from your writing.", style = OiType.Meta, color = c.textMuted)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box {
                val list = s.list(listId)
                Row(
                    Modifier.height(36.dp).clip(RoundedCornerShape(18.dp)).background(c.field).clickable { listMenu = true }.padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (list != null) Box(Modifier.size(8.dp).clip(CircleShape).background(Color(list.colorArgb))) else SymIcon(Sym.Inbox, size = 16.dp, tint = c.textMuted)
                    Text(list?.name ?: "Inbox", style = OiType.Label.copy(fontSize = OiType.Count.fontSize), color = c.text)
                    SymIcon(Sym.ExpandMore, size = 16.dp, tint = c.textMuted)
                }
                OiMenu(listMenu, { listMenu = false }, width = 220.dp) { ListMenuItems(s.sortedLists, listId) { listId = it; listMenu = false } }
            }
            listOf("Today" to LocalDate.now(), "Tomorrow" to LocalDate.now().plusDays(1)).forEach { (label, d) ->
                val on = due == d
                Box(
                    Modifier.height(36.dp).clip(RoundedCornerShape(18.dp)).background(if (on) c.primarySoft else c.field).clickable { due = if (on) null else d }.padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(label, style = OiType.Label.copy(fontSize = OiType.Count.fontSize, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium), color = if (on) c.onPrimarySoft else c.textMuted) }
            }
        }
        OiDialogActions {
            OiButton("Cancel", onDismiss, kind = OiButtonKind.Text)
            OiButton("Add", { onAdd(text, listId, due) }, enabled = text.isNotBlank())
        }
    }
}
