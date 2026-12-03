package io.github.parthkinkar.openink.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.ai.models.DeviceInfo
import io.github.parthkinkar.openink.ai.models.Fit
import io.github.parthkinkar.openink.ai.models.FitRules
import io.github.parthkinkar.openink.ai.models.ModelEntry
import io.github.parthkinkar.openink.ai.models.ModelManager
import io.github.parthkinkar.openink.ai.models.ModelStatus
import io.github.parthkinkar.openink.ai.models.ModelTask
import io.github.parthkinkar.openink.ai.models.ModelsState
import io.github.parthkinkar.openink.ai.models.Phase
import io.github.parthkinkar.openink.ai.models.SpeedResult
import io.github.parthkinkar.openink.ai.models.formatBytes
import io.github.parthkinkar.openink.settings.AppSettings
import io.github.parthkinkar.openink.settings.SettingsRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Settings → AI models: the tablet, then one group per task with its model list and actions. */
@Composable
fun AiModelsPage(settings: AppSettings, repo: SettingsRepository) {
    val models = (LocalContext.current.applicationContext as OpeninkApp).models
    val state by models.state.collectAsState()
    var device by remember { mutableStateOf(models.device()) }
    val scope = rememberCoroutineScope()
    // Free memory and storage change while downloading or when other apps run.
    LaunchedEffect(Unit) {
        while (true) {
            delay(4000)
            device = models.device()
        }
    }

    DeviceCard(device)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Download over mobile data too", style = MaterialTheme.typography.bodyLarge)
            Hint("Off: models download only over Wi-Fi that isn't metered (they're large). A phone's hotspot counts as mobile data.")
        }
        Switch(checked = settings.modelsMobileData, onCheckedChange = {
            repo.setModelsMobileData(it)
            scope.launch {
                // Wait for the setting to be saved, then re-queue waiting downloads with the new rule.
                repo.state.first { s -> s.modelsMobileData == it }
                models.networkRuleChanged()
            }
        })
    }

    ModelTask.entries.forEach { task ->
        Spacer(Modifier.height(12.dp))
        TaskGroup(task, settings, repo, models, state, device)
    }

    Spacer(Modifier.height(12.dp))
    CloudAiSection(settings, repo)

    Spacer(Modifier.height(12.dp))
    Hint(
        "Models are downloaded from Hugging Face (huggingface.co) only when you tap Download; no account is needed. " +
            "They stay on this tablet: never synced to Google Drive and left out of Android's backup. Only one model is " +
            "loaded at a time, and it's closed again right after use.",
    )
    Spacer(Modifier.height(16.dp))
}

@Composable
private fun DeviceCard(device: DeviceInfo) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Memory, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Column(Modifier.padding(start = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("This tablet", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
                val text = MaterialTheme.colorScheme.onSecondaryContainer
                Text("Chip: ${device.chip} · ${device.android}", style = MaterialTheme.typography.bodyMedium, color = text)
                Text(
                    "Memory: ${formatBytes(device.totalRamBytes)} in total, ${formatBytes(device.freeRamBytes)} free now",
                    style = MaterialTheme.typography.bodyMedium, color = text,
                )
                Text("Storage: ${formatBytes(device.freeStorageBytes)} free", style = MaterialTheme.typography.bodyMedium, color = text)
            }
        }
    }
}

private fun taskHint(task: ModelTask) = when (task) {
    ModelTask.SUMMARY -> "Writes summaries of your notes and explains selected text (handwriting, typed text and PDF text): the sparkle button in a notebook, on the lasso bar, or on selected text."
    ModelTask.SPEECH -> "Turns recordings into text. Recording and transcribing come in a later version; you can download a model already."
}

@Composable
private fun TaskGroup(
    task: ModelTask,
    settings: AppSettings,
    repo: SettingsRepository,
    models: ModelManager,
    state: ModelsState,
    device: DeviceInfo,
) {
    val entries = models.entries(task, state)
    val recommended = FitRules.recommended(task, device)
    val chosenKey = if (task == ModelTask.SUMMARY) settings.summaryModel else settings.speechModel
    val chosen = entries.firstOrNull { it.key == chosenKey } ?: entries.firstOrNull { it.key == recommended?.id } ?: entries.first()
    fun fitOf(e: ModelEntry): Fit {
        val f = FitRules.fit(e.memoryMb, e.sizeBytes, models.isReady(e, state), device)
        return if (f == Fit.WORKS && e.catalog != null && e.catalog == recommended) Fit.RECOMMENDED else f
    }
    fun choose(key: String) = if (task == ModelTask.SUMMARY) repo.setSummaryModel(key) else repo.setSpeechModel(key)

    Section(task.title)
    Hint(taskHint(task))
    ModelDropdown(entries, chosen, ::fitOf, { models.isReady(it, state) }, onPick = { choose(it.key) })
    ModelCard(chosen, fitOf(chosen), models, state, settings)
    ImportButton(task, models, state, onImported = ::choose)
}

@Composable
private fun ModelDropdown(
    entries: List<ModelEntry>,
    chosen: ModelEntry,
    fitOf: (ModelEntry) -> Fit,
    ready: (ModelEntry) -> Boolean,
    onPick: (ModelEntry) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
            Text(chosen.name, modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            FitChip(fitOf(chosen))
            Spacer(Modifier.width(8.dp))
            Icon(Icons.Outlined.ExpandMore, contentDescription = "Choose a model")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.widthIn(min = 360.dp)) {
            entries.forEach { e ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    e.name, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f, fill = false),
                                    color = if (e.key == chosen.key) MaterialTheme.colorScheme.primary else Color.Unspecified,
                                )
                                Spacer(Modifier.width(8.dp))
                                FitChip(fitOf(e))
                            }
                            Text(
                                formatBytes(e.sizeBytes) + (if (ready(e)) " · on this tablet" else "") + " · " + e.bestFor,
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    leadingIcon = if (ready(e)) ({ Icon(Icons.Outlined.CheckCircle, null, tint = MaterialTheme.colorScheme.primary) }) else null,
                    onClick = { onPick(e); open = false },
                )
            }
        }
    }
}

@Composable
private fun FitChip(fit: Fit) {
    val (bg, fg) = when (fit) {
        Fit.RECOMMENDED -> MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.onPrimary
        Fit.WORKS -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        Fit.SLOW -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        Fit.NO_MEMORY, Fit.NO_STORAGE -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
    }
    Surface(shape = RoundedCornerShape(50), color = bg) {
        Text(fit.label, style = MaterialTheme.typography.labelMedium, color = fg, modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp))
    }
}

private fun fitExplanation(fit: Fit, e: ModelEntry) = when (fit) {
    Fit.RECOMMENDED -> "The best model of this list that runs comfortably on this tablet."
    Fit.WORKS -> "Runs comfortably on this tablet."
    Fit.SLOW -> "Needs about ${formatBytes(e.memoryMb * 1_048_576L)} of memory: it runs, but Android may close other apps, and it can stutter."
    Fit.NO_MEMORY -> "Needs about ${formatBytes(e.memoryMb * 1_048_576L)} of memory, too much for this tablet."
    Fit.NO_STORAGE -> "Needs ${formatBytes(e.sizeBytes)} plus 1 GB to spare; free up storage first."
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelCard(e: ModelEntry, fit: Fit, models: ModelManager, state: ModelsState, settings: AppSettings) {
    val context = LocalContext.current
    val status = e.catalog?.let { state.statuses[it.id] } ?: ModelStatus(Phase.READY, e.sizeBytes, e.sizeBytes)
    var confirmDelete by remember { mutableStateOf(false) }
    // Android 13+ asks once before an app may show notifications (the download's progress).
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        e.catalog?.let(models::download)
    }
    fun startDownload() {
        val model = e.catalog ?: return
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) else models.download(model)
    }

    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(e.bestFor, style = MaterialTheme.typography.bodyLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Fact("Size", formatBytes(e.sizeBytes))
                Fact("Memory", "about " + formatBytes(e.memoryMb * 1_048_576L) + if (e.imported != null) " (estimate)" else "")
                Fact("Languages", e.languages)
                Fact("Licence", e.licence)
            }
            Hint(fitExplanation(fit, e))

            when (status.phase) {
                Phase.NOT_DOWNLOADED -> {
                    Button(onClick = ::startDownload, enabled = fit != Fit.NO_MEMORY && fit != Fit.NO_STORAGE) {
                        Text("Download (${formatBytes(e.sizeBytes)})")
                    }
                    if (!settings.modelsMobileData) Hint("Downloads over Wi-Fi only. It keeps going if you leave the app; pause it here or in the notification.")
                }
                Phase.WAITING -> {
                    Progress(status, if (settings.modelsMobileData) "Waiting for a connection…" else "Waiting for Wi-Fi…")
                    if (!settings.modelsMobileData && models.onMeteredWifi()) {
                        Hint("This Wi-Fi is metered (for example a phone's hotspot), so it counts as mobile data. To download over it, switch on \"Download over mobile data too\" above.")
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { models.pause(e.catalog!!) }) { Text("Pause") }
                        TextButton(onClick = { models.cancel(e.catalog!!) }) { Text("Cancel") }
                    }
                }
                Phase.DOWNLOADING -> {
                    Progress(status, null)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { models.pause(e.catalog!!) }) { Text("Pause") }
                        TextButton(onClick = { models.cancel(e.catalog!!) }) { Text("Cancel") }
                    }
                }
                Phase.CHECKING -> {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Hint("Checking the file (size and checksum)…")
                }
                Phase.PAUSED -> {
                    Progress(status, "Paused")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = ::startDownload) { Text("Resume") }
                        TextButton(onClick = { models.cancel(e.catalog!!) }) { Text("Cancel") }
                    }
                }
                Phase.FAILED -> {
                    Text(status.error ?: "The download failed", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = ::startDownload) { Text("Try again") }
                        if (status.done > 0) TextButton(onClick = { models.cancel(e.catalog!!) }) { Text("Discard") }
                    }
                }
                Phase.READY -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.CheckCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("On this tablet · chosen for ${e.task.title.lowercase()}", style = MaterialTheme.typography.bodyMedium)
                    }
                    SpeedTest(e, models, state)
                    TextButton(onClick = { confirmDelete = true }) { Text("Delete from this tablet") }
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete ${e.name}?") },
            text = {
                Text(
                    "Frees ${formatBytes(e.sizeBytes)}. " +
                        if (e.catalog != null) "You can download it again later." else "To use it again, import the file again.",
                )
            },
            confirmButton = { TextButton(onClick = { confirmDelete = false; models.delete(e) }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Fact(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Progress(status: ModelStatus, label: String?) {
    val fraction = if (status.total > 0) status.done.toFloat() / status.total else 0f
    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
    Hint(
        listOfNotNull(label, "${formatBytes(status.done)} of ${formatBytes(status.total)} (${(fraction * 100).toInt()}%)")
            .joinToString(" · "),
    )
}

@Composable
private fun SpeedTest(e: ModelEntry, models: ModelManager, state: ModelsState) {
    if (e.task != ModelTask.SUMMARY) {
        Hint("A speed test for speech models comes with speech to text.")
        return
    }
    val result = state.speed[e.key]
    val testing = state.testing == e.key
    var showSample by remember { mutableStateOf(false) }
    if (testing) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(12.dp))
            Hint("Testing: loading the model and summarising a sample note. This can take a minute…")
        }
        return
    }
    if (result == null) {
        Hint("Not tested yet. The speed test loads the model and summarises a short sample note, to show how fast it really is on this tablet.")
    } else if (!result.ok) {
        Text(
            "Speed test failed: ${result.error}. This model may not run on this tablet.",
            color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
        )
    } else {
        SpeedSummary(result)
        if (result.sample.isNotBlank()) {
            TextButton(onClick = { showSample = !showSample }) { Text(if (showSample) "Hide the test summary" else "Show the test summary") }
            if (showSample) {
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                    Text(result.sample, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(12.dp))
                }
            }
        }
    }
    OutlinedButton(onClick = { models.speedTest(e) }, enabled = state.testing == null) {
        Text(if (result == null) "Run speed test" else "Test again")
    }
}

@Composable
private fun SpeedSummary(r: SpeedResult) {
    // Roughly 0.75 English words per token.
    val words = r.decodeTps * 0.75
    Text("Measured: ${r.verdict}", style = MaterialTheme.typography.titleSmall)
    Hint(
        buildString {
            append("Loads in %.1f s on the %s, writes about %.0f words per second".format(r.loadSeconds, r.backend, words))
            if (r.summarySeconds > 0) append(". A summary of a 3-page note takes about %.0f s".format(r.summarySeconds))
            if (r.memoryMb > 0) append(". The app used ${formatBytes(r.memoryMb * 1_048_576L)} of memory while it ran")
            append('.')
        },
    )
}

/** "Import a model file": pick a file, name it, copy it in and check it. */
@Composable
private fun ImportButton(task: ModelTask, models: ModelManager, state: ModelsState, onImported: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var picked by remember { mutableStateOf<Uri?>(null) }
    var name by remember { mutableStateOf("") }
    var languages by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            picked = uri
            name = models.describe(uri).first.substringBeforeLast('.')
            languages = ""
        }
    }
    val importing = state.importing?.takeIf { it.task == task }
    if (importing != null) {
        val fraction = if (importing.total > 0) importing.done.toFloat() / importing.total else 0f
        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
        Hint("Copying and checking the model file… ${formatBytes(importing.done)}" + if (importing.total > 0) " of ${formatBytes(importing.total)}" else "")
    } else {
        TextButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = state.importing == null) {
            Icon(Icons.Outlined.FileOpen, null)
            Spacer(Modifier.width(8.dp))
            Text("Import a model file")
        }
    }

    picked?.let { uri ->
        AlertDialog(
            onDismissRequest = { picked = null },
            title = { Text("Import a model for ${task.title.lowercase()}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Hint("Needs ${task.fileHint}. The file is copied into Openink and checked; you can delete the original afterwards.")
                    OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                    OutlinedTextField(languages, { languages = it }, label = { Text("Languages (e.g. Hindi)") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    picked = null
                    scope.launch {
                        models.import(task, uri, name, languages)
                            .onSuccess(onImported)
                            .onFailure { error = it.message }
                    }
                }) { Text("Import") }
            },
            dismissButton = { TextButton(onClick = { picked = null }) { Text("Cancel") } },
        )
    }
    error?.let {
        AlertDialog(
            onDismissRequest = { error = null },
            title = { Text("Couldn't import the model") },
            text = { Text(it) },
            confirmButton = { TextButton(onClick = { error = null }) { Text("OK") } },
        )
    }
}
