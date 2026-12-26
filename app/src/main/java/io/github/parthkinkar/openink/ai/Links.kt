package io.github.parthkinkar.openink.ai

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
