package io.github.parthkinkar.openink.model

import java.util.UUID

/** Sections of the template library, in their order there. */
enum class TemplateGroup(val label: String) {
    BASIC("Basic"),
    COLUMNS("Columns"),
    STUDY("Study and work"),
    PLAN("Planners"),
    SPECIAL("Special paper"),
}

/**
 * Paper background drawn under the ink. Saved by name: never rename one. The basic ones are drawn
 * by PagePainter itself, the others are laid out in canvas/Templates.kt.
 */
enum class PageTemplate(
    val label: String,
    val group: TemplateGroup = TemplateGroup.BASIC,
    /** Repeats endlessly, so the infinite canvas can use it too. */
    val endless: Boolean = false,
) {
    BLANK("Blank", endless = true),
    RULED("Ruled", endless = true),
    GRID("Grid", endless = true),
    DOTTED("Dotted", endless = true),
    LEGAL("Legal", TemplateGroup.COLUMNS),
    TWO_COLUMNS("Two columns", TemplateGroup.COLUMNS),
    CORNELL("Cornell", TemplateGroup.COLUMNS),
    VOCABULARY("Vocabulary", TemplateGroup.STUDY),
    READING("Reading notes", TemplateGroup.STUDY),
    HANDWRITING("Handwriting", TemplateGroup.STUDY),
    MEETING("Meeting", TemplateGroup.STUDY),
    TODO("To-do list", TemplateGroup.STUDY),
    DAILY("Daily", TemplateGroup.PLAN),
    WEEKLY("Weekly", TemplateGroup.PLAN),
    MONTHLY("Monthly", TemplateGroup.PLAN),
    MUSIC("Music", TemplateGroup.SPECIAL),
    ISOMETRIC("Isometric", TemplateGroup.SPECIAL, endless = true),
    SMITH("Smith chart", TemplateGroup.SPECIAL);

    /** Lets the user choose what fills its columns (lines, grid, dots, nothing). */
    val hasFill get() = this == TWO_COLUMNS || this == CORNELL
    val hasWeek get() = this == WEEKLY || this == MONTHLY || this == DAILY
    /** Has coloured lines besides the normal ones. */
    val hasAccent get() = this != BLANK && group != TemplateGroup.BASIC && this != MUSIC && this != ISOMETRIC
    /** Line spacing changes something (a Smith chart's shape is fixed). */
    val hasSpacing get() = this != BLANK && this != SMITH

    /** The nearest plain pattern: what older versions of the app show, and what typed text goes on. */
    val plain: PageTemplate get() = when (this) {
        BLANK, RULED, GRID, DOTTED -> this
        MUSIC, SMITH, MONTHLY -> BLANK
        ISOMETRIC -> GRID
        else -> RULED
    }
}

/** PAGES: a stack of fixed-size pages. CANVAS: one endless canvas that grows as you write. */
enum class NotebookKind { PAGES, CANVAS }

/**
 * A tag (label) for folders and notebooks: a name and an optional colour. An item's first tag
 * with a colour gives the item its colour. [position] = place in the tag list (creation order).
 */
data class Tag(
    val id: String,
    val name: String,
    val colorArgb: Int?,
    val position: Long = 0,
)

/** A folder in the library. Folders can sit inside other folders ([parentId]); null means top level. */
data class Folder(
    val id: String,
    val name: String,
    val parentId: String?,
    val createdAt: Long,
    /** Folder colour (ARGB) picked without a tag; null = the default blue. A coloured tag overrides it. */
    val colorArgb: Int? = null,
    /** Tag ids, in the order they were added (the first coloured one gives the colour). */
    val tags: List<String> = emptyList(),
    /** Place in the hand-made ("Custom") order among its sibling folders; 0 = not placed yet. */
    val position: Long = 0,
)

/** Library entry for a notebook. Its pages and ink are stored separately (see NotebookStore). */
data class NotebookMeta(
    val id: String,
    val title: String,
    val folderId: String?,
    val createdAt: Long,
    val modifiedAt: Long,
    /** Template given to new pages (or the canvas background). */
    val template: PageTemplate,
    val kind: NotebookKind = NotebookKind.PAGES,
    /** Opens in view-only mode (toolbar hidden, nothing can be changed). */
    val viewOnly: Boolean = false,
    /** Shown in night mode (light paper, ink and PDFs displayed dark; stored colours are unchanged). */
    val nightMode: Boolean = false,
    /** Marked as a favourite in the library (star; "Favourites" filter). */
    val favorite: Boolean = false,
    /** Tag ids, in the order they were added (the first coloured one gives the colour). */
    val tags: List<String> = emptyList(),
    /** Place in the hand-made ("Custom") order among the notebooks of its folder; 0 = not placed yet. */
    val position: Long = 0,
    /** Set on side notes: the notebook they belong to (its pages say which page, see [Page.source]). */
    val notesOf: String? = null,
    /** Opens only with the tablet's fingerprint or screen lock. Per tablet: sync never changes it on a notebook that's here. */
    val locked: Boolean = false,
)

/** Paper sizes, in points (1/72 inch), portrait. */
enum class PaperSize(val label: String, val width: Float, val height: Float) {
    A3("A3", 842f, 1191f),
    A4("A4", 595f, 842f),
    A5("A5", 420f, 595f),
    A6("A6", 298f, 420f),
    A7("A7", 210f, 298f),
    B5("B5", 499f, 709f),
    LETTER("Letter", 612f, 792f),
    /** The user's own size, in [PageStyle.customWidth] and [PageStyle.customHeight]. */
    CUSTOM("Custom", 595f, 842f),
}

/**
 * How a page (or the whole infinite canvas) looks: size, paper colour and the line pattern.
 * [density] and [lineWidth] are 1–10 slider values (5 and 3 are the original look).
 */
data class PageStyle(
    val template: PageTemplate = PageTemplate.BLANK,
    val size: PaperSize = PaperSize.A4,
    val paperArgb: Int = 0xFFFFFFFF.toInt(),
    /** 1 = lines far apart … 10 = lines close together. */
    val density: Int = 5,
    /** 1 = hairline … 10 = bold. */
    val lineWidth: Int = 3,
    /** Landscape = the same sheet turned sideways (width and height swapped). */
    val landscape: Boolean = false,
    /** Exact size in points, for [PaperSize.CUSTOM] and pages that came from a PDF (0 = use [size] and [landscape]). */
    val customWidth: Float = 0f,
    val customHeight: Float = 0f,
    /** Colour of the normal and of the special lines; 0 = one that suits the paper. */
    val lineArgb: Int = 0,
    val accentArgb: Int = 0,
    /** What fills the columns of [PageTemplate.hasFill] templates: one of the four basic patterns. */
    val fill: PageTemplate = PageTemplate.RULED,
    /** Cornell: the narrow column on the right. */
    val mirrored: Boolean = false,
    /** Planners: the week starts on Monday (else Sunday). */
    val mondayFirst: Boolean = true,
    /**
     * Id of a template of the user's own whose background is under the ink ("" = none); the page's
     * [Page.pdf] then points at a copy of it, and the size is the background's.
     */
    val own: String = "",
) {
    /** The size came with an imported PDF page: not one the user picked, so other pages don't take it over. */
    val hasPdfSize get() = hasCustomSize && size != PaperSize.CUSTOM
    val sizeLabel get() = if (hasPdfSize) "Custom" else size.label

    /** This look (template, colours, lines, options) on [page]'s paper size. */
    fun onSizeOf(page: PageStyle) =
        copy(size = page.size, landscape = page.landscape, customWidth = page.customWidth, customHeight = page.customHeight)

    /** Without the background of an own template, and so without its size. */
    fun withoutOwn() = if (own.isEmpty()) this else copy(own = "", size = PaperSize.A4, landscape = width > height, customWidth = 0f, customHeight = 0f)

    /** The same paper with a plain pattern, for typed text. */
    fun plain() = if (template.plain == template) this else copy(template = template.plain)
    val hasCustomSize get() = customWidth > 0f && customHeight > 0f
    val width get() = if (hasCustomSize) customWidth else if (landscape) size.height else size.width
    val height get() = if (hasCustomSize) customHeight else if (landscape) size.width else size.height

    /** Distance between lines/dots for a pattern whose normal spacing is [base] points. */
    fun spacing(base: Float): Float = base * DENSITY_FACTORS[density.coerceIn(1, 10) - 1]

    /** Line thickness (points) for a pattern whose normal thickness (at width 3) is [base]. */
    fun stroke(base: Float): Float = base * lineWidth.coerceIn(1, 10) / 3f

    private companion object {
        // Spacing multiplier per density step; step 5 = the original spacing.
        val DENSITY_FACTORS = floatArrayOf(1.7f, 1.45f, 1.25f, 1.1f, 1f, 0.88f, 0.76f, 0.64f, 0.52f, 0.42f)
    }
}

/**
 * Page [pageIndex] (0-based) of the PDF file [asset] in the notebook's assets folder, shown as a
 * page background. Not an object: it can't be selected, moved or erased, only written on.
 */
data class PdfBackground(val asset: String, val pageIndex: Int) {
    /** The own template this is the background of, or "": then the page is of an imported PDF. */
    val templateId get() = if (asset.startsWith(TEMPLATE)) asset.removePrefix(TEMPLATE).removeSuffix(".pdf") else ""

    companion object {
        private const val TEMPLATE = "template-"
        fun ofTemplate(id: String, page: Int) = PdfBackground("$TEMPLATE$id.pdf", page)
    }
}

/** What a page of side notes belongs to: page [pageId], number [number] (1-based, as last seen), of [notebookId]. */
data class PageSource(val notebookId: String, val pageId: String, val number: Int)

/** One page of a notebook. Its strokes live in their own file, keyed by [id]. */
data class Page(
    val id: String,
    val style: PageStyle,
    /** Set for pages imported from a PDF: that PDF page is drawn under the ink. */
    val pdf: PdfBackground? = null,
    /** Bookmarked in the page manager (a coloured ribbon on its thumbnail). */
    val bookmarked: Boolean = false,
    /** What the user called the bookmark ("" = no name), and when it was set (0 = unknown). */
    val bookmarkName: String = "",
    val bookmarkedAt: Long = 0,
    /** Set on pages of side notes. */
    val source: PageSource? = null,
    /** Total signed space added at the top; anchors use the value when they were made. */
    val topOffset: Float = 0f,
) {
    val template: PageTemplate get() = style.template
    /** The page of an imported PDF this is; a template's background doesn't count. */
    val imported: PdfBackground? get() = pdf?.takeIf { it.templateId.isEmpty() }
}

/**
 * Page geometry. All ink is stored in page coordinates measured in PDF points (1/72 inch),
 * so a page maps 1:1 onto a PDF page on export.
 */
object Paper {
    /** A4, the reference size: 100% zoom means an A4 page width fills the screen width. */
    const val WIDTH = 595f
    const val HEIGHT = 842f
    /** Vertical gap between pages in the scrolling view. */
    const val GAP = 28f
}

fun newId(): String = UUID.randomUUID().toString()
