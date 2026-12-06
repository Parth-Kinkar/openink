package io.github.parthkinkar.openink.canvas

import android.annotation.SuppressLint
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
enum class Tool { PEN, HIGHLIGHTER, ERASER, LASSO, SHAPE, TEXT, LASER, STICKY, TABLE }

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
}

/** The three width circles of one tool: their numbers (editable) and which one is in use. */
data class WidthPresets(val values: List<Float>, val selected: Int = 1) {
    val current: Float get() = values[selected]
    fun withCurrent(width: Float) = copy(values = values.mapIndexed { i, v -> if (i == selected) width else v })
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
     * Pen whose width follows stylus pressure across the whole range: a light touch draws at 30% of
     * the chosen size, and a hard press draws at 150%. A finger or mouse draws at the chosen size.
     */
    private val pressurePen: BrushFamily by lazy {
        BrushFamily(
            tip = BrushTip(
                // Most handwriting happens at low-to-mid pressure, so the EASE_OUT curve gives that
                // range more of the width change; the 16 ms response smooths pressure noise.
                behaviors = listOf(pressureBehavior),
            ),
            // Brush ids are saved inside every .ink file: never rename them (they predate the name Openink).
            clientBrushFamilyId = "tabnotes:pressure-pen:v1",
        )
    }

    /** Width follows pressure (stylus only). Shared by every pen family. */
    private val pressureBehavior by lazy {
        BrushBehavior(
            source = BrushBehavior.Source.NORMALIZED_PRESSURE,
            target = BrushBehavior.Target.SIZE_MULTIPLIER,
            sourceValueRangeStart = 0f,
            sourceValueRangeEnd = 1f,
            targetModifierRangeStart = 0.3f,
            targetModifierRangeEnd = 1.5f,
            sourceOutOfRangeBehavior = BrushBehavior.OutOfRange.CLAMP,
            responseCurve = EasingFunction.Predefined.EASE_OUT,
            responseTimeMillis = 16L,
            enabledToolTypes = setOf(InputToolType.STYLUS),
        )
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
    private fun patternPen(length: Float, period: Float, rounding: Float, id: String) = BrushFamily(
        tip = BrushTip(
            scaleX = length,
            scaleY = 1f,
            cornerRounding = rounding,
            particleGapDistanceScale = period,
            behaviors = listOf(followDirection, pressureBehavior),
        ),
        clientBrushFamilyId = id,
    )

    private val dashedPen by lazy { patternPen(3f, 5f, 0.5f, "tabnotes:pen-dashed:v1") }
    private val longDashPen by lazy { patternPen(7f, 10f, 0.4f, "tabnotes:pen-longdash:v1") }
    private val dottedPen by lazy { patternPen(1f, 2.6f, 1f, "tabnotes:pen-dotted:v1") }

    private val highlighter: BrushFamily by lazy { StockBrushes.highlighter() }

    fun penFamily(style: LineStyle): BrushFamily = when (style) {
        LineStyle.SOLID -> pressurePen
        LineStyle.DASHED -> dashedPen
        LineStyle.LONG_DASH -> longDashPen
        LineStyle.DOTTED -> dottedPen
    }

    fun isHighlighter(family: BrushFamily) = family === highlighter

    /** Line style of a pen family; null for the highlighter. */
    fun lineStyleOf(family: BrushFamily): LineStyle? = when {
        family === highlighter -> null
        family === dashedPen -> LineStyle.DASHED
        family === longDashPen -> LineStyle.LONG_DASH
        family === dottedPen -> LineStyle.DOTTED
        else -> LineStyle.SOLID
    }

    /**
     * Brush for ink that replaces a shape's outline (partial erasing of a shape): same colour,
     * width and line style. Its samples are finger-type, so the width stays constant.
     */
    fun shapeBrush(colorArgb: Int, width: Float, style: LineStyle): Brush =
        Brush.createWithColorIntArgb(family = penFamily(style), colorIntArgb = colorArgb, size = width.coerceIn(0.05f, 400f), epsilon = EPSILON)

    /** Stroke widths offered for a selection: pen width and highlighter width, in points. */
    val selectionWidths = listOf(0.5f to 5f, 0.8f to 7f, 1.35f to 11f, 2.2f to 16f, 3.5f to 24f)

    /** Same family and size, new colour. Highlighter strokes keep their see-through look. */
    fun recolor(brush: Brush, colorArgb: Int): Brush = brush.copyWithColorIntArgb(
        if (isHighlighter(brush.family)) (colorArgb and 0x00FFFFFF) or (HIGHLIGHTER_ALPHA shl 24) else colorArgb,
    )

    /** [width] is the highlighter's width for the highlighter, the pen's for every other tool. */
    /** The brush for live drawing; the pen draws in [lineStyle] (solid, dashed, long dash, dotted). */
    fun create(tool: Tool, colorArgb: Int, width: Float, lineStyle: LineStyle = LineStyle.SOLID): Brush = when (tool) {
        Tool.HIGHLIGHTER -> Brush.createWithColorIntArgb(
            family = highlighter,
            colorIntArgb = (colorArgb and 0x00FFFFFF) or (HIGHLIGHTER_ALPHA shl 24),
            size = width,
            epsilon = EPSILON,
        )
        else -> Brush.createWithColorIntArgb(
            family = penFamily(lineStyle),
            colorIntArgb = colorArgb,
            size = width,
            epsilon = EPSILON,
        )
    }

    /** Short name saved in page files to identify a stroke's brush. Unknown names load as the plain pen. */
    fun keyOf(family: BrushFamily): String = when (lineStyleOf(family)) {
        null -> KEY_HIGHLIGHTER
        LineStyle.SOLID -> KEY_PEN
        LineStyle.DASHED -> "pen-dashed"
        LineStyle.LONG_DASH -> "pen-longdash"
        LineStyle.DOTTED -> "pen-dotted"
    }

    fun familyOf(key: String): BrushFamily = when (key) {
        KEY_HIGHLIGHTER -> highlighter
        "pen-dashed" -> dashedPen
        "pen-longdash" -> longDashPen
        "pen-dotted" -> dottedPen
        else -> pressurePen
    }

    /**
     * Renderer for drawing into a Bitmap (thumbnails, later PDF export). The default renderer uses
     * GPU meshes, which bitmap canvases can't draw, so this one draws strokes as paths.
     */
    fun createOffscreenRenderer(): CanvasStrokeRenderer =
        CanvasStrokeRenderer.create(forcePathRendering = true)

    private const val KEY_PEN = "pen"
    private const val KEY_HIGHLIGHTER = "highlighter"

    /** Smallest distance (in page points) Ink treats as visibly different. */
    private const val EPSILON = 0.02f
    private const val HIGHLIGHTER_ALPHA = 0x60
}
