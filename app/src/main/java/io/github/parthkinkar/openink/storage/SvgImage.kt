package io.github.parthkinkar.openink.storage

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.core.graphics.PathParser
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.IOException
import java.io.StringReader
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.roundToInt

/**
 * Turns simple SVG pictures (icons, stickers) into transparent PNG ones: Android can't read SVG
 * itself. Knows paths, the basic shapes, groups, transforms, `use`, plain colours, opacity and simple
 * `<style>` rules. A gradient becomes its middle colour; text, filters, masks and linked pictures
 * are left out. Nothing outside the file is ever loaded.
 */
object SvgImage {
    /** Part of a picture: its shape by tag and numbers, its look, and its transforms from the outside in. */
    data class Part(val tag: String, val numbers: Map<String, Float>, val data: String, val look: Look, val transforms: List<FloatArray>)

    data class Look(
        val fill: Int? = 0xFF000000.toInt(), val stroke: Int? = null, val strokeWidth: Float = 1f,
        val fillAlpha: Float = 1f, val strokeAlpha: Float = 1f, val alpha: Float = 1f, val evenOdd: Boolean = false,
        val cap: String = "butt", val join: String = "miter", val color: Int = 0xFF000000.toInt(),
    )

    class Picture(val left: Float, val top: Float, val width: Float, val height: Float, val parts: List<Part>)

    fun looksLikeSvg(bytes: ByteArray): Boolean = bytes.copyOf(minOf(bytes.size, 2048)).decodeToString().let { "<svg" in it }

    // ---- Reading -----------------------------------------------------------------------------

    fun parse(text: String): Picture {
        // Entities can make a tiny file enormous or point at other files: no picture needs them.
        if (text.contains("<!ENTITY", ignoreCase = true)) throw IOException("This SVG can't be used")
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = false; isExpandEntityReferences = false }
        val builder = factory.newDocumentBuilder().apply {
            setEntityResolver { _, _ -> InputSource(StringReader("")) }
            setErrorHandler(null)
        }
        val root = runCatching { builder.parse(InputSource(StringReader(text.trimStart('\uFEFF', ' ', '\n', '\r', '\t')))).documentElement }.getOrNull()?.takeIf { it.name == "svg" } ?: throw IOException("This isn't an SVG picture")
        val box = numbers(root.getAttribute("viewBox"))
        val w = box.getOrNull(2) ?: length(root.getAttribute("width"))
        val h = box.getOrNull(3) ?: length(root.getAttribute("height"))
        if (w == null || h == null || !(w > 0f && h > 0f) || !(w / h).let { it in 0.01f..100f }) throw IOException("This SVG has no size")
        val reader = Reader(root)
        reader.children(root, reader.look(root, Look()), emptyList(), 0)
        if (reader.parts.isEmpty()) throw IOException("There is nothing in this SVG that Openink can draw")
        return Picture(box.getOrNull(0) ?: 0f, box.getOrNull(1) ?: 0f, w, h, reader.parts)
    }

    private val Element.name get() = tagName.substringAfter(':')

    private class Reader(root: Element) {
        val parts = ArrayList<Part>()
        /** How much was looked at: a small file can use its own parts again and again, each time doubling the work. */
        private var visits = 0
        private var letters = 0L
        private val byId = HashMap<String, Element>()
        private val rules = HashMap<String, Map<String, String>>()

        init { collect(root, 0) }

        private fun collect(e: Element, depth: Int) {
            if (depth > MAX_DEPTH) return
            e.getAttribute("id").takeIf { it.isNotEmpty() }?.let { byId.putIfAbsent(it, e) }
            if (e.name == "style") RULE.findAll(e.textContent.replace(COMMENT, "")).forEach { m ->
                val style = declarations(m.groupValues[2])
                m.groupValues[1].split(',').map { it.trim() }.forEach { rules[it] = rules[it].orEmpty() + style }
            }
            each(e) { collect(it, depth + 1) }
        }

        private inline fun each(e: Element, action: (Element) -> Unit) {
            val list = e.childNodes
            for (i in 0 until list.length) list.item(i).let { if (it.nodeType == Node.ELEMENT_NODE) action(it as Element) }
        }

        private fun declarations(text: String) = text.split(';').mapNotNull { d -> d.split(':', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim().lowercase() to it[1].replace("!important", "").trim() } }.toMap()

        /** The look of [e] inside something that looks like [outer]. */
        fun look(e: Element, outer: Look): Look {
            val attributes = PROPERTIES.mapNotNull { p -> e.getAttribute(p).takeIf { it.isNotEmpty() }?.let { p to it.trim() } }.toMap()
            val classes = e.getAttribute("class").split(' ').filter { it.isNotEmpty() }
            val s = attributes + rules[e.name].orEmpty() + classes.flatMap { rules[".$it"].orEmpty().toList() }.toMap() +
                rules["#${e.getAttribute("id")}"].orEmpty() + declarations(e.getAttribute("style"))
            fun alpha(key: String) = s[key]?.let { v -> if (v.endsWith("%")) v.dropLast(1).toFloatOrNull()?.div(100f) else v.toFloatOrNull() }?.coerceIn(0f, 1f)
            val color = s["color"]?.let { color(it, outer.color) } ?: outer.color
            fun paint(key: String, now: Int?): Int? = when (val v = s[key]) {
                null, "inherit" -> now
                "none" -> null
                else -> if (v.startsWith("url(")) gradient(v) else color(v, color) ?: now
            }
            return outer.copy(
                fill = paint("fill", outer.fill), stroke = paint("stroke", outer.stroke), color = color,
                strokeWidth = s["stroke-width"]?.let(::length) ?: outer.strokeWidth,
                fillAlpha = alpha("fill-opacity") ?: outer.fillAlpha, strokeAlpha = alpha("stroke-opacity") ?: outer.strokeAlpha,
                alpha = if (s["display"] == "none" || s["visibility"] == "hidden") 0f else outer.alpha * (alpha("opacity") ?: 1f),
                evenOdd = s["fill-rule"]?.let { it == "evenodd" } ?: outer.evenOdd,
                cap = s["stroke-linecap"] ?: outer.cap, join = s["stroke-linejoin"] ?: outer.join,
            )
        }

        private fun gradient(reference: String): Int? {
            var at = byId[reference.substringAfter('#').substringBefore(')').trim('"', '\'', ' ')]
            repeat(4) {
                val g = at ?: return 0xFF808080.toInt()
                val stops = ArrayList<Int>()
                each(g) { stop ->
                    if (stop.name == "stop") {
                        val own = declarations(stop.getAttribute("style"))
                        color(own["stop-color"] ?: stop.getAttribute("stop-color").ifEmpty { "black" }, 0xFF000000.toInt())?.let(stops::add)
                    }
                }
                if (stops.isNotEmpty()) return stops[stops.size / 2]
                at = byId[link(g)]
            }
            return 0xFF808080.toInt()
        }

        private fun link(e: Element) = e.getAttribute("href").ifEmpty { e.getAttribute("xlink:href") }.removePrefix("#")

        fun children(e: Element, look: Look, outer: List<FloatArray>, depth: Int) = each(e) { read(it, look, outer, depth + 1) }

        private fun read(e: Element, outerLook: Look, outer: List<FloatArray>, depth: Int) {
            if (depth > MAX_DEPTH || parts.size > MAX_PARTS || ++visits > MAX_VISITS || letters > MAX_LETTERS) throw IOException("This SVG is too complicated")
            val look = look(e, outerLook)
            if (look.alpha == 0f) return
            val transforms = outer + transforms(e.getAttribute("transform"))
            when (e.name) {
                "g", "a", "svg", "switch" -> children(e, look, transforms, depth)
                "use" -> {
                    val target = byId[link(e)] ?: return
                    val move = floatArrayOf(1f, 0f, 0f, 1f, length(e.getAttribute("x")) ?: 0f, length(e.getAttribute("y")) ?: 0f)
                    if (target.name == "symbol") children(target, look(target, look), transforms + move, depth) else read(target, look, transforms + move, depth + 1)
                }
                in SHAPES -> {
                    val path = if (e.name == "path") e.getAttribute("d") else e.getAttribute("points")
                    letters += path.length
                    parts += Part(e.name, NUMBERS.mapNotNull { k -> length(e.getAttribute(k))?.let { k to it } }.toMap(), path, look, transforms)
                }
            }
        }
    }

    internal fun numbers(text: String): List<Float> = NUMBER.findAll(text).mapNotNull { it.value.toFloatOrNull() }.toList()

    private fun length(text: String): Float? = if (text.isEmpty() || text.endsWith("%")) null else NUMBER.find(text)?.value?.toFloatOrNull()?.takeIf { it.isFinite() }

    /** Each as a b c d e f: x' = a·x + c·y + e, y' = b·x + d·y + f. */
    internal fun transforms(text: String): List<FloatArray> = TRANSFORM.findAll(text).flatMap { m ->
        val n = numbers(m.groupValues[2])
        fun turn(degrees: Float): FloatArray { val r = Math.toRadians(degrees.toDouble()); val c = Math.cos(r).toFloat(); val s = Math.sin(r).toFloat(); return floatArrayOf(c, s, -s, c, 0f, 0f) }
        fun move(x: Float, y: Float) = floatArrayOf(1f, 0f, 0f, 1f, x, y)
        if (n.isEmpty()) return@flatMap emptyList()
        when (m.groupValues[1]) {
            "translate" -> listOf(move(n[0], n.getOrElse(1) { 0f }))
            "scale" -> listOf(floatArrayOf(n[0], 0f, 0f, n.getOrElse(1) { n[0] }, 0f, 0f))
            "rotate" -> if (n.size >= 3) listOf(move(n[1], n[2]), turn(n[0]), move(-n[1], -n[2])) else listOf(turn(n[0]))
            "skewX" -> listOf(floatArrayOf(1f, 0f, Math.tan(Math.toRadians(n[0].toDouble())).toFloat(), 1f, 0f, 0f))
            "skewY" -> listOf(floatArrayOf(1f, Math.tan(Math.toRadians(n[0].toDouble())).toFloat(), 0f, 1f, 0f, 0f))
            "matrix" -> if (n.size >= 6) listOf(n.take(6).toFloatArray()) else emptyList()
            else -> emptyList()
        }
    }.toList()

    /** `#rgb`, `#rrggbb`, `#rrggbbaa`, `rgb()`, `rgba()` and the common names; null for others. */
    internal fun color(text: String, current: Int): Int? {
        val v = text.trim().lowercase(Locale.ROOT)
        if (v == "currentcolor") return current
        if (v == "transparent") return 0
        if (v.startsWith("#")) {
            val h = v.drop(1).let { if (it.length in 3..4) it.map { c -> "$c$c" }.joinToString("") else it }
            val n = h.toLongOrNull(16) ?: return null
            return when (h.length) { 6 -> (n or 0xFF000000).toInt(); 8 -> ((n shr 8) or ((n and 0xFF) shl 24)).toInt(); else -> null }
        }
        if (v.startsWith("rgb")) {
            val p = v.substringAfter('(').substringBefore(')').split(',', ' ', '/').filter { it.isNotBlank() }
            if (p.size < 3) return null
            fun part(s: String, full: Float) = (if (s.endsWith("%")) (s.dropLast(1).toFloatOrNull() ?: 0f) * 2.55f else (s.toFloatOrNull() ?: 0f) * full).roundToInt().coerceIn(0, 255)
            val a = p.getOrNull(3)?.let { part(it, 255f) } ?: 255
            return (a shl 24) or (part(p[0], 1f) shl 16) or (part(p[1], 1f) shl 8) or part(p[2], 1f)
        }
        return NAMES[v]
    }

    // ---- Drawing -----------------------------------------------------------------------------

    /** The picture with a clear background, its longest side [px] pixels. */
    fun render(picture: Picture, px: Int): Bitmap {
        val s = px / maxOf(picture.width, picture.height)
        val bitmap = Bitmap.createBitmap((picture.width * s).roundToInt().coerceAtLeast(1), (picture.height * s).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(s, s)
        canvas.translate(-picture.left, -picture.top)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (part in picture.parts) {
            val path = runCatching { path(part) }.getOrNull() ?: continue
            canvas.save()
            for (t in part.transforms) canvas.concat(Matrix().apply { setValues(floatArrayOf(t[0], t[2], t[4], t[1], t[3], t[5], 0f, 0f, 1f)) })
            val look = part.look
            fun put(color: Int, alpha: Float) { paint.color = color; paint.alpha = (((color ushr 24) and 0xFF) * alpha * look.alpha).roundToInt().coerceIn(0, 255) }
            if (look.fill != null && part.tag != "line") {
                path.fillType = if (look.evenOdd) Path.FillType.EVEN_ODD else Path.FillType.WINDING
                paint.style = Paint.Style.FILL
                put(look.fill, look.fillAlpha)
                canvas.drawPath(path, paint)
            }
            if (look.stroke != null && look.strokeWidth > 0f) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = look.strokeWidth
                paint.strokeCap = when (look.cap) { "round" -> Paint.Cap.ROUND; "square" -> Paint.Cap.SQUARE; else -> Paint.Cap.BUTT }
                paint.strokeJoin = when (look.join) { "round" -> Paint.Join.ROUND; "bevel" -> Paint.Join.BEVEL; else -> Paint.Join.MITER }
                put(look.stroke, look.strokeAlpha)
                canvas.drawPath(path, paint)
            }
            canvas.restore()
        }
        return bitmap
    }

    private fun path(p: Part): Path {
        fun n(key: String) = p.numbers[key] ?: 0f
        return when (p.tag) {
            "path" -> PathParser.createPathFromPathData(p.data)
            "rect" -> Path().apply {
                val rx = p.numbers["rx"] ?: n("ry")
                addRoundRect(RectF(n("x"), n("y"), n("x") + n("width"), n("y") + n("height")), rx, p.numbers["ry"] ?: rx, Path.Direction.CW)
            }
            "circle" -> Path().apply { addCircle(n("cx"), n("cy"), n("r"), Path.Direction.CW) }
            "ellipse" -> Path().apply { addOval(RectF(n("cx") - n("rx"), n("cy") - n("ry"), n("cx") + n("rx"), n("cy") + n("ry")), Path.Direction.CW) }
            "line" -> Path().apply { moveTo(n("x1"), n("y1")); lineTo(n("x2"), n("y2")) }
            else -> Path().apply {
                numbers(p.data).chunked(2).filter { it.size == 2 }.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x, y) else lineTo(x, y) }
                if (p.tag == "polygon") close()
            }
        }
    }

    private const val MAX_DEPTH = 40
    private const val MAX_PARTS = 20_000
    private const val MAX_VISITS = 100_000
    /** Of all paths drawn, those used again counted again. */
    private const val MAX_LETTERS = 64L * 1024 * 1024
    private val NUMBER = Regex("[-+]?(\\d+\\.?\\d*|\\.\\d+)([eE][-+]?\\d+)?")
    private val TRANSFORM = Regex("(\\w+)\\s*\\(([^)]*)\\)")
    private val RULE = Regex("([^{}]+)\\{([^{}]*)\\}")
    private val COMMENT = Regex("/\\*.*?\\*/", RegexOption.DOT_MATCHES_ALL)
    private val SHAPES = setOf("path", "rect", "circle", "ellipse", "line", "polyline", "polygon")
    private val NUMBERS = listOf("x", "y", "width", "height", "rx", "ry", "cx", "cy", "r", "x1", "y1", "x2", "y2")
    private val PROPERTIES = listOf("fill", "stroke", "stroke-width", "fill-opacity", "stroke-opacity", "opacity", "fill-rule", "stroke-linecap", "stroke-linejoin", "color", "display", "visibility")
    private val NAMES: Map<String, Int> = mapOf(
        "black" to 0x000000, "white" to 0xFFFFFF, "red" to 0xFF0000, "green" to 0x008000, "blue" to 0x0000FF, "yellow" to 0xFFFF00,
        "orange" to 0xFFA500, "purple" to 0x800080, "pink" to 0xFFC0CB, "brown" to 0xA52A2A, "gray" to 0x808080, "grey" to 0x808080,
        "lightgray" to 0xD3D3D3, "lightgrey" to 0xD3D3D3, "darkgray" to 0xA9A9A9, "darkgrey" to 0xA9A9A9, "silver" to 0xC0C0C0, "gold" to 0xFFD700,
        "navy" to 0x000080, "teal" to 0x008080, "aqua" to 0x00FFFF, "cyan" to 0x00FFFF, "magenta" to 0xFF00FF, "fuchsia" to 0xFF00FF,
        "lime" to 0x00FF00, "maroon" to 0x800000, "olive" to 0x808000, "coral" to 0xFF7F50, "tomato" to 0xFF6347, "crimson" to 0xDC143C,
        "skyblue" to 0x87CEEB, "steelblue" to 0x4682B4, "indigo" to 0x4B0082, "violet" to 0xEE82EE, "salmon" to 0xFA8072, "turquoise" to 0x40E0D0,
    ).mapValues { it.value or 0xFF000000.toInt() }
}
