package io.github.parthkinkar.openink.canvas

import io.github.parthkinkar.openink.model.LinkBox

/** Where several pictures inserted at once go (pure; `PictureGridTest`). Sizes and places are in points. */
object PictureGrid {
    /** Between two pictures. */
    const val GAP = 10f
    /** Room left at the edges of a page that holds one large picture. */
    const val PAGE_MARGIN = 24f

    /** A picture's own size on the page. */
    data class Size(val width: Float, val height: Float) {
        val aspect get() = width / height.coerceAtLeast(0.01f)
    }

    private class Row(val from: Int, val to: Int, val height: Float, val width: Float)

    /**
     * Places for pictures of these [sizes], in reading order, inside [area]: rows of equally high
     * pictures, none larger than the largest of its row really is. Of all numbers of pictures per row, the one
     * that shows them largest. The block is centred in [area].
     */
    fun places(sizes: List<Size>, area: LinkBox, gap: Float = GAP): List<LinkBox> {
        if (sizes.isEmpty()) return emptyList()
        val wide = area.right - area.left
        val high = area.bottom - area.top
        // Very far zoomed in there's hardly room for gaps.
        val space = minOf(gap, wide / (sizes.size * 4), high / (sizes.size * 4))
        val rows = (1..sizes.size).map { rows(sizes, it, wide, high, space) }
            .maxBy { rows -> rows.sumOf { r -> (r.height * (r.width - space * (r.to - r.from - 1))).toDouble() } }
        var y = (area.top + area.bottom - rows.sumOf { it.height.toDouble() }.toFloat() - space * (rows.size - 1)) / 2
        val left = (area.left + area.right - rows.maxOf { it.width }) / 2
        return rows.flatMap { row ->
            var x = left
            val top = y
            y += row.height + space
            (row.from until row.to).map { i ->
                val w = row.height * sizes[i].aspect
                LinkBox(x, top, x + w, top + row.height).also { x += w + space }
            }
        }
    }

    private fun rows(sizes: List<Size>, perRow: Int, wide: Float, high: Float, gap: Float): List<Row> {
        val count = (sizes.size + perRow - 1) / perRow
        val limit = (high - gap * (count - 1)) / count
        return (0 until count).map { r ->
            val from = r * perRow
            val to = minOf(from + perRow, sizes.size)
            val row = sizes.subList(from, to)
            val aspects = row.sumOf { it.aspect.toDouble() }.toFloat()
            val gaps = gap * (row.size - 1)
            val height = minOf(limit, (wide - gaps) / aspects, row.maxOf { it.height })
            Row(from, to, height, height * aspects + gaps)
        }
    }

    /** One large picture on a page of its own: as wide as fits, at the top, so there's room to write below it. */
    fun onPage(size: Size, pageWidth: Float, pageHeight: Float): LinkBox {
        val margin = minOf(PAGE_MARGIN, pageWidth / 8, pageHeight / 8)
        val width = minOf(pageWidth - 2 * margin, (pageHeight - 2 * margin) * size.aspect)
        val left = (pageWidth - width) / 2
        return LinkBox(left, margin, left + width, margin + width / size.aspect)
    }
}
