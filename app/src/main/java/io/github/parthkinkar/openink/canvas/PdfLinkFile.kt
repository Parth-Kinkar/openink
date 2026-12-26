package io.github.parthkinkar.openink.canvas

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.zip.Inflater

/**
 * Reads the links of a PDF straight from the file. Android's own functions (15+) leave out links
 * written as a plain destination, which is how Chrome, Google Docs and others write a table of
 * contents, so they are only the fallback for files this can't read (encrypted or damaged).
 *
 * Reads just what links need: the cross-reference tables or streams, the page tree, the named
 * destinations and each page's annotations. Pure Kotlin; not thread-safe. Throws if it can't cope.
 */
class PdfLinkFile(file: File) : Closeable {

    /** A box in page points from the top left, as the page is shown (rotated, cropped). */
    data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float)
    /** Leads to [uri], or to [page] (0-based) at height [y] (null: the page as a whole). */
    data class Found(val boxes: List<Box>, val uri: String?, val page: Int, val y: Float?)

    private data class Name(val text: String)
    private data class Ref(val id: Int)
    private class Dict(val map: Map<String, Any?>) { operator fun get(key: String) = map[key] }
    private class Stream(val dict: Dict, val start: Int)
    private class Word(val text: String)
    private class Page(val id: Int, val dict: Dict, val crop: FloatArray, val rotate: Int)

    private val access = RandomAccessFile(file, "r")
    private val data: ByteBuffer = try {
        access.channel.map(FileChannel.MapMode.READ_ONLY, 0, access.length())
    } catch (e: Throwable) { access.close(); throw e }

    /** Object id → offset in the file, or −(stream id) with its place in [inStream]. */
    private val offsets = HashMap<Int, Long>()
    private val inStream = HashMap<Int, Int>()
    private val objects = HashMap<Int, Any?>()
    private val packed = HashMap<Int, List<Pair<Int, Any?>>>()
    private val resolving = HashSet<Int>()
    private var trailer = Dict(emptyMap())
    private val pages = ArrayList<Page>()
    private val pageOfId = HashMap<Int, Int>()
    private val names = HashMap<String, Any?>()

    init {
        try {
            readTables()
            check(trailer["Encrypt"] == null) { "Encrypted" }
            val root = dict(trailer["Root"]) ?: error("No catalog")
            collectPages(root["Pages"], floatArrayOf(0f, 0f, 612f, 792f), null, 0, HashSet(), 0)
            check(pages.isNotEmpty()) { "No pages" }
            dict(root["Dests"])?.map?.forEach { (k, v) -> names[k] = v }
            dict(root["Names"])?.let { collectNames(it["Dests"], HashSet(), 0) }
        } catch (e: Throwable) { close(); throw e }
    }

    val pageCount get() = pages.size

    override fun close() = access.close()

    fun links(index: Int): List<Found> {
        val page = pages[index]
        return (value(page.dict["Annots"]) as? List<*>).orEmpty().mapNotNull { runCatching { link(page, it) }.getOrNull() }
    }

    private fun link(page: Page, ref: Any?): Found? {
        val a = dict(ref) ?: return null
        if (value(a["Subtype"]) != Name("Link")) return null
        // Bit 2: hidden.
        if (((value(a["F"]) as? Double)?.toInt() ?: 0) and 2 != 0) return null
        val rect = numbers(a["Rect"])?.takeIf { it.size == 4 } ?: return null
        val whole = box(page, rect[0], rect[1], rect[2], rect[3])
        // One box per line of text, when they are given and make sense.
        val lines = numbers(a["QuadPoints"])?.takeIf { it.size >= 8 && it.size % 8 == 0 }?.let { q ->
            (q.indices step 8).map { i ->
                val xs = listOf(q[i], q[i + 2], q[i + 4], q[i + 6])
                val ys = listOf(q[i + 1], q[i + 3], q[i + 5], q[i + 7])
                box(page, xs.min(), ys.min(), xs.max(), ys.max())
            }.takeIf { all -> all.all { it.right > it.left && it.bottom > it.top && it.left >= whole.left - 2 && it.right <= whole.right + 2 && it.top >= whole.top - 2 && it.bottom <= whole.bottom + 2 } }
        }
        val boxes = lines ?: listOf(whole)
        val action = dict(a["A"])
        if (action != null && value(action["S"]) == Name("URI")) {
            val uri = (value(action["URI"]) as? ByteArray)?.let { String(it, Charsets.UTF_8).trim() } ?: return null
            return Found(boxes, uri, -1, null)
        }
        val target = when {
            action != null -> if (value(action["S"]) == Name("GoTo")) action["D"] else return null
            else -> a["Dest"]
        }
        val (to, y) = place(target, 0) ?: return null
        return Found(boxes, null, to, y)
    }

    /** Page and height of a destination: an array, a name for one, or a dictionary around one. */
    private fun place(target: Any?, depth: Int): Pair<Int, Float?>? {
        if (depth > 4) return null
        return when (val d = value(target)) {
            is Name -> place(names[d.text] ?: return null, depth + 1)
            is ByteArray -> place(names[key(d)] ?: return null, depth + 1)
            is Dict -> place(d["D"], depth + 1)
            is List<*> -> {
                val first = d.firstOrNull()
                val index = if (first is Ref) pageOfId[first.id] ?: return null else (value(first) as? Double)?.toInt() ?: return null
                val page = pages.getOrNull(index) ?: return null
                fun number(i: Int) = (value(d.getOrNull(i)) as? Double)?.toFloat()
                val (x, y) = when ((value(d.getOrNull(1)) as? Name)?.text) {
                    "XYZ" -> number(2) to number(3)
                    "FitH", "FitBH" -> null to number(2)
                    "FitR" -> number(2) to number(5)
                    else -> null to null
                }
                // On a page shown sideways, the height comes from the other coordinate.
                val sideways = page.rotate == 90 || page.rotate == 270
                if ((if (sideways) x else y) == null) return index to null
                val shown = box(page, x ?: page.crop[0], y ?: page.crop[3], x ?: page.crop[0], y ?: page.crop[3])
                index to shown.top
            }
            else -> null
        }
    }

    /** From the file's coordinates (origin bottom left, unrotated) to the page as shown. */
    private fun box(page: Page, x1: Float, y1: Float, x2: Float, y2: Float): Box {
        val c = page.crop
        val w = c[2] - c[0]
        val h = c[3] - c[1]
        fun shown(x: Float, y: Float): Pair<Float, Float> {
            val px = x - c[0]
            val py = y - c[1]
            return when (page.rotate) { 90 -> py to px; 180 -> w - px to py; 270 -> h - py to w - px; else -> px to h - py }
        }
        val (ax, ay) = shown(x1, y1)
        val (bx, by) = shown(x2, y2)
        return Box(minOf(ax, bx), minOf(ay, by), maxOf(ax, bx), maxOf(ay, by))
    }

    // ---- Page tree and names ---------------------------------------------------------------------

    private fun collectPages(node: Any?, media: FloatArray, crop: FloatArray?, rotate: Int, seen: HashSet<Int>, depth: Int) {
        check(depth < 60) { "Page tree too deep" }
        if (node is Ref && !seen.add(node.id)) return
        val d = dict(node) ?: return
        val m = rect(d["MediaBox"]) ?: media
        val c = rect(d["CropBox"]) ?: crop
        val r = (value(d["Rotate"]) as? Double)?.toInt() ?: rotate
        val kids = value(d["Kids"]) as? List<*>
        if (kids != null) { kids.forEach { collectPages(it, m, c, r, seen, depth + 1) }; return }
        val shown = c?.let { floatArrayOf(maxOf(it[0], m[0]), maxOf(it[1], m[1]), minOf(it[2], m[2]), minOf(it[3], m[3])) }
            ?.takeIf { it[2] > it[0] && it[3] > it[1] } ?: m
        val id = (node as? Ref)?.id ?: 0
        if (id != 0) pageOfId[id] = pages.size
        pages += Page(id, d, shown, ((r % 360) + 360) % 360)
    }

    private fun collectNames(node: Any?, seen: HashSet<Int>, depth: Int) {
        if (depth > 60 || (node is Ref && !seen.add(node.id))) return
        val d = dict(node) ?: return
        (value(d["Names"]) as? List<*>)?.chunked(2)?.forEach { pair ->
            (value(pair[0]) as? ByteArray)?.let { names.putIfAbsent(key(it), pair.getOrNull(1)) }
        }
        (value(d["Kids"]) as? List<*>)?.forEach { collectNames(it, seen, depth + 1) }
    }

    private fun key(b: ByteArray) = String(b, Charsets.ISO_8859_1)
    private fun numbers(o: Any?): List<Float>? = (value(o) as? List<*>)?.map { (value(it) as? Double)?.toFloat() ?: return null }
    private fun rect(o: Any?): FloatArray? = numbers(o)?.takeIf { it.size == 4 }
        ?.let { floatArrayOf(minOf(it[0], it[2]), minOf(it[1], it[3]), maxOf(it[0], it[2]), maxOf(it[1], it[3])) }
        ?.takeIf { it[2] > it[0] && it[3] > it[1] }

    // ---- Objects -----------------------------------------------------------------------------------

    private fun dict(o: Any?): Dict? = when (val v = value(o)) { is Dict -> v; is Stream -> v.dict; else -> null }

    private fun value(o: Any?): Any? {
        var v = o
        var hops = 0
        while (v is Ref && hops++ < 20) v = load(v.id)
        return v as? Any
    }

    private fun load(id: Int): Any? {
        if (objects.containsKey(id)) return objects[id]
        val at = offsets[id] ?: return null
        if (!resolving.add(id)) return null
        try {
            val v = if (at < 0) {
                val inside = unpack((-at).toInt())
                inside.getOrNull(inStream[id] ?: 0)?.takeIf { it.first == id }?.second ?: inside.firstOrNull { it.first == id }?.second
            } else objectAt(at.toInt(), id)
            objects[id] = v
            return v
        } finally { resolving.remove(id) }
    }

    /** The object "12 0 obj …" at an offset. */
    private fun objectAt(offset: Int, id: Int): Any? {
        val p = Parser(data, offset)
        check((p.next() as? Double)?.toInt() == id) { "Object $id isn't there" }
        p.next()
        check((p.next() as? Word)?.text == "obj") { "Not an object" }
        val v = p.next()
        if (v !is Dict) return v
        val after = p.position
        if ((p.next() as? Word)?.text != "stream") { p.position = after; return v }
        return Stream(v, p.streamStart())
    }

    private fun unpack(id: Int): List<Pair<Int, Any?>> = packed.getOrPut(id) {
        val s = load(id) as? Stream ?: error("Object stream missing")
        val bytes = ByteBuffer.wrap(content(s))
        val count = (value(s.dict["N"]) as Double).toInt()
        val first = (value(s.dict["First"]) as Double).toInt()
        val head = Parser(bytes, 0)
        List(count) { (head.next() as Double).toInt() to (head.next() as Double).toInt() }
            .map { (n, at) -> n to Parser(bytes, first + at).next() }
    }

    /** The unpacked data of a cross-reference or object stream (Flate, the only kind in use there). */
    private fun content(s: Stream): ByteArray {
        val length = (value(s.dict["Length"]) as? Double)?.toInt()?.takeIf { it >= 0 && s.start + it <= data.limit() } ?: (data.limit() - s.start)
        val raw = ByteArray(length)
        data.duplicate().apply { position(s.start) }.get(raw)
        val filter = value(s.dict["Filter"]).let { f -> if (f is List<*>) f.map(::value).also { check(it.size <= 1) { "Several filters" } }.firstOrNull() else f }
            ?: return raw
        check(filter == Name("FlateDecode")) { "Filter $filter" }
        val out = ByteArrayOutputStream(length * 4)
        val inflater = Inflater()
        try {
            inflater.setInput(raw)
            val part = ByteArray(16384)
            while (!inflater.finished()) {
                val n = inflater.inflate(part)
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                out.write(part, 0, n)
                check(out.size() < MAX_STREAM) { "Stream too large" }
            }
        } finally { inflater.end() }
        val parms = value(s.dict["DecodeParms"]).let { if (it is List<*>) value(it.firstOrNull()) else it } as? Dict
        fun parm(key: String, default: Int) = (value(parms?.get(key)) as? Double)?.toInt() ?: default
        val predictor = parm("Predictor", 1)
        if (predictor < 10) { check(predictor == 1) { "Predictor $predictor" }; return out.toByteArray() }
        return unpredict(out.toByteArray(), parm("Columns", 1) * parm("Colors", 1) * parm("BitsPerComponent", 8) / 8, maxOf(1, parm("Colors", 1) * parm("BitsPerComponent", 8) / 8))
    }

    /** Undoes the PNG row filters. */
    private fun unpredict(b: ByteArray, width: Int, bpp: Int): ByteArray {
        val rows = b.size / (width + 1)
        val out = ByteArray(rows * width)
        for (r in 0 until rows) {
            val type = b[r * (width + 1)].toInt()
            for (i in 0 until width) {
                val left = if (i >= bpp) out[r * width + i - bpp].toInt() and 255 else 0
                val up = if (r > 0) out[(r - 1) * width + i].toInt() and 255 else 0
                val corner = if (r > 0 && i >= bpp) out[(r - 1) * width + i - bpp].toInt() and 255 else 0
                val add = when (type) {
                    0 -> 0; 1 -> left; 2 -> up; 3 -> (left + up) / 2
                    4 -> {
                        val p = left + up - corner
                        val a = kotlin.math.abs(p - left); val bb = kotlin.math.abs(p - up); val c = kotlin.math.abs(p - corner)
                        if (a <= bb && a <= c) left else if (bb <= c) up else corner
                    }
                    else -> error("Row filter $type")
                }
                out[r * width + i] = (b[r * (width + 1) + 1 + i] + add).toByte()
            }
        }
        return out
    }

    // ---- Cross-reference tables ------------------------------------------------------------------

    private fun readTables() {
        val from = maxOf(0, data.limit() - 2048)
        val tail = ByteArray(data.limit() - from).also { data.duplicate().apply { position(from) }.get(it) }
        val text = String(tail, Charsets.ISO_8859_1)
        val at = text.lastIndexOf("startxref").also { check(it >= 0) { "No startxref" } }
        val queue = ArrayDeque(listOf((Parser(data, from + at + 9).next() as Double).toInt()))
        val seen = HashSet<Int>()
        var newest = true
        // The newest table comes first; older ones only add what it doesn't mention.
        while (queue.isNotEmpty()) {
            val offset = queue.removeFirst()
            if (!seen.add(offset)) continue
            val p = Parser(data, offset)
            val head = p.next()
            val dict = if ((head as? Word)?.text == "xref") readTable(p) else {
                val s = objectAt(offset, (head as Double).toInt()) as? Stream ?: error("No cross-reference stream")
                readStream(s)
                s.dict
            }
            if (newest) { trailer = dict; newest = false }
            (dict["XRefStm"] as? Double)?.let { queue.add(it.toInt()) }
            (dict["Prev"] as? Double)?.let { queue.add(it.toInt()) }
        }
        offsets.values.removeAll { it == FREE }
    }

    private fun readTable(p: Parser): Dict {
        while (true) {
            val first = p.next()
            if (first is Word) { check(first.text == "trailer"); return p.next() as Dict }
            val start = (first as Double).toInt()
            val count = (p.next() as Double).toInt()
            for (i in 0 until count) {
                val offset = (p.next() as Double).toLong()
                p.next()
                val used = (p.next() as Word).text == "n"
                offsets.putIfAbsent(start + i, if (used) offset else FREE)
            }
        }
    }

    private fun readStream(s: Stream) {
        val b = content(s)
        val (w0, w1, w2) = (s.dict["W"] as List<*>).map { (it as Double).toInt() }
        val index = (s.dict["Index"] as? List<*>)?.map { (it as Double).toInt() } ?: listOf(0, (s.dict["Size"] as Double).toInt())
        var at = 0
        fun field(width: Int): Long { var v = 0L; repeat(width) { v = (v shl 8) or (b[at++].toLong() and 255) }; return v }
        for ((start, count) in index.chunked(2)) for (i in 0 until count) {
            if (at + w0 + w1 + w2 > b.size) return
            val type = if (w0 == 0) 1L else field(w0)
            val second = field(w1)
            val third = field(w2)
            if (offsets.containsKey(start + i)) continue
            when (type) {
                1L -> offsets[start + i] = second
                2L -> { offsets[start + i] = -second; inStream[start + i] = third.toInt() }
                else -> offsets[start + i] = FREE
            }
        }
    }

    // ---- Reading tokens ----------------------------------------------------------------------------

    /** Numbers become Double, names [Name], strings ByteArray, "true"/"obj"/… [Word], null null. */
    private class Parser(private val b: ByteBuffer, var position: Int) {
        private fun peek(ahead: Int = 0): Int = if (position + ahead < b.limit()) b.get(position + ahead).toInt() and 255 else -1

        private fun skip() {
            while (true) {
                val c = peek()
                if (c == '%'.code) while (peek() != -1 && peek() != 10 && peek() != 13) position++
                else if (c != -1 && isSpace(c)) position++
                else return
            }
        }

        fun streamStart(): Int {
            if (peek() == 13) position++
            if (peek() == 10) position++
            return position
        }

        fun next(depth: Int = 0): Any? {
            check(depth < 100) { "Nested too deep" }
            skip()
            val c = peek()
            check(c != -1) { "End of file" }
            return when (c.toChar()) {
                '/' -> { position++; Name(nameText()) }
                '(' -> string()
                '[' -> {
                    position++
                    val list = ArrayList<Any?>()
                    while (true) { skip(); if (peek() == ']'.code) { position++; break }; list += next(depth + 1) }
                    list
                }
                '<' -> if (peek(1) == '<'.code) {
                    position += 2
                    val map = HashMap<String, Any?>()
                    while (true) {
                        skip()
                        if (peek() == '>'.code) { position += 2; break }
                        val key = next(depth + 1) as? Name ?: error("Key expected")
                        map[key.text] = next(depth + 1)
                    }
                    Dict(map)
                } else hex()
                in '0'..'9', '+', '-', '.' -> number()
                else -> {
                    val from = position
                    while (peek() != -1 && !isSpace(peek()) && !isDelimiter(peek())) position++
                    check(position > from) { "Unexpected ${c.toChar()}" }
                    when (val w = text(from, position)) { "null" -> null; else -> Word(w) }
                }
            }
        }

        /** A number, or a reference when "0 R" follows. */
        private fun number(): Any {
            val from = position
            position++
            while (peek() in 48..57 || peek() == '.'.code || peek() == '-'.code) position++
            val s = text(from, position)
            val v = s.toDoubleOrNull() ?: s.trimStart('+', '-').substringBefore('-').toDoubleOrNull() ?: 0.0
            if (s.any { it !in '0'..'9' }) return v
            val back = position
            var i = 0
            while (isSpace(peek(i)) && i < 8) i++
            val gen = i
            while (peek(i) in 48..57) i++
            if (i == gen || i == 0) return v
            val space = i
            while (isSpace(peek(i)) && i < space + 8) i++
            if (i > space && peek(i) == 'R'.code && (peek(i + 1) == -1 || isSpace(peek(i + 1)) || isDelimiter(peek(i + 1)))) {
                position += i + 1
                return Ref(v.toInt())
            }
            position = back
            return v
        }

        private fun nameText(): String {
            val out = StringBuilder()
            while (peek() != -1 && !isSpace(peek()) && !isDelimiter(peek())) {
                val h = if (peek() == '#'.code) Character.digit(peek(1), 16) * 16 + Character.digit(peek(2), 16) else -1
                if (h >= 0 && Character.digit(peek(1), 16) >= 0 && Character.digit(peek(2), 16) >= 0) { out.append(h.toChar()); position += 3 }
                else { out.append(peek().toChar()); position++ }
            }
            return out.toString()
        }

        private fun string(): ByteArray {
            val out = ByteArrayOutputStream()
            var depth = 0
            while (true) {
                val c = peek()
                check(c != -1) { "Open string" }
                position++
                when (c.toChar()) {
                    '(' -> { if (depth++ > 0) out.write(c) }
                    ')' -> { if (--depth == 0) return out.toByteArray(); out.write(c) }
                    '\\' -> {
                        val e = peek()
                        position++
                        when (e.toChar()) {
                            'n' -> out.write(10); 'r' -> out.write(13); 't' -> out.write(9); 'b' -> out.write(8); 'f' -> out.write(12)
                            '\r' -> if (peek() == 10) position++
                            '\n' -> Unit
                            in '0'..'7' -> {
                                var v = e - 48
                                repeat(2) { if (peek() in 48..55) { v = v * 8 + peek() - 48; position++ } }
                                out.write(v and 255)
                            }
                            else -> out.write(e)
                        }
                    }
                    else -> out.write(c)
                }
            }
        }

        private fun hex(): ByteArray {
            position++
            val digits = ArrayList<Int>()
            while (peek() != '>'.code) { check(peek() != -1) { "Open string" }; Character.digit(peek(), 16).let { if (it >= 0) digits += it }; position++ }
            position++
            if (digits.size % 2 == 1) digits += 0
            return ByteArray(digits.size / 2) { (digits[it * 2] * 16 + digits[it * 2 + 1]).toByte() }
        }

        private fun text(from: Int, to: Int) = buildString(to - from) { for (i in from until to) append((b.get(i).toInt() and 255).toChar()) }
        private fun isSpace(c: Int) = c == 32 || c == 10 || c == 13 || c == 9 || c == 12 || c == 0
        private fun isDelimiter(c: Int) = c.toChar() in "()<>[]{}/%"
    }

    private companion object {
        const val FREE = Long.MIN_VALUE
        const val MAX_STREAM = 64_000_000
    }
}
