package io.github.parthkinkar.openink.storage

import io.github.parthkinkar.openink.model.Element
import io.github.parthkinkar.openink.model.ImageElement
import io.github.parthkinkar.openink.model.PdfPageElement
import io.github.parthkinkar.openink.model.ShapeElement
import io.github.parthkinkar.openink.model.ShapeKind
import io.github.parthkinkar.openink.model.StickyElement
import io.github.parthkinkar.openink.model.TableCell
import io.github.parthkinkar.openink.model.TableElement
import io.github.parthkinkar.openink.model.TextElement
import org.json.JSONArray
import org.json.JSONObject

/**
 * Elements ↔ JSON (`<region>.objects.json`). Plain JSON so the files stay readable and easy to
 * evolve; an unknown "type" (from a newer app version) is skipped rather than failing the page.
 */
object ElementCodec {
    /** The JSON type of a link badge (also searched for in files, to skip those without links). */
    const val LINK_MARK = "linkMark"
    private const val VERSION = 1

    fun encode(elements: List<Element>): String = JSONObject()
        .put("version", VERSION)
        .put("elements", JSONArray(elements.map(::toJson)))
        .toString()

    fun decode(text: String): List<Element> =
        JSONObject(text).optJSONArray("elements").objects().mapNotNull(::fromJson)

    private fun toJson(e: Element): JSONObject {
        // Folded notes are stored with their open size, so older versions just show them open.
        if (e is StickyElement && e.folded) return toJson(e.opened()).put("folded", true)
        val o = JSONObject()
            .put("id", e.id)
            .put("cx", e.cx.toDouble()).put("cy", e.cy.toDouble())
            .put("w", e.width.toDouble()).put("h", e.height.toDouble())
            .put("rot", e.rotation.toDouble())
        when (e) {
            is ImageElement -> o.put("type", "image").put("asset", e.asset)
                .put("borderWidth", e.borderWidth.toDouble()).put("borderColor", e.borderArgb)
                .put("cornerRadius", e.cornerRadius.toDouble()).put("opacity", e.opacity.toDouble())
                .put("crop", JSONArray(listOf(e.cropLeft.toDouble(), e.cropTop.toDouble(), e.cropRight.toDouble(), e.cropBottom.toDouble())))
            is TextElement -> o.put("type", "text").put("text", e.text)
                .put("fontSize", e.fontSize.toDouble()).put("color", e.colorArgb)
                .put("font", e.font).put("bold", e.bold).put("italic", e.italic)
                .put("underline", e.underline).put("strike", e.strike).put("align", e.align)
                .put("background", e.backgroundArgb ?: JSONObject.NULL)
            is ShapeElement -> o.put("type", "shape").put("shape", e.shape.name)
                .put("stroke", e.strokeArgb).put("strokeWidth", e.strokeWidth.toDouble())
                .put("fill", e.fillArgb ?: JSONObject.NULL).put("lineStyle", e.lineStyle)
            is StickyElement -> o.put("type", "sticky").put("text", e.text)
                .put("fontSize", e.fontSize.toDouble()).put("color", e.textArgb).put("fill", e.fillArgb)
                .put("baseHeight", e.baseHeight.toDouble())
                .put("bold", e.bold).put("italic", e.italic).put("underline", e.underline).put("strike", e.strike)
                .put("align", e.align).put("valign", e.valign)
            is TableElement -> o.put("type", "table")
                .put("cols", JSONArray(e.colWidths.map { it.toDouble() })).put("rows", JSONArray(e.rowHeights.map { it.toDouble() }))
                .put("cells", JSONArray(e.cells.map { c ->
                    JSONObject().put("t", c.text).put("fill", c.fillArgb ?: JSONObject.NULL).put("color", c.textArgb ?: JSONObject.NULL)
                        .put("bold", c.bold).put("align", c.align)
                        .put("size", c.fontSize?.toDouble() ?: JSONObject.NULL).put("font", c.font ?: JSONObject.NULL)
                        .put("italic", c.italic).put("underline", c.underline).put("strike", c.strike)
                }))
                .put("headerRow", e.headerRow).put("headerColumn", e.headerColumn)
                .put("border", e.borderWidth.toDouble()).put("borderColor", e.borderArgb).put("outer", e.outerBorderWidth.toDouble())
                .put("fill", e.fillArgb ?: JSONObject.NULL).put("fontSize", e.fontSize.toDouble()).put("color", e.textArgb)
                .put("font", e.font)
            is PdfPageElement -> o.put("type", "pdfPage").put("asset", e.asset).put("page", e.pageIndex)
            is io.github.parthkinkar.openink.model.TaskMarkElement -> o.put("type", "taskMark").put("task", e.taskId).put("mark", e.markSize.toDouble())
            is io.github.parthkinkar.openink.model.LinkMarkElement -> o.put("type", LINK_MARK).put("target", e.targetNotebookId).put("targetPage", e.targetPageId).put("mark", e.markSize.toDouble()).apply { e.targetY?.let { put("targetY", it.toDouble()) } }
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
            "image" -> {
                val crop = o.optJSONArray("crop")
                fun c(i: Int, default: Double) = crop?.optDouble(i, default)?.toFloat() ?: default.toFloat()
                ImageElement(
                    id, cx, cy, w, h, rot, o.getString("asset"),
                    borderWidth = o.optDouble("borderWidth", 0.0).toFloat(),
                    borderArgb = o.optInt("borderColor", 0xFF1B1B1F.toInt()),
                    cornerRadius = o.optDouble("cornerRadius", 0.0).toFloat(),
                    opacity = o.optDouble("opacity", 1.0).toFloat(),
                    cropLeft = c(0, 0.0), cropTop = c(1, 0.0), cropRight = c(2, 1.0), cropBottom = c(3, 1.0),
                )
            }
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
            "sticky" -> StickyElement(
                id, cx, cy, w, h, rot, o.optString("text"), o.optDouble("fontSize", 16.0).toFloat(),
                textArgb = o.optInt("color", 0xFF1B1B1F.toInt()), fillArgb = o.optInt("fill", 0xFFFFE08A.toInt()),
                baseHeight = o.optDouble("baseHeight", h.toDouble()).toFloat(),
                bold = o.optBoolean("bold"), italic = o.optBoolean("italic"),
                underline = o.optBoolean("underline"), strike = o.optBoolean("strike"),
                align = o.optString("align", "LEFT"), valign = o.optString("valign", "TOP"),
            ).let { if (o.optBoolean("folded")) it.fold() else it }
            "table" -> {
                fun floats(key: String) = o.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.getDouble(it).toFloat() } }.orEmpty()
                val cols = floats("cols").ifEmpty { listOf(1f) }
                val rows = floats("rows").ifEmpty { listOf(1f) }
                val cells = o.optJSONArray("cells").objects().map { c ->
                    TableCell(
                        c.optString("t"), if (c.isNull("fill")) null else c.optInt("fill"), if (c.isNull("color")) null else c.optInt("color"),
                        c.optBoolean("bold"), c.optString("align", "LEFT"),
                        fontSize = if (c.isNull("size") || !c.has("size")) null else c.optDouble("size").toFloat(),
                        font = if (c.isNull("font") || !c.has("font")) null else c.optString("font"),
                        italic = c.optBoolean("italic"), underline = c.optBoolean("underline"), strike = c.optBoolean("strike"),
                    )
                }
                TableElement(
                    id, cx, cy, w, h, rot, cols, rows,
                    cells = List(rows.size * cols.size) { cells.getOrElse(it) { TableCell() } },
                    headerRow = o.optBoolean("headerRow", true), headerColumn = o.optBoolean("headerColumn"),
                    borderWidth = o.optDouble("border", 1.0).toFloat(), borderArgb = o.optInt("borderColor", 0xFF5C6370.toInt()),
                    outerBorderWidth = o.optDouble("outer", 1.5).toFloat(),
                    fillArgb = if (o.isNull("fill")) null else o.optInt("fill"),
                    fontSize = o.optDouble("fontSize", 12.0).toFloat(), textArgb = o.optInt("color", 0xFF1B1B1F.toInt()),
                    font = o.optString("font", "SANS"),
                )
            }
            "pdfPage" -> PdfPageElement(id, cx, cy, w, h, rot, o.getString("asset"), o.optInt("page"))
            "taskMark" -> io.github.parthkinkar.openink.model.TaskMarkElement(id, cx, cy, w, h, rot, o.getString("task"), o.optDouble("mark", 14.0).toFloat())
            LINK_MARK -> io.github.parthkinkar.openink.model.LinkMarkElement(id, cx, cy, w, h, rot, o.getString("target"), if (o.isNull("targetPage")) null else o.getString("targetPage"), o.optDouble("mark", 14.0).toFloat(), if (o.has("targetY")) o.getDouble("targetY").toFloat() else null)
            else -> null
        }
    }
}
