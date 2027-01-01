package io.github.parthkinkar.openink.storage

import io.github.parthkinkar.openink.model.Element
import io.github.parthkinkar.openink.model.NOTES_LAYER_ID
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/**
 * Read-only completeness check for the ordinary-page resize path. Usual object reads deliberately
 * tolerate unknown types, fields and damaged files, but moving an origin or cutting an edge must
 * not discard or overlook saved geometry. Verify at load, on the disk thread, before the editor
 * measures link badges or changes objects. No disk scans during drag or history preflight.
 */
internal object ResizeObjectIntegrity {
    private const val MAX_BYTES = 16L * 1024 * 1024
    private const val MAX_DEPTH = 64

    fun verified(file: File, decoded: List<Element>): Boolean = runCatching {
        if (!file.exists()) return@runCatching decoded.isEmpty()
        if (!file.isFile || file.length() > MAX_BYTES) return@runCatching false
        val raw = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(file.readBytes())).toString()
        verified(raw, decoded)
    }.getOrDefault(false)

    internal fun verified(raw: String, decoded: List<Element>): Boolean = runCatching {
        // Android org.json accepts several non-JSON forms and can overwrite duplicate keys.
        // Reject those before comparing the decoded objects.
        StrictJson(raw).validate()
        val tokener = JSONTokener(raw)
        val original = tokener.nextValue() as? JSONObject ?: return@runCatching false
        if (tokener.nextClean() != '\u0000') return@runCatching false
        if (original.keys().asSequence().any { it != "version" && it != "elements" }) return@runCatching false
        val version = original.opt("version")
        // Some very early object files did not include a version. Their fields still have to
        // be individually understood; a future explicit version is never treated as legacy.
        if (version != null && (version !is Number || version.toDouble() != 1.0)) return@runCatching false
        val source = original.optJSONArray("elements") ?: return@runCatching false
        if (source.length() != decoded.size) return@runCatching false
        val canonical = JSONObject(ElementCodec.encode(decoded)).getJSONArray("elements")
        if (canonical.length() != source.length()) return@runCatching false
        val seen = HashSet<String>()
        for (i in 0 until source.length()) {
            val obj = source.getJSONObject(i)
            val id = obj.opt("id") as? String ?: return@runCatching false
            val type = obj.opt("type") as? String ?: return@runCatching false
            if (id.isEmpty() || !seen.add(id) || decoded[i].id != id) return@runCatching false
            if (!containsOriginal(obj, canonical.getJSONObject(i), type, "", 0)) return@runCatching false
        }
        true
    }.getOrDefault(false)

    /** Missing source defaults are harmless. Added, dropped or changed saved material is not. */
    private fun containsOriginal(source: Any?, target: Any?, type: String, key: String, depth: Int): Boolean {
        if (depth > MAX_DEPTH) return false
        return when {
            source is JSONObject && target is JSONObject -> source.keys().asSequence().all { field ->
                val from = source.get(field)
                if (target.has(field)) containsOriginal(from, target.get(field), type, field, depth + 1)
                else depth == 0 && knownOmittedDefault(type, field, from)
            }
            source is JSONArray && target is JSONArray -> source.length() == target.length() &&
                (0 until source.length()).all { containsOriginal(source.get(it), target.get(it), type, key, depth + 1) }
            source is Number && target is Number -> {
                val from = source.toDouble()
                val to = target.toDouble()
                if (!from.isFinite() || !to.isFinite()) false
                else if (source.toString().toBigDecimalOrNull()?.let { x ->
                    target.toString().toBigDecimalOrNull()?.let { y -> x.compareTo(y) == 0 }
                } == true) true
                else if (key in floatFields) {
                    val x = from.toFloat()
                    val y = to.toFloat()
                    // The reader stores coordinates in Float. Folding and opening a rotated
                    // note can do two matrix additions; tolerate only that known rounding.
                    val foldedCoordinate = type == "sticky" && (key == "cx" || key == "cy")
                    x.isFinite() && y.isFinite() && (x == y || foldedCoordinate &&
                        kotlin.math.abs(x-y) <= 4f * maxOf(Math.ulp(x),Math.ulp(y)))
                } else false
            }
            source === JSONObject.NULL -> target === JSONObject.NULL
            else -> source == target
        }
    }

    /** Only checks JSON structure/duplicate keys; org.json remains the actual data decoder. */
    private class StrictJson(private val text: String) {
        private var at = 0
        private fun skip() { while (at < text.length && text[at] in " \t\r\n") at++ }
        private fun take(c: Char): Boolean {
            skip()
            if (at < text.length && text[at] == c) { at++; return true }
            return false
        }
        private fun requireChar(c: Char) { require(take(c)) }
        fun validate() { value(0); skip(); require(at == text.length) }
        private fun value(depth: Int) {
            require(depth <= MAX_DEPTH)
            skip()
            require(at < text.length)
            when (text[at]) {
                '{' -> {
                    at++
                    if (take('}')) return
                    val keys = HashSet<String>()
                    do {
                        skip()
                        require(keys.add(string()))
                        requireChar(':')
                        value(depth + 1)
                    } while (take(','))
                    requireChar('}')
                }
                '[' -> {
                    at++
                    if (take(']')) return
                    do { value(depth + 1) } while (take(','))
                    requireChar(']')
                }
                '"' -> string()
                else -> {
                    val start = at
                    while (at < text.length && text[at] !in " \t\r\n,]}") at++
                    val token = text.substring(start, at)
                    require(token == "true" || token == "false" || token == "null" || NUMBER.matches(token))
                }
            }
        }
        private fun string(): String {
            require(at < text.length && text[at++] == '"')
            val out = StringBuilder()
            while (at < text.length) {
                val c = text[at++]
                if (c == '"') return out.toString()
                require(c >= ' ')
                if (c != '\\') { out.append(c); continue }
                require(at < text.length)
                when (val escaped = text[at++]) {
                    '"','\\','/' -> out.append(escaped)
                    'b' -> out.append('\b')
                    'f' -> out.append('\u000c')
                    'n' -> out.append('\n')
                    'r' -> out.append('\r')
                    't' -> out.append('\t')
                    'u' -> {
                        require(at + 4 <= text.length)
                        val digits = text.substring(at, at + 4)
                        require(digits.all { it in "0123456789abcdefABCDEF" })
                        out.append(digits.toInt(16).toChar())
                        at += 4
                    }
                    else -> error("Invalid JSON escape")
                }
            }
            error("Unterminated JSON string")
        }
        companion object {
            private val NUMBER = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")
        }
    }

    private val floatFields = setOf("cx","cy","w","h","rot","fontSize","lineSpacing","wordSpacing","letterSpacing",
        "lineHeight","borderWidth","cornerRadius","opacity","crop","strokeWidth","points","baseHeight","boxes",
        "cols","rows","border","outer","size","line","mark","targetY","targetX","targetZoom","room","targetPageTopOffset")

    /** Some older writers explicitly emitted default-valued optional fields that current encode
     * omits. Only known defaults at the element root qualify; unknown nested/outer keys do not. */
    private fun knownOmittedDefault(type: String, key: String, value: Any?): Boolean {
        fun zero() = value is Number && value.toDouble() == 0.0
        fun emptyArray() = value is JSONArray && value.length() == 0
        return when (key) {
            "locked" -> value == false
            "layerId" -> value == NOTES_LAYER_ID
            "mirrored" -> type in setOf("image","shape") && value == false
            "lineSpacing" -> type == "text" && value is Number && value.toDouble() == 1.0
            "wordSpacing","letterSpacing","lineHeight" -> type == "text" && zero()
            "snap" -> type == "text" && value == false
            "points" -> type == "shape" && emptyArray()
            "cornerRadius" -> type == "shape" && zero()
            "byPen" -> type == "shape" && value == false
            "created" -> type == "sticky" && zero()
            "folded","writeMode" -> type == "sticky" && value == false
            "link" -> type == "sticky" && value === JSONObject.NULL
            "headerBottom","headerRight" -> type == "table" && value == false
            "rowIds","colIds","merges" -> type == "table" && emptyArray()
            "members" -> type == ElementCodec.LINK_MARK && emptyArray()
            "url" -> type == ElementCodec.LINK_MARK && value == ""
            "targetPage" -> type == ElementCodec.LINK_MARK && value === JSONObject.NULL
            "targetPageTopOffset" -> type == ElementCodec.LINK_MARK && zero()
            else -> false
        }
    }
}
