package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.PdfLinkFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.Deflater

class PdfLinkFileTest {
    private fun b(s: String) = s.toByteArray(Charsets.ISO_8859_1)
    private fun temp(bytes: ByteArray) = File.createTempFile("links", ".pdf").apply { deleteOnExit(); writeBytes(bytes) }

    private val annots = """[
        <</Type/Annot/Subtype/Link/Rect[73 742.25 121.75 756.5]/Dest/section0>>
        <</Subtype/Link/Rect[10 100 60 120]/A<</S/GoTo/D(chap\(1\))>>>>
        <</Subtype/Link/Rect[10 200 60 220]/Dest[5 0 R/XYZ null 500 null]>>
        <</Subtype/Link/Rect[10 300 60 320]/Dest[4 0 R/Fit]>>
        <</Subtype/Link/Rect[10 400 60 440]/QuadPoints[30 440 60 440 30 420 60 420 10 420 40 420 10 400 40 400]/A<</S/URI/URI(https://example.com/a)>>>>
        <</Subtype/Link/Rect[10 500 60 520]/Dest/gone>>
        <</Subtype/Text/Rect[0 0 9 9]>> ]"""
    private val objects = listOf(
        "<</Type/Catalog/Pages 2 0 R/Dests<</section0[5 0 R/XYZ 73 700 0]>>/Names<</Dests 6 0 R>>>>",
        "<</Type/Pages/Kids[3 0 R 4 0 R 5 0 R]/Count 3/MediaBox[0 0 595 842]>>",
        "<</Type/Page/Parent 2 0 R/Annots $annots>>",
        "<</Type/Page/Parent 2 0 R/Rotate 90/Annots[<</Subtype/Link/Rect[100 50 200 80]/Dest[2/FitH 42]>>]>>",
        "<</Type/Page/Parent 2 0 R/CropBox[0 0 595 800]>>",
        "<</Kids[7 0 R]>>",
        "<</Limits[(chap\\(1\\))(chap\\(1\\))]/Names[(chap\\(1\\))<</D[4 0 R/FitH 800]>>]>>",
    )

    private fun classic(extraTrailer: String = ""): File {
        val out = ByteArrayOutputStream()
        out.write(b("%PDF-1.4\n"))
        val at = objects.mapIndexed { i, o -> out.size().also { out.write(b("${i + 1} 0 obj\n$o\nendobj\n")) } }
        val start = out.size()
        out.write(b("xref\n0 ${at.size + 1}\n0000000000 65535 f \n" + at.joinToString("") { "%010d 00000 n \n".format(it) }))
        out.write(b("trailer\n<</Size ${at.size + 1}/Root 1 0 R$extraTrailer>>\nstartxref\n$start\n%%EOF\n"))
        return temp(out.toByteArray())
    }

    private fun flate(b: ByteArray): ByteArray {
        val d = Deflater().apply { setInput(b); finish() }
        val buf = ByteArray(b.size + 200)
        return buf.copyOf(d.deflate(buf))
    }

    /** The same file with its objects in an object stream and a filtered cross-reference stream. */
    private fun packed(): File {
        val out = ByteArrayOutputStream()
        out.write(b("%PDF-1.5\n"))
        var body = ""
        val head = objects.mapIndexed { i, o -> "${i + 1} ${body.length}".also { body += "$o\n" } }.joinToString(" ") + "\n"
        val stream = flate(b(head + body))
        val at = out.size()
        out.write(b("8 0 obj\n<</Type/ObjStm/N ${objects.size}/First ${head.length}/Filter/FlateDecode/Length ${stream.size}>>\nstream\r\n")); out.write(stream); out.write(b("\nendstream\nendobj\n"))
        val start = out.size()
        val rows = listOf(listOf(0, 0, 0)) + objects.indices.map { listOf(2, 8, it) } + listOf(listOf(1, at, 0), listOf(1, start, 0))
        var last = ByteArray(4)
        val table = ByteArrayOutputStream()
        for ((t, x, y) in rows) {
            val row = byteArrayOf(t.toByte(), (x shr 8).toByte(), x.toByte(), y.toByte())
            table.write(2) // PNG "up"
            for (i in 0..3) table.write(row[i] - last[i])
            last = row
        }
        val xref = flate(table.toByteArray())
        out.write(b("9 0 obj\n<</Type/XRef/W[1 2 1]/Size 10/Root 1 0 R/Filter/FlateDecode/DecodeParms<</Predictor 12/Columns 4>>/Length ${xref.size}>>\nstream\n")); out.write(xref)
        out.write(b("\nendstream\nendobj\nstartxref\n$start\n%%EOF"))
        return temp(out.toByteArray())
    }

    @Test fun findsEveryKindOfLink() {
        for (file in listOf(classic(), packed())) PdfLinkFile(file).use { pdf ->
            assertEquals(3, pdf.pageCount)
            val links = pdf.links(0)
            assertEquals(5, links.size) // the one to a missing name and the comment are left out
            // A bare name (how Chrome writes them); the target page is cropped to 800 points.
            assertEquals(2, links[0].page); assertEquals(100f, links[0].y!!, 0.01f)
            assertEquals(PdfLinkFile.Box(73f, 85.5f, 121.75f, 99.75f), links[0].boxes.single())
            assertEquals(1, links[1].page)
            assertEquals(2, links[2].page); assertEquals(300f, links[2].y!!, 0.01f)
            assertEquals(1, links[3].page); assertNull(links[3].y)
            assertEquals("https://example.com/a", links[4].uri); assertEquals(2, links[4].boxes.size)
        }
    }

    @Test fun rotatedPages() = PdfLinkFile(classic()).use { pdf ->
        val l = pdf.links(1).single()
        assertEquals(PdfLinkFile.Box(50f, 100f, 80f, 200f), l.boxes.single())
        assertEquals(2, l.page); assertEquals(758f, l.y!!, 0.01f)
    }

    @Test fun encryptedAndBrokenFilesAreLeftToAndroid() {
        assertTrue(runCatching { PdfLinkFile(classic("/Encrypt 9 0 R")) }.isFailure)
        assertTrue(runCatching { PdfLinkFile(temp(b("%PDF-1.4\nnothing here"))) }.isFailure)
        assertTrue(runCatching { PdfLinkFile(temp(ByteArray(0))) }.isFailure)
    }

    /** Set OPENINK_PDFS to a folder to list what is found in real files. */
    @Test fun realFiles() {
        val dir = File(System.getenv("OPENINK_PDFS") ?: return)
        dir.listFiles().orEmpty().filter { it.name.endsWith(".pdf") }.sorted().forEach { f ->
            val t = System.nanoTime()
            val line = runCatching { PdfLinkFile(f).use { pdf ->
                val all = (0 until pdf.pageCount).map(pdf::links)
                "pages ${pdf.pageCount} web ${all.sumOf { p -> p.count { it.uri != null } }} inside ${all.sumOf { p -> p.count { it.uri == null } }}  " +
                    all.flatten().filter { it.uri == null }.take(2).joinToString { "${it.boxes.first()} -> ${it.page} y${it.y}" }
            } }.getOrElse { "FAILED ${it.message}" }
            println("REAL ${f.name}: $line ${(System.nanoTime() - t) / 1_000_000} ms")
        }
    }
}
