package io.github.parthkinkar.openink.export

import io.github.parthkinkar.openink.model.LinkBox
import io.github.parthkinkar.openink.model.LinkMarkElement
import io.github.parthkinkar.openink.model.Page
import io.github.parthkinkar.openink.model.resolvePageTargetY
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Where link badges can be tapped in an exported PDF. */
object PdfLinkPlaces {
    /** The destination is resolved in the target page's paper coordinates and then mapped
     * to its exported sheet (a side-notes page can be scaled to match the main paper). */
    fun destinationY(mark: LinkMarkElement, page: Page, scale: Float = 1f): Float =
        (mark.targetY?.let {
            resolvePageTargetY(it, page.topOffset, mark.targetPageTopOffset)
                .coerceIn(0f, page.style.height)
        } ?: 0f) * scale

    /**
     * What [mark] covers on a sheet where its page starts [left] points from the edge at [scale]
     * times its size, cut off at the page's [width] and [height]. Null when nothing of it is on the page.
     */
    fun box(mark: LinkMarkElement, left: Float = 0f, scale: Float = 1f, width: Float = Float.MAX_VALUE, height: Float = Float.MAX_VALUE): LinkBox? {
        val a = Math.toRadians(mark.rotation.toDouble())
        val w = (abs(mark.width * cos(a)) + abs(mark.height * sin(a))).toFloat() / 2
        val h = (abs(mark.width * sin(a)) + abs(mark.height * cos(a))).toFloat() / 2
        val page = width != Float.MAX_VALUE
        val l = if (page) maxOf(0f, mark.cx - w) else mark.cx - w
        val t = if (page) maxOf(0f, mark.cy - h) else mark.cy - h
        val r = minOf(width, mark.cx + w)
        val b = minOf(height, mark.cy + h)
        return if (r <= l || b <= t) null else LinkBox(left + l * scale, t * scale, left + r * scale, b * scale)
    }
}
