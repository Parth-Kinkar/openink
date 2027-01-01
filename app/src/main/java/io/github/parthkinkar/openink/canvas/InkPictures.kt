package io.github.parthkinkar.openink.canvas

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.Stroke
import java.util.concurrent.Executors
import kotlin.math.ceil
import kotlin.math.floor

/** Work done on helper threads, the most urgent first; what is no longer wanted is left out. */
internal class InkWork(private val onDone: () -> Unit) {

    abstract class Job {
        @Volatile var done = false
            internal set
        internal var taken = false
        /** On a helper thread. */
        abstract fun run()
    }

    private val lock = Any()
    private var wanted: List<Job> = emptyList()
    private var running = 0

    /** From now on only [jobs] are wanted, the most urgent first. Ones already begun are finished. */
    fun want(jobs: List<Job>) = synchronized(lock) {
        wanted = jobs
        while (running < minOf(THREADS, jobs.size)) {
            running++
            threads.execute(::work)
        }
    }

    private fun next(): Job? = synchronized(lock) {
        val job = wanted.firstOrNull { !it.taken }
        if (job == null) { wanted = emptyList(); running-- } else job.taken = true
        job
    }

    private fun work() {
        while (true) {
            val job = next() ?: return
            // A job that fails is done too: whoever asked sees that it has no result.
            runCatching { job.run() }
            job.done = true
            onDone()
        }
    }

    companion object {
        private const val THREADS = 2
        private val threads = Executors.newFixedThreadPool(THREADS) { r -> Thread(r, "openink-pictures").apply { isDaemon = true } }
    }
}

/** Strokes that are drawn together. Never changed, only replaced. Any thread may [paint] it. */
internal class InkGroup(val strokes: List<Stroke>) {
    /** Left, top, right, bottom of each stroke, in points; an empty stroke has none (NaN). */
    private val boxes = FloatArray(strokes.size * 4) { Float.NaN }
    /** Where the ink is, in points; null = nowhere. */
    val box: RectF?

    init {
        var all: RectF? = null
        for ((i, s) in strokes.withIndex()) {
            val b = s.shape.computeBoundingBox() ?: continue
            boxes[i * 4] = b.xMin; boxes[i * 4 + 1] = b.yMin; boxes[i * 4 + 2] = b.xMax; boxes[i * 4 + 3] = b.yMax
            // Not RectF.union: it skips a dot or line without width or height.
            all = all?.apply { set(minOf(left, b.xMin), minOf(top, b.yMin), maxOf(right, b.xMax), maxOf(bottom, b.yMax)) } ?: RectF(b.xMin, b.yMin, b.xMax, b.yMax)
        }
        box = all
    }

    /** Remembers the outlines of the strokes: making them takes most of the time of drawing ink the first time. */
    @Volatile private var outlines: CanvasStrokeRenderer? = null

    /** Draws the strokes as paths; [canvas] is in points at [scaling]. Only those that touch [part] (points), if given. */
    @Synchronized fun paint(canvas: Canvas, scaling: Matrix, part: RectF? = null) {
        val renderer = outlines ?: CanvasStrokeRenderer.create(forcePathRendering = true).also { outlines = it }
        for ((i, s) in strokes.withIndex()) {
            val left = boxes[i * 4]
            if (left.isNaN()) continue
            if (part != null && (left > part.right || boxes[i * 4 + 1] > part.bottom || boxes[i * 4 + 2] < part.left || boxes[i * 4 + 3] < part.top)) continue
            renderer.draw(canvas, s, scaling)
        }
    }

    /** Lets go of the outlines; they are made again when needed. */
    fun forget() { outlines = null }
}

/**
 * The part [area] (pixels from the region's origin at [scale] pixels per point) of the ink of
 * [groups] as a picture, drawn on a helper thread.
 */
internal class InkPicture(private val groups: List<InkGroup>, val scale: Float, val area: Rect) : InkWork.Job() {
    /** In graphics memory, so drawing a frame never uploads it. Null until [done], or if it failed. */
    @Volatile var bitmap: Bitmap? = null
        private set

    val groupCount get() = groups.size

    override fun run() {
        val drawn = Bitmap.createBitmap(area.width(), area.height(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(drawn)
        canvas.translate(-area.left.toFloat(), -area.top.toFloat())
        canvas.scale(scale, scale)
        val scaling = Matrix().apply { setScale(scale, scale) }
        val edge = EDGE / scale
        val part = RectF(area.left / scale - edge, area.top / scale - edge, area.right / scale + edge, area.bottom / scale + edge)
        for (g in groups) g.paint(canvas, scaling, part)
        val hardware = runCatching { drawn.copy(Bitmap.Config.HARDWARE, false) }.getOrNull()
        if (hardware != null) drawn.recycle()
        bitmap = hardware ?: drawn
    }

    companion object {
        /** Room for the soft edge of the ink, in pixels. */
        const val EDGE = 4

        fun pixels(box: RectF, scale: Float, out: Rect) = out.set(
            floor(box.left * scale).toInt() - EDGE, floor(box.top * scale).toInt() - EDGE,
            ceil(box.right * scale).toInt() + EDGE, ceil(box.bottom * scale).toInt() + EDGE,
        )
    }
}
