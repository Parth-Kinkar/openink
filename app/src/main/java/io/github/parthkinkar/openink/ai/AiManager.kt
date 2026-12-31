package io.github.parthkinkar.openink.ai

import android.content.Context
import android.graphics.RectF
import android.util.Log
import io.github.parthkinkar.openink.canvas.ElementGeometry
import io.github.parthkinkar.openink.canvas.InkMarks
import io.github.parthkinkar.openink.canvas.PendingLayerReads
import io.github.parthkinkar.openink.canvas.readVisibilityKey
import io.github.parthkinkar.openink.canvas.signatureMatchesVisibility
import io.github.parthkinkar.openink.canvas.visibleReadOrder
import io.github.parthkinkar.openink.canvas.visibleSignature
import io.github.parthkinkar.openink.model.LayerPolicy
import io.github.parthkinkar.openink.model.LayerRegistry
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.model.PdfBackground
import io.github.parthkinkar.openink.model.TextElement
import io.github.parthkinkar.openink.canvas.PdfPageSource
import io.github.parthkinkar.openink.settings.SettingsRepository
import io.github.parthkinkar.openink.storage.ElementCodec
import io.github.parthkinkar.openink.storage.LibraryRepository
import io.github.parthkinkar.openink.storage.NotebookStore
import io.github.parthkinkar.openink.sync.OpenNotebooks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** Whether a model can be used. */
enum class ModelState { OFF, DOWNLOADING, READY, FAILED }

data class AiState(
    val handwriting: ModelState = ModelState.OFF,
    val pdfText: ModelState = ModelState.OFF,
    /** What went wrong with the last download, if anything. */
    val error: String? = null,
    /** Notebooks being read right now: [done] of [total]; total 0 = idle. */
    val done: Int = 0,
    val total: Int = 0,
    /** Bumped whenever the search index changes, so open searches refresh. */
    val indexVersion: Int = 0,
)

/**
 * Handwriting recognition and search. Everything runs on the tablet. Typed text boxes are always
 * searchable; handwriting and PDF text only after the user switches recognition on in Settings,
 * which is also the only time a model is downloaded from Google.
 *
 * The index is built in the background while the app is running: changed notebooks are read again,
 * a few seconds after the change. A notebook that's open is left until it's closed, so reading never
 * competes with the pen (searching inside it reads it at once).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AiManager(
    private val context: Context,
    private val settings: SettingsRepository,
    private val library: LibraryRepository,
    private val notebooks: NotebookStore,
    private val scope: CoroutineScope,
) {
    private val store = SearchStore(File(context.filesDir, "search"))
    private val worker = Dispatchers.Default.limitedParallelism(1)
    private val indexing = Mutex()
    private val preparing = Mutex()
    private val requests = Channel<Unit>(Channel.CONFLATED)

    private val _state = MutableStateFlow(AiState())
    val state: StateFlow<AiState> = _state.asStateFlow()

    private val config get() = settings.state.value

    init {
        scope.launch {
            for (r in requests) {
                delay(SETTLE_MS)
                requests.tryReceive()
                try {
                    indexAll()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Indexing failed", e)
                    _state.update { it.copy(total = 0) }
                }
            }
        }
        scope.launch {
            library.state.map { s -> s.notebooks.map { Triple(it.id, it.modifiedAt, it.locked) } }.distinctUntilChanged().collect { requestIndex() }
        }
        scope.launch {
            // Covers/editor autosave and same-id imported replacements invalidate derived
            // data even when library metadata has not been updated yet.
            PendingLayerReads.versions.collect {
                _state.update { s -> s.copy(indexVersion = s.indexVersion + 1) }
                requestIndex()
            }
        }
        if (config.handwritingOn) scope.launch { prepareModels() }
    }

    fun requestIndex() {
        requests.trySend(Unit)
    }

    /** An editor changed layers; dismiss stale search/graph results before autosave. */
    internal fun layerVisibilityChanged(notebookId: String, registry: LayerRegistry) {
        // PendingLayerReads is registered by EditorSession before this notification. Avoid
        // invalidating ordinary renames, reorders and locks when the existing visibility is unchanged.
        if (PendingLayerReads.pending(notebookId) || registry.readVisibilityKey().isNotEmpty()) {
            _state.update { it.copy(indexVersion = it.indexVersion + 1) }
            requestIndex()
        }
    }

    /** Called on the disk dispatcher immediately before replacing a notebook's native
     * files. Its pending read fence is already set; clear derived files, never editable data. */
    internal fun invalidateForReplacement(notebookId: String) {
        store.invalidate(notebookId)
        _state.update { it.copy(indexVersion = it.indexVersion + 1) }
    }

    // ---- Switching on and off ----------------------------------------------------------------

    fun setHandwriting(on: Boolean) {
        settings.setHandwritingOn(on)
        scope.launch {
            settings.state.map { it.handwritingOn }.firstEqual(on)
            prepareModels()
        }
    }

    fun setPdfText(on: Boolean) {
        settings.setPdfTextOn(on)
        scope.launch {
            settings.state.map { it.pdfTextOn }.firstEqual(on)
            prepareModels()
        }
    }

    fun setLanguage(tag: String) {
        settings.setHandwritingLanguage(tag)
        scope.launch {
            settings.state.map { it.handwritingLanguage }.firstEqual(tag)
            prepareModels()
        }
    }

    fun retry() {
        scope.launch { prepareModels() }
    }

    /** Downloads whatever the current settings need, then re-reads the notes. */
    private suspend fun prepareModels() = preparing.withLock {
        if (!config.handwritingOn) {
            _state.update { it.copy(handwriting = ModelState.OFF, pdfText = ModelState.OFF, error = null) }
            requestIndex()
            return@withLock
        }
        var error: String? = null
        suspend fun prepare(report: (ModelState) -> Unit, work: suspend () -> Unit) {
            try {
                work()
                report(ModelState.READY)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Model download failed", e)
                error = e.message ?: "Download failed"
                report(ModelState.FAILED)
            }
        }
        val language = config.handwritingLanguage
        _state.update { it.copy(error = null) }
        prepare({ s -> _state.update { it.copy(handwriting = s) } }) {
            if (!RecognitionModels.isDownloaded(language)) {
                _state.update { it.copy(handwriting = ModelState.DOWNLOADING) }
                RecognitionModels.download(language)
            }
        }
        if (config.pdfTextOn) {
            _state.update { it.copy(pdfText = ModelState.DOWNLOADING) }
            prepare({ s -> _state.update { it.copy(pdfText = s) } }) { PdfTextReader.ensureModel(context) }
        } else {
            _state.update { it.copy(pdfText = ModelState.OFF) }
        }
        _state.update { it.copy(error = error) }
        requestIndex()
    }

    // ---- Indexing ----------------------------------------------------------------------------

    private suspend fun indexAll() {
        // Locked notebooks aren't searched. While one is open its text may be needed (search in the
        // notebook, summaries); it's dropped the next time after it's closed.
        val all = library.state.value.let { s -> s.notebooks.filterNot { s.isLocked(it.id) } }
        withContext(worker) { store.keepOnly(all.map { it.id }.toSet() + OpenNotebooks.ids) }
        val waiting = all.filter { it.id !in OpenNotebooks.ids }
        var changed = 0
        Readers().use { readers ->
            waiting.forEachIndexed { i, n ->
                if (n.id in OpenNotebooks.ids) return@forEachIndexed
                if (indexing.withLock { withContext(worker) { index(n.id, readers) { _state.update { s -> s.copy(done = i, total = waiting.size) } } } }) changed++
            }
        }
        _state.update { it.copy(done = 0, total = 0, indexVersion = if (changed > 0) it.indexVersion + 1 else it.indexVersion) }
    }

    /** Reads one notebook now (also while it's open). Its latest changes must be saved first. */
    suspend fun indexNow(notebookId: String) {
        indexing.withLock {
            Readers().use { readers -> withContext(worker) { index(notebookId, readers) {} } }
        }
        _state.update { it.copy(indexVersion = it.indexVersion + 1) }
    }

    /** The recognizers for one run, loaded only if something needs reading, and unloaded after. */
    private inner class Readers : AutoCloseable {
        private var ink: HandwritingReader? = null
        private var pdf: PdfTextReader? = null
        fun ink(language: String) = ink ?: HandwritingReader(language).also { ink = it }
        fun pdf() = pdf ?: PdfTextReader().also { pdf = it }
        override fun close() {
            ink?.close()
            pdf?.close()
        }
    }

    private fun filesSignature(files: List<File>) =
        files.joinToString(";") { "${it.name}:${stamp(it)}" }.hashCode().toString()

    private fun stamp(file: File) = if (file.exists()) "${file.length()}-${file.lastModified()}" else ""

    /** Brings one notebook's index up to date. Returns whether it changed. */
    private suspend fun index(id: String, readers: Readers, working: () -> Unit): Boolean {
        val version = PendingLayerReads.version(id)
        val dir = notebooks.notebookDir(id)
        if (!File(dir, "notebook.json").exists()) return false
        val info = notebooks.readInfo(id)
        val registry = notebooks.readLayers(id)
        val policy = LayerPolicy(registry)
        val visibility = registry.readVisibilityKey()
        // An open notebook's registry may not yet have reached disk. Leave the cache
        // unchanged and suppress annotated results until the current layer save finishes.
        if (PendingLayerReads.pending(id) || PendingLayerReads.version(id) != version) return false
        fun currentVisibility() = !PendingLayerReads.pending(id) && PendingLayerReads.version(id) == version &&
            notebooks.readLayers(id).readVisibilityKey() == visibility
        val old = store.read(id)
        val language = config.handwritingLanguage
        val on = config.handwritingOn
        val pdfOn = on && config.pdfTextOn
        val inkReady = on && _state.value.handwriting == ModelState.READY
        val pdfReady = pdfOn && _state.value.pdfText == ModelState.READY
        val result = LinkedHashMap<String, MutableMap<TextSource, SourceLines>>()
        var changed = false
        var unsaved = 0

        /**
         * Keeps the old lines of [source] if still current, else makes new ones with [read]. While a
         * model isn't ready the old lines stay; once a source is switched off they're dropped.
         */
        suspend fun source(region: String, source: TextSource, signature: String, enabled: Boolean, ready: Boolean, read: suspend (SourceLines?) -> List<SearchLine>) {
            val annotated = source != TextSource.PDF
            val exactVisibility = !annotated || signatureMatchesVisibility(old[region]?.get(source)?.signature.orEmpty(), visibility)
            val previous = old[region]?.get(source)
            // While a hidden layer exists, changed region files could have moved previously
            // visible text into it. Never publish stale lines for a changed annotated source.
            val before = previous?.takeIf { exactVisibility && (!annotated || visibility.isEmpty() || it.signature == signature) }
            if (previous != null && before == null) changed = true
            if (!enabled) {
                if (before != null) changed = true
                return
            }
            val sources = result.getOrPut(region) { LinkedHashMap() }
            if (before != null && (before.signature == signature || !ready)) {
                sources[source] = before
                return
            }
            if (!ready) return
            working()
            try {
                sources[source] = SourceLines(signature, read(before))
                changed = true
                unsaved++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't read $source of $id / $region", e)
                before?.let { sources[source] = it }
            }
        }

        suspend fun readInk(strokes: () -> List<PlacedStroke>, before: SourceLines?): List<SearchLine> {
            // Lines whose ink hasn't changed keep their text (same language only).
            val known = before?.takeIf { visibility.isEmpty() && it.signature.startsWith("$language|") }?.lines.orEmpty().associateBy { it.hash }
            var previous = ""
            return InkLines.group(strokes()).mapNotNull { line ->
                val hash = hashOf(line)
                val found = known[hash] ?: readers.ink(language).read(line, previous).let { readings ->
                    if (readings.isEmpty()) null else SearchLine(readings[0], readings.drop(1), line.box, hash)
                }
                found?.also { previous = it.text }
            }
        }

        fun typed(files: List<File>): List<SearchLine> = files.filter { it.exists() }
            .flatMap { runCatching { ElementCodec.decode(it.readText()) }.getOrDefault(emptyList()) }
            .filter { policy.visible(it.layerId) }
            .mapNotNull { e ->
                // Typed text: text boxes and sticky notes.
                val text = when (e) {
                    is TextElement -> e.text
                    is io.github.parthkinkar.openink.model.StickyElement -> listOfNotNull(e.text, e.link?.text).filter { it.isNotBlank() }.joinToString("\n")
                    is io.github.parthkinkar.openink.model.TableElement -> io.github.parthkinkar.openink.canvas.tableText(e)
                    else -> return@mapNotNull null
                }
                SearchLine(text.replace('\n', ' '), emptyList(), ElementGeometry.bounds(e, 0f, 0f, RectF()))
            }

        if (info.kind == NotebookKind.PAGES) {
            PdfPageSource(notebooks.assetsDir(id)).use { pdfPages ->
                for (page in info.pages) {
                    val ink = File(dir, "pages/${page.id}.ink")
                    val objects = File(dir, "pages/${page.id}.objects.json")
                    source(page.id, TextSource.TYPED, visibleSignature(stamp(objects), visibility), enabled = true, ready = true) { typed(listOf(objects)) }
                    source(page.id, TextSource.INK, visibleSignature("$language|${stamp(ink)}", visibility), on, inkReady) { before ->
                        readInk({ visibleReadOrder(policy, notebooks.readStrokes(id, page.id), InkMarks::layerOf).map { PlacedStroke(it) } }, before)
                    }
                    val bg = page.imported // a template says the same on every page
                    if (bg != null) source(page.id, TextSource.PDF, "${bg.asset}#${bg.pageIndex}", pdfOn, pdfReady) {
                        readers.pdf().read(pdfPages, bg, page.style.width).map { (text, box) -> SearchLine(text, emptyList(), box) }
                    }
                    // A long import is saved as it goes, so it isn't lost if the app is closed.
                    if (unsaved >= SAVE_EVERY) {
                        // A partial index for a hidden-layer notebook must not merge back
                        // unfiltered cached content from the other pages.
                        if (!currentVisibility()) return false
                        if (!PendingLayerReads.publishIfUnchanged(id, version) {
                                if (visibility.isEmpty()) store.write(id, old + result)
                                else store.write(id, result)
                            }) return false
                        unsaved = 0
                    }
                }
            }
        } else {
            val tiles = File(dir, "tiles").listFiles().orEmpty().sortedBy { it.name }
            val inkFiles = tiles.filter { it.name.endsWith(".ink") }
            val objectFiles = tiles.filter { it.name.endsWith(".objects.json") }
            source(CANVAS_REGION, TextSource.TYPED, visibleSignature(filesSignature(objectFiles), visibility), enabled = true, ready = true) { typed(objectFiles) }
            source(CANVAS_REGION, TextSource.INK, visibleSignature("$language|${filesSignature(inkFiles)}", visibility), on, inkReady) { before ->
                readInk({ visibleReadOrder(policy, notebooks.readTiles(id).toSortedMap().values.flatMap { it.strokes }, InkMarks::layerOf).map { PlacedStroke(it) } }, before)
            }
        }
        if (old.keys.any { it !in result }) changed = true
        if (!currentVisibility()) return false
        if (changed && !PendingLayerReads.publishIfUnchanged(id, version) { store.write(id, result) }) return false
        return changed
    }

    private fun hashOf(line: InkLine): String {
        var h = line.strokes.size
        for (s in line.strokes) {
            h = 31 * h + s.stroke.inputs.size
            h = 31 * h + (InkLines.boundsOf(s)?.hashCode() ?: 0)
        }
        return "$h-${line.box.hashCode()}"
    }

    /** Do not serve pre-hide cached notes, even when the recognition model is offline or the
     * background index has not yet rebuilt. For hidden-layer notebooks verify region stamps too:
     * moving content between visible and hidden layers does not necessarily edit the registry. */
    private fun visibleIndex(id: String): NotebookIndex {
        val version = PendingLayerReads.version(id)
        // A same-id native replacement invalidates printed PDF text as well.
        // A search which started before the replacement must not retain the old index's PDF lines.
        if (PendingLayerReads.replacing(id)) return emptyMap()
        val index = store.read(id)
        val visibility = notebooks.readLayers(id).readVisibilityKey()
        val pending = PendingLayerReads.pending(id)
        if (PendingLayerReads.replacing(id) || PendingLayerReads.version(id) != version) return emptyMap()
        val dir = notebooks.notebookDir(id)
        val tiles by lazy { File(dir, "tiles").listFiles().orEmpty().sortedBy { it.name } }
        val filtered = index.mapValues { (region, sources) ->
            sources.filter { (source, content) ->
                if (source == TextSource.PDF) true
                else if (pending || !signatureMatchesVisibility(content.signature, visibility)) false
                else if (visibility.isEmpty()) true
                else {
                    val suffix = if (source == TextSource.INK) ".ink" else ".objects.json"
                    val stamp = if (region == CANVAS_REGION) filesSignature(tiles.filter { it.name.endsWith(suffix) })
                    else stamp(File(dir, "pages/$region$suffix"))
                    val original = if (source == TextSource.INK) "${config.handwritingLanguage}|$stamp" else stamp
                    content.signature == visibleSignature(original, visibility)
                }
            }
        }
        // A changed generation may represent completed replacement, so reject every
        // source instead of falling back to the previous notebook's printed PDF text.
        if (PendingLayerReads.replacing(id) || PendingLayerReads.version(id) != version) return emptyMap()
        return if (!PendingLayerReads.pending(id) && notebooks.readLayers(id).readVisibilityKey() == visibility) filtered
        else filtered.mapValues { (_, sources) -> sources.filterKeys { it == TextSource.PDF } }
    }

    // ---- Searching ---------------------------------------------------------------------------

    /** Every match of [query] in the given notebooks, in page order, then top to bottom. */
    suspend fun search(query: String, notebookIds: List<String>): Map<String, List<SearchHit>> {
        val q = normaliseQuery(query)
        if (q.length < MIN_QUERY) return emptyMap()
        return withContext(Dispatchers.IO) {
            notebookIds.mapNotNull { id ->
                val index = visibleIndex(id)
                if (index.isEmpty()) return@mapNotNull null
                val pages = if (CANVAS_REGION in index) emptyList() else runCatching { notebooks.readInfo(id).pages.map { it.id } }.getOrDefault(emptyList())
                val hits = index.flatMap { (region, sources) ->
                    val page = if (region == CANVAS_REGION) null else pages.indexOf(region).takeIf { it >= 0 } ?: return@flatMap emptyList()
                    sources.flatMap { (source, content) ->
                        content.lines.mapNotNull { line -> matchBox(line, source, q)?.let { SearchHit(id, region, page, it, line.text, source) } }
                    }
                }.sortedWith(compareBy<SearchHit>({ it.page ?: 0 }, { it.box.top }, { it.box.left }))
                if (hits.isEmpty()) null else id to hits
            }.toMap()
        }
    }

    // ---- Text for summaries ------------------------------------------------------------------

    /**
     * The text of every page (or of the canvas), from the search index: typed text, recognised
     * handwriting and PDF text, top to bottom. Save the notebook and call [indexNow] first.
     */
    suspend fun regionTexts(notebookId: String): List<RegionText> = withContext(Dispatchers.IO) {
        val index = visibleIndex(notebookId)
        fun text(region: String): String {
            val lines = index[region]?.values.orEmpty().flatMap { it.lines }
            // Rows top to bottom (lines whose tops are close count as one row), then left to right.
            return lines.sortedWith(compareBy<SearchLine>({ (it.box.top / 12f).toInt() }, { it.box.left }))
                .joinToString("\n") { it.text.trim() }.trim()
        }
        fun recognised(region: String) = index[region].orEmpty().any { (source, read) -> source != TextSource.TYPED && read.lines.isNotEmpty() }
        if (CANVAS_REGION in index) return@withContext listOf(RegionText(CANVAS_REGION, null, text(CANVAS_REGION), recognised(CANVAS_REGION)))
        val pages = runCatching { notebooks.readInfo(notebookId).pages }.getOrDefault(emptyList())
        pages.mapIndexed { i, page -> RegionText(page.id, i, text(page.id), recognised(page.id)) }
    }

    /** Changes whenever the text read from a notebook does. */
    fun textStamp(notebookId: String): Long = store.stamp(notebookId) * 31 +
        notebooks.readLayers(notebookId).readVisibilityKey().hashCode() + (PendingLayerReads.version(notebookId) ?: 0L)

    /** The lines read from a notebook: page id (or [CANVAS_REGION]) → lines. Reads a file: off the main thread. */
    fun textLines(notebookId: String): Map<String, List<String>> =
        visibleIndex(notebookId).mapValues { (_, sources) -> sources.values.flatMap { s -> s.lines.map { it.text } } }

    // ---- Selecting text ----------------------------------------------------------------------

    val canReadInk get() = config.handwritingOn && _state.value.handwriting == ModelState.READY
    val canReadPdf get() = config.handwritingOn && config.pdfTextOn && _state.value.pdfText == ModelState.READY

    /** The text of each line of ink, taken from the search index where the ink hasn't changed. */
    suspend fun lineTexts(notebookId: String, regionKey: String, lines: List<InkLine>): List<String> {
        val known = withContext(Dispatchers.IO) {
            // Geometry-only line hashes are deliberately not reused in a hidden-layer notebook;
            // a different visible stroke can have similar extents to a hidden one.
            if (PendingLayerReads.pending(notebookId) || notebooks.readLayers(notebookId).readVisibilityKey().isNotEmpty()) null
            else visibleIndex(notebookId)[regionKey]?.get(TextSource.INK)
        }
            ?.takeIf { it.signature.startsWith("${config.handwritingLanguage}|") }
            ?.lines.orEmpty().associateBy { it.hash }
        val texts = lines.map { known[hashOf(it)]?.text }
        if (texts.all { it != null }) return texts.map { it.orEmpty() }
        return indexing.withLock {
            withContext(worker) {
                HandwritingReader(config.handwritingLanguage).use { reader ->
                    var previous = ""
                    lines.mapIndexed { i, line ->
                        (texts[i] ?: reader.read(line, previous).firstOrNull().orEmpty()).also { previous = it }
                    }
                }
            }
        }
    }

    /** The words on a PDF page, read from a picture of it. */
    suspend fun pdfWords(assets: File, bg: PdfBackground, width: Float): List<Word> = withContext(worker) {
        PdfPageSource(assets).use { source -> PdfTextReader().use { it.words(source, bg, width) } }
    }

    // ---- Converting a selection --------------------------------------------------------------

    /** The text of some strokes, one line per line of writing. Recognition must be ready. */
    suspend fun recognise(strokes: List<PlacedStroke>): String = indexing.withLock {
        withContext(worker) {
            HandwritingReader(config.handwritingLanguage).use { reader ->
                val out = ArrayList<String>()
                for (line in InkLines.group(strokes)) reader.read(line, out.lastOrNull().orEmpty()).firstOrNull()?.let { out += it }
                out.joinToString("\n")
            }
        }
    }

    private companion object {
        const val TAG = "OpeninkAi"
        /** Wait after a change before reading, so a burst of changes is read once. */
        const val SETTLE_MS = 3000L
        const val SAVE_EVERY = 10
        const val MIN_QUERY = 2
    }
}

/**
 * The text of one page ([page] = its index) or of the canvas ([page] = null). [recognised]: some of
 * it was read from handwriting or a PDF page, so it can contain misread words.
 */
class RegionText(val regionKey: String, val page: Int?, val text: String, val recognised: Boolean)

/** Waits until the flow shows [value] (settings are saved in the background). */
private suspend fun <T> Flow<T>.firstEqual(value: T) {
    first { it == value }
}
