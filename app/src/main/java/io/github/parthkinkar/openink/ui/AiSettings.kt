package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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

/** Settings → Handwriting: the switch, the language, PDF text, and what's going on. */
@Composable
internal fun AiSettings(settings: AppSettings) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val state by app.ai.state.collectAsState()
    var picking by remember { mutableStateOf(false) }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Handwriting recognition and search", style = MaterialTheme.typography.bodyLarge)
            AiHint("Find notes by what you wrote and turn writing into text. $AI_CONSENT Typed text boxes can be searched without it.")
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = settings.handwritingOn, onCheckedChange = app.ai::setHandwriting)
    }
    if (!settings.handwritingOn) return

    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Language", style = MaterialTheme.typography.bodyLarge)
            AiHint(RecognitionModels.nameOf(settings.handwritingLanguage))
        }
        OutlinedButton(onClick = { picking = true }) { Text("Change…") }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Search text in imported PDFs", style = MaterialTheme.typography.bodyLarge)
            AiHint("Reads the printed text on PDF pages (Latin alphabet). Google Play services downloads a second model.")
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = settings.pdfTextOn, onCheckedChange = app.ai::setPdfText)
    }
    AiStatus(state, settings, onRetry = app.ai::retry)
    if (picking) LanguageDialog(settings.handwritingLanguage, onDismiss = { picking = false })
}

@Composable
private fun AiStatus(state: AiState, settings: AppSettings, onRetry: () -> Unit) {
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
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        if (failed) TextButton(onClick = onRetry) { Text("Try again") }
    }
}

@Composable
private fun AiHint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Every language ML Kit can read. Tapping one uses it (downloading it if needed). */
@Composable
private fun LanguageDialog(current: String, onDismiss: () -> Unit) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val scope = rememberCoroutineScope()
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
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Handwriting language") },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, label = { Text("Search languages") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.height(360.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(shown, key = { it.tag }) { l ->
                        Row(
                            Modifier.fillMaxWidth().height(48.dp).clickable { app.ai.setLanguage(l.tag); onDismiss() }.padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(l.name, style = MaterialTheme.typography.bodyLarge)
                                if (l.tag in downloaded) AiHint("Downloaded")
                            }
                            if (l.tag == current) {
                                Icon(Icons.Outlined.Check, contentDescription = "In use", tint = MaterialTheme.colorScheme.primary)
                            } else if (l.tag in downloaded) {
                                IconButton(onClick = { scope.launch { runCatching { RecognitionModels.delete(l.tag) }; refresh++ } }) {
                                    Icon(Icons.Outlined.Delete, contentDescription = "Delete the ${l.name} model")
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
