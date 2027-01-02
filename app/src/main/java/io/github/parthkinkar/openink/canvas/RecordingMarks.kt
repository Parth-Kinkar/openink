package io.github.parthkinkar.openink.canvas

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import io.github.parthkinkar.openink.audio.InkPlayback
import io.github.parthkinkar.openink.audio.Recording
import io.github.parthkinkar.openink.model.Element
import io.github.parthkinkar.openink.model.RecordingMarkElement
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.cos
import kotlin.math.sin

/**
 * Recordings placed on a page ([RecordingMarkElement]): a pill with a microphone, the recording's name
 * and its length. The name is the recording's own, so renaming it changes every pill; what the object
 * saves is only for when the list can't be asked. Grey = its recording isn't in this notebook (any more).
 */
object RecordingMarks {
    private val known = ConcurrentHashMap<String, Recording>()
    /** Ids of the pills (not of the recordings: a copy in another notebook has none there). */
    private val gone: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Tells what [recordings] the notebook with these [elements] has (any thread). */
    fun learn(elements: List<Element>, recordings: List<Recording>) {
        recordings.forEach { known[it.id] = it }
        for (e in elements) if (e is RecordingMarkElement) {
            if (recordings.any { it.id == e.recordingId }) gone -= e.id else gone += e.id
        }
    }

    /** A recording was deleted; its pills go on saying its name from what they saved. */
    fun forget(recordingId: String) { known -= recordingId }

    fun isGone(e: RecordingMarkElement) = e.id in gone
    /** Some notebook has it. */
    fun isKnown(recordingId: String) = known.containsKey(recordingId)

    fun nameOf(e: RecordingMarkElement) = known[e.recordingId]?.name ?: e.name
    private fun lengthOf(e: RecordingMarkElement) = InkPlayback.clock(known[e.recordingId]?.durationMs ?: e.durationMs)

    // ---- Size: everything follows from the pill's height ---------------------------------------

    private const val TEXT = 0.5f
    private const val MIC_ROOM = 1.02f
    private const val GAP = 0.3f
    private const val END = 0.45f
    /** The longest name, in pill heights; longer ones are cut with "…". */
    private const val LONGEST = 10f

    private fun paint(bold: Boolean) = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = if (bold) Typeface.create("sans-serif-medium", Typeface.NORMAL) else Typeface.SANS_SERIF
    }

    /** Measured large and scaled down, so the width doesn't depend on how small the pill is. */
    private fun share(text: String, bold: Boolean) = paint(bold).apply { textSize = 100f }.measureText(text) / 100f * TEXT

    /** [name] as it's shown, and how wide (in pill heights). */
    private fun shown(name: String): Pair<String, Float> {
        val one = name.replace('\n', ' ')
        val all = share(one, true)
        if (all <= LONGEST) return one to all
        var n = one.length
        while (n > 1 && share(one.take(n).trimEnd() + "…", true) > LONGEST) n--
        val cut = one.take(n).trimEnd() + "…"
        return cut to share(cut, true)
    }

    fun widthFor(name: String, durationMs: Long, height: Float) =
        height * (MIC_ROOM + shown(name).second + GAP + share(InkPlayback.clock(durationMs), false) + END)

    private fun widthNow(e: RecordingMarkElement) =
        e.height * (MIC_ROOM + shown(nameOf(e)).second + GAP + share(lengthOf(e), false) + END)

    /** A pill for [rec] whose microphone is at ([x], [y]); [height] points high, kept left of [limit]. */
    fun place(id: String, rec: Recording, x: Float, y: Float, height: Float, limit: Float): RecordingMarkElement {
        val w = widthFor(rec.name, rec.durationMs, height)
        val left = (x - height / 2).coerceAtMost(limit - w - 2f).coerceAtLeast(0f.coerceAtMost(x - height / 2))
        return RecordingMarkElement(id, left + w / 2, y, w, height, 0f, rec.id, rec.name, rec.durationMs)
    }

    /** [e] as wide as its recording's name is now; its left end stays, unless it would leave the page at [limit]. */
    fun fitted(e: RecordingMarkElement, limit: Float): RecordingMarkElement {
        val rec = known[e.recordingId] ?: return e
        if (rec.name == e.name && rec.durationMs == e.durationMs) return e
        val w = widthFor(rec.name, rec.durationMs, e.height)
        val (cx, cy) = moved(e.cx, e.cy, e.rotation, (w - e.width) / 2)
        val over = if (e.rotation == 0f) minOf((cx + w / 2 - (limit - 2f)).coerceAtLeast(0f), (cx - w / 2).coerceAtLeast(0f)) else 0f
        return e.copy(cx = cx - over, cy = cy, width = w, name = rec.name, durationMs = rec.durationMs)
    }

    /** ([x], [y]) moved by [by] along a box turned by [degrees]. */
    internal fun moved(x: Float, y: Float, degrees: Float, by: Float): Pair<Float, Float> {
        val a = Math.toRadians(degrees.toDouble())
        return (x + by * cos(a)).toFloat() to (y + by * sin(a)).toFloat()
    }

    // ---- Drawing and finding --------------------------------------------------------------------

    private const val RED = 0xFFE5484D.toInt()

    /** The canvas is at the box centre, already turned (see ElementPainter). */
    fun draw(canvas: Canvas, e: RecordingMarkElement) {
        val h = e.height
        val off = isGone(e)
        val left = -e.width / 2
        val box = RectF(left, -h / 2, left + widthNow(e), h / 2)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (off) 0xFFECEDF0.toInt() else 0xFFFFF0F0.toInt() }
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = h * 0.045f; color = if (off) 0xFFB4B8C0.toInt() else 0xFFF0A9AB.toInt()
        }
        canvas.drawRoundRect(box, h / 2, h / 2, fill)
        box.inset(line.strokeWidth / 2, line.strokeWidth / 2)
        canvas.drawRoundRect(box, box.height() / 2, box.height() / 2, line)
        drawMic(canvas, left + h * 0.55f, h, if (off) 0xFF8A8F99.toInt() else RED, off)

        val (name, wide) = shown(nameOf(e))
        val words = paint(true).apply { textSize = h * TEXT; color = if (off) 0xFF7B808A.toInt() else 0xFF2A2C33.toInt() }
        val base = -(words.ascent() + words.descent()) / 2
        canvas.drawText(name, left + h * MIC_ROOM, base, words)
        val time = paint(false).apply { textSize = h * TEXT; color = if (off) 0xFF9A9FA8.toInt() else 0xFF7A5A5C.toInt() }
        canvas.drawText(lengthOf(e), left + h * (MIC_ROOM + wide + GAP), base, time)
    }

    private fun drawMic(canvas: Canvas, x: Float, h: Float, argb: Int, crossed: Boolean) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = argb; strokeCap = Paint.Cap.ROUND; strokeWidth = h * 0.06f }
        canvas.drawRoundRect(RectF(x - h * 0.1f, -h * 0.3f, x + h * 0.1f, h * 0.08f), h * 0.1f, h * 0.1f, p)
        p.style = Paint.Style.STROKE
        canvas.drawArc(RectF(x - h * 0.19f, -h * 0.2f, x + h * 0.19f, h * 0.17f), 0f, 180f, false, p)
        canvas.drawLine(x, h * 0.17f, x, h * 0.29f, p)
        canvas.drawLine(x - h * 0.1f, h * 0.29f, x + h * 0.1f, h * 0.29f, p)
        if (crossed) canvas.drawLine(x - h * 0.24f, -h * 0.28f, x + h * 0.24f, h * 0.28f, p)
    }

    /** The pill at (x, y) (region coordinates), with [slop] extra reach; [elements] topmost first. */
    fun hit(elements: List<Element>, x: Float, y: Float, slop: Float): RecordingMarkElement? = elements.firstOrNull { e ->
        e is RecordingMarkElement && run {
            val a = Math.toRadians(-e.rotation.toDouble())
            val dx = x - e.cx
            val dy = y - e.cy
            val lx = (dx * cos(a) - dy * sin(a)).toFloat() + e.width / 2
            val ly = (dx * sin(a) + dy * cos(a)).toFloat()
            lx >= -slop && lx <= widthNow(e) + slop && ly >= -e.height / 2 - slop && ly <= e.height / 2 + slop
        }
    } as RecordingMarkElement?
}
