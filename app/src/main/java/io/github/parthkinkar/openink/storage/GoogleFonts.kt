package io.github.parthkinkar.openink.storage

import android.content.Context
import android.graphics.Typeface
import android.util.LruCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

enum class FontKind(val code: String, val label: String) {
    HANDWRITING("H", "Handwriting"), SERIF("S", "Serif"), SANS("N", "Sans"), MONO("M", "Mono"), DISPLAY("D", "Display")
}

/** The styles of a font that have letters of their own. [suffix] is part of the file's name. */
enum class FontFace(val suffix: String, val label: String, val bold: Boolean, val italic: Boolean) {
    REGULAR("", "Regular", false, false),
    BOLD("b", "Bold", true, false),
    ITALIC("i", "Italic", false, true),
    BOLD_ITALIC("bi", "Bold italic", true, true),
}

/** One family of Google Fonts; [styles] says which of its styles each face is ("400", "700i"). */
data class GoogleFont(val name: String, val kind: FontKind, val styles: Map<FontFace, String>) {
    /** The same on every tablet, so a font downloaded on two of them is one font in Drive. */
    val id: String = GoogleFontList.idOf(name)
}

/** The list of fonts the app ships with, and Google's CSS API (no Android types: unit-tested). */
object GoogleFontList {
    data class Style(val weight: Int, val italic: Boolean, val url: String)

    /** `assets/google_fonts.txt`, written by `tools/fonts/build_google_fonts.py`: the most popular first. */
    fun parse(text: String): List<GoogleFont> = text.lineSequence().mapNotNull { line ->
        val cells = line.split('\t')
        val kind = FontKind.entries.firstOrNull { it.code == cells.getOrNull(1) } ?: return@mapNotNull null
        val styles = FontFace.entries.mapNotNull { f -> cells.getOrNull(2 + f.ordinal)?.takeIf(String::isNotEmpty)?.let { f to it } }.toMap()
        if (FontFace.REGULAR in styles) GoogleFont(cells[0], kind, styles) else null
    }.toList()

    /** Fonts whose name has every word of [query]; those starting with it come first. */
    fun search(fonts: List<GoogleFont>, query: String, kind: FontKind?): List<GoogleFont> {
        val words = query.trim().lowercase().split(' ').filter(String::isNotEmpty)
        val found = fonts.filter { f -> (kind == null || f.kind == kind) && f.name.lowercase().let { n -> words.all(n::contains) } }
        return if (words.isEmpty()) found else found.sortedBy { if (it.name.lowercase().startsWith(words.joinToString(" "))) 0 else 1 }
    }

    fun idOf(name: String): String =
        MessageDigest.getInstance("SHA-256").digest("google:$name".toByteArray()).take(16).joinToString("") { "%02x".format(it) }

    /** Address of the CSS that names the files of [styles]; with [letters], files with only those letters. */
    fun cssUrl(name: String, styles: Collection<String>, letters: String? = null): String {
        val sorted = styles.distinct().sortedWith(compareBy({ it.endsWith("i") }, { it.removeSuffix("i").toInt() }))
        val axes = if (sorted.any { it.endsWith("i") }) "ital,wght@" + sorted.joinToString(";") { (if (it.endsWith("i")) "1," else "0,") + it.removeSuffix("i") }
        else "wght@" + sorted.joinToString(";")
        return "https://fonts.googleapis.com/css2?family=" + URLEncoder.encode(name, "UTF-8") + ":" + axes +
            (if (letters == null) "" else "&text=" + URLEncoder.encode(letters, "UTF-8"))
    }

    /** The different letters of [text] in alphabetical order: enough for a preview, and it doesn't tell what was typed. */
    fun letters(text: String): String {
        val seen = java.util.TreeSet<Int>()
        text.codePoints().forEach { if (!Character.isWhitespace(it) && !Character.isISOControl(it)) seen += it }
        return buildString { seen.forEach(::appendCodePoint) }
    }

    /** The files a CSS answer names. Only Google's own font server is accepted. */
    fun files(css: String): List<Style> = css.split("@font-face").drop(1).mapNotNull { block ->
        val url = Regex("""url\((https://fonts\.gstatic\.com/[^)\s]+)\)""").find(block)?.groupValues?.get(1) ?: return@mapNotNull null
        val weight = Regex("""font-weight:\s*(\d+)""").find(block)?.groupValues?.get(1)?.toInt() ?: 400
        Style(weight, Regex("""font-style:\s*italic""").containsMatchIn(block), url)
    }

    /** The address for each face, or null if one is missing. */
    fun match(styles: Map<FontFace, String>, files: List<Style>): Map<FontFace, String>? =
        styles.mapValues { (_, style) -> files.firstOrNull { "${it.weight}${if (it.italic) "i" else ""}" == style }?.url ?: return null }
}

/**
 * Google Fonts: previews and downloads. Nothing here touches the network until the user opens the
 * list ("Browse Google Fonts"). Needs no key and no account. A downloaded font lives in [FontStore]
 * like one added from a file.
 */
class GoogleFonts(private val context: Context, private val store: FontStore, private val scope: CoroutineScope) {
    sealed interface Download {
        data class Running(val share: Float) : Download
        data class Failed(val message: String) : Download
    }

    private val _downloads = MutableStateFlow<Map<String, Download>>(emptyMap())
    /** By the font's name; a finished download is simply in the [store]. */
    val downloads: StateFlow<Map<String, Download>> = _downloads.asStateFlow()

    private var list: List<GoogleFont>? = null
    suspend fun list(): List<GoogleFont> = list ?: withContext(Dispatchers.IO) {
        GoogleFontList.parse(context.assets.open("google_fonts.txt").bufferedReader().use { it.readText() })
    }.also { list = it }

    // ---- Previews

    private val previewDir = File(context.cacheDir, "font_previews")
    private val previews = LruCache<String, Typeface>(150)
    private val lines = Semaphore(6)

    /** [face] of the font with just the letters of [text] (a few KB, kept in the cache). Throws without a connection. */
    suspend fun preview(font: GoogleFont, face: FontFace, text: String): Typeface? {
        val style = font.styles[face] ?: return null
        val letters = GoogleFontList.letters(text)
        if (letters.isEmpty()) return null
        val key = GoogleFontList.idOf("${font.name}:$style:$letters")
        previews[key]?.let { return it }
        return withContext(Dispatchers.IO) {
            val file = File(previewDir, "$key.ttf")
            if (!file.exists()) lines.withPermit {
                val url = GoogleFontList.files(text(GoogleFontList.cssUrl(font.name, listOf(style), letters))).firstOrNull()?.url ?: return@withContext null
                previewDir.mkdirs()
                val part = File.createTempFile("preview", ".part", previewDir)
                try {
                    fetch(url, part) {}
                    part.renameTo(file)
                } finally {
                    part.delete()
                }
            }
            runCatching { Typeface.Builder(file).build() }.getOrNull()?.also { previews.put(key, it) }
        }
    }

    /** What downloading the font takes, in bytes. */
    suspend fun size(font: GoogleFont): Long = withContext(Dispatchers.IO) {
        coroutineScope { addresses(font).values.map { async { open(it, "HEAD").run { try { contentLengthLong } finally { disconnect() } } } }.awaitAll() }
            .also { if (it.any { n -> n <= 0 }) throw IOException("No size") }.sum()
    }

    // ---- Downloads

    /** Downloads all styles of [font]; [onDone] gets its id. Goes on when the window is closed. Main thread. */
    fun download(font: GoogleFont, onDone: (String) -> Unit = {}) {
        if (_downloads.value[font.name] is Download.Running) return
        set(font.name, Download.Running(0f))
        scope.launch(Dispatchers.Main) {
            val dir = File(context.cacheDir, "font_downloads/${font.id}")
            try {
                val files = withContext(Dispatchers.IO) {
                    dir.mkdirs()
                    val urls = addresses(font)
                    var done = 0
                    urls.mapValues { (face, url) ->
                        File(dir, "${face.name}.part").also { f -> fetch(url, f) { set(font.name, Download.Running((done + it) / urls.size)) }; done++ }
                    }
                }
                store.addGoogle(font, files)
                set(font.name, null)
                onDone(font.id)
            } catch (e: CancellationException) {
                set(font.name, null)
                throw e
            } catch (e: Exception) {
                set(font.name, Download.Failed((e as? FontException)?.message ?: NO_CONNECTION))
            } finally {
                withContext(Dispatchers.IO) { dir.deleteRecursively() }
            }
        }
    }

    private fun set(name: String, d: Download?) = _downloads.update { if (d == null) it - name else it + (name to d) }

    // ---- Network

    private fun addresses(font: GoogleFont): Map<FontFace, String> =
        GoogleFontList.match(font.styles, GoogleFontList.files(text(GoogleFontList.cssUrl(font.name, font.styles.values)))) ?: throw IOException("Styles missing")

    /** With no more about the tablet than the app's name; Google then answers with plain .ttf files. */
    private fun open(url: String, method: String = "GET") = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = method
        connectTimeout = 15_000
        readTimeout = 30_000
        setRequestProperty("User-Agent", "Openink")
        setRequestProperty("Accept-Encoding", "identity")
        if (responseCode != 200) { val code = responseCode; disconnect(); throw IOException("HTTP $code") }
    }

    private fun text(url: String): String = open(url).inputStream.use { it.readBytes().decodeToString() }

    private suspend fun fetch(url: String, to: File, onShare: (Float) -> Unit) {
        val connection = open(url)
        try {
            val total = connection.contentLengthLong
            var got = 0L
            connection.inputStream.use { input ->
                to.outputStream().use { out ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        got += n
                        if (got > FontStore.MAX_BYTES) throw FontException("This font is too big.")
                        out.write(buffer, 0, n)
                        if (total > 0) onShare((got.toFloat() / total).coerceAtMost(1f))
                    }
                }
            }
            if (total > 0 && got != total) throw IOException("Cut off")
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        const val NO_CONNECTION = "Can't reach Google Fonts. Check the internet connection and try again."
    }
}
