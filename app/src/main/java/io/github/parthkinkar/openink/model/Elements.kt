package io.github.parthkinkar.openink.model

/**
 * Objects on a page that aren't pen strokes: pictures, text boxes, shapes, imported PDF pages.
 *
 * Every element is a box: a centre ([cx], [cy]), a size ([width] × [height]) and a [rotation] in
 * degrees (clockwise), all in the coordinates of the region it lives in (page or canvas tile), in
 * points. That one shape lets the lasso move, resize, rotate, copy and delete any kind the same way;
 * a new kind only has to say how it's drawn (canvas/ElementPainter.kt) and saved (ElementCodec).
 *
 * Elements are immutable: an edit replaces the element with a changed copy (same [id]), which keeps
 * undo simple. They are drawn underneath the ink, so you can write on pictures and PDF pages.
 */
sealed class Element {
    abstract val id: String
    abstract val cx: Float
    abstract val cy: Float
    abstract val width: Float
    abstract val height: Float
    abstract val rotation: Float

    /** Same element, new position/size/rotation. */
    abstract fun placed(cx: Float, cy: Float, width: Float, height: Float, rotation: Float): Element
}

/**
 * A picture. [asset] is a file name in the notebook's `assets/` folder.
 *
 * Look: a border [borderWidth] points wide (0 = none) in [borderArgb]; corners rounded by
 * [cornerRadius] (0 = square … 1 = half the shorter side); [opacity] 0–1. The box shows the part
 * [cropLeft]..[cropRight] × [cropTop]..[cropBottom] of the original picture (fractions, 0–1).
 */
data class ImageElement(
    override val id: String,
    override val cx: Float, override val cy: Float,
    override val width: Float, override val height: Float,
    override val rotation: Float,
    val asset: String,
    val borderWidth: Float = 0f,
    val borderArgb: Int = 0xFF1B1B1F.toInt(),
    val cornerRadius: Float = 0f,
    val opacity: Float = 1f,
    val cropLeft: Float = 0f,
    val cropTop: Float = 0f,
    val cropRight: Float = 1f,
    val cropBottom: Float = 1f,
) : Element() {
    override fun placed(cx: Float, cy: Float, width: Float, height: Float, rotation: Float) =
        copy(cx = cx, cy = cy, width = width, height = height, rotation = rotation, borderWidth = borderWidth * (if (this.width > 0f) width / this.width else 1f))

    val isCropped get() = cropLeft > 0f || cropTop > 0f || cropRight < 1f || cropBottom < 1f
}

/**
 * Typed text that wraps inside its box. [fontSize] is in points. Styling applies to the whole
 * box: [font] is a TextFont name (SANS, SERIF, …), [align] LEFT / CENTER / RIGHT / JUSTIFY,
 * [backgroundArgb] fills the box (null = none).
 */
data class TextElement(
    override val id: String,
    override val cx: Float, override val cy: Float,
    override val width: Float, override val height: Float,
    override val rotation: Float,
    val text: String,
    val fontSize: Float,
    val colorArgb: Int,
    val font: String = "SANS",
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    val align: String = "LEFT",
    val backgroundArgb: Int? = null,
) : Element() {
    override fun placed(cx: Float, cy: Float, width: Float, height: Float, rotation: Float) =
        copy(cx = cx, cy = cy, width = width, height = height, rotation = rotation, fontSize = fontSize * scaleOf(width))

    private fun scaleOf(newWidth: Float) = if (width > 0f) newWidth / width else 1f
}

enum class ShapeKind { RECTANGLE, ELLIPSE, LINE, ARROW }

/**
 * A clean geometric shape. LINE and ARROW run from the left-middle to the right-middle of the box
 * (rotate the box to angle them). [lineStyle] is a LineStyle name (SOLID, DASHED, LONG_DASH, DOTTED).
 */
data class ShapeElement(
    override val id: String,
    override val cx: Float, override val cy: Float,
    override val width: Float, override val height: Float,
    override val rotation: Float,
    val shape: ShapeKind,
    val strokeArgb: Int,
    val strokeWidth: Float,
    val fillArgb: Int?,
    val lineStyle: String = "SOLID",
) : Element() {
    override fun placed(cx: Float, cy: Float, width: Float, height: Float, rotation: Float) =
        copy(cx = cx, cy = cy, width = width, height = height, rotation = rotation, strokeWidth = strokeWidth * scaleOf(width))

    private fun scaleOf(newWidth: Float) = if (width > 0f) newWidth / width else 1f
}

/**
 * A sticky note: a coloured square ([fillArgb]) with a folded corner and wrapped text. The text
 * scales with the note when it's resized. [baseHeight] is the size the note was made or resized to;
 * when the text needs more room, [height] grows past it (and shrinks back down to it, never below).
 * [align] LEFT / CENTER / RIGHT; [valign] TOP / CENTER / BOTTOM.
 *
 * A [folded] note is a small marker where its top-left corner was: its box is the marker's, and
 * [openWidth] × [openHeight] is the size it opens to again. Change it with [fold] and [opened].
 */
data class StickyElement(
    override val id: String,
    override val cx: Float, override val cy: Float,
    override val width: Float, override val height: Float,
    override val rotation: Float,
    val text: String,
    val fontSize: Float,
    val textArgb: Int,
    val fillArgb: Int,
    val baseHeight: Float = height,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    val align: String = "LEFT",
    val valign: String = "TOP",
    val folded: Boolean = false,
    val openWidth: Float = 0f,
    val openHeight: Float = 0f,
) : Element() {
    /** The top-left corner of the box (turned with the note). */
    fun topLeft(): Pair<Float, Float> = turned(-width / 2, -height / 2).let { (x, y) -> cx + x to cy + y }

    private fun turned(x: Float, y: Float): Pair<Float, Float> {
        val a = Math.toRadians(rotation.toDouble())
        val c = kotlin.math.cos(a).toFloat()
        val s = kotlin.math.sin(a).toFloat()
        return x * c - y * s to x * s + y * c
    }

    /** The same note with a box of another size, its top-left corner staying where it is. */
    private fun boxed(w: Float, h: Float): StickyElement {
        val (x, y) = topLeft()
        val (dx, dy) = turned(w / 2, h / 2)
        return copy(cx = x + dx, cy = y + dy, width = w, height = h)
    }

    fun fold(): StickyElement = if (folded) this
    else boxed(MARKER_SIZE, MARKER_SIZE).copy(folded = true, openWidth = width, openHeight = height)

    fun opened(): StickyElement = if (!folded) this
    else boxed(openWidth, openHeight).copy(folded = false, openWidth = 0f, openHeight = 0f)

    override fun placed(cx: Float, cy: Float, width: Float, height: Float, rotation: Float): StickyElement {
        val s = if (this.width > 0f) width / this.width else 1f
        // A folded note's marker always has the same size; the note inside is scaled.
        if (folded) return copy(
            cx = cx, cy = cy, rotation = rotation, fontSize = fontSize * s, baseHeight = baseHeight * s,
            openWidth = openWidth * s, openHeight = openHeight * s,
        )
        return copy(cx = cx, cy = cy, width = width, height = height, rotation = rotation, fontSize = fontSize * s, baseHeight = baseHeight * s)
    }

    companion object {
        /** Side of a folded note's marker, in points. */
        const val MARKER_SIZE = 24f
    }
}

/** One cell of a table: its text and look ([fillArgb]/[textArgb] null = the table's). */
data class TableCell(
    val text: String = "",
    val fillArgb: Int? = null,
    val textArgb: Int? = null,
    val bold: Boolean = false,
    /** LEFT, CENTER or RIGHT. */
    val align: String = "LEFT",
    /** Own text size / font (a TextFont name); null = the table's. */
    val fontSize: Float? = null,
    val font: String? = null,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
)

/**
 * A table: rows × columns of text cells. Column widths and row heights are fractions of the
 * box (each list sums to 1); [cells] are row by row. The first row / column can be headers
 * (tinted, bold). [borderWidth] is the inner grid lines, [outerBorderWidth] the frame. Resizing
 * with the lasso scales text and lines; the table's own handles only change its size.
 */
data class TableElement(
    override val id: String,
    override val cx: Float, override val cy: Float,
    override val width: Float, override val height: Float,
    override val rotation: Float,
    val colWidths: List<Float>,
    val rowHeights: List<Float>,
    val cells: List<TableCell>,
    val headerRow: Boolean = true,
    val headerColumn: Boolean = false,
    val borderWidth: Float = 1f,
    val borderArgb: Int = 0xFF5C6370.toInt(),
    val outerBorderWidth: Float = 1.5f,
    /** Background of the whole table (null = none). */
    val fillArgb: Int? = null,
    val fontSize: Float = 12f,
    val textArgb: Int = 0xFF1B1B1F.toInt(),
    /** TextFont name of the table's text. */
    val font: String = "SANS",
) : Element() {
    val rows get() = rowHeights.size
    val cols get() = colWidths.size
    fun cell(r: Int, c: Int): TableCell = cells.getOrElse(r * cols + c) { TableCell() }

    override fun placed(cx: Float, cy: Float, width: Float, height: Float, rotation: Float): TableElement {
        val s = if (this.width > 0f) width / this.width else 1f
        return copy(
            cx = cx, cy = cy, width = width, height = height, rotation = rotation,
            fontSize = fontSize * s, borderWidth = borderWidth * s, outerBorderWidth = outerBorderWidth * s,
            cells = if (s == 1f) cells else cells.map { c -> c.fontSize?.let { c.copy(fontSize = it * s) } ?: c },
        )
    }

    /** New size from the table's own handles: lines and text keep their size. */
    fun resized(cx: Float, cy: Float, width: Float, height: Float) = copy(cx = cx, cy = cy, width = width, height = height)
}

/** One page of an imported PDF, used as a background you can write on. [asset] is the PDF file. */
data class PdfPageElement(
    override val id: String,
    override val cx: Float, override val cy: Float,
    override val width: Float, override val height: Float,
    override val rotation: Float,
    val asset: String,
    val pageIndex: Int,
) : Element() {
    override fun placed(cx: Float, cy: Float, width: Float, height: Float, rotation: Float) =
        copy(cx = cx, cy = cy, width = width, height = height, rotation = rotation)
}

/**
 * A to-do tick on a page, made with the lasso → Make task. The box covers the circle (at its left
 * edge, [markSize] points across) and the ink it was made from, so lassoing the ink moves the tick
 * along. Whether it's ticked comes from the task ([taskId]) in the to-do list, not from the page;
 * when ticked, the ink inside the box is drawn faded.
 */
data class TaskMarkElement(
    override val id: String,
    override val cx: Float, override val cy: Float,
    override val width: Float, override val height: Float,
    override val rotation: Float,
    val taskId: String,
    val markSize: Float,
) : Element() {
    override fun placed(cx: Float, cy: Float, width: Float, height: Float, rotation: Float) =
        copy(cx = cx, cy = cy, width = width, height = height, rotation = rotation, markSize = markSize * (if (this.width > 0f) width / this.width else 1f))

    /** The circle's centre, relative to the box centre (unrotated). */
    val circleX get() = -width / 2 + markSize / 2
    val circleY get() = if (height <= markSize * 2.5f) 0f else -height / 2 + markSize * 0.9f
}

/**
 * A link to another note, made from a lasso selection or a text box. The box covers what was linked
 * and the badge at its right edge ([markSize] points across), so lassoing the writing moves the
 * badge along. Points at a notebook ([targetNotebookId]), or one page of it ([targetPageId]).
 */
data class LinkMarkElement(
    override val id: String,
    override val cx: Float, override val cy: Float,
    override val width: Float, override val height: Float,
    override val rotation: Float,
    val targetNotebookId: String,
    val targetPageId: String?,
    val markSize: Float,
    /** How far down that page (points), if the link is to a place on it. */
    val targetY: Float? = null,
) : Element() {
    override fun placed(cx: Float, cy: Float, width: Float, height: Float, rotation: Float) =
        copy(cx = cx, cy = cy, width = width, height = height, rotation = rotation, markSize = markSize * (if (this.width > 0f) width / this.width else 1f))

    /** The badge's centre, relative to the box centre (unrotated). */
    val circleX get() = width / 2 - markSize / 2
    val circleY get() = if (height <= markSize * 2.5f) 0f else -height / 2 + markSize * 0.9f
}

/** Files an element needs besides its JSON (copied along when pasting into another notebook). */
val Element.assetFiles: List<String>
    get() = when (this) {
        is ImageElement -> listOf(asset)
        is PdfPageElement -> listOf(asset)
        else -> emptyList()
    }
