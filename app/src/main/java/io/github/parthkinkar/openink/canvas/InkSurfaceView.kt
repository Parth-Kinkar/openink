package io.github.parthkinkar.openink.canvas

import io.github.parthkinkar.openink.model.TapeElement
import io.github.parthkinkar.openink.model.TargetFilter
import io.github.parthkinkar.openink.model.TargetType
import io.github.parthkinkar.openink.model.TapeStyle
import io.github.parthkinkar.openink.audio.InkPlayback
import io.github.parthkinkar.openink.audio.InkMark
import android.os.SystemClock
import android.animation.ValueAnimator
import androidx.core.animation.doOnEnd
import io.github.parthkinkar.openink.storage.Trail
import io.github.parthkinkar.openink.storage.ViewStates
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Build
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.widget.FrameLayout
import android.widget.OverScroller
import androidx.ink.authoring.InProgressStrokeId
import androidx.ink.authoring.InProgressStrokesFinishedListener
import androidx.ink.authoring.InProgressStrokesView
import android.view.ViewConfiguration
import android.view.HapticFeedbackConstants
import androidx.ink.brush.InputToolType
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.StrokeInput
import androidx.ink.brush.Brush
import io.github.parthkinkar.openink.ai.InkLines
import io.github.parthkinkar.openink.ai.PlacedStroke
import io.github.parthkinkar.openink.ai.RegionSnapshot
import io.github.parthkinkar.openink.ai.TextBlock
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.Stroke
import androidx.input.motionprediction.MotionEventPredictor
import io.github.parthkinkar.openink.model.Element
import io.github.parthkinkar.openink.model.LayerDeletion
import io.github.parthkinkar.openink.model.LayerHistory
import io.github.parthkinkar.openink.model.LayerRegistry
import io.github.parthkinkar.openink.model.LayerPolicy
import io.github.parthkinkar.openink.model.LayerScope
import io.github.parthkinkar.openink.model.NOTES_LAYER_ID
import io.github.parthkinkar.openink.model.ImageElement
import io.github.parthkinkar.openink.model.ShapeElement
import io.github.parthkinkar.openink.model.ShapeKind
import io.github.parthkinkar.openink.model.Page
import io.github.parthkinkar.openink.model.PageSource
import io.github.parthkinkar.openink.model.TextElement
import io.github.parthkinkar.openink.model.LinkBox
import io.github.parthkinkar.openink.model.PassageLink
import io.github.parthkinkar.openink.model.StickyElement
import io.github.parthkinkar.openink.model.TableElement
import io.github.parthkinkar.openink.model.assetFiles
import io.github.parthkinkar.openink.model.leadingTo
import io.github.parthkinkar.openink.model.newId
import io.github.parthkinkar.openink.model.Paper
import java.util.Collections
import java.util.IdentityHashMap
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Shared base of every writing surface: pen input with low-latency ink, the eraser, pan, pinch-zoom,
 * fling and undo/redo. Subclasses decide the layout:
 * - [PagedCanvasView]: fixed-size pages stacked vertically.
 * - [InfiniteCanvasView]: one endless canvas split into tiles.
 *
 * Both keep strokes in "regions" (a page, or a canvas tile). Each region has an origin in document
 * coordinates; its strokes are stored relative to that origin.
 *
 * Coordinates: screen pixels ↔ document points via [docToScreen] (pan + zoom).
 *
 * Layers:
 * 1. [contentLayer] draws background + finished strokes (implemented by [drawContent]).
 * 2. [inProgressLayer] (Jetpack Ink) draws the stroke under the pen straight to the display's front
 *    buffer for minimum latency, then hands it to layer 1 when the pen lifts.
 *
 * Input:
 * - Stylus draws (or erases when the eraser tool, the pen's eraser end, or its side button is used).
 * - One finger draws too, unless "stylus only" is on; then it scrolls.
 * - Two fingers always pan and pinch-zoom.
 */
@SuppressLint("ViewConstructor")
abstract class InkSurfaceView(context: Context) : FrameLayout(context), InProgressStrokesFinishedListener {

    /** Read/write access to one region's strokes, plus its origin in document coordinates. */
    protected class RegionAccess(
        val key: String,
        val originX: Float,
        val originY: Float,
        val strokes: MutableList<Stroke>,
        /** Objects (pictures, text, shapes…), drawn under the ink. */
        val elements: MutableList<Element>,
    )

    /** Strokes and objects removed from / added to one region by one action. */
    protected data class RegionChange(
        val key: String,
        val removed: List<Stroke>,
        val added: List<Stroke>,
        val removedElements: List<Element> = emptyList(),
        val addedElements: List<Element> = emptyList(),
        val removedAt: Map<String, Int> = emptyMap(),
        val addedAt: Map<String, Int> = emptyMap(),
        val removedStrokesAt: Map<Stroke, Int> = emptyMap(),
        val addedStrokesAt: Map<Stroke, Int> = emptyMap(),
    )

    /** Pictures for this notebook's objects; set by the editor. */
    var assets: AssetCache? = null

    /** Draws a region's objects (skipping ones being dragged). Canvas in region coordinates. */
    protected fun drawElements(canvas: Canvas, elements: List<Element>, night: Boolean, regionToScreen: Matrix) {
        val transform = if (contentSlide == 0f) regionToScreen else Matrix(regionToScreen).apply { postTranslate(0f, -contentSlide) }
        val visible = elements.filter { it !is TapeElement && !isHidden(it) && it.id != editingElementId && it.id != tablePreview?.id && !(mode == Mode.SHAPE && it.id == growing?.id) }
        NightMode.drawElements(canvas, LayerDrawing.elements(layerPolicy, visible).map(::stickyDragPreview).map(::numbered), night, nightInvertsPictures) { e ->
            if (e is StickyElement) drawSticky(canvas, e, transform)
            else ElementPainter.draw(canvas, paled(e), assets, erasingWords[e.id]?.second.orEmpty())
        }
    }

    var tapeStyle = TapeStyle()
    private val reveal = TapeReveal()
    private val tapeFade = TapeFade()
    private var tapeFramePending = false
    private val tapeErase = TapeErase()
    private val tapeFrame = Runnable {
        tapeFramePending = false
        if (isAttachedToWindow) redraw()
    }

    protected fun drawTapes(canvas: Canvas, elements: List<Element>, night: Boolean) {
        val covers = elements.filterIsInstance<TapeElement>().filter { !isHidden(it) && !tapeErase.pending(it.id) }
        if (covers.isEmpty()) return
        val now = android.os.SystemClock.uptimeMillis()
        NightMode.drawElements(canvas, LayerDrawing.elements(layerPolicy, covers), night, nightInvertsPictures) { element ->
            val tape = element as TapeElement
            val frame = tapeFade.frame(tape.id, reveal.revealed(tape.id), now)
            ElementPainter.drawTapePreview(canvas, tape, frame.alpha)
            if (frame.animating && !tapeFramePending) {
                tapeFramePending = true
                postOnAnimation(tapeFrame)
            }
        }
    }

    private fun forgetTapeReveal(id: String) {
        reveal.forget(id)
        tapeFade.forget(id)
    }

    private fun clearTapeReveals() {
        reveal.clear()
        tapeFade.clear()
        removeCallbacks(tapeFrame)
        tapeFramePending = false
    }

    private fun tapeAt(sx: Float, sy: Float): Pair<String, TapeElement>? {
        if (notesHidden) return null
        val x = toDocX(sx)
        val y = toDocY(sy)
        for (region in regionsIn(x, y, x, y).asReversed()) {
            val u = x - region.originX
            val v = y - region.originY
            if (regionWidth(region.key)?.let { u !in 0f..it } == true ||
                regionHeight(region.key)?.let { v !in 0f..it } == true) continue
            for (e in hitElements(region.elements)) {
                if (e is TapeElement && !isHidden(e) && ObjectEraser.touches(e, u, v, u, v, 0f)) return region.key to e
            }
        }
        return null
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus && reveal.hover(null)) redraw()
    }

    // ---- Night mode --------------------------------------------------------------------------

    /** The document is shown dark. Display only: stored colours, exports and thumbnails don't change. */
    protected var nightMode = false
        private set
    protected var nightInvertsPictures = false
        private set

    /** [blackInks]: see [NightMode.blackInks]. */
    fun setNight(on: Boolean, invertPictures: Boolean, blackPaper: Boolean, blackInks: Map<Int, Int> = NightMode.blackInks) {
        if (on == nightMode && invertPictures == nightInvertsPictures && blackPaper == NightMode.blackPaper && blackInks == NightMode.blackInks) return
        NightMode.blackPaper = blackPaper
        NightMode.blackInks = blackInks
        nightMode = on
        nightInvertsPictures = invertPictures
        onNightChanged()
        redraw()
    }

    protected open fun onNightChanged() {}

    /** Paper that's already dark is left alone: inverting it would make it glaring. */
    protected fun nightOn(paperArgb: Int) = nightMode && !NightMode.isDarkPaper(paperArgb)

    /** Paper colour at a document point. */
    protected open fun paperArgbAt(docX: Float, docY: Float): Int = currentPaperArgb()

    /** Whether what's at this document point is currently shown in night colours. */
    fun showsNight(docX: Float, docY: Float) = nightMode && !paperDarkAt(docX, docY)

    // ---- Hidden notes ------------------------------------------------------------------------

    /** Only the paper and the PDF show: ink and objects are hidden (nothing changes in the file). */
    var notesHidden = false
        set(value) {
            if (field == value) return
            field = value
            if (value) clearTapeReveals()
            clearSelection()
            endShapeEdit()
            clearTextSelection()
            redraw()
        }

    // ---- Annotation layers -------------------------------------------------------------------

    protected var layerPolicy = LayerPolicy(LayerRegistry())
        private set
    val layerRegistry: LayerRegistry get() = layerPolicy.registry
    val activeLayerId: String? get() = layerPolicy.activeLayerId
    var layerScope: LayerScope
        get() = layerPolicy.scope
        set(value) {
            if (value == layerPolicy.scope) return
            settleLayerInteraction()
            layerPolicy = layerPolicy.withScope(value)
            onLayerStateChanged()
        }

    var onLayerRegistryChanged: (LayerRegistry) -> Unit = {}
    var onLayerStateChanged: () -> Unit = {}
    var onLayerEditBlocked: () -> Unit = {}
    /** Only blocked Undo/Redo goes here; a pending pen stroke or other edit still uses the generic message. */
    var onLayerHistoryBlocked: () -> Unit = { onLayerEditBlocked() }
    protected open fun onLayersChanged() {}
    protected fun isLayerVisible(stroke: Stroke) = layerPolicy.notesOnly || layerPolicy.isVisible(InkMarks.layerOf(stroke))
    protected fun isLayerVisible(element: Element) =
        layerPolicy.notesOnly || layerPolicy.isVisible(element.layerId) && !hiddenLinkBadge(element)

    // The protected data's membership, not its geometry. Hidden items are never changed by an
    // ordinary edit; registry changes and history/structure changes below invalidate this cache.
    // Do not scan all strokes on every frame or fresh pen stroke just to draw one link badge.
    private var hiddenLinkMembers: HiddenLinkMembers? = null

    private fun hiddenLinkBadge(element: Element): Boolean {
        if (element !is io.github.parthkinkar.openink.model.LinkMarkElement) return false
        val hidden = hiddenLinkMembers ?: run {
            val linked = HashSet<String>()
            val objects = HashSet<String>()
            if (layerRegistry.layers.any { !it.visible }) for (key in allRegionKeys()) {
                val r = region(key, create = false) ?: continue
                for (s in r.strokes) {
                    val id = InkMarks.linkOf(s) ?: continue
                    if (!layerPolicy.isVisible(InkMarks.layerOf(s))) linked += id
                }
                for (e in r.elements) if (!layerPolicy.isVisible(e.layerId)) objects += e.id
            }
            HiddenLinkMembers(linked, objects).also { hiddenLinkMembers = it }
        }
        return hidden.hides(element.id, element.members)
    }

    /** Stable drawing order with both explicitly hidden layers and derived hidden badges omitted. */
    protected fun visibleLayerElements(input: List<Element>): List<Element> =
        if (layerPolicy.notesOnly) input
        else LayerDrawing.elements(layerPolicy, input.filterNot(::hiddenLinkBadge))
    protected fun isLayerWritable(stroke: Stroke) = layerPolicy.notesOnly || layerPolicy.isWritable(InkMarks.layerOf(stroke))
    protected fun isLayerWritable(element: Element) = layerPolicy.notesOnly || layerPolicy.isWritable(element.layerId)
    /** Visibility alone does not block a deliberate historical undo/redo. */
    protected fun isLayerUnlocked(stroke: Stroke) = layerPolicy.isUnlocked(InkMarks.layerOf(stroke))
    protected fun isLayerUnlocked(element: Element) = layerPolicy.isUnlocked(element.layerId)
    private fun canTarget(stroke: Stroke) = layerPolicy.notesOnly || layerPolicy.canTarget(InkMarks.layerOf(stroke))
    private fun canTarget(element: Element) = layerPolicy.notesOnly || layerPolicy.canTarget(element.layerId)
    /** Direct editing is independent of the lasso/eraser layer filter. */
    fun canEditLayerOf(element: Element) = isLayerWritable(element)
    private fun isOnWritableLayer(item: Selected) = item.stroke?.let(::isLayerWritable) ?: item.element?.let(::isLayerWritable) ?: false
    private fun isWritable(item: Selected) = isOnWritableLayer(item) && (freesLocked || !isLocked(item))

    /** End gestures and previews while their original policy still applies. Never retarget an
     * in-progress pen stroke to a different layer. Finished ink lands before policy changes. */
    private fun settleLayerInteraction() {
        cancelStickyMarker()
        if (mode != Mode.IDLE) {
            val now = SystemClock.uptimeMillis()
            val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
            try { abortCurrent(cancel) } finally { cancel.recycle() }
        }
        landInk()
        removeCallbacks(longPress)
        removeCallbacks(markHold)
        markTap = null
        markHeld = null
        clearSelection()
        clearPrintedArea()
        clearTextSelection()
        endShapeEdit()
        stopGrowing()
        endTablePreview(commit = true)
        if (typingInTable) { typingInTable = false; onTableTypingDone() }
        clearTableSelection()
        endStickyPeek()
        endLinkHover()
        endPassageHover()
        clearTapeReveals()
        // Commit an editing overlay using the old policy, then remove it before changing state.
        if (noteInTyping() != null) onNoteTypingDone()
        if (textInTyping() != null) onTextTypingDone()
    }

    fun setLayerState(registry: LayerRegistry, activeId: String? = activeLayerId) {
        val next = LayerPolicy(registry, activeId, layerScope)
        if (next.registry == layerRegistry && next.activeLayerId == activeLayerId) return
        settleLayerInteraction()
        if (strokeRegions.isNotEmpty() || stickyStrokeTargets.isNotEmpty()) { onLayerEditBlocked(); return }
        applyLayerState(next)
    }

    private fun applyLayerState(next: LayerPolicy) {
        val changed = next.registry != layerRegistry
        layerPolicy = next
        if (changed) {
            clearLayeredProjections()
            hiddenLinkMembers = null
            passages = null
            playList = null
            searchBoxes = emptyList()
            onLayersChanged()
            onLayerRegistryChanged(layerRegistry)
        }
        redraw()
        onLayerStateChanged()
    }

    fun setActiveLayer(id: String): Boolean {
        if (!layerPolicy.isDestination(id)) return false
        setLayerState(layerRegistry, id)
        return activeLayerId == id
    }

    /** Stable reverse layer order for hit testing; keep the original list on ordinary notebooks. */
    private fun hitElements(elements: List<Element>): List<Element> =
        if (layerPolicy.notesOnly) elements.asReversed()
        else elements.filter(::isLayerVisible).sortedBy { layerPolicy.orderOf(it.layerId) }.asReversed()

    // ---- Settings from the toolbar -----------------------------------------------------------

    var tool: Tool = Tool.PEN
        set(value) {
            if (value != field && stickyStrokeTargets.isNotEmpty()) landInk()
            if (value != field) endShapeEdit()
            field = value
            if (value != Tool.SHAPE) stopGrowing()
            if (value != Tool.LASER) laserLayer.clear()
            if (value != Tool.TABLE && tableKey != null) clearTableSelection()
        }
    /** Look and mode of the laser pointer. */
    var laser: LaserSettings
        get() = laserLayer.settings
        set(value) { laserLayer.settings = value }
    var eraserMode: EraserMode = EraserMode.PARTIAL
    var eraserSize: EraserSize = EraserSize.MEDIUM
    /** The partial eraser gets bigger while it moves fast ([EraserGrowth]). */
    var eraserGrows: Boolean = false
    /** What the eraser may take, and what the lasso picks up. */
    var eraserFilter = TargetFilter.ERASER_DEFAULT
    var lassoFilter = TargetFilter.LASSO_DEFAULT
    /** The lasso picks everything it touches, not only what's inside it ([LassoTouch]). */
    var lassoTouch = false
    /** The next loop of the lasso takes a picture ([onShot]) instead of picking things. */
    var shotMode = false
        set(value) {
            if (value && !field) { clearSelection(); clearPrintedArea(); endShapeEdit() }
            field = value
        }
    var onShot: (Shot) -> Unit = {}
    /** The corners of a selection keep it as wide for its height as it is; the same for a shape's frame. */
    var keepAspect = true
    var keepShapeAspect = false
    /** The lasso picks up locked things too, and they can be changed like any other. Otherwise it's as if they weren't there. */
    var lassoLocked = false
        set(value) {
            if (field == value) return
            field = value
            // What's picked already may have other buttons and handles now.
            if (selection.isNotEmpty()) onSelectionChanged()
            if (editedShape()?.second?.locked == true) onShapeEditChanged()
            redraw()
        }
    /** The lasso went around things its filter leaves out, and around nothing else. */
    var onLassoFiltered: () -> Unit = {}
    /** The editor sets it a moment after the page appears; until then the pen neither draws nor shows a dot. */
    lateinit var brush: Brush
    var stylusOnly: Boolean = false
    /** A pen touched the page or hovers over it. */
    var onPenSeen: () -> Unit = {}
    /** The pen or a finger (not a palm) touched this view: with two notebooks side by side, it's the one in use now. */
    var onTouched: (stylus: Boolean) -> Unit = {}
    /** The pen hovers over the page (told for every movement), and the pen touches it. */
    var onPenOverPage: () -> Unit = {}
    var onPenDown: () -> Unit = {}
    /** Whether the pen is in use in the notebook beside this one. */
    var penElsewhere: () -> Boolean = { false }
    /** A pen wrote or hovered here a moment ago. */
    val penNear get() = SystemClock.uptimeMillis() - lastStylusTime < PEN_NEARBY_MS
    var selectMode: SelectMode = SelectMode.FREEHAND
    /** View-only mode: nothing can be drawn, erased or selected; pen and fingers only scroll and zoom. */
    var viewOnly: Boolean = false
        set(value) {
            val changed = field != value
            if (changed && value) {
                cancelStickyInkGesture()
                if (stickyStrokeTargets.isNotEmpty()) landInk()
            }
            field = value
            if (value) {
                clearSelection()
                laserLayer.clear()
                if (markerDrag != null) { cancelStickyMarker(); markGone = true }
            }
            rebuildRuler()
        }

    // ---- Callbacks to the screen -------------------------------------------------------------

    /** A region's strokes changed (needs saving). */
    var onRegionModified: (key: String) -> Unit = {}
    /** Layout changed: pages added/removed/reordered, or a template changed (needs saving). */
    var onStructureChanged: () -> Unit = {}
    var onHistoryChanged: (canUndo: Boolean, canRedo: Boolean) -> Unit = { _, _ -> }
    /** Pan or zoom changed. */
    var onViewportChanged: () -> Unit = {}
    /** Selection appeared, changed, disappeared, or started/stopped being dragged. */
    var onSelectionChanged: () -> Unit = {}

    // ---- What subclasses provide -------------------------------------------------------------

    /** Area the user may scroll over, in document coordinates. */
    protected abstract fun scrollBounds(out: RectF)

    /** Draws the background and every finished stroke. [canvas] is in screen coordinates. */
    protected abstract fun drawContent(canvas: Canvas)

    /** Region a stroke starting at this document point belongs to, or null if it can't start here. */
    protected abstract fun regionForNewStroke(docX: Float, docY: Float): RegionAccess?

    /** True for an empty gutter outside the paper, allowing a small document-space tolerance.
     * Infinite canvases have no gutter. Evaluated once, when the pen goes down. */
    protected open fun startsInGutter(docX: Float, docY: Float, tolerance: Float): Boolean = false

    /** Regions whose ink may overlap this document rectangle. */
    protected abstract fun regionsIn(left: Float, top: Float, right: Float, bottom: Float): List<RegionAccess>

    /** A region by key; with [create], an empty one is made if needed (infinite canvas tiles). */
    protected abstract fun region(key: String, create: Boolean): RegionAccess?

    /**
     * Paints the paper/background for [area] (document coordinates) on a canvas that is already in
     * document coordinates at the given px-per-point scale. Used for selection screenshots; it
     * runs on a background thread, so it must only use data captured when it was created.
     * [asSeen]: in the colours of night mode, where that's on.
     */
    protected abstract fun backgroundPainter(area: RectF, asSeen: Boolean): (Canvas, Float) -> Unit

    /** Whether the paper (or PDF page) at a document point is dark by itself, without night mode. */
    protected open fun paperDarkAt(docX: Float, docY: Float): Boolean = NightMode.isDarkPaper(paperArgbAt(docX, docY))

    /** Whether what's at a document point looks dark on screen. */
    private fun looksDark(docX: Float, docY: Float) = paperDarkAt(docX, docY) != showsNight(docX, docY)

    /**
     * Page notebooks: puts [strokes] and [elements] (in page coordinates) on a new page right after
     * page [key], and returns how to undo and redo that. Null where there are no pages.
     */
    protected open fun splitToNewPage(key: String, strokes: List<Stroke>, elements: List<Element>): StructureUndo? = null

    /** Called after a region's strokes changed, before listeners hear about it (to refresh caches). */
    protected open fun onRegionContentChanged(key: String) {}

    /** Drawn on top of everything, in screen coordinates (e.g. the minimap). */
    protected open fun drawOverlay(canvas: Canvas) {}

    /** Lets a subclass take a touch first (e.g. dragging on the minimap). */
    protected open fun handleOverlayTouch(event: MotionEvent): Boolean = false

    /** The user panned, zoomed or flung the view. */
    protected open fun onUserMovedViewport() {}

    /** The user scrolled or zoomed (finger, pen in view-only, fling, minimap, zoom menu…). */
    var onUserScroll: () -> Unit = {}

    protected fun notifyUserScroll() {
        onUserMovedViewport()
        if (!fingerTaps.possible) onUserScroll() // a wobble in a tap isn't scrolling
    }

    // ---- Jumps (Back and Forward) --------------------------------------------------------------

    /** A place on the point of being left, and when. */
    class Left(val pageId: String?, val page: Int?, val view: ViewStates.ViewState, val at: Long)

    /** The view jumped from one place to another (not by scrolling); [always]: also worth a way back when it's close. */
    var onJumped: (from: Left, always: Boolean) -> Unit = { _, _ -> }

    /** The page in the middle of the screen; null on a canvas. */
    open fun currentPageId(): String? = null

    /** Where the view is now; null before the first layout. */
    fun placeNow(): Left? = currentView(false)?.let { v ->
        val id = currentPageId()
        Left(id, id?.let { regionNumber(it) }?.minus(1), v, SystemClock.uptimeMillis())
    }

    /** Does [move], which shows another place, and leaves a way back. */
    fun jumping(always: Boolean = false, move: () -> Unit) {
        val from = placeNow()
        move()
        if (from != null) onJumped(from, always)
    }

    /** Whether a place is about where the view is: fewer than [Trail.FAR] pages away, or on a canvas partly in view. */
    fun isNear(pageId: String?, view: ViewStates.ViewState?): Boolean {
        val here = currentPageId()
        if (here != null) return abs((regionNumber(here) ?: return false) - (pageId?.let { regionNumber(it) } ?: return false)) < Trail.FAR
        if (view == null) return false
        val seen = minOf(scale, view.zoom * fitScale)
        return abs(toDocX(padLeft) - view.x) * seen < width * 0.75f && abs(toDocY(padTop) - view.y) * seen < height * 0.75f
    }

    /** When locked, pinching doesn't change the zoom (two fingers still scroll). */
    var zoomLocked = false

    /** Zoom used when a notebook opens. */
    protected open fun defaultScale(): Float = fitScale

    /** Fits the current page on screen (pages only; the infinite canvas has no pages). */
    open fun zoomToFitPage() {}

    /** Pages: the current page's width fills the screen width. Canvas: all ink and objects fit. */
    open fun zoomToFitContent() {}

    // ---- Double tap to zoom --------------------------------------------------------------------

    /** Two quick taps with a finger on plain paper, while fingers scroll, call [onDoubleTap]. */
    var doubleTapZoom = false
    private val doubleTap by lazy { PageDoubleTap(ViewConfiguration.get(context).scaledTouchSlop.toFloat(), DOUBLE_TAP_NEAR_DP * density) }

    /** Switches between the whole page (canvas: everything) and a closer view at this point of the screen. */
    protected open fun onDoubleTap(x: Float, y: Float) {}

    private fun watchDoubleTap(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val stylus = isStylus(event.getToolType(0))
                val scrolls = viewOnly || (!stylus && stylusOnly)
                val hand = !stylus && (event.eventTime - lastStylusTime < PEN_NEARBY_MS || event.touchMajor > PALM_DP * density)
                doubleTap.down(event.x, event.y, event.eventTime, doubleTapZoom && scrolls && !hand, stopsScroll = !scroller.isFinished)
            }
            MotionEvent.ACTION_MOVE -> doubleTap.move(event.x, event.y)
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> doubleTap.cancel()
        }
    }

    /** A tap ended that met nothing on the page. */
    private fun plainTap(event: MotionEvent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && (event.flags and MotionEvent.FLAG_CANCELED) != 0) { doubleTap.cancel(); return }
        if (!doubleTap.up(event.x, event.y, event.eventTime)) return
        val x = event.x
        val y = event.y
        // After this touch has ended, or its end would scroll on.
        post {
            stopFling()
            if (zoomLocked) notifyUserScroll() // the chip with its lock shows why nothing happens
            else onDoubleTap(x, y)
        }
    }

    private var glide: ValueAnimator? = null
    private var gliding = false

    /** Moves the view to where [change] puts it, smoothly unless Android's animations are off. */
    protected fun glideTo(change: () -> Unit) {
        stopFling()
        inProgressLayer.requestHandoff()
        val from = floatArrayOf(scale, offsetX, offsetY)
        change()
        val to = floatArrayOf(scale, offsetX, offsetY)
        if (width == 0 || !ValueAnimator.areAnimatorsEnabled()) return
        // On the way the view isn't held to the page's edges: both ends are fine, and it would jump.
        fun show(v: FloatArray) {
            scale = v[0]; offsetX = v[1]; offsetY = v[2]
            gliding = v !== to
            clampViewport()
            gliding = false
        }
        show(from)
        glide = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = GLIDE_MS
            addUpdateListener { a -> (a.animatedValue as Float).let { t -> show(if (t >= 1f) to else FitZoom.between(from, to, t)) } }
            start()
        }
    }

    /** Whether the view is (about) where [change] would put it. */
    protected fun isAt(change: () -> Unit): Boolean {
        val now = floatArrayOf(scale, offsetX, offsetY)
        change()
        val close = abs(scale / now[0] - 1f) < 0.02f && hypot(offsetX - now[1], offsetY - now[2]) < NEAR_ENOUGH_DP * density
        scale = now[0]; offsetX = now[1]; offsetY = now[2]
        clampViewport()
        return close
    }

    /** The zoom at which a page was fitted to the width: scrolling keeps it there sideways, also beside wider pages. */
    private var columnScale = 0f
    private var panDx = 0f
    private var panDy = 0f

    protected fun holdColumn() { columnScale = scale }

    /** Whether a finger's move ([dx], [dy]) only scrolls up and down; a clear sideways drag lets go of the column. */
    private fun columnHolds(dx: Float, dy: Float): Boolean {
        if (columnScale != scale) return false
        panDx += dx
        panDy += dy
        if (abs(panDx) > COLUMN_FREE_DP * density && abs(panDx) > abs(panDy)) { columnScale = 0f; return false }
        return true
    }

    // ---- Pull past the end ---------------------------------------------------------------------
    // Scrolling on after the end of the document builds up a "pull" (screen px) instead of moving.
    // Page notebooks use it for "pull up to add a page".

    /** How far the user has dragged past the bottom end in the current gesture, screen px. */
    protected var pull = 0f
        private set

    /** Whether dragging past the bottom builds up a [pull]. */
    protected open fun canPull(): Boolean = false

    /** Ordinary paper notebooks can use the existing deliberate pull-to-add gesture from the gutter. */
    protected open fun canGutterPull(): Boolean = false

    /** The gesture ended with [pull] > 0 (the pull is reset afterwards). */
    protected open fun onPullReleased(pull: Float) {}

    /** A downward drag first undoes the pull; returns what's left of [dy] to scroll. */
    private fun consumePull(dy: Float): Float {
        if (pull <= 0f || dy <= 0f) return dy
        val used = minOf(dy, pull)
        pull -= used
        redraw()
        return dy - used
    }

    /**
     * Pulling only counts in a gesture that started with the view already at the end, so a long
     * swipe or fling that reaches the end never adds a page by accident.
     */
    private var pullArmed = false
    private var gutterPagePull = false
    /** The pen went down beside the paper and hasn't moved: lifting it is a tap, not a scroll. */
    private var gutterTap = false
    private var gutterDownX = 0f
    private var gutterDownY = 0f

    /** The pen tapped beside the paper (whatever is being typed is done). */
    var onTapBesidePaper: () -> Unit = {}

    private fun atBottomEnd(): Boolean {
        scrollBounds(bounds)
        return offsetY <= height - padBottom - bounds.bottom * scale + 1f ||
            bounds.height() * scale <= height - padTop - padBottom
    }

    /** After clamping: [wantedOffsetY] lower than the clamped offset means the drag went past the end. */
    private fun addPull(wantedOffsetY: Float) {
        val over = offsetY - wantedOffsetY
        if (over > 0f && pullArmed && canPull()) {
            pull += over * PULL_RESISTANCE
            redraw()
        }
    }

    private fun endPull(release: Boolean) {
        if (pull <= 0f) return
        val p = pull
        pull = 0f
        redraw()
        if (release) onPullReleased(p)
    }

    /** Paper colour under the middle of the screen; the pen palette follows it. */
    open fun currentPaperArgb(): Int = android.graphics.Color.WHITE

    /** Whether the page under the middle of the screen is dark by itself: its paper, or its PDF page (dark slides). */
    open fun currentPaperDark(): Boolean = NightMode.isDarkPaper(currentPaperArgb())

    /** Sets the zoom to [percent] (100 = default), keeping the middle of the screen in place. */
    fun setZoomPercent(percent: Int) {
        if (width == 0) return
        val cx = (width + padLeft - padRight) / 2f
        val cy = (height + padTop - padBottom) / 2f
        stopFling()
        val docX = toDocX(cx)
        val docY = toDocY(cy)
        scale = (fitScale * percent / 100f).coerceIn(fitScale * minZoom, fitScale * maxZoom)
        offsetX = cx - docX * scale
        offsetY = cy - docY * scale
        clampViewport()
        notifyUserScroll()
    }

    /** Called at the end of every viewport change. */
    protected open fun onViewportClamped() {}

    protected open val minZoom = 0.35f // relative to the default zoom
    protected open val maxZoom = 6f
    protected val density = resources.displayMetrics.density

    /** Breathing room around the content (desk margins). Subclasses override. */
    protected open val sideMargin = 20 * density
    protected open val topMargin = 12 * density
    protected open val bottomMargin = 40 * density

    /** Screen space covered by floating bars (toolbar etc.), in pixels; set by the editor screen. */
    private val chrome = RectF(0f, 56 * density, 0f, 0f)

    // Effective padding = desk margin + whatever the floating bars cover on that side.
    protected val padLeft get() = chrome.left + sideMargin
    protected val padRight get() = chrome.right + sideMargin
    protected val padTop get() = chrome.top + topMargin
    protected val padBottom get() = chrome.bottom + bottomMargin

    /**
     * Tells the canvas which edges the floating bars cover, so pages are laid out next to them
     * (e.g. a left-side toolbar pushes the page to the right). Values in pixels.
     */
    fun setChromeInsets(left: Float, top: Float, right: Float, bottom: Float) {
        if (chrome.left == left && chrome.top == top && chrome.right == right && chrome.bottom == bottom) return
        val firstLayout = width == 0
        val relativeZoom = scale / fitScale
        val topDocY = (padTop - offsetY) / scale
        val leftDocX = (padLeft - offsetX) / scale
        chrome.set(left, top, right, bottom)
        if (firstLayout) return
        fitScale = computeFitScale(width)
        scale = fitScale * relativeZoom
        offsetY = padTop - topDocY * scale
        offsetX = padLeft - leftDocX * scale
        clampViewport()
    }

    // ---- Viewport (pan / zoom) ---------------------------------------------------------------

    protected var scale = 1f
    /** Screen pixels per point of the page, as it's zoomed now. */
    val pixelsPerPoint: Float get() = scale
    protected var offsetX = 0f
    protected var offsetY = 0f
    /** Default zoom: an A4 page width fills the free width. Same for both layouts, so ink sizes match. */
    protected var fitScale = 1f
    protected val docToScreen = Matrix()

    /** The laser pointer's marks, above everything (never saved). Declared after [docToScreen], which it reads. */
    private val laserLayer = LaserLayer(context, docToScreen).also {
        addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    /** The ruler, drawn over the ink (screen coordinates). */
    private val rulerLayer = RulerLayer(context) { scale }.also {
        addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    /** What the hovering pen would draw or erase ([watchHoverDot]). */
    private val hoverDotLayer = HoverDot(context).also { addView(it, LayoutParams(0, 0)) }
    private val bounds = RectF()

    /** Zoom relative to the default, in percent. */
    fun zoomPercent(): Int = (scale / fitScale * 100).roundToInt()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        sideShift = 0f // the free part of the view changed too
        super.onSizeChanged(w, h, oldw, oldh)
        post { rebuildRuler() }
        if (oldw == 0) {
            resetViewport()
            pendingView?.let { pendingView = null; applyView(it) }
        } else {
            // Rotation: keep the same relative zoom and the same spot at the top-left.
            val relativeZoom = scale / fitScale
            val topDocY = (padTop - offsetY) / scale
            val leftDocX = (padLeft - offsetX) / scale
            fitScale = computeFitScale(w)
            scale = fitScale * relativeZoom
            offsetY = padTop - topDocY * scale
            offsetX = padLeft - leftDocX * scale
            clampViewport()
        }
    }

    private fun computeFitScale(w: Int) =
        ((w - chrome.left - chrome.right - 2 * PAGE_SIDE_MARGIN_DP * density) / Paper.WIDTH).coerceAtLeast(0.1f)

    /** Default zoom, scrolled to the top-left of the scroll area. */
    protected fun resetViewport() {
        if (width == 0) return
        fitScale = computeFitScale(width)
        scale = defaultScale()
        scrollBounds(bounds)
        val (left, top) = openingTopLeft(bounds)
        offsetX = padLeft - left * scale
        offsetY = padTop - top * scale
        clampViewport()
    }

    /** Document point shown at the top-left when a notebook opens: the scroll area's corner by default. */
    protected open fun openingTopLeft(scrollArea: RectF): Pair<Float, Float> = scrollArea.left to scrollArea.top

    // ---- Remembered view (reopen a notebook where it was left) ---------------------------------

    /** The page at the top of the screen (pages) or null (canvas: positions are canvas coordinates). */
    protected open fun viewAnchorKey(docX: Float, docY: Float): String? = null

    /** Where the view is now, to reopen the notebook there; null before the first layout. */
    fun currentView(zoomLocked: Boolean): ViewStates.ViewState? {
        if (width == 0) return null
        val docX = toDocX(padLeft)
        val docY = toDocY(padTop)
        val key = viewAnchorKey(docX, docY)
        val (ox, oy) = key?.let { regionOrigin(it) } ?: (0f to 0f)
        return ViewStates.ViewState(key, docX - ox, docY - oy, scale / fitScale, zoomLocked)
    }

    private var pendingView: ViewStates.ViewState? = null

    /** Scrolls and zooms back to a [currentView] (applied after the first layout if needed). */
    fun restoreView(state: ViewStates.ViewState) {
        if (width == 0) pendingView = state else applyView(state)
    }

    private fun applyView(state: ViewStates.ViewState) {
        // A page that no longer exists (deleted on another device): keep the opening view.
        val (ox, oy) = if (state.regionKey == null) 0f to 0f else regionOrigin(state.regionKey) ?: return
        stopFling()
        scale = (fitScale * state.zoom).coerceIn(fitScale * minZoom, fitScale * maxZoom)
        offsetX = padLeft - (ox + state.x) * scale
        offsetY = padTop - (oy + state.y) * scale
        clampViewport()
    }

    /** Keeps the view inside [scrollBounds], centring content that is smaller than the free area. */
    /**
     * Screen space (pixels) a tool's own bar covers beside the toolbar. Pages are laid out under it, so
     * they don't jump when it comes and goes; only the views that fit something to the screen keep clear of it.
     */
    private val toolBar = RectF()
    fun setToolBarInsets(left: Float, top: Float, right: Float, bottom: Float) = toolBar.set(left, top, right, bottom)

    /** The zoom of the last view fitted to the screen; while it stays, [toolBar] counts as covered. */
    private var fittedScale = 0f
    private val noBar = RectF()

    /** Moves the page sideways past its edge, so a place under an open side panel can be seen ([showMark]). */
    private var sideShift = 0f

    protected fun clampViewport() {
        scrollBounds(bounds)
        val contentW = bounds.width() * scale
        val contentH = bounds.height() * scale
        val bar = if (scale == fittedScale) toolBar else noBar
        val padLeft = padLeft + bar.left
        val padRight = padRight + bar.right
        val padTop = padTop + bar.top
        val padBottom = padBottom + bar.bottom
        val availableW = width - padLeft - padRight
        val freeW = width - chrome.left - chrome.right - bar.left - bar.right
        offsetX = if (gliding) offsetX else if (contentW <= availableW) {
            padLeft + (availableW - contentW) / 2 - bounds.left * scale + sideShift
        } else if (contentW <= freeW + 1f) {
            // Content as wide as the screen (e.g. after "Zoom to fit content"): fixed sideways,
            // so it only moves up and down.
            chrome.left + bar.left + (freeW - contentW) / 2 - bounds.left * scale + sideShift
        } else {
            offsetX.coerceIn(width - padRight - bounds.right * scale + minOf(sideShift, 0f), padLeft - bounds.left * scale + maxOf(sideShift, 0f))
        }
        val availableH = height - padTop - padBottom
        offsetY = if (gliding) offsetY else if (contentH <= availableH) {
            padTop - bounds.top * scale
        } else {
            offsetY.coerceIn(height - padBottom - bounds.bottom * scale, padTop - bounds.top * scale)
        }
        docToScreen.setScale(scale, scale)
        docToScreen.postTranslate(offsetX, offsetY)
        contentLayer.invalidate()
        if (laserLayer.hasContent) laserLayer.invalidate()
        if (rulerLayer.shape != null) rulerLayer.invalidate() // its markings follow the zoom
        onViewportClamped()
        onViewportChanged()
    }

    /** Zooms and scrolls so [rect] (document coordinates) fills the free area. */
    protected fun showRect(rect: RectF, most: Float = maxZoom) {
        if (width == 0 || rect.isEmpty) return
        val left = chrome.left + toolBar.left
        val top = padTop + toolBar.top
        val freeW = width - left - chrome.right - toolBar.right
        val availableW = freeW - 2 * PAGE_SIDE_MARGIN_DP * density
        val availableH = height - top - padBottom - toolBar.bottom
        scale = minOf(availableW / rect.width(), availableH / rect.height())
            .coerceIn(fitScale * minZoom, fitScale * most)
        fittedScale = scale
        offsetX = left + freeW / 2f - rect.centerX() * scale
        offsetY = top + availableH / 2f - rect.centerY() * scale
        clampViewport()
        notifyUserScroll()
    }

    /**
     * Zooms so the document x-range [left]..[right] exactly fills the free width (no side margins),
     * keeping the document point at the height [atY] of the screen (its middle by default) where it is.
     */
    protected fun fitWidth(left: Float, right: Float, atY: Float? = null) {
        if (width == 0 || right <= left) return
        val cy = atY ?: ((height + padTop - padBottom) / 2f)
        val docY = toDocY(cy)
        val freeW = width - chrome.left - chrome.right - toolBar.left - toolBar.right
        scale = (freeW / (right - left)).coerceIn(fitScale * minZoom, fitScale * maxZoom)
        fittedScale = scale
        offsetX = chrome.left + toolBar.left + (freeW - (right - left) * scale) / 2f - left * scale
        offsetY = cy - docY * scale
        clampViewport()
        notifyUserScroll()
    }

    /** Centres the view on a document point at the current zoom. */
    protected fun centerOn(docX: Float, docY: Float) {
        offsetX = (width + chrome.left - chrome.right) / 2f - docX * scale
        offsetY = (height + chrome.top - chrome.bottom) / 2f - docY * scale
        clampViewport()
        notifyUserScroll()
    }

    /** Visible area in document coordinates. */
    protected fun visibleDocRect(out: RectF) {
        out.set(toDocX(0f), toDocY(0f), toDocX(width.toFloat()), toDocY(height.toFloat()))
    }

    protected fun toDocX(x: Float) = (x - offsetX) / scale
    protected fun toDocY(y: Float) = (y - offsetY) / scale

    // ---- Rendering ---------------------------------------------------------------------------

    protected val renderer: CanvasStrokeRenderer = Brushes.createScreenRenderer()
    // Blue, so the eraser outline shows on white and on black paper alike.
    private val eraserPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = HoverDot.ERASER_ARGB
        strokeWidth = 1.5f * resources.displayMetrics.density
    }
    private var eraserCursorX = Float.NaN
    private var eraserCursorY = Float.NaN

    /** How far the document is drawn shifted up (the pull-to-add page slides the pages up). */
    protected open val contentSlide: Float get() = 0f

    private val contentLayer: View = object : View(context) {
        override fun onDraw(canvas: Canvas) {
            val slide = contentSlide
            val saved = canvas.save()
            if (slide != 0f) canvas.translate(0f, -slide)
            val layered = !layerPolicy.notesOnly
            if (layered != cachedLayeredInk) {
                // Infinite canvas uses one cache per drawing band in layered mode, rather than
                // per storage region; release the other layout when switching modes.
                inkCache.clear()
                clearLayeredProjections()
                cachedLayeredInk = layered
            }
            if (layered) {
                usedLayeredRegions.clear()
                usedLayeredBands.clear()
            }
            usedSortedInks.clear()
            inkCache.begin(scale, offsetX, offsetY)
            drawContent(canvas)
            sortedInks.keys.retainAll(usedSortedInks)
            if (layered) {
                // Projection lists also reference strokes (and tinted looks). Retain only visible
                // regions, respecting the existing offscreen, full-notebook memory policy.
                layeredRegions.keys.retainAll(usedLayeredRegions)
                layeredBands.keys.retainAll(usedLayeredBands)
            }
            inkCache.end()?.let { wait -> removeCallbacks(moreInk); if (wait == 0L) postInvalidateOnAnimation() else postDelayed(moreInk, wait) }
            drawPassages(canvas)
            drawSearch(canvas)
            drawTextSelection(canvas)
            drawSelection(canvas)
            drawTableOverlay(canvas)
            drawCrop(canvas)
            drawShapePreview(canvas)
            drawShapeEdit(canvas)
            drawSpace(canvas)
            drawPdfLinks(canvas)
            drawPassageHover(canvas)
            drawStickyPeek(canvas)
            if (!eraserCursorX.isNaN()) {
                canvas.drawCircle(eraserCursorX, eraserCursorY, eraserRadiusDp * density, eraserPaint)
            }
            canvas.restoreToCount(saved)
            drawOverlay(canvas)
        }
    }

    /** Pictures of very full pages aren't all sharp yet (see [InkTiles]). */
    private val moreInk: Runnable = Runnable { redraw() }

    /** Redraws the content layer (after any change to strokes or layout). */
    protected fun redraw(): Unit = contentLayer.invalidate()

    /** Redraw request from outside, e.g. when a picture finished loading. */
    fun refresh() = redraw()

    // ---- Low-latency ink ---------------------------------------------------------------------

    private var inProgressLayer = InProgressStrokesView(context)
    private val predictor = MotionEventPredictor.newInstance(this)
    /** Every movement of a live stroke goes through this one. */
    private val pacer = InkPacer(this, inProgressLayer) { predictor.predict() }
    /** Which region each in-progress stroke belongs to. */
    private val strokeRegions = mutableMapOf<InProgressStrokeId, String>()
    /** Non-null layer captured when the pointer went down, including delayed Ink handoff. */
    private val strokeLayers = mutableMapOf<InProgressStrokeId, String>()
    private var gestureLayerId: String? = NOTES_LAYER_ID
    private val stickyStrokeTargets = mutableMapOf<InProgressStrokeId, StickyInkTarget>()
    private var stickyInkGesture: StickyInkTarget? = null
    private var stickyInkMoved = false

    private data class StickyInkTarget(
        val key: String, val note: StickyElement, val baseWidth: Float,
        val localToDoc: Matrix, val screenToLocal: Matrix, val localToScreen: Matrix,
        val bounds: RectF, val diagonalLimit: Float,
    ) {
        fun point(x: Float, y: Float): Pair<Float, Float> {
            val pt = floatArrayOf(x, y)
            screenToLocal.mapPoints(pt)
            return pt[0] to pt[1]
        }

        // Constrain live samples to a convex inset (including brush radius and folded-away
        // corner), in rotated note coordinates. Prediction is disabled outside the paper.
        fun constrain(c: MotionEvent.PointerCoords) {
            val (x, y) = point(c.x, c.y)
            val clampedX = x.coerceIn(bounds.left, bounds.right).coerceAtMost(diagonalLimit - bounds.top)
            val clampedY = y.coerceIn(bounds.top, bounds.bottom).coerceAtMost(diagonalLimit - clampedX)
            val pt = floatArrayOf(clampedX, clampedY)
            localToScreen.mapPoints(pt)
            c.x = pt[0]; c.y = pt[1]
        }
    }
    /** Strokes being drawn in night colours → the real brush to store them with. */
    private val strokeBrushes = mutableMapOf<InProgressStrokeId, Brush>()
    /** When strokes being drawn were begun, while recording. */
    private val strokeMarks = mutableMapOf<InProgressStrokeId, InkMark>()

    init {
        addView(contentLayer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(inProgressLayer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        inProgressLayer.addFinishedStrokesListener(this)
        // Added earlier (see their declarations); the ruler, then the laser, draw on top.
        rulerLayer.bringToFront()
        hoverDotLayer.bringToFront()
        laserLayer.bringToFront()
        inProgressLayer.eagerInit()
    }

    /**
     * The live ink layer takes a new size only once it has settled. Every size it gets makes new
     * screen-sized graphics buffers, and the old ones stay around: following the divider of two
     * notebooks step by step filled gigabytes within seconds, until Android stopped the app.
     */
    private val settleInk = Runnable {
        val lp = inProgressLayer.layoutParams
        if (width > 0 && height > 0 && (lp.width != width || lp.height != height)) {
            lp.width = width
            lp.height = height
            inProgressLayer.layoutParams = lp
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val lp = inProgressLayer.layoutParams
        if (lp.width <= 0 && w > 0 && h > 0) {
            lp.width = w
            lp.height = h
        } else if (lp.width != w || lp.height != h) {
            removeCallbacks(settleInk)
            postDelayed(settleInk, INK_SETTLE_MS)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onDetachedFromWindow() {
        cancelStickyMarker()
        cancelStickyInkGesture()
        landInk()
        clearTapeReveals()
        clearLayeredProjections()
        super.onDetachedFromWindow()
        pacer.release()
        leftWindow = true
    }

    private var leftWindow = false

    override fun onAttachedToWindow() {
        // Not for the children: they are attached after this.
        if (leftWindow && InkPacer.LAYER_FOR_ONE_WINDOW) renewInProgressLayer()
        leftWindow = false
        super.onAttachedToWindow()
    }

    /**
     * A new live ink layer for a notebook that comes back on screen (a kept tab). Until Android 12 the
     * ink library (1.0.0) remembers the thread it first drew on, but takes a new thread each time it's put on
     * screen. It then stops the app at the next stroke, or when the notebook is left again (#83).
     */
    private fun renewInProgressLayer() {
        val old = inProgressLayer
        val index = indexOfChild(old)
        removeViewAt(index)
        inProgressLayer = InProgressStrokesView(context)
        addView(inProgressLayer, index, LayoutParams(old.layoutParams.width, old.layoutParams.height))
        inProgressLayer.addFinishedStrokesListener(this)
        inProgressLayer.eagerInit()
        pacer.layer = inProgressLayer
    }

    /**
     * Puts the last stroke on its page now. It gets there a few frames after the pen lifts, which is
     * too late when the notebook is left at once. Also ends a stroke still being drawn, so not for autosave.
     */
    fun landInk() {
        if (strokeRegions.isEmpty() && stickyStrokeTargets.isEmpty()) return
        pacer.flush()
        inProgressLayer.flush(LAND_INK_MS, java.util.concurrent.TimeUnit.MILLISECONDS, false)
    }

    override fun onStrokesFinished(strokes: Map<InProgressStrokeId, Stroke>) {
        for ((id, drawn) in strokes) {
            val real = strokeBrushes.remove(id)
            val stroke = if (real != null) drawn.copy(real) else drawn
            val target = stickyStrokeTargets.remove(id)
            if (target != null) {
                // The active gesture is canceled on entering View only; already-finished
                // callbacks still belong to the note and must not silently lose their ink.
                currentSticky(target)?.let { current ->
                    val before = if (current.inkBaseWidth > 0f) current else current.copy(inkBaseWidth = target.baseWidth)
                    changeSticky(target.key, current, before.copy(ink = before.ink + stroke, writeMode = true), undoOld = before, relocate = false)
                }
                continue
            }
            val key = strokeRegions.remove(id) ?: continue
            val layer = strokeLayers.remove(id) ?: NOTES_LAYER_ID
            InkMarks.setLayer(stroke, layer)
            InkMarks.set(stroke, strokeMarks.remove(id))
            if (InkOrder.isHighlighter(stroke)) InkMarks.setDate(stroke, System.currentTimeMillis())
            // A still tap on writing of the recording being played: go there, no dot of ink.
            if (penTapOnPlayed(key, stroke)) { scribbleStrokes.remove(id); continue }
            val region = region(key, create = true) ?: continue
            // A pen scribble over writing erases it and isn't kept itself.
            if (scribbleStrokes.remove(id)?.let { eraseUnderScribble(region, stroke, it) } == true) continue
            InkMarks.setCell(stroke, tableCellFor(stroke, region))
            region.strokes += stroke
            record(listOf(RegionChange(key, removed = emptyList(), added = listOf(stroke))))
            markModified(key)
        }
        redraw()
        // Remove from the fast layer only once the normal layer will draw them (no flicker).
        inProgressLayer.removeFinishedStrokes(strokes.keys)
    }

    // ---- Scribble to erase ------------------------------------------------------------------------

    /** Scribble to erase (Settings, off by default): a pen scribble over writing erases it. */
    var scribbleToErase = false
    private val scribbleStrokes = mutableMapOf<InProgressStrokeId, LayerPolicy>()

    /**
     * If [scribble] (just drawn in [home]) is a scribble over writing, erases what it covers as one
     * undo step and returns true. Whole strokes go when at least half their points lie in the
     * scribble's area and the scribble touches them; typed words it touches go; shapes go when the
     * scribble touches them and their centre is in its area. Pictures and PDF pages stay.
     * Returns false (the scribble is kept as ink) when it isn't a scribble or covers nothing.
     */
    private fun eraseUnderScribble(home: RegionAccess, scribble: Stroke, policy: LayerPolicy): Boolean {
        val inputs = scribble.inputs
        val n = inputs.size
        val xs = FloatArray(n) { inputs[it].x + home.originX }
        val ys = FloatArray(n) { inputs[it].y + home.originY }
        if (!Scribble.isScribble(xs, ys, Scribble.MIN_LENGTH_DP * density / scale)) return false
        val reach = scribble.brush.size / 2f
        val margin = reach + 2f
        val left = xs.min() - margin
        val top = ys.min() - margin
        val right = xs.max() + margin
        val bottom = ys.max() + margin
        val regions = regionsIn(left, top, right, bottom)
        // A scribble is an ink shortcut. Never let it erase through a study cover.
        for (region in regions) {
            val x = region.originX
            val y = region.originY
            for (e in region.elements) if (e is TapeElement && isLayerVisible(e) && (0 until n - 1).any { i ->
                ObjectEraser.touches(e, xs[i] - x, ys[i] - y, xs[i + 1] - x, ys[i + 1] - y, reach)
            }) return false
        }
        val changes = mutableListOf<RegionChange>()
        for (region in regions) {
            val ox = region.originX
            val oy = region.originY
            val area = RectF(left - ox, top - oy, right - ox, bottom - oy)
            /** Whether any piece of the scribble (region coordinates) passes the test. */
            fun touched(test: (Float, Float, Float, Float) -> Boolean) =
                (0 until n - 1).any { i -> test(xs[i] - ox, ys[i] - oy, xs[i + 1] - ox, ys[i + 1] - oy) }

            val strokes = region.strokes.filter { s ->
                if (isHidden(s) || InkMarks.isLocked(s) || !isLayerWritable(s) || !policy.canTarget(InkMarks.layerOf(s))) return@filter false
                val pts = s.inputs
                if (pts.size == 0) return@filter false
                val inside = (0 until pts.size).count { area.contains(pts[it].x, pts[it].y) }
                inside * 2 >= pts.size &&
                    touched { ax, ay, bx, by -> Eraser.strokesTouched(listOf(s), ax, ay, bx, by, reach).isNotEmpty() }
            }
            val removedElements = mutableListOf<Element>()
            val addedElements = mutableListOf<Element>()
            for ((index, e) in region.elements.withIndex().toList().asReversed()) {
                if (isHidden(e) || e.locked || !isLayerWritable(e) || !policy.canTarget(e.layerId) || e.id == editingElementId) continue
                when (e) {
                    is ShapeElement -> if (area.contains(e.cx, e.cy) &&
                        touched { ax, ay, bx, by -> ObjectEraser.touches(e, ax, ay, bx, by, reach) }
                    ) {
                        region.elements.removeAt(index)
                        removedElements += e
                    }
                    is TextElement -> {
                        val words = mutableSetOf<IntRange>()
                        for (i in 0 until n - 1) {
                            words += ObjectErasing.touchedWords(e, xs[i] - ox, ys[i] - oy, xs[i + 1] - ox, ys[i + 1] - oy, reach)
                        }
                        if (words.isEmpty()) continue
                        val kept = ObjectErasing.removeWords(e, words)
                        if (kept == null) region.elements.removeAt(index) else region.elements[index] = kept
                        removedElements += e
                        kept?.let { addedElements += it }
                    }
                    is io.github.parthkinkar.openink.model.LinkMarkElement -> if (LinkMarks.circleCenter(e).let { (x, y) -> area.contains(x, y) }) {
                        region.elements.removeAt(index)
                        removedElements += e
                    }
                    is io.github.parthkinkar.openink.model.RecordingMarkElement -> if (area.contains(e.cx, e.cy)) {
                        region.elements.removeAt(index)
                        removedElements += e
                    }
                    else -> {}
                }
            }
            if (strokes.isEmpty() && removedElements.isEmpty()) continue
            region.strokes.removeAll(strokes.toSet())
            changes += RegionChange(region.key, strokes, emptyList(), removedElements, addedElements)
        }
        if (changes.isEmpty()) return false
        record(changes)
        changes.forEach { markModified(it.key) }
        return true
    }

    protected fun markModified(key: String) {
        layeredRegions.remove(key)
        clearTextSelection() // the words may have moved or gone
        playList = null
        passages = null
        onRegionContentChanged(key)
        onRegionModified(key)
    }

    // ---- Touch input -------------------------------------------------------------------------

    private enum class Mode { IDLE, DRAW, ERASE, PAN, GUTTER_PAN, ZOOM, LASSO, MOVE, SCALE, ROTATE, TEXT_WIDTH, SHAPE, TEXT_TAP, TEXT_DRAG, TEXT_HANDLE, LASER, BLOCKED, TABLE, LINE, HELD, SPACE, SHAPE_EDIT }

    private val Mode.isSelecting get() = this == Mode.LASSO || this == Mode.MOVE || this == Mode.SCALE || this == Mode.ROTATE || this == Mode.TEXT_WIDTH

    /** Modes where the pen or finger is doing something (a palm or extra finger mustn't turn it into a zoom). */
    private val Mode.isWorking get() = this == Mode.DRAW || this == Mode.ERASE || this == Mode.LASER || this == Mode.BLOCKED || this == Mode.LINE || this == Mode.HELD || this == Mode.SPACE || this == Mode.GUTTER_PAN || this == Mode.SHAPE_EDIT || isSelecting

    private var mode = Mode.IDLE
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var activeStrokeId: InProgressStrokeId? = null
    private var activeIsStylus = false
    private var lastX = 0f
    private var lastY = 0f
    private var lastSpan = 0f
    private var velocityTracker: VelocityTracker? = null
    private val scroller = OverScroller(context)

    protected fun stopFling() {
        scroller.forceFinished(true)
        glide?.cancel()
        glide = null
    }

    /** Opening/closing the rail must not shift the chrome under an active canvas gesture. */
    fun canChangeRailLayout(): Boolean {
        return mode == Mode.IDLE && activePointerId == MotionEvent.INVALID_POINTER_ID &&
            markerDrag == null && !rulerGesture && crop == null && markTap == null && linkDown == null &&
            !fingerTaps.possible
    }

    /** A page resize must not commit an unrelated selection/shape/text preview if the resize
     * is rejected. Finish that interaction first; landing an already-finished stroke is fine. */
    protected fun preparePageResize(): Boolean =
        selection.isEmpty() && hidden.isEmpty() && hiddenElements.isEmpty() && shapeNow == null &&
            editingElementId == null && preparePageRailJump()

    /** A tap in the independent Pages rail is explicit navigation, but must not move the page
     * under a pen or an object gesture already in progress on the canvas. Land any finished ink
     * through the existing native helper before moving the viewport. Never end a live stroke
     * or clear the history merely to navigate. */
    protected fun preparePageRailJump(): Boolean {
        if (!canChangeRailLayout() || activeStrokeId != null) return false
        stopFling()
        landInk()
        // The native landing wait is bounded. If ink is still pending, keep the
        // viewport in place; the next deliberate tap can safely navigate.
        if (strokeRegions.isNotEmpty() || stickyStrokeTargets.isNotEmpty()) return false
        lastTouchAt = SystemClock.uptimeMillis()
        followAnim?.cancel()
        return true
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!::brush.isInitialized) return false
        if (event.actionMasked == MotionEvent.ACTION_DOWN && onTypedText(event.x, event.y)) return false
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            if (reveal.hover(null)) redraw()
            penEndedTyping = isStylus(event.getToolType(0)) && !viewOnly && crop == null && onPenAfterNote()
            if (penEndedTyping) { fingerDownX = event.x; fingerDownY = event.y }
            tapeTarget = tapeAt(event.x, event.y)
            tapeTap = null
            lastTouchAt = SystemClock.uptimeMillis()
            followAnim?.cancel()
            glide?.cancel()
            val stylus = isStylus(event.getToolType(0))
            if (stylus || event.touchMajor <= PALM_DP * density) onTouched(stylus)
            if (stylus) {
                onPenDown()
                // Compose keeps the end of hovering to itself when a touch follows it.
                hoverDotLayer.hide()
                endStickyPeek()
                endLinkHover()
                endPassageHover()
            }
            settleInk.run() // the ink about to be drawn needs the whole surface
            if (printedArea != null) { printedArea = null; redraw(); onSelectionChanged() }
        }
        if (crop != null) { handleCropTouch(event); return true }
        if (placingTouch(event)) return true
        watchDoubleTap(event)
        if (watchFingerTaps(event)) return true
        if (markerDrag != null && moveStickyMarker(event)) return true
        // Sticky paper owns a gesture before underlying links, rulers or tape. Its own controls
        // still get the ordinary down/up hit handling, not ink.
        val stylus = isStylus(event.getToolType(0))
        if (event.actionMasked == MotionEvent.ACTION_DOWN && !viewOnly &&
            (stylus || !stylusOnly) &&
            stickyControlAt(event.x, event.y, if (stylus) 3f else 8f) == null &&
            shapeDotAt(event.x, event.y, stylus) == null &&
            startStickyInk(event, 0, stylus)) return true
        if (stickyInkGesture == null && handleRulerTouch(event)) return true
        val stickyTap = event.actionMasked == MotionEvent.ACTION_DOWN &&
            stickyControlAt(event.x, event.y, if (stylus) 3f else 8f) != null
        val tapeInput = stickyInkGesture != null || (!stickyTap && markTap == null && !markGone &&
            (tapeTarget != null || (tool == Tool.TAPE && !viewOnly) || drawingTape != null))
        if (!tapeInput) {
            if (handleTaskMarkTouch(event)) return true
            if (handlePdfLinkTouch(event)) return true
            if (mode == Mode.IDLE && handleOverlayTouch(event)) return true
            watchLongPress(event)
        } else {
            if (isStylus(event.getToolType(event.actionIndex))) lastStylusTime = event.eventTime
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    removeCallbacks(longPress)
                    tapeTap = TapeTap(event.x, event.y, ViewConfiguration.get(context).scaledTouchSlop)
                }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> tapeTap?.cancel()
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                    val i = event.findPointerIndex(activePointerId)
                    if (i >= 0) {
                        for (h in 0 until event.historySize) tapeTap?.sample(event.getHistoricalX(i, h), event.getHistoricalY(i, h))
                        tapeTap?.sample(event.getX(i), event.getY(i))
                    }
                }
            }
        }
        if (stickyInkGesture != null && penEndedTyping && !stickyInkMoved &&
            (event.actionMasked == MotionEvent.ACTION_MOVE || event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_POINTER_UP)) {
            val i = event.findPointerIndex(activePointerId)
            if (i >= 0) {
                val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
                for (h in 0 until event.historySize)
                    stickyInkMoved = StickyFold.isDrag(stickyInkMoved, event.getHistoricalX(i, h) - fingerDownX, event.getHistoricalY(i, h) - fingerDownY, slop)
                stickyInkMoved = StickyFold.isDrag(stickyInkMoved, event.getX(i) - fingerDownX, event.getY(i) - fingerDownY, slop)
            }
        }
        // The tape tool: a finger that only scrolls, beside every tape.
        if (tapeInput && event.actionMasked == MotionEvent.ACTION_UP && mode == Mode.PAN && tapeTarget == null) plainTap(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                scroller.forceFinished(true)
                pullArmed = atBottomEnd()
                if (tapeInput || !grabTextHandle(event)) beginSinglePointer(event, event.actionIndex)
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                val newIsStylus = isStylus(event.getToolType(event.actionIndex))
                when {
                    // Pen touches down while a finger (likely a palm) is working: drop the finger's action.
                    newIsStylus && !activeIsStylus && mode.isWorking -> {
                        abortCurrent(event)
                        beginSinglePointer(event, event.actionIndex)
                    }
                    // While the pen is down, ignore extra fingers (palm).
                    activeIsStylus && mode.isWorking -> Unit
                    else -> {
                        abortCurrent(event)
                        beginZoom(event)
                    }
                }
            }

            MotionEvent.ACTION_MOVE -> when (mode) {
                Mode.DRAW -> moveDraw(event)
                Mode.ERASE -> moveErase(event)
                Mode.PAN, Mode.GUTTER_PAN -> movePan(event)
                Mode.ZOOM -> moveZoom(event)
                Mode.LASSO -> moveLasso(event)
                Mode.MOVE, Mode.SCALE, Mode.ROTATE -> moveTransform(event)
                Mode.TEXT_WIDTH -> moveTextWidth(event)
                Mode.SHAPE -> moveShape(event)
                Mode.TEXT_TAP, Mode.TEXT_DRAG -> moveTextTap(event)
                Mode.TEXT_HANDLE -> moveTextHandle(event)
                Mode.LASER -> moveLaser(event)
                Mode.TABLE -> moveTable(event)
                Mode.LINE -> moveLine(event)
                Mode.HELD -> moveHeld(event)
                Mode.SPACE -> moveSpace(event)
                Mode.SHAPE_EDIT -> moveShapeEdit(event)
                Mode.IDLE, Mode.BLOCKED -> Unit
            }

            MotionEvent.ACTION_POINTER_UP -> {
                if (mode == Mode.ZOOM) {
                    if (event.pointerCount - 1 >= 2) {
                        beginZoom(event, excludeIndex = event.actionIndex)
                    } else {
                        // One finger left: keep scrolling with it, never start drawing mid-gesture.
                        val remaining = if (event.actionIndex == 0) 1 else 0
                        startPan(event, remaining)
                    }
                } else if (event.getPointerId(event.actionIndex) == activePointerId) {
                    if (penEndedTyping && stickyInkGesture != null && !stickyInkMoved) abortCurrent(event) else finishCurrent(event)
                }
            }

            MotionEvent.ACTION_UP -> if (penEndedTyping && ((!tapeInput && !panMoved) || (stickyInkGesture != null && !stickyInkMoved))) abortCurrent(event) else finishCurrent(event)

            MotionEvent.ACTION_CANCEL -> {
                abortCurrent(event)
                endPull(release = false)
            }
        }
        return true
    }

    // Tapping with two or three fingers (undo, redo…). The fingers scroll, zoom or draw as usual
    // meanwhile; when it turns out to be a tap, the view goes back to where it was.

    /** Taps with two and three fingers are watched for. */
    var fingerTapsOn = false
    /** The page was tapped with that many fingers (2 or 3). */
    var onFingersTapped: (Int) -> Unit = {}
    private val fingerTaps by lazy {
        FingerTaps(ViewConfiguration.get(context).scaledTouchSlop * 1.5f, TAP_FINGER_DP * density)
    }
    private val tapView = FloatArray(3)
    private var tapHistory = 0

    /** True when [event] ends such a tap (nothing else must handle it). */
    private fun watchFingerTaps(event: MotionEvent): Boolean {
        val i = event.actionIndex
        val canceled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && (event.flags and MotionEvent.FLAG_CANCELED) != 0
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tapView[0] = offsetX; tapView[1] = offsetY; tapView[2] = scale
                tapHistory = undoStack.size
                // With the pen over the page, a hand on the glass is most likely resting on it.
                val penThere = isStylus(event.getToolType(0)) || event.eventTime - lastStylusTime < PEN_HOVER_MS
                fingerTaps.start(event.getPointerId(0), event.x, event.y, event.touchMajor, event.eventTime, fingerTapsOn && !penThere)
            }
            MotionEvent.ACTION_POINTER_DOWN ->
                if (isStylus(event.getToolType(i))) fingerTaps.cancel()
                else fingerTaps.add(event.getPointerId(i), event.getX(i), event.getY(i), event.getTouchMajor(i), event.eventTime)
            MotionEvent.ACTION_MOVE -> for (k in 0 until event.pointerCount) {
                fingerTaps.move(event.getPointerId(k), event.getX(k), event.getY(k), event.getTouchMajor(k))
            }
            MotionEvent.ACTION_POINTER_UP -> fingerTaps.lift(event.eventTime, last = false, canceled)
            MotionEvent.ACTION_CANCEL -> fingerTaps.cancel()
            MotionEvent.ACTION_UP -> {
                val fingers = fingerTaps.lift(event.eventTime, last = true, canceled)
                if (fingers == 0 || rulerGesture) return false
                removeCallbacks(longPress)
                markTap = null
                markGone = false
                cancelStickyMarker()
                abortCurrent(event)
                endPull(release = false)
                // The first finger may have rubbed something out before the second one landed.
                if (undoStack.size > tapHistory) undo()
                offsetX = tapView[0]; offsetY = tapView[1]; scale = tapView[2]
                clampViewport()
                redraw()
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onFingersTapped(fingers)
                return true
            }
        }
        return false
    }

    /** Whether a pen touching this point of the screen would scroll instead of write (beside the paper). */
    private fun penScrollsAt(x: Float, y: Float, stylus: Boolean, erase: Boolean): Boolean = GutterScroll.shouldPan(tool, stylus, erase) {
        // A line along the ruler may start beside the paper.
        !atRuler(x, y) &&
            // A few screen dp of leeway stays the same at any zoom.
            startsInGutter(toDocX(x), toDocY(y), GutterScroll.tolerance(density, scale))
    }

    private fun beginSinglePointer(event: MotionEvent, index: Int) {
        val toolType = event.getToolType(index)
        val stylus = isStylus(toolType)
        gestureLayerId = activeLayerId
        if (stylus) onPenSeen()
        val sideButton = stylus && (event.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0
        val erase = tool == Tool.ERASER || toolType == MotionEvent.TOOL_TYPE_ERASER || sideButton
        eraseWithTool = tool == Tool.ERASER && toolType != MotionEvent.TOOL_TYPE_ERASER && !sideButton
        val gutterPan = !viewOnly && penScrollsAt(event.getX(index), event.getY(index), stylus, erase)
        // Starting to write or erase puts a text selection away; scrolling keeps it.
        if (!viewOnly && !gutterPan && (stylus || !stylusOnly)) clearTextSelection()
        if (shapeEdit != null && !viewOnly && !erase && grabShape(event, index, stylus)) return
        if (!viewOnly && !stylus && stylusOnly && fingerOnTableFrame(event, index)) { startTable(event, index, stylus); return }
        when {
            (viewOnly || (!stylus && stylusOnly)) && (tapeTarget != null || tool == Tool.TAPE) -> startPan(event, index)
            viewOnly -> { startPan(event, index); startLongPress(event, index) } // view-only: pen and finger just scroll
            !stylus && stylusOnly -> { startPan(event, index); startLongPress(event, index) }
            gutterPan -> startPan(event, index, gutter = true)
            stickyControlAt(event.getX(index), event.getY(index), if (stylus) 3f else 8f) == null &&
                startStickyInk(event, index, stylus) -> Unit
            erase -> startErase(event, index, stylus)
            tool == Tool.LASSO -> startSelectGesture(event, index, stylus)
            tool != Tool.LASER && activeLayerId == null -> {
                activePointerId = event.getPointerId(index)
                activeIsStylus = stylus
                mode = Mode.BLOCKED
                onLayerEditBlocked()
            }
            tapeTarget != null && tool != Tool.TAPE -> startPan(event, index)
            tool == Tool.TAPE || tool == Tool.SHAPE -> startShape(event, index, stylus)
            tool == Tool.TEXT || tool == Tool.STICKY -> startTextTap(event, index, stylus)
            tool == Tool.LASER -> startLaser(event, index, stylus)
            tool == Tool.TABLE -> startTable(event, index, stylus)
            tool == Tool.SPACE -> startSpace(event, index, stylus)
            else -> startDraw(event, index, stylus)
        }
    }

    // ---- Ruler ---------------------------------------------------------------------------------

    /** The ruler (kind, options, where it lies), as set by the editor; fingers update it. */
    var ruler: RulerState = RulerState()
        set(value) {
            if (rulerGesture) return // the fingers are moving it; the editor hears about it at the end
            field = value
            rebuildRuler()
        }
    /** The ruler was moved, turned, resized or put away by fingers (at the end of the gesture). */
    var onRulerChanged: (RulerState) -> Unit = {}
    /** Live angle while the ruler is being turned. */
    var onRulerTurning: (Float) -> Unit = {}
    /** Dark ruler look (app dark mode). */
    var rulerDark: Boolean
        get() = rulerLayer.dark
        set(value) { rulerLayer.dark = value }

    private val rulerPt = FloatArray(2)
    private var rulerSnap: RulerSnap? = null

    private fun rebuildRuler() {
        rulerLayer.shape = if (ruler.on && !viewOnly && width > 0 && height > 0) RulerShape(ruler, width, height, density) else null
    }

    /**
     * A copy of [event] with only the pen (pointer [index]) and every sample, history included,
     * moved onto the ruler's edge. Pressure and tilt are kept. The caller recycles it.
     */
    private fun snappedEvent(event: MotionEvent, index: Int, action: Int, snap: RulerSnap): MotionEvent {
        val ev = mappedEvent(event, index, action) { c, _ ->
            snap.project(c.x, c.y, rulerPt)
            c.x = rulerPt[0]
            c.y = rulerPt[1]
        }
        // The readout follows the last point.
        snap.track(rulerPt[0], rulerPt[1])
        rulerLayer.snap = snap
        rulerLayer.readoutX = rulerPt[0]
        rulerLayer.readoutY = rulerPt[1]
        rulerLayer.invalidate()
        return ev
    }

    /** A copy of [event] with only pointer [index], every sample (oldest first, with its time) changed by [put]. The caller recycles it. */
    private inline fun mappedEvent(event: MotionEvent, index: Int, action: Int, put: (MotionEvent.PointerCoords, Long) -> Unit): MotionEvent {
        val props = arrayOf(MotionEvent.PointerProperties().also { event.getPointerProperties(index, it) })
        val c = MotionEvent.PointerCoords()
        val history = event.historySize
        val first = MotionEvent.PointerCoords()
        val firstTime: Long
        if (history > 0) {
            event.getHistoricalPointerCoords(index, 0, first)
            firstTime = event.getHistoricalEventTime(0)
        } else {
            event.getPointerCoords(index, first)
            firstTime = event.eventTime
        }
        put(first, firstTime)
        val ev = MotionEvent.obtain(
            event.downTime, firstTime, action, 1, props, arrayOf(first), event.metaState, event.buttonState,
            event.xPrecision, event.yPrecision, event.deviceId, 0, event.source, event.flags,
        )
        for (h in 1 until history) {
            event.getHistoricalPointerCoords(index, h, c)
            put(c, event.getHistoricalEventTime(h))
            ev.addBatch(event.getHistoricalEventTime(h), arrayOf(c), event.metaState)
        }
        if (history > 0) {
            event.getPointerCoords(index, c)
            put(c, event.eventTime)
            ev.addBatch(event.eventTime, arrayOf(c), event.metaState)
        }
        return ev
    }

    private fun endRulerSnap() {
        if (rulerSnap == null && rulerLayer.snap == null) return
        rulerSnap = null
        rulerLayer.snap = null
        rulerLayer.invalidate()
    }

    // Finger gestures on the ruler: one finger moves it, two turn it (snapping to 15° steps) and
    // resize it, or put it away with a pinch in when it can't be resized.

    private var rulerGesture = false
    private var rulerClosed = false
    private var rulerWorking = RulerState()
    private var rulerA = MotionEvent.INVALID_POINTER_ID
    private var rulerB = MotionEvent.INVALID_POINTER_ID
    private var rulerLastX = 0f
    private var rulerLastY = 0f
    private var rulerStart = RulerState()
    private var rulerStartVec = 0f
    private var rulerStartSpan = 0f
    private var rulerStartMidX = 0f
    private var rulerStartMidY = 0f
    private var rulerSnappedAngle = false

    private fun handleRulerTouch(event: MotionEvent): Boolean {
        if (!rulerGesture) {
            val shape = rulerLayer.shape ?: return false
            if (event.actionMasked != MotionEvent.ACTION_DOWN || mode != Mode.IDLE) return false
            if (isStylus(event.getToolType(0))) return false
            if (!shape.contains(event.x, event.y, 6 * density)) return false
            scroller.forceFinished(true)
            rulerGesture = true
            rulerClosed = false
            rulerWorking = ruler
            rulerA = event.getPointerId(0)
            rulerB = MotionEvent.INVALID_POINTER_ID
            beginRulerDrag(event, 0)
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN -> {
                val i = event.actionIndex
                if (isStylus(event.getToolType(i))) {
                    // The pen comes down while a finger holds the ruler: the ruler stays, the pen draws.
                    endRulerGesture()
                    beginSinglePointer(event, i)
                } else if (rulerB == MotionEvent.INVALID_POINTER_ID && !rulerClosed) {
                    rulerB = event.getPointerId(i)
                    beginRulerTwo(event)
                }
            }
            MotionEvent.ACTION_MOVE -> if (!rulerClosed) moveRuler(event)
            MotionEvent.ACTION_POINTER_UP -> {
                val id = event.getPointerId(event.actionIndex)
                if (id == rulerA || id == rulerB) {
                    val remaining = if (id == rulerA) rulerB else rulerA
                    rulerA = remaining
                    rulerB = MotionEvent.INVALID_POINTER_ID
                    rulerLayer.turning = null
                    val idx = if (remaining == MotionEvent.INVALID_POINTER_ID) -1 else event.findPointerIndex(remaining)
                    if (idx >= 0) beginRulerDrag(event, idx)
                    rulerLayer.invalidate()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> endRulerGesture()
        }
        return true
    }

    private fun beginRulerDrag(event: MotionEvent, index: Int) {
        rulerLastX = event.getX(index)
        rulerLastY = event.getY(index)
    }

    private fun beginRulerTwo(event: MotionEvent) {
        val a = event.findPointerIndex(rulerA)
        val b = event.findPointerIndex(rulerB)
        if (a < 0 || b < 0) return
        rulerStart = rulerWorking
        rulerStartVec = atan2(event.getY(b) - event.getY(a), event.getX(b) - event.getX(a))
        rulerStartSpan = hypot(event.getX(b) - event.getX(a), event.getY(b) - event.getY(a)).coerceAtLeast(1f)
        rulerStartMidX = (event.getX(a) + event.getX(b)) / 2
        rulerStartMidY = (event.getY(a) + event.getY(b)) / 2
        rulerSnappedAngle = false
    }

    private fun moveRuler(event: MotionEvent) {
        val a = event.findPointerIndex(rulerA)
        val b = if (rulerB == MotionEvent.INVALID_POINTER_ID) -1 else event.findPointerIndex(rulerB)
        if (a < 0) return
        if (b >= 0) {
            val vec = atan2(event.getY(b) - event.getY(a), event.getX(b) - event.getX(a))
            val span = hypot(event.getX(b) - event.getX(a), event.getY(b) - event.getY(a))
            val ratio = span / rulerStartSpan
            if (!rulerStart.resizable && ratio < RULER_CLOSE_RATIO) {
                // Pinched in: put the ruler away.
                rulerClosed = true
                rulerWorking = rulerWorking.copy(on = false)
                rulerLayer.turning = null
                applyRuler()
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                return
            }
            val (angle, snapped) = snapRotation(rulerStart.angle + Math.toDegrees((vec - rulerStartVec).toDouble()).toFloat())
            if (snapped && !rulerSnappedAngle) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            rulerSnappedAngle = snapped
            val midX = (event.getX(a) + event.getX(b)) / 2
            val midY = (event.getY(a) + event.getY(b)) / 2
            var next = rulerStart.copy(
                angle = angle,
                fx = rulerStart.fx + (midX - rulerStartMidX) / width,
                fy = rulerStart.fy + (midY - rulerStartMidY) / height,
            )
            if (rulerStart.resizable) next = clampSize(next, sizeDp(rulerStart) * ratio)
            rulerWorking = next
            rulerLayer.turning = "${normalizeDeg(angle).roundToInt() % 360}°"
            onRulerTurning(rulerWorking.angle)
        } else {
            val x = event.getX(a)
            val y = event.getY(a)
            rulerWorking = rulerWorking.copy(fx = rulerWorking.fx + (x - rulerLastX) / width, fy = rulerWorking.fy + (y - rulerLastY) / height)
            rulerLastX = x
            rulerLastY = y
        }
        rulerWorking = rulerWorking.copy(fx = rulerWorking.fx.coerceIn(0f, 1f), fy = rulerWorking.fy.coerceIn(0f, 1f))
        applyRuler()
    }

    private fun applyRuler() {
        rulerLayer.shape = if (rulerWorking.on && width > 0) RulerShape(rulerWorking, width, height, density) else null
    }

    private fun endRulerGesture() {
        if (!rulerGesture) return
        rulerGesture = false
        rulerLayer.turning = null
        ruler = rulerWorking
        rulerLayer.invalidate()
        onRulerChanged(rulerWorking)
    }

    // ---- Tables (table tool) ---------------------------------------------------------------------

    /** The table picked with the table tool (region key + element id), and the cells picked in it (null = whole table). */
    private var tableKey: String? = null
    private var tableId: String? = null
    private var tableCells: CellRange? = null
    /** The table being moved or resized (drawn instead of the saved one until the finger lifts). */
    private var tablePreview: TableElement? = null
        set(value) {
            if (value == null || field == null) layeredHiddenVersion++
            if (value == null) liftedInk = emptyList()
            else if (field == null) liftedInk = tableKey?.let { cellInk(it, value).filter { ink -> canCarryCellInk(ink.stroke, value) } }.orEmpty()
            liftedStrokes.clear()
            liftedInk.mapTo(liftedStrokes) { it.stroke }
            field = value
        }

    // ---- Handwriting in table cells (CellInk) ---

    private class CellStroke(val region: RegionAccess, val stroke: Stroke, val anchor: CellAnchor)

    /** Ink of the table being moved or resized: drawn with it, not with the page. */
    private var liftedInk: List<CellStroke> = emptyList()
    private val liftedStrokes: MutableSet<Stroke> = Collections.newSetFromMap(IdentityHashMap())

    private fun sameLayer(stroke: Stroke, table: TableElement) = layerPolicy.notesOnly || layerPolicy.resolve(InkMarks.layerOf(stroke)) == layerPolicy.resolve(table.layerId)
    private fun canCarryCellInk(stroke: Stroke, table: TableElement) =
        layerPolicy.canCarryCellInk(table.layerId, InkMarks.layerOf(stroke), InkMarks.isLocked(stroke))

    /**
     * The ink that belongs to the cells of [table] in region [key]. On the canvas a stroke can lie in another tile than its table.
     * Only ink on the table's own layer: a table never changes what's on another layer, which may be hidden or locked.
     */
    private fun cellInk(key: String, table: TableElement): List<CellStroke> {
        val keys = if (regionWidth(key) != null) listOf(key) else allRegionKeys()
        return keys.mapNotNull { region(it, create = false) }.flatMap { r ->
            r.strokes.mapNotNull { s -> InkMarks.cellOf(s)?.takeIf { it.tableId == table.id && sameLayer(s, table) }?.let { CellStroke(r, s, it) } }
        }
    }

    /** The cell [stroke] (in the coordinates of [home], on the page or not yet) was written in, or null. [near] = any cell under its middle will do. */
    private fun tableCellFor(stroke: Stroke, home: RegionAccess, near: Boolean = false): CellAnchor? {
        val b = stroke.shape.computeBoundingBox() ?: return null
        val point = StrokeInput()
        return tableCellAt(stroke.inputs.size, home, InkMarks.layerOf(stroke), LinkBox(b.xMin, b.yMin, b.xMax, b.yMax), near) { i -> stroke.inputs.populate(i, point); point.x to point.y }
    }

    /** The same for a line of [size] points on [layer], [at] each of them; [area] = the box around them, if known. */
    private fun tableCellAt(size: Int, home: RegionAccess, layer: String?, area: LinkBox? = null, near: Boolean = false, at: (Int) -> Pair<Float, Float>): CellAnchor? {
        val step = maxOf(1, size / 48)
        val some = (0 until size step step).map(at)
        if (some.isEmpty()) return null
        val b = area ?: LinkBox(some.minOf { it.first }, some.minOf { it.second }, some.maxOf { it.first }, some.maxOf { it.second })
        val regions = if (regionWidth(home.key) != null) listOf(home)
            else regionsIn(b.left + home.originX, b.top + home.originY, b.right + home.originX, b.bottom + home.originY)
        if (regions.none { r -> r.elements.any { it is TableElement } }) return null
        for (region in regions) {
            val dx = home.originX - region.originX
            val dy = home.originY - region.originY
            val xs = FloatArray(some.size) { some[it].first + dx }
            val ys = FloatArray(some.size) { some[it].second + dy }
            for (t in region.elements.asReversed()) {
                if (t !is TableElement || layerPolicy.resolve(t.layerId) != layerPolicy.resolve(layer)) continue
                val cell = CellInk.cellFor(t, xs, ys)
                    ?: (if (near) CellInk.toTable(t, (b.left + b.right) / 2 + dx, (b.top + b.bottom) / 2 + dy).let { (x, y) -> Tables.cellAt(t, x, y) } else null)
                    ?: continue
                val fresh = CellInk.anchor(t, cell.first, cell.second)
                return cellInk(region.key, t).firstOrNull { it.anchor.row == fresh.row && it.anchor.column == fresh.column }?.anchor ?: fresh
            }
        }
        return null
    }

    /** Ink of a cell that was moved or pasted without its table belongs to the cell it's in now, if any. */
    private fun settle(stroke: Stroke, region: RegionAccess) {
        val was = InkMarks.cellOf(stroke) ?: return
        val now = tableCellFor(stroke, region)
        if (now == null || now.tableId != was.tableId || now.row != was.row || now.column != was.column) InkMarks.setCell(stroke, now)
    }

    /** Locked writing whose table or cell goes away: it stays where it is on the page, on its own. */
    private fun loosened(stroke: Stroke): Stroke = InkMarks.copyOf(stroke).also { InkMarks.setCell(it, null) }

    private fun matrixOf(move: InkMove) = Matrix().apply {
        setScale(move.scale, move.scale)
        postRotate(move.degrees)
        postTranslate(move.dx, move.dy)
    }

    /** A table changed from [old] to [new] (null = deleted): its cells' ink goes along, as part of [changes]. Locked ink is never deleted. */
    private fun followTable(key: String, old: TableElement, new: TableElement?, changes: ChangeSet) {
        if (new != null && CellInk.sameLayout(old, new)) return
        val table = region(key, create = false) ?: return
        for (ink in cellInk(key, old)) {
            val i = ink.region.strokes.indexOf(ink.stroke)
            if (i < 0 || !isLayerWritable(ink.stroke)) continue
            if (new == null || CellInk.gone(old, new, ink.anchor)) {
                changes.remove(ink.region.key, ink.stroke)
                if (InkMarks.isLocked(ink.stroke)) {
                    val free = loosened(ink.stroke)
                    ink.region.strokes[i] = free
                    changes.add(ink.region.key, free)
                } else ink.region.strokes.removeAt(i)
                continue
            }
            // Locked handwriting stays at its original position even if its row or table moves.
            if (!canCarryCellInk(ink.stroke, old)) continue
            val move = CellInk.move(old, new, ink.anchor)
            if (move.isNone) continue
            val dx = ink.region.originX - table.originX
            val dy = ink.region.originY - table.originY
            val moved = SelectionMath.transformed(ink.stroke, dx, dy, matrixOf(move), move.scale, dx, dy) ?: continue
            ink.region.strokes[i] = moved
            changes.remove(ink.region.key, ink.stroke)
            changes.add(ink.region.key, moved)
        }
    }

    /** Ink of selected tables that isn't selected itself (filtered out, or outside the loop): it goes where its table goes. */
    private fun ridersOf(items: List<Selected>, automaticEdit: Boolean = false): List<Selected> {
        val tables = items.filter { it.element is TableElement }
        if (tables.isEmpty()) return emptyList()
        val picked: MutableSet<Stroke> = Collections.newSetFromMap(IdentityHashMap())
        items.forEach { item -> item.stroke?.let { picked += it } }
        return tables.flatMap { item ->
            val table = item.element as TableElement
            cellInk(item.key, table).filter { ink ->
                // Copy/screenshot can read visible locked handwriting; automatic edits cannot change it.
                !automaticEdit || canCarryCellInk(ink.stroke, table)
            }
        }.filter { it.stroke !in picked }.map { Selected(it.region.key, stroke = it.stroke) }
    }

    /** What [copy] (duplicated, pasted or sent ink) belongs to: the copy of its link and table, or the cell it landed in. It isn't locked unless [keepLock] (a whole page). [ids] = old → new object ids. */
    protected fun adopt(copy: Stroke, ids: Map<String, String>, region: RegionAccess?, keepLock: Boolean = false) {
        if (!keepLock) InkMarks.setLocked(copy, false)
        InkMarks.linkOf(copy)?.let { InkMarks.setLink(copy, ids[it]) }
        val cell = InkMarks.cellOf(copy) ?: return
        val table = ids[cell.tableId]
        if (table != null) InkMarks.setCell(copy, cell.copy(tableId = table)) else if (region != null) settle(copy, region) else InkMarks.setCell(copy, null)
    }

    /** Some selected ink moves with a table. */
    fun selectionInCells() = selection.any { item -> item.stroke?.let(InkMarks::cellOf) != null }

    /** Some selected ink lies on a table but doesn't belong to it. */
    fun selectionOnTable() = selection.any { item ->
        val s = item.stroke ?: return@any false
        InkMarks.cellOf(s) == null && region(item.key, create = false)?.let { tableCellFor(s, it, near = true) } != null
    }

    /** The selected ink stays where it is when its table moves. One undo step. */
    fun detachSelectionFromTables() = changeCells { _, _ -> null }

    /** The selected ink belongs to the table cells it lies in, and moves with them. One undo step. */
    fun attachSelectionToCells() = changeCells { s, region -> InkMarks.cellOf(s) ?: tableCellFor(s, region, near = true) }

    private fun changeCells(cellOf: (Stroke, RegionAccess) -> CellAnchor?) {
        val changes = ChangeSet()
        val result = selection.map { item ->
            val s = item.stroke?.takeIf { isWritable(item) } ?: return@map item
            val region = region(item.key, create = false) ?: return@map item
            val cell = cellOf(s, region)
            val i = region.strokes.indexOf(s)
            if (i < 0 || cell == InkMarks.cellOf(s)) return@map item
            val copy = InkMarks.copyOf(s).also { InkMarks.setCell(it, cell) }
            region.strokes[i] = copy
            changes.remove(item.key, s)
            changes.add(item.key, copy)
            Selected(item.key, stroke = copy)
        }
        changes.commit()
        setSelection(result)
    }

    /** The lifted ink where the table being dragged takes it. */
    private fun drawLiftedInk(canvas: Canvas, key: String, saved: TableElement, now: TableElement) {
        if (liftedInk.isEmpty()) return
        val table = region(key, create = false) ?: return
        val night = showsNight(now.cx + table.originX, now.cy + table.originY)
        InkOrder.draw(canvas, liftedInk.map { it.stroke }, looksDark(now.cx + table.originX, now.cy + table.originY)) { stroke ->
            val ink = liftedInk.first { it.stroke === stroke }
            if (CellInk.gone(saved, now, ink.anchor)) return@draw
            val m = matrixOf(CellInk.move(saved, now, ink.anchor))
            m.preTranslate(ink.region.originX - table.originX, ink.region.originY - table.originY)
            m.postTranslate(table.originX, table.originY)
            m.postConcat(docToScreen)
            val save = canvas.save()
            canvas.concat(m)
            renderer.draw(canvas, if (night) NightMode.ink(stroke) else stroke, m)
            canvas.restoreToCount(save)
        }
    }

    /** The table selection or its cells changed (or went away). */
    var onTableSelectionChanged: () -> Unit = {}
    /** A tap on a cell of the selected table: type in it. */
    var onTableCellTap: (regionKey: String, table: TableElement, row: Int, col: Int) -> Unit = { _, _, _, _ -> }
    /** The table tool tapped (width null) or dragged a box on the page, away from tables (document points). */
    var onTableCreate: (left: Float, top: Float, width: Float?, height: Float?) -> Unit = { _, _, _, _ -> }
    /** The round + at the table's corner was tapped. */
    var onTablePlus: () -> Unit = {}

    private enum class TableAction { NONE, CREATE, TAP, CELLS, MOVE, RESIZE, COLUMN, ROW, PICK_COLUMNS, PICK_ROWS, PLUS }

    /** How the picked cells were picked: one by one, or by the bars along the top and the left. */
    enum class TablePart { CELLS, COLUMNS, ROWS }
    var tablePart = TablePart.CELLS
        private set
    /** The column or row whose far edge is being dragged, and the cells its strip picks when it's only tapped. */
    private var tableEdge = 0
    private var tableStripCells: CellRange? = null
    private var tableAction = TableAction.NONE
    private var tableDownX = 0f
    private var tableDownY = 0f
    private var tableDragX = 0f
    private var tableDragY = 0f
    private var tableCorner = 0
    private var tableTapCell: Pair<Int, Int>? = null
    private var tableStartElement: TableElement? = null

    fun selectedTable(): Pair<String, TableElement>? {
        val key = tableKey ?: return null
        val t = region(key, create = false)?.elements?.firstOrNull { it.id == tableId } as? TableElement ?: return null
        if (!isLayerWritable(t)) return null
        return key to t
    }

    /** The picked cells; joined ones are in it as a whole. */
    fun tableCellRange(): CellRange? = tableCells?.let { cells -> selectedTable()?.let { (_, t) -> Tables.whole(t, cells) } }

    /** Adds a new table (document coordinates) and selects it. One undo step. */
    fun addTable(table: TableElement) {
        val layer = activeLayerId ?: return
        val to = regionForNewStroke(table.cx, table.cy) ?: return
        val placed = table.placed(table.cx - to.originX, table.cy - to.originY, table.width, table.height, table.rotation).withLayer(layer)
        to.elements.add(placed)
        ChangeSet().apply { addElement(to.key, placed) }.commit()
        selectTable(to.key, placed.id)
    }

    /** The one table selected with the lasso, if that's all that's selected. */
    fun selectionTable(): Pair<String, TableElement>? {
        val only = selection.singleOrNull() ?: return null
        val t = only.element as? TableElement ?: return null
        return only.key to t
    }

    /** The one shape selected with the lasso, if that's all that's selected. */
    fun selectionShape(): Pair<String, ShapeElement>? = selection.singleOrNull()?.let { only -> (only.element as? ShapeElement)?.let { only.key to it } }

    /** Outer border of tables selected with the lasso. */
    fun setSelectionOuterBorder(width: Float) = restyle(stroke = { it }, element = { e -> if (e is TableElement) e.copy(outerBorderWidth = width) else e })

    fun selectTable(regionKey: String, id: String, cells: CellRange? = null) {
        val table = region(regionKey, create = false)?.elements?.firstOrNull { it.id == id } ?: return
        if (!isLayerWritable(table)) return
        clearSelection()
        endShapeEdit()
        tableKey = regionKey
        tableId = id
        tableCells = cells
        tablePart = TablePart.CELLS
        onTableSelectionChanged()
        redraw()
    }

    fun clearTableSelection() {
        if (tableKey == null) return
        tableKey = null
        tableId = null
        tableCells = null
        tablePreview = null
        onTableSelectionChanged()
        redraw()
    }

    /** Back to the whole table (drops the picked cells). */
    fun selectWholeTable() {
        tableCells = null
        onTableSelectionChanged()
        redraw()
    }

    /** Changes the selected table as one undo step ([change] returns null = delete it). */
    fun updateSelectedTable(change: (TableElement) -> TableElement?) {
        val (key, t) = selectedTable() ?: return
        updateTable(key, t.id, change)
    }

    /** Changes a table by id (selected or not) as one undo step. */
    fun updateTable(regionKey: String, id: String, change: (TableElement) -> TableElement?) =
        updateTableInternal(regionKey, id, typing = false, change = change)

    /** A locked table can still be typed in: this path changes only cell text and its fitted rows. */
    fun updateTableCellText(regionKey: String, id: String, row: Int, col: Int, text: String) {
        updateTableInternal(regionKey, id, typing = true) { t ->
            if (row !in 0 until t.rows || col !in 0 until t.cols || t.cell(row, col).text == text) t
            else Tables.fitRows(Tables.updateCells(t, CellRange(row, col, row, col)) { it.copy(text = text) })
        }
    }

    private fun updateTableInternal(regionKey: String, id: String, typing: Boolean, change: (TableElement) -> TableElement?) {
        val t = region(regionKey, create = false)?.elements?.firstOrNull { it.id == id } as? TableElement ?: return
        if (!isLayerWritable(t) || t.locked && !typing) return
        val next = change(t)
        if (next == t) return
        replaceObjectInternal(regionKey, t, next, typingInLockedTable = typing)
        if (id != tableId) { redraw(); return }
        if (next == null) { clearTableSelection(); return }
        tableCells = tableCells?.let { r ->
            CellRange(r.r0.coerceAtMost(next.rows - 1), r.c0.coerceAtMost(next.cols - 1), r.r1.coerceAtMost(next.rows - 1), r.c1.coerceAtMost(next.cols - 1))
        }
        onTableSelectionChanged()
        redraw()
    }

    /** Table coordinates → screen. */
    private fun tableMatrix(key: String, t: TableElement): Matrix? {
        val (ox, oy) = regionOrigin(key) ?: return null
        return Matrix().apply {
            setRotate(t.rotation)
            postTranslate(t.cx + ox, t.cy + oy)
            postConcat(docToScreen)
        }
    }

    private val tablePt = FloatArray(2)

    /** A screen point in the selected table's coordinates (or the preview's while moving). */
    private fun screenToTable(x: Float, y: Float): FloatArray? {
        val (key, saved) = selectedTable() ?: return null
        val t = tablePreview ?: saved
        val inv = Matrix().also { tableMatrix(key, t)?.invert(it) ?: return null }
        tablePt[0] = x; tablePt[1] = y
        inv.mapPoints(tablePt)
        return tablePt
    }

    private fun tableCellAtScreen(x: Float, y: Float): Pair<Int, Int>? {
        val (_, t) = selectedTable() ?: return null
        val p = screenToTable(x, y) ?: return null
        return Tables.cellAt(t, p[0], p[1])
    }

    /** The selected table's bounds on screen (for placing its bar), or null. */
    fun tableScreenRect(): RectF? {
        val (key, saved) = selectedTable() ?: return null
        val t = tablePreview ?: saved
        val m = tableMatrix(key, t) ?: return null
        return RectF(-t.width / 2, -t.height / 2, t.width / 2, t.height / 2).also { m.mapRect(it) }
    }

    /** Where the round + is on screen. */
    fun tablePlusScreen(): FloatArray? {
        val (key, t) = selectedTable() ?: return null
        val m = tableMatrix(key, t) ?: return null
        val off = TABLE_BUTTON_OFFSET_DP * density / scale
        return floatArrayOf(t.width / 2 + off, t.height / 2 + off).also { m.mapPoints(it) }
    }

    /** A cell's top-left on screen, its size in px and the table's rotation (for the typing field). */
    fun tableCellScreen(row: Int, col: Int): FloatArray? {
        val (key, t) = selectedTable() ?: return null
        val m = tableMatrix(key, t) ?: return null
        val r = Tables.rangeRect(t, Tables.span(t, row, col), RectF())
        val p = floatArrayOf(r.left, r.top).also { m.mapPoints(it) }
        return floatArrayOf(p[0], p[1], r.width() * scale, r.height() * scale, t.rotation)
    }

    /** What a touch on the frame of the selected table takes hold of. [index] = the corner, or the column or row before the edge. */
    private class TableGrip(val action: TableAction, val index: Int = 0, val cells: CellRange? = null)

    /** The part of the selected table's frame at a point of the screen, or null: beside it, or on its cells. */
    private fun tableGrip(x: Float, y: Float): TableGrip? {
        val (_, t) = selectedTable() ?: return null
        if (t.locked) return null // its cells can only be typed in
        val p = screenToTable(x, y) ?: return null
        val lx = p[0]; val ly = p[1]
        val u = density / scale // one dp in table units
        val off = TABLE_BUTTON_OFFSET_DP * u
        val w2 = t.width / 2
        val h2 = t.height / 2
        fun near(ax: Float, ay: Float, dp: Float = 22f) = hypot(lx - ax, ly - ay) <= dp * u
        if (near(-w2 - off, -h2 - off)) return TableGrip(TableAction.MOVE)
        val strip = TABLE_STRIP_DP * u
        val cs = Tables.colEdges(t)
        val rs = Tables.rowEdges(t)
        val picked = tableCellRange()
        if (picked == null) {
            if (near(w2 + off, h2 + off)) return TableGrip(TableAction.PLUS)
            tableCorners(t).forEachIndexed { i, (cx, cy) -> if (near(cx, cy)) return TableGrip(TableAction.RESIZE, i) }
        } else if (tablePart == TablePart.COLUMNS) {
            // The dots at both ends of the picked columns.
            for (i in listOf(picked.right + 1, picked.left)) if (i > 0 && near(cs[i], -h2 - strip / 2, 14f)) return TableGrip(TableAction.COLUMN, i - 1, picked)
        } else if (tablePart == TablePart.ROWS) {
            for (i in listOf(picked.bottom + 1, picked.top)) if (i > 0 && near(-w2 - strip / 2, rs[i], 14f)) return TableGrip(TableAction.ROW, i - 1, picked)
        }
        if (ly in (-h2 - strip - 6 * u)..(-h2) && lx in -w2..w2) {
            val c = Tables.cellAt(t, lx, -h2 + 0.01f)?.second ?: return null
            val column = CellRange(0, c, t.rows - 1, c)
            return edgeAt(cs, lx, u)?.let { TableGrip(TableAction.COLUMN, it, column) } ?: TableGrip(TableAction.PICK_COLUMNS, c, column)
        }
        if (lx in (-w2 - strip - 6 * u)..(-w2) && ly in -h2..h2) {
            val r = Tables.cellAt(t, -w2 + 0.01f, ly)?.first ?: return null
            val row = CellRange(r, 0, r, t.cols - 1)
            return edgeAt(rs, ly, u)?.let { TableGrip(TableAction.ROW, it, row) } ?: TableGrip(TableAction.PICK_ROWS, r, row)
        }
        return null
    }

    private fun tableCorners(t: TableElement) = (t.width / 2 to t.height / 2).let { (w, h) -> listOf(-w to -h, w to -h, w to h, -w to h) }

    /** The column or row whose far edge is at [at] on a strip, or null. */
    private fun edgeAt(edges: FloatArray, at: Float, dp: Float): Int? {
        val i = (1 until edges.size).minByOrNull { abs(edges[it] - at) } ?: return null
        // Never more than a third of a narrow column: its middle still picks it.
        return if (abs(edges[i] - at) > minOf(9 * dp, (edges[i] - edges[i - 1]) / 3)) null else i - 1
    }

    /** Whether a finger that otherwise scrolls takes hold of the selected table's frame here. */
    private fun fingerOnTableFrame(event: MotionEvent, index: Int) = tool == Tool.TABLE && !notesHidden && !penElsewhere() &&
        event.getTouchMajor(index) <= PALM_DP * density && tableGrip(event.getX(index), event.getY(index)) != null

    private fun pickCells(cells: CellRange?, part: TablePart = TablePart.CELLS) {
        tableCells = cells
        tablePart = part
        onTableSelectionChanged()
        redraw()
    }

    private fun startTable(event: MotionEvent, index: Int, stylus: Boolean) {
        activePointerId = event.getPointerId(index)
        activeIsStylus = stylus
        mode = Mode.TABLE
        val x = event.getX(index)
        val y = event.getY(index)
        tableDownX = x; tableDownY = y; tableDragX = x; tableDragY = y
        aim = null
        aimed = null
        val grip = tableGrip(x, y)
        // The + adds and removes rows and columns: what's being typed belongs to the cell as it's numbered now.
        if (grip?.action == TableAction.PLUS && typingInTable) { typingInTable = false; onTableTypingDone() }
        val sel = selectedTable()
        if (sel != null && grip != null) {
            tableAction = grip.action
            tableStartElement = sel.second
            tableStripCells = grip.cells
            when (grip.action) {
                TableAction.RESIZE -> tableCorner = grip.index
                TableAction.COLUMN, TableAction.ROW -> tableEdge = grip.index
                TableAction.PICK_COLUMNS -> pickCells(grip.cells, TablePart.COLUMNS)
                TableAction.PICK_ROWS -> pickCells(grip.cells, TablePart.ROWS)
                else -> Unit
            }
            if (grip.action == TableAction.MOVE || grip.action == TableAction.RESIZE) regionOrigin(sel.first)?.let { (ox, oy) -> aim = Aim(snapTargets(ox, oy, setOf(sel.second.id))) }
            return
        }
        val cell = if (tableOnTop(x, y)) tableCellAtScreen(x, y) else null
        if (cell != null) {
            tableAction = TableAction.TAP
            tableTapCell = cell
            postDelayed(tableLongPress, ViewConfiguration.getLongPressTimeout().toLong())
            return
        }
        // Dragging draws a new table, also over another one; a tap picks a table, puts it down or places a new one.
        tableAction = TableAction.CREATE
    }

    /** No other table covers the selected one here. */
    private fun tableOnTop(x: Float, y: Float) = elementAt<TableElement>(toDocX(x), toDocY(y)).let { it == null || it.second.id == tableId }

    /** A tap on a cell of the selected table picks it; one on the picked cell, or while typing, types in it. */
    private fun tapCell(r: Int, c: Int) {
        val (key, t) = selectedTable() ?: return
        val (row, col) = Tables.head(t, r, c)
        if (t.locked || typingInTable || tableCellRange() == Tables.span(t, row, col)) {
            pickCells(null)
            onTableCellTap(key, t, row, col)
        } else pickCells(CellRange(row, col, row, col))
    }

    /** Types in the picked cell (the first one, if there are several). */
    fun typeInPickedCell() {
        val (key, t) = selectedTable() ?: return
        val range = tableCellRange() ?: return
        val (row, col) = Tables.head(t, range.top, range.left)
        pickCells(null)
        onTableCellTap(key, t, row, col)
    }

    /** The editor has a cell of the selected table open for typing. */
    var typingInTable = false
    /** Saves what's being typed in a cell and ends typing. */
    var onTableTypingDone: () -> Unit = {}

    /** A finger tap with the table tool: like the pen's tap, but fingers never draw a new table. */
    private fun tableFingerTap(x: Float, y: Float): Boolean {
        val cell = if (selectedTable() != null && tableOnTop(x, y)) tableCellAtScreen(x, y) else null
        if (cell != null) { tapCell(cell.first, cell.second); return true }
        return tapBesideTable(x, y)
    }

    /** Picks the table at a point, or puts the selected one down. False if there was neither. */
    private fun tapBesideTable(x: Float, y: Float): Boolean {
        val hit = elementAt<TableElement>(toDocX(x), toDocY(y))
        when {
            hit != null -> selectTable(hit.first, hit.second.id)
            selectedTable() != null -> clearTableSelection()
            else -> return false
        }
        return true
    }

    // Live changes from sliders (border width, text size): shown at once, one undo step at the end.
    private var tablePreviewBase: TableElement? = null

    /** Shows the selected table changed by [change] (applied to how it was when the slide began). */
    fun previewSelectedTable(change: (TableElement) -> TableElement) {
        val base = tablePreviewBase ?: selectedTable()?.second ?: return
        if (base.locked || !isLayerWritable(base)) return
        tablePreviewBase = base
        tablePreview = change(base)
        redraw()
        onTableSelectionChanged()
    }

    /** Ends a slide: keeps the change as one undo step ([commit]) or drops it. */
    fun endTablePreview(commit: Boolean) {
        val base = tablePreviewBase ?: return
        val preview = tablePreview
        tablePreviewBase = null
        tablePreview = null
        val key = tableKey
        if (commit && preview != null && key != null && preview != base) updateTable(key, base.id) { preview } else redraw()
    }

    private val tableLongPress = Runnable {
        if (mode != Mode.TABLE || tableAction != TableAction.TAP) return@Runnable
        val (r, c) = tableTapCell ?: return@Runnable
        if (selectedTable()?.second?.locked == true) return@Runnable
        tableAction = TableAction.CELLS
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        pickCells(CellRange(r, c, r, c))
    }

    private fun moveTable(event: MotionEvent) {
        val i = event.findPointerIndex(activePointerId)
        if (i < 0) return
        val x = event.getX(i)
        val y = event.getY(i)
        tableDragX = x; tableDragY = y
        val dragged = tablePreview != null || hypot(x - tableDownX, y - tableDownY) > ViewConfiguration.get(context).scaledTouchSlop
        when (tableAction) {
            TableAction.CREATE -> { if (dragged) clearTableSelection(); redraw() }
            TableAction.TAP -> if (dragged) {
                // Dragging over cells picks them; the round button moves the table.
                removeCallbacks(tableLongPress)
                if (selectedTable()?.second?.locked == true) { tableAction = TableAction.NONE; return }
                val (r, c) = tableTapCell ?: return
                tableAction = TableAction.CELLS
                pickCells(CellRange(r, c, r, c))
                moveTable(event)
            }
            TableAction.PICK_COLUMNS, TableAction.PICK_ROWS -> {
                val (r, c) = clampedCell(x, y) ?: return
                val cur = tableCells ?: return
                val next = if (tableAction == TableAction.PICK_COLUMNS) cur.copy(c1 = c) else cur.copy(r1 = r)
                if (next != cur) pickCells(next, tablePart)
            }
            TableAction.PLUS -> {
                val t = tableStartElement ?: return
                if (!dragged) return
                val a = Math.toRadians(t.rotation.toDouble())
                val dx = (x - tableDownX) / scale
                val dy = (y - tableDownY) / scale
                val cols = Tables.countAt(Tables.colEdges(t), t.width / 2 + (cos(a) * dx + sin(a) * dy).toFloat())
                val rows = Tables.countAt(Tables.rowEdges(t), t.height / 2 + (cos(a) * dy - sin(a) * dx).toFloat())
                val now = tablePreview
                // Always from the table as it was: dragging back brings back what was in it.
                if (now == null || now.rows != rows || now.cols != cols) tablePreview = Tables.grown(t, rows, cols)
                redraw() // the + follows the pen, also between two steps
            }
            TableAction.CELLS -> {
                val (r, c) = tableCellAtScreen(x, y) ?: clampedCell(x, y) ?: return
                val cur = tableCells ?: return
                if (cur.r1 != r || cur.c1 != c) { tableCells = cur.copy(r1 = r, c1 = c); onTableSelectionChanged(); redraw() }
            }
            TableAction.MOVE -> {
                val t = tableStartElement ?: return
                if (!dragged) return
                val dx = (x - tableDownX) / scale
                val dy = (y - tableDownY) / scale
                val b = ElementGeometry.bounds(t, 0f, 0f, RectF())
                val to = aim?.move(SnapEngine.ofBox(b.left, b.top, b.right, b.bottom), dx, dy, SnapEngine.TOLERANCE_DP * density / scale)
                aimed = to
                tablePreview = t.copy(cx = t.cx + (to?.x ?: dx), cy = t.cy + (to?.y ?: dy))
                redraw()
            }
            TableAction.RESIZE -> {
                val t = tableStartElement ?: return
                if (!dragged) return
                val key = tableKey ?: return
                // The corner goes as far as the pen did.
                val (cx, cy) = tableCorners(t)[tableCorner]
                val p = floatArrayOf(cx, cy).also { tableMatrix(key, t)?.mapPoints(it) ?: return }
                var toX = p[0] + x - tableDownX
                var toY = p[1] + y - tableDownY
                val origin = regionOrigin(key)
                if (origin != null && t.rotation % 90f == 0f) {
                    val (ox, oy) = origin
                    aimed = aim?.point(toDocX(toX) - ox, toDocY(toY) - oy, SnapEngine.TOLERANCE_DP * density / scale)
                    aimed?.let { toX = screenX(it.x + ox); toY = screenY(it.y + oy) }
                }
                tablePreview = resizedTable(t, toX, toY)
                redraw()
            }
            TableAction.COLUMN, TableAction.ROW -> {
                val t = tableStartElement ?: return
                if (!dragged) return
                val a = Math.toRadians(t.rotation.toDouble())
                val dx = (x - tableDownX) / scale
                val dy = (y - tableDownY) / scale
                tablePreview = if (tableAction == TableAction.COLUMN) {
                    Tables.resizeColumn(t, tableEdge, t.colWidths[tableEdge] * t.width + (cos(a) * dx + sin(a) * dy).toFloat())
                } else Tables.resizeRow(t, tableEdge, t.rowHeights[tableEdge] * t.height + (cos(a) * dy - sin(a) * dx).toFloat())
                redraw()
            }
            TableAction.NONE -> Unit
        }
    }

    /** The cell nearest a point outside the table (while dragging a cell range past its edge). */
    private fun clampedCell(x: Float, y: Float): Pair<Int, Int>? {
        val (_, t) = selectedTable() ?: return null
        val p = screenToTable(x, y) ?: return null
        return Tables.cellAt(t, p[0].coerceIn(-t.width / 2, t.width / 2), p[1].coerceIn(-t.height / 2, t.height / 2))
    }

    /** [t] resized by dragging corner [tableCorner] to a screen point; the opposite corner stays. */
    private fun resizedTable(t: TableElement, x: Float, y: Float): TableElement {
        val key = tableKey ?: return t
        val inv = Matrix().also { tableMatrix(key, t)?.invert(it) }
        val p = floatArrayOf(x, y).also { inv.mapPoints(it) }
        val w2 = t.width / 2
        val h2 = t.height / 2
        // Opposite corner (fixed) in table coordinates.
        val fx = if (tableCorner == 0 || tableCorner == 3) w2 else -w2
        val fy = if (tableCorner == 0 || tableCorner == 1) h2 else -h2
        val minW = Tables.MIN_SIZE * t.cols
        val minH = Tables.MIN_SIZE * t.rows
        val nw = maxOf(minW, kotlin.math.abs(p[0] - fx))
        val nh = maxOf(minH, kotlin.math.abs(p[1] - fy))
        val ncx = fx + (if (fx > 0) -nw / 2 else nw / 2)
        val ncy = fy + (if (fy > 0) -nh / 2 else nh / 2)
        // Centre shift, turned back into the page's coordinates.
        val a = Math.toRadians(t.rotation.toDouble())
        val dx = ncx * kotlin.math.cos(a).toFloat() - ncy * kotlin.math.sin(a).toFloat()
        val dy = ncx * kotlin.math.sin(a).toFloat() + ncy * kotlin.math.cos(a).toFloat()
        return t.resized(t.cx + dx, t.cy + dy, nw, nh)
    }

    private fun endTable(commit: Boolean) {
        removeCallbacks(tableLongPress)
        val action = tableAction
        tableAction = TableAction.NONE
        val preview = tablePreview
        tablePreview = null
        aim = null
        aimed = null
        if (!commit) { redraw(); return }
        when (action) {
            TableAction.CREATE -> {
                val slop = ViewConfiguration.get(context).scaledTouchSlop
                if (hypot(tableDragX - tableDownX, tableDragY - tableDownY) > slop) {
                    val left = toDocX(minOf(tableDownX, tableDragX))
                    val top = toDocY(minOf(tableDownY, tableDragY))
                    onTableCreate(left, top, kotlin.math.abs(tableDragX - tableDownX) / scale, kotlin.math.abs(tableDragY - tableDownY) / scale)
                } else if (!tapBesideTable(tableDownX, tableDownY)) {
                    onTableCreate(toDocX(tableDownX), toDocY(tableDownY), null, null)
                }
            }
            TableAction.TAP -> tableTapCell?.let { (r, c) -> tapCell(r, c) }
            TableAction.MOVE, TableAction.RESIZE, TableAction.COLUMN, TableAction.ROW, TableAction.PLUS -> {
                val (key, t) = selectedTable() ?: return
                // Only a tap: the edge picks its column or row, the move button the whole table; a corner counts as the cell under it.
                if (preview == null) when (action) {
                    TableAction.COLUMN -> pickCells(tableStripCells, TablePart.COLUMNS)
                    TableAction.ROW -> pickCells(tableStripCells, TablePart.ROWS)
                    TableAction.MOVE -> pickCells(null)
                    TableAction.PLUS -> onTablePlus()
                    else -> tableCellAtScreen(tableDownX, tableDownY)?.let { (r, c) -> tapCell(r, c) }
                }
                if (preview != null && preview != t) {
                    replaceObject(key, t, preview)
                    onTableSelectionChanged()
                }
            }
            else -> Unit
        }
        redraw()
    }

    private val tableFrame = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFF2F9BFF.toInt() }
    private val tableFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tableHandle = Paint(Paint.ANTI_ALIAS_FLAG)

    /** The selected table's frame, column/row strips, picked cells, handles, and the move and + buttons. */
    private fun drawTableOverlay(canvas: Canvas) {
        if (tool != Tool.TABLE) return
        if (tableAction == TableAction.CREATE && hypot(tableDragX - tableDownX, tableDragY - tableDownY) > ViewConfiguration.get(context).scaledTouchSlop) {
            canvas.drawRect(minOf(tableDownX, tableDragX), minOf(tableDownY, tableDragY), maxOf(tableDownX, tableDragX), maxOf(tableDownY, tableDragY), previewBox)
        }
        val (key, saved) = selectedTable() ?: return
        val t = tablePreview ?: saved
        val m = tableMatrix(key, t) ?: return
        if (tablePreview != null) {
            canvas.save()
            canvas.concat(m)
            NightMode.drawElements(canvas, listOf(t.placed(0f, 0f, t.width, t.height, 0f)), showsNight(t.cx, t.cy), nightInvertsPictures) { ElementPainter.draw(canvas, it, assets) }
            canvas.restore()
            drawLiftedInk(canvas, key, saved, t)
        }
        canvas.save()
        canvas.concat(m)
        val u = density / scale
        val w2 = t.width / 2
        val h2 = t.height / 2
        if (t.locked) {
            tableFrame.strokeWidth = 2 * u
            canvas.drawRect(-w2, -h2, w2, h2, tableFrame)
            canvas.restore()
            return
        }
        val strip = TABLE_STRIP_DP * u
        // The bars are blue for what's picked, and grey beside it.
        val picked = tableCellRange()
        val cs = Tables.colEdges(t)
        val rs = Tables.rowEdges(t)
        tableFill.color = if (picked == null) TABLE_BLUE else TABLE_GREY
        canvas.drawRect(-w2, -h2 - strip, w2, -h2, tableFill)
        canvas.drawRect(-w2 - strip, -h2, -w2, h2, tableFill)
        tableFill.color = TABLE_BLUE
        if (picked != null && tablePart == TablePart.COLUMNS) canvas.drawRect(cs[picked.left], -h2 - strip, cs[picked.right + 1], -h2, tableFill)
        if (picked != null && tablePart == TablePart.ROWS) canvas.drawRect(-w2 - strip, rs[picked.top], -w2, rs[picked.bottom + 1], tableFill)
        // Grips: dragging one makes its column or row larger or smaller.
        tableHandle.style = Paint.Style.STROKE; tableHandle.strokeWidth = 2.5f * u; tableHandle.color = 0xFFFFFFFF.toInt()
        for (x in cs.drop(1)) canvas.drawLine(x - 2 * u, -h2 - strip + 2 * u, x - 2 * u, -h2 - 2 * u, tableHandle)
        for (y in rs.drop(1)) canvas.drawLine(-w2 - strip + 2 * u, y - 2 * u, -w2 - 2 * u, y - 2 * u, tableHandle)
        tableFrame.strokeWidth = 2 * u
        canvas.drawRect(-w2, -h2, w2, h2, tableFrame)
        picked?.let { range ->
            val r = Tables.rangeRect(t, range, RectF())
            tableFill.color = 0x332F9BFF
            canvas.drawRect(r, tableFill)
            tableFrame.strokeWidth = 2.5f * u
            canvas.drawRect(r, tableFrame)
        }
        // Dots at the corners, or at the ends of the picked columns or rows.
        val hr = (if (picked == null) 7 else 6) * u
        for ((cx, cy) in when {
            picked == null -> tableCorners(t)
            tablePart == TablePart.COLUMNS -> listOf(cs[picked.left] to -h2 - strip / 2, cs[picked.right + 1] to -h2 - strip / 2)
            tablePart == TablePart.ROWS -> listOf(-w2 - strip / 2 to rs[picked.top], -w2 - strip / 2 to rs[picked.bottom + 1])
            else -> emptyList()
        }) {
            tableHandle.style = Paint.Style.FILL; tableHandle.color = 0xFFFFFFFF.toInt()
            canvas.drawCircle(cx, cy, hr, tableHandle)
            tableHandle.style = Paint.Style.STROKE; tableHandle.strokeWidth = 2.5f * u; tableHandle.color = 0xFFFF3D7F.toInt()
            canvas.drawCircle(cx, cy, hr, tableHandle)
        }
        // Move button (top-left) and + (bottom-right).
        val off = TABLE_BUTTON_OFFSET_DP * u
        val br = 16 * u
        tableHandle.style = Paint.Style.FILL; tableHandle.color = 0xFF2F9BFF.toInt()
        canvas.drawCircle(-w2 - off, -h2 - off, br, tableHandle)
        // While it's dragged the + stays under the pen; rows and columns come and go beside it.
        val plus = floatArrayOf(w2 + off, h2 + off)
        if (tableAction == TableAction.PLUS && tablePreview != null) {
            val start = tableStartElement ?: t
            tableMatrix(key, start)?.let { from ->
                plus[0] = start.width / 2 + off; plus[1] = start.height / 2 + off
                from.mapPoints(plus)
                plus[0] += tableDragX - tableDownX; plus[1] += tableDragY - tableDownY
                Matrix().also { m.invert(it) }.mapPoints(plus)
            }
        }
        val (px, py) = plus
        if (picked == null) canvas.drawCircle(px, py, br, tableHandle)
        tableHandle.color = 0xFFFFFFFF.toInt()
        for (i in -1..1) for (j in 0..1) canvas.drawCircle(-w2 - off + i * 5 * u, -h2 - off + (j - 0.5f) * 6 * u, 1.8f * u, tableHandle)
        tableHandle.style = Paint.Style.STROKE; tableHandle.strokeWidth = 2.5f * u
        if (picked == null) {
            canvas.drawLine(px - 7 * u, py, px + 7 * u, py, tableHandle)
            canvas.drawLine(px, py - 7 * u, px, py + 7 * u, tableHandle)
        }
        canvas.restore()
        val lines = aimed
        val origin = regionOrigin(key)
        if (lines != null && origin != null) drawAimed(canvas, lines, origin.first, origin.second)
    }

    // Laser pointer: shown on its own layer, nothing is saved or undone.

    private fun startLaser(event: MotionEvent, index: Int, stylus: Boolean) {
        requestUnbufferedDispatch(event)
        activePointerId = event.getPointerId(index)
        activeIsStylus = stylus
        mode = Mode.LASER
        laserLayer.down(toDocX(event.getX(index)), toDocY(event.getY(index)), event.eventTime)
    }

    private fun moveLaser(event: MotionEvent) {
        val index = event.findPointerIndex(activePointerId)
        if (index < 0) return
        for (h in 0 until event.historySize) {
            laserLayer.move(toDocX(event.getHistoricalX(index, h)), toDocY(event.getHistoricalY(index, h)), event.getHistoricalEventTime(h))
        }
        laserLayer.move(toDocX(event.getX(index)), toDocY(event.getY(index)), event.eventTime)
    }

    private fun isStylus(toolType: Int) =
        toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER

    // Drawing

    /** The ruler's edge a pen or highlighter stroke starting at ([x], [y]) follows, if one is near. */
    private fun rulerSnapAt(shape: RulerShape, x: Float, y: Float): RulerSnap? =
        shape.snapAt(x, y, reach = RULER_REACH_DP * density, inside = RULER_INSIDE_DP * density, offset = brush.size * scale / 2)

    /** Whether the pen or highlighter at ([x], [y]) is on the ruler or close enough to draw along it. */
    private fun atRuler(x: Float, y: Float): Boolean {
        val shape = rulerLayer.shape ?: return false
        if (tool != Tool.PEN && tool != Tool.HIGHLIGHTER) return false
        return shape.contains(x, y) || rulerSnapAt(shape, x, y) != null
    }

    /** Hit-test exactly inside the actual rotated note, not the ordinary forgiving object bounds. */
    private fun openNoteAt(sx: Float, sy: Float): Pair<RegionAccess, StickyElement>? {
        val hit = stickyPaperAt(sx, sy) ?: return null
        val r = region(hit.key, create = false) ?: return null
        return r to hit.note
    }

    private fun currentSticky(target: StickyInkTarget): StickyElement? =
        region(target.key, create = false)?.elements?.firstOrNull { it.id == target.note.id } as? StickyElement

    /**
     * The pen on an open note writes in the note, whichever mode it's in. Every other tool works on
     * the page as it does elsewhere; the eraser takes a note's ink along ([eraseNoteInk]).
     */
    private fun startStickyInk(event: MotionEvent, index: Int, stylus: Boolean): Boolean {
        if (viewOnly || (!stylus && stylusOnly) || tool != Tool.PEN) return false
        if (event.getToolType(index) == MotionEvent.TOOL_TYPE_ERASER ||
            (stylus && (event.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0)) return false
        val x = event.getX(index)
        val y = event.getY(index)
        val (r, e) = openNoteAt(x, y) ?: return false
        if (!isLayerWritable(e) || e.locked) {
            activePointerId = event.getPointerId(index)
            activeIsStylus = stylus
            mode = Mode.BLOCKED
            onLayerEditBlocked()
            return true
        }
        // What lies on the note comes first: a tape, the ruler, ticks, link badges, checklist boxes.
        if (tapeTarget != null || atRuler(x, y) || referenceAt(x, y, 0f) != null) return false
        if (taskMarkAt(x, y) != null || linkMarkAt(x, y, pen = stylus) != null || recordingAt(x, y, pen = stylus) != null || checklistAt(x, y) != null) return false
        stopFling()
        if (stylus) { onPenSeen(); lastStylusTime = event.eventTime }
        removeCallbacks(longPress)
        clearTextSelection()
        tapeTarget = null
        activePointerId = event.getPointerId(index)
        activeIsStylus = stylus
        val base = e.inkBaseWidth.takeIf { it > 0f } ?: e.width
        val ratio = StickyInkGeometry.scale(e.width, base)
        val (left, top) = e.topLeft()
        val localToDoc = Matrix().apply {
            setScale(ratio, ratio)
            postRotate(e.rotation)
            postTranslate(r.originX + left, r.originY + top)
        }
        val localToScreen = Matrix().apply { setConcat(docToScreen, localToDoc) }
        val screenToLocal = Matrix()
        if (!localToScreen.invert(screenToLocal)) { mode = Mode.BLOCKED; return true }
        val localBrush = brush.copy(size = (brush.size / ratio).coerceIn(0.05f, 400f))
        // Inset by the brush size, not half, to contain pressure/tilt nib extents. A
        // note too small for the chosen nib doesn't draw until the user reduces it.
        val margin = localBrush.size * 1.5f
        val bounds = RectF(margin, margin, base - margin, e.height / ratio - margin)
        val diagonalLimit = base + e.height / ratio - StickyMeasure.fold(e) / ratio - margin * 1.414214f
        val target = StickyInkTarget(r.key, e, base, localToDoc, screenToLocal, localToScreen, bounds, diagonalLimit)
        stickyInkGesture = target
        stickyInkMoved = false
        if ((!stylus && (event.getTouchMajor(index) > PALM_DP * density || penElsewhere())) ||
            bounds.isEmpty || diagonalLimit <= bounds.left + bounds.top) {
            mode = Mode.BLOCKED
            return true
        }
        requestUnbufferedDispatch(event)
        val screenToDoc = Matrix().also { docToScreen.invert(it) }
        val night = showsNight(toDocX(event.getX(index)), toDocY(event.getY(index)))
        val live = if (night) localBrush.copyWithColorIntArgb(NightMode.onFill(localBrush.colorIntArgb, e.fillArgb)) else localBrush
        val mapped = mappedEvent(event, index, MotionEvent.ACTION_DOWN) { c, _ -> target.constrain(c) }
        val id = try { inProgressLayer.startStroke(mapped, activePointerId, live, screenToDoc, localToDoc) }
        finally { mapped.recycle() }
        stickyStrokeTargets[id] = target
        if (night) strokeBrushes[id] = localBrush
        activeStrokeId = id
        mode = Mode.DRAW
        return true
    }

    private fun cancelStickyInkGesture() {
        if (stickyInkGesture == null) return
        val now = SystemClock.uptimeMillis()
        val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        try { abortCurrent(cancel) } finally { cancel.recycle() }
    }

    private fun startDraw(event: MotionEvent, index: Int, stylus: Boolean) {
        val layer = activeLayerId ?: return
        gestureLayerId = layer
        // With the ruler out, the pen and highlighter follow an edge they start near, and draw
        // nothing on the ruler itself.
        val shape = rulerLayer.shape
        var snap: RulerSnap? = null
        if (shape != null && (tool == Tool.PEN || tool == Tool.HIGHLIGHTER)) {
            val x = event.getX(index)
            val y = event.getY(index)
            snap = rulerSnapAt(shape, x, y)
            if (snap == null && shape.contains(x, y)) {
                activePointerId = event.getPointerId(index)
                activeIsStylus = stylus
                mode = Mode.BLOCKED
                return
            }
        }
        if (snap != null) {
            snap.project(event.getX(index), event.getY(index), rulerPt)
        } else {
            rulerPt[0] = event.getX(index); rulerPt[1] = event.getY(index)
        }
        val region = regionForNewStroke(toDocX(rulerPt[0]), toDocY(rulerPt[1])) ?: return
        if (straightHighlighter && tool == Tool.HIGHLIGHTER && snap == null) {
            activePointerId = event.getPointerId(index)
            activeIsStylus = stylus
            beginLine(region.key, toDocX(rulerPt[0]), toDocY(rulerPt[1]), toDocX(rulerPt[0]), toDocY(rulerPt[1]), brush, 0f, InputToolType.MOUSE, StraightLines.SNAP_DEGREES, recordClock?.invoke())
            return
        }
        val screenToDoc = Matrix().also { docToScreen.invert(it) }
        val strokeToDoc = Matrix().apply { setTranslate(region.originX, region.originY) }

        requestUnbufferedDispatch(event)
        predictor.record(event)
        activePointerId = event.getPointerId(index)
        activeIsStylus = stylus
        // The fast ink layer draws the brush as it is, so in night mode it gets the night colour.
        val night = showsNight(toDocX(event.getX(index)), toDocY(event.getY(index)))
        val live = if (night) brush.copyWithColorIntArgb(NightMode.ink(brush.colorIntArgb)) else brush
        val id = if (snap != null) {
            rulerSnap = snap
            val ev = snappedEvent(event, index, MotionEvent.ACTION_DOWN, snap)
            inProgressLayer.startStroke(ev, activePointerId, live, screenToDoc, strokeToDoc).also { ev.recycle() }
        } else {
            inProgressLayer.startStroke(event, activePointerId, live, screenToDoc, strokeToDoc)
        }
        strokeRegions[id] = region.key
        strokeLayers[id] = layer
        if (night) strokeBrushes[id] = brush
        recordClock?.invoke()?.let { strokeMarks[id] = it }
        if (scribbleToErase && tool == Tool.PEN && snap == null) scribbleStrokes[id] = layerPolicy
        activeStrokeId = id
        mode = Mode.DRAW
        stabilizer = if (penSmoothing > 0 && tool == Tool.PEN && snap == null) Stabilizer(penSmoothing, event.getX(index), event.getY(index), event.eventTime) else null
        steadyPressure = event.getPressure(index)
        drawnCount = 0
        if (snap == null) {
            noteDrawn(event, index)
            holdX = event.getX(index); holdY = event.getY(index)
            if (holdToStraighten) postDelayed(holdStill, StraightLines.HOLD_MS)
        }
    }

    private fun moveDraw(event: MotionEvent) {
        val id = activeStrokeId ?: return
        val index = event.findPointerIndex(activePointerId)
        if (index < 0) return
        stickyStrokeTargets[id]?.let { target ->
            val ev = mappedEvent(event, index, MotionEvent.ACTION_MOVE) { c, _ -> target.constrain(c) }
            try { pacer.add(ev, activePointerId, id, predicts = false) } finally { ev.recycle() }
            return
        }
        rulerSnap?.let { snap ->
            // Along the ruler: no prediction (it would be bent off the edge's line anyway).
            val ev = snappedEvent(event, index, MotionEvent.ACTION_MOVE, snap)
            try { pacer.add(ev, activePointerId, id, predicts = false) } finally { ev.recycle() }
            return
        }
        if (holdToStraighten) {
            noteDrawn(event, index)
            if (hypot(event.getX(index) - holdX, event.getY(index) - holdY) > StraightLines.HOLD_SLOP_DP * density) {
                holdX = event.getX(index); holdY = event.getY(index)
                removeCallbacks(holdStill)
                postDelayed(holdStill, StraightLines.HOLD_MS)
            }
        }
        stabilizer?.let { steady ->
            // No prediction: it would run ahead of ink that trails on purpose.
            steadyPressure = event.getPressure(index)
            val ev = mappedEvent(event, index, MotionEvent.ACTION_MOVE) { c, t -> steady.step(c.x, c.y, t); c.x = steady.x; c.y = steady.y }
            try { pacer.add(ev, activePointerId, id, predicts = false) } finally { ev.recycle() }
            return
        }
        predictor.record(event)
        pacer.add(event, activePointerId, id, predicts = true)
    }

    // Steady pen lines

    /** How much the pen's shakes are evened out: 0 (off) to [Stabilizer.MAX]. The ink trails a little behind the pen. */
    var penSmoothing = 0
    private var stabilizer: Stabilizer? = null
    /** The last pressure while drawing: a lifting pen reports almost none, which would end in a thin tail. */
    private var steadyPressure = 1f

    /** The pen lifts: the trailing ink glides to where it is, instead of jumping there. */
    private fun catchUp(steady: Stabilizer, event: MotionEvent, id: InProgressStrokeId) {
        val index = event.findPointerIndex(activePointerId)
        if (index < 0) return
        val x = event.getX(index)
        val y = event.getY(index)
        for (i in 0 until CATCH_UP_STEPS) {
            val ev = mappedEvent(event, index, MotionEvent.ACTION_MOVE) { c, _ -> steady.pull(x, y, 0.35f); c.x = steady.x; c.y = steady.y; c.pressure = steadyPressure }
            try { inProgressLayer.addToStroke(ev, activePointerId, id, null) } finally { ev.recycle() }
        }
    }

    // Straight lines and neat shapes: the highlighter's switch, and holding the pen still at the end of a stroke

    /** The highlighter always draws a straight line from where it starts to where the pen is. */
    var straightHighlighter = false
    /** Holding the pen still at the end of a nearly straight line makes it straight; at the end of a pen's circle, triangle, box or arrow, that shape. */
    var holdToStraighten = false

    /** The stroke being drawn, in document coordinates (for [holdStill]). */
    private var drawnXs = FloatArray(256)
    private var drawnYs = FloatArray(256)
    private var drawnPressure = FloatArray(256)
    private var drawnCount = 0
    private var holdX = 0f
    private var holdY = 0f

    private fun noteDrawn(event: MotionEvent, index: Int) {
        if (drawnCount == drawnXs.size) {
            drawnXs = drawnXs.copyOf(drawnCount * 2); drawnYs = drawnYs.copyOf(drawnCount * 2); drawnPressure = drawnPressure.copyOf(drawnCount * 2)
        }
        drawnXs[drawnCount] = toDocX(event.getX(index))
        drawnYs[drawnCount] = toDocY(event.getY(index))
        drawnPressure[drawnCount] = event.getPressure(index)
        drawnCount++
    }

    private val holdStill = Runnable {
        val id = activeStrokeId ?: return@Runnable
        if (mode != Mode.DRAW || rulerSnap != null) return@Runnable
        val least = StraightLines.HOLD_MIN_LENGTH_DP * density / scale
        val straight = StraightLines.isNearlyStraight(drawnXs, drawnYs, drawnCount, least)
        val shape = if (straight || tool != Tool.PEN) null else ShapeGuess.of(
            drawnXs, drawnYs, drawnCount, least,
            penShape(ShapeKind.ELLIPSE, brush, heldPressure()),
        )
        if (!straight && shape == null) return@Runnable
        val key = strokeRegions.remove(id) ?: return@Runnable
        gestureLayerId = strokeLayers.remove(id) ?: NOTES_LAYER_ID
        val mark = strokeMarks.remove(id)
        strokeBrushes.remove(id)
        scribbleStrokes.remove(id)
        pacer.drop()
        inProgressLayer.cancelStroke(id, null)
        activeStrokeId = null
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        if (shape != null) {
            heldShape = shape.copy(moment = mark)
            heldNow = heldShape
            heldMoved = false
            mode = Mode.HELD
            redraw()
            return@Runnable
        }
        val pressure = heldPressure()
        beginLine(
            key, drawnXs[0], drawnYs[0], drawnXs[drawnCount - 1], drawnYs[drawnCount - 1], brush, pressure,
            if (activeIsStylus) InputToolType.STYLUS else InputToolType.TOUCH, StraightLines.HOLD_SNAP_DEGREES, mark, held = true,
        )
        lineHeld = true
    }

    /** The pressure the stroke was mostly drawn with. */
    private fun heldPressure() = if (drawnCount == 0) 0.5f else drawnPressure.copyOf(drawnCount).also { it.sort() }[drawnCount / 2].coerceIn(0f, 1f)

    /** A shape that looks as if [brush] had drawn it, for what holding the pen still makes. */
    private fun penShape(kind: ShapeKind, brush: Brush, pressure: Float) = ShapeElement(
        newId(), 0f, 0f, 1f, 1f, 0f, kind, brush.colorIntArgb, StraightLines.width(brush, pressure, if (activeIsStylus) InputToolType.STYLUS else InputToolType.TOUCH), null,
        lineStyle = (Brushes.lineStyleOf(brush.family) ?: LineStyle.SOLID).name, byPen = true,
    )

    /** The shape made by holding still, as it was recognised and as it is now (document coordinates): until the pen lifts it follows it. */
    private var heldShape: ShapeElement? = null
    private var heldNow: ShapeElement? = null
    private var heldMoved = false

    private fun moveHeld(event: MotionEvent) {
        val e = heldShape ?: return
        val index = event.findPointerIndex(activePointerId)
        if (index < 0) return
        if (!heldMoved && hypot(event.getX(index) - holdX, event.getY(index) - holdY) <= StraightLines.HOLD_SLOP_DP * density * 2) return
        heldMoved = true
        val x = toDocX(event.getX(index))
        val y = toDocY(event.getY(index))
        val fromX = toDocX(holdX)
        val fromY = toDocY(holdY)
        heldNow = if (e.shape in ShapeHandles.STRAIGHT) {
            // An arrow's tip goes where the pen goes.
            val a = ShapeHandles.end(e, 0)
            val b = ShapeHandles.end(e, 1)
            ShapeHandles.between(e, a.x, a.y, b.x + x - fromX, b.y + y - fromY)
        } else {
            // Larger or smaller around its middle.
            val was = hypot(fromX - e.cx, fromY - e.cy).coerceAtLeast(minOf(e.width, e.height) / 4)
            val k = (hypot(x - e.cx, y - e.cy) / was).coerceIn(0.1f, 20f)
            e.copy(width = e.width * k, height = e.height * k)
        }
        redraw()
    }

    private fun endHeld(commit: Boolean) {
        val shape = heldNow
        heldShape = null
        heldNow = null
        mode = Mode.IDLE
        val layer = gestureLayerId
        if (commit && shape != null && layer != null && !keepInCell(shape.copy(layerId = layer))) addObjectOnLayer(shape, layer)
        redraw()
    }

    /** In a table a held shape (document coordinates) stays ink, which goes along with its cell, like a held line. False if it isn't in one. */
    private fun keepInCell(shape: ShapeElement): Boolean {
        val region = regionForNewStroke(shape.cx, shape.cy) ?: return false
        val placed = shape.copy(cx = shape.cx - region.originX, cy = shape.cy - region.originY)
        val ink = ObjectErasing.shapeAsInk(placed)
        val points = ink.flatMap { s -> (0 until s.inputs.size).map { i -> s.inputs[i].let { it.x to it.y } } }
        if (points.isEmpty()) return false
        val cell = tableCellAt(points.size, region, shape.layerId) { i -> points[i] } ?: return false
        for (s in ink) InkMarks.setCell(s, cell)
        region.strokes += ink
        record(listOf(RegionChange(region.key, removed = emptyList(), added = ink)))
        markModified(region.key)
        return true
    }

    /** A straight line being drawn (document coordinates); its end follows the pen. */
    private class Line(
        val key: String, val x0: Float, val y0: Float, var x1: Float, var y1: Float,
        val brush: Brush, val pressure: Float, val toolType: InputToolType, val snap: Float, val mark: InkMark?,
        /** What it's saved as: a line that can be changed later. Null: as ink. */
        val shape: ShapeElement? = null,
    )
    private var line: Line? = null
    private var lineStroke: Stroke? = null
    /** The line as it shows while it's locked to an angle: all in the guides' colour. */
    private var lineTinted: Stroke? = null
    /** The line came from holding still: its end stays until the pen really moves on. */
    private var lineHeld = false

    private fun beginLine(key: String, x0: Float, y0: Float, x1: Float, y1: Float, brush: Brush, pressure: Float, toolType: InputToolType, snap: Float, mark: InkMark?, held: Boolean = false) {
        // The highlighter's stay ink: they belong under the writing.
        val shape = if (held && tool == Tool.PEN) penShape(ShapeKind.LINE, brush, pressure).let { it.copy(height = maxOf(it.strokeWidth * 8, 12f), moment = mark) } else null
        line = Line(key, x0, y0, x1, y1, brush, pressure, toolType, snap, mark, shape)
        lineHeld = false
        lineStroke = null
        mode = Mode.LINE
        aim = if (held) Aim(snapTargets(0f, 0f)) else null
        aimed = null
        updateLine(x1, y1)
    }

    private fun updateLine(x: Float, y: Float) {
        val l = line ?: return
        val a = aim?.line(l.x0, l.y0, x, y, SnapEngine.TOLERANCE_DP * density / scale)
        aimed = a
        val end = if (a != null) a.x to a.y else StraightLines.snapEnd(l.x0, l.y0, x, y, l.snap)
        l.x1 = end.first
        l.y1 = end.second
        lineStroke = buildLine(l, l.brush)?.also { InkMarks.setLayer(it, gestureLayerId) }
        lineTinted = if (a?.angle?.locked == true) buildLine(l, Brushes.recolor(l.brush, GUIDE_ARGB))?.also { InkMarks.setLayer(it, gestureLayerId) } else null
        redraw()
    }

    private fun moveLine(event: MotionEvent) {
        val index = event.findPointerIndex(activePointerId)
        if (index < 0) return
        if (lineHeld) {
            if (hypot(event.getX(index) - holdX, event.getY(index) - holdY) <= StraightLines.HOLD_SLOP_DP * density * 2) return
            lineHeld = false
        }
        updateLine(toDocX(event.getX(index)), toDocY(event.getY(index)))
    }

    private fun buildLine(l: Line, brush: Brush): Stroke? {
        val (ox, oy) = regionOrigin(l.key) ?: return null
        if (hypot(l.x1 - l.x0, l.y1 - l.y0) * scale < MIN_LINE_DP * density) return null
        return StraightLines.stroke(brush, l.x0 - ox, l.y0 - oy, l.x1 - ox, l.y1 - oy, l.pressure, l.toolType)
    }

    private fun endLine(commit: Boolean) {
        val l = line
        val stroke = lineStroke
        line = null
        lineStroke = null
        lineTinted = null
        aim = null
        aimed = null
        mode = Mode.IDLE
        if (commit && l != null) {
            if (stroke == null) tapPlayed(screenX(l.x0), screenY(l.y0), PLAYED_PEN_DP) // a still tap leaves no ink
            else region(l.key, create = true)?.let { region ->
                val cell = tableCellFor(stroke, region)
                // In a table it stays ink, which goes along with its cell.
                if (l.shape != null && cell == null) {
                    addObjectOnLayer(ShapeHandles.between(l.shape, l.x0, l.y0, l.x1, l.y1), gestureLayerId)
                    return@let
                }
                InkMarks.set(stroke, l.mark)
                InkMarks.setLayer(stroke, gestureLayerId)
                if (InkOrder.isHighlighter(stroke)) InkMarks.setDate(stroke, System.currentTimeMillis())
                InkMarks.setCell(stroke, cell)
                region.strokes += stroke
                record(listOf(RegionChange(l.key, removed = emptyList(), added = listOf(stroke))))
                markModified(l.key)
            }
        }
        redraw()
    }

    /** The straight line being drawn in region [key] (null = whichever), to draw with the region's ink. */
    protected fun lineOn(key: String?): Stroke? = (lineTinted ?: lineStroke)?.takeIf { line?.shape == null && (key == null || line?.key == key) }

    /** The same if it becomes a shape, which is drawn with the other previews (document coordinates). */
    private fun heldLine(): ShapeElement? {
        val l = line ?: return null
        if (lineStroke == null) return null
        return l.shape?.let { ShapeHandles.between(it, l.x0, l.y0, l.x1, l.y1) }
    }

    /** Draws strokes in their order (see [InkOrder]) with [drawOne], which uses [drawInk]. */
    protected inline fun drawInOrder(canvas: Canvas, strokes: List<Stroke>, dark: Boolean, drawOne: (Stroke) -> Unit) {
        if (strokes.any(InkOrder::isHighlighter)) InkOrder.highlights(canvas, dark) {
            for (s in strokes) if (InkOrder.isHighlighter(s)) drawOne(s)
            endInk(canvas)
        }
        for (s in strokes) if (!InkOrder.isHighlighter(s)) drawOne(s)
        endInk(canvas)
    }

    /** The ink of one region to draw: its strokes as stored, and as they look now. */
    protected class RegionInk(
        val key: String, val strokes: List<Stroke>, val shown: List<Stroke>,
        /** Highlighter and pen ink of [shown], when these lists are kept from frame to frame and never changed ([sortedInk]). */
        val sorted: Pair<List<Stroke>, List<Stroke>>? = null,
    )

    private class SortedInk(val night: Boolean, val blackPaper: Boolean, val blackInks: Map<Int, Int>, val ink: RegionInk)
    private val sortedInks = HashMap<String, SortedInk>()
    private val usedSortedInks = HashSet<String>()

    /**
     * The ink of a very full page without layers, sorted once and not for every frame. It's used
     * again only while [strokes] holds exactly the same strokes. Null while some of them are hidden
     * (dragged, lifted), for fuller checks.
     */
    protected fun sortedInk(key: String, strokes: List<Stroke>, night: Boolean): RegionInk? {
        if (strokes.size < InkCache.TILES_FROM || hidden.isNotEmpty() || liftedInk.isNotEmpty()) return null
        usedSortedInks += key
        val blackPaper = night && NightMode.blackPaper
        val blackInks = if (blackPaper) NightMode.blackInks else emptyMap()
        sortedInks[key]?.let { c ->
            if (c.night == night && c.blackPaper == blackPaper && c.blackInks == blackInks && InkCache.holds(c.ink.strokes, strokes, 0, strokes.size)) return c.ink
        }
        val all = strokes.toList()
        val shown = if (night) all.map(NightMode::ink) else all
        return RegionInk(key, all, shown, shown.partition(InkOrder::isHighlighter)).also { sortedInks[key] = SortedInk(night, blackPaper, blackInks.toMap(), it) }
    }

    private val inkCache = InkCache(renderer, onReady = ::inkReady)
    private var cachedLayeredInk = false

    /** From a helper thread. */
    private fun inkReady(): Unit = contentLayer.postInvalidateOnAnimation()

    private class LayeredRegionMemo(
        val source: List<Stroke>, val size: Int, val hiddenVersion: Long,
        val night: Boolean, val blackPaper: Boolean, val blackInks: Map<Int, Int>,
        val done: List<io.github.parthkinkar.openink.model.TaskMarkElement>, val ink: RegionInk,
    )

    private class LayerInkBand(val originals: List<Stroke>, val looks: List<Stroke>)
    private class LayeredInkBands(val marks: LayerInkBand, val pen: LayerInkBand) {
        val total get() = marks.originals.size + pen.originals.size
    }

    private val layeredRegions = HashMap<String, LayeredRegionMemo>()
    private val layeredBands = HashMap<String, IdentityInputsMemo<RegionInk, LayeredInkBands>>()
    private val usedLayeredRegions = HashSet<String>()
    private val usedLayeredBands = HashSet<String>()
    private var layeredHiddenVersion = 0L

    private fun clearLayeredProjections() {
        layeredRegions.clear()
        layeredBands.clear()
    }

    /** Only called on the layered path. A region's content mutations (including live erasing)
     * use markModified; selection-transient visibility and night/task tint have separate keys.
     * On a stable frame no ink membership scan or tint conversion work is repeated. */
    protected fun layeredRegion(key: String, strokes: List<Stroke>, elements: List<Element>, night: Boolean): RegionInk {
        usedLayeredRegions += key
        // Task completion can change outside ink history, so check the small set of task marks,
        // not the whole stroke list. Geometry changes also invalidate at markModified.
        val done = elements.filterIsInstance<io.github.parthkinkar.openink.model.TaskMarkElement>()
            .filter { isLayerVisible(it) && TaskMarks.isDone(it.taskId) }
        val blackPaper = night && NightMode.blackPaper
        val blackInks = if (blackPaper) NightMode.blackInks else emptyMap()
        val cached = layeredRegions[key]
        if (cached != null && cached.source === strokes && cached.size == strokes.size &&
            cached.hiddenVersion == layeredHiddenVersion && cached.night == night &&
            cached.blackPaper == blackPaper && cached.blackInks == blackInks && cached.done == done
        ) return cached.ink
        val visible = strokes.filter { !isHidden(it) }
        val dim = TaskMarks.dimmer(done)
        val looks = if (!night && dim == null) visible else visible.map { stroke ->
            (if (night) NightMode.ink(stroke) else stroke).let { dim?.invoke(it) ?: it }
        }
        val ink = RegionInk(key, visible, looks)
        layeredRegions[key] = LayeredRegionMemo(strokes, strokes.size, layeredHiddenVersion,
            night, blackPaper, blackInks.toMap(), done, ink)
        return ink
    }

    /** Allocate sorted band lists only when one of the visible region projections changes.
     * On infinite canvas the region list comes from the current viewport; comparison is by
     * projection identity, not by the size or equality of all those regions' strokes. */
    private fun orderedBands(key: String, regions: List<RegionInk>): LayeredInkBands {
        usedLayeredBands += key
        return layeredBands.getOrPut(key) { IdentityInputsMemo() }.get(regions) {
            val original = regions.singleOrNull()?.strokes ?: regions.flatMap { it.strokes }
            val tinted = regions.any { it.strokes !== it.shown }
            val looks = if (!tinted) original else regions.singleOrNull()?.shown ?: regions.flatMap { it.shown }
            val order = LayerDrawing.indices(layerPolicy, original.size) { InkMarks.layerOf(original[it]) }
            val marks = ArrayList<Stroke>()
            val pen = ArrayList<Stroke>()
            val marksTint = if (tinted) ArrayList<Stroke>() else marks
            val penTint = if (tinted) ArrayList<Stroke>() else pen
            for (i in order) {
                val stroke = original[i]
                if (InkOrder.isHighlighter(stroke)) {
                    marks.add(stroke)
                    if (tinted) marksTint.add(looks[i])
                } else {
                    pen.add(stroke)
                    if (tinted) penTint.add(looks[i])
                }
            }
            LayeredInkBands(LayerInkBand(marks, marksTint), LayerInkBand(pen, penTint))
        }
    }

    /**
     * Draws the finished ink of [regions] in its order (see [InkOrder]), with a straight line being
     * drawn ([line]) last. The canvas is in the regions' coordinates, [toScreen] is its transform.
     */
    protected fun drawFinished(canvas: Canvas, regions: List<RegionInk>, line: Stroke?, night: Boolean, dark: Boolean, toScreen: Matrix) {
        val lineShown = line?.let { if (night) NightMode.ink(it) else it }
        if (!layerPolicy.notesOnly) {
            drawLayeredInk(canvas, regions, line, lineShown, dark, toScreen)
            return
        }
        if (playId != null || !InkCache.supported) {
            // While a recording plays, the look of each stroke changes with time.
            val strokes = regions.flatMap { it.strokes } + listOfNotNull(line)
            val looks = regions.flatMap { it.shown } + listOfNotNull(lineShown)
            var i = 0
            val shown = java.util.IdentityHashMap<Stroke, Stroke>(strokes.size * 2)
            for (s in strokes) shown[s] = looks[i++]
            drawInOrder(canvas, strokes, dark) { if (!inkCache.offScreen(canvas, it)) drawInk(canvas, it, shown.getValue(it), toScreen) }
            return
        }
        val lineMarks = line != null && InkOrder.isHighlighter(line)
        val kept = regions.all { it.sorted != null }
        val (marks, pen) = regions.map { r -> r.key to (r.sorted ?: r.shown.partition(InkOrder::isHighlighter)) }
            .let { parts -> parts.map { it.first to it.second.first } to parts.map { it.first to it.second.second } }
        val total = regions.sumOf { it.shown.size }
        if (lineMarks || marks.any { it.second.isNotEmpty() }) InkOrder.highlights(canvas, dark) {
            for ((key, strokes) in marks) inkCache.draw(canvas, "h|$key", strokes, scale, toScreen, total, immutableInput = kept)
            if (lineMarks) renderer.draw(canvas, lineShown!!, toScreen)
        }
        for ((key, strokes) in pen) inkCache.draw(canvas, key, strokes, scale, toScreen, total, immutableInput = kept)
        if (line != null && !lineMarks) renderer.draw(canvas, lineShown!!, toScreen)
    }

    /** [region] isn't on screen but near: prepares its ink, so scrolling there doesn't stutter. [view] = what's on screen, in its own points. */
    protected fun prepareFinished(key: String, strokes: Int, view: RectF, region: () -> RegionInk) {
        if (playId != null || !InkCache.supported) return
        inkCache.prepare(key, strokes, view) {
            if (layerPolicy.notesOnly) region().let { it.sorted ?: it.shown.partition(InkOrder::isHighlighter) }
            else orderedBands(key, listOf(region())).let { it.marks.looks to it.pen.looks }
        }
    }

    /**
     * Layer-aware ink is ordered on the original stroke, not its possibly recoloured look.
     * Combine the visible infinite-canvas regions before ordering: a stroke may cross the edge
     * of its storage tile, so independent tile order cannot express a notebook-wide stacking order.
     * Two ordinary InkCache bands, not one bitmap stack per layer, bound memory independently of
     * layer count. The live line remains a preview drawn last in its original band.
     */
    private fun drawLayeredInk(
        canvas: Canvas, regions: List<RegionInk>, line: Stroke?, lineShown: Stroke?, dark: Boolean, toScreen: Matrix,
    ) {
        val key = if (this is InfiniteCanvasView) "layers-canvas" else regions.singleOrNull()?.key ?: "layers-page"
        val bands = orderedBands(key, regions)
        val lineMarks = line != null && InkOrder.isHighlighter(line)
        val highlights = lineMarks || bands.marks.originals.isNotEmpty()
        if (playId != null || !InkCache.supported) {
            // As on the ordinary path, recording playback needs the original identity and a
            // possibly different tinted look. No extra stroke copies when sorting layers.
            fun band(data: LayerInkBand, highlighter: Boolean) {
                for (i in data.originals.indices) {
                    val stroke = data.originals[i]
                    if (!inkCache.offScreen(canvas, stroke)) drawInk(canvas, stroke, data.looks[i], toScreen)
                }
                if (line != null && lineMarks == highlighter && !inkCache.offScreen(canvas, line))
                    drawInk(canvas, line, lineShown!!, toScreen)
                endInk(canvas)
            }
            if (highlights) InkOrder.highlights(canvas, dark) { band(bands.marks, true) }
            band(bands.pen, false)
            return
        }
        if (highlights) InkOrder.highlights(canvas, dark) {
            inkCache.draw(canvas, "h|$key", bands.marks.looks, scale, toScreen, bands.total, immutableInput = true)
            if (lineMarks) renderer.draw(canvas, lineShown!!, toScreen)
        }
        inkCache.draw(canvas, key, bands.pen.looks, scale, toScreen, bands.total, immutableInput = true)
        if (line != null && !lineMarks) renderer.draw(canvas, lineShown!!, toScreen)
    }

    // ---- Insert space ---------------------------------------------------------------------------
    // Dragging down from a point moves everything below it down (up: closes the gap). On a page,
    // what no longer fits goes to a new page after it.

    private class SpaceItem(val key: String, val stroke: Stroke?, val element: Element?, val box: RectF)

    private var spaceItems: List<SpaceItem> = emptyList()
    private var spaceX = 0f
    private var spaceY = 0f
    private var spaceDy = 0f
    private var spaceUp = 0f
    private var spaceDown = 0f
    private var spaceLines: Float? = null
    /** The page it happens on (document coordinates); null on the canvas. */
    private var spacePage: RectF? = null
    private var spaceKey = ""

    private fun startSpace(event: MotionEvent, index: Int, stylus: Boolean) {
        val x = toDocX(event.getX(index))
        val y = toDocY(event.getY(index))
        val home = regionForNewStroke(x, y) ?: return
        activePointerId = event.getPointerId(index)
        activeIsStylus = stylus
        val page = regionWidth(home.key)?.let { w -> RectF(home.originX, home.originY, home.originX + w, home.originY + (regionHeight(home.key) ?: 0f)) }
        val keys = if (page != null) listOf(home.key) else allRegionKeys()
        val moving = ArrayList<SpaceItem>()
        val tables = keys.mapNotNull { region(it, create = false) }.flatMap { r ->
            r.elements.filterIsInstance<TableElement>().map { it to ElementGeometry.bounds(it, r.originX, r.originY, RectF()) }
        }
        var above = page?.top ?: Float.NEGATIVE_INFINITY
        for (key in keys) {
            val region = region(key, create = false) ?: continue
            fun sort(stroke: Stroke?, element: Element?, box: RectF) {
                if (box.centerY() > y) moving += SpaceItem(key, stroke, element, box) else above = maxOf(above, box.bottom)
            }
            for (s in region.strokes) {
                val box = RectF()
                if (!SelectionMath.bounds(s, region.originX, region.originY, box)) continue
                // Ink in a table's cells goes where the table goes, or stays with it.
                val table = tables.firstOrNull { (t, _) -> InkMarks.cellOf(s)?.tableId == t.id && sameLayer(s, t) }
                if (table != null) { if (!table.first.locked && canCarryCellInk(s, table.first)) sort(s, null, table.second) }
                else if (isLayerWritable(s) && !InkMarks.isLocked(s)) sort(s, null, box)
            }
            for (e in region.elements) if (isLayerWritable(e) && !e.locked) sort(null, e, ElementGeometry.bounds(e, region.originX, region.originY, RectF()))
        }
        spaceItems = moving
        spaceX = x
        spaceY = y
        spaceDy = 0f
        spacePage = page
        spaceKey = home.key
        spaceLines = printedLinesAt(x, y)?.spacing
        // Up: until the first thing that moves would touch what stays (or the canvas has nothing above).
        val first = moving.minOfOrNull { it.box.top }
        spaceUp = if (first == null) 0f else if (above.isInfinite()) (first - y).coerceAtLeast(0f) else (first - above - SPACE_GAP_PT).coerceAtLeast(0f)
        spaceDown = if (page != null) (page.bottom - y).coerceAtLeast(0f) else Float.MAX_VALUE / 4
        resetHiddenInk()
        hiddenElements.clear()
        for (i in moving) { i.stroke?.let { hidden += it }; i.element?.let { hiddenElements += it.id } }
        mode = Mode.SPACE
        redraw()
    }

    private fun moveSpace(event: MotionEvent) {
        val index = event.findPointerIndex(activePointerId)
        if (index < 0) return
        val y = toDocY(event.getY(index))
        val dy = if (spaceItems.isEmpty()) 0f else SpaceRules.drag(y - spaceY, spaceLines, spaceUp, minOf(spaceDown, maxOf(0f, height * 4 / scale)))
        if (dy == spaceDy) return
        if (spaceLines != null) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        spaceDy = dy
        redraw()
    }

    private fun endSpace(commit: Boolean) {
        val items = spaceItems
        val dy = spaceDy
        val page = spacePage
        spaceItems = emptyList()
        spaceDy = 0f
        resetHiddenInk()
        hiddenElements.clear()
        mode = Mode.IDLE
        if (!commit || dy == 0f || items.isEmpty()) { redraw(); return }

        val leaving = if (page == null || dy < 0) BooleanArray(items.size) else SpaceRules.leaving(
            FloatArray(items.size) { items[it].box.top + dy }, FloatArray(items.size) { items[it].box.bottom + dy }, page.bottom,
        )
        // How far up what leaves goes, from its place after the drag, to land on the new page.
        val shift = if (page == null || leaving.none { it }) 0f else {
            val out = items.indices.filter { leaving[it] }.map { items[it].box }
            val lines = printedLinesAt(page.centerX(), page.centerY())
            SpaceRules.shiftToNewPage(
                out.minOf { it.top } + dy - page.top, out.maxOf { it.bottom } + dy - page.top, page.height(),
                lines?.let { it.first - page.top }, lines?.spacing,
            )
        }
        // Passages in handwriting move with it, so the notes about them still point there (print stays).
        val passageKey = if (page == null) passageRegion(spaceX, spaceY) else spaceKey.takeIf { printedPageAt(spaceX, spaceY) == null }
        val top = page?.top ?: 0f
        fun follow(e: Element): Element {
            val link = (e as? StickyElement)?.link?.takeIf { it.region == passageKey } ?: return e
            val b = link.bounds
            if ((b.top + b.bottom) / 2 + top <= spaceY || page != null && b.bottom + top + dy > page.bottom) return e
            return e.copy(link = link.copy(boxes = link.boxes.map { it.copy(top = it.top + dy, bottom = it.bottom + dy) }))
        }
        val changes = ChangeSet()
        val newStrokes = ArrayList<Stroke>()
        val newElements = ArrayList<Element>()
        val gone = HashMap<String, Pair<MutableSet<Stroke>, MutableSet<String>>>()
        val placed = ArrayList<Pair<RegionAccess, Any>>()
        for ((i, item) in items.withIndex()) {
            val from = region(item.key, create = false) ?: continue
            val move = Matrix().apply { setTranslate(0f, if (leaving[i]) dy - shift else dy) }
            val to = if (page != null) from else regionForNewStroke(item.box.centerX(), item.box.centerY() + dy) ?: from
            val out = gone.getOrPut(item.key) { Collections.newSetFromMap(IdentityHashMap<Stroke, Boolean>()) to HashSet() }
            item.stroke?.let { s ->
                val moved = SelectionMath.transformed(s, from.originX, from.originY, move, 1f, to.originX, to.originY) ?: return@let
                out.first += s
                changes.remove(from.key, s)
                if (leaving[i]) newStrokes += moved else { placed += to to moved; changes.add(to.key, moved) }
            }
            item.element?.let { e ->
                val moved = ElementGeometry.transformed(follow(e), from.originX, from.originY, move, to.originX, to.originY)
                out.second += e.id
                changes.removeElement(from.key, e)
                if (leaving[i]) newElements += moved else { placed += to to moved; changes.addElement(to.key, moved) }
            }
        }
        for ((key, out) in gone) region(key, create = false)?.let { r ->
            r.strokes.removeAll { it in out.first }
            r.elements.removeAll { it.id in out.second }
        }
        // Notes that stay where they are, about something that moved.
        for ((_, note) in passageKey?.let { passagesNow()[it] }.orEmpty()) {
            val new = follow(note)
            if (!isLayerWritable(note) || note.locked || new === note) continue
            for (key in allRegionKeys()) {
                val list = region(key, create = false)?.elements ?: continue
                val i = list.indexOf(note)
                if (i < 0) continue
                list[i] = new
                changes.removeElement(key, note)
                changes.addElement(key, new)
            }
        }
        for ((to, what) in placed) if (what is Stroke) to.strokes += what else to.elements += what as Element
        val structure = if (newStrokes.isEmpty() && newElements.isEmpty()) null else splitToNewPage(spaceKey, newStrokes, newElements)
        changes.commit(structure)
    }

    private val spaceBand = Paint().apply { color = 0x1F4C6EF5 }

    /** What moves, the opened band, and the line being dragged. */
    private fun drawSpace(canvas: Canvas) {
        if (mode != Mode.SPACE) return
        val page = spacePage
        val save = canvas.save()
        if (page != null) RectF(page).let { docToScreen.mapRect(it); canvas.clipRect(it) }
        val m = Matrix()
        fun place(key: String): Boolean {
            val (ox, oy) = regionOrigin(key) ?: return false
            m.setTranslate(ox, oy + spaceDy)
            m.postConcat(docToScreen)
            return true
        }
        for (item in spaceItems) item.element?.let { e ->
            if (!place(item.key)) return@let
            val s = canvas.save()
            canvas.concat(m)
            NightMode.drawElements(canvas, listOf(e), showsNight(item.box.centerX(), item.box.top), nightInvertsPictures) { ElementPainter.draw(canvas, it, assets) }
            canvas.restoreToCount(s)
        }
        val origin = HashMap<Stroke, SpaceItem>(spaceItems.size * 2)
        for (item in spaceItems) item.stroke?.let { origin[it] = item }
        val night = showsNight(spaceX, spaceY)
        InkOrder.draw(canvas, spaceItems.mapNotNull { it.stroke }, looksDark(spaceX, spaceY)) { stroke ->
            val item = origin.getValue(stroke)
            if (place(item.key) && screenY(item.box.bottom + spaceDy) > 0 && screenY(item.box.top + spaceDy) < height) {
                val s = canvas.save()
                canvas.concat(m)
                renderer.draw(canvas, if (night) NightMode.ink(stroke) else stroke, m)
                canvas.restoreToCount(s)
            }
        }
        canvas.restoreToCount(save)

        val left = if (page != null) screenX(page.left) else 0f
        val right = if (page != null) screenX(page.right) else width.toFloat()
        val from = screenY(spaceY)
        val to = screenY(spaceY + spaceDy)
        canvas.drawRect(left, minOf(from, to), right, maxOf(from, to), spaceBand)
        if (spaceDy != 0f) canvas.drawLine(left, from, right, from, previewBox)
        canvas.drawLine(left, to, right, to, handleStroke)
        val cx = screenX(spaceX).coerceIn(left, right)
        canvas.drawCircle(cx, to, HANDLE_RADIUS_DP * density, handleFill)
        canvas.drawCircle(cx, to, HANDLE_RADIUS_DP * density, handleStroke)
        if (page != null && spaceDy > 0 && spaceItems.any { it.box.bottom + spaceDy > page.bottom }) {
            val label = "The rest goes to a new page"
            val half = angleText.measureText(label) / 2 + 14 * density
            val x = ((maxOf(left, 0f) + minOf(right, width.toFloat())) / 2)
            val y = to - 26 * density
            canvas.drawRoundRect(x - half, y - 16 * density, x + half, y + 8 * density, 12 * density, 12 * density, angleBubble)
            canvas.drawText(label, x, y + 1 * density, angleText)
        }
    }

    // Erasing

    private var eraseLastX = 0f
    private var eraseLastY = 0f
    private val eraseRemoved = mutableMapOf<String, MutableList<Stroke>>()
    private val eraseAdded = mutableMapOf<String, MutableList<Stroke>>()
    private val eraseRemovedElements = mutableMapOf<String, MutableList<Element>>()
    private val eraseAddedElements = mutableMapOf<String, MutableList<Element>>()
    /** Where each region's objects lay when the current swipe first changed one. */
    private val eraseOrder = EraseOrder()
    private val eraseStrokeOrder = EraseStrokeOrder<Stroke>()
    /** Text boxes losing words in the current swipe: element id → (region key, word ranges). */
    private val erasingWords = mutableMapOf<String, Pair<String, MutableSet<IntRange>>>()

    private val eraserGrowth = EraserGrowth()
    private var eraseGrowing = false
    private val eraserRadiusDp get() = if (eraseGrowing) eraserGrowth.radius else eraserSize.radiusDp

    /** The current erase uses the eraser tool (not the pen's eraser end or side button). */
    private var eraseWithTool = false

    /** An eraser-tool swipe ended because the pen or finger lifted (not cancelled by a pinch or palm). */
    var onEraserLifted: () -> Unit = {}

    /** The pen's side button or eraser end started (true) or stopped erasing, whatever the tool. */
    var onPenErasing: (Boolean) -> Unit = {}

    private fun startErase(event: MotionEvent, index: Int, stylus: Boolean) {
        if (stickyStrokeTargets.isNotEmpty()) landInk() // a stroke just written can be erased too
        if (!eraseWithTool) onPenErasing(true)
        activePointerId = event.getPointerId(index)
        activeIsStylus = stylus
        mode = Mode.ERASE
        eraseRemoved.clear()
        eraseAdded.clear()
        eraseRemovedElements.clear()
        eraseAddedElements.clear()
        eraseOrder.clear()
        eraseStrokeOrder.clear()
        val x = event.getX(index)
        val y = event.getY(index)
        eraseLastX = toDocX(x)
        eraseLastY = toDocY(y)
        // Not for whole strokes: a big circle would take every line it brushes against.
        eraseGrowing = eraserGrows && eraserMode == EraserMode.PARTIAL
        eraserGrowth.start(eraserSize.radiusDp, event.eventTime)
        eraseSegment(eraseLastX, eraseLastY, eraseLastX, eraseLastY)
        eraserCursorX = x
        eraserCursorY = y
        redraw()
    }

    private fun moveErase(event: MotionEvent) {
        val index = event.findPointerIndex(activePointerId)
        if (index < 0) return
        // Use the in-between samples too, so fast eraser swipes don't skip strokes.
        for (h in 0 until event.historySize) {
            eraseTo(toDocX(event.getHistoricalX(index, h)), toDocY(event.getHistoricalY(index, h)), event.getHistoricalEventTime(h))
        }
        eraseTo(toDocX(event.getX(index)), toDocY(event.getY(index)), event.eventTime)
        eraserCursorX = event.getX(index)
        eraserCursorY = event.getY(index)
        redraw()
    }

    private fun eraseTo(x: Float, y: Float, timeMs: Long) {
        if (eraseGrowing) eraserGrowth.move(hypot(x - eraseLastX, y - eraseLastY) * scale / density, timeMs)
        eraseSegment(eraseLastX, eraseLastY, x, y)
        eraseLastX = x
        eraseLastY = y
    }

    private fun eraseSegment(ax: Float, ay: Float, bx: Float, by: Float) {
        val r = eraserRadiusDp * density / scale
        val regions = regionsIn(minOf(ax, bx) - r, minOf(ay, by) - r, maxOf(ax, bx) + r, maxOf(ay, by) + r)
        // Check every region first. A hit in the next tile also protects this tile.
        val wasTapeOnly = tapeErase.tapeOnly
        var covered = false // a tape the filter leaves alone: what it hides stays too
        for (region in regions) {
            val x = region.originX
            val y = region.originY
            for (e in region.elements) {
                if (e is TapeElement && !isHidden(e) && ObjectEraser.touches(e, ax - x, ay - y, bx - x, by - y, r)) {
                    if (TargetType.TAPE in eraserFilter && !e.locked && canTarget(e)) tapeErase.hit(region.key, e) else covered = true
                }
            }
        }
        if (tapeErase.tapeOnly) {
            if (!wasTapeOnly) {
                for (key in eraseRemoved.keys + eraseAdded.keys + eraseRemovedElements.keys) markModified(key)
                eraseRemoved.clear()
                eraseAdded.clear()
                eraseRemovedElements.clear()
                eraseAddedElements.clear()
                eraseOrder.clear()
                eraseStrokeOrder.clear()
                erasingWords.clear()
            }
            return
        }
        if (covered) return
        val filter = eraserFilter
        for (region in regions) {
            // Eraser path in the region's own coordinates.
            val lax = ax - region.originX
            val lay = ay - region.originY
            val lbx = bx - region.originX
            val lby = by - region.originY
            var changed = false
            when (eraserMode) {
                EraserMode.STROKE -> {
                    val ink = if (filter.allInk && layerPolicy.notesOnly) region.strokes else region.strokes.filter {
                        canTarget(it) && (filter.allInk || filter.allowsInk(InkOrder.isHighlighter(it)))
                    }
                    for (stroke in Eraser.strokesTouched(ink, lax, lay, lbx, lby, r)) {
                        if (InkMarks.isLocked(stroke)) continue
                        tapeErase.snapshot("ink:" + region.key, region.strokes)
                        eraseStrokeOrder.note(region.key, region.strokes)
                        region.strokes.remove(stroke)
                        trackErased(region.key, stroke)
                        changed = true
                    }
                }
                EraserMode.PARTIAL -> {
                    val iterator = region.strokes.listIterator()
                    while (iterator.hasNext()) {
                        val stroke = iterator.next()
                        if (InkMarks.isLocked(stroke) || !canTarget(stroke) || (!filter.allInk && !filter.allowsInk(InkOrder.isHighlighter(stroke)))) continue
                        val pieces = Eraser.cut(stroke, lax, lay, lbx, lby, r) ?: continue
                        tapeErase.snapshot("ink:" + region.key, region.strokes)
                        eraseStrokeOrder.note(region.key, region.strokes)
                        iterator.remove()
                        trackErased(region.key, stroke)
                        for (piece in pieces) {
                            iterator.add(piece)
                            eraseAdded.getOrPut(region.key) { mutableListOf() } += piece
                        }
                        changed = true
                    }
                }
            }
            if (eraseNoteInk(region, lax, lay, lbx, lby, r)) changed = true
            // Objects: text loses the touched words (either mode). Shapes go whole with the
            // whole-stroke eraser; the partial eraser turns them into ink and cuts that. Everything else
            // goes whole: link badges, and (off unless asked for) pictures, tables and sticky notes.
            val hitElements = region.elements.filter { it !is TapeElement && !it.locked && filter.erases(it) && !isHidden(it) && canTarget(it) && it.id != editingElementId && ObjectEraser.touches(it, lax, lay, lbx, lby, r) }
            for (e in hitElements) {
                val index = region.elements.indexOf(e)
                if (index < 0) continue
                tapeErase.snapshot("objects:" + region.key, region.elements)
                eraseOrder.note(region.key, region.elements)
                when {
                    e is TextElement -> {
                        // Touched words vanish now but leave a gap; the text closes up when the
                        // eraser lifts (otherwise the next words would slide under the eraser).
                        val words = ObjectErasing.touchedWords(e, lax, lay, lbx, lby, r)
                        val hidden = erasingWords.getOrPut(e.id) { region.key to mutableSetOf() }.second
                        if (!hidden.addAll(words)) continue
                        redraw()
                        continue
                    }
                    e is ShapeElement && eraserMode == EraserMode.PARTIAL -> {
                        region.elements.removeAt(index)
                        trackElementChange(region.key, e, null)
                        tapeErase.snapshot("ink:" + region.key, region.strokes)
                        eraseStrokeOrder.note(region.key, region.strokes)
                        for (ink in ObjectErasing.shapeAsInk(e)) {
                            val pieces = Eraser.cut(ink, lax, lay, lbx, lby, r)
                            val kept = pieces ?: listOf(ink)
                            region.strokes.addAll(kept)
                            eraseAdded.getOrPut(region.key) { mutableListOf() } += kept
                        }
                    }
                    else -> {
                        region.elements.removeAt(index)
                        trackElementChange(region.key, e, null)
                        // A table takes the handwriting in its cells along.
                        if (e is TableElement) for (ink in cellInk(region.key, e)) {
                            tapeErase.snapshot("ink:" + ink.region.key, ink.region.strokes)
                            val i = ink.region.strokes.indexOf(ink.stroke)
                            if (i < 0) continue
                            eraseStrokeOrder.note(ink.region.key, ink.region.strokes)
                            trackErased(ink.region.key, ink.stroke)
                            if (InkMarks.isLocked(ink.stroke)) {
                                val free = loosened(ink.stroke)
                                ink.region.strokes[i] = free
                                eraseAdded.getOrPut(ink.region.key) { mutableListOf() } += free
                            } else ink.region.strokes.removeAt(i)
                            if (ink.region.key != region.key) markModified(ink.region.key)
                        }
                    }
                }
                changed = true
            }
            if (changed) markModified(region.key)
        }
    }

    /** Handwriting of open notes goes stroke by stroke, with either eraser. */
    private fun eraseNoteInk(region: RegionAccess, ax: Float, ay: Float, bx: Float, by: Float, r: Float): Boolean {
        var changed = false
        for (i in region.elements.indices) {
            val e = region.elements[i] as? StickyElement ?: continue
            if (e.folded || e.locked || e.ink.isEmpty() || isHidden(e) || !canTarget(e) || e.id == editingElementId) continue
            val hit = StickyInkGeometry.touched(e, ax, ay, bx, by, r).filter { eraserFilter.allowsInk(InkOrder.isHighlighter(it)) }
            if (hit.isEmpty()) continue
            tapeErase.snapshot("objects:" + region.key, region.elements)
            eraseOrder.note(region.key, region.elements)
            val left = e.copy(ink = e.ink.filterNot { it in hit })
            region.elements[i] = left
            trackElementChange(region.key, e, left)
            changed = true
        }
        return changed
    }

    /**
     * An object changed during this eraser swipe ([new] = null: removed). Like strokes, only the
     * object as it was before the swipe and its final version go into the undo step.
     */
    private fun trackElementChange(key: String, old: Element, new: Element?) {
        val added = eraseAddedElements.getOrPut(key) { mutableListOf() }
        if (!added.remove(old)) eraseRemovedElements.getOrPut(key) { mutableListOf() } += old
        if (new != null) added += new
    }

    /** A stroke made earlier in this same eraser swipe isn't an original, so it isn't undo history. */
    private fun trackErased(key: String, stroke: Stroke) {
        val added = eraseAdded[key]
        if (added != null && added.remove(stroke)) return
        eraseRemoved.getOrPut(key) { mutableListOf() } += stroke
    }

    private fun endErase(cancelled: Boolean) {
        for ((key, tape) in tapeErase.finish(cancelled)) {
            val region = region(key, create = false) ?: continue
            eraseOrder.note(key, region.elements)
            if (region.elements.remove(tape)) {
                forgetTapeReveal(tape.id)
                trackElementChange(key, tape, null)
                markModified(key)
            }
        }
        if (!eraseWithTool) onPenErasing(false)
        // Erased words leave their text boxes for real now.
        for ((id, entry) in erasingWords) {
            val (key, words) = entry
            val region = region(key, create = false) ?: continue
            val index = region.elements.indexOfFirst { it.id == id }
            val e = region.elements.getOrNull(index) as? TextElement ?: continue
            if (!canTarget(e) || e.locked || words.isEmpty()) continue
            val left = ObjectErasing.removeWords(e, words)
            eraseOrder.note(key, region.elements)
            if (left == null) region.elements.removeAt(index) else region.elements[index] = left
            trackElementChange(key, e, left)
            markModified(key)
        }
        erasingWords.clear()
        val changes = (eraseRemoved.keys + eraseAdded.keys + eraseRemovedElements.keys + eraseAddedElements.keys).map { key ->
            val gone = eraseOrder.sorted(key, eraseRemovedElements[key].orEmpty())
            val (left, leftAt) = EraseOrder.after(region(key, create = false)?.elements.orEmpty(), eraseAddedElements[key].orEmpty())
            RegionChange(
                key, eraseRemoved[key].orEmpty().toList(), eraseAdded[key].orEmpty().toList(),
                gone, left, eraseOrder.positions(key, gone), leftAt,
                removedStrokesAt = eraseStrokeOrder.positions(key, eraseRemoved[key].orEmpty()),
                addedStrokesAt = EraseStrokeOrder.after(region(key, create = false)?.strokes.orEmpty(), eraseAdded[key].orEmpty()),
            )
        }.filter { it.removed.isNotEmpty() || it.added.isNotEmpty() || it.removedElements.isNotEmpty() || it.addedElements.isNotEmpty() }
        if (changes.isNotEmpty()) record(changes) // one eraser swipe = one undo step, even across pages
        eraseRemoved.clear()
        eraseAdded.clear()
        eraseRemovedElements.clear()
        eraseAddedElements.clear()
        eraseOrder.clear()
        eraseStrokeOrder.clear()
        eraserCursorX = Float.NaN
        redraw()
    }

    // Panning and zooming

    private fun startPan(event: MotionEvent, index: Int, gutter: Boolean = false) {
        inProgressLayer.requestHandoff()
        activePointerId = event.getPointerId(index)
        // A gutter drag belongs to the pen until lift; palms must not turn it into a pinch.
        activeIsStylus = gutter
        lastX = event.getX(index)
        lastY = event.getY(index)
        mode = if (gutter) Mode.GUTTER_PAN else Mode.PAN
        gutterPagePull = gutter && canGutterPull()
        gutterTap = gutter
        panDx = 0f
        panDy = 0f
        gutterDownX = lastX
        gutterDownY = lastY
        if (gutter) pullArmed = atBottomEnd()
        velocityTracker?.recycle()
        velocityTracker = VelocityTracker.obtain().also { it.addMovement(event) }
    }

    private fun movePan(event: MotionEvent) {
        val index = event.findPointerIndex(activePointerId)
        if (index < 0) return
        velocityTracker?.addMovement(event)
        val dx = event.getX(index) - lastX
        val dy = event.getY(index) - lastY
        if (!columnHolds(dx, dy)) offsetX += dx
        if (gutterTap && hypot(event.getX(index) - gutterDownX, event.getY(index) - gutterDownY) > ViewConfiguration.get(context).scaledTouchSlop) gutterTap = false
        val allowPull = GutterScroll.allowsPagePull(mode == Mode.GUTTER_PAN, gutterPagePull)
        offsetY += if (allowPull) consumePull(dy) else dy
        val wantedY = offsetY
        lastX = event.getX(index)
        lastY = event.getY(index)
        clampViewport()
        // PDF gutter drags remain navigation-only; plain paper notebooks can deliberately pull to add a page.
        if (allowPull) addPull(wantedY)
        notifyUserScroll()
    }

    private fun beginZoom(event: MotionEvent, excludeIndex: Int = -1) {
        // Strokes waiting to move from the fast layer must land before the view moves.
        inProgressLayer.requestHandoff()
        val (cx, cy, span) = twoFingerState(event, excludeIndex)
        lastX = cx
        lastY = cy
        lastSpan = span
        mode = Mode.ZOOM
        activePointerId = MotionEvent.INVALID_POINTER_ID
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private fun moveZoom(event: MotionEvent) {
        if (event.pointerCount < 2) return
        val (cx, cy, span) = twoFingerState(event, -1)
        // Keep the document point under the fingers fixed while scaling.
        val docX = toDocX(lastX)
        val docY = toDocY(lastY)
        if (lastSpan > 0f && span > 0f && !zoomLocked) {
            scale = (scale * span / lastSpan).coerceIn(fitScale * minZoom, fitScale * maxZoom)
        }
        offsetX = cx - docX * scale
        offsetY = cy - docY * scale - (cy - lastY - consumePull(cy - lastY))
        val wantedY = offsetY
        lastX = cx
        lastY = cy
        lastSpan = span
        clampViewport()
        addPull(wantedY)
        notifyUserScroll()
    }

    private fun twoFingerState(event: MotionEvent, excludeIndex: Int): Triple<Float, Float, Float> {
        val indices = (0 until event.pointerCount).filter { it != excludeIndex }.take(2)
        if (indices.size < 2) return Triple(event.getX(indices[0]), event.getY(indices[0]), 0f)
        val (a, b) = indices
        val cx = (event.getX(a) + event.getX(b)) / 2
        val cy = (event.getY(a) + event.getY(b)) / 2
        val span = hypot(event.getX(a) - event.getX(b), event.getY(a) - event.getY(b))
        return Triple(cx, cy, span)
    }

    private val flingStep = object : Runnable {
        override fun run() {
            if (scroller.computeScrollOffset()) {
                offsetX = scroller.currX.toFloat()
                offsetY = scroller.currY.toFloat()
                clampViewport()
                notifyUserScroll()
                postOnAnimation(this)
            }
        }
    }

    private fun fling(vx: Float, vy: Float) {
        scrollBounds(bounds)
        val minX = (width - padRight - bounds.right * scale).coerceAtMost(offsetX)
        val maxX = (padLeft - bounds.left * scale).coerceAtLeast(offsetX)
        val minY = (height - padBottom - bounds.bottom * scale).coerceAtMost(offsetY)
        val maxY = (padTop - bounds.top * scale).coerceAtLeast(offsetY)
        scroller.fling(
            offsetX.roundToInt(), offsetY.roundToInt(), vx.roundToInt(), vy.roundToInt(),
            minX.roundToInt(), maxX.roundToInt(), minY.roundToInt(), maxY.roundToInt(),
        )
        postOnAnimation(flingStep)
    }

    // Ending a gesture

    private fun finishCurrent(event: MotionEvent) {
        when (mode) {
            Mode.DRAW -> {
                val id = activeStrokeId
                if (id != null) {
                    // Android marks touches it decided were a palm as canceled (Android 13+).
                    val canceled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        (event.flags and MotionEvent.FLAG_CANCELED) != 0
                    if (canceled) {
                        pacer.drop()
                        inProgressLayer.cancelStroke(id, event)
                        strokeRegions.remove(id)
                        strokeLayers.remove(id)
                        strokeMarks.remove(id)
                        scribbleStrokes.remove(id)
                        stickyStrokeTargets.remove(id)
                        strokeBrushes.remove(id)
                    } else if (stickyStrokeTargets.containsKey(id) && event.findPointerIndex(activePointerId) >= 0) {
                        val target = stickyStrokeTargets.getValue(id)
                        val ev = mappedEvent(event, event.findPointerIndex(activePointerId), MotionEvent.ACTION_UP) { c, _ -> target.constrain(c) }
                        pacer.flush()
                        try { inProgressLayer.finishStroke(ev, activePointerId, id) } finally { ev.recycle() }
                    } else if (rulerSnap != null && event.findPointerIndex(activePointerId) >= 0) {
                        val ev = snappedEvent(event, event.findPointerIndex(activePointerId), MotionEvent.ACTION_UP, rulerSnap!!)
                        pacer.flush()
                        inProgressLayer.finishStroke(ev, activePointerId, id)
                        ev.recycle()
                    } else {
                        pacer.flush()
                        stabilizer?.let { catchUp(it, event, id) }
                        predictor.record(event)
                        inProgressLayer.finishStroke(event, activePointerId, id)
                    }
                }
            }
            Mode.ERASE -> {
                val canceled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    (event.flags and MotionEvent.FLAG_CANCELED) != 0
                if (!canceled) moveErase(event)
                endErase(canceled)
                if (eraseWithTool && !canceled) onEraserLifted()
            }
            Mode.LASSO -> {
                val cancelled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && (event.flags and MotionEvent.FLAG_CANCELED) != 0
                if (tapeTarget != null && tapeTap?.moved == false) {
                    cancelLasso()
                    if (!cancelled) tapTape(event)
                } else {
                    // A still tap on something linked opens it, unless the tap only let go of a selection. One on a shape is for changing it.
                    val still = event.eventTime - event.downTime < ViewConfiguration.getLongPressTimeout() &&
                        (0 until lassoCount).all { hypot(lassoXs[it] - gestureStartX, lassoYs[it] - gestureStartY) * scale <= TOUCH_SLOP_DP * density }
                    val link = if (still && !cancelled && !lassoLetsGo) linkMarkAt(event.x, event.y) ?: linkedAt(event.x, event.y) else null
                    val sound = if (still && !cancelled && !lassoLetsGo && link == null) recordingAt(event.x, event.y) else null
                    val shape = if (still && !cancelled && link == null && sound == null && TargetType.SHAPES in lassoFilter) shapeAt(toDocX(event.x), toDocY(event.y))?.takeIf { canTarget(it.second) } else null
                    when {
                        shotMode -> endLasso()
                        link != null -> { cancelLasso(); onLinkMarkTap(link.first, link.second, event.x, event.y) }
                        sound != null -> { cancelLasso(); onRecordingTap(sound.first, sound.second) }
                        shape != null -> { cancelLasso(); editShape(shape.first, shape.second.id) }
                        else -> endLasso()
                    }
                }
            }
            Mode.MOVE, Mode.SCALE, Mode.ROTATE -> endTransform(commit = true)
            Mode.TEXT_WIDTH -> endTextWidth(commit = true)
            Mode.PAN, Mode.GUTTER_PAN -> {
                val canceled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && (event.flags and MotionEvent.FLAG_CANCELED) != 0
                if (mode == Mode.PAN && !canceled) tapTape(event)
                if (mode == Mode.GUTTER_PAN && gutterTap && !canceled) {
                    clearTextSelection()
                    onTapBesidePaper()
                }
                velocityTracker?.let {
                    it.addMovement(event)
                    it.computeCurrentVelocity(1000)
                    val vy = it.getYVelocity(activePointerId)
                    if (pull > 0f) {
                        // A quick flick at the end is just scrolling; only a pull that is let go counts.
                        endPull(release = vy > -FLICK_VELOCITY_DP * density)
                    } else if (event.findPointerIndex(activePointerId) >= 0) {
                        fling(if (columnScale == scale) 0f else it.getXVelocity(activePointerId), vy)
                    }
                } ?: endPull(release = true)
            }
            Mode.ZOOM -> endPull(release = true)
            Mode.SHAPE -> {
                val canceled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && (event.flags and MotionEvent.FLAG_CANCELED) != 0
                if (drawingTape != null && !canceled) {
                    moveShape(event)
                    tapTape(event)
                }
                endShape(commit = !canceled)
            }
            Mode.TEXT_TAP, Mode.TEXT_DRAG -> endTextTap()
            Mode.TEXT_HANDLE -> { mode = Mode.IDLE; onTextSelectionChanged(); redraw() }
            Mode.LASER -> laserLayer.up(event.eventTime)
            Mode.TABLE -> endTable(commit = true)
            Mode.HELD -> endHeld(commit = !(Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && (event.flags and MotionEvent.FLAG_CANCELED) != 0))
            Mode.LINE -> endLine(commit = !(Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && (event.flags and MotionEvent.FLAG_CANCELED) != 0))
            Mode.SPACE -> endSpace(commit = true)
            Mode.SHAPE_EDIT -> endShapeEditDrag(commit = !(Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && (event.flags and MotionEvent.FLAG_CANCELED) != 0))
            Mode.IDLE, Mode.BLOCKED -> Unit
        }
        endRulerSnap()
        resetPointer()
    }

    private fun abortCurrent(event: MotionEvent) {
        when (mode) {
            Mode.DRAW -> activeStrokeId?.let {
                pacer.drop()
                inProgressLayer.cancelStroke(it, event)
                strokeRegions.remove(it)
                strokeLayers.remove(it)
                strokeMarks.remove(it)
                scribbleStrokes.remove(it)
                stickyStrokeTargets.remove(it)
                strokeBrushes.remove(it)
            }
            Mode.ERASE -> endErase(cancelled = true)
            Mode.LASSO -> cancelLasso()
            Mode.MOVE, Mode.SCALE, Mode.ROTATE -> endTransform(commit = false)
            Mode.TEXT_WIDTH -> endTextWidth(commit = false)
            Mode.SHAPE -> endShape(commit = false)
            Mode.TEXT_HANDLE -> { mode = Mode.IDLE; onTextSelectionChanged() }
            Mode.LASER -> laserLayer.up(event.eventTime)
            Mode.TABLE -> endTable(commit = false)
            Mode.HELD -> endHeld(commit = false)
            Mode.LINE -> endLine(commit = false)
            Mode.SPACE -> endSpace(commit = false)
            Mode.SHAPE_EDIT -> endShapeEditDrag(commit = false)
            else -> Unit
        }
        endRulerSnap()
        resetPointer()
    }

    private fun resetPointer() {
        stickyInkGesture = null
        tapeTarget = null
        tapeTap = null
        removeCallbacks(holdStill)
        pacer.drop()
        stabilizer = null
        mode = Mode.IDLE
        activePointerId = MotionEvent.INVALID_POINTER_ID
        activeStrokeId = null
        activeIsStylus = false
        velocityTracker?.recycle()
        velocityTracker = null
    }

    // ---- Selection (lasso tool) --------------------------------------------------------------

    /** A selected stroke or object, and the region it lives in. Exactly one of the two is set. */
    private class Selected(val key: String, val stroke: Stroke? = null, val element: Element? = null)

    private var selection: List<Selected> = emptyList()
    /** Bounds of everything selected, document coordinates. */
    private val selectionBounds = RectF()
    /** Strokes drawn by the selection overlay (with the live transform) instead of by [drawContent]. */
    private val hidden: MutableSet<Stroke> = Collections.newSetFromMap(IdentityHashMap())

    /** A transform can hide a selection from the committed renderer, then restore it. The
     * set is rebuilt after each reset, not changed on each MOVE of the live transform. */
    private fun resetHiddenInk() {
        hidden.clear()
        layeredHiddenVersion++
    }
    /** Same for objects, by id. */
    private val hiddenElements = mutableSetOf<String>()
    /** Cell ink that moves along with a selected table while it's dragged ([ridersOf]). */
    private var riders: List<Selected> = emptyList()

    /** Lifts the selection (and what goes along with it) off the page, to be drawn with the live transform. */
    private fun liftSelection() {
        resetHiddenInk()
        hiddenElements.clear()
        riders = ridersOf(selection, automaticEdit = true)
        for (item in selection + riders) {
            item.stroke?.let { hidden += it }
            item.element?.let { hiddenElements += it.id }
        }
    }
    /** Transform being dragged right now (document → document); applied for real on release. */
    private val live = Matrix()
    private var liveSizeScale = 1f
    private var liveAngle = 0f

    /** Lasso path while it's being drawn. */
    private var lassoXs = FloatArray(256)
    private var lassoYs = FloatArray(256)
    private var lassoCount = 0
    private val lassoPath = Path()

    // Gesture anchors (document coordinates).
    private var gestureStartX = 0f
    private var gestureStartY = 0f
    private var anchorX = 0f
    private var anchorY = 0f
    private var startDistance = 1f
    private var gestureMoved = false
    /** The lasso gesture began with something selected. */
    private var lassoLetsGo = false

    /** Subclasses skip these while drawing; the selection overlay draws them instead. */
    protected fun isHidden(stroke: Stroke) = !isLayerVisible(stroke) || hidden.isNotEmpty() && stroke in hidden || liftedInk.isNotEmpty() && stroke in liftedStrokes
    protected fun isHidden(element: Element) = !isLayerVisible(element) || hiddenElements.isNotEmpty() && element.id in hiddenElements || shapeNow != null && element.id == shapeEdit?.id

    fun hasSelection() = selection.isNotEmpty()

    /** Selection bounds on screen, or null when nothing is selected or it's being dragged. */
    fun selectionScreenRect(): RectF? {
        if (selection.isEmpty() || mode.isSelecting || crop != null) return null
        return RectF(selectionBounds).also { docToScreen.mapRect(it) }
    }

    /** Pen strokes or shapes are selected (things a line style applies to). */
    /** Colour of the first selected stroke (to start the colour picker from), or null. */
    fun selectionColor(): Int? = selection.firstNotNullOfOrNull { it.stroke?.brush?.colorIntArgb }

    fun selectionHasPenStrokes() = selection.any {
        (it.stroke != null && !Brushes.isHighlighter(it.stroke.brush.family)) || it.element is ShapeElement
    }

    /** Line style shared by every selected pen stroke and shape, or null if mixed. */
    fun selectionLineStyle(): LineStyle? = selection.mapNotNull { item ->
        item.stroke?.let { Brushes.lineStyleOf(it.brush.family) }
            ?: (item.element as? ShapeElement)?.let { s -> LineStyle.entries.firstOrNull { it.name == s.lineStyle } }
    }.distinct().singleOrNull()

    fun clearSelection() {
        if (selection.isEmpty() && hidden.isEmpty() && hiddenElements.isEmpty()) return
        if (sliderRotating) endRotatePreview(commit = true) // tapping away keeps the slider's rotation
        endTidyPreview(commit = true)
        if (crop != null) endCrop(commit = true)
        endImagePreview(commit = true)
        selection = emptyList()
        loopArea = null
        resetHiddenInk()
        hiddenElements.clear()
        redraw()
        onSelectionChanged()
    }

    /** The lasso's box when it last picked something, until that's changed or put down. */
    private var loopArea: RectF? = null
    /** A part of a printed PDF page circled with nothing of the user's in it (document coordinates). */
    private var printedArea: RectF? = null

    /** The printed page under a document point, or null (no page there, or not a PDF one). */
    protected open fun printedPageAt(docX: Float, docY: Float): RectF? = null

    fun printedAreaScreenRect(): RectF? = printedArea?.let { RectF(it).also { r -> docToScreen.mapRect(r) } }

    fun clearPrintedArea() {
        if (printedArea == null) return
        printedArea = null
        redraw()
        onSelectionChanged()
    }

    /** What "Send to notes" takes: a [picture] of a printed page, or copies of ink and objects; and where it's from. */
    class SendJob(
        val regionKey: String, val y: Float, val width: Float, val height: Float,
        val picture: ((CanvasStrokeRenderer) -> Bitmap)?, val strokes: List<Stroke>, val elements: List<Element>,
    )

    fun sendJob(): SendJob? {
        val base = printedArea ?: if (selection.isEmpty()) return null else selectionBounds
        val key = printedArea?.let { viewAnchorKey(it.centerX(), it.centerY()) } ?: selection.firstOrNull()?.key ?: return null
        val originY = region(key, create = false)?.originY ?: 0f
        val sheet = printedPageAt(base.centerX(), base.centerY())
        if (sheet != null) {
            // On a printed page: what the page shows there, print and ink together.
            val area = RectF(base).apply { if (printedArea == null) { loopArea?.let(::union); inset(-SHOT_PADDING, -SHOT_PADDING) } }
            if (!area.intersect(sheet)) return null
            val strokes = ArrayList<Triple<Stroke, Float, Float>>()
            val elements = ArrayList<Triple<Element, Float, Float>>()
            val r = RectF()
            for (region in regionsIn(area.left, area.top, area.right, area.bottom)) {
                region.elements.forEach { if (isLayerVisible(it) && RectF.intersects(ElementGeometry.bounds(it, region.originX, region.originY, r), area)) elements += Triple(it, region.originX, region.originY) }
                region.strokes.forEach { if (isLayerVisible(it) && SelectionMath.bounds(it, region.originX, region.originY, r) && RectF.intersects(r, area)) strokes += Triple(it, region.originX, region.originY) }
            }
            return SendJob(key, area.top - originY, area.width(), area.height(), imageJob(area, strokes, elements, includeBackground = true), emptyList(), emptyList())
        }
        val (strokes, elements) = copiedSelection()
        return SendJob(key, base.top - originY, base.width(), base.height(), null, strokes, elements)
    }

    private fun setSelection(items: List<Selected>) {
        if (items.isNotEmpty()) endShapeEdit()
        selection = if (layerPolicy.notesOnly) items else items.filter(::isOnWritableLayer)
        recomputeSelectionBounds()
        redraw()
        onSelectionChanged()
    }

    /** Bounds of one selected item in document coordinates. */
    private fun itemBounds(item: Selected, out: RectF): Boolean {
        val region = region(item.key, create = false) ?: return false
        item.stroke?.let { return SelectionMath.bounds(it, region.originX, region.originY, out) }
        item.element?.let { ElementGeometry.bounds(it, region.originX, region.originY, out); return true }
        return false
    }

    private fun recomputeSelectionBounds() {
        val r = RectF()
        var first = true
        for (item in selection) {
            if (!itemBounds(item, r)) continue
            if (first) selectionBounds.set(r) else selectionBounds.union(r)
            first = false
        }
        if (first) selection = emptyList()
    }

    private fun startSelectGesture(event: MotionEvent, index: Int, stylus: Boolean) {
        activePointerId = event.getPointerId(index)
        activeIsStylus = stylus
        val x = event.getX(index)
        val y = event.getY(index)
        gestureStartX = toDocX(x)
        gestureStartY = toDocY(y)
        gestureMoved = false
        lassoLetsGo = selection.isNotEmpty()

        if (selection.isNotEmpty()) {
            val handle = if (selectionHeld()) null else hitHandle(x, y)
            if (handle != null) {
                beginTransform(handle)
                return
            }
            clearSelection()
        }
        // Start a new lasso.
        mode = Mode.LASSO
        lassoCount = 0
        addLassoPoint(gestureStartX, gestureStartY)
        redraw()
    }

    private enum class Handle { MOVE, ROTATE, TOP_LEFT, TOP_RIGHT, BOTTOM_RIGHT, BOTTOM_LEFT, TEXT_LEFT, TEXT_RIGHT }

    /** Selection frame on screen, padded so handles sit just outside the ink. */
    private fun screenFrame(out: RectF) {
        out.set(selectionBounds)
        docToScreen.mapRect(out)
        out.inset(-FRAME_PAD_DP * density, -FRAME_PAD_DP * density)
    }

    private fun hitHandle(x: Float, y: Float): Handle? {
        val f = RectF().also(::screenFrame)
        val touch = HANDLE_TOUCH_DP * density
        fun near(px: Float, py: Float) = hypot(x - px, y - py) <= touch
        // The sides of a text box, unless a corner is nearer (on a low box they're close together).
        textSides()?.let { s ->
            val left = hypot(x - s[0], y - s[1])
            val right = hypot(x - s[2], y - s[3])
            val corner = minOf(minOf(hypot(x - f.left, y - f.top), hypot(x - f.right, y - f.top)), minOf(hypot(x - f.right, y - f.bottom), hypot(x - f.left, y - f.bottom)))
            if (minOf(left, right) <= minOf(touch, corner)) return if (left < right) Handle.TEXT_LEFT else Handle.TEXT_RIGHT
        }
        return when {
            near(f.centerX(), f.top - ROTATE_HANDLE_DP * density) -> Handle.ROTATE
            near(f.left, f.top) -> Handle.TOP_LEFT
            near(f.right, f.top) -> Handle.TOP_RIGHT
            near(f.right, f.bottom) -> Handle.BOTTOM_RIGHT
            near(f.left, f.bottom) -> Handle.BOTTOM_LEFT
            f.contains(x, y) -> Handle.MOVE
            else -> null
        }
    }

    // Pulling a text box's side: it gets wider or narrower and its text wraps again, the letters stay as they are.

    private class TextWidth(val key: String, val original: TextElement, val side: Int, val startX: Float)
    private var textWidth: TextWidth? = null
    private val textSidePoints = FloatArray(4)

    /** Where the two side handles are on screen (left x, y, right x, y), if just one text box is selected. */
    private fun textSides(): FloatArray? {
        val item = selection.singleOrNull() ?: return null
        val e = item.element as? TextElement ?: return null
        val region = region(item.key, create = false) ?: return null
        val a = Math.toRadians(e.rotation.toDouble())
        val out = e.width / 2 + FRAME_PAD_DP * density / scale
        val dx = (out * cos(a)).toFloat()
        val dy = (out * sin(a)).toFloat()
        val x = e.cx + region.originX
        val y = e.cy + region.originY
        textSidePoints[0] = x - dx; textSidePoints[1] = y - dy; textSidePoints[2] = x + dx; textSidePoints[3] = y + dy
        docToScreen.mapPoints(textSidePoints)
        return textSidePoints
    }

    /** A document point along the box's own width, from its centre. */
    private fun alongText(e: TextElement, x: Float, y: Float, region: RegionAccess): Float {
        val a = Math.toRadians(e.rotation.toDouble())
        return ((x - region.originX - e.cx) * cos(a) + (y - region.originY - e.cy) * sin(a)).toFloat()
    }

    private fun beginTextWidth(side: Int) {
        val item = selection.single()
        val e = item.element as TextElement
        val region = region(item.key, create = false) ?: return
        textWidth = TextWidth(item.key, e, side, alongText(e, gestureStartX, gestureStartY, region))
        mode = Mode.TEXT_WIDTH
        redraw()
        onSelectionChanged()
    }

    private fun moveTextWidth(event: MotionEvent) {
        val t = textWidth ?: return
        val index = event.findPointerIndex(activePointerId)
        val region = region(t.key, create = false) ?: return
        if (index < 0) return
        val x = toDocX(event.getX(index))
        val y = toDocY(event.getY(index))
        if (!gestureMoved && hypot(x - gestureStartX, y - gestureStartY) * scale > TOUCH_SLOP_DP * density) gestureMoved = true
        if (!gestureMoved) return
        showTextWidth(t, t.original.let { e ->
            val width = e.width + t.side * (alongText(e, x, y, region) - t.startX)
            val doc = e.copy(cx = e.cx + region.originX, cy = e.cy + region.originY)
            TextFit.widened(e, t.side, TextFit.onColumn(doc, t.side, width, textGuideAt(doc.cx, doc.cy - doc.height / 2 + 1f)))
        })
    }

    private fun showTextWidth(t: TextWidth, e: TextElement) {
        val region = region(t.key, create = false) ?: return
        val i = region.elements.indexOfFirst { it.id == e.id }
        if (i < 0 || isHeld(region.elements[i])) return
        region.elements[i] = e
        selection = listOf(Selected(t.key, element = e))
        recomputeSelectionBounds()
        redraw()
    }

    private fun endTextWidth(commit: Boolean) {
        val t = textWidth ?: return
        textWidth = null
        val now = selection.singleOrNull()?.element as? TextElement
        if (!commit || now == null) showTextWidth(t, t.original)
        else if (now != t.original) ChangeSet().apply { removeElement(t.key, t.original); addElement(t.key, now) }.commit()
        redraw()
        onSelectionChanged()
    }

    /** The paper's lines a text box at a document point can stand on; null on paper without any. */
    abstract fun textGuideAt(docX: Float, docY: Float): TextGuide?

    /** The text box [id], if it's on the visible part of the page, with its region key. */
    fun visibleText(id: String): Pair<String, TextElement>? =
        regionsIn(toDocX(0f), toDocY(0f), toDocX(width.toFloat()), toDocY(height.toFloat()))
            .firstNotNullOfOrNull { r -> r.elements.firstOrNull { it.id == id && !isHeld(it) }?.let { it as? TextElement }?.let { r.key to it } }

    /** Own fonts came or went: text boxes look different. */
    fun fontsChanged() = redraw()

    private fun beginTransform(handle: Handle) {
        if (handle == Handle.TEXT_LEFT || handle == Handle.TEXT_RIGHT) { beginTextWidth(if (handle == Handle.TEXT_LEFT) -1 else 1); return }
        live.reset()
        liveSizeScale = 1f
        liveAngle = 0f
        val b = selectionBounds
        mode = when (handle) {
            Handle.MOVE -> Mode.MOVE
            Handle.ROTATE -> Mode.ROTATE
            else -> Mode.SCALE
        }
        when (handle) {
            Handle.ROTATE -> { anchorX = b.centerX(); anchorY = b.centerY() }
            // Resize about the opposite corner.
            Handle.TOP_LEFT -> { anchorX = b.right; anchorY = b.bottom }
            Handle.TOP_RIGHT -> { anchorX = b.left; anchorY = b.bottom }
            Handle.BOTTOM_RIGHT -> { anchorX = b.left; anchorY = b.top }
            Handle.BOTTOM_LEFT -> { anchorX = b.right; anchorY = b.top }
            Handle.MOVE, Handle.TEXT_LEFT, Handle.TEXT_RIGHT -> Unit
        }
        startDistance = hypot(gestureStartX - anchorX, gestureStartY - anchorY).coerceAtLeast(0.01f)
        // Several shapes moved together line up with the rest, like one alone does.
        val shapes = selection.mapNotNull { (it.element as? ShapeElement)?.id }
        aim = if (handle == Handle.MOVE && shapes.size == selection.size) Aim(snapTargets(0f, 0f, shapes.toSet())) else null
        aimed = null
        liftSelection()
        redraw()
        onSelectionChanged()
    }

    private fun moveTransform(event: MotionEvent) {
        val index = event.findPointerIndex(activePointerId)
        if (index < 0) return
        val x = toDocX(event.getX(index))
        val y = toDocY(event.getY(index))
        if (!gestureMoved && hypot(x - gestureStartX, y - gestureStartY) * scale > TOUCH_SLOP_DP * density) gestureMoved = true
        if (!gestureMoved) return
        when (mode) {
            Mode.MOVE -> {
                val a = aim
                if (a == null) live.setTranslate(x - gestureStartX, y - gestureStartY) else {
                    val b = selectionBounds
                    val now = a.move(SnapEngine.ofBox(b.left, b.top, b.right, b.bottom), x - gestureStartX, y - gestureStartY, SnapEngine.TOLERANCE_DP * density / scale)
                    aimed = now
                    live.setTranslate(now.x, now.y)
                }
            }
            Mode.SCALE -> if (keepAspect) {
                liveSizeScale = (hypot(x - anchorX, y - anchorY) / startDistance).coerceIn(0.1f, 10f)
                live.setScale(liveSizeScale, liveSizeScale, anchorX, anchorY)
            } else {
                // Each side follows the pointer by itself; a line that lies flat only gets longer.
                fun by(now: Float, start: Float, still: Float) = if (abs(start - still) < 1f) 1f else ((now - still) / (start - still)).coerceIn(0.1f, 10f)
                val sx = by(x, gestureStartX, anchorX)
                val sy = by(y, gestureStartY, anchorY)
                liveSizeScale = Stretch.even(sx, sy)
                live.setScale(sx, sy, anchorX, anchorY)
            }
            Mode.ROTATE -> {
                val start = Math.toDegrees(atan2(gestureStartY - anchorY, gestureStartX - anchorX).toDouble())
                val now = Math.toDegrees(atan2(y - anchorY, x - anchorX).toDouble())
                var angle = normalizeDegrees((now - start).toFloat())
                // Snap to multiples of 45° when close.
                val snap = (angle / 45f).roundToInt() * 45f
                if (abs(angle - snap) < SNAP_DEGREES) angle = snap
                liveAngle = angle
                live.setRotate(angle, anchorX, anchorY)
            }
            else -> Unit
        }
        redraw()
    }

    private fun endTransform(commit: Boolean) {
        val apply = commit && gestureMoved
        aim = null
        aimed = null
        resetHiddenInk()
        hiddenElements.clear()
        if (apply) applyTransform(Matrix(live), liveSizeScale) else redraw()
        live.reset()
        onSelectionChanged()
    }

    // Rotation from the selection bar's slider: a live preview, applied when the slider closes.
    private var sliderRotating = false

    /** Starts rotating the selection with the slider (nothing changes until [endRotatePreview]). */
    fun beginRotatePreview() {
        if (selection.isEmpty() || sliderRotating || selectionHeld()) return
        sliderRotating = true
        live.reset()
        liveAngle = 0f
        anchorX = selectionBounds.centerX()
        anchorY = selectionBounds.centerY()
        liftSelection()
        redraw()
    }

    /** Shows the selection turned [degrees] clockwise about its centre (0–360). */
    fun setRotatePreview(degrees: Float) {
        if (!sliderRotating) return
        liveAngle = degrees
        live.setRotate(degrees, anchorX, anchorY)
        redraw()
    }

    /** Ends the slider: applies the rotation (one undo step), or puts it back with [commit] = false. */
    fun endRotatePreview(commit: Boolean) {
        if (!sliderRotating) return
        sliderRotating = false
        resetHiddenInk()
        hiddenElements.clear()
        val angle = liveAngle
        val m = Matrix(live)
        live.reset()
        liveAngle = 0f
        if (commit && angle % 360f != 0f) applyTransform(m, 1f) else redraw()
        onSelectionChanged()
    }

    // ---- Tidy up (handwriting) -----------------------------------------------------------------

    /** How each selected item moves when fully tidy (null = stays), while the Tidy up slider is open. */
    private var tidyMoves: List<Tidy.Move?>? = null
    private var tidyStrength = 0f
    /** Strokes of resized words with a pen width that makes up for the resizing, by index (and that size in 1/20ths). */
    private val tidyInk = HashMap<Int, Pair<Int, Stroke>>()

    /**
     * Works out how to tidy the selected handwriting and starts its live preview (nothing changes
     * until [endTidyPreview]). Highlighter and link or task marks go along with the words they're
     * on; other objects stay. False if there are no lines of writing in the selection.
     */
    fun beginTidyPreview(): Boolean {
        if (tidyMoves != null) return true
        if (selectionHeld()) return false
        val point = StrokeInput()
        val inks = arrayOfNulls<Tidy.Ink>(selection.size)
        val origins = selection.map { region(it.key, create = false) }
        selection.forEachIndexed { i, item ->
            val inputs = item.stroke?.inputs ?: return@forEachIndexed
            val o = origins[i] ?: return@forEachIndexed
            if (inputs.size == 0) return@forEachIndexed
            val xs = FloatArray(inputs.size)
            val ys = FloatArray(inputs.size)
            for (k in xs.indices) { inputs.populate(k, point); xs[k] = point.x + o.originX; ys[k] = point.y + o.originY }
            inks[i] = Tidy.Ink(xs, ys)
        }
        val pens = selection.indices.filter { i -> inks[i] != null && !Brushes.isHighlighter(selection[i].stroke!!.brush.family) }
        val plan = Tidy.plan(pens.map { inks[it]!! }, ::printedLinesAt, ::writingEdgeAt)
        if (plan.lineCount == 0) return false
        val moves = arrayOfNulls<Tidy.Move>(selection.size)
        pens.forEachIndexed { k, i -> moves[i] = plan.moves[k] }
        selection.forEachIndexed { i, item ->
            val o = origins[i] ?: return@forEachIndexed
            val at = when (val e = item.element) {
                is io.github.parthkinkar.openink.model.LinkMarkElement -> LinkMarks.circleCenter(e)
                is io.github.parthkinkar.openink.model.TaskMarkElement -> TaskMarks.circleCenter(e)
                else -> null
            }
            if (at != null) moves[i] = plan.follow(at.first + o.originX, at.second + o.originY, 40f)
            else if (i !in pens) inks[i]?.let { moves[i] = plan.follow(it, 8f) }
        }
        tidyMoves = moves.toList()
        tidyStrength = 0f
        resetHiddenInk()
        hiddenElements.clear()
        selection.forEachIndexed { i, item ->
            if (moves[i] == null) return@forEachIndexed
            item.stroke?.let { hidden += it }
            item.element?.let { hiddenElements += it.id }
        }
        redraw()
        return true
    }

    /** Shows the writing tidied by [strength]: 0 = as written, 1 = fully. */
    fun setTidyPreview(strength: Float) {
        if (tidyMoves == null) return
        tidyStrength = strength.coerceIn(0f, 1f)
        redraw()
    }

    /** Ends the slider: keeps the tidied writing (one undo step), or puts it back with [commit] = false. */
    fun endTidyPreview(commit: Boolean) {
        val moves = tidyMoves ?: return
        tidyMoves = null
        tidyInk.clear()
        resetHiddenInk()
        hiddenElements.clear()
        if (commit && tidyStrength > 0f) {
            val t = tidyStrength
            applyTransforms { i -> moves[i]?.let { tidyMatrix(it, t) } }
        } else redraw()
        onSelectionChanged()
    }

    /** The stroke to draw for item [index] while tidying: resizing a word must not make its lines bolder. */
    private fun tidyPreviewStroke(index: Int, stroke: Stroke): Stroke {
        val m = tidyMoves?.getOrNull(index) ?: return stroke
        val step = ((1 + (m.scale - 1) * tidyStrength) * 20).roundToInt()
        if (step == 20) return stroke
        tidyInk[index]?.let { (at, ink) -> if (at == step) return ink }
        val b = stroke.brush
        return stroke.copy(b.copy(size = (b.size * 20f / step).coerceIn(0.05f, 400f))).also { tidyInk[index] = step to it }
    }

    private fun tidyMatrix(m: Tidy.Move, t: Float) = Matrix().apply {
        val s = 1 + (m.scale - 1) * t
        setScale(s, s, m.px, m.py)
        postRotate(m.degrees * t, m.px, m.py)
        postTranslate(m.dx * t, m.dy * t)
    }

    /**
     * Copies the selection a little down and to the right and selects the copy, ready to drag
     * anywhere. Objects get new ids. One undo step.
     */
    fun duplicateSelection() {
        if (selection.isEmpty()) return
        val shift = Matrix().apply { setTranslate(DUPLICATE_OFFSET_PT, DUPLICATE_OFFSET_PT) }
        val changes = ChangeSet()
        val copies = ArrayList<Selected>(selection.size)
        val r = RectF()
        val center = FloatArray(2)
        // What a table takes along is copied with it. Copies stay on the layer of the original.
        val items = selection.filter(::isOnWritableLayer)
        val also = ridersOf(items)
        val fresh = newIds((items + also).mapNotNull { it.element })
        val ids = HashMap<String, String>()
        val homes = HashMap<String, RegionAccess>() // where each copied object went
        // Objects first: ink in table cells belongs to the copy of its table.
        for (item in items + also) {
            val from = region(item.key, create = false) ?: continue
            val e = item.element ?: continue
            if (!itemBounds(item, r)) continue
            center[0] = r.centerX() + DUPLICATE_OFFSET_PT; center[1] = r.centerY() + DUPLICATE_OFFSET_PT
            val to = regionForNewStroke(center[0], center[1]) ?: from
            val copy = ElementGeometry.transformed(e, from.originX, from.originY, shift, to.originX, to.originY).renewed(fresh).let { if (it is TextElement && it.snap) onLines(it, to) else it }
            ids[e.id] = copy.id
            homes[e.id] = to
            to.elements.add(copy)
            changes.addElement(to.key, copy)
            copies += Selected(to.key, element = copy)
        }
        for ((index, item) in (items + also).withIndex()) {
            val from = region(item.key, create = false) ?: continue
            val s = item.stroke ?: continue
            if (!itemBounds(item, r)) continue
            val to = InkMarks.cellOf(s)?.let { homes[it.tableId] }
                ?: regionForNewStroke(r.centerX() + DUPLICATE_OFFSET_PT, r.centerY() + DUPLICATE_OFFSET_PT) ?: from
            val copy = SelectionMath.transformed(s, from.originX, from.originY, shift, 1f, to.originX, to.originY) ?: continue
            adopt(copy, ids, to)
            to.strokes.add(copy)
            changes.add(to.key, copy)
            if (index < items.size) copies += Selected(to.key, stroke = copy)
        }
        changes.commit()
        setSelection(copies)
    }

    // ---- Locking ----------------------------------------------------------------------------------

    private fun isLocked(item: Selected) = item.element?.locked ?: item.stroke?.let(InkMarks::isLocked) ?: false

    /** Something that's selected is locked. */
    fun selectionLocked() = selection.any(::isLocked)

    /** Locked things were picked on purpose: the lasso is set to pick them ([lassoLocked]). */
    private val freesLocked get() = lassoLocked && tool == Tool.LASSO

    /** What's selected is locked and stays as it is: it can only be copied, pictured or unlocked. */
    fun selectionHeld() = selection.any { !isOnWritableLayer(it) } || !freesLocked && selectionLocked()

    /** The same for one object. */
    fun isHeld(e: Element) = !isLayerWritable(e) || e.locked && !freesLocked

    /** [items] locked, or not any more; what they are after that. One undo step. */
    private fun withLock(items: List<Selected>, on: Boolean): List<Selected> {
        val changes = ChangeSet()
        val result = items.map { item ->
            if (!isOnWritableLayer(item) || isLocked(item) == on) return@map item
            val region = region(item.key, create = false) ?: return@map item
            item.element?.let { e ->
                val i = region.elements.indexOf(e)
                if (i < 0 || !isLayerWritable(region.elements[i])) return@map item
                val new = e.withLock(on)
                region.elements[i] = new
                changes.removeElement(item.key, e, i)
                changes.addElement(item.key, new, i)
                return@map Selected(item.key, element = new)
            }
            val s = item.stroke ?: return@map item
            val i = region.strokes.indexOf(s)
            if (i < 0 || !isLayerWritable(s)) return@map item
            // A new stroke, so undo brings back one without the lock.
            val new = InkMarks.copyOf(s).also { InkMarks.setLocked(it, on) }
            // Its table may have moved on without it.
            if (!on) settle(new, region)
            region.strokes[i] = new
            changes.remove(item.key, s)
            changes.add(item.key, new)
            Selected(item.key, stroke = new)
        }
        changes.commit()
        return result
    }

    /** Locks what's selected or unlocks it. One undo step. */
    fun lockSelection(on: Boolean) {
        if (selection.isNotEmpty()) setSelection(withLock(selection.toList(), on))
    }

    /** Unlocks the table picked with the table tool. */
    fun unlockSelectedTable() {
        val (key, t) = selectedTable() ?: return
        withLock(listOf(Selected(key, element = t)), false)
        onTableSelectionChanged()
        redraw()
    }

    /** Rotates the selection by [degrees] about its centre (positive = clockwise). */
    fun rotateSelection(degrees: Float) {
        if (selection.isEmpty() || degrees % 360f == 0f) return
        applyTransform(Matrix().apply { setRotate(degrees, selectionBounds.centerX(), selectionBounds.centerY()) }, 1f)
    }

    /** Flips the selection in place, left to right ([horizontal]) or top to bottom (see [Flip]). One undo step. */
    fun flipSelection(horizontal: Boolean) {
        val area = RectF()
        val r = RectF()
        // Ticks and link badges stick out beside their ink: they'd push it aside.
        for (item in selection) if (!Flip.isMark(item.element) && itemBounds(item, r)) { if (area.isEmpty) area.set(r) else area.union(r) }
        if (area.isEmpty) area.set(selectionBounds)
        applyTransform(
            Matrix().apply { setScale(if (horizontal) -1f else 1f, if (horizontal) 1f else -1f, area.centerX(), area.centerY()) }, 1f,
        )
    }

    /**
     * Moves/resizes/rotates the selection for real. Strokes are rebuilt from their pen samples,
     * objects get a new box; each item moves to whichever region (page or tile) it now sits in.
     * One undo step.
     */
    private fun applyTransform(transform: Matrix, sizeScale: Float) = applyTransforms(sizeScale) { transform }

    // ---- Front and back, lining up ------------------------------------------------------------------

    /** Some selected object can be put in front of others or behind them (ink always lies on top). */
    fun selectionReorders() = selection.any { it.element != null }

    /** Reorders objects within their own layer; the notebook layer order is independent. One undo step. */
    fun reorderSelection(front: Boolean) {
        if (selectionHeld()) return
        val changes = ChangeSet()
        for ((key, items) in selection.filter { it.element != null }.groupBy { it.key }) {
            val region = region(key, create = false) ?: continue
            val requested = items.mapTo(HashSet()) { it.element!!.id }
            val old = region.elements.toList()
            // Revalidate actual objects, not the snapshots held by a stale selection.
            val ids = old.filter { it.id in requested && !isHeld(it) && isLayerVisible(it) }.mapTo(HashSet()) { it.id }
            if (ids.isEmpty()) continue
            fun arrange(objects: List<Element>): List<Element> =
                reordered(objects, front, { it is io.github.parthkinkar.openink.model.PdfPageElement && it.id !in ids }) { it.id in ids }
            val changedIds = HashSet<String>()
            val new = if (layerPolicy.notesOnly) {
                // Preserve the exact traditional order and history for an ordinary notebook.
                changedIds.addAll(ids)
                arrange(old)
            } else {
                val output = old.toMutableList()
                val slots = old.indices.filter { isLayerVisible(old[it]) && isLayerWritable(old[it]) && (!old[it].locked || old[it].id in ids) }
                    .groupBy { layerPolicy.resolve(old[it].layerId) }
                for (indices in slots.values) {
                    val original = indices.map { old[it] }
                    if (original.none { it.id in ids }) continue
                    val ordered = arrange(original)
                    if (ordered.map { it.id } == original.map { it.id }) continue
                    // Keep every slot of other layers exactly as-is. Record every object of
                    // the changed layer, not just selected ones, for exact indexed undo/redo.
                    indices.forEachIndexed { i, at -> output[at] = ordered[i] }
                    original.forEach { changedIds += it.id }
                }
                output
            }
            if (new.map { it.id } == old.map { it.id }) continue
            region.elements.clear()
            region.elements.addAll(new)
            old.forEachIndexed { i, e -> if (e.id in changedIds) changes.removeElement(key, e, i) }
            new.forEachIndexed { i, e -> if (e.id in changedIds) changes.addElement(key, e, i) }
        }
        changes.commit(updateLinks = layerPolicy.notesOnly)
        onSelectionChanged()
    }

    /** What stays together when things are lined up, by index in the selection: an object with its badge, and all the loose ink. */
    private fun alignUnits(): List<List<Int>> {
        val ids = selection.mapNotNullTo(HashSet()) { it.element?.id }
        return selection.indices.groupBy { i ->
            when (val e = selection[i].element) {
                null -> ""
                is io.github.parthkinkar.openink.model.LinkMarkElement -> e.members.firstOrNull { it in ids } ?: ""
                is io.github.parthkinkar.openink.model.TaskMarkElement -> ""
                else -> e.id
            }
        }.values.toList()
    }

    /** Lining up would do something: there are several things, or one on a page. */
    fun selectionAligns() = alignUnits().size.let { n -> n > 1 || n == 1 && regionWidth(selection.first().key) != null }

    /** Lines the selected things up with each other; a single one with its page. One undo step. */
    fun alignSelection(to: AlignTo) {
        val units = alignUnits()
        val r = RectF()
        fun box(unit: List<Int>): LinkBox? {
            // Ticks and link badges stick out beside what they belong to.
            val own = unit.filter { !Flip.isMark(selection[it].element) }.ifEmpty { unit }
            return own.mapNotNull { i ->
                val e = selection[i].element
                val origin = regionOrigin(selection[i].key)
                if (e is ShapeElement && e.shape in ShapeHandles.STRAIGHT && origin != null) {
                    // From end to end: the box of a slanted line is wider than the line, by the room for its arrow head.
                    val (p, q) = ShapeHandles.end(e, 0) to ShapeHandles.end(e, 1)
                    LinkBox(minOf(p.x, q.x) + origin.first, minOf(p.y, q.y) + origin.second, maxOf(p.x, q.x) + origin.first, maxOf(p.y, q.y) + origin.second)
                } else if (itemBounds(selection[i], r)) LinkBox(r.left, r.top, r.right, r.bottom) else null
            }.reduceOrNull(LinkBox::union)
        }
        val boxes = units.map(::box)
        val all = boxes.filterNotNull().reduceOrNull(LinkBox::union) ?: return
        val within = if (units.size > 1) all else {
            val key = selection.first().key
            val (x, y) = regionOrigin(key) ?: return
            val w = regionWidth(key) ?: return
            val h = regionHeight(key) ?: return
            LinkBox(x + PAGE_EDGE_PT, y + PAGE_EDGE_PT, x + w - PAGE_EDGE_PT, y + h - PAGE_EDGE_PT)
        }
        val moves = arrayOfNulls<Matrix>(selection.size)
        units.forEachIndexed { u, unit ->
            val (dx, dy) = to.shift(boxes[u] ?: return@forEachIndexed, within)
            if (abs(dx) > 0.01f || abs(dy) > 0.01f) Matrix().apply { setTranslate(dx, dy) }.let { m -> unit.forEach { moves[it] = m } }
        }
        if (moves.any { it != null }) applyTransforms { moves[it] }
    }

    /** [applyTransform] with its own transform for each selected item (by index; null = it stays). */
    private fun applyTransforms(sizeScale: Float = 1f, transformOf: (Int) -> Matrix?) {
        if (selectionHeld()) return redraw()
        val changes = ChangeSet()
        val result = arrayOfNulls<Selected>(selection.size)
        val r = RectF()
        val center = FloatArray(2)
        fun target(transform: Matrix, from: RegionAccess): RegionAccess {
            center[0] = r.centerX(); center[1] = r.centerY()
            transform.mapPoints(center)
            return regionForNewStroke(center[0], center[1]) ?: from
        }
        /** A moved table: where its cells' ink goes with it. */
        class Carried(val source: TableElement, val move: InkMove, val to: RegionAccess, val mirror: ((CellAnchor) -> Matrix)?)
        val tables = HashMap<String, Carried>()
        val also = ridersOf(selection, automaticEdit = true)
        // Objects first: ink in table cells follows its table. In a flip it's mirrored in its cell, which may have changed places.
        for ((index, item) in selection.withIndex()) {
            val from = region(item.key, create = false) ?: continue
            val element = item.element ?: continue
            if (!itemBounds(item, r)) continue
            val transform = transformOf(index)
            if (transform == null) { result[index] = item; continue }
            val to = target(transform, from)
            val moved = ElementGeometry.transformed(element, from.originX, from.originY, transform, to.originX, to.originY)
                // Text that snaps to the paper's lines finds them again where it lands.
                .let { if (it is TextElement && it.snap) onLines(it, to) else it }
            from.elements.remove(element)
            to.elements.add(moved)
            changes.removeElement(from.key, element)
            changes.addElement(to.key, moved)
            result[index] = Selected(to.key, element = moved)
            if (element is TableElement && moved is TableElement) {
                fun inDoc(t: TableElement, region: RegionAccess) = t.copy(cx = t.cx + region.originX, cy = t.cy + region.originY)
                val old = inDoc(element, from)
                val new = inDoc(moved, to)
                val mirror = if (!SelectionMath.mirrors(transform)) null else { anchor: CellAnchor ->
                    val v = FloatArray(9).also(transform::getValues)
                    val sideways = v[Matrix.MSCALE_X] < 0f
                    CellInk.flipped(old, new, anchor)?.let { (a, b) ->
                        Matrix().apply {
                            setTranslate(-a.first, -a.second)
                            postScale(if (sideways) -1f else 1f, if (sideways) 1f else -1f)
                            postTranslate(b.first, b.second)
                        }
                    } ?: transform
                }
                tables[element.id] = Carried(element, CellInk.follow(old, new), to, mirror)
            }
        }
        for ((index, item) in (selection + also).withIndex()) {
            val from = region(item.key, create = false) ?: continue
            val stroke = item.stroke ?: continue
            if (!itemBounds(item, r)) continue
            val carried = InkMarks.cellOf(stroke)?.let { tables[it.tableId] }?.takeIf { canCarryCellInk(stroke, it.source) }
            val moved: Stroke
            val to: RegionAccess
            if (carried != null) {
                to = carried.to
                val anchor = InkMarks.cellOf(stroke) ?: continue
                val move = carried.move
                moved = if (carried.mirror != null) SelectionMath.transformed(stroke, from.originX, from.originY, carried.mirror.invoke(anchor), 1f, to.originX, to.originY) ?: continue
                else SelectionMath.transformed(stroke, from.originX, from.originY, matrixOf(move), move.scale, to.originX, to.originY) ?: continue
                InkMarks.setCell(moved, anchor.scaled(move.scale))
            } else {
                if (index >= selection.size) continue
                val transform = transformOf(index)
                if (transform == null) { result[index] = item; continue }
                to = target(transform, from)
                moved = SelectionMath.transformed(stroke, from.originX, from.originY, transform, sizeScale, to.originX, to.originY) ?: continue
                settle(moved, to)
            }
            from.strokes.remove(stroke)
            to.strokes.add(moved)
            changes.remove(from.key, stroke)
            changes.add(to.key, moved)
            if (index < selection.size) result[index] = Selected(to.key, stroke = moved)
        }
        changes.commit()
        setSelection(result.filterNotNull())
    }

    /** A text box in [region] put on the lines of the paper there. */
    private fun onLines(e: TextElement, region: RegionAccess): TextElement {
        val doc = e.copy(cx = e.cx + region.originX, cy = e.cy + region.originY)
        return TextFit.snapped(doc, textGuideAt(doc.cx, doc.cy - doc.height / 2 + 1f)).let { it.copy(cx = it.cx - region.originX, cy = it.cy - region.originY) }
    }

    /**
     * Changes the look of each selected item: [stroke] gives a stroke's new brush, [element] an
     * object's new version (return the same instance for "no change"). Items keep their place in
     * the drawing order. One undo step.
     */
    private fun restyle(stroke: (Brush) -> Brush, element: (Element) -> Element) {
        if (selectionHeld()) return
        val changes = ChangeSet()
        val result = ArrayList<Selected>(selection.size)
        for (item in selection) {
            if (!isWritable(item)) continue
            val region = region(item.key, create = false) ?: continue
            val s = item.stroke
            val e = item.element
            if (s != null) {
                val brush = stroke(s.brush)
                if (brush == s.brush) { result += item; continue }
                val restyled = InkMarks.carry(s, s.copy(brush))
                val i = region.strokes.indexOf(s)
                if (i < 0) continue
                region.strokes[i] = restyled
                changes.remove(item.key, s)
                changes.add(item.key, restyled)
                result += Selected(item.key, stroke = restyled)
            } else if (e != null) {
                val restyled = element(e)
                if (restyled === e) { result += item; continue }
                val i = region.elements.indexOf(e)
                if (i < 0) continue
                region.elements[i] = restyled
                changes.removeElement(item.key, e)
                changes.addElement(item.key, restyled)
                result += Selected(item.key, element = restyled)
            }
        }
        changes.commit()
        setSelection(result)
    }

    fun recolorSelection(colorArgb: Int) = restyle(
        stroke = { Brushes.recolor(it, colorArgb) },
        element = { e ->
            when (e) {
                is TextElement -> e.copy(colorArgb = colorArgb)
                is StickyElement -> e.copy(textArgb = colorArgb)
                is TapeElement -> e.copy(color = colorArgb or 0xFF000000.toInt())
                is TableElement -> Tables.bordered(e, argb = colorArgb)
                is ShapeElement -> e.copy(strokeArgb = colorArgb)
                // A picture's colour is its border's; picking one adds a thin border if it had none.
                is ImageElement -> e.copy(borderArgb = colorArgb, borderWidth = if (e.borderWidth > 0f) e.borderWidth else IMAGE_BORDER_WIDTHS[1])
                else -> e
            }
        },
    )

    /** [index] into [Brushes.selectionWidths]. Shapes use the pen width. */
    fun setSelectionWidth(index: Int) {
        val (pen, highlighter) = Brushes.selectionWidths[index]
        restyle(
            stroke = { it.copy(size = if (Brushes.isHighlighter(it.family)) highlighter else pen) },
            element = { e ->
                when (e) {
                    is ShapeElement -> e.copy(strokeWidth = pen * 1.2f)
                    is ImageElement -> e.copy(borderWidth = IMAGE_BORDER_WIDTHS[index])
                    is TableElement -> Tables.bordered(e, width = pen)
                    else -> e
                }
            },
        )
    }

    /** Removes the border of selected pictures. */
    fun removeImageBorders() = restyle(stroke = { it }, element = { e -> if (e is ImageElement && e.borderWidth > 0f) e.copy(borderWidth = 0f) else e })

    // ---- Pictures in the selection: live previews and cropping ----------------------------------

    fun selectionHasImages() = selection.any { it.element is ImageElement }
    fun selectionCount() = selection.size
    /** Tapes alone are selected: Thickness is then how wide the strips are. */
    fun selectionOnlyTapes() = selection.isNotEmpty() && selection.all { it.element is TapeElement }
    fun selectedTape(): TapeElement? = selection.firstNotNullOfOrNull { it.element as? TapeElement }
    fun selectionOnlyImages() = selection.isNotEmpty() && selection.all { it.element is ImageElement }
    /** The first selected picture (for the sliders' starting values). */
    fun selectedImage(): ImageElement? = selection.firstNotNullOfOrNull { it.element as? ImageElement }

    /** Selected objects before a slider started: element id → (region key, element). */
    private var imagePreviewOriginals: Map<String, Pair<String, Element>>? = null

    /** Starts a live change of the selected objects (corner radius, opacity, outer border sliders). */
    fun beginImagePreview() {
        if (imagePreviewOriginals != null || selectionHeld()) return
        imagePreviewOriginals = selection.mapNotNull { item -> item.element?.let { it.id to (item.key to it) } }.toMap()
    }

    /** Shows every selected picture changed by [change] (applied to its look before the slider started). */
    fun previewImages(change: (ImageElement) -> ImageElement) = previewElements { if (it is ImageElement) change(it) else it }

    /** Shows every selected object changed by [change] (applied to how it was before the slider started). */
    fun previewElements(change: (Element) -> Element) {
        val originals = imagePreviewOriginals ?: return
        selection = selection.map { item ->
            val e = item.element ?: return@map item
            val (_, original) = originals[e.id] ?: return@map item
            val region = region(item.key, create = false) ?: return@map item
            val changed = change(original)
            // A tape's thickness is its box's height, so that one comes from the change.
            val updated = changed.placed(e.cx, e.cy, e.width, if (e is TapeElement) changed.height else e.height, e.rotation)
            val i = region.elements.indexOfFirst { it.id == e.id }
            if (i >= 0 && !isHeld(region.elements[i])) {
                region.elements[i] = updated
                Selected(item.key, element = updated)
            } else item
        }
        recomputeSelectionBounds()
        redraw()
    }

    /** Ends the live change: one undo step ([commit]) or back to how they were. */
    fun endImagePreview(commit: Boolean) {
        val originals = imagePreviewOriginals ?: return
        imagePreviewOriginals = null
        val changes = ChangeSet()
        selection = selection.map { item ->
            val e = item.element ?: return@map item
            val (key, original) = originals[e.id] ?: return@map item
            if (e == original) return@map item
            val region = region(key, create = false) ?: return@map item
            if (commit) {
                changes.removeElement(key, original)
                changes.addElement(key, e)
                item
            } else {
                val i = region.elements.indexOfFirst { it.id == e.id }
                if (i >= 0) region.elements[i] = original
                Selected(key, element = original)
            }
        }
        recomputeSelectionBounds()
        if (commit) changes.commit() else redraw()
    }

    /** Cropping one picture: the full picture shows dimmed, with a frame the user drags. */
    private class CropSession(
        val key: String, val original: ImageElement,
        /** The whole, uncropped picture: size and centre (region coordinates). */
        val fullW: Float, val fullH: Float, val fullCx: Float, val fullCy: Float,
        /** The frame, as fractions of the picture the way it's shown (mirrored or not). */
        var l: Float, var t: Float, var r: Float, var b: Float,
    )
    private var crop: CropSession? = null
    private var cropHandle = 0 // 0 none, 1 TL, 2 TR, 3 BR, 4 BL, 5 L, 6 T, 7 R, 8 B, 9 move
    private var cropLastX = 0f
    private var cropLastY = 0f

    /** Called when cropping starts or ends (the editor shows Crop's buttons meanwhile). */
    var onCropChanged: (Boolean) -> Unit = {}
    val isCropping get() = crop != null

    /** Starts cropping the selected picture (exactly one picture selected). */
    fun beginCrop(): Boolean {
        if (crop != null) return true
        val item = selection.singleOrNull() ?: return false
        val e = item.element as? ImageElement ?: return false
        if (isHeld(e)) return false
        endImagePreview(commit = true)
        val fullW = e.width / (e.cropRight - e.cropLeft)
        val fullH = e.height / (e.cropBottom - e.cropTop)
        // Where the whole picture's centre is: the crop's centre, shifted back (in the picture's rotated frame).
        val dx = ((e.shownLeft + e.shownRight) / 2 - 0.5f) * fullW
        val dy = ((e.cropTop + e.cropBottom) / 2 - 0.5f) * fullH
        val a = Math.toRadians(e.rotation.toDouble())
        val fullCx = e.cx - (dx * cos(a) - dy * sin(a)).toFloat()
        val fullCy = e.cy - (dx * sin(a) + dy * cos(a)).toFloat()
        crop = CropSession(item.key, e, fullW, fullH, fullCx, fullCy, e.shownLeft, e.cropTop, e.shownRight, e.cropBottom)
        hiddenElements += e.id
        redraw()
        onSelectionChanged()
        onCropChanged(true)
        return true
    }

    /** Crop frame back to the whole picture. */
    fun resetCrop() {
        crop?.apply { l = 0f; t = 0f; r = 1f; b = 1f }
        redraw()
    }

    /** Ends cropping: applies the frame (one undo step) or leaves the picture as it was. */
    fun endCrop(commit: Boolean) {
        val c = crop ?: return
        crop = null
        hiddenElements -= c.original.id
        val e = c.original
        if (commit && (c.l != e.shownLeft || c.t != e.cropTop || c.r != e.shownRight || c.b != e.cropBottom)) {
            val dx = ((c.l + c.r) / 2 - 0.5f) * c.fullW
            val dy = ((c.t + c.b) / 2 - 0.5f) * c.fullH
            val a = Math.toRadians(e.rotation.toDouble())
            val cropped = e.copy(
                cx = c.fullCx + (dx * cos(a) - dy * sin(a)).toFloat(),
                cy = c.fullCy + (dx * sin(a) + dy * cos(a)).toFloat(),
                width = (c.r - c.l) * c.fullW, height = (c.b - c.t) * c.fullH,
                cropLeft = if (e.mirrored) 1f - c.r else c.l, cropTop = c.t,
                cropRight = if (e.mirrored) 1f - c.l else c.r, cropBottom = c.b,
            )
            val region = region(c.key, create = false)
            val i = region?.elements?.indexOfFirst { it.id == e.id } ?: -1
            if (region != null && i >= 0 && !isHeld(region.elements[i])) {
                region.elements[i] = cropped
                ChangeSet().apply { removeElement(c.key, e); addElement(c.key, cropped) }.commit()
                setSelection(listOf(Selected(c.key, element = cropped)))
            }
        } else {
            redraw()
        }
        onSelectionChanged()
        onCropChanged(false)
    }

    /** Screen point → position in the whole picture, in its own frame (points from its centre). */
    private fun cropLocal(c: CropSession, sx: Float, sy: Float): Pair<Float, Float> {
        val origin = regionOrigin(c.key) ?: (0f to 0f)
        val px = toDocX(sx) - origin.first - c.fullCx
        val py = toDocY(sy) - origin.second - c.fullCy
        val a = Math.toRadians(-c.original.rotation.toDouble())
        return (px * cos(a) - py * sin(a)).toFloat() to (px * sin(a) + py * cos(a)).toFloat()
    }

    private fun handleCropTouch(event: MotionEvent) {
        val c = crop ?: return
        val (lx, ly) = cropLocal(c, event.x, event.y)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val tol = 24 * density / scale
                val x0 = (c.l - 0.5f) * c.fullW; val x1 = (c.r - 0.5f) * c.fullW
                val y0 = (c.t - 0.5f) * c.fullH; val y1 = (c.b - 0.5f) * c.fullH
                fun near(x: Float, y: Float) = hypot(lx - x, ly - y) <= tol
                val inX = lx in x0..x1
                val inY = ly in y0..y1
                cropHandle = when {
                    near(x0, y0) -> 1; near(x1, y0) -> 2; near(x1, y1) -> 3; near(x0, y1) -> 4
                    abs(lx - x0) <= tol && inY -> 5; abs(ly - y0) <= tol && inX -> 6
                    abs(lx - x1) <= tol && inY -> 7; abs(ly - y1) <= tol && inX -> 8
                    inX && inY -> 9
                    else -> 0
                }
                cropLastX = lx; cropLastY = ly
            }
            MotionEvent.ACTION_MOVE -> {
                if (cropHandle == 0) return
                val nx = lx / c.fullW + 0.5f
                val ny = ly / c.fullH + 0.5f
                val min = MIN_CROP
                when (cropHandle) {
                    1 -> { c.l = nx.coerceIn(0f, c.r - min); c.t = ny.coerceIn(0f, c.b - min) }
                    2 -> { c.r = nx.coerceIn(c.l + min, 1f); c.t = ny.coerceIn(0f, c.b - min) }
                    3 -> { c.r = nx.coerceIn(c.l + min, 1f); c.b = ny.coerceIn(c.t + min, 1f) }
                    4 -> { c.l = nx.coerceIn(0f, c.r - min); c.b = ny.coerceIn(c.t + min, 1f) }
                    5 -> c.l = nx.coerceIn(0f, c.r - min)
                    6 -> c.t = ny.coerceIn(0f, c.b - min)
                    7 -> c.r = nx.coerceIn(c.l + min, 1f)
                    8 -> c.b = ny.coerceIn(c.t + min, 1f)
                    9 -> {
                        val dx = ((lx - cropLastX) / c.fullW).coerceIn(-c.l, 1f - c.r)
                        val dy = ((ly - cropLastY) / c.fullH).coerceIn(-c.t, 1f - c.b)
                        c.l += dx; c.r += dx; c.t += dy; c.b += dy
                    }
                }
                cropLastX = lx; cropLastY = ly
                redraw()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> cropHandle = 0
        }
    }

    private val cropDim = Paint().apply { color = 0x66000000 }
    // Blue frame with a white halo: visible on light and dark pictures and paper.
    private val cropFrame = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = 0xFF4C6EF5.toInt()
    }
    private val cropFrameShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xE6FFFFFF.toInt()
    }

    /** The whole picture dimmed, the kept part bright, and the crop frame with handles. */
    private fun drawCrop(canvas: Canvas) {
        val c = crop ?: return
        val origin = regionOrigin(c.key) ?: return
        val m = Matrix().apply {
            setRotate(c.original.rotation)
            postTranslate(origin.first + c.fullCx, origin.second + c.fullCy)
            postConcat(docToScreen)
        }
        val full = c.original.copy(cx = 0f, cy = 0f, width = c.fullW, height = c.fullH, rotation = 0f,
            cropLeft = 0f, cropTop = 0f, cropRight = 1f, cropBottom = 1f, borderWidth = 0f, cornerRadius = 0f)
        val keep = RectF((c.l - 0.5f) * c.fullW, (c.t - 0.5f) * c.fullH, (c.r - 0.5f) * c.fullW, (c.b - 0.5f) * c.fullH)
        val save = canvas.save()
        canvas.concat(m)
        val night = nightInvertsPictures && showsNight(origin.first + c.fullCx, origin.second + c.fullCy)
        NightMode.draw(canvas, night) { ElementPainter.draw(canvas, full, assets) }
        // Dim everything outside the kept part.
        canvas.save()
        canvas.clipOutRect(keep)
        canvas.drawRect(-c.fullW / 2, -c.fullH / 2, c.fullW / 2, c.fullH / 2, cropDim)
        canvas.restore()
        val px = 1f / scale
        cropFrameShadow.strokeWidth = 4 * density * px
        cropFrame.strokeWidth = 2 * density * px
        canvas.drawRect(keep, cropFrameShadow)
        canvas.drawRect(keep, cropFrame)
        // L-shaped corner handles.
        val len = 18 * density * px
        cropFrame.strokeWidth = 5 * density * px
        for ((x, y, sx, sy) in listOf(
            floatArrayOf(keep.left, keep.top, 1f, 1f), floatArrayOf(keep.right, keep.top, -1f, 1f),
            floatArrayOf(keep.right, keep.bottom, -1f, -1f), floatArrayOf(keep.left, keep.bottom, 1f, -1f),
        )) {
            canvas.drawLine(x, y, x + sx * len, y, cropFrame)
            canvas.drawLine(x, y, x, y + sy * len, cropFrame)
        }
        canvas.restoreToCount(save)
    }


    /** Applies to pen strokes and shapes; highlighter strokes and pictures keep their look. */
    fun setSelectionLineStyle(style: LineStyle) = restyle(
        stroke = { Brushes.withLineStyle(it, style) },
        element = { e -> if (e is ShapeElement) e.copy(lineStyle = style.name) else e },
    )

    /** Pen shared by every selected pen stroke, or null if mixed (or there are none). */
    fun selectionPen(): PenType? = selection.mapNotNull { item -> item.stroke?.let { Brushes.penTypeOf(it.brush.family) } }.distinct().singleOrNull()

    /** Redraws selected writing with another pen; highlighter strokes and shapes keep their look. */
    fun setSelectionPen(pen: PenSpec) = restyle(stroke = { Brushes.withPen(it, pen) }, element = { it })

    fun deleteSelection() {
        if (selection.isEmpty() || selectionHeld()) return
        val changes = ChangeSet()
        val picked = selection.size
        for ((index, item) in (selection + ridersOf(selection)).withIndex()) {
            val region = region(item.key, create = false) ?: continue
            item.stroke?.let {
                val i = region.strokes.indexOf(it)
                if (i < 0) return@let
                changes.remove(item.key, it)
                // Locked writing stays when only its table was picked.
                if (InkMarks.isLocked(it) && index >= picked) loosened(it).let { free -> region.strokes[i] = free; changes.add(item.key, free) }
                else region.strokes.removeAt(i)
            }
            item.element?.let {
                if (region.elements.remove(it)) {
                    if (it is TapeElement) forgetTapeReveal(it.id)
                    changes.removeElement(item.key, it)
                }
            }
        }
        changes.commit()
        clearSelection()
    }

    fun copySelection() {
        if (selection.isEmpty()) return
        val (strokes, elements) = copiedSelection()
        InkClipboard.set(strokes, elements, assets?.dir, selectionBounds.width(), selectionBounds.height())
        onCopied()
        onSelectionChanged()
    }

    /** Copies of what's selected, the selection's top-left corner at 0,0. */
    private fun copiedSelection(): Pair<List<Stroke>, List<Element>> {
        val toOrigin = Matrix().apply { setTranslate(-selectionBounds.left, -selectionBounds.top) }
        val strokes = ArrayList<Stroke>()
        val elements = ArrayList<Element>()
        val items = selection.filter(::isOnWritableLayer)
        for (item in items + ridersOf(items)) {
            val region = region(item.key, create = false) ?: continue
            item.stroke?.let { s ->
                SelectionMath.transformed(s, region.originX, region.originY, toOrigin, 1f, 0f, 0f)?.let(strokes::add)
            }
            item.element?.let { e ->
                elements += ElementGeometry.transformed(e, region.originX, region.originY, toOrigin, 0f, 0f)
            }
        }
        return strokes to elements
    }

    /** Something was copied (or cut) to [InkClipboard] (the editor adds it to the clipboard panel). */
    var onCopied: () -> Unit = {}

    fun cutSelection() {
        if (selectionHeld()) return
        copySelection()
        deleteSelection()
    }

    /** Pastes the clipboard in the middle of the free screen area and selects it. One undo step. */
    fun paste() {
        if (width == 0) return
        pasteAt(toDocX((width + padLeft - padRight) / 2f), toDocY((height + padTop - padBottom) / 2f))
    }

    /** Pastes the clipboard centred on a document point and selects it. One undo step. */
    fun pasteAt(cx: Float, cy: Float) {
        if (InkClipboard.isEmpty()) return
        insertCopy(InkClipboard.strokes, InkClipboard.elements, InkClipboard.assetDir, InkClipboard.width, InkClipboard.height, cx, cy, 1f)
    }

    /** The document point at a point of this view, in pixels. */
    fun docPoint(x: Float, y: Float): Pair<Float, Float> = toDocX(x) to toDocY(y)

    /** What's selected, to be kept in the elements library; null when nothing is. */
    fun selectionToKeep(): io.github.parthkinkar.openink.storage.ClipContent? {
        val dir = assets?.dir ?: return null
        if (selection.isEmpty()) return null
        val (strokes, elements) = copiedSelection()
        return io.github.parthkinkar.openink.storage.ClipContent(strokes, elements, dir, selectionBounds.width(), selectionBounds.height())
    }

    /**
     * Puts copied things (their top-left corner at 0,0, [w] × [h] points, their pictures in [from])
     * on the page, [size] times as big, centred on a document point, and selects them. One undo step.
     */
    fun insertCopy(strokes: List<Stroke>, elements: List<Element>, from: java.io.File?, w: Float, h: Float, cx: Float, cy: Float, size: Float) {
        if (width == 0) return
        val layer = activeLayerId ?: return
        val place = Matrix().apply { setTranslate(-w / 2, -h / 2); postScale(size, size); postTranslate(cx, cy) }
        importAssets(elements, from)
        val changes = ChangeSet()
        val pasted = ArrayList<Selected>()
        val r = RectF()
        val center = FloatArray(2)
        val fresh = newIds(elements)
        val ids = HashMap<String, String>()
        val homes = HashMap<String, RegionAccess>() // where each object went
        // Objects first: ink belongs to the link or table pasted with it.
        for (element in elements) {
            center[0] = element.cx; center[1] = element.cy
            place.mapPoints(center)
            val to = regionForNewStroke(center[0], center[1]) ?: continue
            // A pasted object is a new object: give it a new id.
            val placed = ElementGeometry.transformed(element, 0f, 0f, place, to.originX, to.originY).renewed(fresh).let { if (it is TextElement && it.snap) onLines(it, to) else it }.withLayer(layer)
            ids[element.id] = placed.id
            homes[element.id] = to
            to.elements.add(placed)
            changes.addElement(to.key, placed)
            pasted += Selected(to.key, element = placed)
        }
        for (stroke in strokes) {
            if (!SelectionMath.bounds(stroke, 0f, 0f, r)) continue
            center[0] = r.centerX(); center[1] = r.centerY()
            place.mapPoints(center)
            val to = InkMarks.cellOf(stroke)?.let { homes[it.tableId] } ?: regionForNewStroke(center[0], center[1]) ?: continue
            val placed = SelectionMath.transformed(stroke, 0f, 0f, place, size, to.originX, to.originY) ?: continue
            InkMarks.setLayer(placed, layer)
            if (size != 1f) InkMarks.setCell(placed, InkMarks.cellOf(placed)?.scaled(size))
            adopt(placed, ids, to)
            to.strokes.add(placed)
            changes.add(to.key, placed)
            pasted += Selected(to.key, stroke = placed)
        }
        changes.commit()
        setSelection(pasted)
    }

    /** Pictures copied from another notebook (or the elements library) are copied into this notebook's assets folder. */
    private fun importAssets(elements: List<Element>, from: java.io.File?) {
        val target = assets?.dir ?: return
        val source = from ?: return
        if (source == target) return
        for (name in elements.flatMap { it.assetFiles }.distinct()) {
            val dest = java.io.File(target, name)
            if (!dest.exists()) runCatching { java.io.File(source, name).copyTo(dest) }
        }
    }

    /**
     * Adds an object centred at a document point and selects it. One undo step.
     * [element]'s own cx/cy are ignored.
     */
    fun insertElement(element: Element, docX: Float, docY: Float) {
        val layer = activeLayerId ?: return
        val to = regionForNewStroke(docX, docY) ?: return
        val placed = element.placed(docX - to.originX, docY - to.originY, element.width, element.height, element.rotation).withLayer(layer)
        to.elements.add(placed)
        ChangeSet().apply { addElement(to.key, placed) }.commit()
        setSelection(listOf(Selected(to.key, element = placed)))
    }

    /** Adds [pictures] (file and size) side by side where the user is looking, and selects them. One undo step. */
    fun insertPictures(pictures: List<Pair<String, PictureGrid.Size>>) {
        val layer = activeLayerId ?: return
        if (width == 0 || pictures.isEmpty()) return
        val changes = ChangeSet()
        val added = ArrayList<Selected>()
        PictureGrid.places(pictures.map { it.second }, roomForPictures()).forEachIndexed { i, box ->
            val cx = (box.left + box.right) / 2
            val cy = (box.top + box.bottom) / 2
            val to = regionForNewStroke(cx, cy) ?: return@forEachIndexed
            val e = io.github.parthkinkar.openink.model.ImageElement(newId(), cx - to.originX, cy - to.originY, box.right - box.left, box.bottom - box.top, 0f, pictures[i].first).withLayer(layer)
            to.elements.add(e)
            changes.addElement(to.key, e)
            added += Selected(to.key, element = e)
        }
        changes.commit()
        setSelection(added)
    }

    /** The free part of the screen in document coordinates, a little smaller all round; the selection's bar fits above. */
    private fun roomForPictures(): LinkBox {
        val (cx, cy, w, h) = visibleCenterAndSize().toList()
        val seen = LinkBox(cx - w * 0.45f, cy - h * 0.4f, cx + w * 0.45f, cy + h * 0.4f)
        val paper = paperAt(cx, cy) ?: return seen
        // Only what's on the page. Hardly any of it in view (zoomed out, or beside it): the whole page.
        val both = LinkBox(maxOf(seen.left, paper.left), maxOf(seen.top, paper.top), minOf(seen.right, paper.right), minOf(seen.bottom, paper.bottom))
        val enough = both.right - both.left > minOf(w, paper.right - paper.left) * 0.25f && both.bottom - both.top > minOf(h, paper.bottom - paper.top) * 0.25f
        return if (enough) both else paper
    }

    /** The page that new things at this document point go to, without its edges; null on a canvas. */
    protected open fun paperAt(docX: Float, docY: Float): LinkBox? = null

    /** Middle of the free screen area, in document coordinates, and its size in points. */
    fun visibleCenterAndSize(): FloatArray = floatArrayOf(
        toDocX((width + padLeft - padRight) / 2f),
        toDocY((height + padTop - padBottom) / 2f),
        (width - padLeft - padRight) / scale,
        (height - padTop - padBottom) / scale,
    )

    /** The selection, to take a picture of: just the selected things, in a rectangle or along their outline. */
    fun selectionShot(): Shot? {
        if (selection.isEmpty()) return null
        val area = RectF(selectionBounds).apply { inset(-SHOT_PADDING, -SHOT_PADDING) }
        val strokes = (selection + ridersOf(selection)).mapNotNull { item ->
            val s = item.stroke?.takeIf { isLayerVisible(it) } ?: return@mapNotNull null
            region(item.key, create = false)?.let { Triple(s, it.originX, it.originY) }
        }
        val elements = selection.mapNotNull { item ->
            val e = item.element?.takeIf { isLayerVisible(it) } ?: return@mapNotNull null
            region(item.key, create = false)?.let { Triple(e, it.originX, it.originY) }
        }
        if (strokes.isEmpty() && elements.isEmpty()) return null
        return Shot(area, outlineOf(strokes, elements), drawn = false, strokes, elements)
    }

    /** A line round these things, [SHOT_PADDING] away from them. */
    private fun outlineOf(strokes: List<Triple<Stroke, Float, Float>>, elements: List<Triple<Element, Float, Float>>): FloatArray {
        val corners = elements.map { (e, ox, oy) -> ElementGeometry.corners(e, ox, oy) }
        var left = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        for (c in corners) for (i in 0 until c.size / 2) { left = minOf(left, c[i * 2]); right = maxOf(right, c[i * 2]) }
        for ((s, ox, _) in strokes) s.shape.computeBoundingBox()?.let { left = minOf(left, it.xMin + ox); right = maxOf(right, it.xMax + ox) }
        val out = ShotMath.Extent(left, right)
        for (c in corners) for (i in 0 until c.size / 2) out.add(c[i * 2], c[i * 2 + 1])
        val point = StrokeInput()
        for ((s, ox, oy) in strokes) {
            val half = s.brush.size / 2
            for (i in 0 until s.inputs.size) {
                s.inputs.populate(i, point)
                val x = point.x + ox
                val y = point.y + oy
                out.add(x - half, y); out.add(x + half, y); out.add(x, y - half); out.add(x, y + half)
            }
        }
        return ShotMath.outline(out.points(), SHOT_PADDING)
    }

    /** The part of the page inside a loop, with everything on it. */
    private fun shotOf(loop: FloatArray): Shot? {
        val area = RectF(loop[0], loop[1], loop[0], loop[1])
        for (i in 1 until loop.size / 2) area.union(loop[i * 2], loop[i * 2 + 1])
        if (area.width() < Shot.SMALLEST || area.height() < Shot.SMALLEST) return null
        val strokes = ArrayList<Triple<Stroke, Float, Float>>()
        val elements = ArrayList<Triple<Element, Float, Float>>()
        val r = RectF()
        for (region in regionsIn(area.left, area.top, area.right, area.bottom)) {
            for (e in region.elements) if (isLayerVisible(e) && RectF.intersects(ElementGeometry.bounds(e, region.originX, region.originY, r), area)) elements += Triple(e, region.originX, region.originY)
            for (s in region.strokes) if (isLayerVisible(s) && SelectionMath.bounds(s, region.originX, region.originY, r) && RectF.intersects(r, area)) strokes += Triple(s, region.originX, region.originY)
        }
        val drawn = selectMode == SelectMode.FREEHAND
        // A rectangle has no shape of its own to cut out: then it's the outline of what is in it.
        val outline = if (drawn || strokes.isEmpty() && elements.isEmpty()) loop else outlineOf(strokes, elements)
        return Shot(area, outline, drawn, strokes, elements)
    }

    /**
     * A picture of [shot], made later on a background thread with an offscreen renderer: as a
     * rectangle or cut out along its loop ([freeform]), with the paper and its lines or see-through.
     * It looks like the page on screen, so in night mode it's dark.
     */
    fun shotImage(shot: Shot, freeform: Boolean, includeBackground: Boolean): (CanvasStrokeRenderer) -> Bitmap {
        val picture = imageJob(shot.area, shot.strokes, shot.elements, includeBackground, asSeen = true)
        return if (freeform) { renderer -> shot.cutOut(picture(renderer)) } else picture
    }

    /** A picture of [area] with these things on it (each with its region's origin). */
    private fun imageJob(
        area: RectF, strokes: List<Triple<Stroke, Float, Float>>, elements: List<Triple<Element, Float, Float>>, includeBackground: Boolean,
        maxPxPerPt: Float = 4f, asSeen: Boolean = false,
    ): (CanvasStrokeRenderer) -> Bitmap {
        val background = if (includeBackground) backgroundPainter(area, asSeen) else null
        val night = asSeen && showsNight(area.centerX(), area.centerY())
        val invert = nightInvertsPictures
        val dark = night || includeBackground && paperDarkAt(area.centerX(), area.centerY())
        val pictures = assets?.blocking
        // Snapshots may outlive the layer state that made them (e.g. a screenshot dialog).
        // Re-project before capturing the image job, and keep global highlight/pen bands.
        val visibleElements = if (layerPolicy.notesOnly) elements else elements.filter { isLayerVisible(it.first) }
        val shown = LayerDrawing.ordered(layerPolicy, visibleElements) { it.first.layerId }
            .map { (e, x, y) -> Triple(numbered(e), x, y) }
        val visibleInk = LayerDrawing.ordered(layerPolicy, strokes) { InkMarks.layerOf(it.first) }
        return { renderer ->
            // Sharp but bounded: up to 4 px per point, longest side at most 2400 px.
            val pxPerPt = minOf(maxPxPerPt, 2400f / maxOf(area.width(), area.height())).coerceAtLeast(0.25f)
            val bitmap = Bitmap.createBitmap(
                (area.width() * pxPerPt).roundToInt().coerceAtLeast(1),
                (area.height() * pxPerPt).roundToInt().coerceAtLeast(1),
                Bitmap.Config.ARGB_8888,
            )
            val canvas = Canvas(bitmap)
            val docToBitmap = Matrix().apply {
                setTranslate(-area.left, -area.top)
                postScale(pxPerPt, pxPerPt)
            }
            canvas.setMatrix(docToBitmap)
            background?.invoke(canvas, pxPerPt)
            for ((e, ox, oy) in shown) if (e !is TapeElement) {
                canvas.setMatrix(Matrix(docToBitmap).apply { preTranslate(ox, oy) })
                NightMode.drawElements(canvas, listOf(e), night, invert) { ElementPainter.draw(canvas, it, pictures) }
            }
            fun ink(highlighter: Boolean) {
                for ((stroke, ox, oy) in visibleInk) if (InkOrder.isHighlighter(stroke) == highlighter) {
                    val m = Matrix(docToBitmap).apply { preTranslate(ox, oy) }
                    canvas.setMatrix(m)
                    renderer.draw(canvas, if (night) NightMode.ink(stroke) else stroke, m)
                }
            }
            canvas.setMatrix(docToBitmap)
            if (visibleInk.any { InkOrder.isHighlighter(it.first) }) InkOrder.highlights(canvas, dark) { ink(true) }
            ink(false)
            for ((e, ox, oy) in shown) if (e is TapeElement) {
                canvas.setMatrix(Matrix(docToBitmap).apply { preTranslate(ox, oy) })
                NightMode.drawElements(canvas, listOf(e), night, invert) { ElementPainter.draw(canvas, it, pictures) }
            }
            bitmap
        }
    }

    // Lasso drawing

    private fun addLassoPoint(x: Float, y: Float) {
        if (lassoCount == lassoXs.size) {
            lassoXs = lassoXs.copyOf(lassoCount * 2)
            lassoYs = lassoYs.copyOf(lassoCount * 2)
        }
        lassoXs[lassoCount] = x
        lassoYs[lassoCount] = y
        lassoCount++
    }

    private fun moveLasso(event: MotionEvent) {
        val index = event.findPointerIndex(activePointerId)
        if (index < 0) return
        if (selectMode == SelectMode.FREEHAND) {
            for (h in 0 until event.historySize) {
                addLassoPoint(toDocX(event.getHistoricalX(index, h)), toDocY(event.getHistoricalY(index, h)))
            }
        }
        val x = toDocX(event.getX(index))
        val y = toDocY(event.getY(index))
        if (selectMode == SelectMode.FREEHAND) addLassoPoint(x, y) else setRectangle(x, y)
        redraw()
    }

    /** Rectangle mode keeps the lasso as the 4 corners from the start point to [x], [y]. */
    private fun setRectangle(x: Float, y: Float) {
        lassoCount = 0
        addLassoPoint(gestureStartX, gestureStartY)
        addLassoPoint(x, gestureStartY)
        addLassoPoint(x, y)
        addLassoPoint(gestureStartX, y)
    }

    private fun endLasso() {
        val n = lassoCount
        lassoCount = 0
        if (n < 3) {
            redraw()
            return
        }
        if (shotMode) {
            redraw()
            shotOf(FloatArray(n * 2) { if (it % 2 == 0) lassoXs[it / 2] else lassoYs[it / 2] })?.let(onShot)
            return
        }
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for (i in 0 until n) {
            minX = minOf(minX, lassoXs[i]); maxX = maxOf(maxX, lassoXs[i])
            minY = minOf(minY, lassoYs[i]); maxY = maxOf(maxY, lassoYs[i])
        }
        val picked = ArrayList<Selected>()
        var leftOut = false // something's in the loop, but not of a kind the filter picks
        val filter = lassoFilter
        val r = RectF()
        val xs = FloatArray(n)
        val ys = FloatArray(n)
        for (region in regionsIn(minX, minY, maxX, maxY)) {
            // The loop in the region's own coordinates.
            if (lassoTouch) for (i in 0 until n) { xs[i] = lassoXs[i] - region.originX; ys[i] = lassoYs[i] - region.originY }
            for (element in region.elements) {
                if (!isLayerVisible(element)) continue
                // An object is picked when its centre and at least 2 corners are inside the loop.
                val c = ElementGeometry.corners(element, region.originX, region.originY)
                var inside = 0
                for (i in 0..3) if (SelectionMath.inside(c[i * 2], c[i * 2 + 1], lassoXs, lassoYs, n)) inside++
                val centerInside = SelectionMath.inside(element.cx + region.originX, element.cy + region.originY, lassoXs, lassoYs, n)
                if ((centerInside && inside >= 2) || (lassoTouch && !isHidden(element) && LassoTouch.touches(element, xs, ys, n))) { if (filter.allows(element) && canTarget(element) && (lassoLocked || !element.locked)) picked += Selected(region.key, element = element) else leftOut = true }
            }
            for (stroke in region.strokes) {
                if (!isLayerVisible(stroke)) continue
                if (!SelectionMath.bounds(stroke, region.originX, region.originY, r)) continue
                if (r.right < minX || r.left > maxX || r.bottom < minY || r.top > maxY) continue
                if (SelectionMath.strokeInside(stroke, region.originX, region.originY, lassoXs, lassoYs, n) || (lassoTouch && LassoTouch.touches(stroke, xs, ys, n))) {
                    if (filter.allowsInk(InkOrder.isHighlighter(stroke)) && canTarget(stroke) && (lassoLocked || !InkMarks.isLocked(stroke))) picked += Selected(region.key, stroke = stroke) else leftOut = true
                }
            }
        }
        val loop = RectF(minX, minY, maxX, maxY)
        if (picked.isEmpty() && leftOut) {
            redraw()
            onLassoFiltered()
        } else if (picked.isEmpty()) {
            // Nothing of the user's in it, but a part of a printed page: that can go to the notes.
            printedArea = printedPageAt(loop.centerX(), loop.centerY())?.takeIf { it.intersect(loop) && it.width() >= MIN_PRINTED && it.height() >= MIN_PRINTED }
            redraw()
            onSelectionChanged()
        } else {
            val only = picked.singleOrNull()
            if (only?.element is ShapeElement) { editShape(only.key, only.element.id); return }
            setSelection(picked)
            loopArea = loop
        }
    }

    private fun cancelLasso() {
        lassoCount = 0
        redraw()
    }

    // Overlay

    private val lassoStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = SELECTION_COLOR
        pathEffect = DashPathEffect(floatArrayOf(8 * density, 6 * density), 0f)
    }
    /** "Send to notes" is possible from here, so a circled part of a PDF page stays marked. */
    var offersPrinted = false
    private val lassoFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x143B5BDB }
    private val handleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }
    private val handleStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = SELECTION_COLOR
    }
    private val angleText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        textSize = 13 * density
        textAlign = Paint.Align.CENTER
    }
    private val angleBubble = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = SELECTION_COLOR }
    private val frame = RectF()
    private val corners = FloatArray(8)

    private fun drawSelection(canvas: Canvas) {
        if (mode == Mode.LASSO && lassoCount > 1) {
            lassoPath.rewind()
            val p = FloatArray(2)
            for (i in 0 until lassoCount) {
                p[0] = lassoXs[i]; p[1] = lassoYs[i]
                docToScreen.mapPoints(p)
                if (i == 0) lassoPath.moveTo(p[0], p[1]) else lassoPath.lineTo(p[0], p[1])
            }
            lassoPath.close()
            canvas.drawPath(lassoPath, lassoFill)
            canvas.drawPath(lassoPath, lassoStroke)
        }
        printedArea?.let { area ->
            if (offersPrinted) {
                frame.set(area)
                docToScreen.mapRect(frame)
                canvas.drawRect(frame, lassoFill)
                canvas.drawRect(frame, lassoStroke)
            }
        }
        if (selection.isEmpty() || crop != null) return

        // Selected items being dragged, drawn with the live transform (objects first, ink on top).
        if (hidden.isNotEmpty() || hiddenElements.isNotEmpty()) {
            val m = Matrix()
            val tidy = tidyMoves
            // Objects, then highlighter, then pen ink.
            val lifted = if (tidy == null) selection + riders else selection
            val order = if (layerPolicy.notesOnly) null else LayerDrawing.indices(layerPolicy, lifted.size) { i ->
                val item = lifted[i]
                item.stroke?.let(InkMarks::layerOf) ?: item.element?.layerId
            }
            fun draw(pass: Int) { for (position in 0 until (order?.size ?: lifted.size)) {
                val index = order?.get(position) ?: position
                val item = lifted[index]
                if (pass == 0 && (item.element == null || item.element is TapeElement)) continue
                if (pass == 3 && item.element !is TapeElement) continue
                if (pass in 1..2 && item.stroke?.let { InkOrder.isHighlighter(it) == (pass == 1) } != true) continue
                val region = region(item.key, create = false) ?: continue
                m.setTranslate(region.originX, region.originY)
                // Tidying: items that stay are drawn with the page as usual.
                if (tidy != null) m.postConcat(tidyMatrix(tidy.getOrNull(index) ?: continue, tidyStrength)) else m.postConcat(live)
                m.postConcat(docToScreen)
                val save = canvas.save()
                canvas.concat(m)
                val night = showsNight(region.originX + 1f, region.originY + 1f)
                if (pass == 0 || pass == 3) item.element?.let { e ->
                    NightMode.drawElements(canvas, listOf(numbered(e)), night, nightInvertsPictures) {
                        ElementPainter.draw(canvas, it, assets, regionToCanvas = m, inkRenderer = renderer)
                    }
                }
                if (pass in 1..2) item.stroke?.let { if (tidy != null) tidyPreviewStroke(index, it) else it }?.let { renderer.draw(canvas, if (night) NightMode.ink(it) else it, m) }
                canvas.restoreToCount(save)
            } }
            draw(0)
            if (lifted.any { it.stroke?.let(InkOrder::isHighlighter) == true }) {
                InkOrder.highlights(canvas, looksDark(selectionBounds.centerX(), selectionBounds.centerY())) { draw(1) }
            }
            draw(2)
            draw(3)
        }

        if (tidyMoves != null) return // no frame or handles over the lines being compared

        // Frame (follows the live transform, so it rotates with the ink) and handles.
        screenFrame(frame)
        corners[0] = frame.left; corners[1] = frame.top
        corners[2] = frame.right; corners[3] = frame.top
        corners[4] = frame.right; corners[5] = frame.bottom
        corners[6] = frame.left; corners[7] = frame.bottom
        if (mode.isSelecting || sliderRotating) {
            // live is in document space: screen → doc → live → screen.
            val toDoc = Matrix().also { docToScreen.invert(it) }
            toDoc.postConcat(live)
            toDoc.postConcat(docToScreen)
            toDoc.mapPoints(corners)
        }
        lassoPath.rewind()
        lassoPath.moveTo(corners[0], corners[1])
        for (i in 1..3) lassoPath.lineTo(corners[i * 2], corners[i * 2 + 1])
        lassoPath.close()
        canvas.drawPath(lassoPath, lassoStroke)
        if (mode == Mode.MOVE) aimed?.let { for (g in it.guides) drawAimed(canvas, Aimed(0f, 0f, listOf(g)), 0f, 0f) }
        if (selectionHeld()) return // nothing to hold it by

        val r = HANDLE_RADIUS_DP * density
        if (sliderRotating) return
        if (mode == Mode.IDLE || mode == Mode.ROTATE) {
            // Rotation handle: a stem up from the top edge.
            val topMidX = (corners[0] + corners[2]) / 2
            val topMidY = (corners[1] + corners[3]) / 2
            val cx = (corners[0] + corners[4]) / 2
            val cy = (corners[1] + corners[5]) / 2
            val len = hypot(topMidX - cx, topMidY - cy).coerceAtLeast(1f)
            val hx = topMidX + (topMidX - cx) / len * ROTATE_HANDLE_DP * density
            val hy = topMidY + (topMidY - cy) / len * ROTATE_HANDLE_DP * density
            canvas.drawLine(topMidX, topMidY, hx, hy, handleStroke)
            canvas.drawCircle(hx, hy, r * 1.2f, handleFill)
            canvas.drawCircle(hx, hy, r * 1.2f, handleStroke)
            if (mode == Mode.ROTATE) {
                val label = "${liveAngle.roundToInt()}°"
                val by = hy - 28 * density
                canvas.drawRoundRect(hx - 26 * density, by - 16 * density, hx + 26 * density, by + 8 * density, 12 * density, 12 * density, angleBubble)
                canvas.drawText(label, hx, by + 1 * density, angleText)
            }
        }
        if (mode == Mode.IDLE || mode == Mode.SCALE) {
            for (i in 0..3) {
                canvas.drawCircle(corners[i * 2], corners[i * 2 + 1], r, handleFill)
                canvas.drawCircle(corners[i * 2], corners[i * 2 + 1], r, handleStroke)
            }
        }
        if (mode == Mode.IDLE || mode == Mode.TEXT_WIDTH) textSides()?.let { s ->
            val angle = selection.single().element!!.rotation
            for (i in 0..1) {
                val save = canvas.save()
                canvas.rotate(angle, s[i * 2], s[i * 2 + 1])
                frame.set(s[i * 2] - 3.5f * density, s[i * 2 + 1] - 10 * density, s[i * 2] + 3.5f * density, s[i * 2 + 1] + 10 * density)
                canvas.drawRoundRect(frame, 3.5f * density, 3.5f * density, handleFill)
                canvas.drawRoundRect(frame, 3.5f * density, 3.5f * density, handleStroke)
                canvas.restoreToCount(save)
            }
        }
    }

    private fun normalizeDegrees(d: Float): Float {
        var a = d % 360f
        if (a > 180f) a -= 360f
        if (a < -180f) a += 360f
        return a
    }

    /** Collects removed/added strokes and objects per region, then records them as one undo step. */
    protected inner class ChangeSet {
        private val removed = LinkedHashMap<String, MutableList<Stroke>>()
        private val added = LinkedHashMap<String, MutableList<Stroke>>()
        private val removedElements = LinkedHashMap<String, MutableList<Element>>()
        private val addedElements = LinkedHashMap<String, MutableList<Element>>()
        private val removedAt = HashMap<String, MutableMap<String, Int>>()
        private val addedAt = HashMap<String, MutableMap<String, Int>>()

        fun remove(key: String, stroke: Stroke) {
            if (added[key]?.remove(stroke) == true) return // made in this same step
            removed.getOrPut(key) { mutableListOf() } += stroke
        }
        fun add(key: String, stroke: Stroke) { added.getOrPut(key) { mutableListOf() } += stroke }
        fun removeElement(key: String, e: Element, index: Int? = null) {
            removedElements.getOrPut(key) { mutableListOf() } += e
            if (index != null) removedAt.getOrPut(key) { HashMap() }[e.id] = index
        }
        fun addElement(key: String, e: Element, index: Int? = null) {
            addedElements.getOrPut(key) { mutableListOf() } += e
            if (index != null) addedAt.getOrPut(key) { HashMap() }[e.id] = index
        }

        /** Records the changes (with a change of the pages, if any) as one undo step. */
        fun commit(structure: StructureUndo? = null, updateLinks: Boolean = true) {
            val keys = removed.keys + added.keys + removedElements.keys + addedElements.keys
            if (keys.isEmpty()) return
            val changes = keys.map {
                RegionChange(
                    it, removed[it].orEmpty(), added[it].orEmpty(),
                    removedElements[it].orEmpty(), addedElements[it].orEmpty(),
                    removedAt[it].orEmpty(), addedAt[it].orEmpty(),
                )
            }
            if (updateLinks) record(changes, structure) else appendEdit(Edit(changes, structure))
            keys.forEach(::markModified)
            redraw()
        }
    }

    // ---- Handwriting to text ---------------------------------------------------------------------

    /** The selected pen strokes (highlighter left out), placed in document coordinates. */
    fun selectedInk(): List<PlacedStroke> = selection.mapNotNull { item ->
        val s = item.stroke?.takeIf { !Brushes.isHighlighter(it.brush.family) } ?: return@mapNotNull null
        region(item.key, create = false)?.let { PlacedStroke(s, it.originX, it.originY) }
    }

    fun selectionHasHandwriting() = selection.any { item -> item.stroke?.let { !Brushes.isHighlighter(it.brush.family) } == true }

    /**
     * Puts [text] in a text box where the selected writing was, and removes that writing (other
     * selected things stay). The size of the letters follows the writing. One undo step.
     */
    fun replaceSelectedInk(text: String) {
        if (selectionHeld()) return
        val items = selection.filter { item -> isWritable(item) && item.stroke?.let { !Brushes.isHighlighter(it.brush.family) } == true }
        val ink = selectedInk()
        if (items.isEmpty() || items.map { layerPolicy.resolve(InkMarks.layerOf(it.stroke!!)) }.distinct().size != 1) return
        val area = RectF()
        ink.forEach { s -> InkLines.boundsOf(s)?.let { if (area.isEmpty) area.set(it) else area.union(it) } }
        val lineHeights = InkLines.group(ink).map { it.box.height() }.sorted()
        val size = (lineHeights.getOrElse(lineHeights.size / 2) { 20f } * 0.7f).roundToInt().coerceIn(8, 48).toFloat()
        val blank = TextElement(newId(), 0f, 0f, 0f, 0f, 0f, text, size, items.first().stroke!!.brush.colorIntArgb, layerId = layerPolicy.resolve(InkMarks.layerOf(items.first().stroke!!)))
        // As wide as its longest line, so lines don't wrap, but not wildly wider than the writing.
        val paint = TextMeasure.paint(blank)
        val longest = text.lines().maxOf { paint.measureText(it) } + 2 * TextMeasure.PAD + 2
        val width = longest.coerceIn(TextMeasure.MIN_WIDTH, maxOf(area.width() * 1.3f, 120f))
        val height = TextMeasure.height(blank, width)
        val box = blank.copy(cx = area.left + width / 2, cy = area.top + height / 2, width = width, height = height)
        val home = items.first().key
        val to = regionForNewStroke(box.cx, box.cy) ?: region(home, create = false) ?: return
        val placed = box.copy(cx = box.cx - to.originX, cy = box.cy - to.originY)
        val changes = ChangeSet()
        for (item in items) {
            val region = region(item.key, create = false) ?: continue
            if (region.strokes.remove(item.stroke)) changes.remove(item.key, item.stroke!!)
        }
        to.elements.add(placed)
        changes.addElement(to.key, placed)
        clearSelection()
        changes.commit()
        setSelection(listOf(Selected(to.key, element = placed)))
    }

    // ---- To-do list --------------------------------------------------------------------------------

    /**
     * Puts a to-do tick for [taskId] at the left of the selected ink (one undo step) and clears the
     * selection. Returns the region and the tick's id, or null with nothing selected.
     */
    fun addTaskMarkForSelection(taskId: String): Pair<String, String>? {
        val layer = activeLayerId ?: return null
        if (selection.isEmpty() || selection.any { !isWritable(it) }) return null
        val ink = selection.mapNotNull { item -> item.stroke?.let { s -> region(item.key, create = false)?.let { PlacedStroke(s, it.originX, it.originY) } } }
        val area = RectF()
        ink.forEach { s -> InkLines.boundsOf(s)?.let { if (area.isEmpty) area.set(it) else area.union(it) } }
        if (area.isEmpty) area.set(selectionBounds)
        val lines = InkLines.group(ink.filter { !Brushes.isHighlighter(it.stroke.brush.family) }).map { it.box.height() }.sorted()
        val lineH = lines.getOrElse(lines.size / 2) { minOf(area.height(), 24f) }
        val markSize = (lineH * 0.62f).coerceIn(9f, 20f)
        val left = area.left - markSize * Flip.TASK_ROOM
        val height = maxOf(area.height(), markSize)
        val docCx = (left + area.right) / 2
        val docCy = area.centerY()
        val to = regionForNewStroke(area.left, docCy) ?: region(selection.first().key, create = false) ?: return null
        val mark = io.github.parthkinkar.openink.model.TaskMarkElement(newId(), docCx - to.originX, docCy - to.originY, area.right - left, height, 0f, taskId, markSize, layerId = layer)
        to.elements.add(mark)
        clearSelection()
        ChangeSet().apply { addElement(to.key, mark) }.commit()
        return to.key to mark.id
    }

    // ---- Links ------------------------------------------------------------------------------------

    /**
     * What a link is made from: an area in document coordinates, the badge's size, and the ink (with
     * its region) and objects it belongs to.
     */
    class LinkAnchor(val area: RectF, val markSize: Float, internal val ink: List<Pair<String, Stroke>> = emptyList(), internal val objects: Set<String> = emptySet())

    /** The part of an object a link's box covers (document coordinates): a text box only as far as its words go. */
    private fun linkedArea(e: Element, region: RegionAccess): LinkBox {
        val r = RectF()
        ElementGeometry.bounds(e, region.originX, region.originY, r)
        if (e is TextElement && e.rotation == 0f) r.right = minOf(r.right, region.originX + e.cx - e.width / 2 + TextMeasure.textRight(e))
        return LinkBox(r.left, r.top, r.right, r.bottom)
    }

    /**
     * Badges whose ink or objects changed in a step that is being recorded: moved to what is left of
     * them, or removed with the last of it, as part of the same step ([LinkRegions]).
     */
    private fun followLinks(changes: List<RegionChange>): List<RegionChange> {
        val lost = HashSet<String>() // badges whose ink changed
        val objects = HashSet<String>()
        val self = HashSet<String>() // badges that changed themselves
        for (c in changes) {
            for (s in c.removed) InkMarks.linkOf(s)?.let { lost += it }
            for (s in c.added) InkMarks.linkOf(s)?.let { lost += it }
            for (e in c.removedElements) if (e is io.github.parthkinkar.openink.model.LinkMarkElement) self += e.id else objects += e.id
            for (e in c.addedElements) if (e is io.github.parthkinkar.openink.model.LinkMarkElement) self += e.id else objects += e.id
        }
        if (lost.isEmpty() && objects.isEmpty() && self.isEmpty()) return changes
        class Badge(val region: RegionAccess, val mark: io.github.parthkinkar.openink.model.LinkMarkElement, val lost: Boolean)
        val regions = allRegionKeys().mapNotNull { region(it, create = false) }
        val touched = regions.flatMap { r ->
            r.elements.mapNotNull { e ->
                val mark = e as? io.github.parthkinkar.openink.model.LinkMarkElement ?: return@mapNotNull null
                if (!isLayerWritable(mark) || mark.locked) return@mapNotNull null
                val gone = mark.id in lost || (objects.isNotEmpty() && mark.members.any { it in objects })
                if (gone || mark.id in self) Badge(r, mark, gone) else null
            }
        }
        if (touched.isEmpty()) return changes
        // The boxes of what still belongs to each of them.
        val ids = touched.mapTo(HashSet()) { it.mark.id }
        val named = HashMap<String, MutableList<String>>()
        for (b in touched) for (m in b.mark.members) named.getOrPut(m) { ArrayList() } += b.mark.id
        val boxes = HashMap<String, MutableList<LinkBox>>()
        val r = RectF()
        for (region in regions) {
            for (s in region.strokes) {
                val id = InkMarks.linkOf(s)?.takeIf { it in ids } ?: continue
                if (SelectionMath.bounds(s, region.originX, region.originY, r)) boxes.getOrPut(id) { ArrayList() } += LinkBox(r.left, r.top, r.right, r.bottom)
            }
            if (named.isNotEmpty()) for (e in region.elements) named[e.id]?.forEach { id -> boxes.getOrPut(id) { ArrayList() } += linkedArea(e, region) }
        }
        val result = LinkedHashMap<String, RegionChange>()
        changes.forEach { result[it.key] = it }
        fun changed(key: String, change: (RegionChange) -> RegionChange) {
            if (key !in result) markModified(key)
            result[key] = change(result[key] ?: RegionChange(key, removed = emptyList(), added = emptyList()))
        }
        for (b in touched) {
            val left = boxes[b.mark.id].orEmpty()
            val area = LinkRegions.union(left)
            val home = area?.let { regionForNewStroke((it.left + it.right) / 2, (it.top + it.bottom) / 2) } ?: b.region
            val limit = regionWidth(home.key)?.minus(2f) ?: Float.MAX_VALUE
            val now = LinkRegions.follow(
                b.mark, left.map { LinkBox(it.left - home.originX, it.top - home.originY, it.right - home.originX, it.bottom - home.originY) }, b.lost, limit,
            )
            if (now == b.mark && home.key == b.region.key) continue
            val index = b.region.elements.indexOfFirst { it.id == b.mark.id }
            if (index < 0) continue
            b.region.elements.removeAt(index)
            changed(b.region.key) { c ->
                // Already put there by this step: then it only ends up elsewhere.
                if (c.addedElements.any { it.id == b.mark.id }) c.copy(addedElements = c.addedElements.filterNot { it.id == b.mark.id }, addedAt = c.addedAt - b.mark.id)
                else c.copy(removedElements = c.removedElements + b.mark, removedAt = c.removedAt + (b.mark.id to index))
            }
            if (now != null) {
                val at = if (home.key == b.region.key) index else home.elements.size
                home.elements.add(at, now)
                changed(home.key) { it.copy(addedElements = it.addedElements + now, addedAt = it.addedAt + (now.id to at)) }
            }
            // The selection may hold the badge as it was.
            if (selection.any { it.element?.id == b.mark.id })
                selection = selection.mapNotNull { item -> if (item.element?.id != b.mark.id) item else now?.let { Selected(home.key, element = it) } }
        }
        return result.values.filter { it.removed.isNotEmpty() || it.added.isNotEmpty() || it.removedElements.isNotEmpty() || it.addedElements.isNotEmpty() }
    }

    /** The selection's link: its badge, when everything selected belongs to that one link. */
    fun selectionLink(): Pair<String, io.github.parthkinkar.openink.model.LinkMarkElement>? {
        if (selection.isEmpty()) return null
        val objects = selection.mapNotNull { it.element }.filter { it !is io.github.parthkinkar.openink.model.LinkMarkElement }.map { it.id }
        val badges = selection.mapNotNull { (it.element as? io.github.parthkinkar.openink.model.LinkMarkElement)?.id }.distinct()
        val ink = selection.mapNotNull { it.stroke }.map(InkMarks::linkOf).toSet()
        val id = (badges + ink.filterNotNull()).distinct().let { if (it.size > 1) return null else it.singleOrNull() }
        if (id == null && (null in ink || objects.isEmpty())) return null
        for (key in allRegionKeys()) for (e in region(key, create = false)?.elements.orEmpty()) {
            if (e !is io.github.parthkinkar.openink.model.LinkMarkElement || isHeld(e) || !isLayerVisible(e) || (if (id != null) e.id != id else objects.first() !in e.members)) continue
            // An older badge names nothing: lassoed with its writing, it's still that writing's link.
            val named = e.members.isNotEmpty() || hasInkOf(e.id)
            return (key to e).takeIf { !named || (null !in ink && objects.all { it in e.members }) }
        }
        return null
    }

    /** The paper's printed lines (ruled, grid) around a document point, in document coordinates. */
    protected abstract fun printedLinesAt(docX: Float, docY: Float): Tidy.Guide?

    /** How far right writing may go at a document point (the page's edge); null on the infinite canvas. */
    protected open fun writingEdgeAt(docX: Float, docY: Float): Float? = null

    /** The width of region [key], or null where it has none (canvas tiles). */
    protected open fun regionWidth(key: String): Float? = null

    /** A page's height, or null for a canvas tile. */
    protected open fun regionHeight(key: String): Float? = null

    /** The page under a document point, or null on the infinite canvas. */
    fun pageAt(docX: Float, docY: Float): String? = regionForNewStroke(docX, docY)?.key?.takeIf { regionWidth(it) != null }

    /** The selection as a place for a link badge, or null with nothing selected. */
    fun selectionLinkAnchor(): LinkAnchor? {
        if (selection.isEmpty()) return null
        val ink = selection.mapNotNull { item -> item.stroke?.let { s -> region(item.key, create = false)?.let { PlacedStroke(s, it.originX, it.originY) } } }
        val lines = InkLines.group(ink.filter { !Brushes.isHighlighter(it.stroke.brush.family) }).map { it.box.height() }.sorted()
        val lineH = lines.getOrElse(lines.size / 2) { 22f }
        val area = RectF(selectionBounds)
        // A single text box: right after its words, not at the far edge of the box.
        (selection.singleOrNull()?.element as? TextElement)?.takeIf { it.rotation == 0f }?.let { t ->
            region(selection.single().key, create = false)?.let { area.right = it.originX + t.cx - t.width / 2 + TextMeasure.textRight(t) }
        }
        return LinkAnchor(
            area, (lineH * 0.7f).coerceIn(LINK_MARK_MIN, LINK_MARK_MAX),
            selection.mapNotNull { item -> item.stroke?.let { item.key to it } },
            selection.mapNotNullTo(HashSet()) { item -> item.element?.takeIf { it !is io.github.parthkinkar.openink.model.LinkMarkElement }?.id },
        )
    }

    /**
     * Links what [anchor] was made from to [target] ([here] is this notebook), with a badge at its
     * right (kept on the page). What had a link gets this one instead. One undo step.
     */
    fun addLinkMark(anchor: LinkAnchor, target: io.github.parthkinkar.openink.model.LinkTarget, here: String) {
        val layer = activeLayerId ?: return
        val regions = allRegionKeys().mapNotNull { region(it, create = false) }
        val byKey = regions.associateBy { it.key }
        if (anchor.ink.any { (key, stroke) ->
                (!isLayerWritable(stroke) || InkMarks.isLocked(stroke) && !freesLocked) || byKey[key]?.strokes?.none { it === stroke } != false
            }) return
        val objects = regions.flatMap { it.elements }.filter { it.id in anchor.objects }
        if (objects.mapTo(HashSet()) { it.id } != anchor.objects || objects.any { isHeld(it) }) return
        val previousBadges = anchor.ink.mapNotNullTo(HashSet()) { (_, stroke) -> InkMarks.linkOf(stroke) }
        // Relinking cannot detach a member from a badge on a locked/hidden layer.
        for (region in regions) for (e in region.elements) {
            if (e is io.github.parthkinkar.openink.model.LinkMarkElement &&
                (e.id in previousBadges || e.members.any { it in anchor.objects }) && (!isLayerWritable(e) || e.locked)) return
        }
        val area = anchor.area
        val to = regionForNewStroke(area.centerX(), area.centerY()) ?: return
        clearSelection()
        val changes = ChangeSet()
        val id = newId()
        for ((key, stroke) in anchor.ink) {
            val region = region(key, create = false) ?: continue
            val i = region.strokes.indexOf(stroke)
            if (i < 0 || !isLayerWritable(stroke) || InkMarks.isLocked(stroke) && !freesLocked) continue
            // A new stroke, so undo brings back one without this link.
            val linked = InkMarks.copyOf(stroke).also { InkMarks.setLink(it, id) }
            region.strokes[i] = linked
            changes.remove(key, stroke)
            changes.add(key, linked)
        }
        val present = HashSet<String>()
        for (key in allRegionKeys()) {
            val region = region(key, create = false) ?: continue
            for (i in region.elements.indices.reversed()) {
                val e = region.elements[i]
                if (e.id in anchor.objects && isLayerWritable(e)) present += e.id
                if (e !is io.github.parthkinkar.openink.model.LinkMarkElement || !isLayerWritable(e) || e.locked) continue
                val rest = LinkRegions.without(e, anchor.objects)
                if (rest === e) continue
                changes.removeElement(key, e, i)
                if (rest.members.isEmpty() && !hasInkOf(e.id)) region.elements.removeAt(i) else {
                    region.elements[i] = rest
                    changes.addElement(key, rest)
                }
            }
        }
        val size = anchor.markSize
        val blank = io.github.parthkinkar.openink.model.LinkMarkElement(id, 0f, 0f, size, size, 0f, here, null, size, members = anchor.objects.filter { it in present }, layerId = layer)
        val limit = regionWidth(to.key)?.minus(2f) ?: Float.MAX_VALUE
        val mark = LinkRegions.placed(blank, LinkBox(area.left - to.originX, area.top - to.originY, area.right - to.originX, area.bottom - to.originY), limit)
            .leadingTo(target, here)
        to.elements.add(mark)
        changes.addElement(to.key, mark)
        changes.commit()
    }

    private fun hasInkOf(badgeId: String) =
        allRegionKeys().any { key -> region(key, create = false)?.strokes.orEmpty().any { InkMarks.linkOf(it) == badgeId } }

    /** Puts a link badge that belongs to no writing at the top right of the page (or view) on screen. */
    fun addLinkMarkToPage(targetNotebookId: String, targetPageId: String?) {
        val (cx, cy, vw, vh) = visibleCenterAndSize().toList()
        val key = centerRegionKey()
        val origin = key?.let { regionOrigin(it) }
        val width = key?.let { regionWidth(it) }
        val size = LINK_MARK_MAX
        val right = if (origin != null && width != null) origin.first + width - 14f else cx + vw / 2 - 30f
        var top = if (origin != null && width != null) origin.second + 14f else cy - vh / 2 + 30f
        // Below the badges already there.
        val taken = regionsIn(right - size, top, right, top + 400f).flatMap { r ->
            r.elements.filterIsInstance<io.github.parthkinkar.openink.model.LinkMarkElement>().map { e -> LinkMarks.circleCenter(e).let { (x, y) -> x + r.originX to y + r.originY } }
        }
        while (taken.any { (x, y) -> abs(x - (right - size / 2)) < size && abs(y - (top + size / 2)) < size }) top += size * 1.3f
        addObject(io.github.parthkinkar.openink.model.LinkMarkElement(newId(), right - size / 2, top + size / 2, size, size, 0f, targetNotebookId, targetPageId, size))
    }

    /** The page in the middle of the screen (null on the infinite canvas). */
    fun centerRegionKey(): String? = viewAnchorKey(toDocX((width + padLeft - padRight) / 2f), toDocY((height + padTop - padBottom) / 2f))

    /** Page number (1-based) of region [key] for labels; null on the infinite canvas. */
    open fun regionNumber(key: String): Int? = null

    /** Scrolls to a task's page and its tick (centred), if they're here. */
    fun showTaskPlace(key: String, markId: String?): Boolean {
        val r = region(key, create = false) ?: return false
        val mark = markId?.let { id -> r.elements.firstOrNull { it.id == id } }
        if (mark != null) { centerOn(r.originX + mark.cx, r.originY + mark.cy); return true }
        showRegionStart(key)
        return true
    }

    /** Shows the start of region [key] (pages: its top; canvas tiles: the tile's middle). */
    protected open fun showRegionStart(key: String) {
        val r = region(key, create = false) ?: return
        centerOn(r.originX + 256f, r.originY + 256f)
    }

    /** Whether region [key] (loaded) has an object with this id. */
    fun regionHasElement(key: String, id: String): Boolean? = region(key, create = false)?.elements?.any { it.id == id }

    /** Every tick on the loaded pages / tiles, by its id → task id. */
    fun taskMarkIds(): Set<String> = allRegionKeys().flatMap { k -> region(k, create = false)?.elements.orEmpty().filterIsInstance<io.github.parthkinkar.openink.model.TaskMarkElement>().map { it.id } }.toSet()

    /** Keys of every page / tile that is loaded. */
    protected abstract fun allRegionKeys(): List<String>

    /** Redraws the page (e.g. after a task was ticked elsewhere). */
    fun refreshMarks() = redraw()

    // ---- Summaries --------------------------------------------------------------------------------

    /** Text of the selected text boxes. */
    fun selectedTypedText(): List<String> = selection.mapNotNull { s ->
        when (val e = s.element) {
            is TextElement -> e.text
            is StickyElement -> e.text
            is TableElement -> tableText(e)
            else -> null
        }?.takeIf(String::isNotBlank)
    }

    /** The page (or canvas tile) the selection starts in, or null with none. */
    fun selectionRegionKey(): String? = selection.firstOrNull()?.key

    /** Bounds of everything selected, in document coordinates, or null. */
    fun selectionDocBounds(): RectF? = if (selection.isEmpty()) null else RectF(selectionBounds)

    /**
     * Adds a text box [width] points wide with its top-left corner at ([left], [top]) in document
     * coordinates, in a colour that shows on the paper there, and selects it. One undo step.
     */
    fun insertTextBox(text: String, left: Float, top: Float, width: Float, fontSize: Float = SUMMARY_FONT_SIZE) {
        val blank = TextElement(newId(), 0f, 0f, width, 0f, 0f, text, fontSize, textColorOn(paperArgbAt(left + width / 2, top)))
        val height = TextMeasure.height(blank, width)
        insertElement(blank.copy(height = height), left + width / 2, top + height / 2)
    }

    protected fun textColorOn(paperArgb: Int): Int =
        if (NightMode.isDarkPaper(paperArgb)) 0xFFF2F2F2.toInt() else 0xFF1B1B1F.toInt()

    // ---- Selecting text (long press) -------------------------------------------------------------

    /** A finger was held on the page: what's there, and the point in region coordinates. */
    var onLongPressText: (RegionSnapshot, x: Float, y: Float, slack: Float) -> Unit = { _, _, _, _ -> }
    var onTextSelectionChanged: () -> Unit = {}

    /** What's on the page (or canvas) at a document point; null off the page. */
    protected open fun textSnapshot(docX: Float, docY: Float): RegionSnapshot? = null

    private class TextSelection(val block: TextBlock, var from: Int, var to: Int)

    private var textSelection: TextSelection? = null
    private var draggingStart = false
    private var longPressX = 0f
    private var longPressY = 0f
    private var longPressMoved = false
    private var lastStylusTime = 0L
    private var fingerDownX = 0f
    private var fingerDownY = 0f
    /** The scrolling finger moved (or another one joined): lifting it isn't a tap. */
    private var panMoved = false
    /** A tap of this finger may start or finish typing in a note. */
    private var panTapEdits = false

    /** A finger was held on a picture or sticky note (not in view-only). */
    var onLongPressObject: (regionKey: String, element: Element) -> Unit = { _, _ -> }
    /** A finger was held off the page (no text possible there): offer to paste. */
    var onLongPressEmpty: () -> Unit = {}
    /** Where the last long press was: screen px and document points. */
    val lastLongPress = FloatArray(4)

    // ---- Folding sticky notes -----------------------------------------------------------------
    // The button in an open note's corner folds it into a small marker; a tap on the marker opens it
    // again, in any tool but the lasso (which selects notes), view-only too. A pen held over a
    // marker shows the note without opening it.

    private data class StickyControlHit(val key: String, val note: StickyElement, val control: StickyFold.Control)

    /** The topmost sticky control at a screen point. Open paper blocks hits on notes behind it. */
    private fun stickyControlAt(sx: Float, sy: Float, slopDp: Float): StickyControlHit? {
        if (notesHidden) return null
        val x = toDocX(sx)
        val y = toDocY(sy)
        val slop = slopDp * density / scale
        for (region in regionsIn(x - slop, y - slop, x + slop, y + slop)) {
            for (e in hitElements(region.elements)) {
                if (e !is StickyElement || isHidden(e) || e.id == editingElementId) continue
                val lx = x - region.originX
                val ly = y - region.originY
                val control = StickyFold.hit(e, lx, ly, slop, showMode = !viewOnly)
                if (control != null) return StickyControlHit(region.key, e, control)
                if (!e.folded && ElementGeometry.bounds(e, 0f, 0f, RectF()).contains(lx, ly)) return null
            }
        }
        return null
    }

    private fun stickyFoldAt(sx: Float, sy: Float, slopDp: Float): Pair<String, StickyElement>? =
        stickyControlAt(sx, sy, slopDp)?.takeIf { it.control == StickyFold.Control.FOLD || it.control == StickyFold.Control.MARKER }?.let { it.key to it.note }

    private fun sameStickyControl(a: StickyControlHit?, b: StickyControlHit?): Boolean =
        a != null && b != null && a.key == b.key && a.note.id == b.note.id && a.control == b.control

    private fun activateSticky(hit: StickyControlHit) {
        if (stickyStrokeTargets.isNotEmpty()) landInk()
        val note = region(hit.key, create = false)?.elements?.firstOrNull { it.id == hit.note.id } as? StickyElement ?: return
        if (!isLayerWritable(note) || note.locked) return
        when (hit.control) {
            StickyFold.Control.PAPER -> if (!viewOnly) onStickyBox(0f, 0f, null, null, note, hit.key)
            StickyFold.Control.WRITE, StickyFold.Control.TYPE -> if (!viewOnly) {
                if (hit.control == StickyFold.Control.WRITE) {
                    if (!note.writeMode) changeSticky(hit.key, note, note.copy(writeMode = true), relocate = false)
                    onStickyWriteMode()
                } else onStickyBox(0f, 0f, null, null, note, hit.key) // the mode is saved with the text
            }
            StickyFold.Control.FOLD, StickyFold.Control.MARKER -> toggleSticky(hit.key, note)
        }
    }

    /** The topmost note under a screen point if it's open there; null over a folded one. */
    private fun stickyPaperAt(sx: Float, sy: Float): StickyControlHit? {
        if (notesHidden) return null
        val x = toDocX(sx)
        val y = toDocY(sy)
        for (region in regionsIn(x, y, x, y)) {
            val e = hitElements(region.elements).firstOrNull {
                it is StickyElement && !isHidden(it) && it.id != editingElementId && StickyFold.onPaper(it, x - region.originX, y - region.originY)
            } as? StickyElement ?: continue
            return if (e.folded) null else StickyControlHit(region.key, e, StickyFold.Control.PAPER)
        }
        return null
    }

    /** The sticky note being typed in, as tall as its text makes it now: a touch on it never makes another note. */
    var noteInTyping: () -> StickyElement? = { null }

    /** A finger that scrolls tapped away from the note being typed in. */
    var onNoteTypingDone: () -> Unit = {}
    /** A finger that scrolls tapped an open note. */
    var onFingerOnNote: (regionKey: String, note: StickyElement) -> Unit = { _, _ -> }
    /**
     * The pen came down while a note is typed in with another tool in hand: ends the typing and gives
     * that tool back at once (true), so this very touch already writes with it.
     */
    var onPenAfterNote: () -> Boolean = { false }

    /** The text box being typed in on the page, in document coordinates. */
    var textInTyping: () -> TextElement? = { null }

    /** A touch on it belongs to the text field over it (Compose hands touches on its border to the page as well). */
    private fun onTypedText(sx: Float, sy: Float): Boolean {
        val e = textInTyping() ?: return false
        val a = Math.toRadians(-e.rotation.toDouble())
        val dx = toDocX(sx) - e.cx
        val dy = toDocY(sy) - e.cy
        return abs(dx * cos(a) - dy * sin(a)) <= e.width / 2 && abs(dx * sin(a) + dy * cos(a)) <= e.height / 2
    }
    /** A finger that scrolls tapped away from the text box being typed in. */
    var onTextTypingDone: () -> Unit = {}
    /** A finger that scrolls tapped a text box: it's opened for typing, whatever the tool is. */
    var onFingerOnText: (regionKey: String, box: TextElement) -> Unit = { _, _ -> }

    /** The text box a finger tapped, unless something hides it there. */
    private fun textUnderFinger(sx: Float, sy: Float): Pair<String, TextElement>? =
        if (notesHidden || hasSelection() || tapeAt(sx, sy) != null) null
        else textBoxAt(toDocX(sx), toDocY(sy))?.takeIf { !isHidden(it.second) && !isHeld(it.second) && it.second.id != editingElementId }

    /** That touch: if it stays still it only finished the typing, and leaves no dot. */
    private var penEndedTyping = false
    private var panModeDown: StickyControlHit? = null

    private fun onTypedNote(sx: Float, sy: Float): Boolean =
        noteInTyping()?.let { StickyFold.onPaper(it, toDocX(sx), toDocY(sy)) } == true

    /** Live motion of a marker (or of an open note, with the sticky note tool) changes only the picture until lift. There is no intermediate save/undo. */
    private class MarkerDrag(
        val hit: StickyControlHit, val pointer: Int, val stylus: Boolean,
        val downX: Float, val downY: Float, val tapSlop: Float,
        val pxPerPt: Float, val pageWidth: Float?, val pageHeight: Float?,
    ) {
        var moved = false
        var preview = hit.note
        fun sample(x: Float, y: Float) {
            val dx = x - downX
            val dy = y - downY
            moved = !hit.note.locked && StickyFold.isDrag(moved, dx, dy, tapSlop)
            if (moved) preview = StickyFold.moved(hit.note, dx / pxPerPt, dy / pxPerPt, pageWidth, pageHeight)
        }
    }

    private var markerDrag: MarkerDrag? = null

    private fun stickyDragPreview(e: Element): Element =
        markerDrag?.takeIf { it.hit.note.id == e.id && it.moved }?.preview ?: e

    private fun beginStickyMarker(originalHit: StickyControlHit, event: MotionEvent, stylus: Boolean, scrolls: Boolean): Boolean {
        if (stickyStrokeTargets.isNotEmpty()) landInk()
        val fresh = region(originalHit.key, create = false)?.elements?.firstOrNull { it.id == originalHit.note.id } as? StickyElement ?: return false
        if (!isLayerWritable(fresh) || fresh.locked) { onLayerEditBlocked(); return true }
        val hit = originalHit.copy(note = fresh)
        scroller.forceFinished(true)
        removeCallbacks(longPress)
        endStickyPeek()
        if (foldId == hit.note.id) { foldAnim?.cancel(); foldId = null; redraw() }
        val slop = ViewConfiguration.get(context).scaledTouchSlop * (if (scrolls) 1f else 2f)
        markerDrag = MarkerDrag(hit, event.getPointerId(0), stylus, event.x, event.y, slop,
            scale, regionWidth(hit.key), regionHeight(hit.key))
        // Held still, a folded note is selected, like any other object. An open one is for typing.
        if (hit.control == StickyFold.Control.MARKER) postDelayed(holdMarker, ViewConfiguration.getLongPressTimeout().toLong())
        return true
    }

    private val holdMarker = Runnable {
        val drag = markerDrag?.takeIf { !it.moved } ?: return@Runnable
        cancelStickyMarker()
        markGone = true // the rest of this touch does nothing
        clearTextSelection()
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        onLongPressObject(drag.hit.key, drag.hit.note)
    }

    private fun cancelStickyMarker() {
        removeCallbacks(holdMarker)
        val hadPreview = markerDrag?.moved == true
        markerDrag = null
        if (hadPreview) redraw()
    }

    /** False when the touch turned out to be something else, for the page to handle. */
    private fun moveStickyMarker(event: MotionEvent): Boolean {
        val drag = markerDrag ?: return false
        val canceled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            (event.flags and MotionEvent.FLAG_CANCELED) != 0
        fun sample(i: Int) {
            for (h in 0 until event.historySize) drag.sample(event.getHistoricalX(i, h), event.getHistoricalY(i, h))
            drag.sample(event.getX(i), event.getY(i))
            if (drag.moved) redraw()
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val i = event.findPointerIndex(drag.pointer)
                if (i >= 0 && !canceled && !viewOnly) sample(i)
                else { cancelStickyMarker(); markGone = true }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // A resting finger must not interrupt a pen drag. A second finger zooms, and a
                // pen landing beside a finger writes, as anywhere else on the page.
                val pen = isStylus(event.getToolType(event.actionIndex))
                if (!drag.stylus || pen) {
                    cancelStickyMarker()
                    if (!pen) return false
                    beginSinglePointer(event, event.actionIndex)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                if (event.getPointerId(event.actionIndex) == drag.pointer) {
                    if (!canceled && !viewOnly) {
                        sample(event.actionIndex)
                        val moved = drag.moved
                        val preview = drag.preview
                        cancelStickyMarker()
                        if (moved) {
                            if (preview != drag.hit.note) changeSticky(drag.hit.key, drag.hit.note, preview)
                        } else activateSticky(drag.hit)
                    } else cancelStickyMarker()
                    // If a palm is still down, never turn the rest of the gesture into ink.
                    markGone = event.actionMasked == MotionEvent.ACTION_POINTER_UP
                } else if (event.actionMasked == MotionEvent.ACTION_UP) cancelStickyMarker()
            }
            MotionEvent.ACTION_CANCEL -> { cancelStickyMarker(); markGone = false }
        }
        return true
    }

    /**
     * Move one saved sticky as one undo step, retaining its exact data and stack order.
     * Page notebooks stay in their original region. Infinite canvas markers may move to another
     * tile; region origins and the passage's original coordinates must not change its link.
     */
    private fun changeSticky(key: String, old: StickyElement, new: StickyElement, undoOld: StickyElement = old, relocate: Boolean = true) {
        val source = region(key, create = false) ?: return
        val index = source.elements.indexOfFirst { it == old }
        if (index < 0 || isHeld(source.elements[index]) || new == old) return
        val target = if (relocate && regionWidth(key) == null)
            regionForNewStroke(source.originX + new.cx, source.originY + new.cy) ?: return
        else source
        clearSelection()
        endStickyPeek()
        val changes = ChangeSet()
        changes.removeElement(key, undoOld, index)
        if (source.key == target.key) {
            source.elements[index] = new
            changes.addElement(key, new, index)
        } else {
            val placed = new.copy(cx = source.originX + new.cx - target.originX, cy = source.originY + new.cy - target.originY)
            source.elements.removeAt(index)
            val at = target.elements.size
            target.elements.add(placed)
            changes.addElement(target.key, placed, at)
        }
        changes.commit()
    }

    fun foldStickyById(id: String) {
        if (viewOnly) return
        landInk()
        val pair = allElements().firstNotNullOfOrNull { (key, list) ->
            (list.firstOrNull { it.id == id } as? StickyElement)?.let { key to it }
        } ?: return
        if (!pair.second.folded) toggleSticky(pair.first, pair.second)
    }

    private var foldAnim: ValueAnimator? = null
    /** The note being folded or opened, and how open it looks now (0–1). */
    private var foldId: String? = null
    private var foldOpenness = 1f

    /** Folds an open note, or opens a folded one. One undo step. */
    fun toggleSticky(regionKey: String, previous: StickyElement) {
        if (stickyStrokeTargets.isNotEmpty()) landInk()
        val note = region(regionKey, create = false)?.elements?.firstOrNull { it.id == previous.id } as? StickyElement ?: return
        if (!isLayerWritable(note) || note.locked) return
        endStickyPeek()
        val new = if (note.folded) note.opened() else note.fold()
        replaceObject(regionKey, note, new)
        if (!new.folded && new.writeMode && !viewOnly && tool == Tool.STICKY) onStickyWriteMode()
        foldAnim?.cancel()
        // With Android's "Remove animations" on, the note just switches.
        if (!ValueAnimator.areAnimatorsEnabled()) return
        foldId = note.id
        foldOpenness = if (new.folded) 1f else 0f
        foldAnim = ValueAnimator.ofFloat(foldOpenness, if (new.folded) 0f else 1f).apply {
            duration = 180
            addUpdateListener { foldOpenness = it.animatedValue as Float; redraw() }
            doOnEnd { foldId = null; redraw() }
            start()
        }
    }

    /** How many notes of the notebook are open, and how many are folded. */
    fun stickyCounts(): Pair<Int, Int> {
        var open = 0
        var folded = 0
        for (key in allRegionKeys()) for (e in region(key, create = false)?.elements.orEmpty()) {
            if (e is StickyElement) if (e.folded) folded++ else open++
        }
        return open to folded
    }

    /** Folds every sticky note of the notebook, or opens them all. One undo step. */
    fun foldAllStickies(fold: Boolean) {
        landInk()
        clearSelection()
        endStickyPeek()
        val changes = ChangeSet()
        for (key in allRegionKeys()) {
            val region = region(key, create = false) ?: continue
            for ((i, e) in region.elements.toList().withIndex()) {
                if (e !is StickyElement || e.folded == fold || !isLayerWritable(e) || e.locked) continue
                val new = if (fold) e.fold() else e.opened()
                region.elements[i] = new
                changes.removeElement(key, e)
                changes.addElement(key, new)
            }
        }
        changes.commit()
    }

    /** A note on the page, already in the colours it's shown in. */
    private fun drawSticky(canvas: Canvas, e: StickyElement, regionToScreen: Matrix) {
        if (e.id == foldId) { StickyFold.drawBetween(canvas, e.opened(), foldOpenness, regionToScreen, renderer); return }
        ElementPainter.draw(canvas, e, null, regionToCanvas = regionToScreen, inkRenderer = renderer)
        if (!e.folded) StickyFold.drawButton(canvas, e, showMode = !viewOnly)
    }

    /** The folded note the pen hovers over, and whether it's shown yet (after a moment). */
    private var peek: Pair<String, StickyElement>? = null
    private var peekShown = false
    private val showPeek = Runnable { peekShown = true; redraw() }

    private fun watchStickyPeek(event: MotionEvent) {
        val at = if (event.actionMasked == MotionEvent.ACTION_HOVER_EXIT) null
        else stickyFoldAt(event.x, event.y, 3f)?.takeIf { it.second.folded && (it.second.text.isNotBlank() || it.second.ink.isNotEmpty()) }
        if (at == peek) return
        endStickyPeek()
        peek = at
        if (at != null) postDelayed(showPeek, PEEK_DELAY_MS)
    }

    private fun endStickyPeek() {
        removeCallbacks(showPeek)
        peek = null
        if (peekShown) { peekShown = false; redraw() }
    }

    /** The hovered note, open, on top of everything and moved so all of it is on screen. */
    private fun drawStickyPeek(canvas: Canvas) {
        val (key, note) = peek?.takeIf { peekShown } ?: return
        val region = region(key, create = false) ?: return
        if (note !in region.elements || !isLayerVisible(note)) return
        val open = numbered(note.opened())
        val shown = if (showsNight(region.originX + note.cx, region.originY + note.cy)) NightMode.nightElement(open) ?: open else open
        val r = ElementGeometry.bounds(open, region.originX, region.originY, RectF())
        docToScreen.mapRect(r)
        val m = 8 * density
        val dx = minOf(0f, width - m - r.right).let { if (r.left + it < m) m - r.left else it }
        val dy = minOf(0f, height - m - r.bottom).let { if (r.top + it < m) m - r.top else it }
        canvas.save()
        canvas.translate(dx, dy)
        canvas.concat(docToScreen)
        canvas.translate(region.originX, region.originY)
        val transform = Matrix(docToScreen).apply {
            preTranslate(region.originX, region.originY)
            postTranslate(dx, dy - contentSlide)
        }
        ElementPainter.draw(canvas, shown, null, regionToCanvas = transform, inkRenderer = renderer)
        canvas.restore()
    }

    // ---- Notes linked to a passage --------------------------------------------------------------
    // The passage has a thin line under it in the note's colour. A tap on the reference in the note
    // goes to the passage, a tap on the passage to its note: any tool but the lasso, view-only too.
    // The rules and the drawing are in [PassageLinks].

    /** The reference in an open note was tapped. */
    var onReferenceTap: (regionKey: String, note: StickyElement) -> Unit = { _, _ -> }
    /** A linked passage was tapped: [note] is the note about it. */
    var onPassageTap: (regionKey: String, note: StickyElement) -> Unit = { _, _ -> }

    /** Every region's objects, with its key. */
    protected abstract fun allElements(): Sequence<Pair<String, List<Element>>>

    /** The page passages at a document point belong to (or the canvas); null off the page. */
    protected abstract fun passageRegion(docX: Float, docY: Float): String?

    /** Linked notes by the page their passage is on; null = look through the notebook again. */
    protected var passages: Map<String, List<Pair<String, StickyElement>>>? = null
    private fun passagesNow() = passages ?: PassageLinks.byRegion(
        if (layerPolicy.notesOnly) allElements() else allElements().map { (key, elements) -> key to elements.filter { isLayerVisible(it) } }
    ).also { passages = it }

    /** The note being typed in, so its passage is marked before the note is saved. */
    var typedNote: StickyElement? = null
        set(value) { if (field?.link != value?.link || field?.fillArgb != value?.fillArgb) redraw(); field = value }

    private fun numbered(e: Element): Element = PassageLinks.numbered(e, ::regionNumber)

    /** The reference of a note being typed in, with its page number. */
    fun numberedNote(e: StickyElement) = numbered(e) as StickyElement

    private fun LinkBox.placed(ox: Float, oy: Float) = RectF(left + ox, top + oy, right + ox, bottom + oy)

    private fun drawPassages(canvas: Canvas) {
        if (notesHidden) return
        val m = Matrix()
        val r = RectF()
        val all = typedNote?.takeIf { isLayerVisible(it) }?.let { note ->
            note.link?.let { l -> passagesNow() + (l.region to passagesNow()[l.region].orEmpty() + (l.region to note)) }
        } ?: passagesNow()
        if (all.isEmpty()) return
        val save = canvas.save()
        for (region in regionsIn(toDocX(0f), toDocY(0f), toDocX(width.toFloat()), toDocY(height.toFloat()))) {
            if (region.elements.none { it is StickyElement }) continue
            m.setTranslate(region.originX, region.originY)
            m.postConcat(docToScreen)
            PassageLinks.clipOutNotes(canvas, m, region.elements.filter { !isHidden(it) && it.id != editingElementId }.map(::stickyDragPreview))
        }
        for ((key, notes) in all) {
            val (ox, oy) = searchOrigin(key) ?: continue
            m.setTranslate(ox, oy)
            m.postConcat(docToScreen)
            for ((_, note) in notes) {
                val link = note.link ?: continue
                val b = link.bounds
                r.set(b.left, b.top, b.right, b.bottom)
                m.mapRect(r)
                if (r.bottom < -20 || r.top > height + 20 || r.right < 0 || r.left > width) continue
                PassageLinks.drawPassage(canvas, m, link, note.fillArgb, looksDark(b.left + ox, b.top + oy), 1.3f * density)
            }
        }
        canvas.restoreToCount(save)
    }

    /** The open note whose reference is at a screen point; nothing through another note on top. */
    private fun referenceAt(sx: Float, sy: Float, slopDp: Float): Pair<String, StickyElement>? {
        if (notesHidden) return null
        val x = toDocX(sx)
        val y = toDocY(sy)
        val slop = slopDp * density / scale
        for (region in regionsIn(x - slop, y - slop, x + slop, y + slop)) for (e in hitElements(region.elements)) {
            if (e !is StickyElement || e.folded || isHidden(e) || e.id == editingElementId) continue
            if (PassageLinks.hitsReference(e, x - region.originX, y - region.originY, slop)) return region.key to e
            if (ElementGeometry.bounds(e, region.originX, region.originY, RectF()).contains(x, y)) return null
        }
        return null
    }

    /**
     * The note about the passage at a screen point. While [writing] on one's own handwriting only the
     * line under it counts, so dots on letters stay ink.
     */
    private fun passageAt(sx: Float, sy: Float, slackDp: Float, writing: Boolean): Pair<String, StickyElement>? {
        if (notesHidden) return null
        val x = toDocX(sx)
        val y = toDocY(sy)
        val key = passageRegion(x, y) ?: return null
        val notes = passagesNow()[key] ?: return null
        val (ox, oy) = searchOrigin(key) ?: return null
        val slack = slackDp * density / scale
        val lineOnly = writing && printedPageAt(x, y) == null
        fun hit(b: LinkBox, area: Boolean): Boolean {
            val r = b.placed(ox, oy).apply { inset(-slack, -slack) }
            if (!r.contains(x, y)) return false
            if (!lineOnly) return true
            r.inset(2 * slack, 2 * slack)
            return if (area) !r.contains(x, y) else y > r.bottom
        }
        val found = notes.filter { (_, n) -> n.link!!.let { l -> l.boxes.any { hit(it, l.text.isEmpty()) } } }
            .minByOrNull { (_, n) -> n.link!!.bounds.let { (it.right - it.left) * (it.bottom - it.top) } } ?: return null
        // Not through something lying on top of it.
        val covered = elementAt<Element>(x, y)?.second
        return found.takeUnless { covered is StickyElement || covered is TableElement || covered is io.github.parthkinkar.openink.model.ImageElement && printedPageAt(x, y) != null }
    }

    /** The selected text as a passage a note can be linked to. */
    fun textPassage(): PassageLink? {
        val s = textSelection ?: return null
        val boxes = s.block.lineBoxes(s.from, s.to).map { LinkBox(it.left, it.top, it.right, it.bottom) }
        return if (boxes.isEmpty()) null else PassageLink(s.block.regionKey, boxes, s.block.text(s.from, s.to).trim())
    }

    /** What the lasso has (or the circled part of a printed page) as an area a note can be linked to. */
    fun lassoPassage(): PassageLink? {
        val area = printedArea?.let(::RectF) ?: if (selection.isEmpty()) return null else RectF(selectionBounds).apply { inset(-3f, -3f) }
        val key = passageRegion(area.centerX(), area.centerY()) ?: return null
        val (ox, oy) = searchOrigin(key) ?: return null
        return PassageLink(key, listOf(LinkBox(area.left - ox, area.top - oy, area.right - ox, area.bottom - oy)))
    }

    /** The one sticky note that's selected, with its region; null if anything else is. */
    fun selectedSticky(): Pair<String, StickyElement>? = selection.singleOrNull()?.let { s -> (s.element as? StickyElement)?.let { s.key to it } }

    /** The top-left corner (document coordinates) for a new note about [link]. */
    fun placeForNote(link: PassageLink, w: Float, h: Float): Pair<Float, Float> {
        val (ox, oy) = searchOrigin(link.region) ?: (0f to 0f)
        val b = link.bounds.let { LinkBox(it.left + ox, it.top + oy, it.right + ox, it.bottom + oy) }
        val page = regionWidth(link.region)?.let { LinkBox(ox, oy, ox + it, oy + (regionHeight(link.region) ?: 0f)) }
        val m = 10 * density
        val view = LinkBox(toDocX(chrome.left + m), toDocY(chrome.top + m), toDocX(width - chrome.right - m), toDocY(height - chrome.bottom - m))
        val taken = ArrayList<LinkBox>()
        for (region in regionsIn(view.left, view.top, view.right, view.bottom)) for (e in region.elements) if (e is StickyElement) {
            ElementGeometry.bounds(e, region.originX, region.originY, RectF()).let { taken += LinkBox(it.left, it.top, it.right, it.bottom) }
        }
        return PassageLinks.place(b, page, view, w, h, taken)
    }

    /** Scrolls up so linked note [e] can be typed in above the keyboard, without losing sight of its passage. */
    fun makeRoomFor(e: StickyElement, need: Float, visibleBottom: Float) {
        val link = e.link ?: return
        val passageTop = searchOrigin(link.region)?.let { (_, oy) -> screenY(link.bounds.top + oy) } ?: Float.NEGATIVE_INFINITY
        scrollByScreen(PassageLinks.keyboardScroll(need, screenY(e.cy - e.height / 2), passageTop, chrome.top + 8 * density, visibleBottom, 130 * density))
    }

    /** Links note [id] to a passage, or takes its link away (null). The note grows if it must. One undo step. */
    fun linkNote(id: String, link: PassageLink?) {
        for ((key, list) in allElements()) {
            val note = list.firstOrNull { it.id == id } as? StickyElement ?: continue
            replaceObject(key, note, StickyMeasure.fitted(note.copy(link = link)))
            return
        }
    }

    /** Whether the page a passage is on is still in this notebook. */
    fun hasPassage(link: PassageLink) = searchOrigin(link.region) != null

    /** Whether [box] of region [key] can be seen, clear of the bars. */
    fun isInView(key: String, box: LinkBox): Boolean {
        val (ox, oy) = searchOrigin(key) ?: return false
        val r = box.placed(ox, oy).also { docToScreen.mapRect(it) }
        return r.left >= chrome.left && r.right <= width - chrome.right && r.top >= chrome.top && r.bottom <= height - chrome.bottom
    }

    /** Brings a passage into view, if it isn't, and lights it up. */
    fun showPassage(link: PassageLink) {
        val b = link.bounds
        showMark(link.region, RectF(b.left, b.top, b.right, b.bottom), 0f, 0f, link.boxes.map { it.placed(0f, 0f) }, besideEdge = false)
    }

    /** Where note [note] of region [key] is, in the coordinates [isInView] and [showNote] take. */
    private fun noteBox(key: String, note: StickyElement): Pair<String, LinkBox>? {
        val (ox, oy) = regionOrigin(key) ?: return null
        val r = ElementGeometry.bounds(note, ox, oy, RectF())
        val home = passageRegion(r.centerX(), r.centerY()) ?: return null
        val (hx, hy) = searchOrigin(home) ?: return null
        return home to LinkBox(r.left - hx, r.top - hy, r.right - hx, r.bottom - hy)
    }

    /** Whether at least half of a note can be seen: then the page stays where it is. */
    fun isNoteInView(key: String, note: StickyElement): Boolean {
        val (ox, oy) = regionOrigin(key) ?: return false
        val r = ElementGeometry.bounds(note, ox, oy, RectF()).also { docToScreen.mapRect(it) }
        val whole = r.width() * r.height()
        return r.intersect(chrome.left, chrome.top, width - chrome.right, height - chrome.bottom) && r.width() * r.height() >= whole / 2
    }

    /** Lights a note up, after bringing it into view if it isn't. */
    fun showNote(key: String, note: StickyElement) {
        if (isNoteInView(key, note)) {
            val (ox, oy) = regionOrigin(key) ?: return
            return flashPlace(ElementGeometry.bounds(note, ox, oy, RectF()))
        }
        val (home, b) = noteBox(key, note) ?: return
        showMark(home, RectF(b.left, b.top, b.right, b.bottom), 0f, 0f, besideEdge = false)
    }

    /** The linked note the pen hovers over (or over its passage), and whether its line is shown yet. */
    private var passageHover: Pair<String, StickyElement>? = null
    private var passageHoverShown = false
    private val showPassageHover = Runnable { passageHoverShown = true; redraw() }

    private fun watchPassageHover(event: MotionEvent) {
        val at = if (event.actionMasked == MotionEvent.ACTION_HOVER_EXIT || notesHidden || mode != Mode.IDLE || passagesNow().isEmpty()) null else {
            val on = elementAt<StickyElement>(toDocX(event.x), toDocY(event.y))
            if (on != null) on.takeIf { it.second.link != null && it.second.id != editingElementId && !isHidden(it.second) }
            else passageAt(event.x, event.y, LINK_PEN_DP, writing = false)
        }
        if (at == passageHover) return
        endPassageHover()
        passageHover = at
        if (at != null) postDelayed(showPassageHover, PEEK_DELAY_MS)
    }

    private fun endPassageHover() {
        removeCallbacks(showPassageHover)
        passageHover = null
        if (passageHoverShown) { passageHoverShown = false; redraw() }
    }

    private val passagePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** A line from the hovered note to its passage, which is lit up a little. */
    private fun drawPassageHover(canvas: Canvas) {
        val (key, note) = passageHover?.takeIf { passageHoverShown } ?: return
        val link = note.link ?: return
        val region = region(key, create = false) ?: return
        if (note !in region.elements) return
        val (ox, oy) = searchOrigin(link.region) ?: return
        val dark = looksDark(region.originX + note.cx, region.originY + note.cy)
        passagePaint.color = PassageLinks.lineColor(note.fillArgb, dark)
        passagePaint.style = Paint.Style.FILL
        passagePaint.alpha = 60
        val lines = link.boxes.map { b -> b.placed(ox, oy).also { docToScreen.mapRect(it) } }
        for (r in lines) canvas.drawRoundRect(r, 3 * density, 3 * density, passagePaint)
        val from = ElementGeometry.bounds(note, region.originX, region.originY, RectF()).also { docToScreen.mapRect(it) }
        val a = LinkBox(from.left, from.top, from.right, from.bottom)
        val ends = lines.map { PassageLinks.shortest(a, LinkBox(it.left, it.top, it.right, it.bottom)) }.minBy { hypot(it[2] - it[0], it[3] - it[1]) }
        if (hypot(ends[2] - ends[0], ends[3] - ends[1]) < 2 * density) return
        passagePaint.alpha = 255
        passagePaint.strokeWidth = 2 * density
        passagePaint.strokeCap = Paint.Cap.ROUND
        canvas.drawLine(ends[0], ends[1], ends[2], ends[3], passagePaint)
        canvas.drawCircle(ends[2], ends[3], 4 * density, passagePaint)
    }

    // ---- Links of imported PDFs ---------------------------------------------------------------
    // A finger that scrolls (and the pen in view-only) opens a link with a still tap. While writing,
    // the touch draws as usual; if it turns out to be a quick, still tap on a link, the dot is
    // dropped and the link opens, so underlining and writing over links work.

    /** A link of a PDF page, with that page's origin in document coordinates. */
    class PlacedPdfLink(val link: PdfLink, val originX: Float, val originY: Float)

    /** The pen (or a finger that draws) opens links too, not only in view-only. */
    var penOpensLinks = true
    /** False for addresses the user marked "Not a link". */
    var isLinkAllowed: (PdfLink) -> Boolean = { true }
    var onPdfLinkTap: (PdfLink) -> Unit = {}
    /** What a hovering pen reads beside a link: its address or page. */
    var pdfLinkName: (PdfLink) -> String? = { null }

    /** The links of the PDF page at a document point, and the page's origin; null if it isn't a PDF page. */
    protected open fun pdfLinksAt(docX: Float, docY: Float): Triple<List<PdfLink>, Float, Float>? = null

    private fun pdfLinkAt(sx: Float, sy: Float, slackDp: Float): PlacedPdfLink? {
        val x = toDocX(sx)
        val y = toDocY(sy)
        val (links, ox, oy) = pdfLinksAt(x, y) ?: return null
        val link = PdfLinks.pick(links.filter(isLinkAllowed), x - ox, y - oy, slackDp * density / scale) ?: return null
        // Not through something lying on top of it.
        val covered = elementAt<Element>(x, y)?.second
        if (covered is StickyElement || covered is TableElement || covered is TextElement || covered is io.github.parthkinkar.openink.model.ImageElement) return null
        return PlacedPdfLink(link, ox, oy)
    }

    private fun toolOpensLinks() = viewOnly || (penOpensLinks &&
        (tool == Tool.PEN || tool == Tool.HIGHLIGHTER || tool == Tool.SHAPE || tool == Tool.LASER))

    /** What a quick, still tap here opens: a link, or the note about this passage. */
    private var linkDown: (() -> Unit)? = null
    private var linkDownX = 0f
    private var linkDownY = 0f

    /** True when the touch that ends here was a tap on a link (what it drew is dropped). */
    private fun handlePdfLinkTouch(event: MotionEvent): Boolean {
        val stylus = isStylus(event.getToolType(0))
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                endLinkHover()
                linkDownX = event.x; linkDownY = event.y
                val scrolls = viewOnly || (!stylus && stylusOnly) // taps come through watchLongPress
                val erases = event.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER || (event.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0
                linkDown = if (scrolls || erases || selection.isNotEmpty() || !toolOpensLinks()) null
                else (if (stylus) LINK_PEN_DP else LINK_FINGER_DP).let { slack ->
                    pdfLinkAt(event.x, event.y, slack)?.let { hit -> { onPdfLinkTap(hit.link) } }
                        ?: passageAt(event.x, event.y, slack, writing = !viewOnly)?.let { (key, note) -> { onPassageTap(key, note) } }
                }
            }
            MotionEvent.ACTION_MOVE -> if (linkDown != null) {
                val still = if (stylus) LINK_STILL_PEN_DP * density else ViewConfiguration.get(context).scaledTouchSlop.toFloat()
                if (hypot(event.x - linkDownX, event.y - linkDownY) > still) linkDown = null
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> linkDown = null
            MotionEvent.ACTION_UP -> {
                val hit = linkDown ?: return false
                linkDown = null
                val canceled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && (event.flags and MotionEvent.FLAG_CANCELED) != 0
                if (canceled || event.eventTime - event.downTime > LINK_TAP_MS) return false
                removeCallbacks(longPress)
                abortCurrent(event)
                redraw()
                hit()
                return true
            }
        }
        return false
    }

    /** The link under a hovering pen, and whether its outline is shown yet. */
    private var linkHover: PlacedPdfLink? = null
    private var linkHoverShown = false
    private val showLinkHover = Runnable { linkHoverShown = true; redraw() }

    /** The link badge under a hovering pen: its things are outlined and named. */
    private var badgeHover: Pair<String, io.github.parthkinkar.openink.model.LinkMarkElement>? = null
    /** What a hovering pen reads beside a link badge: where it leads. */
    var linkMarkName: (io.github.parthkinkar.openink.model.LinkMarkElement) -> String? = { null }

    private fun watchLinkHover(event: MotionEvent) {
        val badge = if (event.actionMasked == MotionEvent.ACTION_HOVER_EXIT) null else linkMarkAt(event.x, event.y, pen = !viewOnly)
        if (badge != null) {
            if (badge.second.id == badgeHover?.second?.id) return
            endLinkHover()
            badgeHover = badge
            postDelayed(showLinkHover, LINK_HOVER_MS)
            return
        }
        if (badgeHover != null) endLinkHover()
        val at = if (event.actionMasked == MotionEvent.ACTION_HOVER_EXIT || !toolOpensLinks()) null else pdfLinkAt(event.x, event.y, LINK_PEN_DP)
        if (at?.link === linkHover?.link && at?.originY == linkHover?.originY) return
        endLinkHover()
        linkHover = at
        if (at != null) postDelayed(showLinkHover, LINK_HOVER_MS)
    }

    private fun endLinkHover() {
        removeCallbacks(showLinkHover)
        linkHover = null
        badgeHover = null
        if (linkHoverShown) { linkHoverShown = false; redraw() }
    }

    private var placeFlash: List<RectF>? = null
    private var placeFlashAlpha = 0f
    private var placeFlashAnim: ValueAnimator? = null

    /** Lights up an area (document coordinates) for a moment, to show where a link led. */
    fun flashPlace(area: RectF) = flashPlaces(listOf(area))

    private fun flashPlaces(area: List<RectF>) {
        placeFlashAnim?.cancel()
        placeFlash = area
        placeFlashAlpha = 1f
        // A delay before it fades; with Android's animations off it simply goes away after that.
        placeFlashAnim = ValueAnimator.ofFloat(1f, 0f).apply {
            startDelay = 500
            duration = 700
            addUpdateListener { placeFlashAlpha = it.animatedValue as Float; redraw() }
            start()
        }
        if (!ValueAnimator.areAnimatorsEnabled()) {
            placeFlashAnim?.cancel()
            postDelayed({ if (placeFlash === area) { placeFlash = null; redraw() } }, 1000)
        }
        redraw()
    }

    private val linkPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linkBox = RectF()

    private fun drawPdfLinks(canvas: Canvas) {
        val round = 4 * density
        placeFlash?.takeIf { placeFlashAlpha > 0f }?.forEach { area ->
            docToScreen.mapRect(linkBox, area)
            linkPaint.style = Paint.Style.FILL
            linkPaint.color = LINK_COLOR
            linkPaint.alpha = (placeFlashAlpha * 70).roundToInt()
            canvas.drawRoundRect(linkBox, round, round, linkPaint)
        }
        if (!linkHoverShown) return
        badgeHover?.let { (key, mark) ->
            val region = region(key, create = false) ?: return
            val all = RectF()
            ElementGeometry.bounds(mark, region.originX, region.originY, all)
            if (mark.isAround && mark.rotation == 0f) all.right -= mark.roomBeside
            docToScreen.mapRect(all)
            linkPaint.style = Paint.Style.STROKE
            linkPaint.strokeWidth = 1.5f * density
            linkPaint.color = LINK_COLOR
            canvas.drawRoundRect(all, round, round, linkPaint)
            linkMarkName(mark)?.let { drawLinkName(canvas, all, it) }
            return
        }
        val hover = linkHover ?: return
        linkPaint.style = Paint.Style.STROKE
        linkPaint.strokeWidth = 1.5f * density
        linkPaint.color = LINK_COLOR
        val all = RectF()
        for (a in hover.link.areas) {
            linkBox.set(a)
            linkBox.offset(hover.originX, hover.originY)
            docToScreen.mapRect(linkBox)
            linkBox.inset(-2 * density, -2 * density)
            canvas.drawRoundRect(linkBox, round, round, linkPaint)
            if (all.isEmpty) all.set(linkBox) else all.union(linkBox)
        }
        drawLinkName(canvas, all, pdfLinkName(hover.link) ?: return)
    }

    /** Where a hovered link leads, in a small dark label beside [all] (screen coordinates). */
    private fun drawLinkName(canvas: Canvas, all: RectF, name: String) {
        linkPaint.style = Paint.Style.FILL
        linkPaint.textSize = 13 * density
        val pad = 8 * density
        val maxText = minOf(360 * density, width - 4 * pad)
        val shown = if (linkPaint.measureText(name) <= maxText) name
        else name.take(linkPaint.breakText(name, true, maxText - linkPaint.measureText("…"), null)) + "…"
        val w = linkPaint.measureText(shown) + 2 * pad
        val h = 26 * density
        val left = all.left.coerceIn(pad, maxOf(pad, width - w - pad))
        // Above the link, where the hand doesn't cover it; below when there's no room under the bars.
        val top = if (all.top - h - 6 * density > padTop) all.top - h - 6 * density else all.bottom + 6 * density
        linkBox.set(left, top, left + w, top + h)
        linkPaint.color = 0xF0202127.toInt()
        canvas.drawRoundRect(linkBox, h / 2, h / 2, linkPaint)
        linkPaint.color = 0xFFF2F2F5.toInt()
        canvas.drawText(shown, left + pad, top + h / 2 - (linkPaint.ascent() + linkPaint.descent()) / 2, linkPaint)
    }

    // ---- To-do ticks ------------------------------------------------------------------------
    // A tap on a tick's circle (pen, or a finger while fingers scroll) toggles its task, in any
    // tool but the lasso (which selects and moves ticks like other objects), view-only too.

    /** A tick was tapped (the editor ticks or unticks its task). */
    var onTaskMarkTap: (regionKey: String, mark: io.github.parthkinkar.openink.model.TaskMarkElement) -> Unit = { _, _ -> }
    /** A link was tapped, at a screen point. */
    var onLinkMarkTap: (regionKey: String, mark: io.github.parthkinkar.openink.model.LinkMarkElement, x: Float, y: Float) -> Unit = { _, _, _, _ -> }
    /** A finger (or the pen, on the badge) was held on a link. */
    var onLinkMarkHold: (regionKey: String, mark: io.github.parthkinkar.openink.model.LinkMarkElement, x: Float, y: Float) -> Unit = { _, _, _, _ -> }
    /** A finger's tap anywhere on what was linked opens it, whatever the tool; otherwise only its badge while editing (Settings). */
    var linkTapsAnywhere = true
    /** The pen rests on a link's badge. */
    private val markHold = Runnable {
        val hold = markHeld ?: return@Runnable
        if (markTap == null) return@Runnable
        markTap = null
        markGone = true // lifting the pen does nothing more
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        hold()
    }
    private var markHeld: (() -> Unit)? = null
    private var markTap: ((MotionEvent) -> Unit)? = null
    private var markDownX = 0f
    private var markDownY = 0f

    /** The tick under a screen point, with its region. */
    private fun taskMarkAt(sx: Float, sy: Float): Pair<String, io.github.parthkinkar.openink.model.TaskMarkElement>? {
        if (notesHidden) return null
        val x = toDocX(sx)
        val y = toDocY(sy)
        val slop = 10f * density / scale
        for (region in regionsIn(x - slop, y - slop, x + slop, y + slop)) {
            val hit = TaskMarks.hit(hitElements(region.elements).asReversed(), x - region.originX, y - region.originY, slop) ?: continue
            if (!isHidden(hit)) return region.key to hit
        }
        return null
    }

    /** The link whose things lie under a screen point (its badge needn't be hit), with the region of its badge. */
    private fun linkedAt(sx: Float, sy: Float): Pair<String, io.github.parthkinkar.openink.model.LinkMarkElement>? {
        if (notesHidden) return null
        val x = toDocX(sx)
        val y = toDocY(sy)
        var best: Pair<String, io.github.parthkinkar.openink.model.LinkMarkElement>? = null
        val box = RectF()
        val slop = 4f * density / scale // small writing is hard to hit
        for (region in regionsIn(x - slop, y - slop, x + slop, y + slop)) for (e in region.elements) {
            if (e !is io.github.parthkinkar.openink.model.LinkMarkElement || isHidden(e)) continue
            ElementGeometry.bounds(e, region.originX, region.originY, box)
            if (e.isAround && e.rotation == 0f) box.right -= e.roomBeside // the room for the badge isn't linked
            box.inset(-slop, -slop)
            // Of links inside one another, the smallest.
            if (box.contains(x, y) && (best == null || e.width * e.height < best.second.let { it.width * it.height })) best = region.key to e
        }
        return best
    }

    /** What was linked reacts, not only the badge. With the text tool a tap on linked text is for typing in it. */
    private fun linksOpenAnywhere() = viewOnly || tool == Tool.LASSO || (linkTapsAnywhere && tool != Tool.TEXT)

    /** The link badge under a screen point, with its region. */
    private fun linkMarkAt(sx: Float, sy: Float, pen: Boolean = false): Pair<String, io.github.parthkinkar.openink.model.LinkMarkElement>? {
        if (notesHidden) return null
        val x = toDocX(sx)
        val y = toDocY(sy)
        // Hardly more than the badge itself for a pen, which must be able to write right beside it.
        val slop = (if (pen) 2.5f else 12f) * density / scale
        for (region in regionsIn(x - slop, y - slop, x + slop, y + slop)) {
            val hit = LinkMarks.hit(hitElements(region.elements).asReversed(), x - region.originX, y - region.originY, slop) ?: continue
            if (!isHidden(hit)) return region.key to hit
        }
        return null
    }

    // ---- Placed recordings ----------------------------------------------------------------------

    /** A placed recording was tapped. */
    var onRecordingTap: (regionKey: String, mark: io.github.parthkinkar.openink.model.RecordingMarkElement) -> Unit = { _, _ -> }
    /** One was held, at a screen point. */
    var onRecordingHold: (regionKey: String, mark: io.github.parthkinkar.openink.model.RecordingMarkElement, x: Float, y: Float) -> Unit = { _, _, _, _ -> }

    /** This notebook's recordings as last heard ([setRecordings]). */
    private var recordingsHere: List<io.github.parthkinkar.openink.audio.Recording>? = null

    /**
     * The notebook's list of recordings changed: pills show the new names, and grey where there's no
     * recording any more. Not a step to undo. The steps there are know the objects by what they look
     * like, so a pill with a new width is the same one in them too.
     */
    fun setRecordings(list: List<io.github.parthkinkar.openink.audio.Recording>) {
        recordingsHere = list
        for (key in allRegionKeys()) {
            val region = region(key, create = false) ?: continue
            if (region.elements.none { it is io.github.parthkinkar.openink.model.RecordingMarkElement }) continue
            RecordingMarks.learn(region.elements, list)
            var changed = false
            for (i in region.elements.indices) {
                val fitted = fitted(key, region.elements[i])
                if (fitted != region.elements[i]) { region.elements[i] = fitted; changed = true }
            }
            if (changed) markModified(key)
        }
        fun change(c: RegionChange) =
            if ((c.removedElements + c.addedElements).none { it is io.github.parthkinkar.openink.model.RecordingMarkElement }) c
            else c.copy(removedElements = c.removedElements.map { fitted(c.key, it) }, addedElements = c.addedElements.map { fitted(c.key, it) })
        for (stack in listOf(undoStack, redoStack)) for (i in stack.indices) {
            val edit = stack[i]
            val changes = edit.changes.map(::change)
            if (changes != edit.changes) stack[i] = Edit(changes, edit.structure, edit.layerDeletion)
        }
        if (selection.any { it.element is io.github.parthkinkar.openink.model.RecordingMarkElement }) clearSelection()
        redraw()
    }

    private fun fitted(key: String, e: Element): Element =
        if (e is io.github.parthkinkar.openink.model.RecordingMarkElement) RecordingMarks.fitted(e, regionWidth(key) ?: Float.MAX_VALUE) else e

    /** The placed recording under a screen point, with its region. */
    private fun recordingAt(sx: Float, sy: Float, pen: Boolean = false): Pair<String, io.github.parthkinkar.openink.model.RecordingMarkElement>? {
        if (notesHidden) return null
        val x = toDocX(sx)
        val y = toDocY(sy)
        // For a pen no more than the pill, so one can write right beside it.
        val slop = (if (pen) 0f else 6f) * density / scale
        for (region in regionsIn(x - slop, y - slop, x + slop, y + slop)) {
            val hit = RecordingMarks.hit(hitElements(region.elements), x - region.originX, y - region.originY, slop) ?: continue
            if (!isHidden(hit)) return region.key to hit
        }
        return null
    }

    /**
     * Places a recording with its microphone at a document point, in the active layer. One undo step.
     * False when nothing can be added there now.
     */
    fun placeRecording(rec: io.github.parthkinkar.openink.audio.Recording, docX: Float, docY: Float): Boolean {
        val layer = activeLayerId?.takeIf { layerPolicy.isWritable(it) } ?: return false
        val to = regionForNewStroke(docX, docY) ?: return false
        val page = regionWidth(to.key)
        // As high as a line of small writing; on the endless canvas as large as it looks on screen now.
        val height = if (page != null) minOf(18f, page * 0.04f) else (34f * density / scale).coerceIn(8f, 90f)
        val limit = page ?: Float.MAX_VALUE
        val pill = RecordingMarks.place(newId(), rec, docX - to.originX, docY - to.originY, height, limit).withLayer(layer)
        RecordingMarks.learn(listOf(pill), recordingsHere.orEmpty() + rec)
        to.elements.add(pill)
        ChangeSet().apply { addElement(to.key, pill) }.commit()
        return true
    }

    /**
     * Set while the user picks a place on the page: gets the document point that was tapped, with
     * pen or finger, whatever the tool. One finger (or the pen) scrolls meanwhile, two zoom.
     */
    var onPlacePicked: ((x: Float, y: Float) -> Unit)? = null
        set(value) {
            field = value
            if (value != null) clearSelection()
        }
    private var placingNow = false
    private var placeStill = false

    private fun placingTouch(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) placingNow = onPlacePicked != null
        if (!placingNow) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                scroller.forceFinished(true)
                tapeTarget = null
                fingerDownX = event.x; fingerDownY = event.y
                placeStill = isStylus(event.getToolType(0)) ||
                    event.eventTime - lastStylusTime >= PEN_NEARBY_MS && event.touchMajor <= PALM_DP * density
                startPan(event, 0)
            }
            MotionEvent.ACTION_POINTER_DOWN -> { placeStill = false; abortCurrent(event); beginZoom(event) }
            MotionEvent.ACTION_MOVE -> {
                if (hypot(event.x - fingerDownX, event.y - fingerDownY) > ViewConfiguration.get(context).scaledTouchSlop) placeStill = false
                if (mode == Mode.PAN && !placeStill) movePan(event) else if (mode == Mode.ZOOM) moveZoom(event)
            }
            MotionEvent.ACTION_POINTER_UP -> if (mode == Mode.ZOOM) {
                if (event.pointerCount - 1 >= 2) beginZoom(event, excludeIndex = event.actionIndex)
                else startPan(event, if (event.actionIndex == 0) 1 else 0)
            } else if (event.getPointerId(event.actionIndex) == activePointerId) finishCurrent(event)
            MotionEvent.ACTION_UP -> {
                placingNow = false
                val canceled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && (event.flags and MotionEvent.FLAG_CANCELED) != 0
                if (placeStill && !canceled) { abortCurrent(event); onPlacePicked?.invoke(toDocX(event.x), toDocY(event.y)) }
                else finishCurrent(event)
            }
            MotionEvent.ACTION_CANCEL -> { placingNow = false; abortCurrent(event); endPull(release = false) }
        }
        return true
    }

    /**
     * A text box line's checkbox ("☐" / "☑" starting a paragraph) under a screen point: its region,
     * the box and where the paragraph starts.
     */
    private fun checklistAt(sx: Float, sy: Float): Triple<String, TextElement, Int>? {
        if (notesHidden) return null
        val x = toDocX(sx)
        val y = toDocY(sy)
        val box = RectF()
        for (region in regionsIn(x - 1, y - 1, x + 1, y + 1)) {
            val lx = x - region.originX
            val ly = y - region.originY
            for (e in hitElements(region.elements)) {
                if (e !is TextElement || isHidden(e) || !isLayerWritable(e) || e.locked || e.id == editingElementId) continue
                if (e.text.indexOf(io.github.parthkinkar.openink.tasks.Checklist.OPEN) < 0 && e.text.indexOf(io.github.parthkinkar.openink.tasks.Checklist.DONE) < 0) continue
                ElementGeometry.bounds(e, 0f, 0f, box)
                if (!box.contains(lx, ly)) continue
                // The point in the box's own (unrotated) coordinates, from its text's top-left.
                val a = Math.toRadians(-e.rotation.toDouble())
                val dx = lx - e.cx
                val dy = ly - e.cy
                val tx = (dx * kotlin.math.cos(a) - dy * kotlin.math.sin(a)).toFloat() + e.width / 2 - TextMeasure.PAD
                val ty = (dx * kotlin.math.sin(a) + dy * kotlin.math.cos(a)).toFloat() + e.height / 2 - TextMeasure.PAD
                val layout = TextMeasure.boxLayout(e, e.width)
                if (ty < 0 || ty > layout.height) continue
                val line = layout.getLineForVertical(ty)
                val start = layout.getLineStart(line)
                if (start > 0 && e.text[start - 1] != '\n') continue // a wrapped part of a longer line
                val c = e.text.getOrNull(start)
                if (c != io.github.parthkinkar.openink.tasks.Checklist.OPEN && c != io.github.parthkinkar.openink.tasks.Checklist.DONE) continue
                val x0 = layout.getPrimaryHorizontal(start)
                val x1 = layout.getPrimaryHorizontal(minOf(start + 1, e.text.length)).let { if (it <= x0) x0 + e.fontSize else it }
                val slop = maxOf(e.fontSize * 0.4f, 6f * density / scale)
                if (tx >= x0 - slop && tx <= x1 + slop) return Triple(region.key, e, start)
            }
        }
        return null
    }

    /** Ticks or unticks a checklist line (one undo step). */
    private fun flipChecklist(key: String, box: TextElement, start: Int) {
        val flipped = io.github.parthkinkar.openink.tasks.Checklist.flipAt(box.text, start) ?: return
        replaceObject(key, box, box.copy(text = flipped))
    }

    /**
     * The pen (or a finger that draws) on a tick or a checklist box: no ink; a still tap toggles it.
     * Not with the lasso (it selects them) or the text tool (a tap opens the box for typing).
     */
    private fun handleTaskMarkTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val stylus = isStylus(event.getToolType(0))
                // A scrolling finger can drag a folded marker, but continues to scroll on all
                // other areas. View-only markers (pen and finger) fall through to ordinary pan.
                if (!stylus && (stylusOnly || viewOnly)) {
                    // Not a hand resting on the glass: that must not take a note along.
                    val palm = event.eventTime - lastStylusTime < PEN_NEARBY_MS || event.touchMajor > PALM_DP * density
                    if (!viewOnly && !palm) stickyControlAt(event.x, event.y, 8f)
                        ?.takeIf { it.control == StickyFold.Control.MARKER }
                        ?.let { return beginStickyMarker(it, event, stylus = false, scrolls = true) }
                    return false // taps come through watchLongPress
                }
                if (!viewOnly && tool == Tool.LASSO) return false
                // The eraser rubs a link badge out instead of opening it.
                val erases = !viewOnly && (tool == Tool.ERASER || event.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER ||
                    (stylus && (event.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0))
                val controlSlop = if (stylus) 3f else 8f
                val control = if (erases) null else stickyControlAt(event.x, event.y, controlSlop)
                val sticky = control?.takeUnless { viewOnly }
                val reference = if (erases || control != null) null else referenceAt(event.x, event.y, 2f)
                val sound = if (erases || control != null || reference != null) null else recordingAt(event.x, event.y, pen = stylus && !viewOnly)
                if (!viewOnly && tool == Tool.TEXT && sticky == null && reference == null && sound == null) return false
                val mark = taskMarkAt(event.x, event.y)
                val link = if (mark == null && !erases) linkMarkAt(event.x, event.y, pen = stylus && !viewOnly) else null
                val (tapX, tapY) = event.x to event.y
                val tapPointer = event.getPointerId(0)
                markModeControl = sticky?.control?.let(StickyFold::isExplicitAction) == true
                if (mark == null && link == null && sticky != null && sticky.control == StickyFold.Control.MARKER)
                    return beginStickyMarker(sticky, event, stylus, scrolls = false)
                // The sticky note tool on an open note: a drag moves it, a tap types in it. Never a second note on top.
                if (tool == Tool.STICKY && !viewOnly && !erases && mark == null && link == null && sound == null && sticky == null && reference == null &&
                    !onTypedNote(event.x, event.y))
                    stickyPaperAt(event.x, event.y)?.let { return beginStickyMarker(it, event, stylus, scrolls = false) }
                markTap = when {
                    mark != null -> ({ _: MotionEvent -> if (!isHeld(mark.second)) onTaskMarkTap(mark.first, mark.second) else onLayerEditBlocked() })
                    link != null -> ({ _: MotionEvent -> onLinkMarkTap(link.first, link.second, tapX, tapY) })
                    sound != null -> ({ _: MotionEvent -> onRecordingTap(sound.first, sound.second) })
                    sticky != null -> ({ up: MotionEvent ->
                        // Deliberate mode tap must lift on the same target.
                        if (!StickyFold.isExplicitAction(sticky.control) ||
                            (up.getPointerId(up.actionIndex) == tapPointer &&
                                sameStickyControl(sticky, stickyControlAt(up.x, up.y, controlSlop)))) activateSticky(sticky)
                    })
                    reference != null -> ({ _: MotionEvent -> onReferenceTap(reference.first, reference.second) })
                    !viewOnly -> checklistAt(event.x, event.y)?.let { (key, box, start) -> { _: MotionEvent -> flipChecklist(key, box, start) } }
                    else -> null
                } ?: return false
                markDownX = event.x; markDownY = event.y
                removeCallbacks(markHold)
                markHeld = link?.takeIf { mark == null && !isHeld(it.second) }?.let { (key, badge) -> { onLinkMarkHold(key, badge, tapX, tapY) } }
                    ?: sound?.takeIf { mark == null && link == null && !viewOnly && !isHeld(it.second) }?.let { (key, pill) -> { onRecordingHold(key, pill, tapX, tapY) } }
                if (markHeld != null) postDelayed(markHold, ViewConfiguration.getLongPressTimeout().toLong())
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (markTap == null) return markGone
                val slop = ViewConfiguration.get(context).scaledTouchSlop * 2f
                val excursion = markModeControl && (0 until event.historySize).any { h ->
                    hypot(event.getHistoricalX(0, h) - markDownX, event.getHistoricalY(0, h) - markDownY) > slop
                }
                if (excursion || hypot(event.x - markDownX, event.y - markDownY) > slop) markTap = null.also { markGone = true }
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (markTap != null && markModeControl) { markTap = null; markGone = true }
                return markTap != null || markGone
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(markHold)
                val hit = markTap
                markTap = null
                markModeControl = false
                if (markGone) { markGone = false; return true }
                if (hit == null) return false
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    (event.flags and MotionEvent.FLAG_CANCELED) == 0) hit(event)
                return true
            }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(markHold); val was = markTap != null || markGone; markTap = null; markModeControl = false; markGone = false; return was }
            else -> return markTap != null || markGone
        }
    }
    /** The pen moved off a tick it started on: the rest of that touch does nothing. */
    private var markGone = false
    private var markModeControl = false

    /** Selects one object (the tool must be the lasso). */
    fun selectObject(regionKey: String, element: Element) {
        if (element is StickyElement && stickyStrokeTargets.isNotEmpty()) landInk()
        val region = region(regionKey, create = false) ?: return
        val e = region.elements.firstOrNull { it.id == element.id } ?: return
        // Explicit object picks from a shape/table bar or finger hold are still lasso picks and
        // must respect the shared layer scope. Keep their existing explicit type override.
        if (!canTarget(e) || !isLayerVisible(e)) { onLassoFiltered(); return }
        clearTextSelection()
        setSelection(listOf(Selected(regionKey, element = e)))
    }

    private val longPress = Runnable {
        if (penElsewhere()) return@Runnable // a hand resting here while the pen writes on the other side
        if (mode != Mode.PAN) return@Runnable
        val x = toDocX(longPressX)
        val y = toDocY(longPressY)
        lastLongPress[0] = longPressX; lastLongPress[1] = longPressY; lastLongPress[2] = x; lastLongPress[3] = y
        // Table tool: a finger held on a cell of the selected table picks it; dragging picks more.
        if (tool == Tool.TABLE && !viewOnly && selectedTable()?.second?.locked == false && tableCellAtScreen(longPressX, longPressY) != null) {
            val (r, c) = tableCellAtScreen(longPressX, longPressY)!!
            endPull(release = false)
            val pointer = activePointerId
            resetPointer()
            activePointerId = pointer
            mode = Mode.TABLE
            tableAction = TableAction.CELLS
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            pickCells(CellRange(r, c, r, c))
            return@Runnable
        }
        // A link: its card, to change or remove it. View-only: holding selects text, as anywhere.
        if (!viewOnly) (linkMarkAt(longPressX, longPressY) ?: if (linksOpenAnywhere()) linkedAt(longPressX, longPressY) else null)?.takeIf { !isHeld(it.second) }?.let { (key, mark) ->
            endPull(release = false)
            resetPointer()
            clearTextSelection()
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            onLinkMarkHold(key, mark, longPressX, longPressY)
            return@Runnable
        }
        // A placed recording: its menu.
        if (!viewOnly) recordingAt(longPressX, longPressY)?.takeIf { !isHeld(it.second) }?.let { (key, pill) ->
            endPull(release = false)
            resetPointer()
            clearTextSelection()
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            onRecordingHold(key, pill, longPressX, longPressY)
            return@Runnable
        }
        // A picture or sticky note under the finger is selected (easier than the lasso).
        if (!viewOnly) {
            val hit = elementAt<io.github.parthkinkar.openink.model.ImageElement>(x, y)
                ?: elementAt<StickyElement>(x, y)
            if (hit != null) {
                endPull(release = false)
                resetPointer()
                clearTextSelection()
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                onLongPressObject(hit.first, hit.second)
                return@Runnable
            }
        }
        val snapshot = textSnapshot(x, y) ?: run {
            if (!viewOnly) { endPull(release = false); resetPointer(); onLongPressEmpty() }
            return@Runnable
        }
        val (ox, oy) = searchOrigin(snapshot.regionKey) ?: return@Runnable
        endPull(release = false)
        resetPointer() // the finger no longer scrolls
        clearTextSelection()
        onLongPressText(snapshot, x - ox, y - oy, LONG_PRESS_SLACK_DP * density / scale)
    }

    private fun startLongPress(event: MotionEvent, index: Int) {
        val stylus = isStylus(event.getToolType(index))
        // A resting palm must not select text: not while the pen is around, and not for a broad touch.
        if (!stylus && (event.eventTime - lastStylusTime < PEN_NEARBY_MS || event.getTouchMajor(index) > PALM_DP * density)) return
        longPressX = event.getX(index)
        longPressY = event.getY(index)
        longPressMoved = false
        postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
    }

    /** Cancels a pending long press when the touch moves or changes; a still tap closes a selection. */
    private fun watchLongPress(event: MotionEvent) {
        if (isStylus(event.getToolType(event.actionIndex))) lastStylusTime = event.eventTime
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                removeCallbacks(longPress)
                fingerDownX = event.x; fingerDownY = event.y
                panMoved = false
                // Touching the page to stop it scrolling isn't a tap on what lies there; neither is a resting hand.
                panTapEdits = scroller.isFinished && event.eventTime - lastStylusTime >= PEN_NEARBY_MS && event.touchMajor <= PALM_DP * density
                panModeDown = if (panTapEdits && !viewOnly)
                    stickyControlAt(event.x, event.y, 8f)?.takeIf { StickyFold.isExplicitAction(it.control) } else null
            }
            MotionEvent.ACTION_MOVE -> {
                val slop = ViewConfiguration.get(context).scaledTouchSlop
                if (!panMoved) {
                    for (h in 0 until event.historySize) {
                        panMoved = StickyFold.isDrag(panMoved, event.getHistoricalX(0, h) - fingerDownX, event.getHistoricalY(0, h) - fingerDownY, slop.toFloat())
                    }
                    panMoved = StickyFold.isDrag(panMoved, event.x - fingerDownX, event.y - fingerDownY, slop.toFloat())
                }
                if (!longPressMoved && hypot(event.x - longPressX, event.y - longPressY) > slop) {
                    longPressMoved = true
                    removeCallbacks(longPress)
                }
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                val quick = event.eventTime - event.downTime < ViewConfiguration.getLongPressTimeout()
                val hadTextSelection = textSelection != null // this tap only puts it away
                if (mode == Mode.PAN && quick && !longPressMoved && hypot(event.x - longPressX, event.y - longPressY) <= ViewConfiguration.get(context).scaledTouchSlop) {
                    clearTextSelection()
                }
                // A still finger tap on a folded note, or on an open note's fold button.
                if (mode == Mode.PAN && quick && hypot(event.x - fingerDownX, event.y - fingerDownY) <= ViewConfiguration.get(context).scaledTouchSlop) {
                    val canceled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && (event.flags and MotionEvent.FLAG_CANCELED) != 0
                    val edits = !viewOnly && !canceled && !panMoved && panTapEdits
                    val typing = noteInTyping() != null
                    if (typing && edits) {
                        if (onTypedNote(event.x, event.y)) return
                        onNoteTypingDone()
                    }
                    val hit = stickyControlAt(event.x, event.y, 8f)
                    if (!canceled && !panMoved && hit != null) {
                        if (!StickyFold.isExplicitAction(hit.control) || (edits && sameStickyControl(panModeDown, hit))) activateSticky(hit)
                        return
                    }
                    if (viewOnly || tool != Tool.LASSO) referenceAt(event.x, event.y, 6f)?.let { (key, note) -> onReferenceTap(key, note); return }
                    // On an open note: type in it, whatever the tool is.
                    if (edits && tool != Tool.LASSO && taskMarkAt(event.x, event.y) == null && linkMarkAt(event.x, event.y) == null && recordingAt(event.x, event.y) == null) {
                        if (stickyStrokeTargets.isNotEmpty()) landInk()
                        stickyPaperAt(event.x, event.y)?.let { if (!isHeld(it.note)) onFingerOnNote(it.key, it.note); return }
                    }
                    if (typing && edits) return // the tap away from the note only finished typing
                    // Typing in a text box: a tap on another one goes on there, any other only finishes.
                    if (edits && textInTyping() != null) {
                        val other = textUnderFinger(event.x, event.y)
                        if (other != null) onFingerOnText(other.first, other.second) else onTextTypingDone()
                        return
                    }
                }
                // A finger tap with the table tool (fingers scroll): pick a table, or type in a cell of the picked one.
                if (mode == Mode.PAN && quick && tool == Tool.TABLE && !viewOnly &&
                    hypot(event.x - fingerDownX, event.y - fingerDownY) <= ViewConfiguration.get(context).scaledTouchSlop
                ) {
                    if (!tableFingerTap(event.x, event.y)) plainTap(event)
                } else if (mode == Mode.PAN && quick && hypot(event.x - fingerDownX, event.y - fingerDownY) <= ViewConfiguration.get(context).scaledTouchSlop) {
                    // A still finger tap on a to-do tick toggles it.
                    taskMarkAt(event.x, event.y)?.let { (key, mark) -> if (!isHeld(mark)) onTaskMarkTap(key, mark) else onLayerEditBlocked(); return }
                    linkMarkAt(event.x, event.y)?.let { (key, mark) -> onLinkMarkTap(key, mark, event.x, event.y); return }
                    recordingAt(event.x, event.y)?.let { (key, pill) -> onRecordingTap(key, pill); return }
                    if (!viewOnly) checklistAt(event.x, event.y)?.let { (key, box, start) -> flipChecklist(key, box, start); return }
                    if (tapPlayed(event.x, event.y, PLAYED_FINGER_DP)) return
                    pdfLinkAt(event.x, event.y, LINK_FINGER_DP)?.let { onPdfLinkTap(it.link); return }
                    passageAt(event.x, event.y, LINK_FINGER_DP, writing = false)?.let { (key, note) -> onPassageTap(key, note); return }
                    // The linked things open the link as well as the badge does. Not under a hand that rests there while the pen writes.
                    if (linksOpenAnywhere() && !panMoved && (viewOnly || panTapEdits)) linkedAt(event.x, event.y)?.let { (key, mark) ->
                        endShapeEdit()
                        onLinkMarkTap(key, mark, event.x, event.y)
                        return
                    }
                    // A text box: type in it.
                    if (!viewOnly && !panMoved && panTapEdits && !hadTextSelection) textUnderFinger(event.x, event.y)?.let { (key, box) ->
                        val canceled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && (event.flags and MotionEvent.FLAG_CANCELED) != 0
                        if (canceled) return
                        endShapeEdit()
                        if (stickyStrokeTargets.isNotEmpty()) landInk()
                        onFingerOnText(key, box)
                        return
                    }
                    // A shape: its dots and bar. A tap elsewhere puts it down.
                    if (!viewOnly && !panMoved && panTapEdits) {
                        val shape = if (notesHidden) null else shapeAt(toDocX(event.x), toDocY(event.y))
                        if (shape != null) { editShape(shape.first, shape.second.id); return }
                        if (shapeEdit != null) { endShapeEdit(); return }
                    }
                    if (!hadTextSelection) plainTap(event)
                }
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> {
                panMoved = true
                panModeDown = null
                removeCallbacks(longPress)
            }
        }
    }

    /** A dot in the ink's colour and width, or the eraser's circle, under the hovering pen (switch in Settings). */
    var hoverDot = true
        set(value) { field = value; if (!value) hoverDotLayer.hide() }

    /** Where the dot goes: the pen's place, steadied where it's almost out of range. */
    private val hoverSteady = HoverSteady(density)

    private fun steadyHover(event: MotionEvent) {
        if (event.actionMasked == MotionEvent.ACTION_HOVER_EXIT) return
        for (i in 0 until event.historySize) hoverSteady.add(event.getHistoricalEventTime(i), event.getHistoricalX(i), event.getHistoricalY(i))
        hoverSteady.add(event.eventTime, event.x, event.y)
    }

    private fun watchHoverDot(event: MotionEvent) {
        val x = hoverSteady.x
        val y = hoverSteady.y
        val erases = tool == Tool.ERASER || event.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER || (event.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0
        if (!hoverDot || !::brush.isInitialized || viewOnly || crop != null || event.actionMasked == MotionEvent.ACTION_HOVER_EXIT) { hoverDotLayer.hide(); return }
        if (erases) { hoverDotLayer.showEraser(x, y, eraserSize.radiusDp * density); return }
        if (penScrollsAt(x, y, stylus = true, erase = false)) { hoverDotLayer.hide(); return }
        val (argb, width) = when (tool) {
            Tool.PEN, Tool.HIGHLIGHTER -> brush.colorIntArgb to brush.size
            Tool.SHAPE -> shapeColorArgb to shapeWidthPt
            else -> { hoverDotLayer.hide(); return }
        }
        val night = showsNight(toDocX(x), toDocY(y))
        val seen = if (night) (NightMode.ink(argb or (0xFF shl 24)) and 0xFFFFFF) or (argb and (0xFF shl 24)) else argb
        hoverDotLayer.showInk(x, y, width * scale, seen, darkPaper = night || paperDarkAt(toDocX(x), toDocY(y)))
    }

    /** The dot takes the place of Android's own mark under a hovering pen. */
    override fun onResolvePointerIcon(event: MotionEvent, pointerIndex: Int): android.view.PointerIcon? =
        if (hoverDotLayer.shown && isStylus(event.getToolType(pointerIndex))) android.view.PointerIcon.getSystemIcon(context, android.view.PointerIcon.TYPE_NULL)
        else super.onResolvePointerIcon(event, pointerIndex)

    override fun dispatchHoverEvent(event: MotionEvent): Boolean {
        val hovering = event.actionMasked == MotionEvent.ACTION_HOVER_ENTER || event.actionMasked == MotionEvent.ACTION_HOVER_MOVE
        val tape = if (hovering && mode == Mode.IDLE && event.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS) tapeAt(event.x, event.y) else null
        if (reveal.hover(tape?.second?.id)) redraw()
        if (isStylus(event.getToolType(0))) {
            lastStylusTime = event.eventTime
            onPenSeen()
            if (event.actionMasked != MotionEvent.ACTION_HOVER_EXIT) onPenOverPage()
            removeCallbacks(longPress)
            if (tape != null) {
                endStickyPeek()
                endLinkHover()
                endPassageHover()
            } else {
                watchStickyPeek(event)
                watchLinkHover(event)
                watchPassageHover(event)
            }
            steadyHover(event)
            watchHoverDot(event)
            // The laser's dot follows a hovering pen too, so it can point without touching.
            if (tool == Tool.LASER && !viewOnly) when (event.actionMasked) {
                MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> laserLayer.hover(toDocX(hoverSteady.x), toDocY(hoverSteady.y))
                MotionEvent.ACTION_HOVER_EXIT -> laserLayer.hoverEnd()
            }
        }
        return super.dispatchHoverEvent(event)
    }

    fun showTextSelection(block: TextBlock, word: Int) {
        clearSelection()
        textSelection = TextSelection(block, word, word)
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        redraw()
        onTextSelectionChanged()
    }

    fun clearTextSelection() {
        if (textSelection == null) return
        textSelection = null
        if (mode == Mode.TEXT_HANDLE) mode = Mode.IDLE
        redraw()
        onTextSelectionChanged()
    }

    fun hasTextSelection() = textSelection != null

    fun selectedText(): String? = textSelection?.let { it.block.text(it.from, it.to) }

    /** The page (or "canvas") the selected text is on. */
    fun textSelectionRegionKey(): String? = textSelection?.block?.regionKey

    /** Bounds of the selected text in document coordinates, or null. */
    fun textSelectionDocBounds(): RectF? {
        val s = textSelection ?: return null
        val (ox, oy) = searchOrigin(s.block.regionKey) ?: return null
        val boxes = s.block.lineBoxes(s.from, s.to)
        if (boxes.isEmpty()) return null
        return RectF(boxes.first()).apply { boxes.forEach { union(it) }; offset(ox, oy) }
    }

    fun selectAllText() {
        val s = textSelection ?: return
        s.from = 0
        s.to = s.block.words.lastIndex
        redraw()
        onTextSelectionChanged()
    }

    /** The selected lines in screen coordinates. */
    private fun textScreenBoxes(): List<RectF> {
        val s = textSelection ?: return emptyList()
        val (ox, oy) = searchOrigin(s.block.regionKey) ?: return emptyList()
        return s.block.lineBoxes(s.from, s.to).map { box -> RectF(box).apply { offset(ox, oy); docToScreen.mapRect(this) } }
    }

    /** Bounds of the selected text on screen; null with none, or while a handle is being dragged. */
    fun textSelectionScreenRect(): RectF? {
        if (mode == Mode.TEXT_HANDLE) return null
        val boxes = textScreenBoxes()
        if (boxes.isEmpty()) return null
        return RectF(boxes.first()).apply { boxes.forEach { union(it) }; bottom += 2 * TEXT_HANDLE_DP * density }
    }

    /** What the text bar can draw along the selected words. */
    enum class TextLine { HIGHLIGHT, UNDERLINE, STRIKE }

    /**
     * Draws highlighter ink over the selected words, or a pen line under or through them, line by
     * line. One undo step. An underline gets a date, as highlights do: that's how it's told from
     * writing ([InkMarks.isUnderline]) and gets into the list of highlights.
     */
    fun markSelectedText(line: TextLine, colorArgb: Int) {
        val layer = activeLayerId ?: return
        val s = textSelection ?: return
        val (ox, oy) = searchOrigin(s.block.regionKey) ?: return
        val changes = ChangeSet()
        val now = System.currentTimeMillis() // the same for every line: they're one passage
        for (box in s.block.lineBoxes(s.from, s.to)) {
            val height = box.height().coerceIn(2f, 120f)
            val to = regionForNewStroke(box.centerX() + ox, box.centerY() + oy) ?: continue
            val highlight = line == TextLine.HIGHLIGHT
            val y = oy - to.originY + when (line) {
                TextLine.HIGHLIGHT -> box.centerY()
                TextLine.UNDERLINE -> box.bottom
                TextLine.STRIKE -> box.centerY() + height * 0.06f // the middle of small letters
            }
            val inset = if (highlight) minOf(height * 0.2f, box.width() / 4) else 0f
            val batch = MutableStrokeInputBatch()
            batch.add(StrokeInput.create(x = box.left + ox - to.originX + inset, y = y, elapsedTimeMillis = 0L, toolType = InputToolType.MOUSE))
            batch.add(StrokeInput.create(x = box.right + ox - to.originX - inset, y = y, elapsedTimeMillis = 50L, toolType = InputToolType.MOUSE))
            val size = if (highlight) height * 0.9f else (height * 0.07f).coerceIn(0.6f, 4f)
            val stroke = Stroke(Brushes.create(if (highlight) Tool.HIGHLIGHTER else Tool.PEN, colorArgb, size), batch)
            InkMarks.set(stroke, recordClock?.invoke())
            InkMarks.setLayer(stroke, layer)
            if (line != TextLine.STRIKE) InkMarks.setDate(stroke, now)
            InkMarks.setCell(stroke, tableCellFor(stroke, to))
            to.strokes.add(stroke)
            changes.add(to.key, stroke)
        }
        clearTextSelection()
        changes.commit()
    }

    // ---- Highlights, notes and bookmarks (the list in the ⋯ menu) ----------------------------------

    /**
     * What the list needs of one page (or the canvas): its highlighter strokes and underlines, sticky notes, and
     * everything on it, to find the text under a highlight. In region coordinates.
     */
    class MarkSource(
        val snapshot: RegionSnapshot, val page: Page?, val number: Int?,
        val highlights: List<Stroke>, val notes: List<StickyElement>,
    )

    /** Every page (or the canvas) that has a highlight, a sticky note or a bookmark. */
    abstract fun markSources(): List<MarkSource>

    protected fun markSource(snapshot: RegionSnapshot, page: Page?, number: Int?): MarkSource? {
        val highlights = snapshot.strokes.mapNotNull { p -> p.stroke.takeIf { InkOrder.isHighlighter(it) || InkMarks.isUnderline(it) } }
        val notes = snapshot.elements.filterIsInstance<StickyElement>()
        return if (highlights.isEmpty() && notes.isEmpty() && page?.bookmarked != true) null
        else MarkSource(snapshot, page, number, highlights, notes)
    }

    /**
     * Brings [box] of region [key] into the part of the view that [coveredLeft] and [coveredRight]
     * (pixels under a side panel) leave free, and lights it up. False when it's gone.
     */
    fun showMark(key: String, box: RectF, coveredLeft: Float, coveredRight: Float, lines: List<RectF> = listOf(box), besideEdge: Boolean = true): Boolean {
        val (ox, oy) = searchOrigin(key) ?: return false
        clearSelection()
        clearTextSelection()
        val place = RectF(box).apply { offset(ox, oy) }
        sideShift = 0f
        clampViewport()
        val margin = 16 * density
        val left = maxOf(chrome.left, coveredLeft) + margin
        val right = width - maxOf(chrome.right, coveredRight) - margin
        val top = chrome.top + margin
        val bottom = height - chrome.bottom - margin
        val l = screenX(place.left)
        val r = screenX(place.right)
        val dx = when {
            r - l > right - left || l < left -> left - l
            r > right -> right - r
            else -> 0f
        }
        if (screenY(place.top) < top || screenY(place.bottom) > bottom) offsetY = (top + bottom) / 2 - place.centerY() * scale
        val wantedX = offsetX + dx
        offsetX = wantedX
        clampViewport()
        if (besideEdge && abs(wantedX - offsetX) > 1f) {
            sideShift = wantedX - offsetX
            offsetX = wantedX
            clampViewport()
        }
        notifyUserScroll()
        flashPlaces(lines.map { RectF(it).apply { offset(ox, oy); inset(-3f, -3f) } })
        redraw()
        return true
    }

    /** The side panel closed: the page goes back to its place. */
    fun endShowMark() {
        if (sideShift == 0f) return
        sideShift = 0f
        clampViewport()
        redraw()
    }

    /** Whether [box] of region [key] is shown in night colours now. */
    fun showsMarkNight(key: String, box: RectF): Boolean =
        searchOrigin(key)?.let { (ox, oy) -> showsNight(box.centerX() + ox, box.centerY() + oy) } == true

    /** Deletes the highlighter strokes [marks], or gives them the colour [colorArgb]. One undo step. */
    fun editHighlight(marks: List<Stroke>, colorArgb: Int?) {
        clearSelection()
        val wanted = marks.toSet()
        val changes = ChangeSet()
        for (key in allRegionKeys()) {
            val region = region(key, create = false) ?: continue
            for (i in region.strokes.indices.reversed()) {
                val s = region.strokes[i]
                if (s !in wanted || !isLayerWritable(s) || InkMarks.isLocked(s)) continue
                changes.remove(key, s)
                if (colorArgb == null) region.strokes.removeAt(i) else {
                    val new = InkMarks.carry(s, s.copy(Brushes.recolor(s.brush, colorArgb)))
                    region.strokes[i] = new
                    changes.add(key, new)
                }
            }
        }
        changes.commit()
    }

    /** Deletes the sticky note [id], or gives it the colour [fillArgb]. One undo step. */
    fun editSticky(id: String, fillArgb: Int?) {
        for (key in allRegionKeys()) {
            val note = region(key, create = false)?.elements?.firstOrNull { it.id == id } as? StickyElement ?: continue
            if (fillArgb == null) replaceObject(key, note, null)
            else if (fillArgb != note.fillArgb) replaceObject(key, note, note.copy(fillArgb = fillArgb))
            return
        }
    }

    /** A small picture of [box] in region [key] (its strokes and objects are in [source]). */
    fun markPictureJob(source: MarkSource, box: RectF): ((CanvasStrokeRenderer) -> Bitmap)? {
        val (ox, oy) = searchOrigin(source.snapshot.regionKey) ?: return null
        val area = RectF(box).apply { offset(ox, oy) }
        val r = RectF()
        fun <T> near(list: List<T>, bounds: (T) -> Boolean) = list.filter { bounds(it) && RectF.intersects(r, area) }.map { Triple(it, ox, oy) }
        return imageJob(
            area,
            near(source.snapshot.strokes.map { it.stroke }) { isLayerVisible(it) && SelectionMath.bounds(it, ox, oy, r) },
            near(source.snapshot.elements) { if (isLayerVisible(it)) { ElementGeometry.bounds(it, ox, oy, r); true } else false },
            includeBackground = true, maxPxPerPt = 2f,
        )
    }

    private val textFill = Paint().apply { color = 0x553B82F6 }
    private val textHandleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF3B5BDB.toInt(); strokeWidth = 2.5f * resources.displayMetrics.density }

    private fun drawTextSelection(canvas: Canvas) {
        val boxes = textScreenBoxes()
        if (boxes.isEmpty()) return
        boxes.forEach { canvas.drawRect(it, textFill) }
        val r = TEXT_HANDLE_DP * density
        val first = boxes.first()
        val last = boxes.last()
        for ((x, box) in listOf(first.left to first, last.right to last)) {
            canvas.drawLine(x, box.top, x, box.bottom, textHandleFill)
            canvas.drawCircle(x, box.bottom + r, r, textHandleFill)
        }
    }

    /** A touch on one of the two handles starts moving that end of the selection. */
    private fun grabTextHandle(event: MotionEvent): Boolean {
        val boxes = textScreenBoxes()
        if (boxes.isEmpty()) return false
        val r = TEXT_HANDLE_DP * density
        val toStart = hypot(event.x - boxes.first().left, event.y - boxes.first().bottom - r)
        val toEnd = hypot(event.x - boxes.last().right, event.y - boxes.last().bottom - r)
        if (minOf(toStart, toEnd) > TEXT_HANDLE_TOUCH_DP * density) return false
        draggingStart = toStart < toEnd
        activePointerId = event.getPointerId(0)
        activeIsStylus = isStylus(event.getToolType(0))
        mode = Mode.TEXT_HANDLE
        handleX = event.x; handleY = event.y; handleStartY = event.y
        handleScrolls = false
        onTextSelectionChanged()
        return true
    }

    private var handleX = 0f
    private var handleY = 0f
    private var handleStartY = 0f
    private var handleScrolls = false
    private var handleFrame = 0L

    private fun moveTextHandle(event: MotionEvent) {
        val i = event.findPointerIndex(activePointerId)
        if (i < 0) return
        handleX = event.getX(i); handleY = event.getY(i)
        selectToHandle()
        if (!handleScrolls && handleSpeed() != 0f) {
            handleScrolls = true
            handleFrame = SystemClock.uptimeMillis()
            postOnAnimation(handleScroll)
        }
    }

    /** Dragging a handle near the top or bottom scrolls the page, as long as its text goes on there. */
    private fun handleSpeed(): Float {
        val s = textSelection ?: return 0f
        val (_, oy) = searchOrigin(s.block.regionKey) ?: return 0f
        val top = chrome.top
        val bottom = height - chrome.bottom
        val speed = EdgeScroll.speed(handleY, handleStartY, top, bottom, EdgeScroll.ZONE_DP * density, ViewConfiguration.get(context).scaledTouchSlop.toFloat())
        val room = 4 * TEXT_HANDLE_DP * density // for the handle under the last line
        return when {
            speed > 0f && screenY(s.block.words.maxOf { it.box.bottom } + oy) + room <= bottom -> 0f
            speed < 0f && screenY(s.block.words.minOf { it.box.top } + oy) >= top + room -> 0f
            else -> speed
        }
    }

    private val handleScroll = object : Runnable {
        override fun run() {
            val speed = if (mode == Mode.TEXT_HANDLE) handleSpeed() else 0f
            if (speed == 0f) { handleScrolls = false; return }
            val now = SystemClock.uptimeMillis()
            val was = offsetY
            offsetY -= speed * density * (now - handleFrame).coerceAtMost(50) / 1000f
            handleFrame = now
            clampViewport()
            if (offsetY != was) { selectToHandle(); notifyUserScroll() }
            postOnAnimation(this)
        }
    }

    private fun selectToHandle() {
        val s = textSelection ?: return
        val (ox, oy) = searchOrigin(s.block.regionKey) ?: return
        // The finger is on the handle, below the line it points at.
        val word = s.block.nearest(toDocX(handleX) - ox, toDocY(handleY - 2.5f * TEXT_HANDLE_DP * density) - oy)
        if (draggingStart) {
            if (word <= s.to) s.from = word else { s.from = s.to; s.to = word; draggingStart = false }
        } else {
            if (word >= s.from) s.to = word else { s.to = s.from; s.from = word; draggingStart = true }
        }
        redraw()
    }

    // ---- Search matches -----------------------------------------------------------------------

    /** Matches to highlight: region key → box in region coordinates. */
    private var searchBoxes: List<Pair<String, RectF>> = emptyList()
    private var searchCurrent = 0

    private val searchFill = Paint().apply { color = 0x45FFC53D }
    private val searchCurrentFill = Paint().apply { color = 0x66FF9F43 }
    private val searchOutline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFFFF9F43.toInt()
        strokeWidth = 1.5f * resources.displayMetrics.density
    }

    /** Where a region used for searching starts, in document coordinates; null if it's gone. */
    protected open fun searchOrigin(key: String): Pair<Float, Float>? = regionOrigin(key)

    private fun searchRect(index: Int): RectF? {
        val (key, box) = searchBoxes.getOrNull(index) ?: return null
        val (x, y) = searchOrigin(key) ?: return null
        return RectF(box).apply { offset(x, y); inset(-3f, -3f) }
    }

    /** Highlights search matches; with [scroll], brings match [current] to the middle if it's off screen. */
    fun setSearchHighlights(boxes: List<Pair<String, RectF>>, current: Int, scroll: Boolean, wayBack: Boolean = false) {
        searchBoxes = boxes
        searchCurrent = current
        if (scroll) post {
            val r = searchRect(searchCurrent) ?: return@post
            val onScreen = RectF(r).also { docToScreen.mapRect(it) }
            val free = RectF(chrome.left, chrome.top + 80 * density, width - chrome.right, height * 0.55f)
            if (!free.contains(onScreen)) {
                // A little above the middle, clear of the keyboard.
                fun show() = centerOn(r.centerX(), r.centerY() + height * 0.12f / scale)
                if (wayBack) jumping { show() } else show()
            }
        }
        redraw()
    }

    private fun drawSearch(canvas: Canvas) {
        for (i in searchBoxes.indices) {
            val r = searchRect(i) ?: continue
            docToScreen.mapRect(r)
            if (r.bottom < 0 || r.top > height) continue
            canvas.drawRoundRect(r, 4 * density, 4 * density, if (i == searchCurrent) searchCurrentFill else searchFill)
            if (i == searchCurrent) canvas.drawRoundRect(r, 4 * density, 4 * density, searchOutline)
        }
    }

    // ---- Audio recordings -----------------------------------------------------------------------
    // While one records, each stroke notes when it was begun (InkMarks). While one plays, writing of
    // later moments is pale, the view follows the writing, and a tap on a word goes to its moment.

    /** While this notebook records: the recording and how far it is. Null when not recording. */
    var recordClock: (() -> InkMark?)? = null
    /** A word of the playing recording was tapped: when it was begun. */
    var onPlayedTap: (ms: Long) -> Unit = {}

    /** Writing, or a shape the pen drew ([stroke] or [shape], an id). */
    private class Played(val key: String, val stroke: Stroke?, val shape: String?, val piece: InkPlayback.Piece)

    private var playId: String? = null
    private var playMs = 0L
    /** The strokes of the playing recording by time (null = to be listed again) and their times. */
    private var playList: List<Played>? = null
    private var playTimes = LongArray(0)
    /** The stroke the view last followed to, and from which moment on it follows again. */
    private var followed = -1
    private var followFrom = 0L
    private var lastTouchAt = 0L
    private var followAnim: ValueAnimator? = null

    private fun playedStrokes(): List<Played> = playList ?: run {
        val list = ArrayList<Played>()
        val r = RectF()
        for (key in allRegionKeys()) {
            val region = region(key, create = false) ?: continue
            for (s in region.strokes) {
                if (!isLayerVisible(s)) continue
                val mark = InkMarks.of(s)?.takeIf { it.recording == playId } ?: continue
                val b = s.shape.computeBoundingBox() ?: continue
                list += Played(key, s, null, InkPlayback.Piece(mark.ms, b.xMin, b.yMin, b.xMax, b.yMax))
            }
            for (e in region.elements) {
                if (!isLayerVisible(e)) continue
                val mark = playedMoment(e) ?: continue
                ElementGeometry.bounds(e, 0f, 0f, r)
                list += Played(key, null, e.id, InkPlayback.Piece(mark.ms, r.left, r.top, r.right, r.bottom))
            }
        }
        list.sortBy { it.piece.ms }
        playTimes = LongArray(list.size) { list[it].piece.ms }
        followed = -1
        list.also { playList = it }
    }

    /** The recording open in the player and where it is; null = none (all writing in full colour). */
    fun setPlayback(recording: String?, ms: Long) {
        if (recording != playId) {
            playId = recording
            playList = null
            playMs = ms
            followFrom = 0
            redraw()
        }
        if (recording == null) return
        playedStrokes()
        if (InkPlayback.changes(playTimes, playMs, ms)) redraw()
        playMs = ms
        follow()
    }

    /** Whether any writing belongs to the recording being played. */
    fun hasPlayedInk() = playId != null && playedStrokes().isNotEmpty()

    /** Brings the writing of the current moment into view, unless the user just moved the page. */
    private fun follow() {
        val now = InkPlayback.countUpTo(playTimes, playMs) - 1
        if (now < 0 || now == followed || playMs < followFrom) return
        if (SystemClock.uptimeMillis() - lastTouchAt < FOLLOW_PAUSE_MS || activePointerId != MotionEvent.INVALID_POINTER_ID) return
        followed = now
        val p = playedStrokes()[now]
        val (ox, oy) = regionOrigin(p.key) ?: return
        val r = RectF(p.piece.left + ox, p.piece.top + oy, p.piece.right + ox, p.piece.bottom + oy).also { docToScreen.mapRect(it) }
        val margin = 24 * density
        val x = r.centerX()
        val y = r.centerY()
        val outX = x < chrome.left + margin || x > width - chrome.right - margin
        val outY = y < chrome.top + margin || y > height - chrome.bottom - FOLLOW_BOTTOM_DP * density
        if (!outX && !outY) return
        val fromX = toDocX((width + chrome.left - chrome.right) / 2f)
        val fromY = toDocY((height + chrome.top - chrome.bottom) / 2f)
        val toX = if (outX) toDocX(x) else fromX
        // A little above the middle: what comes next is usually below.
        val toY = if (outY) toDocY(y) + height * 0.15f / scale else fromY
        followAnim?.cancel()
        followAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 280
            addUpdateListener { a ->
                val t = a.animatedValue as Float
                centerOn(fromX + (toX - fromX) * t, fromY + (toY - fromY) * t)
            }
            start()
        }
    }

    /** When the pen drew [e] (a held line or shape), if that was in the recording being played. */
    private fun playedMoment(e: Element): InkMark? = playId?.let { id -> (e as? ShapeElement)?.moment?.takeIf { it.recording == id } }

    /** [e] as it's drawn while a recording plays: paler if it was drawn later than what is playing, like ink. */
    private fun paled(e: Element): Element {
        val a = playedMoment(e)?.let { InkPlayback.alpha(it.ms, playMs) } ?: return e
        if (a >= 1f || e !is ShapeElement) return e
        fun faded(argb: Int) = (((argb ushr 24) * a).toInt().coerceIn(0, 255) shl 24) or (argb and 0xFFFFFF)
        return e.copy(strokeArgb = faded(e.strokeArgb), fillArgb = e.fillArgb?.let(::faded))
    }

    private var paleLayer = -1
    private var paleLayers = 0

    /**
     * Draws [shown] ([stroke] as it looks now) on a canvas in document or region coordinates; paler
     * when it was written later than what is playing. Finish a run of strokes with [endInk].
     */
    protected fun drawInk(canvas: Canvas, stroke: Stroke, shown: Stroke, toScreen: Matrix) {
        val id = playId
        val a = if (id == null) 1f else InkMarks.of(stroke)?.takeIf { it.recording == id }?.let { InkPlayback.alpha(it.ms, playMs) } ?: 1f
        // Neighbours to come share one see-through layer, so letters don't show where strokes cross.
        if (a == InkPlayback.PALE && (paleLayer >= 0 || paleLayers < MAX_PALE_LAYERS)) {
            if (paleLayer < 0) { paleLayer = canvas.saveLayerAlpha(null, (a * 255).toInt()); paleLayers++ }
            renderer.draw(canvas, shown, toScreen)
            return
        }
        closePaleLayer(canvas)
        if (a >= 1f) { renderer.draw(canvas, shown, toScreen); return }
        val argb = shown.brush.colorIntArgb
        val faded = (((argb ushr 24) * a).toInt().coerceIn(0, 255) shl 24) or (argb and 0xFFFFFF)
        renderer.draw(canvas, shown.copy(shown.brush.copyWithColorIntArgb(faded)), toScreen)
    }

    private fun closePaleLayer(canvas: Canvas) {
        if (paleLayer >= 0) canvas.restoreToCount(paleLayer)
        paleLayer = -1
    }

    protected fun endInk(canvas: Canvas) {
        closePaleLayer(canvas)
        paleLayers = 0
    }

    /** A tap at a screen point: if there's writing of the playing recording, goes to its moment. */
    private fun tapPlayed(sx: Float, sy: Float, reachDp: Float): Boolean {
        if (playId == null || notesHidden) return false
        val x = toDocX(sx)
        val y = toDocY(sy)
        // The nearest writing: the reach grows until something is hit.
        for (step in 1..3) {
            val reach = reachDp * step / 3 * density / scale
            for (region in regionsIn(x - reach, y - reach, x + reach, y + reach)) {
                val lx = x - region.originX
                val ly = y - region.originY
                val mine = region.strokes.filter { !isHidden(it) && InkMarks.of(it)?.recording == playId }
                val ink = if (mine.isEmpty()) null else Eraser.strokesTouched(mine, lx, ly, lx, ly, reach).minByOrNull { InkMarks.of(it)!!.ms }
                val shape = region.elements.filter { playedMoment(it) != null && !isHidden(it) && ObjectEraser.touches(it, lx, ly, lx, ly, reach) }.minByOrNull { playedMoment(it)!!.ms }
                if (ink == null && shape == null) continue
                val byInk = ink != null && (shape == null || InkMarks.of(ink)!!.ms <= playedMoment(shape)!!.ms)
                val here = playedStrokes().filter { it.key == region.key }
                val i = here.indexOfFirst { if (byInk) it.stroke === ink else it.shape == shape?.id }
                if (i < 0) continue
                val ms = InkPlayback.wordStart(here.map { it.piece }, i)
                // Stay here: the seconds before the word may have been written on another page.
                followFrom = ms
                lastTouchAt = 0
                onPlayedTap(ms)
                return true
            }
        }
        return false
    }

    /** The slider or the skip buttons moved the sound: the view follows at once. */
    fun followPlayback() {
        followFrom = 0
        followed = -1
        lastTouchAt = 0
    }

    private fun penTapOnPlayed(key: String, stroke: Stroke): Boolean {
        if (playId == null || stroke.inputs.size == 0) return false
        val b = stroke.shape.computeBoundingBox() ?: return false
        val still = PLAYED_TAP_DP * density / scale + stroke.brush.size
        if (stroke.inputs.getDurationMillis() > ViewConfiguration.getLongPressTimeout() || b.width > still || b.height > still) return false
        val (ox, oy) = regionOrigin(key) ?: return false
        return tapPlayed((stroke.inputs[0].x + ox) * scale + offsetX, (stroke.inputs[0].y + oy) * scale + offsetY, PLAYED_PEN_DP)
    }

    // ---- Shapes and text boxes ------------------------------------------------------------------

    /** Shape tool settings (set by the toolbar). */
    var shapeKind = ShapeKind.LINE
        set(value) {
            // Another kind was picked to draw it: it may start right on the shape that was being changed.
            if (value != field) { stopGrowing(); endShapeEdit() }
            field = value
        }
    var shapeColorArgb = 0xFF1B1B1F.toInt()
    var shapeWidthPt = 2f
    var shapeLineStyle = LineStyle.SOLID
    var shapeFillArgb: Int? = null
    var shapeBorder = true

    /**
     * Text tool: a tap or a drag on the page. [docLeft]/[docTop] = where the box starts,
     * [docWidth] = the dragged width (null for a tap). For a tap on an existing text box,
     * [existing] is that box (region coordinates) and [regionKey] its region.
     */
    var onTextBox: (docLeft: Float, docTop: Float, docWidth: Float?, existing: TextElement?, regionKey: String?) -> Unit = { _, _, _, _, _ -> }

    /** The text box being typed into on the page; the canvas leaves it out (the editor shows it). */
    var editingElementId: String? = null
        set(value) { field = value; redraw() }

    private var shapeStartX = 0f
    private var shapeStartY = 0f
    private var shapeEndX = 0f
    private var shapeEndY = 0f

    /**
     * The curve, connected lines or polygon being drawn point by point: the first drag puts it on the
     * page, each tap or drag after that adds a point (one undo step each), a tap on the last point (or
     * a polygon's first) ends it. [Growing.now] is its state when the pen went down.
     */
    private class Growing(val key: String, val id: String, val now: ShapeElement? = null)

    private var growing: Growing? = null

    private fun stopGrowing() {
        if (growing == null) return
        growing = null
        redraw()
    }

    /** The growing shape as it's now on the page; null if there's none (any more, after undo or erasing). */
    private fun grown(): ShapeElement? = growing?.let { g -> region(g.key, create = false)?.elements?.firstOrNull { it.id == g.id } as? ShapeElement }

    private fun growingPoints(e: ShapeElement): List<ShapePoint> {
        val (ox, oy) = growing?.let { regionOrigin(it.key) } ?: return emptyList()
        return ShapeOutlines.pointsOf(e).map { ShapePoint(it.x + e.cx + ox, it.y + e.cy + oy) }
    }

    /** The pen is where a tap ends the growing shape. */
    private fun onEndPoint(points: List<ShapePoint>): Boolean {
        val reach = END_POINT_DP * density / scale
        fun near(q: ShapePoint) = hypot(q.x - shapeEndX, q.y - shapeEndY) <= reach
        return near(points.last()) || shapeKind == ShapeKind.POLYGON && points.size > 2 && near(points.first())
    }

    /** The growing shape with a point where the pen is, or a new one from the drag; document coordinates. */
    private fun pointShape(): ShapeElement? {
        val old = growing?.now
        val points = if (old != null) growingPoints(old) else listOf(ShapePoint(shapeStartX, shapeStartY))
        if (old == null && hypot(shapeEndX - shapeStartX, shapeEndY - shapeStartY) < MIN_SHAPE_PT) return null
        if (points.isEmpty()) return null
        val all = if (old != null && onEndPoint(points)) points else points + ShapePoint(shapeEndX, shapeEndY)
        val box = ShapeOutlines.fit(shapeKind, all)
        return ShapeElement(
            old?.id ?: newId(), box.cx, box.cy, box.width, box.height, 0f, shapeKind,
            old?.strokeArgb ?: ShapeOutlines.strokeFor(shapeKind, shapeColorArgb, shapeBorder), old?.strokeWidth ?: shapeWidthPt,
            if (old != null) old.fillArgb else ShapeOutlines.fillFor(shapeKind, shapeFillArgb),
            old?.lineStyle ?: shapeLineStyle.name, points = box.points,
        )
    }

    private fun endPointShape(shape: ShapeElement) {
        val g = growing
        val old = g?.now
        if (g == null || old == null) {
            val to = regionForNewStroke(shape.cx, shape.cy) ?: return redraw()
            growing = Growing(to.key, shape.id)
            addObject(shape)
            return
        }
        if (onEndPoint(growingPoints(old))) { stopGrowing(); return editShape(g.key, g.id) }
        growing = Growing(g.key, g.id)
        val (ox, oy) = regionOrigin(g.key) ?: return
        replaceObject(g.key, old, shape.placed(shape.cx - ox, shape.cy - oy, shape.width, shape.height, 0f))
    }

    /** Rings on the points of a shape that takes more of them; the one that ends it is filled. */
    private fun drawGrowingPoints(canvas: Canvas) {
        if (viewOnly) return
        val e = (if (mode == Mode.SHAPE) growing?.now else grown()) ?: return
        val points = growingPoints(e)
        val r = 4f * density
        points.forEachIndexed { i, q ->
            val ends = i == points.lastIndex || i == 0 && e.shape == ShapeKind.POLYGON && points.size > 2
            growingPaint.style = if (ends) Paint.Style.FILL else Paint.Style.STROKE
            canvas.drawCircle(screenX(q.x), screenY(q.y), if (ends) r * 1.3f else r, growingPaint)
        }
    }

    private val growingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF4C6EF5.toInt()
        strokeWidth = 1.5f * resources.displayMetrics.density
    }

    // ---- A placed shape being changed --------------------------------------------------------
    // Its dots (ShapeHandles) and, in the frame mode, the eight round its box. Each drag starts from
    // the shape as it was (ShapeDrag) and is one undo step.

    private class ShapeEdit(val key: String, val id: String, val frame: Boolean = false)
    private var shapeEdit: ShapeEdit? = null
    /** The shape as the drag (or a slider) has it now, in its region's coordinates; drawn instead of the saved one. */
    private var shapeNow: ShapeElement? = null
    private var shapeDrag: ShapeDrag? = null
    private var shapeAimed: Aimed? = null
    private var shapeStart: ShapeElement? = null
    private var shapeGrabX = 0f
    private var shapeGrabY = 0f
    private var shapeTurns = false
    private var shapePulled = false
    /** The dot being pulled, or null: the whole shape. */
    private var shapeHandleId: Int? = null

    /** A shape was taken up for changing, changed or put down; or a drag at it began or ended. */
    var onShapeEditChanged: () -> Unit = {}

    /** The shape being changed (as saved) and its region. */
    fun editedShape(): Pair<String, ShapeElement>? {
        val s = shapeEdit ?: return null
        val e = region(s.key, create = false)?.elements?.firstOrNull { it.id == s.id } as? ShapeElement ?: return null
        if (!isLayerWritable(e)) return null
        return s.key to e
    }

    /** Its frame is shown (to resize and turn it) instead of its own dots. */
    val shapeFrameShown get() = shapeEdit?.frame == true
    val draggingShape get() = mode == Mode.SHAPE_EDIT

    fun editShape(regionKey: String, id: String, frame: Boolean = false) {
        val e = region(regionKey, create = false)?.elements?.firstOrNull { it.id == id } ?: return
        if (!isLayerWritable(e)) return
        clearSelection()
        clearTextSelection()
        growing = null
        shapeEdit = ShapeEdit(regionKey, id, frame)
        redraw()
        onShapeEditChanged()
    }

    fun endShapeEdit() {
        if (shapeEdit == null) return
        endShapePreview(commit = true)
        shapeEdit = null
        shapeNow = null
        redraw()
        onShapeEditChanged()
    }

    fun showShapeFrame(on: Boolean) {
        val s = shapeEdit ?: return
        shapeEdit = ShapeEdit(s.key, s.id, on)
        redraw()
        onShapeEditChanged()
    }

    /** Where the shape being changed is on screen, with room for its dots. */
    fun editedShapeScreenRect(): RectF? {
        val (key, saved) = editedShape() ?: return null
        val (ox, oy) = regionOrigin(key) ?: return null
        val r = ElementGeometry.bounds(shapeNow ?: saved, ox, oy, RectF())
        docToScreen.mapRect(r)
        return r.apply { inset(-FRAME_PAD_DP * density, -FRAME_PAD_DP * density) }
    }

    /** Changes the shape as one undo step ([change] returns null = delete it). */
    fun updateEditedShape(change: (ShapeElement) -> ShapeElement?) {
        val (key, e) = editedShape() ?: return
        keepShape(key, e, change(e))
    }

    /** Locks or unlocks the shape being changed, which is still the one being changed after it. */
    fun lockEditedShape(on: Boolean) {
        endShapePreview(commit = true)
        val (key, e) = editedShape() ?: return
        withLock(listOf(Selected(key, element = e)), on)
        redraw()
        onShapeEditChanged()
    }

    /** Shows the shape changed by [change] (to how it is saved) while a slider moves. */
    fun previewEditedShape(change: (ShapeElement) -> ShapeElement) {
        shapeNow = change(editedShape()?.second?.takeIf { !isHeld(it) } ?: return)
        redraw()
    }

    fun endShapePreview(commit: Boolean) {
        val now = shapeNow ?: return
        if (mode == Mode.SHAPE_EDIT) return
        shapeNow = null
        val (key, e) = editedShape() ?: return
        if (commit) keepShape(key, e, now) else redraw()
    }

    /** The badge of the link the shape being changed belongs to. */
    fun linkOfEditedShape(): Pair<String, io.github.parthkinkar.openink.model.LinkMarkElement>? {
        val (key, e) = editedShape() ?: return null
        return region(key, create = false)?.elements?.firstNotNullOfOrNull { (it as? io.github.parthkinkar.openink.model.LinkMarkElement)?.takeIf { mark -> e.id in mark.members && !isHeld(mark) && isLayerVisible(mark) } }?.let { key to it }
    }

    /** The shape being changed can be lined up with its page. */
    fun editedShapeAligns() = editedShape()?.let { (key, e) -> regionWidth(key) != null } ?: false

    /** Does something meant for a selection with the shape being changed, which is still the one being changed after it. */
    fun withShapeSelected(action: () -> Unit) {
        endShapePreview(commit = true)
        val frame = shapeFrameShown
        val (key, e) = editedShape() ?: return
        setSelection(listOf(Selected(key, element = e)))
        action()
        selection.singleOrNull()?.let { item -> if (item.element is ShapeElement) editShape(item.key, item.element.id, frame) }
    }

    private fun keepShape(key: String, old: ShapeElement, replacement: ShapeElement?) {
        val region = region(key, create = false) ?: return
        val at = region.elements.indexOfFirst { it.id == old.id }
        val current = region.elements.getOrNull(at) as? ShapeElement ?: return
        val new = replacement?.copy(layerId = current.layerId, locked = current.locked)
        if (isHeld(current) || new == current) { redraw(); return }
        val changes = ChangeSet()
        changes.removeElement(key, current, at)
        if (new == null) {
            region.elements.removeAt(at)
            shapeEdit = null
        } else {
            // Moved to another page: it belongs there now.
            val to = regionForNewStroke(new.cx + region.originX, new.cy + region.originY)?.takeIf { it.key != key }
            if (to == null) {
                region.elements[at] = new
                changes.addElement(key, new, at)
            } else {
                val there = new.copy(cx = new.cx + region.originX - to.originX, cy = new.cy + region.originY - to.originY)
                region.elements.removeAt(at)
                to.elements.add(there)
                changes.addElement(to.key, there)
                shapeEdit = shapeEdit?.let { ShapeEdit(to.key, it.id, it.frame) }
            }
        }
        changes.commit()
        onShapeEditChanged()
    }

    /** The topmost shape a touch at these document points is on: its lines, or anywhere on a filled one. */
    private fun shapeAt(ax: Float, ay: Float, bx: Float = ax, by: Float = ay): Pair<String, ShapeElement>? {
        val reach = SHAPE_TOUCH_DP * density / scale
        for (region in regionsIn(minOf(ax, bx) - reach, minOf(ay, by) - reach, maxOf(ax, bx) + reach, maxOf(ay, by) + reach)) {
            for (e in hitElements(region.elements)) if (e is ShapeElement && isLayerWritable(e) && (tool != Tool.LASSO || canTarget(e) && (lassoLocked || !e.locked)) && onShape(e, ax - region.originX, ay - region.originY, bx - region.originX, by - region.originY, reach)) return region.key to e
        }
        return null
    }

    private fun onShape(e: ShapeElement, ax: Float, ay: Float, bx: Float, by: Float, reach: Float): Boolean {
        if (ObjectEraser.touches(e, ax, ay, bx, by, reach)) return true
        if (e.fillArgb == null) return false
        val p = ShapeHandles.own(e, ax, ay)
        return abs(p.x) <= e.width / 2 && abs(p.y) <= e.height / 2
    }

    private fun shapeDots(e: ShapeElement): List<ShapeHandle> =
        if (isHeld(e)) emptyList() else if (shapeFrameShown) ShapeHandles.box(e) else ShapeHandles.of(e, SHAPE_GRAB_DP * density / scale)

    /** The dot that turns the shape, above its frame; screen coordinates. */
    private fun shapeTurnDot(e: ShapeElement, ox: Float, oy: Float): FloatArray {
        val f = ShapeHandles.frame(e)
        // The side that is on top now, whichever way the shape is turned.
        val (a, b) = (0..3).map { f[it] to f[(it + 1) % 4] }.minBy { (p, q) -> p.y + q.y }
        val mx = screenX((a.x + b.x) / 2 + ox)
        val my = screenY((a.y + b.y) / 2 + oy)
        val cx = screenX(e.cx + ox)
        val cy = screenY(e.cy + oy)
        val l = hypot(mx - cx, my - cy)
        val out = ROTATE_HANDLE_DP * density
        return if (l < 1f) floatArrayOf(mx, my, mx, my - out) else floatArrayOf(mx, my, mx + (mx - cx) / l * out, my + (my - cy) / l * out)
    }

    /** The shape's dot under a touch, or null. The nearest one if several are. */
    private fun shapeDotAt(x: Float, y: Float, stylus: Boolean): ShapeHandle? {
        val (key, e) = editedShape() ?: return null
        val (ox, oy) = regionOrigin(key) ?: return null
        val reach = (if (stylus) SHAPE_DOT_PEN_DP else HANDLE_TOUCH_DP) * density
        fun far(h: ShapeHandle) = hypot(screenX(h.x + ox) - x, screenY(h.y + oy) - y)
        return shapeDots(e).filter { far(it) <= reach }.minByOrNull(::far)
    }

    private fun onShapeTurnDot(x: Float, y: Float): Boolean {
        if (!shapeFrameShown) return false
        val (key, e) = editedShape() ?: return false
        if (isHeld(e)) return false
        val (ox, oy) = regionOrigin(key) ?: return false
        val d = shapeTurnDot(e, ox, oy)
        return hypot(d[2] - x, d[3] - y) <= HANDLE_TOUCH_DP * density
    }

    /**
     * A touch while a shape is being changed: true if it takes hold of the shape. A finger that only
     * scrolls can still pull its dots, but not the shape itself; nor can a pen that writes. Any other
     * touch that draws puts it down.
     */
    private fun grabShape(event: MotionEvent, index: Int, stylus: Boolean): Boolean {
        val (key, e) = editedShape() ?: return false
        val (ox, oy) = regionOrigin(key) ?: return false
        endShapePreview(commit = true)
        if (!stylus && (event.getTouchMajor(index) > PALM_DP * density || penElsewhere())) return false
        val x = event.getX(index)
        val y = event.getY(index)
        val scrolls = !stylus && stylusOnly
        val turns = onShapeTurnDot(x, y)
        val dot = if (turns) null else shapeDotAt(x, y, stylus)
        val dx = toDocX(x) - ox
        val dy = toDocY(y) - oy
        // With a pen or the text tool only the dots are for the shape: on and inside it there's writing.
        val takesHold = tool == Tool.SHAPE || tool == Tool.LASSO
        if (!turns && dot == null && (scrolls || !takesHold || isHeld(e) || !onShape(e, dx, dy, dx, dy, SHAPE_TOUCH_DP * density / scale))) {
            if (!scrolls) endShapeEdit()
            return false
        }
        activePointerId = event.getPointerId(index)
        activeIsStylus = stylus
        removeCallbacks(longPress)
        shapeStart = e
        shapeGrabX = x; shapeGrabY = y
        shapeTurns = turns
        shapeHandleId = dot?.id
        shapePulled = false
        shapeAimed = null
        shapeDrag = if (turns) null else ShapeDrag(e, dot, snapTargets(ox, oy, setOf(e.id)), SHAPE_GRAB_DP * density / scale, evenly = keepShapeAspect)
        mode = Mode.SHAPE_EDIT
        onShapeEditChanged()
        return true
    }

    private fun moveShapeEdit(event: MotionEvent) {
        val i = event.findPointerIndex(activePointerId)
        if (i < 0) return
        val start = shapeStart ?: return
        val x = event.getX(i)
        val y = event.getY(i)
        if (!shapePulled && hypot(x - shapeGrabX, y - shapeGrabY) <= TOUCH_SLOP_DP * density) return
        shapePulled = true
        if (shapeTurns) {
            val (ox, oy) = shapeEdit?.let { regionOrigin(it.key) } ?: return
            val cx = screenX(start.cx + ox)
            val cy = screenY(start.cy + oy)
            val by = Math.toDegrees((atan2(y - cy, x - cx) - atan2(shapeGrabY - cy, shapeGrabX - cx)).toDouble()).toFloat()
            var to = normalizeDegrees(start.rotation + by)
            val step = (to / 45f).roundToInt() * 45f
            if (abs(to - step) < SNAP_DEGREES) to = normalizeDegrees(step)
            shapeNow = start.copy(rotation = to)
        } else {
            val now = shapeDrag?.by((x - shapeGrabX) / scale, (y - shapeGrabY) / scale, SnapEngine.TOLERANCE_DP * density / scale) ?: return
            shapeNow = now.shape
            shapeAimed = now.aimed
        }
        redraw()
    }

    private fun endShapeEditDrag(commit: Boolean) {
        val now = shapeNow
        val start = shapeStart
        shapeNow = null
        shapeAimed = null
        shapeDrag = null
        shapeStart = null
        mode = Mode.IDLE
        val key = shapeEdit?.key
        if (commit && shapePulled && now != null && start != null && key != null) keepShape(key, start, now)
        redraw()
        onShapeEditChanged()
    }

    /**
     * What a dragged shape can line up with: the objects in view (their sides, middles, corners and
     * ends) and straight strokes, in the coordinates of a region at ([ox], [oy]). Gathered once, when
     * the drag starts.
     */
    private fun snapTargets(ox: Float, oy: Float, without: Set<String> = emptySet()): List<ShapePoint> {
        val view = RectF().also(::visibleDocRect)
        val out = ArrayList<ShapePoint>()
        val r = RectF()
        val point = StrokeInput()
        var looked = 0
        for (region in regionsIn(view.left, view.top, view.right, view.bottom)) {
            val dx = region.originX - ox
            val dy = region.originY - oy
            fun add(p: ShapePoint) { out += ShapePoint(p.x + dx, p.y + dy) }
            for (e in region.elements) {
                if (e.id in without || isHidden(e)) continue
                if (!RectF.intersects(ElementGeometry.bounds(e, region.originX, region.originY, r), view)) continue
                when (e) {
                    is ShapeElement -> ShapeHandles.anchors(e).forEach(::add)
                    is TableElement, is ImageElement, is StickyElement -> {
                        ElementGeometry.bounds(e, 0f, 0f, r)
                        SnapEngine.ofBox(r.left, r.top, r.right, r.bottom, corners = e.rotation % 90f == 0f).forEach(::add)
                    }
                    else -> Unit
                }
            }
            for (s in region.strokes) {
                if (looked >= MAX_SNAP_STROKES) break
                // Nor with the ink in the cells of a table that is being moved.
                if (isHidden(s) || without.isNotEmpty() && InkMarks.cellOf(s)?.tableId in without) continue
                if (!SelectionMath.bounds(s, region.originX, region.originY, r) || !RectF.intersects(r, view)) continue
                looked++
                val n = s.inputs.size
                if (n < 2) continue
                s.inputs.populate(0, point)
                val x0 = point.x; val y0 = point.y
                s.inputs.populate(n - 1, point)
                val x1 = point.x; val y1 = point.y
                if (StraightLines.isExactlyStraight(x0, y0, x1, y1, n) { k -> s.inputs.populate(k, point); ShapePoint(point.x, point.y) }) {
                    add(ShapePoint(x0, y0)); add(ShapePoint(x1, y1)); add(ShapePoint((x0 + x1) / 2, (y0 + y1) / 2))
                }
            }
        }
        return out
    }

    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = GUIDE_ARGB
        strokeWidth = 1.25f * resources.displayMetrics.density
        pathEffect = DashPathEffect(floatArrayOf(5f * resources.displayMetrics.density, 4f * resources.displayMetrics.density), 0f)
    }
    private val guideMark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = GUIDE_ARGB
        strokeWidth = 1.5f * resources.displayMetrics.density
    }
    private val guideText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 13f * resources.displayMetrics.density
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }

    private fun drawGuide(canvas: Canvas, x0: Float, y0: Float, x1: Float, y1: Float) {
        guidePaint.alpha = 255
        // A path: dashes on drawLine are ignored by some devices' graphics.
        guidePath.rewind(); guidePath.moveTo(x0, y0); guidePath.lineTo(x1, y1)
        canvas.drawPath(guidePath, guidePaint)
    }
    private val guidePath = Path()

    /** The lines, marks and angle that go with [aimed], whose coordinates start at ([ox], [oy]) in the document. */
    private fun drawAimed(canvas: Canvas, aimed: Aimed, ox: Float, oy: Float) {
        val m = 3f * density
        for (g in aimed.guides) {
            val x0 = screenX(g.x0 + ox); val y0 = screenY(g.y0 + oy)
            val x1 = screenX(g.x1 + ox); val y1 = screenY(g.y1 + oy)
            drawGuide(canvas, x0, y0, x1, y1)
            canvas.drawLine(x0 - m, y0 - m, x0 + m, y0 + m, guideMark)
            canvas.drawLine(x0 - m, y0 + m, x0 + m, y0 - m, guideMark)
            canvas.drawCircle(x1, y1, m * 0.7f, guideMark)
        }
        val a = aimed.angle ?: return
        val x0 = screenX(a.x + ox)
        val y0 = screenY(a.y + oy)
        val x1 = screenX(aimed.x + ox)
        val y1 = screenY(aimed.y + oy)
        if (!a.locked && a.near != null) {
            // Where it would lock: a faint ray from the start, a little longer than the line.
            val t = Math.toRadians(a.near.toDouble())
            val l = hypot(x1 - x0, y1 - y0) + 40f * density
            guidePaint.alpha = 150
            guidePath.rewind(); guidePath.moveTo(x0, y0); guidePath.lineTo(x0 + (cos(t) * l).toFloat(), y0 - (sin(t) * l).toFloat())
            canvas.drawPath(guidePath, guidePaint)
        }
        // Behind the start, seen from the line, so the line never runs through it.
        val length = hypot(x1 - x0, y1 - y0).coerceAtLeast(1f)
        val tx = (x0 - (x1 - x0) / length * 34f * density).coerceIn(28f * density, (width - 28f * density).coerceAtLeast(28f * density))
        val ty = (y0 - (y1 - y0) / length * 22f * density).coerceIn(20f * density, (height - 8f * density).coerceAtLeast(20f * density)) + 5f * density
        guideText.style = Paint.Style.STROKE; guideText.strokeWidth = 3f * density
        guideText.color = if (looksDark(a.x + ox, a.y + oy)) 0xCC000000.toInt() else 0xCCFFFFFF.toInt()
        canvas.drawText(a.label, tx, ty, guideText)
        guideText.style = Paint.Style.FILL; guideText.color = GUIDE_ARGB
        canvas.drawText(a.label, tx, ty, guideText)
    }

    /** The dashed line across a box that is exactly as wide as high. */
    private fun drawSquare(canvas: Canvas, e: ShapeElement, ox: Float, oy: Float) {
        val f = ShapeHandles.frame(e)
        drawGuide(canvas, screenX(f[0].x + ox), screenY(f[0].y + oy), screenX(f[2].x + ox), screenY(f[2].y + oy))
    }

    /** A shape in a region at ([ox], [oy]), drawn over the page while it changes. */
    private fun drawLiveShape(canvas: Canvas, e: ShapeElement, ox: Float, oy: Float) {
        val save = canvas.save()
        canvas.concat(docToScreen)
        canvas.translate(ox, oy)
        NightMode.drawElements(canvas, listOf(e), showsNight(e.cx + ox, e.cy + oy), nightInvertsPictures) { ElementPainter.draw(canvas, it, null) }
        canvas.restoreToCount(save)
    }

    /** The shape being changed: as the drag has it, its dots, and what it lines up with. */
    private fun drawShapeEdit(canvas: Canvas) {
        if (viewOnly || notesHidden) return
        val (key, saved) = editedShape() ?: return
        val (ox, oy) = regionOrigin(key) ?: return
        val e = shapeNow ?: saved
        val aimed = shapeAimed
        val locked = aimed?.angle?.locked == true && e.shape in ShapeHandles.STRAIGHT && !shapeFrameShown
        if (shapeNow != null) drawLiveShape(canvas, if (locked) e.copy(strokeArgb = GUIDE_ARGB) else e, ox, oy)
        fun sx(p: ShapePoint) = screenX(p.x + ox)
        fun sy(p: ShapePoint) = screenY(p.y + oy)
        guidePaint.alpha = 255
        if (shapeFrameShown || isHeld(e) || e.shape == ShapeKind.RECTANGLE) {
            val f = ShapeHandles.frame(e)
            guidePath.rewind()
            f.forEachIndexed { i, p -> if (i == 0) guidePath.moveTo(sx(p), sy(p)) else guidePath.lineTo(sx(p), sy(p)) }
            guidePath.close()
            canvas.drawPath(guidePath, guidePaint)
        } else if (ShapeHandles.isWave(e)) {
            // The midline, and upright lines from its start and end.
            val hw = e.width / 2
            val hh = e.height / 2
            guidePaint.alpha = 140
            for ((a, b) in listOf(
                ShapeHandles.placed(e, -hw, 0f) to ShapeHandles.placed(e, hw, 0f),
                ShapeHandles.placed(e, -hw, -hh) to ShapeHandles.placed(e, -hw, hh), ShapeHandles.placed(e, hw, -hh) to ShapeHandles.placed(e, hw, hh),
            )) { guidePath.rewind(); guidePath.moveTo(sx(a), sy(a)); guidePath.lineTo(sx(b), sy(b)); canvas.drawPath(guidePath, guidePaint) }
            guidePaint.alpha = 255
        }
        if (aimed != null) {
            if (aimed.square) drawSquare(canvas, e, ox, oy)
            drawAimed(canvas, aimed, ox, oy)
        }
        fun dot(x: Float, y: Float, held: Boolean) {
            val r = (if (held) 8.5f else 6.5f) * density
            canvas.drawCircle(x, y, r, shapeDotFill)
            canvas.drawCircle(x, y, r, shapeDotRing)
        }
        if (shapeFrameShown && !isHeld(e) && (mode != Mode.SHAPE_EDIT || shapeTurns)) {
            val t = shapeTurnDot(e, ox, oy)
            canvas.drawLine(t[0], t[1], t[2], t[3], shapeDotRing)
            dot(t[2], t[3], shapeTurns)
            if (shapeTurns && shapeNow != null) {
                val by = t[3] - 28 * density
                canvas.drawRoundRect(t[2] - 26 * density, by - 16 * density, t[2] + 26 * density, by + 8 * density, 12 * density, 12 * density, angleBubble)
                canvas.drawText("${e.rotation.roundToInt()}°", t[2], by + density, angleText)
            }
        }
        if (mode == Mode.SHAPE_EDIT && (shapeTurns || shapeHandleId == null)) return // moving or turning: nothing in the way
        for (h in shapeDots(e)) dot(screenX(h.x + ox), screenY(h.y + oy), mode == Mode.SHAPE_EDIT && h.id == shapeHandleId)
    }

    private val shapeDotFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val shapeDotRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFFFF3D7F.toInt()
        strokeWidth = 2.5f * resources.displayMetrics.density
    }

    private var tapeTarget: Pair<String, TapeElement>? = null
    private var tapeTap: TapeTap? = null
    private var drawingTape: TapeStyle? = null
    private var tapePage: RectF? = null

    private fun tapTape(event: MotionEvent) {
        val (key, tape) = tapeTarget ?: return
        if (event.actionMasked != MotionEvent.ACTION_UP) return
        val quick = event.eventTime - event.downTime < ViewConfiguration.getLongPressTimeout()
        val palm = !isStylus(event.getToolType(0)) && (event.touchMajor > PALM_DP * density || penNear)
        if (tapeTap?.accepts(quick, palm) != true) return
        if (mode == Mode.LASSO) {
            if (canTarget(tape) && lassoFilter.allows(tape)) selectObject(key, tape) else onLassoFiltered()
        } else reveal.tap(tape.id)
        redraw()
    }

    private fun draggedTape(): TapeElement? {
        val style = drawingTape ?: return null
        if (tapeTap?.moved != true) return null
        val page = tapePage
        if (page == null) return style.strip(newId(), shapeStartX, shapeStartY, shapeEndX, shapeEndY)
        if (!page.contains(shapeStartX, shapeStartY)) return null
        return style.strip(newId(), shapeStartX, shapeStartY, shapeEndX.coerceIn(page.left, page.right), shapeEndY.coerceIn(page.top, page.bottom))
    }

    private fun startShape(event: MotionEvent, index: Int, stylus: Boolean) {
        activePointerId = event.getPointerId(index)
        activeIsStylus = stylus
        shapeStartX = toDocX(event.getX(index)); shapeStartY = toDocY(event.getY(index))
        shapeEndX = shapeStartX; shapeEndY = shapeStartY
        drawingTape = tapeStyle.takeIf { tool == Tool.TAPE }
        growing = growing?.takeIf { drawingTape == null }?.let { g -> grown()?.let { Growing(g.key, g.id, it) } }
        aim = if (drawingTape == null) Aim(snapTargets(0f, 0f, setOfNotNull(growing?.id))) else null
        aimed = null
        tapePage = if (drawingTape != null && this is PagedCanvasView) {
            regionForNewStroke(shapeStartX, shapeStartY)?.let {
                RectF(it.originX, it.originY, it.originX + (regionWidth(it.key) ?: 0f), it.originY + (regionHeight(it.key) ?: 0f))
            }
        } else null
        mode = Mode.SHAPE
    }

    private fun moveShape(event: MotionEvent) {
        val i = event.findPointerIndex(activePointerId)
        if (i < 0) return
        shapeEndX = toDocX(event.getX(i)); shapeEndY = toDocY(event.getY(i))
        val a = aim
        // A tap (to add a point, or to pick a shape) stays exactly where it is.
        if (a != null && (aimed != null || hypot(shapeEndX - shapeStartX, shapeEndY - shapeStartY) * scale > TOUCH_SLOP_DP * density)) {
            val tolerance = SnapEngine.TOLERANCE_DP * density / scale
            val from = growing?.now?.let(::growingPoints)?.lastOrNull() ?: ShapePoint(shapeStartX, shapeStartY)
            val now = if (shapeKind in ShapeHandles.STRAIGHT || shapeKind in ShapeOutlines.POINT_KINDS) a.line(from.x, from.y, shapeEndX, shapeEndY, tolerance)
                else a.corner(from.x, from.y, shapeEndX, shapeEndY, tolerance, squares = shapeKind in ShapeHandles.SQUARABLE)
            aimed = now
            shapeEndX = now.x; shapeEndY = now.y
        }
        redraw()
    }

    /** Lines up the end of the shape (or of the line made by holding still) being drawn; document coordinates. */
    private var aim: Aim? = null
    private var aimed: Aimed? = null

    /** The shape being dragged, in document coordinates; null while it's too small to count. */
    private fun draggedShape(): ShapeElement? {
        if (shapeKind in ShapeOutlines.POINT_KINDS) return pointShape()
        val dx = shapeEndX - shapeStartX
        val dy = shapeEndY - shapeStartY
        if (hypot(dx, dy) < MIN_SHAPE_PT) return null
        val cx = (shapeStartX + shapeEndX) / 2
        val cy = (shapeStartY + shapeEndY) / 2
        return when (shapeKind) {
            in ShapeHandles.STRAIGHT -> ShapeElement(
                newId(), cx, cy, hypot(dx, dy), maxOf(shapeWidthPt * 8, 12f),
                Math.toDegrees(atan2(dy, dx).toDouble()).toFloat(),
                shapeKind, shapeColorArgb, shapeWidthPt, null, lineStyle = shapeLineStyle.name,
            )
            else -> ShapeElement(
                newId(), cx, cy, abs(dx).coerceAtLeast(1f), abs(dy).coerceAtLeast(1f), 0f,
                shapeKind, ShapeOutlines.strokeFor(shapeKind, shapeColorArgb, shapeBorder), shapeWidthPt, ShapeOutlines.fillFor(shapeKind, shapeFillArgb), lineStyle = shapeLineStyle.name,
            )
        }
    }

    private fun endShape(commit: Boolean) {
        val shape = when {
            !commit -> null
            drawingTape != null -> draggedTape()
            else -> draggedShape()
        }
        val tape = drawingTape != null
        drawingTape = null
        aim = null
        aimed = null
        mode = Mode.IDLE
        // A tap on a placed shape, or a short stroke across it, takes that one up instead of drawing.
        if (commit && !tape && growing == null && hypot(shapeEndX - shapeStartX, shapeEndY - shapeStartY) * scale <= SHAPE_PICK_DP * density) {
            shapeAt(shapeStartX, shapeStartY, shapeEndX, shapeEndY)?.let { (key, e) -> editShape(key, e.id); return }
        }
        when {
            shape is ShapeElement && shape.shape in ShapeOutlines.POINT_KINDS -> endPointShape(shape)
            shape is ShapeElement -> {
                addObject(shape)
                // Its dots are there right away; drawing the next one puts them away.
                regionForNewStroke(shape.cx, shape.cy)?.let { editShape(it.key, shape.id) }
            }
            shape != null -> addElement(shape)
            else -> redraw()
        }
    }

    private val previewBox = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFF4C6EF5.toInt()
        strokeWidth = 1.5f * resources.displayMetrics.density
        pathEffect = android.graphics.DashPathEffect(floatArrayOf(8f * resources.displayMetrics.density, 5f * resources.displayMetrics.density), 0f)
    }

    /** Live preview of a shape or text box being dragged out. */
    private fun drawShapePreview(canvas: Canvas) {
        if (mode == Mode.TEXT_DRAG) {
            canvas.drawRect(minOf(tapDownX, dragX), minOf(tapDownY, dragY), maxOf(tapDownX, dragX), maxOf(tapDownY, dragY), previewBox)
            return
        }
        if (growing != null) drawGrowingPoints(canvas)
        if (mode == Mode.LINE) aimed?.let { drawAimed(canvas, it, 0f, 0f) }
        if (mode != Mode.SHAPE && mode != Mode.HELD && mode != Mode.LINE) return
        val plain = (if (mode == Mode.LINE) heldLine() else if (mode == Mode.HELD) heldNow else if (drawingTape != null) draggedTape() else draggedShape()) ?: return
        val a = aimed
        // Locked to an angle: the whole line shows it.
        val shape = if (plain is ShapeElement && a?.angle?.locked == true && plain.shape in ShapeHandles.STRAIGHT) plain.copy(strokeArgb = GUIDE_ARGB) else plain
        if (a != null && plain is ShapeElement && mode != Mode.LINE) {
            if (a.square) drawSquare(canvas, plain, 0f, 0f)
            drawAimed(canvas, a, 0f, 0f)
        }
        val save = canvas.save()
        canvas.concat(docToScreen)
        NightMode.drawElements(canvas, listOf(shape), showsNight(shape.cx, shape.cy), nightInvertsPictures) { ElementPainter.draw(canvas, it, null) }
        canvas.restoreToCount(save)
    }

    /** Adds an object given in document coordinates to the region under its centre. One undo step. */
    fun addObject(docElement: Element) = addObjectOnLayer(docElement, activeLayerId)

    private fun addObjectOnLayer(docElement: Element, layer: String?) {
        if (layer == null || !layerPolicy.isWritable(layer)) return
        val to = regionForNewStroke(docElement.cx, docElement.cy) ?: return
        val placed = docElement.placed(docElement.cx - to.originX, docElement.cy - to.originY, docElement.width, docElement.height, docElement.rotation).withLayer(layer)
        to.elements.add(placed)
        ChangeSet().apply { addElement(to.key, placed) }.commit()
    }

    private fun addElement(docElement: Element) = addObject(docElement)

    /** Replaces object [old] in region [regionKey] with [new] (region coordinates), or removes it if [new] is null. One undo step. */
    fun replaceObject(regionKey: String, old: Element, new: Element?) =
        replaceObjectInternal(regionKey, old, new, typingInLockedTable = false)

    private fun replaceObjectInternal(regionKey: String, old: Element, new: Element?, typingInLockedTable: Boolean) {
        val region = region(regionKey, create = false) ?: return
        val index = region.elements.indexOfFirst { it.id == old.id }
        if (index < 0) return
        val current = region.elements[index]
        // Only the dedicated cell-text path may change an individually locked table.
        if (if (current is TableElement) !isLayerWritable(current) || current.locked && !typingInLockedTable else isHeld(current)) return
        clearSelection()
        val changes = ChangeSet()
        changes.removeElement(regionKey, current, index)
        if (current is TableElement) followTable(regionKey, current, new as? TableElement, changes)
        if (new == null) region.elements.removeAt(index) else {
            val replacement = new.withLayer(current.layerId).withLock(current.locked)
            region.elements[index] = replacement
            changes.addElement(regionKey, replacement, index)
        }
        changes.commit()
    }

    /** Where region [key] starts in the document, or null if it doesn't exist. */
    fun regionOrigin(key: String): Pair<Float, Float>? = region(key, create = false)?.let { it.originX to it.originY }

    /** Current zoom in screen pixels per point. */
    val pxPerPt: Float get() = scale

    fun screenX(docX: Float) = docX * scale + offsetX
    fun screenY(docY: Float) = docY * scale + offsetY

    /** Scrolls the page up by [dy] screen pixels (e.g. to keep a text box above the keyboard). */
    fun scrollByScreen(dy: Float) {
        offsetY -= dy
        clampViewport()
    }

    private var tapDownX = 0f
    private var tapDownY = 0f
    private var dragX = 0f
    private var dragY = 0f

    private fun startTextTap(event: MotionEvent, index: Int, stylus: Boolean) {
        activePointerId = event.getPointerId(index)
        activeIsStylus = stylus
        tapDownX = event.getX(index); tapDownY = event.getY(index)
        dragX = tapDownX; dragY = tapDownY
        mode = Mode.TEXT_TAP
    }

    private fun moveTextTap(event: MotionEvent) {
        val i = event.findPointerIndex(activePointerId)
        if (i < 0) return
        dragX = event.getX(i); dragY = event.getY(i)
        if (tool == Tool.STICKY && onTypedNote(tapDownX, tapDownY)) return
        // Past a small wobble, a tap becomes a drag that draws the text box's width.
        if (mode == Mode.TEXT_TAP && hypot(dragX - tapDownX, dragY - tapDownY) > 12 * density) mode = Mode.TEXT_DRAG
        if (mode == Mode.TEXT_DRAG) redraw()
    }

    private fun endTextTap() {
        if (tool == Tool.STICKY) { endStickyTap(); return }
        if (mode == Mode.TEXT_DRAG) {
            val left = toDocX(minOf(tapDownX, dragX))
            val top = toDocY(minOf(tapDownY, dragY))
            val width = (abs(dragX - tapDownX) / scale).coerceAtLeast(TextMeasure.MIN_WIDTH)
            mode = Mode.IDLE
            redraw()
            onTextBox(left, top, width, null, null)
            return
        }
        val docX = toDocX(tapDownX)
        val docY = toDocY(tapDownY)
        val hit = textBoxAt(docX, docY)
        onTextBox(docX, docY, null, hit?.second, hit?.first)
    }

    /**
     * The sticky-note tool was tapped or dragged. A tap on a note edits it; a tap elsewhere places
     * a default-size note there (its top-left corner at the tap); a drag sets the note's size.
     */
    var onStickyWriteMode: () -> Unit = {}

    var onStickyBox: (docLeft: Float, docTop: Float, docWidth: Float?, docHeight: Float?, existing: StickyElement?, regionKey: String?) -> Unit =
        { _, _, _, _, _, _ -> }

    private fun endStickyTap() {
        if (onTypedNote(tapDownX, tapDownY)) return // keep typing
        if (mode == Mode.TEXT_DRAG) {
            val left = toDocX(minOf(tapDownX, dragX))
            val top = toDocY(minOf(tapDownY, dragY))
            val w = (abs(dragX - tapDownX) / scale).coerceAtLeast(StickyMeasure.MIN_SIZE)
            val h = (abs(dragY - tapDownY) / scale).coerceAtLeast(StickyMeasure.MIN_SIZE)
            mode = Mode.IDLE
            redraw()
            onStickyBox(left, top, w, h, null, null)
            return
        }
        val docX = toDocX(tapDownX)
        val docY = toDocY(tapDownY)
        val hit = elementAt<StickyElement>(docX, docY)
        onStickyBox(docX, docY, null, null, hit?.second, hit?.first)
    }

    /** The topmost text box under a document point, with its region key. */
    private fun textBoxAt(docX: Float, docY: Float): Pair<String, TextElement>? = elementAt<TextElement>(docX, docY)

    /** The topmost object of kind [T] under a document point, with its region key. */
    private inline fun <reified T : Element> elementAt(docX: Float, docY: Float): Pair<String, T>? {
        for (region in regionsIn(docX - 1, docY - 1, docX + 1, docY + 1)) {
            for (e in hitElements(region.elements)) {
                if (e !is T || !isLayerWritable(e)) continue
                val a = Math.toRadians(-e.rotation.toDouble())
                val px = docX - region.originX - e.cx
                val py = docY - region.originY - e.cy
                val lx = px * cos(a) - py * sin(a)
                val ly = px * sin(a) + py * cos(a)
                if (abs(lx) <= e.width / 2 + 6 && abs(ly) <= e.height / 2 + 6) return region.key to e
            }
        }
        return null
    }

    /** Lasso selection (or one directly edited shape/table) can be moved between layers. */
    fun hasLayerSelection(): Boolean = selection.isNotEmpty() || editedShape() != null || selectedTable() != null

    private fun layerMovePicked(): List<Selected> {
        val single = editedShape()?.let { Selected(it.first, element = it.second) }
            ?: selectedTable()?.let { Selected(it.first, element = it.second) }
        return selection.ifEmpty { listOfNotNull(single) }
    }

    /** Valid destinations for this selection (lasso or one direct shape/table).
     * Never offer a no-op or override an individual lock, even if lasso pick-up is enabled. */
    fun moveLayerDestinations(): List<String> {
        if (viewOnly || mode != Mode.IDLE) return emptyList()
        return layerPolicy.moveDestinations(layerMovePicked().map { item ->
            (item.stroke?.let(InkMarks::layerOf) ?: item.element?.layerId) to isLocked(item)
        })
    }

    fun canMoveLayerSelection() = moveLayerDestinations().isNotEmpty()

    /** Reassign membership without changing the stroke's geometry, identity in marks, or the
     * element's id. Copy a stroke so history keeps its original membership, never mutate it. */
    fun moveSelectionToLayer(id: String): Boolean {
        if (viewOnly || !layerPolicy.isDestination(id) || mode != Mode.IDLE) return false
        landInk()
        if (strokeRegions.isNotEmpty() || stickyStrokeTargets.isNotEmpty()) { onLayerEditBlocked(); return false }
        endRotatePreview(commit = true)
        endTidyPreview(commit = true)
        endCrop(commit = true)
        endImagePreview(commit = true)
        endShapePreview(commit = true)
        endTablePreview(commit = true)
        if (id !in moveLayerDestinations()) return false
        val picked = layerMovePicked()
        // The handwriting in a table's cells goes along, but not what's locked.
        val along = ridersOf(picked, automaticEdit = true)
        val items = picked + along
        if (items.isEmpty() || !layerPolicy.isDestination(id) || items.any { !isOnWritableLayer(it) || isLocked(it) }) return false
        val grouped = items.groupBy { it.key }
        val regions = grouped.keys.associateWith { region(it, create = false) ?: return false }
        // The selection may have been open while a dialog was on screen. Do not partially move it.
        for (item in items) {
            val region = regions.getValue(item.key)
            val present = item.stroke?.let { stroke -> region.strokes.any { it === stroke } }
                ?: item.element?.let { e -> e in region.elements } ?: false
            if (!present) return false
        }
        val changes = ArrayList<RegionChange>()
        val moved = ArrayList<Selected>()
        for ((key, inRegion) in grouped) {
            val region = regions.getValue(key)
            val gone = ArrayList<Stroke>()
            val added = ArrayList<Stroke>()
            val goneE = ArrayList<Element>()
            val addedE = ArrayList<Element>()
            val before = HashMap<Stroke, Int>()
            val after = HashMap<Stroke, Int>()
            val beforeE = HashMap<String, Int>()
            val afterE = HashMap<String, Int>()
            for (item in inRegion) {
                val stroke = item.stroke
                val element = item.element
                if (stroke != null) {
                    val index = region.strokes.indexOf(stroke)
                    if (index < 0 || !isLayerWritable(stroke) || InkMarks.isLocked(stroke)) return false
                    if (layerPolicy.resolve(InkMarks.layerOf(stroke)) == id) { if (item !in along) moved += item; continue }
                    val copy = InkMarks.copyOf(stroke).also { InkMarks.setLayer(it, id) }
                    gone += stroke
                    added += copy
                    before[stroke] = index
                    after[copy] = index
                    if (item !in along) moved += Selected(key, stroke = copy)
                } else if (element != null) {
                    val index = region.elements.indexOfFirst { it.id == element.id }
                    val current = region.elements.getOrNull(index) ?: return false
                    if (!isLayerWritable(current) || current.locked) return false
                    if (layerPolicy.resolve(current.layerId) == id) { moved += Selected(key, element = current); continue }
                    val copy = current.withLayer(id)
                    goneE += current
                    addedE += copy
                    beforeE[current.id] = index
                    afterE[copy.id] = index
                    moved += Selected(key, element = copy)
                }
            }
            if (gone.isNotEmpty() || goneE.isNotEmpty()) changes += RegionChange(key, gone, added, goneE, addedE, beforeE, afterE, before, after)
        }
        if (changes.isEmpty()) return false
        for (change in changes) {
            val region = regions.getValue(change.key)
            for (stroke in change.added) region.strokes[change.addedStrokesAt.getValue(stroke)] = stroke
            for (element in change.addedElements) region.elements[change.addedAt.getValue(element.id)] = element
        }
        // Nothing moved on the page, and link membership IDs did not change.
        appendEdit(Edit(changes))
        changes.forEach { markModified(it.key) }
        endShapeEdit()
        clearTableSelection()
        // Do not leave a lasso selection editable outside its current scope after moving it.
        // Keeping the selection is useful only when the destination remains targetable.
        setSelection(moved.takeIf { layerPolicy.canTarget(id) }.orEmpty())
        return true
    }

    /** Deliberately remove one non-Notes definition and move/delete its content in every region.
     * Locked source or hidden/locked/missing destination is denied. No region data is lost if the
     * target is invalid. The whole operation, including an empty layer, is one notebook undo. */
    fun deleteLayer(id: String, destination: String?): Boolean {
        if (viewOnly || !layerPolicy.canDeleteLayer(id, destination)) return false
        settleLayerInteraction()
        if (strokeRegions.isNotEmpty() || stickyStrokeTargets.isNotEmpty()) { onLayerEditBlocked(); return false }
        if (!layerPolicy.canDeleteLayer(id, destination)) return false
        val deletion = LayerDeletion.capture(layerRegistry, id) ?: return false
        val regions = allRegionKeys().associateWith { region(it, create = false) ?: return false }
        val changes = ArrayList<RegionChange>()
        for ((key, region) in regions) {
            val gone = ArrayList<Stroke>()
            val added = ArrayList<Stroke>()
            val goneE = ArrayList<Element>()
            val addedE = ArrayList<Element>()
            val before = HashMap<Stroke, Int>()
            val after = HashMap<Stroke, Int>()
            val beforeE = HashMap<String, Int>()
            val afterE = HashMap<String, Int>()
            val strokes = region.strokes
            for (index in strokes.indices.reversed()) {
                val stroke = strokes[index]
                if (InkMarks.layerOf(stroke) != id) continue
                if (InkMarks.isLocked(stroke)) { onLayerEditBlocked(); return false }
                gone += stroke
                before[stroke] = index
                if (destination != null) {
                    val copy = InkMarks.copyOf(stroke).also { InkMarks.setLayer(it, destination) }
                    added += copy
                    after[copy] = index
                }
            }
            for (index in region.elements.indices.reversed()) {
                val e = region.elements[index]
                if (e.layerId != id) continue
                if (e.locked) { onLayerEditBlocked(); return false }
                goneE += e
                beforeE[e.id] = index
                if (destination != null) {
                    val copy = e.withLayer(destination)
                    addedE += copy
                    afterE[copy.id] = index
                }
            }
            if (gone.isNotEmpty() || goneE.isNotEmpty()) {
                changes += RegionChange(key, gone, added, goneE, addedE, beforeE, afterE, before, after)
            }
        }
        // A writable link badge on another layer can move or disappear with its deleted members.
        // Its old index must be taken BEFORE any of the layer's objects are removed.
        val originalOrder = if (destination == null) regions.mapValues { (_, r) ->
            r.elements.withIndex().associate { it.value.id to it.index }
        } else emptyMap()
        for (change in changes) {
            val region = regions.getValue(change.key)
            if (destination != null) {
                for (stroke in change.added) region.strokes[change.addedStrokesAt.getValue(stroke)] = stroke
                for (element in change.addedElements) region.elements[change.addedAt.getValue(element.id)] = element
            } else {
                for (index in change.removedStrokesAt.values.sortedDescending()) region.strokes.removeAt(index)
                for (index in change.removedAt.values.sortedDescending()) {
                    val e = region.elements.removeAt(index)
                    if (e is TapeElement) forgetTapeReveal(e.id)
                }
            }
        }
        val recorded = if (destination == null) followLinks(changes).map { change ->
            val before = originalOrder[change.key].orEmpty()
            val finalOrder = region(change.key, create = false)?.elements.orEmpty().withIndex()
                .associate { it.value.id to it.index }
            change.copy(
                removedAt = change.removedElements.mapNotNull { e -> before[e.id]?.let { e.id to it } }.toMap(),
                addedAt = change.addedElements.mapNotNull { e -> finalOrder[e.id]?.let { e.id to it } }.toMap(),
            )
        } else changes
        appendEdit(Edit(recorded, layerDeletion = deletion))
        // Content changes belong to this same transaction; definition goes only after memberships.
        recorded.forEach { markModified(it.key) }
        applyLayerState(layerPolicy.withRegistry(deletion.redo(layerRegistry)))
        return true
    }

    // ---- Undo / redo -------------------------------------------------------------------------

    /**
     * An undoable change to the notebook's structure rather than to ink (adding a page, applying a
     * page template, moving or deleting a page).
     */
    protected interface StructureUndo {
        /** Preflight any affected page content before changing history or the page list. */
        fun canApply(reverse: Boolean): Boolean = true
        /** Message for a structural preflight failure; null retains the existing layer warning. */
        fun blockedReason(): String? = null
        fun undo()
        fun redo()
    }

    /** One undoable action; may touch several regions (e.g. an eraser swipe across two pages). */
    private class Edit(
        val changes: List<RegionChange>,
        val structure: StructureUndo? = null,
        val layerDeletion: LayerDeletion? = null,
    )

    private val undoStack = ArrayDeque<Edit>()
    private val redoStack = ArrayDeque<Edit>()
    private val stickyInkHistory = StickyInkHistory()

    private fun appendEdit(edit: Edit) {
        if (edit.structure != null) hiddenLinkMembers = null
        undoStack.addLast(edit)
        if (undoStack.size > MAX_UNDO) undoStack.removeFirst()
        redoStack.clear()
        notifyHistory()
    }

    protected fun record(changes: List<RegionChange>, structure: StructureUndo? = null) {
        appendEdit(Edit(followLinks(changes), structure))
    }

    /** Records a structural change as one undo step. */
    protected fun recordStructure(change: StructureUndo) {
        hiddenLinkMembers = null
        undoStack.addLast(Edit(emptyList(), change))
        if (undoStack.size > MAX_UNDO) undoStack.removeFirst()
        redoStack.clear()
        notifyHistory()
    }

    protected fun clearHistory() {
        clearLayeredProjections()
        hiddenLinkMembers = null
        cancelStickyMarker()
        cancelStickyInkGesture()
        landInk()
        clearTapeReveals()
        undoStack.clear()
        redoStack.clear()
        stickyInkHistory.clear()
        notifyHistory()
    }

    fun undo() = step(undoStack, redoStack, reverse = true)

    fun redo() = step(redoStack, undoStack, reverse = false)

    private fun historyAllowed(edit: Edit, reverse: Boolean): Boolean {
        if (edit.structure?.canApply(reverse) == false) return false
        if (layerPolicy.notesOnly && edit.layerDeletion == null) return true
        val affected = sequence {
            for (change in edit.changes) {
                for (s in change.removed) yield(InkMarks.layerOf(s))
                for (s in change.added) yield(InkMarks.layerOf(s))
                for (e in change.removedElements) yield(e.layerId)
                for (e in change.addedElements) yield(e.layerId)
            }
        }
        return LayerHistory.allowed(layerRegistry, affected, edit.layerDeletion)
    }

    private fun step(from: ArrayDeque<Edit>, to: ArrayDeque<Edit>, reverse: Boolean) {
        if (viewOnly) return
        cancelStickyMarker()
        cancelStickyInkGesture()
        landInk()
        clearSelection() // first: a slider still open adds its change as a step of its own
        endShapePreview(commit = true)
        val edit = from.lastOrNull() ?: return
        if (strokeRegions.isNotEmpty() || stickyStrokeTargets.isNotEmpty()) {
            onLayerEditBlocked()
            return
        }
        if (!historyAllowed(edit, reverse)) {
            val reason = edit.structure?.blockedReason()
            if (reason != null) android.widget.Toast.makeText(context,reason,android.widget.Toast.LENGTH_LONG).show()
            else onLayerHistoryBlocked()
            return
        }
        from.removeLast()
        hiddenLinkMembers = null
        // A layer's membership is meaningful before its strokes/elements return. Redo removes
        // the definition after the content change. Never roll back unrelated registry edits.
        if (reverse && edit.layerDeletion != null)
            applyLayerState(layerPolicy.withRegistry(edit.layerDeletion.undo(layerRegistry)))
        if (edit.structure != null) clearTapeReveals()
        if (edit.structure != null) beforePagesStep()
        edit.structure?.let { if (reverse) it.undo() else it.redo() }
        for (change in edit.changes) {
            val region = region(change.key, create = true) ?: continue
            val (remove, add) = if (reverse) change.added to change.removed else change.removed to change.added
            region.strokes.removeAll(remove.toSet())
            val strokePositions = if (reverse) change.removedStrokesAt else change.addedStrokesAt
            if (strokePositions.isEmpty()) region.strokes.addAll(add)
            else LayerHistory.restore(region.strokes, add, strokePositions::get)
            val (removeE, addE) = if (reverse) change.addedElements to change.removedElements else change.removedElements to change.addedElements
            removeE.filterIsInstance<TapeElement>().forEach { forgetTapeReveal(it.id) }
            val positions = if (reverse) change.removedAt else change.addedAt
            val ordered = if (positions.isEmpty()) addE else addE.sortedBy { positions[it.id] ?: Int.MAX_VALUE }
            stickyInkHistory.apply(region.elements, removeE, ordered, positions)
            recordingsHere?.let { RecordingMarks.learn(addE, it) }
            markModified(change.key)
        }
        if (!reverse && edit.layerDeletion != null)
            applyLayerState(layerPolicy.withRegistry(edit.layerDeletion.redo(layerRegistry)))
        hiddenLinkMembers = null
        to.addLast(edit)
        if (shapeEdit != null) { if (editedShape() == null) shapeEdit = null; onShapeEditChanged() }
        redraw()
        notifyHistory()
    }

    /** An undo or redo is about to change the page list. */
    protected open fun beforePagesStep() {}

    /** The size (points) something sent here gets in a space [maxW] × [maxH], and how much it's scaled. */
    protected class SentFit(val width: Float, val height: Float, val scale: Float)

    protected fun fitSent(note: SentNote, maxW: Float, maxH: Float): SentFit = when (note) {
        is SentNote.Text -> {
            // A long text gets smaller letters rather than running off the page.
            var size = SentNote.FONT
            fun height() = TextMeasure.height(TextElement(newId(), 0f, 0f, maxW, 0f, 0f, note.text, size, 0), maxW)
            while (size > SentNote.MIN_FONT && height() > maxH) size -= 0.5f
            SentFit(maxW, height(), size / SentNote.FONT)
        }
        is SentNote.Picture -> SentNote.fit(note.width, note.height, maxW, maxH).let { SentFit(note.width * it, note.height * it, it) }
        is SentNote.Ink -> SentNote.fit(note.width, note.height, maxW, maxH).let { SentFit(note.width * it, note.height * it, it) }
    }

    /** What was sent as objects and ink with its top-left corner at [left], [top], and its link back at [badgeX]. */
    protected fun makeSent(note: SentNote, fit: SentFit, left: Float, top: Float, badgeX: Float, paperArgb: Int, target: PageSource, targetY: Float?, targetPageTopOffset: Float): Pair<List<Element>, List<Stroke>> {
        val elements = ArrayList<Element>()
        val strokes = ArrayList<Stroke>()
        val cx = left + fit.width / 2
        val cy = top + fit.height / 2
        when (note) {
            is SentNote.Text -> elements += TextElement(newId(), cx, cy, fit.width, fit.height, 0f, note.text, SentNote.FONT * fit.scale, textColorOn(paperArgb))
            is SentNote.Picture -> elements += io.github.parthkinkar.openink.model.ImageElement(newId(), cx, cy, fit.width, fit.height, 0f, note.asset)
            is SentNote.Ink -> {
                val m = Matrix().apply { setScale(fit.scale, fit.scale); postTranslate(left, top) }
                val ids = newIds(note.elements)
                note.elements.mapTo(elements) { e -> ElementGeometry.transformed(e, 0f, 0f, m, 0f, 0f).renewed(ids) }
                note.strokes.mapNotNullTo(strokes) { s ->
                    SelectionMath.transformed(s, 0f, 0f, m, fit.scale, 0f, 0f)?.also {
                        InkMarks.setCell(it, InkMarks.cellOf(it)?.scaled(fit.scale))
                        adopt(it, ids, null)
                    }
                }
            }
        }
        val size = SentNote.BADGE
        elements += io.github.parthkinkar.openink.model.LinkMarkElement(newId(), badgeX, top + size / 2, size, size, 0f, target.notebookId, target.pageId.ifEmpty { null }, size, targetY,
            targetPageTopOffset = if (target.pageId.isNotEmpty() && targetY != null) targetPageTopOffset else 0f)
        return elements to strokes
    }

    fun notifyHistory() = onHistoryChanged(undoStack.isNotEmpty(), redoStack.isNotEmpty())

    /** New ids for copies of [elements], by their old ones. */
    protected fun newIds(elements: List<Element>): Map<String, String> = elements.associate { it.id to newId() }

    /**
     * Copy of an element with its id from [ids] (pasting creates new objects); a link belongs to the
     * copies of what it belonged to. A copy of something locked can be moved, unless [keepLock] (a whole page).
     */
    protected fun Element.renewed(ids: Map<String, String>, keepLock: Boolean = false): Element {
        val newId = ids.getValue(id)
        return when (this) {
            is io.github.parthkinkar.openink.model.ImageElement -> copy(id = newId)
            is TextElement -> copy(id = newId)
            is ShapeElement -> copy(id = newId)
            is StickyElement -> copy(id = newId)
            is TapeElement -> copy(id = newId)
            is TableElement -> copy(id = newId)
            is io.github.parthkinkar.openink.model.PdfPageElement -> copy(id = newId)
            // A pasted tick still belongs to the same task (both copies show its state).
            is io.github.parthkinkar.openink.model.TaskMarkElement -> copy(id = newId)
            is io.github.parthkinkar.openink.model.LinkMarkElement -> LinkRegions.copied(this, newId, ids)
            // Another notebook doesn't have the sound: the copy is grey there.
            is io.github.parthkinkar.openink.model.RecordingMarkElement -> copy(id = newId).also { e -> recordingsHere?.let { RecordingMarks.learn(listOf(e), it) } }
        }.withLock(keepLock && locked)
    }

    private companion object {
        /** How long a new size must last before the live ink layer follows. */
        const val INK_SETTLE_MS = 300L
        const val LAND_INK_MS = 250L // only waits this long if the chip is busy
        /** Table selection: the column/row strips' thickness, and how far the move / + buttons sit from the corners. */
        const val TABLE_STRIP_DP = 10f
        /** The smallest part of a printed page the lasso takes, points. */
        const val MIN_PRINTED = 16f
        /** Link badge sizes, in points. */
        const val LINK_MARK_MIN = 13f
        const val LINK_MARK_MAX = 20f
        const val TABLE_BUTTON_OFFSET_DP = 26f
        /** A stroke starting this far outside a ruler edge (or this far on it) follows the edge. */
        const val RULER_REACH_DP = 28f
        const val RULER_INSIDE_DP = 14f
        /** A pinch to below this fraction of its start puts a ruler that can't be resized away. */
        const val RULER_CLOSE_RATIO = 0.55f
        /** A scribble must be at least this long on screen (shorter ones are letters or dots). */
        /** Long press: how far from a word still counts, handle size and reach, and palm rejection. */
        const val LONG_PRESS_SLACK_DP = 10f
        /** How long the pen hovers over a folded note before it's shown. */
        /** Links of PDFs: how far from the link a tap counts, how still and short it is. */
        const val LINK_PEN_DP = 1f
        const val LINK_FINGER_DP = 6f
        const val LINK_STILL_PEN_DP = 6f
        const val LINK_TAP_MS = 400L
        const val LINK_HOVER_MS = 150L
        val LINK_COLOR = 0xFF5C7CFA.toInt()
        const val PEEK_DELAY_MS = 220L
        const val TEXT_HANDLE_DP = 9f
        const val TEXT_HANDLE_TOUCH_DP = 28f
        const val PALM_DP = 40f
        const val PEN_NEARBY_MS = 1200L
        /** The two taps of a double tap are at most this far apart. */
        const val DOUBLE_TAP_NEAR_DP = 60
        /** How long zooming to a page or its content takes. */
        const val GLIDE_MS = 240L
        /** Closer than this to the whole page counts as there. */
        const val NEAR_ENOUGH_DP = 32
        /** A sideways drag this long lets go of a page fitted to the width. */
        const val COLUMN_FREE_DP = 48
        /** The pen was over the page this recently: it still is. */
        const val PEN_HOVER_MS = 200L
        /** Broader touches than this aren't a tapping fingertip (about 11 mm). */
        const val TAP_FINGER_DP = 70f
        const val PAGE_SIDE_MARGIN_DP = 20f
        /** A shape drag shorter than this (points) is ignored, so a stray tap draws nothing. */
        const val MIN_SHAPE_PT = 4f
        /** How near a touch must be to a shape's lines, and to its dots with the pen. */
        const val SHAPE_TOUCH_DP = 10f
        const val SHAPE_DOT_PEN_DP = 16f
        /** Dots of a shape that would lie on top of each other are kept about so far apart. */
        const val SHAPE_GRAB_DP = 24f
        /** A stroke with the shape tool no longer than this picks the shape it goes over. */
        const val SHAPE_PICK_DP = 20f
        /** Straight strokes are looked for among so many in view. */
        const val MAX_SNAP_STROKES = 3000
        /** Guides, angles and lines locked to an angle. */
        const val TABLE_BLUE = -0xD06401 // 0xFF2F9BFF
        const val TABLE_GREY = -0x655C52 // 0xFF9AA3AE
        const val GUIDE_ARGB = -0xAFA6 // 0xFFFF505A
        /** How near a tap has to be to the last point of a growing shape to end it. */
        const val END_POINT_DP = 14f
        /** Picture border widths for the selection bar's five thickness choices, points. */
        val IMAGE_BORDER_WIDTHS = floatArrayOf(1f, 2f, 4f, 6f, 10f)
        /** Smallest crop, as a fraction of the picture. */
        const val MIN_CROP = 0.05f
        /** How far a duplicate lands from the original (down and right), points. */
        const val DUPLICATE_OFFSET_PT = 20f
        /** Something lined up with its page stays this far from the edge. */
        const val PAGE_EDGE_PT = 20f
        /** Pulling past the end moves the pull meter at half the finger's speed. */
        const val PULL_RESISTANCE = 0.5f
        /** Releasing a pull faster than this (dp/s, upwards) doesn't add a page. */
        const val FLICK_VELOCITY_DP = 1500f
        const val MAX_UNDO = 200
        /** A straight line shorter than this on screen is only a tap. */
        const val MIN_LINE_DP = 3f
        const val CATCH_UP_STEPS = 8
        /** Closing a gap leaves this much between what stays and what moves. */
        const val SPACE_GAP_PT = 3f
        const val SELECTION_COLOR = -0xC4A425 // 0xFF3B5BDB
        const val FRAME_PAD_DP = 8f
        const val HANDLE_RADIUS_DP = 7f
        const val HANDLE_TOUCH_DP = 24f
        const val ROTATE_HANDLE_DP = 32f
        const val TOUCH_SLOP_DP = 4f
        const val SNAP_DEGREES = 4f
        /** Padding around ink in selection screenshots, in points. */
        const val SHOT_PADDING = 10f
        /** How near a tap must be to writing of the playing recording; how still a pen tap must be. */
        const val PLAYED_FINGER_DP = 16f
        const val PLAYED_PEN_DP = 6f
        /** Layers of pale writing in one drawing pass (each costs graphics memory). */
        const val MAX_PALE_LAYERS = 6
        const val PLAYED_TAP_DP = 4f
        /** The player bar's room at the bottom; how long the view stays where the user moved it. */
        const val FOLLOW_BOTTOM_DP = 90f
        const val FOLLOW_PAUSE_MS = 6000L
    }
}

/** Letter size (points) of summaries put on a page. */
const val SUMMARY_FONT_SIZE = 12f
