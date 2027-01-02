package io.github.parthkinkar.openink.canvas

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import io.github.parthkinkar.openink.ai.CANVAS_REGION
import io.github.parthkinkar.openink.ai.PlacedStroke
import io.github.parthkinkar.openink.ai.RegionSnapshot
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.MotionEvent
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.Stroke
import io.github.parthkinkar.openink.model.Element
import io.github.parthkinkar.openink.model.PageSource
import io.github.parthkinkar.openink.model.PageStyle
import io.github.parthkinkar.openink.model.PageTemplate
import io.github.parthkinkar.openink.storage.NotebookStore
import java.util.concurrent.Executors
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * One endless canvas (Notewise doesn't have this). It starts one screen big and grows to the right
 * and downwards as you write near its edge, like Nebo: you can always scroll one screen past
 * the furthest ink.
 *
 * Storage and drawing split the canvas into square tiles of [TILE] points. A stroke belongs to the
 * tile where the pen first touched down (strokes stay in canvas coordinates, so a stroke may stick
 * out of its tile; each tile caches the bounds of its actual ink). Only tiles whose ink is on screen get drawn, so a huge canvas stays fast.
 * Region key = "tx_ty" tile index.
 *
 * A minimap appears while scrolling or zooming (bottom-right). Drag on it to jump around.
 */
@SuppressLint("ViewConstructor")
class InfiniteCanvasView(context: Context) : InkSurfaceView(context) {

    private class Tile(val key: String, val strokes: MutableList<Stroke>, val elements: MutableList<Element> = mutableListOf()) {
        /** Union of the bounds of the tile's ink and objects; null when empty. Recomputed when stale. */
        var bounds: RectF? = null
        var boundsValid = false
    }

    private val tiles = mutableMapOf<String, Tile>()

    /** Look of the whole canvas: paper colour and pattern (size isn't used: the canvas is endless). */
    var style: PageStyle = PageStyle(template = PageTemplate.DOTTED)
        private set

    override val minZoom = 0.12f
    // The canvas is paper edge to edge; only the floating bars take space.
    override val sideMargin = 0f
    override val topMargin = 0f
    override val bottomMargin = 0f

    fun setContent(style: PageStyle, content: Map<String, NotebookStore.RegionContent>) {
        this.style = style
        clearSelection()
        tiles.clear()
        for ((key, c) in content) tiles[key] = Tile(key, c.strokes.toMutableList(), c.elements.toMutableList())
        contentBoundsValid = false
        visibleBoundsValid = false
        passages = null
        clearHistory()
        resetViewport()
        rebuildMinimapSoon()
        redraw()
    }

    /** Changes the canvas template. One undo step. */
    fun applyStyle(style: PageStyle) {
        val before = this.style
        setStyle(style)
        recordStructure(object : StructureUndo {
            override fun undo() = setStyle(before)
            override fun redo() = setStyle(style)
        })
    }

    private fun setStyle(style: PageStyle) {
        this.style = style
        redraw()
        rebuildMinimapSoon()
        onStructureChanged()
    }

    /** Copy of a tile's strokes for saving on a background thread (empty = delete the tile file). */
    fun strokesOf(key: String): List<Stroke> = tiles[key]?.strokes?.toList().orEmpty()

    /** Copy of a tile's objects for saving. */
    fun elementsOf(key: String): List<Element> = tiles[key]?.elements?.toList().orEmpty()

    fun isEmpty() = tiles.values.all { it.strokes.isEmpty() && it.elements.isEmpty() }

    /** Zooms out (or in) so all the ink fits on screen. */
    override fun zoomToFitContent() = glideTo { zoomToFit() }

    /** Everything on the canvas, or 100% at that spot when everything is shown already. */
    override fun onDoubleTap(x: Float, y: Float) {
        val docX = toDocX(x)
        val docY = toDocY(y)
        // A few words aren't blown up to the whole screen.
        val all = { zoomToFit(most = 2f) }
        if (!isAt(all)) return glideTo(all)
        glideTo {
            scale = fitScale
            centerOn(docX, docY)
        }
    }

    override fun currentPaperArgb(): Int = style.paperArgb

    /** Search results on the canvas are in canvas coordinates. */
    override fun searchOrigin(key: String): Pair<Float, Float> = 0f to 0f

    override fun allElements(): Sequence<Pair<String, List<Element>>> = tiles.values.asSequence().map { it.key to it.elements }

    override fun passageRegion(docX: Float, docY: Float): String = CANVAS_REGION

    override fun markSources() = listOfNotNull(markSource(textSnapshot(0f, 0f), page = null, number = null))

    override fun textSnapshot(docX: Float, docY: Float): RegionSnapshot {
        val ordered = tiles.toSortedMap().values // the search index's order
        return RegionSnapshot(CANVAS_REGION,
            visibleReadOrder(layerPolicy, ordered.flatMap { it.strokes }, InkMarks::layerOf).map { PlacedStroke(it) },
            visibleLayerElements(ordered.flatMap { it.elements }), null, 0f)
    }

    private fun zoomToFit(most: Float = maxZoom) {
        val area = visibleContentBounds()?.let { RectF(it).apply { inset(-FIT_PADDING, -FIT_PADDING) } } ?: initialArea()
        showRect(area, most)
    }

    /** Puts something sent from [target] in view, under what's there. One undo step. */
    fun addSent(note: SentNote, target: PageSource, targetY: Float?, targetPageTopOffset: Float) {
        val layer = activeLayerId ?: run { onLayerEditBlocked(); return }
        val (cx, cy, vw, vh) = visibleCenterAndSize().toList()
        val fit = fitSent(note, minOf(vw * 0.8f, 440f), maxOf(vh, 200f))
        val left = cx - (fit.width + SentNote.BADGE) / 2
        val right = left + fit.width + 6f + SentNote.BADGE
        var top = cy - vh / 2 + 24f
        val r = RectF()
        for (region in regionsIn(left, top, right, cy + vh / 2)) {
            region.elements.forEach { ElementGeometry.bounds(it, region.originX, region.originY, r); if (r.right > left && r.left < right && r.top < cy + vh / 2) top = maxOf(top, r.bottom + SentNote.GAP) }
            region.strokes.forEach { if (SelectionMath.bounds(it, region.originX, region.originY, r) && r.right > left && r.left < right && r.top < cy + vh / 2) top = maxOf(top, r.bottom + SentNote.GAP) }
        }
        val (elements, strokes) = makeSent(note, fit, left, top, right - SentNote.BADGE / 2, style.paperArgb, target, targetY, targetPageTopOffset)
        clearSelection()
        val changes = ChangeSet()
        for (e in elements) {
            val to = regionForNewStroke(e.cx, e.cy) ?: continue
            val placed = e.placed(e.cx - to.originX, e.cy - to.originY, e.width, e.height, e.rotation).withLayer(layer)
            to.elements.add(placed)
            changes.addElement(to.key, placed)
        }
        for (s in strokes) {
            if (!SelectionMath.bounds(s, 0f, 0f, r)) continue
            val to = regionForNewStroke(r.centerX(), r.centerY()) ?: continue
            val placed = SelectionMath.transformed(s, 0f, 0f, android.graphics.Matrix(), 1f, to.originX, to.originY) ?: continue
            InkMarks.setLayer(placed, layer)
            to.strokes.add(placed)
            changes.add(to.key, placed)
        }
        changes.commit()
        centerOn(cx, top + fit.height / 2)
        flashPlace(RectF(left, top, right, top + fit.height))
    }

    /** Removes all ink. Undoable. */
    fun clearAll() {
        clearSelection()
        val changes = tiles.mapNotNull { (key, tile) ->
            val strokes = if (layerPolicy.notesOnly) tile.strokes.toList() else tile.strokes.filter { isLayerWritable(it) }
            val elements = if (layerPolicy.notesOnly) tile.elements.toList() else tile.elements.filter { isLayerWritable(it) }
            if (strokes.isEmpty() && elements.isEmpty()) return@mapNotNull null
            val removedIds = elements.mapTo(HashSet()) { it.id }
            val positions = tile.elements.withIndex().filter { (_, e) -> e.id in removedIds }.associate { it.value.id to it.index }
            val removedSet = strokes.toSet()
            val strokePositions = if (strokes.size == tile.strokes.size) emptyMap() else
                tile.strokes.withIndex().filter { (_, s) -> s in removedSet }.associate { it.value to it.index }
            RegionChange(key, strokes, emptyList(), elements, emptyList(), removedAt = positions,
                removedStrokesAt = strokePositions).also {
                if (strokes.size == tile.strokes.size) tile.strokes.clear() else tile.strokes.removeAll(removedSet)
                if (elements.size == tile.elements.size) tile.elements.clear() else tile.elements.removeAll(elements.toSet())
            }
        }
        if (changes.isEmpty()) {
            if (!isEmpty()) onLayerEditBlocked()
            return
        }
        record(changes)
        changes.forEach { markModified(it.key) }
        redraw()
    }

    /** Snapshot of the whole canvas, rendered later on a background thread. */
    fun thumbnailJob(): (CanvasStrokeRenderer, Int, Int) -> Bitmap {
        val style = style
        val strokes = LayerDrawing.strokes(layerPolicy, tiles.values.flatMap { it.strokes })
        val elements = visibleLayerElements(tiles.values.flatMap { it.elements })
        val pictures = assets?.blocking
        val area = visibleContentBounds()?.let { RectF(it).apply { inset(-FIT_PADDING, -FIT_PADDING) } } ?: initialArea()
        return { renderer, w, h -> PagePainter.renderCanvas(style, strokes, elements, pictures, area, renderer, w, h) }
    }

    // ---- Geometry ----------------------------------------------------------------------------

    private fun tileKey(x: Float, y: Float) = "${floor(x / TILE).toInt()}_${floor(y / TILE).toInt()}"

    private fun tileBounds(tile: Tile): RectF? {
        if (!tile.boundsValid) {
            var union: RectF? = null
            for (stroke in tile.strokes) {
                val b = stroke.shape.computeBoundingBox() ?: continue
                val r = RectF(b.xMin, b.yMin, b.xMax, b.yMax)
                if (union == null) union = r else union.union(r)
            }
            for (e in tile.elements) {
                val r = ElementGeometry.bounds(e, 0f, 0f, RectF())
                if (e is io.github.parthkinkar.openink.model.LinkMarkElement) r.inset(-e.markSize / 2, -e.markSize / 2) // its badge sticks out
                if (union == null) union = r else union.union(r)
            }
            tile.bounds = union
            tile.boundsValid = true
        }
        return tile.bounds
    }

    private var contentBoundsCache: RectF? = null
    private var contentBoundsValid = false

    /** Bounds of all ink, or null for an empty canvas. */
    private fun contentBounds(): RectF? {
        if (!contentBoundsValid) {
            var union: RectF? = null
            for (tile in tiles.values) {
                val b = tileBounds(tile) ?: continue
                if (union == null) union = RectF(b) else union.union(b)
            }
            contentBoundsCache = union
            contentBoundsValid = true
        }
        return contentBoundsCache
    }

    private var visibleBoundsCache: RectF? = null
    private var visibleBoundsValid = false

    /** Visual previews and fit-to-ink must not expose the extent of a hidden layer. Keep the
     * full structural bounds above for scrolling, so a hide action never jumps the viewport. */
    private fun visibleContentBounds(): RectF? {
        if (layerPolicy.notesOnly) return contentBounds()
        if (!visibleBoundsValid) {
            var union: RectF? = null
            fun add(r: RectF) {
                val old = union
                if (old == null) union = RectF(r) else old.union(r)
            }
            for (tile in tiles.values) {
                for (stroke in tile.strokes) {
                    if (!isLayerVisible(stroke)) continue
                    val b = stroke.shape.computeBoundingBox() ?: continue
                    add(RectF(b.xMin, b.yMin, b.xMax, b.yMax))
                }
                for (e in tile.elements) {
                    if (!isLayerVisible(e)) continue
                    val r = ElementGeometry.bounds(e, 0f, 0f, RectF())
                    if (e is io.github.parthkinkar.openink.model.LinkMarkElement) r.inset(-e.markSize / 2, -e.markSize / 2)
                    add(r)
                }
            }
            visibleBoundsCache = union
            visibleBoundsValid = true
        }
        return visibleBoundsCache
    }

    /** The starting canvas: exactly one screen at the default zoom. */
    private fun initialArea() = RectF(0f, 0f, (width - padLeft - padRight) / fitScale, (height - padTop - padBottom) / fitScale)

    /** Visible area after the last viewport change. Kept in the scroll area so erasing never makes the view jump. */
    private val lastVisible = RectF()

    override fun scrollBounds(out: RectF) {
        // The first screen plus all ink, then one more screen in every direction (at the default
        // zoom), so there's always room to scroll on and write: up, down, left and right. Writing
        // in that margin moves the edge further out, so the canvas grows without end.
        out.set(initialArea())
        contentBounds()?.let { out.union(it) }
        val extraX = width / fitScale
        val extraY = height / fitScale
        out.set(out.left - extraX, out.top - extraY, out.right + extraX, out.bottom + extraY)
        if (!lastVisible.isEmpty) out.union(lastVisible)
    }

    /** A canvas opens at its first screen, or at the top-left of the ink if some lies above or left of it. */
    override fun openingTopLeft(scrollArea: RectF): Pair<Float, Float> {
        val ink = contentBounds() ?: return 0f to 0f
        return minOf(0f, ink.left) to minOf(0f, ink.top)
    }

    override fun onViewportClamped() {
        visibleDocRect(lastVisible)
        // Only the part not covered by floating bars counts as visible.
        lastVisible.set(toDocX(padLeft), toDocY(padTop), toDocX(width - padRight), toDocY(height - padBottom))
    }

    // ---- Regions -----------------------------------------------------------------------------

    private fun access(key: String, tile: Tile) = RegionAccess(key, 0f, 0f, tile.strokes, tile.elements)

    override fun regionForNewStroke(docX: Float, docY: Float): RegionAccess {
        val key = tileKey(docX, docY)
        return access(key, tiles.getOrPut(key) { Tile(key, mutableListOf()) })
    }

    override fun regionsIn(left: Float, top: Float, right: Float, bottom: Float): List<RegionAccess> =
        tiles.mapNotNull { (key, tile) ->
            val b = tileBounds(tile) ?: return@mapNotNull null
            if (b.right < left || b.left > right || b.bottom < top || b.top > bottom) null else access(key, tile)
        }

    override fun textGuideAt(docX: Float, docY: Float) = PagePainter.textGuide(style, page = false, nearY = docY)

    override fun printedLinesAt(docX: Float, docY: Float) = PagePainter.printedLines(style, page = false, nearY = docY)

    override fun allRegionKeys(): List<String> = tiles.keys.toList()

    override fun region(key: String, create: Boolean): RegionAccess? {
        val tile = if (create) tiles.getOrPut(key) { Tile(key, mutableListOf()) } else tiles[key]
        return tile?.let { access(key, it) }
    }

    override fun onRegionContentChanged(key: String) {
        // Strokes stay in the tile they started in (eraser fragments too); only the cached bounds change.
        tiles[key]?.boundsValid = false
        contentBoundsValid = false
        visibleBoundsValid = false
        rebuildMinimapSoon()
    }

    override fun onLayersChanged() {
        visibleBoundsValid = false
        // A queued bitmap can still contain ink just hidden; discard it and any old displayed map.
        ++minimapGeneration
        minimap?.recycle()
        minimap = null
        rebuildMinimapSoon()
    }

    // ---- Drawing -----------------------------------------------------------------------------

    override fun backgroundPainter(area: RectF, asSeen: Boolean): (Canvas, Float) -> Unit {
        val style = style
        val night = asSeen && nightOn(style.paperArgb)
        return { canvas, pxPerPt ->
            NightMode.drawPaper(canvas, night, style) { paper ->
                canvas.drawColor(paper.paperArgb)
                PagePainter.drawPattern(canvas, paper, area, pxPerPt)
            }
        }
    }

    private val visible = RectF()

    override fun drawContent(canvas: Canvas) {
        val night = nightOn(style.paperArgb)
        visibleDocRect(visible)
        NightMode.drawPaper(canvas, night, style) { paper ->
            canvas.drawColor(paper.paperArgb)
            val save = canvas.save()
            canvas.concat(docToScreen)
            PagePainter.drawPattern(canvas, paper, visible, scale)
            canvas.restoreToCount(save)
        }
        val save = canvas.save()
        canvas.concat(docToScreen)
        val shown = tiles.values.filter { tile -> tileBounds(tile)?.let { RectF.intersects(it, visible) } == true }
        val elements = shown.flatMap { it.elements }
        drawElements(canvas, elements, night, docToScreen)
        // Ink on top of every object, so a stroke is never hidden under a neighbouring tile's picture.
        val line = lineOn(null)
        if (line != null || shown.any { it.strokes.isNotEmpty() }) {
            // All ink of a tile, also the part off screen: what's drawn from the cache mustn't change while panning.
            val inks = shown.filter { it.strokes.isNotEmpty() }.map { tile ->
                if (layerPolicy.notesOnly) {
                    val dim = TaskMarks.dimmer(tile.elements)
                    val strokes = tile.strokes.filter { !isHidden(it) }
                    RegionInk(tile.key, strokes, if (!night && dim == null) strokes else strokes.map { s -> (if (night) NightMode.ink(s) else s).let { dim?.invoke(it) ?: it } })
                } else layeredRegion(tile.key, tile.strokes, tile.elements, night)
            }
            drawFinished(canvas, inks, line, night, night || NightMode.isDarkPaper(style.paperArgb), docToScreen)
        }
        drawTapes(canvas, elements, night)
        canvas.restoreToCount(save)
    }

    override fun onNightChanged() {
        minimapFramePaint.color = if (nightOn(style.paperArgb)) 0x66FFFFFF else 0x33000000
        rebuildMinimapSoon()
    }

    // ---- Minimap -----------------------------------------------------------------------------

    private var minimap: Bitmap? = null
    /** Canvas area the minimap bitmap shows. */
    private val minimapArea = RectF()
    private val minimapRect = RectF()
    private var minimapAlpha = 0f
    private var minimapHideAt = 0L
    private var minimapDragging = false
    private var minimapFrom: Left? = null
    private var fade: ValueAnimator? = null
    private var minimapGeneration = 0
    private val minimapRenderer by lazy { Brushes.createOffscreenRenderer() }

    private val minimapFramePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * resources.displayMetrics.density
        color = 0x33000000
    }
    private val minimapViewportPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * resources.displayMetrics.density
        color = 0xFF3B5BDB.toInt()
    }
    private val minimapViewportFill = Paint().apply { color = 0x223B5BDB }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        setShadowLayer(6f * resources.displayMetrics.density, 0f, 2f, 0x40000000)
    }

    private val rebuildMinimap = Runnable { startMinimapRender() }

    private fun rebuildMinimapSoon() {
        removeCallbacks(rebuildMinimap)
        postDelayed(rebuildMinimap, 400)
    }

    private fun startMinimapRender() {
        if (width == 0) return
        val area = RectF(visibleContentBounds() ?: initialArea()).apply {
            union(initialArea())
            // The visible area too, so the "you are here" frame is never cut off (e.g. in the
            // empty margin above or left of the ink).
            if (!lastVisible.isEmpty) union(lastVisible)
            inset(-FIT_PADDING, -FIT_PADDING)
        }
        val maxPx = (MINIMAP_MAX_DP * density).roundToInt()
        val ratio = area.width() / area.height()
        val w = if (ratio >= 1) maxPx else (maxPx * ratio).roundToInt().coerceAtLeast(1)
        val h = if (ratio >= 1) (maxPx / ratio).roundToInt().coerceAtLeast(1) else maxPx
        val strokes = LayerDrawing.strokes(layerPolicy, tiles.values.flatMap { it.strokes })
        val elements = visibleLayerElements(tiles.values.flatMap { it.elements })
        val pictures = assets?.blocking
        val style = style
        val night = nightOn(style.paperArgb)
        val invertPictures = nightInvertsPictures
        val generation = ++minimapGeneration
        minimapExecutor.execute {
            val bitmap = PagePainter.renderCanvas(style, strokes, elements, pictures, area, minimapRenderer, w, h, night, invertPictures)
            post {
                if (generation != minimapGeneration) {
                    bitmap.recycle()
                    return@post
                }
                minimap?.recycle()
                minimap = bitmap
                minimapArea.set(area)
                redraw()
            }
        }
    }

    override fun onUserMovedViewport() {
        // Scrolled outside the area the minimap shows: draw it again around the new view.
        if (minimap != null && !minimapDragging && !minimapArea.contains(lastVisible)) rebuildMinimapSoon()
        minimapHideAt = SystemClock.uptimeMillis() + MINIMAP_SHOW_MS
        if (minimapAlpha < 1f) {
            fade?.cancel()
            minimapAlpha = 1f
        }
        removeCallbacks(hideMinimap)
        postDelayed(hideMinimap, MINIMAP_SHOW_MS)
    }

    private val hideMinimap = Runnable {
        if (minimapDragging || SystemClock.uptimeMillis() < minimapHideAt) return@Runnable
        fade = ValueAnimator.ofFloat(minimapAlpha, 0f).apply {
            duration = 300
            addUpdateListener {
                minimapAlpha = it.animatedValue as Float
                redraw()
            }
            start()
        }
    }

    override fun drawOverlay(canvas: Canvas) {
        val bitmap = minimap ?: return
        if (minimapAlpha <= 0f) return
        val margin = 16 * density
        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()
        val right = width - padRight - margin
        val bottom = height - padBottom - margin
        minimapRect.set(right - w, bottom - h, right, bottom)

        val alpha = (minimapAlpha * 255).roundToInt()
        val save = canvas.saveLayerAlpha(minimapRect.left - margin, minimapRect.top - margin, minimapRect.right + margin, minimapRect.bottom + margin, alpha)
        canvas.drawRect(minimapRect, shadowPaint)
        canvas.drawBitmap(bitmap, null, minimapRect, bitmapPaint)
        canvas.drawRect(minimapRect, minimapFramePaint)

        // Visible area, clipped to the minimap.
        val sx = w / minimapArea.width()
        val sy = h / minimapArea.height()
        val vr = RectF(
            minimapRect.left + (lastVisible.left - minimapArea.left) * sx,
            minimapRect.top + (lastVisible.top - minimapArea.top) * sy,
            minimapRect.left + (lastVisible.right - minimapArea.left) * sx,
            minimapRect.top + (lastVisible.bottom - minimapArea.top) * sy,
        )
        canvas.save()
        canvas.clipRect(minimapRect)
        canvas.drawRect(vr, minimapViewportFill)
        canvas.drawRect(vr, minimapViewportPaint)
        canvas.restore()
        canvas.restoreToCount(save)
    }

    override fun handleOverlayTouch(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            minimapDragging = minimapAlpha > 0.5f && minimap != null && minimapRect.contains(event.x, event.y)
            if (minimapDragging) minimapFrom = placeNow()
        }
        if (!minimapDragging) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                val docX = minimapArea.left + (event.x - minimapRect.left) / minimapRect.width() * minimapArea.width()
                val docY = minimapArea.top + (event.y - minimapRect.top) / minimapRect.height() * minimapArea.height()
                centerOn(docX, docY)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                minimapDragging = false
                onUserMovedViewport()
                minimapFrom?.let { onJumped(it, false) }
                minimapFrom = null
            }
        }
        return true
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(rebuildMinimap)
        removeCallbacks(hideMinimap)
        fade?.cancel()
    }

    private companion object {
        /** Tile edge in points (~18 cm). */
        const val TILE = 512f
        const val FIT_PADDING = 24f
        const val MINIMAP_MAX_DP = 180f
        const val MINIMAP_SHOW_MS = 1500L
        val minimapExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "openink-minimap") }
    }
}
