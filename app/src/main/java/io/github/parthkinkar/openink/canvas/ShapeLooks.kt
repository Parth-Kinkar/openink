package io.github.parthkinkar.openink.canvas

import io.github.parthkinkar.openink.model.ShapeKind
import org.json.JSONArray
import org.json.JSONObject

/** Which shapes keep their own look (colour, border, fill, width and line type). */
enum class ShapeMemory(val label: String) { OFF("Off"), PINNED("Pinned"), ALL("All") }

/** The shape kinds grouped in the card, in the order shown. */
val ShapePages: List<Pair<String, List<ShapeKind>>> = listOf(
    "Flat" to listOf(
        ShapeKind.RECTANGLE, ShapeKind.ELLIPSE, ShapeKind.TRIANGLE, ShapeKind.DIAMOND, ShapeKind.PARALLELOGRAM, ShapeKind.TRAPEZOID,
        ShapeKind.HEXAGON, ShapeKind.POLYGON, ShapeKind.PIE, ShapeKind.STAR, ShapeKind.HEART, ShapeKind.BLOCK_ARROW, ShapeKind.SEMICIRCLE,
    ),
    "Lines" to listOf(ShapeKind.LINE, ShapeKind.ARROW, ShapeKind.DOUBLE_ARROW, ShapeKind.CURVE, ShapeKind.POLYLINE, ShapeKind.ARC, ShapeKind.BRACE),
    "Graphs" to listOf(ShapeKind.AXES_2D, ShapeKind.AXES, ShapeKind.SINE, ShapeKind.COSINE, ShapeKind.PARABOLA, ShapeKind.CUBIC),
    "Solids" to listOf(
        ShapeKind.SPHERE, ShapeKind.HEMISPHERES, ShapeKind.CONE, ShapeKind.CYLINDER, ShapeKind.CUBOID, ShapeKind.PYRAMID, ShapeKind.PRISM,
    ),
    "Bubbles" to listOf(ShapeKind.SPEECH_BOX, ShapeKind.SPEECH_BUBBLE, ShapeKind.THOUGHT),
)

/** Maximum number of shapes pinned to the shape bar. */
const val MAX_SHAPE_PINS = 10

/** Adds [kind] to [pins] or removes it if already pinned. The last pin stays, and a full bar ignores additions. */
fun togglePin(pins: List<ShapeKind>, kind: ShapeKind): List<ShapeKind> = when {
    kind in pins -> if (pins.size > 1) pins - kind else pins
    pins.size >= MAX_SHAPE_PINS -> pins
    else -> pins + kind
}

/** The unpinned shape kept on the bar when [pins] changes or loads: [inUse] always stays on the bar, and a pinned [recent] clears. */
fun recentAfterPins(inUse: ShapeKind, recent: ShapeKind?, pins: List<ShapeKind>): ShapeKind? = when {
    inUse !in pins -> inUse
    recent in pins -> null
    else -> recent
}

/**
 * How new shapes look when drawn. [colorArgb] keeps the border's RGB even while [border] is false,
 * so open shapes stay visible and turning the border back on restores the same colour.
 */
data class ShapeLook(
    val colorArgb: Int = DEFAULT_COLOR_ARGB,
    val width: Float = WidthKind.SHAPE.defaults[1],
    val lineStyle: LineStyle = LineStyle.SOLID,
    val fillArgb: Int? = null,
    val border: Boolean = true,
) {
    /** With [argb] as the line colour; picking a colour for a closed shape turns its border on. */
    fun withColor(kind: ShapeKind, argb: Int): ShapeLook =
        copy(colorArgb = argb, border = if (ShapeOutlines.fillable(kind)) true else border)

    /** With [colours] applied (border on/off and fill). */
    fun withColours(colours: ShapeColours): ShapeLook = copy(
        colorArgb = colours.stroke or OPAQUE_MASK,
        fillArgb = colours.fill,
        border = colours.border,
    )

    fun toJson(): JSONObject = JSONObject()
        .put("color", colorArgb)
        .put("width", width.toDouble())
        .put("line", lineStyle.name)
        .put("border", border)
        .apply { fillArgb?.let { put("fill", it) } }

    companion object {
        const val DEFAULT_COLOR_ARGB = 0xFF1B1B1F.toInt()
        private const val OPAQUE_MASK = 0xFF000000.toInt()

        fun read(o: JSONObject, fallback: ShapeLook = ShapeLook()): ShapeLook {
            val rawColor = o.opt("color")
            val color = if (rawColor is Int || rawColor is Long) rawColor.toInt() or OPAQUE_MASK else fallback.colorArgb
            val rawWidth = o.opt("width")
            val width = if (rawWidth is Number) {
                rawWidth.toFloat().takeIf { it.isFinite() }?.coerceIn(WidthKind.SHAPE.min, WidthKind.SHAPE.max) ?: fallback.width
            } else {
                fallback.width
            }
            val rawLine = o.opt("line") as? String
            val line = LineStyle.entries.firstOrNull { it.name == rawLine } ?: fallback.lineStyle
            val rawFill = o.opt("fill")
            val fill = if (rawFill is Int || rawFill is Long) rawFill.toInt() else null
            val rawBorder = o.opt("border")
            val border = if (fill == null) true else if (rawBorder is Boolean) rawBorder else true
            return ShapeLook(color, width, line, fill, border)
        }
    }
}

/**
 * The shape bar's pinned shapes, their order, which shapes remember their own look, and those looks.
 * Pure Kotlin (no Android UI) so it can be unit tested directly.
 */
data class ShapeLooks(
    val usual: ShapeLook = ShapeLook(),
    val own: Map<ShapeKind, ShapeLook> = emptyMap(),
    val memory: ShapeMemory = ShapeMemory.OFF,
    val pins: List<ShapeKind> = DEFAULT_PINS,
) {
    /** Whether [kind] keeps its own look instead of sharing [usual]. */
    fun remembers(kind: ShapeKind): Boolean = when (memory) {
        ShapeMemory.OFF -> false
        ShapeMemory.PINNED -> kind in pins
        ShapeMemory.ALL -> true
    }

    /** The look to show and draw for [kind]. */
    fun of(kind: ShapeKind): ShapeLook =
        if (remembers(kind)) own[kind] ?: usual else usual

    /** Updates the look of [kind]: its own when it [remembers], otherwise the shared [usual] look. */
    fun withLook(kind: ShapeKind, change: (ShapeLook) -> ShapeLook): ShapeLooks {
        if (remembers(kind)) {
            val before = own[kind] ?: usual
            val after = change(before)
            return if (after == own[kind]) this else copy(own = own + (kind to after))
        }
        val after = change(usual)
        return if (after == usual) this else copy(usual = after)
    }

    /** Switches [memory] mode; kept looks remain stored in [own] so switching back restores them. */
    fun withMemory(next: ShapeMemory): ShapeLooks =
        if (next == memory) this else copy(memory = next)

    /** Adds [kind] to [pins] or removes it if already pinned. The last pin stays, and a full bar ignores additions. */
    fun togglePin(kind: ShapeKind): ShapeLooks =
        togglePin(pins, kind).let { if (it == pins) this else copy(pins = it) }

    /** Replaces [pins] with a valid, deduplicated, non-empty list capped at [MAX_SHAPE_PINS]. */
    fun withPins(next: List<ShapeKind>): ShapeLooks {
        val clean = next.distinct().take(MAX_SHAPE_PINS)
        return if (clean.isEmpty()) this else copy(pins = clean)
    }

    /** Maps every stored line colour ([usual] and [own]) through [transform] (e.g. paper palette switch). */
    fun mapColors(transform: (Int) -> Int): ShapeLooks {
        val nextUsual = usual.copy(colorArgb = transform(usual.colorArgb))
        val nextOwn = own.mapValues { (_, l) -> l.copy(colorArgb = transform(l.colorArgb)) }
        return if (nextUsual == usual && nextOwn == own) this else copy(usual = nextUsual, own = nextOwn)
    }

    fun toJson(): JSONObject = JSONObject()
        .put("usual", usual.toJson())
        .put("memory", memory.name)
        .put("pins", JSONArray(pins.map { it.name }))
        .put("own", JSONObject().apply { own.forEach { (k, l) -> put(k.name, l.toJson()) } })

    companion object {
        val DEFAULT_PINS = listOf(ShapeKind.LINE, ShapeKind.ARROW, ShapeKind.RECTANGLE, ShapeKind.ELLIPSE)

        /**
         * Reads saved shape looks from [o]; falls back to [legacyUsual] and [DEFAULT_PINS] when
         * reading data saved by older versions. Unknown shape names and broken values are skipped.
         */
        fun read(o: JSONObject?, legacyUsual: ShapeLook = ShapeLook()): ShapeLooks {
            if (o == null) return ShapeLooks(usual = legacyUsual)
            val usualObj = o.optJSONObject("usual")
            val usual = if (usualObj != null) ShapeLook.read(usualObj, legacyUsual) else legacyUsual
            val memory = ShapeMemory.entries.firstOrNull { it.name == o.opt("memory") as? String } ?: ShapeMemory.OFF
            val rawPins = o.optJSONArray("pins")
            val pins = rawPins?.let { a ->
                buildList {
                    for (i in 0 until a.length()) {
                        val name = a.opt(i) as? String ?: continue
                        val kind = ShapeKind.entries.firstOrNull { it.name == name } ?: continue
                        if (kind !in this && size < MAX_SHAPE_PINS) add(kind)
                    }
                }
            }?.takeIf { it.isNotEmpty() } ?: DEFAULT_PINS
            val ownObj = o.optJSONObject("own")
            val own = buildMap {
                if (ownObj != null) {
                    val keys = ownObj.keys()
                    while (keys.hasNext()) {
                        val name = keys.next()
                        val kind = ShapeKind.entries.firstOrNull { it.name == name } ?: continue
                        val lookObj = ownObj.optJSONObject(name) ?: continue
                        put(kind, ShapeLook.read(lookObj, usual))
                    }
                }
            }
            return ShapeLooks(usual = usual, own = own, memory = memory, pins = pins)
        }
    }
}
