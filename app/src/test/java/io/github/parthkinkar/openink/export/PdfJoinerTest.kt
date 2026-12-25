package io.github.parthkinkar.openink.export

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

class PdfJoinerTest {

    private fun s(b: ByteArray) = String(b, Charsets.ISO_8859_1)
    private fun b(s: String) = s.toByteArray(Charsets.ISO_8859_1)

    /** A PDF laid out like PdfDocument's: info, one content stream + page each, page tree, catalog. */
    private fun part(streams: List<String>): File {
        val out = ByteArrayOutputStream()
        val offsets = ArrayList<Int>()
        fun obj(body: String) { offsets += out.size(); out.write(b("${offsets.size} 0 obj\n$body\nendobj\n")) }
        out.write(b("%PDF-1.4\n"))
        obj("<</Producer (made (by) 9 0 R \\) 9 0 R)>>")
        val tree = 2 + streams.size * 2
        streams.forEachIndexed { i, data ->
            obj("<</Length ${data.length}>> stream\n$data\nendstream")
            obj("<</Type /Page\n/MediaBox [0 0 595 842]\n/Contents ${2 + i * 2} 0 R\n/Parent $tree 0 R>>")
        }
        obj("<</Type /Pages\n/Count ${streams.size}\n/Kids [${streams.indices.joinToString(" ") { "${3 + it * 2} 0 R" }}]>>")
        obj("<</Type /Catalog\n/Pages $tree 0 R>>")
        val start = out.size()
        out.write(b("xref\n0 ${offsets.size + 1}\n0000000000 65535 f \n"))
        offsets.forEach { out.write(b("%010d 00000 n \n".format(it))) }
        out.write(b("trailer\n<</Size ${offsets.size + 1}\n/Root ${offsets.size} 0 R\n/Info 1 0 R>>\nstartxref\n$start\n%%EOF"))
        return File.createTempFile("part", ".pdf").apply { deleteOnExit(); writeBytes(out.toByteArray()) }
    }

    @Test fun referencesMoveButNumbersTextAndStreamsStay() {
        val obj = "7 0 obj\n<</A 12 0 R /B [3 0 R 4 0 R] /Box [0 0 595 842] /W 1.7 /T (5 0 R \\( 6 0 R) /Length 5>> stream\n8 0 R\nendstream\nendobj\n"
        assertEquals(
            "107 0 obj\n<</A 112 0 R /B [103 0 R 104 0 R] /Box [0 0 595 842] /W 1.7 /T (5 0 R \\( 6 0 R) /Length 5>> stream\n8 0 R\nendstream\nendobj\n",
            s(PdfJoiner.renumber(b(obj), 100)),
        )
    }

    @Test fun binaryStreamsAreCopiedByteForByte() {
        val data = ByteArray(256) { it.toByte() }
        val head = b("1 0 obj\n<</Length 256>> stream\n")
        val result = PdfJoiner.renumber(head + data + b("\nendstream\nendobj\n"), 5)
        assertArrayEquals(data, result.copyOfRange(head.size, head.size + 256))
    }

    @Test fun joinedFileHasEveryPageInOrderAndARightTable() {
        val out = ByteArrayOutputStream()
        PdfJoiner.join(listOf(part(listOf("one", "two")), part(listOf("three")), part(listOf("four", "five"))), out)
        val text = s(out.toByteArray())
        val start = Regex("startxref\n(\\d+)").find(text)!!.groupValues[1].toInt()
        assertTrue(text.startsWith("xref\n", start))
        val table = Regex("(\\d{10}) \\d{5} ([nf])").findAll(text.substring(start)).toList()
        table.forEachIndexed { id, m -> if (m.groupValues[2] == "n") assertTrue(text.startsWith("$id 0 obj", m.groupValues[1].toInt())) }
        fun obj(id: Int) = text.substring(table[id].groupValues[1].toInt()).substringBefore("endobj")
        fun refs(s: String) = Regex("(\\d+) 0 R").findAll(s).map { it.groupValues[1].toInt() }.toList()
        assertTrue(obj(2).contains("/Count 5"))
        val branches = refs(obj(2))
        branches.forEach { assertTrue(obj(it).contains("/Parent 2 0 R")) }
        val pages = branches.flatMap { refs(obj(it).substringAfter("/Kids")) }
        val streams = pages.map { obj(Regex("/Contents (\\d+) 0 R").find(obj(it))!!.groupValues[1].toInt()).substringAfter("stream\n").substringBefore("\nendstream") }
        assertEquals(listOf("one", "two", "three", "four", "five"), streams)
    }
}
