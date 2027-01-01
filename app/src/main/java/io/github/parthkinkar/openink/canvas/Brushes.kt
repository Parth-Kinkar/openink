package io.github.parthkinkar.openink.canvas

import android.annotation.SuppressLint
import android.os.Build
import androidx.ink.brush.Brush
import androidx.ink.brush.BrushBehavior
import androidx.ink.brush.BrushFamily
import androidx.ink.brush.BrushTip
import androidx.ink.brush.EasingFunction
import androidx.ink.brush.ExperimentalInkCustomBrushApi
import androidx.ink.brush.InputToolType
import androidx.ink.brush.StockBrushes
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer

/** The tools in the toolbar. */
enum class Tool { PEN, HIGHLIGHTER, ERASER, LASSO, SHAPE, TEXT, LASER, STICKY, TABLE, SPACE, TAPE }

/** How the lasso tool picks ink: a freehand loop, or a rectangle. */
enum class SelectMode { FREEHAND, RECTANGLE }

/** Line pattern for pen strokes (like boundaries on a map). */
enum class LineStyle(val label: String) {
    SOLID("Solid"),
    DASHED("Dashed"),
    LONG_DASH("Long dash"),
    DOTTED("Dotted"),
}

/** STROKE removes a whole stroke on touch; PARTIAL rubs out only the part you pass over. */
enum class EraserMode { STROKE, PARTIAL }

/** Eraser radius in dp. It's a screen size: the eraser looks equally big at any zoom. */
enum class EraserSize(val radiusDp: Float) {
    SMALL(5f),
    MEDIUM(11f),
    LARGE(22f),
}

/**
 * Which tool a stroke width belongs to, with its range and its three starting presets, in page
 * points (1/72 inch); widths scale with zoom like real ink.
 */
enum class WidthKind(val min: Float, val max: Float, val step: Float, val defaults: List<Float>) {
    PEN(0.1f, 20f, 0.1f, listOf(0.8f, 1.35f, 2.2f)),
    HIGHLIGHTER(2f, 60f, 1f, listOf(7f, 11f, 16f)),
    SHAPE(0.1f, 20f, 0.1f, listOf(1.2f, 2f, 3.3f)),
    FOUNTAIN(0.2f, 20f, 0.1f, listOf(1f, 1.6f, 2.6f)),
    CALLIGRAPHY(0.5f, 40f, 0.1f, listOf(2.5f, 4f, 7f)),
    BRUSH(0.5f, 40f, 0.1f, listOf(2.5f, 4.5f, 8f)),
}

/**
 * The three width circles of one tool: their numbers (editable) and which one is in use.
 * [custom]: a width that isn't one of the circles (from a favourite pen), in use until a circle is
 * picked, so a favourite never changes the user's own three.
 */
data class WidthPresets(val values: List<Float>, val selected: Int = 1, val custom: Float? = null) {
    val current: Float get() = custom ?: values[selected]
    /** The circle in use, or -1. */
    val shown: Int get() = if (custom == null) selected else -1
    fun withCurrent(width: Float) =
        if (custom != null) copy(custom = width) else copy(values = values.mapIndexed { i, v -> if (i == selected) width else v })
    fun pick(index: Int) = copy(selected = index, custom = null)
    /** Switches to [width]: its circle if there is one, else as [custom]. */
    fun use(width: Float): WidthPresets {
        val i = values.indexOfFirst { kotlin.math.abs(it - width) < 0.005f }
        return if (i >= 0) pick(i) else copy(custom = width)
    }
}

/**
 * Every Ink brush the app uses, in one place.
 *
 * Custom brush families are an "experimental" Ink 1.0 API: stable at runtime, but Google may rename
 * parts of it in a later version. Keeping them all here keeps any future update to one file.
 */
@SuppressLint("RestrictedApi")
@OptIn(ExperimentalInkCustomBrushApi::class)
object Brushes {

    /**
     * Width follows stylus pressure; a finger or mouse draws at the chosen width. Level 5 of the
     * ballpoint: a light touch draws at 30% of the chosen size, a hard press at 150%.
     */
    private fun pressureBehavior(type: PenType, level: Int): BrushBehavior? {
        val r = PenPressure.range(type, level) ?: return null
        // Most handwriting happens at low-to-mid pressure, so the ballpoint's EASE_OUT curve gives that
        // range more of the width change; the short response times smooth pressure noise.
        val curve = if (type == PenType.BALLPOINT) EasingFunction.Predefined.EASE_OUT else EasingFunction.Predefined.LINEAR
        val millis = when (type) { PenType.BALLPOINT -> 16L; PenType.BRUSH -> 30L; else -> 24L }
        return widthBehavior(BrushBehavior.Source.NORMALIZED_PRESSURE, r.from, r.to, r.thin, r.thick, curve, millis)
    }

    /** Turns each dash to follow the direction of the line. */
    private val followDirection by lazy {
        val halfTurn = Math.PI.toFloat()
        BrushBehavior(
            source = BrushBehavior.Source.DIRECTION_ABOUT_ZERO_IN_RADIANS,
            target = BrushBehavior.Target.ROTATION_OFFSET_IN_RADIANS,
            sourceValueRangeStart = -halfTurn,
            sourceValueRangeEnd = halfTurn,
            targetModifierRangeStart = -halfTurn,
            targetModifierRangeEnd = halfTurn,
            sourceOutOfRangeBehavior = BrushBehavior.OutOfRange.CLAMP,
        )
    }

    /**
     * Patterned pen: Ink stamps "particles" (dashes or dots) along the line instead of one
     * continuous shape. A particle is [length]× the pen width long and a new one starts every
     * [period]× the pen width, so the gap is (period − length)× the width.
     */
    private fun patternTip(length: Float, period: Float, rounding: Float, pressure: BrushBehavior?) = BrushTip(
        scaleX = length,
        scaleY = 1f,
        cornerRounding = rounding,
        particleGapDistanceScale = period,
        behaviors = listOfNotNull(followDirection, pressure),
    )

    private fun widthBehavior(
        source: BrushBehavior.Source, from: Float, to: Float, thin: Float, thick: Float,
        curve: EasingFunction, millis: Long, penOnly: Boolean = true,
    ) = BrushBehavior(
        source = source, target = BrushBehavior.Target.SIZE_MULTIPLIER,
        sourceValueRangeStart = from, sourceValueRangeEnd = to,
        targetModifierRangeStart = thin, targetModifierRangeEnd = thick,
        sourceOutOfRangeBehavior = BrushBehavior.OutOfRange.CLAMP,
        responseCurve = curve, responseTimeMillis = millis,
        enabledToolTypes = if (penOnly) setOf(InputToolType.STYLUS) else BrushBehavior.ALL_TOOL_TYPES,
    )

    /** 0 to 1 while the distance [source] goes from [from] to [to] times the line's width. */
    private fun distance(source: BrushBehavior.Source, from: Float, to: Float) = BrushBehavior.SourceNode(source, from, to)

    /**
     * Fine ends: the line starts and stops at [thin] × its width and is full after [start] (before
     * the end: [end]) times its width. Both are short, so the ink stays right under the pen's tip.
     * A dot or tiny mark is all ends, so it's left at its full width: it would nearly vanish.
     */
    private fun fineEnds(thin: Float, start: Float, end: Float): BrushBehavior {
        val travelled = BrushBehavior.Source.DISTANCE_TRAVELED_IN_MULTIPLES_OF_BRUSH_SIZE
        val remaining = BrushBehavior.Source.DISTANCE_REMAINING_IN_MULTIPLES_OF_BRUSH_SIZE
        val ends = BrushBehavior.BinaryOpNode(
            BrushBehavior.BinaryOp.PRODUCT,
            BrushBehavior.ResponseNode(EasingFunction.Predefined.EASE_OUT, distance(travelled, 0f, start)),
            BrushBehavior.ResponseNode(EasingFunction.Predefined.EASE_OUT, distance(remaining, 0f, end)),
        )
        // 1 in a dot (start and end both near), 0 everywhere in a line.
        val dot = BrushBehavior.BinaryOpNode(BrushBehavior.BinaryOp.PRODUCT, distance(travelled, DOT_SIZE, 0f), distance(remaining, DOT_SIZE, 0f))
        val width = BrushBehavior.InterpolationNode(BrushBehavior.Interpolation.LERP, dot, ends, BrushBehavior.ConstantNode(1f))
        return BrushBehavior(listOf(BrushBehavior.TargetNode(BrushBehavior.Target.SIZE_MULTIPLIER, thin, 1f, width)))
    }

    /** Slow strokes leave more ink, fast ones less (fountain pen). */
    private val speedBehavior by lazy {
        widthBehavior(BrushBehavior.Source.SPEED_IN_MULTIPLES_OF_BRUSH_SIZE_PER_SECOND, 10f, 220f, 1.12f, 0.72f, EasingFunction.Predefined.EASE_OUT, 70L, penOnly = false)
    }

    private fun tip(spec: PenSpec): BrushTip {
        val pressure = pressureBehavior(spec.type, spec.pressure)
        return when (spec.type) {
            PenType.BALLPOINT -> when (spec.lineStyle) {
                LineStyle.SOLID -> BrushTip(behaviors = listOfNotNull(pressure))
                LineStyle.DASHED -> patternTip(3f, 5f, 0.5f, pressure)
                LineStyle.LONG_DASH -> patternTip(7f, 10f, 0.4f, pressure)
                LineStyle.DOTTED -> patternTip(1f, 2.6f, 1f, pressure)
            }
            PenType.FOUNTAIN -> BrushTip(behaviors = listOfNotNull(pressure, speedBehavior, fineEnds(0.45f, start = 1.5f, end = 1.5f)))
            PenType.BRUSH -> BrushTip(behaviors = listOfNotNull(pressure, fineEnds(0.2f, start = 2f, end = 2.5f)))
            // A flat nib. Ink turns clockwise (y points down); the nib is the same after half a turn.
            PenType.CALLIGRAPHY -> BrushTip(
                scaleX = 1f, scaleY = 0.16f, cornerRounding = 0.5f, rotationDegrees = NibAngle.normal(-spec.nibAngle).toFloat(),
                behaviors = listOfNotNull(pressure),
            )
        }
    }

    /** One family per kind of pen ink, made when it's first needed (from any thread), and which ink each family is. */
    private val families = java.util.concurrent.ConcurrentHashMap<String, BrushFamily>()
    private val specs = java.util.concurrent.ConcurrentHashMap<String, PenSpec>()

    /** Ids of brush families: never rename one. The first four predate the name Openink. */
    private fun familyId(key: String) = when (key) {
        KEY_PEN -> "tabnotes:pressure-pen:v1"
        "pen-dashed", "pen-longdash", "pen-dotted" -> "tabnotes:$key:v1"
        else -> "openink:$key:v1"
    }

    fun family(pen: PenSpec): BrushFamily {
        val spec = pen.clean()
        return families.getOrPut(spec.key) {
            val id = familyId(spec.key)
            specs[id] = spec
            BrushFamily(tip = tip(spec), clientBrushFamilyId = id)
        }
    }

    /** What a pen family draws like; null for the highlighter. */
    fun specOf(family: BrushFamily): PenSpec? =
        if (family === highlighter) null else specs[family.clientBrushFamilyId] ?: PenSpec()

    /** Which pen a family is; null for the highlighter. */
    fun penTypeOf(family: BrushFamily): PenType? = specOf(family)?.type

    /** The same ink in another pen, at the width that looks alike; the highlighter stays as it is. */
    fun withPen(brush: Brush, pen: PenSpec): Brush {
        val old = penTypeOf(brush.family) ?: return brush
        if (old == pen.type) return brush
        return brush.copy(family = family(pen), size = pen.type.widthFrom(old, brush.size).coerceIn(0.05f, 400f))
    }

    /** Dashes are the ballpoint's: other pens become one, and "Solid" leaves them alone. */
    fun withLineStyle(brush: Brush, style: LineStyle): Brush {
        val spec = specOf(brush.family) ?: return brush
        if (spec.type == PenType.BALLPOINT) return brush.copy(family = family(spec.copy(lineStyle = style)))
        return if (style == LineStyle.SOLID) brush else withPen(brush, PenSpec(lineStyle = style))
    }

    /** The brush for ink turned [clockwise] degrees: a flat nib turns along, so letters keep their look. */
    fun turned(brush: Brush, clockwise: Float) = withNib(brush) { NibAngle.turned(it, clockwise) }

    /** The brush for ink that was flipped: a flat nib is mirrored too. */
    fun mirrored(brush: Brush) = withNib(brush, NibAngle::mirrored)

    private fun withNib(brush: Brush, change: (Int) -> Int): Brush {
        val spec = specOf(brush.family)?.takeIf { it.type == PenType.CALLIGRAPHY } ?: return brush
        val new = change(spec.nibAngle)
        return if (new == spec.nibAngle) brush else brush.copy(family = family(spec.copy(nibAngle = new)))
    }

    private val highlighter: BrushFamily by lazy { StockBrushes.highlighter() }

    fun isHighlighter(family: BrushFamily) = family === highlighter

    /** Line style of a pen family (pens other than the ballpoint are solid); null for the highlighter. */
    fun lineStyleOf(family: BrushFamily): LineStyle? = specOf(family)?.lineStyle

    /**
     * Brush for ink that replaces a shape's outline (partial erasing of a shape): same colour,
     * width and line style. Its samples are finger-type, so the width stays constant.
     */
    fun shapeBrush(colorArgb: Int, width: Float, style: LineStyle): Brush =
        Brush.createWithColorIntArgb(family = family(PenSpec(lineStyle = style)), colorIntArgb = colorArgb, size = width.coerceIn(0.05f, 400f), epsilon = EPSILON)

    /** Stroke widths offered for a selection: pen width and highlighter width, in points. */
    val selectionWidths = listOf(0.5f to 5f, 0.8f to 7f, 1.35f to 11f, 2.2f to 16f, 3.5f to 24f)

    /** Same family and size, new colour. Highlighter strokes keep their see-through look. */
    fun recolor(brush: Brush, colorArgb: Int): Brush = brush.copyWithColorIntArgb(
        if (isHighlighter(brush.family)) (colorArgb and 0x00FFFFFF) or (HIGHLIGHTER_ALPHA shl 24) else colorArgb,
    )

    /** The brush for live drawing: the highlighter's, or for every other tool the [pen]'s. */
    fun create(tool: Tool, colorArgb: Int, width: Float, pen: PenSpec = PenSpec()): Brush = when (tool) {
        Tool.HIGHLIGHTER -> Brush.createWithColorIntArgb(
            family = highlighter,
            colorIntArgb = (colorArgb and 0x00FFFFFF) or (HIGHLIGHTER_ALPHA shl 24),
            size = width,
            epsilon = EPSILON,
        )
        else -> Brush.createWithColorIntArgb(
            family = family(pen),
            colorIntArgb = colorArgb,
            size = width,
            epsilon = EPSILON,
        )
    }

    /** Short name saved in page files to identify a stroke's brush. Unknown names load as the plain pen. */
    fun keyOf(family: BrushFamily): String = specOf(family)?.key ?: KEY_HIGHLIGHTER

    fun familyOf(key: String): BrushFamily = if (key == KEY_HIGHLIGHTER) highlighter else family(PenSpec.ofKey(key))

    /**
     * Renderer for drawing into a Bitmap (thumbnails, later PDF export). The default renderer uses
     * GPU meshes, which bitmap canvases can't draw, so this one draws strokes as paths.
     */
    fun createOffscreenRenderer(): CanvasStrokeRenderer =
        ForgettingRenderer(keep = 6_000, betweenFrames = false) { CanvasStrokeRenderer.create(forcePathRendering = true) }

    /** Whether finished ink on screen is drawn as paths: Android 10 to 13 can't draw meshes at all, and some chips draw them wrong ([MeshCheck]). */
    val inkAsPaths get() = MeshCheck.broken || Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE

    /** Renderer for finished ink on screen: meshes, or paths where the chip draws meshes wrong ([MeshCheck]). */
    fun createScreenRenderer(): CanvasStrokeRenderer =
        if (inkAsPaths)
            ForgettingRenderer(keep = 30_000, betweenFrames = true) { CanvasStrokeRenderer.create(forcePathRendering = true) }
        // Not on Android 14: a mesh let go of there may be freed while the last frame still uses it (see InkCache.supported).
        else if (Build.VERSION.SDK_INT == Build.VERSION_CODES.UPSIDE_DOWN_CAKE) CanvasStrokeRenderer.create(forcePathRendering = false)
        else ForgettingRenderer(keep = 30_000, betweenFrames = true) { CanvasStrokeRenderer.create(forcePathRendering = false) }

    private const val KEY_PEN = "pen"
    private const val KEY_HIGHLIGHTER = "highlighter"

    /** Smallest distance (in page points) Ink treats as visibly different. */
    private const val EPSILON = 0.02f
    private const val HIGHLIGHTER_ALPHA = 0x60
    /** Marks shorter than about this many times their width count as dots. */
    private const val DOT_SIZE = 3f
}
