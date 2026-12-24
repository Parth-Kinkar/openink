package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Dialog for picking a target notebook (search, recent, folders) and optionally a specific page
 * ("Whole notebook" first, followed by page tiles; canvas notebooks link immediately).
 */
@Composable
internal fun LinkPickerDialog(
    state: LinkPickerState,
    actions: LinkPickerActions,
    onDismiss: () -> Unit,
    /** A picture of a page of the picked notebook (null while it's drawn). */
    pageThumbnail: @Composable (Int) -> androidx.compose.ui.graphics.ImageBitmap? = { null },
) {
    val c = Oi.colors
    val target = state.selectedNotebook
    OiDialog(onDismiss = onDismiss, width = 500.dp, gap = 14.dp) {
        DlgTitle(
            title = if (target == null) "Link to note or page" else "Pick page in ${target.title}",
            sym = Sym.AddLink,
        )

        if (target == null) {
            OiSearchField(
                query = state.query,
                onQuery = actions.onQueryChange,
                placeholder = "Search notebooks or folders…",
                height = 42.dp,
            )

            Column(
                Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (state.activeFolderName != null) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { actions.onOpenFolder(null) }
                            .padding(vertical = 4.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SymIcon(Sym.ArrowBack, size = 16.dp, tint = c.primary)
                        Text("All notebooks & recent", style = OiType.Button.copy(fontSize = 13.sp), color = c.primary)
                    }
                    Text(state.activeFolderName.uppercase(), style = OiType.Caps, color = c.textMuted)
                    if (state.notebooksInFolder.isEmpty()) {
                        Text("No notebooks in this folder", style = OiType.Body, color = c.textMuted)
                    } else {
                        state.notebooksInFolder.forEach { nb ->
                            TargetNotebookRow(nb) {
                                if (nb.isCanvas) actions.onConfirm(nb.notebookId, null) else actions.onSelectNotebook(nb.notebookId)
                            }
                        }
                    }
                } else {
                    if (state.recentNotebooks.isNotEmpty()) {
                        Text(if (state.query.isBlank()) "RECENT" else "MATCHES", style = OiType.Caps, color = c.textMuted)
                        state.recentNotebooks.forEach { nb ->
                            TargetNotebookRow(nb) {
                                if (nb.isCanvas) actions.onConfirm(nb.notebookId, null) else actions.onSelectNotebook(nb.notebookId)
                            }
                        }
                    }
                    if (state.folders.isNotEmpty()) {
                        Spacer(Modifier.height(2.dp))
                        Text("FOLDERS", style = OiType.Caps, color = c.textMuted)
                        state.folders.forEach { folder ->
                            TargetFolderRow(folder) { actions.onOpenFolder(folder.id) }
                        }
                    }
                    if (state.recentNotebooks.isEmpty() && state.folders.isEmpty()) {
                        Text(
                            if (state.query.isBlank()) "No notebooks available to link yet." else "No notebooks match “${state.query}”.",
                            style = OiType.Body,
                            color = c.textMuted,
                        )
                    }
                }
            }

            DlgActions {
                DlgButton("Cancel", onDismiss, kind = DlgKind.Quiet)
            }
        } else {
            // Step 2: Whole notebook first, then page thumbnails grid (current page disabled).
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (state.selectedPageIndex == null) c.primarySoft else c.field)
                    .border(1.dp, if (state.selectedPageIndex == null) c.primary else c.outline, RoundedCornerShape(12.dp))
                    .clickable { actions.onSelectPage(null) }
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SymIcon(Sym.MenuBook, size = 18.dp, tint = if (state.selectedPageIndex == null) c.onPrimarySoft else c.primary)
                Text(
                    "Whole notebook",
                    style = OiType.LabelStrong.copy(fontSize = 13.5.sp),
                    color = if (state.selectedPageIndex == null) c.onPrimarySoft else c.text,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "${target.pageCount} ${if (target.pageCount == 1) "page" else "pages"}",
                    style = OiType.Meta,
                    color = if (state.selectedPageIndex == null) c.onPrimarySoft else c.textMuted,
                )
            }

            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 86.dp),
                modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(state.pages, key = { it.pageIndex }) { page ->
                    val selected = state.selectedPageIndex == page.pageIndex
                    val bg = if (selected) c.primarySoft else c.desk
                    val border = if (selected) c.primary else c.outline
                    Column(
                        Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .alpha(if (page.isCurrentPage) 0.45f else 1f)
                            .background(bg)
                            .border(1.dp, border, RoundedCornerShape(12.dp))
                            .clickable(enabled = !page.isCurrentPage) { actions.onSelectPage(page.pageIndex) }
                            .padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Box(
                            Modifier
                                .size(48.dp, 62.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color.White)
                                .border(0.5.dp, c.outline, RoundedCornerShape(6.dp)),
                        ) {
                            pageThumbnail(page.pageIndex)?.let {
                                androidx.compose.foundation.Image(it, null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, alignment = Alignment.TopCenter, modifier = Modifier.size(48.dp, 62.dp))
                            }
                        }
                        Text(
                            if (page.isCurrentPage) "${page.label} · Here" else page.label,
                            style = OiType.Meta.copy(fontSize = 11.5.sp),
                            color = if (selected) c.onPrimarySoft else c.textMuted,
                            maxLines = 1,
                        )
                    }
                }
            }

            DlgActions(
                start = {
                    DlgButton("Back", actions.onBackToNotebooks, kind = DlgKind.Quiet, sym = Sym.ArrowBack, padding = PaddingValues(horizontal = 12.dp))
                },
            ) {
                DlgButton("Cancel", onDismiss, kind = DlgKind.Quiet)
                val confirmLabel = state.selectedPageIndex?.let { "Link to p. ${it + 1}" } ?: "Link notebook"
                DlgButton(confirmLabel, { actions.onConfirm(target.notebookId, state.selectedPageIndex) }, kind = DlgKind.Primary)
            }
        }
    }
}

@Composable
private fun TargetNotebookRow(nb: NoteLinkTargetUi, onClick: () -> Unit) {
    val c = Oi.colors
    Row(
        Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(c.field)
            .border(1.dp, c.outline, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SymIcon(if (nb.isCanvas) Sym.AllOut else Sym.Description, size = 20.dp, tint = c.primary, filled = true)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(nb.title, style = OiType.LabelStrong.copy(fontSize = 13.5.sp), color = c.text, maxLines = 1)
            val sub = if (nb.isCanvas) "${nb.folderName} · Infinite canvas (no pages)" else "${nb.folderName} · ${nb.pageCount} ${if (nb.pageCount == 1) "page" else "pages"}"
            Text(sub, style = OiType.Meta, color = c.textMuted, maxLines = 1)
        }
        SymIcon(if (nb.isCanvas) Sym.ArrowForward else Sym.ChevronRight, size = 18.dp, tint = c.textMuted)
    }
}

@Composable
private fun TargetFolderRow(folder: LinkPickerFolderUi, onClick: () -> Unit) {
    val c = Oi.colors
    Row(
        Modifier
            .fillMaxWidth()
            .height(46.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(c.field)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SymIcon(Sym.Folder, size = 20.dp, tint = folder.colorArgb?.let(::Color) ?: FolderColors[0], filled = true)
        Text("${folder.name} · ${folder.count} notes", style = OiType.Label.copy(fontSize = 13.5.sp), color = c.text, modifier = Modifier.weight(1f), maxLines = 1)
        SymIcon(Sym.ChevronRight, size = 18.dp, tint = c.textMuted)
    }
}
