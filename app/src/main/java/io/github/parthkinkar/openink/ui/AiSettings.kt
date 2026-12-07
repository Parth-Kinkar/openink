package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.ai.AiState
import io.github.parthkinkar.openink.ai.ModelState
import io.github.parthkinkar.openink.ai.RecognitionModels
import io.github.parthkinkar.openink.settings.AppSettings
import kotlinx.coroutines.launch

/** What switching recognition on means; also shown where a feature asks for it. */
internal const val AI_CONSENT = "Your writing is read on the tablet and never uploaded for this. Switching it on " +
    "downloads a model from Google (about 20 MB per language), and Google's ML Kit sends Google usage and " +
    "diagnostic data about the feature."

/**
 * Settings → Handwriting (2.0): one card with the switch, and while it's on the language, PDF
 * text and the status line, split by `outline` rules.
 */
@Composable
internal fun HandwritingSettingsCard(settings: AppSettings) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val state by app.ai.state.collectAsState()
    var picking by remember { mutableStateOf(false) }
    val c = Oi.colors
    val shape = RoundedCornerShape(18.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(c.card).border(1.dp, c.outline, shape)) {
        SettingsSwitchRow(
            "Handwriting recognition and search",
            if (settings.handwritingOn) "Find notes by what you wrote and turn writing into text. Read on-device; enabling downloads a ~20 MB Google model and sends ML Kit diagnostics. Typed text boxes can be searched without it."
            else "Find notes by what you wrote and turn writing into text. $AI_CONSENT Typed text boxes can be searched without it.",
            settings.handwritingOn, app.ai::setHandwriting, vertical = 16.dp,
        )
        if (settings.handwritingOn) {
            SettingsRule()
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Language", style = aiText(14.5f, FontWeight.Medium), color = c.text)
                    Text(RecognitionModels.nameOf(settings.handwritingLanguage), style = aiText(12f), color = c.textMuted)
                }
                AiPill("Change…", { picking = true }, AiPillKind.Secondary, height = 34.dp, fontSize = 13f)
            }
            SettingsRule()
            SettingsSwitchRow(
                "Search text in imported PDFs",
                "Reads the printed text on PDF pages (Latin alphabet). Google Play services downloads a second model.",
                settings.pdfTextOn, app.ai::setPdfText,
            )
            SettingsRule()
            val status = aiStatus(state, settings)
            if (status.failed) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 20.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SymIcon(Sym.Error, size = 17.dp, tint = c.danger)
                    Text(status.text, style = aiText(12f, FontWeight.Medium), color = c.danger, modifier = Modifier.weight(1f))
                    AiPill("Try again", app.ai::retry, AiPillKind.Link, height = 28.dp, fontSize = 12f, padH = 10.dp)
                }
            } else {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(if (status.ready) aiGreen() else c.primary))
                    Text(status.text, style = aiText(12f, FontWeight.Medium), color = c.primary, modifier = Modifier.weight(1f))
                }
            }
        }
    }
    if (picking) LanguageDialog(settings.handwritingLanguage, onDismiss = { picking = false })
}

/** What the handwriting status line says; shared by the library page and the notebook panel. */
internal data class AiStatusInfo(val text: String, val failed: Boolean, val busy: Boolean, val ready: Boolean)

internal fun aiStatus(state: AiState, settings: AppSettings): AiStatusInfo {
    val language = RecognitionModels.nameOf(settings.handwritingLanguage)
    val text = when {
        state.handwriting == ModelState.DOWNLOADING -> "Downloading the $language model…"
        state.handwriting == ModelState.FAILED -> "Couldn't download the $language model. Check the connection."
        settings.pdfTextOn && state.pdfText == ModelState.DOWNLOADING -> "Downloading the PDF text model…"
        settings.pdfTextOn && state.pdfText == ModelState.FAILED -> "Couldn't get the PDF text model: ${state.error.orEmpty()}"
        state.total > 0 -> "Reading notes: ${state.done + 1} of ${state.total}…"
        state.handwriting == ModelState.READY -> "Ready. Notes are read a few seconds after you close them."
        else -> "Starting…"
    }
    val failed = state.handwriting == ModelState.FAILED || (settings.pdfTextOn && state.pdfText == ModelState.FAILED)
    val busy = state.handwriting == ModelState.DOWNLOADING || state.pdfText == ModelState.DOWNLOADING || state.total > 0
    return AiStatusInfo(text, failed, busy, ready = !failed && !busy && state.handwriting == ModelState.READY)
}

/**
 * Every language ML Kit can read (2.0 "Overlay / Dialog · Handwriting Language"). Tapping one uses
 * it (downloading it if needed) and closes the dialog; downloaded ones other than the one in use
 * can be deleted.
 */
@Composable
internal fun LanguageDialog(current: String, onDismiss: () -> Unit) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val scope = rememberCoroutineScope()
    val c = Oi.colors
    var query by remember { mutableStateOf("") }
    var downloaded by remember { mutableStateOf(emptySet<String>()) }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(refresh) {
        downloaded = RecognitionModels.languages.map { it.tag }
            .filter { runCatching { RecognitionModels.isDownloaded(it) }.getOrDefault(false) }.toSet()
    }
    val shown = RecognitionModels.languages
        .filter { it.name.contains(query.trim(), ignoreCase = true) || it.tag.startsWith(query.trim(), ignoreCase = true) }
        // The one in use, then the ones already here, then English, then the rest.
        .sortedBy { if (it.tag == current) 0 else if (it.tag in downloaded) 1 else if (it.tag.startsWith("en")) 2 else 3 }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        val shape = RoundedCornerShape(26.dp)
        Column(
            Modifier
                .padding(24.dp)
                .width(460.dp)
                .shadow(24.dp, shape)
                .clip(shape)
                .background(c.card)
                .border(1.dp, c.outline, shape)
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Handwriting language", style = OiType.DialogTitle, color = c.text, modifier = Modifier.weight(1f))
                OiIconButton(Sym.Close, "Close", onDismiss, size = 36.dp, iconSize = 18.dp)
            }
            OiSearchField(query, { query = it }, "Search languages", Modifier.fillMaxWidth())
            val listShape = RoundedCornerShape(16.dp)
            LazyColumn(
                Modifier.fillMaxWidth().height(300.dp).clip(listShape).background(c.bg).border(1.dp, c.outline, listShape),
                contentPadding = PaddingValues(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(shown, key = { it.tag }) { l ->
                    val active = l.tag == current
                    val isDownloaded = l.tag in downloaded
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (active) c.primarySoft else Color.Transparent)
                            .clickable { app.ai.setLanguage(l.tag); onDismiss() }
                            .padding(start = 14.dp, end = if (active) 12.dp else if (isDownloaded) 6.dp else 14.dp, top = if (isDownloaded) 10.dp else 0.dp, bottom = if (isDownloaded) 10.dp else 0.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(l.name, style = if (active) OiType.LabelStrong else OiType.Label, color = if (active) c.onPrimarySoft else c.text)
                            if (isDownloaded) Text("Downloaded", style = OiType.Meta.copy(fontSize = 12.sp), color = if (active) c.onPrimarySoft else c.textMuted)
                        }
                        if (active) {
                            SymIcon(Sym.Check, size = 20.dp, tint = c.onPrimarySoft, contentDescription = "In use")
                        } else if (isDownloaded) {
                            OiIconButton(
                                Sym.Delete, "Delete the ${l.name} model",
                                { scope.launch { runCatching { RecognitionModels.delete(l.tag) }; refresh++ } },
                                size = 36.dp, iconSize = 19.dp, background = Color.Transparent,
                            )
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                OiPill(onClick = onDismiss, background = c.primary, height = 44.dp, padding = PaddingValues(horizontal = 24.dp)) {
                    Text("Done", style = OiType.Button, color = c.onPrimary)
                }
            }
        }
    }
}
