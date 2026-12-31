package io.github.parthkinkar.openink.storage

import androidx.ink.strokes.Stroke
import io.github.parthkinkar.openink.canvas.InkMarks
import io.github.parthkinkar.openink.model.Element
import io.github.parthkinkar.openink.model.ImageElement
import io.github.parthkinkar.openink.model.NOTES_LAYER_ID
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
 * [DiskDispatcher], except the long ones ([unpack], [exportPack]); files are complete before their
 * item is in the list.
 *
 * A list that can't be read (damaged, or from a newer version) is put aside as `library.json.damaged-<time>`
 * with `library.json.kept-<time>`, the files that were there then. Those are never deleted and stay
 * in the backup, and the list is taken in again as soon as it can be read.
 */
class ElementLibrary(
    private val root: File,
    /** A smaller version of a picture that's too big to draw, and its type; null when it's fine. Throws for what isn't a picture. */
    private val fitted: (File) -> Pair<ByteArray, String>? = { null },
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val index = File(root, INDEX)
    val assets = File(root, "assets")
    private val groups = File(root, "groups")

    private val _state = MutableStateFlow(LibraryIndex())
    val state: StateFlow<LibraryIndex> = _state.asStateFlow()

    /** The list was read, so an empty one really means that there's nothing, and what's here can be backed up. */
    @Volatile var ready = false
        private set

    /** Reads the list and removes files nothing uses (call once). A list that can't be read is put aside. */
    fun load() {
        if (index.exists()) {
            val read = runCatching { LibraryIndex.parse(JSONObject(index.readText())) }.getOrNull()
            if (read != null) _state.value = read
            else {
                val aside = File(root, "$DAMAGED${now()}")
                if (!index.renameTo(aside)) return // not over a list that's still there
                runCatching { File(root, NOTE).writeText("") }
            }
        }
        // What an import or a restore that was cut off left behind.
        root.listFiles()?.forEach { if (it.name == RESTORING || it.name.startsWith(INCOMING)) it.deleteRecursively() }
        // A full disk mustn't stop the app from starting.
        runCatching { recover(); cleanUp() }
        ready = true
    }

    // ---- Lists that couldn't be read ---------------------------------------------------------

    private fun asides() = root.listFiles()?.filter { it.name.startsWith(DAMAGED) }.orEmpty()
    private fun keptOf(aside: File) = File(root, KEPT + aside.name.removePrefix(DAMAGED))
    private fun present() = assets.list().orEmpty().map { "assets/$it" } + groups.list().orEmpty().map { "groups/$it" }

    /** What belongs to lists put aside; null when that isn't known, and then it can be anything. */
    private fun kept(): Set<String>? = asides().flatMap { a -> keptOf(a).takeIf { it.isFile }?.readLines() ?: return null }.toSet()

    /** Takes in the lists put aside that can be read by now, and notes down what belongs to the others. */
    private fun recover() {
        for (aside in asides()) {
            val list = runCatching { LibraryIndex.parse(JSONObject(aside.readText())) }.getOrNull()
            if (list != null) {
                change { it.merged(list, ::hasFiles) }
                aside.delete(); keptOf(aside).delete()
            } else if (!keptOf(aside).exists()) writeAtomically(keptOf(aside)) { it.write(present().joinToString("\n").toByteArray()) }
        }
    }

    /** Whether the user still has to be told that a list couldn't be read. Only says so once. */
    fun takeNote(): Boolean = File(root, NOTE).delete()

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

    private fun hasFiles(i: LibraryItem) = i.files.all { File(assets, it).isFile } &&
        (i.kind == LibraryKind.IMAGE || File(groupDir(i.id), OBJECTS).isFile && File(groupDir(i.id), INK).isFile)

    private fun keep(source: File): String? {
        val type = source.extension.lowercase().let { if (it == "jpeg") "jpg" else it }
        val name = "${source.inputStream().use(::hash)}.$type"
        if (!LibraryIndex.SAFE_FILE.matches(name)) return null
        val file = File(assets, name)
        if (!file.exists() || file.length() != source.length()) writeAtomically(file) { out -> source.inputStream().use { it.copyTo(out) } }
        return name
    }

    /** Deletes pictures and groups no item uses, but not what belongs to a list that was put aside. */
    fun cleanUp() {
        val kept = kept() ?: return
        val items = _state.value.items
        val used = items.flatMap { it.files }.toSet()
        val ids = items.filter { it.kind == LibraryKind.GROUP }.map { it.id }.toSet()
        assets.listFiles()?.forEach { if (it.name !in used && "assets/${it.name}" !in kept) it.delete() }
        groups.listFiles()?.forEach { if (it.name !in ids && "groups/${it.name}" !in kept) it.deleteRecursively() }
    }

    // ---- Adding ------------------------------------------------------------------------------

    /** Adds a finished picture ([type] png, jpg or webp). The same picture in the same pack is only there once. */
    fun addImage(bytes: ByteArray, type: String, widthPx: Int, heightPx: Int, name: String, pack: String, tags: List<String> = emptyList()): LibraryItem {
        val file = keep(bytes, type)
        _state.value.items.firstOrNull { it.kind == LibraryKind.IMAGE && it.pack == pack && it.files == listOf(file) }?.let { return it }
        val pt = minOf(PT_PER_PX, STICKER_PT / maxOf(widthPx, heightPx, 1))
        val item = LibraryItem(newId(), LibraryKind.IMAGE, LibraryIndex.cleanName(name, "Sticker"), pack, tags, widthPx * pt, heightPx * pt, listOf(file), now())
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
        // Reusable content belongs to a pack, not a notebook-specific layer. Insertion
        // will assign everything to the destination notebook’s active editable layer.
        val clean = LibraryClean.elements(elements).map { it.withLayer(NOTES_LAYER_ID) }
        val names = clean.flatMap { it.assetFiles }.distinct().mapNotNull { asset ->
            val source = sourceAssets?.let { File(it, asset) }?.takeIf { it.isFile } ?: return@mapNotNull null
            keep(source)?.let { asset to it }
        }.toMap()
        val kept = LibraryClean.renamed(clean, names)
        if (strokes.isEmpty() && kept.isEmpty()) return null
        val badges = kept.map { it.id }.toSet()
        for (s in strokes) {
            // These strokes are private selection/clipboard copies, not notebook originals.
            // Forget notebook-only membership and recording/link associations.
            InkMarks.setLayer(s, NOTES_LAYER_ID)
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

    /** Writes a pack as a zip: `pack.json`, `assets/` and `groups/`. Can take long: not on [DiskDispatcher]. */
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
                if (!File(dir, OBJECTS).isFile) throw IOException("“${item.name}” was deleted meanwhile")
                dir.walkTopDown().filter { it.isFile }.forEach { put("groups/${item.id}/${it.relativeTo(dir).invariantSeparatorsPath}", it) }
            }
        }
    }

    class Imported(val pack: LibraryPack, val count: Int, val skipped: Int)

    /** A pack that was read and checked ([unpack]), but isn't in the library yet ([add]). */
    class Unpacked internal constructor(private val dir: File, internal val pack: LibraryPack, internal val items: List<LibraryItem>, internal val skipped: Int) {
        internal val out get() = File(dir, OUT)
        /** Removes what's left of it. */
        fun delete() { dir.deleteRecursively() }
    }

    /**
     * Reads a zip of [exportPack] and gets everything in it ready. The file may come from anywhere:
     * only names the app writes are read, sizes are limited, every file is used once at most, pictures
     * are named by their real contents and made smaller if they're too big to draw, and items that are
     * incomplete are skipped. Can take long: not on [DiskDispatcher].
     */
    fun unpack(from: InputStream): Unpacked {
        val dir = File(root, "$INCOMING-${newId()}").apply { mkdirs() }
        try {
            val incoming = File(dir, "in")
            unzip(from, incoming)
            val about = File(incoming, PACK).takeIf { it.isFile && it.length() <= MAX_TEXT }?.let { f -> runCatching { JSONObject(f.readText()) }.getOrNull() }
            val info = about?.takeIf { it.has("openinkPack") } ?: throw IOException("This isn't an Openink pack")
            if (info.optInt("openinkPack") > PACK_FORMAT) throw IOException("This pack is from a newer version of Openink")
            val list = info.optJSONArray("items") ?: JSONArray()
            if (list.length() > MAX_FILES) throw IOException("The file holds too many elements")
            val pack = LibraryPack(newId(), LibraryIndex.cleanName(info.optString("name"), "Imported pack"), now())
            val at = now()
            val out = File(dir, OUT)
            // Each picture is only looked at once, however many items show it.
            val pictures = HashMap<String, String?>()
            val items = (0 until list.length()).mapNotNull { i ->
                val item = list.optJSONObject(i)?.let(LibraryIndex::item) ?: return@mapNotNull null
                val names = item.files.associateWith { f ->
                    if (f !in pictures) pictures[f] = runCatching { picture(File(incoming, "assets/$f"), out) }.getOrNull()
                    pictures[f] ?: return@mapNotNull null
                }
                val id = newId()
                val whole = if (item.kind == LibraryKind.GROUP) runCatching { group(File(incoming, "groups/${item.id}"), File(out, "groups/$id"), names) }.getOrDefault(false) else names.size == 1
                if (!whole) return@mapNotNull null
                item.copy(id = id, pack = pack.id, files = names.values.distinct(), createdAt = at - i, changedAt = at, use = LibraryUse())
            }
            if (items.isEmpty() && list.length() > 0) throw IOException("Nothing in this pack could be read")
            return Unpacked(dir, pack, items, list.length() - items.size)
        } catch (e: Throwable) {
            dir.deleteRecursively()
            throw e
        }
    }

    private fun unzip(from: InputStream, to: File) {
        var left = MAX_IMPORT
        var files = 0
        ZipInputStream(from.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory || !ENTRY.matches(entry.name)) continue
                if (++files > MAX_FILES) throw IOException("The file holds too many elements")
                val target = File(to, entry.name)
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
                    out.fd.sync() // it's moved into the library as it is
                }
            }
        }
    }

    /** Puts a picture of a pack in [out], under the name of its contents; null when it isn't there. */
    private fun picture(file: File, out: File): String? {
        if (!file.isFile) return null
        val small = if (file.extension == "pdf") null else fitted(file)
        val name = if (small != null) "${hash(small.first)}.${small.second}" else "${file.inputStream().use(::hash)}.${file.extension}"
        val to = File(out, "assets/$name")
        if (small == null) moveIn(file, to) else if (!to.exists()) writeAtomically(to) { it.write(small.first) }
        return name
    }

    /** Moves the files of an element of a pack [to] its new place. False when it isn't whole, or was used already. */
    private fun group(from: File, to: File, names: Map<String, String>): Boolean {
        val objects = File(from, OBJECTS)
        if (!File(from, INK).isFile || !objects.isFile || objects.length() > MAX_TEXT) return false
        // Cleaned again: the file needn't have been written by this app.
        val elements = LibraryClean.renamed(LibraryClean.elements(ElementCodec.decode(objects.readText())), names)
        moveIn(from, to)
        writeAtomically(File(to, OBJECTS)) { it.write(ElementCodec.encode(elements).toByteArray()) }
        return true
    }

    /** Puts an [Unpacked] pack in the library. Quick: its files are only moved. */
    fun add(from: Unpacked): Imported {
        try {
            for (kind in listOf(assets, groups)) File(from.out, kind.name).listFiles()?.forEach { moveIn(it, File(kind, it.name)) }
            val pack = from.pack.copy(name = _state.value.freePackName(from.pack.name))
            change { it.copy(packs = it.packs + pack, items = it.items + from.items, rev = it.rev + 1) }
            return Imported(pack, from.items.size, from.skipped)
        } finally {
            cleanUp()
        }
    }

    // ---- Backup ------------------------------------------------------------------------------

    /** The files of the user's items as "assets/name" and "groups/id/name", and lists put aside with theirs. They never change once written. */
    fun backupFiles(): Map<String, File> {
        val items = _state.value.items
        val asides = asides()
        val more = if (asides.isEmpty()) emptyList() else kept() ?: present()
        return buildMap {
            for (name in items.flatMap { it.files } + more.filter { it.startsWith("assets/") }.map { it.removePrefix("assets/") })
                File(assets, name).takeIf { it.isFile && !it.name.endsWith(".tmp") }?.let { put("assets/$name", it) }
            for (id in items.filter { it.kind == LibraryKind.GROUP }.map { it.id } + more.filter { it.startsWith("groups/") }.map { it.removePrefix("groups/") }) {
                val dir = groupDir(id)
                dir.walkTopDown().filter { it.isFile && !it.name.endsWith(".tmp") }.forEach { put("groups/$id/${it.relativeTo(dir).invariantSeparatorsPath}", it) }
            }
            for (file in asides.flatMap { listOf(it, keptOf(it)) }) if (file.isFile) put(file.name, file)
        }
    }

    /**
     * Where a file of a backup goes; null for names the app doesn't make, and for files that are here
     * already. It waits in a folder of its own, where nothing counts as left over, until [merge].
     */
    fun restoreTarget(path: String): File? =
        if (path == PACK || !ENTRY.matches(path) && !ASIDE.matches(path) || File(root, path).exists()) null else File(root, "$RESTORING/$path").takeIf { !it.exists() }

    /** Takes in the list of a backup ([LibraryIndex.toJson]) and the files that came with it. One that can't be read is put aside with them. */
    fun merge(list: String) {
        val waiting = File(root, RESTORING)
        waiting.walkTopDown().filter { it.isFile && !it.name.endsWith(".tmp") }.forEach { moveIn(it, File(root, it.relativeTo(waiting).path)) }
        waiting.deleteRecursively()
        val other = runCatching { LibraryIndex.parse(JSONObject(list)) }.getOrNull()
        if (other != null) change { it.merged(other, ::hasFiles) }
        else if (asides().none { it.readText() == list }) {
            writeAtomically(File(root, "$DAMAGED${now()}")) { it.write(list.toByteArray()) }
            runCatching { File(root, NOTE).writeText("") }
        }
        recover()
        cleanUp()
    }

    /** Moves a finished file, or a folder of them, to its place here, unless that's taken. */
    private fun moveIn(from: File, to: File) {
        if (to.exists()) return
        to.parentFile?.mkdirs()
        if (!from.renameTo(to)) throw IOException("Could not save ${to.name}")
    }

    companion object {
        const val INDEX = "library.json"
        private const val DAMAGED = "$INDEX.damaged-"
        private const val KEPT = "$INDEX.kept-"
        /** There while the user doesn't know yet that a list couldn't be read. */
        private const val NOTE = "unread"
        private const val RESTORING = "restoring"
        private const val INCOMING = "incoming"
        private val ASIDE = Regex("library\\.json\\.(damaged|kept)-[0-9]{1,19}")
        private const val INK = "ink"
        private const val OBJECTS = "objects.json"
        private const val THUMB = "thumb.png"
        private const val PACK = "pack.json"
        private const val OUT = "out"
        private const val PACK_FORMAT = 1
        /** A picture's natural size on paper, as with Insert image. */
        private const val PT_PER_PX = 0.5f
        /** Longest side of an imported picture on the page, about a quarter of A4's width: it's a symbol, not a full picture. */
        private const val STICKER_PT = 160f
        private const val MAX_IMPORT = 500L * 1024 * 1024
        private const val MAX_FILES = 20_000
        /** The list of a pack, or the objects of one element: read into memory at once. */
        private const val MAX_TEXT = 32L * 1024 * 1024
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
