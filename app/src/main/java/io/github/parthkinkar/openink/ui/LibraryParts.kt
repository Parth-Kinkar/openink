package io.github.parthkinkar.openink.ui

import io.github.parthkinkar.openink.settings.LibrarySort
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import io.github.parthkinkar.openink.canvas.PendingLayerReads
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.model.Folder
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.model.NotebookMeta
import io.github.parthkinkar.openink.model.Tag
import io.github.parthkinkar.openink.storage.LibraryRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

// Cards, list rows, sidebar and rail of the 2.0 library (FigCraft page Library, components
// Card/Folder, Card/Notebook, Card/Recent, Row/Folder, Row/Notebook).

/** "Good morning" … "Good night" by the hour. */
internal fun greeting(hour: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)): String = when (hour) {
    in 5..11 -> "Good morning"
    in 12..16 -> "Good afternoon"
    in 17..21 -> "Good evening"
    else -> "Good night"
}

/** "Just now", "10 min ago", "3 h ago", "Yesterday", "Mon", "3 Dec", "3 Dec 2025". */
internal fun relativeTime(millis: Long, now: Long = System.currentTimeMillis()): String {
    val diff = now - millis
    val cal = Calendar.getInstance().apply { timeInMillis = now }
    val then = Calendar.getInstance().apply { timeInMillis = millis }
    fun dayIndex(c: Calendar) = c.get(Calendar.YEAR) * 400 + c.get(Calendar.DAY_OF_YEAR)
    val days = dayIndex(cal) - dayIndex(then)
    return when {
        diff < 60_000 -> "Just now"
        diff < 3_600_000 -> "${diff / 60_000} min ago"
        days == 0 -> "${diff / 3_600_000} h ago"
        days == 1 -> "Yesterday"
        days in 2..6 -> SimpleDateFormat("EEE", Locale.getDefault()).format(Date(millis))
        cal.get(Calendar.YEAR) == then.get(Calendar.YEAR) -> SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(millis))
        else -> SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(millis))
    }
}

internal fun itemsLabel(count: Int) = when (count) {
    0 -> "Empty"
    1 -> "1 item"
    else -> "$count items"
}

/** The folder icon's colour on a card: the folder colour, a little lighter. */
internal fun folderIconColor(c: Color) = lerp(c, Color.White, 0.22f)

/** The notebook's thumbnail (first page or the canvas), reloaded whenever it's saved. */
@Composable
internal fun notebookThumbnail(notebook: NotebookMeta): ImageBitmap? {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val locked = lockedInLibrary(notebook)
    val versions by PendingLayerReads.versions.collectAsState()
    // Key the whole remembered result: the previous image must not remain visible while
    // an asynchronous rebuild for a new hidden-layer state is in progress.
    return key(notebook.id, notebook.modifiedAt, locked, versions[notebook.id]) {
        val thumbnail by produceState<ImageBitmap?>(null) {
            if (!locked) value = try {
                savedNotebookPreview(app.notebookStore, notebook.id, notebook.kind, hover = false)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
        thumbnail
    }
}

/** Page counts read from notebook.json, kept until the notebook changes (its modifiedAt). */
private val pageCounts = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Int>>()

/** How many pages a page notebook has (null for a canvas, or while it's being read). */
@Composable
internal fun notebookPageCount(notebook: NotebookMeta): Int? {
    if (notebook.kind == NotebookKind.CANVAS) return null
    val app = LocalContext.current.applicationContext as OpeninkApp
    val cached = pageCounts[notebook.id]?.takeIf { it.first == notebook.modifiedAt }?.second
    val count by produceState(cached, notebook.id, notebook.modifiedAt) {
        if (cached != null) { value = cached; return@produceState }
        val n = withContext(Dispatchers.IO) { runCatching { app.notebookStore.readInfo(notebook.id).pages.size }.getOrNull() }
        if (n != null) pageCounts[notebook.id] = notebook.modifiedAt to n
        value = n
    }
    return count
}

/** A notebook card's line: "14 pages · 10 min ago", a canvas "Canvas · 10 min ago". */
@Composable
internal fun notebookMetaLabel(notebook: NotebookMeta): String {
    val time = relativeTime(notebook.modifiedAt).replaceFirstChar { it.lowercase() }
    if (notebook.kind == NotebookKind.CANVAS) return "Canvas · $time"
    val pages = notebookPageCount(notebook) ?: return "Edited $time"
    return "$pages ${if (pages == 1) "page" else "pages"} · $time"
}

/** Folder card (Card/Folder): tinted in the folder colour, icon, ⋯, name, item count, papers peeking. */
@Composable
internal fun FolderCard(
    color: Color,
    name: String,
    meta: String,
    hasItems: Boolean,
    selection: Boolean?,
    modifier: Modifier = Modifier,
    menu: @Composable () -> Unit,
) {
    val c = Oi.colors
    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier
            .fillMaxWidth()
            .height(132.dp)
            .clip(shape)
            .background(c.card)
            .background(Brush.linearGradient(listOf(color.copy(alpha = 0.24f), color.copy(alpha = 0.04f))))
            .border(1.dp, c.outline, shape),
    ) {
        if (hasItems) Papers(Modifier.align(Alignment.BottomEnd))
        Column(Modifier.fillMaxSize().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 14.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                SymIcon(Sym.Folder, size = 30.dp, tint = folderIconColor(color), filled = true)
                Spacer(Modifier.weight(1f))
                if (selection == null) menu() else OiTick(selection, Modifier.padding(top = 2.dp, end = 4.dp))
            }
            Spacer(Modifier.weight(1f))
            Text(name, style = OiType.LabelStrong.copy(fontSize = OiType.LabelStrong.fontSize * 1.03f), color = c.text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(end = 52.dp))
            Text(meta, style = OiType.Meta, color = c.textMuted, maxLines = 1)
        }
    }
}

/** Two sheets peeking out of a folder card's corner. */
@Composable
private fun Papers(modifier: Modifier) {
    Box(modifier.size(width = 64.dp, height = 56.dp)) {
        Box(Modifier.offset(x = 18.dp, y = 12.dp).size(38.dp, 52.dp).rotate(-10f).clip(RoundedCornerShape(3.dp)).background(Color.White.copy(alpha = 0.35f)))
        Box(Modifier.offset(x = 10.dp, y = 16.dp).size(38.dp, 52.dp).rotate(6f).shadow(4.dp, RoundedCornerShape(3.dp)).clip(RoundedCornerShape(3.dp)).background(Color.White.copy(alpha = 0.92f)))
    }
}

/** Notebook card (Card/Notebook): the page on a `desk` tile, badges, title, ⋮, tag dot + meta. */
@Composable
internal fun NotebookCard(
    notebook: NotebookMeta,
    meta: String,
    tagColor: Color?,
    selection: Boolean?,
    modifier: Modifier = Modifier,
    menu: @Composable () -> Unit,
) {
    val c = Oi.colors
    val thumb = notebookThumbnail(notebook)
    val canvas = notebook.kind == NotebookKind.CANVAS
    // Its writing is saved into a PDF file.
    val original = (LocalContext.current.applicationContext as OpeninkApp).originals.links.collectAsState().value[notebook.id]
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(198f / 236f).clip(RoundedCornerShape(16.dp)).background(c.desk)) {
            if (thumb != null) {
                if (canvas) {
                    Image(thumb, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    Image(
                        thumb, null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.align(Alignment.Center).fillMaxSize().padding(horizontal = 22.dp, vertical = 12.dp)
                            .shadow(6.dp, RoundedCornerShape(3.dp)).clip(RoundedCornerShape(3.dp)),
                    )
                }
            }
            if (lockedInLibrary(notebook)) SymIcon(Sym.Lock, size = 40.dp, tint = c.textMuted, contentDescription = "Locked", modifier = Modifier.align(Alignment.Center))
            if (selection != null) {
                OiTick(selection, Modifier.align(Alignment.TopStart).padding(10.dp))
            } else if (canvas) {
                KindBadge(Sym.AllOut, "Canvas", Modifier.align(Alignment.TopStart).padding(10.dp))
            } else if (original != null) {
                KindBadge(if (original.problem == null) Sym.Link else Sym.Error, "Original PDF", Modifier.align(Alignment.TopStart).padding(10.dp))
            }
            if (notebook.favorite) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(10.dp).size(26.dp).clip(CircleShape).background(Color(0xCC14151A)),
                    contentAlignment = Alignment.Center,
                ) { SymIcon(Sym.Star, size = 16.dp, tint = OiAccent.Star, filled = true, contentDescription = "Favourite") }
            }
        }
        Row(Modifier.padding(start = 4.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(notebook.title, style = OiType.CardTitle, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (tagColor != null) Box(Modifier.size(8.dp).clip(CircleShape).background(tagColor))
                    Text(meta, style = OiType.Meta, color = c.textMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            menu()
        }
    }
}

@Composable
private fun KindBadge(sym: String, label: String, modifier: Modifier) {
    Row(
        modifier.height(24.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xCC14151A)).padding(start = 6.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        SymIcon(sym, size = 15.dp, tint = Color.White)
        Text(label, style = OiType.Caps.copy(letterSpacing = OiType.Meta.letterSpacing, fontSize = OiType.Meta.fontSize * 0.92f), color = Color.White)
    }
}

/** Dashed "New folder" / "New notebook" card at the end of a section. */
@Composable
internal fun NewItemCard(sym: String, label: String, modifier: Modifier, onClick: () -> Unit) {
    val c = Oi.colors
    Box(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .drawWithDash(c.outline),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SymIcon(sym, size = 28.dp, tint = c.primary)
            Text(label, style = OiType.Label.copy(fontSize = OiType.Count.fontSize * 1.07f), color = c.textMuted)
        }
    }
}

/** A dashed rounded outline (18 dp corners). */
private fun Modifier.drawWithDash(color: Color): Modifier = this.drawBehind {
    val stroke = 1.5.dp.toPx()
    drawRoundRect(
        color,
        topLeft = androidx.compose.ui.geometry.Offset(stroke / 2, stroke / 2),
        size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(18.dp.toPx()),
        style = Stroke(stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))),
    )
}

/** Wide "Jump back in" card (Card/Recent): the page's top, title, where it is, when it was edited. */
@Composable
internal fun RecentCard(notebook: NotebookMeta, path: String, modifier: Modifier, onClick: () -> Unit) {
    val c = Oi.colors
    val thumb = notebookThumbnail(notebook)
    Row(
        modifier
            .height(84.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(c.card)
            .border(1.dp, c.outline, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)).background(c.desk)) {
            if (lockedInLibrary(notebook)) SymIcon(Sym.Lock, size = 24.dp, tint = c.textMuted, contentDescription = "Locked", modifier = Modifier.align(Alignment.Center))
            thumb?.let {
                Image(it, null, contentScale = ContentScale.Crop, alignment = Alignment.TopStart, modifier = Modifier.padding(start = 8.dp, top = 6.dp).fillMaxSize().clip(RoundedCornerShape(topStart = 3.dp)))
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(notebook.title, style = OiType.CardTitle.copy(fontSize = OiType.Label.fontSize), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(path, style = OiType.Meta, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 3.dp)) {
                SymIcon(Sym.Edit, size = 13.dp, tint = c.primary)
                Text("Edited " + relativeTime(notebook.modifiedAt).replaceFirstChar { it.lowercase() }, style = OiType.Meta.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium), color = c.primary)
            }
        }
    }
}

/** Column titles above list rows. Tap NAME (A–Z, again for Z–A) or the date column to sort; the active one is in `primary` with its arrow. */
@Composable
internal fun ListColumnHeader(showTags: Boolean, sort: LibrarySort, onSort: (LibrarySort) -> Unit, modifier: Modifier = Modifier) {
    val c = Oi.colors
    val byName = sort == LibrarySort.NAME_ASC || sort == LibrarySort.NAME_DESC
    val dateLabel = if (sort == LibrarySort.CREATED) "Created" else "Modified"
    Row(
        modifier.padding(bottom = 10.dp).fillMaxWidth().height(34.dp).clip(RoundedCornerShape(12.dp)).background(c.card).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Spacer(Modifier.width(44.dp))
        Box(Modifier.weight(1f)) {
            Row(
                Modifier.clip(RoundedCornerShape(6.dp)).clickable { onSort(if (sort == LibrarySort.NAME_ASC) LibrarySort.NAME_DESC else LibrarySort.NAME_ASC) }.padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("NAME", style = OiType.Caps, color = if (byName) c.primary else c.textFaint)
                if (byName) SymIcon(if (sort == LibrarySort.NAME_ASC) Sym.ArrowUpward else Sym.ArrowDownward, size = 14.dp, tint = c.primary)
            }
        }
        if (showTags) {
            Text("TAGS", style = OiType.Caps, color = c.textFaint, modifier = Modifier.width(170.dp))
            Text("PAGES", style = OiType.Caps, color = c.textFaint, modifier = Modifier.width(64.dp))
        }
        Box(Modifier.width(120.dp)) {
            Row(
                Modifier.clip(RoundedCornerShape(6.dp)).clickable { if (byName || sort == LibrarySort.CUSTOM) onSort(LibrarySort.MODIFIED) }.padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(dateLabel.uppercase(), style = OiType.Caps, color = if (!byName && sort != LibrarySort.CUSTOM) c.primary else c.textFaint)
                if (!byName && sort != LibrarySort.CUSTOM) SymIcon(Sym.ArrowDownward, size = 14.dp, tint = c.primary)
            }
        }
        Spacer(Modifier.width(28.dp))
    }
}

/** List container: rows grouped in one rounded `card` box with dividers. */
@Composable
internal fun ListBox(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val c = Oi.colors
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.card).border(1.dp, c.outline, RoundedCornerShape(18.dp)).padding(horizontal = 4.dp),
    ) { content() }
}

/** Row/Notebook. [second] is the line under the title (path, paper, or a search snippet). */
@Composable
internal fun NotebookListRow(
    notebook: NotebookMeta,
    second: String,
    tags: List<Tag>,
    showTags: Boolean,
    date: String,
    selection: Boolean?,
    divider: Boolean,
    menu: @Composable () -> Unit,
) {
    val c = Oi.colors
    val thumb = notebookThumbnail(notebook)
    Row(
        Modifier.fillMaxWidth().height(68.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(Modifier.size(44.dp, 52.dp).clip(RoundedCornerShape(8.dp)).background(c.desk)) {
            if (lockedInLibrary(notebook)) SymIcon(Sym.Lock, size = 20.dp, tint = c.textMuted, contentDescription = "Locked", modifier = Modifier.align(Alignment.Center))
            thumb?.let { Image(it, null, contentScale = ContentScale.Crop, alignment = Alignment.TopStart, modifier = Modifier.padding(start = 7.dp, top = 6.dp).fillMaxSize()) }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(notebook.title, style = OiType.LabelStrong, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (notebook.kind == NotebookKind.CANVAS) SmallBadge(Sym.AllOut, "Canvas")
                if (notebook.favorite) SymIcon(Sym.Star, size = 16.dp, tint = OiAccent.Star, filled = true, contentDescription = "Favourite")
            }
            Text(second, style = OiType.Meta, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (showTags) {
            Row(Modifier.width(170.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                tags.take(1).forEach { TagPill(it) }
                if (tags.size > 1) Text("+${tags.size - 1}", style = OiType.Meta, color = c.textFaint, modifier = Modifier.align(Alignment.CenterVertically))
            }
            val pages = notebookPageCount(notebook)
            Text(pages?.toString() ?: "—", style = OiType.Body.copy(fontSize = OiType.Count.fontSize * 1.04f), color = c.textMuted, maxLines = 1, modifier = Modifier.width(64.dp))
        }
        Text(date, style = OiType.Body.copy(fontSize = OiType.Count.fontSize * 1.04f), color = c.textMuted, maxLines = 1, modifier = Modifier.width(120.dp))
        if (selection != null) OiTick(selection) else menu()
    }
    if (divider) Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(1.dp).background(c.outline))
}

/** Row/Folder: tinted icon square, name, item count, date, ⋯ and a chevron. */
@Composable
internal fun FolderListRow(
    color: Color,
    name: String,
    meta: String,
    date: String,
    selection: Boolean?,
    divider: Boolean,
    menu: @Composable () -> Unit,
) {
    val c = Oi.colors
    Row(
        Modifier.fillMaxWidth().height(68.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(color.copy(alpha = 0.2f)), contentAlignment = Alignment.Center) {
            SymIcon(Sym.Folder, size = 24.dp, tint = folderIconColor(color), filled = true)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(name, style = OiType.LabelStrong, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(meta, style = OiType.Meta, color = c.textMuted, maxLines = 1)
        }
        Text(date, style = OiType.Body.copy(fontSize = OiType.Count.fontSize * 1.04f), color = c.textMuted, maxLines = 1, modifier = Modifier.width(110.dp))
        if (selection != null) OiTick(selection) else {
            menu()
            SymIcon(Sym.ChevronRight, size = 20.dp, tint = c.textFaint)
        }
    }
    if (divider) Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(1.dp).background(c.outline))
}

@Composable
private fun SmallBadge(sym: String, label: String) {
    val c = Oi.colors
    Row(
        Modifier.height(20.dp).clip(RoundedCornerShape(10.dp)).background(c.field).padding(start = 5.dp, end = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        SymIcon(sym, size = 13.dp)
        Text(label, style = OiType.Meta.copy(fontSize = OiType.Meta.fontSize * 0.88f), color = c.textMuted)
    }
}

@Composable
internal fun TagPill(tag: Tag) {
    val c = Oi.colors
    Row(
        Modifier.height(24.dp).clip(RoundedCornerShape(12.dp)).background(c.field).padding(start = 8.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(tag.colorArgb?.let { Color(it) } ?: c.textFaint))
        Text(tag.name, style = OiType.Meta.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium), color = c.text, maxLines = 1)
    }
}

// ---- Sidebar and rail --------------------------------------------------------------------

/** The library's places. [key] is saved across restarts of the screen. */
internal enum class LibraryPage(val label: String, val sym: String) {
    HOME("Home", Sym.Home),
    FOLDERS("All folders", Sym.Folder),
    NOTEBOOKS("All notebooks", Sym.MenuBook),
    RECENT("Recent", Sym.Schedule),
    FAVOURITES("Favourites", Sym.Star),
    TASKS("Tasks", Sym.Checklist),
    GRAPH("Graph", Sym.Hub),
}

@Composable
private fun NavItem(sym: String, label: String, selected: Boolean, count: Int?, onClick: () -> Unit, trailing: (@Composable () -> Unit)? = null) {
    val c = Oi.colors
    Row(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) c.primarySoft else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SymIcon(sym, tint = if (selected) c.onPrimarySoft else c.textMuted, filled = selected)
        Text(label, style = if (selected) OiType.LabelStrong else OiType.Label, color = if (selected) c.onPrimarySoft else c.text, modifier = Modifier.weight(1f), maxLines = 1)
        if (count != null) Text("$count", style = OiType.Count, color = if (selected) c.onPrimarySoft.copy(alpha = 0.7f) else c.textFaint)
        trailing?.invoke()
    }
}

/** Google Drive status for the sidebar card / rail button. */
internal data class SyncLook(val sym: String, val tint: Color, val title: String, val line: String, val state: SyncCardState = SyncCardState.NORMAL)

/** NORMAL: muted line; ACTIVE: syncing (line and rail button in `primary`); ERROR: red-tinted card. */
internal enum class SyncCardState { NORMAL, ACTIVE, ERROR }

@Composable
internal fun syncLook(): SyncLook {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val s by app.sync.status.collectAsState()
    val c = Oi.colors
    return when {
        !s.enabled -> SyncLook(Sym.CloudOff, c.textMuted, "Google Drive", "Off · turn on in Settings")
        s.needsReconnect -> SyncLook(Sym.Error, c.danger, "Google Drive", "Connect again in Settings", SyncCardState.ERROR)
        // A run in progress wins over the last run's error (it may be the retry that fixes it).
        s.running -> SyncLook(Sym.CloudSync, c.primary, "Google Drive", "Syncing…", SyncCardState.ACTIVE)
        s.error != null -> SyncLook(Sym.Error, c.danger, "Google Drive", "Couldn't sync · see Settings", SyncCardState.ERROR)
        s.lastSync > 0 -> SyncLook(Sym.CloudDone, OiAccent.SyncGreen, "Google Drive", "Synced " + relativeTime(s.lastSync).replaceFirstChar { it.lowercase() })
        else -> SyncLook(Sym.CloudSync, c.textMuted, "Google Drive", "Waiting to sync")
    }
}

/** True while a newer version is waiting (dot on Settings). */
@Composable
internal fun updateWaiting(): Boolean {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val settings by app.settings.state.collectAsState()
    val release = app.updates.available(settings.foundUpdate)
    return release != null && release.version != settings.skippedUpdate
}

@Composable
private fun Dot(color: Color = Oi.colors.primary) = Box(Modifier.size(8.dp).clip(CircleShape).background(color))

/** The small "Update" pill beside Settings while a newer version waits. */
@Composable
private fun UpdatePill() {
    val c = Oi.colors
    Text(
        "Update", style = OiType.Button.copy(fontSize = OiType.Caps.fontSize), color = c.onPrimarySoft,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(c.primarySoft).padding(horizontal = 9.dp, vertical = 3.dp),
    )
}

/** Wide-screen sidebar (264 dp). */
@Composable
internal fun LibrarySidebar(
    page: LibraryPage?,
    folderCount: Int,
    notebookCount: Int,
    favouriteCount: Int,
    taskCount: Int,
    tags: List<Tag>,
    tagCounts: Map<String, Int>,
    selectedTags: Set<String>,
    onPage: (LibraryPage) -> Unit,
    onTag: (String) -> Unit,
    onManageTags: () -> Unit,
    onCollapse: () -> Unit,
    onSettings: () -> Unit,
    newButton: @Composable () -> Unit,
    onSettingsAt: (SettingsCategory) -> Unit = { onSettings() },
    focus: FocusTimerUi? = null,
    onFocusOpen: (() -> Unit)? = null,
    onFocusPauseResume: (() -> Unit)? = null,
    onFocusSkip: (() -> Unit)? = null,
) {
    val c = Oi.colors
    Column(
        Modifier
            .width(264.dp)
            .fillMaxHeight()
            .background(c.sidebar)
            .drawRightLine(c.outline)
            .statusBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 22.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.padding(start = 6.dp, bottom = 18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AppLogo(34.dp)
            Text("Openink", style = OiType.Brand, color = c.text, modifier = Modifier.weight(1f))
            OiIconButton(Sym.LeftPanelClose, "Collapse the sidebar", onCollapse, size = 36.dp, background = Color.Transparent)
        }
        newButton()
        Spacer(Modifier.height(14.dp))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            LibraryPage.entries.forEach { p ->
                val count = when (p) {
                    LibraryPage.FOLDERS -> folderCount
                    LibraryPage.NOTEBOOKS -> notebookCount
                    LibraryPage.FAVOURITES -> favouriteCount
                    LibraryPage.TASKS -> taskCount
                    else -> null
                }
                NavItem(p.sym, p.label, page == p, count?.takeIf { it > 0 }, onClick = { onPage(p) })
            }
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth().height(32.dp).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("TAGS", style = OiType.Caps, color = c.textFaint, modifier = Modifier.weight(1f))
                OiIconButton(Sym.Add, "Edit tags", onManageTags, size = 32.dp, iconSize = 20.dp, background = Color.Transparent)
            }
            if (tags.isEmpty()) {
                Text("No tags yet", style = OiType.Body.copy(fontSize = OiType.Count.fontSize * 1.04f), color = c.textFaint, modifier = Modifier.padding(start = 12.dp, top = 4.dp))
            }
            tags.forEach { tag ->
                val on = tag.id in selectedTags
                Row(
                    Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(12.dp))
                        .background(if (on) c.primarySoft else Color.Transparent)
                        .clickable { onTag(tag.id) }.padding(start = 16.dp, end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(tag.colorArgb?.let { Color(it) } ?: c.textFaint))
                    Text(tag.name, style = OiType.Label.copy(fontSize = OiType.Body.fontSize), color = if (on) c.onPrimarySoft else c.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${tagCounts[tag.id] ?: 0}", style = OiType.Count, color = c.textFaint)
                }
            }
        }
        if (focus != null && focus.status != FocusStatus.IDLE && onFocusOpen != null) {
            SidebarFocusBar(focus, onFocusOpen, onFocusPauseResume ?: {}, onFocusSkip ?: {})
            Spacer(Modifier.height(6.dp))
        }
        val sync = syncLook()
        val err = sync.state == SyncCardState.ERROR
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                .background(if (err) c.danger.copy(alpha = 0.12f) else c.field)
                .then(if (err) Modifier.border(1.dp, c.danger.copy(alpha = 0.45f), RoundedCornerShape(14.dp)) else Modifier)
                .clickable { onSettingsAt(SettingsCategory.DRIVE) }.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SymIcon(sync.sym, tint = sync.tint)
            Column {
                Text(sync.title, style = OiType.Button.copy(fontSize = OiType.Count.fontSize * 1.04f), color = c.text)
                Text(
                    sync.line, style = OiType.Meta, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = when (sync.state) { SyncCardState.ERROR -> c.danger; SyncCardState.ACTIVE -> c.primary; else -> c.textMuted },
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        val waiting = updateWaiting()
        NavItem(Sym.Settings, "Settings", false, null, { if (waiting) onSettingsAt(SettingsCategory.ABOUT) else onSettings() }, trailing = if (waiting) ({
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { UpdatePill(); Dot() }
        }) else null)
    }
}

/** Narrow screens (portrait) and the collapsed sidebar: the 88 dp rail. */
@Composable
internal fun LibraryRail(
    page: LibraryPage?,
    showExpand: Boolean,
    onExpand: () -> Unit,
    onPage: (LibraryPage) -> Unit,
    onTags: () -> Unit,
    onSettings: () -> Unit,
    newButton: @Composable () -> Unit,
    tagsSelected: Boolean = false,
    onSettingsAt: (SettingsCategory) -> Unit = { onSettings() },
    focus: FocusTimerUi? = null,
    onFocusOpen: (() -> Unit)? = null,
) {
    val c = Oi.colors
    Column(
        Modifier.width(88.dp).fillMaxHeight().background(c.sidebar).drawRightLine(c.outline).statusBarsPadding().padding(top = 22.dp, bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (showExpand) OiIconButton(Sym.LeftPanelOpen, "Show the sidebar", onExpand, size = 44.dp, iconSize = 24.dp, background = Color.Transparent)
        else AppLogo(38.dp)
        Spacer(Modifier.height(8.dp))
        newButton()
        Spacer(Modifier.height(14.dp))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val labels = mapOf(LibraryPage.FOLDERS to "Folders", LibraryPage.NOTEBOOKS to "Notebooks")
            LibraryPage.entries.forEach { p -> RailItem(p.sym, labels[p] ?: p.label, page == p) { onPage(p) } }
            RailItem(Sym.Sell, "Tags", tagsSelected, onTags)
        }
        if (focus != null && focus.status != FocusStatus.IDLE && onFocusOpen != null) {
            RailFocusBadge(focus, onFocusOpen)
        }
        val sync = syncLook()
        Box {
            OiIconButton(
                sync.sym, sync.title + ": " + sync.line, { onSettingsAt(SettingsCategory.DRIVE) }, size = 48.dp, tint = sync.tint,
                background = when (sync.state) { SyncCardState.ERROR -> c.danger.copy(alpha = 0.14f); SyncCardState.ACTIVE -> c.primarySoft; else -> c.field },
            )
            if (sync.state == SyncCardState.ERROR) Box(Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 6.dp)) { Dot(c.danger) }
        }
        Box {
            val waiting = updateWaiting()
            OiIconButton(Sym.Settings, "Settings", { if (waiting) onSettingsAt(SettingsCategory.ABOUT) else onSettings() }, size = 48.dp, iconSize = 24.dp, background = Color.Transparent)
            if (waiting) Box(Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 10.dp)) { Dot() }
        }
    }
}

@Composable
private fun RailItem(sym: String, label: String, selected: Boolean, onClick: () -> Unit) {
    val c = Oi.colors
    Column(
        Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 4.dp, vertical = 2.dp).padding(bottom = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.size(56.dp, 32.dp).clip(RoundedCornerShape(16.dp)).background(if (selected) c.primarySoft else Color.Transparent), contentAlignment = Alignment.Center) {
            SymIcon(sym, tint = if (selected) c.onPrimarySoft else c.textMuted, filled = selected)
        }
        Text(label, style = if (selected) OiType.Button.copy(fontSize = OiType.Caps.fontSize) else OiType.Meta.copy(fontSize = OiType.Caps.fontSize, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium), color = if (selected) c.text else c.textMuted, maxLines = 1)
    }
}

/** The app mark ("Precision Nib", same drawing as the launcher icon). */
@Composable
internal fun AppLogo(size: Dp) {
    androidx.compose.foundation.Image(
        androidx.compose.ui.res.painterResource(io.github.parthkinkar.openink.R.drawable.ic_app_mark),
        contentDescription = null, modifier = Modifier.size(size),
    )
}

private fun Modifier.drawRightLine(color: Color) = this.drawBehind {
    drawRect(color, topLeft = androidx.compose.ui.geometry.Offset(size.width - 1.dp.toPx(), 0f), size = androidx.compose.ui.geometry.Size(1.dp.toPx(), size.height))
}

/** Empty state block: icon square, title, hint and buttons. */
@Composable
internal fun EmptyBlock(sym: String, iconBg: Color, iconTint: Color, title: String, hint: String, modifier: Modifier = Modifier, buttons: @Composable () -> Unit = {}) {
    val c = Oi.colors
    Column(modifier.padding(vertical = 36.dp, horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(64.dp).clip(RoundedCornerShape(20.dp)).background(iconBg), contentAlignment = Alignment.Center) {
            SymIcon(sym, size = 34.dp, tint = iconTint, filled = true)
        }
        Text(title, style = OiType.Section.copy(fontSize = OiType.Section.fontSize * 1.05f), color = c.text)
        Text(hint, style = OiType.Body, color = c.textMuted, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) { buttons() }
    }
}

/** First launch: the welcome picture (two pages and the pen mark on a soft circle). */
@Composable
internal fun WelcomeArt() {
    val c = Oi.colors
    Box(Modifier.size(200.dp, 150.dp)) {
        Box(Modifier.offset(30.dp, 10.dp).size(140.dp).clip(CircleShape).background(c.primarySoft))
        Box(Modifier.offset(62.dp, 30.dp).size(70.dp, 96.dp).rotate(-10f).clip(RoundedCornerShape(6.dp)).background(Color.White.copy(alpha = 0.55f)))
        Column(
            Modifier.offset(70.dp, 26.dp).size(70.dp, 96.dp).rotate(5f).shadow(10.dp, RoundedCornerShape(6.dp)).clip(RoundedCornerShape(6.dp)).background(Color.White).padding(start = 10.dp, end = 10.dp, top = 18.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Box(Modifier.size(34.dp, 3.dp).clip(RoundedCornerShape(2.dp)).background(Color(0xFF3B5BDB)))
            repeat(3) { Box(Modifier.fillMaxWidth().height(2.dp).background(Color(0xFFC9D2E6))) }
            Box(Modifier.size(30.dp, 2.dp).background(Color(0xFFC9D2E6)))
        }
        Box(Modifier.offset(128.dp, 90.dp)) { AppLogo(44.dp) }
    }
}

