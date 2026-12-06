package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.outlined.Tune
import io.github.parthkinkar.openink.model.PageStyle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.outlined.AllInclusive
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.model.Folder
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.model.PageTemplate
import io.github.parthkinkar.openink.storage.LibraryRepository

/** "Delete this page?": title, explanation, Cancel and the action ([danger] = red, else `primary`). */
@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    danger: Boolean = true,
) {
    OiDialog(onDismiss = onDismiss, width = 440.dp, gap = 14.dp) {
        DlgTitle(title, size = 20f)
        DlgText(message, size = 14f)
        DlgActions {
            DlgButton("Cancel", onDismiss, DlgKind.Secondary)
            DlgButton(confirmLabel, onConfirm, if (danger) DlgKind.Danger else DlgKind.Primary)
        }
    }
}

/** Asks for a name (new folder, rename). The text starts selected so typing replaces it. */
@Composable
fun NameDialog(
    title: String,
    initial: String,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    extraContent: @Composable () -> Unit = {},
) {
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    NameDialog(title, value, { value = it }, confirmLabel, onConfirm, onDismiss, extraContent)
}

/** [NameDialog] whose text is kept by the caller (so it survives the dialog being hidden for a while). */
@Composable
private fun NameDialog(
    title: String,
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    extraContent: @Composable () -> Unit,
) {
    val focus = remember { FocusRequester() }
    val valid = value.text.isNotBlank()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                OutlinedTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    label = { Text("Name") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (valid) onConfirm(value.text) }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                extraContent()
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(value.text) }, enabled = valid) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
    LaunchedEffect(Unit) { focus.requestFocus() }
}

/**
 * New notebook: a name, pages or infinite canvas, and its layout. Each kind starts with
 * [initialStyle] (the layout used last time); "Adjust page layout" opens the template editor.
 */
@Composable
fun NewNotebookDialog(
    initialStyle: (NotebookKind) -> PageStyle,
    onCreate: (String, PageStyle, NotebookKind) -> Unit,
    onDismiss: () -> Unit,
) {
    val initialName = "Untitled notebook"
    var name by remember { mutableStateOf(TextFieldValue(initialName, TextRange(0, initialName.length))) }
    var kind by remember { mutableStateOf(NotebookKind.PAGES) }
    var styles by remember { mutableStateOf(NotebookKind.entries.associateWith(initialStyle)) }
    var adjusting by remember { mutableStateOf(false) }
    val style = styles.getValue(kind)
    val isCanvas = kind == NotebookKind.CANVAS
    fun setStyle(s: PageStyle) { styles = styles + (kind to s) }

    if (adjusting) {
        // Shown instead of the dialog (the name is kept); Done or Close goes back to it.
        PageStyleEditor(
            initial = style,
            forCanvas = isCanvas,
            title = if (isCanvas) "Canvas layout" else "Page layout",
            applyLabel = "Done",
            onApply = { s, _ -> setStyle(s) },
            onClose = { adjusting = false },
        )
        return
    }

    NameDialog(
        title = "New notebook",
        value = name,
        onValueChange = { name = it },
        confirmLabel = "Create",
        onConfirm = { onCreate(it, style, kind) },
        onDismiss = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Type", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = kind == NotebookKind.PAGES,
                    onClick = { kind = NotebookKind.PAGES },
                    label = { Text("Pages") },
                    leadingIcon = { Icon(Icons.Outlined.Description, null) },
                )
                FilterChip(
                    selected = isCanvas,
                    onClick = { kind = NotebookKind.CANVAS },
                    label = { Text("Infinite canvas") },
                    leadingIcon = { Icon(Icons.Outlined.AllInclusive, null) },
                )
            }
            Text(
                if (!isCanvas) "Pages, one below the other."
                else "No page edges. The canvas grows as you write near its edge.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.size(8.dp))
            Text(if (!isCanvas) "Page layout" else "Background", style = MaterialTheme.typography.labelLarge)
            // Summary of the layout: a small picture and a line of text; tap to adjust.
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                    .clickable { adjusting = true }
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StyleThumbnail(style, forCanvas = isCanvas, modifier = Modifier.size(width = 56.dp, height = 64.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(layoutSummary(style, isCanvas), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        if (!isCanvas) "Adjust page layout…" else "Adjust canvas layout…",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Icon(Icons.Outlined.Tune, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.size(4.dp))
            // Quick pattern choice without opening the editor.
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PageTemplate.entries.forEach { t ->
                    FilterChip(selected = t == style.template, onClick = { setStyle(style.copy(template = t)) }, label = { Text(t.label) })
                }
            }
        }
    }
}

/** "A4 portrait · White · Ruled" (the canvas has no size). */
private fun layoutSummary(style: PageStyle, canvas: Boolean): String = buildList {
    if (!canvas) add("${style.size.label} ${if (style.landscape) "landscape" else "portrait"}")
    add(paperColorName(style.paperArgb))
    add(style.template.label)
}.joinToString(" · ")

/**
 * Picks a destination folder for a move. Shows the whole folder tree, indented by depth.
 * [excluded] folders (the folder being moved and everything inside it) can't be picked.
 */
@Composable
fun MoveDialog(
    itemName: String,
    library: LibraryRepository.State,
    currentFolderId: String?,
    excluded: Set<String>,
    onMove: (String?) -> Unit,
    onDismiss: () -> Unit,
    /** Dialog title; default "Move "<itemName>" to…". */
    title: String = "Move \"$itemName\" to…",
    /** Whether "Library (top level)" can be picked (not when everything is already there). */
    topLevelEnabled: Boolean = currentFolderId != null,
) {
    // Flatten the tree depth-first so subfolders appear under their parent.
    val rows = remember(library) {
        buildList {
            fun walk(parentId: String?, depth: Int) {
                for (f in library.foldersIn(parentId)) {
                    add(f to depth)
                    walk(f.id, depth + 1)
                }
            }
            walk(null, 1)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                item {
                    FolderRow(null, 0, enabled = topLevelEnabled, color = Color.Unspecified) { onMove(null) }
                }
                items(rows, key = { it.first.id }) { (folder, depth) ->
                    val enabled = folder.id !in excluded && folder.id != currentFolderId
                    FolderRow(folder, depth, enabled, library.folderColor(folder)) { onMove(folder.id) }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun FolderRow(folder: Folder?, depth: Int, enabled: Boolean, color: Color, onClick: () -> Unit) {
    val alpha = if (enabled) 1f else 0.38f
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.width((depth * 20).dp))
        Icon(
            if (folder == null) Icons.Outlined.Home else Icons.Filled.Folder,
            contentDescription = null,
            tint = (if (folder == null) MaterialTheme.colorScheme.primary else color).copy(alpha = alpha),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            folder?.name ?: "Library (top level)",
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha),
        )
    }
}
