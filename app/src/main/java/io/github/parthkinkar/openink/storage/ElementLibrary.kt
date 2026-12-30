package io.github.parthkinkar.openink.storage

import androidx.ink.strokes.Stroke
import io.github.parthkinkar.openink.canvas.InkMarks
import io.github.parthkinkar.openink.model.Element
import io.github.parthkinkar.openink.model.ImageElement
import io.github.parthkinkar.openink.model.assetFiles
import io.github.parthkinkar.openink.model.newId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * The elements library: stickers and reusable pieces of notes, kept until the user deletes them, for
 * every notebook. `files/elements/` holds `library.json` ([LibraryIndex]), `assets/<sha-256>.<type>`
 * (pictures, each once) and `groups/<id>/` with `ink`, `objects.json`, `notes/` (own-note ink) and
 * `thumb.png`. In the local backup, not in Drive. Every call that reads or writes files runs on
 * [DiskDispatcher]; files are complete before their item is in the list.
 */
class ElementLibrary(private val root: File, private val now: () -> Long = System::currentTimeMillis) {
    private val index = File(root, INDEX)
    val assets = File(root, "assets")
    private val groups = File(root, "groups")

    private val _state = MutableStateFlow(LibraryIndex())
    val state: StateFlow<LibraryIndex> = _state.asStateFlow()

    /** The list was read, so an empty one really means that there's nothing. */
    @Volatile private var loaded = false
    /** What's here can be backed up. */
    val ready: Boolean get() = loaded && !damaged

    /** Reads the list and removes files nothing uses (call once). A list that can't be read is put aside, and then nothing is removed. */
    fun load() {
        if (index.exists()) {
            val read = runCatching { LibraryIndex.parse(JSONObject(index.readText())) }.getOrNull()
            if (read == null) index.renameTo(File(root, "$INDEX.damaged-${now()}")) else _state.value = read
        }
        cleanUp()
        loaded = true
    }

    private fun change(edit: (LibraryIndex) -> LibraryIndex) {
        val next = edit(_state.value)
        if (next == _state.value) return
        root.mkdirs()
        writeAtomically(index) { it.write(next.toJson().toString().toByteArray()) }
        _state.value = next
    }

    // ---- Files -------------------------------------------------------------------------------

    private fun groupDir(id: String) = File(groups, id)
    fun thumbFile(id: String) = File(groupDir(id), THUMB)

    /** Keeps [bytes] once, under a name made from them. */
    private fun keep(bytes: ByteArray, type: String): String = "${hash(bytes)}.$type".also { name ->
        val file = File(assets, name)
        if (!file.exists() || file.length() != bytes.size.toLong()) writeAtomically(file) { it.write(bytes) }
    }

    private fun keep(source: File): String? {
        val type = source.extension.lowercase().let { if (it == "jpeg") "jpg" else it }
        val name = "${source.inputStream().use(::hash)}.$type"
        if (!LibraryIndex.SAFE_FILE.matches(name)) return null
        val file = File(assets, name)
        if (!file.exists() || file.length() != source.length()) writeAtomically(file) { out -> source.inputStream().use { it.copyTo(out) } }
        return name
    }

    /** The list was put aside because it couldn't be read: the files here belong to it, so they (and their backup) are left alone. */
    val damaged: Boolean get() = root.listFiles()?.any { it.name.startsWith("$INDEX.damaged") } == true

    /** Deletes pictures and groups no item uses. */
    fun cleanUp() {
        if (damaged) return
        val items = _state.value.items
        val used = items.flatMap { it.files }.toSet()
        val ids = items.filter { it.kind == LibraryKind.GROUP }.map { it.id }.toSet()
        assets.listFiles()?.forEach { if (it.name !in used) it.delete() }
        groups.listFiles()?.forEach { if (it.name !in ids) it.deleteRecursively() }
    }

    // ---- Adding ------------------------------------------------------------------------------

    /** Adds a finished picture ([type] png, jpg or webp). The same picture in the same pack is only there once. */
    fun addImage(bytes: ByteArray, type: String, widthPx: Int, heightPx: Int, name: String, pack: String, tags: List<String> = emptyList()): LibraryItem {
        val file = keep(bytes, type)
        _state.value.items.firstOrNull { it.kind == LibraryKind.IMAGE && it.pack == pack && it.files == listOf(file) }?.let { return it }
        val item = LibraryItem(newId(), LibraryKind.IMAGE, LibraryIndex.cleanName(name, "Sticker"), pack, tags, widthPx * PT_PER_PX, heightPx * PT_PER_PX, listOf(file), now())
        change { it.copy(items = it.items + item, rev = it.rev + 1) }
        return item
    }

    /**
     * Adds a selection (its top-left corner at 0,0; pictures from [sourceAssets]), or null when nothing
     * of it can be kept. A picture alone becomes a sticker. [thumb] draws the small picture of it.
     */
    fun addSelection(
        strokes: List<Stroke>, elements: List<Element>, sourceAssets: File?, width: Float, height: Float,
        name: String, pack: String, tags: List<String>, thumb: ((OutputStream) -> Unit)?,
    ): LibraryItem? {
        val clean = LibraryClean.elements(elements)
        val names = clean.flatMap { it.assetFiles }.distinct().mapNotNull { asset ->
            val source = sourceAssets?.let { File(it, asset) }?.takeIf { it.isFile } ?: return@mapNotNull null
            keep(source)?.let { asset to it }
        }.toMap()
        val kept = LibraryClean.renamed(clean, names)
        if (strokes.isEmpty() && kept.isEmpty()) return null
        val badges = kept.map { it.id }.toSet()
        for (s in strokes) {
            // Not when it was written during a recording of that notebook, nor links that were left out.
            InkMarks.forgetRecording(s)
            if (InkMarks.linkOf(s) !in badges) InkMarks.setLink(s, null)
        }
        val plain = (kept.singleOrNull() as? ImageElement)?.takeIf {
            strokes.isEmpty() && it == ImageElement(it.id, it.cx, it.cy, it.width, it.height, 0f, it.asset)
        }
        val id = newId()
        if (plain == null) {
            val dir = groupDir(id).apply { mkdirs() }
            writeAtomically(File(dir, INK)) { StrokeCodec.write(strokes, it) }
            StickyInkSidecar.save(dir, kept)
            writeAtomically(File(dir, OBJECTS)) { it.write(ElementCodec.encode(kept).toByteArray()) }
            if (thumb != null) runCatching { writeAtomically(File(dir, THUMB), thumb) }
        }
        val item = LibraryItem(
            id, if (plain != null) LibraryKind.IMAGE else LibraryKind.GROUP, LibraryIndex.cleanName(name), pack, tags,
            maxOf(plain?.width ?: width, 1f), maxOf(plain?.height ?: height, 1f), kept.flatMap { it.assetFiles }.distinct(), now(),
        )
        change { it.copy(items = it.items + item, rev = it.rev + 1) }
        return item
    }

    /** The contents, ready to be put on a page (which gives everything new ids); null when its files are gone. */
    fun read(id: String): ClipContent? = runCatching {
        val item = _state.value.item(id) ?: return null
        if (item.builtIn) return ClipContent(emptyList(), BuiltInElements.elements(id) ?: return null, assets, item.width, item.height)
        if (item.kind == LibraryKind.IMAGE) {
            val file = item.files.single()
            if (!File(assets, file).isFile) return null
            return ClipContent(emptyList(), listOf(ImageElement(item.id, item.width / 2, item.height / 2, item.width, item.height, 0f, file)), assets, item.width, item.height)
        }
        val dir = groupDir(id)
        val strokes = File(dir, INK).inputStream().use { StrokeCodec.read(it) }
        ClipContent(strokes, StickyInkSidecar.merge(dir, ElementCodec.decode(File(dir, OBJECTS).readText())), assets, item.width, item.height)
    }.getOrNull()

    // ---- The list ----------------------------------------------------------------------------

    fun setFavourite(id: String, on: Boolean) = change { it.used(id) { u -> u.copy(favourite = on) }.copy(rev = it.rev + 1) }
    /** Puts [id] where [target] is in its pack; null = at the front. */
    fun place(id: String, target: String?) = change { it.placed(id, target) }
    fun markUsed(id: String) = change { it.used(id) { u -> u.copy(count = u.count + 1, at = now()) } }
    fun rename(id: String, name: String) = change { it.edit(id) { i -> i.copy(name = LibraryIndex.cleanName(name, i.name), changedAt = now()) } }
    fun setTags(id: String, tags: List<String>) = change { it.edit(id) { i -> i.copy(tags = tags, changedAt = now()) } }
    fun move(id: String, pack: String) = change { s -> if (s.packs.none { it.id == pack }) s else s.edit(id) { if (it.pack == pack) it else it.copy(pack = pack, changedAt = now(), use = it.use.copy(place = null)) } }

    /** An editable copy of one of the app's own items in the user's [pack]. */
    fun copyBuiltIn(id: String, pack: String, thumb: ((OutputStream) -> Unit)?): LibraryItem? {
        val item = _state.value.item(id) ?: return null
        return addSelection(emptyList(), BuiltInElements.elements(id) ?: return null, null, item.width, item.height, item.name, pack, item.tags, thumb)
    }

    /** Brings back the app's own items that were deleted. */
    fun showAllBuiltIn() = change { s -> s.copy(builtInUse = s.builtInUse.mapValues { it.value.copy(hidden = false) }, rev = s.rev + 1) }

    /** One of the app's own is only hidden ([showAllBuiltIn]). */
    fun delete(id: String) {
        if (id.startsWith(LibraryItem.BUILT_IN)) { change { it.used(id) { u -> u.copy(hidden = true) }.copy(rev = it.rev + 1) }; return }
        change { s -> s.copy(items = s.items.filter { it.id != id }, rev = s.rev + 1) }
        cleanUp()
    }

    fun addPack(name: String): LibraryPack {
        val pack = LibraryPack(newId(), _state.value.freePackName(LibraryIndex.cleanName(name, "Pack")), now())
        change { it.copy(packs = it.packs + pack, rev = it.rev + 1) }
        return pack
    }

    fun renamePack(id: String, name: String) = change { s ->
        if (s.pack(id)?.name == name.trim()) s
        else s.copy(packs = s.packs.map { if (it.id == id) it.copy(name = s.copy(packs = s.packs - it).freePackName(LibraryIndex.cleanName(name, it.name)), changedAt = now()) else it }, rev = s.rev + 1)
    }

    /** The pack and everything in it. */
    fun deletePack(id: String) {
        change { s -> s.copy(packs = s.packs.filter { it.id != id }, items = s.items.filter { it.pack != id }, rev = s.rev + 1) }
        cleanUp()
    }

    // ---- A pack as a file --------------------------------------------------------------------

    /** Writes a pack as a zip: `pack.json`, `assets/` and `groups/`. */
    fun exportPack(id: String, to: OutputStream) {
        val s = _state.value
        val pack = s.packs.firstOrNull { it.id == id } ?: throw IOException("The pack is gone")
        val items = s.shown(id) // in the user's order, which is the one it's brought in with
        ZipOutputStream(to).use { zip ->
            fun put(name: String, write: (OutputStream) -> Unit) { zip.putNextEntry(ZipEntry(name)); write(zip); zip.closeEntry() }
            fun put(name: String, file: File) = put(name) { out -> file.inputStream().use { it.copyTo(out) } }
            // First, so a wrong file is noticed at once.
            put(PACK) { it.write(JSONObject().put("openinkPack", PACK_FORMAT).put("name", pack.name).put("items", JSONArray(items.map(LibraryIndex::itemJson))).toString().toByteArray()) }
            for (name in items.flatMap { it.files }.distinct()) File(assets, name).takeIf { it.isFile }?.let { put("assets/$name", it) }
            for (item in items) if (item.kind == LibraryKind.GROUP) {
                val dir = groupDir(item.id)
                dir.walkTopDown().filter { it.isFile }.forEach { put("groups/${item.id}/${it.relativeTo(dir).invariantSeparatorsPath}", it) }
            }
        }
    }

    class Imported(val pack: LibraryPack, val count: Int, val skipped: Int)

    /**
     * Brings in a zip of [exportPack] as a new pack. The file may come from anywhere: only names the
     * app writes are read, sizes are limited, pictures are named by their real contents, and items
     * that are incomplete are skipped.
     */
    fun importPack(from: InputStream): Imported {
        val incoming = File(root, "incoming").apply { deleteRecursively(); mkdirs() }
        try {
            var about: JSONObject? = null
            var left = MAX_IMPORT
            var files = 0
            ZipInputStream(from.buffered()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory || !ENTRY.matches(entry.name)) continue
                    if (++files > MAX_FILES) throw IOException("The file holds too many elements")
                    val target = File(incoming, entry.name)
                    target.parentFile?.mkdirs()
                    target.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val n = zip.read(buffer)
                            if (n < 0) break
                            left -= n
                            if (left < 0) throw IOException("The file is too big")
                            out.write(buffer, 0, n)
                        }
                    }
                    if (entry.name == PACK) about = runCatching { JSONObject(target.readText()) }.getOrNull()
                }
            }
            val info = about?.takeIf { it.has("openinkPack") } ?: throw IOException("This isn't an Openink pack")
            if (info.optInt("openinkPack") > PACK_FORMAT) throw IOException("This pack is from a newer version of Openink")
            val list = info.optJSONArray("items") ?: JSONArray()
            val pack = LibraryPack(newId(), _state.value.freePackName(LibraryIndex.cleanName(info.optString("name"), "Imported pack")), now())
            val at = now()
            val items = (0 until list.length()).mapNotNull { i ->
                val item = list.optJSONObject(i)?.let(LibraryIndex::item) ?: return@mapNotNull null
                runCatching { bringIn(item, incoming, pack.id, createdAt = at - i) }.getOrNull()
            }
            if (items.isEmpty() && list.length() > 0) throw IOException("Nothing in this pack could be read")
            change { it.copy(packs = it.packs + pack, items = it.items + items, rev = it.rev + 1) }
            return Imported(pack, items.size, list.length() - items.size)
        } finally {
            incoming.deleteRecursively()
            cleanUp()
        }
    }

    private fun bringIn(item: LibraryItem, incoming: File, pack: String, createdAt: Long): LibraryItem? {
        val names = item.files.associateWith { f -> File(incoming, "assets/$f").takeIf { it.isFile }?.let(::keep) ?: return null }
        val id = newId()
        if (item.kind == LibraryKind.GROUP) {
            val from = File(incoming, "groups/${item.id}")
            // Cleaned again: the file needn't have been written by this app.
            val elements = LibraryClean.renamed(LibraryClean.elements(ElementCodec.decode(File(from, OBJECTS).readText())), names)
            if (!File(from, INK).isFile) return null
            val dir = groupDir(id)
            from.copyRecursively(dir, overwrite = true)
            writeAtomically(File(dir, OBJECTS)) { it.write(ElementCodec.encode(elements).toByteArray()) }
        } else if (names.size != 1) return null
        return item.copy(id = id, pack = pack, files = names.values.distinct(), createdAt = createdAt, changedAt = now(), use = LibraryUse())
    }

    // ---- Backup ------------------------------------------------------------------------------

    /** The files of the user's items as "assets/name" and "groups/id/name". They never change once written. */
    fun backupFiles(): Map<String, File> {
        val items = _state.value.items
        return buildMap {
            for (name in items.flatMap { it.files }) File(assets, name).takeIf { it.isFile }?.let { put("assets/$name", it) }
            for (item in items) if (item.kind == LibraryKind.GROUP) {
                val dir = groupDir(item.id)
                dir.walkTopDown().filter { it.isFile && !it.name.endsWith(".tmp") }.forEach { put("groups/${item.id}/${it.relativeTo(dir).invariantSeparatorsPath}", it) }
            }
        }
    }

    /** Where a file of a backup goes; null for names the app doesn't make, and for files that are here already. */
    fun restoreTarget(path: String): File? = if (path == PACK || !ENTRY.matches(path)) null else File(root, path).takeIf { !it.exists() }

    /** Takes in the list of a backup, once its files are here. */
    fun merge(other: LibraryIndex) {
        change { s ->
            s.merged(other) { i -> i.files.all { File(assets, it).isFile } && (i.kind == LibraryKind.IMAGE || File(groupDir(i.id), OBJECTS).isFile && File(groupDir(i.id), INK).isFile) }
        }
        cleanUp()
    }

    companion object {
        const val INDEX = "library.json"
        private const val INK = "ink"
        private const val OBJECTS = "objects.json"
        private const val THUMB = "thumb.png"
        private const val PACK = "pack.json"
        private const val PACK_FORMAT = 1
        /** A picture's natural size on paper, as with Insert image. */
        private const val PT_PER_PX = 0.5f
        private const val MAX_IMPORT = 500L * 1024 * 1024
        private const val MAX_FILES = 20_000
        private val ENTRY = Regex("pack\\.json|assets/[0-9a-f]{64}\\.(png|jpg|webp|pdf)|groups/[A-Za-z0-9-]{1,64}/(ink|objects\\.json|thumb\\.png|notes/[A-Za-z0-9_-]{1,180}\\.ink)")

        fun hash(bytes: ByteArray): String = hash(bytes.inputStream())

        fun hash(input: InputStream): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        /** Reads at most [limit] bytes; more is an error. */
        fun readLimited(input: InputStream, limit: Int): ByteArray {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) return out.toByteArray()
                if (out.size() + n > limit) throw IOException("The picture is too big")
                out.write(buffer, 0, n)
            }
        }
    }
}
