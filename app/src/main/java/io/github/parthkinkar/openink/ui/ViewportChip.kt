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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Zoom presets of the design's zoom menu (25–600 % stays reachable by pinching). */
private val ZoomPresets = listOf(50, 75, 100, 150, 200, 400)

private val ChipStrong = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
private val ChipText = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.Medium, fontSize = 13.sp)
private val PageNumber = TextStyle(fontFamily = InterFamily, fontWeight = FontWeight.Medium, fontSize = 14.sp)

/**
 * The 38-dp "3 / 12 | 248%" chip (FigCraft "ViewportChip"). Tap the page part for the Go to page
 * grid, the zoom part for zoom presets, "Zoom to fit page" (pages only), "Zoom to fit content" and
 * "Lock zoom". While the zoom is locked a lock pill shows; tap it to unlock. [onMenuOpenChange]
 * tells the editor to keep the chip visible while a menu is open.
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
    val c = Oi.colors
    var pagesOpen by remember { mutableStateOf(false) }
    var zoomOpen by remember { mutableStateOf(false) }
    fun setPages(open: Boolean) { pagesOpen = open; onMenuOpenChange(open || zoomOpen) }
    fun setZoom(open: Boolean) { zoomOpen = open; onMenuOpenChange(open || pagesOpen) }

    FloatingSurface(19.dp, modifier.height(38.dp)) {
        if (pageIndex != null) {
            Box {
                ChipPart("${pageIndex + 1} / $pageCount", ChipStrong, c.text, start = 14.dp, end = 10.dp) { setPages(true) }
                OiMenu(expanded = pagesOpen, onDismiss = { setPages(false) }, width = 298.dp) {
                    OiMenuLabel("Go to page")
                    // Six numbers per row; the menu scrolls for long notebooks. Plain rows: lazy
                    // grids can't be measured inside a dropdown menu.
                    Column(Modifier.padding(top = 2.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        (0 until pageCount).chunked(6).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                row.forEach { i -> PageTile(i, current = i == pageIndex) { onGoToPage(i); setPages(false) } }
                            }
                        }
                    }
                }
            }
            Box(Modifier.size(width = 1.dp, height = 18.dp).background(c.outline))
        }
        Box {
            ChipPart(
                "$zoomPercent%", if (pageIndex == null) ChipStrong else ChipText, if (pageIndex == null) c.text else c.textMuted,
                start = if (pageIndex == null) 14.dp else 10.dp, end = if (zoomLocked) 10.dp else 14.dp,
            ) { setZoom(true) }
            OiMenu(expanded = zoomOpen, onDismiss = { setZoom(false) }, width = 228.dp) {
                Row(verticalAlignment = Alignment.Bottom) {
                    OiMenuLabel("Zoom")
                    Spacer(Modifier.weight(1f))
                    Text("25%–600%", style = OiType.Meta.copy(fontSize = 11.sp), color = c.textFaint, modifier = Modifier.padding(end = 12.dp, bottom = 4.dp))
                }
                ZoomPresets.forEach { p ->
                    OiMenuItem("$p%", sym = null, selected = p == zoomPercent, onClick = { onZoom(p); setZoom(false) })
                }
                OiMenuDivider()
                if (pageIndex != null) OiMenuItem("Zoom to fit page", Sym.FitScreen, onClick = { onZoomToFitPage(); setZoom(false) })
                OiMenuItem("Zoom to fit content", Sym.CropFree, onClick = { onZoomToFitContent(); setZoom(false) })
                OiMenuItem(if (zoomLocked) "Unlock zoom" else "Lock zoom", if (zoomLocked) Sym.LockOpen else Sym.Lock, onClick = { onLockChange(!zoomLocked); setZoom(false) })
            }
        }
        if (zoomLocked) {
            Box(
                Modifier.padding(end = 5.dp).size(28.dp).clip(CircleShape).background(c.primarySoft).border(1.dp, c.primary, CircleShape)
                    .clickable { onLockChange(false) }
                    .semantics { contentDescription = "Zoom locked: tap to unlock" },
                contentAlignment = Alignment.Center,
            ) { SymIcon(Sym.Lock, size = 16.dp, tint = c.onPrimarySoft) }
        }
    }
}

@Composable
private fun ChipPart(text: String, style: TextStyle, color: Color, start: androidx.compose.ui.unit.Dp, end: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    Box(
        Modifier.height(38.dp).clip(RoundedCornerShape(19.dp)).clickable(onClick = onClick).padding(start = start, end = end),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = style, color = color) }
}

/** One 42-dp page number; the current page is `primarySoft` with a `primary` ring. */
@Composable
private fun PageTile(index: Int, current: Boolean, onClick: () -> Unit) {
    val c = Oi.colors
    val shape = RoundedCornerShape(10.dp)
    Box(
        Modifier.size(42.dp).clip(shape)
            .background(if (current) c.primarySoft else c.field)
            .then(if (current) Modifier.border(1.dp, c.primary, shape) else Modifier)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text("${index + 1}", style = PageNumber, color = if (current) c.onPrimarySoft else c.text) }
}
