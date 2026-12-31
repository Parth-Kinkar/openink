package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.PendingLayerReads
import io.github.parthkinkar.openink.folder.FolderHidden
import io.github.parthkinkar.openink.folder.FolderTree
import io.github.parthkinkar.openink.folder.NotOffered
import io.github.parthkinkar.openink.folder.NotesFolderEngine
import io.github.parthkinkar.openink.folder.NotesFolderNames
import io.github.parthkinkar.openink.folder.NotesFolderState
import io.github.parthkinkar.openink.folder.NotesSource
import io.github.parthkinkar.openink.folder.OtherTablet
import io.github.parthkinkar.openink.folder.TreeItem
import io.github.parthkinkar.openink.model.Folder
import io.github.parthkinkar.openink.model.LayerDefinition
import io.github.parthkinkar.openink.model.LayerRegistry
import io.github.parthkinkar.openink.model.NOTES_LAYER_ID
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.model.NotebookMeta
import io.github.parthkinkar.openink.model.PageTemplate
import io.github.parthkinkar.openink.storage.ElementLibrary
import io.github.parthkinkar.openink.storage.LayerStore
import io.github.parthkinkar.openink.storage.LibraryRepository
import io.github.parthkinkar.openink.storage.NotebookZip
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files

class NotesFolderTest {
    private val base = Files.createTempDirectory("notes").toFile()
    @After fun clean() { base.deleteRecursively() }

    private class DiskTree(val root: File, val canMove: Boolean = true, override val inGallery: Boolean = false) : FolderTree {
        var writes = 0
        var failAfter = Int.MAX_VALUE
        var beforeRename: ((String) -> Unit)? = null
        override val rootId: String = root.path
        override fun list(folder: String) = (File(folder).listFiles() ?: throw IOException("gone")).map { TreeItem(it.path, it.name, it.isDirectory, it.length()) }
        override fun createFolder(parent: String, name: String): String = File(parent, name).also { check(it.mkdir()) { "exists: $it" } }.path
        override fun createFile(parent: String, name: String, write: (OutputStream) -> Unit): String {
            if (writes >= failAfter) throw IOException("No space left")
            writes++
            return File(parent, name).also { check(!it.exists()); it.outputStream().use(write) }.path
        }
        override fun read(id: String) = File(id).inputStream()
        override fun rename(id: String, name: String): String { if (!canMove) throw NotOffered("rename"); beforeRename?.invoke(name); return to(id, File(File(id).parentFile, name)) }
        override fun move(id: String, from: String, to: String): String { if (!canMove) throw NotOffered("move"); return to(id, File(to, File(id).name)) }
        private fun to(id: String, target: File): String { check(!target.exists()) { "exists: $target" }; check(File(id).renameTo(target)); return target.path }
        override fun delete(id: String) { check(File(id).deleteRecursively()) }
    }

    /** Android 16's storage while it hides everything: no lists, only items asked for by name. */
    private class HiddenTree(val disk: DiskTree) : FolderTree by disk {
        override fun list(folder: String): List<TreeItem> = throw FolderHidden()
        override fun named(parent: String, name: String) = File(parent, name).takeIf { it.exists() }?.let { TreeItem(it.path, it.name, it.isDirectory, it.length()) }
    }

    /** A tablet: its library, notebook files and engine. */
    private inner class Tablet(val name: String) : NotesSource {
        val dir = File(base, name)
        var lib = LibraryRepository.State(emptyList(), emptyList())
        var open: String? = null
        var tasks = "{}"
        var time = 1_800_000_000_000L
        var pdfs = 0
        var pdfFails = false
        var afterPdf: (() -> Unit)? = null
        val projectedPdf = mutableMapOf<String, String>()
        fun layers(id: String, registry: LayerRegistry, at: Long? = null) {
            LayerStore.write(notebookDir(id), registry)
            if (at != null) lib = lib.copy(notebooks = lib.notebooks.map { if (it.id == id) it.copy(modifiedAt = at) else it })
        }
        fun add(id: String, title: String, folder: String? = null, at: Long = 1, text: String = title) {
            lib = lib.copy(notebooks = lib.notebooks.filter { it.id != id } + NotebookMeta(id, title, folder, at, at, PageTemplate.BLANK, NotebookKind.PAGES))
            File(dir, "$id/pages").mkdirs(); File(dir, "$id/notebook.json").writeText("{}"); File(dir, "$id/pages/p.ink").writeText(text)
        }
        fun asset(id: String, name: String, text: String) = File(dir, "$id/assets").run { mkdirs(); File(this, name).writeText(text) }
        fun folder(id: String, name: String, parent: String? = null) { lib = lib.copy(folders = lib.folders.filter { it.id != id } + Folder(id, name, parent, 1)) }
        fun ink(id: String) = File(dir, "$id/pages/p.ink").readText()
        fun engine(tree: FolderTree) = NotesFolderEngine(tree, this, name, "Tab $name", File(base, "tmp-$name"), { time })
        fun save(tree: FolderTree, st: NotesFolderState, full: Boolean = false) = runBlocking { engine(tree).save(st, full, {}) }

        override fun library() = lib
        override fun notebookDir(id: String) = File(dir, id)
        override suspend fun zip(id: String, to: File, about: String) = NotebookZip.zip(File(dir, id), to, about)
        override suspend fun pdf(id: String, to: File, layers: LayerRegistry): Boolean {
            pdfs++
            assertEquals(layers, LayerStore.read(notebookDir(id)))
            if (pdfFails) return false
            to.writeText(projectedPdf[id] ?: "pdf of ${ink(id)}")
            afterPdf?.invoke()
            return true
        }
        override fun writing(meta: NotebookMeta) = meta.id == open
        override fun recording(id: String) = false
        override fun extras() = mapOf("tasks.json" to tasks) + (stickers?.state?.value?.toJson()?.toString() ?: elementList).let { if (it.isEmpty()) emptyMap() else mapOf("elements.json" to it) }
        val elements = File(base, "elements-$name")
        var elementList = ""
        /** A real library instead of the files above. */
        var stickers: ElementLibrary? = null
        var elementsReady = true
        fun element(path: String, text: String) = File(elements, path).run { parentFile!!.mkdirs(); writeText(text) }
        override fun elementFiles() = stickers?.backupFiles() ?: if (!elementsReady) null else elements.walkTopDown().filter { it.isFile }.associateBy { it.relativeTo(elements).invariantSeparatorsPath }
        override fun elementTarget(path: String) = if (stickers != null) stickers!!.restoreTarget(path) else File(elements, path).takeIf { !it.exists() && "bad" !in path }
        override suspend fun unzip(zip: File, id: String) = NotebookZip.unzip(zip, File(dir, id))
        override suspend fun addFoldersAndTags(from: LibraryRepository.State) { lib = lib.copy(folders = (lib.folders + from.folders).distinctBy { it.id }) }
        override suspend fun addNotebook(meta: NotebookMeta) { lib = lib.copy(notebooks = lib.notebooks + meta) }
        override suspend fun mergeExtra(name: String, contents: String) { if (name == "elements.json") stickers?.merge(contents) ?: run { elementList = contents } else tasks = contents }
        override suspend fun discard(id: String) { if (lib.notebook(id) == null) File(dir, id).deleteRecursively() }
    }

    private fun newFolder(name: String = "picked") = DiskTree(File(base, name).apply { mkdirs() })
    private fun state() = NotesFolderState("tree", "Notes")
    private fun DiskTree.files() = root.walkTopDown().filter { it.isFile }.map { it.relativeTo(root).path }.toSortedSet()
    private val data = NotesFolderNames.DATA
    private val one = "11111111-aaaa"
    private val two = "22222222-bbbb"

    private fun filled(): Tablet = Tablet("A").apply {
        folder("f1", "Uni"); folder("f2", "Maths", "f1")
        add(one, "Algebra", "f2"); asset(one, "book.pdf", "a book"); add(two, "Shopping")
        tasks = "{\"t\":1}"
    }

    @Test fun hideDuringPdfCommitMustNotPublishOlderVisibleCopy() {
        val a = Tablet("A").apply { add(one, "Algebra", text = "private visible draft") }
        val tree = newFolder()
        val st = state()
        var hit = false
        tree.beforeRename = { name ->
            if (name == "Algebra.pdf" && !hit) {
                hit = true
                val token = PendingLayerReads.begin(one)
                a.layers(one, hiddenAndLockedRegistry, at=2)
                PendingLayerReads.saved(one, token)
            }
        }
        val waiting = a.save(tree, st)
        assertTrue("hook must execute during PDF commit", hit)
        assertTrue("Must defer obsolete generated PDF", waiting)
        assertFalse("Must remove generated stale bytes", File(tree.root, "Algebra.pdf").exists())
        assertEquals(-1L, st.notebooks.getValue(one).pdfOf)
        assertTrue(File(tree.root, "$data/notebooks/$one/notebook.openink").isFile)
        a.projectedPdf[one] = "filtered"
        tree.beforeRename = null
        assertFalse(a.save(tree, st))
        assertEquals("filtered", File(tree.root, "Algebra.pdf").readText())
    }

    @Test fun savesAndRestoresOnANewTablet() {
        for (canMove in listOf(true, false)) {
            val tree = DiskTree(File(base, "p$canMove").apply { mkdirs() }, canMove)
            val a = filled()
            a.save(tree, state())
            assertEquals(
                sortedSetOf("Uni/Maths/Algebra.pdf", "Shopping.pdf", "$data/library.json", "$data/tasks.json",
                    "$data/notebooks/$one/notebook.openink", "$data/notebooks/$one/assets/book.pdf", "$data/notebooks/$two/notebook.openink"),
                tree.files(),
            )
            val b = Tablet("B$canMove")
            val engine = b.engine(tree)
            val found = engine.look()!!
            assertEquals(2, found.missing.size); assertEquals("Tab A", found.deviceName)
            assertTrue(runBlocking { engine.restore(found, false) { _, _ -> } }.isEmpty())
            assertEquals("Algebra", b.ink(one)); assertEquals("a book", File(b.dir, "$one/assets/book.pdf").readText())
            assertEquals("f2", b.lib.notebook(one)!!.folderId); assertEquals(1, b.lib.notebook(one)!!.modifiedAt); assertEquals("{\"t\":1}", b.tasks)
            assertFalse(File(b.dir, "$one/about.json").exists())
            // The new tablet goes on in the same folder without writing the notes again, and the old one notices.
            val st = state().also { engine.adopt(it, found) }
            b.save(tree, st)
            assertEquals(0, b.pdfs)
            assertTrue(runCatching { a.save(tree, state().also { it.takeOver = false }) }.exceptionOrNull() is OtherTablet)
        }
    }

    private val hiddenAndLockedRegistry = LayerRegistry(listOf(
        LayerDefinition(NOTES_LAYER_ID, "Notes"),
        LayerDefinition("draft", "Draft", visible = false),
        LayerDefinition("corrections", "Corrections", locked = true),
    ))

    /** Actual NotesFolderEngine, real native ZIP and layer registry; a fake PDF renderer records
     * the requested snapshot and writes a marker, not Android graphics. */
    @Test fun hidingLayerSavesNativeDataAndRefreshesPdfWithoutWritingMoreInk() {
        val tree = newFolder()
        val a = Tablet("A").apply { add(one, "Algebra", text = "visible + hidden + locked native ink") }
        val st = state()
        a.save(tree, st)
        val originalInk = a.ink(one)
        a.layers(one, hiddenAndLockedRegistry, at = 2)
        a.projectedPdf[one] = "visible and locked only"
        a.open = one // newly hidden should bypass the normal open-editor PDF wait
        assertFalse(a.save(tree, st))
        assertEquals("visible and locked only", File(tree.root, "Algebra.pdf").readText())
        assertEquals(setOf("draft"), st.notebooks.getValue(one).pdfHiddenLayers)
        assertEquals(2L, st.notebooks.getValue(one).modifiedAt)
        assertEquals(st.notebooks.getValue(one), NotesFolderState.parse(st.toJson()).notebooks[one])
        // With the same hidden layer, ordinary new visible writing retains existing PDF deferral.
        a.add(one, "Algebra", at = 3, text = originalInk + " + more")
        assertTrue(a.save(tree, st))
        val b = Tablet("B")
        val engine = b.engine(tree)
        assertTrue(runBlocking { engine.restore(engine.look()!!, false) { _, _ -> } }.isEmpty())
        assertEquals(originalInk + " + more", b.ink(one))
        assertEquals(hiddenAndLockedRegistry, LayerStore.read(b.notebookDir(one)))
    }

    @Test fun staleOldPdfCannotSurviveFailureWhenLayersAreHidden() {
        val tree = newFolder()
        val a = Tablet("A").apply { add(one, "Algebra", text = "secret native ink") }
        val st = state()
        a.save(tree, st)
        val oldPdf = File(tree.root, "Algebra.pdf")
        assertEquals("pdf of secret native ink", oldPdf.readText())
        File(tree.root, "personal.pdf").writeText("my unrelated file")
        a.layers(one, hiddenAndLockedRegistry, at = 2)
        a.pdfFails = true
        assertTrue(a.save(tree, st)) // the next run must try this PDF again
        assertFalse(oldPdf.exists())
        assertTrue(File(tree.root, "$data/notebooks/$one/notebook.openink").isFile)
        assertEquals("my unrelated file", File(tree.root, "personal.pdf").readText())
        assertEquals(-1L, st.notebooks.getValue(one).pdfOf)
        val b = Tablet("B")
        val engine = b.engine(tree)
        assertTrue(runBlocking { engine.restore(engine.look()!!, false) { _, _ -> } }.isEmpty())
        assertEquals("secret native ink", b.ink(one))
        assertEquals(hiddenAndLockedRegistry, LayerStore.read(b.notebookDir(one)))
        a.pdfFails = false
        a.projectedPdf[one] = "visible and locked only"
        assertFalse(a.save(tree, st))
        assertEquals("visible and locked only", oldPdf.readText())
    }

    @Test fun failedHiddenPdfPreservesSameNameUserReplacement() {
        val tree = newFolder()
        val a = Tablet("A").apply { add(one, "Algebra", text = "secret") }
        val st = state()
        a.save(tree, st)
        val replaced = File(tree.root, "Algebra.pdf")
        replaced.writeText("user-created unrelated file")
        a.layers(one, hiddenAndLockedRegistry, at = 2)
        a.pdfFails = true
        assertTrue(a.save(tree, st))
        assertEquals("user-created unrelated file", replaced.readText())
        assertTrue(st.error?.contains("couldn't be verified") == true)
        assertEquals(-1L, st.notebooks.getValue(one).pdfOf)
        a.pdfFails = false
        a.projectedPdf[one] = "filtered"
        assertFalse(a.save(tree, st))
        assertEquals("user-created unrelated file", replaced.readText())
        assertEquals("filtered", File(tree.root, "Algebra (2).pdf").readText())
    }

    @Test fun failedHiddenPdfPreservesLegacyUnverifiedCopy() {
        val tree = newFolder()
        val a = Tablet("A").apply { add(one, "Algebra") }
        val st = state()
        a.save(tree, st)
        val legacy = NotesFolderState.parse(st.toJson().apply {
            getJSONObject("notebooks").getJSONObject(one).remove("pdfFingerprint")
        })
        assertEquals(null, legacy.notebooks.getValue(one).pdfFingerprint)
        a.layers(one, hiddenAndLockedRegistry, at = 2)
        a.pdfFails = true
        assertTrue(a.save(tree, legacy))
        assertTrue(File(tree.root, "Algebra.pdf").isFile)
        assertTrue(legacy.error?.contains("couldn't be verified") == true)
        assertTrue(File(tree.root, "$data/notebooks/$one/notebook.openink").isFile)
    }

    @Test fun legacyPdfStateRefreshesOnceEvenIfNotebookVersionDidNotChange() {
        val tree = newFolder()
        val a = Tablet("A").apply { add(one, "Algebra"); layers(one, hiddenAndLockedRegistry) }
        val st = state()
        a.save(tree, st)
        val legacy = NotesFolderState.parse(st.toJson().apply {
            getJSONObject("notebooks").getJSONObject(one).remove("pdfHiddenLayers")
        })
        assertTrue(legacy.notebooks.getValue(one).pdfHiddenLayers.isEmpty())
        val oldStamp = legacy.notebooks.getValue(one).modifiedAt
        a.projectedPdf[one] = "filtered"
        a.open = one
        val drawn = a.pdfs
        assertFalse(a.save(tree, legacy))
        assertEquals(oldStamp, legacy.notebooks.getValue(one).modifiedAt)
        assertEquals("filtered", File(tree.root, "Algebra.pdf").readText())
        assertEquals(drawn + 1, a.pdfs)
        assertFalse(a.save(tree, legacy))
        assertEquals(drawn + 1, a.pdfs)
    }

    @Test fun restoreVisibilityRefreshesOldHiddenPdfEvenWithSameStamp() {
        val tree = newFolder()
        val a = Tablet("A").apply {
            add(one, "Algebra")
            layers(one, hiddenAndLockedRegistry)
            projectedPdf[one] = "filtered"
        }
        val st = state()
        a.save(tree, st)
        a.layers(one, LayerRegistry()) // same stamp simulates older imported metadata
        a.projectedPdf[one] = "both visible"
        assertFalse(a.save(tree, st))
        assertEquals("both visible", File(tree.root, "Algebra.pdf").readText())
        assertTrue(st.notebooks.getValue(one).pdfHiddenLayers.isEmpty())
    }

    @Test fun doesNotPublishAnExportWhenANewerLayerSaveIsQueuedDuringDrawing() {
        val tree = newFolder()
        val a = Tablet("A").apply { add(one, "Algebra") }
        val st = state()
        a.save(tree, st)
        a.add(one, "Algebra", at = 2, text = "unpublished")
        var token: Long? = null
        a.afterPdf = { token = PendingLayerReads.begin(one) }
        try {
            assertTrue(a.save(tree, st))
            assertEquals("pdf of Algebra", File(tree.root, "Algebra.pdf").readText())
            assertEquals(1L, st.notebooks.getValue(one).pdfOf)
        } finally {
            PendingLayerReads.saved(one, token)
        }
        a.afterPdf = null
        a.layers(one, hiddenAndLockedRegistry, at = 3)
        a.projectedPdf[one] = "visible only"
        assertFalse(a.save(tree, st))
        assertEquals("visible only", File(tree.root, "Algebra.pdf").readText())
    }

    @Test fun conflictingLayeredNotebookRestoresAsIndependentWholeNativeCopy() {
        val tree = newFolder()
        val a = Tablet("A").apply {
            add(one, "Algebra", at = 15, text = "remote native ink")
            layers(one, hiddenAndLockedRegistry)
        }
        a.save(tree, state())
        val localRegistry = LayerRegistry(listOf(
            LayerDefinition(NOTES_LAYER_ID, "Notes"),
            LayerDefinition("local-only", "Local only", visible = false, locked = true),
        ))
        val b = Tablet("B").apply {
            add(one, "Algebra", at = 20, text = "local native ink")
            layers(one, localRegistry)
        }
        val engine = b.engine(tree)
        val found = engine.look()!!
        assertEquals(listOf(one), found.different)
        assertTrue(runBlocking { engine.restore(found, false) { _, _ -> } }.isEmpty())
        val copyId = b.lib.notebooks.single { it.id != one }.id
        assertEquals("local native ink", b.ink(one))
        assertEquals(localRegistry, LayerStore.read(b.notebookDir(one)))
        assertEquals("remote native ink", b.ink(copyId))
        assertEquals(hiddenAndLockedRegistry, LayerStore.read(b.notebookDir(copyId)))
    }

    @Test fun goesOnInTheSameFolderWhileAndroidHidesIt() {
        val tree = newFolder(); val hidden = HiddenTree(tree); val a = filled(); val st = state()
        a.save(tree, st)
        val before = tree.files()
        val writes = tree.writes
        a.save(hidden, st, full = true)
        assertEquals("nothing is written again", writes, tree.writes)
        a.add(one, "Algebra", "f2", at = 2, text = "more"); a.add("33333333-cccc", "New", "f1")
        a.save(hidden, st)
        assertEquals(before + setOf("Uni/New.pdf", "$data/notebooks/33333333-cccc/notebook.openink"), tree.files())
        assertEquals("pdf of more", File(tree.root, "Uni/Maths/Algebra.pdf").readText())
        // Deleting still puts away, and no folder is removed that might hold something else.
        File(tree.root, "Uni/Maths/mine.txt").writeText("x")
        a.lib = a.lib.copy(notebooks = a.lib.notebooks.filter { it.id != one })
        a.save(hidden, st)
        assertTrue(File(tree.root, "Uni/Maths/mine.txt").exists())
        assertFalse(File(tree.root, "$data/notebooks/$one").exists())
        a.save(tree, st)
        assertEquals(1, tree.root.walkTopDown().count { it.name.startsWith(data) })
        // On another tablet: it must not look like a folder without notes.
        assertTrue(runCatching { Tablet("B").engine(hidden).look() }.exceptionOrNull() is FolderHidden)
    }

    /** Before 2.17.1: a run that found the folder "empty" wrote everything into a new data folder. */
    private fun DiskTree.leaveCopy(name: String, edit: (File) -> Unit = {}) = File(root, name).also { File(root, data).copyRecursively(it); edit(it) }

    @Test fun refreshesTheFolderAfterTheFault() {
        val tree = newFolder(); val a = filled(); val st = state()
        a.save(tree, st)
        // An edit went into a copy: it counts as saved, but the folder in use has the old version.
        a.add(one, "Algebra", "f2", at = 5, text = "newest")
        st.notebooks[one] = st.notebooks.getValue(one).copy(modifiedAt = 5, pdfOf = 5)
        a.save(tree, st, full = true)
        assertEquals("pdf of Algebra", File(tree.root, "Uni/Maths/Algebra.pdf").readText())
        val old = NotesFolderState.parse(st.toJson().apply { remove("refresh"); remove("copies") })
        assertTrue(old.refresh); assertEquals(-1, old.copies)
        a.save(tree, old)
        assertEquals("pdf of newest", File(tree.root, "Uni/Maths/Algebra.pdf").readText())
        val b = Tablet("B"); val engine = b.engine(tree)
        runBlocking { engine.restore(engine.look()!!, false) { _, _ -> } }
        assertEquals("newest", b.ink(one))
        assertFalse(NotesFolderState.parse(old.toJson()).refresh)
        val writes = tree.writes
        a.save(tree, old)
        assertEquals("only once", writes, tree.writes)
    }

    @Test fun removesOnlyItsOwnOldCopies() {
        val tree = newFolder(); val a = filled(); val st = state()
        a.save(tree, st)
        assertEquals(0, st.copies)
        tree.leaveCopy("$data (1)")
        tree.leaveCopy("$data (2)") { File(it, "library.json").delete() } // cut off
        tree.leaveCopy("$data (3)") { File(it, "notebooks/99999999-dddd").mkdirs() } // has one deleted since
        File(tree.root, "Openink").mkdirs(); tree.leaveCopy("Openink/$data")
        val keep = listOf(
            tree.leaveCopy("$data (4)") { File(it, "library.json").run { writeText(readText().replace("\"device\":\"A\"", "\"device\":\"Z\"")) } }, // another tablet's
            tree.leaveCopy("$data (5)") { File(it, "mine.txt").writeText("x") },
            tree.leaveCopy("$data (6)") { File(it, "library.json").delete(); File(it, "notebooks/99999999-eeee").mkdirs() }, // nobody knows whose
            tree.leaveCopy("$data (old)"),
        )
        val before = File(tree.root, data).walkTopDown().filter { it.isFile }.associate { it.path to it.readText() }
        a.save(tree, st, full = true)
        assertEquals(4, st.copies)
        assertTrue("hidden: nobody knows", runCatching { a.engine(HiddenTree(tree)).oldCopies() }.exceptionOrNull() is FolderHidden)
        val engine = a.engine(tree)
        val copies = engine.oldCopies()!!
        assertEquals(4, copies.count); assertEquals(1, copies.onlyThere); assertTrue(engine.sizeOf(copies) > 0)
        engine.remove(copies) {}
        assertTrue(keep.all { it.exists() })
        for (gone in listOf("$data (1)", "$data (2)", "$data (3)", "Openink")) assertFalse(gone, File(tree.root, gone).exists())
        assertEquals(before, File(tree.root, data).walkTopDown().filter { it.isFile }.associate { it.path to it.readText() })
        assertTrue(File(tree.root, "Uni/Maths/Algebra.pdf").exists())
        a.save(tree, st, full = true)
        assertEquals(0, st.copies)
    }

    @Test fun startsNothingInAFolderAndroidHides() {
        val tree = newFolder(); File(tree.root, "someone's.txt").writeText("x")
        assertTrue(runCatching { filled().save(HiddenTree(tree), state()) }.exceptionOrNull() is FolderHidden)
        assertTrue(runCatching { Tablet("B").engine(HiddenTree(tree)).look() }.exceptionOrNull() is FolderHidden)
        assertEquals(sortedSetOf("someone's.txt"), tree.files())
    }

    @Test fun onlyWritesWhatChanged() {
        val tree = newFolder(); val a = filled(); val st = state()
        a.save(tree, st)
        var before = tree.writes
        a.save(tree, NotesFolderState.parse(JSONObject(st.toJson().toString())))
        assertEquals(before, tree.writes)
        a.add(two, "Shopping", at = 5, text = "milk")
        before = tree.writes
        a.save(tree, st)
        assertEquals(3, tree.writes - before) // notebook, PDF copy, library
        // Something was deleted by hand: a full check brings it back.
        File(tree.root, "$data/notebooks/$one/assets/book.pdf").delete()
        a.save(tree, st, full = true)
        assertTrue("$data/notebooks/$one/assets/book.pdf" in tree.files())
        // A deleted picture or recording goes from the folder too.
        File(a.dir, "$one/assets/book.pdf").delete()
        a.save(tree, st)
        assertFalse("$data/notebooks/$one/assets/book.pdf" in tree.files())
    }

    @Test fun pdfCopiesFollowTheLibrary() {
        val tree = newFolder(); val a = filled(); val st = state()
        a.save(tree, st)
        val drawn = a.pdfs
        a.folder("f1", "School")
        a.lib = a.lib.copy(notebooks = a.lib.notebooks.map { if (it.id == two) it.copy(title = "To: buy?") else it })
        a.save(tree, st)
        assertEquals(drawn, a.pdfs) // moved, not drawn again
        assertTrue(tree.files().containsAll(listOf("School/Maths/Algebra.pdf", "To_ buy_.pdf")))
        assertFalse(File(tree.root, "Uni").exists())
        // While it's being written in, the PDF copy waits; the notes themselves don't.
        a.open = two; a.add(two, "To: buy?", at = 9, text = "eggs")
        assertTrue(a.save(tree, st))
        assertEquals("pdf of Shopping", File(tree.root, "To_ buy_.pdf").readText())
        assertEquals(9L, st.notebooks[two]!!.modifiedAt)
        a.open = null
        assertFalse(a.save(tree, st))
        assertEquals("pdf of eggs", File(tree.root, "To_ buy_.pdf").readText())
        st.pdfCopies = false
        a.save(tree, st)
        assertTrue(tree.files().all { it.startsWith(data) }); assertFalse(File(tree.root, "School").exists())
        st.pdfCopies = true
        a.save(tree, st)
        assertTrue("School/Maths/Algebra.pdf" in tree.files())
    }

    @Test fun picturesStayOutOfTheGallery() {
        val a = filled().apply { asset(two, "cat.jpg", "a cat") }
        val st = state()
        // A folder from before: its pictures are in the gallery.
        a.save(newFolder(), st)
        val tree = DiskTree(File(base, "picked"), inGallery = true)
        val marks = { tree.files().filter { it.endsWith(".nomedia") }.map { File(it).parentFile!!.invariantSeparatorsPath } }
        assertEquals(emptyList<String>(), marks())
        a.save(tree, st)
        assertEquals("not the PDF copies", listOf(data), marks())
        val writes = tree.writes
        a.save(tree, st)
        assertEquals("only once", listOf(data), marks())
        assertTrue("and nothing else for it", tree.writes - writes <= 1)
        // Deleted notebooks take their pictures along, until the folder goes.
        a.lib = a.lib.copy(notebooks = a.lib.notebooks.filter { it.id != two })
        a.save(tree, st)
        assertEquals(setOf(data, NotesFolderNames.DELETED), marks().toSet())
        assertEquals(1, runBlocking { a.engine(tree).deleted() }.size)
        a.time += 40 * 86_400_000L
        a.save(tree, st)
        assertFalse(File(tree.root, NotesFolderNames.DELETED).exists())
        assertEquals(listOf(data), marks())
    }

    @Test fun notesAreSavedWhereTheMarkIsRefused() {
        val disk = DiskTree(File(base, "picked").apply { mkdirs() }, inGallery = true)
        val picky = object : FolderTree by disk {
            override fun createFile(parent: String, name: String, write: (OutputStream) -> Unit) = if (name == ".nomedia") throw IOException("refused") else disk.createFile(parent, name, write)
        }
        val st = state()
        filled().save(picky, st)
        assertEquals(null, st.error)
        assertTrue(st.lastSaved > 0 && disk.files().any { it.endsWith("notebook.openink") })
    }

    @Test fun deletedNotebooksStayThirtyDays() {
        val tree = newFolder(); val a = filled(); val st = state()
        a.save(tree, st)
        a.lib = a.lib.copy(notebooks = a.lib.notebooks.filter { it.id != one })
        File(a.dir, one).deleteRecursively()
        a.save(tree, st)
        assertTrue(tree.files().any { it.startsWith("Deleted/") && it.endsWith("Algebra/Algebra.pdf") })
        assertFalse(File(tree.root, "Uni").exists())
        // Undone.
        val e = a.engine(tree)
        runBlocking { e.undelete(e.deleted().single()) }
        assertEquals("Algebra", a.ink(one)); assertEquals("a book", File(a.dir, "$one/assets/book.pdf").readText())
        a.save(tree, st)
        assertTrue("Uni/Maths/Algebra.pdf" in tree.files()); assertFalse(File(tree.root, "Deleted").exists())
        // Deleted again, and 30 days on. Other things in there aren't ours to remove.
        a.lib = a.lib.copy(notebooks = a.lib.notebooks.filter { it.id != one })
        a.save(tree, st)
        File(tree.root, "Deleted/2001-01-01 mine").apply { mkdirs(); File(this, "x").writeText("x") }
        a.time += 30 * 86_400_000L
        a.save(tree, st)
        assertEquals(1, a.engine(tree).deleted().size)
        a.time += 86_400_000L
        a.save(tree, st)
        assertEquals(listOf("2001-01-01 mine"), File(tree.root, "Deleted").list()!!.toList())
    }

    @Test fun leavesOtherFilesAlone() {
        val tree = newFolder()
        File(tree.root, "Shopping.pdf").writeText("mine")
        val a = filled()
        a.save(tree, state())
        assertEquals("mine", File(tree.root, "Shopping.pdf").readText())
        assertTrue("Openink/Shopping.pdf" in tree.files())
        // Later, something of the user's under a name Openink wants.
        File(tree.root, "Openink/New.pdf").writeText("mine too")
        a.add("33333333-cccc", "New")
        val st = state().also { s -> a.engine(tree).let { it.adopt(s, it.look()!!) } }
        a.save(tree, st)
        assertEquals("mine too", File(tree.root, "Openink/New.pdf").readText())
        assertTrue("Openink/New (2).pdf" in tree.files())
        // Syncthing's hidden marker doesn't make a folder "used".
        val sync = newFolder("sync").also { File(it.root, ".stfolder").mkdir() }
        a.save(sync, state())
        assertTrue("Shopping.pdf" in sync.files())
    }

    @Test fun halfCopiedAndDamagedNotebooks() {
        val tree = newFolder(); filled().save(tree, state())
        File(tree.root, "$data/notebooks/$one/assets/book.pdf").delete()
        File(tree.root, "$data/notebooks/$two/notebook.openink").let { it.writeBytes(it.readBytes().copyOf(60)) }
        val b = Tablet("B"); val e = b.engine(tree); val found = e.look()!!
        val failed = runBlocking { e.restore(found, false) { _, _ -> } }
        assertEquals(setOf("Algebra", "Shopping"), failed.map { it.title }.toSet())
        assertTrue(b.lib.notebooks.isEmpty()); assertTrue(b.dir.list().isNullOrEmpty())
        assertEquals(listOf("Shopping"), runBlocking { e.restore(found, true) { _, _ -> } }.map { it.title })
        assertEquals("Algebra", b.ink(one))
        // Going on with this folder leaves the unreadable one where it is.
        b.save(tree, state().also { e.adopt(it, found) })
        assertTrue("$data/notebooks/$two/notebook.openink" in tree.files())
        // Without library.json the notebooks still tell their own names and folders.
        File(tree.root, "$data/library.json").writeText("{ half")
        val c = Tablet("C"); val ce = c.engine(tree)
        runBlocking { ce.restore(ce.look()!!, true) { _, _ -> } }
        assertEquals("Algebra", c.lib.notebook(one)!!.title); assertEquals("Maths", c.lib.folder(c.lib.notebook(one)!!.folderId)!!.name)
    }

    @Test fun twoTabletsWithTheSameNotebook() {
        val tree = newFolder(); val a = filled(); a.save(tree, state())
        val b = Tablet("B"); b.add(one, "Algebra", at = 7, text = "other notes")
        val e = b.engine(tree); val found = e.look()!!
        assertEquals(listOf(one), found.different); assertEquals(listOf(two), found.missing)
        runBlocking { e.restore(found, false) { _, _ -> } }
        assertEquals("other notes", b.ink(one))
        assertEquals("Algebra", b.ink(b.lib.notebooks.single { it.title == "Algebra (from folder)" }.id))
        // Leaving them out keeps the folder's versions in "Deleted" instead of overwriting them.
        val tree2 = newFolder("second"); a.save(tree2, state())
        val d = Tablet("D"); d.add(one, "Algebra", at = 7, text = "mine")
        val de = d.engine(tree2); val f2 = de.look()!!; val st = state()
        de.setAside(st, f2, f2.missing + f2.different); de.adopt(st, f2, f2.missing + f2.different)
        d.save(tree2, st)
        assertEquals(setOf("Algebra", "Shopping"), d.engine(tree2).deleted().map { it.title }.toSet())
        assertEquals("pdf of mine", File(tree2.root, "Algebra.pdf").readText())
        // This tablet's own older copies aren't "different": its notes just go on.
        a.add(two, "Shopping", at = 50, text = "newer")
        assertEquals(0, newFolder("third").let { t -> a.save(t, state()); a.add(two, "Shopping", at = 60, text = "x"); a.engine(t).look()!!.news })
    }

    @Test fun aRunThatFailsLeavesTheOldFiles() {
        val tree = newFolder(); val a = filled(); val st = state()
        a.save(tree, st)
        val old = File(tree.root, "$data/notebooks/$two/notebook.openink").readBytes()
        a.add(two, "Shopping", at = 5, text = "milk")
        tree.failAfter = tree.writes
        assertTrue(runCatching { a.save(tree, st) }.exceptionOrNull() is IOException)
        assertTrue(old.contentEquals(File(tree.root, "$data/notebooks/$two/notebook.openink").readBytes()))
        tree.failAfter = Int.MAX_VALUE
        a.save(tree, st)
        assertEquals("pdf of milk", File(tree.root, "Shopping.pdf").readText())
        assertTrue(tree.files().none { it.endsWith(".part") })
    }

    @Test fun theElementsLibraryIsBackedUp() {
        val tree = newFolder()
        fun there() = File(tree.root, "$data/elements").walkTopDown().filter { it.isFile }.map { it.relativeTo(File(tree.root, "$data/elements")).invariantSeparatorsPath }.toSortedSet()
        val a = filled(); val st = state()
        a.save(tree, st)
        assertFalse("nothing without elements", File(tree.root, "$data/elements").exists())
        a.element("assets/one.png", "1"); a.element("groups/g/ink", "ink"); a.element("groups/g/notes/n.ink", "n"); a.element("groups/bad/ink", "x"); a.elementList = "{\"e\":1}"
        a.save(tree, st)
        assertEquals(sortedSetOf("assets/one.png", "groups/g/ink", "groups/g/notes/n.ink", "groups/bad/ink"), there())
        val writes = tree.writes
        a.save(tree, st)
        assertEquals("nothing twice", writes, tree.writes)

        val b = Tablet("B")
        val found = b.engine(tree).look()!!
        runBlocking { b.engine(tree).restore(found, false) { _, _ -> } }
        assertEquals("{\"e\":1}", b.elementList)
        assertEquals("only what the app wants", setOf("assets/one.png", "groups/g/ink", "groups/g/notes/n.ink"), b.elementFiles()!!.keys)
        assertEquals("n", File(b.elements, "groups/g/notes/n.ink").readText())

        File(a.elements, "groups/g").deleteRecursively()
        a.elementsReady = false
        a.save(tree, st, full = true)
        assertEquals("a list that can't be read clears nothing", 4, there().size)
        a.elementsReady = true
        a.save(tree, st)
        assertEquals(sortedSetOf("assets/one.png", "groups/bad/ink"), there())
    }

    @Test fun connectingKeepsTheStickersOfAnotherTablet() {
        val tree = newFolder()
        fun library(of: String) = ElementLibrary(File(base, "stickers-$of")).apply { load() }
        fun Tablet.sticker(n: Int, pack: String) = stickers!!.addImage(byteArrayOf(n.toByte()), "png", 4, 4, "s$n", stickers!!.addPack(pack).id)
        val a = filled().apply { stickers = library("A") }
        a.sticker(1, "Mine"); a.sticker(2, "Exam")
        a.save(tree, state())
        // Connected without a restore: the notes came another way, or were left out.
        val b = Tablet("B").apply { stickers = library("B") }
        b.sticker(3, "New")
        val st = state()
        tree.failAfter = tree.writes
        assertTrue(runCatching { b.save(tree, st) }.isFailure)
        tree.failAfter = Int.MAX_VALUE
        b.save(tree, st)
        assertEquals(setOf("s1", "s2", "s3"), b.stickers!!.state.value.items.map { it.name }.toSet())
        assertEquals(3, File(tree.root, "$data/elements/assets").list()!!.size)
        // From then on it's this tablet's: what's deleted here goes there too, also after a refresh.
        b.stickers!!.let { l -> l.delete(l.state.value.items.first { it.name == "s1" }.id) }
        st.refresh = true
        b.save(tree, NotesFolderState.parse(st.toJson()))
        assertEquals(2, b.stickers!!.state.value.items.size); assertEquals(2, File(tree.root, "$data/elements/assets").list()!!.size)
        // An empty library gets it back whole.
        val c = Tablet("C").apply { stickers = library("C") }
        c.save(tree, state())
        assertEquals(setOf("s2", "s3"), c.stickers!!.state.value.items.map { it.name }.toSet())
        assertEquals(2, File(tree.root, "$data/elements/assets").list()!!.size)
    }

    @Test fun names() {
        val lib = Tablet("N").apply {
            folder("a", "Deleted"); folder("b", "Uni"); folder("c", "uni"); folder("d", "loop", "e"); folder("e", "loop2", "d")
            add("n1", "Same"); add("n2", "same"); add("n3", " ..a/b:c.. ", "b"); add("n4", "", "c"); add("n5", "Lost", "d"); add("n6", "x", "a")
        }.lib
        val p = NotesFolderNames.plan(lib)
        assertEquals(listOf("Same.pdf"), p["n1"]); assertEquals(listOf("same (2).pdf"), p["n2"])
        assertEquals(listOf("Uni", "a_b_c.pdf"), p["n3"]); assertEquals(listOf("uni (2)", "Notebook.pdf"), p["n4"])
        assertEquals(listOf("Lost n5.pdf"), p["n5"]); assertEquals(listOf("Deleted (2)", "x.pdf"), p["n6"])
    }
}
