package io.github.parthkinkar.openink.storage

import io.github.parthkinkar.openink.model.Element
import io.github.parthkinkar.openink.model.ImageElement
import io.github.parthkinkar.openink.model.LinkMarkElement
import io.github.parthkinkar.openink.model.PdfPageElement
import io.github.parthkinkar.openink.model.RecordingMarkElement
import io.github.parthkinkar.openink.model.ShapeElement
import io.github.parthkinkar.openink.model.StickyElement
import io.github.parthkinkar.openink.model.TaskMarkElement
import org.json.JSONArray
import org.json.JSONObject

/** An [IMAGE] is one picture (a sticker); a [GROUP] is ink and objects that stay editable when inserted. */
enum class LibraryKind { IMAGE, GROUP }

/**
 * Something in the elements library. Its size is in points. [files] are its pictures, named by their
 * contents, so the same picture is on the tablet once however many items use it.
 */
data class LibraryItem(
    val id: String,
    val kind: LibraryKind,
    val name: String,
    val pack: String,
    val tags: List<String> = emptyList(),
    val width: Float,
    val height: Float,
    val files: List<String> = emptyList(),
    val createdAt: Long = 0,
    /** When its name, tags or pack last changed: the newer one wins when a backup is brought back. */
    val changedAt: Long = createdAt,
    val use: LibraryUse = LibraryUse(),
) {
    val builtIn get() = id.startsWith(BUILT_IN)
    /** Not in the library: something copied lately, shown among the recent things ([ClipEntry.asItem]). */
    val copied get() = id.startsWith(COPY)

    companion object {
        /** Start of the ids of the app's own items and packs. */
        const val BUILT_IN = "openink:"
        const val COPY = "copy:"
    }
}

/**
 * How an item is used on this tablet. [place]: where the user put it in its pack, from 0; null = not
 * yet, so it's at the front, newest first. [hidden]: one of the app's own that was deleted.
 */
data class LibraryUse(val favourite: Boolean = false, val count: Int = 0, val at: Long = 0, val place: Int? = null, val hidden: Boolean = false)

data class LibraryPack(val id: String, val name: String, val createdAt: Long = 0, val changedAt: Long = createdAt) {
    val builtIn get() = id.startsWith(LibraryItem.BUILT_IN)
}

/** The list of the elements library. [items] and [packs] are the user's; the app's own come from [BuiltInElements]. */
data class LibraryIndex(
    val items: List<LibraryItem> = emptyList(),
    val packs: List<LibraryPack> = emptyList(),
    /** Use of the app's own items, by id. */
    val builtInUse: Map<String, LibraryUse> = emptyMap(),
    /** Goes up with every change worth backing up (not with mere use). */
    val rev: Long = 0,
) {
    /** The user's items and the app's own. */
    val all: List<LibraryItem> by lazy { items + BuiltInElements.items.map { it.copy(use = builtInUse[it.id] ?: LibraryUse()) } }
    /** What there is to see: without the app's own items that were deleted. */
    private val seen: List<LibraryItem> by lazy { all.filterNot { it.use.hidden } }
    val hiddenCount get() = all.count { it.use.hidden }
    fun item(id: String) = all.firstOrNull { it.id == id }
    fun pack(id: String) = packs.firstOrNull { it.id == id } ?: BuiltInElements.packs.firstOrNull { it.id == id }

    /**
     * What the panel shows for a chip ([RECENT], [FAVOURITES], [BUILT_IN] or the id of a pack). A
     * [query] looks through everything: each of its words must begin a word of the name, a tag or the pack.
     */
    fun shown(tab: String, query: String = ""): List<LibraryItem> {
        val words = wordsOf(query)
        if (words.isNotEmpty()) {
            return seen.filter { item ->
                val has = wordsOf(item.name) + item.tags.flatMap(::wordsOf) + wordsOf(pack(item.pack)?.name.orEmpty())
                words.all { w -> has.any { it.startsWith(w) } }
            }.sortedWith(compareByDescending<LibraryItem> { i -> wordsOf(i.name).any { it.startsWith(words.first()) } }.thenByDescending { it.use.count }.thenBy { it.name.lowercase() })
        }
        return when (tab) {
            RECENT -> seen.filter { it.use.at > 0 || !it.builtIn }
                .sortedWith(compareByDescending<LibraryItem> { maxOf(it.use.at, it.createdAt) }.thenByDescending { it.use.count }).take(MAX_RECENT)
            FAVOURITES -> seen.filter { it.use.favourite }.sortedWith(compareByDescending<LibraryItem> { it.use.count }.thenBy { it.name.lowercase() })
            BUILT_IN -> BuiltInElements.packs.flatMap { inPack(it.id) }
            else -> inPack(tab)
        }
    }

    /** [RECENT] with what was copied in the last days ([copies]), newest first. */
    fun recent(copies: List<LibraryItem>, now: Long): List<LibraryItem> =
        (shown(RECENT) + copies.filter { now - it.createdAt < COPIES_STAY }).sortedByDescending { maxOf(it.use.at, it.createdAt) }.take(MAX_RECENT)

    /** A pack in the order the user gave it. */
    private fun inPack(pack: String) = seen.filter { it.pack == pack }.sortedWith(compareBy<LibraryItem> { it.use.place ?: -1 }.thenByDescending { it.createdAt })

    /** [id] put where [target] is, which makes room for it; null = at the front. Only within a pack. */
    fun placed(id: String, target: String?): LibraryIndex {
        val item = seen.firstOrNull { it.id == id } ?: return this
        val ids = inPack(item.pack).map { it.id }
        val to = if (target == null) 0 else ids.indexOf(target)
        if (to < 0 || ids.indexOf(id) == to) return this
        val order = (ids - id).toMutableList().apply { add(to, id) }
        return order.foldIndexed(this) { i, s, one -> s.used(one) { it.copy(place = i) } }.copy(rev = rev + 1)
    }

    /** The chip to open with: [tab], unless its pack is gone. */
    fun tabOr(tab: String) = if (tab in TABS || packs.any { it.id == tab }) tab else BUILT_IN

    fun edit(id: String, change: (LibraryItem) -> LibraryItem) = copy(items = items.map { if (it.id == id) change(it) else it }, rev = rev + 1)

    fun used(id: String, change: (LibraryUse) -> LibraryUse) =
        if (id.startsWith(LibraryItem.BUILT_IN)) copy(builtInUse = builtInUse + (id to change(builtInUse[id] ?: LibraryUse())))
        else copy(items = items.map { if (it.id == id) it.copy(use = change(it.use)) else it })

    /** A name no pack has yet: "Biology", "Biology 2"… */
    fun freePackName(name: String): String {
        val taken = (packs + BuiltInElements.packs).map { it.name.lowercase() }.toSet()
        val base = name.trim().ifEmpty { "Pack" }
        return generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base $it" }.first { it.lowercase() !in taken }
    }

    /** With what a backup holds taken in: things that aren't here yet, and newer names, tags and packs. */
    fun merged(other: LibraryIndex, hasFiles: (LibraryItem) -> Boolean): LibraryIndex {
        val ours = items.associateBy { it.id }
        val theirs = other.items.associateBy { it.id }
        val packsHere = packs.associateBy { it.id }
        val allPacks = packs.map { p -> other.packs.firstOrNull { it.id == p.id && it.changedAt > p.changedAt } ?: p } + other.packs.filter { it.id !in packsHere }
        val known = allPacks.map { it.id }.toSet()
        val next = items.map { i -> theirs[i.id]?.takeIf { it.changedAt > i.changedAt }?.let { i.copy(name = it.name, tags = it.tags, pack = it.pack, changedAt = it.changedAt) } ?: i } +
            other.items.filter { it.id !in ours && it.pack in known && hasFiles(it) }
        return copy(items = next, packs = allPacks, builtInUse = other.builtInUse + builtInUse, rev = rev + 1)
    }

    fun toJson(): JSONObject = JSONObject()
        .put("format", FORMAT)
        .put("rev", rev)
        .put("packs", JSONArray(packs.map { JSONObject().put("id", it.id).put("name", it.name).put("createdAt", it.createdAt).put("changedAt", it.changedAt) }))
        .put("items", JSONArray(items.map { itemJson(it).apply { putUse(it.use) } }))
        .put("builtIn", JSONObject().apply { builtInUse.toSortedMap().forEach { (id, u) -> put(id, JSONObject().apply { putUse(u) }) } })

    companion object {
        const val FORMAT = 1
        const val RECENT = "recent"
        const val FAVOURITES = "favourites"
        const val BUILT_IN = "built-in"
        val TABS = listOf(RECENT, FAVOURITES, BUILT_IN)
        private const val MAX_RECENT = 60
        /** How long a copy is among the recent things: three days. */
        const val COPIES_STAY = 3 * 24 * 60 * 60 * 1000L
        private const val MAX_NAME = 80
        private const val MAX_TAGS = 20

        /** Ids and file names become paths: only what the app makes itself. */
        val SAFE_ID = Regex("[A-Za-z0-9-]{1,64}")
        val SAFE_FILE = Regex("[0-9a-f]{64}\\.(png|jpg|webp|pdf)")

        private fun wordsOf(text: String) = text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

        fun cleanName(name: String, orElse: String = "Element") = name.trim().replace(Regex("\\s+"), " ").take(MAX_NAME).ifEmpty { orElse }

        /** "exam, Biology #cells" → exam, biology, cells. */
        fun tagsOf(text: String) = text.split(',', '#', ';', '\n').map { it.trim().lowercase().take(MAX_NAME) }.filter { it.isNotEmpty() }.distinct().take(MAX_TAGS)

        fun itemJson(i: LibraryItem): JSONObject = JSONObject()
            .put("id", i.id).put("kind", i.kind.name).put("name", i.name).put("pack", i.pack).put("tags", JSONArray(i.tags))
            .put("w", i.width.toDouble()).put("h", i.height.toDouble()).put("files", JSONArray(i.files))
            .put("createdAt", i.createdAt).put("changedAt", i.changedAt)

        private fun JSONObject.putUse(u: LibraryUse) {
            if (u.favourite) put("favourite", true)
            if (u.count > 0) put("uses", u.count)
            if (u.at > 0) put("usedAt", u.at)
            u.place?.let { put("place", it) }
            if (u.hidden) put("hidden", true)
        }

        private fun use(o: JSONObject) = LibraryUse(o.optBoolean("favourite"), o.optInt("uses").coerceAtLeast(0), o.optLong("usedAt"), if (o.has("place")) o.optInt("place").coerceAtLeast(0) else null, o.optBoolean("hidden"))

        private fun JSONArray?.strings() = if (this == null) emptyList() else (0 until length()).map { getString(it) }

        /** Null for anything that isn't an item this version can use. */
        fun item(o: JSONObject): LibraryItem? = runCatching {
            LibraryItem(
                id = o.getString("id").also { require(SAFE_ID.matches(it)) },
                kind = LibraryKind.valueOf(o.getString("kind")),
                name = cleanName(o.optString("name")), pack = o.getString("pack"),
                tags = tagsOf(o.optJSONArray("tags").strings().joinToString(",")),
                width = size(o, "w"), height = size(o, "h"),
                files = o.optJSONArray("files").strings().onEach { require(SAFE_FILE.matches(it)) },
                createdAt = o.optLong("createdAt"), changedAt = o.optLong("changedAt", o.optLong("createdAt")), use = use(o),
            )
        }.getOrNull()

        private fun size(o: JSONObject, key: String) = o.getDouble(key).toFloat().also { require(it.isFinite() && it > 0f && it < 100_000f) }

        /** Throws for text that isn't an index (or is from a newer version). */
        fun parse(o: JSONObject): LibraryIndex {
            require(o.optInt("format", 1) <= FORMAT) { "Written by a newer version of Openink" }
            fun objects(key: String) = o.getJSONArray(key).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
            val packs = objects("packs").mapNotNull { p ->
                val id = p.optString("id")
                if (SAFE_ID.matches(id)) LibraryPack(id, cleanName(p.optString("name"), "Pack"), p.optLong("createdAt"), p.optLong("changedAt", p.optLong("createdAt"))) else null
            }
            val builtIn = o.optJSONObject("builtIn")
            return LibraryIndex(
                items = objects("items").mapNotNull(::item), packs = packs,
                builtInUse = builtIn?.keys()?.asSequence()?.associateWith { use(builtIn.getJSONObject(it)) }.orEmpty(), rev = o.optLong("rev"),
            )
        }
    }
}

/** Makes objects independent of the notebook they come from. */
object LibraryClean {
    /**
     * Without what only makes sense in the notebook it was in: links to pages and notebooks (web and
     * email links stay), ticks of tasks, placed recordings, and what a sticky note is about.
     */
    fun elements(elements: List<Element>): List<Element> {
        val kept = elements.filterNot { it is TaskMarkElement || it is RecordingMarkElement || it is LinkMarkElement && it.url == null }
        val ids = kept.map { it.id }.toSet()
        return kept.map { e ->
            when (e) {
                is StickyElement -> if (e.link == null) e else e.copy(link = null)
                is ShapeElement -> if (e.moment == null) e else e.copy(moment = null)
                is LinkMarkElement -> e.copy(targetNotebookId = "", targetPageId = null, targetY = null, targetX = null, targetZoom = null, targetPageTopOffset = 0f, members = e.members.filter { it in ids })
                else -> e
            }
        }
    }

    /** With other names for its pictures; objects whose picture isn't in [names] are left out. */
    fun renamed(elements: List<Element>, names: Map<String, String>): List<Element> = elements.mapNotNull { e ->
        when (e) {
            is ImageElement -> names[e.asset]?.let { e.copy(asset = it) }
            is PdfPageElement -> names[e.asset]?.let { e.copy(asset = it) }
            else -> e
        }
    }
}

/** How big something from the library is put on the page. */
object LibraryPlacing {
    /** Looks the same size on the screen at every zoom ([zoom] 1 = 100%), and fits in 60% of what's visible ([viewW] × [viewH] points). */
    fun scale(width: Float, height: Float, zoom: Float, viewW: Float, viewH: Float): Float {
        if (width <= 0f || height <= 0f) return 1f
        return minOf(1f / zoom.coerceIn(0.01f, 100f), viewW * SHARE / width, viewH * SHARE / height).takeIf { it.isFinite() && it > 0f } ?: 1f
    }

    private const val SHARE = 0.6f
}
