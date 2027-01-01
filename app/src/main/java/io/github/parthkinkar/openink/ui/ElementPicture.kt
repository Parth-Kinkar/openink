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
 * A library element's or a copy's picture, on a tile, or [on] another colour. What would be lost on it, such as light ink
 * on a white tile, gets a thin edge that follows its shape; plain dark writing on a dark tile is shown
 * light, as the page does at night.
 */
@Composable
internal fun ElementPicture(bitmap: Bitmap, name: String, modifier: Modifier, on: Color = elementPaper()) {
    val paper = on.toArgb()
    val light = remember(bitmap, paper) { PictureLook.lit(bitmap, paper) }
    val picture = remember(bitmap, light) { (light ?: bitmap).asImageBitmap() }
    val lost = remember(bitmap, paper) { light == null && PictureLook.isLost(bitmap, paper) }
    val edge = ColorFilter.tint(Color(0xFF8E93A3))
    Canvas(if (name.isEmpty()) modifier else modifier.semantics { contentDescription = name }) {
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
@Composable
internal fun elementPaper(): Color = if (LocalDarkUi.current) Oi.colors.field else Color.White

private const val EDGE_STEPS = 12

/** Whether a picture can be seen on a colour. */
internal object PictureLook {
    /** At most about this many pixels are looked at in each direction. */
    private const val STEPS = 200

    /** Hardware pictures can't be read. */
    private fun readable(bitmap: Bitmap): Bitmap? = if (bitmap.config == Bitmap.Config.HARDWARE) bitmap.copy(Bitmap.Config.ARGB_8888, false) else bitmap

    /** [bitmap] in light ink, if it's nothing but dark, colourless ink on a dark [back]; otherwise null. */
    fun lit(bitmap: Bitmap, back: Int): Bitmap? {
        if (luminance(back) > 0.2 || bitmap.width <= 0 || bitmap.height <= 0) return null
        val from = readable(bitmap) ?: return null
        val pixels = IntArray(from.width * from.height)
        from.getPixels(pixels, 0, from.width, 0, 0, from.width, from.height)
        return if (lighten(pixels)) Bitmap.createBitmap(pixels, from.width, from.height, Bitmap.Config.ARGB_8888) else null
    }

    /** Turns dark ink light; a few coloured spots stay as they are. False, and nothing is changed, if there's more than that: colours, or a picture that fills its box. */
    fun lighten(pixels: IntArray): Boolean {
        var drawn = 0
        var dark = 0
        for (p in pixels) {
            if ((p ushr 24) < 64) continue
            drawn++
            if (isDarkInk(p)) dark++
        }
        if (drawn == 0 || drawn > pixels.size * 0.7f || dark < drawn * 0.95f) return false
        for (i in pixels.indices) {
            val p = pixels[i]
            if (p ushr 24 == 0 || !isDarkInk(p)) continue
            fun turned(shift: Int) = (0xF0 - ((p shr shift) and 0xFF)).coerceIn(0, 255) shl shift
            pixels[i] = (p and 0xFF000000.toInt()) or turned(16) or turned(8) or turned(0)
        }
        return true
    }

    private fun isDarkInk(p: Int): Boolean {
        val r = (p shr 16) and 0xFF
        val g = (p shr 8) and 0xFF
        val b = p and 0xFF
        return maxOf(r, g, b) < 96 && maxOf(r, g, b) - minOf(r, g, b) < 40
    }

    fun isLost(bitmap: Bitmap, back: Int): Boolean {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return false
        val readable = readable(bitmap) ?: return false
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
