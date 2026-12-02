package io.github.parthkinkar.openink.ui

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AllInclusive
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.canvas.Brushes
import io.github.parthkinkar.openink.canvas.PagedCanvasView
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.model.NotebookMeta
import io.github.parthkinkar.openink.storage.DiskDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext

/** A centred panel over the editor with a title and a close button, like Settings. */
@Composable
fun OverlayPanel(title: String, onClose: () -> Unit, content: @Composable () -> Unit) {
    BackHandler(onBack = onClose)
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.4f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            tonalElevation = 2.dp,
            shadowElevation = 12.dp,
            modifier = Modifier
                .widthIn(max = 900.dp)
                .fillMaxWidth(0.92f)
                .fillMaxHeight(0.9f)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        ) {
            Column {
                Row(Modifier.padding(start = 24.dp, end = 8.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
                    IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, contentDescription = "Close") }
                }
                content()
            }
        }
    }
}

/** Page thumbnails render one at a time, off the main thread (an Ink renderer isn't thread-safe). */
@OptIn(ExperimentalCoroutinesApi::class)
private val thumbnailThread = Dispatchers.Default.limitedParallelism(1)
private val thumbnailRenderer by lazy { Brushes.createOffscreenRenderer() }

/**
 * Page manager: a thumbnail of every page; tap one to go to it. The current page is outlined.
 * Thumbnails are drawn as they scroll into view.
 */
@Composable
fun PageManagerPanel(canvas: PagedCanvasView, onClose: () -> Unit) {
    val pages = remember { canvas.pageList() }
    val current = remember { canvas.currentPageIndex() }
    OverlayPanel("Pages (${pages.size})", onClose) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(150.dp),
            state = rememberLazyGridState(initialFirstVisibleItemIndex = current),
            contentPadding = PaddingValues(20.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            itemsIndexed(pages, key = { _, page -> page.id }) { i, page ->
                val thumbnail by produceState<ImageBitmap?>(null, page.id) {
                    val job = canvas.pageThumbnailJob(i) ?: return@produceState
                    value = withContext(thumbnailThread) { job(thumbnailRenderer, 300).asImageBitmap() }
                }
                val selected = i == current
                Column(
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { canvas.goToPage(i); onClose() }
                        .padding(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // Each page keeps its own shape (portrait, landscape, slides…) inside a common cell.
                    Box(Modifier.fillMaxWidth().aspectRatio(0.75f), contentAlignment = Alignment.Center) {
                        Box(
                            Modifier
                                .aspectRatio(page.style.width / page.style.height)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(page.style.paperArgb))
                                .border(
                                    if (selected) 3.dp else 1.dp,
                                    if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                    RoundedCornerShape(6.dp),
                                ),
                        ) {
                            thumbnail?.let { Image(it, contentDescription = "Page ${i + 1}", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
                        }
                    }
                    Text(
                        "${i + 1}",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }
    }
}

/**
 * Note picker: a menu of recently opened notebooks, then the other notebooks in the current
 * notebook's folder. Picking one switches to it without going back to the library.
 */
@Composable
fun NotePickerMenu(currentId: String, expanded: Boolean, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val library by app.library.state.collectAsState()
    val settings by app.settings.state.collectAsState()
    val current = library.notebook(currentId)

    val recent = settings.recentNotebooks.filter { it != currentId }.mapNotNull { library.notebook(it) }.take(5)
    val sameFolder = library.notebooksIn(current?.folderId).filter { it.id != currentId && it !in recent }
    val folderName = current?.folderId?.let { library.folder(it)?.name } ?: "Library"

    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss, modifier = Modifier.widthIn(min = 280.dp, max = 360.dp)) {
        if (recent.isEmpty() && sameFolder.isEmpty()) {
            Text(
                "No other notebooks yet",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
        if (recent.isNotEmpty()) {
            PickerLabel("Recent")
            recent.forEach { NoteRow(it) { onDismiss(); onPick(it.id) } }
        }
        if (sameFolder.isNotEmpty()) {
            if (recent.isNotEmpty()) HorizontalDivider()
            PickerLabel("In $folderName")
            sameFolder.forEach { NoteRow(it) { onDismiss(); onPick(it.id) } }
        }
    }
}

@Composable
private fun PickerLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
}

@Composable
private fun NoteRow(notebook: NotebookMeta, onClick: () -> Unit) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val thumbnail by produceState<ImageBitmap?>(null, notebook.id, notebook.modifiedAt) {
        value = withContext(DiskDispatcher) {
            val file = app.notebookStore.thumbnailFile(notebook.id)
            if (!file.exists()) null
            else BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = 4 })?.asImageBitmap()
        }
    }
    DropdownMenuItem(
        onClick = onClick,
        leadingIcon = {
            Box(
                Modifier.size(width = 34.dp, height = 46.dp).clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(4.dp)),
            ) {
                thumbnail?.let { Image(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            }
        },
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(notebook.title.ifBlank { "Untitled" }, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (notebook.kind == NotebookKind.CANVAS) {
                    Icon(Icons.Outlined.AllInclusive, contentDescription = "Infinite canvas", modifier = Modifier.padding(start = 6.dp).size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
    )
}
