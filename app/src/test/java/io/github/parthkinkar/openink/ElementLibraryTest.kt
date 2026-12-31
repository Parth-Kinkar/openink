package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.model.ImageElement
import io.github.parthkinkar.openink.model.LinkBox
import io.github.parthkinkar.openink.model.LinkMarkElement
import io.github.parthkinkar.openink.model.PassageLink
import io.github.parthkinkar.openink.model.NOTES_LAYER_ID
import io.github.parthkinkar.openink.model.ShapeElement
import io.github.parthkinkar.openink.model.ShapeKind
import io.github.parthkinkar.openink.model.StickyElement
import io.github.parthkinkar.openink.model.TableElement
import io.github.parthkinkar.openink.model.TaskMarkElement
import io.github.parthkinkar.openink.model.TextElement
import io.github.parthkinkar.openink.storage.BuiltInElements
import io.github.parthkinkar.openink.storage.ElementCodec
import io.github.parthkinkar.openink.storage.ElementLibrary
import io.github.parthkinkar.openink.storage.LibraryClean
import io.github.parthkinkar.openink.storage.LibraryIndex
import io.github.parthkinkar.openink.storage.LibraryItem
import io.github.parthkinkar.openink.storage.LibraryKind
import io.github.parthkinkar.openink.storage.LibraryPlacing
import io.github.parthkinkar.openink.storage.SvgImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** The elements library on disk. Strokes need Android, so groups here hold objects and an empty ink file. */
class ElementLibraryTest {
    private lateinit var base: File
    private var time = 1_000L

    @Before fun start() { base = File.createTempFile("elements", "").apply { delete(); mkdirs() } }
    @After fun end() { base.deleteRecursively() }

    private fun library(name: String = "a") = ElementLibrary(File(base, name)) { ++time }.apply { load() }
    private fun shape(id: String = "s") = ShapeElement(id, 20f, 10f, 40f, 20f, 0f, ShapeKind.STAR, 1, 1f, null)
    private fun ElementLibrary.group(pack: String, name: String = "Group", tags: List<String> = emptyList(), vararg elements: io.github.parthkinkar.openink.model.Element = arrayOf(shape()), from: File? = null) =
        addSelection(emptyList(), elements.toList(), from, 40f, 20f, name, pack, tags) { it.write(7) }
    private fun files(name: String = "a") = File(base, name).walkTopDown().filter { it.isFile }.map { it.relativeTo(File(base, name)).invariantSeparatorsPath }.toSet()

    @Test fun keepsEverythingOverARestart() {
        val a = library()
        val pack = a.addPack("Biology")
        val sticker = a.addImage(byteArrayOf(1, 2, 3), "png", 200, 100, "Cell", pack.id, listOf("exam"))
        val group = a.group(pack.id, "Diagram", listOf("cells"))!!
        a.setFavourite(sticker.id, true); a.markUsed(sticker.id); a.markUsed(sticker.id)
        a.setFavourite(BuiltInElements.items.first().id, true)
        val b = library()
        assertEquals(a.state.value.items, b.state.value.items)
        assertEquals(a.state.value.packs, b.state.value.packs)
        assertEquals(2, b.state.value.item(sticker.id)!!.use.count)
        assertEquals("two pixels are a point", 100f, b.state.value.item(sticker.id)!!.width, 0f)
        assertEquals(setOf(sticker.id, BuiltInElements.items.first().id), b.state.value.shown(LibraryIndex.FAVOURITES).map { it.id }.toSet())
        assertEquals(listOf(shape()), b.read(group.id)!!.elements)
        assertEquals(sticker.files.single(), (b.read(sticker.id)!!.elements.single() as ImageElement).asset)
    }

    private fun copy(id: String, at: Long, recent: Boolean = true) = io.github.parthkinkar.openink.storage.ClipEntry(id, at, "Ink", 30f, 20f, recent)

    @Test fun copiesAreRecentForAFewDays() {
        val a = library()
        val pack = a.addPack("Biology")
        val saved = a.group(pack.id, "Diagram")!! // at 1002
        val day = 24 * 60 * 60 * 1000L
        fun recent(now: Long, vararg copies: io.github.parthkinkar.openink.storage.ClipEntry) = a.state.value.recent(copies.map { it.asItem() }, now)
        val old = copy("old", 500L); val new = copy("new", 2_000L)
        assertEquals("newest first", listOf("copy:new", saved.id, "copy:old"), recent(3_000L, new, old).map { it.id })
        assertEquals(listOf(true, false, true), recent(3_000L, new, old).map { it.copied })
        assertEquals("two days later", 3, recent(2 * day, new, old).size)
        assertEquals("copies go, what was saved stays", listOf(saved.id), recent(4 * day, new, old).map { it.id })
        a.markUsed(saved.id); a.markUsed(saved.id)
        assertTrue("copies aren't in the library itself", a.state.value.all.none { it.copied })
    }

    @Test fun copiesTakenOffRecentStayInTheClipboard() {
        val dir = File(base, "clipboard").apply { mkdirs() }
        for (id in listOf("a", "b")) File(dir, id).mkdirs()
        File(dir, "index.json").writeText("""{"entries":[{"id":"a","time":5,"label":"Ink","w":1,"h":1},{"id":"b","time":4,"label":"Text box","w":1,"h":1}]}""")
        fun read() = io.github.parthkinkar.openink.storage.ClipboardHistory(dir).apply { load() }
        assertEquals("saved by an older version", listOf(true, true), read().entries.value.map { it.recent })
        read().leaveRecent("a")
        assertEquals(listOf("a" to false, "b" to true), read().entries.value.map { it.id to it.recent })
    }

    @Test fun morethanTheClipboardHoldsIsKept() {
        val a = library()
        val pack = a.addPack("Many")
        repeat(60) { a.group(pack.id, "n$it") }
        assertEquals(60, library().state.value.shown(pack.id).size)
    }

    @Test fun findsByNameTagAndPack() {
        val a = library()
        val bio = a.addPack("Biology"); val maths = a.addPack("Maths")
        a.group(bio.id, "Plant cell", listOf("exam", "leaf")); a.group(maths.id, "Unit circle", listOf("exam"))
        val s = a.state.value
        fun names(q: String) = s.shown(LibraryIndex.RECENT, q).filter { !it.builtIn }.map { it.name }.toSet()
        assertEquals(setOf("Plant cell"), names("PLA"))
        assertEquals(setOf("Plant cell", "Unit circle"), names("exam"))
        assertEquals(setOf("Unit circle"), names("exam maths"))
        assertEquals(emptySet<String>(), names("ell"))
        assertTrue("the app's own are found too", s.shown("nowhere", "warning").any { it.builtIn })
        assertEquals(listOf("exam", "cell biology"), LibraryIndex.tagsOf(" Exam, #cell biology;exam,,"))
    }

    @Test fun recentIsWhatWasUsedLast() {
        val a = library()
        val p = a.addPack("P").id
        val one = a.group(p, "one")!!; val two = a.group(p, "two")!!
        val own = BuiltInElements.items[3].id
        a.markUsed(own); a.markUsed(one.id)
        assertEquals(listOf(one.id, own, two.id), a.state.value.shown(LibraryIndex.RECENT).map { it.id })
    }

    @Test fun bigPicturesComeInAsSymbols() {
        val a = library()
        val p = a.addPack("P").id
        fun size(n: Int, w: Int, h: Int) = a.addImage(byteArrayOf(n.toByte()), "png", w, h, "s$n", p).let { it.width to it.height }
        assertEquals(100f to 50f, size(1, 200, 100))
        assertEquals("an SVG is read 1024 pixels wide", 160f to 80f, size(2, 1024, 512))
        assertEquals(80f to 160f, size(3, 800, 1600))
    }

    @Test fun samePictureIsStoredOnce() {
        val a = library()
        val p = a.addPack("P").id; val q = a.addPack("Q").id
        val bytes = ByteArray(5000) { it.toByte() }
        val one = a.addImage(bytes, "png", 10, 10, "one", p)
        assertEquals("the same pack has it already", one, a.addImage(bytes, "png", 10, 10, "again", p))
        val other = a.addImage(bytes, "png", 10, 10, "other", q)
        val notebook = File(base, "book").apply { mkdirs() }
        File(notebook, "pic.png").writeBytes(bytes)
        val group = a.group(p, "with it", emptyList(), shape(), ImageElement("i", 5f, 5f, 10f, 10f, 0f, "pic.png"), from = notebook)!!
        assertEquals(one.files, other.files); assertEquals(one.files, group.files)
        assertEquals(1, File(base, "a/assets").listFiles()!!.size)
        a.delete(one.id); a.delete(other.id)
        assertEquals("still used by the group", 1, File(base, "a/assets").listFiles()!!.size)
        a.delete(group.id)
        assertEquals(setOf("library.json"), files())
    }

    @Test fun aPictureAloneIsASticker() {
        val a = library()
        val p = a.addPack("P").id
        val book = File(base, "book").apply { mkdirs() }; File(book, "x.png").writeBytes(byteArrayOf(9))
        val pic = ImageElement("i", 20f, 10f, 40f, 20f, 0f, "x.png")
        assertEquals(LibraryKind.IMAGE, a.group(p, "plain", emptyList(), pic, from = book)!!.kind)
        assertEquals("its look would be lost", LibraryKind.GROUP, a.group(p, "faded", emptyList(), pic.copy(opacity = 0.5f), from = book)!!.kind)
        assertNull("its picture is gone", a.group(p, "gone", emptyList(), pic.copy(asset = "y.png"), from = book))
    }

    @Test fun reusableSelectionsForgetNotebookLayersWithoutChangingTheirSourceObjects() {
        val a = library()
        val p = a.addPack("P").id
        val book = File(base, "book").apply { mkdirs() }
        File(book, "x.png").writeBytes(byteArrayOf(9))
        val pic = ImageElement("i", 20f, 10f, 40f, 20f, 0f, "x.png", layerId = "draft")
        val correction = shape().withLayer("corrections")
        val sticker = a.group(p, "plain", emptyList(), pic, from = book)!!
        assertEquals(LibraryKind.IMAGE, sticker.kind)
        val group = a.group(p, "mixed", emptyList(), correction, pic.copy(opacity = 0.5f), from = book)!!
        assertEquals(LibraryKind.GROUP, group.kind)
        val b = library()
        assertEquals(NOTES_LAYER_ID, b.read(sticker.id)!!.elements.single().layerId)
        val saved = b.read(group.id)!!.elements
        assertEquals(listOf(NOTES_LAYER_ID, NOTES_LAYER_ID), saved.map { it.layerId })
        assertEquals(0.5f, (saved[1] as ImageElement).opacity, 0f)
        assertEquals("draft", pic.layerId)
        assertEquals("corrections", correction.layerId)
    }

    @Test fun removesFilesNothingUses() {
        val a = library()
        val p = a.addPack("P")
        a.group(p.id)
        File(base, "a/assets").mkdirs(); File(base, "a/assets/${"0".repeat(64)}.png").writeText("x")
        File(base, "a/groups/left-over").mkdirs(); File(base, "a/groups/left-over/ink").writeText("x")
        library()
        assertEquals(4, files().size) // the list, and the group's ink, objects and picture
        a.deletePack(p.id)
        assertEquals(setOf("library.json"), files())
    }

    @Test fun aDamagedListNeverCostsTheFiles() {
        val a = library()
        a.group(a.addPack("P").id)
        assertTrue(a.ready)
        val before = files() - "library.json"
        File(base, "a/library.json").writeText("{ half a fi")
        val b = library()
        assertTrue(b.state.value.items.isEmpty())
        assertTrue("the user is told", b.takeNote()); assertFalse("once", b.takeNote())
        // What comes later is saved and backed up as usual, beside what's kept.
        val p = b.addPack("New")
        val old = b.addImage(byteArrayOf(1), "png", 2, 2, "old", p.id); val new = b.addImage(byteArrayOf(2), "png", 2, 2, "new", p.id)
        b.delete(old.id)
        assertTrue(b.ready)
        assertFalse("what's deleted is gone", File(b.assets, old.files.single()).exists())
        assertTrue(b.backupFiles().keys.containsAll(before + "assets/${new.files.single()}"))
        assertEquals("the list itself too", 2, b.backupFiles().keys.count { it.startsWith("library.json.") })
        val c = library()
        assertFalse(c.takeNote())
        assertTrue(files().containsAll(before)); assertEquals(listOf(new.id), c.state.value.items.map { it.id })
    }

    @Test fun aListFromANewerVersionComesBackAfterTheUpdate() {
        val a = library()
        val g = a.group(a.addPack("P").id)!!
        val list = File(base, "a/library.json"); val good = list.readText()
        list.writeText(good.replace("\"format\":1", "\"format\":99"))
        val b = library()
        b.addImage(byteArrayOf(2), "png", 2, 2, "new", b.addPack("New").id)
        // On another tablet it's still there after a restore.
        val d = library("d")
        for ((path, file) in b.backupFiles()) d.restoreTarget(path)!!.let { it.parentFile!!.mkdirs(); file.copyTo(it) }
        d.merge(b.state.value.toJson().toString())
        assertEquals(1, d.state.value.items.size); assertTrue(File(base, "d/groups/${g.id}/ink").isFile)
        for (name in listOf("a", "d")) {
            File(base, name).listFiles()!!.single { it.name.startsWith("library.json.damaged-") }.writeText(good) // as if this version knew it
            val c = library(name)
            assertEquals(setOf("Group", "new"), c.state.value.items.map { it.name }.toSet())
            assertEquals(listOf(shape()), c.read(g.id)!!.elements)
            assertTrue(files(name).none { it.startsWith("library.json.") })
        }
    }

    @Test fun packsGoThroughAZip() {
        val a = library()
        val p = a.addPack("Exam"); a.addPack("Other").let { a.group(it.id, "not this") }
        val book = File(base, "book").apply { mkdirs() }; File(book, "x.png").writeBytes(byteArrayOf(4, 5))
        a.addImage(byteArrayOf(4, 5), "png", 20, 20, "Sticker", p.id, listOf("t"))
        a.group(p.id, "Both", emptyList(), shape(), ImageElement("i", 5f, 5f, 10f, 10f, 0f, "x.png"), from = book)
        val zip = ByteArrayOutputStream().also { a.exportPack(p.id, it) }.toByteArray()

        val b = library("b")
        b.addPack("exam")
        val got = b.importPack(ByteArrayInputStream(zip))
        assertEquals("Exam 2", got.pack.name); assertEquals(2, got.count); assertEquals(0, got.skipped)
        assertEquals(a.state.value.shown(p.id).map { it.name to it.tags }, b.state.value.shown(got.pack.id).map { it.name to it.tags })
        val both = b.state.value.items.first { it.name == "Both" }
        assertNotEquals("things get ids of their own", a.state.value.items.first { it.name == "Both" }.id, both.id)
        assertEquals(2, b.read(both.id)!!.elements.size)
        assertTrue(File(b.assets, both.files.single()).isFile)
        assertTrue(b.thumbFile(both.id).isFile)
        assertTrue(File(base, "b").list()!!.none { it.startsWith("incoming") })
    }

    /** Both parts of an import, as the panel does them. */
    private fun ElementLibrary.importPack(from: java.io.InputStream): ElementLibrary.Imported = unpack(from).let { try { add(it) } finally { it.delete() } }

    @Test fun aPackUsesEveryFileOnce() {
        val picture = "${"0".repeat(64)}.png"
        fun item(id: String, kind: String, files: String = "") = """{"id":"$id","kind":"$kind","name":"n","pack":"p","w":10,"h":10,"files":[$files]}"""
        val again = List(50) { item("g", "GROUP") } + List(3) { item("i$it", "IMAGE", "\"$picture\"") }
        fun pack(items: List<String>) = zip("pack.json" to """{"openinkPack":1,"name":"x","items":[${items.joinToString(",")}]}""", "groups/g/ink" to "ink", "groups/g/objects.json" to ElementCodec.encode(listOf(shape())), "assets/$picture" to "picture")
        var looked = 0
        val b = ElementLibrary(File(base, "b"), fitted = { looked++; byteArrayOf(9) to "jpg" }) { ++time }.apply { load() }
        val got = b.importPack(pack(again))
        assertEquals(4, got.count); assertEquals(49, got.skipped)
        assertEquals(1, File(base, "b/groups").list()!!.size)
        assertEquals("a picture that's too big is made smaller, once", 1, looked)
        assertEquals(listOf("${ElementLibrary.hash(byteArrayOf(9))}.jpg"), b.assets.list()!!.toList())
        // One that can't be read isn't taken, and nothing is left of a pack that fails.
        val c = ElementLibrary(File(base, "c"), fitted = { throw IOException("damaged") }) { ++time }.apply { load() }
        assertEquals(1, c.importPack(pack(again)).count)
        for (bad in listOf(pack(again.takeLast(3)), pack(List(20_001) { item("g", "GROUP") }))) try { c.unpack(bad); fail("taken in") } catch (e: IOException) { }
        assertTrue(File(base, "c").list()!!.none { it.startsWith("incoming") })
    }

    private fun zip(vararg entries: Pair<String, String>) = ByteArrayOutputStream().also { out -> ZipOutputStream(out).use { z -> for ((n, t) in entries) { z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } } }.toByteArray().inputStream()

    @Test fun aForeignZipCantDoHarm() {
        val b = library("b")
        for (bad in listOf(zip("readme.txt" to "hi"), "not a zip".byteInputStream(), zip("pack.json" to "{}"), zip("pack.json" to """{"openinkPack":99,"items":[]}"""))) {
            try { b.importPack(bad); fail("taken in") } catch (e: IOException) { assertNotNull(e.message) }
        }
        val item = { id: String, file: String -> """{"id":"$id","kind":"GROUP","name":"n","pack":"p","w":10,"h":10,"files":["$file"]}""" }
        try {
            b.importPack(zip("pack.json" to """{"openinkPack":1,"name":"x","items":[${item("../../up", "a.png")},${item("ok", "../../../secret.png")}]}""", "../../../evil.txt" to "x", "groups/../../evil" to "x"))
            fail("taken in")
        } catch (e: IOException) { }
        assertTrue(b.state.value.packs.isEmpty())
        assertFalse(File(base, "evil").exists()); assertFalse(File(base.parentFile, "evil.txt").exists())
        // A picture named by the objects but not by the item is dropped, not looked up on the tablet.
        val objects = ElementCodec.encode(listOf(shape(), ImageElement("i", 0f, 0f, 1f, 1f, 0f, "../../library/secret.png")))
        val a = library(); a.group(a.addPack("P").id)
        val real = ByteArrayOutputStream().also { a.exportPack(a.state.value.packs.single().id, it) }.toByteArray()
        val changed = ArrayList<Pair<String, ByteArray>>()
        ZipInputStream(real.inputStream()).use { z -> while (true) { val e = z.nextEntry ?: break; changed += e.name to if (e.name.endsWith("objects.json")) objects.toByteArray() else z.readBytes() } }
        val again = ByteArrayOutputStream().also { out -> ZipOutputStream(out).use { z -> for ((n, t) in changed) { z.putNextEntry(ZipEntry(n)); z.write(t); z.closeEntry() } } }.toByteArray()
        b.importPack(again.inputStream())
        assertEquals(listOf(shape()), b.read(b.state.value.items.single().id)!!.elements)
    }

    @Test fun leavesTheNotebooksOwnLinksBehind() {
        fun link(id: String, book: String, page: String?, url: String?, members: List<String>) =
            LinkMarkElement(id, 0f, 0f, 10f, 10f, 0f, book, page, 5f, url = url, members = members)
        val note = StickyElement("n", 0f, 0f, 50f, 50f, 0f, "hi", 12f, 1, 2, link = PassageLink("page", listOf(LinkBox(0f, 0f, 1f, 1f))))
        val clean = LibraryClean.elements(listOf(
            shape(), note, link("page", "book", "p", null, listOf("s")), link("web", "", null, "https://openink.example", listOf("s", "elsewhere")),
            TaskMarkElement("t", 0f, 0f, 10f, 10f, 0f, "task", 5f),
        ))
        assertEquals(listOf("s", "n", "web"), clean.map { it.id })
        assertNull((clean[1] as StickyElement).link)
        assertEquals(listOf("s"), (clean[2] as LinkMarkElement).members)
        // The recording stays in the notebook too.
        assertEquals(listOf(shape()), LibraryClean.elements(listOf(shape().copy(moment = io.github.parthkinkar.openink.audio.InkMark("rec", 5L)))))
    }

    @Test fun aBackupIsTakenIn() {
        val a = library()
        val p = a.addPack("P")
        val g = a.group(p.id, "old name")!!
        val b = library("b")
        for ((path, file) in a.backupFiles()) b.restoreTarget(path)!!.let { it.parentFile!!.mkdirs(); file.copyTo(it) }
        for (bad in listOf("../x", "groups/../ink", "pack.json", "assets/x.png")) assertNull(b.restoreTarget(bad))
        // Something else is deleted before the list is here: the files that wait for it stay.
        b.deletePack(b.addPack("other").id)
        val list = a.state.value.toJson().toString()
        b.merge(list)
        assertFalse(File(base, "b/restoring").exists())
        assertEquals(listOf(shape()), b.read(g.id)!!.elements)
        a.rename(g.id, "new name"); b.merge(a.state.value.toJson().toString())
        assertEquals("new name", b.state.value.item(g.id)!!.name)
        b.merge(list)
        assertEquals("an older one changes nothing", "new name", b.state.value.item(g.id)!!.name)
        val c = library("c"); c.merge(list)
        assertTrue("without its files an element isn't listed", c.state.value.items.isEmpty())
    }

    @Test fun builtInElementsAreWhole() {
        val items = BuiltInElements.items
        assertEquals(items.size, items.map { it.id }.toSet().size)
        for (i in items) {
            assertTrue(i.pack in BuiltInElements.packs.map { it.id })
            val e = BuiltInElements.elements(i.id)!!
            assertTrue(i.name, e.isNotEmpty() && e.map { it.id }.toSet().size == e.size)
            for (x in e) if (x.rotation == 0f) assertTrue("${i.name} stays in its box", x.cx - x.width / 2 >= 0f && x.cy - x.height / 2 >= 0f && x.cx + x.width / 2 <= i.width && x.cy + x.height / 2 <= i.height)
            assertEquals(e, ElementCodec.decode(ElementCodec.encode(e)))
        }
        for (p in BuiltInElements.packs) assertTrue(items.any { it.pack == p.id })
        assertTrue(items.any { i -> BuiltInElements.elements(i.id)!!.any { it is TableElement } } && items.any { i -> BuiltInElements.elements(i.id)!!.any { it is TextElement } })
        // They can't be changed, only used and starred.
        val a = library()
        a.rename(items[0].id, "x")
        assertEquals(items, a.state.value.shown(LibraryIndex.BUILT_IN))
        assertEquals(1, a.read(items.first { it.name == "Star badge" }.id)!!.elements.size)
    }

    @Test fun elementsOfAPackCanBeRearranged() {
        val a = library()
        val p = a.addPack("P").id
        val ids = (1..4).associateWith { a.group(p, "n$it")!!.id }
        fun names(l: ElementLibrary = a) = l.state.value.shown(p).map { it.name }
        assertEquals("newest first, until they're moved", listOf("n4", "n3", "n2", "n1"), names())
        a.place(ids[1]!!, ids[4]!!)
        assertEquals("forwards, onto the first", listOf("n1", "n4", "n3", "n2"), names())
        a.place(ids[1]!!, ids[3]!!)
        assertEquals("backwards, onto the third", listOf("n4", "n3", "n1", "n2"), names())
        a.place(ids[2]!!, null)
        assertEquals("to the front", listOf("n2", "n4", "n3", "n1"), names())
        a.place(ids[2]!!, ids[2]!!); a.place(ids[2]!!, "gone")
        assertEquals(listOf("n2", "n4", "n3", "n1"), names())
        assertEquals("kept over a restart", names(), names(library()))
        a.group(p, "new")
        assertEquals("a new one is at the front", listOf("new", "n2", "n4", "n3", "n1"), names())
        val q = a.addPack("Q").id
        a.move(ids[3]!!, q)
        assertNull(a.state.value.item(ids[3]!!)!!.use.place)
        assertEquals(listOf("new", "n2", "n4", "n1"), names())
        // A pack goes through a file in that order.
        val zip = ByteArrayOutputStream().also { a.exportPack(p, it) }.toByteArray()
        val b = library("b")
        assertEquals(names(), b.state.value.let { _ -> val got = b.importPack(ByteArrayInputStream(zip)); b.state.value.shown(got.pack.id).map { it.name } })
    }

    @Test fun builtInElementsCanBeMovedCopiedAndDeleted() {
        val a = library()
        fun shown() = a.state.value.shown(LibraryIndex.BUILT_IN).map { it.id }
        val all = shown()
        val pack = BuiltInElements.items[0].pack
        val (one, two) = BuiltInElements.items.filter { it.pack == pack }.map { it.id }
        a.place(two, one)
        assertEquals(listOf(two, one) + all.drop(2), shown())
        val other = BuiltInElements.items.first { it.pack != pack }.id
        a.place(one, other)
        assertEquals("only within its group", listOf(two, one) + all.drop(2), shown())

        a.setFavourite(one, true)
        a.delete(one)
        assertFalse(one in shown())
        assertTrue(a.state.value.shown(LibraryIndex.FAVOURITES).isEmpty())
        assertFalse(a.state.value.shown("", BuiltInElements.items[0].name).any { it.id == one })
        assertEquals(1, library().state.value.hiddenCount)
        a.showAllBuiltIn()
        assertEquals(listOf(two, one) + all.drop(2), shown())
        assertTrue("still a favourite", a.state.value.item(one)!!.use.favourite)

        val p = a.addPack("Mine").id
        val copy = a.copyBuiltIn(one, p) { it.write(7) }!!
        assertFalse(copy.builtIn)
        assertEquals(listOf(copy), a.state.value.shown(p))
        assertEquals(a.read(one)!!.elements.size, a.read(copy.id)!!.elements.size)
        a.rename(copy.id, "Mine now")
        assertEquals("Mine now", a.state.value.item(copy.id)!!.name)
    }

    @Test fun packNamesStayApart() {
        val a = library()
        assertEquals("Callouts 2", a.addPack("callouts ").name.replaceFirstChar { it.uppercase() })
        val p = a.addPack("Mine")
        a.renamePack(p.id, "MINE")
        assertEquals("MINE", a.state.value.pack(p.id)!!.name)
        assertEquals(LibraryIndex.BUILT_IN, a.state.value.tabOr("gone")); assertEquals(p.id, a.state.value.tabOr(p.id))
    }

    @Test fun insertedAtTheSameSizeOnTheScreen() {
        assertEquals(1f, LibraryPlacing.scale(100f, 50f, 1f, 600f, 800f), 0f)
        assertEquals(0.5f, LibraryPlacing.scale(100f, 50f, 2f, 300f, 400f), 0f)
        assertEquals(2f, LibraryPlacing.scale(100f, 50f, 0.5f, 1200f, 1600f), 0f)
        assertEquals("never wider than 60% of the screen", 0.36f, LibraryPlacing.scale(1000f, 50f, 1f, 600f, 800f), 1e-4f)
    }

    @Test fun readsSimpleSvgs() {
        val p = SvgImage.parse("""<?xml version="1.0"?><!DOCTYPE svg PUBLIC "-//W3C//DTD SVG 1.1//EN" "http://example.invalid/svg11.dtd">
            <svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" viewBox="0 0 24 12"><style>.a{fill:#f00;opacity:.5}</style>
            <defs><linearGradient id="g"><stop stop-color="#111111"/><stop stop-color="#222222"/><stop stop-color="#333333"/></linearGradient><circle id="dot" r="2"/></defs>
            <g transform="translate(2,3) scale(2)" stroke="blue" stroke-width="1.5"><path class="a" d="M0 0L5 5z"/></g>
            <rect width="4" height="5" fill="url(#g)"/><use xlink:href="#dot" x="7" y="8"/><text>left out</text><rect width="1" height="1" display="none"/></svg>""")
        assertEquals(24f, p.width, 0f); assertEquals(12f, p.height, 0f)
        assertEquals(listOf("path", "rect", "circle"), p.parts.map { it.tag })
        assertEquals(0xFFFF0000.toInt(), p.parts[0].look.fill); assertEquals(0.5f, p.parts[0].look.alpha, 0f)
        assertEquals(0xFF0000FF.toInt(), p.parts[0].look.stroke); assertEquals(1.5f, p.parts[0].look.strokeWidth, 0f); assertEquals(2, p.parts[0].transforms.size)
        assertEquals(0xFF222222.toInt(), p.parts[1].look.fill)
        assertEquals(listOf(7f, 8f), p.parts[2].transforms.last().toList().takeLast(2))
        for (bad in listOf("<svg/>", "<html/>", "<svg viewBox='0 0 1 1'/>", "<!DOCTYPE svg [<!ENTITY x SYSTEM 'file:///etc/passwd'>]><svg viewBox='0 0 1 1'><rect width='1' height='1'/></svg>", "<svg viewBox='0 0 9 9'><g id='a'><use href='#a'/></g></svg>")) {
            try { SvgImage.parse(bad); fail(bad) } catch (e: IOException) { }
        }
    }

    @Test(timeout = 20_000) fun anSvgThatUsesItselfOverAndOverIsRefused() {
        val groups = (1..12).joinToString("") { k -> "<g id='a$k'>${"<use href='#a${k - 1}'/>".repeat(10)}</g>" }
        val long = "<path id='p' d='${"M0 0L1 1".repeat(100_000)}'/>" + "<use href='#p'/>".repeat(5_000)
        for (bad in listOf("<g id='a0'/>$groups", long)) try { SvgImage.parse("<svg viewBox='0 0 9 9'>$bad<rect width='1' height='1'/></svg>"); fail("read") } catch (e: IOException) { }
    }
}
