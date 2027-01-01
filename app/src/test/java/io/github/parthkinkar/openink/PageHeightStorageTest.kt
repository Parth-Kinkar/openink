package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.model.*
import io.github.parthkinkar.openink.canvas.PageResize
import io.github.parthkinkar.openink.canvas.PageResizeContent
import io.github.parthkinkar.openink.storage.NotebookStore
import io.github.parthkinkar.openink.storage.NotebookZip
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Tests the existing on-disk schema for resized ordinary pages. Native, nonempty ink and the
 * actual editor resize/undo transaction are deferred to the tablet test: these JVM tests do not
 * instantiate an AndroidX Ink native stroke or a view. */
class PageHeightStorageTest {
    private val root = Files.createTempDirectory("page-height").toFile()
    private val store = NotebookStore(root)
    @After fun clean() { root.deleteRecursively() }

    private val standard = PageStyle()
    private val text = TextElement("object", 100f, 110f, 70f, 30f, 12f, "Keep", 14f, 0xff123456.toInt(), locked = true)
    private fun dir(id: String) = store.notebookDir(id)
    private fun write(id: String, info: NotebookStore.Info, objects: List<Element>) {
        store.writeInfo(id, info)
        store.writePageElements(id, "plain", objects)
        store.writeStrokes(id, "plain", emptyList())
    }

    @Test fun existingPageGeometryAndTranslatedObjectsPersistAcrossReopenNativeBackupAndRestore() {
        val id = "height"
        val pages = listOf(Page("plain", standard, bookmarked = true, bookmarkName = "Study"),
            Page("other", standard, pdf = PdfBackground("read.pdf", 0)))
        val original = NotebookStore.Info(NotebookKind.PAGES, standard, pages)
        val registry = LayerRegistry(listOf(LayerDefinition(NOTES_LAYER_ID, "Notes"),
            LayerDefinition("hidden", "Hidden", visible = false, locked = true)))
        val hidden = text.withLayer("hidden")
        val note = StickyElement("note", 250f, 300f, 100f, 180f, 0f, "Ink stays local",
            16f, 0xff000000.toInt(), 0xffffdd88.toInt(), inkBaseWidth = 100f, writeMode = true).fold()
        val objects = listOf(hidden, note)
        write(id, original, objects)
        store.writeLayers(id, registry)
        store.writePageElements(id, "other", listOf(text.copy(id = "independent")))
        val sibling = File(dir(id), "pages/other.objects.json").readBytes()
        val layers = File(dir(id), "layers.json").readBytes()
        val sidecar = File(dir(id), "notes/note.ink").readBytes()
        val inkFile = File(dir(id), "pages/plain.ink").readBytes()
        val delta = 144f
        val plan = PageResize.plan(standard, 0f, delta, 0f, 0f)
        assertTrue(plan.valid)
        val raised = pages[0].copy(style = plan.styleOf(standard))
        val grown = original.copy(pages = listOf(raised, pages[1]))
        val moved = objects.map { e -> PageResizeContent.translate(e, plan.left, plan.top) }
        write(id, grown, moved)

        val reopened = NotebookStore(root)
        assertEquals(grown, reopened.readInfo(id))
        assertEquals(moved, reopened.readPageElements(id, "plain"))
        assertEquals(emptyList<Any>(), reopened.readStrokes(id, "plain"))
        assertEquals(registry, reopened.readLayers(id))
        assertArrayEquals(sibling, File(dir(id), "pages/other.objects.json").readBytes())
        assertArrayEquals(sidecar, File(dir(id), "notes/note.ink").readBytes())
        assertArrayEquals(layers, File(dir(id), "layers.json").readBytes())
        assertArrayEquals(inkFile, File(dir(id), "pages/plain.ink").readBytes())
        val pageJson = JSONObject(File(dir(id), "notebook.json").readText()).getJSONArray("pages").getJSONObject(0)
        assertEquals("CUSTOM", pageJson.getString("size"))
        assertEquals(standard.width.toDouble(), pageJson.getDouble("customWidth"), 0.0)
        assertEquals((standard.height + delta).toDouble(), pageJson.getDouble("customHeight"), 0.0)

        val zip = File(root, "height.openink")
        NotebookZip.zip(dir(id), zip)
        NotebookZip.unzip(zip, dir("restored"))
        assertEquals(grown, reopened.readInfo("restored"))
        assertEquals(moved, reopened.readPageElements("restored", "plain"))
        assertEquals(registry, reopened.readLayers("restored"))

        // Simulate the editor persisting undo and redo snapshots (not testing its history API).
        write(id, original, objects)
        assertEquals(original, NotebookStore(root).readInfo(id))
        assertEquals(objects, NotebookStore(root).readPageElements(id, "plain"))
        write(id, grown, moved)
        assertEquals(grown, NotebookStore(root).readInfo(id))
        assertEquals(moved, NotebookStore(root).readPageElements(id, "plain"))
    }

    @Test fun legacyPageWithoutCustomSizeRetainsOriginalDimensions() {
        val id = "legacy"
        File(dir(id), "notebook.json").apply {
            parentFile?.mkdirs()
            writeText("""{"version":3,"kind":"PAGES","style":{"size":"A4"},"pages":[{"id":"plain","size":"A4"},{"id":"land","size":"A5","landscape":true}]}""")
        }
        val old = store.readInfo(id)
        assertEquals(standard.width, old.pages[0].style.width, 0f)
        assertEquals(standard.height, old.pages[0].style.height, 0f)
        assertEquals(PaperSize.A5.height, old.pages[1].style.width, 0f)
        assertEquals(PaperSize.A5.width, old.pages[1].style.height, 0f)
        store.writeInfo(id, old)
        assertEquals(old, NotebookStore(root).readInfo(id))
    }
}
