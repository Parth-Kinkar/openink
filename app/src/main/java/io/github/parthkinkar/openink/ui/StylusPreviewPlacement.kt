package io.github.parthkinkar.openink.ui

import kotlin.math.min

/** All dimensions are in dp, relative to the preview host. */
internal data class StylusPreviewPlacement(
    val x: Float, val y: Float, val width: Float, val height: Float,
)

/** Prefer the side opposite the pen on wide screens; on portrait use the opposite half vertically. */
internal fun previewPlacement(w: Float, h: Float, penX: Float, penY: Float): StylusPreviewPlacement {
    val margin = min(12f, min(w, h) / 8f).coerceAtLeast(0f)
    val wide = w >= h
    val width = min(420f, if (wide) w / 2 - 2 * margin else w - 2 * margin).coerceAtLeast(0f)
    val height = min(600f, if (wide) h - 2 * margin else h / 2 - 2 * margin).coerceAtLeast(0f)
    val x = if (!wide) (w - width) / 2 else if (penX < w / 2) w - width - margin else margin
    val y = if (wide) (h - height) / 2 else if (penY < h / 2) h - height - margin else margin
    return StylusPreviewPlacement(x, y, width, height)
}

/** Limit allocations even for abnormally tall or wide imported PDF pages. */
internal fun hoverPreviewWidth(width: Float, height: Float): Int {
    if (!width.isFinite() || !height.isFinite() || width <= 0 || height <= 0) return 0
    // If even a 1px-wide preview exceeds the height cap, don't attempt to allocate it.
    return min(1000.0, 1400.0 * width.toDouble() / height.toDouble()).toInt()
}

/** Document viewport within a pane-local host (dp). A rail preview never covers chrome or the rail. */
internal data class PreviewBounds(val left: Float, val top: Float, val right: Float, val bottom: Float)

internal fun railPreviewPlacement(w: Float, h: Float, bounds: PreviewBounds?): StylusPreviewPlacement? {
    val b = bounds ?: return null
    if (!listOf(w, h, b.left, b.top, b.right, b.bottom).all { it.isFinite() } || w <= 0f || h <= 0f) return null
    val left = b.left.coerceIn(0f, w)
    val top = b.top.coerceIn(0f, h)
    val right = b.right.coerceIn(0f, w)
    val bottom = b.bottom.coerceIn(0f, h)
    val margin = 12f
    val width = min(420f, right - left - 2 * margin)
    val height = min(600f, bottom - top - 2 * margin)
    if (width < 120f || height < 160f) return null
    return StylusPreviewPlacement((left + right - width) / 2, (top + bottom - height) / 2, width, height)
}
