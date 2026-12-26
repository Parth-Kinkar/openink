package io.github.parthkinkar.openink.ai

import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.annotation.RequiresApi
import io.github.parthkinkar.openink.model.PdfBackground
import java.io.File

/** A link found in text: what it looked like ([label]) and the address to open ([uri]). */
data class Link(val label: String, val uri: String)

/**
 * Finds web addresses and email addresses in text (typed, recognised handwriting, PDF text).
 * Bare addresses ("example.com/page", "www.site.org") get https://; emails become mailto:.
 */
object Links {
    private val email = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)*\.[A-Za-z]{2,}""")
    private val withScheme = Regex("""(?i)\b(?:https?://|www\.)[^\s<>"]+""")
    /** A bare domain with a common ending, optionally followed by a path. */
    private val bare = Regex(
        """(?i)\b[a-z0-9][a-z0-9-]*(?:\.[a-z0-9-]+)*\.(?:com|org|net|edu|gov|io|in|co|ai|dev|app|me|info|uk|de|us|ac|ly|gg|tv|xyz|site|page)\b(?:/[^\s<>"]*)?""",
    )
    private const val TRAILING = ".,;:!?)]}'\""

    /** One name for the same address however it was typed: no scheme, no "www.", no last slash, lower case. */
    fun key(uri: String): String = uri.trim().lowercase()
        .removePrefix("https://").removePrefix("http://").removePrefix("www.").trimEnd('/')

    /** [links] without those the user marked "Not a link" ([ignored] holds [key]s). */
    fun without(links: List<Link>, ignored: Set<String>) = links.filter { key(it.uri) !in ignored }

    fun find(text: String): List<Link> {
        val found = mutableListOf<Pair<IntRange, Link>>()
        fun taken(r: IntRange) = found.any { it.first.first <= r.last && r.first <= it.first.last }
        for (m in email.findAll(text)) {
            found += m.range to Link(m.value, "mailto:${m.value}")
        }
        for (regex in listOf(withScheme, bare)) {
            for (m in regex.findAll(text)) {
                if (taken(m.range)) continue
                val value = m.value.trimEnd { it in TRAILING }
                if (value.length < 4) continue
                val uri = if (value.startsWith("http", ignoreCase = true)) value else "https://$value"
                found += m.range.first..(m.range.first + value.length - 1) to Link(value, uri)
            }
        }
        return found.sortedBy { it.first.first }.map { it.second }.distinctBy { it.uri }
    }
}

/**
 * The clickable links stored in imported PDF pages (Android 15+), in page points. Read once per
 * page and kept. Only web and mail links are returned.
 */
object PdfLinks {
    private val cache = HashMap<String, List<Pair<RectF, String>>>()

    /** The link under a point of a PDF page (page points), or null. Reads the file: call off the main thread. */
    fun at(assetsDir: File, pdf: PdfBackground, x: Float, y: Float): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return null
        val links = synchronized(cache) {
            cache.getOrPut("${pdf.asset}#${pdf.pageIndex}") { runCatching { read(File(assetsDir, pdf.asset), pdf.pageIndex) }.getOrDefault(emptyList()) }
        }
        val slack = 4f
        return links.firstOrNull { (r, _) -> x >= r.left - slack && x <= r.right + slack && y >= r.top - slack && y <= r.bottom + slack }?.second
    }

    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    private fun read(file: File, page: Int): List<Pair<RectF, String>> =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { renderer ->
                if (page !in 0 until renderer.pageCount) return emptyList()
                renderer.openPage(page).use { p ->
                    p.linkContents.flatMap { link ->
                        val uri = link.uri.toString()
                        if (!uri.startsWith("http", ignoreCase = true) && !uri.startsWith("mailto:", ignoreCase = true)) emptyList()
                        else link.bounds.map { RectF(it) to uri }
                    }
                }
            }
        }
}
