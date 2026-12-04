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
import androidx.compose.ui.window.PopupProperties
import io.github.parthkinkar.openink.canvas.CellRange
import io.github.parthkinkar.openink.canvas.ElementPainter
import io.github.parthkinkar.openink.canvas.InkSurfaceView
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
) {
    /** A table with this look, [width] × [height] points. */
    fun make(id: String, width: Float = cols * Tables.DEFAULT_COL_WIDTH, height: Float = rows * Tables.DEFAULT_ROW_HEIGHT) =
        Tables.create(id, rows, cols, width, height).copy(
            headerRow = headerRow, headerColumn = headerColumn, borderWidth = borderWidth, borderArgb = borderArgb,
            outerBorderWidth = borderWidth * 1.5f, fillArgb = fillArgb, textArgb = textArgb,
        )

    companion object {
        const val MAX_COUNT = 20
    }
}

/** Border colours offered first. */
private val TableBorderColors = listOf(Color(0xFF1B1B1F), Color(0xFF5C6370), Color(0xFFE03131), Color(0xFF1098AD), Color(0xFF3B5BDB), Color(0xFF2F9E44))
/** Soft cell / table fills. */
private val TableFills = listOf(
    Color(0xFFE9ECEF), Color(0xFFFFE3E3), Color(0xFFFFF3BF), Color(0xFFD3F9D8), Color(0xFFD0EBFF), Color(0xFFE5DBFF), Color(0xFFFFFFFF),
)
private val TableTextColors = listOf(Color(0xFF1B1B1F), Color(0xFF3B5BDB), Color(0xFFE03131), Color(0xFF2F9E44), Color(0xFF9C36B5), Color(0xFFFFFFFF))
private val BorderWidths = listOf(0f, 0.5f, 1f, 1.5f, 2f, 3f, 4f)

/** The table tool's bar: border width, colours, more (card), text colour, insert a table. */
@Composable
internal fun TableToolOptions(style: TableStyle, onStyle: (TableStyle) -> Unit, vertical: Boolean, onOpenCard: () -> Unit, onInsert: () -> Unit) {
    MenuButton(icon = { Icon(Icons.Outlined.LineWeight, null) }, label = "Border width") { close ->
        BorderWidths.forEach { w -> WidthItem(w, w == style.borderWidth) { onStyle(style.copy(borderWidth = w)); close() } }
    }
    BarDivider(vertical)
    TableBorderColors.take(3).forEach { c -> RingDot(c, selected = c.toArgb() == style.borderArgb) { onStyle(style.copy(borderArgb = c.toArgb())) } }
    BarButton(onClick = onOpenCard) { Icon(Icons.Outlined.AddCircleOutline, contentDescription = "More colours and settings") }
    MenuButton(icon = { Icon(Icons.Outlined.FormatColorText, null) }, label = "Text colour") { close ->
        ColorRow(TableTextColors, style.textArgb) { c -> if (c != null) onStyle(style.copy(textArgb = c)); close() }
    }
    BarDivider(vertical)
    BarButton(onClick = onInsert) { Icon(Icons.Outlined.TableChart, contentDescription = "Insert a table") }
}

/** A colour as a ring (the border colour), like the screenshot's dots. */
@Composable
private fun RingDot(color: Color, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(30.dp).clip(CircleShape).clickable(onClick = onClick)
            .then(if (selected) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(20.dp).border(4.dp, color, CircleShape).border(5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.3f), CircleShape))
    }
}

@Composable
private fun WidthItem(w: Float, selected: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val c = MaterialTheme.colorScheme.onSurface
                Canvas(Modifier.size(width = 64.dp, height = 16.dp)) {
                    if (w > 0f) drawLine(c, Offset(0f, center.y), Offset(size.width, center.y), strokeWidth = (w * 1.6f).dp.toPx())
                }
                Spacer(Modifier.width(12.dp))
                Text(if (w == 0f) "None" else "${w.toString().removeSuffix(".0")} pt", color = if (selected) MaterialTheme.colorScheme.primary else Color.Unspecified)
            }
        },
        onClick = onClick,
    )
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

/** The table tool's card: preview, headers, rows and columns, border width and colour, fill. */
@Composable
internal fun TableSettingsContent(style: TableStyle, onStyle: (TableStyle) -> Unit) {
    var pickingBorder by remember { mutableStateOf(false) }
    var fillMenu by remember { mutableStateOf(false) }
    TablePreview(style)
    Spacer(Modifier.height(12.dp))
    SwitchRow("Header column", style.headerColumn) { onStyle(style.copy(headerColumn = it)) }
    SwitchRow("Header row", style.headerRow) { onStyle(style.copy(headerRow = it)) }
    StepperRow("Column count", style.cols) { onStyle(style.copy(cols = it)) }
    StepperRow("Row count", style.rows) { onStyle(style.copy(rows = it)) }
    HorizontalDivider(Modifier.padding(vertical = 10.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Border width", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        ValueChip(if (style.borderWidth == 0f) "None" else style.borderWidth.toString().removeSuffix(".0"))
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        BarButton(onClick = { onStyle(style.copy(borderWidth = (style.borderWidth - 0.5f).coerceAtLeast(0f))) }) { Icon(Icons.Outlined.Remove, "Thinner") }
        Slider(
            value = style.borderWidth, valueRange = 0f..6f, steps = 11,
            onValueChange = { onStyle(style.copy(borderWidth = (it * 2).roundToInt() / 2f)) },
            modifier = Modifier.weight(1f),
        )
        BarButton(onClick = { onStyle(style.copy(borderWidth = (style.borderWidth + 0.5f).coerceAtMost(6f))) }) { Icon(Icons.Outlined.Add, "Thicker") }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Border colour", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        TableBorderColors.forEach { c -> ColorDot(c, selected = c.toArgb() == style.borderArgb, size = 30.dp) { onStyle(style.copy(borderArgb = c.toArgb())) } }
        ColorWheelButton(Color(style.borderArgb), custom = TableBorderColors.none { it.toArgb() == style.borderArgb }, size = 30.dp) { pickingBorder = true }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Fill colour", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        Box {
            val fill = style.fillArgb
            if (fill == null) NoneDot(false) { fillMenu = true } else ColorDot(Color(fill), selected = false, size = 32.dp) { fillMenu = true }
            androidx.compose.material3.DropdownMenu(expanded = fillMenu, onDismissRequest = { fillMenu = false }) {
                ColorRow(TableFills, style.fillArgb, none = true) { onStyle(style.copy(fillArgb = it)); fillMenu = false }
            }
        }
    }
    Spacer(Modifier.height(6.dp))
    if (pickingBorder) ColorPickerDialog(Color(style.borderArgb), onPick = { onStyle(style.copy(borderArgb = it.toArgb())) }, onDismiss = { pickingBorder = false }, title = "Border colour")
}

@Composable
private fun ValueChip(text: String) {
    Box(
        Modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(horizontal = 14.dp, vertical = 6.dp),
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}

@Composable
private fun SwitchRow(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = onChange)
    }
}

@Composable
private fun StepperRow(label: String, value: Int, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        BarButton(onClick = { onChange((value - 1).coerceAtLeast(1)) }, enabled = value > 1) { Icon(Icons.Outlined.Remove, "Fewer") }
        ValueChip("$value")
        BarButton(onClick = { onChange((value + 1).coerceAtMost(TableStyle.MAX_COUNT)) }, enabled = value < TableStyle.MAX_COUNT) { Icon(Icons.Outlined.Add, "More") }
    }
}

/** The table as it will be made, drawn by the same code as on the page. */
@Composable
private fun TablePreview(style: TableStyle) {
    val back = MaterialTheme.colorScheme.surfaceContainerLowest
    Canvas(Modifier.fillMaxWidth().height(140.dp).clip(RoundedCornerShape(16.dp)).background(back)) {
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

@Composable
private fun Toggle(label: String, on: Boolean, onClick: () -> Unit, icon: @Composable (Color) -> Unit) {
    val tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    BarButton(
        onClick = onClick,
        modifier = (if (on) Modifier.background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f), CircleShape) else Modifier)
            .semantics { contentDescription = label },
    ) { icon(tint) }
}

/** Bar over a selected table: lasso it, colours, border width, headers, even sizes, delete. */
@Composable
internal fun TableBar(surface: InkSurfaceView, table: TableElement, onLasso: () -> Unit) {
    Surface(shape = RoundedCornerShape(22.dp), tonalElevation = 3.dp, shadowElevation = 8.dp) {
        Row(Modifier.padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            BarButton(onClick = onLasso) { LassoIcon(MaterialTheme.colorScheme.onSurface) }
            VerticalDivider(Modifier.height(24.dp).padding(horizontal = 2.dp))
            MenuButton(icon = { Box(Modifier.size(20.dp).border(4.dp, Color(table.borderArgb), CircleShape)) }, label = "Border colour") { close ->
                ColorRow(TableBorderColors, table.borderArgb) { c -> surface.updateSelectedTable { it.copy(borderArgb = c ?: it.borderArgb) }; close() }
            }
            MenuButton(icon = { Icon(Icons.Outlined.FormatColorFill, null) }, label = "Fill colour") { close ->
                ColorRow(TableFills, table.fillArgb, none = true) { c -> surface.updateSelectedTable { it.copy(fillArgb = c) }; close() }
            }
            MenuButton(icon = { Icon(Icons.Outlined.LineWeight, null) }, label = "Border width") { close ->
                BorderWidths.forEach { w ->
                    WidthItem(w, w == table.borderWidth) { surface.updateSelectedTable { it.copy(borderWidth = w, outerBorderWidth = if (w == 0f) 0f else maxOf(it.outerBorderWidth, w)) }; close() }
                }
            }
            VerticalDivider(Modifier.height(24.dp).padding(horizontal = 2.dp))
            Toggle("Header row", table.headerRow, { surface.updateSelectedTable { it.copy(headerRow = !it.headerRow) } }) { HeaderIcon(row = true, color = it) }
            Toggle("Header column", table.headerColumn, { surface.updateSelectedTable { it.copy(headerColumn = !it.headerColumn) } }) { HeaderIcon(row = false, color = it) }
            BarButton(onClick = { surface.updateSelectedTable { Tables.distributeRows(Tables.distributeColumns(it)) } }) { Icon(Icons.Outlined.GridOn, "Same size for every row and column") }
            BarButton(onClick = { surface.updateSelectedTable { Tables.distributeColumns(it) } }) { Icon(Icons.Outlined.SwapHoriz, "Same width for every column") }
            BarButton(onClick = { surface.updateSelectedTable { Tables.distributeRows(it) } }) { Icon(Icons.Outlined.SwapVert, "Same height for every row") }
            VerticalDivider(Modifier.height(24.dp).padding(horizontal = 2.dp))
            BarButton(onClick = { surface.updateSelectedTable { null } }) { Icon(Icons.Outlined.Delete, "Delete table", tint = Color(0xFFFF8A8A)) }
        }
    }
}

/** Bar for picked cells: colours, bold, alignment, insert/delete rows and columns, clear. */
@Composable
internal fun CellBar(surface: InkSurfaceView, table: TableElement, range: CellRange) {
    val first = table.cell(range.top, range.left)
    fun cells(change: (io.github.parthkinkar.openink.model.TableCell) -> io.github.parthkinkar.openink.model.TableCell) =
        surface.updateSelectedTable { Tables.fitRows(Tables.updateCells(it, range, change)) }
    Surface(shape = RoundedCornerShape(22.dp), tonalElevation = 3.dp, shadowElevation = 8.dp) {
        Row(Modifier.padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            BarButton(onClick = { surface.selectWholeTable() }) { Icon(Icons.Outlined.TableChart, "Whole table") }
            VerticalDivider(Modifier.height(24.dp).padding(horizontal = 2.dp))
            MenuButton(icon = { Icon(Icons.Outlined.FormatColorFill, null) }, label = "Cell colour") { close ->
                ColorRow(TableFills, first.fillArgb, none = true) { c -> cells { it.copy(fillArgb = c) }; close() }
            }
            MenuButton(icon = { Icon(Icons.Outlined.FormatColorText, null) }, label = "Text colour") { close ->
                ColorRow(TableTextColors, first.textArgb ?: table.textArgb) { c -> cells { it.copy(textArgb = c) }; close() }
            }
            Toggle("Bold", first.bold, { cells { c -> c.copy(bold = !first.bold) } }) { Icon(Icons.Outlined.FormatBold, "Bold", tint = it) }
            BarButton(onClick = {
                val next = when (first.align) { "LEFT" -> "CENTER"; "CENTER" -> "RIGHT"; else -> "LEFT" }
                cells { it.copy(align = next) }
            }) {
                Icon(
                    when (first.align) {
                        "CENTER" -> Icons.Outlined.FormatAlignCenter
                        "RIGHT" -> Icons.AutoMirrored.Outlined.FormatAlignRight
                        else -> Icons.AutoMirrored.Outlined.FormatAlignLeft
                    },
                    "Alignment",
                )
            }
            VerticalDivider(Modifier.height(24.dp).padding(horizontal = 2.dp))
            MenuButton(icon = { Icon(Icons.Outlined.Add, null) }, label = "Insert") { close ->
                DropdownMenuItem(text = { Text("Row above") }, onClick = { surface.updateSelectedTable { Tables.insertRow(it, range.top) }; close() })
                DropdownMenuItem(text = { Text("Row below") }, onClick = { surface.updateSelectedTable { Tables.insertRow(it, range.bottom + 1) }; close() })
                DropdownMenuItem(text = { Text("Column left") }, onClick = { surface.updateSelectedTable { Tables.insertColumn(it, range.left) }; close() })
                DropdownMenuItem(text = { Text("Column right") }, onClick = { surface.updateSelectedTable { Tables.insertColumn(it, range.right + 1) }; close() })
            }
            MenuButton(icon = { Icon(Icons.Outlined.DeleteSweep, null) }, label = "Delete") { close ->
                DropdownMenuItem(
                    text = { Text(if (range.bottom > range.top) "Delete rows" else "Delete row") },
                    enabled = range.bottom - range.top + 1 < table.rows,
                    onClick = { surface.updateSelectedTable { Tables.deleteRows(it, range.top, range.bottom) }; surface.selectWholeTable(); close() },
                )
                DropdownMenuItem(
                    text = { Text(if (range.right > range.left) "Delete columns" else "Delete column") },
                    enabled = range.right - range.left + 1 < table.cols,
                    onClick = { surface.updateSelectedTable { Tables.deleteColumns(it, range.left, range.right) }; surface.selectWholeTable(); close() },
                )
            }
            BarButton(onClick = { cells { it.copy(text = "") } }) { Icon(Icons.Outlined.FormatClear, "Clear text") }
        }
    }
}

/** The "+" menu at the table's corner: add a row or a column at the end. */
@Composable
internal fun TablePlusMenu(x: Float, y: Float, onRow: () -> Unit, onColumn: () -> Unit, onDismiss: () -> Unit) {
    val density = LocalDensity.current
    val offset = with(density) { IntOffset((x - 60.dp.toPx()).roundToInt(), (y + 24.dp.toPx()).roundToInt()) }
    Popup(offset = offset, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        Surface(shape = RoundedCornerShape(16.dp), tonalElevation = 3.dp, shadowElevation = 8.dp) {
            Row(Modifier.padding(4.dp)) {
                TextButton(onClick = onRow) { Text("Add row") }
                TextButton(onClick = onColumn) { Text("Add column") }
            }
        }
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
    val back = cell.fillArgb ?: t.fillArgb ?: surface.currentPaperArgb()
    val style = TextStyle(
        color = Color(cell.textArgb ?: t.textArgb),
        fontSize = with(density) { (t.fontSize * scale).toSp() },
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
            .background(Color(back))
            .border(2.dp, MaterialTheme.colorScheme.primary)
            .padding(with(density) { (Tables.CELL_PAD * scale).toDp() })
            .focusRequester(focus),
    )
}
