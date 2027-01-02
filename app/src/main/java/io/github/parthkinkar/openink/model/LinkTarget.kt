package io.github.parthkinkar.openink.model

/** Where a link badge ([LinkMarkElement]) leads. */
sealed interface LinkTarget {
    /** A page of the notebook the link is in, or a [spot] of its infinite canvas ([pageId] null). */
    data class InternalPage(val pageId: String?, val spot: Spot? = null) : LinkTarget

    /** Another notebook: all of it, a page, or a [spot] on a page or canvas. */
    data class Notebook(val notebookId: String, val pageId: String? = null, val spot: Spot? = null) : LinkTarget

    /** A web page or an email address, as [normalizeUrl] writes it. */
    data class ExternalUrl(val url: String) : LinkTarget

    /**
     * A place: how far down a page ([y] alone), or on a canvas the point at the top left of the
     * screen and the zoom (1 = 100%).
     */
    data class Spot(val y: Float, val x: Float? = null, val zoom: Float? = null, val pageTopOffset: Float = 0f)

    companion object {
        private val scheme = Regex("""^([A-Za-z][A-Za-z0-9+.-]*):(.*)$""", RegexOption.DOT_MATCHES_ALL)
        private val email = Regex("""[A-Za-z0-9._%+'-]+@[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)*\.[A-Za-z]{2,}""")
        private val host = Regex("""(?:[\p{L}\p{N}](?:[\p{L}\p{N}_-]*[\p{L}\p{N}])?\.)+[\p{L}\p{N}](?:[\p{L}\p{N}-]*[\p{L}\p{N}])?\.?|localhost|\[[0-9A-Fa-f:.]+]""", RegexOption.IGNORE_CASE)
        private val port = Regex("""\d{1,5}(?:[/?#].*)?""")

        /**
         * What the user typed as an address that can be opened: "example.com" gets https://, an email
         * address mailto:. Null when it isn't one, or is of a kind a link must not open (file:,
         * javascript:, intent: and so on).
         */
        fun normalizeUrl(typed: String): String? {
            val text = typed.trim()
            if (text.isEmpty() || text.length > 4000 || text.any { it.isWhitespace() || it.isISOControl() || it in "<>\"\\" }) return null
            val found = scheme.find(text)
            // "example.com:8080" and "localhost:3000" are a host and its port, not a scheme.
            val kind = found?.groupValues?.get(1)?.lowercase()?.takeUnless { port.matches(found.groupValues[2]) }
            return when (kind) {
                "mailto" -> found!!.groupValues[2].let { rest -> if (email.matches(rest.substringBefore('?'))) "mailto:$rest" else null }
                "http", "https" -> found!!.groupValues[2].takeIf { it.startsWith("//") }?.let { web(kind, it.drop(2)) }
                null -> if (email.matches(text)) "mailto:$text" else web("https", text.removePrefix("//"))
                else -> null
            }
        }

        private fun web(kind: String, rest: String): String? {
            val end = rest.indexOfFirst { it in "/?#" }.let { if (it < 0) rest.length else it }
            val place = rest.substring(0, end)
            // "https://bank.com@other.com" leads to other.com: nobody means to type that.
            if ('@' in place) return null
            val name = if (place.startsWith("[")) place.substringBefore(']') + "]" else place.substringBefore(':')
            val after = place.drop(name.length)
            if (!host.matches(name)) return null
            if (after.isNotEmpty() && (after.drop(1).toIntOrNull() ?: 0) !in 1..65535) return null
            return "$kind://${name.lowercase()}$after${rest.substring(end)}"
        }
    }
}

/** Where this badge leads, seen from notebook [here]. */
fun LinkMarkElement.target(here: String): LinkTarget {
    if (url != null) return LinkTarget.ExternalUrl(url)
    val spot = targetY?.let { LinkTarget.Spot(it, targetX, targetZoom, if (targetPageId != null) targetPageTopOffset else 0f) }
    return if (targetNotebookId == here) LinkTarget.InternalPage(targetPageId, spot) else LinkTarget.Notebook(targetNotebookId, targetPageId, spot)
}

/** The same badge leading to [target]; [here] is the notebook it's in. */
fun LinkMarkElement.leadingTo(target: LinkTarget, here: String): LinkMarkElement = when (target) {
    is LinkTarget.ExternalUrl -> copy(url = target.url, targetNotebookId = "", targetPageId = null, targetX = null, targetY = null, targetZoom = null, targetPageTopOffset = 0f)
    is LinkTarget.InternalPage -> to(here, target.pageId, target.spot)
    is LinkTarget.Notebook -> to(target.notebookId, target.pageId, target.spot)
}

private fun LinkMarkElement.to(notebookId: String, pageId: String?, spot: LinkTarget.Spot?) =
    copy(url = null, targetNotebookId = notebookId, targetPageId = pageId, targetX = spot?.x, targetY = spot?.y, targetZoom = spot?.zoom,
        targetPageTopOffset = if (pageId != null && spot != null) spot.pageTopOffset else 0f)

/**
 * Resolve the same place after changes to the target page's top edge. Page-only links never
 * call this function, and infinite-canvas spots still use their original X/Y/zoom.
 * Callers clamp the result to the target page, not the source page.
 */
fun resolvePageTargetY(targetY: Float, pageTopOffset: Float, linkTopOffset: Float): Float {
    val y = targetY.takeIf { it.isFinite() } ?: return 0f
    val page = pageTopOffset.takeIf { it.isFinite() } ?: 0f
    val link = linkTopOffset.takeIf { it.isFinite() } ?: 0f
    // Use Double for the intermediate calculation to avoid overflow in two finite Float offsets.
    return (y.toDouble() + (page.toDouble() - link.toDouble()))
        .coerceIn(-Float.MAX_VALUE.toDouble(), Float.MAX_VALUE.toDouble()).toFloat()
}
