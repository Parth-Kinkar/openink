package io.github.parthkinkar.openink.canvas

import android.graphics.Bitmap
import io.github.parthkinkar.openink.model.PdfBackground
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow

/**
 * Two quick taps on plain paper. A tap counts when whoever handled the touch says it met nothing
 * ([up] with no link, note, shape… there), so a double tap never gets in the way of those.
 * [slop]: how far a tap may move, [near]: how far apart the two may be (pixels).
 */
internal class PageDoubleTap(private val slop: Float, private val near: Float) {
    private var x = 0f
    private var y = 0f
    private var downAt = 0L
    private var possible = false
    private var counted = false
    /** The first tap: where, and when it ended. */
    private var first: Triple<Float, Float, Long>? = null

    /** [allowed]: false for a palm or a touch that only stops the page from scrolling (that's asked of the first tap only). */
    fun down(x: Float, y: Float, time: Long, allowed: Boolean, stopsScroll: Boolean) {
        if (!counted) first = null // the touch before this one was something else
        counted = false
        val second = first?.let { time - it.third <= BETWEEN_MS && hypot(x - it.first, y - it.second) <= near } == true
        if (!second) first = null
        this.x = x; this.y = y; downAt = time
        possible = allowed && (second || !stopsScroll)
    }

    fun move(x: Float, y: Float) { if (hypot(x - this.x, y - this.y) > slop) possible = false }

    fun cancel() { possible = false; first = null }

    /** The touch ended as a tap on plain paper; true when it's the second one. */
    fun up(x: Float, y: Float, time: Long): Boolean {
        move(x, y)
        if (!possible || time - downAt > TAP_MS) { first = null; return false }
        possible = false
        if (first != null) { first = null; return true }
        first = Triple(x, y, time)
        counted = true
        return false
    }

    companion object {
        const val TAP_MS = 250L
        const val BETWEEN_MS = 300L
    }
}

/** What the double tap and "Zoom to fit content" show; pure. */
internal object FitZoom {
    /** Empty space left beside the content, page points. */
    const val PADDING = 10f
    /** A few words on a page aren't blown up to the whole screen: at least this part of the page's width shows. */
    private const val LEAST = 0.45f

    /** The part of a page (from 0 to [pageWidth]) to show for content from [left] to [right]; all of it when there's none. */
    fun column(left: Float, right: Float, pageWidth: Float): Pair<Float, Float> {
        if (!(right > left)) return 0f to pageWidth
        var a = (left - PADDING).coerceIn(0f, pageWidth)
        var b = (right + PADDING).coerceIn(0f, pageWidth)
        val least = pageWidth * LEAST
        if (b - a < least) {
            a = ((a + b - least) / 2).coerceIn(0f, pageWidth - least)
            b = a + least
        }
        return a to b
    }

    /** The view between two others, [t] from 0 to 1 (scale, x, y): one spot of the screen stays still, as when pinching. */
    fun between(from: FloatArray, to: FloatArray, t: Float): FloatArray {
        val ratio = to[0] / from[0]
        if (abs(ratio - 1f) < 0.01f) return FloatArray(3) { from[it] + (to[it] - from[it]) * t }
        val scale = from[0] * ratio.pow(t)
        val done = (scale / from[0] - 1f) / (ratio - 1f)
        return floatArrayOf(scale, from[1] + (to[1] - from[1]) * done, from[2] + (to[2] - from[2]) * done)
    }
}

/** Where the printed part of imported PDF pages starts and ends sideways, measured when a page is rendered. */
internal object PdfEdges {
    private val edges = ConcurrentHashMap<String, Pair<Float, Float>>()

    private fun key(dir: File, bg: PdfBackground) = "${dir.path}/${bg.asset}#${bg.pageIndex}"

    /** As parts of the page's width; null until the page was rendered once, or when it's empty. */
    fun of(dir: File?, bg: PdfBackground?): Pair<Float, Float>? =
        if (dir == null || bg == null) null else edges[key(dir, bg)]?.takeIf { it.second > it.first }

    fun note(dir: File, bg: PdfBackground, page: Bitmap) {
        val key = key(dir, bg)
        if (edges.containsKey(key)) return
        val step = maxOf(1, page.height / 800)
        val row = IntArray(page.width)
        edges[key] = measure(page.width, page.height / step) { y -> page.getPixels(row, 0, page.width, 0, y * step, page.width, 1); row }
    }

    /**
     * [rows] rows of [width] ARGB pixels. The paper is the colour most of the page's rim has; a
     * column counts as printed when a few pixels in it differ clearly (a single speck doesn't).
     */
    fun measure(width: Int, rows: Int, row: (Int) -> IntArray): Pair<Float, Float> {
        if (width < 2 || rows < 2) return 0f to 0f
        val rim = ArrayList<Int>()
        val marks = IntArray(width)
        for (y in 0 until rows) {
            val line = row(y)
            if (y == 0 || y == rows - 1) for (x in 0 until width step maxOf(1, width / 64)) rim += onWhite(line[x])
            else if (y % maxOf(1, rows / 64) == 0) { rim += onWhite(line[0]); rim += onWhite(line[width - 1]) }
        }
        val paper = rim.groupingBy { it and 0xF0F0F0 }.eachCount().maxBy { it.value }.key.let { most -> rim.first { it and 0xF0F0F0 == most } }
        for (y in 0 until rows) {
            val line = row(y)
            for (x in 0 until width) if (line[x] != 0 && differs(onWhite(line[x]), paper) || line[x] == 0 && differs(0xFFFFFF, paper)) marks[x]++
        }
        val first = marks.indexOfFirst { it >= LEAST_MARKS }
        if (first < 0) return 0f to 0f
        return first / width.toFloat() to (marks.indexOfLast { it >= LEAST_MARKS } + 1) / width.toFloat()
    }

    private fun differs(a: Int, b: Int) =
        abs((a shr 16 and 255) - (b shr 16 and 255)) + abs((a shr 8 and 255) - (b shr 8 and 255)) + abs((a and 255) - (b and 255)) > 90

    private fun onWhite(p: Int): Int {
        val a = p ushr 24
        if (a == 255) return p and 0xFFFFFF
        fun c(shift: Int) = ((p shr shift and 255) * a + 255 * (255 - a)) / 255
        return (c(16) shl 16) or (c(8) shl 8) or c(0)
    }

    private const val LEAST_MARKS = 3
}
