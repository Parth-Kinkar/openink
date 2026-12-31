package io.github.parthkinkar.openink.canvas

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderNode
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.Stroke
import java.util.IdentityHashMap
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * The finished ink of one region with very much ink, as square pictures in graphics memory (tiles,
 * each a compositing layer). Scrolling only moves them, by whole pixels, and makes the next ones a
 * few at a time before they come into view. Zooming stretches them; once the zoom rests they are
 * made again, sharp. After an edit only the tiles it touches are made again. Main thread only.
 */
internal class InkTiles(private val renderer: CanvasStrokeRenderer) {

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

        fun start(settled: Boolean) {
            this.settled = settled
            left = TILES_PER_FRAME
            until = System.nanoTime() + BUILD_NS
            more = false
            stretched = false
        }

        /** Whether this frame has time for one more tile that could also wait. */
        fun hasTime(): Boolean = left > 0 && System.nanoTime() < until && left-- > 0
    }

    /** Strokes recorded together, so a tile isn't recorded stroke by stroke. Never changed, only replaced. */
    private class Group(val strokes: List<Stroke>) {
        /** Where the ink is, in points; null = nowhere. */
        val box: RectF? = boxOf(strokes)
    }

    private class Tile {
        val node = RenderNode("ink tile").apply { setUseCompositingLayer(true, null) }
        /** The part of its square with ink, in pixels from the region's origin. */
        val area = Rect()
        var made = false
        val ready get() = made && (area.isEmpty || node.hasDisplayList())
    }

    /** The tiles made at one zoom. */
    private inner class Level(val scale: Float) {
        val tiles = HashMap<Long, Tile>()
        /** The groups as recorded for these tiles, in pixels. */
        val recordings = IdentityHashMap<Group, RenderNode>()

        fun tile(x: Int, y: Int) = tiles.getOrPut(key(x, y)) { Tile() }

        /** Whether everything in [r] (pixels of this level) can be drawn. */
        fun covers(r: Rect): Boolean {
            for (y in cell(r.top)..cell(r.bottom - 1)) for (x in cell(r.left)..cell(r.right - 1)) if (tiles[key(x, y)]?.ready != true) return false
            return true
        }

        fun make(tile: Tile, x: Int, y: Int) {
            val inside = groups.filter { g -> areaOf(g, scale, area) && area.intersect(x * SIZE, y * SIZE, (x + 1) * SIZE, (y + 1) * SIZE) }
            tile.made = true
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

        private fun recording(g: Group): RenderNode {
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
                for (s in g.strokes) renderer.draw(c, s, scaling)
            } finally {
                node.endRecording()
            }
            return node
        }

        /** The tiles under [box] (points) no longer show what's there. */
        fun damage(box: RectF) {
            pixels(box, scale, area)
            for (y in cell(area.top)..cell(area.bottom - 1)) for (x in cell(area.left)..cell(area.right - 1)) tiles[key(x, y)]?.made = false
        }
    }

    private var strokes: List<Stroke> = emptyList()
    private var immutableInput: List<Stroke>? = null
    private var groups: List<Group> = emptyList()
    private var level: Level? = null
    /** The level before, stretched where [level] has no tiles yet. */
    private var before: Level? = null

    private val area = Rect()
    private val clip = Rect()
    private val seen = RectF()
    private val ink = Rect()
    private val near = Rect()
    private val inView = Rect()
    private val square = Rect()
    private val scaling = Matrix()
    private val inverse = Matrix()
    private val values = FloatArray(9)

    /** Draws [now] in order; [canvas] and the rest as in [InkCache.draw]. */
    fun draw(canvas: Canvas, now: List<Stroke>, scale: Float, toScreen: Matrix, frame: Frame, immutable: Boolean = false) {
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

        ink.setEmpty()
        for (g in groups) if (areaOf(g, level.scale, area)) ink.union(area)
        inView.set(floor((seen.left - x0) / zoom).toInt(), floor((seen.top - y0) / zoom).toInt(), ceil((seen.right - x0) / zoom).toInt(), ceil((seen.bottom - y0) / zoom).toInt())
        near.set(inView.left - SIZE, inView.top - SIZE, inView.right + SIZE, inView.bottom + SIZE)
        val anyInView = inView.intersect(ink)
        if (!near.intersect(ink)) { level.tiles.clear(); before = null; return }

        val save = canvas.save()
        canvas.concat(inverse) // from here on in screen pixels
        var waiting = false
        if (anyInView) for (y in cell(inView.top)..cell(inView.bottom - 1)) for (x in cell(inView.left)..cell(inView.right - 1)) {
            val tile = level.tile(x, y)
            if (!tile.ready) {
                square.set(x * SIZE, y * SIZE, (x + 1) * SIZE, (y + 1) * SIZE)
                val old = before
                if (old != null && !frame.hasTime() && drawOld(canvas, old, level.scale, zoom, x0, y0, tx, ty, scale)) {
                    waiting = true
                    continue
                }
                level.make(tile, x, y)
            }
            drawTile(canvas, tile, zoom, x0, y0)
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
        ink.set(0, 0, 0, 0)
        for (g in groups) if (areaOf(g, old.scale, area)) ink.union(area)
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
        before = null
        val kept = InkChange.regroup(groups.map { it.strokes.size }, change, InkCache.GROUP)
        val middle = strokes.subList(kept.from, kept.to).chunked(InkCache.GROUP) { Group(it.toList()) }
        groups = groups.subList(0, kept.first) + middle + groups.subList(groups.size - kept.last, groups.size)
        val level = level ?: return
        val alive = IdentityHashMap<Group, Unit>()
        for (g in groups) alive[g] = Unit
        level.recordings.keys.removeAll { !alive.containsKey(it) }
        val touched = change.touched
        if (touched == null) for (t in level.tiles.values) t.made = false
        else for (s in touched) boxOf(listOf(s))?.let(level::damage)
    }

    companion object {
        /** Side of a tile in pixels. */
        const val SIZE = 512
        /** Room for the soft edge of the ink, in pixels. */
        private const val EDGE = 4
        /** How far tiles are stretched before new ones are made during a zoom. */
        private const val SHRINK = 0.5f
        private const val STRETCH = 2f
        private const val TILES_PER_FRAME = 4
        private const val BUILD_NS = 4_000_000L

        private fun cell(v: Int) = Math.floorDiv(v, SIZE)
        private fun key(x: Int, y: Int) = (x.toLong() shl 32) or (y.toLong() and 0xFFFFFFFFL)
        private fun keyX(k: Long) = (k shr 32).toInt()
        private fun keyY(k: Long) = k.toInt()

        private fun pixels(box: RectF, scale: Float, out: Rect) = out.set(
            floor(box.left * scale).toInt() - EDGE, floor(box.top * scale).toInt() - EDGE,
            ceil(box.right * scale).toInt() + EDGE, ceil(box.bottom * scale).toInt() + EDGE,
        )

        private fun areaOf(g: Group, scale: Float, out: Rect): Boolean {
            pixels(g.box ?: return false, scale, out)
            return true
        }

        private fun boxOf(strokes: List<Stroke>): RectF? {
            var out: RectF? = null
            for (s in strokes) {
                val b = s.shape.computeBoundingBox() ?: continue
                // Not RectF.union: it skips a dot or line without width or height.
                out = out?.apply { set(minOf(left, b.xMin), minOf(top, b.yMin), maxOf(right, b.xMax), maxOf(bottom, b.yMax)) } ?: RectF(b.xMin, b.yMin, b.xMax, b.yMax)
            }
            return out
        }
    }
}

/**
 * What changed between two lists of the same region's ink (compared by object): the first [prefix]
 * and the last [suffix] are the same; [touched] = what was added or removed between them, or null
 * when the order of the rest changed too, so all of it may look different.
 */
internal class InkChange<T>(val prefix: Int, val suffix: Int, val size: Int, val touched: List<T>?) {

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
            if (gone.isEmpty() || come.isEmpty()) return InkChange(prefix, suffix, new.size, gone + come)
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
