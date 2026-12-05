package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.model.Tag
import io.github.parthkinkar.openink.storage.LibraryRepository

/** Round colour dot for a tag; a tag without a colour gets an empty ring. */
@Composable
internal fun TagDot(tag: Tag, size: Dp = 10.dp, ring: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    val c = tag.colorArgb
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .then(if (c != null) Modifier.background(Color(c)) else Modifier)
            .border(1.dp, if (c != null) ring.copy(alpha = 0.35f) else ring, CircleShape),
    )
}

/**
 * Small tag pills ("● Placement ● DSA +2") shown on cards. [onColor] = text colour when drawn on a
 * coloured folder (the pills then get a light tint of it); null = normal theme colours.
 */
@Composable
internal fun TagPills(tags: List<Tag>, onColor: Color? = null, max: Int = 3, modifier: Modifier = Modifier) {
    if (tags.isEmpty()) return
    val text = onColor ?: MaterialTheme.colorScheme.onSurfaceVariant
    val bg = onColor?.copy(alpha = 0.18f) ?: MaterialTheme.colorScheme.surfaceContainerHighest
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        tags.take(max).forEach { tag ->
            Row(
                Modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 7.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TagDot(tag, 8.dp, ring = text)
                Spacer(Modifier.width(4.dp))
                Text(
                    tag.name, style = MaterialTheme.typography.labelSmall, color = text, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                )
            }
        }
        if (tags.size > max) Text("+${tags.size - max}", style = MaterialTheme.typography.labelSmall, color = text)
    }
}

/** Row of tag chips above the library: tap to show items with any of the picked tags; last chip edits tags. */
@Composable
internal fun TagFilterRow(tags: List<Tag>, selected: Set<String>, onToggle: (String) -> Unit, onManage: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 24.dp, end = 16.dp, top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tags.forEach { tag ->
            FilterChip(
                selected = tag.id in selected,
                onClick = { onToggle(tag.id) },
                label = { Text(tag.name) },
                leadingIcon = { TagDot(tag, 12.dp) },
            )
        }
        AssistChip(
            onClick = onManage,
            label = { Text(if (tags.isEmpty()) "New tag" else "Edit tags") },
            leadingIcon = {
                Icon(if (tags.isEmpty()) Icons.Outlined.Add else Icons.AutoMirrored.Outlined.Label, null, Modifier.size(18.dp))
            },
        )
    }
}

/** Name + colour of a new or existing tag. Colour: none, the six folder colours, or any from the wheel. */
@Composable
internal fun TagEditDialog(
    title: String,
    initialName: String,
    initialColor: Int?,
    takenNames: Set<String>,
    confirmLabel: String,
    onConfirm: (name: String, colorArgb: Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    var field by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(initialName, androidx.compose.ui.text.TextRange(0, initialName.length))) }
    val name = field.text
    var color by remember { mutableStateOf(initialColor) }
    var wheel by remember { mutableStateOf(false) }
    val trimmed = name.trim()
    val taken = trimmed.lowercase() in takenNames
    val ok = trimmed.isNotEmpty() && !taken
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    androidx.compose.runtime.LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val oc = Oi.colors
    OiDialog(onDismiss, width = 460.dp) {
        OiDialogTitle(title)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OiTextField(
                field, { field = it }, Modifier.fillMaxWidth(),
                leading = { SymIcon(Sym.Sell, size = 20.dp, tint = color?.let { Color(it) } ?: oc.textMuted, filled = color != null) },
                placeholder = "Tag name", focusRequester = focus,
                onDone = { if (ok) onConfirm(trimmed, color) },
            )
            if (taken) Text("There's already a tag with this name", style = OiType.Meta, color = oc.danger, modifier = Modifier.padding(start = 4.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Colour", style = OiType.Label, color = oc.textMuted, modifier = Modifier.width(72.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                // No colour: an outlined circle with a slash.
                Box(
                    Modifier.size(30.dp).clip(CircleShape)
                        .border(if (color == null) 2.dp else 1.dp, if (color == null) oc.text else oc.outline, CircleShape)
                        .clickable { color = null },
                    contentAlignment = Alignment.Center,
                ) { SymIcon(Sym.Block, size = 16.dp, tint = oc.textMuted, contentDescription = "No colour") }
                FolderColors.forEach { c ->
                    val argb = c.toArgb()
                    SwatchDot(c, selected = color == argb, size = 30.dp) { color = argb }
                }
                val custom = color != null && FolderColors.none { it.toArgb() == color }
                if (custom) SwatchDot(Color(color!!), selected = true, size = 30.dp) { wheel = true }
                WheelDot(30.dp) { wheel = true }
            }
        }
        OiDialogActions {
            OiButton("Cancel", onDismiss, kind = OiButtonKind.Text)
            OiButton(confirmLabel, { onConfirm(trimmed, color) }, enabled = ok)
        }
    }
    if (wheel) {
        ColorPickerDialog(
            initial = color?.let { Color(it) } ?: FolderColors[0],
            title = "Tag colour",
            onPick = { color = it.toArgb() },
            onDismiss = { wheel = false },
        )
    }
}

private fun Color.luminanceIsLight() = (0.299f * red + 0.587f * green + 0.114f * blue) > 0.6f

/**
 * "Tags" panel: every tag with how many items carry it; new, rename/recolour, delete. A new
 * coloured tag offers to tag the untagged folders already painted in that colour.
 */
@Composable
internal fun TagsManagerDialog(state: LibraryRepository.State, library: LibraryRepository, onDismiss: () -> Unit) {
    var editing by remember { mutableStateOf<Tag?>(null) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Tag?>(null) }
    var offer by remember { mutableStateOf<Tag?>(null) } // just created: tag the same-coloured folders?
    val tags = state.sortedTags

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tags") },
        text = {
            Column {
                Text(
                    "Give folders and notebooks tags (⋯ → Tags…). An item's first coloured tag gives it its colour; tap tags above the library to see everything with them.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.size(8.dp))
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(tags, key = { it.id }) { tag ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { editing = tag }.padding(start = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TagDot(tag, 18.dp)
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(tag.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val n = state.tagUseCount(tag.id)
                                Text(
                                    if (n == 1) "1 item" else "$n items",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { editing = tag }) { Icon(Icons.Outlined.Edit, "Rename or recolour ${tag.name}") }
                            IconButton(onClick = { deleting = tag }) { Icon(Icons.Outlined.Delete, "Delete ${tag.name}") }
                        }
                    }
                }
                if (tags.isEmpty()) {
                    Text("No tags yet.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 8.dp))
                }
                TextButton(onClick = { creating = true }) {
                    Icon(Icons.Outlined.Add, null)
                    Spacer(Modifier.width(6.dp))
                    Text("New tag")
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )

    val names = tags.map { it.name.lowercase() }.toSet()
    if (creating) {
        TagEditDialog(
            title = "New tag", initialName = "", initialColor = FolderColors[1].toArgb(), takenNames = names, confirmLabel = "Create",
            onConfirm = { name, color ->
                val tag = library.createTag(name, color)
                creating = false
                if (color != null && state.folders.any { it.colorArgb == color && it.tags.isEmpty() }) offer = tag
            },
            onDismiss = { creating = false },
        )
    }
    editing?.let { tag ->
        TagEditDialog(
            title = "Edit tag", initialName = tag.name, initialColor = tag.colorArgb, takenNames = names - tag.name.lowercase(), confirmLabel = "Save",
            onConfirm = { name, color -> library.updateTag(tag.id, name, color); editing = null },
            onDismiss = { editing = null },
        )
    }
    deleting?.let { tag ->
        val n = state.tagUseCount(tag.id)
        ConfirmDialog(
            title = "Delete tag \"${tag.name}\"?",
            message = if (n == 0) "No folder or notebook has this tag." else
                "It's removed from ${if (n == 1) "1 item" else "$n items"}. The folders and notebooks themselves stay.",
            confirmLabel = "Delete",
            onConfirm = { library.deleteTag(tag.id); deleting = null },
            onDismiss = { deleting = null },
        )
    }
    offer?.let { tag ->
        val painted = state.folders.filter { it.colorArgb == tag.colorArgb && it.tags.isEmpty() }
        if (painted.isEmpty()) {
            offer = null
        } else {
            ConfirmDialog(
                title = "Tag ${if (painted.size == 1) "1 folder" else "${painted.size} folders"} as \"${tag.name}\"?",
                message = "These folders already have this colour: " + painted.joinToString(", ") { it.name } + ".",
                confirmLabel = "Tag them",
                onConfirm = { library.changeTags(painted.map { it.id }, emptyList(), listOf(tag.id), emptySet()); offer = null },
                onDismiss = { offer = null },
            )
        }
    }
}

/**
 * Picks tags for one item ([itemTags] has one list) or several (select mode).
 *
 * One item: ticked tags in the order ticked; the first coloured one gives the colour, and "Use its
 * colour" moves another one first. Several items: a tag some of them have shows a dash and is left
 * as it is unless tapped; ticked = added to all (after their own tags), unticked = removed from all.
 */
@Composable
internal fun TagPickerDialog(
    title: String,
    subtitle: String? = null,
    state: LibraryRepository.State,
    library: LibraryRepository,
    itemTags: List<List<String>>,
    onApplyOne: (List<String>) -> Unit,
    onApplyMany: (add: List<String>, remove: Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val single = itemTags.size == 1
    // One item: the ticked tags in order.
    var chosen by remember { mutableStateOf(if (single) itemTags[0].filter { state.tag(it) != null } else emptyList()) }
    // Several items: each tag's tick state.
    var marks by remember {
        mutableStateOf(state.tags.associate { t ->
            val n = itemTags.count { t.id in it }
            t.id to when (n) {
                0 -> ToggleableState.Off
                itemTags.size -> ToggleableState.On
                else -> ToggleableState.Indeterminate
            }
        })
    }
    var creating by remember { mutableStateOf(false) }
    val tags = state.sortedTags
    val colourTag = chosen.firstOrNull { state.tag(it)?.colorArgb != null }

    fun toggle(id: String) {
        if (single) {
            chosen = if (id in chosen) chosen - id else chosen + id
        } else {
            marks = marks + (id to if (marks[id] == ToggleableState.On) ToggleableState.Off else ToggleableState.On)
        }
    }

    val c = Oi.colors
    OiDialog(onDismiss, width = 440.dp) {
        OiDialogTitle(title, subtitle)
        if (!single) {
            Text(
                "A dash = only some of them have it (left as it is). Added tags go after each item's own tags.",
                style = OiType.Meta, color = c.textMuted,
            )
        }
        Column {
            LazyColumn(Modifier.heightIn(max = 380.dp)) {
                items(tags, key = { it.id }) { tag ->
                    val mark = if (single) ToggleableState(tag.id in chosen) else marks[tag.id] ?: ToggleableState.Off
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { toggle(tag.id) }.padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        OiCheckbox(mark == ToggleableState.On, partial = mark == ToggleableState.Indeterminate)
                        Box(Modifier.size(10.dp).clip(CircleShape).background(tag.colorArgb?.let { Color(it) } ?: c.textFaint))
                        Text(tag.name, style = OiType.Label.copy(fontSize = OiType.Button.fontSize), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        if (single && tag.id in chosen && tag.colorArgb != null) {
                            if (tag.id == colourTag) {
                                Text(
                                    "Gives the colour", style = OiType.Caps.copy(letterSpacing = OiType.Meta.letterSpacing), color = c.onPrimarySoft,
                                    modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(c.primarySoft).padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                            } else {
                                Text(
                                    "Use its colour", style = OiType.Button.copy(fontSize = OiType.Meta.fontSize), color = c.primary,
                                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { chosen = listOf(tag.id) + (chosen - tag.id) }.padding(4.dp),
                                )
                            }
                        }
                    }
                }
            }
            if (tags.isEmpty()) Text("No tags yet.", style = OiType.Body, color = c.textMuted, modifier = Modifier.padding(8.dp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { creating = true }.padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SymIcon(Sym.Add, tint = c.primary)
                Text("New tag…", style = OiType.Button, color = c.primary)
            }
        }
        OiDialogActions {
            OiButton("Cancel", onDismiss, kind = OiButtonKind.Text)
            OiButton("Done", {
                if (single) {
                    onApplyOne(chosen)
                } else {
                    val add = tags.filter { marks[it.id] == ToggleableState.On }.map { it.id }
                    val remove = tags.filter { marks[it.id] == ToggleableState.Off }.map { it.id }.toSet()
                    onApplyMany(add, remove)
                }
            })
        }
    }
    if (creating) {
        TagEditDialog(
            title = "New tag", initialName = "", initialColor = FolderColors[1].toArgb(),
            takenNames = tags.map { it.name.lowercase() }.toSet(), confirmLabel = "Create",
            onConfirm = { name, color ->
                val tag = library.createTag(name, color)
                if (single) chosen = chosen + tag.id else marks = marks + (tag.id to ToggleableState.On)
                creating = false
            },
            onDismiss = { creating = false },
        )
    }
}
