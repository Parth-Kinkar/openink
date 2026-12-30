package io.github.parthkinkar.openink.ui

import kotlin.math.abs
import kotlin.math.roundToInt

/** A colour as hue (0–360), saturation and brightness (0–1). */
internal data class Hsv(val hue: Float, val sat: Float, val value: Float)

/** The colour picker's sums: hex, RGB, hue, the grid, the last colours used and opacity. No Android here. */
internal object ColorValues {
    /** So many colours are remembered. */
    const val MAX_RECENT = 10
    const val GRID_COLUMNS = 12
    private const val GRID_ROWS = 10

    fun rgb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)

    /** Red, green and blue, 0–255. */
    fun parts(argb: Int): List<Int> = listOf((argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF)

    fun solid(argb: Int): Int = argb or (0xFF shl 24)

    fun hsv(argb: Int): Hsv {
        val (r, g, b) = parts(argb).map { it / 255f }
        val max = maxOf(r, g, b)
        val d = max - minOf(r, g, b)
        val hue = when {
            d == 0f -> 0f
            max == r -> 60f * ((g - b) / d)
            max == g -> 60f * ((b - r) / d + 2f)
            else -> 60f * ((r - g) / d + 4f)
        }
        return Hsv((hue + 360f) % 360f, if (max == 0f) 0f else d / max, max)
    }

    fun rgb(c: Hsv): Int {
        val h = ((c.hue % 360f) + 360f) % 360f / 60f
        val v = c.value.coerceIn(0f, 1f)
        val chroma = v * c.sat.coerceIn(0f, 1f)
        val x = chroma * (1f - abs(h % 2f - 1f))
        val m = v - chroma
        val (r, g, b) = when (h.toInt()) {
            0 -> Triple(chroma, x, 0f)
            1 -> Triple(x, chroma, 0f)
            2 -> Triple(0f, chroma, x)
            3 -> Triple(0f, x, chroma)
            4 -> Triple(x, 0f, chroma)
            else -> Triple(chroma, 0f, x)
        }
        return rgb(((r + m) * 255).roundToInt(), ((g + m) * 255).roundToInt(), ((b + m) * 255).roundToInt())
    }

    /** "#00CDFF". */
    fun hex(argb: Int): String = "#%06X".format(argb and 0xFFFFFF)

    /** What may stand in the HEX field: # and up to six digits, whatever was typed or pasted. */
    fun typedHex(text: String): String = "#" + text.uppercase().removePrefix("#").filter { it in "0123456789ABCDEF" }.take(6)

    /** The colour of a complete hex number (six digits), else null. */
    fun fromHex(text: String): Int? = typedHex(text).drop(1).takeIf { it.length == 6 }?.let { solid(it.toInt(16)) }

    /** What may stand in a red, green or blue field: up to three digits, at most 255. */
    fun typedPart(text: String): String = text.filter { it.isDigit() }.take(3).let { d -> if (d.isEmpty()) d else d.toInt().coerceAtMost(255).toString() }

    /** Colours to pick from, row by row: greys, then twelve hues from dark to light. */
    val grid: List<List<Int>> = buildList {
        add(List(GRID_COLUMNS) { i -> (255 * (GRID_COLUMNS - 1 - i) / (GRID_COLUMNS - 1f)).roundToInt().let { rgb(it, it, it) } })
        for (row in 1 until GRID_ROWS) {
            val light = 0.16f + 0.76f * (row - 1) / (GRID_ROWS - 2)
            add(List(GRID_COLUMNS) { i -> fromLight(i * 360f / GRID_COLUMNS, 0.88f, light) })
        }
    }

    /** Hue, saturation and lightness (how near to white) as a colour. */
    private fun fromLight(hue: Float, sat: Float, light: Float): Int {
        val v = light + sat * minOf(light, 1f - light)
        return rgb(Hsv(hue, if (v == 0f) 0f else 2f * (1f - light / v), v))
    }

    /** [recents], newest first, after [argb] was used. */
    fun used(recents: List<Int>, argb: Int): List<Int> = (listOf(solid(argb)) + recents.filter { it != solid(argb) }).take(MAX_RECENT)

    fun percent(argb: Int): Int = ((argb ushr 24) / 2.55f).roundToInt()

    /** [argb], [percent] % opaque. */
    fun faded(argb: Int, percent: Int): Int = (argb and 0xFFFFFF) or ((percent.coerceIn(0, 100) * 2.55f).roundToInt() shl 24)

    /** [picked] as see-through as [before] was; a colour that couldn't be seen at all doesn't pass that on. */
    fun fadedLike(picked: Int, before: Int?): Int = (picked and 0xFFFFFF) or ((before?.ushr(24)?.takeIf { it > 0 } ?: 255) shl 24)
}
