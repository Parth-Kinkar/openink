package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.outlined.AllInclusive
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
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

@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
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
    val focus = remember { FocusRequester() }
    val valid = value.text.isNotBlank()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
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

/** New notebook: a name, pages or infinite canvas, and the paper template. */
@Composable
fun NewNotebookDialog(onCreate: (String, PageTemplate, NotebookKind) -> Unit, onDismiss: () -> Unit) {
    var template by remember { mutableStateOf(PageTemplate.RULED) }
    var kind by remember { mutableStateOf(NotebookKind.PAGES) }
    NameDialog(
        title = "New notebook",
        initial = "Untitled notebook",
        confirmLabel = "Create",
        onConfirm = { onCreate(it, template, kind) },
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
                    selected = kind == NotebookKind.CANVAS,
                    onClick = { kind = NotebookKind.CANVAS },
                    label = { Text("Infinite canvas") },
                    leadingIcon = { Icon(Icons.Outlined.AllInclusive, null) },
                )
            }
            Text(
                if (kind == NotebookKind.PAGES) "A4 pages, one below the other."
                else "No page edges. The canvas grows as you write near its edge.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.size(8.dp))
            Text(if (kind == NotebookKind.PAGES) "Paper" else "Background", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PageTemplate.entries.forEach { t ->
                    FilterChip(selected = t == template, onClick = { template = t }, label = { Text(t.label) })
                }
            }
        }
    }
}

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
        title = { Text("Move \"$itemName\" to…") },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                item {
                    FolderRow(null, 0, enabled = currentFolderId != null) { onMove(null) }
                }
                items(rows, key = { it.first.id }) { (folder, depth) ->
                    val enabled = folder.id !in excluded && folder.id != currentFolderId
                    FolderRow(folder, depth, enabled) { onMove(folder.id) }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun FolderRow(folder: Folder?, depth: Int, enabled: Boolean, onClick: () -> Unit) {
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
            if (folder == null) Icons.Outlined.Home else Icons.Outlined.Folder,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary.copy(alpha = alpha),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            folder?.name ?: "Library (top level)",
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha),
        )
    }
}
