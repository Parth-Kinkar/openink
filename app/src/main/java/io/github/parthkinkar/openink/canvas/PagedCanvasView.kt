package io.github.parthkinkar.openink.canvas

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import io.github.parthkinkar.openink.ai.PlacedStroke
import io.github.parthkinkar.openink.ai.RegionSnapshot
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.Stroke
import io.github.parthkinkar.openink.model.Element
import io.github.parthkinkar.openink.model.Page
import io.github.parthkinkar.openink.model.PageSource
import io.github.parthkinkar.openink.model.PageStyle
import io.github.parthkinkar.openink.model.Paper
import io.github.parthkinkar.openink.model.PdfBackground
import io.github.parthkinkar.openink.model.newId
import io.github.parthkinkar.openink.model.LinkBox
import io.github.parthkinkar.openink.model.StickyElement
import kotlin.math.abs

/**
 * Notebook with pages stacked vertically on a grey desk, like Notewise. Pages can have different
 * sizes (A3…A7); each is centred horizontally on the widest page. Each page's strokes and objects
 * are in that page's own coordinates. Region key = page id.
 */
@SuppressLint("ViewConstructor")
class PagedCanvasView(context: Context) : InkSurfaceView(context) {

    class PageState(var page: Page, val strokes: MutableList<Stroke>, val elements: MutableList<Element> = mutableListOf()) {
        /** False until its ink and objects are read from disk (see [fillPage]); such a page is never saved. */
        var filled = true
            internal set

        companion object {
            /** [page] before it's read from disk. */
            fun unread(page: Page) = PageState(page, mutableListOf()).apply { filled = false }

            /** Of the pages [left] (numbers), the one to read next while page [at] is on screen: the nearest, the following one first. */
            fun nextToRead(left: Collection<Int>, at: Int): Int? = left.minByOrNull { if (it >= at) (it - at) * 2 else (at - it) * 2 + 1 }
        }
    }

    private fun unlockedContent(state: PageState): Boolean =
        layerPolicy.notesOnly || state.strokes.all { isLayerUnlocked(it) } && state.elements.all { isLayerUnlocked(it) }

    private val pages = mutableListOf<PageState>()

    // Layout, recomputed by relayout(): where each page sits in the document.
    private var tops = FloatArray(0)
    private var lefts = FloatArray(0)
    private var maxWidth = Paper.WIDTH
    private var totalHeight = Paper.HEIGHT

    private fun relayout() {
        passages = null
        maxWidth = pages.maxOfOrNull { it.page.style.width } ?: Paper.WIDTH
        tops = FloatArray(pages.size)
        lefts = FloatArray(pages.size)
        var y = 0f
        for ((i, state) in pages.withIndex()) {
            tops[i] = y
            lefts[i] = (maxWidth - state.page.style.width) / 2
            y += state.page.style.height + Paper.GAP
        }
        totalHeight = if (pages.isEmpty()) Paper.HEIGHT else y - Paper.GAP
    }

    /** Draws imported PDF pages; set by the editor (and closed by it). */
    var pdfPages: PdfPageRenderer? = null
    /** Notebook assets folder, for rendering PDF pages on background threads. */
    var assetsDir: java.io.File? = null

    fun setPages(content: List<PageState>) {
        clearSelection()
        draft = null
        pages.clear()
        pages += content
        relayout()
        clearHistory()
        resetViewport()
        redraw()
        onTransientPageListChanged()
    }

    /**
     * While a notebook opens: what's on page [pageId], shown with [setPages] before it was read
     * ([unread]). Only for a surface that can't be edited yet.
     */
    fun fillPage(pageId: String, strokes: List<Stroke>, elements: List<Element>) {
        val state = pages.firstOrNull { it.page.id == pageId && !it.filled } ?: return
        state.strokes += strokes
        state.elements += elements
        state.filled = true
        passages = null
        redraw()
    }

    /** Opening zoom: the widest page fills the free width (100% is defined by A4). */
    override fun defaultScale(): Float = fitScale * Paper.WIDTH / maxWidth

    fun pageCount() = pages.size

    fun pageList(): List<Page> = pages.map { it.page }

    fun pageIdAt(index: Int): String? = pages.getOrNull(index)?.page?.id

    // ---- Side notes ----------------------------------------------------------------------------
    // Pages that belong to the pages of another notebook. A page without notes yet gets a draft: a
    // blank page that is shown but not saved until something is put on it. There's one at a time.

    private var draft: PageState? = null
    /** An undo or redo took the draft away; the editor shows it again where it belongs. */
    var onDraftGone: () -> Unit = {}
    /** Non-saving page-list changes: initial load and side-note draft add/remove.
     * Saved edits (including draft promotion) still use onStructureChanged. */
    var onTransientPageListChanged: () -> Unit = {}

    /** The pages to save: all but the draft. */
    fun savedPages(): List<Page> = pages.filter { it !== draft }.map { it.page }

    fun isDraft(pageId: String) = draft?.page?.id == pageId

    fun hasPdf() = pages.any { it.page.imported != null }

    /** The page of the other notebook that the page on screen belongs to. */
    fun currentSource(): PageSource? = pages.getOrNull(currentPageIndex())?.page?.source

    /**
     * Shows the notes of [source] (null: just a page to write on), as a draft if there are none.
     * [order] is a page's place in the other notebook, to put the draft between the right notes.
     */
    fun showNotesOf(source: PageSource?, order: (pageId: String) -> Int) {
        if (pages.isNotEmpty() && (source == null || currentSource()?.pageId == source.pageId)) return
        val index = ensureNotesOf(source, order)
        offsetY = padTop + 8 * density - tops[index] * scale
        clampViewport()
        redraw()
    }

    /** The first page with notes of [source] (a new draft if there's none). */
    private fun ensureNotesOf(source: PageSource?, order: (String) -> Int): Int {
        pages.indexOfFirst { it.page.source?.pageId == source?.pageId }.takeIf { it >= 0 }?.let { found ->
            val state = pages[found]
            if (state !== draft) dropDraft()
            return pages.indexOf(state)
        }
        // Replacing a transient draft is one page-list update, after the new layout exists.
        dropDraft(notify = false)
        val place = source?.let { order(it.pageId) } ?: 0
        val at = pages.indexOfLast { p -> p.page.source?.let { order(it.pageId) in 0..place } == true } + 1
        // Looks like the notes around it (the size of a PDF page isn't taken over).
        val near = (pages.getOrNull(at - 1) ?: pages.firstOrNull())?.page
        val page = if (near != null && (near.style.own.isNotEmpty() || !near.style.hasPdfSize)) pageLike(near, source)
            else Page(newId(), PageStyle(template = io.github.parthkinkar.openink.model.PageTemplate.RULED), source = source)
        val first = pages.isEmpty()
        val state = PageState(page, mutableListOf())
        draft = state
        pages.add(at, state)
        relayout()
        if (first) resetViewport()
        redraw()
        onTransientPageListChanged()
        return at
    }

    private fun dropDraft(notify: Boolean = true) {
        val state = draft ?: return
        draft = null
        clearSelection()
        pages.remove(state)
        relayout()
        if (notify) onTransientPageListChanged()
    }

    /** The draft becomes a page like the others: something was put on it, or the pages were rearranged. */
    private fun keepDraft() {
        if (draft == null) return
        draft = null
        onStructureChanged()
    }

    fun keepPage(pageId: String) { if (isDraft(pageId)) keepDraft() }

    override fun onRegionContentChanged(key: String) = keepPage(key)

    override fun beforePagesStep() {
        if (draft == null || pages.size < 2) return
        dropDraft()
        clampViewport()
        post { onDraftGone() }
    }

    /** Page numbers as they are now in the other notebook ([number]: 1-based, null = that page is gone). */
    fun renumberSources(number: (pageId: String) -> Int?) {
        var changed = false
        for (state in pages) {
            val source = state.page.source ?: continue
            val now = number(source.pageId) ?: continue
            if (now == source.number) continue
            state.page = state.page.copy(source = source.copy(number = now))
            if (state !== draft) changed = true
        }
        if (changed) onStructureChanged()
        redraw()
    }

    /**
     * Puts something sent from [target] under what's on its notes page ([target] null-notes: the page
     * on screen), on a further page when that one is full. One undo step. Shows it.
     */
    fun addSent(note: SentNote, target: PageSource, targetY: Float?, targetPageTopOffset: Float, sideNotes: Boolean, order: (String) -> Int) {
        val layer = activeLayerId ?: run { onLayerEditBlocked(); return }
        if (sideNotes) ensureNotesOf(target.takeIf { it.pageId.isNotEmpty() }, order)
        var index = if (sideNotes) pages.indexOfFirst { it.page.source?.pageId == target.pageId.ifEmpty { null } } else currentPageIndex()
        if (index !in pages.indices) return
        clearSelection()
        fun fitOn(state: PageState, top: Float): SentFit {
            val style = state.page.style
            return fitSent(note, style.width - 2 * SentNote.MARGIN - SentNote.BADGE - 4f, style.height - SentNote.BOTTOM - top)
        }
        fun topOn(state: PageState): Float {
            val r = RectF()
            var bottom = 0f
            state.elements.forEach { bottom = maxOf(bottom, ElementGeometry.bounds(it, 0f, 0f, r).bottom) }
            state.strokes.forEach { if (SelectionMath.bounds(it, 0f, 0f, r)) bottom = maxOf(bottom, r.bottom) }
            return if (bottom == 0f) SentNote.TOP else bottom + SentNote.GAP
        }
        fun make(state: PageState, top: Float) = fitOn(state, top).let { fit ->
            val style = state.page.style
            val (elements, strokes) = makeSent(note, fit, SentNote.MARGIN, top, style.width - SentNote.MARGIN + 2f - SentNote.BADGE / 2, style.paperArgb, target, targetY, targetPageTopOffset)
            elements.map { it.withLayer(layer) } to strokes.onEach { InkMarks.setLayer(it, layer) }
        }
        // The first page of these notes with room for it at (nearly) its full size.
        while (true) {
            val state = pages[index]
            val top = topOn(state)
            val full = fitOn(state, SentNote.TOP)
            if (top <= SentNote.TOP || (state.page.style.height - SentNote.BOTTOM - top >= full.height)) {
                val (elements, strokes) = make(state, top)
                val key = state.page.id
                state.elements += elements
                state.strokes += strokes
                ChangeSet().apply { elements.forEach { addElement(key, it) }; strokes.forEach { add(key, it) } }.commit()
                showSent(index, top, elements)
                return
            }
            val next = pages.getOrNull(index + 1)
            if (state.page.source == null || next?.page?.source?.pageId != state.page.source?.pageId) break
            index++
        }
        val model = pages[index].page
        val state = PageState(if (model.style.own.isEmpty() && model.style.hasPdfSize) Page(newId(), PageStyle(template = model.style.template), source = model.source) else pageLike(model, model.source), mutableListOf())
        val (elements, strokes) = make(state, SentNote.TOP)
        state.elements += elements
        state.strokes += strokes
        addPage(index + 1, state)
        showPlaceOnPage(index + 1, SentNote.TOP)
    }

    /** Lights up what was just added; scrolls only if it isn't in view. */
    private fun showSent(index: Int, top: Float, elements: List<Element>) {
        val r = RectF(lefts[index] + SentNote.MARGIN, tops[index] + top, lefts[index] + pages[index].page.style.width - SentNote.MARGIN, 0f)
        r.bottom = tops[index] + elements.maxOf { it.cy + it.height / 2 }
        if (screenY(r.top) < padTop + 50 * density || screenY(r.bottom) > height - padBottom - 60 * density) showPlaceOnPage(index, top - 20f)
        flashPlace(r)
    }

    override fun printedPageAt(docX: Float, docY: Float): RectF? {
        val i = pageIndexAt(docY)
        val page = pages.getOrNull(i)?.page?.takeIf { it.imported != null } ?: return null
        return RectF(lefts[i], tops[i], lefts[i] + page.style.width, tops[i] + page.style.height).takeIf { it.contains(docX, docY) }
    }

    /** Copy of a page's strokes for saving on a background thread. */
    fun strokesOf(pageId: String): List<Stroke>? = pages.firstOrNull { it.page.id == pageId && it.filled }?.strokes?.toList()

    /** Copy of a page's objects for saving on a background thread. */
    fun elementsOf(pageId: String): List<Element>? = pages.firstOrNull { it.page.id == pageId && it.filled }?.elements?.toList()

    /** Snapshot of page 1 (the library thumbnail), rendered later on a background thread. */
    fun thumbnailJob(): ((CanvasStrokeRenderer, Int) -> Bitmap)? = pageThumbnailJob(pages.indexOfFirst { it !== draft }, coverPdf)

    /** The page the notebook's thumbnail shows. */
    fun isCover(pageId: String) = pages.firstOrNull { it !== draft }?.page?.id == pageId

    /** The cover's PDF page as drawn for the last thumbnail, so saving doesn't render it again. */
    private val coverPdf = PagePainter.PdfMemo()

    /** Snapshot of the page with id [pageId] for a thumbnail (null if it's gone). */
    fun pageThumbnailJob(pageId: String) = pageThumbnailJob(pages.indexOfFirst { it.page.id == pageId })

    /** Visible original paper, ink and objects composited normally (not on transparency), so
     * highlighter multiply/screen remains faithful. The resize dialog shows approximate new edges
     * outside this original snapshot; no PDF/own-template preview in ordinary page resize. */
    fun pageResizePreviewJob(pageId: String): ((CanvasStrokeRenderer, Int) -> Bitmap)? =
        if (canResizePage(pageId)) pageThumbnailJob(indexOfPage(pageId)) else null

    /** Snapshot of page [index] for a thumbnail, rendered later on a background thread. */
    fun pageThumbnailJob(index: Int, memo: PagePainter.PdfMemo? = null): ((CanvasStrokeRenderer, Int) -> Bitmap)? {
        val state = pages.getOrNull(index)?.takeIf { it !== draft } ?: return null
        val style = state.page.style
        val strokes = LayerDrawing.strokes(layerPolicy, state.strokes.toList())
        val elements = visibleLayerElements(state.elements.toList())
        val pictures = assets?.blocking
        val pdf = state.page.pdf?.let { bg -> assetsDir?.let { it to bg } }
        return { renderer, widthPx -> PagePainter.renderThumbnail(style, strokes, elements, pictures, renderer, widthPx, pdf, memo) }
    }

    /** Index of the page nearest the vertical middle of the free screen area. */
    fun currentPageIndex(): Int {
        if (pages.isEmpty()) return 0
        val docY = toDocY((height + padTop - padBottom) / 2f)
        return pages.indices.minByOrNull { i ->
            val top = tops[i]
            val bottom = top + pages[i].page.style.height
            if (docY in top..bottom) 0f else minOf(abs(docY - top), abs(docY - bottom))
        } ?: 0
    }

    override fun viewAnchorKey(docX: Float, docY: Float): String? = pages.indices.minByOrNull { i ->
        val top = tops[i]
        val bottom = top + pages[i].page.style.height + Paper.GAP
        if (docY in top..bottom) 0f else minOf(abs(docY - top), abs(docY - bottom))
    }?.let { pages[it].page.id }

    fun indexOfPage(pageId: String): Int = pages.indexOfFirst { it.page.id == pageId }

    fun currentPageIsPdf(index: Int = currentPageIndex()): Boolean = pages.getOrNull(index)?.page?.imported != null

    override fun currentPageId(): String? = pages.getOrNull(currentPageIndex())?.page?.id

    /** Where the background of the own template on this page is, if it has one. */
    fun currentOwnBackground(index: Int = currentPageIndex()): Pair<java.io.File, PdfBackground>? =
        pages.getOrNull(index)?.page?.pdf?.takeIf { it.templateId.isNotEmpty() }?.let { bg -> assetsDir?.let { it to bg } }

    fun currentPageStyle(index: Int = currentPageIndex()): PageStyle = pages.getOrNull(index)?.page?.style ?: PageStyle()

    /** Scrolls so page [index] starts at the top of the free area. */
    fun goToPage(index: Int) {
        if (index !in pages.indices) return
        stopFling() // or the end of the tap that asked for this puts the old place back
        offsetY = padTop + 8 * density - tops[index] * scale
        clampViewport()
        notifyUserScroll()
    }

    /**
     * Changes the pages from the Pages bar, which stays beside the page while the user writes: the
     * last ink lands first. False, and nothing happens, while a pen or finger is busy on the page.
     */
    fun editFromPagesBar(change: () -> Unit): Boolean {
        if (!preparePageRailJump()) return false
        change()
        return true
    }

    /** Rail taps use stable page ids: resolve against the live order, not a stale thumbnail index.
     * Keep the existing zoom and use the normal native scroll/clamp; a vanished page or active
     * canvas gesture is a no-op. */
    fun goToPagePreservingZoom(pageId: String): Boolean {
        if (pages.none { it.page.id == pageId } || !preparePageRailJump()) return false
        val index = pages.indexOfFirst { it.page.id == pageId }
        if (index < 0) return false
        goToPage(index)
        return true
    }

    // ---- Fast-scroll handle ([FastScroll]) ---------------------------------------------------

    /** How many screen pixels the pages can be scrolled up and down. */
    private fun scrollRoom() = totalHeight * scale - (height - padTop - padBottom)

    /** How far the notebook is scrolled, 0 to 1; null when all of it fits on the screen. */
    fun scrollShare(): Float? = scrollRoom().takeIf { it > 1f && height > 0 }?.let { ((padTop - offsetY) / it).coerceIn(0f, 1f) }

    fun scrollToShare(share: Float) {
        val room = scrollRoom()
        if (room <= 1f) return
        stopFling()
        offsetY = padTop - share * room
        clampViewport()
        notifyUserScroll()
    }

    /** Where the notebook is scrolled to when a bookmarked page is at the top. */
    fun bookmarkShares(): List<Float> {
        val room = scrollRoom()
        return if (room <= 1f) emptyList() else pages.indices.filter { pages[it].page.bookmarked }.map { (tops[it] * scale / room).coerceIn(0f, 1f) }
    }

    override fun currentPaperArgb(): Int = currentPageStyle().paperArgb

    override fun currentPaperDark() = pages.getOrNull(currentPageIndex())?.let { paperDark(it.page) } ?: false

    /** Whether a page is dark by itself (not because of night mode): its PDF page, or its paper colour. */
    private fun paperDark(page: Page) = PdfTones.isDark(assetsDir, page.pdf) ?: NightMode.isDarkPaper(page.style.paperArgb)

    override fun paperDarkAt(docX: Float, docY: Float) = pages.getOrNull(pageIndexAt(docY))?.let { paperDark(it.page) } ?: false

    override fun splitToNewPage(key: String, strokes: List<Stroke>, elements: List<Element>): StructureUndo? {
        val at = pages.indexOfFirst { it.page.id == key } + 1
        if (at == 0) return null
        val state = PageState(Page(newId(), pages[at - 1].page.style, source = pages[at - 1].page.source), strokes.toMutableList(), elements.toMutableList())
        fun put() {
            if (state in pages) return
            pages.add(at.coerceAtMost(pages.size), state)
            structureChanged()
            markModified(state.page.id)
        }
        put()
        // The view stays where it is: the page being worked on doesn't move.
        return object : StructureUndo {
            override fun canApply(reverse: Boolean) = unlockedContent(state)
            override fun undo() { if (pages.size > 1 && pages.remove(state)) structureChanged() }
            override fun redo() = put()
        }
    }

    override fun allElements(): Sequence<Pair<String, List<Element>>> = pages.asSequence().map { it.page.id to it.elements }

    override fun passageRegion(docX: Float, docY: Float): String? = pageIndexAt(docY).let { i ->
        pages.getOrNull(i)?.page?.takeIf { docX >= lefts[i] - 8f && docX <= lefts[i] + it.style.width + 8f }?.id
    }

    override fun markSources(): List<MarkSource> = pages.mapIndexedNotNull { i, state ->
        val snapshot = RegionSnapshot(state.page.id,
            visibleReadOrder(layerPolicy, state.strokes, InkMarks::layerOf).map { PlacedStroke(it) },
            visibleLayerElements(state.elements).toList(), state.page.pdf, state.page.style.width)
        markSource(snapshot, state.page, i + 1)
    }

    override fun textSnapshot(docX: Float, docY: Float): RegionSnapshot? {
        val i = pages.indices.firstOrNull { i ->
            val style = pages[i].page.style
            docX >= lefts[i] && docX <= lefts[i] + style.width && docY >= tops[i] && docY <= tops[i] + style.height
        } ?: return null
        val state = pages[i]
        return if (notesHidden) RegionSnapshot(state.page.id, emptyList(), emptyList(), state.page.pdf, state.page.style.width)
        else RegionSnapshot(state.page.id,
            visibleReadOrder(layerPolicy, state.strokes, InkMarks::layerOf).map { PlacedStroke(it) },
            visibleLayerElements(state.elements).toList(), state.page.pdf, state.page.style.width)
    }

    override fun pdfLinksAt(docX: Float, docY: Float): Triple<List<PdfLink>, Float, Float>? {
        val i = pageIndexAt(docY)
        val page = pages.getOrNull(i)?.page ?: return null
        val links = PdfLinks.of(page.imported ?: return null).ifEmpty { return null }
        if (docX < lefts[i] || docX > lefts[i] + page.style.width || docY < tops[i] || docY > tops[i] + page.style.height) return null
        return Triple(links, lefts[i], tops[i])
    }

    /** How many different PDFs the notebook's pages come from. */
    fun pdfCount(): Int = pages.mapNotNull { it.page.imported?.asset }.distinct().size

    /** The page a link inside a PDF leads to, or -1 (deleted, or moved to another notebook). */
    fun pageOfPdf(asset: String, pdfPage: Int): Int = pages.indexOfFirst { it.page.pdf?.asset == asset && it.page.pdf?.pageIndex == pdfPage }

    /** The Pages panel was left at the outline, not at the pages. */
    var outlineShown = false

    /** The place gone to last, and the view it gave: near the end it can't scroll to the top. */
    private class WentTo(val index: Int, val y: Float, val offsetY: Float, val scale: Float)
    private var wentTo: WentTo? = null

    /** What is being read: the current page, and the height on it a little below the top of the view. */
    fun readingPlace(): Pair<Int, Float> {
        wentTo?.takeIf { it.offsetY == offsetY && it.scale == scale && it.index in pages.indices }?.let { return it.index to it.y }
        val i = currentPageIndex()
        val below = 120 * density
        return i to maxOf(toDocY(padTop + below) - (tops.getOrNull(i) ?: 0f), below / scale)
    }

    /** Goes to height [y] of page [index] (null: its top) at this zoom, and lights the place up. */
    fun showPlaceOnPage(index: Int, y: Float?) {
        val style = pages.getOrNull(index)?.page?.style ?: return
        goToPage(index)
        val at = y?.coerceIn(0f, style.height)
        if (at != null) {
            offsetY -= maxOf(0f, at * scale - 60 * density) // clear of the tool settings bar
            clampViewport()
        }
        wentTo = WentTo(index, at ?: 0f, offsetY, scale)
        redraw()
        val left = lefts[index]
        val top = tops[index] + (at ?: 0f)
        flashPlace(RectF(left, top, left + style.width, if (at == null) top + style.height else minOf(top + 26f, tops[index] + style.height)))
    }

    override fun paperArgbAt(docX: Float, docY: Float): Int = pages.indices.firstOrNull { i ->
        val style = pages[i].page.style
        docX >= lefts[i] && docX <= lefts[i] + style.width && docY >= tops[i] && docY <= tops[i] + style.height
    }?.let { pages[it].page.style.paperArgb } ?: currentPaperArgb()

    /** Zooms so the current page fits entirely on screen. */
    override fun zoomToFitPage() {
        val i = currentPageIndex()
        if (i in pages.indices) glideTo { showPage(i) }
    }

    /** Zooms so the current page's width fills the screen width, with no desk showing at the sides. */
    override fun zoomToFitContent() {
        val i = currentPageIndex()
        if (i in pages.indices) glideTo { showWidth(i, null) }
    }

    private fun showPage(i: Int) {
        val style = pages[i].page.style
        showRect(RectF(lefts[i], tops[i], lefts[i] + style.width, tops[i] + style.height))
    }

    private fun showWidth(i: Int, atY: Float?) {
        fitWidth(lefts[i], lefts[i] + pages[i].page.style.width, atY)
        holdColumn()
    }

    /** The whole page, or its full width when the whole page is shown already. */
    override fun onDoubleTap(x: Float, y: Float) {
        if (pages.isEmpty()) return
        val i = pageIndexAt(toDocY(y))
        if (isAt { showPage(i) }) glideTo { showWidth(i, y) } else glideTo { showPage(i) }
    }

    /** Deletes the current page (never the last remaining one). Undoable. */
    fun deleteCurrentPage() = deletePage(currentPageIndex())

    // ---- Page organizer (page manager grid) ----------------------------------------------------
    // Each change is one undo step. The page in view before the change stays in view afterwards;
    // undo/redo show the page the change was about.

    /** Deletes page [index] (never the last remaining one). Undo puts it back with its ink. */
    fun deletePage(index: Int) = deletePages(listOf(index))

    /**
     * Deletes the pages at [indices] as one undo step. At least one page must stay, so deleting
     * every page does nothing. Undo puts them back where they were, with their ink.
     */
    fun deletePages(indices: Collection<Int>) {
        val sorted = indices.filter { it in pages.indices }.distinct().sorted()
        if (sorted.isEmpty() || sorted.size >= pages.size) return
        // Deleting an entire page is an explicit structural action, not an edit of its individual
        // contents. The complete PageState (including hidden/locked layers and locked items) is
        // held by the same undo step, just like an ordinary page.
        clearSelection()
        val removed = sorted.map { it to pages[it] }
        keepingCurrentPage { for ((i, _) in removed.asReversed()) pages.removeAt(i) }
        recordStructure(object : StructureUndo {
            override fun undo() {
                for ((i, state) in removed) if (state !in pages) pages.add(i.coerceIn(0, pages.size), state)
                structureChanged()
                for ((_, state) in removed) markModified(state.page.id) // their files were deleted
                goToPage(pages.indexOf(removed.first().second))
            }
            override fun redo() {
                if (pages.size - removed.size < 1) return
                pages.removeAll(removed.map { it.second }.toSet())
                structureChanged()
                goToPage(removed.first().first.coerceAtMost(pages.lastIndex))
            }
        })
    }

    /**
     * Moves the pages at [indices] (keeping their order) together to position [insertAt] of the
     * remaining pages: 0 = the start, (pageCount − moved) = the end. One undo step.
     */
    fun movePages(indices: Collection<Int>, insertAt: Int) {
        val sorted = indices.filter { it in pages.indices }.distinct().sorted()
        if (sorted.isEmpty()) return
        val before = pages.toList()
        val moving = sorted.map { pages[it] }
        val movingSet = moving.toSet()
        val rest = pages.filterNot { it in movingSet }
        val after = rest.toMutableList().apply { addAll(insertAt.coerceIn(0, rest.size), moving) }
        if (after == before) return
        clearSelection()
        keepingCurrentPage {
            pages.clear()
            pages += after
        }
        recordStructure(object : StructureUndo {
            override fun undo() = setOrder(before, moving.first())
            override fun redo() = setOrder(after, moving.first())
        })
    }

    private fun setOrder(order: List<PageState>, show: PageState) {
        // Notes pages that came since then stay, after the page they followed.
        val since = pages.withIndex().filter { it.value !in order }.map { it.value to pages.getOrNull(it.index - 1) }
        pages.clear()
        pages += order
        for ((state, after) in since) pages.add(pages.indexOf(after) + 1, state)
        structureChanged()
        goToPage(pages.indexOf(show))
    }

    /**
     * Inserts a blank page at [index] (0 = before the first page, pageCount = after the last).
     * It gets the size, colour and pattern of the page it follows (of the first page when it
     * becomes the first), and the background of an own template, but never a page of an imported PDF.
     */
    fun insertPage(index: Int) {
        if (pages.isEmpty()) return
        val at = index.coerceIn(0, pages.size)
        val model = pages[(at - 1).coerceAtLeast(0)].page
        addPage(at, PageState(pageLike(model, model.source), mutableListOf()))
    }

    /** A new page that looks like [model]. */
    private fun pageLike(model: Page, source: PageSource?) =
        Page(newId(), model.style, model.pdf?.takeIf { it.templateId.isNotEmpty() }, source = source)

    /**
     * Adds a new page for each of [pictures] (file and size) after page [after], and goes to the
     * first. They look like page [after], as in [addTextPages]. One undo step.
     */
    fun addPicturePages(after: Int, pictures: List<Pair<String, PictureGrid.Size>>) {
        val layer = activeLayerId ?: run { onLayerEditBlocked(); return }
        val style = styleForNewPages(after) ?: return
        insertPages(after + 1, pictures.map { Page(newId(), style) }, pictures.map { (file, size) ->
            val box = PictureGrid.onPage(size, style.width, style.height)
            listOf(io.github.parthkinkar.openink.model.ImageElement(newId(), (box.left + box.right) / 2, (box.top + box.bottom) / 2, box.right - box.left, box.bottom - box.top, 0f, file, layerId = layer))
        })
        goToPage(after + 1)
    }

    /** How pages made by the app after page [after] look: like it, without a planner's headings; A4 after a PDF page. */
    private fun styleForNewPages(after: Int): PageStyle? {
        val model = pages.getOrNull(after)?.page ?: return null
        val look = model.style.plain()
        return if (model.pdf != null || look.hasPdfSize) {
            look.copy(own = "", customWidth = 0f, customHeight = 0f, size = io.github.parthkinkar.openink.model.PaperSize.A4, landscape = false)
        } else look
    }

    /**
     * Adds new pages after page [after] holding [text] in a text box (as many pages as the text
     * needs), and scrolls to the first. They look like page [after], but a PDF page's size isn't
     * copied (A4 instead). Each page is one undo step. Returns how many pages were added.
     */
    fun addTextPages(after: Int, text: String): Int {
        val layer = activeLayerId ?: run { onLayerEditBlocked(); return 0 }
        val model = pages.getOrNull(after)?.page ?: return 0
        val style = styleForNewPages(after) ?: return 0
        val margin = 48f
        val width = style.width - 2 * margin
        val color = textColorOn(style.paperArgb)
        fun box(t: String) = io.github.parthkinkar.openink.model.TextElement(newId(), 0f, 0f, width, 0f, 0f, t, SUMMARY_FONT_SIZE, color, layerId = layer)
        // Fill each page with as many lines as fit.
        val chunks = ArrayList<String>()
        var current = ""
        for (line in text.lines()) {
            val candidate = if (current.isEmpty()) line else current + "\n" + line
            if (current.isNotEmpty() && TextMeasure.height(box(candidate), width) > style.height - 2 * margin) {
                chunks += current
                current = line
            } else current = candidate
        }
        if (current.isNotBlank()) chunks += current
        chunks.forEachIndexed { i, chunk ->
            val b = box(chunk)
            val h = TextMeasure.height(b, width)
            val placed = b.copy(cx = margin + width / 2, cy = margin + h / 2, height = h)
            addPage(after + 1 + i, PageState(Page(newId(), style, source = model.source), mutableListOf(), mutableListOf(placed)))
        }
        goToPage(after + 1)
        return chunks.size
    }

    /**
     * Inserts [added] (the pages of an imported PDF, their files are in the assets already) at
     * [index] as one undo step. The view stays where it was. [objects]: what's on them, one list per page.
     */
    fun insertPages(index: Int, added: List<Page>, objects: List<List<Element>> = emptyList()) {
        if (pages.isEmpty() || added.isEmpty()) return
        val at = index.coerceIn(0, pages.size)
        val source = pages[(at - 1).coerceAtLeast(0)].page.source
        val states = added.mapIndexed { i, page -> PageState(page.copy(source = source), mutableListOf(), objects.getOrNull(i).orEmpty().toMutableList()) }
        clearSelection()
        keepingCurrentPage { pages.addAll(at, states) }
        for (state in states) markModified(state.page.id)
        recordStructure(object : StructureUndo {
            override fun canApply(reverse: Boolean) = states.all(::unlockedContent)
            override fun undo() {
                val gone = states.toSet()
                if (pages.all { it in gone }) return // one page must stay
                pages.removeAll(gone)
                structureChanged()
                goToPage((at - 1).coerceIn(0, pages.lastIndex))
            }
            override fun redo() {
                states.forEachIndexed { i, state -> if (state !in pages) pages.add((at + i).coerceIn(0, pages.size), state) }
                structureChanged()
                for (state in states) markModified(state.page.id) // their files were deleted
                goToPage(pages.indexOf(states.first()))
            }
        })
    }

    /** Copies page [index] (its ink, objects, look and PDF background) right after it. */
    fun duplicatePage(index: Int) {
        val source = pages.getOrNull(index) ?: return
        clearSelection()
        // New stroke and object instances: strokes are matched by identity (selection, undo).
        val copy = PageState(source.page.copy(id = newId(), bookmarked = false, bookmarkName = "", bookmarkedAt = 0, topOffset = 0f), mutableListOf(), mutableListOf())
        val ids = newIds(source.elements)
        source.elements.mapTo(copy.elements) { e -> PassageLinks.moved(e.renewed(ids, keepLock = true), source.page.id, copy.page.id) }
        source.strokes.mapTo(copy.strokes) { s -> InkMarks.copyOf(s).also { adopt(it, ids, null, keepLock = true) } }
        addPage(index + 1, copy)
    }

    private fun addPage(at: Int, state: PageState) {
        clearSelection()
        keepingCurrentPage { pages.add(at, state) }
        markModified(state.page.id)
        recordStructure(object : StructureUndo {
            override fun canApply(reverse: Boolean) = unlockedContent(state)
            override fun undo() {
                if (pages.size > 1 && pages.remove(state)) structureChanged()
                goToPage(at.coerceAtMost(pages.lastIndex))
            }
            override fun redo() = putBack(at, state)
        })
    }

    /** Moves page [from] so it ends up at position [to]. */
    fun movePage(from: Int, to: Int) {
        if (from !in pages.indices || to !in pages.indices || from == to) return
        clearSelection()
        val state = pages[from]
        keepingCurrentPage { pages.add(to, pages.removeAt(from)) }
        recordStructure(object : StructureUndo {
            override fun undo() = moveTo(state, from)
            override fun redo() = moveTo(state, to)
        })
    }

    private fun moveTo(state: PageState, index: Int) {
        if (!pages.remove(state)) return
        pages.add(index.coerceIn(0, pages.size), state)
        structureChanged()
        goToPage(pages.indexOf(state))
    }

    /** Re-inserts a removed page (undo of delete, redo of insert) and shows it. */
    private fun putBack(index: Int, state: PageState) {
        if (state in pages) return
        pages.add(index.coerceIn(0, pages.size), state)
        structureChanged()
        markModified(state.page.id) // its files were deleted when the page was removed
        goToPage(pages.indexOf(state))
    }

    fun isBookmarked(index: Int) = pages.getOrNull(index)?.page?.bookmarked == true

    /** Bookmarks or un-bookmarks page [index]. Saved, but not an undo step (it's a marker, not content). */
    fun setBookmarked(index: Int, bookmarked: Boolean) {
        val state = pages.getOrNull(index) ?: return
        if (state.page.bookmarked == bookmarked) return
        state.page = state.page.copy(bookmarked = bookmarked, bookmarkName = "", bookmarkedAt = if (bookmarked) System.currentTimeMillis() else 0)
        keepPage(state.page.id)
        redraw() // its ribbon
        onStructureChanged()
    }

    /** Names the bookmark of page [pageId] ("" = no name). */
    fun nameBookmark(pageId: String, name: String) {
        val state = pages.firstOrNull { it.page.id == pageId && it.page.bookmarked } ?: return
        if (state.page.bookmarkName == name) return
        state.page = state.page.copy(bookmarkName = name)
        onStructureChanged()
    }

    /** Runs a change to the page list, then scrolls back to the page that was in view before it. */
    private inline fun keepingCurrentPage(change: () -> Unit) {
        val shown = pages.getOrNull(currentPageIndex())
        change()
        structureChanged()
        val index = if (shown != null && shown in pages) pages.indexOf(shown) else currentPageIndex()
        goToPage(index.coerceIn(0, pages.lastIndex))
    }

    /**
     * Applies a page style to the current page, or to every page. Ink keeps its position from the
     * page's top-left corner (a smaller page can cut off ink near its edges). [background] is that of
     * the own template [style] names; without it, one that pages here already have is used.
     */
    fun applyStyle(style: PageStyle, allPages: Boolean, background: PdfBackground? = null, page: Int = currentPageIndex()) {
        val template = if (style.own.isEmpty()) null else background ?: pages.firstNotNullOfOrNull { p -> p.page.pdf?.takeIf { it.templateId == style.own } }
        val look = if (template == null) style.withoutOwn() else style
        val current = page.coerceIn(0, pages.lastIndex.coerceAtLeast(0))
        val oldWidth = maxWidth
        val before = pages.associate { it.page.id to it.page }
        clearSelection()
        for ((i, state) in pages.withIndex()) {
            if (!allPages && i != current) continue
            // PDF pages always keep the PDF's size. A look taken from a PDF-sized page (custom size)
            // changes colour and pattern only; a chosen paper size (A3…A7) resizes the page.
            val own = state.page.style
            state.page = when {
                state.page.imported != null -> state.page.copy(style = look.copy(own = "").onSizeOf(own))
                template != null -> state.page.copy(style = look, pdf = template)
                else -> state.page.copy(style = if (look.hasPdfSize) look.onSizeOf(own.withoutOwn()) else look, pdf = null)
            }
        }
        structureChanged()
        // A new size or orientation changes the widest page: zoom so it fits the screen again.
        if (maxWidth != oldWidth) scale = defaultScale()
        goToPage(current)

        val after = pages.associate { it.page.id to it.page }
        recordStructure(object : StructureUndo {
            override fun undo() = restorePages(before)
            override fun redo() = restorePages(after)
        })
    }

    /** Puts back page styles from a snapshot (undo/redo of a template change); keeps the current page in view. */
    private fun restorePages(snapshot: Map<String, Page>) {
        val current = currentPageIndex()
        val oldWidth = maxWidth
        for (state in pages) snapshot[state.page.id]?.let { state.page = it }
        structureChanged()
        if (maxWidth != oldWidth) scale = defaultScale()
        goToPage(current)
    }

    /** The cumulative origin shift used by links to this page (zero for old pages). */
    fun pageTopOffset(pageId: String): Float? = pages.firstOrNull { it.page.id == pageId }?.page?.topOffset

    /** Editor proof that all loaded content can be safely used for a shift or shrink. */
    var resizeContentError: () -> String? = { "Could not verify saved page content." }

    /** Local remembered places/queued jumps are shifted by this delta on Apply, Undo and Redo. */
    var onPageResized: (String, Float, Float) -> Unit = { _, _, _ -> }

    fun canResizePage(pageId: String): Boolean = !viewOnly && pages.any {
        it.page.id == pageId && it.filled && it !== draft && PageResize.eligible(it.page)
    }

    /** A pure preview of the requested edges. All values are points, positive grows the sheet. */
    fun planPageResize(pageId: String, left: Float, top: Float, right: Float, bottom: Float): PageResize.Plan? {
        val state = pages.firstOrNull { it.page.id == pageId } ?: return null
        if (!canResizePage(pageId)) return null
        val first = PageResize.plan(state.page.style, left, top, right, bottom)
        if (!first.valid || !first.changed) return first
        val translates = first.left != 0f || first.top != 0f
        val shrinks = first.left < 0f || first.top < 0f || first.right < 0f || first.bottom < 0f
        if (translates || shrinks) {
            if (pages.any { !it.filled }) return first.copy(error = "Wait until all notebook pages have loaded.")
            val proof = runCatching { resizeContentError() }.getOrElse { "Could not verify saved page content." }
            if (proof != null) return first.copy(error = proof)
        }
        if (!(state.page.topOffset + first.top).isFinite())
            return first.copy(error = "Page origin could not be represented.")
        if (shrinks) {
            // Include all layers regardless of visibility or lock. Also include passage boxes that
            // are stored on a different page's sticky note.
            val bounds = runCatching {
                var all = PageResizeContent.bounds(state.strokes, state.elements)
                fun add(b: PageResize.Bounds) { all = all?.union(b) ?: b }
                for (other in pages) for (element in other.elements) {
                    if (element is StickyElement) element.link?.takeIf { it.region == pageId }?.boxes?.forEach {
                        add(PageResize.Bounds(it.left, it.top, it.right, it.bottom))
                    }
                }
                all
            }.getOrElse { return first.copy(error = "Could not verify all page content.") }
            val checked = PageResize.plan(state.page.style, left, top, right, bottom, bounds)
            if (!checked.valid) return checked
        }
        return first
    }

    /**
     * Moves the page's edges. Everything is converted first, so a stroke that can't be moved
     * changes nothing. One undo step: undoing it moves back what is on the page by then, in
     * whatever order other undo steps left it ([ResizePairs]).
     */
    fun applyPageResize(pageId: String, left: Float, top: Float, right: Float, bottom: Float): Boolean {
        if (!canResizePage(pageId) || !preparePageResize()) return false
        val plan = planPageResize(pageId, left, top, right, bottom)?.takeIf { it.valid && it.changed } ?: return false
        val state = pages.firstOrNull { it.page.id == pageId } ?: return false
        val dx = plan.left
        val dy = plan.top
        val before = state.page
        val after = before.copy(style = plan.styleOf(before.style), topOffset = before.topOffset + dy)
        fun moved(s: Stroke, back: Boolean) = if (back) PageResizeContent.translate(s, -dx, -dy) else PageResizeContent.translate(s, dx, dy)
        /** An object of page [on]; a note on any page can be linked to a passage of this one. */
        fun moved(on: PageState, old: Element, back: Boolean): Element {
            val x = if (back) -dx else dx
            val y = if (back) -dy else dy
            if (x == 0f && y == 0f) return old
            val e = if (on === state) PageResizeContent.translate(old, x, y) else old
            val link = (e as? StickyElement)?.link?.takeIf { it.region == pageId } ?: return e
            return e.copy(link = link.copy(boxes = link.boxes.map { LinkBox(it.left + x, it.top + y, it.right + x, it.bottom + y) }))
        }
        val ink = ResizePairs(state.strokes.map { it to (moved(it, back = false) ?: return false) })
        val objects = ResizePairs(pages.filter { it.filled }.flatMap { p -> p.elements.map { it to moved(p, it, back = false) } })

        fun step(back: Boolean) {
            val viewport = currentView(false)
            val from = state.page.style
            val to = if (back) before else after
            state.page = PageResize.restoreStyle(state.page, to)
            if (dx != 0f || dy != 0f) for (p in pages) {
                if (!p.filled) continue
                val elements = p.elements.map { objects.other(it, back) ?: moved(p, it, back) }
                val strokes = if (p === state) p.strokes.map { ink.other(it, back) ?: moved(it, back) ?: it } else p.strokes
                if (p !== state && elements == p.elements) continue
                if (p === state) { p.strokes.clear(); p.strokes.addAll(strokes) }
                p.elements.clear(); p.elements.addAll(elements)
                markModified(p.page.id)
            }
            structureChanged()
            val x = if (back) -dx else dx
            val y = if (back) -dy else dy
            viewport?.let { view ->
                restoreView(if (view.regionKey == pageId) view.copy(
                    x = PageResize.shiftedViewCoordinate(view.x, x, from.width, to.style.width),
                    y = PageResize.shiftedViewCoordinate(view.y, y, from.height, to.style.height),
                ) else view)
            }
            redraw()
            // A remembered place that can't be written must not keep the resize out of Undo.
            runCatching { onPageResized(pageId, x, y) }.onFailure {
                android.widget.Toast.makeText(context, "Page resized, but a remembered position could not be updated.", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        recordStructure(object : StructureUndo {
            override fun blockedReason() = "This page changed, so its size can't be changed back."
            override fun canApply(reverse: Boolean) = state in pages && state.filled &&
                PageResize.sameGeometry(state.page, if (reverse) after else before) &&
                state.strokes.all { ink.other(it, reverse) != null || moved(it, reverse) != null }
            override fun undo() = step(back = true)
            override fun redo() = step(back = false)
        })
        step(back = false)
        return true
    }

    fun clearCurrentPage() {
        val state = pages.getOrNull(currentPageIndex()) ?: return
        if (state.strokes.isEmpty() && state.elements.isEmpty()) return
        clearSelection()
        val removed = if (layerPolicy.notesOnly) state.strokes.toList() else state.strokes.filter { isLayerWritable(it) }
        val removedElements = if (layerPolicy.notesOnly) state.elements.toList() else state.elements.filter { isLayerWritable(it) }
        if (removed.isEmpty() && removedElements.isEmpty()) { onLayerEditBlocked(); return }
        val removedIds = removedElements.mapTo(HashSet()) { it.id }
        val positions = state.elements.withIndex().filter { (_, e) -> e.id in removedIds }.associate { it.value.id to it.index }
        val removedSet = removed.toSet()
        val strokePositions = if (removed.size == state.strokes.size) emptyMap() else
            state.strokes.withIndex().filter { (_, s) -> s in removedSet }.associate { it.value to it.index }
        if (removed.size == state.strokes.size) state.strokes.clear() else state.strokes.removeAll(removedSet)
        if (removedElements.size == state.elements.size) state.elements.clear() else state.elements.removeAll(removedElements.toSet())
        record(listOf(RegionChange(state.page.id, removed, emptyList(), removedElements, emptyList(),
            removedAt = positions, removedStrokesAt = strokePositions)))
        markModified(state.page.id)
        redraw()
    }

    private fun structureChanged() {
        draft = null // part of the page list from now on, so undo and redo find it there
        relayout()
        clampViewport()
        redraw()
        onStructureChanged()
    }

    /** Page nearest to document y-coordinate [docY]. */
    private fun pageIndexAt(docY: Float): Int {
        if (pages.isEmpty()) return 0
        for (i in pages.indices) {
            if (docY < tops[i] + pages[i].page.style.height + Paper.GAP / 2) return i
        }
        return pages.lastIndex
    }

    override fun paperAt(docX: Float, docY: Float): io.github.parthkinkar.openink.model.LinkBox? {
        val i = pageIndexAt(docY)
        val style = pages.getOrNull(i)?.page?.style ?: return null
        val edge = minOf(style.width, style.height) * 0.03f
        return io.github.parthkinkar.openink.model.LinkBox(lefts[i] + edge, tops[i] + edge, lefts[i] + style.width - edge, tops[i] + style.height - edge)
    }

    private fun access(index: Int): RegionAccess? = pages.getOrNull(index)?.let {
        RegionAccess(it.page.id, lefts[index], tops[index], it.strokes, it.elements)
    }

    // ---- InkSurfaceView ----------------------------------------------------------------------

    override fun scrollBounds(out: RectF) {
        out.set(0f, 0f, maxWidth, totalHeight)
    }

    override fun regionForNewStroke(docX: Float, docY: Float) =
        if (pages.isEmpty()) null else access(pageIndexAt(docY))

    override fun startsInGutter(docX: Float, docY: Float, tolerance: Float): Boolean {
        if (pages.isEmpty()) return false
        // Check every page whose vertical span could be within the tolerance. Adjacent pages
        // may have different widths, so looking only at the widest page would be wrong.
        val first = pageIndexAt(docY - tolerance)
        val last = pageIndexAt(docY + tolerance)
        return (first..last).none { i ->
            val style = pages[i].page.style
            GutterScroll.nearPage(docX, docY, lefts[i], tops[i], style.width, style.height, tolerance)
        }
    }

    override fun regionsIn(left: Float, top: Float, right: Float, bottom: Float): List<RegionAccess> {
        if (pages.isEmpty()) return emptyList()
        return (pageIndexAt(top)..pageIndexAt(bottom)).mapNotNull(::access)
    }

    override fun allRegionKeys(): List<String> = pages.map { it.page.id }

    override fun regionNumber(key: String): Int? = pages.indexOfFirst { it.page.id == key }.takeIf { it >= 0 }?.plus(1)

    override fun regionWidth(key: String): Float? = pages.firstOrNull { it.page.id == key }?.page?.style?.width

    override fun regionHeight(key: String): Float? = pages.firstOrNull { it.page.id == key }?.page?.style?.height

    override fun printedLinesAt(docX: Float, docY: Float): Tidy.Guide? {
        val i = pageIndexAt(docY)
        val g = pages.getOrNull(i)?.page?.style?.let { PagePainter.printedLines(it, page = true, nearY = docY) } ?: return null
        return Tidy.Guide(tops[i] + g.first, g.spacing, tops[i] + g.last)
    }

    override fun textGuideAt(docX: Float, docY: Float): TextGuide? {
        val i = pageIndexAt(docY)
        val page = pages.getOrNull(i)?.page?.takeIf { it.pdf == null } ?: return null
        val g = PagePainter.textGuide(page.style, page = true, nearY = docY) ?: return null
        return TextGuide(tops[i] + g.first, g.spacing, tops[i] + g.last, lefts[i], g.columnStep)
    }

    override fun writingEdgeAt(docX: Float, docY: Float): Float? {
        val i = pageIndexAt(docY)
        return pages.getOrNull(i)?.let { lefts[i] + it.page.style.width - 8f }
    }

    override fun showRegionStart(key: String) = goToPage(pages.indexOfFirst { it.page.id == key })

    override fun region(key: String, create: Boolean): RegionAccess? {
        val index = pages.indexOfFirst { it.page.id == key }
        return if (index < 0) null else access(index)
    }

    override fun backgroundPainter(area: RectF, asSeen: Boolean): (Canvas, Float) -> Unit {
        // Pages under the area, captured now (the painter runs on a background thread).
        val under = pages.indices.mapNotNull { i ->
            val style = pages[i].page.style
            val r = RectF(lefts[i], tops[i], lefts[i] + style.width, tops[i] + style.height)
            if (RectF.intersects(r, area)) r to style else null
        }
        val desk = deskColor
        val pdfs = pages.indices.associate { pages[it].page.id to pages[it].page.pdf }
        val ids = pages.indices.mapNotNull { i ->
            val style = pages[i].page.style
            val r = RectF(lefts[i], tops[i], lefts[i] + style.width, tops[i] + style.height)
            if (RectF.intersects(r, area)) pages[i].page.id else null
        }
        val nights = pages.filter { asSeen && nightMode && !paperDark(it.page) }.mapTo(HashSet()) { it.page.id }
        val dir = assetsDir
        return { canvas, pxPerPt ->
            canvas.drawColor(desk)
            val source = dir?.let { PdfPageSource(it) }
            for ((k, pair) in under.withIndex()) {
                val (r, style) = pair
                val save = canvas.save()
                canvas.translate(r.left, r.top)
                canvas.clipRect(0f, 0f, style.width, style.height)
                val bg = pdfs[ids[k]]
                NightMode.drawPaper(canvas, ids[k] in nights, style) { shown ->
                    PagePainter.drawPaper(canvas, shown, background = if (bg != null && source != null) {
                        { c -> NightMode.draw(c, shown !== style) { PdfPageSource.drawBlocking(c, source, bg, style.width, style.height, pxPerPt) } }
                    } else null)
                }
                canvas.restoreToCount(save)
            }
            source?.close()
        }
    }

    // ---- Pull up at the end to add a page ------------------------------------------------------

    override fun canPull() = !viewOnly && pages.isNotEmpty()

    override fun canGutterPull() = canPull() && !hasPdf()

    /** Pull distance (screen px) that adds a page when released. */
    private val pullToAdd get() = 120 * density

    override fun onPullReleased(pull: Float) {
        if (pull < pullToAdd) return
        // The new page looks like the last one (a page after a PDF page gets its size, not the PDF).
        val state = PageState(Page(newId(), pages.last().page.style, source = pages.last().page.source), mutableListOf())
        pages.add(state)
        structureChanged()
        goToPage(pages.lastIndex)
        recordStructure(object : StructureUndo {
            override fun canApply(reverse: Boolean) = unlockedContent(state)
            override fun undo() {
                if (pages.size > 1 && pages.remove(state)) structureChanged()
            }
            override fun redo() {
                if (state in pages) return
                pages.add(state)
                structureChanged()
                markModified(state.page.id) // its ink files were removed when the page was
                goToPage(pages.lastIndex)
            }
        })
    }

    // FigCraft "Pull-to-Add Page": the pages slide up and a "Page N" card grows under the last
    // one: peeking (dashed, progress ring with ↑), almost ready from 80 % (dashed primary, "+"),
    // and at the threshold a solid card with a filled "+" and "Release to add Page N" (haptic tick).

    /** The pages slide up 1.5× the pull, making room for the card. */
    override val contentSlide: Float get() = if (pull > 0f) pull * 1.5f else 0f

    private var pullWasReady = false
    private val pullFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pullStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val inter = runCatching { androidx.core.content.res.ResourcesCompat.getFont(context, io.github.parthkinkar.openink.R.font.inter_variable) }.getOrNull()
    private fun interWeight(w: Int): Typeface =
        if (inter != null && android.os.Build.VERSION.SDK_INT >= 28) Typeface.create(inter, w, false) else Typeface.DEFAULT
    private val pullMedium by lazy { interWeight(500) }
    private val pullSemi by lazy { interWeight(600) }
    private val pullText = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pullRect = RectF()
    private val pullPath = android.graphics.Path()

    /** The 2.0 theme colours the overlay needs (the view has no Compose theme). */
    private class PullColors(
        val card: Int, val outline: Int, val text: Int, val textMuted: Int, val textFaint: Int,
        val primary: Int, val onPrimary: Int, val primarySoft: Int, val onPrimarySoft: Int,
    )
    private val pullDark = PullColors(
        0xFF1C1D22.toInt(), 0xFF2D2F37.toInt(), 0xFFEDEEF3.toInt(), 0xFF9C9FAD.toInt(), 0xFF6C6F7C.toInt(),
        0xFF8FA3FF.toInt(), 0xFF0D1850.toInt(), 0xFF262F5E.toInt(), 0xFFD9DFFF.toInt(),
    )
    private val pullLight = PullColors(
        0xFFFFFFFF.toInt(), 0xFFDCDFE7.toInt(), 0xFF14151A.toInt(), 0xFF5C606E.toInt(), 0xFF8B8F9C.toInt(),
        0xFF3B5BDB.toInt(), 0xFFFFFFFF.toInt(), 0xFFE1E6FF.toInt(), 0xFF1D2E85.toInt(),
    )

    override fun drawOverlay(canvas: Canvas) {
        if (pull <= 0f || pages.isEmpty()) { pullWasReady = false; return }
        val d = density
        val c = if (darkDesk) pullDark else pullLight
        val progress = (pull / pullToAdd).coerceIn(0f, 1f)
        val ready = progress >= 1f
        val almost = progress >= 0.8f
        if (ready && !pullWasReady) performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
        pullWasReady = ready
        val number = pages.size + 1

        // The card, under the (slid up) last page and kept on screen.
        val cx = (width + padLeft - padRight) / 2f
        val lastBottom = offsetY + (tops[pages.lastIndex] + pages.last().page.style.height) * scale - contentSlide
        val cardW = (196f + 28f * progress) * d
        val cardH = (56f + 56f * progress) * d
        val cardTop = minOf(lastBottom + (50f + 16f * progress) * d, height - padBottom - cardH - 16 * d)
        val left = cx - cardW / 2
        val radius = 12 * d
        pullRect.set(left, cardTop, left + cardW, cardTop + cardH)
        pullFill.color = c.card
        if (ready) pullFill.setShadowLayer(20 * d, 0f, 8 * d, 0x45000000) else pullFill.clearShadowLayer()
        canvas.drawRoundRect(pullRect, radius, radius, pullFill)
        pullFill.clearShadowLayer()
        if (ready) {
            // Header strip in primarySoft, clipped to the card's top corners.
            canvas.save()
            pullPath.reset()
            pullPath.addRoundRect(pullRect, radius, radius, android.graphics.Path.Direction.CW)
            canvas.clipPath(pullPath)
            pullFill.color = c.primarySoft
            canvas.drawRect(left, cardTop, left + cardW, cardTop + 28 * d, pullFill)
            canvas.restore()
            pullStroke.pathEffect = null
            pullStroke.strokeWidth = 1 * d
            pullStroke.color = c.outline
            var y = cardTop + 48 * d
            while (y < cardTop + cardH - 12 * d) { canvas.drawLine(left + 14 * d, y, left + cardW - 14 * d, y, pullStroke); y += 20 * d }
        } else {
            pullStroke.strokeWidth = 1 * d
            pullStroke.color = if (almost) c.primary else c.textFaint
            pullStroke.pathEffect = android.graphics.DashPathEffect(floatArrayOf(4 * d, 4 * d), 0f)
            var y = cardTop + 32 * d
            while (y < cardTop + cardH - 8 * d) { canvas.drawLine(left + 12 * d, y, left + cardW - 12 * d, y, pullStroke); y += 12 * d }
        }
        // Border: dashed grey → dashed primary → solid primary.
        pullStroke.strokeWidth = 1.5f * d
        pullStroke.color = if (almost) c.primary else c.textFaint
        pullStroke.pathEffect = if (ready) null else android.graphics.DashPathEffect(floatArrayOf(6 * d, 5 * d), 0f)
        canvas.drawRoundRect(pullRect, radius, radius, pullStroke)
        pullStroke.pathEffect = null
        // "Page N" label.
        pullText.textAlign = Paint.Align.LEFT
        pullText.typeface = if (almost) pullSemi else pullMedium
        pullText.textSize = (if (ready) 10.5f else 10f) * resources.displayMetrics.scaledDensity
        pullText.color = when { ready -> c.onPrimarySoft; almost -> c.primary; else -> c.textFaint }
        canvas.drawText("Page $number", left + (if (ready) 14 else 12) * d, cardTop + (if (ready) 18 else 18) * d, pullText)

        // Ring on the card's top edge.
        val ry = cardTop
        if (ready) {
            pullFill.color = c.primarySoft
            canvas.drawCircle(cx, ry, 31 * d, pullFill)
            pullFill.color = c.primary
            pullFill.setShadowLayer(12 * d, 0f, 4 * d, 0x40000000)
            canvas.drawCircle(cx, ry, 24 * d, pullFill)
            pullFill.clearShadowLayer()
            drawPlus(canvas, cx, ry, 7 * d, 2.5f * d, c.onPrimary)
        } else {
            pullFill.color = c.card
            canvas.drawCircle(cx, ry, 22 * d, pullFill)
            pullStroke.strokeWidth = 3 * d
            pullStroke.color = c.outline
            canvas.drawCircle(cx, ry, 19 * d, pullStroke)
            pullStroke.color = c.primary
            pullRect.set(cx - 19 * d, ry - 19 * d, cx + 19 * d, ry + 19 * d)
            canvas.drawArc(pullRect, -90f, 360f * progress, false, pullStroke)
            if (almost) {
                drawPlus(canvas, cx, ry, 7 * d, 2f * d, c.primary)
            } else {
                // ↑
                pullStroke.strokeWidth = 2f * d
                canvas.drawLine(cx, ry + 7 * d, cx, ry - 7 * d, pullStroke)
                canvas.drawLine(cx - 5.5f * d, ry - 1.5f * d, cx, ry - 7 * d, pullStroke)
                canvas.drawLine(cx + 5.5f * d, ry - 1.5f * d, cx, ry - 7 * d, pullStroke)
            }
        }

        // The capsule with what happens.
        val label = when { ready -> "Release to add Page $number"; almost -> "Pull up to add Page $number"; else -> "Pull up to add a page" }
        pullText.textAlign = Paint.Align.CENTER
        pullText.typeface = if (ready) pullSemi else pullMedium
        pullText.textSize = 12.5f * resources.displayMetrics.scaledDensity
        val textW = pullText.measureText(label)
        val pillH = 34 * d
        val pillCy = minOf(cardTop + 52 * d, cardTop + cardH - 4 * d)
        pullRect.set(cx - textW / 2 - 15 * d, pillCy - pillH / 2, cx + textW / 2 + 15 * d, pillCy + pillH / 2)
        pullFill.color = if (ready) c.primarySoft else c.card
        pullFill.setShadowLayer(12 * d, 0f, 4 * d, 0x33000000)
        canvas.drawRoundRect(pullRect, pillH / 2, pillH / 2, pullFill)
        pullFill.clearShadowLayer()
        pullStroke.strokeWidth = 1 * d
        pullStroke.color = if (almost) c.primary else c.outline
        canvas.drawRoundRect(pullRect, pillH / 2, pillH / 2, pullStroke)
        pullText.color = when { ready -> c.onPrimarySoft; almost -> c.text; else -> c.textMuted }
        canvas.drawText(label, cx, pillCy - (pullText.ascent() + pullText.descent()) / 2, pullText)
    }

    private fun drawPlus(canvas: Canvas, cx: Float, cy: Float, arm: Float, stroke: Float, color: Int) {
        pullStroke.pathEffect = null
        pullStroke.strokeWidth = stroke
        pullStroke.color = color
        canvas.drawLine(cx - arm, cy, cx + arm, cy, pullStroke)
        canvas.drawLine(cx, cy - arm, cx, cy + arm, pullStroke)
    }

    /**
     * Grey desk around the pages; a mid grey in app dark mode (the paper keeps its colour), light
     * enough that charcoal and black pages stand out from it.
     */
    var darkDesk = false
        set(value) {
            field = value
            pageBorder.color = if (value) 0x40FFFFFF else 0x1F000000
            redraw()
        }
    /** Colour around the pages (the editor passes the library's background colour). */
    var deskArgb: Int? = null
        set(value) { field = value; redraw() }
    private val deskColor get() = deskArgb ?: if (darkDesk) 0xFF3B3E45.toInt() else 0xFFE7EAEE.toInt()
    private val pageBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0x1F000000
        strokeWidth = 1f
    }
    private val ribbon = PageRibbon(resources.displayMetrics.density)
    private val pageRect = RectF()
    private val pageToScreen = Matrix()

    override fun drawContent(canvas: Canvas) {
        canvas.drawColor(deskColor)
        for ((i, state) in pages.withIndex()) {
            val style = state.page.style
            pageRect.set(lefts[i], tops[i], lefts[i] + style.width, tops[i] + style.height)
            docToScreen.mapRect(pageRect)
            if (pageRect.bottom < 0 || pageRect.top > height) { // off screen
                if (!notesHidden) prepareInk(i, state)
                continue
            }

            canvas.drawRect(pageRect, pageBorder)
            if (state.page.bookmarked) ribbon.draw(canvas, pageRect.right, pageRect.top, Paper.GAP * scale, width.toFloat())
            pageToScreen.set(docToScreen)
            pageToScreen.preTranslate(lefts[i], tops[i])
            val save = canvas.save()
            canvas.concat(pageToScreen)
            canvas.clipRect(0f, 0f, style.width, style.height)
            val bg = state.page.pdf
            val pdf = pdfPages
            val night = nightMode && !paperDark(state.page)
            NightMode.drawPaper(canvas, night, style) { shown ->
                PagePainter.drawPaper(canvas, shown, background = if (bg != null && pdf != null) {
                    // A PDF page is always turned dark by the filter.
                    { c -> NightMode.draw(c, shown !== style) { pdf.draw(c, bg, style.width, style.height) } }
                } else null)
            }
            state.page.source?.let { PagePainter.drawSource(canvas, it.number, night || paperDark(state.page)) }
            if (notesHidden) { canvas.restoreToCount(save); continue }
            drawElements(canvas, state.elements, night, pageToScreen)
            val line = lineOn(state.page.id)
            if (state.strokes.isNotEmpty() || line != null) {
                drawFinished(canvas, listOf(inkOf(state, night)), line, night, paperDark(state.page) != night, pageToScreen)
            }
            drawTapes(canvas, state.elements, night)
            canvas.restoreToCount(save)
        }
        // Once the view stops moving, render the visible parts of PDF pages sharply.
        if (pdfPages != null) {
            removeCallbacks(sharpenPdf)
            postDelayed(sharpenPdf, SHARPEN_DELAY_MS)
        }
    }

    private fun inkOf(state: PageState, night: Boolean): RegionInk {
        if (!layerPolicy.notesOnly) return layeredRegion(state.page.id, state.strokes, state.elements, night)
        val dim = TaskMarks.dimmer(state.elements)
        if (dim == null) sortedInk(state.page.id, state.strokes, night)?.let { return it }
        val strokes = state.strokes.filter { !isHidden(it) }
        val shown = if (!night && dim == null) strokes else strokes.map { s -> (if (night) NightMode.ink(s) else s).let { dim?.invoke(it) ?: it } }
        return RegionInk(state.page.id, strokes, shown)
    }

    /** Page [i] is off screen: when it's near, its ink is prepared for scrolling there. */
    private fun prepareInk(i: Int, state: PageState) {
        val far = height * InkTiles.AHEAD
        if (pageRect.bottom < -far || pageRect.top > height + far) return
        onScreen.set(toDocX(0f) - lefts[i], toDocY(0f) - tops[i], toDocX(width.toFloat()) - lefts[i], toDocY(height.toFloat()) - tops[i])
        prepareFinished(state.page.id, state.strokes.size, onScreen) { inkOf(state, nightMode && !paperDark(state.page)) }
    }

    private val onScreen = RectF()

    private val sharpenPdf = Runnable {
        val pdf = pdfPages ?: return@Runnable
        // Visible document area, with a quarter screen extra above and below for small scrolls.
        val extra = height * 0.25f
        val visible = RectF(toDocX(0f), toDocY(-extra), toDocX(width.toFloat()), toDocY(height + extra))
        val requests = pages.indices.mapNotNull { i ->
            val bg = pages[i].page.pdf ?: return@mapNotNull null
            val style = pages[i].page.style
            val r = RectF(lefts[i], tops[i], lefts[i] + style.width, tops[i] + style.height)
            if (!r.intersect(visible)) return@mapNotNull null
            r.offset(-lefts[i], -tops[i]) // into page points
            PdfPageRenderer.DetailRequest(bg, r, scale, style.width, style.height)
        }
        pdf.requestDetail(requests)
    }

    private companion object {
        /** How long the view must be still before PDF pages are re-rendered sharply. */
        const val SHARPEN_DELAY_MS = 150L
    }
}
