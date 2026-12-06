package io.github.parthkinkar.openink.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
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

// Settings → AI models in the 2.0 look (FigCraft page "Settings": "Settings · AI Models · …" frames,
// "States & Variants", and the "Overlay / …" menus and dialogs).

/**
 * Full-screen Settings → AI models: the tablet, the on-device model for each task, then cloud AI
 * with the user's own key. Two columns on a landscape tablet, one in portrait.
 */
@Composable
fun AiModelsPage(settings: AppSettings, repo: SettingsRepository, onBack: () -> Unit) {
    val models = (LocalContext.current.applicationContext as OpeninkApp).models
    val state by models.state.collectAsState()
    var device by remember { mutableStateOf(models.device()) }
    // Free memory and storage change while downloading or when other apps run.
    LaunchedEffect(Unit) {
        while (true) {
            delay(4000)
            device = models.device()
        }
    }
    val c = Oi.colors
    BoxWithConstraints(Modifier.fillMaxSize().background(c.bg)) {
        val wide = maxWidth >= 1000.dp
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .statusBarsPadding()
                .padding(if (wide) PaddingValues(32.dp, 22.dp, 32.dp, 20.dp) else PaddingValues(26.dp, 22.dp, 26.dp, 22.dp)),
            verticalArrangement = Arrangement.spacedBy(if (wide) 12.dp else 10.dp),
        ) {
            AiTopBar(onBack)
            if (wide) {
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OnDeviceModels(settings, repo, models, state, device, wide = true)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        CloudAiSection(settings, repo, wide = true)
                    }
                }
            } else {
                OnDeviceModels(settings, repo, models, state, device, wide = false)
                CloudAiSection(settings, repo, wide = false)
            }
        }
    }
}

/** Back button, "AI models" with its subtitle, and the privacy badge. */
@Composable
private fun AiTopBar(onBack: () -> Unit) {
    val c = Oi.colors
    SettingsTopBar("AI models", "Optional on-device summaries and bring-your-own-key cloud AI", onBack) {
        Row(
            Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).background(c.field).border(1.dp, c.outline, RoundedCornerShape(16.dp))
                .padding(start = 10.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SymIcon(Sym.Lock, size = 15.dp, tint = c.primary)
            Text("Private · Never synced to Drive", style = aiText(12f, FontWeight.Medium), color = c.textMuted)
        }
    }
}

/** A settings page's top bar: 44 dp round back button, 28 sp title, 13 sp subtitle, optional item at the end. */
@Composable
internal fun SettingsTopBar(title: String, subtitle: String, onBack: () -> Unit, trailing: (@Composable () -> Unit)? = null) {
    val c = Oi.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(c.field).border(1.dp, c.outline, CircleShape).clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) { SymIcon(Sym.ArrowBack, size = 22.dp, tint = c.text, contentDescription = "Back") }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = OiType.ScreenTitle.copy(fontSize = 28.sp), color = c.text)
            Text(subtitle, style = aiText(13f), color = c.textMuted)
        }
        trailing?.invoke()
    }
}

@Composable
private fun OnDeviceModels(
    settings: AppSettings,
    repo: SettingsRepository,
    models: ModelManager,
    state: ModelsState,
    device: DeviceInfo,
    wide: Boolean,
) {
    val scope = rememberCoroutineScope()
    DeviceCard(device)
    AiSwitchCard(
        "Download over mobile data too",
        "Off: models download only over Wi-Fi that isn't metered (they're large). A phone's hotspot counts as mobile data.",
        settings.modelsMobileData,
    ) {
        repo.setModelsMobileData(it)
        scope.launch {
            // Wait for the setting to be saved, then re-queue waiting downloads with the new rule.
            repo.state.first { s -> s.modelsMobileData == it }
            models.networkRuleChanged()
        }
    }
    ModelTask.entries.forEach { task ->
        AiCapsHeader(task.title, taskHint(task))
        TaskCard(task, settings, repo, models, state, device)
        ImportFooter(task, models, state, wide, onImported = repo::setSummaryModel)
    }
}

@Composable
private fun DeviceCard(device: DeviceInfo) {
    val c = Oi.colors
    AiCard(padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(c.primarySoft), contentAlignment = Alignment.Center) {
                SymIcon(Sym.Memory, size = 22.dp, tint = c.onPrimarySoft)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("This tablet", style = aiText(15f, FontWeight.SemiBold), color = c.text)
                    Text("· ${device.chip} · ${device.android}", style = aiText(13f, FontWeight.Medium), color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    "Memory: ${formatBytes(device.totalRamBytes)} total, ${formatBytes(device.freeRamBytes)} free now   · Storage: ${formatBytes(device.freeStorageBytes)} free",
                    style = aiText(12.5f), color = c.textMuted,
                )
            }
        }
    }
}

private fun taskHint(task: ModelTask) = when (task) {
    ModelTask.SUMMARY -> "Writes summaries of your notes and explains selected text (handwriting, typed text and PDF text): the sparkle button in a notebook, on the lasso bar, or on selected text."
}

@Composable
private fun TaskCard(
    task: ModelTask,
    settings: AppSettings,
    repo: SettingsRepository,
    models: ModelManager,
    state: ModelsState,
    device: DeviceInfo,
) {
    val entries = models.entries(task, state)
    val recommended = FitRules.recommended(task, device)
    val chosen = entries.firstOrNull { it.key == settings.summaryModel } ?: entries.firstOrNull { it.key == recommended?.id } ?: entries.first()
    fun fitOf(e: ModelEntry): Fit {
        val f = FitRules.fit(e.memoryMb, e.sizeBytes, models.isReady(e, state), device)
        return if (f == Fit.WORKS && e.catalog != null && e.catalog == recommended) Fit.RECOMMENDED else f
    }
    AiCard(gap = 10.dp, padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
        ModelPicker(task, entries, chosen, ::fitOf, { models.isReady(it, state) }, onPick = { repo.setSummaryModel(it.key) })
        Box(Modifier.fillMaxWidth().height(1.dp).background(Oi.colors.outline))
        ModelDetails(chosen, fitOf(chosen), models, state, settings)
    }
}

// ---- The model picker ---------------------------------------------------------------------------

@Composable
private fun ModelPicker(
    task: ModelTask,
    entries: List<ModelEntry>,
    chosen: ModelEntry,
    fitOf: (ModelEntry) -> Fit,
    ready: (ModelEntry) -> Boolean,
    onPick: (ModelEntry) -> Unit,
) {
    val c = Oi.colors
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(14.dp)).background(c.field)
                .border(1.dp, c.outline, RoundedCornerShape(14.dp)).clickable { open = true }
                .padding(start = 16.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(chosen.name, style = aiText(15f, FontWeight.SemiBold), color = c.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            FitBadge(fitOf(chosen))
            SymIcon(Sym.ExpandMore, size = 20.dp, tint = c.textMuted, contentDescription = "Choose a model")
        }
        OiMenu(expanded = open, onDismiss = { open = false }, width = 390.dp) {
            Text(
                "${task.title} model".uppercase(), style = aiText(11.5f, FontWeight.SemiBold).copy(letterSpacing = 0.08.em), color = c.textFaint,
                modifier = Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp),
            )
            val catalog = entries.filter { it.catalog != null }
            val imported = entries.filter { it.catalog == null }
            catalog.forEach { e -> ModelMenuItem(e, e.key == chosen.key, fitOf(e), ready(e)) { onPick(e); open = false } }
            if (catalog.isNotEmpty() && imported.isNotEmpty()) Box(Modifier.fillMaxWidth().padding(vertical = 2.dp).height(1.dp).background(c.outline))
            imported.forEach { e -> ModelMenuItem(e, e.key == chosen.key, fitOf(e), ready(e)) { onPick(e); open = false } }
        }
    }
}

@Composable
private fun ModelMenuItem(e: ModelEntry, selected: Boolean, fit: Fit, ready: Boolean, onClick: () -> Unit) {
    val c = Oi.colors
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(12.dp))
            .background(if (selected) c.primarySoft else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (ready) SymIcon(Sym.CheckCircle, size = 18.dp, tint = aiGreen(), filled = true)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(e.name, style = aiText(14f, FontWeight.SemiBold), color = if (selected) c.onPrimarySoft else c.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                FitBadge(fit, small = true, onSelected = selected)
            }
            Text(
                formatBytes(e.sizeBytes) + (if (ready) " · on this tablet" else "") + " · " + e.bestFor,
                style = aiText(11.5f), color = if (selected) c.onPrimarySoft else c.textMuted, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        if (selected) SymIcon(Sym.Check, size = 18.dp, tint = c.onPrimarySoft)
    }
}

/** "Recommended" / "Works" / "May be slow" / "Not enough …": a tinted pill. */
@Composable
private fun FitBadge(fit: Fit, small: Boolean = false, onSelected: Boolean = false) {
    val c = Oi.colors
    val (bg, fg) = when (fit) {
        Fit.RECOMMENDED -> if (onSelected) c.primary to c.onPrimary else c.primarySoft to c.onPrimarySoft
        Fit.WORKS -> AiGreenBase.copy(alpha = 0.14f) to aiGreen()
        Fit.SLOW -> AiOrangeBase.copy(alpha = 0.14f) to aiOrange()
        Fit.NO_MEMORY, Fit.NO_STORAGE -> OiAccent.DeleteRed.copy(alpha = 0.14f) to c.danger
    }
    TintPill(fit.label, bg, fg, small)
}

@Composable
internal fun TintPill(label: String, bg: Color, fg: Color, small: Boolean = false, sym: String? = null) {
    val h = if (small) 20.dp else 24.dp
    Row(
        Modifier.height(h).clip(RoundedCornerShape(h / 2)).background(bg)
            .padding(start = if (sym != null) 8.dp else if (small) 8.dp else 10.dp, end = if (small) 8.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (sym != null) SymIcon(sym, size = 15.dp, tint = fg, filled = true)
        Text(label, style = aiText(if (small) 11f else 11.5f, FontWeight.SemiBold), color = fg, maxLines = 1)
    }
}

// ---- The chosen model ---------------------------------------------------------------------------

private fun fitExplanation(fit: Fit, e: ModelEntry) = when (fit) {
    Fit.RECOMMENDED -> "The best model of this list that runs comfortably on this tablet."
    Fit.WORKS -> "Runs comfortably on this tablet."
    Fit.SLOW -> "Needs about ${formatBytes(e.memoryMb * 1_048_576L)} of memory: it runs, but Android may close other apps, and it can stutter."
    Fit.NO_MEMORY -> "Needs about ${formatBytes(e.memoryMb * 1_048_576L)} of memory, too much for this tablet."
    Fit.NO_STORAGE -> "Needs ${formatBytes(e.sizeBytes)} plus 1 GB to spare; free up storage first."
}

@Composable
private fun ModelDetails(e: ModelEntry, fit: Fit, models: ModelManager, state: ModelsState, settings: AppSettings) {
    val c = Oi.colors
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

    Text(e.bestFor, style = aiText(14f, lineHeight = 19f), color = c.text)
    // Facts strip: four equal columns on the page background.
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.bg).border(1.dp, c.outline, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Fact("Size", formatBytes(e.sizeBytes))
        Fact("Memory", "about " + formatBytes(e.memoryMb * 1_048_576L) + if (e.imported != null) " (estimate)" else "")
        Fact("Languages", e.languages)
        Fact("Licence", e.licence)
    }
    Text(fitExplanation(fit, e), style = aiText(12f), color = c.textMuted)

    val catalog = e.catalog
    when (status.phase) {
        Phase.NOT_DOWNLOADED -> {
            AiPill("Download (${formatBytes(e.sizeBytes)})", ::startDownload, AiPillKind.Primary, height = 36.dp, enabled = fit != Fit.NO_MEMORY && fit != Fit.NO_STORAGE)
            if (!settings.modelsMobileData) Text("Downloads over Wi-Fi only. It keeps going if you leave the app; pause it here or in the notification.", style = aiText(11.5f, lineHeight = 15f), color = c.textMuted)
        }
        Phase.WAITING -> {
            DownloadProgress(status, if (settings.modelsMobileData) "Waiting for a connection…" else "Waiting for Wi-Fi…", aiOrangeBar())
            if (!settings.modelsMobileData && models.onMeteredWifi()) {
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(AiOrangeBase.copy(alpha = 0.10f))
                        .border(1.dp, AiOrangeBase.copy(alpha = 0.33f), RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Text(
                        "This Wi-Fi is metered (for example a phone's hotspot), so it counts as mobile data. To download over it, switch on \"Download over mobile data too\" above.",
                        style = aiText(11.5f, lineHeight = 15f), color = aiOrange(),
                    )
                }
            }
            SmallActions {
                AiPill("Pause", { catalog?.let(models::pause) }, AiPillKind.Secondary)
                AiPill("Cancel", { catalog?.let(models::cancel) }, AiPillKind.Quiet)
            }
        }
        Phase.DOWNLOADING -> {
            DownloadProgress(status, null, c.primary)
            SmallActions {
                AiPill("Pause", { catalog?.let(models::pause) }, AiPillKind.Secondary)
                AiPill("Cancel", { catalog?.let(models::cancel) }, AiPillKind.Quiet)
            }
        }
        Phase.CHECKING -> Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            LinearProgressIndicator(
                Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(2.5.dp)),
                color = c.primary, trackColor = c.field, strokeCap = StrokeCap.Round, gapSize = 0.dp,
            )
            Text("Checking the file (size and checksum)…", style = aiText(12f, FontWeight.Medium), color = c.primary)
        }
        Phase.PAUSED -> {
            DownloadProgress(status, "Paused", c.primary)
            SmallActions {
                AiPill("Resume", ::startDownload, AiPillKind.Primary)
                AiPill("Cancel", { catalog?.let(models::cancel) }, AiPillKind.Quiet)
            }
        }
        Phase.FAILED -> {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(OiAccent.DeleteRed.copy(alpha = 0.094f))
                    .border(1.dp, c.danger, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SymIcon(Sym.Error, size = 18.dp, tint = c.danger)
                Text(status.error ?: "The download failed", style = aiText(12.5f, FontWeight.Medium), color = c.danger)
            }
            SmallActions {
                AiPill("Try again", ::startDownload, AiPillKind.Primary)
                if (status.done > 0) AiPill("Discard", { catalog?.let(models::cancel) }, AiPillKind.Quiet)
            }
        }
        Phase.READY -> {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SymIcon(Sym.CheckCircle, size = 18.dp, tint = aiGreen(), filled = true)
                Text("On this tablet · chosen for ${e.task.title.lowercase()}", style = aiText(13.5f, FontWeight.SemiBold), color = c.text)
            }
            SpeedTest(e, models, state)
            Text(
                "Delete from this tablet", style = aiText(13f, FontWeight.SemiBold), color = c.danger,
                modifier = Modifier.padding(top = 2.dp).clip(RoundedCornerShape(6.dp)).clickable { confirmDelete = true },
            )
        }
    }

    if (confirmDelete) {
        AiConfirmDialog(
            title = "Delete ${e.name}?",
            text = "Frees ${formatBytes(e.sizeBytes)}. " + if (e.catalog != null) "You can download it again later." else "To use it again, import the file again.",
            confirm = "Delete",
            onConfirm = { confirmDelete = false; models.delete(e) },
            onDismiss = { confirmDelete = false },
        )
    }
}

@Composable
private fun RowScope.Fact(label: String, value: String) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = aiText(11.5f, FontWeight.Medium), color = Oi.colors.textFaint, maxLines = 1)
        Text(value, style = aiText(13f, FontWeight.SemiBold), color = Oi.colors.text)
    }
}

@Composable
private fun SmallActions(content: @Composable RowScope.() -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

/** The 5 dp progress bar and "1.14 GB of 2.59 GB (44%)". */
@Composable
private fun DownloadProgress(status: ModelStatus, label: String?, fill: Color) {
    val c = Oi.colors
    val fraction = if (status.total > 0) (status.done.toFloat() / status.total).coerceIn(0f, 1f) else 0f
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(2.5.dp)).background(c.field)) {
            Box(Modifier.fillMaxWidth(fraction).height(5.dp).clip(RoundedCornerShape(2.5.dp)).background(fill))
        }
        Text(
            listOfNotNull(label, "${formatBytes(status.done)} of ${formatBytes(status.total)} (${(fraction * 100).toInt()}%)").joinToString(" · "),
            style = aiText(11.5f), color = c.textMuted,
        )
    }
}

@Composable
private fun SpeedTest(e: ModelEntry, models: ModelManager, state: ModelsState) {
    val c = Oi.colors
    val result = state.speed[e.key]
    if (state.testing == e.key) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(c.bg).border(1.dp, c.outline, RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CircularProgressIndicator(Modifier.size(14.dp), color = c.primary, strokeWidth = 1.5.dp)
            Text("Testing: loading the model and summarising a sample note. This can take a minute…", style = aiText(12f, FontWeight.Medium), color = c.primary)
        }
        return
    }
    var showSample by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.bg).border(1.dp, c.outline, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val again = AiPill(if (result == null) "Run speed test" else "Test again", { models.speedTest(e) }, AiPillKind.Secondary, height = 34.dp, fontSize = 13f, enabled = state.testing == null, render = false)
        when {
            result == null -> {
                Text("Speed not tested yet", style = aiText(14f, FontWeight.SemiBold), color = c.text)
                Text("The speed test loads the model and summarises a short sample note, to show how fast it really is on this tablet.", style = aiText(12f, lineHeight = 16f), color = c.textMuted)
                Row { Spacer(Modifier.weight(1f)); again() }
            }
            !result.ok -> {
                Text("Speed test failed: ${result.error}. This model may not run on this tablet.", style = aiText(12f, FontWeight.Medium, 16f), color = c.danger)
                Row { Spacer(Modifier.weight(1f)); again() }
            }
            else -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Measured: ${result.verdict}", style = aiText(14f, FontWeight.SemiBold), color = c.text, modifier = Modifier.weight(1f))
                    if (result.backend.isNotBlank()) TintPill(result.backend, AiGreenBase.copy(alpha = 0.14f), aiGreen(), small = false)
                }
                Text(speedText(result), style = aiText(12f, lineHeight = 16f), color = c.textMuted)
                if (showSample && result.sample.isNotBlank()) {
                    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(c.field).padding(horizontal = 10.dp, vertical = 8.dp)) {
                        Text(result.sample, style = aiText(12f, lineHeight = 17f), color = c.text)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (result.sample.isNotBlank()) {
                        Text(
                            if (showSample) "Hide the test summary" else "Show the test summary", style = aiText(13f, FontWeight.SemiBold), color = c.primary,
                            modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { showSample = !showSample }.padding(vertical = 4.dp),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    again()
                }
            }
        }
    }
}

private fun speedText(r: SpeedResult): String = buildString {
    // Roughly 0.75 English words per token.
    val words = r.decodeTps * 0.75
    append("Loads in %.1f s on the %s, writes about %.0f words per second".format(r.loadSeconds, r.backend, words))
    if (r.summarySeconds > 0) append(". A summary of a 3-page note takes about %.0f s".format(r.summarySeconds))
    if (r.memoryMb > 0) append(". The app used ${formatBytes(r.memoryMb * 1_048_576L)} of memory while it ran")
    append('.')
}

// ---- Import -------------------------------------------------------------------------------------

/** "Import a model file" (pick a file, name it, copy it in and check it) and the privacy note. */
@Composable
private fun ImportFooter(task: ModelTask, models: ModelManager, state: ModelsState, wide: Boolean, onImported: (String) -> Unit) {
    val c = Oi.colors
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
    val button: @Composable () -> Unit = {
        if (importing != null) {
            AiCard(Modifier.fillMaxWidth(), gap = 8.dp, padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp), radius = 16.dp) {
                Text("Importing the model file", style = aiText(14f, FontWeight.SemiBold), color = c.text)
                val status = ModelStatus(Phase.DOWNLOADING, importing.done, importing.total)
                val fraction = if (importing.total > 0) (importing.done.toFloat() / importing.total).coerceIn(0f, 1f) else 0f
                Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(2.5.dp)).background(c.field)) {
                    Box(Modifier.fillMaxWidth(fraction).height(5.dp).clip(RoundedCornerShape(2.5.dp)).background(c.primary))
                }
                Text(
                    "Copying and checking the model file… ${formatBytes(status.done)}" + if (status.total > 0) " of ${formatBytes(status.total)}" else "",
                    style = aiText(11.5f), color = c.textMuted,
                )
            }
        } else {
            Row(
                Modifier.height(38.dp).clip(RoundedCornerShape(19.dp)).background(c.field).border(1.dp, c.outline, RoundedCornerShape(19.dp))
                    .clickable(enabled = state.importing == null) { picker.launch(arrayOf("*/*")) }
                    .padding(start = 14.dp, end = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SymIcon(Sym.FolderOpen, size = 18.dp, tint = c.primary)
                Text("Import a model file", style = aiText(13.5f, FontWeight.SemiBold), color = c.text)
            }
        }
    }
    if (wide || importing != null) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            button()
            Text(
                "Models are downloaded from Hugging Face (huggingface.co) only when you tap Download; no account is needed. " +
                    "They stay on this tablet: never synced to Google Drive and left out of Android's backup. Only one model is " +
                    "loaded at a time, and it's closed again right after use.",
                style = aiText(11.5f, lineHeight = 15f), color = c.textMuted,
            )
        }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            button()
            Text(
                "Models come from Hugging Face (huggingface.co) only when you tap Download; no account needed. Never synced to Drive; only one is loaded at a time.",
                style = aiText(11.5f, lineHeight = 15f), color = c.textMuted, modifier = Modifier.weight(1f),
            )
        }
    }

    picked?.let { uri ->
        AiDialog(onDismiss = { picked = null }) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Import a model for ${task.title.lowercase()}", style = OiType.DialogTitle, color = c.text, modifier = Modifier.weight(1f))
                Box(Modifier.size(36.dp).clip(CircleShape).background(c.field).clickable { picked = null }, contentAlignment = Alignment.Center) {
                    SymIcon(Sym.Close, size = 20.dp, tint = c.textMuted, contentDescription = "Close")
                }
            }
            Text("Needs ${task.fileHint}. The file is copied into Openink and checked; you can delete the original afterwards.", style = aiText(13.5f, lineHeight = 19f), color = c.textMuted)
            AiLabeledField("Name", name, { name = it }, "Model name")
            AiLabeledField("Languages (e.g. Hindi)", languages, { languages = it }, "English, Hindi")
            AiDialogButtons {
                AiPill("Cancel", { picked = null }, AiPillKind.Secondary, height = 42.dp, fontSize = 14f, padH = 20.dp, border = false)
                AiPill("Import", {
                    picked = null
                    scope.launch {
                        models.import(task, uri, name, languages)
                            .onSuccess(onImported)
                            .onFailure { error = it.message }
                    }
                }, AiPillKind.Primary, height = 42.dp, fontSize = 14f, padH = 22.dp, enabled = name.isNotBlank())
            }
        }
    }
    error?.let {
        AiDialog(onDismiss = { error = null }) {
            Text("Couldn't import the model", style = OiType.DialogTitle, color = c.text)
            Text(it, style = aiText(14.5f, lineHeight = 20f), color = c.textMuted)
            AiDialogButtons { AiPill("OK", { error = null }, AiPillKind.Primary, height = 42.dp, fontSize = 14f, padH = 22.dp) }
        }
    }
}

// ---- Shared pieces (also used by CloudAiSettings.kt) ----------------------------------------------

internal val AiGreenBase = Color(0xFF3DD68C)
internal val AiOrangeBase = Color(0xFFF59E42)

/** Green text on its 14 % tint: brighter on dark, deeper on light (FigCraft #3DD68C / #13854E). */
@Composable
internal fun aiGreen() = if (LocalDarkUi.current) AiGreenBase else Color(0xFF13854E)

@Composable
internal fun aiOrange() = if (LocalDarkUi.current) AiOrangeBase else Color(0xFFB45309)

@Composable
private fun aiOrangeBar() = AiOrangeBase

internal fun aiText(size: Float, weight: FontWeight = FontWeight.Normal, lineHeight: Float? = null) = TextStyle(
    fontFamily = InterFamily, fontWeight = weight, fontSize = size.sp,
    lineHeight = lineHeight?.sp ?: androidx.compose.ui.unit.TextUnit.Unspecified,
)

/** A settings card: `card` surface, 1 dp `outline`, 18 dp corners. */
@Composable
internal fun AiCard(
    modifier: Modifier = Modifier.fillMaxWidth(),
    gap: Dp = 10.dp,
    padding: PaddingValues = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
    radius: Dp = 18.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = Oi.colors
    Column(
        modifier.clip(RoundedCornerShape(radius)).background(c.card).border(1.dp, c.outline, RoundedCornerShape(radius)).padding(padding),
        verticalArrangement = Arrangement.spacedBy(gap),
        content = content,
    )
}

/** "SUMMARIES" in `primary` caps with its explanation under it. */
@Composable
internal fun AiCapsHeader(title: String, hint: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title.uppercase(), style = OiType.Caps, color = Oi.colors.primary)
        Text(hint, style = aiText(12f, lineHeight = 16f), color = Oi.colors.textMuted)
    }
}

/** A card holding one switch: title, explanation, the panel switch. */
@Composable
internal fun AiSwitchCard(title: String, hint: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val c = Oi.colors
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.card).border(1.dp, c.outline, RoundedCornerShape(16.dp))
            .clickable(role = Role.Switch) { onChange(!checked) }.padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = aiText(14.5f, FontWeight.Medium), color = c.text)
            Text(hint, style = aiText(12f, lineHeight = 16f), color = c.textMuted)
        }
        PanelSwitch(checked, onChange)
    }
}

internal enum class AiPillKind { Primary, Secondary, Quiet, Danger, DangerText, Link }

/**
 * The page's pill buttons: Primary (filled), Secondary (`field` with an `outline` ring), Quiet
 * (text only, muted), Danger (red fill), DangerText (`field` pill with red text). With
 * [render] = false it returns the pill to draw later instead of drawing it.
 */
@Composable
internal fun AiPill(
    label: String,
    onClick: () -> Unit,
    kind: AiPillKind,
    height: Dp = 32.dp,
    fontSize: Float = 12.5f,
    padH: Dp = if (kind == AiPillKind.Quiet || kind == AiPillKind.Link) 12.dp else if (height >= 36.dp) 16.dp else 14.dp,
    enabled: Boolean = true,
    border: Boolean = true,
    render: Boolean = true,
): @Composable () -> Unit {
    val pill: @Composable () -> Unit = {
        val c = Oi.colors
        val (bg, fg) = when {
            !enabled -> (if (kind == AiPillKind.Quiet || kind == AiPillKind.Link) Color.Transparent else c.field) to c.textFaint
            kind == AiPillKind.Primary -> c.primary to c.onPrimary
            kind == AiPillKind.Secondary -> c.field to c.text
            kind == AiPillKind.Quiet -> Color.Transparent to c.textMuted
            kind == AiPillKind.Danger -> OiAccent.DeleteRed to Color.White
            kind == AiPillKind.Link -> Color.Transparent to c.primary
            else -> c.field to c.danger
        }
        val shape = RoundedCornerShape(height / 2)
        val ring = enabled && border && (kind == AiPillKind.Secondary || kind == AiPillKind.DangerText)
        Box(
            Modifier.height(height).clip(shape).background(bg)
                .then(if (ring) Modifier.border(1.dp, c.outline, shape) else Modifier)
                .clickable(enabled = enabled, onClick = onClick).padding(horizontal = padH),
            contentAlignment = Alignment.Center,
        ) { Text(label, style = aiText(fontSize, FontWeight.SemiBold), color = fg, maxLines = 1) }
    }
    if (render) pill()
    return pill
}

/** A dialog of this page: the 2.0 [OiDialog] with the design's 14 dp spacing. */
@Composable
internal fun AiDialog(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    OiDialog(onDismiss = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
    }
}

@Composable
internal fun AiDialogButtons(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** "Delete …?" / "Remove the … key?": title, explanation, Cancel and a red button. */
@Composable
internal fun AiConfirmDialog(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AiDialog(onDismiss) {
        Text(title, style = OiType.DialogTitle, color = Oi.colors.text)
        Text(text, style = aiText(14.5f, lineHeight = 20f), color = Oi.colors.textMuted)
        AiDialogButtons {
            AiPill("Cancel", onDismiss, AiPillKind.Secondary, height = 42.dp, fontSize = 14f, padH = 20.dp, border = false)
            AiPill(confirm, onConfirm, AiPillKind.Danger, height = 42.dp, fontSize = 14f, padH = 22.dp)
        }
    }
}

/** A dialog field with its small label above: `field` box, 1 dp ring (`primary` while focused). */
@Composable
private fun AiLabeledField(label: String, value: String, onChange: (String) -> Unit, placeholder: String) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = aiText(12f, FontWeight.SemiBold), color = Oi.colors.textFaint)
        AiTextField(value, onChange, placeholder, height = 48.dp, fontSize = 14.5f, weight = FontWeight.Medium)
    }
}

/** The page's text box (API keys, import names). [error] draws the ring in `danger`. */
@Composable
internal fun AiTextField(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    height: Dp = 46.dp,
    fontSize: Float = 14f,
    weight: FontWeight = FontWeight.Normal,
    enabled: Boolean = true,
    error: Boolean = false,
    password: Boolean = false,
) {
    val c = Oi.colors
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(14.dp)
    Box(
        modifier.height(height).clip(shape).background(c.field)
            .border(1.dp, if (error) c.danger else if (focused) c.primary else c.outline, shape)
            .padding(start = 16.dp, end = 14.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (value.isEmpty()) Text(placeholder, style = aiText(fontSize), color = c.textFaint, maxLines = 1)
        BasicTextField(
            value = value,
            onValueChange = onChange,
            enabled = enabled,
            singleLine = true,
            textStyle = aiText(fontSize, weight).copy(color = c.text),
            cursorBrush = SolidColor(c.primary),
            interactionSource = interaction,
            visualTransformation = if (password) androidx.compose.ui.text.input.PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = if (password) KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false, imeAction = ImeAction.Done)
            else KeyboardOptions(imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
