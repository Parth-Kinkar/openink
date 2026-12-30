package io.github.parthkinkar.openink.ui

import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.ai.models.formatBytes
import io.github.parthkinkar.openink.canvas.OwnFonts
import io.github.parthkinkar.openink.storage.FontFace
import io.github.parthkinkar.openink.storage.FontKind
import io.github.parthkinkar.openink.storage.GoogleFont
import io.github.parthkinkar.openink.storage.GoogleFontList
import io.github.parthkinkar.openink.storage.GoogleFonts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private const val SAMPLE = "The quick brown fox jumps over the lazy dog"

/** A font's letters while they load, once they're there, or not to be had. */
private sealed interface Letters {
    data object Loading : Letters
    data class Ready(val typeface: Typeface) : Letters
    data object Missing : Letters
}

/** The letters of [text] in [font]; waits [wait] ms first, so what's only scrolled past isn't loaded. */
@Composable
private fun rememberLetters(font: GoogleFont, face: FontFace, text: String, wait: Long, attempt: Int, onOffline: () -> Unit): Letters {
    val fonts = (LocalContext.current.applicationContext as OpeninkApp).googleFonts
    // Typing a letter that was there already changes nothing.
    val letters = remember(text) { GoogleFontList.letters(text) }
    val state by produceState<Letters>(Letters.Loading, font, face, letters, attempt) {
        try {
            delay(wait)
            value = fonts.preview(font, face, letters)?.let { Letters.Ready(it) } ?: Letters.Missing
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            value = Letters.Missing
            onOffline()
        }
    }
    return state
}

/**
 * Google Fonts: the list on the left, the picked font on the right (one at a time in a narrow
 * window). Opening it is what allows the app to contact Google. With [onUse] (a font menu) a
 * downloaded font can be used at once.
 */
@Composable
internal fun GoogleFontsDialog(onUse: ((String) -> Unit)? = null, onDismiss: () -> Unit) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val c = Oi.colors
    val all by produceState<List<GoogleFont>?>(null) { value = app.googleFonts.list() }
    var query by remember { mutableStateOf("") }
    var kind by remember { mutableStateOf<FontKind?>(null) }
    var picked by remember { mutableStateOf<GoogleFont?>(null) }
    var sample by remember { mutableStateOf(TextFieldValue(SAMPLE)) }
    var offline by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    val shown = remember(all, query, kind) { all?.let { GoogleFontList.search(it, query, kind) } }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val shape = RoundedCornerShape(26.dp)
        BoxWithConstraints(
            Modifier.padding(24.dp).imePadding().widthIn(max = 1040.dp).fillMaxWidth().heightIn(max = 760.dp).fillMaxHeight()
                .clip(shape).background(c.card).border(1.dp, c.outline, shape),
        ) {
            val wide = maxWidth >= 680.dp
            val listWidth = maxWidth * 0.42f
            val list: @Composable (Modifier) -> Unit = { m ->
                FontList(m, shown, query, { query = it }, kind, { kind = it }, picked, { picked = it }, offline, { offline = false; attempt++ }, attempt, { offline = true }, onDismiss)
            }
            val detail: @Composable (Modifier, GoogleFont) -> Unit = { m, f ->
                FontDetail(m, f, sample, { sample = it }, attempt, { offline = true }, onUse, if (wide) null else ({ picked = null }))
            }
            val font = picked
            if (wide) {
                Row(Modifier.fillMaxSize()) {
                    list(Modifier.width(listWidth).fillMaxHeight())
                    Box(Modifier.width(1.dp).fillMaxHeight().background(c.outline))
                    if (font != null) detail(Modifier.weight(1f).fillMaxHeight(), font)
                    else Box(Modifier.weight(1f).fillMaxHeight().padding(32.dp), contentAlignment = Alignment.Center) {
                        Text("Pick a font to see it with your own words", style = OiType.Body, color = c.textMuted)
                    }
                }
            } else if (font != null) detail(Modifier.fillMaxSize(), font)
            else list(Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun FontList(
    modifier: Modifier,
    fonts: List<GoogleFont>?,
    query: String,
    onQuery: (String) -> Unit,
    kind: FontKind?,
    onKind: (FontKind?) -> Unit,
    picked: GoogleFont?,
    onPick: (GoogleFont) -> Unit,
    offline: Boolean,
    onRetry: () -> Unit,
    attempt: Int,
    onOffline: () -> Unit,
    onClose: () -> Unit,
) {
    val c = Oi.colors
    val mine = ownFonts().map { it.id }.toSet()
    val scroll = rememberLazyListState()
    LaunchedEffect(query, kind) { scroll.scrollToItem(0) }
    Column(modifier.padding(top = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Google Fonts", style = OiType.Section, color = c.text, modifier = Modifier.weight(1f))
            OiIconButton(Sym.Close, "Close", onClose, size = 40.dp)
        }
        OiSearchField(query, onQuery, "Search fonts", Modifier.fillMaxWidth().padding(horizontal = 20.dp), height = 42.dp)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OiChip("All", kind == null, { onKind(null) })
            FontKind.entries.forEach { k -> OiChip(k.label, kind == k, { onKind(k) }) }
        }
        if (offline) Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            DlgError(GoogleFonts.NO_CONNECTION)
            DlgButton("Try again", onRetry, DlgKind.Secondary, sym = Sym.Refresh)
        }
        if (fonts != null && fonts.isEmpty()) Text("No font matches. Try a shorter name, or All.", style = OiType.Body, color = c.textMuted, modifier = Modifier.padding(horizontal = 20.dp))
        LazyColumn(Modifier.fillMaxWidth().weight(1f), state = scroll) {
            items(fonts.orEmpty(), key = { it.name }) { f ->
                val on = f == picked
                val letters = rememberLetters(f, FontFace.REGULAR, f.name, 200, attempt, onOffline)
                Row(
                    Modifier.fillMaxWidth().background(if (on) c.primarySoft else Color.Transparent).clickable { onPick(f) }.heightIn(min = 60.dp).padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        val style = OiType.Body.copy(fontSize = 19.sp)
                        Text(
                            f.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = if (letters is Letters.Ready) style.copy(fontFamily = remember(letters) { FontFamily(letters.typeface) }) else style,
                            color = if (letters is Letters.Loading) c.textFaint else if (on) c.onPrimarySoft else c.text,
                        )
                        // Some fonts can't be read by their name in their own letters.
                        Text(f.name + " · " + f.kind.label, style = OiType.Meta, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (f.id in mine) SymIcon(Sym.CheckCircle, size = 20.dp, tint = c.primary, filled = true, contentDescription = "In your fonts")
                }
            }
        }
    }
}

@Composable
private fun FontDetail(
    modifier: Modifier,
    font: GoogleFont,
    sample: TextFieldValue,
    onSample: (TextFieldValue) -> Unit,
    attempt: Int,
    onOffline: () -> Unit,
    onUse: ((String) -> Unit)?,
    onBack: (() -> Unit)?,
) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val c = Oi.colors
    val mine = ownFonts().any { it.id == font.id }
    val downloads by app.googleFonts.downloads.collectAsState()
    val download = downloads[font.name]
    val size by produceState<Long?>(null, font, attempt) {
        value = null
        value = try { app.googleFonts.size(font) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }
    Column(modifier) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (onBack != null) OiIconButton(Sym.ArrowBack, "Back to the list", onBack, size = 40.dp)
                Column(Modifier.weight(1f)) {
                    Text(font.name, style = OiType.Section, color = c.text)
                    Text(font.kind.label, style = OiType.Meta, color = c.textMuted)
                }
            }
            OiTextField(sample, onSample, placeholder = "Type your own words")
            val text = sample.text.ifBlank { SAMPLE }
            FontFace.entries.filter { it in font.styles }.forEach { face ->
                val letters = rememberLetters(font, face, text, 400, attempt, onOffline)
                // While new letters load, the ones that are there stay.
                var last by remember(font, face) { mutableStateOf<Typeface?>(null) }
                LaunchedEffect(letters) { if (letters is Letters.Ready) last = letters.typeface }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(face.label, style = OiType.Meta, color = c.textMuted)
                    val style = OiType.Body.copy(fontSize = 26.sp, lineHeight = 36.sp)
                    val typeface = (letters as? Letters.Ready)?.typeface ?: last
                    Text(text, style = if (typeface != null) style.copy(fontFamily = remember(typeface) { FontFamily(typeface) }) else style, color = if (typeface == null) c.textFaint else c.text)
                }
            }
            val hint = when {
                FontFace.BOLD in font.styles && FontFace.ITALIC in font.styles -> null
                FontFace.ITALIC in font.styles -> "This font has no bold letters. Bold thickens the regular ones."
                FontFace.BOLD in font.styles -> "This font has no italic letters. Italic slants the regular ones."
                else -> "This font has no bold or italic letters. Bold thickens the regular ones, italic slants them."
            }
            if (hint != null) Text(hint, style = OiType.Meta, color = c.textMuted)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.outline))
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            (download as? GoogleFonts.Download.Failed)?.let { DlgError(it.message) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                when {
                    download is GoogleFonts.Download.Running -> DlgButton("Downloading… ${(download.share * 100).toInt()}%", {}, DlgKind.Secondary, enabled = false)
                    mine && onUse != null -> DlgButton("Use this font", { onUse(OwnFonts.key(font.id)) }, DlgKind.Primary)
                    mine -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SymIcon(Sym.CheckCircle, size = 20.dp, tint = c.primary, filled = true)
                        Text("In your fonts", style = OiType.Label, color = c.text)
                    }
                    else -> DlgButton("Download" + (size?.let { " · ${formatBytes(it)}" } ?: ""), { app.googleFonts.download(font) }, DlgKind.Primary, sym = Sym.Download)
                }
            }
        }
    }
}
