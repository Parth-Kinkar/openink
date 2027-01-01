package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FormatAlignLeft
import androidx.compose.material.icons.automirrored.outlined.FormatAlignRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.FormatAlignCenter
import androidx.compose.material.icons.outlined.FormatBold
import androidx.compose.material.icons.outlined.FormatStrikethrough
import androidx.compose.material.icons.outlined.FormatUnderlined
import androidx.compose.material.icons.outlined.FormatItalic
import androidx.compose.material.icons.outlined.FormatClear
import androidx.compose.material.icons.outlined.FormatColorFill
import androidx.compose.material.icons.outlined.FormatColorText
import androidx.compose.material.icons.outlined.GridOn
import androidx.compose.material.icons.outlined.LineWeight
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.PopupProperties
import io.github.parthkinkar.openink.canvas.CellRange
import io.github.parthkinkar.openink.canvas.CellLook
import io.github.parthkinkar.openink.canvas.TableLooks
import io.github.parthkinkar.openink.canvas.ElementPainter
import io.github.parthkinkar.openink.canvas.InkSurfaceView
import io.github.parthkinkar.openink.canvas.NightMode
import io.github.parthkinkar.openink.canvas.Tables
import io.github.parthkinkar.openink.model.TableElement
import kotlin.math.roundToInt

/** How new tables look (the table tool's settings). */
data class TableStyle(
    val rows: Int = 3,
    val cols: Int = 3,
    val headerRow: Boolean = true,
    val headerColumn: Boolean = false,
    val borderWidth: Float = 1f,
    val borderArgb: Int = 0xFF5C6370.toInt(),
    val fillArgb: Int? = null,
    val textArgb: Int = 0xFF1B1B1F.toInt(),
    val fontSize: Float = 12f,
    val font: String = "SANS",
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    val align: String = "LEFT",
) {
    /** A table with this look, [width] × [height] points. */
    fun make(id: String, width: Float = cols * Tables.DEFAULT_COL_WIDTH, height: Float = rows * Tables.DEFAULT_ROW_HEIGHT): TableElement {
        val t = Tables.create(id, rows, cols, width, height)
        return t.copy(
            headerRow = headerRow, headerColumn = headerColumn, borderWidth = borderWidth, borderArgb = borderArgb,
            outerBorderWidth = borderWidth * 1.5f, fillArgb = fillArgb, textArgb = textArgb, fontSize = fontSize, font = font,
            cells = t.cells.map { it.copy(bold = bold, italic = italic, underline = underline, strike = strike, align = align) },
        )
    }

    /** The text look new tables get, for the text card. */
    fun look() = CellLook(fontSize, font, bold, italic, underline, strike, align, textArgb, fillArgb)

    fun withLook(l: CellLook) = copy(
        fontSize = l.fontSize, font = l.font, bold = l.bold, italic = l.italic, underline = l.underline,
        strike = l.strike, align = l.align, textArgb = l.colorArgb, fillArgb = l.fillArgb,
    )

    companion object {
        const val MAX_COUNT = 20
    }
}

/** Border colours offered first. */
internal val TableBorderColors = listOf(Color(0xFF1B1B1F), Color(0xFF5C6370), Color(0xFFE03131), Color(0xFF1098AD), Color(0xFF3B5BDB), Color(0xFF2F9E44))
/** Soft cell / table fills. */
internal val TableFills = listOf(
    Color(0xFFE9ECEF), Color(0xFFFFE3E3), Color(0xFFFFF3BF), Color(0xFFD3F9D8), Color(0xFFD0EBFF), Color(0xFFE5DBFF), Color(0xFFFFFFFF),
)
private val TableTextColors = listOf(Color(0xFF1B1B1F), Color(0xFF3B5BDB), Color(0xFFE03131), Color(0xFF2F9E44), Color(0xFF9C36B5), Color(0xFFFFFFFF))

/** The table tool's bar: border width, colours, more (card), text of new tables, insert a table. */
@Composable
internal fun TableToolOptions(style: TableStyle, onStyle: (TableStyle) -> Unit, vertical: Boolean, onOpenCard: () -> Unit, onInsert: () -> Unit) {
    var widthOpen by remember { mutableStateOf(false) }
    Box {
        BarPill(points(style.borderWidth), Sym.LineWeight, "Border width", onClick = { widthOpen = !widthOpen })
        if (widthOpen) Popup(popupPositionProvider = AboveOrBelow, onDismissRequest = { widthOpen = false }) {
            val c = Oi.colors
            val shape = RoundedCornerShape(22.dp)
            Row(
                Modifier.padding(16.dp).height(44.dp).shadow(10.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
                    .clip(shape).background(c.card).border(1.dp, c.outline, shape).padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Border", style = CardLabelStyle.copy(fontSize = 12.5.sp), color = c.text)
                OiSlider(style.borderWidth / 6f, { onStyle(style.copy(borderWidth = (it * 12).roundToInt() / 2f)) }, Modifier.width(200.dp), steps = 11)
                ValuePill(points(style.borderWidth))
            }
        }
    }
    BarDivider(vertical)
    LocalPalettes.current.colors(PaletteId.TABLE_BORDER).take(3).forEach { c -> RingDot(c, selected = c.toArgb() == style.borderArgb) { onStyle(style.copy(borderArgb = c.toArgb())) } }
    BarChoice("More colours and settings", false, onOpenCard) { tint -> SymIcon(Sym.AddCircleOutline, size = 18.dp, tint = tint) }
    TextCardButton(vertical, "Text of new tables", style.look(), fillLabel = "Table fill", onChange = { f, _ -> onStyle(style.withLook(f(style.look()))) }, onSlideDone = {})
    BarDivider(vertical)
    BarPill(if (vertical) null else "Insert", Sym.TableChart, "Insert a table", onClick = onInsert)
}

/** A colour as a ring (the border colour). */
@Composable
private fun RingDot(color: Color, selected: Boolean, onClick: () -> Unit) {
    val c = Oi.colors
    Box(
        Modifier.size(30.dp).clip(CircleShape)
            .then(if (selected) Modifier.background(c.primarySoft).border(1.5.dp, c.primary, CircleShape) else Modifier)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(20.dp).border(1.dp, c.textMuted.copy(alpha = 0.5f), CircleShape).padding(1.dp).border(4.dp, color, CircleShape))
    }
}

/** A row of colour dots (+ the wheel) inside a menu. [none] adds a "no colour" choice. */
@Composable
private fun ColorRow(colors: List<Color>, current: Int?, none: Boolean = false, onPick: (Int?) -> Unit) {
    var wheel by remember { mutableStateOf(false) }
    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (none) NoneDot(current == null) { onPick(null) }
        colors.forEach { c -> ColorDot(c, selected = c.toArgb() == current, size = 32.dp) { onPick(c.toArgb()) } }
        ColorWheelButton(current?.let { Color(it) } ?: Color.Unspecified, custom = current != null && colors.none { it.toArgb() == current }, size = 32.dp) { wheel = true }
    }
    if (wheel) ColorPickerDialog(current?.let { Color(it) } ?: colors.first(), onPick = { onPick(it.toArgb()) }, onDismiss = { wheel = false })
}

/** "No colour": a dashed circle crossed out. */
@Composable
private fun NoneDot(selected: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme.onSurface
    val ring = MaterialTheme.colorScheme.primary
    Canvas(Modifier.size(32.dp).clip(CircleShape).clickable(onClick = onClick)) {
        val r = size.minDimension / 2 - 4.dp.toPx()
        drawCircle(c, r, style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))))
        drawLine(c, Offset(center.x - r * 0.7f, center.y - r * 0.7f), Offset(center.x + r * 0.7f, center.y + r * 0.7f), 1.5.dp.toPx())
        if (selected) drawCircle(ring, size.minDimension / 2 - 1.dp.toPx(), style = Stroke(2.dp.toPx()))
    }
}

/** The table tool's card: preview, headers, columns and rows, border width and colour, fill. */
@Composable
internal fun TableSettingsContent(style: TableStyle, onStyle: (TableStyle) -> Unit) {
    TablePreview(style)
    SwitchRow("Header column", on = style.headerColumn) { onStyle(style.copy(headerColumn = it)) }
    SwitchRow("Header row", on = style.headerRow) { onStyle(style.copy(headerRow = it)) }
    SettingRow("Columns", strong = false) { CountStepper(style.cols) { onStyle(style.copy(cols = it)) } }
    SettingRow("Rows", strong = false) { CountStepper(style.rows) { onStyle(style.copy(rows = it)) } }
    LabelValueRow("Border width", points(style.borderWidth))
    fun width(steps: Int) = onStyle(style.copy(borderWidth = steps.coerceIn(0, 12) / 2f))
    val steps = (style.borderWidth * 2).roundToInt()
    StepSlider(
        style.borderWidth / 6f, { width((it * 12).roundToInt()) }, onMinus = { width(steps - 1) }, onPlus = { width(steps + 1) },
        minusEnabled = steps > 0, plusEnabled = steps < 12, steps = 11, minusLabel = "Thinner", plusLabel = "Thicker",
    )
    CardColourBlock("Border colour", Color(style.borderArgb), PaletteId.TABLE_BORDER) { if (it != null) onStyle(style.copy(borderArgb = it.toArgb())) }
    CardColourBlock("Fill colour", style.fillArgb?.let { Color(it) }, PaletteId.TABLE_FILL, none = true) { onStyle(style.copy(fillArgb = it?.toArgb())) }
}

/** "− 3 +" in a `field` pill. */
@Composable
private fun CountStepper(value: Int, onChange: (Int) -> Unit) {
    val c = Oi.colors
    Row(
        Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).background(c.field).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(26.dp).clip(CircleShape).clickable(enabled = value > 1) { onChange((value - 1).coerceAtLeast(1)) }, contentAlignment = Alignment.Center) {
            SymIcon(Sym.Remove, size = 16.dp, tint = if (value > 1) c.textMuted else c.textFaint, contentDescription = "Fewer")
        }
        Text("$value", style = CardLabelStyle, color = c.text, modifier = Modifier.width(30.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        val more = value < TableStyle.MAX_COUNT
        Box(Modifier.size(26.dp).clip(CircleShape).clickable(enabled = more) { onChange((value + 1).coerceAtMost(TableStyle.MAX_COUNT)) }, contentAlignment = Alignment.Center) {
            SymIcon(Sym.Add, size = 16.dp, tint = if (more) c.textMuted else c.textFaint, contentDescription = "More")
        }
    }
}

@Composable
private fun ValueChip(text: String) {
    Box(
        Modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(horizontal = 14.dp, vertical = 6.dp),
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}

/** The table as it will be made, drawn by the same code as on the page. */
@Composable
private fun TablePreview(style: TableStyle) {
    Canvas(Modifier.fillMaxWidth().height(108.dp).clip(RoundedCornerShape(16.dp)).background(Oi.colors.bg).border(1.dp, Oi.colors.outline, RoundedCornerShape(16.dp))) {
        val t = style.make("preview").let { if (it.fillArgb == null) it.copy(fillArgb = 0xFFFFFFFF.toInt()) else it }
        val s = minOf((size.width - 48.dp.toPx()) / t.width, (size.height - 32.dp.toPx()) / t.height)
        drawIntoCanvas { c ->
            val canvas = c.nativeCanvas
            canvas.save()
            canvas.translate(size.width / 2, size.height / 2)
            canvas.scale(s, s)
            ElementPainter.draw(canvas, t, null)
            canvas.restore()
        }
    }
}

/** Small icons: a grid with its first row (or column) filled. */
@Composable
private fun HeaderIcon(row: Boolean, color: Color) {
    Canvas(Modifier.size(22.dp)) {
        val s = size.minDimension
        val line = 1.5.dp.toPx()
        val r = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx())
        if (row) drawRect(color, Offset(s * 0.1f, s * 0.1f), Size(s * 0.8f, s * 0.27f)) else drawRect(color, Offset(s * 0.1f, s * 0.1f), Size(s * 0.27f, s * 0.8f))
        drawRoundRect(color, Offset(s * 0.1f, s * 0.1f), Size(s * 0.8f, s * 0.8f), r, style = Stroke(line))
        drawLine(color, Offset(s * 0.1f, s * 0.5f), Offset(s * 0.9f, s * 0.5f), line)
        drawLine(color, Offset(s * 0.5f, s * 0.1f), Offset(s * 0.5f, s * 0.9f), line)
    }
}

/** Bar over a selected table (FigCraft "TableBar"): lasso it, colours, border width, text, headers, even sizes, delete. */
@Composable
internal fun TableBar(surface: InkSurfaceView, table: TableElement, onLasso: () -> Unit) {
    if (table.locked) { LockedBar(onUnlock = { surface.unlockSelectedTable() }, onLasso = onLasso); return }
    ContextBar {
        ContextButton("Lasso the table", onClick = onLasso) { tint -> SymIcon(Sym.LassoSelect, size = 20.dp, tint = tint) }
        ContextDivider()
        ColourButton(
            "Border colour", TableBorderColors, current = table.borderArgb, edit = PaletteId.TABLE_BORDER,
            onOpacity = { argb, done -> surface.previewSelectedTable { Tables.bordered(it, argb = argb) }; if (done) surface.endTablePreview(commit = true) },
            onPick = { c -> surface.updateSelectedTable { Tables.bordered(it, argb = c ?: it.borderArgb) } },
        ) {
            Box(Modifier.size(20.dp).border(4.dp, Color(table.borderArgb), CircleShape))
        }
        ColourButton(
            "Fill colour", TableFills, current = table.fillArgb, none = true, edit = PaletteId.TABLE_FILL,
            onOpacity = { argb, done -> surface.previewSelectedTable { it.copy(fillArgb = argb) }; if (done) surface.endTablePreview(commit = true) },
            onPick = { c -> surface.updateSelectedTable { it.copy(fillArgb = c) } },
        ) { tint ->
            SymIcon(Sym.FormatColorFill, size = 20.dp, tint = tint)
        }
        SliderButton(
            Sym.LineWeight, "Border width", table.borderWidth, 0f..6f, steps = 11, format = ::points,
            onSlide = { w -> surface.previewSelectedTable { Tables.bordered(it, width = w).copy(outerBorderWidth = if (w == 0f) 0f else maxOf(it.outerBorderWidth, w)) } },
            onDone = { surface.endTablePreview(commit = true) },
        )
        TextCardButton(false, "Table text", TableLooks.of(table, null), fillLabel = "Table fill", onChange = { f, live -> changeText(surface, null, f, live) }, onSlideDone = { surface.endTablePreview(commit = true) }, context = true)
        ContextDivider()
        ContextButton("Header row", selected = table.headerRow, onClick = { surface.updateSelectedTable { it.copy(headerRow = !it.headerRow, headerBottom = false) } }) { HeaderIcon(row = true, color = it) }
        ContextButton("Header column", selected = table.headerColumn, onClick = { surface.updateSelectedTable { it.copy(headerColumn = !it.headerColumn, headerRight = false) } }) { HeaderIcon(row = false, color = it) }
        ContextSymButton(Sym.GridOn, "Same size for every row and column") { surface.updateSelectedTable { Tables.distributeRows(Tables.distributeColumns(it)) } }
        ContextSymButton(Sym.SwapHoriz, "Same width for every column") { surface.updateSelectedTable { Tables.distributeColumns(it) } }
        ContextSymButton(Sym.SwapVert, "Same height for every row") { surface.updateSelectedTable { Tables.distributeRows(it) } }
        ContextDivider()
        ContextSymButton(Sym.Delete, "Delete table", danger = true) { surface.updateSelectedTable { null } }
    }
}

/** Bar for picked cells, rows or columns (FigCraft "CellBar"): border, colours, text, join, insert, delete, clear. */
@Composable
internal fun CellBar(surface: InkSurfaceView, table: TableElement, range: CellRange) {
    val first = table.cell(range.top, range.left)
    fun cells(change: (io.github.parthkinkar.openink.model.TableCell) -> io.github.parthkinkar.openink.model.TableCell) =
        surface.updateSelectedTable { Tables.fitRows(Tables.updateCells(it, range, change)) }
    ContextBar {
        ContextSymButton(Sym.TableChart, "Whole table") { surface.selectWholeTable() }
        ContextDivider()
        val border = first.borderArgb ?: table.borderArgb
        ColourButton(
            "Border colour", TableBorderColors, current = border, edit = PaletteId.TABLE_BORDER,
            onPick = { c -> if (c != null) cells { it.copy(borderArgb = c) } },
        ) {
            Box(Modifier.size(20.dp).border(4.dp, Color(border), CircleShape))
        }
        ColourButton(
            "Cell colour", TableFills, current = first.fillArgb, none = true, edit = PaletteId.TABLE_FILL,
            onPick = { c -> cells { it.copy(fillArgb = c) } },
        ) { tint ->
            SymIcon(Sym.FormatColorFill, size = 20.dp, tint = tint)
        }
        SliderButton(
            Sym.LineWeight, "Border width", first.borderWidth ?: table.borderWidth, 0f..6f, steps = 11, format = ::points,
            onSlide = { w -> surface.previewSelectedTable { t -> Tables.updateCells(t, range) { it.copy(borderWidth = w) } } },
            onDone = { surface.endTablePreview(commit = true) },
        )
        if (!Tables.canMerge(table, range)) ContextSymButton(Sym.Edit, "Type in the cell") { surface.typeInPickedCell() }
        TextCardButton(false, "Cell text", TableLooks.of(table, range), fillLabel = "Cell colour", onChange = { f, live -> changeText(surface, range, f, live) }, onSlideDone = { surface.endTablePreview(commit = true) }, context = true)
        ContextSymButton(Sym.FormatBold, "Bold", selected = first.bold) { cells { c -> c.copy(bold = !first.bold) } }
        ContextSymButton(
            when (first.align) { "CENTER" -> Sym.FormatAlignCenter; "RIGHT" -> Sym.FormatAlignRight; else -> Sym.FormatAlignLeft },
            "Alignment",
        ) {
            val next = when (first.align) { "LEFT" -> "CENTER"; "CENTER" -> "RIGHT"; else -> "LEFT" }
            cells { it.copy(align = next) }
        }
        ContextDivider()
        if (Tables.canMerge(table, range)) ContextButton("Merge cells", onClick = { surface.updateSelectedTable { Tables.merge(it, range) } }) { MergeIcon(it, apart = false) }
        if (Tables.canSplit(table, range)) ContextButton("Split cells", onClick = { surface.updateSelectedTable { Tables.split(it, range) } }) { MergeIcon(it, apart = true) }
        val rows = surface.tablePart != InkSurfaceView.TablePart.COLUMNS
        val columns = surface.tablePart != InkSurfaceView.TablePart.ROWS
        ContextMenuButton("Insert", "Insert", width = 220.dp, icon = { tint -> SymIcon(Sym.Add, size = 20.dp, tint = tint) }) { close ->
            if (rows) OiMenuItem("Row above", Sym.ArrowUpward, onClick = { surface.updateSelectedTable { Tables.insertRow(it, range.top) }; close() })
            if (rows) OiMenuItem("Row below", Sym.ArrowDownward, onClick = { surface.updateSelectedTable { Tables.insertRow(it, range.bottom + 1) }; close() })
            if (columns) OiMenuItem("Column left", Sym.ArrowBack, onClick = { surface.updateSelectedTable { Tables.insertColumn(it, range.left) }; close() })
            if (columns) OiMenuItem("Column right", Sym.ArrowForward, onClick = { surface.updateSelectedTable { Tables.insertColumn(it, range.right + 1) }; close() })
        }
        ContextMenuButton("Delete", "Delete", width = 220.dp, icon = { tint -> SymIcon(Sym.DeleteSweep, size = 20.dp, tint = tint) }) { close ->
            if (rows) OiMenuItem(
                if (range.bottom > range.top) "Delete rows" else "Delete row", Sym.DeleteSweep, danger = true,
                enabled = range.bottom - range.top + 1 < table.rows,
                onClick = { surface.updateSelectedTable { Tables.deleteRows(it, range.top, range.bottom) }; surface.selectWholeTable(); close() },
            )
            if (columns) OiMenuItem(
                if (range.right > range.left) "Delete columns" else "Delete column", Sym.Delete, danger = true,
                enabled = range.right - range.left + 1 < table.cols,
                onClick = { surface.updateSelectedTable { Tables.deleteColumns(it, range.left, range.right) }; surface.selectWholeTable(); close() },
            )
        }
        ContextSymButton(Sym.FormatClear, "Clear text") { cells { it.copy(text = "") } }
    }
}

/** Two cells becoming one, or one becoming two ([apart]): a box with arrows inwards or outwards. */
@Composable
private fun MergeIcon(color: Color, apart: Boolean) {
    Canvas(Modifier.size(20.dp)) {
        val s = size.width
        val w = 1.6.dp.toPx()
        drawRoundRect(color, Offset(s * 0.06f, s * 0.2f), Size(s * 0.88f, s * 0.6f), androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()), style = Stroke(w))
        if (apart) drawLine(color, Offset(s / 2, s * 0.2f), Offset(s / 2, s * 0.8f), w)
        for (side in listOf(-1f, 1f)) {
            val tip = s / 2 + side * s * (if (apart) 0.32f else 0.08f)
            val back = tip + side * s * (if (apart) -0.12f else 0.12f)
            drawLine(color, Offset(tip, s / 2), Offset(back, s * 0.38f), w)
            drawLine(color, Offset(tip, s / 2), Offset(back, s * 0.62f), w)
        }
    }
}

/** The "+" menu at the table's corner (FigCraft "TablePlusMenu"): add a row or a column at the end. */
@Composable
internal fun TablePlusMenu(x: Float, y: Float, onRow: () -> Unit, onColumn: () -> Unit, onDismiss: () -> Unit) {
    val density = LocalDensity.current
    val offset = with(density) { IntOffset((x - 90.dp.toPx()).roundToInt(), (y + 24.dp.toPx()).roundToInt()) }
    Popup(offset = offset, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        // Room around the surface so its shadow isn't clipped by the popup window.
        Box(Modifier.padding(16.dp)) {
            FloatingSurface(24.dp) {
                Row(Modifier.padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PlusPill("Row", onRow)
                    PlusPill("Column", onColumn)
                }
            }
        }
    }
}

@Composable
private fun PlusPill(text: String, onClick: () -> Unit) {
    val c = Oi.colors
    Row(
        Modifier.height(36.dp).clip(RoundedCornerShape(12.dp)).background(c.field).clickable(onClick = onClick).padding(start = 10.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SymIcon(Sym.Add, size = 16.dp, tint = c.primary, contentDescription = null)
        Text(text, style = OiType.Button.copy(fontSize = 13.sp), color = c.text)
    }
}

/** A cell being typed in: which table, which cell. */
data class TableTyping(val regionKey: String, val tableId: String, val row: Int, val col: Int)

/** The text field over a cell of the selected table, at the page's zoom. */
@Composable
internal fun TableCellEditOverlay(surface: InkSurfaceView, typing: TableTyping, value: TextFieldValue, onValueChange: (TextFieldValue) -> Unit, tick: Int) {
    val density = LocalDensity.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(typing) { focus.requestFocus() }
    tick.let { }
    val t = surface.selectedTable()?.second?.takeIf { it.id == typing.tableId } ?: return
    val geo = surface.tableCellScreen(typing.row, typing.col) ?: return
    val scale = surface.pxPerPt
    val cell = t.cell(typing.row, typing.col)
    val night = surface.showsNight(t.cx, t.cy)
    val fill = cell.fillArgb ?: t.fillArgb
    val back = fill?.let { Color(it).fillAt(night) } ?: Color(surface.currentPaperArgb()).let { if (night) Color(NightMode.color(it.toArgb())) else it }
    val style = TextStyle(
        color = Color(cell.textArgb ?: t.textArgb).let { if (fill == null) it.inkAt(night) else it.onFillAt(night, fill) },
        fontSize = with(density) { (t.fontSize * scale).toSp() },
        fontFamily = fontFamily(cell.font ?: t.font, cell.bold || Tables.isHeader(t, typing.row, typing.col), cell.italic),
        fontWeight = if (cell.bold || Tables.isHeader(t, typing.row, typing.col)) FontWeight.Bold else FontWeight.Normal,
        textAlign = when (cell.align) { "CENTER" -> TextAlign.Center; "RIGHT" -> TextAlign.Right; else -> TextAlign.Left },
    )
    BasicTextField(
        value = value, onValueChange = onValueChange, textStyle = style,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        modifier = Modifier
            .offset { IntOffset(geo[0].roundToInt(), geo[1].roundToInt()) }
            .width(with(density) { geo[2].toDp() })
            .heightIn(min = with(density) { geo[3].toDp() })
            .graphicsLayer { rotationZ = geo[4]; transformOrigin = TransformOrigin(0f, 0f) }
            .background(back)
            .border(2.dp, MaterialTheme.colorScheme.primary)
            .padding(with(density) { (Tables.CELL_PAD * scale).toDp() })
            .focusRequester(focus),
    )
}

private fun points(v: Float) = if (v == 0f) "None" else "${(v * 10).roundToInt() / 10f} pt".replace(".0 pt", " pt")

/** Changes the text of picked cells ([range]) or the whole table (null); a live change is previewed until the slide ends. */
private fun changeText(surface: InkSurfaceView, range: CellRange?, f: (CellLook) -> CellLook, live: Boolean) {
    if (live) surface.previewSelectedTable { TableLooks.apply(it, range, f) }
    else surface.updateSelectedTable { TableLooks.apply(it, range, f) }
}

/** Places a popup above its anchor (the button), or below when there's no room above. */
private object AboveOrBelow : androidx.compose.ui.window.PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: androidx.compose.ui.unit.IntRect, windowSize: androidx.compose.ui.unit.IntSize,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection, popupContentSize: androidx.compose.ui.unit.IntSize,
    ): IntOffset {
        val gap = 12
        val x = (anchorBounds.center.x - popupContentSize.width / 2).coerceIn(8, maxOf(8, windowSize.width - popupContentSize.width - 8))
        val above = anchorBounds.top - gap - popupContentSize.height
        val y = if (above >= 8) above else anchorBounds.bottom + gap
        return IntOffset(x, y)
    }
}

/**
 * A bar button that opens a slider just above it; the value changes live while sliding ([onSlide])
 * and [onDone] runs when the finger lifts or the slider closes (one undo step there).
 */
@Composable
internal fun SliderButton(
    sym: String, label: String, value: Float,
    range: ClosedFloatingPointRange<Float>, steps: Int, format: (Float) -> String,
    onSlide: (Float) -> Unit, onDone: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        ContextSymButton(sym, label, selected = open) { open = !open }
        if (open) SliderPopup(label, value, range, steps, format, onSlide, onDone) { open = false }
    }
}

/** A slider in a pill beside the button it belongs to. */
@Composable
internal fun SliderPopup(
    label: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int, format: (Float) -> String,
    onSlide: (Float) -> Unit, onDone: () -> Unit, onClose: () -> Unit,
) {
    var v by remember(value) { mutableStateOf(value) }
    val span = range.endInclusive - range.start
    Popup(popupPositionProvider = AboveOrBelow, onDismissRequest = { onClose(); onDone() }) {
        SliderPill(
            label = label, value = format(v), fraction = (v - range.start) / span, steps = steps,
            onChange = { f -> v = range.start + f * span; onSlide(v) },
            onDone = onDone,
            onClose = { onClose(); onDone() },
        )
    }
}

/** Opens the text card ([TableTextContent]) beside the button. */
@Composable
private fun TextCardButton(
    vertical: Boolean, title: String, look: CellLook, fillLabel: String,
    onChange: (f: (CellLook) -> CellLook, live: Boolean) -> Unit, onSlideDone: () -> Unit,
    /** On a 48-dp context bar (table / cell bar) instead of the tool's settings bar. */
    context: Boolean = false,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        if (context) ContextSymButton(Sym.FormatColorText, title, selected = open) { open = !open }
        else BarChoice(title, open, { open = !open }) { tint -> Icon(Icons.Outlined.FormatColorText, null, tint = tint, modifier = Modifier.size(20.dp)) }
        if (open) ToolSettingsPopup(title, Sym.TextFields, vertical, onDismiss = { open = false; onSlideDone() }) {
            TableTextContent(look, fillLabel, onChange, onSlideDone)
        }
    }
}

/**
 * The text card (like the text box's): preview, font size (live slider), font, background, style,
 * alignment, colour. Every change is a function of the current look, so cells that differ keep
 * what isn't changed.
 */
@Composable
internal fun TableTextContent(look: CellLook, fillLabel: String, onChange: (f: (CellLook) -> CellLook, live: Boolean) -> Unit, onSlideDone: () -> Unit) {
    var size by remember(look.fontSize) { mutableStateOf(look.fontSize) }
    var fontMenu by remember { mutableStateOf(false) }
    var fillMenu by remember { mutableStateOf(false) }
    var wheel by remember { mutableStateOf(false) }
    val own = ownFonts()
    var ownFontsOpen by remember { mutableStateOf(false) }
    if (ownFontsOpen) OwnFontsDialog(look.font, onPick = { f -> onChange({ it.copy(font = f) }, false) }, onDismiss = { ownFontsOpen = false })
    // Preview
    Box(
        Modifier.fillMaxWidth().height(96.dp).clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLowest),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "Text",
            style = TextStyle(
                color = Color(look.colorArgb),
                fontSize = with(LocalDensity.current) { (minOf(size, 40f) * 1.6f).dp.toSp() },
                fontFamily = fontFamily(look.font, look.bold, look.italic),
                fontWeight = if (look.bold) FontWeight.Bold else FontWeight.Normal,
                fontStyle = if (look.italic) androidx.compose.ui.text.font.FontStyle.Italic else androidx.compose.ui.text.font.FontStyle.Normal,
                textDecoration = androidx.compose.ui.text.style.TextDecoration.combine(listOfNotNull(
                    androidx.compose.ui.text.style.TextDecoration.Underline.takeIf { look.underline },
                    androidx.compose.ui.text.style.TextDecoration.LineThrough.takeIf { look.strike },
                )),
            ),
            modifier = Modifier.background(look.fillArgb?.let { Color(it) } ?: Color.Transparent).padding(horizontal = 10.dp, vertical = 2.dp),
        )
    }
    Spacer(Modifier.height(12.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Font size", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        ValueChip("${size.roundToInt()}")
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        BarButton(onClick = { val s = (size.roundToInt() - 1).coerceAtLeast(6).toFloat(); size = s; onChange({ it.copy(fontSize = s) }, false) }, name = "Smaller text") { Icon(Icons.Outlined.Remove, "Smaller text") }
        Slider(
            value = size, valueRange = 6f..72f,
            onValueChange = { s -> size = s.roundToInt().toFloat(); onChange({ it.copy(fontSize = size) }, true) },
            onValueChangeFinished = onSlideDone,
            modifier = Modifier.weight(1f),
        )
        BarButton(onClick = { val s = (size.roundToInt() + 1).coerceAtMost(72).toFloat(); size = s; onChange({ it.copy(fontSize = s) }, false) }, name = "Larger text") { Icon(Icons.Outlined.Add, "Larger text") }
    }
    HorizontalDivider(Modifier.padding(vertical = 8.dp))
    CardRow("Font") {
        Box {
            Box(
                Modifier.clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .clickable { fontMenu = true }.padding(horizontal = 16.dp, vertical = 8.dp),
            ) { Text(fontLabel(look.font, own), fontFamily = fontFamily(look.font), style = MaterialTheme.typography.labelLarge, maxLines = 1) }
            androidx.compose.material3.DropdownMenu(expanded = fontMenu, onDismissRequest = { fontMenu = false }) {
                fontChoices(own).forEach { (f, name) ->
                    DropdownMenuItem(
                        text = { Text(name, fontFamily = fontFamily(f), color = if (f == look.font) MaterialTheme.colorScheme.primary else Color.Unspecified) },
                        onClick = { onChange({ it.copy(font = f) }, false); fontMenu = false },
                    )
                }
                DropdownMenuItem(text = { Text("More fonts…") }, onClick = { fontMenu = false; ownFontsOpen = true })
            }
        }
    }
    CardRow(fillLabel) {
        Box {
            val fill = look.fillArgb
            if (fill == null) NoneDot(false) { fillMenu = true } else ColorDot(Color(fill), selected = false, size = 32.dp) { fillMenu = true }
            androidx.compose.material3.DropdownMenu(expanded = fillMenu, onDismissRequest = { fillMenu = false }) {
                ColorRow(LocalPalettes.current.colors(PaletteId.TABLE_FILL), fill, none = true) { c -> onChange({ it.copy(fillArgb = c) }, false); fillMenu = false }
            }
        }
    }
    CardRow("Style") {
        IconSegmented(
            listOf(
                Triple(Icons.Outlined.FormatBold, "Bold", look.bold),
                Triple(Icons.Outlined.FormatItalic, "Italic", look.italic),
                Triple(Icons.Outlined.FormatUnderlined, "Underline", look.underline),
                Triple(Icons.Outlined.FormatStrikethrough, "Strikethrough", look.strike),
            ),
        ) { i ->
            onChange({
                when (i) {
                    0 -> it.copy(bold = !look.bold)
                    1 -> it.copy(italic = !look.italic)
                    2 -> it.copy(underline = !look.underline)
                    else -> it.copy(strike = !look.strike)
                }
            }, false)
        }
    }
    CardRow("Horizontal alignment") {
        val aligns = listOf("LEFT", "CENTER", "RIGHT")
        IconSegmented(
            listOf(
                Triple(Icons.AutoMirrored.Outlined.FormatAlignLeft, "Left", look.align == "LEFT"),
                Triple(Icons.Outlined.FormatAlignCenter, "Centre", look.align == "CENTER"),
                Triple(Icons.AutoMirrored.Outlined.FormatAlignRight, "Right", look.align == "RIGHT"),
            ),
        ) { i -> onChange({ it.copy(align = aligns[i]) }, false) }
    }
    Spacer(Modifier.height(6.dp))
    Text("Colour", style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        TableTextColors.forEach { c -> ColorDot(c, selected = c.toArgb() == look.colorArgb, size = 30.dp) { onChange({ it.copy(colorArgb = c.toArgb()) }, false) } }
        ColorWheelButton(Color(look.colorArgb), custom = TableTextColors.none { it.toArgb() == look.colorArgb }, size = 30.dp) { wheel = true }
    }
    Spacer(Modifier.height(6.dp))
    if (wheel) ColorPickerDialog(Color(look.colorArgb), onPick = { c -> onChange({ it.copy(colorArgb = c.toArgb()) }, false) }, onDismiss = { wheel = false }, title = "Text colour")
}

@Composable
private fun CardRow(label: String, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        content()
    }
}

/** Joined icon buttons (selected ones filled). */
@Composable
private fun IconSegmented(items: List<Triple<androidx.compose.ui.graphics.vector.ImageVector, String, Boolean>>, onClick: (Int) -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    val outline = MaterialTheme.colorScheme.outline
    Row(Modifier.height(44.dp).clip(shape).border(1.dp, outline, shape)) {
        items.forEachIndexed { i, (icon, label, on) ->
            if (i > 0) VerticalDivider(color = outline)
            Box(
                Modifier.width(46.dp).height(44.dp)
                    .background(if (on) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                    .clickable { onClick(i) },
                contentAlignment = Alignment.Center,
            ) { Icon(icon, contentDescription = label, tint = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface) }
        }
    }
}
