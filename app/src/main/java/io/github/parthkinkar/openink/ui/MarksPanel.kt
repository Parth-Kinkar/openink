package io.github.parthkinkar.openink.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import io.github.parthkinkar.openink.canvas.InkMarks
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.canvas.Brushes
import io.github.parthkinkar.openink.canvas.InkSurfaceView
import io.github.parthkinkar.openink.canvas.NightMode
import io.github.parthkinkar.openink.canvas.PagedCanvasView
import io.github.parthkinkar.openink.marks.MarkBox
import io.github.parthkinkar.openink.marks.MarkKind
import io.github.parthkinkar.openink.marks.MarkList
import io.github.parthkinkar.openink.marks.MarkRow
import io.github.parthkinkar.openink.marks.MarksState
import io.github.parthkinkar.openink.marks.toRect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * ⋯ → Highlights & notes: every highlight, sticky note and bookmark of the open notebook in one
 * list (right side, like the Tasks panel). A tap shows the place on the page.
 */
@Composable
internal fun MarksPanel(
    state: MarksState,
    surface: InkSurfaceView,
    title: String,
    /** Changes with the notebook's content. */
    tick: Int,
    /** View-only: bookmarks can still be changed, the page can't. */
    viewOnly: Boolean,
    /** Night mode: colours as the page shows them. */
    night: Boolean,
    /** The highlighter's colours for the paper on screen. */
    inkPalette: PaletteId,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    /** The panel is at the left edge (the toolbar is on the right). */
    onLeft: Boolean = false,
) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val c = Oi.colors
    val settings by app.settings.state.collectAsState()
    val ai by app.ai.state.collectAsState()
    val how = listOf(settings.handwritingOn, settings.handwritingLanguage, settings.pdfTextOn, ai.handwriting, ai.pdfText)
    LaunchedEffect(surface, tick, how) { state.refresh(surface, how) }
    DisposableEffect(surface) { onDispose { surface.endShowMark() } }
    BackHandler(onBack = onClose)

    val rows = state.rows
    val entries = remember(rows) { rows.orEmpty().map { it.entry } }
    val colors = remember(entries) { MarkList.colors(entries) }
    val pickedColors = state.colors.intersect(colors.toSet())
    val shown = remember(entries, state.kinds, pickedColors, state.query, state.newest) {
        MarkList.shown(entries, state.kinds, pickedColors, state.query, state.newest)
    }
    val byId = remember(rows) { rows.orEmpty().associateBy { it.entry.id } }
    val paged = surface as? PagedCanvasView
    var shareMenu by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf<MarkRow?>(null) }
    var recolouring by remember { mutableStateOf<MarkRow?>(null) }
    var covered by remember { mutableStateOf(0) }
    val edge = with(LocalDensity.current) { 6.dp.toPx() }

    fun jump(row: MarkRow) {
        focusManager.clearFocus() // the keyboard would cover the place
        val box = row.entry.box
        surface.jumping {
            if (box == null) paged?.run { showPlaceOnPage(pageList().indexOfFirst { it.id == row.regionKey }, null) }
            else surface.showMark(row.regionKey, box.toRect(), if (onLeft) covered + edge else 0f, if (onLeft) 0f else covered + edge)
        }
    }
    /** It's locked: then the list leaves it alone too, and says why. */
    fun held(row: MarkRow) = (row.note?.locked == true || row.strokes.any(InkMarks::isLocked)).also { if (it) Toast.makeText(context, "It's locked. Unlock it on the page first.", Toast.LENGTH_SHORT).show() }
    fun recolour(row: MarkRow, color: Color) {
        if (held(row)) return
        state.instant = true
        if (row.note != null) surface.editSticky(row.note.id, color.toArgb()) else surface.editHighlight(row.strokes, color.toArgb())
    }

    Column(
        modifier.width(400.dp).fillMaxHeight().onGloballyPositioned { covered = it.size.width }
            .shadow(20.dp, RoundedCornerShape(26.dp)).blockTouches().clip(RoundedCornerShape(26.dp)).background(c.card)
            .border(1.dp, c.outline, RoundedCornerShape(26.dp)),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 12.dp, top = 14.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(c.primarySoft), contentAlignment = Alignment.Center) {
                SymIcon(Sym.InkHighlighter, size = 22.dp, tint = c.onPrimarySoft)
            }
            Text("Highlights & notes", style = OiType.Section.copy(fontSize = OiType.Section.fontSize * 1.1f), color = c.text, maxLines = 1)
            if (shown.isNotEmpty()) Text("${shown.size}", style = OiType.Count, color = c.textFaint)
            Spacer(Modifier.weight(1f))
            Box {
                OiIconButton(Sym.IosShare, "Copy or share the list", { shareMenu = true }, size = 40.dp, enabled = shown.isNotEmpty())
                OiMenu(shareMenu, { shareMenu = false }) {
                    val what = if (shown.size == entries.size) "The whole list" else "The ${shown.size} shown"
                    val description = if (state.reading) "Still reading the text" else what
                    fun summary() = MarkList.summary(title, shown, state.newest)
                    OiMenuItem("Copy as text", Sym.ContentCopy, { shareMenu = false; copyText(context, title, summary()) }, description = description, enabled = !state.reading)
                    OiMenuItem("Share as text", Sym.Share, { shareMenu = false; shareText(context, title, summary()) }, description = description, enabled = !state.reading)
                }
            }
            OiIconButton(Sym.Close, "Close", onClose, size = 40.dp)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.outline))
        if (entries.isNotEmpty()) Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OiSearchField(state.query, { state.query = it }, "Search in this list", Modifier.fillMaxWidth())
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((kind, label) in listOf(MarkKind.HIGHLIGHT to "Highlights", MarkKind.NOTE to "Notes", MarkKind.BOOKMARK to "Bookmarks")) {
                    if (kind == MarkKind.BOOKMARK && paged == null) continue
                    val on = kind in state.kinds
                    OiChip("$label ${entries.count { it.kind == kind }}", on, { state.kinds = if (on) state.kinds - kind else state.kinds + kind })
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    if (colors.size > 1) colors.forEach { rgb ->
                        val on = rgb in pickedColors
                        ColorDot(rgb.opaque().inkAt(night), on, 36.dp, 24.dp) { state.colors = if (on) pickedColors - rgb else pickedColors + rgb }
                    }
                }
                OiPill({ state.newest = !state.newest }, height = 36.dp, padding = PaddingValues(start = 12.dp, end = 14.dp)) {
                    SymIcon(Sym.SwapVert, size = 18.dp, tint = c.textMuted)
                    Text(if (state.newest) "Newest first" else if (paged != null) "By page" else "By place", style = OiType.Label.copy(fontSize = OiType.Count.fontSize), color = c.text, modifier = Modifier.padding(start = 6.dp))
                }
            }
        }
        when {
            rows == null -> PanelHint("Looking through this notebook…")
            entries.isEmpty() -> PanelHint(
                if (paged != null) "Nothing here yet. Highlight something, add a sticky note, or bookmark a page in the page list, and it shows up here."
                else "Nothing here yet. Highlight something or add a sticky note, and it shows up here.",
            )
            shown.isEmpty() -> PanelHint("Nothing in the list matches.")
            else -> LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(shown, key = { it.id }) { e ->
                    val row = byId[e.id] ?: return@items
                    MarkCard(
                        row, surface, night, onOpen = { jump(row) },
                        menu = if (viewOnly && e.kind != MarkKind.BOOKMARK) null else { close ->
                            when (e.kind) {
                                MarkKind.BOOKMARK -> {
                                    OiMenuItem(if (e.text.isNullOrEmpty()) "Name this bookmark" else "Rename", Sym.Edit, { close(); naming = row })
                                    OiMenuItem("Remove bookmark", Sym.Delete, {
                                        close()
                                        state.instant = true
                                        paged?.run { setBookmarked(pageList().indexOfFirst { it.id == row.regionKey }, false) }
                                    }, danger = true)
                                }
                                else -> {
                                    val note = e.kind == MarkKind.NOTE
                                    OiMenuLabel("Colour")
                                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp)) {
                                        LocalPalettes.current.colors(if (note) PaletteId.STICKY else inkPalette).forEach { col ->
                                            ColorDot(col.inkAt(night), col.toArgb() and 0xFFFFFF == e.rgb, 40.dp, 26.dp) { close(); recolour(row, col) }
                                        }
                                    }
                                    OiMenuItem("Other colour", Sym.Palette, { close(); recolouring = row })
                                    OiMenuDivider()
                                    OiMenuItem(if (note) "Delete note" else if (row.entry.underline) "Delete underline" else "Delete highlight", Sym.Delete, {
                                        close()
                                        if (held(row)) return@OiMenuItem
                                        state.instant = true
                                        if (row.note != null) surface.editSticky(row.note.id, null) else surface.editHighlight(row.strokes, null)
                                    }, danger = true)
                                }
                            }
                        },
                    )
                }
            }
        }
    }
    naming?.let { row ->
        BookmarkNameDialog(row.entry.page, row.entry.text.orEmpty(), onDismiss = { naming = null }) { name ->
            naming = null
            state.instant = true
            paged?.nameBookmark(row.regionKey, name)
        }
    }
    recolouring?.let { row ->
        ColorPickerDialog((row.entry.rgb ?: 0).opaque(), { recolouring = null; recolour(row, it) }, { recolouring = null })
    }
}

private fun Int.opaque() = Color(this or 0xFF000000.toInt())

@Composable
private fun PanelHint(text: String) =
    Text(text, style = OiType.Body, color = Oi.colors.textMuted, modifier = Modifier.padding(horizontal = 22.dp, vertical = 20.dp))

/** One entry: its colour, the text (or a picture of the place), and the page and date. */
@Composable
private fun MarkCard(
    row: MarkRow, surface: InkSurfaceView, night: Boolean, onOpen: () -> Unit,
    /** The ⋮ menu; null = no button. */
    menu: (@Composable (close: () -> Unit) -> Unit)?,
) {
    val c = Oi.colors
    val e = row.entry
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min).heightIn(min = 60.dp).clip(RoundedCornerShape(16.dp)).border(1.dp, c.outline, RoundedCornerShape(16.dp)).clickable(onClick = onOpen),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.width(5.dp).fillMaxHeight().background(e.rgb?.opaque()?.inkAt(night) ?: BookmarkRed))
        Column(Modifier.weight(1f).padding(vertical = 11.dp).align(Alignment.CenterVertically), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            if (e.quote.isNotEmpty()) Text("“${e.quote.replace(Regex("\\s+"), " ")}”", style = OiType.Meta, color = c.textMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            when {
                e.kind == MarkKind.BOOKMARK -> Text(e.text.orEmpty().ifEmpty { "Bookmarked page" }, style = OiType.LabelStrong, color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                e.text == null -> Text("Reading…", style = OiType.Body, color = c.textFaint)
                e.text.isNotEmpty() -> Text(e.text, style = OiType.Body, color = c.text, maxLines = 5, overflow = TextOverflow.Ellipsis)
                row.note?.folded == true -> Text("Note without text", style = OiType.Body, color = c.textFaint)
                else -> MarkPicture(row, surface, night)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SymIcon(
                    when (e.kind) { MarkKind.HIGHLIGHT -> if (e.underline) Sym.FormatUnderlined else Sym.InkHighlighter; MarkKind.NOTE -> Sym.StickyNote2; MarkKind.BOOKMARK -> Sym.Bookmark },
                    size = 15.dp, tint = c.textFaint, filled = e.kind == MarkKind.BOOKMARK,
                )
                Text(listOfNotNull(e.page?.let { "Page $it" } ?: when { e.kind == MarkKind.NOTE -> "Note"; e.underline -> "Underline"; else -> "Highlight" }, dateLabel(e.at)).joinToString(" · "), style = OiType.Meta, color = c.textMuted)
            }
        }
        if (menu != null) Box(Modifier.align(Alignment.CenterVertically).padding(end = 6.dp)) {
            OiIconButton(Sym.MoreVert, "More", { open = true }, size = 40.dp, background = Color.Transparent)
            OiMenu(open, { open = false }) { menu { open = false } }
        } else Spacer(Modifier.width(2.dp))
    }
}

/** The place on the page, for highlights over drawings or anything that can't be read. */
@Composable
private fun MarkPicture(row: MarkRow, surface: InkSurfaceView, night: Boolean) {
    val picture by produceState<ImageBitmap?>(null, row.source, row.entry.box) {
        val job = surface.markPictureJob(row.source, pictureArea(row.entry.box ?: return@produceState).toRect()) ?: return@produceState
        value = withContext(pictureThread) { runCatching { job(pictureRenderer).asImageBitmap() }.getOrNull() }
    }
    val filter = remember(night, row) {
        if (row.entry.box?.let { surface.showsMarkNight(row.regionKey, it.toRect()) } == true) ColorFilter.colorMatrix(ColorMatrix(NightMode.matrix().copyOf())) else null
    }
    val shape = RoundedCornerShape(10.dp)
    Box(Modifier.fillMaxWidth().heightIn(min = 56.dp, max = 130.dp).clip(shape).background(Oi.colors.field)) {
        picture?.let { Image(it, contentDescription = null, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth, colorFilter = filter) }
    }
}

/** What the picture of a highlight shows: it and a bit around it, within bounds. */
private fun pictureArea(box: MarkBox): MarkBox {
    val w = (box.width + 40f).coerceIn(160f, 420f)
    val h = (box.height + 24f).coerceIn(48f, w * 0.5f)
    val left = if (box.width + 40f <= 420f) (box.left + box.right - w) / 2 else box.left - 10f
    val top = if (box.height + 24f <= h) box.centerY - h / 2 else box.top - 10f
    return MarkBox(left, top, left + w, top + h)
}

private val pictureRenderer by lazy { Brushes.createOffscreenRenderer() }
/** One picture at a time: they share the renderer. */
private val pictureThread = Dispatchers.Default.limitedParallelism(1)

private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")
private val dayFormat = DateTimeFormatter.ofPattern("d MMM")
private val yearFormat = DateTimeFormatter.ofPattern("d MMM yyyy")

/** "Today 14:20", "Yesterday", "3 Dec"; null if [at] is unknown (0). */
internal fun dateLabel(at: Long): String? {
    if (at == 0L) return null
    val t = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
    val today = LocalDate.now()
    return when {
        t.toLocalDate() == today -> "Today ${t.format(timeFormat)}"
        t.toLocalDate() == today.minusDays(1) -> "Yesterday"
        t.year == today.year -> t.format(dayFormat)
        else -> t.format(yearFormat)
    }
}

@Composable
private fun BookmarkNameDialog(page: Int?, name: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var value by remember { mutableStateOf(TextFieldValue(name, TextRange(0, name.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    fun save() = onSave(value.text.trim().take(80))
    OiDialog(onDismiss = onDismiss) {
        OiDialogTitle("Name this bookmark", page?.let { "Page $it" })
        OiTextField(value, { value = it }, Modifier.fillMaxWidth(), placeholder = "e.g. Chapter 3 formulas", focusRequester = focus, onDone = ::save)
        OiDialogActions {
            OiButton("Cancel", onDismiss, kind = OiButtonKind.Text)
            OiButton("Save", ::save)
        }
    }
}

private fun copyText(context: Context, title: String, text: String) {
    val ok = runCatching { context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(title, text)) }.isSuccess
    Toast.makeText(context, if (ok) "List copied" else "The list is too long to copy", Toast.LENGTH_SHORT).show()
}

private fun shareText(context: Context, title: String, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, title).putExtra(Intent.EXTRA_TEXT, text)
    runCatching { context.startActivity(Intent.createChooser(send, "Share list")) }
        .onFailure { Toast.makeText(context, "The list is too long to share", Toast.LENGTH_SHORT).show() }
}
