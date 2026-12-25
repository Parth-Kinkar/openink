package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.storage.FolderScan
import io.github.parthkinkar.openink.storage.NaturalOrder
import io.github.parthkinkar.openink.storage.ScanEntry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class FolderScanTest {
    private fun dir(id: String) = ScanEntry(id, id, folder = true, pdf = false, size = 0)
    private fun file(name: String, size: Long = 10) = ScanEntry("id-$name", name, folder = false, pdf = name.endsWith(".pdf", true), size = size)

    private val disk = mapOf(
        "Sem 3" to listOf(file("Lecture 10.pdf"), file("Lecture 2.PDF"), file("notes.docx"), dir("Maths"), dir("Photos"), dir(".trash"), file(".hidden.pdf")),
        "Maths" to listOf(dir("Old"), file("Algebra.pdf", 100)),
        "Old" to listOf(file("2024.pdf")),
        "Photos" to listOf(file("a.jpg"), file("b.jpg")),
        ".trash" to listOf(file("gone.pdf")),
    )

    private val found = runBlocking { FolderScan.walk("Sem 3", "Sem 3", { "uri:$it" }) { disk.getValue(it) } }

    @Test fun keepsTheTreeAndCounts() {
        assertEquals(4, found.pdfCount)
        assertEquals(4, found.folderCount)
        assertEquals(130, found.bytes)
        assertEquals(3, found.otherCount)
        assertEquals(listOf("Lecture 2", "Lecture 10"), found.pdfs.map { it.title })
        assertEquals("2024", found.folders[0].folders[0].pdfs[0].title)
        assertEquals("uri:id-Algebra.pdf", found.folders[0].pdfs[0].source)
    }

    @Test fun foldersWithoutPdfsAreLeftOut() {
        val kept = found.onlyWithPdfs()
        assertEquals(listOf("Maths"), kept.folders.map { it.name })
        assertEquals(4, kept.pdfCount)
        assertEquals(3, kept.folderCount)
    }

    @Test fun naturalOrder() =
        assertEquals(listOf("a", "A1", "a2", "a10", "b"), listOf("b", "a10", "a2", "A1", "a").sortedWith(NaturalOrder))
}
