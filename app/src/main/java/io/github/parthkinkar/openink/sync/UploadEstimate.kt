package io.github.parthkinkar.openink.sync

import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.export.PdfExporter
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.model.Page
import io.github.parthkinkar.openink.settings.DrivePdfQuality

/**
 * About how much uploading the whole library to Drive takes at each PDF copy quality, for the
 * choice in Settings → Google Drive. Notebook data and imported PDFs/pictures go up the same at
 * every level; imported PDF pages in the PDF copies depend on the level, measured by drawing a few
 * of them.
 */
object UploadEstimate {

    class Result(
        /** Notebook data (ink, text, page settings) plus imported PDFs and pictures: the same at every level. */
        val baseBytes: Long,
        /** PDF copies at each level. */
        val copyBytes: Map<DrivePdfQuality, Long>,
    ) {
        fun total(q: DrivePdfQuality) = baseBytes + (copyBytes[q] ?: 0)
    }

    @Volatile private var cached: Pair<Long, Result>? = null

    /** Blocking (reads every notebook, draws up to [SAMPLES] pages three times): call off the main thread. */
    fun compute(app: OpeninkApp): Result {
        val library = app.library.state.value
        cached?.let { (rev, result) -> if (rev == library.rev) return result }
        val store = app.notebookStore
        var data = 0L
        var assets = 0L
        val pdfPages = mutableListOf<Pair<String, Page>>()
        for (meta in library.notebooks) {
            val dir = store.notebookDir(meta.id)
            val assetsDir = store.assetsDir(meta.id)
            val recordings = store.recordingsDir(meta.id) // counted apart: only synced when switched on
            dir.walkTopDown().filter { it.isFile && !it.startsWith(recordings) }.forEach { f ->
                if (f.startsWith(assetsDir)) assets += f.length() else data += f.length()
            }
            val info = runCatching { store.readInfo(meta.id) }.getOrNull() ?: continue
            if (info.kind == NotebookKind.PAGES) info.pages.forEach { if (it.pdf != null) pdfPages += meta.id to it }
        }
        // A few pages spread over the library, each drawn at every level.
        val samples = if (pdfPages.size <= SAMPLES) pdfPages
            else (0 until SAMPLES).map { pdfPages[it * (pdfPages.size - 1) / (SAMPLES - 1)] }
        val copies = DrivePdfQuality.entries.associateWith { q ->
            val perPage = if (samples.isEmpty()) 0L
                else samples.sumOf { (id, page) -> runCatching { PdfExporter.pdfPageBytes(store, id, page, q.pxPerPt) }.getOrDefault(0L) } / samples.size
            // Ink, text and shapes are drawn as lines in the copies: about the size of the notebook data.
            data + perPage * pdfPages.size
        }
        return Result(data + assets, copies).also { cached = library.rev to it }
    }

    private const val SAMPLES = 4
}
