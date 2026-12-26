package io.github.parthkinkar.openink.canvas

import android.graphics.Matrix
import android.graphics.RectF
import androidx.ink.brush.Brush
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import kotlin.math.max

/** Geometry for the lasso tool. All coordinates are document coordinates unless noted. */
internal object SelectionMath {

    /** Even-odd point-in-polygon test. */
    fun inside(x: Float, y: Float, xs: FloatArray, ys: FloatArray, n: Int): Boolean {
        var result = false
        var j = n - 1
        for (i in 0 until n) {
            if ((ys[i] > y) != (ys[j] > y) && x < (xs[j] - xs[i]) * (y - ys[i]) / (ys[j] - ys[i]) + xs[i]) {
                result = !result
            }
            j = i
        }
        return result
    }

    /**
     * A stroke counts as selected when at least half of its pen samples fall inside the loop.
     * Long strokes are sampled (at most [MAX_SAMPLES] points) so big selections stay fast.
     */
    fun strokeInside(stroke: Stroke, originX: Float, originY: Float, xs: FloatArray, ys: FloatArray, n: Int): Boolean {
        val inputs = stroke.inputs
        val count = inputs.size
        if (count == 0) return false
        val step = max(1, count / MAX_SAMPLES)
        val scratch = StrokeInput()
        var tested = 0
        var hits = 0
        var i = 0
        while (i < count) {
            inputs.populate(i, scratch)
            if (inside(scratch.x + originX, scratch.y + originY, xs, ys, n)) hits++
            tested++
            i += step
        }
        return hits * 2 >= tested
    }

    /** A stroke's ink bounds in document coordinates. */
    fun bounds(stroke: Stroke, originX: Float, originY: Float, out: RectF): Boolean {
        val b = stroke.shape.computeBoundingBox() ?: return false
        out.set(b.xMin + originX, b.yMin + originY, b.xMax + originX, b.yMax + originY)
        return true
    }

    /**
     * Rebuilds [stroke] with every pen sample moved by [transform] (document → document), then
     * stored relative to a new region origin. [sizeScale] scales the pen width (for resizing).
     * Returns null if Ink rejects the result (shouldn't happen for real strokes).
     */
    fun transformed(
        stroke: Stroke,
        fromX: Float, fromY: Float,
        transform: Matrix,
        sizeScale: Float,
        toX: Float, toY: Float,
        brush: Brush = stroke.brush,
    ): Stroke? = runCatching {
        val inputs = stroke.inputs
        val batch = MutableStrokeInputBatch()
        val point = FloatArray(2)
        val scratch = StrokeInput()
        for (i in 0 until inputs.size) {
            inputs.populate(i, scratch)
            point[0] = scratch.x + fromX
            point[1] = scratch.y + fromY
            transform.mapPoints(point)
            batch.add(
                StrokeInput.create(
                    x = point[0] - toX,
                    y = point[1] - toY,
                    elapsedTimeMillis = scratch.elapsedTimeMillis,
                    toolType = scratch.toolType,
                    strokeUnitLengthCm = scratch.strokeUnitLengthCm,
                    pressure = scratch.pressure,
                    tiltRadians = scratch.tiltRadians,
                    orientationRadians = scratch.orientationRadians,
                ),
            )
        }
        val newBrush = if (sizeScale == 1f) brush else brush.copy(size = (brush.size * sizeScale).coerceIn(0.05f, 400f))
        InkMarks.carry(stroke, Stroke(newBrush, batch))
    }.getOrNull()

    private const val MAX_SAMPLES = 48
}

/**
 * In-app clipboard for ink and objects (Copy / Cut → Paste). Shared by all notebooks while the app runs.
 * Everything is stored relative to the top-left corner of the copied area.
 */
object InkClipboard {
    var strokes: List<Stroke> = emptyList()
        private set
    var elements: List<io.github.parthkinkar.openink.model.Element> = emptyList()
        private set
    /** Assets folder of the notebook the objects were copied from (their pictures live there). */
    var assetDir: java.io.File? = null
        private set
    var width = 0f
        private set
    var height = 0f
        private set

    /** When it was copied (System.currentTimeMillis), to tell whether Android's clipboard is newer. */
    var copiedAt = 0L
        private set

    fun isEmpty() = strokes.isEmpty() && elements.isEmpty()

    fun set(strokes: List<Stroke>, elements: List<io.github.parthkinkar.openink.model.Element>, assetDir: java.io.File?, width: Float, height: Float, copiedAt: Long = System.currentTimeMillis()) {
        this.copiedAt = copiedAt
        this.strokes = strokes
        this.elements = elements
        this.assetDir = assetDir
        this.width = width
        this.height = height
    }
}
