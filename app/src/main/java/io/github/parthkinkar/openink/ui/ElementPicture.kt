package io.github.parthkinkar.openink.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A library element's picture, for a white tile ([ELEMENT_PAPER]) in both themes: like the paper it goes
 * on, and like the clipboard panel. What would be lost on white, such as ink for dark paper, gets a
 * thin edge that follows its shape.
 */
@Composable
internal fun ElementPicture(bitmap: Bitmap, name: String, modifier: Modifier) {
    val picture = remember(bitmap) { bitmap.asImageBitmap() }
    val lost = remember(bitmap) { PictureLook.isLost(bitmap, ELEMENT_PAPER.toArgb()) }
    val edge = ColorFilter.tint(Color(0xFF8E93A3))
    Canvas(modifier.semantics { contentDescription = name }) {
        if (picture.width <= 0 || picture.height <= 0) return@Canvas
        val scale = min(size.width / picture.width, size.height / picture.height)
        val shown = IntSize(max(1, (picture.width * scale).roundToInt()), max(1, (picture.height * scale).roundToInt()))
        val x = (size.width - shown.width) / 2
        val y = (size.height - shown.height) / 2
        if (lost) {
            val r = 1.2.dp.toPx()
            for (i in 0 until EDGE_STEPS) {
                val a = 2 * Math.PI * i / EDGE_STEPS
                val at = IntOffset((x + r * cos(a)).roundToInt(), (y + r * sin(a)).roundToInt())
                drawImage(picture, dstOffset = at, dstSize = shown, colorFilter = edge, filterQuality = FilterQuality.Medium)
            }
        }
        drawImage(picture, dstOffset = IntOffset(x.roundToInt(), y.roundToInt()), dstSize = shown, filterQuality = FilterQuality.Medium)
    }
}

/** Behind the pictures of library elements. */
internal val ELEMENT_PAPER = Color.White

private const val EDGE_STEPS = 12

/** Whether a picture can be seen on a colour. */
internal object PictureLook {
    /** At most about this many pixels are looked at in each direction. */
    private const val STEPS = 200

    fun isLost(bitmap: Bitmap, back: Int): Boolean {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return false
        // Hardware pictures can't be read.
        val readable = if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return false else bitmap
        val step = (max(w, h) + STEPS - 1) / STEPS
        val across = (w + step - 1) / step
        val down = (h + step - 1) / step
        val row = IntArray(w)
        val pixels = IntArray(across * down)
        for (j in 0 until down) {
            readable.getPixels(row, 0, w, 0, j * step, w, 1)
            for (i in 0 until across) pixels[j * across + i] = row[i * step]
        }
        return isLost(pixels, across, back)
    }

    /**
     * Whether much of the outer edge of what's drawn is hardly seen on [back]; [pixels] in rows of
     * [across], not premultiplied. What's inside a shape doesn't matter, and neither does a picture
     * that fills its box, such as a photo.
     */
    fun isLost(pixels: IntArray, across: Int, back: Int): Boolean {
        fun drawn(i: Int) = (pixels[i] ushr 24) >= 64
        var edge = 0
        var weak = 0
        for (i in pixels.indices) {
            if (!drawn(i)) continue
            val x = i % across
            val open = x > 0 && !drawn(i - 1) || x < across - 1 && !drawn(i + 1) || i >= across && !drawn(i - across) || i + across < pixels.size && !drawn(i + across)
            if (!open) continue
            edge++
            if (isLike(pixels[i], back)) weak++
        }
        return weak > edge * 0.35f
    }

    /** Hard to tell apart: about as bright, and no clearly different colour. */
    private fun isLike(a: Int, b: Int): Boolean {
        for (shift in intArrayOf(16, 8, 0)) if (abs(((a shr shift) and 0xFF) - ((b shr shift) and 0xFF)) > 90) return false
        val p = luminance(a)
        val q = luminance(b)
        return (max(p, q) + 0.05) / (min(p, q) + 0.05) < 2.0
    }

    private fun luminance(argb: Int): Double {
        fun linear(c: Int) = (c / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * linear((argb shr 16) and 0xFF) + 0.7152 * linear((argb shr 8) and 0xFF) + 0.0722 * linear(argb and 0xFF)
    }
}
