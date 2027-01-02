package io.github.parthkinkar.openink.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.model.LinkMarkElement
import io.github.parthkinkar.openink.model.RecordingMarkElement
import io.github.parthkinkar.openink.model.TaskMarkElement
import io.github.parthkinkar.openink.storage.BuiltInElements
import io.github.parthkinkar.openink.storage.ClipContent
import io.github.parthkinkar.openink.storage.ClipEntry
import io.github.parthkinkar.openink.storage.ClipboardHistory
import io.github.parthkinkar.openink.storage.DiskDispatcher
import io.github.parthkinkar.openink.storage.ElementLibrary
import io.github.parthkinkar.openink.storage.LibraryIndex
import io.github.parthkinkar.openink.storage.LibraryItem
import io.github.parthkinkar.openink.storage.LibraryKind
import io.github.parthkinkar.openink.storage.LibraryPack
import io.github.parthkinkar.openink.storage.StickerImport
import io.github.parthkinkar.openink.storage.afterSaves
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/** Where the elements panel is: docked at the side, or floating at ([x], [y]), fractions of the free room. */
data class ElementsPlace(val docked: Boolean = true, val x: Float = 1f, val y: Float = 0.3f)

/** Small pictures of library items, made when they come into view and kept while there's room. */
private object ElementThumbs {
    private const val PX = 256
    private val cache = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun ready(item: LibraryItem): Bitmap? = cache.get(item.id)

    suspend fun load(app: OpeninkApp, item: LibraryItem): Bitmap? = ready(item) ?: withContext(Dispatchers.IO) {
        val library = app.elements
        runCatching {
            when {
                item.copied -> ClipboardHistory.loadThumb(app.clipboard.thumbFile(item.id.removePrefix(LibraryItem.COPY)))
                item.builtIn -> BuiltInElements.elements(item.id)?.let { ClipboardHistory.render(emptyList(), it, library.assets, item.width, item.height) }
                item.kind == LibraryKind.IMAGE -> small(File(library.assets, item.files.single()))
                else -> ClipboardHistory.loadThumb(library.thumbFile(item.id))
            }
        }.getOrNull()?.also { cache.put(item.id, it) }
    }

    private fun small(file: File): Bitmap? {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, size)
        var sample = 1
        while (maxOf(size.outWidth, size.outHeight) / (sample * 2) >= PX) sample *= 2
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}

@Composable
internal fun ElementThumb(item: LibraryItem, modifier: Modifier, on: Color = elementPaper()) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val bitmap by produceState(ElementThumbs.ready(item), item.id) { value = ElementThumbs.load(app, item) }
    bitmap?.let { ElementPicture(it, item.name, modifier, on) }
}

/** The dialogs of the panel. */
internal sealed class ElementsDialog {
    class Rename(val item: LibraryItem) : ElementsDialog()
    class Tags(val item: LibraryItem) : ElementsDialog()
    class Delete(val item: LibraryItem) : ElementsDialog()
    /** [move]: an item that goes into the new pack. */
    class NewPack(val move: LibraryItem? = null) : ElementsDialog()
    class RenamePack(val pack: LibraryPack) : ElementsDialog()
    class DeletePack(val pack: LibraryPack, val count: Int) : ElementsDialog()
}

/**
 * Stickers and saved elements, beside the page: docked, or floating wherever its title is dragged.
 * Tap an element to insert it, or hold and drag it: onto the page to insert it there, or onto another
 * one of its pack to take that place. Its ⋮, or holding without dragging, shows its menu. Fills the pane, but only the panel takes touches.
 */
@Composable
internal fun ElementsPanel(
    tab: String,
    onTab: (String) -> Unit,
    place: ElementsPlace,
    onPlace: (ElementsPlace) -> Unit,
    /** Docks on the left (the toolbar is on the right). */
    left: Boolean,
    top: Dp,
    bottom: Dp,
    /** [at]: where it was dropped, in pixels of the pane; null = in the middle. */
    onInsert: (LibraryItem, at: Offset?) -> Unit,
    /** Where the panel is on the screen; null once it's gone. */
    onPlaced: (Rect?) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    val library = app.elements
    val index by library.state.collectAsState()
    UnreadNote(library)
    val copies by app.clipboard.entries.collectAsState()
    val scope = rememberCoroutineScope()
    val c = Oi.colors
    val shownTab = index.tabOr(tab)
    val pack = index.packs.firstOrNull { it.id == shownTab }
    var query by remember { mutableStateOf("") }
    var dialog by remember { mutableStateOf<ElementsDialog?>(null) }
    var menuOf by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var dragged by remember { mutableStateOf<Pair<LibraryItem, Offset>?>(null) }
    // Where the tiles in view are, and the one whose place the dragged one would take.
    val tiles = remember { HashMap<String, LayoutCoordinates>() }
    var target by remember { mutableStateOf<String?>(null) }
    var pane by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val place_ by rememberUpdatedState(place)
    fun say(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    fun edit(action: ElementLibrary.() -> Unit) {
        app.appScope.launch(DiskDispatcher) {
            runCatching { library.action() }.onFailure { withContext(Dispatchers.Main) { say("That couldn't be saved") } }
        }
    }

    fun import(uris: List<Uri>) {
        if (uris.isEmpty()) return
        busy = true
        app.appScope.launch(Dispatchers.Main) {
            val into = pack?.id ?: index.packs.firstOrNull { it.name == MY_STICKERS }?.id ?: withContext(DiskDispatcher) { runCatching { library.addPack(MY_STICKERS).id }.getOrNull() }
            var failed = 0
            // One at a time: big pictures take a lot of memory while they're read.
            if (into != null) for (uri in uris) {
                val sticker = withContext(Dispatchers.IO) { runCatching { StickerImport.read(context.contentResolver, uri) to StickerImport.nameOf(context.contentResolver, uri) }.getOrNull() }
                val done = sticker != null && withContext(DiskDispatcher) { runCatching { library.addImage(sticker.first.bytes, sticker.first.type, sticker.first.width, sticker.first.height, sticker.second, into) }.isSuccess }
                if (!done) failed++
            }
            busy = false
            if (into == null || failed == uris.size) say(if (uris.size == 1) "Couldn't open that picture" else "Couldn't open those pictures")
            else { onTab(into); if (failed > 0) say("$failed of ${uris.size} pictures couldn't be opened") }
        }
    }
    val pickPictures = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { import(it) }
    val pickPack = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        app.appScope.launch(Dispatchers.Main) {
            // Reading a big pack takes long: only moving it into the library waits for, and holds up, saving notes.
            val result = runCatching {
                val unpacked = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)!!.use(library::unpack) }
                try { withContext(DiskDispatcher) { library.add(unpacked) } } finally { withContext(Dispatchers.IO) { unpacked.delete() } }
            }
            busy = false
            result.onSuccess { r ->
                onTab(r.pack.id)
                say(if (r.skipped == 0) "“${r.pack.name}” added" else "“${r.pack.name}” added without ${r.skipped} damaged ${if (r.skipped == 1) "element" else "elements"}")
            }.onFailure { say((it as? java.io.IOException)?.message ?: "That pack couldn't be read") }
        }
    }
    var exporting by remember { mutableStateOf<String?>(null) }
    val savePack = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val id = exporting ?: return@rememberLauncherForActivityResult
        exporting = null
        if (uri == null) return@rememberLauncherForActivityResult
        app.appScope.launch(Dispatchers.Main) {
            val ok = afterSaves { runCatching { context.contentResolver.openOutputStream(uri, "wt")!!.use { library.exportPack(id, it) } }.isSuccess }
            say(if (ok) "Pack saved" else "The pack couldn't be saved")
        }
    }

    DisposableEffect(Unit) { onDispose { onPlaced(null) } }
    BackHandler(onBack = onClose)
    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { pane = it }) {
        val density = LocalDensity.current
        val margin = 6.dp
        val width = minOf(PANEL_WIDTH, maxWidth - margin * 2)
        val room = (maxHeight - top - bottom).coerceAtLeast(0.dp)
        val height = if (place.docked) room else minOf(FLOAT_HEIGHT, room)
        val freeX = with(density) { (maxWidth - width - margin * 2).toPx() }.coerceAtLeast(1f)
        val freeY = with(density) { (room - height).toPx() }.coerceAtLeast(1f)
        val x = if (place.docked) (if (left) 0f else freeX) else place.x.coerceIn(0f, 1f) * freeX
        val y = if (place.docked) 0f else place.y.coerceIn(0f, 1f) * freeY
        val shape = RoundedCornerShape(24.dp)
        val now by rememberUpdatedState(Offset(x, y))
        // Docked, it's as high as the room: undocked, it can move that much less than the room.
        val floatY by rememberUpdatedState(with(density) { (room - minOf(FLOAT_HEIGHT, room)).toPx() }.coerceAtLeast(1f))
        Column(
            Modifier
                .padding(horizontal = margin)
                .offset { IntOffset(x.roundToInt(), y.roundToInt() + top.roundToPx()) }
                .size(width, height)
                .onGloballyPositioned { onPlaced(it.onScreen()) }
                .shadow(20.dp, shape)
                .blockTouches()
                .clip(shape)
                .background(c.card)
                .border(1.dp, c.outline, shape),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .pointerInput(freeX) {
                        var at = Offset.Zero
                        detectDragGestures(onDragStart = { at = now }) { change, by ->
                            change.consume()
                            at += by
                            onPlace(ElementsPlace(docked = false, (at.x / freeX).coerceIn(0f, 1f), (at.y / floatY).coerceIn(0f, 1f)))
                        }
                    }
                    .padding(start = 16.dp, end = 10.dp, top = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("Stickers and elements", style = OiType.Section.copy(fontSize = 17.sp), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (!place.docked) OiIconButton(if (left) Sym.LeftPanelOpen else Sym.SplitscreenRight, "Dock at the side", { onPlace(place_.copy(docked = true)) }, size = 34.dp, iconSize = 18.dp)
                Box {
                    var menu by remember { mutableStateOf(false) }
                    OiIconButton(Sym.MoreVert, "Import and packs", { menu = true }, size = 34.dp, iconSize = 18.dp)
                    OiMenu(menu, { menu = false }, width = 250.dp) {
                        OiMenuItem("Import pictures", Sym.AddPhotoAlternate, onClick = { menu = false; pickPictures.launch(arrayOf("image/*")) }, description = "PNG, WebP, SVG and others")
                        OiMenuItem("Import a pack", Sym.Download, onClick = { menu = false; pickPack.launch(arrayOf("application/zip", "application/octet-stream")) })
                        if (index.hiddenCount > 0) OiMenuItem("Bring back built-in elements", Sym.RestartAlt, onClick = { menu = false; edit { showAllBuiltIn() } }, description = "${index.hiddenCount} deleted")
                        if (pack != null) {
                            OiMenuDivider()
                            OiMenuLabel(pack.name)
                            OiMenuItem("Export pack", Sym.IosShare, onClick = { menu = false; exporting = pack.id; savePack.launch("${fileName(pack.name)}.zip") })
                            OiMenuItem("Rename pack", Sym.Edit, onClick = { menu = false; dialog = ElementsDialog.RenamePack(pack) })
                            OiMenuItem("Delete pack", Sym.Delete, danger = true, onClick = { menu = false; dialog = ElementsDialog.DeletePack(pack, index.items.count { it.pack == pack.id }) })
                        }
                    }
                }
                OiIconButton(Sym.Close, "Close", onClose, size = 34.dp, iconSize = 18.dp)
            }
            OiSearchField(query, { query = it }, "Search names and tags", Modifier.fillMaxWidth().padding(horizontal = 14.dp), height = 40.dp)
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                fun pick(id: String) { query = ""; onTab(id) }
                val searching = query.isNotBlank()
                OiChip("Recent", !searching && shownTab == LibraryIndex.RECENT, { pick(LibraryIndex.RECENT) })
                OiChip("Favourites", !searching && shownTab == LibraryIndex.FAVOURITES, { pick(LibraryIndex.FAVOURITES) })
                OiChip("Built-in", !searching && shownTab == LibraryIndex.BUILT_IN, { pick(LibraryIndex.BUILT_IN) })
                for (p in index.packs) OiChip(p.name, !searching && shownTab == p.id, { pick(p.id) })
                OiChip("New pack", false, { dialog = ElementsDialog.NewPack() }, sym = Sym.Add)
            }
            val items = remember(index, copies, shownTab, query) { if (shownTab == LibraryIndex.RECENT && query.isBlank()) recentThings(index, copies) else index.shown(shownTab, query) }
            if (busy) Text("Importing…", style = OiType.Meta, color = c.textMuted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            if (items.isEmpty()) {
                Box(Modifier.fillMaxWidth().weight(1f).padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(
                        when {
                            query.isNotBlank() -> "Nothing found"
                            shownTab == LibraryIndex.RECENT -> "What you copy, insert or save shows up here."
                            shownTab == LibraryIndex.FAVOURITES -> "Tap the star on an element to keep it here."
                            else -> "This pack is empty. Import pictures from the ⋮ menu, or select something with the lasso and pick More → Add to library."
                        },
                        style = OiType.Meta.copy(fontSize = 13.sp), color = c.textMuted, textAlign = TextAlign.Center,
                    )
                }
            } else LazyVerticalGrid(
                GridCells.Fixed(3), Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, bottom = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Only a pack has an order of its own.
                val ordered = query.isBlank() && shownTab != LibraryIndex.RECENT && shownTab != LibraryIndex.FAVOURITES
                val tile: @Composable (LibraryItem) -> Unit = { item ->
                    DisposableEffect(item.id) { onDispose { tiles.remove(item.id) } }
                    fun tileAt(at: Offset): String? {
                        val whole = pane?.takeIf { it.isAttached } ?: return null
                        return items.firstOrNull { o -> o.id != item.id && o.pack == item.pack && tiles[o.id]?.takeIf { it.isAttached }?.let { whole.localBoundingBoxOf(it).contains(at) } == true }?.id
                    }
                    ElementTile(
                        item, index.packs, pane = { pane }, menu = menuOf == item.id, onMenu = { menuOf = if (it) item.id else null },
                        thumb = { ElementThumb(item, it) },
                        target = target == item.id, movable = ordered, onPlaced = { tiles[item.id] = it },
                        onTap = { onInsert(item, null) },
                        onDrag = { at ->
                            dragged = at?.let { item to it }
                            target = if (ordered && at != null) tileAt(at) else null
                        },
                        onDrop = { at ->
                            dragged = null
                            target = null
                            // Let go over the panel: on another tile it takes that place, elsewhere they changed their mind.
                            val l = now.x + with(density) { margin.toPx() }
                            val t = now.y + with(density) { top.toPx() }
                            val inside = at.x in l..l + with(density) { width.toPx() } && at.y in t..t + with(density) { height.toPx() }
                            if (!inside) onInsert(item, at)
                            else if (ordered) tileAt(at)?.let { other -> edit { place(item.id, other) } }
                        },
                        onEdit = ::edit, onDialog = { dialog = it },
                        onMove = { to -> edit { app.putInto(item, to) } },
                        onLeaveRecent = { edit { app.clipboard.leaveRecent(item.id.removePrefix(LibraryItem.COPY)) } },
                    )
                }
                if (query.isBlank() && shownTab == LibraryIndex.BUILT_IN) for (p in BuiltInElements.packs) {
                    item(key = p.id, span = { GridItemSpan(maxLineSpan) }) { Text(p.name, style = OiType.Caps, color = c.textFaint, modifier = Modifier.padding(top = 6.dp)) }
                    items(items.filter { it.pack == p.id }, key = { it.id }) { tile(it) }
                } else items(items, key = { it.id }) { tile(it) }
            }
        }
        dragged?.let { (item, at) ->
            val side = 96.dp
            // Over the page, not on a tile: in its own ink.
            ElementThumb(item, Modifier.offset { IntOffset(at.x.roundToInt() - side.roundToPx() / 2, at.y.roundToInt() - side.roundToPx() / 2) }.size(side), on = Color.White)
        }
    }

    when (val d = dialog) {
        null -> {}
        is ElementsDialog.Rename -> NameDialog("Rename element", d.item.name, "Rename", { name -> dialog = null; edit { rename(d.item.id, name) } }, { dialog = null })
        is ElementsDialog.Tags -> TagsDialog(d.item, { tags -> dialog = null; edit { setTags(d.item.id, tags) } }, { dialog = null })
        is ElementsDialog.Delete -> ConfirmDialog(
            "Delete “${d.item.name}”?",
            if (d.item.builtIn) "It came with Openink, so you can bring it back from the ⋮ menu at the top. Notes you used it in keep it."
            else "It's removed from the library for good. Notes you used it in keep it.",
            "Delete",
            onConfirm = { dialog = null; edit { delete(d.item.id) } }, onDismiss = { dialog = null },
        )
        is ElementsDialog.NewPack -> NameDialog("New pack", "", "Create", { name ->
            dialog = null
            scope.launch {
                val made = withContext(DiskDispatcher) { runCatching { library.addPack(name).also { p -> d.move?.let { app.putInto(it, p.id) } } }.getOrNull() }
                if (made != null) onTab(made.id) else say("That couldn't be saved")
            }
        }, { dialog = null })
        is ElementsDialog.RenamePack -> NameDialog("Rename pack", d.pack.name, "Rename", { name -> dialog = null; edit { renamePack(d.pack.id, name) } }, { dialog = null })
        is ElementsDialog.DeletePack -> ConfirmDialog(
            "Delete “${d.pack.name}”?",
            if (d.count == 0) "The pack is empty." else "The pack and the ${if (d.count == 1) "element" else "${d.count} elements"} in it are removed from the library for good. Notes you used them in keep them.",
            "Delete", onConfirm = { dialog = null; edit { deletePack(d.pack.id) } }, onDismiss = { dialog = null },
        )
    }
}

private const val MY_STICKERS = "My stickers"
private val PANEL_WIDTH = 340.dp
private val FLOAT_HEIGHT = 460.dp

private fun fileName(name: String) = name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").trim().ifEmpty { "Pack" }

/** A copy of one of the app's own elements in the user's pack [to]. */
private fun ElementLibrary.copyInto(item: LibraryItem, to: String) {
    val drawn = BuiltInElements.elements(item.id) ?: return
    copyBuiltIn(item.id, to) { out -> ClipboardHistory.render(emptyList(), drawn, assets, item.width, item.height).compress(Bitmap.CompressFormat.PNG, 100, out) }
}

/** [item] in the user's pack [to]: moved there, or a copy of it if it's one of the app's own or was only copied. */
private fun OpeninkApp.putInto(item: LibraryItem, to: String) {
    if (!item.copied) { if (item.builtIn) elements.copyInto(item, to) else elements.move(item.id, to); return }
    val id = item.id.removePrefix(LibraryItem.COPY)
    val copy = clipboard.read(id) ?: throw java.io.IOException("The copy is gone")
    val thumb = clipboard.thumbFile(id)
    val kept = elements.addSelection(copy.strokes, copy.elements, copy.assetDir, copy.width, copy.height, item.name, to, emptyList()) { out -> thumb.inputStream().use { it.copyTo(out) } }
    if (kept != null) clipboard.leaveRecent(id)
}

/** The library's recent things, with what was copied lately. */
internal fun recentThings(index: LibraryIndex, copies: List<ClipEntry>) = index.recent(copies.filter { it.recent }.map { it.asItem() }, System.currentTimeMillis())

/** One element. */
@Composable
internal fun ElementTile(
    item: LibraryItem, packs: List<LibraryPack>, pane: () -> LayoutCoordinates?,
    menu: Boolean, onMenu: (Boolean) -> Unit, onTap: () -> Unit,
    onDrag: (Offset?) -> Unit, onDrop: (Offset) -> Unit,
    onEdit: (ElementLibrary.() -> Unit) -> Unit, onDialog: (ElementsDialog) -> Unit,
    /** Into another pack (a copy, for one of the app's own). */
    onMove: (String) -> Unit,
    /** For something that was only copied: off the list. */
    onLeaveRecent: () -> Unit = {},
    thumb: @Composable (Modifier) -> Unit,
    /** What is being dragged would take this one's place. */
    target: Boolean, movable: Boolean, onPlaced: (LayoutCoordinates) -> Unit,
) {
    val c = Oi.colors
    val shape = RoundedCornerShape(14.dp)
    var here by remember { mutableStateOf<LayoutCoordinates?>(null) }
    // A finger that holds still trembles a little: that's no drag yet.
    val slop = LocalViewConfiguration.current.touchSlop * 1.5f
    val touch = LocalHapticFeedback.current
    var held by remember { mutableStateOf(false) }
    val drag by rememberUpdatedState(onDrag)
    val drop by rememberUpdatedState(onDrop)
    val openMenu by rememberUpdatedState(onMenu)
    Box {
        Column(
            Modifier
                .onGloballyPositioned { here = it; onPlaced(it) }
                .hoverName(item.name)
                .clip(shape)
                .border(if (target || held) 2.dp else 1.dp, if (target || held) c.primary else c.outline, shape)
                .background(if (target) c.primarySoft else c.field)
                .clickable(onClick = onTap)
                // After the tap, so a hold isn't taken for one.
                .pointerInput(item.id) {
                    var way = Offset.Zero
                    var at: Offset? = null
                    detectDragGesturesAfterLongPress(
                        // Felt and seen at once, so it's clear that it was held long enough.
                        onDragStart = { way = Offset.Zero; at = null; held = true; touch.performHapticFeedback(HapticFeedbackType.LongPress) },
                        onDragEnd = { held = false; at?.let { drop(it) } ?: openMenu(true) },
                        onDragCancel = { held = false; drag(null) },
                    ) { change, by ->
                        change.consume()
                        way += by
                        val tile = here
                        val whole = pane()
                        if (tile != null && whole != null && tile.isAttached && whole.isAttached && (at != null || way.getDistance() > slop)) {
                            at = whole.localPositionOf(tile, change.position).also { drag(it) }
                        }
                    }
                },
        ) {
            Box(Modifier.fillMaxWidth().aspectRatio(1.15f).background(elementPaper()), contentAlignment = Alignment.Center) {
                thumb(Modifier.fillMaxSize().padding(8.dp))
                val star = item.use.favourite
                // On a spot of its own, to be seen on any picture. What was only copied can't be a favourite yet.
                if (!item.copied) Box(Modifier.align(Alignment.TopEnd).padding(4.dp).size(22.dp).background(c.card.copy(alpha = 0.8f), CircleShape))
                if (!item.copied) Box(
                    Modifier.align(Alignment.TopEnd).size(30.dp).clip(CircleShape).clickable { onEdit { setFavourite(item.id, !star) } }
                        .semantics { contentDescription = if (star) "Remove ${item.name} from favourites" else "Add ${item.name} to favourites" },
                    contentAlignment = Alignment.Center,
                ) { SymIcon(Sym.Star, size = 16.dp, tint = if (star) Color(0xFFE0A100) else c.textMuted, filled = star) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(item.name, style = OiType.Meta.copy(fontSize = 11.5.sp), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 8.dp))
                Box(
                    Modifier.size(28.dp).clip(CircleShape).clickable { onMenu(true) }.semantics { contentDescription = "Options for ${item.name}" },
                    contentAlignment = Alignment.Center,
                ) { SymIcon(Sym.MoreVert, size = 16.dp, tint = c.textMuted) }
            }
        }
        var moving by remember(menu) { mutableStateOf(false) }
        OiMenu(menu, { onMenu(false) }, width = 220.dp) {
            if (moving) {
                OiMenuLabel(if (item.copied) "Save to" else if (item.builtIn) "Copy to" else "Move to")
                for (p in packs) OiMenuItem(p.name, Sym.Folder, selected = p.id == item.pack, onClick = { onMenu(false); onMove(p.id) })
                OiMenuItem("New pack", Sym.Add, onClick = { onMenu(false); onDialog(ElementsDialog.NewPack(item)) })
            } else if (item.copied) {
                OiMenuItem("Save to pack", Sym.DriveFileMove, onClick = { moving = true }, description = "Or it leaves this list after a few days")
                OiMenuItem("Remove from Recent", Sym.Close, onClick = { onMenu(false); onLeaveRecent() })
            } else {
                OiMenuItem(if (item.use.favourite) "Remove from favourites" else "Favourite", Sym.Star, onClick = { onMenu(false); onEdit { setFavourite(item.id, !item.use.favourite) } })
                if (!item.builtIn) {
                    OiMenuItem("Rename", Sym.Edit, onClick = { onMenu(false); onDialog(ElementsDialog.Rename(item)) })
                    OiMenuItem("Tags", Sym.Sell, onClick = { onMenu(false); onDialog(ElementsDialog.Tags(item)) })
                }
                if (movable) OiMenuItem("Move to the front", Sym.VerticalAlignTop, onClick = { onMenu(false); onEdit { place(item.id, null) } })
                OiMenuItem(if (item.builtIn) "Copy to pack" else "Move to pack", Sym.DriveFileMove, onClick = { moving = true })
                OiMenuDivider()
                OiMenuItem("Delete", Sym.Delete, danger = true, onClick = { onMenu(false); onDialog(ElementsDialog.Delete(item)) })
            }
        }
    }
}

@Composable
private fun TagsDialog(item: LibraryItem, onSave: (List<String>) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(item.tags.joinToString(", ").let { TextFieldValue(it, TextRange(it.length)) }) }
    fun save() = onSave(LibraryIndex.tagsOf(text.text))
    OiDialog(onDismiss) {
        OiDialogTitle("Tags", item.name)
        OiTextField(text, { text = it }, placeholder = "exam, biology, cells", onDone = ::save)
        OiDialogActions {
            OiButton("Cancel", onDismiss, kind = OiButtonKind.Secondary)
            OiButton("Save", ::save)
        }
    }
}

/** Lasso → More → Add to library: what it looks like, its name, pack and tags. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SaveToLibraryDialog(
    content: ClipContent,
    /** The notebook is locked, but the library isn't. */
    locked: Boolean,
    lastPack: String,
    onSaved: (LibraryItem) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    val library = app.elements
    val index by library.state.collectAsState()
    val scope = rememberCoroutineScope()
    val c = Oi.colors
    var name by remember { mutableStateOf(ClipboardHistory.labelOf(content.strokes, content.elements).let { TextFieldValue(it, TextRange(0, it.length)) }) }
    var tags by remember { mutableStateOf(TextFieldValue("")) }
    // null: a new pack, named by [newPack].
    var pack by remember { mutableStateOf(index.packs.firstOrNull { it.id == lastPack }?.id ?: index.packs.firstOrNull()?.id) }
    var newPack by remember { mutableStateOf(TextFieldValue(if (index.packs.isEmpty()) "My elements" else "")) }
    var saving by remember { mutableStateOf(false) }
    val clean = remember(content) { io.github.parthkinkar.openink.storage.LibraryClean.elements(content.elements) }
    val picture by produceState<Bitmap?>(null, content) {
        value = withContext(Dispatchers.IO) { runCatching { ClipboardHistory.render(content.strokes, clean, content.assetDir, content.width, content.height) }.getOrNull() }
    }
    val ready = !saving && name.text.isNotBlank() && (pack != null || newPack.text.isNotBlank())
    fun save() {
        if (!ready) return
        saving = true
        val drawn = picture
        scope.launch {
            val item = withContext(DiskDispatcher) {
                runCatching {
                    val into = pack ?: library.addPack(newPack.text).id
                    library.addSelection(
                        content.strokes, content.elements, content.assetDir, content.width, content.height,
                        name.text, into, LibraryIndex.tagsOf(tags.text),
                    ) { out -> (drawn ?: ClipboardHistory.render(content.strokes, clean, content.assetDir, content.width, content.height)).compress(Bitmap.CompressFormat.PNG, 100, out) }
                }.getOrNull()
            }
            saving = false
            if (item != null) { Toast.makeText(context, "Saved to the library", Toast.LENGTH_SHORT).show(); onSaved(item) }
            else Toast.makeText(context, "That couldn't be saved", Toast.LENGTH_SHORT).show()
        }
    }
    OiDialog(onDismiss, gap = 14.dp) {
        OiDialogTitle("Add to library")
        Box(Modifier.fillMaxWidth().height(150.dp).clip(RoundedCornerShape(14.dp)).background(elementPaper()).border(1.dp, c.outline, RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
            picture?.let { ElementPicture(it, "Preview", Modifier.fillMaxSize().padding(12.dp)) }
        }
        OiTextField(name, { name = it }, placeholder = "Name", onDone = ::save)
        Text("Pack", style = OiType.Caps, color = c.textFaint)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (p in index.packs) OiChip(p.name, pack == p.id, { pack = p.id })
            OiChip("New pack", pack == null, { pack = null }, sym = Sym.Add)
        }
        if (pack == null) OiTextField(newPack, { newPack = it }, placeholder = "Name of the new pack", onDone = ::save)
        OiTextField(tags, { tags = it }, placeholder = "Tags, like exam, biology", onDone = ::save)
        val leaves = content.elements.any { it is LinkMarkElement && it.url == null || it is TaskMarkElement || it is RecordingMarkElement }
        if (leaves) Text("Links to pages and notebooks, task ticks and recordings stay behind.", style = OiType.Meta, color = c.textMuted)
        if (locked) Text("This notebook is locked, but the library isn't: what you save can be seen without unlocking.", style = OiType.Meta, color = c.danger)
        OiDialogActions {
            OiButton("Cancel", onDismiss, kind = OiButtonKind.Secondary)
            OiButton("Save", ::save, enabled = ready)
        }
    }
}
