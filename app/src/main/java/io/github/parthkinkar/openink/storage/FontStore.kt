package io.github.parthkinkar.openink.storage

import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.fonts.FontFamily
import android.graphics.fonts.FontStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.charset.Charset
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** Something the user can be told in the words of [message]. */
class FontException(message: String) : IOException(message)

/**
 * A font the user added. [id] comes from the file's contents, so the same font has the same id on every
 * tablet; one downloaded from Google Fonts ([google]) has it from its name, and has files of its own
 * for [faces] besides the regular letters.
 */
data class OwnFont(val id: String, val name: String, val addedAt: Long, val google: Boolean = false, val faces: Set<FontFace> = emptySet()) {
    /** What its files are called, here and in Drive: the id, and "id-b" for the bold letters. */
    val files: List<String> get() = listOf(id) + faces.sorted().map { "$id-${it.suffix}" }
}

/**
 * The user's own fonts: `files/fonts/fonts.json` and a file per font beside it. Synced through Drive
 * like the page templates. A font from Google Fonts can have several files (see [OwnFont.files]). The list is changed on the main thread and written on the disk thread; a
 * font's file is complete before the font is in the list.
 */
class FontStore(private val dir: File, private val scope: CoroutineScope) {
    data class State(val fonts: List<OwnFont> = emptyList(), val deleted: Map<String, Long> = emptyMap(), val rev: Long = 0)

    private val index = File(dir, "fonts.json")
    private val _state = MutableStateFlow(runCatching { if (index.exists()) parse(JSONObject(index.readText())) else State() }.getOrElse { State() })
    val state: StateFlow<State> = _state.asStateFlow()

    /** After a change made here (asks for a sync). */
    var onChanged: () -> Unit = {}

    /** The file called [name] in [OwnFont.files]. */
    fun file(name: String) = File(dir, "$name.font")

    private val _looks = MutableStateFlow(0)
    /** Goes up whenever text may look different: a font was added, deleted or arrived from Drive. */
    val looks: StateFlow<Int> = _looks.asStateFlow()

    private val loaded = ConcurrentHashMap<String, Typeface>()

    /** The font for drawing, or null if it's deleted or not here yet. */
    fun typeface(id: String): Typeface? {
        loaded[id]?.let { return it }
        val font = _state.value.fonts.firstOrNull { it.id == id } ?: return null
        return (if (font.google) family(font) else read(file(id)))?.also { loaded[id] = it }
    }

    /** All its files as one font: Android then picks the bold or italic letters, and makes up those that have no file. */
    private fun family(font: OwnFont): Typeface? = runCatching {
        fun part(name: String, face: FontFace) = Font.Builder(file(name))
            .setWeight(if (face.bold) FontStyle.FONT_WEIGHT_BOLD else FontStyle.FONT_WEIGHT_NORMAL)
            .setSlant(if (face.italic) FontStyle.FONT_SLANT_ITALIC else FontStyle.FONT_SLANT_UPRIGHT).build()
        val family = FontFamily.Builder(part(font.id, FontFace.REGULAR))
        for (face in font.faces) "${font.id}-${face.suffix}".let { if (file(it).exists()) family.addFont(part(it, face)) }
        Typeface.CustomFallbackBuilder(family.build()).setSystemFallback("sans-serif").build()
    }.getOrNull()

    private fun change(edit: (State) -> State) {
        val s = _state.value
        val next = edit(s).copy(rev = s.rev + 1)
        _state.value = next
        scope.launch(DiskDispatcher) { dir.mkdirs(); writeAtomically(index) { it.write(toJson(next).put("rev", next.rev).toString().toByteArray()) } }
        _looks.value++
    }

    /** Adds the font read from [input] ([fileName] names it if it has no name of its own). Call on the main thread. */
    suspend fun add(input: InputStream, fileName: String): OwnFont {
        val font = withContext(Dispatchers.IO) {
            dir.mkdirs()
            val part = File.createTempFile("font", ".part", dir)
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                part.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > MAX_BYTES) throw FontException("This font is too big (over ${MAX_BYTES / 1_000_000} MB).")
                        digest.update(buffer, 0, n)
                        out.write(buffer, 0, n)
                    }
                }
                val head = part.inputStream().use { i -> ByteArray(4).also { i.read(it) } }
                if (!FontName.isFont(head) || read(part) == null) throw FontException("This isn't a font Openink can use. It takes .ttf and .otf files.")
                val id = digest.digest().take(16).joinToString("") { "%02x".format(it) }
                if (!part.renameTo(file(id))) throw FontException("Can't save the font.")
                val name = FontName.of(file(id).readBytes()) ?: fileName.substringBeforeLast('.')
                OwnFont(id, name.trim().take(80).ifBlank { "Font" }, System.currentTimeMillis())
            } finally {
                part.delete()
            }
        }
        _state.value.fonts.firstOrNull { it.id == font.id }?.let { return it }
        change { it.copy(fonts = it.fonts + font, deleted = it.deleted - font.id) }
        onChanged()
        return font
    }

    /** Adds a font from Google Fonts out of its downloaded [files]. Call on the main thread. */
    suspend fun addGoogle(font: GoogleFont, files: Map<FontFace, File>) {
        withContext(Dispatchers.IO) {
            dir.mkdirs()
            for (f in files.values) if (read(f) == null) throw FontException("This font can't be used on this tablet.")
            for ((face, f) in files) {
                val target = file(if (face == FontFace.REGULAR) font.id else "${font.id}-${face.suffix}")
                if (!f.renameTo(target)) throw FontException("Can't save the font.")
            }
        }
        loaded.remove(font.id)
        change { s ->
            val added = OwnFont(font.id, font.name, System.currentTimeMillis(), google = true, faces = files.keys - FontFace.REGULAR)
            s.copy(fonts = s.fonts.filter { it.id != font.id } + added, deleted = s.deleted - font.id)
        }
        onChanged()
    }

    /** Text in this font shows in Sans from now on, until the font is added again. */
    fun delete(id: String) {
        change { s -> s.copy(fonts = s.fonts.filter { it.id != id }, deleted = s.deleted + (id to System.currentTimeMillis())) }
        removeFiles(listOf(id))
        onChanged()
    }

    private fun removeFiles(ids: Collection<String>) {
        ids.forEach(loaded::remove)
        scope.launch(DiskDispatcher) { for (id in ids) if (_state.value.fonts.none { it.id == id }) FontFace.entries.forEach { file(if (it == FontFace.REGULAR) id else "$id-${it.suffix}").delete() } }
    }

    /** Takes in another tablet's list. */
    fun merge(remote: State) {
        val local = _state.value
        val merged = merged(local, remote)
        if (merged.fonts == local.fonts && merged.deleted == local.deleted) return
        change { merged }
        removeFiles(local.fonts.map { it.id } - merged.fonts.map { it.id }.toSet())
    }

    /** A font's file came from Drive. */
    fun arrived() {
        loaded.clear() // bold letters may have come after the regular ones
        _looks.value++
    }

    companion object {
        const val MAX_BYTES = 40_000_000L
        private val ID = Regex("[0-9a-f]{32}")

        private fun read(file: File): Typeface? = if (!file.exists()) null else runCatching { Typeface.Builder(file).build() }.getOrNull()

        /** Both lists together. A font can be added again after it was deleted, so the later of the two counts. */
        fun merged(local: State, remote: State): State {
            val deleted = HashMap(local.deleted)
            for ((id, at) in remote.deleted) deleted[id] = maxOf(at, deleted[id] ?: 0)
            val byId = LinkedHashMap<String, OwnFont>()
            for (f in local.fonts + remote.fonts) if ((byId[f.id]?.addedAt ?: -1) < f.addedAt) byId[f.id] = f
            val kept = byId.values.filter { it.addedAt > (deleted[it.id] ?: -1) }.sortedWith(compareBy({ it.addedAt }, { it.id }))
            return State(kept, deleted - kept.map { it.id }.toSet(), local.rev)
        }

        fun toJson(s: State): JSONObject = JSONObject().put("version", 1)
            .put("fonts", JSONArray(s.fonts.map { JSONObject().put("id", it.id).put("name", it.name).put("addedAt", it.addedAt).apply { if (it.google) put("google", true).put("faces", JSONArray(it.faces.sorted().map(FontFace::suffix))) } }))
            .put("deleted", JSONObject().apply { for ((id, at) in s.deleted.toSortedMap()) put(id, at) })

        private fun faces(a: JSONArray?): Set<FontFace> =
            (0 until (a?.length() ?: 0)).mapNotNull { i -> FontFace.entries.firstOrNull { it != FontFace.REGULAR && it.suffix == a!!.optString(i) } }.toSet()

        fun parse(o: JSONObject): State {
            val all = o.optJSONArray("fonts")
            val deleted = o.optJSONObject("deleted")
            return State(
                (0 until (all?.length() ?: 0)).mapNotNull { i ->
                    val f = all!!.getJSONObject(i)
                    f.optString("id").takeIf(ID::matches)?.let { OwnFont(it, f.optString("name").take(80).ifBlank { "Font" }, f.optLong("addedAt"), f.optBoolean("google"), faces(f.optJSONArray("faces"))) }
                },
                deleted?.keys()?.asSequence()?.filter(ID::matches)?.associateWith { deleted.getLong(it) }.orEmpty(), o.optLong("rev"),
            )
        }
    }
}

/** Reads a font's own name out of a .ttf or .otf file (no Android types: unit-tested). */
object FontName {
    /** TrueType or OpenType, by the first four bytes of the file. */
    fun isFont(head: ByteArray): Boolean = head.size >= 4 &&
        (head.take(4) == listOf<Byte>(0, 1, 0, 0) || String(head, 0, 4, Charsets.ISO_8859_1).let { it == "OTTO" || it == "true" })

    /** The full name ("Lora Bold"), in English if there is one; null without any or in a broken file. */
    fun of(b: ByteArray): String? = runCatching {
        fun u16(at: Int) = (b[at].toInt() and 0xFF shl 8) or (b[at + 1].toInt() and 0xFF)
        fun u32(at: Int) = (u16(at) shl 16) or u16(at + 2)
        val table = (0 until u16(4)).map { 12 + it * 16 }.first { String(b, it, 4, Charsets.ISO_8859_1) == "name" }.let { u32(it + 8) }
        val strings = table + u16(table + 4)
        var best: String? = null
        var bestRank = 0
        for (i in 0 until u16(table + 2)) {
            val r = table + 6 + i * 12
            val platform = u16(r)
            val id = u16(r + 6)
            if (id != FULL_NAME && id != FAMILY) continue
            val charset: Charset = when (platform) { 0, 3 -> Charsets.UTF_16BE; 1 -> Charsets.ISO_8859_1; else -> continue }
            val english = platform == 3 && u16(r + 4) == ENGLISH_US || platform == 1 && u16(r + 4) == 0
            val rank = (if (id == FULL_NAME) 4 else 0) + (if (english) 2 else 0) + (if (platform != 1) 1 else 0) + 1
            if (rank <= bestRank) continue
            val name = String(b, strings + u16(r + 10), u16(r + 8), charset).filter { !it.isISOControl() }.trim()
            if (name.isNotEmpty()) { best = name; bestRank = rank }
        }
        best
    }.getOrNull()

    private const val FAMILY = 1
    private const val FULL_NAME = 4
    private const val ENGLISH_US = 0x409
}
