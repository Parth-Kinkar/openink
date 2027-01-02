package io.github.parthkinkar.openink.model

import androidx.ink.strokes.Stroke
import io.github.parthkinkar.openink.audio.InkMark

/**
 * Objects on a page that aren't pen strokes: pictures, text boxes, shapes, imported PDF pages.
 *
 * Every element is a box: a centre ([cx], [cy]), a size ([width] × [height]) and a [rotation] in
 * degrees (clockwise), all in the coordinates of the region it lives in (page or canvas tile), in
 * points. That one shape lets the lasso move, resize, rotate, copy and delete any kind the same way;
 * a new kind only has to say how it's drawn (canvas/ElementPainter.kt) and saved (ElementCodec).
 *
 * Elements are immutable: an edit replaces the element with a changed copy (same [id]), which keeps
 * undo simple. Only tape sits above the ink. Other objects can be written on.
 */
sealed class Element {
    abstract val id: String
    abstract val cx: Float
    abstract val cy: Float
    abstract val width: Float
    abstract val height: Float
    abstract val rotation: Float
    /** Stable membership in the notebook-wide layer registry (legacy objects belong to Notes). */
    abstract val layerId: String

    /** Same object, including id and geometry, with different layer membership. */
    fun withLayer(id: String): Element {
        val layer = if (isLayerId(id)) id else NOTES_LAYER_ID
        if (layerId == layer) return this
        return when (this) {
            is ImageElement -> copy(layerId = layer)
            is TextElement -> copy(layerId = layer)
            is ShapeElement -> copy(layerId = layer)
            is TapeElement -> copy(layerId = layer)
            is StickyElement -> copy(layerId = layer)
            is TableElement -> copy(layerId = layer)
            is PdfPageElement -> copy(layerId = layer)
            is TaskMarkElement -> copy(layerId = layer)
            is LinkMarkElement -> copy(layerId = layer)
            is RecordingMarkElement -> copy(layerId = layer)
        }
    }

    /** Stays as it is until it's unlocked: the lasso, the eraser and dragging leave it alone. */
    abstract val locked: Boolean

    fun withLock(on: Boolean): Element = if (on == locked) this else when (this) {
        is ImageElement -> copy(locked = on)
        is TextElement -> copy(locked = on)
        is ShapeElement -> copy(locked = on)
        is TapeElement -> copy(locked = on)
        is StickyElement -> copy(locked = on)
        is TableElement -> copy(locked = on)
        is PdfPageElement -> copy(locked = on)
        is TaskMarkElement -> copy(locked = on)
        is LinkMarkElement -> copy(locked = on)
        is RecordingMarkElement -> copy(locked = on)
    }

    /** Same element, new position/size/rotation. */
    abstract fun placed(cx: Float, cy: Float, width: Float, height: Float, rotation: Float): Element
}

/**
 * A picture. [asset] is a file name in the notebook's `assets/` folder.
 *
 * Look: a border [borderWidth] points wide (0 = none) in [borderArgb]; corners rounded by
 * [cornerRadius] (0 = square … 1 = half the shorter side); [opacity] 0–1. The box shows the part
 * [cropLeft]..[cropRight] × [cropTop]..[cropBottom] of the original picture (fractions, 0–1).
 * [mirrored] shows that part flipped left to right.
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
    val mirrored: Boolean = false,
    override val layerId: String = NOTES_LAYER_ID,
    override val locked: Boolean = false,
) : Element() {
    override fun placed(cx: Float, cy: Float, width: Float, height: Float, rotation: Float) =
        copy(cx = cx, cy = cy, width = width, height = height, rotation = rotation, borderWidth = borderWidth * (if (this.width > 0f) width / this.width else 1f))

    /** The crop's left and right edge as shown on the page (the other way round when [mirrored]). */
    val shownLeft get() = if (mirrored) 1f - cropRight else cropLeft
    val shownRight get() = if (mirrored) 1f - cropLeft else cropRight

    val isCropped get() = cropLeft > 0f || cropTop > 0f || cropRight < 1f || cropBottom < 1f
}

/**
 * Typed text that wraps inside its box. [fontSize] is in points. Styling applies to the whole
 * box: [font] is a TextFont name (SANS, SERIF, …), [align] LEFT / CENTER / RIGHT / JUSTIFY,
 * [backgroundArgb] fills the box (null = none). [lineSpacing] is a multiple of the font's own line
 * height; [wordSpacing] and [letterSpacing] are added, as parts of the font size. [font] can also be
 * one of the user's own (see FontStore). [snap] = the text stands on the paper's lines: [lineHeight],
 * the points from one line of text to the next, is then the paper's (0 = from [lineSpacing]).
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
    val lineSpacing: Float = 1f,
    val wordSpacing: Float = 0f,
    val letterSpacing: Float = 0f,
    val snap: Boolean = false,
    val lineHeight: Float = 0f,
    override val layerId: String = NOTES_LAYER_ID,
    override val locked: Boolean = false,
) : Element() {
    override fun placed(cx: Float, cy: Float, width: Float, height: Float, rotation: Float) =
        copy(cx = cx, cy = cy, width = width, height = height, rotation = rotation, fontSize = fontSize * scaleOf(width), lineHeight = lineHeight * scaleOf(width))

    private fun scaleOf(newWidth: Float) = if (width > 0f) newWidth / width else 1f
}

/** What a [ShapeElement] is. Saved by name: never rename one. The lines of each are in canvas/ShapeOutlines.kt. */
enum class ShapeKind(val label: String) {
    RECTANGLE("Rectangle"), ELLIPSE("Ellipse"), LINE("Line"), ARROW("Arrow"),
    TRIANGLE("Triangle"), DIAMOND("Diamond"), PARALLELOGRAM("Parallelogram"), TRAPEZOID("Trapezoid"),
    BLOCK_ARROW("Block arrow"), CURVE("Curve"), POLYLINE("Connected lines"), POLYGON("Polygon"),
    HEXAGON("Hexagon"), PIE("Pie"), STAR("Star"), SPHERE("Sphere"), CONE("Cone"), CYLINDER("Cylinder"),
    CUBOID("Box"), PYRAMID("Pyramid"), PRISM("Prism"), HEMISPHERES("Half spheres"),
    SINE("Sine curve"), COSINE("Cosine curve"), AXES("3D axes"), PARABOLA("Parabola"), CUBIC("Cubic curve"),
    BRACE("Brace"), ARC("Arc"), HEART("Heart"), SPEECH_BOX("Speech box"), SPEECH_BUBBLE("Speech bubble"), THOUGHT("Thought bubble"),
    AXES_2D("2D axes"), DOUBLE_ARROW("Double arrow"), SEMICIRCLE("Semicircle"),
}

/**
 * A clean geometric shape. LINE, ARROW and DOUBLE_ARROW run from the left-middle to the right-middle of the box
 * (rotate the box to angle them). [lineStyle] is a LineStyle name (SOLID, DASHED, LONG_DASH, DOTTED).
 * [points] are what the user can pull a shape by: for most kinds its corners, x, y, x, y… as fractions
 * of the box (0 = centre, ±0.5 = edge), for some a few numbers of their own (see ShapeOutlines). Empty
 * = the kind's usual look. They don't depend on the size, so resizing leaves them as they are.
 * [mirrored] = drawn flipped left to right. [cornerRadius] rounds a RECTANGLE, in points.
 * [byPen] = drawn with the pen, which was held still at the end: the eraser and the lasso count it
 * as handwriting.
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
    val points: List<Float> = emptyList(),
    val mirrored: Boolean = false,
    val cornerRadius: Float = 0f,
    val byPen: Boolean = false,
    /** When the pen drew it, if that was during an audio recording (like the writing's [InkMark]). */
    val moment: InkMark? = null,
    override val layerId: String = NOTES_LAYER_ID,
    override val locked: Boolean = false,
) : Element() {
    override fun placed(cx: Float, cy: Float, width: Float, height: Float, rotation: Float) =
        copy(
            cx = cx, cy = cy, width = width, height = height, rotation = rotation,
            strokeWidth = strokeWidth * scaleOf(width), cornerRadius = cornerRadius * scaleOf(width),
        )

    private fun scaleOf(newWidth: Float) = if (width > 0f) newWidth / width else 1f
}

enum class TapePattern(val label: String) { SOLID("Solid"), DOTS("Dots"), STRIPES("Stripes") }

data class TapeStyle(
    val color: Int = 0xFFF2C94C.toInt(),
    val thickness: Float = 18f,
    val pattern: TapePattern = TapePattern.SOLID,
)

/** A study cover. Only the editing view knows which strips are currently open. */
data class TapeElement(
    override val id: String,
    override val cx: Float, override val cy: Float,
    override val width: Float, override val height: Float,
    override val rotation: Float,
    val color: Int,
    val pattern: TapePattern,
    override val layerId: String = NOTES_LAYER_ID,
    override val locked: Boolean = false,
) : Element() {
    val opaqueColor get() = color or 0xFF000000.toInt()

    override fun placed(cx: Float, cy: Float, width: Float, height: Float, rotation: Float) =
        copy(cx = cx, cy = cy, width = width, height = height, rotation = rotation)
}

/** A box in the coordinates of a page (or of the canvas). */
data class LinkBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun union(o: LinkBox) = LinkBox(minOf(left, o.left), minOf(top, o.top), maxOf(right, o.right), maxOf(bottom, o.bottom))
    fun meets(o: LinkBox) = left < o.right && o.left < right && top < o.bottom && o.top < bottom
}

/**
 * The passage a sticky note is about: its place on page [region] (or on the canvas), one box per
 * line, and its [text], which is empty for an area of the page (a scan, a drawing). It stays where
 * it is when the note moves. [page] is only filled in for drawing (see `PassageLinks.numbered`).
 */
data class PassageLink(val region: String, val boxes: List<LinkBox>, val text: String = "", val page: Int? = null) {
    val bounds: LinkBox get() = boxes.reduce(LinkBox::union)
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
    /** When the note was made (clock time in milliseconds); 0 = unknown. */
    val createdAt: Long = 0,
    /** The passage the note is about, or null. */
    val link: PassageLink? = null,
    /** Immutable native strokes in note-local coordinates, anchored to the open paper's width. */
    val ink: List<Stroke> = emptyList(),
    /** Reference open width when ink was first written. Zero means no authoritative sidecar
     * (legacy/absent/unread); positive with an empty list is an intentional cleared state. */
    val inkBaseWidth: Float = 0f,
    /** Write on the note rather than type in its text box. */
    val writeMode: Boolean = false,
    override val layerId: String = NOTES_LAYER_ID,
    override val locked: Boolean = false,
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
    /** Own border on all four sides; null = the table's. */
    val borderArgb: Int? = null,
    val borderWidth: Float? = null,
)

/** Cells joined into one: the block of [rows] × [cols] whose top-left cell is at [row], [col]. That one holds the text and look. */
data class TableMerge(val row: Int, val col: Int, val rows: Int, val cols: Int) {
    fun covers(r: Int, c: Int) = r in row until row + rows && c in col until col + cols
}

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
    /** The header row is the last one, and the header column the one at the right (a flipped table). */
    val headerBottom: Boolean = false,
    val headerRight: Boolean = false,
    val borderWidth: Float = 1f,
    val borderArgb: Int = 0xFF5C6370.toInt(),
    val outerBorderWidth: Float = 1.5f,
    /** Background of the whole table (null = none). */
    val fillArgb: Int? = null,
    val fontSize: Float = 12f,
    val textArgb: Int = 0xFF1B1B1F.toInt(),
    /** TextFont name of the table's text. */
    val font: String = "SANS",
    override val layerId: String = NOTES_LAYER_ID,
    override val locked: Boolean = false,
    /** Names of the rows and columns that stay with them when others are added or removed; empty = never changed ([rowKeys]). */
    val rowIds: List<String> = emptyList(),
    val colIds: List<String> = emptyList(),
    /** Joined cells; they never overlap. Older app versions show the cells apart. */
    val merges: List<TableMerge> = emptyList(),
) : Element() {
    val rows get() = rowHeights.size
    val cols get() = colWidths.size

    /** [rowIds], or for a table without them (all older ones) a name made from the position. */
    val rowKeys: List<String> get() = if (rowIds.size == rows) rowIds else List(rows) { "r$it" }
    val colKeys: List<String> get() = if (colIds.size == cols) colIds else List(cols) { "c$it" }

    fun cell(r: Int, c: Int): TableCell = cells.getOrElse(r * cols + c) { TableCell() }

    override fun placed(cx: Float, cy: Float, width: Float, height: Float, rotation: Float): TableElement {
        val s = if (this.width > 0f) width / this.width else 1f
        return copy(
            cx = cx, cy = cy, width = width, height = height, rotation = rotation,
            fontSize = fontSize * s, borderWidth = borderWidth * s, outerBorderWidth = outerBorderWidth * s,
            cells = if (s == 1f) cells else cells.map { c -> if (c.fontSize == null && c.borderWidth == null) c else c.copy(fontSize = c.fontSize?.times(s), borderWidth = c.borderWidth?.times(s)) },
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
    override val layerId: String = NOTES_LAYER_ID,
    override val locked: Boolean = false,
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
    override val layerId: String = NOTES_LAYER_ID,
    override val locked: Boolean = false,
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
 * badge along. Points at a notebook ([targetNotebookId]), or one page of it ([targetPageId]), or a
 * web or email address ([url]; the notebook is "" then). [LinkTarget] is the same in one piece.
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
    val url: String? = null,
    /** On an infinite canvas: the place at the top left of the screen (with [targetY]), and the zoom. */
    val targetX: Float? = null,
    val targetZoom: Float? = null,
    /** Ids of the objects the link belongs to (ink names its link itself; see LinkRegions). */
    val members: List<String> = emptyList(),
    /** How much of the box at the right isn't what was linked, where that's less than usual (at the page's edge). */
    val room: Float? = null,
    override val layerId: String = NOTES_LAYER_ID,
    override val locked: Boolean = false,
    /** The destination page's top offset when [targetY] was captured (zero in older links). */
    val targetPageTopOffset: Float = 0f,
) : Element() {
    override fun placed(cx: Float, cy: Float, width: Float, height: Float, rotation: Float): LinkMarkElement {
        val s = if (this.width > 0f) width / this.width else 1f
        return copy(cx = cx, cy = cy, width = width, height = height, rotation = rotation, markSize = markSize * s, room = room?.times(s))
    }

    /** The part of the box beside what was linked. */
    val roomBeside get() = room ?: (markSize * USUAL_ROOM)
    /** It lies around something, so it isn't a badge put on a page by itself. */
    val isAround get() = width - roomBeside > markSize * 0.2f

    /** The badge's centre, relative to the box centre (unrotated): the top right corner of what was linked. */
    val circleX get() = if (isAround) width / 2 - roomBeside else width / 2 - markSize / 2
    val circleY get() = if (isAround) -height / 2 else 0f

    companion object {
        /** [roomBeside] in badge sizes. */
        const val USUAL_ROOM = 1.35f
    }
}

/** Files an element needs besides its JSON (copied along when pasting into another notebook). */
val Element.assetFiles: List<String>
    get() = when (this) {
        is ImageElement -> listOf(asset)
        is PdfPageElement -> listOf(asset)
        else -> emptyList()
    }

/**
 * An audio recording of this notebook, placed on the page: a pill that plays it. [name] and
 * [durationMs] are what it said when it was last measured; what's shown is the recording's own
 * (see RecordingMarks). Removing it never touches the sound.
 */
data class RecordingMarkElement(
    override val id: String,
    override val cx: Float, override val cy: Float,
    override val width: Float, override val height: Float,
    override val rotation: Float,
    val recordingId: String,
    val name: String,
    val durationMs: Long,
    override val layerId: String = NOTES_LAYER_ID,
    override val locked: Boolean = false,
) : Element() {
    override fun placed(cx: Float, cy: Float, width: Float, height: Float, rotation: Float) =
        copy(cx = cx, cy = cy, width = width, height = height, rotation = rotation)
}
