package io.github.parthkinkar.openink.canvas

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderNode
import android.os.SystemClock
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.Stroke
import java.util.IdentityHashMap
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The finished ink of one region with very much ink, as square pictures in graphics memory (tiles,
 * each a compositing layer). Scrolling only moves them, by whole pixels, and makes the next ones a
 * few at a time before they come into view. Zooming stretches them; once the zoom rests they are
 * made again, sharp. After an edit only the tiles it touches are made again. Main thread only.
 *
 * With [ahead], for devices that draw ink as paths, [InkWork] draws the tiles on helper threads, as
 * sharp as the screen, before they come into view. Scrolling then never waits for ink: a tile that
 * isn't there yet is filled from a small picture of the whole region ([small]) for a moment. Where
 * the ink just changed it is drawn at once, as without [ahead]. [marks]: this is highlighter ink.
 */
internal class InkTiles(private val renderer: CanvasStrokeRenderer, private val ahead: Boolean = false, private val marks: Boolean = false) {

    /** What the tiles of one frame share. */
    class Frame {
        /** The zoom hasn't changed for a moment: tiles are made at it. */
        var settled = true
        private var left = 0
        private var until = 0L
        /** Something isn't there yet: another frame is needed. */
        var more = false
        /** Tiles are stretched: look again once the zoom rests. */
        var stretched = false
        /** Pictures to draw on helper threads; the lowest number is the most urgent (0 = on screen, 1 = one screen away). */
        val wanted = IdentityHashMap<InkWork.Job, Float>()

        /** Pen ink first: highlighter ([marks]) without the words on it looks wrong. */
        fun want(job: InkWork.Job, urgency: Float, marks: Boolean) { wanted[job] = if (marks) urgency + 0.02f else urgency }

        fun start(settled: Boolean) {
            wanted.clear()
            this.settled = settled
            left = TILES_PER_FRAME
            until = System.nanoTime() + BUILD_NS
            more = false
            stretched = false
        }

        /** Whether this frame has time for one more tile that could also wait. */
        fun hasTime(): Boolean = left > 0 && System.nanoTime() < until && left-- > 0
    }

    private class Tile {
        val node = RenderNode("ink tile").apply { setUseCompositingLayer(true, null) }
        /** The part of its square with ink, in pixels from the region's origin. */
        val area = Rect()
        var made = false
        /** Its ink changed: it can't wait for a helper thread. */
        var now = false
        /** With [ahead]: the ink as drawn by a helper thread, and strokes added since. */
        var picture: Bitmap? = null
        var added: List<Stroke> = emptyList()
        /** Where [picture] starts, in pixels from the region's origin. */
        var pictureLeft = 0
        var pictureTop = 0
        /** Being drawn, and how many of [added] it holds. */
        var coming: InkPicture? = null
        var comingAdded = 0
        /** Draws [picture] alone, without [node]. */
        val plain get() = picture != null && added.isEmpty()
        val ready get() = made && (area.isEmpty || plain || node.hasDisplayList())

        /** What was drawn is out of date. */
        fun outdated() {
            made = false
            now = true
            picture = null
            added = emptyList()
            coming = null
        }
    }

    /** The tiles made at one zoom. */
    private inner class Level(val scale: Float) {
        val tiles = HashMap<Long, Tile>()
        /** The groups as recorded for these tiles, in pixels. */
        val recordings = IdentityHashMap<InkGroup, RenderNode>()

        private var inkOf: List<InkGroup>? = null
        private val inkArea = Rect()
        /** Where there's ink, in pixels; don't change it. */
        val ink: Rect get() {
            if (inkOf !== groups) {
                inkArea.setEmpty()
                for (g in groups) if (areaOf(g, scale, area)) inkArea.union(area)
                inkOf = groups
            }
            return inkArea
        }

        fun tile(x: Int, y: Int) = tiles.getOrPut(key(x, y)) { Tile() }

        /** Whether everything in [r] (pixels of this level) can be drawn. */
        fun covers(r: Rect): Boolean {
            for (y in cell(r.top)..cell(r.bottom - 1)) for (x in cell(r.left)..cell(r.right - 1)) if (tiles[key(x, y)]?.ready != true) return false
            return true
        }

        fun make(tile: Tile, x: Int, y: Int) {
            val inside = groups.filter { g -> areaOf(g, scale, area) && area.intersect(x * SIZE, y * SIZE, (x + 1) * SIZE, (y + 1) * SIZE) }
            tile.made = true
            tile.now = false
            tile.picture = null
            tile.added = emptyList()
            tile.coming = null
            tile.area.setEmpty()
            for (g in inside) if (areaOf(g, scale, area) && area.intersect(x * SIZE, y * SIZE, (x + 1) * SIZE, (y + 1) * SIZE)) tile.area.union(area)
            if (tile.area.isEmpty) return
            tile.node.setPosition(tile.area)
            val c = tile.node.beginRecording(tile.area.width(), tile.area.height())
            try {
                c.translate(-tile.area.left.toFloat(), -tile.area.top.toFloat())
                for (g in inside) c.drawRenderNode(recording(g))
            } finally {
                tile.node.endRecording()
            }
        }

        /** Draws what was added since on top of the picture of [tile]. */
        private fun makeAdded(tile: Tile, x: Int, y: Int) {
            val picture = tile.picture ?: return
            for (s in tile.added) if (boxOf(s, box)) {
                InkPicture.pixels(box, scale, area)
                if (area.intersect(x * SIZE, y * SIZE, (x + 1) * SIZE, (y + 1) * SIZE)) tile.area.union(area)
            }
            tile.made = true
            tile.now = false
            tile.node.setPosition(tile.area)
            val c = tile.node.beginRecording(tile.area.width(), tile.area.height())
            try {
                c.translate(-tile.area.left.toFloat(), -tile.area.top.toFloat())
                c.drawBitmap(picture, tile.pictureLeft.toFloat(), tile.pictureTop.toFloat(), null)
                c.scale(scale, scale)
                scaling.setScale(scale, scale)
                for (s in tile.added) renderer.draw(c, s, scaling)
            } finally {
                tile.node.endRecording()
            }
        }

        /** With [ahead]: brings tile [x], [y] up to date if that's quick, or asks for it ([urgency] as in [Frame.wanted]). Whether it can be drawn. */
        fun provide(tile: Tile, x: Int, y: Int, frame: Frame, urgency: Float): Boolean {
            tile.coming?.let { c ->
                if (!c.done) return@let
                tile.coming = null
                val bitmap = c.bitmap
                if (bitmap == null) { if (!tile.ready) tile.now = true; return@let }
                tile.picture = bitmap
                tile.pictureLeft = c.area.left
                tile.pictureTop = c.area.top
                tile.area.set(c.area)
                tile.added = tile.added.drop(tile.comingAdded)
                tile.node.discardDisplayList()
                tile.made = tile.added.isEmpty()
            }
            if (tile.ready) {
                if (tile.added.size >= ADDED && tile.coming == null) ask(tile, x, y)
                tile.coming?.let { frame.want(it, urgency + 0.5f, marks) }
                return true
            }
            if (tile.picture != null) { makeAdded(tile, x, y); return true }
            if (tile.now) { make(tile, x, y); return true }
            if (tile.coming == null && !ask(tile, x, y)) return true
            // Little ink and nothing to show in the meantime (canvas tiles coming into view): at once.
            if (urgency == 0f && !marks && small == null && tile.coming!!.groupCount <= FEW_GROUPS && frame.hasTime()) { make(tile, x, y); return true }
            frame.want(tile.coming!!, urgency, marks)
            return false
        }

        /** False when there's no ink in the tile: then it's made already. */
        private fun ask(tile: Tile, x: Int, y: Int): Boolean {
            val inside = groups.filter { g -> areaOf(g, scale, area) && area.intersects(x * SIZE, y * SIZE, (x + 1) * SIZE, (y + 1) * SIZE) }
            val part = Rect()
            for (g in inside) if (areaOf(g, scale, area) && area.intersect(x * SIZE, y * SIZE, (x + 1) * SIZE, (y + 1) * SIZE)) part.union(area)
            if (part.isEmpty) {
                tile.made = true
                tile.area.setEmpty()
                return false
            }
            tile.coming = InkPicture(inside, scale, part)
            tile.comingAdded = tile.added.size
            return true
        }

        private fun recording(g: InkGroup): RenderNode {
            val node = recordings.getOrPut(g) { RenderNode("ink") }
            if (node.hasDisplayList()) return node
            areaOf(g, scale, area)
            node.setPosition(area)
            val left = area.left.toFloat()
            val top = area.top.toFloat()
            val c = node.beginRecording(area.width(), area.height())
            try {
                c.translate(-left, -top)
                c.scale(scale, scale)
                scaling.setScale(scale, scale)
                if (ahead) g.paint(c, scaling) else for (s in g.strokes) renderer.draw(c, s, scaling)
            } finally {
                node.endRecording()
            }
            return node
        }

        /** The tiles under [box] (points) no longer show what's there. */
        fun damage(box: RectF) {
            InkPicture.pixels(box, scale, area)
            for (y in cell(area.top)..cell(area.bottom - 1)) for (x in cell(area.left)..cell(area.right - 1)) tiles[key(x, y)]?.outdated()
        }

        /** [stroke] was added on top of everything in [box] (points). */
        fun add(stroke: Stroke, box: RectF) {
            InkPicture.pixels(box, scale, area)
            for (y in cell(area.top)..cell(area.bottom - 1)) for (x in cell(area.left)..cell(area.right - 1)) {
                val tile = tiles[key(x, y)] ?: continue
                if (tile.picture == null) tile.outdated()
                else { tile.added = tile.added + stroke; tile.made = false }
            }
        }
    }

    private var strokes: List<Stroke> = emptyList()
    private var immutableInput: List<Stroke>? = null
    private var groups: List<InkGroup> = emptyList()
    private var level: Level? = null
    /** The level before, stretched where [level] has no tiles yet. */
    private var before: Level? = null
    /** With [ahead]: the whole region, small, to show until the tiles are there. */
    private var small: InkPicture? = null
    private var smallComing: InkPicture? = null
    /** [small] isn't quite what's there any more, since [changedAt]. */
    private var smallOld = false
    private var changedAt = 0L

    private val area = Rect()
    private val clip = Rect()
    private val seen = RectF()
    private val box = RectF()
    private val ink = Rect()
    private val near = Rect()
    private val inView = Rect()
    private val square = Rect()
    private val square2 = Rect()
    private val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
    private val scaling = Matrix()
    private val inverse = Matrix()
    private val values = FloatArray(9)

    /** Takes over [now], which isn't on screen yet, to [prepare] it. */
    fun take(now: List<Stroke>) = update(now, immutable = false)

    /**
     * With [ahead]: the region isn't on screen, but near. Asks for its ink around [view], the part
     * of the document on screen (in the region's points, at [scale] pixels per point).
     */
    fun prepare(view: RectF, scale: Float, frame: Frame) {
        if (!ahead || groups.isEmpty()) return
        ink.setEmpty()
        for (g in groups) if (areaOf(g, 1f, area)) ink.union(area)
        val gap = maxOf(ink.top - view.bottom, view.top - ink.bottom, 0f) / view.height()
        askSmall(frame, gap * SMALL_FIRST)
        if (!frame.settled) return
        val level = level?.takeIf { it.scale == scale } ?: Level(scale).also { level = it; before = null }
        InkPicture.pixels(view, scale, inView)
        ink.set(level.ink)
        lookAhead(level, frame, visible = false)
    }

    /** The region is far from the screen: only its small picture stays. */
    fun rest() {
        if (!ahead) return
        level = null
        before = null
        for (g in groups) g.forget()
    }

    private fun askSmall(frame: Frame, urgency: Float) {
        smallComing?.let { c ->
            if (!c.done) { frame.want(c, urgency, marks); return }
            if (c.bitmap != null) small = c
            smallComing = null
        }
        // While someone writes, the small picture can wait.
        if (small != null && (!smallOld || SystemClock.uptimeMillis() - changedAt < SMALL_WAITS_MS)) return
        box.setEmpty()
        var any = false
        for (g in groups) g.box?.let { b -> if (any) box.set(minOf(box.left, b.left), minOf(box.top, b.top), maxOf(box.right, b.right), maxOf(box.bottom, b.bottom)) else { box.set(b); any = true } }
        if (!any) return
        val scale = minOf(SMALL_SCALE, sqrt(SMALL_PIXELS / maxOf(1f, box.width() * box.height())))
        smallOld = false
        smallComing = InkPicture(groups, scale, Rect().also { InkPicture.pixels(box, scale, it) }).also { frame.want(it, urgency, marks) }
    }

    /** Asks for the tiles around [inView] that aren't there, and forgets the ones far away. [ink] = where there's ink. */
    private fun lookAhead(level: Level, frame: Frame, visible: Boolean) {
        val reach = (inView.height() * TILES_AHEAD).toInt()
        near.set(inView.left - SIZE, inView.top - reach, inView.right + SIZE, inView.bottom + reach)
        if (near.intersect(ink)) {
            for (y in cell(near.top)..cell(near.bottom - 1)) for (x in cell(near.left)..cell(near.right - 1)) {
                val gap = maxOf(y * SIZE - inView.bottom, inView.top - (y + 1) * SIZE, 0).toFloat() / inView.height()
                if (visible && gap == 0f && (x + 1) * SIZE > inView.left && x * SIZE < inView.right) continue // drawn already
                val tile = level.tile(x, y)
                // Nobody sees it: no hurry, even if its ink changed.
                if (tile.now && !tile.ready) tile.now = false
                level.provide(tile, x, y, frame, maxOf(gap, 0.05f))
            }
        } else near.setEmpty()
        val rows = cell(near.top)..cell(near.bottom - 1)
        val columns = cell(near.left)..cell(near.right - 1)
        level.tiles.keys.removeAll { k -> near.isEmpty || keyX(k) !in columns || keyY(k) !in rows }
    }

    /** Fills [square] (pixels of the tiles) from the small picture. */
    private fun drawSmall(canvas: Canvas, zoom: Float, x0: Float, y0: Float, scale: Float) {
        val s = small ?: return
        val bitmap = s.bitmap ?: return
        val f = scale / s.scale
        val save = canvas.save()
        canvas.clipRect((x0 + square.left * zoom).roundToInt(), (y0 + square.top * zoom).roundToInt(), (x0 + square.right * zoom).roundToInt(), (y0 + square.bottom * zoom).roundToInt())
        box.set(x0 + s.area.left * f, y0 + s.area.top * f, x0 + s.area.right * f, y0 + s.area.bottom * f)
        canvas.drawBitmap(bitmap, null, box, smooth)
        canvas.restoreToCount(save)
    }

    /**
     * Draws [now] in order; [canvas] and the rest as in [InkCache.draw]. [shown] = this ink was on
     * screen in the last frame, drawn another way: all of it has to be there at once.
     */
    fun draw(canvas: Canvas, now: List<Stroke>, scale: Float, toScreen: Matrix, frame: Frame, immutable: Boolean = false, shown: Boolean = false) {
        update(now, immutable)
        if (groups.isEmpty() || !toScreen.invert(inverse) || !canvas.getClipBounds(clip)) return
        seen.set(clip)
        toScreen.mapRect(seen)

        var level = level
        if (level == null || level.scale != scale && (frame.settled || scale / level.scale !in SHRINK..STRETCH)) {
            before = level
            level = Level(scale)
            this.level = level
        }
        val zoom = scale / level.scale
        toScreen.getValues(values)
        val tx = values[Matrix.MTRANS_X]
        val ty = values[Matrix.MTRANS_Y]
        // Whole pixels, so moved pictures stay as sharp as they were made.
        val x0 = if (zoom == 1f) tx.roundToInt().toFloat() else tx
        val y0 = if (zoom == 1f) ty.roundToInt().toFloat() else ty
        if (zoom != 1f) frame.stretched = true

        ink.set(level.ink)
        inView.set(floor((seen.left - x0) / zoom).toInt(), floor((seen.top - y0) / zoom).toInt(), ceil((seen.right - x0) / zoom).toInt(), ceil((seen.bottom - y0) / zoom).toInt())
        near.set(inView.left - SIZE, inView.top - SIZE, inView.right + SIZE, inView.bottom + SIZE)
        val anyInView = inView.intersect(ink)
        if (!near.intersect(ink)) {
            level.tiles.clear()
            before = null
            if (ahead) askSmall(frame, 0.6f)
            return
        }

        val save = canvas.save()
        canvas.concat(inverse) // from here on in screen pixels
        var waiting = false
        if (anyInView) for (y in cell(inView.top)..cell(inView.bottom - 1)) for (x in cell(inView.left)..cell(inView.right - 1)) {
            val tile = level.tile(x, y)
            if (!tile.ready) {
                square.set(x * SIZE, y * SIZE, (x + 1) * SIZE, (y + 1) * SIZE)
                val old = before
                if (ahead) {
                    if (shown) tile.now = true
                    if (!level.provide(tile, x, y, frame, 0f)) {
                        waiting = true
                        if (old == null || !drawOld(canvas, old, level.scale, zoom, x0, y0, tx, ty, scale)) drawSmall(canvas, zoom, x0, y0, scale)
                        continue
                    }
                } else {
                    if (old != null && !frame.hasTime() && drawOld(canvas, old, level.scale, zoom, x0, y0, tx, ty, scale)) {
                        waiting = true
                        continue
                    }
                    level.make(tile, x, y)
                }
            } else if (ahead) level.provide(tile, x, y, frame, 0f)
            drawTile(canvas, tile, zoom, x0, y0)
        }
        if (ahead) {
            if (!waiting) before = null
            canvas.restoreToCount(save)
            askSmall(frame, if (waiting) -1f else 0.6f)
            if (zoom == 1f) {
                inView.set(floor(seen.left - x0).toInt(), floor(seen.top - y0).toInt(), ceil(seen.right - x0).toInt(), ceil(seen.bottom - y0).toInt())
                ink.set(level.ink)
                lookAhead(level, frame, visible = true)
            }
            return
        }
        if (waiting) frame.more = true else before = null
        // Around the view: drawn too, or their pictures would be thrown away.
        for (y in cell(near.top)..cell(near.bottom - 1)) for (x in cell(near.left)..cell(near.right - 1)) {
            if (anyInView && x in cell(inView.left)..cell(inView.right - 1) && y in cell(inView.top)..cell(inView.bottom - 1)) continue
            val tile = level.tile(x, y)
            if (!tile.ready) {
                if (zoom != 1f || waiting) continue
                if (!frame.hasTime()) { frame.more = true; continue }
                level.make(tile, x, y)
            }
            drawTile(canvas, tile, zoom, x0, y0)
        }
        canvas.restoreToCount(save)
        val rows = cell(near.top)..cell(near.bottom - 1)
        val columns = cell(near.left)..cell(near.right - 1)
        level.tiles.keys.removeAll { k -> keyX(k) !in columns || keyY(k) !in rows }
    }

    /** Draws [tile] with its edges on whole screen pixels: stretched neighbours then meet without a seam. */
    private fun drawTile(canvas: Canvas, tile: Tile, zoom: Float, x0: Float, y0: Float) {
        val a = tile.area
        if (a.isEmpty) return
        val left = (x0 + a.left * zoom).roundToInt()
        val top = (y0 + a.top * zoom).roundToInt()
        if (tile.plain) {
            square2.set(left, top, (x0 + a.right * zoom).roundToInt(), (y0 + a.bottom * zoom).roundToInt())
            canvas.drawBitmap(tile.picture!!, null, square2, if (zoom == 1f) null else smooth)
            return
        }
        val save = canvas.save()
        canvas.translate(left.toFloat(), top.toFloat())
        if (zoom != 1f) canvas.scale(((x0 + a.right * zoom).roundToInt() - left) / a.width().toFloat(), ((y0 + a.bottom * zoom).roundToInt() - top) / a.height().toFloat())
        canvas.translate(-a.left.toFloat(), -a.top.toFloat()) // the node has its own position
        canvas.drawRenderNode(tile.node)
        canvas.restoreToCount(save)
    }

    /** Fills [square] (pixels of the new level) from the level before; false if that has gaps there. */
    private fun drawOld(canvas: Canvas, old: Level, newScale: Float, zoom: Float, x0: Float, y0: Float, tx: Float, ty: Float, scale: Float): Boolean {
        val f = old.scale / newScale
        val part = Rect(floor(square.left * f).toInt() - 1, floor(square.top * f).toInt() - 1, ceil(square.right * f).toInt() + 1, ceil(square.bottom * f).toInt() + 1)
        ink.set(old.ink)
        if (!part.intersect(ink)) return true // no ink there
        if (!old.covers(part)) return false
        val save = canvas.save()
        canvas.clipRect((x0 + square.left * zoom).roundToInt(), (y0 + square.top * zoom).roundToInt(), (x0 + square.right * zoom).roundToInt(), (y0 + square.bottom * zoom).roundToInt())
        for (y in cell(part.top)..cell(part.bottom - 1)) for (x in cell(part.left)..cell(part.right - 1)) old.tiles[key(x, y)]?.let { drawTile(canvas, it, scale / old.scale, tx, ty) }
        canvas.restoreToCount(save)
        return true
    }

    /** Takes over [now]: only what differs is grouped again, only the tiles it touches are made again. */
    private fun update(now: List<Stroke>, immutable: Boolean) {
        // A memoized layer band cannot mutate. In that opt-in path an unchanged identity
        // skips the full prefix scan; ordinary mutable callers retain their old behavior.
        if (immutable && immutableInput === now) return
        immutableInput = now.takeIf { immutable }
        val change = InkChange.of(strokes, now) ?: return
        strokes = if (immutable) now else now.toList()
        val kept = InkChange.regroup(groups.map { it.strokes.size }, change, InkCache.GROUP)
        val middle = strokes.subList(kept.from, kept.to).chunked(InkCache.GROUP) { InkGroup(it.toList()) }
        groups = groups.subList(0, kept.first) + middle + groups.subList(groups.size - kept.last, groups.size)
        val touched = change.touched
        smallComing = null
        smallOld = true
        changedAt = SystemClock.uptimeMillis()
        if (touched == null || touched.size > MANY) small = null // it would show too much that's wrong
        val level = level ?: return
        val alive = IdentityHashMap<InkGroup, Unit>()
        for (g in groups) alive[g] = Unit
        level.recordings.keys.removeAll { !alive.containsKey(it) }
        if (touched == null || !ahead) before = null
        if (touched == null) for (t in level.tiles.values) t.outdated()
        else for (s in touched) if (boxOf(s, box)) {
            if (ahead && change.onTop) level.add(s, box) else level.damage(box)
            before?.damage(box)
        }
    }

    companion object {
        /** Side of a tile in pixels. */
        const val SIZE = 512
        /** How far tiles are stretched before new ones are made during a zoom. */
        private const val SHRINK = 0.5f
        private const val STRETCH = 2f
        private const val TILES_PER_FRAME = 4
        /** How far above and below the view pages are prepared, in heights of the view: first small, nearer also sharp. */
        const val AHEAD = 6f
        private const val TILES_AHEAD = 1.25f
        /** The small picture of a region this many screens away is as urgent as a tile one screen away. */
        private const val SMALL_FIRST = 0.25f
        /** Pixels per point of the small pictures, and the most pixels of one. */
        private const val SMALL_SCALE = 1f
        private const val SMALL_PIXELS = 1_500_000f
        private const val FEW_GROUPS = 2
        private const val SMALL_WAITS_MS = 2_000L
        /** After this many strokes on a tile's picture it's drawn anew with them. */
        private const val ADDED = 48
        /** More changed strokes than this: the small picture is no longer shown. */
        private const val MANY = 64
        private const val BUILD_NS = 4_000_000L

        private fun cell(v: Int) = Math.floorDiv(v, SIZE)
        private fun key(x: Int, y: Int) = (x.toLong() shl 32) or (y.toLong() and 0xFFFFFFFFL)
        private fun keyX(k: Long) = (k shr 32).toInt()
        private fun keyY(k: Long) = k.toInt()

        private fun areaOf(g: InkGroup, scale: Float, out: Rect): Boolean {
            InkPicture.pixels(g.box ?: return false, scale, out)
            return true
        }

        private fun boxOf(s: Stroke, out: RectF): Boolean {
            val b = s.shape.computeBoundingBox() ?: return false
            out.set(b.xMin, b.yMin, b.xMax, b.yMax)
            return true
        }
    }
}

/**
 * What changed between two lists of the same region's ink (compared by object): the first [prefix]
 * and the last [suffix] are the same; [touched] = what was added or removed between them, or null
 * when the order of the rest changed too, so all of it may look different.
 */
internal class InkChange<T>(val prefix: Int, val suffix: Int, val size: Int, val touched: List<T>?, private val removed: Boolean = true) {

    /** Strokes were only added, and on top of all others. */
    val onTop get() = !removed && suffix == 0

    /** Groups kept at the start and end, and which items ([from] until [to]) are grouped anew. */
    class Kept(val first: Int, val last: Int, val from: Int, val to: Int)

    companion object {
        /** Null when nothing changed. */
        fun <T : Any> of(old: List<T>, new: List<T>): InkChange<T>? {
            val shorter = minOf(old.size, new.size)
            var prefix = 0
            while (prefix < shorter && old[prefix] === new[prefix]) prefix++
            if (prefix == old.size && prefix == new.size) return null
            var suffix = 0
            while (suffix < shorter - prefix && old[old.size - 1 - suffix] === new[new.size - 1 - suffix]) suffix++
            val gone = old.subList(prefix, old.size - suffix)
            val come = new.subList(prefix, new.size - suffix)
            if (gone.isEmpty() || come.isEmpty()) return InkChange(prefix, suffix, new.size, gone + come, removed = gone.isNotEmpty())
            val before = IdentityHashMap<T, Unit>().apply { for (t in gone) put(t, Unit) }
            val after = IdentityHashMap<T, Unit>().apply { for (t in come) put(t, Unit) }
            val stayed = gone.filter { after.containsKey(it) }
            val still = come.filter { before.containsKey(it) }
            val sameOrder = stayed.size == still.size && stayed.indices.all { stayed[it] === still[it] }
            return InkChange(prefix, suffix, new.size, if (!sameOrder) null else gone.filter { !after.containsKey(it) } + come.filter { !before.containsKey(it) })
        }

        /** Which of the groups with these [sizes] stay after [change]; a small one at the end takes in what's new. */
        fun regroup(sizes: List<Int>, change: InkChange<*>, full: Int): Kept {
            val old = sizes.sum()
            var first = 0
            var from = 0
            while (first < sizes.size && from + sizes[first] <= change.prefix) from += sizes[first++]
            var last = 0
            var tail = 0
            while (last < sizes.size - first && tail + sizes[sizes.size - 1 - last] <= minOf(change.suffix, old - from)) tail += sizes[sizes.size - 1 - last++]
            val to = change.size - tail
            if (first > 0 && to > from && sizes[first - 1] < full) from -= sizes[--first]
            return Kept(first, last, from, to)
        }
    }
}
