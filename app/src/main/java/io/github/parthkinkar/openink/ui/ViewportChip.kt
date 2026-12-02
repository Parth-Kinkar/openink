package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CropFree
import androidx.compose.material.icons.outlined.FitScreen
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlin.math.min

private val ZoomPresets = listOf(25, 50, 75, 100, 125, 150, 200, 300, 400, 600)

/**
 * The small "3 / 12 | 248%" chip. Tap the page part to jump to a page, tap the zoom part for
 * zoom presets, "Zoom to fit page" (pages only), "Zoom to fit content" and "Lock zoom". While the zoom is locked a lock icon shows; tap
 * it to unlock. [onMenuOpenChange] tells the editor to keep the chip visible while a menu is open.
 */
@Composable
fun ViewportChip(
    pageIndex: Int?, // null for the infinite canvas (no pages)
    pageCount: Int,
    zoomPercent: Int,
    zoomLocked: Boolean,
    onGoToPage: (Int) -> Unit,
    onZoom: (Int) -> Unit,
    onZoomToFitPage: () -> Unit,
    onZoomToFitContent: () -> Unit,
    onLockChange: (Boolean) -> Unit,
    onMenuOpenChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var pagesOpen by remember { mutableStateOf(false) }
    var zoomOpen by remember { mutableStateOf(false) }
    fun setPages(open: Boolean) { pagesOpen = open; onMenuOpenChange(open || zoomOpen) }
    fun setZoom(open: Boolean) { zoomOpen = open; onMenuOpenChange(open || pagesOpen) }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 3.dp,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(36.dp)) {
            if (pageIndex != null) {
                Box {
                    ChipPart("${pageIndex + 1} / $pageCount") { setPages(true) }
                    DropdownMenu(expanded = pagesOpen, onDismissRequest = { setPages(false) }) {
                        Text(
                            "Go to page",
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        )
                        // Grid of page numbers, 6 per row (the menu scrolls for long notebooks).
                        // Plain rows: lazy grids can't be measured inside a dropdown menu.
                        Column(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            (0 until pageCount).chunked(6).forEach { row ->
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    row.forEach { i ->
                                        val current = i == pageIndex
                                        Box(
                                            Modifier
                                                .size(44.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh)
                                                .clickable { onGoToPage(i); setPages(false) },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                "${i + 1}",
                                                color = if (current) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                                style = MaterialTheme.typography.labelLarge,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                VerticalDivider(Modifier.height(18.dp))
            }
            Box {
                ChipPart("$zoomPercent%") { setZoom(true) }
                DropdownMenu(expanded = zoomOpen, onDismissRequest = { setZoom(false) }) {
                    Text("Zoom", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                    ZoomPresets.forEach { p ->
                        DropdownMenuItem(
                            text = { Text("$p%") },
                            leadingIcon = { if (p == zoomPercent) Icon(Icons.Outlined.Check, null) else Box(Modifier.size(24.dp)) },
                            onClick = { onZoom(p); setZoom(false) },
                        )
                    }
                    HorizontalDivider()
                    if (pageIndex != null) {
                        DropdownMenuItem(
                            text = { Text("Zoom to fit page") },
                            leadingIcon = { Icon(Icons.Outlined.FitScreen, null) },
                            onClick = { onZoomToFitPage(); setZoom(false) },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Zoom to fit content") },
                        leadingIcon = { Icon(Icons.Outlined.CropFree, null) },
                        onClick = { onZoomToFitContent(); setZoom(false) },
                    )
                    DropdownMenuItem(
                        text = { Text(if (zoomLocked) "Unlock zoom" else "Lock zoom") },
                        leadingIcon = { Icon(if (zoomLocked) Icons.Outlined.LockOpen else Icons.Outlined.Lock, null) },
                        onClick = { onLockChange(!zoomLocked); setZoom(false) },
                    )
                }
            }
            if (zoomLocked) {
                // Tap the lock to unlock.
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .clickable { onLockChange(false) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Outlined.Lock, contentDescription = "Zoom locked: tap to unlock", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun ChipPart(text: String, onClick: () -> Unit) {
    Box(
        Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = Color.Unspecified)
    }
}
