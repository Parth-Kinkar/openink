package io.github.parthkinkar.openink.ui

import android.content.Context
import android.graphics.Bitmap
import android.widget.FrameLayout
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.canvas.Brushes
import io.github.parthkinkar.openink.canvas.InfiniteCanvasView
import io.github.parthkinkar.openink.canvas.InkSurfaceView
import io.github.parthkinkar.openink.canvas.PagedCanvasView
import io.github.parthkinkar.openink.canvas.SentNote
import io.github.parthkinkar.openink.model.LinkTarget
import io.github.parthkinkar.openink.model.PageSource
import io.github.parthkinkar.openink.storage.ViewStates
import io.github.parthkinkar.openink.model.newId
import io.github.parthkinkar.openink.model.assetFiles
import io.github.parthkinkar.openink.settings.AppSettings
import io.github.parthkinkar.openink.storage.DiskDispatcher
import io.github.parthkinkar.openink.storage.SplitStates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** One of the (at most two) notebooks on screen, once it's loaded. */
class OpenPane(
    val notebookId: String, val surface: InkSurfaceView, val save: () -> Unit, val editable: () -> Boolean,
    /** "Hide my notes", for a side with a PDF. */
    val notesHidden: () -> Boolean, val hideNotes: (Boolean) -> Unit,
) {
    val hasPdf get() = (surface as? PagedCanvasView)?.hasPdf() == true
}

/**
 * Side by side: the opened notebook ("first") and what's beside it ("second"): its side notes, or
 * any other notebook. Each is an [EditorScreen]; the one last touched is active and shows the bars.
 */
class SplitState(private val app: OpeninkApp, val firstId: String) {
    var split by mutableStateOf(app.splitStates.get(firstId))
        private set
    /** The side notes; they're listed in the library once something is written in them. */
    val notesId = app.library.state.value.notesOf(firstId)?.id ?: newId()

    val secondId: String?
        get() = if (!split.open) null
        else split.other?.takeIf { it != firstId && app.library.state.value.notebook(it) != null } ?: notesId
    val sideNotes get() = secondId == notesId

    var secondActive by mutableStateOf(false)
        private set
    var first by mutableStateOf<OpenPane?>(null)
        private set
    var second by mutableStateOf<OpenPane?>(null)
        private set

    /** The side with a PDF whose notes can be hidden. */
    val pdfSide get() = if (secondId == null) null else first?.takeIf { it.hasPdf } ?: second?.takeIf { it.hasPdf }

    fun update(change: (SplitStates.Split) -> SplitStates.Split) {
        split = change(split)
        app.splitStates.put(firstId, split)
        app.appScope.launch(DiskDispatcher) { app.splitStates.save() }
    }

    /** While the divider is dragged; [update] saves it. */
    fun resize(fraction: Float) { split = split.copy(fraction = SplitStates.clamp(fraction)) }

    fun close() {
        secondActive = false
        update { it.copy(open = false) }
    }

    /** Shows [id] beside the first notebook (null: its side notes). */
    fun showBeside(id: String?) {
        if (id == firstId) return
        update { it.copy(open = true, other = id?.takeIf { other -> other != notesId }) }
    }

    fun activate(second: Boolean) { if (secondId != null || !second) secondActive = second }

    /** A touch in a pane makes it the active one, unless it's a hand resting there while the pen is in the other. */
    fun touched(second: Boolean, stylus: Boolean) {
        if (secondActive == second) return
        val other = if (second) first else this.second
        if (!stylus && other?.surface?.penNear == true) return
        activate(second)
    }

    fun loaded(isSecond: Boolean, pane: OpenPane) {
        if (isSecond) second = pane else first = pane
        pane.surface.penElsewhere = { (if (isSecond) first else second)?.surface?.penNear == true }
        (second?.surface as? PagedCanvasView)?.onDraftGone = { follow(force = true) }
        follow(force = true)
        sendWaiting()
    }

    fun closed(isSecond: Boolean, surface: InkSurfaceView) {
        if (isSecond) { if (second?.surface === surface) second = null } else if (first?.surface === surface) first = null
    }

    // ---- Side notes follow the page ------------------------------------------------------------

    private var followed: String? = null
    private var holding = false

    /** A page's place in the first notebook, or -1. */
    private fun order(pageId: String) = (first?.surface?.regionNumber(pageId) ?: 0) - 1

    private fun sourceNow(): PageSource? {
        val paged = first?.surface as? PagedCanvasView ?: return null
        val i = paged.currentPageIndex()
        return paged.pageIdAt(i)?.let { PageSource(firstId, it, i + 1) }
    }

    /** The first notebook scrolled: shows the notes of its page (also when nothing is shown yet). */
    fun follow(force: Boolean = false) {
        val notes = second?.surface as? PagedCanvasView ?: return
        if (holding || first == null || !sideNotes || !split.linked && notes.pageCount() > 0) return
        val source = sourceNow()
        if (!force && source?.pageId == followed) return
        followed = source?.pageId
        if (force) renumber()
        notes.showNotesOf(source, ::order)
    }

    /** Pages of the first notebook were added, moved or deleted. */
    fun pagesChanged() {
        if (sideNotes) { renumber(); follow() }
    }

    private fun renumber() {
        val from = first?.surface as? PagedCanvasView ?: return
        (second?.surface as? PagedCanvasView)?.renumberSources(from::regionNumber)
    }

    fun setLinked(linked: Boolean) {
        update { it.copy(linked = linked) }
        if (linked) follow(force = true)
    }

    // ---- Links from one side to the other ------------------------------------------------------

    /** Shows a place of notebook [id] if it's open on the other side than [fromSecond]. */
    fun showElsewhere(fromSecond: Boolean, id: String, pageId: String?, pageIndex: Int?, spot: LinkTarget.Spot?): Boolean {
        val other = (if (fromSecond) first else second)?.takeIf { it.notebookId == id } ?: return false
        activate(!fromSecond)
        // The notes a link was tapped in stay, also when the place is near the next page.
        holding = true
        other.surface.jumping(always = true) { showPlace(other.surface, pageId, pageIndex, spot) }
        holding = false
        followed = sourceNow()?.pageId
        return true
    }

    // ---- Send to notes -------------------------------------------------------------------------

    /** Something on its way to the other side; [make] saves its pictures in that notebook. */
    class Sending(val fromSecond: Boolean, val from: PageSource, val y: Float?, val pageTopOffset: Float = 0f, val make: suspend (toNotebook: String) -> SentNote?)

    private val waiting = ArrayDeque<Sending>()

    fun send(sending: Sending) {
        if (!split.open) update { it.copy(open = true) }
        waiting += sending
        sendWaiting()
    }

    private fun sendWaiting() {
        while (waiting.isNotEmpty()) {
            val next = waiting.first()
            val to = (if (next.fromSecond) first else second) ?: return // sent once it's loaded
            waiting.removeFirst()
            if (!to.editable()) {
                Toast.makeText(app, "The notebook beside this one is view only", Toast.LENGTH_SHORT).show()
                continue
            }
            app.appScope.launch(Dispatchers.Main) {
                val note = runCatching { next.make(to.notebookId) }.getOrNull()
                if (note == null) { Toast.makeText(app, "Couldn't send that", Toast.LENGTH_SHORT).show(); return@launch }
                when (val s = to.surface) {
                    is PagedCanvasView -> s.addSent(note, next.from, next.y, next.pageTopOffset, sideNotes = !next.fromSecond && to.notebookId == notesId, order = ::order)
                    is InfiniteCanvasView -> s.addSent(note, next.from, next.y, next.pageTopOffset)
                }
            }
        }
    }

    /** Saves both sides (an export reads the files). */
    fun saveAll() { first?.save?.invoke(); second?.save?.invoke() }
}

/** Shows a place in an open notebook: how far down a page [spot] says, else the start of the page; on a canvas, the view [spot] says. */
internal fun showPlace(surface: InkSurfaceView, pageId: String?, pageIndex: Int?, spot: LinkTarget.Spot?) {
    val y = spot?.y
    val paged = surface as? PagedCanvasView
    val index = paged?.let { p -> pageId?.let { (p.regionNumber(it) ?: 0) - 1 } ?: pageIndex }
    when {
        paged == null && spot?.x != null -> surface.restoreView(ViewStates.ViewState(null, spot.x, spot.y, spot.zoom ?: 1f))
        paged == null -> pageId?.let { surface.showTaskPlace(it, null) }
        index == null -> {}
        index < 0 -> Toast.makeText(surface.context, "That page isn't in this notebook any more", Toast.LENGTH_SHORT).show()
        y != null -> {
            val pageTopOffset = paged.pageIdAt(index)?.let(paged::pageTopOffset) ?: 0f
            paged.showPlaceOnPage(index, io.github.parthkinkar.openink.model.resolvePageTargetY(y, pageTopOffset, spot?.pageTopOffset ?: 0f))
        }
        else -> paged.goToPage(index)
    }
}

/** What the lasso or a text selection sends, ready to be put in the notebook it goes to. */
internal suspend fun InkSurfaceView.SendJob.toNote(app: OpeninkApp, fromNotebook: String, toNotebook: String): SentNote {
    val job = this
    val draw = picture
    if (draw != null) {
        val bitmap: Bitmap = withContext(Dispatchers.Default) { draw(sendRenderer) }
        val saved = withContext(DiskDispatcher) { app.notebookStore.addPicture(toNotebook, bitmap) }
        bitmap.recycle()
        return SentNote.Picture(saved.name, job.width, job.height)
    }
    withContext(DiskDispatcher) {
        val target = app.notebookStore.assetsDir(toNotebook).apply { mkdirs() }
        for (name in elements.flatMap { it.assetFiles }.distinct()) {
            val dest = File(target, name)
            if (!dest.exists()) runCatching { File(app.notebookStore.assetsDir(fromNotebook), name).copyTo(dest) }
        }
    }
    return SentNote.Ink(strokes, elements, width, height)
}

private val sendRenderer by lazy { Brushes.createOffscreenRenderer() }

/** Where a pane is on the screen (px), and which screen edges it touches. */
class PaneArea(val rect: IntRect, val screen: IntRect) {
    val atLeft get() = rect.left <= screen.left
    val atTop get() = rect.top <= screen.top
    val atRight get() = rect.right >= screen.right
    val atBottom get() = rect.bottom >= screen.bottom
    /** Screen below the pane (the keyboard covers that first). */
    val below get() = screen.bottom - rect.bottom
}

/** What an [EditorScreen] needs to know about being one of two. */
class EditorPane(val state: SplitState, val second: Boolean, val area: PaneArea, val host: FrameLayout, val tools: EditorTools, val ready: ReadyNotebook) {
    val active get() = state.secondActive == second
    val single get() = state.secondId == null
}

/**
 * The editor: one notebook, or two side by side (landscape) or above each other (portrait) with a
 * divider to drag. The canvases live in one Android view group ([FrameLayout]), which gives each of
 * them only its own fingers and pen; the bars and dialogs are drawn over it by the [EditorScreen]s.
 */
@Composable
fun SplitEditor(
    notebookId: String,
    settings: AppSettings,
    ready: ReadyNotebook,
    onClose: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenNotebook: (String) -> Unit,
    onOpenAiModels: () -> Unit,
    onOpenHandwritingSettings: () -> Unit,
) {
    val context: Context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    val state = remember(notebookId) { SplitState(app, notebookId) }
    DisposableEffect(state) {
        ready.split = state
        onDispose { if (ready.split === state) ready.split = null }
    }
    val library by app.library.state.collectAsState()
    val unlocked by app.lock.unlocked.collectAsState()
    val firstLocked = library.isLocked(notebookId)
    val secondLocked = state.secondId?.let(library::isLocked) == true
    if (firstLocked || secondLocked) SecureScreen()
    if ((firstLocked || secondLocked) && !unlocked) {
        // Neither side is loaded, so nothing of them is on screen or in the toolbars.
        val shown = if (firstLocked) notebookId else state.secondId
        LockedScreen(shown?.let(library::notebook)?.title.orEmpty(), onBack = onClose, onCloseBeside = if (firstLocked) null else state::close)
        return
    }
    // Side by side, focus time counts for the side in use.
    FocusOpenNotebook(if (state.secondActive && state.secondId != null && !state.sideNotes) state.secondId else notebookId)
    val tools = remember { EditorTools(app.settings.toolChoices, app.settings.toolsReplaced.value) }
    val host = remember { PagesHost(context) }
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow)) {
        val screen = IntRect(0, 0, constraints.maxWidth, constraints.maxHeight)
        val beside = screen.width > screen.height
        val secondId = state.secondId
        val gap = with(density) { 10.dp.roundToPx() }
        val long = if (beside) screen.width else screen.height
        // The part before the divider: the left (upper) pane.
        val share = if (state.split.swapped) 1 - state.split.fraction else state.split.fraction
        val cut = (long * share).toInt() - gap / 2
        val before = if (beside) IntRect(0, 0, cut, screen.height) else IntRect(0, 0, screen.width, cut)
        val after = if (beside) IntRect(cut + gap, 0, screen.width, screen.height) else IntRect(0, cut + gap, screen.width, screen.height)

        AndroidView({ host }, Modifier.fillMaxSize().tellsWhenPenLeaves(host))
        @Composable
        fun Pane(id: String, second: Boolean) {
            val rect = if (secondId == null) screen else if (second == state.split.swapped) before else after
            EditorScreen(
                notebookId = id,
                settings = settings,
                pane = EditorPane(state, second, PaneArea(rect, screen), host, tools, ready),
                onClose = onClose,
                onOpenSettings = onOpenSettings,
                onOpenNotebook = { target -> if (second) state.showBeside(target) else onOpenNotebook(target) },
                onOpenAiModels = onOpenAiModels,
                onOpenHandwritingSettings = onOpenHandwritingSettings,
            )
        }
        Pane(notebookId, second = false)
        if (secondId != null) {
            key(secondId) { Pane(secondId, second = true) }
            Divider(state, beside, cut + gap / 2, long)
        }
    }
}

/** The bar between the two sides: drag it to share the screen differently. */
@Composable
private fun Divider(state: SplitState, beside: Boolean, at: Int, long: Int) {
    val c = Oi.colors
    val density = LocalDensity.current
    val now by rememberUpdatedState(at)
    var dragging by remember { mutableStateOf(false) }
    val half = with(density) { 12.dp.roundToPx() }
    // Clear of the toolbars, which reach over both sides.
    val clear = if (beside) Modifier.padding(vertical = 112.dp) else Modifier.padding(horizontal = 64.dp)
    Box(clear.fillMaxSize()) {
        Box(
            Modifier
                .then(if (beside) Modifier.align(Alignment.CenterStart) else Modifier.align(Alignment.TopCenter))
                .absoluteOffset { if (beside) IntOffset(now - half, 0) else IntOffset(0, now - half) }
                .size(if (beside) 24.dp else 200.dp, if (beside) 200.dp else 24.dp)
                .pointerInput(beside, long) {
                    var position = 0f
                    detectDragGestures(
                        onDragStart = { dragging = true; position = now.toFloat() },
                        onDragEnd = { dragging = false; state.update { it } },
                        onDragCancel = { dragging = false; state.update { it } },
                    ) { change, by ->
                        change.consume()
                        position += if (beside) by.x else by.y
                        val share = position / long
                        state.resize(if (state.split.swapped) 1 - share else share)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(if (beside) 5.dp else 56.dp, if (beside) 56.dp else 5.dp)
                    .clip(RoundedCornerShape(3.dp)).background(if (dragging) c.primary else c.textFaint),
            )
        }
    }
}

/** The small bar in the corner of the second notebook: what's shown there, page link, add page, swap, close. */
@Composable
internal fun SplitPill(state: SplitState, title: String, surface: InkSurfaceView, viewOnly: Boolean, narrow: Boolean, beside: Boolean, modifier: Modifier = Modifier) {
    val c = Oi.colors
    var menu by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    val paged = surface as? PagedCanvasView
    val follows = state.sideNotes && state.first?.surface is PagedCanvasView
    Box(modifier) {
        FloatingBar(dock = true) {
            Row(Modifier.padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                Box {
                    Row(
                        Modifier.height(36.dp).clip(RoundedCornerShape(18.dp)).clickable { menu = true }.hoverName("Choose what's shown here").padding(start = 10.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SymIcon(if (surface is InfiniteCanvasView) Sym.AllInclusive else Sym.Description, size = 18.dp, tint = c.textMuted, contentDescription = if (narrow) title else null)
                        if (!narrow) Text(
                            if (state.sideNotes) "Notes" else title.ifEmpty { "Untitled" }, style = aiText(13f, FontWeight.SemiBold), color = c.text,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 150.dp),
                        )
                        SymIcon(Sym.ExpandMore, size = 18.dp, tint = c.textMuted)
                    }
                    OiMenu(menu, { menu = false }, width = 260.dp) {
                        OiMenuItem("Side notes", Sym.Description, onClick = { menu = false; state.showBeside(null) }, description = "A notes page for each page", selected = state.sideNotes)
                        OiMenuItem("Another notebook…", Sym.MenuBook, onClick = { menu = false; picking = true }, selected = !state.sideNotes)
                    }
                    if (picking) NotebooksPicker(state.firstId, alsoOpen = state.secondId, onDismiss = { picking = false }, onPick = state::showBeside)
                }
                if (follows) {
                    val linked = state.split.linked
                    ClusterButton(if (linked) Sym.Link else Sym.LinkOff, if (linked) "Notes follow the page: tap to stop" else "Follow the page", on = linked) { state.setLinked(!linked) }
                }
                if (paged != null && !viewOnly) ClusterButton(Sym.NoteAdd, "Add a page") {
                    val at = paged.currentPageIndex() + 1
                    paged.insertPage(at)
                    paged.goToPage(at)
                }
                state.pdfSide?.let { pdf ->
                    val hidden = pdf.notesHidden()
                    ClusterButton(if (hidden) Sym.LayersClear else Sym.Layers, if (hidden) "Show my notes on the PDF" else "Hide my notes on the PDF", on = hidden) { pdf.hideNotes(!hidden) }
                }
                ClusterButton(if (beside) Sym.SwapHoriz else Sym.SwapVert, "Swap sides") { state.update { it.copy(swapped = !it.swapped) } }
                ClusterButton(Sym.Close, "Close side by side", onClick = state::close)
            }
        }
    }
}

/** For a circled part of a printed page (nothing of the user's is selected there): a note about it, or send it to the notes. */
@Composable
internal fun SendPrintedBar(onSend: (() -> Unit)?, onLinkedNote: () -> Unit) {
    ContextBar {
        BarTextButton(Sym.StickyNote2, "Add linked note", onLinkedNote)
        if (onSend != null) BarTextButton(Sym.MoveItem, "Send to notes", onSend)
    }
}

/** While a note waits for its passage: links it to what's selected now. */
@Composable
internal fun LinkHereBar(onLink: () -> Unit) {
    ContextBar { BarTextButton(Sym.Link, "Link note here", onLink) }
}

@Composable
private fun BarTextButton(icon: String, label: String, onClick: () -> Unit) {
    val c = Oi.colors
    Row(
        Modifier.height(38.dp).clip(RoundedCornerShape(19.dp)).clickable(onClick = onClick).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SymIcon(icon, size = 20.dp, tint = c.primary)
        Text(label, style = aiText(13.5f, FontWeight.SemiBold), color = c.text)
    }
}

/** What to do on the page next, like linking a note that's already there; ✕ stops it. */
@Composable
internal fun LinkingPill(
    onCancel: () -> Unit, modifier: Modifier = Modifier,
    text: String = "Hold on the text this note is about, or circle a place with the lasso", sym: String = Sym.Link,
) {
    val c = Oi.colors
    Box(modifier) {
        FloatingBar(dock = true) {
            Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SymIcon(sym, size = 18.dp, tint = c.primary)
                Text(text, style = OiType.LabelStrong, color = c.text, modifier = Modifier.weight(1f, fill = false))
                OiIconButton(Sym.Close, "Cancel", onCancel, size = 40.dp, background = androidx.compose.ui.graphics.Color.Transparent)
            }
        }
    }
}

/** While the user goes to the place on the canvas a new link should open. */
@Composable
internal fun LinkPlacePill(onHere: () -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    val c = Oi.colors
    Box(modifier) {
        FloatingBar(dock = true) {
            Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Go to the place", style = OiType.Label, color = c.textMuted)
                Row(
                    Modifier.height(36.dp).clip(RoundedCornerShape(18.dp)).background(c.primary).clickable(onClick = onHere).padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SymIcon(Sym.Link, size = 18.dp, tint = c.onPrimary)
                    Text("Link to this place", style = OiType.LabelStrong, color = c.onPrimary)
                }
                OiIconButton(Sym.Close, "Cancel", onCancel, size = 40.dp, background = androidx.compose.ui.graphics.Color.Transparent)
            }
        }
    }
}

/** A big notebook is opening: its first pages are there, the others follow. Only shown if that takes a moment. */
@Composable
internal fun LoadingPagesPill(modifier: Modifier = Modifier) {
    var slow by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(Unit) { kotlinx.coroutines.delay(600); slow = true }
    if (!slow) return
    val c = Oi.colors
    Box(modifier) {
        FloatingBar(dock = true) {
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                androidx.compose.material3.CircularProgressIndicator(Modifier.size(16.dp), color = c.primary, strokeWidth = 2.dp)
                Text("Loading all pages, you can write in a moment", style = aiText(13f, FontWeight.Medium), color = c.textMuted)
            }
        }
    }
}

/** Shown while the notes on a PDF are hidden; a tap shows them again. */
@Composable
internal fun NotesHiddenPill(onShow: () -> Unit, modifier: Modifier = Modifier) {
    val c = Oi.colors
    Box(modifier) {
        FloatingBar(dock = true) {
            Row(
                Modifier.clickable(onClick = onShow).padding(horizontal = 16.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SymIcon(Sym.LayersClear, size = 18.dp, tint = c.textMuted)
                Text("Your notes are hidden", style = aiText(13f, FontWeight.Medium), color = c.textMuted)
                Text("Show", style = aiText(13f, FontWeight.SemiBold), color = c.primary)
            }
        }
    }
}
