package io.github.parthkinkar.openink.storage

import io.github.parthkinkar.openink.audio.InkMark
import io.github.parthkinkar.openink.model.TapeElement
import io.github.parthkinkar.openink.model.TapePattern
import io.github.parthkinkar.openink.model.Element
import io.github.parthkinkar.openink.model.ImageElement
import io.github.parthkinkar.openink.model.PdfPageElement
import io.github.parthkinkar.openink.model.ShapeElement
import io.github.parthkinkar.openink.model.ShapeKind
import io.github.parthkinkar.openink.model.LinkBox
import io.github.parthkinkar.openink.model.PassageLink
import io.github.parthkinkar.openink.model.StickyElement
import io.github.parthkinkar.openink.model.TableCell
import io.github.parthkinkar.openink.model.TableElement
import io.github.parthkinkar.openink.model.TableMerge
import io.github.parthkinkar.openink.model.TextElement
import io.github.parthkinkar.openink.model.NOTES_LAYER_ID
import io.github.parthkinkar.openink.model.isLayerId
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
        JSONObject(text).optJSONArray("elements").objects().mapNotNull { o -> fromJson(o)?.withLock(o.optBoolean("locked")) }

    private fun toJson(e: Element): JSONObject {
        // Folded notes are stored with their open size, so older versions just show them open.
        if (e is StickyElement && e.folded) return toJson(e.opened()).put("folded", true)
        val o = JSONObject()
            .put("id", e.id)
            .put("cx", e.cx.toDouble()).put("cy", e.cy.toDouble())
            .put("w", e.width.toDouble()).put("h", e.height.toDouble())
            .put("rot", e.rotation.toDouble())
            .apply { if (e.locked) put("locked", true) }
        when (e) {
            is TapeElement -> o.put("type", "tape").put("color", e.opaqueColor).put("pattern", e.pattern.name)
            is ImageElement -> o.put("type", "image").put("asset", e.asset)
                .put("borderWidth", e.borderWidth.toDouble()).put("borderColor", e.borderArgb)
                .put("cornerRadius", e.cornerRadius.toDouble()).put("opacity", e.opacity.toDouble())
                .put("crop", JSONArray(listOf(e.cropLeft.toDouble(), e.cropTop.toDouble(), e.cropRight.toDouble(), e.cropBottom.toDouble())))
                .apply { if (e.mirrored) put("mirrored", true) }
            is TextElement -> o.put("type", "text").put("text", e.text)
                .put("fontSize", e.fontSize.toDouble()).put("color", e.colorArgb)
                .put("font", e.font).put("bold", e.bold).put("italic", e.italic)
                .put("underline", e.underline).put("strike", e.strike).put("align", e.align)
                .put("background", e.backgroundArgb ?: JSONObject.NULL)
                .apply {
                    if (e.lineSpacing != 1f) put("lineSpacing", e.lineSpacing.toDouble())
                    if (e.wordSpacing != 0f) put("wordSpacing", e.wordSpacing.toDouble())
                    if (e.letterSpacing != 0f) put("letterSpacing", e.letterSpacing.toDouble())
                    if (e.snap) put("snap", true)
                    if (e.lineHeight != 0f) put("lineHeight", e.lineHeight.toDouble())
                }
            is ShapeElement -> o.put("type", "shape").put("shape", e.shape.name)
                .put("stroke", e.strokeArgb).put("strokeWidth", e.strokeWidth.toDouble())
                .put("fill", e.fillArgb ?: JSONObject.NULL).put("lineStyle", e.lineStyle)
                .apply {
                    if (e.points.isNotEmpty()) put("points", JSONArray(e.points.map { it.toDouble() }))
                    if (e.mirrored) put("mirrored", true)
                    if (e.cornerRadius > 0f) put("cornerRadius", e.cornerRadius.toDouble())
                    if (e.byPen) put("byPen", true)
                    e.moment?.let { put("recording", it.recording).put("recordedAt", it.ms) }
                }
            is StickyElement -> o.put("type", "sticky").put("text", e.text)
                .put("fontSize", e.fontSize.toDouble()).put("color", e.textArgb).put("fill", e.fillArgb)
                .put("baseHeight", e.baseHeight.toDouble())
                .put("bold", e.bold).put("italic", e.italic).put("underline", e.underline).put("strike", e.strike)
                .put("align", e.align).put("valign", e.valign)
                .apply {
                    if (e.createdAt != 0L) put("created", e.createdAt)
                    // Handwriting itself, including its reference width, lives only in notes/<id>.ink.
                    if (e.writeMode) put("writeMode", true)
                    e.link?.let { l ->
                        put("link", JSONObject().put("region", l.region).put("text", l.text).put("boxes", JSONArray(l.boxes.flatMap { b -> listOf(b.left, b.top, b.right, b.bottom).map { it.toDouble() } })))
                    }
                }
            is TableElement -> o.put("type", "table")
                .put("cols", JSONArray(e.colWidths.map { it.toDouble() })).put("rows", JSONArray(e.rowHeights.map { it.toDouble() }))
                .put("cells", JSONArray(e.cells.map { c ->
                    JSONObject().put("t", c.text).put("fill", c.fillArgb ?: JSONObject.NULL).put("color", c.textArgb ?: JSONObject.NULL)
                        .put("bold", c.bold).put("align", c.align)
                        .put("size", c.fontSize?.toDouble() ?: JSONObject.NULL).put("font", c.font ?: JSONObject.NULL)
                        .put("italic", c.italic).put("underline", c.underline).put("strike", c.strike).apply {
                            c.borderArgb?.let { put("lineColor", it) }
                            c.borderWidth?.let { put("line", it.toDouble()) }
                        }
                }))
                .put("headerRow", e.headerRow).put("headerColumn", e.headerColumn)
                .apply { if (e.headerBottom) put("headerBottom", true); if (e.headerRight) put("headerRight", true) }
                .put("border", e.borderWidth.toDouble()).put("borderColor", e.borderArgb).put("outer", e.outerBorderWidth.toDouble())
                .put("fill", e.fillArgb ?: JSONObject.NULL).put("fontSize", e.fontSize.toDouble()).put("color", e.textArgb)
                .put("font", e.font)
                .apply {
                    if (e.rowIds.size == e.rows) put("rowIds", JSONArray(e.rowIds))
                    if (e.colIds.size == e.cols) put("colIds", JSONArray(e.colIds))
                    if (e.merges.isNotEmpty()) put("merges", JSONArray(e.merges.map { JSONArray(listOf(it.row, it.col, it.rows, it.cols)) }))
                }
            is PdfPageElement -> o.put("type", "pdfPage").put("asset", e.asset).put("page", e.pageIndex)
            is io.github.parthkinkar.openink.model.TaskMarkElement -> o.put("type", "taskMark").put("task", e.taskId).put("mark", e.markSize.toDouble())
            is io.github.parthkinkar.openink.model.RecordingMarkElement -> o.put("type", "recording").put("recording", e.recordingId).put("name", e.name).put("ms", e.durationMs)
            is io.github.parthkinkar.openink.model.LinkMarkElement -> o.put("type", LINK_MARK).put("target", e.targetNotebookId).put("targetPage", e.targetPageId).put("mark", e.markSize.toDouble()).apply {
                e.targetY?.let { put("targetY", it.toDouble()) }
                if (e.targetPageId != null && e.targetY != null && e.url == null && e.targetPageTopOffset != 0f && e.targetPageTopOffset.isFinite())
                    put("targetPageTopOffset", e.targetPageTopOffset.toDouble())
                e.targetX?.let { put("targetX", it.toDouble()) }
                e.targetZoom?.let { put("targetZoom", it.toDouble()) }
                e.room?.let { put("room", it.toDouble()) }
                e.url?.let { put("url", it) }
                if (e.members.isNotEmpty()) put("members", JSONArray(e.members))
            }
        }
        // Default membership needs no new JSON field; old object records keep their exact form.
        if (e.layerId != NOTES_LAYER_ID && isLayerId(e.layerId)) o.put("layerId", e.layerId)
        return o
    }

    /** [count] different names, or none if that's not what [a] holds. */
    private fun names(a: JSONArray?, count: Int): List<String> {
        if (a == null || a.length() != count) return emptyList()
        return List(count) { a.optString(it) }.takeIf { it.distinct().size == count && "" !in it }.orEmpty()
    }

    /** Joined cells; damaged or overlapping ones are left out. */
    private fun merges(a: JSONArray?, rows: Int, cols: Int): List<TableMerge> {
        val out = ArrayList<TableMerge>()
        for (i in 0 until (a?.length() ?: 0)) {
            val m = a!!.optJSONArray(i)?.let { TableMerge(it.optInt(0), it.optInt(1), it.optInt(2), it.optInt(3)) } ?: continue
            if (m.row < 0 || m.col < 0 || m.rows !in 1..rows - m.row || m.cols !in 1..cols - m.col || m.rows * m.cols < 2) continue
            if (out.none { it.row < m.row + m.rows && m.row < it.row + it.rows && it.col < m.col + m.cols && m.col < it.col + it.cols }) out += m
        }
        return out
    }

    private fun passage(o: JSONObject): PassageLink? {
        val n = o.optJSONArray("boxes") ?: return null
        val boxes = (0 until n.length()).map { n.optDouble(it, 0.0).toFloat() }.chunked(4).filter { it.size == 4 }.map { (l, t, r, b) -> LinkBox(l, t, r, b) }
        return if (boxes.isEmpty() || o.optString("region").isEmpty()) null else PassageLink(o.getString("region"), boxes, o.optString("text"))
    }

    private fun fromJson(o: JSONObject): Element? {
        val id = o.getString("id")
        val cx = o.getDouble("cx").toFloat()
        val cy = o.getDouble("cy").toFloat()
        val w = o.getDouble("w").toFloat()
        val h = o.getDouble("h").toFloat()
        val rot = o.optDouble("rot", 0.0).toFloat()
        val element: Element? = when (o.optString("type")) {
            "tape" -> {
                if (w <= 0f || h <= 0f || !listOf(cx, cy, w, h, rot).all { it.isFinite() }) return null
                TapeElement(
                    id, cx, cy, w, h, rot, o.getInt("color") or 0xFF000000.toInt(),
                    TapePattern.entries.firstOrNull { it.name == o.optString("pattern") } ?: TapePattern.SOLID,
                )
            }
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
                    mirrored = o.optBoolean("mirrored"),
                )
            }
            "text" -> TextElement(
                id, cx, cy, w, h, rot, o.optString("text"), o.optDouble("fontSize", 16.0).toFloat(), o.optInt("color"),
                font = o.optString("font", "SANS"), bold = o.optBoolean("bold"), italic = o.optBoolean("italic"),
                underline = o.optBoolean("underline"), strike = o.optBoolean("strike"), align = o.optString("align", "LEFT"),
                backgroundArgb = if (o.isNull("background")) null else o.optInt("background"),
                lineSpacing = o.optDouble("lineSpacing", 1.0).toFloat(), wordSpacing = o.optDouble("wordSpacing", 0.0).toFloat(),
                letterSpacing = o.optDouble("letterSpacing", 0.0).toFloat(), snap = o.optBoolean("snap"), lineHeight = o.optDouble("lineHeight", 0.0).toFloat(),
            )
            "shape" -> ShapeElement(
                id, cx, cy, w, h, rot,
                shape = ShapeKind.entries.firstOrNull { it.name == o.optString("shape") } ?: ShapeKind.RECTANGLE,
                strokeArgb = o.optInt("stroke"),
                strokeWidth = o.optDouble("strokeWidth", 1.5).toFloat(),
                fillArgb = if (o.isNull("fill")) null else o.optInt("fill"),
                lineStyle = o.optString("lineStyle", "SOLID"),
                points = o.optJSONArray("points")?.let { a -> (0 until a.length()).map { a.optDouble(it, 0.0).toFloat() } }.orEmpty(),
                mirrored = o.optBoolean("mirrored"),
                cornerRadius = o.optDouble("cornerRadius", 0.0).toFloat(),
                byPen = o.optBoolean("byPen"),
                moment = o.optString("recording").takeIf { it.isNotEmpty() }?.let { InkMark(it, o.optLong("recordedAt")) },
            )
            "sticky" -> StickyElement(
                id, cx, cy, w, h, rot, o.optString("text"), o.optDouble("fontSize", 16.0).toFloat(),
                textArgb = o.optInt("color", 0xFF1B1B1F.toInt()), fillArgb = o.optInt("fill", 0xFFFFE08A.toInt()),
                baseHeight = o.optDouble("baseHeight", h.toDouble()).toFloat(),
                bold = o.optBoolean("bold"), italic = o.optBoolean("italic"),
                underline = o.optBoolean("underline"), strike = o.optBoolean("strike"),
                align = o.optString("align", "LEFT"), valign = o.optString("valign", "TOP"),
                createdAt = o.optLong("created"),
                link = o.optJSONObject("link")?.let(::passage),
                writeMode = o.optBoolean("writeMode"),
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
                        borderArgb = if (c.has("lineColor")) c.optInt("lineColor") else null,
                        borderWidth = if (c.has("line")) c.optDouble("line").toFloat() else null,
                    )
                }
                TableElement(
                    id, cx, cy, w, h, rot, cols, rows,
                    cells = List(rows.size * cols.size) { cells.getOrElse(it) { TableCell() } },
                    headerRow = o.optBoolean("headerRow", true), headerColumn = o.optBoolean("headerColumn"),
                    headerBottom = o.optBoolean("headerBottom"), headerRight = o.optBoolean("headerRight"),
                    borderWidth = o.optDouble("border", 1.0).toFloat(), borderArgb = o.optInt("borderColor", 0xFF5C6370.toInt()),
                    outerBorderWidth = o.optDouble("outer", 1.5).toFloat(),
                    fillArgb = if (o.isNull("fill")) null else o.optInt("fill"),
                    fontSize = o.optDouble("fontSize", 12.0).toFloat(), textArgb = o.optInt("color", 0xFF1B1B1F.toInt()),
                    font = o.optString("font", "SANS"),
                    rowIds = names(o.optJSONArray("rowIds"), rows.size), colIds = names(o.optJSONArray("colIds"), cols.size),
                    merges = merges(o.optJSONArray("merges"), rows.size, cols.size),
                )
            }
            "pdfPage" -> PdfPageElement(id, cx, cy, w, h, rot, o.getString("asset"), o.optInt("page"))
            "taskMark" -> io.github.parthkinkar.openink.model.TaskMarkElement(id, cx, cy, w, h, rot, o.getString("task"), o.optDouble("mark", 14.0).toFloat())
            "recording" -> io.github.parthkinkar.openink.model.RecordingMarkElement(id, cx, cy, w, h, rot, o.getString("recording"), o.optString("name"), o.optLong("ms"))
            LINK_MARK -> io.github.parthkinkar.openink.model.LinkMarkElement(id, cx, cy, w, h, rot, o.getString("target"), if (o.isNull("targetPage")) null else o.getString("targetPage"), o.optDouble("mark", 14.0).toFloat(), if (o.has("targetY")) o.getDouble("targetY").toFloat() else null,
                url = o.optString("url").ifEmpty { null }, targetX = if (o.has("targetX")) o.getDouble("targetX").toFloat() else null,
                targetZoom = if (o.has("targetZoom")) o.getDouble("targetZoom").toFloat() else null,
                room = if (o.has("room")) o.getDouble("room").toFloat() else null,
                members = o.optJSONArray("members")?.let { a -> List(a.length()) { a.optString(it) }.filter(String::isNotEmpty) }.orEmpty(),
                targetPageTopOffset = if (!o.isNull("targetPage") && !o.isNull("targetY") && o.optString("url").isEmpty())
                    o.optDouble("targetPageTopOffset", 0.0).toFloat().takeIf(Float::isFinite) ?: 0f else 0f,
            )
            else -> null
        }
        // optString would coerce numbers and booleans into apparently valid IDs.
        val layerId = o.opt("layerId") as? String ?: NOTES_LAYER_ID
        return element?.withLayer(layerId)
    }
}
