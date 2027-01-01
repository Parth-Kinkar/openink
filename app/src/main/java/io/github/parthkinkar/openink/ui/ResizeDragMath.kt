package io.github.parthkinkar.openink.ui

import kotlin.math.ceil
import kotlin.math.abs
import kotlin.math.floor

/** Pure step quantization: the down-time transform is fixed for the whole drag. */
internal object ResizeDragMath {
    fun limit(stepPt: Float, maxPt: Float): Int =
        if (stepPt.isFinite() && stepPt > 0f && maxPt.isFinite() && maxPt > 0f)
            ceil(maxPt.toDouble() / stepPt).toInt() else 0

    fun count(start: Int, deltaPx: Float, pxPerPt: Float, stepPt: Float,
              maxPt: Float, towardNegative: Boolean): Int {
        val cap = limit(stepPt, maxPt)
        if (cap <= 0 || !deltaPx.isFinite() || !pxPerPt.isFinite() || pxPerPt <= 0f) return start
        val signed = (if (towardNegative) -1 else 1) * deltaPx.toDouble() / pxPerPt / stepPt
        // Bound before converting to Int to avoid overflow even for an extreme pointer distance.
        // Symmetric half-step thresholds: expanding and shrinking feel identical.
        val roundedDelta = floor(abs(signed) + 0.5) * (if (signed < 0) -1 else 1)
        return (start.toDouble() + roundedDelta).coerceIn(-cap.toDouble(), cap.toDouble()).toInt()
    }

    /** Interrupted gestures discard the entire local drag; never commit document state here. */
    fun <T> finish(start: T, current: T, released: Boolean): T = if (released) current else start
}
