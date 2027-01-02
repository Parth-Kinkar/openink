package io.github.parthkinkar.openink.canvas

import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import io.github.parthkinkar.openink.model.*
import kotlin.math.cos
import kotlin.math.sin

/** Page-local content geometry. The model's bounds include hidden and locked objects. */
internal object PageResizeContent {
    private val invalid = PageResize.Bounds(Float.NaN, Float.NaN, Float.NaN, Float.NaN)

    fun bounds(strokes: List<Stroke>, elements: List<Element>): PageResize.Bounds? {
        var result: PageResize.Bounds? = null
        fun add(b: PageResize.Bounds) { result = if (!b.finite) invalid else result?.union(b) ?: b }
        for (s in strokes) {
            val b = s.shape.computeBoundingBox()
            if (b == null) { if (s.inputs.size != 0) return invalid; continue }
            add(PageResize.Bounds(b.xMin, b.yMin, b.xMax, b.yMax))
        }
        for (e in elements) add(elementBounds(e))
        return result
    }

    /** Conservative painted bounds, including rotated boxes, half-width shape borders, open sticky
     * paper, link badges and the area of a missing-font text box. */
    private fun elementBounds(e: Element): PageResize.Bounds {
        if (!listOf(e.cx, e.cy, e.width, e.height, e.rotation).all { it.isFinite() } || e.width < 0f || e.height < 0f) return invalid
        val a = Math.toRadians(e.rotation.toDouble())
        val c = cos(a).toFloat()
        val s = sin(a).toFloat()
        var out: PageResize.Bounds? = null
        fun point(x: Float, y: Float, pad: Float) {
            val px = e.cx + x*c - y*s
            val py = e.cy + x*s + y*c
            val b = PageResize.Bounds(px - pad, py - pad, px + pad, py + pad)
            out = out?.union(b) ?: b
        }
        fun box(l: Float, t: Float, r: Float, b: Float, pad: Float = 0f) {
            point(l,t,pad); point(l,b,pad); point(r,t,pad); point(r,b,pad)
        }
        val hw = e.width / 2
        val hh = e.height / 2
        when (e) {
            is ShapeElement -> {
                val pad = e.strokeWidth.coerceAtLeast(0f) / 2
                box(-hw,-hh,hw,hh,pad)
                ShapeOutlines.of(e).forEach { outline -> outline.parts.forEach { part -> part.forEach { p -> point(p.x,p.y,pad) } } }
                if (e.shape == ShapeKind.ARROW || e.shape == ShapeKind.DOUBLE_ARROW) {
                    val head = (e.strokeWidth * 4).coerceAtLeast(6f)
                    box(hw-head,-head*0.6f,hw,head*0.6f,pad)
                    if (e.shape == ShapeKind.DOUBLE_ARROW) box(-hw,-head*0.6f,-hw+head,head*0.6f,pad)
                }
            }
            is TextElement -> {
                val pad = if (TextMeasure.plain(e)) 0f else e.fontSize.coerceAtLeast(0f) / 2
                val missing = OwnFonts.idOf(e.font) != null && OwnFonts.typeface(e.font) == null
                val bottom = if (missing) maxOf(hh, -hh + TextMeasure.boxLayout(e,e.width,emptyList()).height + 2*TextMeasure.PAD) else hh
                box(-hw-pad,-hh-pad,hw+pad,bottom+pad)
            }
            is TableElement -> {
                val pad = maxOf(e.borderWidth, e.outerBorderWidth, e.cells.maxOfOrNull { it.borderWidth ?: 0f } ?: 0f) / 2
                box(-hw,-hh,hw,hh,pad.coerceAtLeast(0f))
            }
            is StickyElement -> {
                box(-hw,-hh,hw,hh)
                if (e.folded) box(-hw,-hh,-hw+e.openWidth,-hh+e.openHeight)
            }
            is LinkMarkElement -> {
                box(-hw,-hh,hw,hh)
                point(e.circleX,e.circleY,e.markSize.coerceAtLeast(0f)/2+1f)
            }
            is TaskMarkElement -> {
                box(-hw,-hh,hw,hh)
                point(e.circleX,e.circleY,e.markSize.coerceAtLeast(0f)/2+1f)
            }
            else -> box(-hw,-hh,hw,hh)
        }
        return out ?: invalid
    }

    /** Preserve every brush input and every extra mark (layer, lock, link, cell, recording, date). */
    @OptIn(androidx.ink.brush.ExperimentalInkCustomBrushApi::class)
    fun translate(stroke: Stroke, dx: Float, dy: Float): Stroke? {
        if (dx == 0f && dy == 0f) return stroke
        return runCatching {
            val scratch = StrokeInput()
            val batch = MutableStrokeInputBatch()
            for (i in 0 until stroke.inputs.size) {
                stroke.inputs.populate(i, scratch)
                batch.add(StrokeInput.create(x = scratch.x + dx, y = scratch.y + dy,
                    elapsedTimeMillis = scratch.elapsedTimeMillis, toolType = scratch.toolType,
                    strokeUnitLengthCm = scratch.strokeUnitLengthCm, pressure = scratch.pressure,
                    tiltRadians = scratch.tiltRadians, orientationRadians = scratch.orientationRadians))
            }
            check(batch.size == stroke.inputs.size)
            batch.setNoiseSeed(stroke.inputs.getNoiseSeed())
            InkMarks.carry(stroke, Stroke(stroke.brush, batch))
        }.getOrNull()
    }

    /** Do not use placed(): a move must preserve every non-coordinate field exactly. */
    fun translate(e: Element, dx: Float, dy: Float): Element {
        if (dx == 0f && dy == 0f) return e
        val x = e.cx + dx
        val y = e.cy + dy
        return when (e) {
            is ImageElement -> e.copy(cx=x,cy=y)
            is TextElement -> e.copy(cx=x,cy=y)
            is ShapeElement -> e.copy(cx=x,cy=y)
            is TapeElement -> e.copy(cx=x,cy=y)
            is StickyElement -> e.copy(cx=x,cy=y)
            is TableElement -> e.copy(cx=x,cy=y)
            is PdfPageElement -> e.copy(cx=x,cy=y)
            is TaskMarkElement -> e.copy(cx=x,cy=y)
            is LinkMarkElement -> e.copy(cx=x,cy=y)
            is RecordingMarkElement -> e.copy(cx=x,cy=y)
        }
    }
}
