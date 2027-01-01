package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.export.PdfLinkPlaces
import io.github.parthkinkar.openink.model.LinkMarkElement
import io.github.parthkinkar.openink.model.LinkTarget
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.model.Page
import io.github.parthkinkar.openink.model.PageStyle
import io.github.parthkinkar.openink.model.PaperSize
import io.github.parthkinkar.openink.model.leadingTo
import io.github.parthkinkar.openink.model.resolvePageTargetY
import io.github.parthkinkar.openink.model.target
import io.github.parthkinkar.openink.storage.ElementCodec
import io.github.parthkinkar.openink.storage.NotebookStore
import io.github.parthkinkar.openink.storage.NotebookZip
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class PageOffsetLinksTest {
    private val mark = LinkMarkElement("mark", 40f, 40f, 20f, 20f, 0f, "book", "p", 14f, targetY = 200f)
    private val style = PageStyle(size = PaperSize.CUSTOM, customWidth = 595f, customHeight = 950f)

    @Test fun oldAndNewLinksFollowSignedPageOffsetWithoutRewriting() {
        val old = mark.target("elsewhere") as LinkTarget.Notebook
        assertEquals(0f, old.spot!!.pageTopOffset, 0f)
        assertEquals(300f, resolvePageTargetY(200f, 100f, 0f), 0f)
        val createdAfterGrowth = mark.copy(targetY = 300f, targetPageTopOffset = 100f)
        val captured = createdAfterGrowth.target("book") as LinkTarget.InternalPage
        assertEquals(100f, captured.spot!!.pageTopOffset, 0f)
        assertEquals(300f, resolvePageTargetY(300f, 100f, 100f), 0f)
        // Undo, further shrink, redo, and another growth all use the same pair of saved numbers.
        assertEquals(200f, resolvePageTargetY(300f, 0f, 100f), 0f)
        assertEquals(150f, resolvePageTargetY(300f, -50f, 100f), 0f)
        assertEquals(300f, resolvePageTargetY(300f, 100f, 100f), 0f)
        assertEquals(340f, resolvePageTargetY(300f, 140f, 100f), 0f)
        assertEquals(300f, createdAfterGrowth.targetY!!, 0f)
        assertEquals(200f, resolvePageTargetY(200f, Float.MAX_VALUE, Float.MAX_VALUE), 0f)
    }

    @Test fun linkCreationRetargetAndCodecPreserveOnlyPageSpotOrigins() {
        val to = LinkTarget.Notebook("another", "page2", LinkTarget.Spot(175f, pageTopOffset = -30f))
        val linked = mark.leadingTo(to, "book")
        assertEquals(to, linked.target("book"))
        assertEquals(-30f, linked.targetPageTopOffset, 0f)
        val encoded = ElementCodec.encode(listOf(linked))
        assertEquals(-30.0, JSONObject(encoded).getJSONArray("elements").getJSONObject(0).getDouble("targetPageTopOffset"), 0.0)
        assertEquals(linked, ElementCodec.decode(encoded).single())
        val wholePage = linked.leadingTo(LinkTarget.InternalPage("p"), "book")
        assertNull(wholePage.targetY)
        assertEquals(0f, wholePage.targetPageTopOffset, 0f)
        val canvas = linked.leadingTo(LinkTarget.InternalPage(null, LinkTarget.Spot(17f, 9f, 2f, 80f)), "book")
        assertEquals(LinkTarget.InternalPage(null, LinkTarget.Spot(17f, 9f, 2f)), canvas.target("book"))
        assertEquals(0f, canvas.targetPageTopOffset, 0f)
        val web = linked.leadingTo(LinkTarget.ExternalUrl("https://example.com"), "book")
        assertEquals(0f, web.targetPageTopOffset, 0f)
        assertEquals(LinkTarget.ExternalUrl("https://example.com"), web.target("book"))
        assertFalse(JSONObject(ElementCodec.encode(listOf(mark))).getJSONArray("elements").getJSONObject(0).has("targetPageTopOffset"))
        assertEquals(mark, ElementCodec.decode(ElementCodec.encode(listOf(mark))).single())
    }

    @Test fun pdfUsesIdenticalPageResolutionAndClampsBeforeSheetScale() {
        val page = Page("p", style, topOffset = 100f)
        val later = mark.copy(targetY = 300f, targetPageTopOffset = 100f)
        assertEquals(300f, PdfLinkPlaces.destinationY(mark, page), 0f)
        assertEquals(300f, PdfLinkPlaces.destinationY(later, page), 0f)
        assertEquals(200f, PdfLinkPlaces.destinationY(later, page.copy(topOffset = 0f)), 0f)
        assertEquals(150f, PdfLinkPlaces.destinationY(later, page, 0.5f), 0f)
        assertEquals(0f, PdfLinkPlaces.destinationY(mark.copy(targetY = 10f), page.copy(topOffset = -100f)), 0f)
        assertEquals(style.height * 0.5f, PdfLinkPlaces.destinationY(mark.copy(targetY = 1000f), page, 0.5f), 0f)
        assertEquals(0f, PdfLinkPlaces.destinationY(mark.copy(targetY = null), page), 0f)
    }

    @Test fun offsetMetadataSurvivesNativeReopenAndBackupWithoutTouchingOtherNotebook() {
        val root = kotlin.io.path.createTempDirectory("page-offset-link").toFile()
        try {
            val store = NotebookStore(root)
            val source = Page("s", style)
            val original = Page("p", style)
            fun info(page: Page) = NotebookStore.Info(NotebookKind.PAGES, page.style, listOf(page))
            store.writeInfo("book", info(original))
            store.writeInfo("source", info(source))
            store.writePageElements("source", "s", listOf(mark))
            val sourceFile = File(store.notebookDir("source"), "pages/s.objects.json")
            val originalBytes = sourceFile.readBytes()
            val moved = original.copy(style = style.copy(customHeight = 1050f), topOffset = 100f)
            store.writeInfo("book", info(moved))
            assertArrayEquals(originalBytes, sourceFile.readBytes())
            assertEquals(moved, NotebookStore(root).readInfo("book").pages.single())
            val zip = File(root, "offset.openink")
            NotebookZip.zip(store.notebookDir("book"), zip)
            NotebookZip.unzip(zip, store.notebookDir("restored"))
            assertEquals(moved, NotebookStore(root).readInfo("restored").pages.single())
            val metadata = File(store.notebookDir("book"), "notebook.json")
            assertEquals(100.0, JSONObject(metadata.readText()).getJSONArray("pages").getJSONObject(0).getDouble("topOffset"), 0.0)
            // Simulate persistence of Undo and Redo snapshots, not Android editor history.
            for (page in listOf(original, moved, original.copy(topOffset = -20f))) {
                store.writeInfo("book", info(page))
                assertEquals(page, NotebookStore(root).readInfo("book").pages.single())
                assertArrayEquals(originalBytes, sourceFile.readBytes())
            }
            store.writeInfo("book", info(original))
            assertFalse(JSONObject(metadata.readText()).getJSONArray("pages").getJSONObject(0).has("topOffset"))
        } finally { root.deleteRecursively() }
    }
}
