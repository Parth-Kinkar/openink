package io.github.parthkinkar.openink.ui

import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import android.net.Uri
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.DriveFileMove
import androidx.compose.material.icons.outlined.AllInclusive
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.NoteAdd
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.model.Folder
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.model.NotebookMeta
import io.github.parthkinkar.openink.model.Paper
import io.github.parthkinkar.openink.storage.DiskDispatcher
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/** What a menu or dialog is acting on. */
private sealed interface Target {
    val id: String
    val name: String
    data class FolderItem(val folder: Folder) : Target {
        override val id get() = folder.id
        override val name get() = folder.name
    }
    data class NotebookItem(val notebook: NotebookMeta) : Target {
        override val id get() = notebook.id
        override val name get() = notebook.title
    }
}

private sealed interface DialogState {
    data object NewFolder : DialogState
    data object NewNotebook : DialogState
    data class Rename(val target: Target) : DialogState
    data class Move(val target: Target) : DialogState
    data class Delete(val target: Target) : DialogState
    data class ExportPdf(val notebook: NotebookMeta) : DialogState
}

@Composable
fun LibraryScreen(
    folderId: String?,
    onOpenFolder: (String?) -> Unit,
    onOpenNotebook: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onImportPdfs: (List<Uri>, folderId: String?) -> Unit,
) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val library = app.library
    val state by library.state.collectAsState()
    var dialog by remember { mutableStateOf<DialogState?>(null) }

    // A folder deleted elsewhere (or a bad id) falls back to the top level.
    val folder = state.folder(folderId)
    val currentId = folder?.id

    BackHandler(enabled = currentId != null) { onOpenFolder(folder?.parentId) }

    val folders = state.foldersIn(currentId)
    val notebooks = state.notebooksIn(currentId)
    // Android's file picker, PDFs only, one or several (long-press to pick more); they become new
    // notebooks in this folder (with several, the import asks: one each, or merged into one).
    val pickPdfs = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) onImportPdfs(uris.distinct(), currentId)
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow)) {
        Header(
            path = state.pathTo(currentId),
            onOpenFolder = onOpenFolder,
            onNewFolder = { dialog = DialogState.NewFolder },
            onNewNotebook = { dialog = DialogState.NewNotebook },
            onImportPdf = { pickPdfs.launch(arrayOf("application/pdf")) },
            onOpenSettings = onOpenSettings,
        )

        if (folders.isEmpty() && notebooks.isEmpty()) {
            EmptyState(isTopLevel = currentId == null, modifier = Modifier.weight(1f))
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 168.dp),
                contentPadding = PaddingValues(24.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                modifier = Modifier.weight(1f),
            ) {
                if (folders.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) { SectionLabel("Folders") }
                    items(folders, key = { it.id }) { f ->
                        FolderCard(
                            folder = f,
                            itemCount = state.itemCount(f.id),
                            onOpen = { onOpenFolder(f.id) },
                            onAction = { dialog = it },
                        )
                    }
                }
                if (notebooks.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) { SectionLabel("Notebooks") }
                    items(notebooks, key = { it.id }) { n ->
                        NotebookCard(
                            notebook = n,
                            onOpen = { onOpenNotebook(n.id) },
                            onAction = { dialog = it },
                        )
                    }
                }
            }
        }
    }

    when (val d = dialog) {
        null -> Unit
        DialogState.NewFolder -> NameDialog(
            title = "New folder",
            initial = "New folder",
            confirmLabel = "Create",
            onConfirm = { library.createFolder(it, currentId); dialog = null },
            onDismiss = { dialog = null },
        )
        DialogState.NewNotebook -> NewNotebookDialog(
            initialStyle = app.settings::newNotebookStyle,
            onCreate = { title, style, kind ->
                // The next new notebook of this kind starts with the same layout.
                app.settings.saveNewNotebookStyle(kind, style)
                val nb = library.createNotebook(title, currentId, style, kind)
                dialog = null
                onOpenNotebook(nb.id)
            },
            onDismiss = { dialog = null },
        )
        is DialogState.Rename -> NameDialog(
            title = "Rename",
            initial = d.target.name,
            confirmLabel = "Rename",
            onConfirm = { name ->
                when (val t = d.target) {
                    is Target.FolderItem -> library.renameFolder(t.id, name)
                    is Target.NotebookItem -> library.renameNotebook(t.id, name)
                }
                dialog = null
            },
            onDismiss = { dialog = null },
        )
        is DialogState.Move -> MoveDialog(
            itemName = d.target.name,
            library = state,
            currentFolderId = currentId,
            excluded = (d.target as? Target.FolderItem)?.let { state.subtreeIds(it.id) }.orEmpty(),
            onMove = { dest ->
                when (val t = d.target) {
                    is Target.FolderItem -> library.moveFolder(t.id, dest)
                    is Target.NotebookItem -> library.moveNotebook(t.id, dest)
                }
                dialog = null
            },
            onDismiss = { dialog = null },
        )
        is DialogState.ExportPdf -> ExportPdfDialog(
            notebookId = d.notebook.id,
            title = d.notebook.title,
            kind = d.notebook.kind,
            onDismiss = { dialog = null },
        )
        is DialogState.Delete -> {
            val t = d.target
            val message = when (t) {
                is Target.FolderItem -> {
                    val inside = state.subtreeIds(t.id)
                    val nbCount = state.notebooks.count { it.folderId in inside }
                    val subCount = inside.size - 1
                    "\"${t.name}\" and everything in it ($subCount subfolder(s), $nbCount notebook(s)) will be deleted. This can't be undone."
                }
                is Target.NotebookItem -> "\"${t.name}\" and all its pages will be deleted. This can't be undone."
            }
            ConfirmDialog(
                title = "Delete?",
                message = message,
                confirmLabel = "Delete",
                onConfirm = {
                    when (t) {
                        is Target.FolderItem -> library.deleteFolder(t.id)
                        is Target.NotebookItem -> library.deleteNotebook(t.id)
                    }
                    dialog = null
                },
                onDismiss = { dialog = null },
            )
        }
    }
}

@Composable
private fun Header(
    path: List<Folder>,
    onOpenFolder: (String?) -> Unit,
    onNewFolder: () -> Unit,
    onNewNotebook: () -> Unit,
    onImportPdf: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Surface(shadowElevation = 1.dp) {
        Row(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (path.isNotEmpty()) {
                IconButton(onClick = { onOpenFolder(path.last().parentId) }) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Up one folder")
                }
            } else {
                Spacer(Modifier.width(12.dp))
            }
            // Breadcrumb: Library › Uni › Physics. Each part opens that folder.
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Crumb("Library", isLast = path.isEmpty()) { onOpenFolder(null) }
                path.forEachIndexed { i, f ->
                    Icon(
                        Icons.Outlined.ChevronRight, contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Crumb(f.name, isLast = i == path.lastIndex) { onOpenFolder(f.id) }
                }
            }
            TextButton(onClick = onImportPdf) {
                Icon(Icons.Outlined.PictureAsPdf, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Import PDF")
            }
            TextButton(onClick = onNewFolder) {
                Icon(Icons.Outlined.CreateNewFolder, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("New folder")
            }
            Spacer(Modifier.width(8.dp))
            FilledTonalButton(onClick = onNewNotebook) {
                Icon(Icons.Outlined.NoteAdd, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("New notebook")
            }
            Spacer(Modifier.width(4.dp))
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Outlined.Settings, contentDescription = "Settings")
            }
        }
    }
}

@Composable
private fun Crumb(label: String, isLast: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = !isLast) {
        Text(
            label,
            style = if (isLast) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
            fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Normal,
            color = if (isLast) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
            maxLines = 1,
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun EmptyState(isTopLevel: Boolean, modifier: Modifier) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                if (isTopLevel) "No notebooks yet" else "This folder is empty",
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.size(4.dp))
            Text(
                "Create a notebook or a folder with the buttons at the top.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FolderCard(folder: Folder, itemCount: Int, onOpen: () -> Unit, onAction: (DialogState) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(16.dp),
        tonalElevation = 1.dp,
        shadowElevation = 1.dp,
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(onClick = onOpen, onLongClick = { menu = true }),
    ) {
        Row(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Outlined.Folder, contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(folder.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (itemCount == 1) "1 item" else "$itemCount items",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            ItemMenu(menu, onOpenChange = { menu = it }, target = Target.FolderItem(folder), onAction = onAction)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NotebookCard(notebook: NotebookMeta, onOpen: () -> Unit, onAction: (DialogState) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val app = LocalContext.current.applicationContext as OpeninkApp
    // Reload the thumbnail whenever the notebook is saved.
    val thumbnail by produceState<ImageBitmap?>(null, notebook.id, notebook.modifiedAt) {
        value = withContext(DiskDispatcher) {
            val file = app.notebookStore.thumbnailFile(notebook.id)
            if (file.exists()) BitmapFactory.decodeFile(file.path)?.asImageBitmap() else null
        }
    }

    Column(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(onClick = onOpen, onLongClick = { menu = true }),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(Paper.WIDTH / Paper.HEIGHT)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surface)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp)),
        ) {
            thumbnail?.let {
                Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            if (notebook.kind == NotebookKind.CANVAS) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp),
                ) {
                    Row(Modifier.padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.AllInclusive, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Canvas", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(start = 4.dp, top = 6.dp)) {
                Text(notebook.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(notebook.modifiedAt)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            ItemMenu(menu, onOpenChange = { menu = it }, target = Target.NotebookItem(notebook), onAction = onAction)
        }
    }
}

/** The ⋮ menu on a card (also opened by long-pressing the card). */
@Composable
private fun ItemMenu(open: Boolean, onOpenChange: (Boolean) -> Unit, target: Target, onAction: (DialogState) -> Unit) {
    Box {
        IconButton(onClick = { onOpenChange(true) }) {
            Icon(Icons.Outlined.MoreVert, contentDescription = "More options for ${target.name}")
        }
        DropdownMenu(expanded = open, onDismissRequest = { onOpenChange(false) }) {
            DropdownMenuItem(
                text = { Text("Rename") },
                leadingIcon = { Icon(Icons.Outlined.DriveFileRenameOutline, null) },
                onClick = { onOpenChange(false); onAction(DialogState.Rename(target)) },
            )
            DropdownMenuItem(
                text = { Text("Move to…") },
                leadingIcon = { Icon(Icons.AutoMirrored.Outlined.DriveFileMove, null) },
                onClick = { onOpenChange(false); onAction(DialogState.Move(target)) },
            )
            if (target is Target.NotebookItem) {
                DropdownMenuItem(
                    text = { Text("Export as PDF") },
                    leadingIcon = { Icon(Icons.Outlined.PictureAsPdf, null) },
                    onClick = { onOpenChange(false); onAction(DialogState.ExportPdf(target.notebook)) },
                )
            }
            DropdownMenuItem(
                text = { Text("Delete") },
                leadingIcon = { Icon(Icons.Outlined.Delete, null) },
                onClick = { onOpenChange(false); onAction(DialogState.Delete(target)) },
            )
        }
    }
}
