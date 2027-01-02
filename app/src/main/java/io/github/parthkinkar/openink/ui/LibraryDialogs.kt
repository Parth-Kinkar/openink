package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.model.Folder
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.model.NotebookMeta
import io.github.parthkinkar.openink.model.PageStyle
import io.github.parthkinkar.openink.storage.LibraryRepository

/** What a menu or dialog is acting on. */
internal sealed interface Target {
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

internal sealed interface DialogState {
    data class NewFolder(val parentId: String?) : DialogState
    data class NewNotebook(val folderId: String?, val kind: NotebookKind) : DialogState
    data class Rename(val target: Target) : DialogState
    data class Move(val target: Target) : DialogState
    data class Delete(val target: Target) : DialogState
    data class Export(val notebook: NotebookMeta) : DialogState
    data class Lock(val notebook: NotebookMeta) : DialogState
    data class RemoveLock(val notebook: NotebookMeta) : DialogState
    data class FolderColor(val folder: Folder) : DialogState
    data object MoveMany : DialogState
    data object DeleteMany : DialogState
    data class ExportMany(val notebooks: List<NotebookMeta>) : DialogState
    data class Tags(val target: Target) : DialogState
    data object TagsMany : DialogState
    data object ManageTags : DialogState
}

/** The New menu (sidebar New button, rail + button): notebook, canvas, PDF, folder. */
@Composable
internal fun NewMenuItems(onNotebook: () -> Unit, onCanvas: () -> Unit, onPdf: () -> Unit, onPdfFolder: () -> Unit, onFolder: () -> Unit) {
    Column(Modifier.width(284.dp).padding(vertical = 0.dp)) {
        OiMenuItem("Notebook", Sym.Description, onNotebook, description = "Pages, like a paper notebook", iconBox = Color(0x335C8DF6), iconTint = Color(0xFF86A8FF))
        OiMenuItem("Infinite canvas", Sym.AllOut, onCanvas, description = "Endless space in every direction", iconBox = Color(0x33B86EF0), iconTint = Color(0xFFC98AF5))
        OiMenuItem("Import PDF", Sym.PictureAsPdf, onPdf, description = "Write on slides, papers, books", iconBox = Color(0x33F0616D), iconTint = Color(0xFFFF8A92))
        OiMenuItem("Import folder", Sym.FolderOpen, onPdfFolder, description = "Its subfolders, a notebook per PDF", iconBox = Color(0x333DD68C), iconTint = Color(0xFF5FE3A3))
        OiMenuDivider()
        OiMenuItem("Folder", Sym.CreateNewFolder, onFolder, iconBox = Color(0x33F59E42), iconTint = Color(0xFFFFB46B))
    }
}

/** The ⋯ (folder) or ⋮ (notebook) button on a card, with its menu. */
@Composable
internal fun ItemMenuButton(state: LibraryRepository.State, library: LibraryRepository, target: Target, onAction: (DialogState) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val folder = target is Target.FolderItem
    Box {
        OiIconButton(
            if (folder) Sym.MoreHoriz else Sym.MoreVert, "More options for ${target.name}", { open = true },
            size = 32.dp, iconSize = 20.dp, background = Color.Transparent,
        )
        OiMenu(open, { open = false }) {
            fun act(d: DialogState) { open = false; onAction(d) }
            when (target) {
                is Target.FolderItem -> {
                    val colourTag = state.tagsOf(target.folder.tags).firstOrNull { it.colorArgb != null }
                    if (colourTag != null) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(12.dp).clip(CircleShape).background(Color(colourTag.colorArgb!!)))
                            Spacer(Modifier.width(10.dp))
                            Text("Colour from tag “${colourTag.name}”", style = OiType.Meta, color = Oi.colors.textMuted)
                        }
                    } else {
                        val current = state.folderColor(target.folder).toArgb()
                        Row(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FolderColors.forEachIndexed { i, col ->
                                SwatchDot(col, col.toArgb() == current, 24.dp) {
                                    open = false
                                    library.setFolderColor(target.id, if (i == 0) null else col.toArgb())
                                }
                            }
                            WheelDot(24.dp) { act(DialogState.FolderColor(target.folder)) }
                        }
                    }
                    OiMenuDivider()
                }
                is Target.NotebookItem -> {
                    val fav = target.notebook.favorite
                    OiMenuItem(if (fav) "Remove from favourites" else "Add to favourites", Sym.Star, { open = false; library.setFavorite(target.id, !fav) }, iconTint = OiAccent.Star)
                }
            }
            OiMenuItem("Tags…", Sym.Sell, { act(DialogState.Tags(target)) })
            if (target is Target.NotebookItem) OiMenuDivider()
            OiMenuItem("Rename", Sym.Edit, { act(DialogState.Rename(target)) })
            OiMenuItem("Move to…", Sym.DriveFileMove, { act(DialogState.Move(target)) })
            if (target is Target.NotebookItem) {
                if (state.isLocked(target.id)) OiMenuItem("Remove lock", Sym.LockOpen, { act(DialogState.RemoveLock(target.notebook)) })
                else OiMenuItem("Lock…", Sym.Lock, { act(DialogState.Lock(target.notebook)) })
            }
            if (target is Target.NotebookItem) OiMenuItem("Export…", Sym.IosShare, { act(DialogState.Export(target.notebook)) })
            OiMenuDivider()
            OiMenuItem(if (folder) "Delete folder" else "Delete", Sym.Delete, { act(DialogState.Delete(target)) }, danger = true)
        }
    }
}

@Composable
internal fun SwatchDot(color: Color, selected: Boolean, size: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    Box(
        Modifier.size(size).clip(CircleShape).background(color)
            .then(if (selected) Modifier.border(2.dp, Oi.colors.text, CircleShape) else Modifier)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) SymIcon(Sym.Check, size = size * 0.66f, tint = if (color.luminanceLight()) Color(0xFF14151A) else Color.White)
    }
}

@Composable
internal fun WheelDot(size: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    Box(
        Modifier.size(size).clip(CircleShape)
            .background(Brush.sweepGradient(listOf(Color(0xFFFF5E5E), Color(0xFFFFD84D), Color(0xFF4DFF88), Color(0xFF4DC3FF), Color(0xFFB44DFF), Color(0xFFFF5E5E))))
            .clickable(onClick = onClick),
    )
}

private fun Color.luminanceLight() = (0.299f * red + 0.587f * green + 0.114f * blue) > 0.6f

/** Folder pill ("University ▾") with a menu of every folder: where something new goes. */
@Composable
internal fun FolderPicker(state: LibraryRepository.State, folderId: String?, label: String = "Save in", onPick: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val folder = state.folder(folderId)
    Box {
        OiPill({ open = true }, height = 36.dp, padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp)) {
            if (folder == null) SymIcon(Sym.Home, size = 18.dp)
            else SymIcon(Sym.Folder, size = 18.dp, tint = folderIconColor(state.folderColor(folder)), filled = true)
            Text(folder?.name ?: "Library (no folder)", style = OiType.Label.copy(fontSize = OiType.Count.fontSize * 1.07f), color = Oi.colors.text, maxLines = 1)
            SymIcon(Sym.ExpandMore, size = 18.dp)
        }
        OiMenu(open, { open = false }, width = 300.dp) {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                OiMenuLabel(label)
                OiMenuItem("Library (no folder)", Sym.Home, { open = false; onPick(null) }, selected = folderId == null)
                if (state.folders.isNotEmpty()) OiMenuDivider()
                folderTree(state).forEach { (f, depth) ->
                    Row(Modifier.padding(start = (depth * 18).dp)) {
                        OiMenuItem(f.name, Sym.Folder, { open = false; onPick(f.id) }, selected = f.id == folderId, iconTint = folderIconColor(state.folderColor(f)))
                    }
                }
            }
        }
    }
}

/** Every folder, depth-first (subfolders under their parent), with its depth from 0. */
internal fun folderTree(state: LibraryRepository.State): List<Pair<Folder, Int>> = buildList {
    fun walk(parentId: String?, depth: Int) {
        for (f in state.foldersIn(parentId)) {
            add(f to depth)
            walk(f.id, depth + 1)
        }
    }
    walk(null, 0)
}

/** New notebook: name, pages or canvas, layout (opens the template library), last templates, folder. */
@Composable
internal fun NewNotebookDialog2(
    state: LibraryRepository.State,
    initialFolderId: String?,
    initialKind: NotebookKind,
    initialStyle: (NotebookKind) -> PageStyle,
    onCreate: (String, PageStyle, NotebookKind, String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val initialName = "Untitled notebook"
    var name by remember { mutableStateOf(TextFieldValue(initialName, TextRange(0, initialName.length))) }
    var kind by remember { mutableStateOf(initialKind) }
    val templates = (androidx.compose.ui.platform.LocalContext.current.applicationContext as io.github.parthkinkar.openink.OpeninkApp).templates
    var styles by remember {
        // The own template used last may have been deleted since.
        mutableStateOf(NotebookKind.entries.associateWith { k -> initialStyle(k).let { s -> if (templates.state.value.get(s.own)?.let(templates::ready) == true) s else s.withoutOwn() } })
    }
    var folderId by remember { mutableStateOf(initialFolderId) }
    var adjusting by remember { mutableStateOf(false) }
    val style = styles.getValue(kind)
    val isCanvas = kind == NotebookKind.CANVAS
    fun setStyle(s: PageStyle) { styles = styles + (kind to s) }
    val c = Oi.colors
    if (adjusting) {
        PageStyleEditor(
            initial = style, forCanvas = isCanvas,
            title = if (isCanvas) "Canvas layout" else "Page layout",
            applyLabel = "Done",
            onApply = { s, _ -> setStyle(s) },
            onClose = { adjusting = false },
        )
        return
    }
    val focus = remember { FocusRequester() }
    val create = { if (name.text.isNotBlank()) onCreate(name.text.trim(), style, kind, folderId) }
    OiDialog(onDismiss, width = 480.dp) {
        OiDialogTitle("New notebook")
        OiTextField(name, { name = it }, focusRequester = focus, onDone = create)
        LaunchedEffect(Unit) { focus.requestFocus() }
        // Pages | Infinite canvas
        Row(Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(24.dp)).background(c.field).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(NotebookKind.PAGES to (Sym.Description to "Pages"), NotebookKind.CANVAS to (Sym.AllOut to "Infinite canvas")).forEach { (k, look) ->
                val on = k == kind
                Row(
                    Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(20.dp)).background(if (on) c.primarySoft else Color.Transparent).clickable { kind = k },
                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                ) {
                    SymIcon(look.first, size = 20.dp, tint = if (on) c.onPrimarySoft else c.textMuted, filled = on)
                    Spacer(Modifier.width(8.dp))
                    Text(look.second, style = if (on) OiType.Button else OiType.Label.copy(fontSize = OiType.Button.fontSize), color = if (on) c.onPrimarySoft else c.text)
                }
            }
        }
        // The layout in words → template library
        Row(
            Modifier.fillMaxWidth().height(36.dp).clip(RoundedCornerShape(12.dp)).clickable { adjusting = true },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(if (isCanvas) "Background" else "Page layout", style = OiType.Body, color = c.textMuted)
            Text(templates.state.value.get(style.own)?.name ?: newLayoutSummary(style, isCanvas), style = OiType.LabelStrong, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            SymIcon(Sym.ChevronRight)
        }
        QuickTemplates(style, isCanvas, onPick = { setStyle(it) }, onAll = { adjusting = true })
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Save in", style = OiType.Body, color = c.textMuted)
            FolderPicker(state, folderId) { folderId = it }
        }
        OiDialogActions {
            OiButton("Cancel", onDismiss, kind = OiButtonKind.Text)
            OiButton("Create", create, enabled = name.text.isNotBlank())
        }
    }
}

private fun newLayoutSummary(style: PageStyle, canvas: Boolean): String = buildList {
    if (!canvas) add("${style.sizeLabel} ${if (style.width > style.height) "landscape" else "portrait"}")
    add(paperColorName(style.paperArgb))
    add(style.template.label)
}.joinToString(" · ")

/** New folder: name, colour, parent folder. */
@Composable
internal fun NewFolderDialog2(
    state: LibraryRepository.State,
    initialParentId: String?,
    onCreate: (name: String, colorArgb: Int?, parentId: String?) -> Unit,
    onPickCustomColour: ((Int?) -> Unit) -> Unit,
    onDismiss: () -> Unit,
) {
    val initialName = "New folder"
    var name by remember { mutableStateOf(TextFieldValue(initialName, TextRange(0, initialName.length))) }
    var colour by remember { mutableStateOf<Int?>(null) } // null = default blue
    var parent by remember { mutableStateOf(initialParentId) }
    val focus = remember { FocusRequester() }
    val shown = colour?.let { Color(it) } ?: FolderColors[0]
    val create = { if (name.text.isNotBlank()) onCreate(name.text.trim(), colour, parent) }
    OiDialog(onDismiss, width = 440.dp) {
        OiDialogTitle("New folder")
        OiTextField(name, { name = it }, focusRequester = focus, onDone = create, leading = { SymIcon(Sym.Folder, size = 24.dp, tint = folderIconColor(shown), filled = true) })
        LaunchedEffect(Unit) { focus.requestFocus() }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Colour", style = OiType.Body, color = Oi.colors.textMuted, modifier = Modifier.weight(1f))
            FolderColors.forEachIndexed { i, col ->
                SwatchDot(col, shown.toArgb() == col.toArgb(), 28.dp) { colour = if (i == 0) null else col.toArgb() }
            }
            WheelDot(28.dp) { onPickCustomColour { colour = it } }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Inside", style = OiType.Body, color = Oi.colors.textMuted)
            FolderPicker(state, parent, label = "Inside") { parent = it }
        }
        OiDialogActions {
            OiButton("Cancel", onDismiss, kind = OiButtonKind.Text)
            OiButton("Create", create, enabled = name.text.isNotBlank())
        }
    }
}

/** Rename a folder or notebook (the name starts selected). */
@Composable
internal fun RenameDialog2(
    title: String, initial: String, onRename: (String) -> Unit, onDismiss: () -> Unit,
    confirmLabel: String = "Rename", leading: (@Composable () -> Unit)? = null, cancelLabel: String = "Cancel",
) {
    var name by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    val focus = remember { FocusRequester() }
    val done = { if (name.text.isNotBlank()) onRename(name.text.trim()) }
    OiDialog(onDismiss, width = 440.dp) {
        OiDialogTitle(title)
        OiTextField(name, { name = it }, leading = leading, focusRequester = focus, onDone = done)
        LaunchedEffect(Unit) { focus.requestFocus() }
        OiDialogActions {
            OiButton(cancelLabel, onDismiss, kind = OiButtonKind.Text)
            OiButton(confirmLabel, done, enabled = name.text.isNotBlank())
        }
    }
}

/** Red-icon confirmation for deleting. */
@Composable
internal fun DeleteDialog2(title: String, message: String, onDelete: () -> Unit, onDismiss: () -> Unit) {
    val c = Oi.colors
    OiDialog(onDismiss, width = 440.dp) {
        Box(Modifier.size(48.dp).clip(CircleShape).background(Color(0x2EF0616D)), contentAlignment = Alignment.Center) {
            SymIcon(Sym.Delete, size = 24.dp, tint = c.danger)
        }
        Text(title, style = OiType.DialogTitle, color = c.text)
        Text(message, style = OiType.Body.copy(lineHeight = OiType.Body.fontSize * 1.5f), color = c.textMuted)
        OiDialogActions {
            OiButton("Cancel", onDismiss, kind = OiButtonKind.Text)
            OiButton("Delete", onDelete, kind = OiButtonKind.Danger)
        }
    }
}

/**
 * Move to: the folder tree (subfolders fold under a chevron). The folder the items are in now is
 * greyed ("Here now"); [excluded] folders (a folder being moved and its insides) can't be picked.
 */
@Composable
internal fun MoveDialog2(
    title: String,
    state: LibraryRepository.State,
    library: LibraryRepository,
    currentFolderId: String?,
    excluded: Set<String>,
    topLevelEnabled: Boolean,
    onMove: (String?) -> Unit,
    onDismiss: () -> Unit,
    /** False when the items come from different places, so no row is "Here now". */
    knownHere: Boolean = true,
) {
    val c = Oi.colors
    // Open on the way to the current folder.
    var open by remember { mutableStateOf(state.pathTo(currentFolderId).map { it.id }.toSet()) }
    var picked by remember { mutableStateOf<String?>("") } // "" = nothing picked yet; null = Library
    var naming by remember { mutableStateOf(false) }
    val rows = remember(state, open) {
        buildList {
            fun walk(parentId: String?, depth: Int) {
                for (f in state.foldersIn(parentId)) {
                    add(f to depth)
                    if (f.id in open) walk(f.id, depth + 1)
                }
            }
            walk(null, 0)
        }
    }
    OiDialog(onDismiss, width = 460.dp) {
        OiDialogTitle(title, "Pick a folder")
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.bg).padding(6.dp)) {
            MoveRow(null, Sym.Home, null, "Library (no folder)", 0, picked == null, enabled = topLevelEnabled, hereNow = knownHere && currentFolderId == null, hasChildren = false, isOpen = false, onToggle = {}) { picked = null }
            LazyColumn(Modifier.heightIn(max = 330.dp)) {
                items(rows, key = { it.first.id }) { (f, depth) ->
                    val enabled = f.id !in excluded && !(knownHere && f.id == currentFolderId)
                    MoveRow(
                        f.id, Sym.Folder, folderIconColor(state.folderColor(f)), f.name, depth, picked == f.id,
                        enabled = enabled, hereNow = knownHere && f.id == currentFolderId,
                        hasChildren = state.foldersIn(f.id).isNotEmpty(), isOpen = f.id in open,
                        onToggle = { open = if (f.id in open) open - f.id else open + f.id },
                    ) { picked = f.id }
                }
            }
        }
        OiDialogActions(start = { OiButton("New folder", { naming = true }, kind = OiButtonKind.Text, sym = Sym.CreateNewFolder) }) {
            OiButton("Cancel", onDismiss, kind = OiButtonKind.Text)
            OiButton("Move here", { onMove(picked) }, enabled = picked != "")
        }
    }
    if (naming) {
        val parent = picked.takeIf { it != "" }
        RenameDialog2("New folder in ${state.folder(parent)?.name ?: "Library"}", "New folder", { name ->
            val f = library.createFolder(name, parent)
            open = open + listOfNotNull(parent)
            picked = f.id
            naming = false
        }, { naming = false }, confirmLabel = "Create", leading = {
            SymIcon(Sym.Folder, size = 22.dp, tint = folderIconColor(FolderColors[0]), filled = true)
        })
    }
}

@Composable
private fun MoveRow(
    id: String?, sym: String, tint: Color?, name: String, depth: Int, picked: Boolean,
    enabled: Boolean, hereNow: Boolean, hasChildren: Boolean, isOpen: Boolean, onToggle: () -> Unit, onPick: () -> Unit,
) {
    val c = Oi.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (picked) c.primarySoft else Color.Transparent)
            .clickable(enabled = enabled, onClick = onPick)
            .padding(start = (12 + depth * 22).dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val alpha = if (enabled || picked) 1f else 0.45f
        if (id != null) {
            Box(Modifier.size(24.dp).clip(CircleShape).clickable(enabled = hasChildren, onClick = onToggle), contentAlignment = Alignment.Center) {
                if (hasChildren) SymIcon(if (isOpen) Sym.ExpandMore else Sym.ChevronRight, size = 18.dp, tint = c.textFaint)
            }
        }
        SymIcon(sym, size = 20.dp, tint = (tint ?: c.textMuted).copy(alpha = alpha), filled = id != null)
        Text(name, style = if (picked) OiType.Button else OiType.Label.copy(fontSize = OiType.Button.fontSize), color = (if (picked) c.onPrimarySoft else c.text).copy(alpha = alpha), modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (hereNow) Text("Here now", style = OiType.Meta, color = c.textMuted.copy(alpha = alpha))
        if (picked) SymIcon(Sym.Check, size = 20.dp, tint = c.onPrimarySoft)
    }
}
