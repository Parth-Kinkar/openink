package io.github.parthkinkar.openink.model

/**
 * The kinds of things the eraser and the lasso can be limited to. Saved by name: never rename one;
 * a new one goes at the end. Both tools use the same kinds, each with its own [TargetFilter].
 */
enum class TargetType(val label: String) {
    /** Pen strokes, whatever the pen, also on sticky notes; and lines and shapes the pen drew ([ShapeElement.byPen]). */
    HANDWRITING("Handwriting"),
    HIGHLIGHTER("Highlighter"),
    SHAPES("Shapes"),
    TEXT("Typed text"),
    /** Pictures and stickers; for the lasso also the pages of an imported PDF. */
    PICTURES("Pictures"),
    TAPE("Tape"),
    /** Link badges and placed recordings; for the lasso also to-do ticks. */
    LINKS("Link badges"),
    TABLES("Tables"),
    STICKY_NOTES("Sticky notes");

    val bit get() = 1 shl ordinal

    companion object {
        fun of(e: Element): TargetType = when (e) {
            is ImageElement, is PdfPageElement -> PICTURES
            is TextElement -> TEXT
            is ShapeElement -> if (e.byPen) HANDWRITING else SHAPES
            is TapeElement -> TAPE
            is LinkMarkElement, is TaskMarkElement, is RecordingMarkElement -> LINKS
            is TableElement -> TABLES
            is StickyElement -> STICKY_NOTES
        }

        fun ofInk(highlighter: Boolean): TargetType = if (highlighter) HIGHLIGHTER else HANDWRITING

        /**
         * Whether the eraser can take [e] at all. A to-do tick belongs to its task and a PDF page is
         * paper: both only go with the lasso.
         */
        fun erasable(e: Element) = e !is PdfPageElement && e !is TaskMarkElement
    }
}

/** Which [TargetType]s a tool works on, one bit each. */
@JvmInline
value class TargetFilter(val mask: Int) {
    operator fun contains(type: TargetType) = mask and type.bit != 0
    fun allows(e: Element) = TargetType.of(e) in this
    fun allowsInk(highlighter: Boolean) = TargetType.ofInk(highlighter) in this
    fun erases(e: Element) = TargetType.erasable(e) && allows(e)

    /** Pen and highlighter both: ink needn't be looked at one by one. */
    val allInk get() = TargetType.HANDWRITING in this && TargetType.HIGHLIGHTER in this
    val isAll get() = this == ALL
    val isEmpty get() = mask and ALL.mask == 0

    fun with(type: TargetType, on: Boolean) = TargetFilter(if (on) mask or type.bit else mask and type.bit.inv())
    fun toggled(type: TargetType) = with(type, type !in this)

    /** Tapping the eraser mode [mode]: on, or back to the usual kinds if it was on. */
    fun eraserMode(mode: TargetFilter) = if (this == mode) ERASER_DEFAULT else mode

    /** Holding [type]: only that, or back to [default] if it was the only one already. */
    fun held(type: TargetType, default: TargetFilter) = only(type).let { if (this == it) default else it }

    /** The names of what's on and off, for the saved settings. */
    fun toMap(): Map<String, Boolean> = TargetType.entries.associate { it.name to (it in this) }

    companion object {
        val ALL = only(*TargetType.entries.toTypedArray())
        /** What the eraser needs a deliberate "yes" for. */
        val PROTECTED = only(TargetType.TABLES, TargetType.PICTURES, TargetType.STICKY_NOTES)
        /** What the eraser takes while no "only" mode is on. */
        val ERASER_DEFAULT = TargetFilter(ALL.mask and PROTECTED.mask.inv())
        val LASSO_DEFAULT = ALL

        fun only(vararg types: TargetType) = TargetFilter(types.fold(0) { m, t -> m or t.bit })

        /** Reads [toMap]; a kind that isn't in it (saved by an older version) is as in [default]. */
        fun read(default: TargetFilter, saved: (String) -> Boolean?): TargetFilter =
            TargetType.entries.fold(default) { f, t -> f.with(t, saved(t.name) ?: (t in default)) }

        /** Pen and highlighter ink, no objects. */
        val INK_ONLY = only(TargetType.HANDWRITING, TargetType.HIGHLIGHTER)
        val HIGHLIGHTER_ONLY = only(TargetType.HIGHLIGHTER)
        /** The eraser as the app starts with it; switching the mode off gives [ERASER_DEFAULT]. */
        val ERASER_START = ERASER_DEFAULT
        val ERASER_PRESETS = listOf("Ink only" to INK_ONLY, "Highlighter only" to HIGHLIGHTER_ONLY)

        /**
         * The eraser's saved choice. [inkOnlyKnown] is false for one saved before there were filters:
         * the start in it was never chosen, so it's [ERASER_START], whatever that is by now.
         */
        fun savedEraser(saved: TargetFilter?, inkOnlyKnown: Boolean) =
            if (saved == null || (!inkOnlyKnown && saved == ERASER_DEFAULT)) ERASER_START else saved

        val LASSO_PRESETS = listOf(
            "Handwriting" to only(TargetType.HANDWRITING),
            "Highlighter" to only(TargetType.HIGHLIGHTER),
            "Text" to only(TargetType.TEXT),
            "Pictures" to only(TargetType.PICTURES),
        )
    }
}
