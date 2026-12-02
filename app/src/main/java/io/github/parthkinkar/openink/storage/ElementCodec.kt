package io.github.parthkinkar.openink.storage

import io.github.parthkinkar.openink.model.Element
import io.github.parthkinkar.openink.model.ImageElement
import io.github.parthkinkar.openink.model.PdfPageElement
import io.github.parthkinkar.openink.model.ShapeElement
import io.github.parthkinkar.openink.model.ShapeKind
import io.github.parthkinkar.openink.model.TextElement
import org.json.JSONArray
import org.json.JSONObject

/**
 * Elements ↔ JSON (`<region>.objects.json`). Plain JSON so the files stay readable and easy to
 * evolve; an unknown "type" (from a newer app version) is skipped rather than failing the page.
 */
object ElementCodec {
    private const val VERSION = 1

    fun encode(elements: List<Element>): String = JSONObject()
        .put("version", VERSION)
        .put("elements", JSONArray(elements.map(::toJson)))
        .toString()

    fun decode(text: String): List<Element> =
        JSONObject(text).optJSONArray("elements").objects().mapNotNull(::fromJson)

    private fun toJson(e: Element): JSONObject {
        val o = JSONObject()
            .put("id", e.id)
            .put("cx", e.cx.toDouble()).put("cy", e.cy.toDouble())
            .put("w", e.width.toDouble()).put("h", e.height.toDouble())
            .put("rot", e.rotation.toDouble())
        when (e) {
            is ImageElement -> o.put("type", "image").put("asset", e.asset)
            is TextElement -> o.put("type", "text").put("text", e.text)
                .put("fontSize", e.fontSize.toDouble()).put("color", e.colorArgb)
                .put("font", e.font).put("bold", e.bold).put("italic", e.italic)
                .put("underline", e.underline).put("strike", e.strike).put("align", e.align)
                .put("background", e.backgroundArgb ?: JSONObject.NULL)
            is ShapeElement -> o.put("type", "shape").put("shape", e.shape.name)
                .put("stroke", e.strokeArgb).put("strokeWidth", e.strokeWidth.toDouble())
                .put("fill", e.fillArgb ?: JSONObject.NULL).put("lineStyle", e.lineStyle)
            is PdfPageElement -> o.put("type", "pdfPage").put("asset", e.asset).put("page", e.pageIndex)
        }
        return o
    }

    private fun fromJson(o: JSONObject): Element? {
        val id = o.getString("id")
        val cx = o.getDouble("cx").toFloat()
        val cy = o.getDouble("cy").toFloat()
        val w = o.getDouble("w").toFloat()
        val h = o.getDouble("h").toFloat()
        val rot = o.optDouble("rot", 0.0).toFloat()
        return when (o.optString("type")) {
            "image" -> ImageElement(id, cx, cy, w, h, rot, o.getString("asset"))
            "text" -> TextElement(
                id, cx, cy, w, h, rot, o.optString("text"), o.optDouble("fontSize", 16.0).toFloat(), o.optInt("color"),
                font = o.optString("font", "SANS"), bold = o.optBoolean("bold"), italic = o.optBoolean("italic"),
                underline = o.optBoolean("underline"), strike = o.optBoolean("strike"), align = o.optString("align", "LEFT"),
                backgroundArgb = if (o.isNull("background")) null else o.optInt("background"),
            )
            "shape" -> ShapeElement(
                id, cx, cy, w, h, rot,
                shape = ShapeKind.entries.firstOrNull { it.name == o.optString("shape") } ?: ShapeKind.RECTANGLE,
                strokeArgb = o.optInt("stroke"),
                strokeWidth = o.optDouble("strokeWidth", 1.5).toFloat(),
                fillArgb = if (o.isNull("fill")) null else o.optInt("fill"),
                lineStyle = o.optString("lineStyle", "SOLID"),
            )
            "pdfPage" -> PdfPageElement(id, cx, cy, w, h, rot, o.getString("asset"), o.optInt("page"))
            else -> null
        }
    }
}
