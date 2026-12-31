package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.model.LayerDefinition
import io.github.parthkinkar.openink.model.LayerRegistry
import io.github.parthkinkar.openink.model.NOTES_LAYER_ID
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.model.Page
import io.github.parthkinkar.openink.model.PageStyle
import io.github.parthkinkar.openink.model.TextElement
import io.github.parthkinkar.openink.storage.ElementCodec
import io.github.parthkinkar.openink.storage.LayerStore
import io.github.parthkinkar.openink.storage.NotebookStore
import io.github.parthkinkar.openink.storage.NotebookZip
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class NotebookLayerStorageTest {
    private val base = Files.createTempDirectory("layers-store").toFile()
    private val store = NotebookStore(base)
    private val registry = LayerRegistry(listOf(
        LayerDefinition(NOTES_LAYER_ID, "Notes"),
        LayerDefinition("corrections", "Corrections", visible = false, locked = true),
    ))
    private val note = TextElement("item", 12f, 20f, 50f, 40f, 0f, "Keep this text", 12f, 0xff000000.toInt())

    @After fun clean() { base.deleteRecursively() }

    @Test fun defaultNotebookDoesNotCreateLayerFileOrChangeObjectJson() {
        store.createNotebook("legacy", NotebookKind.PAGES, PageStyle())
        val page = store.readInfo("legacy").pages.single().id
        store.writePageElements("legacy", page, listOf(note))
        assertEquals(LayerRegistry(), store.readLayers("legacy"))
        assertFalse(File(store.notebookDir("legacy"), LayerStore.FILE_NAME).exists())
        val raw = File(store.notebookDir("legacy"), "pages/$page.objects.json").readText()
        assertFalse(JSONObject(raw).getJSONArray("elements").getJSONObject(0).has("layerId"))
        assertEquals(listOf(note), store.readPageElements("legacy", page))
    }

    @Test fun pageOrderAndStyleRewriteKeepNotebookRegistryAndExistingObjects() {
        val id = "paged"
        val style = PageStyle()
        val pages = listOf(Page("p1", style), Page("p2", style))
        store.writeInfo(id, NotebookStore.Info(NotebookKind.PAGES, style, pages))
        store.writeLayers(id, registry)
        val assigned = note.withLayer("corrections")
        store.writePageElements(id, "p1", listOf(assigned))
        store.writePageElements(id, "p2", listOf(note.copy(id = "second").withLayer("corrections")))
        store.writeInfo(id, NotebookStore.Info(NotebookKind.PAGES, style.copy(density = 8), pages.reversed()))
        assertEquals(registry, store.readLayers(id))
        assertEquals(listOf(assigned), store.readPageElements(id, "p1"))
        assertEquals("corrections", store.readPageElements(id, "p2").single().layerId)
    }

    @Test fun unknownLayerDoesNotLoseObjectOrRewriteFileOnRead() {
        val id = "unknown"
        store.createNotebook(id, NotebookKind.PAGES, PageStyle())
        val p = store.readInfo(id).pages.single().id
        val assigned = note.withLayer("missing-layer")
        store.writePageElements(id, p, listOf(assigned))
        val file = File(store.notebookDir(id), "pages/$p.objects.json")
        val before = file.readBytes()
        assertEquals(listOf(note), store.readPageElements(id, p))
        assertArrayEquals(before, file.readBytes())
        // Regular out-of-editor edit saves its actual contents, mapping an absent layer to Notes.
        store.editElements(id, p, "") { objects -> objects.map { (it as TextElement).copy(text = "Edited") } }
        val saved = ElementCodec.decode(file.readText()).single() as TextElement
        assertEquals(NOTES_LAYER_ID, saved.layerId)
        assertEquals("Edited", saved.text)
    }

    @Test fun infiniteTilesAndNativeZipKeepRegistryAndAllContent() {
        val id = "canvas"
        store.createNotebook(id, NotebookKind.CANVAS, PageStyle())
        store.writeLayers(id, registry)
        val assigned = note.withLayer("corrections")
        store.writeTile(id, "-1_2", emptyList(), listOf(assigned))
        store.writeTile(id, "0_0", emptyList(), listOf(note.copy(id = "second")))
        val zip = File(base, "backup.openink")
        NotebookZip.zip(store.notebookDir(id), zip)
        NotebookZip.unzip(zip, store.notebookDir("restored"))
        assertEquals(registry, store.readLayers("restored"))
        val tiles = store.readTiles("restored")
        assertEquals(setOf("-1_2", "0_0"), tiles.keys)
        // PR1 storage reads all content, even when hidden or locked. Rendering filters are PR2/3.
        assertEquals(assigned, tiles.getValue("-1_2").elements.single())
        assertEquals(NOTES_LAYER_ID, tiles.getValue("0_0").elements.single().layerId)
    }

    @Test fun wholeNotebookZipKeepsNativeLayersAndRegionsIndependentOfVisualProjection() {
        val id = "source"
        val style = PageStyle()
        val pages = listOf(Page("p1", style), Page("p2", style))
        val layers = LayerRegistry(listOf(
            LayerDefinition(NOTES_LAYER_ID, "Notes"),
            LayerDefinition("hidden", "Draft", visible = false),
            LayerDefinition("locked", "Corrections", locked = true),
        ))
        store.writeInfo(id, NotebookStore.Info(NotebookKind.PAGES, style, pages))
        store.writeLayers(id, layers)
        store.writePageElements(id, "p1", listOf(note))
        store.writePageElements(id, "p2", listOf(note.withLayer("hidden"), note.copy(id = "locked-text").withLayer("locked")))
        val source = store.notebookDir(id)
        val separate = listOf("assets/original.pdf", "${NotebookStore.RECORDINGS}/audio.m4a")
        for (name in separate) File(source, name).apply { parentFile?.mkdirs(); writeText(name) }
        val zip = File(base, "native.openink")
        NotebookZip.zip(source, zip, "{}")
        val target = store.notebookDir("conflict-copy")
        for (name in separate) File(source, name).copyTo(File(target, name).apply { parentFile?.mkdirs() })
        java.util.zip.ZipFile(zip).use { z ->
            assertNotNull(z.getEntry(LayerStore.FILE_NAME))
            for (name in separate) assertNull("separate native assets are not in this zip", z.getEntry(name))
        }
        NotebookZip.unzip(zip, target)
        assertEquals(layers, store.readLayers("conflict-copy"))
        for (name in listOf(LayerStore.FILE_NAME, "notebook.json", "pages/p1.objects.json", "pages/p2.objects.json") + separate) {
            assertArrayEquals("unchanged native bytes: $name", File(source, name).readBytes(), File(target, name).readBytes())
        }
        assertEquals(setOf("hidden", "locked"), store.readPageElements("conflict-copy", "p2").map { it.layerId }.toSet())
        store.writeLayers("conflict-copy", LayerRegistry())
        assertEquals(layers, store.readLayers(id)) // resolving a conflict copy never changes its source
    }

    @Test fun replacingWithLegacyNativeZipDoesNotInheritPreviousLayerDefinitions() {
        val id = "layered"
        store.createNotebook(id, NotebookKind.PAGES, PageStyle())
        store.writeLayers(id, registry)
        val legacy = "legacy-remote"
        store.createNotebook(legacy, NotebookKind.PAGES, PageStyle())
        val p = store.readInfo(legacy).pages.single().id
        store.writePageElements(legacy, p, listOf(note))
        val zip = File(base, "legacy.openink")
        NotebookZip.zip(store.notebookDir(legacy), zip)
        NotebookZip.unzip(zip, store.notebookDir(id))
        assertEquals(LayerRegistry(), store.readLayers(id))
        assertFalse(File(store.notebookDir(id), LayerStore.FILE_NAME).exists())
        assertEquals(listOf(note), store.readPageElements(id, p))
    }

    @Test fun oldWriterRewritesARegionWithoutMetadataAndKeepsUntouchedRegion() {
        val id = "oldwriter"
        val style = PageStyle()
        store.writeInfo(id, NotebookStore.Info(NotebookKind.PAGES, style, listOf(Page("p1", style), Page("p2", style))))
        store.writeLayers(id, registry)
        val assigned = note.withLayer("corrections")
        store.writePageElements(id, "p1", listOf(assigned))
        store.writePageElements(id, "p2", listOf(assigned))
        // Simulates v2.27.0's known-field-only JSON rewrite, not a physical APK result.
        val file = File(store.notebookDir(id), "pages/p1.objects.json")
        val json = JSONObject(file.readText())
        json.getJSONArray("elements").getJSONObject(0).remove("layerId")
        file.writeText(json.toString())
        assertEquals(registry, store.readLayers(id))
        assertEquals(listOf(note), store.readPageElements(id, "p1"))
        assertEquals(listOf(assigned), store.readPageElements(id, "p2"))
    }
}
