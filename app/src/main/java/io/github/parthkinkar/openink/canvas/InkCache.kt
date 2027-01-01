package io.github.parthkinkar.openink.canvas

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderNode
import android.os.Build
import android.os.SystemClock
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.Stroke
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Finished ink, recorded once and replayed, so a new stroke doesn't cost more the fuller the page
 * is. The strokes of a region are recorded in groups of [GROUP] into a [RenderNode] (Android's
 * recording of drawing commands); after a stroke only the last group is recorded again.
 *
 * While the page stands still, a region with much ink is also kept as a picture in graphics memory
 * (a compositing layer): the graphics chip then only redraws the part around the last group.
 *
 * With very much ink ([TILES_FROM]) it is kept as [InkTiles] instead, also while moving and zooming.
 *
 * It checks itself: a recording is used only while it holds exactly the strokes asked for, at the
 * same zoom. So nothing needs to tell it about edits, undo or colour changes. Main thread only.
 */
class InkCache(private val renderer: CanvasStrokeRenderer, onReady: () -> Unit) {

    private class Group {
        val node = RenderNode("ink")
        var strokes: List<Stroke> = emptyList()
        var scale = 0f
        var empty = true
        /** Where the ink is, in pixels from the region's origin. */
        val area = Rect()
    }

    private class Region {
        val groups = ArrayList<Group>()
        /** The picture: in screen pixels, so it's as sharp as drawing the ink itself. */
        val picture = RenderNode("ink picture").apply { setUseCompositingLayer(true, null) }
        val area = Rect()
        var shown: List<Group> = emptyList()
        var x = 0f
        var y = 0f
        var scale = 0f
        /** Used instead of all the above while there's very much ink. */
        var tiles: InkTiles? = null
        var strokes = 0
        /** How many strokes the region had (highlighter included) when it was prepared; see [prepare]. */
        var prepared = -1
    }

    /** Draws ink on helper threads before it comes into view, where drawing it is what takes the time; then calls [onReady] (on any thread). */
    private val helpers = if (Brushes.inkAsPaths) InkWork(onReady) else null
    private val frame = InkTiles.Frame()
    private var asked = false
    private var zoomedAt = 0L
    /** The ones used longest ago first. */
    private val regions = LinkedHashMap<String, Region>(32, 0.75f, true)
    private val used = HashSet<String>()
    private val box = RectF()
    private val bounds = RectF()
    private val scaling = Matrix()
    private var lastScale = 0f
    private var steady = false
    private var lastX = 0f
    private var lastY = 0f
    private var still = false
    private val inverse = Matrix()
    private val values = FloatArray(9)
    private val clip = Rect()
    private val area = Rect()

    /** Before drawing a frame at [scale], the document's origin at [x], [y] on screen. While the zoom changes, recordings would be for nothing. */
    fun begin(scale: Float, x: Float, y: Float) {
        (renderer as? ForgettingRenderer)?.frame()
        steady = scale == lastScale
        val now = SystemClock.uptimeMillis()
        if (!steady && lastScale != 0f) zoomedAt = now
        frame.start(settled = now - zoomedAt >= REST_MS)
        still = steady && x == lastX && y == lastY
        lastX = x
        lastY = y
        lastScale = scale
        used.clear()
    }

    /**
     * After a frame: forgets regions that are no longer on screen, once there are many. Returns after
     * how many milliseconds to draw again (some pictures aren't made or sharp yet), or null.
     */
    fun end(): Long? {
        if (regions.size > KEEP) regions.keys.retainAll(used)
        // Very full pages take tens of megabytes each: those scrolled past are forgotten sooner.
        val past = regions.filter { (key, r) -> r.tiles != null && key !in used }
        if (past.isNotEmpty()) past.keys.take(tooMany(past.values.map { it.strokes }, KEEP_STROKES)).forEach(regions::remove)
        for ((key, r) in regions) if (key !in used) r.tiles?.rest()
        helpers?.let {
            val wanted = frame.wanted.entries.sortedBy { e -> e.value }.map { e -> e.key }
            if (asked || wanted.isNotEmpty()) it.want(wanted)
            asked = wanted.isNotEmpty()
        }
        return if (frame.more) 0 else if (frame.stretched) REST_MS else null
    }

    fun clear() = regions.clear()

    /**
     * For a region with [total] strokes that isn't on screen but near: prepares its ink. [view] is
     * the part of the document on screen, in the region's points. [ink] gives its highlighter and pen ink, in order; it's only asked
     * when the number of strokes changed.
     */
    fun prepare(key: String, total: Int, view: RectF, ink: () -> Pair<List<Stroke>, List<Stroke>>) {
        if (helpers == null || total < TILES_FROM) return
        val marks = "h|$key"
        if (regions[key]?.prepared != total || regions[key]?.tiles == null) {
            val (highlighter, pen) = ink()
            for ((k, strokes) in listOf(marks to highlighter, key to pen)) {
                val region = regions.getOrPut(k) { Region() }
                region.prepared = total
                region.strokes = strokes.size
                (region.tiles ?: newTiles(k).also { region.tiles = it }).take(strokes)
            }
        }
        for (k in listOf(marks, key)) {
            used += k
            regions[k]?.tiles?.prepare(view, lastScale, frame)
        }
    }

    private fun newTiles(key: String) = InkTiles(renderer, ahead = helpers != null, marks = key.startsWith("h|"))

    /**
     * Draws [strokes] in order on [canvas], which is in the region's coordinates at [scale] pixels
     * per point; [toScreen] is its whole transform. [key] names the region (and kind of ink).
     * [total] = how many strokes are drawn with these, in all regions.
     */
    fun draw(
        canvas: Canvas, key: String, strokes: List<Stroke>, scale: Float, toScreen: Matrix,
        total: Int = strokes.size,
        /** True only for a projection snapshot never changed after construction. */
        immutableInput: Boolean = false,
    ) {
        if (strokes.isEmpty()) return
        if (total >= TILES_FROM && canvas.isHardwareAccelerated) {
            used += key
            val region = regions.getOrPut(key) { Region() }
            region.strokes = strokes.size
            val shown = region.groups.isNotEmpty()
            region.groups.clear()
            region.shown = emptyList()
            region.picture.discardDisplayList()
            (region.tiles ?: newTiles(key).also { region.tiles = it }).draw(canvas, strokes, scale, toScreen, frame, immutableInput, shown)
            return
        }
        regions[key]?.tiles = null
        if (!steady || !canvas.isHardwareAccelerated) {
            for (s in strokes) if (!offScreen(canvas, s)) renderer.draw(canvas, s, toScreen)
            return
        }
        used += key
        val region = regions.getOrPut(key) { Region() }
        val groups = region.groups
        val count = groupCount(strokes.size)
        while (groups.size > count) groups.removeAt(groups.lastIndex)
        while (groups.size < count) groups += Group()
        for ((i, group) in groups.withIndex()) {
            val from = i * GROUP
            val to = minOf(from + GROUP, strokes.size)
            if (group.scale != scale || !holds(group.strokes, strokes, from, to) || !(group.empty || group.node.hasDisplayList())) {
                record(group, strokes.subList(from, to).toList(), scale)
            }
        }
        val save = canvas.save()
        if (still && strokes.size > PICTURE_FROM && toScreen.invert(inverse) && preparePicture(canvas, region, scale, toScreen)) {
            canvas.concat(inverse) // the picture is in screen pixels
            canvas.drawRenderNode(region.picture)
        } else {
            canvas.scale(1f / scale, 1f / scale) // recordings are in pixels
            for (group in groups) if (!group.empty) canvas.drawRenderNode(group.node)
        }
        canvas.restoreToCount(save)
    }

    /** Brings the picture of [region] up to date; false when none of its ink is on screen. */
    private fun preparePicture(canvas: Canvas, region: Region, scale: Float, toScreen: Matrix): Boolean {
        toScreen.getValues(values)
        val x = values[Matrix.MTRANS_X]
        val y = values[Matrix.MTRANS_Y]
        val shown = region.groups.filter { !it.empty }
        area.setEmpty()
        for (g in shown) area.union(g.area)
        if (area.isEmpty) return false
        area.offset(floor(x).toInt(), floor(y).toInt())
        // In steps, so writing on doesn't need a new, larger picture for each stroke.
        area.set(Math.floorDiv(area.left, STEP) * STEP, Math.floorDiv(area.top, STEP) * STEP, (Math.floorDiv(area.right, STEP) + 1) * STEP, (Math.floorDiv(area.bottom, STEP) + 1) * STEP)
        if (!canvas.getClipBounds(clip)) return false
        box.set(clip)
        toScreen.mapRect(box)
        if (!area.intersect(floor(box.left).toInt() - 1, floor(box.top).toInt() - 1, ceil(box.right).toInt() + 1, ceil(box.bottom).toInt() + 1)) return false
        if (region.area == area && region.x == x && region.y == y && region.scale == scale && holds(region.shown, shown, 0, shown.size) && region.picture.hasDisplayList()) return true
        region.area.set(area)
        region.x = x
        region.y = y
        region.scale = scale
        region.shown = shown
        region.picture.setPosition(area)
        val c = region.picture.beginRecording(area.width(), area.height())
        try {
            c.translate(x - area.left, y - area.top)
            for (g in shown) c.drawRenderNode(g.node)
        } finally {
            region.picture.endRecording()
        }
        return true
    }

    /** Whether [stroke] lies wholly outside what [canvas] (in the stroke's coordinates) shows. */
    fun offScreen(canvas: Canvas, stroke: Stroke): Boolean {
        val b = stroke.shape.computeBoundingBox() ?: return true
        // The version without an edge type only exists from Android 11 on.
        @Suppress("DEPRECATION")
        return canvas.quickReject(b.xMin - 1f, b.yMin - 1f, b.xMax + 1f, b.yMax + 1f, Canvas.EdgeType.AA)
    }

    private fun record(group: Group, strokes: List<Stroke>, scale: Float) {
        group.strokes = strokes
        group.scale = scale
        bounds.setEmpty()
        for (s in strokes) {
            val b = s.shape.computeBoundingBox() ?: continue
            box.set(b.xMin, b.yMin, b.xMax, b.yMax)
            // Not RectF.union: it skips a dot or line without width or height.
            if (bounds.isEmpty) bounds.set(box.left, box.top, maxOf(box.right, box.left + 0.01f), maxOf(box.bottom, box.top + 0.01f))
            else bounds.set(minOf(bounds.left, box.left), minOf(bounds.top, box.top), maxOf(bounds.right, box.right), maxOf(bounds.bottom, box.bottom))
        }
        group.empty = bounds.isEmpty
        if (group.empty) return
        val left = floor(bounds.left * scale).toInt() - EDGE
        val top = floor(bounds.top * scale).toInt() - EDGE
        val right = ceil(bounds.right * scale).toInt() + EDGE
        val bottom = ceil(bounds.bottom * scale).toInt() + EDGE
        group.area.set(left, top, right, bottom)
        group.node.setPosition(group.area)
        val c = group.node.beginRecording(right - left, bottom - top)
        try {
            c.translate(-left.toFloat(), -top.toFloat())
            c.scale(scale, scale)
            scaling.setScale(scale, scale)
            for (s in strokes) renderer.draw(c, s, scaling)
        } finally {
            group.node.endRecording()
        }
    }

    companion object {
        /** Strokes per recording: at most this many are recorded again after a stroke. */
        const val GROUP = 32
        /** Room for the soft edge of the ink, in pixels. */
        private const val EDGE = 4
        private const val KEEP = 24
        /** How many strokes of very full regions stay ready after they left the screen. */
        private const val KEEP_STROKES = 30_000
        /** With fewer strokes a picture costs more than it saves. */
        private const val PICTURE_FROM = 48
        private const val STEP = 256
        /** From this many strokes on, drawing each of them again for every frame gets too slow. */
        const val TILES_FROM = 300
        /** How long the zoom must rest before stretched ink is made sharp. */
        private const val REST_MS = 120L

        /**
         * Not on Android 14: there a stroke's mesh may be freed about 5 s after it was last drawn
         * directly, even while a recording still uses it (see Ink's CanvasMeshRenderer). Fine
         * where ink is drawn as paths.
         */
        val supported by lazy { Build.VERSION.SDK_INT != Build.VERSION_CODES.UPSIDE_DOWN_CAKE || MeshCheck.broken }

        fun groupCount(strokes: Int) = (strokes + GROUP - 1) / GROUP

        /** How many of the first of [sizes] have to go so the rest is at most [room]. */
        fun tooMany(sizes: List<Int>, room: Int): Int {
            var left = room
            return sizes.indexOfLast { left -= it; left < 0 } + 1
        }

        /** Whether [recorded] is exactly the part [from] until [to] of [all] (the same objects). */
        fun <T> holds(recorded: List<T>, all: List<T>, from: Int, to: Int): Boolean {
            if (recorded.size != to - from) return false
            for (i in recorded.indices) if (recorded[i] !== all[from + i]) return false
            return true
        }
    }
}
