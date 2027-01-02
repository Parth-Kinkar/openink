package io.github.parthkinkar.openink.storage

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import io.github.parthkinkar.openink.model.Element
import io.github.parthkinkar.openink.model.LayerRegistry
import io.github.parthkinkar.openink.audio.InkDateBlock
import io.github.parthkinkar.openink.audio.InkMarkBlock
import io.github.parthkinkar.openink.audio.Recording
import io.github.parthkinkar.openink.audio.RecordingIndex
import io.github.parthkinkar.openink.canvas.Brushes
import io.github.parthkinkar.openink.canvas.InkCellBlock
import io.github.parthkinkar.openink.canvas.InkLayerBlock
import io.github.parthkinkar.openink.canvas.InkLinkBlock
import io.github.parthkinkar.openink.canvas.InkLockBlock
import io.github.parthkinkar.openink.canvas.InkMarks
import io.github.parthkinkar.openink.canvas.RecordingMarks
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.model.Page
import io.github.parthkinkar.openink.model.PageSource
import io.github.parthkinkar.openink.model.PageStyle
import io.github.parthkinkar.openink.model.PageTemplate
import io.github.parthkinkar.openink.model.PdfBackground
import io.github.parthkinkar.openink.model.PaperSize
import io.github.parthkinkar.openink.model.RecordingMarkElement
import io.github.parthkinkar.openink.model.newId
import androidx.ink.brush.Brush
import androidx.ink.storage.decode
import androidx.ink.storage.encode
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInputBatch
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.stream.IntStream

/**
 * Notebook contents on disk. Each notebook is a folder:
 *
 * ```
 * notebooks/<id>/notebook.json       kind, background template, page order + template of each page
 * notebooks/<id>/layers.json         optional notebook-wide layer registry
 * notebooks/<id>/pages/<pageId>.ink    the strokes of one page          (page notebooks)
 * notebooks/<id>/tiles/<tx>_<ty>.ink   the strokes of one canvas tile   (infinite canvas)
 * notebooks/<id>/pages/<pageId>.objects.json, tiles/<key>.objects.json   pictures, text, shapes…
 * notebooks/<id>/assets/<file>        files objects use (pictures, PDFs)
 * notebooks/<id>/notes/<noteId>.ink   sticky-note-local handwriting (independent of page JSON)
 * notebooks/<id>/thumb.png           cover image for the library
 * ```
 *
 * Pages and tiles are separate files so an edit only rewrites the part that changed. Every function here
 * does disk I/O: call it on [DiskDispatcher], never on the main thread.
 */
class NotebookStore(root: File) {

    private val notebooksDir = File(root, "notebooks")

    private fun dir(id: String) = File(notebooksDir, id)
    /** The folder holding all of a notebook's files (for Drive sync). */
    fun notebookDir(id: String) = dir(id)
    private fun docFile(id: String) = File(dir(id), "notebook.json")
    private fun pageFile(id: String, pageId: String) = File(dir(id), "pages/$pageId.ink")
    fun thumbnailFile(id: String) = File(dir(id), "thumb.png")

    /** Missing or unreadable layer metadata leaves the original Notes layer intact. */
    fun readLayers(id: String): LayerRegistry = LayerStore.read(dir(id))

    /** Commit definitions before writing page/tile membership. The editor's dirty/sync lifecycle
     * will call this for layer changes; ordinary structure/style writes must not rewrite it. */
    fun writeLayers(id: String, layers: LayerRegistry) = LayerStore.write(dir(id), layers)

    /**
     * Contents of notebook.json. [style] is the infinite canvas's look (and the default for new
     * pages); each page has its own style. [pages] is empty for an infinite canvas.
     */
    data class Info(val kind: NotebookKind, val style: PageStyle, val pages: List<Page>)

    /** A new, empty notebook with the look [style] (a canvas ignores its size). */
    fun createNotebook(id: String, kind: NotebookKind, style: PageStyle, background: PdfBackground? = null) {
        val pages = if (kind == NotebookKind.PAGES) listOf(Page(newId(), style, background)) else emptyList()
        writeInfo(id, Info(kind, style, pages))
    }

    fun readInfo(id: String): Info {
        val file = docFile(id)
        if (!file.exists()) return Info(NotebookKind.PAGES, PageStyle(), emptyList())
        val json = JSONObject(file.readText())
        return Info(
            kind = NotebookKind.entries.firstOrNull { it.name == json.optString("kind") } ?: NotebookKind.PAGES,
            style = PageStyleJson.read(json.optJSONObject("style") ?: json),
            pages = json.optJSONArray("pages").objects().map {
                val pdf = it.optJSONObject("pdf")?.let { p -> PdfBackground(p.getString("asset"), p.getInt("page")) }
                // The background's name decides: an older version drops "own" when it saves.
                Page(id = it.getString("id"), style = PageStyleJson.read(it).copy(own = pdf?.templateId.orEmpty()), pdf = pdf, bookmarked = it.optBoolean("bookmarked", false), bookmarkName = it.optString("bookmarkName"), bookmarkedAt = it.optLong("bookmarkedAt"), source = it.optJSONObject("source")?.let { s ->
                    PageSource(s.getString("notebook"), s.getString("page"), s.optInt("number", 1))
                }, topOffset = it.optDouble("topOffset", 0.0).toFloat().takeIf(Float::isFinite) ?: 0f)
            },
        )
    }

    /** What [createFromPdfs] made, and which inputs (by index) it had to skip, with the reason. */
    data class MergedPdfs(val info: Info, val failed: Map<Int, Exception>)

    /**
     * Fills the new notebook [id] from one or more PDFs, one after another in the order given: each
     * file is copied into its assets, and each PDF page becomes a page of the same size with that
     * PDF page as its background. A PDF that can't be read (damaged, or password-protected:
     * [PdfPasswordException]) is skipped and listed in [MergedPdfs.failed]. If none can be read,
     * throws [PdfsUnreadableException] (with each file's error) and leaves nothing behind.
     */
    fun createFromPdfs(id: String, inputs: List<() -> InputStream>): MergedPdfs {
        val failed = LinkedHashMap<Int, Exception>()
        try {
            val pages = inputs.flatMapIndexed { i, input ->
                try {
                    input().use { addPdf(id, it) }
                } catch (e: Exception) {
                    failed[i] = e
                    emptyList()
                }
            }
            if (pages.isEmpty()) throw PdfsUnreadableException(failed)
            val info = Info(NotebookKind.PAGES, pages.first().style.copy(), pages).also { writeInfo(id, it) }
            return MergedPdfs(info, failed)
        } catch (e: Throwable) {
            dir(id).deleteRecursively()
            throw e
        }
    }

    /** Copies one PDF into the notebook's assets and returns a page for each of its pages. */
    private fun addPdf(id: String, input: InputStream): List<Page> {
        val name = "${newId()}.pdf"
        val file = File(assetsDir(id).apply { mkdirs() }, name)
        try {
            file.outputStream().use { input.copyTo(it) }
            return PdfInsert.pages(name, pdfPageSizes(file))
        } catch (e: Throwable) {
            file.delete()
            throw e
        }
    }

    /** The size of each page of a PDF; throws when it can't be read ([PdfPasswordException]: protected). */
    private fun pdfPageSizes(file: File): List<Pair<Float, Float>> {
        val sizes = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            val renderer = try {
                PdfRenderer(fd)
            } catch (e: SecurityException) {
                throw PdfPasswordException() // PdfRenderer can't open password-protected PDFs
            }
            renderer.use { pdf -> (0 until pdf.pageCount).map { i -> pdf.openPage(i).use { it.width.toFloat() to it.height.toFloat() } } }
        }
        require(sizes.isNotEmpty()) { "The PDF has no pages" }
        return sizes
    }

    /** Copies a PDF into [dir] (in the cache) and reads its pages, to ask about it before it's imported. */
    fun stagePdf(dir: File, name: String, input: InputStream): StagedPdf {
        val file = File(dir.apply { mkdirs() }, "${newId()}.pdf")
        try {
            file.outputStream().use { input.copyTo(it) }
            return StagedPdf(file, name, pdfPageSizes(file))
        } catch (e: Throwable) {
            file.delete()
            throw e
        }
    }

    /**
     * Moves a staged PDF into the notebook's assets and returns a page for each of its pages, or for
     * the [chosen] ones (1-based). The pages aren't in the notebook yet: the open canvas takes them in.
     */
    fun addStagedPdf(id: String, pdf: StagedPdf, chosen: Set<Int>? = null): List<Page> {
        val name = "${newId()}.pdf"
        val file = File(assetsDir(id).apply { mkdirs() }, name)
        if (!pdf.file.renameTo(file)) {
            writeAtomically(file) { out -> pdf.file.inputStream().use { it.copyTo(out) } }
            pdf.file.delete()
        }
        return PdfInsert.pages(name, pdf.sizes, chosen)
    }

    /** Saves notebook.json and deletes ink files of pages that are no longer in it. */
    fun writeInfo(id: String, info: Info) {
        val json = JSONObject()
            .put("version", 3)
            .put("kind", info.kind.name)
            .put("style", PageStyleJson.write(info.style, JSONObject()))
            .put("pages", JSONArray(info.pages.map { page ->
                PageStyleJson.write(page.style, JSONObject().put("id", page.id)).apply {
                    page.pdf?.let { put("pdf", JSONObject().put("asset", it.asset).put("page", it.pageIndex)) }
                    if (page.bookmarked) {
                        put("bookmarked", true)
                        if (page.bookmarkName.isNotEmpty()) put("bookmarkName", page.bookmarkName)
                        if (page.bookmarkedAt != 0L) put("bookmarkedAt", page.bookmarkedAt)
                    }
                    page.source?.let { put("source", JSONObject().put("notebook", it.notebookId).put("page", it.pageId).put("number", it.number)) }
                    if (page.topOffset != 0f && page.topOffset.isFinite()) put("topOffset", page.topOffset.toDouble())
                }
            }))
        writeAtomically(docFile(id)) { it.write(json.toString(2).toByteArray()) }

        if (info.kind == NotebookKind.PAGES) {
            val keep = info.pages.flatMap { listOf("${it.id}.ink", "${it.id}$OBJECTS") }.toSet()
            File(dir(id), "pages").listFiles()?.forEach { if (it.name !in keep) it.delete() }
        }
    }

    // ---- Infinite canvas tiles ---------------------------------------------------------------

    private fun tileFile(id: String, key: String) = File(dir(id), "tiles/$key.ink")

    /** What one page or tile holds. */
    data class RegionContent(val strokes: List<Stroke>, val elements: List<Element>)

    /** Every tile of a canvas notebook: tile key ("tx_ty") → content, in canvas coordinates. [opening]: see [StrokeCodec.read]. */
    fun readTiles(id: String, opening: () -> Boolean = { false }): Map<String, RegionContent> {
        val files = File(dir(id), "tiles").listFiles().orEmpty()
        val keys = files.mapNotNull { f ->
            when {
                f.name.endsWith(".ink") -> f.name.removeSuffix(".ink")
                f.name.endsWith(OBJECTS) -> f.name.removeSuffix(OBJECTS)
                else -> null
            }
        }.toSet()
        val layers = readLayers(id)
        return keys.associateWith { key ->
            val ink = tileFile(id, key)
            RegionContent(
                strokes = if (ink.exists()) resolveStrokeLayers(ink.inputStream().buffered().use { StrokeCodec.read(it, opening()) }, layers) else emptyList(),
                elements = readElementsFile(id, File(dir(id), "tiles/$key$OBJECTS"), layers),
            )
        }
    }

    /** Saves one tile; files of a tile with nothing left are deleted. */
    fun writeTile(id: String, key: String, strokes: List<Stroke>, elements: List<Element>) {
        val file = tileFile(id, key)
        if (strokes.isEmpty()) file.delete() else writeAtomically(file) { StrokeCodec.write(strokes, it) }
        writeElementsFile(id, File(dir(id), "tiles/$key$OBJECTS"), elements)
    }

    fun readPageElements(id: String, pageId: String) = readElementsFile(id, File(dir(id), "pages/$pageId$OBJECTS"), readLayers(id))

    fun writePageElements(id: String, pageId: String, elements: List<Element>) =
        writeElementsFile(id, File(dir(id), "pages/$pageId$OBJECTS"), elements)

    /**
     * Where each of [ids] (objects such as to-do ticks) is now: object id → page or tile key, from
     * the saved files. Ids not found anywhere are left out.
     */
    fun findElements(id: String, ids: Set<String>): Map<String, String> {
        if (ids.isEmpty()) return emptyMap()
        val found = HashMap<String, String>()
        for (folder in listOf("pages", "tiles")) {
            for (f in File(dir(id), folder).listFiles().orEmpty()) {
                if (!f.name.endsWith(OBJECTS)) continue
                val text = runCatching { f.readText() }.getOrNull() ?: continue
                if (ids.none { text.contains(it) }) continue
                val key = f.name.removeSuffix(OBJECTS)
                runCatching { ElementCodec.decode(text) }.getOrDefault(emptyList()).forEach { e -> if (e.id in ids) found[e.id] = key }
            }
        }
        return found
    }

    /** The files holding objects (text boxes, pictures, badges…) of a notebook's pages or tiles. */
    fun objectFiles(id: String): List<File> = listOf("pages", "tiles").flatMap { folder ->
        File(dir(id), folder).listFiles().orEmpty().filter { it.name.endsWith(OBJECTS) }
    }

    /** Changes whenever the notebook's page list does. */
    fun infoStamp(id: String): Long = docFile(id).let { it.lastModified() * 31 + it.length() }

    /** Changes the objects of a page ([pageId]) or of canvas tile [tile] of a notebook that isn't open. */
    fun editElements(id: String, pageId: String?, tile: String, edit: (List<Element>) -> List<Element>) {
        val file = File(dir(id), if (pageId != null) "pages/$pageId$OBJECTS" else "tiles/$tile$OBJECTS")
        file.parentFile?.mkdirs()
        // A file that can't be read is left alone, so nothing on the page is lost.
        val existing = if (file.exists()) resolveElementLayers(StickyInkSidecar.merge(dir(id), ElementCodec.decode(file.readText())), readLayers(id)) else emptyList()
        writeElementsFile(id, file, edit(existing))
    }

    /** The page id or tile key an [objectFiles] file belongs to. */
    fun regionOf(file: File): String = file.name.removeSuffix(OBJECTS)

    private fun readElementsFile(id: String, file: File, layers: LayerRegistry): List<Element> =
        if (file.exists()) runCatching {
            resolveElementLayers(StickyInkSidecar.merge(dir(id), ElementCodec.decode(file.readText())), layers)
                .also { list -> if (list.any { it is RecordingMarkElement }) RecordingMarks.learn(list, readRecordings(id)) }
        }.getOrDefault(emptyList()) else emptyList()

    // Decode low-level clipboard/sidecar payloads without a registry; resolve at the notebook
    // boundary only. No repair writes on read: missing/unknown references show up as Notes.
    private fun resolveElementLayers(elements: List<Element>, layers: LayerRegistry): List<Element> =
        if (elements.all { layers.resolve(it.layerId) == it.layerId }) elements
        else elements.map { it.withLayer(layers.resolve(it.layerId)) }

    private fun resolveStrokeLayers(strokes: List<Stroke>, layers: LayerRegistry): List<Stroke> =
        strokes.also { list ->
            list.forEach { stroke ->
                val id = InkMarks.layerOf(stroke)
                val resolved = layers.resolve(id)
                if (resolved != id) InkMarks.setLayer(stroke, resolved)
            }
        }

    private fun writeElementsFile(id: String, file: File, elements: List<Element>) {
        // Write handwriting first, then the objects that reference it. No sidecar is removed
        // when a note/page disappears: undo and an unreadable page must not cost its handwriting.
        StickyInkSidecar.save(dir(id), elements)
        if (elements.isEmpty()) file.delete() else writeAtomically(file) { it.write(ElementCodec.encode(elements).toByteArray()) }
    }

    // ---- Assets (pictures, PDFs used by objects) ---------------------------------------------

    fun assetsDir(id: String) = File(dir(id), "assets")

    // ---- Audio recordings ------------------------------------------------------------------------

    /** The sound files of a notebook's recordings (not in the synced zip: they're big). */
    fun recordingsDir(id: String) = File(dir(id), RECORDINGS)
    private fun recordingsFile(id: String) = File(dir(id), "$RECORDINGS.json")

    fun readRecordings(id: String): List<Recording> {
        val f = recordingsFile(id)
        return if (f.exists()) runCatching { RecordingIndex.parse(f.readText()) }.getOrDefault(emptyList()) else emptyList()
    }

    fun writeRecordings(id: String, list: List<Recording>) =
        writeAtomically(recordingsFile(id)) { it.write(RecordingIndex.write(list).toByteArray()) }

    /**
     * Copies a picture into the notebook. It's decoded once (which also applies the photo's
     * rotation from its EXIF data), shrunk so the longest side is at most [MAX_IMAGE_PX], and saved
     * as JPEG (photos) or PNG (pictures with transparency). Returns the file name and pixel size.
     */
    fun importImage(id: String, source: ImageDecoder.Source): ImportedImage {
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = maxOf(info.size.width, info.size.height)
            if (longest > MAX_IMAGE_PX) {
                val f = MAX_IMAGE_PX.toFloat() / longest
                decoder.setTargetSize((info.size.width * f).toInt().coerceAtLeast(1), (info.size.height * f).toInt().coerceAtLeast(1))
            }
        }
        val png = bitmap.hasAlpha()
        val name = "${newId()}.${if (png) "png" else "jpg"}"
        writeAtomically(File(assetsDir(id), name)) {
            bitmap.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 92, it)
        }
        return ImportedImage(name, bitmap.width, bitmap.height).also { bitmap.recycle() }
    }

    /** Saves a picture made in the app (a cut-out of a page) in the notebook. */
    fun addPicture(id: String, bitmap: Bitmap): ImportedImage {
        val name = "${newId()}.jpg"
        writeAtomically(File(assetsDir(id).apply { mkdirs() }, name)) { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        return ImportedImage(name, bitmap.width, bitmap.height)
    }

    data class ImportedImage(val name: String, val widthPx: Int, val heightPx: Int)

    /** [opening]: see [StrokeCodec.read]. */
    fun readStrokes(id: String, pageId: String, opening: Boolean = false): List<Stroke> {
        val file = pageFile(id, pageId)
        if (!file.exists()) return emptyList()
        return resolveStrokeLayers(file.inputStream().buffered().use { StrokeCodec.read(it, opening) }, readLayers(id))
    }

    fun writeStrokes(id: String, pageId: String, strokes: List<Stroke>) {
        writeAtomically(pageFile(id, pageId)) { StrokeCodec.write(strokes, it) }
    }

    fun writeThumbnail(id: String, bitmap: Bitmap) {
        writeAtomically(thumbnailFile(id)) { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    fun deleteNotebook(id: String) {
        dir(id).deleteRecursively()
    }

    companion object {
        /** Name of the recordings folder (and, with `.json`, of their list) in a notebook's folder. */
        const val RECORDINGS = "recordings"
        private const val OBJECTS = ".objects.json"
        private const val MAX_IMAGE_PX = 2400
    }
}

/**
 * Binary format of a page's strokes (`.ink` file):
 *
 * ```
 * int   magic "TNPG"
 * int   format version
 * int   stroke count
 * per stroke:
 *   UTF   brush key ("pen", "highlighter")
 *   int   colour (ARGB)
 *   float size, float epsilon
 *   int   byte length, then Ink's own compressed encoding of the pen samples
 * optional: audio recording marks ([InkMarkBlock]), dates ([InkDateBlock]), links ([InkLinkBlock]),
 *           then non-default layer membership ([InkLayerBlock])
 * ```
 *
 * The raw pen samples (position, pressure, tilt, timing) are saved, not a rendered image, so
 * strokes look identical after loading and handwriting recognition can read them later.
 */
object StrokeCodec {
    private const val MAGIC = 0x544E5047 // "TNPG"
    private const val VERSION = 1
    /** With fewer strokes, sharing out the work isn't worth it. */
    private const val TOGETHER_FROM = 64

    /** [make] of each of [items], in their order; [together] = on all processor cores. */
    internal fun <T, R> inOrder(items: List<T>, together: Boolean, make: (T) -> R): List<R> {
        if (!together) return items.map(make)
        val made = arrayOfNulls<Any>(items.size)
        IntStream.range(0, items.size).parallel().forEach { made[it] = make(items[it]) }
        @Suppress("UNCHECKED_CAST")
        return made.asList() as List<R>
    }

    fun write(strokes: List<Stroke>, output: OutputStream) {
        val out = DataOutputStream(output)
        out.writeInt(MAGIC)
        out.writeInt(VERSION)
        out.writeInt(strokes.size)
        val buffer = ByteArrayOutputStream()
        for (stroke in strokes) {
            val brush = stroke.brush
            out.writeUTF(Brushes.keyOf(brush.family))
            out.writeInt(brush.colorIntArgb)
            out.writeFloat(brush.size)
            out.writeFloat(brush.epsilon)
            buffer.reset()
            stroke.inputs.encode(buffer)
            out.writeInt(buffer.size())
            buffer.writeTo(out)
        }
        InkMarkBlock.write(out, strokes.map(InkMarks::of))
        InkDateBlock.write(out, strokes.map(InkMarks::dateOf))
        InkLinkBlock.write(out, strokes.map(InkMarks::linkOf))
        InkLayerBlock.write(out, strokes.map(InkMarks::layerOf))
        // Newer parts only ever after the older ones: a version that doesn't know a part stops reading there.
        InkLockBlock.write(out, strokes.map(InkMarks::isLocked))
        InkCellBlock.write(out, strokes.map(InkMarks::cellOf))
        out.flush()
    }

    /**
     * [opening]: somebody waits for it, so the strokes are built on all processor cores (their shapes
     * take nearly all the time). Not for work in the background, nor beside
     * another note on the screen: it would slow down writing.
     */
    fun read(input: InputStream, opening: Boolean = false): List<Stroke> = read(input, bounded = false, opening)

    /** A sidecar is a bounded file slice with an accurate available() count. Do not allocate a
     * list or byte array larger than its remaining payload if a malformed header is encountered. */
    internal fun readBounded(input: InputStream): List<Stroke> = read(input, bounded = true, opening = false)

    private fun read(input: InputStream, bounded: Boolean, opening: Boolean): List<Stroke> {
        val data = DataInputStream(if (input.markSupported()) input else input.buffered())
        require(data.readInt() == MAGIC) { "Not a Openink page file" }
        val version = data.readInt()
        require(version <= VERSION) { "Page was saved by a newer app version ($version)" }
        val count = data.readInt()
        if (bounded) require(count >= 0 && count <= data.available() / 18) { "Invalid stroke count" }
        val saved = List(count) {
            val family = Brushes.familyOf(data.readUTF())
            val color = data.readInt()
            val size = data.readFloat()
            val epsilon = data.readFloat()
            val sizeBytes = data.readInt()
            if (bounded) require(sizeBytes >= 0 && sizeBytes <= data.available()) { "Invalid stroke payload length" }
            val bytes = ByteArray(sizeBytes).also(data::readFully)
            Brush.createWithColorIntArgb(family, color, size, epsilon) to bytes
        }
        val strokes = inOrder(saved, together = opening && count >= TOGETHER_FROM) { (brush, bytes) ->
            Stroke(brush, StrokeInputBatch.decode(ByteArrayInputStream(bytes)))
        }
        for ((i, mark) in InkMarkBlock.read(data)) strokes.getOrNull(i)?.let { InkMarks.set(it, mark) }
        for ((i, at) in InkDateBlock.read(data)) strokes.getOrNull(i)?.let { InkMarks.setDate(it, at) }
        for ((i, link) in InkLinkBlock.read(data)) strokes.getOrNull(i)?.let { InkMarks.setLink(it, link) }
        for ((i, id) in InkLayerBlock.read(data, strokes.size)) InkMarks.setLayer(strokes[i], id)
        for (i in InkLockBlock.read(data)) strokes.getOrNull(i)?.let { InkMarks.setLocked(it, true) }
        for ((i, cell) in InkCellBlock.read(data)) strokes.getOrNull(i)?.let { InkMarks.setCell(it, cell) }
        return strokes
    }
}

/** The PDF is password-protected; Android's PDF renderer can't open those. */
class PdfPasswordException : Exception("Password-protected PDF")

/** None of the PDFs given to [NotebookStore.createFromPdfs] could be read: [failed] has each one's error, by index. */
class PdfsUnreadableException(val failed: Map<Int, Exception>) : Exception("None of the PDFs could be read", failed.values.firstOrNull())

/** A [PageStyle] as JSON (notebook.json, and the last layout chosen for new notebooks in settings). */
object PageStyleJson {
    fun templateOf(name: String) = PageTemplate.entries.firstOrNull { it.name == name } ?: PageTemplate.BLANK

    /** Reads a style; fields missing in older files fall back to the original look. */
    fun read(o: JSONObject) = PageStyle(
        // "layout" holds the newer templates; "template" then has a plain one that older versions know.
        template = templateOf(o.optString("layout").ifEmpty { o.optString("template") }),
        size = PaperSize.entries.firstOrNull { it.name == o.optString("size") } ?: PaperSize.A4,
        paperArgb = if (o.has("paper")) o.optInt("paper") else 0xFFFFFFFF.toInt(),
        density = o.optInt("density", 5).coerceIn(1, 10),
        lineWidth = o.optInt("lineWidth", 3).coerceIn(1, 10),
        landscape = o.optBoolean("landscape", false),
        customWidth = o.optDouble("customWidth", 0.0).toFloat(),
        customHeight = o.optDouble("customHeight", 0.0).toFloat(),
        lineArgb = o.optInt("lineColor"),
        accentArgb = o.optInt("accentColor"),
        fill = if (o.has("fill")) templateOf(o.optString("fill")) else PageTemplate.RULED,
        mirrored = o.optBoolean("mirrored"),
        mondayFirst = o.optBoolean("mondayFirst", true),
        own = o.optString("own"),
    )

    fun write(style: PageStyle, o: JSONObject): JSONObject = o
        .put("template", style.template.plain.name)
        .put("size", style.size.name)
        .put("paper", style.paperArgb)
        .put("density", style.density)
        .put("lineWidth", style.lineWidth)
        .put("landscape", style.landscape)
        .apply { if (style.hasCustomSize) put("customWidth", style.customWidth.toDouble()).put("customHeight", style.customHeight.toDouble()) }
        // Only what differs from the defaults, so plain pages stay as small as before.
        .apply {
            if (style.template != style.template.plain) put("layout", style.template.name)
            if (style.lineArgb != 0) put("lineColor", style.lineArgb)
            if (style.accentArgb != 0) put("accentColor", style.accentArgb)
            if (style.fill != PageTemplate.RULED) put("fill", style.fill.name)
            if (style.mirrored) put("mirrored", true)
            if (!style.mondayFirst) put("mondayFirst", false)
            if (style.own.isNotEmpty()) put("own", style.own)
        }
}
