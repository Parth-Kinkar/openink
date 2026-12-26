package io.github.parthkinkar.openink.canvas

import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.PdfRendererPreV
import android.graphics.pdf.content.PdfPageGotoLinkContent
import android.graphics.pdf.content.PdfPageLinkContent
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.ext.SdkExtensions
import androidx.annotation.RequiresExtension
import io.github.parthkinkar.openink.model.PdfBackground
import java.io.Closeable
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * A clickable link stored in an imported PDF. [areas] (page points) is one box per line of its text.
 * It leads to a web or mail address ([uri]), or to a place in the same PDF ([asset]; [page], 0-based, and [y]
 * in that page's points; null = the page as a whole).
 */
data class PdfLink(val areas: List<RectF>, val uri: String? = null, val asset: String = "", val page: Int = -1, val y: Float? = null) {
    fun contains(px: Float, py: Float, slack: Float) = areas.any {
        px >= it.left - slack && px <= it.right + slack && py >= it.top - slack && py <= it.bottom + slack
    }
}

/**
 * The links of PDF pages that were on screen: read right after the page is drawn, kept while the
 * app runs. [PdfLinkFile] reads them from the file. For files it can't read, Android's own functions
 * step in where they exist: Android 15, and 12–14 with a recent system update ([PdfRendererPreV]).
 */
object PdfLinks {
    private val known = ConcurrentHashMap<PdfBackground, List<PdfLink>>()

    /** The links of a page that was read already (never touches the file). */
    fun of(bg: PdfBackground): List<PdfLink> = known[bg].orEmpty()

    /** The link under a point: the smallest one, as a whole paragraph may be linked around another. */
    fun pick(links: List<PdfLink>, x: Float, y: Float, slack: Float): PdfLink? =
        links.filter { it.contains(x, y, slack) }.minByOrNull { l -> l.areas.sumOf { (it.width() * it.height()).toDouble() } }

    private val viaUpdate = Build.VERSION.SDK_INT in Build.VERSION_CODES.S until Build.VERSION_CODES.VANILLA_ICE_CREAM &&
        SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) >= 13

    private fun wanted(uri: String) = uri.startsWith("http://", true) || uri.startsWith("https://", true) || uri.startsWith("mailto:", true)

    /** In its own class: older Androids don't have these types. */
    @RequiresExtension(extension = Build.VERSION_CODES.S, version = 13)
    private object Convert {
        fun links(asset: String, web: List<PdfPageLinkContent>, inside: List<PdfPageGotoLinkContent>): List<PdfLink> =
            web.mapNotNull { l -> l.uri.toString().takeIf(::wanted)?.let { PdfLink(l.bounds.map(::RectF), uri = it) } } +
                inside.map { l -> PdfLink(l.bounds.map(::RectF), asset = asset, page = l.destination.pageNumber, y = l.destination.yCoordinate.takeIf { it > 0f }) }
    }

    /** Reads pages for one thread; keeps the PDF open between pages. */
    class Reader(private val dir: File) : Closeable {
        private var open: Closeable? = null
        private var openAsset = ""
        /** The last PDF; null when it couldn't be read. */
        private var file: PdfLinkFile? = null
        private var fileAsset = ""

        private fun fromFile(bg: PdfBackground): List<PdfLink>? {
            if (fileAsset != bg.asset) {
                runCatching { file?.close() }
                file = runCatching { PdfLinkFile(File(dir, bg.asset)) }
                    .onFailure { android.util.Log.i("OpeninkPdf", "Links left to Android: ${it.message}") }.getOrNull()
                fileAsset = bg.asset
            }
            val links = runCatching { file?.links(bg.pageIndex) }.getOrNull() ?: return null
            return links.filter { it.uri == null || wanted(it.uri) }
                .map { l -> PdfLink(l.boxes.map { RectF(it.left, it.top, it.right, it.bottom) }, l.uri, bg.asset, l.page, l.y) }
        }

        /** Reads the links of [bg] unless they're known; [renderer] has its file open. */
        fun read(bg: PdfBackground, renderer: PdfRenderer) {
            if (known.containsKey(bg)) return
            known[bg] = fromFile(bg) ?: runCatching {
                when {
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM ->
                        renderer.openPage(bg.pageIndex).use { Convert.links(bg.asset, it.linkContents, it.gotoLinks) }
                    viaUpdate -> readUpdated(bg)
                    else -> emptyList()
                }
            }.getOrDefault(emptyList())
        }

        @RequiresExtension(extension = Build.VERSION_CODES.S, version = 13)
        private fun readUpdated(bg: PdfBackground): List<PdfLink> {
            if (openAsset != bg.asset) {
                runCatching { open?.close() }
                open = Updated(File(dir, bg.asset))
                openAsset = bg.asset
            }
            return (open as Updated).links(bg)
        }

        override fun close() {
            runCatching { open?.close() }
            open = null
            openAsset = ""
            runCatching { file?.close() }
            file = null
            fileAsset = ""
        }
    }

    @RequiresExtension(extension = Build.VERSION_CODES.S, version = 13)
    private class Updated(file: File) : Closeable {
        private val fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        private val pdf = PdfRendererPreV(fd)
        fun links(bg: PdfBackground) = pdf.openPage(bg.pageIndex).use { Convert.links(bg.asset, it.linkContents, it.gotoLinks) }
        override fun close() { pdf.close(); fd.close() }
    }
}
