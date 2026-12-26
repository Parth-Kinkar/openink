package io.github.parthkinkar.openink.canvas

import io.github.parthkinkar.openink.audio.InkPlayback
import io.github.parthkinkar.openink.audio.InkMark
import android.os.SystemClock
import android.animation.ValueAnimator
import androidx.core.animation.doOnEnd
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
import io.github.parthkinkar.openink.model.ImageElement
import io.github.parthkinkar.openink.model.ShapeElement
import io.github.parthkinkar.openink.model.ShapeKind
import io.github.parthkinkar.openink.model.PageSource
import io.github.parthkinkar.openink.model.TextElement
import io.github.parthkinkar.openink.model.StickyElement
import io.github.parthkinkar.openink.model.TableElement
import io.github.parthkinkar.openink.model.assetFiles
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
    protected class RegionChange(
        val key: String,
        val removed: List<Stroke>,
        val added: List<Stroke>,
        val removedElements: List<Element> = emptyList(),
        val addedElements: List<Element> = emptyList(),
    )

    /** Pictures for this notebook's objects; set by the editor. */
    var assets: AssetCache? = null

    /** Draws a region's objects (skipping ones being dragged). Canvas in region coordinates. */
    protected fun drawElements(canvas: Canvas, elements: List<Element>, night: Boolean) {
        NightMode.drawElements(canvas, elements.filter { !isHidden(it) && it.id != editingElementId && it.id != tablePreview?.id }, night, nightInvertsPictures) { e ->
            if (e is StickyElement) drawSticky(canvas, e)
            else ElementPainter.draw(canvas, e, assets, erasingWords[e.id]?.second.orEmpty())
        }
    }

    // ---- Night mode --------------------------------------------------------------------------

    /** The document is shown dark. Display only: stored colours, exports and thumbnails don't change. */
    protected var nightMode = false
        private set
    protected var nightInvertsPictures = false
        private set

    fun setNight(on: Boolean, invertPictures: Boolean, blackPaper: Boolean) {
        if (on == nightMode && invertPictures == nightInvertsPictures && blackPaper == NightMode.blackPaper) return
        NightMode.blackPaper = blackPaper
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
            clearSelection()
            clearTextSelection()
            redraw()
        }

    // ---- Settings from the toolbar -----------------------------------------------------------

    var tool: Tool = Tool.PEN
        set(value) {
            field = value
            if (value != Tool.LASER) laserLayer.clear()
            if (value != Tool.TABLE && tableKey != null) clearTableSelection()
        }
    /** Look and mode of the laser pointer. */
    var laser: LaserSettings
        get() = laserLayer.settings
        set(value) { laserLayer.settings = value }
    var eraserMode: EraserMode = EraserMode.PARTIAL
    var eraserSize: EraserSize = EraserSize.MEDIUM
    lateinit var brush: Brush
    var stylusOnly: Boolean = false
    /** A pen touched the page or hovers over it. */
    var onPenSeen: () -> Unit = {}
    /** The pen or a finger (not a palm) touched this view: with two notebooks side by side, it's the one in use now. */
    var onTouched: (stylus: Boolean) -> Unit = {}
    /** Whether the pen is in use in the notebook beside this one. */
    var penElsewhere: () -> Boolean = { false }
    /** A pen wrote or hovered here a moment ago. */
    val penNear get() = SystemClock.uptimeMillis() - lastStylusTime < PEN_NEARBY_MS
    var selectMode: SelectMode = SelectMode.FREEHAND
    /** View-only mode: nothing can be drawn, erased or selected; pen and fingers only scroll and zoom. */
    var viewOnly: Boolean = false
        set(value) {
            field = value
            if (value) { clearSelection(); laserLayer.clear() }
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

    /** Regions whose ink may overlap this document rectangle. */
    protected abstract fun regionsIn(left: Float, top: Float, right: Float, bottom: Float): List<RegionAccess>

    /** A region by key; with [create], an empty one is made if needed (infinite canvas tiles). */
    protected abstract fun region(key: String, create: Boolean): RegionAccess?

    /**
     * Paints the paper/background for [area] (document coordinates) on a canvas that is already in
     * document coordinates at the given px-per-point scale. Used for selection screenshots; it
     * runs on a background thread, so it must only use data captured when it was created.
     */
    protected abstract fun backgroundPainter(area: RectF): (Canvas, Float) -> Unit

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

    /** When locked, pinching doesn't change the zoom (two fingers still scroll). */
    var zoomLocked = false

    /** Zoom used when a notebook opens. */
    protected open fun defaultScale(): Float = fitScale

    /** Fits the current page on screen (pages only; the infinite canvas has no pages). */
    open fun zoomToFitPage() {}

    /** Pages: the current page's width fills the screen width. Canvas: all ink and objects fit. */
    open fun zoomToFitContent() {}

    // ---- Pull past the end ---------------------------------------------------------------------
    // Scrolling on after the end of the document builds up a "pull" (screen px) instead of moving.
    // Page notebooks use it for "pull up to add a page".

    /** How far the user has dragged past the bottom end in the current gesture, screen px. */
    protected var pull = 0f
        private set

    /** Whether dragging past the bottom builds up a [pull]. */
    protected open fun canPull(): Boolean = false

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
    private val bounds = RectF()

    /** Zoom relative to the default, in percent. */
    fun zoomPercent(): Int = (scale / fitScale * 100).roundToInt()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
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
        scale = (fitScale * state.zoom).coerceIn(fitScale * minZoom, fitScale * maxZoom)
        offsetX = padLeft - (ox + state.x) * scale
        offsetY = padTop - (oy + state.y) * scale
        clampViewport()
    }

    /** Keeps the view inside [scrollBounds], centring content that is smaller than the free area. */
    protected fun clampViewport() {
        scrollBounds(bounds)
        val contentW = bounds.width() * scale
        val contentH = bounds.height() * scale
        val availableW = width - padLeft - padRight
        val freeW = width - chrome.left - chrome.right
        offsetX = if (contentW <= availableW) {
            padLeft + (availableW - contentW) / 2 - bounds.left * scale
        } else if (contentW <= freeW + 1f) {
            // Content as wide as the screen (e.g. after "Zoom to fit content"): fixed sideways,
            // so it only moves up and down.
            chrome.left + (freeW - contentW) / 2 - bounds.left * scale
        } else {
            offsetX.coerceIn(width - padRight - bounds.right * scale, padLeft - bounds.left * scale)
        }
        val availableH = height - padTop - padBottom
        offsetY = if (contentH <= availableH) {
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
    protected fun showRect(rect: RectF) {
        if (width == 0 || rect.isEmpty) return
        val availableW = width - chrome.left - chrome.right - 2 * PAGE_SIDE_MARGIN_DP * density
        val availableH = height - padTop - padBottom
        scale = minOf(availableW / rect.width(), availableH / rect.height())
            .coerceIn(fitScale * minZoom, fitScale * maxZoom)
        offsetX = chrome.left + (width - chrome.left - chrome.right) / 2f - rect.centerX() * scale
        offsetY = padTop + availableH / 2f - rect.centerY() * scale
        clampViewport()
        notifyUserScroll()
    }

    /**
     * Zooms so the document x-range [left]..[right] exactly fills the free width (no side margins),
     * keeping the document point in the middle of the screen at the same height.
     */
    protected fun fitWidth(left: Float, right: Float) {
        if (width == 0 || right <= left) return
        val cy = (height + padTop - padBottom) / 2f
        val docY = toDocY(cy)
        val freeW = width - chrome.left - chrome.right
        scale = (freeW / (right - left)).coerceIn(fitScale * minZoom, fitScale * maxZoom)
        offsetX = chrome.left + (freeW - (right - left) * scale) / 2f - left * scale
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

    protected val renderer: CanvasStrokeRenderer = CanvasStrokeRenderer.create()
    // Blue, so the eraser outline shows on white and on black paper alike.
    private val eraserPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xE64C6EF5.toInt()
        strokeWidth = 1.5f * resources.displayMetrics.density
    }
    private var eraserCursorX = Float.NaN
    private var eraserCursorY = Float.NaN

    /** How far the document is drawn shifted up (the pull-to-add page slides the pages up). */
    protected open val contentSlide: Float get() = 0f

    private val contentLayer = object : View(context) {
        override fun onDraw(canvas: Canvas) {
            val slide = contentSlide
            val saved = canvas.save()
            if (slide != 0f) canvas.translate(0f, -slide)
            inkCache.begin(scale, offsetX, offsetY)
            drawContent(canvas)
            inkCache.end()
            drawSearch(canvas)
            drawTextSelection(canvas)
            drawSelection(canvas)
            drawTableOverlay(canvas)
            drawCrop(canvas)
            drawShapePreview(canvas)
            drawSpace(canvas)
            drawPdfLinks(canvas)
            drawStickyPeek(canvas)
            if (!eraserCursorX.isNaN()) {
                canvas.drawCircle(eraserCursorX, eraserCursorY, eraserSize.radiusDp * density, eraserPaint)
            }
            canvas.restoreToCount(saved)
            drawOverlay(canvas)
        }
    }

    /** Redraws the content layer (after any change to strokes or layout). */
    protected fun redraw() = contentLayer.invalidate()

    /** Redraw request from outside, e.g. when a picture finished loading. */
    fun refresh() = redraw()

    // ---- Low-latency ink ---------------------------------------------------------------------

    private val inProgressLayer = InProgressStrokesView(context)
    private val predictor = MotionEventPredictor.newInstance(this)
    /** Which region each in-progress stroke belongs to. */
    private val strokeRegions = mutableMapOf<InProgressStrokeId, String>()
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

    override fun onStrokesFinished(strokes: Map<InProgressStrokeId, Stroke>) {
        for ((id, drawn) in strokes) {
            val real = strokeBrushes.remove(id)
            val key = strokeRegions.remove(id) ?: continue
            val stroke = if (real != null) drawn.copy(real) else drawn
            InkMarks.set(stroke, strokeMarks.remove(id))
            // A still tap on writing of the recording being played: go there, no dot of ink.
            if (penTapOnPlayed(key, stroke)) { scribbleStrokes.remove(id); continue }
            val region = region(key, create = true) ?: continue
            // A pen scribble over writing erases it and isn't kept itself.
            if (scribbleStrokes.remove(id) && eraseUnderScribble(region, stroke)) continue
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
    private val scribbleStrokes = mutableSetOf<InProgressStrokeId>()

    /**
     * If [scribble] (just drawn in [home]) is a scribble over writing, erases what it covers as one
     * undo step and returns true. Whole strokes go when at least half their points lie in the
     * scribble's area and the scribble touches them; typed words it touches go; shapes go when the
     * scribble touches them and their centre is in its area. Pictures and PDF pages stay.
     * Returns false (the scribble is kept as ink) when it isn't a scribble or covers nothing.
     */
    private fun eraseUnderScribble(home: RegionAccess, scribble: Stroke): Boolean {
        val inputs = scribble.inputs
        val n = inputs.size
        val xs = FloatArray(n) { inputs[it].x + home.originX }
        val ys = FloatArray(n) { inputs[it].y + home.originY }
        if (!Scribble.isScribble(xs, ys, SCRIBBLE_MIN_LENGTH_DP * density / scale)) return false
        val reach = scribble.brush.size / 2f
        val margin = reach + 2f
        val left = xs.min() - margin
        val top = ys.min() - margin
        val right = xs.max() + margin
        val bottom = ys.max() + margin
        val changes = mutableListOf<RegionChange>()
        for (region in regionsIn(left, top, right, bottom)) {
            val ox = region.originX
            val oy = region.originY
            val area = RectF(left - ox, top - oy, right - ox, bottom - oy)
            /** Whether any piece of the scribble (region coordinates) passes the test. */
            fun touched(test: (Float, Float, Float, Float) -> Boolean) =
                (0 until n - 1).any { i -> test(xs[i] - ox, ys[i] - oy, xs[i + 1] - ox, ys[i + 1] - oy) }

            val strokes = region.strokes.filter { s ->
                if (isHidden(s)) return@filter false
                val pts = s.inputs
                if (pts.size == 0) return@filter false
                val inside = (0 until pts.size).count { area.contains(pts[it].x, pts[it].y) }
                inside * 2 >= pts.size &&
                    touched { ax, ay, bx, by -> Eraser.strokesTouched(listOf(s), ax, ay, bx, by, reach).isNotEmpty() }
            }
            val removedElements = mutableListOf<Element>()
            val addedElements = mutableListOf<Element>()
            for ((index, e) in region.elements.withIndex().toList().asReversed()) {
                if (isHidden(e) || e.id == editingElementId) continue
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
        clearTextSelection() // the words may have moved or gone
        playList = null
        onRegionContentChanged(key)
        onRegionModified(key)
    }

    // ---- Touch input -------------------------------------------------------------------------

    private enum class Mode { IDLE, DRAW, ERASE, PAN, ZOOM, LASSO, MOVE, SCALE, ROTATE, SHAPE, TEXT_TAP, TEXT_DRAG, TEXT_HANDLE, LASER, BLOCKED, TABLE, LINE, SPACE }

    private val Mode.isSelecting get() = this == Mode.LASSO || this == Mode.MOVE || this == Mode.SCALE || this == Mode.ROTATE

    /** Modes where the pen or finger is doing something (a palm or extra finger mustn't turn it into a zoom). */
    private val Mode.isWorking get() = this == Mode.DRAW || this == Mode.ERASE || this == Mode.LASER || this == Mode.BLOCKED || this == Mode.LINE || this == Mode.SPACE || isSelecting

    private var mode = Mode.IDLE
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var activeStrokeId: InProgressStrokeId? = null
    private var activeIsStylus = false
    private var lastX = 0f
    private var lastY = 0f
    private var lastSpan = 0f
    private var velocityTracker: VelocityTracker? = null
    private val scroller = OverScroller(context)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            lastTouchAt = SystemClock.uptimeMillis()
            followAnim?.cancel()
            val stylus = isStylus(event.getToolType(0))
            if (stylus || event.touchMajor <= PALM_DP * density) onTouched(stylus)
            settleInk.run() // the ink about to be drawn needs the whole surface
            if (printedArea != null) { printedArea = null; redraw(); onSelectionChanged() }
        }
        if (crop != null) { handleCropTouch(event); return true }
        if (watchFingerTaps(event)) return true
        if (handleRulerTouch(event)) return true
        if (handleTaskMarkTouch(event)) return true
        if (handlePdfLinkTouch(event)) return true
        if (mode == Mode.IDLE && handleOverlayTouch(event)) return true
        watchLongPress(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                scroller.forceFinished(true)
                pullArmed = atBottomEnd()
                if (!grabTextHandle(event)) beginSinglePointer(event, event.actionIndex)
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
                Mode.PAN -> movePan(event)
                Mode.ZOOM -> moveZoom(event)
                Mode.LASSO -> moveLasso(event)
                Mode.MOVE, Mode.SCALE, Mode.ROTATE -> moveTransform(event)
                Mode.SHAPE -> moveShape(event)
                Mode.TEXT_TAP, Mode.TEXT_DRAG -> moveTextTap(event)
                Mode.TEXT_HANDLE -> moveTextHandle(event)
                Mode.LASER -> moveLaser(event)
                Mode.TABLE -> moveTable(event)
                Mode.LINE -> moveLine(event)
                Mode.SPACE -> moveSpace(event)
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
                    finishCurrent(event)
                }
            }

            MotionEvent.ACTION_UP -> finishCurrent(event)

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

    private fun beginSinglePointer(event: MotionEvent, index: Int) {
        val toolType = event.getToolType(index)
        val stylus = isStylus(toolType)
        if (stylus) onPenSeen()
        val sideButton = stylus && (event.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0
        val erase = tool == Tool.ERASER || toolType == MotionEvent.TOOL_TYPE_ERASER || sideButton
        eraseWithTool = tool == Tool.ERASER && toolType != MotionEvent.TOOL_TYPE_ERASER && !sideButton
        // Starting to write or erase puts a text selection away; scrolling keeps it.
        if (!viewOnly && (stylus || !stylusOnly)) clearTextSelection()
        when {
            viewOnly -> { startPan(event, index); startLongPress(event, index) } // view-only: pen and finger just scroll
            !stylus && stylusOnly -> { startPan(event, index); startLongPress(event, index) }
            erase -> startErase(event, index, stylus)
            tool == Tool.LASSO -> startSelectGesture(event, index, stylus)
            tool == Tool.SHAPE -> startShape(event, index, stylus)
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

    /** The table selection or its cells changed (or went away). */
    var onTableSelectionChanged: () -> Unit = {}
    /** A tap on a cell of the selected table: type in it. */
    var onTableCellTap: (regionKey: String, table: TableElement, row: Int, col: Int) -> Unit = { _, _, _, _ -> }
    /** The table tool tapped (width null) or dragged a box on the page, away from tables (document points). */
    var onTableCreate: (left: Float, top: Float, width: Float?, height: Float?) -> Unit = { _, _, _, _ -> }
    /** The round + at the table's corner was tapped. */
    var onTablePlus: () -> Unit = {}

    private enum class TableAction { NONE, CREATE, TAP, CELLS, MOVE, RESIZE }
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
        return key to t
    }

    fun tableCellRange(): CellRange? = tableCells

    /** Adds a new table (document coordinates) and selects it. One undo step. */
    fun addTable(table: TableElement) {
        val to = regionForNewStroke(table.cx, table.cy) ?: return
        val placed = table.placed(table.cx - to.originX, table.cy - to.originY, table.width, table.height, table.rotation)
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

    /** Outer border of tables selected with the lasso. */
    fun setSelectionOuterBorder(width: Float) = restyle(stroke = { it }, element = { e -> if (e is TableElement) e.copy(outerBorderWidth = width) else e })

    fun selectTable(regionKey: String, id: String, cells: CellRange? = null) {
        clearSelection()
        tableKey = regionKey
        tableId = id
        tableCells = cells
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
    fun updateTable(regionKey: String, id: String, change: (TableElement) -> TableElement?) {
        val t = region(regionKey, create = false)?.elements?.firstOrNull { it.id == id } as? TableElement ?: return
        val next = change(t)
        if (next == t) return
        replaceObject(regionKey, t, next)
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
        val (key, t) = selectedTable() ?: return null
        val m = tableMatrix(key, tablePreview ?: t) ?: return null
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
        val r = Tables.rangeRect(t, CellRange(row, col, row, col), RectF())
        val p = floatArrayOf(r.left, r.top).also { m.mapPoints(it) }
        return floatArrayOf(p[0], p[1], r.width() * scale, r.height() * scale, t.rotation)
    }

    private fun startTable(event: MotionEvent, index: Int, stylus: Boolean) {
        activePointerId = event.getPointerId(index)
        activeIsStylus = stylus
        mode = Mode.TABLE
        val x = event.getX(index)
        val y = event.getY(index)
        tableDownX = x; tableDownY = y; tableDragX = x; tableDragY = y
        tableAction = TableAction.NONE
        val sel = selectedTable()
        if (sel != null) {
            val (_, t) = sel
            val p = screenToTable(x, y)!!
            val lx = p[0]; val ly = p[1]
            val u = density / scale // one dp in table units
            val reach = 22 * u
            val off = TABLE_BUTTON_OFFSET_DP * u
            val w2 = t.width / 2
            val h2 = t.height / 2
            fun near(ax: Float, ay: Float) = hypot(lx - ax, ly - ay) <= reach
            when {
                near(-w2 - off, -h2 - off) -> { tableAction = TableAction.MOVE; tableStartElement = t; return }
                near(w2 + off, h2 + off) -> { onTablePlus(); return }
            }
            val corners = listOf(-w2 to -h2, w2 to -h2, w2 to h2, -w2 to h2)
            corners.forEachIndexed { i, (cx, cy) ->
                if (near(cx, cy)) { tableAction = TableAction.RESIZE; tableCorner = i; tableStartElement = t; return }
            }
            val strip = TABLE_STRIP_DP * u
            if (ly in (-h2 - strip - 6 * u)..(-h2) && lx in -w2..w2) {
                // The strip above a column picks the column.
                val c = Tables.cellAt(t, lx, -h2 + 0.01f)?.second ?: return
                tableCells = CellRange(0, c, t.rows - 1, c)
                onTableSelectionChanged(); redraw(); return
            }
            if (lx in (-w2 - strip - 6 * u)..(-w2) && ly in -h2..h2) {
                val r = Tables.cellAt(t, -w2 + 0.01f, ly)?.first ?: return
                tableCells = CellRange(r, 0, r, t.cols - 1)
                onTableSelectionChanged(); redraw(); return
            }
            val cell = Tables.cellAt(t, lx, ly)
            if (cell != null) {
                tableAction = TableAction.TAP
                tableTapCell = cell
                postDelayed(tableLongPress, ViewConfiguration.getLongPressTimeout().toLong())
                return
            }
            clearTableSelection() // a tap away puts the table down
            return
        }
        val hit = elementAt<TableElement>(toDocX(x), toDocY(y))
        if (hit != null) { selectTable(hit.first, hit.second.id); return }
        tableAction = TableAction.CREATE
    }

    /** A finger tap with the table tool: like the pen's tap, but fingers never draw a new table. */
    private fun tableFingerTap(x: Float, y: Float) {
        val sel = selectedTable()
        if (sel != null) {
            val (key, t) = sel
            val p = screenToTable(x, y) ?: return
            val u = density / scale
            val off = TABLE_BUTTON_OFFSET_DP * u
            if (hypot(p[0] - (t.width / 2 + off), p[1] - (t.height / 2 + off)) <= 22 * u) { onTablePlus(); return }
            val cell = Tables.cellAt(t, p[0], p[1])
            if (cell != null) {
                tableCells = null
                onTableSelectionChanged()
                onTableCellTap(key, t, cell.first, cell.second)
                redraw()
                return
            }
        }
        val hit = elementAt<TableElement>(toDocX(x), toDocY(y))
        when {
            hit != null && hit.second.id != tableId -> selectTable(hit.first, hit.second.id)
            hit == null && sel != null -> clearTableSelection()
        }
    }

    // Live changes from sliders (border width, text size): shown at once, one undo step at the end.
    private var tablePreviewBase: TableElement? = null

    /** Shows the selected table changed by [change] (applied to how it was when the slide began). */
    fun previewSelectedTable(change: (TableElement) -> TableElement) {
        val base = tablePreviewBase ?: selectedTable()?.second ?: return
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
        tableAction = TableAction.CELLS
        tableCells = CellRange(r, c, r, c)
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        onTableSelectionChanged()
        redraw()
    }

    private fun moveTable(event: MotionEvent) {
        val i = event.findPointerIndex(activePointerId)
        if (i < 0) return
        val x = event.getX(i)
        val y = event.getY(i)
        tableDragX = x; tableDragY = y
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        when (tableAction) {
            TableAction.CREATE -> redraw()
            TableAction.TAP -> if (hypot(x - tableDownX, y - tableDownY) > slop) {
                // Dragging inside the table moves it.
                removeCallbacks(tableLongPress)
                tableAction = TableAction.MOVE
                tableStartElement = selectedTable()?.second
            }
            TableAction.CELLS -> {
                val (r, c) = tableCellAtScreen(x, y) ?: clampedCell(x, y) ?: return
                val cur = tableCells ?: return
                if (cur.r1 != r || cur.c1 != c) { tableCells = cur.copy(r1 = r, c1 = c); onTableSelectionChanged(); redraw() }
            }
            TableAction.MOVE -> {
                val t = tableStartElement ?: return
                tablePreview = t.copy(cx = t.cx + (x - tableDownX) / scale, cy = t.cy + (y - tableDownY) / scale)
                redraw()
            }
            TableAction.RESIZE -> {
                val t = tableStartElement ?: return
                tablePreview = resizedTable(t, x, y)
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
        if (!commit) { redraw(); return }
        when (action) {
            TableAction.CREATE -> {
                val slop = ViewConfiguration.get(context).scaledTouchSlop
                if (hypot(tableDragX - tableDownX, tableDragY - tableDownY) > slop) {
                    val left = toDocX(minOf(tableDownX, tableDragX))
                    val top = toDocY(minOf(tableDownY, tableDragY))
                    onTableCreate(left, top, kotlin.math.abs(tableDragX - tableDownX) / scale, kotlin.math.abs(tableDragY - tableDownY) / scale)
                } else {
                    onTableCreate(toDocX(tableDownX), toDocY(tableDownY), null, null)
                }
            }
            TableAction.TAP -> {
                val (key, t) = selectedTable() ?: return
                val (r, c) = tableTapCell ?: return
                tableCells = null
                onTableSelectionChanged()
                onTableCellTap(key, t, r, c)
            }
            TableAction.MOVE, TableAction.RESIZE -> {
                val (key, t) = selectedTable() ?: return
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
        canvas.save()
        canvas.concat(m)
        if (tablePreview != null) {
            NightMode.drawElements(canvas, listOf(t.placed(0f, 0f, t.width, t.height, 0f)), showsNight(t.cx, t.cy), nightInvertsPictures) { ElementPainter.draw(canvas, it, assets) }
        }
        val u = density / scale
        val w2 = t.width / 2
        val h2 = t.height / 2
        val strip = TABLE_STRIP_DP * u
        tableFill.color = 0xFF2F9BFF.toInt()
        canvas.drawRect(-w2, -h2 - strip, w2, -h2, tableFill)
        canvas.drawRect(-w2 - strip, -h2, -w2, h2, tableFill)
        tableFrame.strokeWidth = 2 * u
        canvas.drawRect(-w2, -h2, w2, h2, tableFrame)
        tableCells?.let { range ->
            val r = Tables.rangeRect(t, range, RectF())
            tableFill.color = 0x332F9BFF
            canvas.drawRect(r, tableFill)
            tableFrame.strokeWidth = 2.5f * u
            canvas.drawRect(r, tableFrame)
        }
        // Corner handles.
        val hr = 7 * u
        for ((cx, cy) in listOf(-w2 to -h2, w2 to -h2, w2 to h2, -w2 to h2)) {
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
        canvas.drawCircle(w2 + off, h2 + off, br, tableHandle)
        tableHandle.color = 0xFFFFFFFF.toInt()
        for (i in -1..1) for (j in 0..1) canvas.drawCircle(-w2 - off + i * 5 * u, -h2 - off + (j - 0.5f) * 6 * u, 1.8f * u, tableHandle)
        tableHandle.style = Paint.Style.STROKE; tableHandle.strokeWidth = 2.5f * u
        canvas.drawLine(w2 + off - 7 * u, h2 + off, w2 + off + 7 * u, h2 + off, tableHandle)
        canvas.drawLine(w2 + off, h2 + off - 7 * u, w2 + off, h2 + off + 7 * u, tableHandle)
        canvas.restore()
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

    private fun startDraw(event: MotionEvent, index: Int, stylus: Boolean) {
        // With the ruler out, the pen and highlighter follow an edge they start near, and draw
        // nothing on the ruler itself.
        val shape = rulerLayer.shape
        var snap: RulerSnap? = null
        if (shape != null && (tool == Tool.PEN || tool == Tool.HIGHLIGHTER)) {
            val x = event.getX(index)
            val y = event.getY(index)
            snap = shape.snapAt(x, y, reach = RULER_REACH_DP * density, inside = RULER_INSIDE_DP * density, offset = brush.size * scale / 2)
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
        if (night) strokeBrushes[id] = brush
        recordClock?.invoke()?.let { strokeMarks[id] = it }
        if (scribbleToErase && tool == Tool.PEN && snap == null) scribbleStrokes += id
        activeStrokeId = id
        mode = Mode.DRAW
        stabilizer = if (penSmoothing > 0 && tool == Tool.PEN && snap == null) Stabilizer(penSmoothing, event.getX(index), event.getY(index), event.eventTime) else null
        steadyPressure = event.getPressure(index)
        drawnCount = 0
        if (snap == null) {
            noteDrawn(event, index)
            holdX = event.getX(index); holdY = event.getY(index)
            if (holdToStraighten) postDelayed(holdStill, HOLD_MS)
        }
    }

    private fun moveDraw(event: MotionEvent) {
        val id = activeStrokeId ?: return
        val index = event.findPointerIndex(activePointerId)
        if (index < 0) return
        rulerSnap?.let { snap ->
            // Along the ruler: no prediction (it would be bent off the edge's line anyway).
            val ev = snappedEvent(event, index, MotionEvent.ACTION_MOVE, snap)
            try { inProgressLayer.addToStroke(ev, activePointerId, id, null) } finally { ev.recycle() }
            return
        }
        if (holdToStraighten) {
            noteDrawn(event, index)
            if (hypot(event.getX(index) - holdX, event.getY(index) - holdY) > HOLD_SLOP_DP * density) {
                holdX = event.getX(index); holdY = event.getY(index)
                removeCallbacks(holdStill)
                postDelayed(holdStill, HOLD_MS)
            }
        }
        stabilizer?.let { steady ->
            // No prediction: it would run ahead of ink that trails on purpose.
            steadyPressure = event.getPressure(index)
            val ev = mappedEvent(event, index, MotionEvent.ACTION_MOVE) { c, t -> steady.step(c.x, c.y, t); c.x = steady.x; c.y = steady.y }
            try { inProgressLayer.addToStroke(ev, activePointerId, id, null) } finally { ev.recycle() }
            return
        }
        predictor.record(event)
        val prediction = predictor.predict()
        try {
            inProgressLayer.addToStroke(event, activePointerId, id, prediction)
        } finally {
            prediction?.recycle()
        }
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

    // Straight lines: the highlighter's switch, and holding the pen still at the end of a line

    /** The highlighter always draws a straight line from where it starts to where the pen is. */
    var straightHighlighter = false
    /** Holding the pen still at the end of a nearly straight line makes it straight. */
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
        if (!StraightLines.isNearlyStraight(drawnXs, drawnYs, drawnCount, HOLD_MIN_LENGTH_DP * density / scale)) return@Runnable
        val key = strokeRegions.remove(id) ?: return@Runnable
        val mark = strokeMarks.remove(id)
        strokeBrushes.remove(id)
        scribbleStrokes.remove(id)
        inProgressLayer.cancelStroke(id, null)
        activeStrokeId = null
        // Its width: the pressure it was mostly drawn with.
        val pressure = drawnPressure.copyOf(drawnCount).also { it.sort() }[drawnCount / 2].coerceIn(0f, 1f)
        beginLine(
            key, drawnXs[0], drawnYs[0], drawnXs[drawnCount - 1], drawnYs[drawnCount - 1], brush, pressure,
            if (activeIsStylus) InputToolType.STYLUS else InputToolType.TOUCH, HOLD_SNAP_DEGREES, mark,
        )
        lineHeld = true
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    /** A straight line being drawn (document coordinates); its end follows the pen. */
    private class Line(
        val key: String, val x0: Float, val y0: Float, var x1: Float, var y1: Float,
        val brush: Brush, val pressure: Float, val toolType: InputToolType, val snap: Float, val mark: InkMark?,
    )
    private var line: Line? = null
    private var lineStroke: Stroke? = null
    /** The line came from holding still: its end stays until the pen really moves on. */
    private var lineHeld = false

    private fun beginLine(key: String, x0: Float, y0: Float, x1: Float, y1: Float, brush: Brush, pressure: Float, toolType: InputToolType, snap: Float, mark: InkMark?) {
        line = Line(key, x0, y0, x1, y1, brush, pressure, toolType, snap, mark)
        lineHeld = false
        lineStroke = null
        mode = Mode.LINE
        updateLine(x1, y1)
    }

    private fun updateLine(x: Float, y: Float) {
        val l = line ?: return
        val end = StraightLines.snapEnd(l.x0, l.y0, x, y, l.snap)
        l.x1 = end.first
        l.y1 = end.second
        lineStroke = buildLine(l)
        redraw()
    }

    private fun moveLine(event: MotionEvent) {
        val index = event.findPointerIndex(activePointerId)
        if (index < 0) return
        if (lineHeld) {
            if (hypot(event.getX(index) - holdX, event.getY(index) - holdY) <= HOLD_SLOP_DP * density * 2) return
            lineHeld = false
        }
        updateLine(toDocX(event.getX(index)), toDocY(event.getY(index)))
    }

    /** Points every few points of length, so parts of it can be erased or selected like any stroke. */
    private fun buildLine(l: Line): Stroke? {
        val (ox, oy) = regionOrigin(l.key) ?: return null
        val length = hypot(l.x1 - l.x0, l.y1 - l.y0)
        val n = (length / LINE_STEP_PT).roundToInt().coerceIn(1, 600)
        if (length * scale < MIN_LINE_DP * density) return null
        return runCatching {
            val batch = MutableStrokeInputBatch()
            for (i in 0..n) {
                val t = i / n.toFloat()
                val x = l.x0 + (l.x1 - l.x0) * t - ox
                val y = l.y0 + (l.y1 - l.y0) * t - oy
                batch.add(
                    if (l.toolType == InputToolType.MOUSE) StrokeInput.create(x = x, y = y, elapsedTimeMillis = i * 4L, toolType = l.toolType)
                    else StrokeInput.create(x = x, y = y, elapsedTimeMillis = i * 4L, toolType = l.toolType, pressure = l.pressure),
                )
            }
            Stroke(l.brush, batch)
        }.getOrNull()
    }

    private fun endLine(commit: Boolean) {
        val l = line
        val stroke = lineStroke
        line = null
        lineStroke = null
        mode = Mode.IDLE
        if (commit && l != null) {
            if (stroke == null) tapPlayed(screenX(l.x0), screenY(l.y0), PLAYED_PEN_DP) // a still tap leaves no ink
            else region(l.key, create = true)?.let { region ->
                InkMarks.set(stroke, l.mark)
                region.strokes += stroke
                record(listOf(RegionChange(l.key, removed = emptyList(), added = listOf(stroke))))
                markModified(l.key)
            }
        }
        redraw()
    }

    /** The straight line being drawn in region [key] (null = whichever), to draw with the region's ink. */
    protected fun lineOn(key: String?): Stroke? = lineStroke?.takeIf { key == null || line?.key == key }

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
    protected class RegionInk(val key: String, val strokes: List<Stroke>, val shown: List<Stroke>)

    private val inkCache = InkCache(renderer)

    /**
     * Draws the finished ink of [regions] in its order (see [InkOrder]), with a straight line being
     * drawn ([line]) last. The canvas is in the regions' coordinates, [toScreen] is its transform.
     */
    protected fun drawFinished(canvas: Canvas, regions: List<RegionInk>, line: Stroke?, night: Boolean, dark: Boolean, toScreen: Matrix) {
        val lineShown = line?.let { if (night) NightMode.ink(it) else it }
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
        val (marks, pen) = regions.map { r -> r.key to r.shown.partition(InkOrder::isHighlighter) }
            .let { parts -> parts.map { it.first to it.second.first } to parts.map { it.first to it.second.second } }
        if (lineMarks || marks.any { it.second.isNotEmpty() }) InkOrder.highlights(canvas, dark) {
            for ((key, strokes) in marks) inkCache.draw(canvas, "h|$key", strokes, scale, toScreen)
            if (lineMarks) renderer.draw(canvas, lineShown!!, toScreen)
        }
        for ((key, strokes) in pen) inkCache.draw(canvas, key, strokes, scale, toScreen)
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
        var above = page?.top ?: Float.NEGATIVE_INFINITY
        for (key in keys) {
            val region = region(key, create = false) ?: continue
            fun sort(stroke: Stroke?, element: Element?, box: RectF) {
                if (box.centerY() > y) moving += SpaceItem(key, stroke, element, box) else above = maxOf(above, box.bottom)
            }
            for (s in region.strokes) {
                val box = RectF()
                if (SelectionMath.bounds(s, region.originX, region.originY, box)) sort(s, null, box)
            }
            for (e in region.elements) sort(null, e, ElementGeometry.bounds(e, region.originX, region.originY, RectF()))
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
        hidden.clear()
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
        hidden.clear()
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
                val moved = ElementGeometry.transformed(e, from.originX, from.originY, move, to.originX, to.originY)
                out.second += e.id
                changes.removeElement(from.key, e)
                if (leaving[i]) newElements += moved else { placed += to to moved; changes.addElement(to.key, moved) }
            }
        }
        for ((key, out) in gone) region(key, create = false)?.let { r ->
            r.strokes.removeAll { it in out.first }
            r.elements.removeAll { it.id in out.second }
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
    /** Text boxes losing words in the current swipe: element id → (region key, word ranges). */
    private val erasingWords = mutableMapOf<String, Pair<String, MutableSet<IntRange>>>()

    /** The current erase uses the eraser tool (not the pen's eraser end or side button). */
    private var eraseWithTool = false

    /** An eraser-tool swipe ended because the pen or finger lifted (not cancelled by a pinch or palm). */
    var onEraserLifted: () -> Unit = {}

    /** The pen's side button or eraser end started (true) or stopped erasing, whatever the tool. */
    var onPenErasing: (Boolean) -> Unit = {}

    private fun startErase(event: MotionEvent, index: Int, stylus: Boolean) {
        if (!eraseWithTool) onPenErasing(true)
        activePointerId = event.getPointerId(index)
        activeIsStylus = stylus
        mode = Mode.ERASE
        eraseRemoved.clear()
        eraseAdded.clear()
        eraseRemovedElements.clear()
        eraseAddedElements.clear()
        val x = event.getX(index)
        val y = event.getY(index)
        eraseLastX = toDocX(x)
        eraseLastY = toDocY(y)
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
            eraseTo(toDocX(event.getHistoricalX(index, h)), toDocY(event.getHistoricalY(index, h)))
        }
        eraseTo(toDocX(event.getX(index)), toDocY(event.getY(index)))
        eraserCursorX = event.getX(index)
        eraserCursorY = event.getY(index)
        redraw()
    }

    private fun eraseTo(x: Float, y: Float) {
        eraseSegment(eraseLastX, eraseLastY, x, y)
        eraseLastX = x
        eraseLastY = y
    }

    private fun eraseSegment(ax: Float, ay: Float, bx: Float, by: Float) {
        val r = eraserSize.radiusDp * density / scale
        val regions = regionsIn(minOf(ax, bx) - r, minOf(ay, by) - r, maxOf(ax, bx) + r, maxOf(ay, by) + r)
        for (region in regions) {
            // Eraser path in the region's own coordinates.
            val lax = ax - region.originX
            val lay = ay - region.originY
            val lbx = bx - region.originX
            val lby = by - region.originY
            var changed = false
            when (eraserMode) {
                EraserMode.STROKE -> {
                    for (stroke in Eraser.strokesTouched(region.strokes, lax, lay, lbx, lby, r)) {
                        region.strokes.remove(stroke)
                        trackErased(region.key, stroke)
                        changed = true
                    }
                }
                EraserMode.PARTIAL -> {
                    val iterator = region.strokes.listIterator()
                    while (iterator.hasNext()) {
                        val stroke = iterator.next()
                        val pieces = Eraser.cut(stroke, lax, lay, lbx, lby, r) ?: continue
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
            // Objects: text loses the touched words (either mode). Shapes go whole with the
            // whole-stroke eraser; the partial eraser turns them into ink and cuts that. Link badges go whole.
            val hitElements = region.elements.filter { (it is TextElement || it is ShapeElement || it is io.github.parthkinkar.openink.model.LinkMarkElement) && !isHidden(it) && it.id != editingElementId && ObjectEraser.touches(it, lax, lay, lbx, lby, r) }
            for (e in hitElements) {
                val index = region.elements.indexOf(e)
                if (index < 0) continue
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
                    }
                }
                changed = true
            }
            if (changed) markModified(region.key)
        }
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

    private fun endErase() {
        if (!eraseWithTool) onPenErasing(false)
        // Erased words leave their text boxes for real now.
        for ((id, entry) in erasingWords) {
            val (key, words) = entry
            val region = region(key, create = false) ?: continue
            val index = region.elements.indexOfFirst { it.id == id }
            val e = region.elements.getOrNull(index) as? TextElement ?: continue
            if (words.isEmpty()) continue
            val left = ObjectErasing.removeWords(e, words)
            if (left == null) region.elements.removeAt(index) else region.elements[index] = left
            trackElementChange(key, e, left)
            markModified(key)
        }
        erasingWords.clear()
        val changes = (eraseRemoved.keys + eraseAdded.keys + eraseRemovedElements.keys + eraseAddedElements.keys).map { key ->
            RegionChange(
                key, eraseRemoved[key].orEmpty().toList(), eraseAdded[key].orEmpty().toList(),
                eraseRemovedElements[key].orEmpty().toList(), eraseAddedElements[key].orEmpty().toList(),
            )
        }.filter { it.removed.isNotEmpty() || it.added.isNotEmpty() || it.removedElements.isNotEmpty() || it.addedElements.isNotEmpty() }
        if (changes.isNotEmpty()) record(changes) // one eraser swipe = one undo step, even across pages
        eraseRemoved.clear()
        eraseAdded.clear()
        eraseRemovedElements.clear()
        eraseAddedElements.clear()
        eraserCursorX = Float.NaN
        redraw()
    }

    // Panning and zooming

    private fun startPan(event: MotionEvent, index: Int) {
        inProgressLayer.requestHandoff()
        activePointerId = event.getPointerId(index)
        activeIsStylus = false
        lastX = event.getX(index)
        lastY = event.getY(index)
        mode = Mode.PAN
        velocityTracker?.recycle()
        velocityTracker = VelocityTracker.obtain().also { it.addMovement(event) }
    }

    private fun movePan(event: MotionEvent) {
        val index = event.findPointerIndex(activePointerId)
        if (index < 0) return
        velocityTracker?.addMovement(event)
        offsetX += event.getX(index) - lastX
        offsetY += consumePull(event.getY(index) - lastY)
        val wantedY = offsetY
        lastX = event.getX(index)
        lastY = event.getY(index)
        clampViewport()
        addPull(wantedY)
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
                        inProgressLayer.cancelStroke(id, event)
                        strokeRegions.remove(id)
                        strokeBrushes.remove(id)
                    } else if (rulerSnap != null && event.findPointerIndex(activePointerId) >= 0) {
                        val ev = snappedEvent(event, event.findPointerIndex(activePointerId), MotionEvent.ACTION_UP, rulerSnap!!)
                        inProgressLayer.finishStroke(ev, activePointerId, id)
                        ev.recycle()
                    } else {
                        stabilizer?.let { catchUp(it, event, id) }
                        predictor.record(event)
                        inProgressLayer.finishStroke(event, activePointerId, id)
                    }
                }
            }
            Mode.ERASE -> {
                endErase()
                val canceled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    (event.flags and MotionEvent.FLAG_CANCELED) != 0
                if (eraseWithTool && !canceled) onEraserLifted()
            }
            Mode.LASSO -> endLasso()
            Mode.MOVE, Mode.SCALE, Mode.ROTATE -> endTransform(commit = true)
            Mode.PAN -> velocityTracker?.let {
                it.addMovement(event)
                it.computeCurrentVelocity(1000)
                val vy = it.getYVelocity(activePointerId)
                if (pull > 0f) {
                    // A quick flick at the end is just scrolling; only a pull that is let go counts.
                    endPull(release = vy > -FLICK_VELOCITY_DP * density)
                } else if (event.findPointerIndex(activePointerId) >= 0) {
                    fling(it.getXVelocity(activePointerId), vy)
                }
            } ?: endPull(release = true)
            Mode.ZOOM -> endPull(release = true)
            Mode.SHAPE -> endShape(commit = true)
            Mode.TEXT_TAP, Mode.TEXT_DRAG -> endTextTap()
            Mode.TEXT_HANDLE -> { mode = Mode.IDLE; onTextSelectionChanged(); redraw() }
            Mode.LASER -> laserLayer.up(event.eventTime)
            Mode.TABLE -> endTable(commit = true)
            Mode.LINE -> endLine(commit = !(Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && (event.flags and MotionEvent.FLAG_CANCELED) != 0))
            Mode.SPACE -> endSpace(commit = true)
            Mode.IDLE, Mode.BLOCKED -> Unit
        }
        endRulerSnap()
        resetPointer()
    }

    private fun abortCurrent(event: MotionEvent) {
        when (mode) {
            Mode.DRAW -> activeStrokeId?.let {
                inProgressLayer.cancelStroke(it, event)
                strokeRegions.remove(it)
                strokeBrushes.remove(it)
            }
            Mode.ERASE -> endErase() // keep what was erased; it's in undo history
            Mode.LASSO -> cancelLasso()
            Mode.MOVE, Mode.SCALE, Mode.ROTATE -> endTransform(commit = false)
            Mode.SHAPE -> endShape(commit = false)
            Mode.TEXT_HANDLE -> { mode = Mode.IDLE; onTextSelectionChanged() }
            Mode.LASER -> laserLayer.up(event.eventTime)
            Mode.TABLE -> endTable(commit = false)
            Mode.LINE -> endLine(commit = false)
            Mode.SPACE -> endSpace(commit = false)
            else -> Unit
        }
        endRulerSnap()
        resetPointer()
    }

    private fun resetPointer() {
        removeCallbacks(holdStill)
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
    /** Same for objects, by id. */
    private val hiddenElements = mutableSetOf<String>()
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

    /** Subclasses skip these while drawing; the selection overlay draws them instead. */
    protected fun isHidden(stroke: Stroke) = hidden.isNotEmpty() && stroke in hidden
    protected fun isHidden(element: Element) = hiddenElements.isNotEmpty() && element.id in hiddenElements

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
        hidden.clear()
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
                region.elements.forEach { if (RectF.intersects(ElementGeometry.bounds(it, region.originX, region.originY, r), area)) elements += Triple(it, region.originX, region.originY) }
                region.strokes.forEach { if (SelectionMath.bounds(it, region.originX, region.originY, r) && RectF.intersects(r, area)) strokes += Triple(it, region.originX, region.originY) }
            }
            return SendJob(key, area.top - originY, area.width(), area.height(), imageJob(area, strokes, elements, includeBackground = true), emptyList(), emptyList())
        }
        val (strokes, elements) = copiedSelection()
        return SendJob(key, base.top - originY, base.width(), base.height(), null, strokes, elements)
    }

    private fun setSelection(items: List<Selected>) {
        selection = items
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

        if (selection.isNotEmpty()) {
            val handle = hitHandle(x, y)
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

    private enum class Handle { MOVE, ROTATE, TOP_LEFT, TOP_RIGHT, BOTTOM_RIGHT, BOTTOM_LEFT }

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

    private fun beginTransform(handle: Handle) {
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
            Handle.MOVE -> Unit
        }
        startDistance = hypot(gestureStartX - anchorX, gestureStartY - anchorY).coerceAtLeast(0.01f)
        hidden.clear()
        hiddenElements.clear()
        selection.forEach { item ->
            item.stroke?.let { hidden += it }
            item.element?.let { hiddenElements += it.id }
        }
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
            Mode.MOVE -> live.setTranslate(x - gestureStartX, y - gestureStartY)
            Mode.SCALE -> {
                liveSizeScale = (hypot(x - anchorX, y - anchorY) / startDistance).coerceIn(0.1f, 10f)
                live.setScale(liveSizeScale, liveSizeScale, anchorX, anchorY)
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
        hidden.clear()
        hiddenElements.clear()
        if (apply) applyTransform(Matrix(live), liveSizeScale) else redraw()
        live.reset()
        onSelectionChanged()
    }

    // Rotation from the selection bar's slider: a live preview, applied when the slider closes.
    private var sliderRotating = false

    /** Starts rotating the selection with the slider (nothing changes until [endRotatePreview]). */
    fun beginRotatePreview() {
        if (selection.isEmpty() || sliderRotating) return
        sliderRotating = true
        live.reset()
        liveAngle = 0f
        anchorX = selectionBounds.centerX()
        anchorY = selectionBounds.centerY()
        hidden.clear()
        hiddenElements.clear()
        selection.forEach { item ->
            item.stroke?.let { hidden += it }
            item.element?.let { hiddenElements += it.id }
        }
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
        hidden.clear()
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
        hidden.clear()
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
        hidden.clear()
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
        for (item in selection) {
            val from = region(item.key, create = false) ?: continue
            if (!itemBounds(item, r)) continue
            center[0] = r.centerX() + DUPLICATE_OFFSET_PT; center[1] = r.centerY() + DUPLICATE_OFFSET_PT
            val to = regionForNewStroke(center[0], center[1]) ?: from
            item.stroke?.let { s ->
                val copy = SelectionMath.transformed(s, from.originX, from.originY, shift, 1f, to.originX, to.originY) ?: return@let
                to.strokes.add(copy)
                changes.add(to.key, copy)
                copies += Selected(to.key, stroke = copy)
            }
            item.element?.let { e ->
                val copy = ElementGeometry.transformed(e, from.originX, from.originY, shift, to.originX, to.originY).withNewId()
                to.elements.add(copy)
                changes.addElement(to.key, copy)
                copies += Selected(to.key, element = copy)
            }
        }
        changes.commit()
        setSelection(copies)
    }

    /** Rotates the selection by [degrees] about its centre (positive = clockwise). */
    fun rotateSelection(degrees: Float) {
        if (selection.isEmpty() || degrees % 360f == 0f) return
        applyTransform(Matrix().apply { setRotate(degrees, selectionBounds.centerX(), selectionBounds.centerY()) }, 1f)
    }

    /**
     * Moves/resizes/rotates the selection for real. Strokes are rebuilt from their pen samples,
     * objects get a new box; each item moves to whichever region (page or tile) it now sits in.
     * One undo step.
     */
    private fun applyTransform(transform: Matrix, sizeScale: Float) = applyTransforms(sizeScale) { transform }

    /** [applyTransform] with its own transform for each selected item (by index; null = it stays). */
    private fun applyTransforms(sizeScale: Float = 1f, transformOf: (Int) -> Matrix?) {
        val changes = ChangeSet()
        val result = ArrayList<Selected>(selection.size)
        val r = RectF()
        val center = FloatArray(2)
        for ((index, item) in selection.withIndex()) {
            val from = region(item.key, create = false) ?: continue
            if (!itemBounds(item, r)) continue
            val transform = transformOf(index)
            if (transform == null) { result += item; continue }
            center[0] = r.centerX(); center[1] = r.centerY()
            transform.mapPoints(center)
            val to = regionForNewStroke(center[0], center[1]) ?: from
            val stroke = item.stroke
            val element = item.element
            if (stroke != null) {
                val moved = SelectionMath.transformed(
                    stroke, from.originX, from.originY, transform, sizeScale, to.originX, to.originY,
                ) ?: continue
                from.strokes.remove(stroke)
                to.strokes.add(moved)
                changes.remove(from.key, stroke)
                changes.add(to.key, moved)
                result += Selected(to.key, stroke = moved)
            } else if (element != null) {
                val moved = ElementGeometry.transformed(element, from.originX, from.originY, transform, to.originX, to.originY)
                from.elements.remove(element)
                to.elements.add(moved)
                changes.removeElement(from.key, element)
                changes.addElement(to.key, moved)
                result += Selected(to.key, element = moved)
            }
        }
        changes.commit()
        setSelection(result)
    }

    /**
     * Changes the look of each selected item: [stroke] gives a stroke's new brush, [element] an
     * object's new version (return the same instance for "no change"). Items keep their place in
     * the drawing order. One undo step.
     */
    private fun restyle(stroke: (Brush) -> Brush, element: (Element) -> Element) {
        val changes = ChangeSet()
        val result = ArrayList<Selected>(selection.size)
        for (item in selection) {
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
                is TableElement -> e.copy(borderArgb = colorArgb)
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
                    is TableElement -> e.copy(borderWidth = pen)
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
    fun selectionOnlyImages() = selection.isNotEmpty() && selection.all { it.element is ImageElement }
    /** The first selected picture (for the sliders' starting values). */
    fun selectedImage(): ImageElement? = selection.firstNotNullOfOrNull { it.element as? ImageElement }

    /** Selected objects before a slider started: element id → (region key, element). */
    private var imagePreviewOriginals: Map<String, Pair<String, Element>>? = null

    /** Starts a live change of the selected objects (corner radius, opacity, outer border sliders). */
    fun beginImagePreview() {
        if (imagePreviewOriginals != null) return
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
            val updated = change(original).placed(e.cx, e.cy, e.width, e.height, e.rotation)
            val i = region.elements.indexOfFirst { it.id == e.id }
            if (i >= 0) region.elements[i] = updated
            Selected(item.key, element = updated)
        }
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
        if (commit) changes.commit() else redraw()
    }

    /** Cropping one picture: the full picture shows dimmed, with a frame the user drags. */
    private class CropSession(
        val key: String, val original: ImageElement,
        /** The whole, uncropped picture: size and centre (region coordinates). */
        val fullW: Float, val fullH: Float, val fullCx: Float, val fullCy: Float,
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
        endImagePreview(commit = true)
        val fullW = e.width / (e.cropRight - e.cropLeft)
        val fullH = e.height / (e.cropBottom - e.cropTop)
        // Where the whole picture's centre is: the crop's centre, shifted back (in the picture's rotated frame).
        val dx = ((e.cropLeft + e.cropRight) / 2 - 0.5f) * fullW
        val dy = ((e.cropTop + e.cropBottom) / 2 - 0.5f) * fullH
        val a = Math.toRadians(e.rotation.toDouble())
        val fullCx = e.cx - (dx * cos(a) - dy * sin(a)).toFloat()
        val fullCy = e.cy - (dx * sin(a) + dy * cos(a)).toFloat()
        crop = CropSession(item.key, e, fullW, fullH, fullCx, fullCy, e.cropLeft, e.cropTop, e.cropRight, e.cropBottom)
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
        if (commit && (c.l != e.cropLeft || c.t != e.cropTop || c.r != e.cropRight || c.b != e.cropBottom)) {
            val dx = ((c.l + c.r) / 2 - 0.5f) * c.fullW
            val dy = ((c.t + c.b) / 2 - 0.5f) * c.fullH
            val a = Math.toRadians(e.rotation.toDouble())
            val cropped = e.copy(
                cx = c.fullCx + (dx * cos(a) - dy * sin(a)).toFloat(),
                cy = c.fullCy + (dx * sin(a) + dy * cos(a)).toFloat(),
                width = (c.r - c.l) * c.fullW, height = (c.b - c.t) * c.fullH,
                cropLeft = c.l, cropTop = c.t, cropRight = c.r, cropBottom = c.b,
            )
            val region = region(c.key, create = false)
            val i = region?.elements?.indexOfFirst { it.id == e.id } ?: -1
            if (region != null && i >= 0) {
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
        stroke = { if (Brushes.isHighlighter(it.family)) it else it.copy(family = Brushes.penFamily(style, Brushes.followsPressure(it.family))) },
        element = { e -> if (e is ShapeElement) e.copy(lineStyle = style.name) else e },
    )

    fun deleteSelection() {
        if (selection.isEmpty()) return
        val changes = ChangeSet()
        for (item in selection) {
            val region = region(item.key, create = false) ?: continue
            item.stroke?.let { if (region.strokes.remove(it)) changes.remove(item.key, it) }
            item.element?.let { if (region.elements.remove(it)) changes.removeElement(item.key, it) }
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
        for (item in selection) {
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
        if (InkClipboard.isEmpty() || width == 0) return
        val place = Matrix().apply { setTranslate(cx - InkClipboard.width / 2, cy - InkClipboard.height / 2) }
        importClipboardAssets()
        val changes = ChangeSet()
        val pasted = ArrayList<Selected>()
        val r = RectF()
        val center = FloatArray(2)
        for (stroke in InkClipboard.strokes) {
            if (!SelectionMath.bounds(stroke, 0f, 0f, r)) continue
            center[0] = r.centerX(); center[1] = r.centerY()
            place.mapPoints(center)
            val to = regionForNewStroke(center[0], center[1]) ?: continue
            val placed = SelectionMath.transformed(stroke, 0f, 0f, place, 1f, to.originX, to.originY) ?: continue
            to.strokes.add(placed)
            changes.add(to.key, placed)
            pasted += Selected(to.key, stroke = placed)
        }
        for (element in InkClipboard.elements) {
            center[0] = element.cx; center[1] = element.cy
            place.mapPoints(center)
            val to = regionForNewStroke(center[0], center[1]) ?: continue
            // A pasted object is a new object: give it a new id.
            val placed = ElementGeometry.transformed(element, 0f, 0f, place, to.originX, to.originY).withNewId()
            to.elements.add(placed)
            changes.addElement(to.key, placed)
            pasted += Selected(to.key, element = placed)
        }
        changes.commit()
        setSelection(pasted)
    }

    /** Pictures copied from another notebook are copied into this notebook's assets folder. */
    private fun importClipboardAssets() {
        val target = assets?.dir ?: return
        val source = InkClipboard.assetDir ?: return
        if (source == target) return
        for (name in InkClipboard.elements.flatMap { it.assetFiles }.distinct()) {
            val dest = java.io.File(target, name)
            if (!dest.exists()) runCatching { java.io.File(source, name).copyTo(dest) }
        }
    }

    /**
     * Adds an object centred at a document point and selects it. One undo step.
     * [element]'s own cx/cy are ignored.
     */
    fun insertElement(element: Element, docX: Float, docY: Float) {
        val to = regionForNewStroke(docX, docY) ?: return
        val placed = element.placed(docX - to.originX, docY - to.originY, element.width, element.height, element.rotation)
        to.elements.add(placed)
        ChangeSet().apply { addElement(to.key, placed) }.commit()
        setSelection(listOf(Selected(to.key, element = placed)))
    }

    /** Middle of the free screen area, in document coordinates, and its size in points. */
    fun visibleCenterAndSize(): FloatArray = floatArrayOf(
        toDocX((width + padLeft - padRight) / 2f),
        toDocY((height + padTop - padBottom) / 2f),
        (width - padLeft - padRight) / scale,
        (height - padTop - padBottom) / scale,
    )

    /**
     * Snapshot of the selection as a picture, rendered later on a background thread with an
     * offscreen renderer. [includeBackground] adds the paper and its template under the ink.
     */
    fun selectionImageJob(includeBackground: Boolean): ((CanvasStrokeRenderer) -> Bitmap)? {
        if (selection.isEmpty()) return null
        val area = RectF(selectionBounds).apply { inset(-SHOT_PADDING, -SHOT_PADDING) }
        val strokes = selection.mapNotNull { item ->
            val s = item.stroke ?: return@mapNotNull null
            region(item.key, create = false)?.let { Triple(s, it.originX, it.originY) }
        }
        val elements = selection.mapNotNull { item ->
            val e = item.element ?: return@mapNotNull null
            region(item.key, create = false)?.let { Triple(e, it.originX, it.originY) }
        }
        return imageJob(area, strokes, elements, includeBackground)
    }

    /** A picture of [area] with these things on it (each with its region's origin). */
    private fun imageJob(
        area: RectF, strokes: List<Triple<Stroke, Float, Float>>, elements: List<Triple<Element, Float, Float>>, includeBackground: Boolean,
    ): (CanvasStrokeRenderer) -> Bitmap {
        val background = if (includeBackground) backgroundPainter(area) else null
        val dark = includeBackground && paperDarkAt(area.centerX(), area.centerY())
        val pictures = assets?.blocking
        return { renderer ->
            // Sharp but bounded: up to 4 px per point, longest side at most 2400 px.
            val pxPerPt = minOf(4f, 2400f / maxOf(area.width(), area.height())).coerceAtLeast(0.25f)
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
            for ((e, ox, oy) in elements) {
                canvas.setMatrix(Matrix(docToBitmap).apply { preTranslate(ox, oy) })
                ElementPainter.draw(canvas, e, pictures)
            }
            fun ink(highlighter: Boolean) {
                for ((stroke, ox, oy) in strokes) if (InkOrder.isHighlighter(stroke) == highlighter) {
                    val m = Matrix(docToBitmap).apply { preTranslate(ox, oy) }
                    canvas.setMatrix(m)
                    renderer.draw(canvas, stroke, m)
                }
            }
            canvas.setMatrix(docToBitmap)
            if (strokes.any { InkOrder.isHighlighter(it.first) }) InkOrder.highlights(canvas, dark) { ink(true) }
            ink(false)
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
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for (i in 0 until n) {
            minX = minOf(minX, lassoXs[i]); maxX = maxOf(maxX, lassoXs[i])
            minY = minOf(minY, lassoYs[i]); maxY = maxOf(maxY, lassoYs[i])
        }
        val picked = ArrayList<Selected>()
        val r = RectF()
        for (region in regionsIn(minX, minY, maxX, maxY)) {
            for (element in region.elements) {
                // An object is picked when its centre and at least 2 corners are inside the loop.
                val c = ElementGeometry.corners(element, region.originX, region.originY)
                var inside = 0
                for (i in 0..3) if (SelectionMath.inside(c[i * 2], c[i * 2 + 1], lassoXs, lassoYs, n)) inside++
                val centerInside = SelectionMath.inside(element.cx + region.originX, element.cy + region.originY, lassoXs, lassoYs, n)
                if (centerInside && inside >= 2) picked += Selected(region.key, element = element)
            }
            for (stroke in region.strokes) {
                if (!SelectionMath.bounds(stroke, region.originX, region.originY, r)) continue
                if (r.right < minX || r.left > maxX || r.bottom < minY || r.top > maxY) continue
                if (SelectionMath.strokeInside(stroke, region.originX, region.originY, lassoXs, lassoYs, n)) {
                    picked += Selected(region.key, stroke = stroke)
                }
            }
        }
        val loop = RectF(minX, minY, maxX, maxY)
        if (picked.isEmpty()) {
            // Nothing of the user's in it, but a part of a printed page: that can go to the notes.
            printedArea = printedPageAt(loop.centerX(), loop.centerY())?.takeIf { it.intersect(loop) && it.width() >= MIN_PRINTED && it.height() >= MIN_PRINTED }
            redraw()
            onSelectionChanged()
        } else {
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
            fun draw(pass: Int) { for ((index, item) in selection.withIndex()) {
                if (pass == 0 && item.element == null || pass > 0 && item.stroke?.let { InkOrder.isHighlighter(it) == (pass == 1) } != true) continue
                val region = region(item.key, create = false) ?: continue
                m.setTranslate(region.originX, region.originY)
                // Tidying: items that stay are drawn with the page as usual.
                if (tidy != null) m.postConcat(tidyMatrix(tidy.getOrNull(index) ?: continue, tidyStrength)) else m.postConcat(live)
                m.postConcat(docToScreen)
                val save = canvas.save()
                canvas.concat(m)
                val night = showsNight(region.originX + 1f, region.originY + 1f)
                if (pass == 0) item.element?.let { e ->
                    NightMode.drawElements(canvas, listOf(e), night, nightInvertsPictures) { ElementPainter.draw(canvas, it, assets) }
                }
                if (pass > 0) item.stroke?.let { if (tidy != null) tidyPreviewStroke(index, it) else it }?.let { renderer.draw(canvas, if (night) NightMode.ink(it) else it, m) }
                canvas.restoreToCount(save)
            } }
            draw(0)
            if (selection.any { it.stroke?.let(InkOrder::isHighlighter) == true }) {
                InkOrder.highlights(canvas, looksDark(selectionBounds.centerX(), selectionBounds.centerY())) { draw(1) }
            }
            draw(2)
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

        fun remove(key: String, stroke: Stroke) { removed.getOrPut(key) { mutableListOf() } += stroke }
        fun add(key: String, stroke: Stroke) { added.getOrPut(key) { mutableListOf() } += stroke }
        fun removeElement(key: String, e: Element) { removedElements.getOrPut(key) { mutableListOf() } += e }
        fun addElement(key: String, e: Element) { addedElements.getOrPut(key) { mutableListOf() } += e }

        /** Records the changes (with a change of the pages, if any) as one undo step. */
        fun commit(structure: StructureUndo? = null) {
            val keys = removed.keys + added.keys + removedElements.keys + addedElements.keys
            if (keys.isEmpty()) return
            record(structure = structure, changes = keys.map {
                RegionChange(
                    it, removed[it].orEmpty(), added[it].orEmpty(),
                    removedElements[it].orEmpty(), addedElements[it].orEmpty(),
                )
            })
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
        val items = selection.filter { item -> item.stroke?.let { !Brushes.isHighlighter(it.brush.family) } == true }
        val ink = selectedInk()
        if (items.isEmpty()) return
        val area = RectF()
        ink.forEach { s -> InkLines.boundsOf(s)?.let { if (area.isEmpty) area.set(it) else area.union(it) } }
        val lineHeights = InkLines.group(ink).map { it.box.height() }.sorted()
        val size = (lineHeights.getOrElse(lineHeights.size / 2) { 20f } * 0.7f).roundToInt().coerceIn(8, 48).toFloat()
        val blank = TextElement(newId(), 0f, 0f, 0f, 0f, 0f, text, size, items.first().stroke!!.brush.colorIntArgb)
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
        if (selection.isEmpty()) return null
        val ink = selection.mapNotNull { item -> item.stroke?.let { s -> region(item.key, create = false)?.let { PlacedStroke(s, it.originX, it.originY) } } }
        val area = RectF()
        ink.forEach { s -> InkLines.boundsOf(s)?.let { if (area.isEmpty) area.set(it) else area.union(it) } }
        if (area.isEmpty) area.set(selectionBounds)
        val lines = InkLines.group(ink.filter { !Brushes.isHighlighter(it.stroke.brush.family) }).map { it.box.height() }.sorted()
        val lineH = lines.getOrElse(lines.size / 2) { minOf(area.height(), 24f) }
        val markSize = (lineH * 0.62f).coerceIn(9f, 20f)
        val left = area.left - markSize * 1.6f
        val height = maxOf(area.height(), markSize)
        val docCx = (left + area.right) / 2
        val docCy = area.centerY()
        val to = regionForNewStroke(area.left, docCy) ?: region(selection.first().key, create = false) ?: return null
        val mark = io.github.parthkinkar.openink.model.TaskMarkElement(newId(), docCx - to.originX, docCy - to.originY, area.right - left, height, 0f, taskId, markSize)
        to.elements.add(mark)
        clearSelection()
        ChangeSet().apply { addElement(to.key, mark) }.commit()
        return to.key to mark.id
    }

    // ---- Links to other notes ---------------------------------------------------------------------

    /** What a link badge is put beside: an area in document coordinates and the badge's size. */
    class LinkAnchor(val area: RectF, val markSize: Float)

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
        return LinkAnchor(area, (lineH * 0.7f).coerceIn(LINK_MARK_MIN, LINK_MARK_MAX))
    }

    /** Puts a link badge at the right of [anchor] (kept on the page). One undo step. */
    fun addLinkMark(anchor: LinkAnchor, targetNotebookId: String, targetPageId: String?) {
        val area = anchor.area
        val to = regionForNewStroke(area.centerX(), area.centerY()) ?: return
        val size = anchor.markSize
        val limit = regionWidth(to.key)?.let { to.originX + it - 2f } ?: Float.MAX_VALUE
        val right = minOf(area.right + size * 1.35f, limit)
        val left = minOf(area.left, right - size)
        val height = maxOf(area.height(), size)
        val mark = io.github.parthkinkar.openink.model.LinkMarkElement(
            newId(), (left + right) / 2 - to.originX, area.centerY() - to.originY, right - left, height, 0f, targetNotebookId, targetPageId, size,
        )
        to.elements.add(mark)
        clearSelection()
        ChangeSet().apply { addElement(to.key, mark) }.commit()
    }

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

    /** The note that folds or opens with a tap at a screen point, with its region. */
    private fun stickyFoldAt(sx: Float, sy: Float, slopDp: Float): Pair<String, StickyElement>? {
        if (notesHidden) return null
        val x = toDocX(sx)
        val y = toDocY(sy)
        val slop = slopDp * density / scale
        for (region in regionsIn(x - slop, y - slop, x + slop, y + slop)) {
            for (e in region.elements.asReversed()) {
                if (e !is StickyElement || isHidden(e) || e.id == editingElementId) continue
                val lx = x - region.originX
                val ly = y - region.originY
                if (StickyFold.hits(e, lx, ly, slop)) return region.key to e
                // On an open note, away from its button: notes underneath can't be reached there.
                if (!e.folded && ElementGeometry.bounds(e, 0f, 0f, RectF()).contains(lx, ly)) return null
            }
        }
        return null
    }

    private var foldAnim: ValueAnimator? = null
    /** The note being folded or opened, and how open it looks now (0–1). */
    private var foldId: String? = null
    private var foldOpenness = 1f

    /** Folds an open note, or opens a folded one. One undo step. */
    fun toggleSticky(regionKey: String, note: StickyElement) {
        endStickyPeek()
        val new = if (note.folded) note.opened() else note.fold()
        replaceObject(regionKey, note, new)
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
        clearSelection()
        endStickyPeek()
        val changes = ChangeSet()
        for (key in allRegionKeys()) {
            val region = region(key, create = false) ?: continue
            for ((i, e) in region.elements.toList().withIndex()) {
                if (e !is StickyElement || e.folded == fold) continue
                val new = if (fold) e.fold() else e.opened()
                region.elements[i] = new
                changes.removeElement(key, e)
                changes.addElement(key, new)
            }
        }
        changes.commit()
    }

    /** A note on the page, already in the colours it's shown in. */
    private fun drawSticky(canvas: Canvas, e: StickyElement) {
        if (e.id == foldId) { StickyFold.drawBetween(canvas, e.opened(), foldOpenness); return }
        ElementPainter.draw(canvas, e, null)
        if (!e.folded) StickyFold.drawButton(canvas, e)
    }

    /** The folded note the pen hovers over, and whether it's shown yet (after a moment). */
    private var peek: Pair<String, StickyElement>? = null
    private var peekShown = false
    private val showPeek = Runnable { peekShown = true; redraw() }

    private fun watchStickyPeek(event: MotionEvent) {
        val at = if (event.actionMasked == MotionEvent.ACTION_HOVER_EXIT) null
        else stickyFoldAt(event.x, event.y, 3f)?.takeIf { it.second.folded && it.second.text.isNotBlank() }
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
        if (note !in region.elements) return
        val open = note.opened()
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
        ElementPainter.draw(canvas, shown, null)
        canvas.restore()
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

    private var linkDown: PlacedPdfLink? = null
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
                else pdfLinkAt(event.x, event.y, if (stylus) LINK_PEN_DP else LINK_FINGER_DP)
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
                onPdfLinkTap(hit.link)
                return true
            }
        }
        return false
    }

    /** The link under a hovering pen, and whether its outline is shown yet. */
    private var linkHover: PlacedPdfLink? = null
    private var linkHoverShown = false
    private val showLinkHover = Runnable { linkHoverShown = true; redraw() }

    private fun watchLinkHover(event: MotionEvent) {
        val at = if (event.actionMasked == MotionEvent.ACTION_HOVER_EXIT || !toolOpensLinks()) null else pdfLinkAt(event.x, event.y, LINK_PEN_DP)
        if (at?.link === linkHover?.link && at?.originY == linkHover?.originY) return
        endLinkHover()
        linkHover = at
        if (at != null) postDelayed(showLinkHover, LINK_HOVER_MS)
    }

    private fun endLinkHover() {
        removeCallbacks(showLinkHover)
        linkHover = null
        if (linkHoverShown) { linkHoverShown = false; redraw() }
    }

    private var placeFlash: RectF? = null
    private var placeFlashAlpha = 0f
    private var placeFlashAnim: ValueAnimator? = null

    /** Lights up an area (document coordinates) for a moment, to show where a link led. */
    fun flashPlace(area: RectF) {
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
        placeFlash?.takeIf { placeFlashAlpha > 0f }?.let { area ->
            docToScreen.mapRect(linkBox, area)
            linkPaint.style = Paint.Style.FILL
            linkPaint.color = LINK_COLOR
            linkPaint.alpha = (placeFlashAlpha * 70).roundToInt()
            canvas.drawRoundRect(linkBox, round, round, linkPaint)
        }
        val hover = linkHover?.takeIf { linkHoverShown } ?: return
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
        val name = pdfLinkName(hover.link) ?: return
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
    /** A link badge was tapped, at a screen point. */
    var onLinkMarkTap: (regionKey: String, mark: io.github.parthkinkar.openink.model.LinkMarkElement, x: Float, y: Float) -> Unit = { _, _, _, _ -> }
    private var markTap: (() -> Unit)? = null
    private var markDownX = 0f
    private var markDownY = 0f

    /** The tick under a screen point, with its region. */
    private fun taskMarkAt(sx: Float, sy: Float): Pair<String, io.github.parthkinkar.openink.model.TaskMarkElement>? {
        if (notesHidden) return null
        val x = toDocX(sx)
        val y = toDocY(sy)
        val slop = 10f * density / scale
        for (region in regionsIn(x - slop, y - slop, x + slop, y + slop)) {
            val hit = TaskMarks.hit(region.elements, x - region.originX, y - region.originY, slop) ?: continue
            if (!isHidden(hit)) return region.key to hit
        }
        return null
    }

    /** The link badge under a screen point, with its region. */
    private fun linkMarkAt(sx: Float, sy: Float): Pair<String, io.github.parthkinkar.openink.model.LinkMarkElement>? {
        if (notesHidden) return null
        val x = toDocX(sx)
        val y = toDocY(sy)
        val slop = 8f * density / scale
        for (region in regionsIn(x - slop, y - slop, x + slop, y + slop)) {
            val hit = LinkMarks.hit(region.elements, x - region.originX, y - region.originY, slop) ?: continue
            if (!isHidden(hit)) return region.key to hit
        }
        return null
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
            for (e in region.elements.asReversed()) {
                if (e !is TextElement || isHidden(e) || e.id == editingElementId) continue
                if (e.text.indexOf(io.github.parthkinkar.openink.tasks.Checklist.OPEN) < 0 && e.text.indexOf(io.github.parthkinkar.openink.tasks.Checklist.DONE) < 0) continue
                ElementGeometry.bounds(e, 0f, 0f, box)
                if (!box.contains(lx, ly)) continue
                // The point in the box's own (unrotated) coordinates, from its text's top-left.
                val a = Math.toRadians(-e.rotation.toDouble())
                val dx = lx - e.cx
                val dy = ly - e.cy
                val tx = (dx * kotlin.math.cos(a) - dy * kotlin.math.sin(a)).toFloat() + e.width / 2 - TextMeasure.PAD
                val ty = (dx * kotlin.math.sin(a) + dy * kotlin.math.cos(a)).toFloat() + e.height / 2 - TextMeasure.PAD
                val layout = TextMeasure.layout(e, e.width)
                if (ty < 0 || ty > layout.height) continue
                val line = layout.getLineForVertical(ty.toInt())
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
                if (!stylus && (stylusOnly || viewOnly)) return false // fingers scroll: taps come through watchLongPress
                if (!viewOnly && tool == Tool.LASSO) return false
                // The eraser rubs a link badge out instead of opening it.
                val erases = !viewOnly && (tool == Tool.ERASER || event.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER ||
                    (stylus && (event.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0))
                val sticky = if (erases) null else stickyFoldAt(event.x, event.y, if (stylus) 3f else 8f)
                if (!viewOnly && tool == Tool.TEXT && sticky == null) return false
                val mark = taskMarkAt(event.x, event.y)
                val link = if (mark == null && !erases) linkMarkAt(event.x, event.y) else null
                val (tapX, tapY) = event.x to event.y
                markTap = when {
                    mark != null -> ({ onTaskMarkTap(mark.first, mark.second) })
                    link != null -> ({ onLinkMarkTap(link.first, link.second, tapX, tapY) })
                    sticky != null -> ({ toggleSticky(sticky.first, sticky.second) })
                    !viewOnly -> checklistAt(event.x, event.y)?.let { (key, box, start) -> { flipChecklist(key, box, start) } }
                    else -> null
                } ?: return false
                markDownX = event.x; markDownY = event.y
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (markTap == null) return markGone
                if (hypot(event.x - markDownX, event.y - markDownY) > ViewConfiguration.get(context).scaledTouchSlop * 2) markTap = null.also { markGone = true }
                return true
            }
            MotionEvent.ACTION_UP -> {
                val hit = markTap
                markTap = null
                if (markGone) { markGone = false; return true }
                if (hit == null) return false
                hit()
                return true
            }
            MotionEvent.ACTION_CANCEL -> { val was = markTap != null || markGone; markTap = null; markGone = false; return was }
            else -> return markTap != null || markGone
        }
    }
    /** The pen moved off a tick it started on: the rest of that touch does nothing. */
    private var markGone = false

    /** Selects one object (the tool must be the lasso). */
    fun selectObject(regionKey: String, element: Element) {
        val region = region(regionKey, create = false) ?: return
        val e = region.elements.firstOrNull { it.id == element.id } ?: return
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
        if (tool == Tool.TABLE && !viewOnly && tableCellAtScreen(longPressX, longPressY) != null) {
            val (r, c) = tableCellAtScreen(longPressX, longPressY)!!
            endPull(release = false)
            val pointer = activePointerId
            resetPointer()
            activePointerId = pointer
            mode = Mode.TABLE
            tableAction = TableAction.CELLS
            tableCells = CellRange(r, c, r, c)
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            onTableSelectionChanged()
            redraw()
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
            MotionEvent.ACTION_DOWN -> { removeCallbacks(longPress); fingerDownX = event.x; fingerDownY = event.y }
            MotionEvent.ACTION_MOVE -> if (!longPressMoved &&
                hypot(event.x - longPressX, event.y - longPressY) > ViewConfiguration.get(context).scaledTouchSlop
            ) {
                longPressMoved = true
                removeCallbacks(longPress)
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                val quick = event.eventTime - event.downTime < ViewConfiguration.getLongPressTimeout()
                if (mode == Mode.PAN && quick && !longPressMoved && hypot(event.x - longPressX, event.y - longPressY) <= ViewConfiguration.get(context).scaledTouchSlop) {
                    clearTextSelection()
                }
                // A still finger tap on a folded note, or on an open note's fold button.
                if (mode == Mode.PAN && quick && hypot(event.x - fingerDownX, event.y - fingerDownY) <= ViewConfiguration.get(context).scaledTouchSlop) {
                    stickyFoldAt(event.x, event.y, 8f)?.let { (key, note) -> toggleSticky(key, note); return }
                }
                // A finger tap with the table tool (fingers scroll): pick a table, or type in a cell of the picked one.
                if (mode == Mode.PAN && quick && tool == Tool.TABLE && !viewOnly &&
                    hypot(event.x - fingerDownX, event.y - fingerDownY) <= ViewConfiguration.get(context).scaledTouchSlop
                ) {
                    tableFingerTap(event.x, event.y)
                } else if (mode == Mode.PAN && quick && hypot(event.x - fingerDownX, event.y - fingerDownY) <= ViewConfiguration.get(context).scaledTouchSlop) {
                    // A still finger tap on a to-do tick toggles it.
                    taskMarkAt(event.x, event.y)?.let { (key, mark) -> onTaskMarkTap(key, mark); return }
                    linkMarkAt(event.x, event.y)?.let { (key, mark) -> onLinkMarkTap(key, mark, event.x, event.y); return }
                    if (!viewOnly) checklistAt(event.x, event.y)?.let { (key, box, start) -> flipChecklist(key, box, start); return }
                    if (tapPlayed(event.x, event.y, PLAYED_FINGER_DP)) return
                    pdfLinkAt(event.x, event.y, LINK_FINGER_DP)?.let { onPdfLinkTap(it.link) }
                }
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> removeCallbacks(longPress)
        }
    }

    override fun dispatchHoverEvent(event: MotionEvent): Boolean {
        if (isStylus(event.getToolType(0))) {
            lastStylusTime = event.eventTime
            onPenSeen()
            removeCallbacks(longPress)
            watchStickyPeek(event)
            watchLinkHover(event)
            // The laser's dot follows a hovering pen too, so it can point without touching.
            if (tool == Tool.LASER && !viewOnly) when (event.actionMasked) {
                MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> laserLayer.hover(toDocX(event.x), toDocY(event.y))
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

    /** Draws highlighter ink over the selected words. One undo step. */
    fun highlightSelectedText(colorArgb: Int) {
        val s = textSelection ?: return
        val (ox, oy) = searchOrigin(s.block.regionKey) ?: return
        val changes = ChangeSet()
        for (box in s.block.lineBoxes(s.from, s.to)) {
            val height = box.height().coerceIn(2f, 120f)
            val to = regionForNewStroke(box.centerX() + ox, box.centerY() + oy) ?: continue
            val y = box.centerY() + oy - to.originY
            val inset = minOf(height * 0.2f, box.width() / 4)
            val batch = MutableStrokeInputBatch()
            batch.add(StrokeInput.create(x = box.left + ox - to.originX + inset, y = y, elapsedTimeMillis = 0L, toolType = InputToolType.MOUSE))
            batch.add(StrokeInput.create(x = box.right + ox - to.originX - inset, y = y, elapsedTimeMillis = 50L, toolType = InputToolType.MOUSE))
            val stroke = Stroke(Brushes.create(Tool.HIGHLIGHTER, colorArgb, height * 0.9f), batch)
            InkMarks.set(stroke, recordClock?.invoke())
            to.strokes.add(stroke)
            changes.add(to.key, stroke)
        }
        clearTextSelection()
        changes.commit()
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
        onTextSelectionChanged()
        return true
    }

    private fun moveTextHandle(event: MotionEvent) {
        val s = textSelection ?: return
        val i = event.findPointerIndex(activePointerId)
        if (i < 0) return
        val (ox, oy) = searchOrigin(s.block.regionKey) ?: return
        // The finger is on the handle, below the line it points at.
        val word = s.block.nearest(toDocX(event.getX(i)) - ox, toDocY(event.getY(i) - 2.5f * TEXT_HANDLE_DP * density) - oy)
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
    fun setSearchHighlights(boxes: List<Pair<String, RectF>>, current: Int, scroll: Boolean) {
        searchBoxes = boxes
        searchCurrent = current
        if (scroll) post {
            val r = searchRect(searchCurrent) ?: return@post
            val onScreen = RectF(r).also { docToScreen.mapRect(it) }
            val free = RectF(chrome.left, chrome.top + 80 * density, width - chrome.right, height * 0.55f)
            if (!free.contains(onScreen)) {
                // A little above the middle, clear of the keyboard.
                centerOn(r.centerX(), r.centerY() + height * 0.12f / scale)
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

    private class Played(val key: String, val stroke: Stroke, val piece: InkPlayback.Piece)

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
        for (key in allRegionKeys()) for (s in region(key, create = false)?.strokes.orEmpty()) {
            val mark = InkMarks.of(s)?.takeIf { it.recording == playId } ?: continue
            val b = s.shape.computeBoundingBox() ?: continue
            list += Played(key, s, InkPlayback.Piece(mark.ms, b.xMin, b.yMin, b.xMax, b.yMax))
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
                val hit = Eraser.strokesTouched(mine, lx, ly, lx, ly, reach).minByOrNull { InkMarks.of(it)!!.ms } ?: continue
                val here = playedStrokes().filter { it.key == region.key }
                val i = here.indexOfFirst { it.stroke === hit }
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
    var shapeColorArgb = 0xFF1B1B1F.toInt()
    var shapeWidthPt = 2f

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

    private fun startShape(event: MotionEvent, index: Int, stylus: Boolean) {
        activePointerId = event.getPointerId(index)
        activeIsStylus = stylus
        shapeStartX = toDocX(event.getX(index)); shapeStartY = toDocY(event.getY(index))
        shapeEndX = shapeStartX; shapeEndY = shapeStartY
        mode = Mode.SHAPE
    }

    private fun moveShape(event: MotionEvent) {
        val i = event.findPointerIndex(activePointerId)
        if (i < 0) return
        shapeEndX = toDocX(event.getX(i)); shapeEndY = toDocY(event.getY(i))
        redraw()
    }

    /** The shape being dragged, in document coordinates; null while it's too small to count. */
    private fun draggedShape(): ShapeElement? {
        val dx = shapeEndX - shapeStartX
        val dy = shapeEndY - shapeStartY
        if (hypot(dx, dy) < MIN_SHAPE_PT) return null
        val cx = (shapeStartX + shapeEndX) / 2
        val cy = (shapeStartY + shapeEndY) / 2
        return when (shapeKind) {
            ShapeKind.LINE, ShapeKind.ARROW -> ShapeElement(
                newId(), cx, cy, hypot(dx, dy), maxOf(shapeWidthPt * 8, 12f),
                Math.toDegrees(atan2(dy, dx).toDouble()).toFloat(),
                shapeKind, shapeColorArgb, shapeWidthPt, null,
            )
            else -> ShapeElement(
                newId(), cx, cy, abs(dx).coerceAtLeast(1f), abs(dy).coerceAtLeast(1f), 0f,
                shapeKind, shapeColorArgb, shapeWidthPt, null,
            )
        }
    }

    private fun endShape(commit: Boolean) {
        val shape = if (commit) draggedShape() else null
        mode = Mode.IDLE
        if (shape != null) addElement(shape) else redraw()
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
        if (mode != Mode.SHAPE) return
        val shape = draggedShape() ?: return
        val save = canvas.save()
        canvas.concat(docToScreen)
        NightMode.drawElements(canvas, listOf(shape), showsNight(shape.cx, shape.cy), nightInvertsPictures) { ElementPainter.draw(canvas, it, null) }
        canvas.restoreToCount(save)
    }

    /** Adds an object given in document coordinates to the region under its centre. One undo step. */
    fun addObject(docElement: Element) {
        val to = regionForNewStroke(docElement.cx, docElement.cy) ?: return
        val placed = docElement.placed(docElement.cx - to.originX, docElement.cy - to.originY, docElement.width, docElement.height, docElement.rotation)
        to.elements.add(placed)
        ChangeSet().apply { addElement(to.key, placed) }.commit()
    }

    private fun addElement(docElement: Element) = addObject(docElement)

    /** Replaces object [old] in region [regionKey] with [new] (region coordinates), or removes it if [new] is null. One undo step. */
    fun replaceObject(regionKey: String, old: Element, new: Element?) {
        val region = region(regionKey, create = false) ?: return
        val index = region.elements.indexOfFirst { it.id == old.id }
        if (index < 0) return
        clearSelection()
        val changes = ChangeSet()
        changes.removeElement(regionKey, region.elements[index])
        if (new == null) region.elements.removeAt(index) else {
            region.elements[index] = new
            changes.addElement(regionKey, new)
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
    var onStickyBox: (docLeft: Float, docTop: Float, docWidth: Float?, docHeight: Float?, existing: StickyElement?, regionKey: String?) -> Unit =
        { _, _, _, _, _, _ -> }

    private fun endStickyTap() {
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
            for (e in region.elements.asReversed()) {
                if (e !is T) continue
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

    // ---- Undo / redo -------------------------------------------------------------------------

    /**
     * An undoable change to the notebook's structure rather than to ink (adding a page, applying a
     * page template, moving or deleting a page).
     */
    protected interface StructureUndo {
        fun undo()
        fun redo()
    }

    /** One undoable action; may touch several regions (e.g. an eraser swipe across two pages). */
    private class Edit(val changes: List<RegionChange>, val structure: StructureUndo? = null)

    private val undoStack = ArrayDeque<Edit>()
    private val redoStack = ArrayDeque<Edit>()

    protected fun record(changes: List<RegionChange>, structure: StructureUndo? = null) {
        undoStack.addLast(Edit(changes, structure))
        if (undoStack.size > MAX_UNDO) undoStack.removeFirst()
        redoStack.clear()
        notifyHistory()
    }

    /** Records a structural change as one undo step. */
    protected fun recordStructure(change: StructureUndo) {
        undoStack.addLast(Edit(emptyList(), change))
        if (undoStack.size > MAX_UNDO) undoStack.removeFirst()
        redoStack.clear()
        notifyHistory()
    }

    protected fun clearHistory() {
        undoStack.clear()
        redoStack.clear()
        notifyHistory()
    }

    fun undo() = step(undoStack, redoStack, reverse = true)

    fun redo() = step(redoStack, undoStack, reverse = false)

    private fun step(from: ArrayDeque<Edit>, to: ArrayDeque<Edit>, reverse: Boolean) {
        clearSelection() // first: a slider still open adds its change as a step of its own
        val edit = from.removeLastOrNull() ?: return
        if (edit.structure != null) beforePagesStep()
        edit.structure?.let { if (reverse) it.undo() else it.redo() }
        for (change in edit.changes) {
            val region = region(change.key, create = true) ?: continue
            val (remove, add) = if (reverse) change.added to change.removed else change.removed to change.added
            region.strokes.removeAll(remove.toSet())
            region.strokes.addAll(add)
            val (removeE, addE) = if (reverse) change.addedElements to change.removedElements else change.removedElements to change.addedElements
            region.elements.removeAll(removeE.toSet())
            region.elements.addAll(addE)
            markModified(change.key)
        }
        to.addLast(edit)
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
    protected fun makeSent(note: SentNote, fit: SentFit, left: Float, top: Float, badgeX: Float, paperArgb: Int, target: PageSource, targetY: Float?): Pair<List<Element>, List<Stroke>> {
        val elements = ArrayList<Element>()
        val strokes = ArrayList<Stroke>()
        val cx = left + fit.width / 2
        val cy = top + fit.height / 2
        when (note) {
            is SentNote.Text -> elements += TextElement(newId(), cx, cy, fit.width, fit.height, 0f, note.text, SentNote.FONT * fit.scale, textColorOn(paperArgb))
            is SentNote.Picture -> elements += io.github.parthkinkar.openink.model.ImageElement(newId(), cx, cy, fit.width, fit.height, 0f, note.asset)
            is SentNote.Ink -> {
                val m = Matrix().apply { setScale(fit.scale, fit.scale); postTranslate(left, top) }
                note.elements.mapTo(elements) { ElementGeometry.transformed(it, 0f, 0f, m, 0f, 0f).withNewId() }
                note.strokes.mapNotNullTo(strokes) { SelectionMath.transformed(it, 0f, 0f, m, fit.scale, 0f, 0f) }
            }
        }
        val size = SentNote.BADGE
        elements += io.github.parthkinkar.openink.model.LinkMarkElement(newId(), badgeX, top + size / 2, size, size, 0f, target.notebookId, target.pageId.ifEmpty { null }, size, targetY)
        return elements to strokes
    }

    private fun notifyHistory() = onHistoryChanged(undoStack.isNotEmpty(), redoStack.isNotEmpty())

    /** Copy of an element with a fresh id (pasting creates new objects). */
    protected fun Element.withNewId(): Element = when (this) {
        is io.github.parthkinkar.openink.model.ImageElement -> copy(id = newId())
        is TextElement -> copy(id = newId())
        is ShapeElement -> copy(id = newId())
        is StickyElement -> copy(id = newId())
        is TableElement -> copy(id = newId())
        is io.github.parthkinkar.openink.model.PdfPageElement -> copy(id = newId())
        // A pasted tick still belongs to the same task (both copies show its state).
        is io.github.parthkinkar.openink.model.TaskMarkElement -> copy(id = newId())
        is io.github.parthkinkar.openink.model.LinkMarkElement -> copy(id = newId())
    }

    private companion object {
        /** How long a new size must last before the live ink layer follows. */
        const val INK_SETTLE_MS = 300L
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
        const val SCRIBBLE_MIN_LENGTH_DP = 12f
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
        /** The pen was over the page this recently: it still is. */
        const val PEN_HOVER_MS = 200L
        /** Broader touches than this aren't a tapping fingertip (about 11 mm). */
        const val TAP_FINGER_DP = 70f
        const val PAGE_SIDE_MARGIN_DP = 20f
        /** A shape drag shorter than this (points) is ignored, so a stray tap draws nothing. */
        const val MIN_SHAPE_PT = 4f
        /** Picture border widths for the selection bar's five thickness choices, points. */
        val IMAGE_BORDER_WIDTHS = floatArrayOf(1f, 2f, 4f, 6f, 10f)
        /** Smallest crop, as a fraction of the picture. */
        const val MIN_CROP = 0.05f
        /** How far a duplicate lands from the original (down and right), points. */
        const val DUPLICATE_OFFSET_PT = 20f
        /** Pulling past the end moves the pull meter at half the finger's speed. */
        const val PULL_RESISTANCE = 0.5f
        /** Releasing a pull faster than this (dp/s, upwards) doesn't add a page. */
        const val FLICK_VELOCITY_DP = 1500f
        const val MAX_UNDO = 200
        /** Hold to straighten: how long, how still, the shortest line, and when it snaps level or upright. */
        const val HOLD_MS = 500L
        const val HOLD_SLOP_DP = 4f
        const val HOLD_MIN_LENGTH_DP = 40f
        const val HOLD_SNAP_DEGREES = 3f
        /** Straight lines: a point every so many points; shorter than this on screen is only a tap. */
        const val LINE_STEP_PT = 4f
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
