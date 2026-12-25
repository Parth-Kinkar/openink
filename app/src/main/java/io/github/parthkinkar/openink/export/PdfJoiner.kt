package io.github.parthkinkar.openink.export

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile

/**
 * Joins PDFs written by Android's PdfDocument into one, in order. PdfDocument keeps every page
 * (and every picture on it, uncompressed) in memory until the whole file is written, so big
 * notebooks are exported in parts and joined here, holding one object in memory at a time.
 *
 * Only for PdfDocument's own output: plain objects and one classic cross-reference table. Each
 * part's objects are copied under new numbers, and its page tree is hung under a new root.
 */
object PdfJoiner {

    fun join(parts: List<File>, out: OutputStream) {
        val w = Counting(out)
        w.text("%PDF-1.4\n%\u00e2\u00e3\u00cf\u00d3\n")
        val offsets = ArrayList<Long>().apply { add(0); add(0); add(0) } // 0 = unused, 1 = catalog, 2 = page tree
        val kids = ArrayList<Int>()
        var pages = 0
        for (part in parts) RandomAccessFile(part, "r").use { file ->
            val table = readTable(file)
            val shift = offsets.size - 1
            repeat(table.size - 1) { offsets.add(0) }
            val catalog = String(file.bytes(table.span(table.root)), Charsets.ISO_8859_1)
            val treeId = Regex("/Pages\\s+(\\d+)\\s+0\\s+R").find(catalog)?.groupValues?.get(1)?.toInt() ?: error("No page tree")
            for (id in 1 until table.size) {
                if (id == table.root || table.offsets[id] <= 0) continue
                var body = file.bytes(table.span(id))
                if (id == treeId) {
                    val text = String(body, Charsets.ISO_8859_1)
                    pages += Regex("/Count\\s+(\\d+)").find(text)?.groupValues?.get(1)?.toInt() ?: error("No page count")
                    kids += id + shift
                }
                body = renumber(body, shift)
                if (id == treeId) body = addParent(body)
                offsets[id + shift] = w.count
                w.write(body)
                if (body.last() != '\n'.code.toByte()) w.text("\n")
            }
        }
        offsets[1] = w.count
        w.text("1 0 obj\n<</Type /Catalog\n/Pages 2 0 R>>\nendobj\n")
        offsets[2] = w.count
        w.text("2 0 obj\n<</Type /Pages\n/Count $pages\n/Kids [${kids.joinToString(" ") { "$it 0 R" }}]>>\nendobj\n")
        val start = w.count
        w.text("xref\n0 ${offsets.size}\n0000000000 65535 f \n")
        for (i in 1 until offsets.size) {
            w.text(if (offsets[i] > 0) "%010d 00000 n \n".format(java.util.Locale.ROOT, offsets[i]) else "0000000000 65535 f \n")
        }
        w.text("trailer\n<</Size ${offsets.size}\n/Root 1 0 R>>\nstartxref\n$start\n%%EOF\n")
        w.flush()
    }

    /** Where each object of a part starts; an object ends where the next one (or the table) starts. */
    private class Table(val offsets: LongArray, val root: Int, tableStart: Long) {
        private val starts = (offsets.filter { it > 0 } + tableStart).sorted()
        val size get() = offsets.size
        fun span(id: Int): Pair<Long, Long> {
            val from = offsets[id]
            return from to starts[starts.binarySearch(from) + 1]
        }
    }

    private fun readTable(file: RandomAccessFile): Table {
        val tail = String(file.bytes(maxOf(0L, file.length() - 1024) to file.length()), Charsets.ISO_8859_1)
        val start = Regex("startxref\\s+(\\d+)").findAll(tail).last().groupValues[1].toLong()
        val text = String(file.bytes(start to file.length()), Charsets.ISO_8859_1)
        val head = Regex("^xref\\s+0\\s+(\\d+)\\s+").find(text) ?: error("Not a plain cross-reference table")
        val offsets = LongArray(head.groupValues[1].toInt())
        val entries = Regex("(\\d{10}) (\\d{5}) ([nf])").findAll(text, head.range.last + 1).iterator()
        for (i in offsets.indices) {
            val m = entries.next()
            if (m.groupValues[3] == "n") offsets[i] = m.groupValues[1].toLong()
        }
        val root = Regex("/Root\\s+(\\d+)\\s+0\\s+R").find(text, text.lastIndexOf("trailer"))?.groupValues?.get(1)?.toInt() ?: error("No root")
        return Table(offsets, root, start)
    }

    /**
     * Adds [shift] to the object's own number and to every reference ("12 0 R") in it. Text in
     * brackets and the data of a stream are copied as they are.
     */
    internal fun renumber(obj: ByteArray, shift: Int): ByteArray {
        val out = ByteArrayOutputStream(obj.size + 64)
        var i = 0
        var own = true
        fun at(p: Int) = if (p < obj.size) obj[p].toInt().toChar() else ' '
        while (i < obj.size) {
            val c = at(i)
            when {
                c == '(' -> {
                    val from = i
                    var depth = 0
                    do {
                        when (at(i)) { '\\' -> i++; '(' -> depth++; ')' -> depth-- }
                        i++
                    } while (depth > 0 && i < obj.size)
                    i = minOf(i, obj.size)
                    out.write(obj, from, i - from)
                }
                c in '0'..'9' && (i == 0 || at(i - 1).let { it.isWhitespace() || it == '[' }) -> {
                    val from = i
                    while (at(i) in '0'..'9') i++
                    val digits = String(obj, from, i - from, Charsets.ISO_8859_1)
                    val reference = at(i) == ' ' && at(i + 1) == '0' && at(i + 2) == ' ' && at(i + 3) == 'R' && !at(i + 4).isLetterOrDigit()
                    if (own || reference) out.write((digits.toInt() + shift).toString().toByteArray()) else out.write(obj, from, i - from)
                    own = false
                }
                c == 's' && at(i - 1).isWhitespace() && at(i + 6).let { it == '\n' || it == '\r' } && String(obj, i, 6, Charsets.ISO_8859_1) == "stream" -> {
                    out.write(obj, i, obj.size - i)
                    i = obj.size
                }
                else -> { out.write(obj[i].toInt()); i++ }
            }
        }
        return out.toByteArray()
    }

    /** A part's page tree becomes a branch of the new one (object 2). */
    private fun addParent(tree: ByteArray): ByteArray {
        val text = String(tree, Charsets.ISO_8859_1)
        val at = text.indexOf("<<") + 2
        return (text.substring(0, at) + "/Parent 2 0 R\n" + text.substring(at)).toByteArray(Charsets.ISO_8859_1)
    }

    private fun RandomAccessFile.bytes(span: Pair<Long, Long>): ByteArray {
        seek(span.first)
        return ByteArray((span.second - span.first).toInt()).also { readFully(it) }
    }

    private class Counting(private val out: OutputStream) {
        var count = 0L
        fun write(b: ByteArray) { out.write(b); count += b.size }
        fun text(s: String) = write(s.toByteArray(Charsets.ISO_8859_1))
        fun flush() = out.flush()
    }
}
