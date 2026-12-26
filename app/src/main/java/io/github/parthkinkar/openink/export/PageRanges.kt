package io.github.parthkinkar.openink.export

/** Page numbers typed as "1-3, 5" (the export dialog). */
object PageRanges {
    private val part = Regex("""(\d{1,6})(?:\s*[-–—]\s*(\d{1,6}))?""")

    /**
     * The chosen pages (1-based), or null if [text] is empty, isn't page numbers, or names a page
     * outside 1..[count]. A range may be typed backwards ("5-3").
     */
    fun parse(text: String, count: Int): Set<Int>? {
        val parts = text.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return null
        val pages = sortedSetOf<Int>()
        for (p in parts) {
            val m = part.matchEntire(p) ?: return null
            val a = m.groupValues[1].toInt()
            val b = m.groupValues[2].ifEmpty { m.groupValues[1] }.toInt()
            if (minOf(a, b) < 1 || maxOf(a, b) > count) return null
            pages += minOf(a, b)..maxOf(a, b)
        }
        return pages
    }
}
