package io.github.parthkinkar.openink.ui

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.canvas.OwnFonts
import io.github.parthkinkar.openink.canvas.TextFont
import io.github.parthkinkar.openink.canvas.TextMeasure
import io.github.parthkinkar.openink.storage.FontException
import io.github.parthkinkar.openink.storage.OwnFont
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The user's own fonts; whoever reads them is drawn again when one is added, deleted or arrives from Drive. */
@Composable
internal fun ownFonts(): List<OwnFont> {
    val store = (LocalContext.current.applicationContext as OpeninkApp).fonts
    val looks by store.looks.collectAsState()
    val state by store.state.collectAsState()
    return looks.let { state.fonts }
}

/** Every font text can have: its key (saved in the text) and its name. */
internal fun fontChoices(own: List<OwnFont>): List<Pair<String, String>> =
    TextFont.entries.map { it.name to it.label } + own.map { OwnFonts.key(it.id) to it.name }

/** The name of the font [font]; one that isn't here (any more) shows as Sans, and is called that. */
internal fun fontLabel(font: String, own: List<OwnFont>): String =
    OwnFonts.idOf(font)?.let { id -> own.firstOrNull { it.id == id }?.name } ?: TextFont.of(font).label

/** The font [font] for Compose, the same one the page is drawn with. */
internal fun fontFamily(font: String, bold: Boolean = false, italic: Boolean = false): FontFamily =
    FontFamily(TextMeasure.typeface(font, bold, italic))

/** Adding a font from a file, for whoever shows an "Add font file" button. */
private class FontAdder(val busy: Boolean, val problem: String?, val pick: () -> Unit)

@Composable
private fun rememberFontAdder(onAdded: (String) -> Unit): FontAdder {
    val context = LocalContext.current
    val store = (context.applicationContext as OpeninkApp).fonts
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            problem = null
            scope.launch {
                try {
                    val (name, input) = withContext(Dispatchers.IO) {
                        val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
                        (name ?: "Font") to (context.contentResolver.openInputStream(uri) ?: throw java.io.FileNotFoundException())
                    }
                    val font = input.use { store.add(it, name) }
                    onAdded(OwnFonts.key(font.id))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    problem = (e as? FontException)?.message ?: "This file can't be opened."
                } finally {
                    busy = false
                }
            }
        }
    }
    return FontAdder(busy, problem) { picker.launch(arrayOf("*/*")) }
}

@Composable
private fun DeleteFontDialog(font: OwnFont, onDismiss: () -> Unit) {
    val store = (LocalContext.current.applicationContext as OpeninkApp).fonts
    OiDialog(onDismiss = onDismiss, width = 420.dp) {
        DlgTitle("Delete “${font.name}”?")
        Text("Text written in this font stays, but shows in Sans. With Drive sync on, the font is deleted on your other tablets too.", style = OiType.Body, color = Oi.colors.textMuted)
        DlgActions(start = { DlgButton("Cancel", onDismiss, DlgKind.Quiet) }) {
            DlgButton("Delete", { store.delete(font.id); onDismiss() }, DlgKind.Danger)
        }
    }
}

/** A font's name in its own letters, where it comes from, and its bin. */
@Composable
private fun FontLine(font: OwnFont, color: Color, onDelete: () -> Unit) {
    val c = Oi.colors
    val key = OwnFonts.key(font.id)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(font.name, style = OiType.Body.copy(fontSize = 17.sp, fontFamily = fontFamily(key)), color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val from = when {
                OwnFonts.typeface(key) == null -> "Still coming from Google Drive"
                font.google -> "Google Fonts"
                else -> null
            }
            if (from != null) Text(from, style = OiType.Meta, color = c.textMuted)
        }
        Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onDelete), contentAlignment = Alignment.Center) {
            SymIcon(Sym.Delete, size = 20.dp, tint = c.textMuted, contentDescription = "Delete ${font.name}")
        }
    }
}

/** Settings → Fonts: the user's fonts, and the way to more. */
@Composable
internal fun FontsSettings(lit: String?) {
    val fonts = ownFonts()
    val c = Oi.colors
    var deleting by remember { mutableStateOf<OwnFont?>(null) }
    var browsing by remember { mutableStateOf(false) }
    val adder = rememberFontAdder {}
    deleting?.let { DeleteFontDialog(it) { deleting = null } }
    if (browsing) GoogleFontsDialog(onDismiss = { browsing = false })

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsSectionLabel("Get more fonts")
        SettingsGroup {
            Box(Modifier.flashScrollTarget(lit == "fonts_google")) {
                SettingsValueChevronRow(
                    title = "Browse Google Fonts",
                    hint = "Almost 2,000 free fonts. Opening the list loads previews from Google, without an account.",
                    highlighted = lit == "fonts_google",
                    onClick = { browsing = true },
                )
            }
            SettingsInsetRule()
            Box(Modifier.flashScrollTarget(lit == "fonts_file")) {
                SettingsValueChevronRow(
                    title = if (adder.busy) "Adding…" else "Add a font file",
                    hint = "A .ttf or .otf file from this tablet",
                    highlighted = lit == "fonts_file",
                    onClick = { if (!adder.busy) adder.pick() },
                )
            }
        }
        adder.problem?.let { DlgError(it) }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsSectionLabel("Your fonts", hint = "They are in the font menus of text boxes and tables, and work offline. With Drive sync on, your other tablets get them too.")
        SettingsGroup {
            if (fonts.isEmpty()) Text("No fonts of your own yet.", style = OiType.Body, color = c.textMuted, modifier = Modifier.padding(20.dp))
            fonts.forEachIndexed { i, f ->
                if (i > 0) SettingsInsetRule()
                Box(Modifier.padding(start = 20.dp, end = 10.dp, top = 8.dp, bottom = 8.dp)) { FontLine(f, c.text) { deleting = f } }
            }
        }
    }
}

/** "Your fonts" from a font menu: use one, delete one, get more. */
@Composable
internal fun OwnFontsDialog(current: String, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val fonts = ownFonts()
    val c = Oi.colors
    var deleting by remember { mutableStateOf<OwnFont?>(null) }
    var browsing by remember { mutableStateOf(false) }
    val adder = rememberFontAdder(onPick)

    deleting?.let { DeleteFontDialog(it) { deleting = null }; return }
    if (browsing) {
        GoogleFontsDialog(onUse = { onPick(it); onDismiss() }, onDismiss = { browsing = false })
        return
    }
    OiDialog(onDismiss = onDismiss, width = 520.dp) {
        DlgTitle("Your fonts")
        if (fonts.isEmpty()) {
            Text("Get a font from Google Fonts, or add a font file (.ttf or .otf) from this tablet. Then use it in text boxes and tables.", style = OiType.Body, color = c.textMuted)
        } else {
            Column(Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                fonts.forEach { f ->
                    val key = OwnFonts.key(f.id)
                    val on = key == current
                    val shape = RoundedCornerShape(14.dp)
                    Box(
                        Modifier.fillMaxWidth().clip(shape).background(if (on) c.primarySoft else c.field)
                            .then(if (on) Modifier.border(1.dp, c.primary, shape) else Modifier)
                            .clickable { onPick(key); onDismiss() }.padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    ) { FontLine(f, if (on) c.onPrimarySoft else c.text) { deleting = f } }
                }
            }
        }
        adder.problem?.let { DlgError(it) }
        DlgActions(start = { DlgButton("Close", onDismiss, DlgKind.Quiet) }) {
            DlgButton(if (adder.busy) "Adding…" else "Add font file", adder.pick, DlgKind.Secondary, enabled = !adder.busy)
            DlgButton("Google Fonts", { browsing = true }, DlgKind.Primary, sym = Sym.Search)
        }
    }
}
