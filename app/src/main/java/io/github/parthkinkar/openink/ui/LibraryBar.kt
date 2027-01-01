package io.github.parthkinkar.openink.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.storage.DiskDispatcher
import io.github.parthkinkar.openink.storage.ElementLibrary
import io.github.parthkinkar.openink.storage.LibraryItem
import kotlinx.coroutines.withContext

/** The library beside the toolbar: its recent things, and a button for the whole of it. */
@Composable
internal fun LibraryBar(vertical: Boolean, panelOpen: Boolean, onInsert: (LibraryItem) -> Unit, onDrop: (LibraryItem, Offset) -> Unit, onPanel: () -> Unit) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val index by app.elements.state.collectAsState()
    UnreadNote(app.elements)
    val copies by app.clipboard.entries.collectAsState()
    val items = remember(index, copies) { recentThings(index, copies).take(BAR_ITEMS) }
    LibraryBar(items, vertical, panelOpen, onInsert, onDrop, onPanel) { item, modifier, on -> ElementThumb(item, modifier, on) }
}

/** Says once that a part of the library couldn't be read. */
@Composable
internal fun UnreadNote(library: ElementLibrary) {
    val context = LocalContext.current
    LaunchedEffect(library) {
        if (withContext(DiskDispatcher) { library.takeNote() }) Toast.makeText(context, "Some of your stickers couldn't be read. Openink keeps them, and new ones are backed up as usual.", Toast.LENGTH_LONG).show()
    }
}

/**
 * [items] in a line that scrolls, newest first: a tap inserts one. Held, or pulled off the bar, it's
 * dragged: [onDrop] gets the place on the screen where it was let go, unless that was on the bar.
 * The button at the end stays where it is.
 */
@Composable
internal fun LibraryBar(
    items: List<LibraryItem>, vertical: Boolean, panelOpen: Boolean, onInsert: (LibraryItem) -> Unit, onDrop: (LibraryItem, Offset) -> Unit, onPanel: () -> Unit,
    /** Draws a picture so that it's seen on that colour. */
    thumb: @Composable (LibraryItem, Modifier, on: Color) -> Unit,
) {
    val c = Oi.colors
    val list = rememberLazyListState()
    // What was just used or copied comes first: keep it in view, unless the user has scrolled on.
    LaunchedEffect(items.firstOrNull()?.id) { if (list.firstVisibleItemIndex <= 1) list.scrollToItem(0) }
    var bar by remember { mutableStateOf(Rect.Zero) }
    var dragged by remember { mutableStateOf<Pair<LibraryItem, Offset>?>(null) }
    val tile: @Composable (LibraryItem) -> Unit = { item ->
        val shape = RoundedCornerShape(10.dp)
        Box(
            Modifier.dragAway(
                item.id, pull = if (vertical) Orientation.Horizontal else Orientation.Vertical,
                // One at a time: another finger on another tile is ignored.
                canStart = { dragged == null },
                onMove = { if (dragged == null || dragged?.first?.id == item.id) dragged = item to it },
                onEnd = { dropped ->
                    val at = dragged?.takeIf { it.first.id == item.id }?.second
                    if (at != null) dragged = null
                    // Back on the bar: they changed their mind.
                    if (dropped && at != null && !bar.contains(at)) onDrop(item, at)
                },
            ).alpha(if (dragged?.first?.id == item.id) 0.35f else 1f).hoverName(item.name).size(34.dp).clip(shape).background(elementPaper()).border(1.dp, c.outline, shape)
                .clickable { onInsert(item) }.semantics { contentDescription = "Insert ${item.name}" },
        ) { thumb(item, Modifier.fillMaxSize().padding(4.dp), elementPaper()) }
    }
    val whole: @Composable () -> Unit = {
        Box(
            Modifier.hoverName("Whole library").size(32.dp).clip(CircleShape).background(if (panelOpen) c.primarySoft else c.field)
                .clickable(onClick = onPanel).semantics { contentDescription = "Whole library" },
            contentAlignment = Alignment.Center,
        ) { SymIcon(Sym.Tune, size = 18.dp, tint = if (panelOpen) c.onPrimarySoft else c.textMuted) }
    }
    Box(Modifier.onGloballyPositioned { bar = it.onScreen() }) {
    FloatingBar {
        if (vertical) {
            Column(Modifier.padding(vertical = 8.dp, horizontal = 4.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
                if (items.isNotEmpty()) {
                    LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = BAR_LENGTH).fadedEnds(list, true), list, PaddingValues(0.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { items(items, key = { it.id }) { tile(it) } }
                    BarDivider(true)
                }
                whole()
            }
        } else {
            Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                if (items.isNotEmpty()) {
                    LazyRow(Modifier.weight(1f, fill = false).widthIn(max = BAR_LENGTH).fadedEnds(list, false), list, PaddingValues(0.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { items(items, key = { it.id }) { tile(it) } }
                } else {
                    Text("What you copy or insert shows up here", style = OiType.Meta, color = c.textMuted, modifier = Modifier.weight(1f, fill = false).padding(start = 6.dp, end = 2.dp))
                }
                BarDivider(false)
                whole()
            }
        }
    }
    // Over the page, not on a tile: in its own ink, like the panel's.
    dragged?.let { (item, at) -> Dragged(at, bar.topLeft) { thumb(item, Modifier.size(80.dp), Color.White) } }
    }
}

/** Fades out at an end where there's more. */
private fun Modifier.fadedEnds(list: LazyListState, vertical: Boolean) = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
    drawContent()
    val part = (24.dp.toPx() / maxOf(if (vertical) size.height else size.width, 1f)).coerceAtMost(0.5f)
    val stops = arrayOf(
        0f to if (list.canScrollBackward) Color.Transparent else Color.Black, part to Color.Black,
        1f - part to Color.Black, 1f to if (list.canScrollForward) Color.Transparent else Color.Black,
    )
    drawRect(if (vertical) Brush.verticalGradient(*stops) else Brush.horizontalGradient(*stops), blendMode = BlendMode.DstIn)
}

private const val BAR_ITEMS = 30
private val BAR_LENGTH = 380.dp
