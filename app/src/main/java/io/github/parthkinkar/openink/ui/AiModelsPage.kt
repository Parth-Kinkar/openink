package io.github.parthkinkar.openink.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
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
import io.github.parthkinkar.openink.ai.models.LivePhase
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

// Settings → AI models in the 2.0 look (FigCraft pages "Settings rebuild" and "AI model list").

enum class ModelListFetchPhase { NOT_FETCHED, FETCHING, FAILED, READY }

enum class ModelSizeFilter(val label: String) {
    ALL("All"),
    SMALL("Small (< 1.5 GB)"),
    MEDIUM("Medium"),
    LARGE("Large"),
}

@Immutable
data class ModelListUiState(
    val phase: ModelListFetchPhase = ModelListFetchPhase.NOT_FETCHED,
    val totalCount: Int = 0,
    val updatedLabel: String? = null,
    val error: String? = null,
    val showAll: Boolean = false,
    val sizeFilter: ModelSizeFilter = ModelSizeFilter.ALL,
)

@Immutable
data class ModelListItemUi(
    val id: String,
    val name: String,
    val maker: String,
    val sizeBytes: Long,
    val sizeLabel: String,
    val bestFor: String,
    val memoryLabel: String,
    val languages: String,
    val licence: String,
    val fit: Fit,
    val tested: Boolean,
    val downloaded: Boolean,
    val selected: Boolean,
    val status: ModelStatus,
    val speedResult: SpeedResult? = null,
    val isTestingSpeed: Boolean = false,
    val anyTestingSpeed: Boolean = false,
    val needsNewerApp: Boolean = false,
    val huggingFaceUrl: String? = null,
    val imported: Boolean = false,
    val entry: ModelEntry? = null,
)

@Immutable
data class ModelListActions(
    val onFetch: () -> Unit = {},
    val onCancelFetch: () -> Unit = {},
    val onSelect: (ModelListItemUi) -> Unit = {},
    val onToggleShowAll: (Boolean) -> Unit = {},
    val onSizeFilter: (ModelSizeFilter) -> Unit = {},
    val onDownload: (ModelListItemUi) -> Unit = {},
    val onPause: (ModelListItemUi) -> Unit = {},
    val onCancelDownload: (ModelListItemUi) -> Unit = {},
    val onDelete: (ModelListItemUi) -> Unit = {},
    val onSpeedTest: (ModelListItemUi) -> Unit = {},
    val onOpenHuggingFace: (ModelListItemUi) -> Unit = {},
)

/**
 * Full-screen Settings → AI models (used standalone from the editor's "Open AI models" link;
 * in Library Settings this same content lives inside the AI category).
 */
@Composable
fun AiModelsPage(
    settings: AppSettings,
    repo: SettingsRepository,
    onBack: () -> Unit,
    liveListState: ModelListUiState? = null,
    liveModels: List<ModelListItemUi>? = null,
    listActions: ModelListActions? = null,
) {
    SettingsPageFrame("AI models", "Optional on-device summaries and bring-your-own-key cloud AI", onBack, trailing = { PrivacyBadge() }) { wide ->
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.fillMaxWidth().then(if (wide) Modifier.widthIn(max = 760.dp) else Modifier),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                AiCategoryContent(settings, repo, wide = wide, liveListState = liveListState, liveModels = liveModels, listActions = listActions)
            }
        }
    }
}

/** Single-column AI settings content shared by [AiModelsPage] and Settings → AI category. */
@Composable
internal fun AiCategoryContent(
    settings: AppSettings,
    repo: SettingsRepository,
    wide: Boolean = true,
    liveListState: ModelListUiState? = null,
    liveModels: List<ModelListItemUi>? = null,
    listActions: ModelListActions? = null,
) {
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
    OnDeviceModels(settings, repo, models, state, device, wide = wide, liveListState = liveListState, liveModels = liveModels, listActions = listActions)
    CloudAiSection(settings, repo, wide = wide)
}

/** "Private · Never synced to Drive" at the end of the top bar. */
@Composable
internal fun PrivacyBadge() {
    val c = Oi.colors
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
    liveListState: ModelListUiState?,
    liveModels: List<ModelListItemUi>?,
    listActions: ModelListActions?,
) {
    val scope = rememberCoroutineScope()
    SettingsBlock("On this tablet") {
        SettingsGroup {
            DeviceRow(device)
            SettingsInsetRule()
            SettingsSwitchRow(
                "Download over mobile data too",
                "Off downloads models only on unmetered Wi-Fi. A phone's hotspot counts as mobile data.",
                settings.modelsMobileData,
                {
                    repo.setModelsMobileData(it)
                    scope.launch {
                        // Wait for the setting to be saved, then re-queue waiting downloads with the new rule.
                        repo.state.first { s -> s.modelsMobileData == it }
                        models.networkRuleChanged()
                    }
                },
                vertical = 12.dp,
            )
        }
    }
    ModelTask.entries.forEach { task ->
        SettingsBlock(task.title, taskHint(task)) {
            TaskCard(
                task = task,
                settings = settings,
                repo = repo,
                models = models,
                state = state,
                device = device,
                liveListState = liveListState,
                liveModels = liveModels,
                listActions = listActions,
            )
        }
        ImportFooter(task, models, state, wide, onImported = repo::setSummaryModel)
    }
}

@Composable
private fun DeviceRow(device: DeviceInfo) {
    val c = Oi.colors
    Row(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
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

private fun taskHint(task: ModelTask) = when (task) {
    ModelTask.SUMMARY -> "Writes summaries of your notes and explains selected text (handwriting, typed text and PDF text): the sparkle button in a notebook, on the lasso bar, or on selected text."
}

private fun inferMaker(e: ModelEntry): String = when {
    e.imported != null -> "Imported file"
    !e.catalog?.maker.isNullOrBlank() -> e.catalog!!.maker
    e.licence.contains("Google", ignoreCase = true) -> "Google"
    e.licence.contains("Alibaba", ignoreCase = true) -> "Alibaba Qwen"
    e.licence.contains("Microsoft", ignoreCase = true) -> "Microsoft"
    e.licence.contains("Meta", ignoreCase = true) -> "Meta"
    else -> "Hugging Face"
}

private fun inferHfUrl(e: ModelEntry): String? {
    return e.catalog?.page
}

private fun openExternalUrl(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure {
        Toast.makeText(context, "Couldn't open browser", Toast.LENGTH_SHORT).show()
    }
}

private fun ModelListItemUi.matchesSizeFilter(filter: ModelSizeFilter): Boolean = when (filter) {
    ModelSizeFilter.ALL -> true
    ModelSizeFilter.SMALL -> sizeBytes < 1_500_000_000L
    ModelSizeFilter.MEDIUM -> sizeBytes in 1_500_000_000L..3_000_000_000L
    ModelSizeFilter.LARGE -> sizeBytes > 3_000_000_000L
}

private fun ModelListItemUi.isActiveDownload(): Boolean =
    status.phase == Phase.DOWNLOADING || status.phase == Phase.WAITING || status.phase == Phase.CHECKING || status.phase == Phase.PAUSED

@Composable
private fun FullRule() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Oi.colors.outline))
}

@Composable
private fun TaskCard(
    task: ModelTask,
    settings: AppSettings,
    repo: SettingsRepository,
    models: ModelManager,
    state: ModelsState,
    device: DeviceInfo,
    liveListState: ModelListUiState? = null,
    liveModels: List<ModelListItemUi>? = null,
    listActions: ModelListActions? = null,
) {
    val context = LocalContext.current
    val entries = models.entries(task, state)
    val recommended = FitRules.recommended(task, device)
    val chosen = entries.firstOrNull { it.key == settings.summaryModel } ?: entries.firstOrNull { it.key == recommended?.id } ?: entries.first()
    fun fitOf(e: ModelEntry): Fit {
        val f = FitRules.fit(e.memoryMb, e.sizeBytes, models.isReady(e, state), device)
        return if (f == Fit.WORKS && e.catalog != null && e.catalog == recommended) Fit.RECOMMENDED else f
    }

    val builtInItems = entries.map { e ->
        val ready = models.isReady(e, state)
        val status = e.catalog?.let { state.statuses[it.id] } ?: ModelStatus(Phase.READY, e.sizeBytes, e.sizeBytes)
        ModelListItemUi(
            id = e.key,
            name = e.name,
            maker = inferMaker(e),
            sizeBytes = e.sizeBytes,
            sizeLabel = formatBytes(e.sizeBytes),
            bestFor = e.bestFor,
            memoryLabel = "about ${formatBytes(e.memoryMb * 1_048_576L)}" + if (e.imported != null) " (estimate)" else "",
            languages = e.languages,
            licence = e.licence,
            fit = fitOf(e),
            tested = e.catalog?.tested == true,
            downloaded = ready,
            selected = e.key == chosen.key,
            status = status,
            speedResult = state.speed[e.key],
            isTestingSpeed = state.testing == e.key,
            anyTestingSpeed = state.testing != null,
            needsNewerApp = state.incompatible.containsKey(e.key),
            huggingFaceUrl = inferHfUrl(e),
            imported = e.imported != null,
            entry = e,
        )
    }

    val items = liveModels ?: builtInItems
    // The live Hugging Face list: fetched only on tap, kept on the tablet (ModelManager.live).
    val live by models.live.collectAsState()
    val listState = liveListState ?: ModelListUiState(
        phase = when (live.phase) {
            LivePhase.NOT_FETCHED -> ModelListFetchPhase.NOT_FETCHED
            LivePhase.FETCHING -> ModelListFetchPhase.FETCHING
            LivePhase.FAILED -> ModelListFetchPhase.FAILED
            LivePhase.READY -> ModelListFetchPhase.READY
        },
        totalCount = items.size,
        updatedLabel = live.fetchedAt.takeIf { it > 0 }?.let { relativeTime(it).replaceFirstChar { c -> c.lowercase() } },
        error = live.error?.let { "Couldn't get the list ($it)." },
    )
    val actions = listActions ?: ModelListActions(
        onFetch = { models.fetchLive() },
        onCancelFetch = { models.cancelFetch() },
        onSelect = { item -> repo.setSummaryModel(item.id) },
        onDownload = { item -> item.entry?.catalog?.let(models::download) },
        onPause = { item -> item.entry?.catalog?.let(models::pause) },
        onCancelDownload = { item -> item.entry?.catalog?.let(models::cancel) },
        onDelete = { item -> item.entry?.let(models::delete) },
        onSpeedTest = { item -> item.entry?.let(models::speedTest) },
        onOpenHuggingFace = { item -> item.huggingFaceUrl?.let { openExternalUrl(context, it) } },
    )

    var localShowAll by rememberSaveable { mutableStateOf(listState.showAll) }
    var localFilter by rememberSaveable { mutableStateOf(listState.sizeFilter) }
    val showAll = if (liveListState != null) liveListState.showAll else localShowAll
    val sizeFilter = if (liveListState != null) liveListState.sizeFilter else localFilter

    val selectedItemId = items.firstOrNull { it.selected }?.id ?: items.firstOrNull()?.id
    var expandedId by rememberSaveable { mutableStateOf(selectedItemId) }

    var pendingNotificationModel by remember { mutableStateOf<ModelListItemUi?>(null) }
    var deleteConfirmItem by remember { mutableStateOf<ModelListItemUi?>(null) }

    fun triggerDownload(item: ModelListItemUi) {
        if (listActions != null && item.entry?.catalog == null) {
            listActions.onDownload(item)
            return
        }
        val catalog = item.entry?.catalog
        if (catalog != null) models.download(catalog) else actions.onDownload(item)
    }

    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
        pendingNotificationModel?.let(::triggerDownload)
        pendingNotificationModel = null
    }

    fun requestDownload(item: ModelListItemUi) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingNotificationModel = item
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            triggerDownload(item)
        }
    }

    val fitOrder = mapOf(
        Fit.RECOMMENDED to 0,
        Fit.WORKS to 1,
        Fit.SLOW to 2,
        Fit.NO_MEMORY to 3,
        Fit.NO_STORAGE to 4,
    )

    val isReadyList = listState.phase == ModelListFetchPhase.READY
    val filteredItems = remember(items, isReadyList, sizeFilter) {
        val base = if (isReadyList) items.filter { it.matchesSizeFilter(sizeFilter) } else items
        base.sortedWith(compareBy<ModelListItemUi> { fitOrder[it.fit] ?: 99 }.thenBy { it.name.lowercase() })
    }

    // Downloaded, imported, and actively downloading models stay visible even when rated Slow / Not enough.
    val primaryItems = remember(filteredItems, isReadyList) {
        if (!isReadyList) filteredItems
        else filteredItems.filter {
            it.fit == Fit.RECOMMENDED || it.fit == Fit.WORKS || it.downloaded || it.imported || it.isActiveDownload() || it.selected
        }
    }
    val hiddenSlow = remember(filteredItems, primaryItems, isReadyList) {
        if (!isReadyList) emptyList()
        else filteredItems.filter { it !in primaryItems && it.fit == Fit.SLOW }
    }
    val hiddenNoMemory = remember(filteredItems, primaryItems, isReadyList) {
        if (!isReadyList) emptyList()
        else filteredItems.filter { it !in primaryItems && it.fit == Fit.NO_MEMORY }
    }
    val hiddenNoStorage = remember(filteredItems, primaryItems, isReadyList) {
        if (!isReadyList) emptyList()
        else filteredItems.filter { it !in primaryItems && it.fit == Fit.NO_STORAGE }
    }
    val hiddenCount = hiddenSlow.size + hiddenNoMemory.size + hiddenNoStorage.size

    @Composable
    fun RenderModelRow(item: ModelListItemUi) {
        ModelListRow(
            item = item,
            expanded = expandedId == item.id,
            mobileDataAllowed = settings.modelsMobileData,
            onMeteredWifi = { models.onMeteredWifi() },
            onToggleSelect = {
                if (!item.needsNewerApp) {
                    actions.onSelect(item)
                    if (item.entry != null) repo.setSummaryModel(item.id)
                }
                expandedId = if (expandedId == item.id) null else item.id
            },
            onDownload = { requestDownload(item) },
            onPause = {
                val catalog = item.entry?.catalog
                if (catalog != null && listActions == null) models.pause(catalog) else actions.onPause(item)
            },
            onCancel = {
                val catalog = item.entry?.catalog
                if (catalog != null && listActions == null) models.cancel(catalog) else actions.onCancelDownload(item)
            },
            onDeleteRequest = { deleteConfirmItem = item },
            onSpeedTest = {
                val entry = item.entry
                if (entry != null && listActions == null) models.speedTest(entry) else actions.onSpeedTest(item)
            },
            onOpenHuggingFace = {
                if (listActions != null) listActions.onOpenHuggingFace(item)
                else item.huggingFaceUrl?.let { openExternalUrl(context, it) }
            },
        )
    }

    SettingsGroup {
        when (listState.phase) {
            ModelListFetchPhase.FETCHING -> {
                FetchingHeaderStrip(onCancel = actions.onCancelFetch)
                FullRule()
            }
            ModelListFetchPhase.FAILED -> {
                FailedFetchBanner(error = listState.error, onRetry = actions.onFetch)
                FullRule()
            }
            ModelListFetchPhase.READY -> {
                FetchedListHeader(
                    totalCount = listState.totalCount.takeIf { it > 0 } ?: items.size,
                    filteredCount = filteredItems.size,
                    updatedLabel = listState.updatedLabel,
                    sizeFilter = sizeFilter,
                    onSizeFilter = {
                        localFilter = it
                        actions.onSizeFilter(it)
                    },
                    onRefresh = actions.onFetch,
                )
                FullRule()
            }
            ModelListFetchPhase.NOT_FETCHED -> Unit
        }

        if (primaryItems.isEmpty() && hiddenCount == 0 && isReadyList) {
            Text(
                "No models match this size filter.",
                style = aiText(13.5f),
                color = Oi.colors.textMuted,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
            )
        } else {
            primaryItems.forEachIndexed { index, item ->
                if (index > 0) FullRule()
                RenderModelRow(item)
            }
        }

        if (isReadyList && showAll) {
            val fitSubGroups = listOf(
                "MAY BE SLOW" to hiddenSlow,
                "NOT ENOUGH MEMORY" to hiddenNoMemory,
                "NOT ENOUGH STORAGE" to hiddenNoStorage,
            )
            fitSubGroups.forEach { (label, groupItems) ->
                if (groupItems.isNotEmpty()) {
                    FullRule()
                    Box(Modifier.fillMaxWidth().background(Oi.colors.bg).padding(horizontal = 20.dp, vertical = 7.dp)) {
                        Text(label, style = aiText(11f, FontWeight.SemiBold).copy(letterSpacing = 0.08.em), color = Oi.colors.textMuted)
                    }
                    groupItems.forEach { item ->
                        FullRule()
                        RenderModelRow(item)
                    }
                }
            }
        }

        when {
            listState.phase == ModelListFetchPhase.NOT_FETCHED -> {
                FullRule()
                FindMoreModelsRow(onClick = actions.onFetch)
            }
            isReadyList && hiddenCount > 0 -> {
                FullRule()
                ShowAllModelsToggleRow(
                    totalCount = listState.totalCount.takeIf { it > 0 } ?: items.size,
                    slowCount = hiddenSlow.size,
                    unfitCount = hiddenNoMemory.size + hiddenNoStorage.size,
                    expanded = showAll,
                    onClick = {
                        val next = !showAll
                        localShowAll = next
                        actions.onToggleShowAll(next)
                    },
                )
            }
        }
    }

    deleteConfirmItem?.let { item ->
        AiConfirmDialog(
            title = "Delete ${item.name}?",
            text = "Frees ${item.sizeLabel}. " + if (!item.imported) "You can download it again later." else "To use it again, import the file again.",
            confirm = "Delete",
            onConfirm = {
                deleteConfirmItem = null
                val entry = item.entry
                if (entry != null && listActions == null) models.delete(entry) else actions.onDelete(item)
            },
            onDismiss = { deleteConfirmItem = null },
        )
    }
}

@Composable
private fun FetchingHeaderStrip(onCancel: () -> Unit) {
    val c = Oi.colors
    Row(
        Modifier.fillMaxWidth().background(c.field).padding(horizontal = 20.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(c.primarySoft),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(Modifier.size(18.dp), color = c.primary, strokeWidth = 2.dp)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Getting the model list…", style = aiText(14f, FontWeight.SemiBold), color = c.text)
            Text("Fetching Google's litert-community text models from Hugging Face.", style = aiText(12f), color = c.textMuted)
        }
        AiPill("Cancel", onCancel, AiPillKind.Secondary, height = 32.dp, fontSize = 12.5f)
    }
}

@Composable
private fun FailedFetchBanner(error: String?, onRetry: () -> Unit) {
    val c = Oi.colors
    val bg = if (LocalDarkUi.current) Color(0xFF3E1D21) else Color(0xFFFDECEC)
    Row(
        Modifier.fillMaxWidth().background(bg).padding(horizontal = 20.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SymIcon(Sym.Error, size = 20.dp, tint = c.danger, filled = true)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(error ?: "Couldn't get the list (offline?)", style = aiText(14f, FontWeight.SemiBold), color = c.danger)
            Text("Tested and downloaded models below still work.", style = aiText(12f), color = c.textMuted)
        }
        AiPill("Try again", onRetry, AiPillKind.Primary, height = 32.dp, fontSize = 12.5f)
    }
}

@Composable
private fun FetchedListHeader(
    totalCount: Int,
    filteredCount: Int,
    updatedLabel: String?,
    sizeFilter: ModelSizeFilter,
    onSizeFilter: (ModelSizeFilter) -> Unit,
    onRefresh: () -> Unit,
) {
    val c = Oi.colors
    val summary = buildString {
        append("$totalCount models")
        if (sizeFilter != ModelSizeFilter.ALL) append(" · $filteredCount matching")
        if (!updatedLabel.isNullOrBlank()) append(" · updated $updatedLabel")
    }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(summary, style = aiText(13f, FontWeight.Medium), color = c.textMuted, modifier = Modifier.weight(1f))
            Box(
                Modifier.size(32.dp).clip(CircleShape).background(c.field).border(1.dp, c.outline, CircleShape)
                    .clickable(role = Role.Button, onClick = onRefresh),
                contentAlignment = Alignment.Center,
            ) {
                SymIcon(Sym.Refresh, size = 18.dp, tint = c.text, contentDescription = "Refresh model list")
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ModelSizeFilter.entries.forEach { chip ->
                val selected = chip == sizeFilter
                val shape = RoundedCornerShape(15.dp)
                Box(
                    Modifier.height(30.dp).clip(shape)
                        .background(if (selected) c.primarySoft else c.field)
                        .border(1.dp, if (selected) c.primary else c.outline, shape)
                        .clickable(role = Role.Tab) { onSizeFilter(chip) }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        chip.label,
                        style = aiText(12.5f, if (selected) FontWeight.SemiBold else FontWeight.Medium),
                        color = if (selected) c.onPrimarySoft else c.textMuted,
                    )
                }
            }
        }
    }
}

@Composable
private fun FindMoreModelsRow(onClick: () -> Unit) {
    val c = Oi.colors
    Row(
        Modifier.fillMaxWidth().background(c.field).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(c.primarySoft),
            contentAlignment = Alignment.Center,
        ) {
            SymIcon(Sym.TravelExplore, size = 20.dp, tint = c.primary)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Find more models on Hugging Face", style = aiText(14f, FontWeight.SemiBold), color = c.primary)
            Text("Gets the current list of free on-device models. Nothing else is sent.", style = aiText(12f), color = c.textMuted)
        }
        SymIcon(Sym.ChevronRight, size = 20.dp, tint = c.primary)
    }
}

@Composable
private fun ShowAllModelsToggleRow(
    totalCount: Int,
    slowCount: Int,
    unfitCount: Int,
    expanded: Boolean,
    onClick: () -> Unit,
) {
    val c = Oi.colors
    val subParts = buildList {
        if (slowCount > 0) add("$slowCount that may be slow")
        if (unfitCount > 0) add("$unfitCount needing more memory or storage")
    }
    Row(
        Modifier.fillMaxWidth().background(c.field).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                if (expanded) "Show fewer models" else "Show all $totalCount models",
                style = aiText(13.5f, FontWeight.SemiBold),
                color = c.primary,
            )
            if (!expanded && subParts.isNotEmpty()) {
                Text(
                    "Includes ${subParts.joinToString(" and ")}",
                    style = aiText(12f),
                    color = c.textMuted,
                )
            }
        }
        SymIcon(if (expanded) Sym.ExpandLess else Sym.ExpandMore, size = 20.dp, tint = c.primary)
    }
}

@Composable
private fun ModelListRow(
    item: ModelListItemUi,
    expanded: Boolean,
    mobileDataAllowed: Boolean,
    onMeteredWifi: () -> Boolean,
    onToggleSelect: () -> Unit,
    onDownload: () -> Unit,
    onPause: () -> Unit,
    onCancel: () -> Unit,
    onDeleteRequest: () -> Unit,
    onSpeedTest: () -> Unit,
    onOpenHuggingFace: () -> Unit,
) {
    val c = Oi.colors
    val rowBg = if (item.selected) c.primarySoft else Color.Transparent
    val titleColor = when {
        item.needsNewerApp -> c.textMuted
        item.selected -> c.onPrimarySoft
        else -> c.text
    }
    val metaColor = when {
        item.needsNewerApp -> c.textMuted
        item.selected -> c.onPrimarySoft.copy(alpha = 0.85f)
        else -> c.textMuted
    }
    val dark = LocalDarkUi.current
    val orangeColor = if (dark) AiOrangeBase else Color(0xFF9A4A03)

    Column(Modifier.fillMaxWidth().background(rowBg)) {
        Column(
            Modifier.fillMaxWidth()
                .clickable(onClick = onToggleSelect)
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().then(if (item.needsNewerApp) Modifier.alpha(0.65f) else Modifier),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (item.selected) {
                    Box(
                        Modifier.size(20.dp).clip(CircleShape).background(c.primary),
                        contentAlignment = Alignment.Center,
                    ) { SymIcon(Sym.Check, size = 14.dp, tint = c.onPrimary) }
                } else {
                    Box(Modifier.size(20.dp).clip(CircleShape).border(1.5.dp, c.textFaint, CircleShape))
                }

                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(item.name, style = aiText(14.5f, FontWeight.SemiBold), color = titleColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    when {
                        item.isActiveDownload() -> {
                            val total = item.status.total.coerceAtLeast(1L)
                            val pct = ((item.status.done * 100) / total).toInt().coerceIn(0, 100)
                            val label = when (item.status.phase) {
                                Phase.DOWNLOADING -> "${item.maker} · ${item.sizeLabel} · Downloading $pct% (${formatBytes(item.status.done)} of ${formatBytes(item.status.total)})"
                                Phase.PAUSED -> "${item.maker} · ${item.sizeLabel} · Paused $pct% (${formatBytes(item.status.done)} of ${formatBytes(item.status.total)})"
                                Phase.WAITING -> "${item.maker} · ${item.sizeLabel} · ${if (mobileDataAllowed) "Waiting for connection…" else "Waiting for Wi-Fi…"}"
                                Phase.CHECKING -> "${item.maker} · ${item.sizeLabel} · Checking file…"
                                else -> "${item.maker} · ${item.sizeLabel}"
                            }
                            Text(
                                label,
                                style = aiText(12f, FontWeight.Medium),
                                color = if (item.status.phase == Phase.PAUSED || item.status.phase == Phase.WAITING) orangeColor else c.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        item.downloaded -> {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                SymIcon(Sym.CheckCircle, size = 13.dp, tint = aiGreen(), filled = true)
                                val note = buildString {
                                    append("${item.maker} · ${item.sizeLabel} · On this tablet")
                                    if (item.selected) append(" · chosen")
                                }
                                Text(note, style = aiText(12f, if (item.selected) FontWeight.Medium else FontWeight.Normal), color = metaColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        else -> {
                            Text("${item.maker} · ${item.sizeLabel}", style = aiText(12f), color = metaColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }

                if (item.needsNewerApp) {
                    val errBg = if (dark) Color(0xFF3E1D21) else Color(0xFFFDECEC)
                    TintPill("Needs update", errBg, c.danger, small = true)
                } else {
                    if (item.tested) {
                        TestedBadge(onSelected = item.selected)
                    } else if (item.selected) {
                        Box(
                            Modifier.height(20.dp).clip(RoundedCornerShape(10.dp)).background(c.card)
                                .border(1.dp, c.outline, RoundedCornerShape(10.dp)).padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) { Text("Not tested", style = aiText(11f, FontWeight.Medium), color = c.textMuted) }
                    } else {
                        Text("Not tested", style = aiText(11f, FontWeight.Medium), color = c.textMuted)
                    }
                    FitBadge(item.fit, small = true, onSelected = item.selected)
                }

                SymIcon(
                    if (expanded) Sym.ExpandLess else Sym.ExpandMore,
                    size = 20.dp,
                    tint = if (item.selected) c.onPrimarySoft else c.textMuted,
                )
            }

            if (item.isActiveDownload()) {
                val fraction = if (item.status.total > 0) (item.status.done.toFloat() / item.status.total).coerceIn(0f, 1f) else 0f
                val fill = if (item.status.phase == Phase.PAUSED || item.status.phase == Phase.WAITING) orangeColor else c.primary
                Box(Modifier.fillMaxWidth().padding(start = 32.dp).height(3.dp).clip(RoundedCornerShape(2.dp)).background(c.field)) {
                    if (item.status.phase == Phase.CHECKING) {
                        LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp), color = c.primary, trackColor = c.field, strokeCap = StrokeCap.Round, gapSize = 0.dp)
                    } else {
                        Box(Modifier.fillMaxWidth(fraction).height(3.dp).clip(RoundedCornerShape(2.dp)).background(fill))
                    }
                }
            }
        }

        AnimatedVisibility(visible = expanded) {
            Box(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 14.dp)) {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.card)
                        .border(1.dp, c.outline, RoundedCornerShape(14.dp))
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ModelAccordionDetails(
                        item = item,
                        mobileDataAllowed = mobileDataAllowed,
                        onMeteredWifi = onMeteredWifi,
                        onDownload = onDownload,
                        onPause = onPause,
                        onCancel = onCancel,
                        onDeleteRequest = onDeleteRequest,
                        onSpeedTest = onSpeedTest,
                        onOpenHuggingFace = onOpenHuggingFace,
                    )
                }
            }
        }
    }
}

@Composable
private fun TestedBadge(onSelected: Boolean) {
    val c = Oi.colors
    val shape = RoundedCornerShape(10.dp)
    Box(
        Modifier.height(20.dp).clip(shape)
            .background(if (onSelected) c.card else c.primarySoft)
            .then(if (onSelected) Modifier.border(1.dp, c.primary, shape) else Modifier)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text("Tested", style = aiText(11f, FontWeight.SemiBold), color = if (onSelected) c.primary else c.onPrimarySoft, maxLines = 1)
    }
}

/** "Recommended" / "Works" / "May be slow" / "Not enough …": a tinted pill. */
@Composable
private fun FitBadge(fit: Fit, small: Boolean = false, onSelected: Boolean = false) {
    val c = Oi.colors
    val dark = LocalDarkUi.current
    val (bg, fg) = when (fit) {
        Fit.RECOMMENDED -> if (onSelected) c.primary to c.onPrimary else c.primarySoft to c.onPrimarySoft
        Fit.WORKS -> (if (dark) Color(0xFF1B3B2B) else Color(0xFFE2F5EB)) to aiGreen()
        Fit.SLOW -> (if (dark) Color(0xFF382817) else Color(0xFFFEF3C7)) to (if (dark) AiOrangeBase else Color(0xFF9A4A03))
        Fit.NO_MEMORY, Fit.NO_STORAGE -> (if (dark) Color(0xFF3E1D21) else Color(0xFFFDECEC)) to c.danger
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

// ---- Chosen / expanded model details ------------------------------------------------------------

private fun fitExplanation(item: ModelListItemUi) = when (item.fit) {
    Fit.RECOMMENDED -> "The best model of this list that runs comfortably on this tablet."
    Fit.WORKS -> "Runs comfortably on this tablet."
    Fit.SLOW -> "Needs ${item.memoryLabel} of memory: it runs, but Android may close other apps, and it can stutter."
    Fit.NO_MEMORY -> "Needs ${item.memoryLabel} of memory, too much for this tablet."
    Fit.NO_STORAGE -> "Needs ${item.sizeLabel} plus 1 GB to spare; free up storage first."
}

@Composable
private fun ModelAccordionDetails(
    item: ModelListItemUi,
    mobileDataAllowed: Boolean,
    onMeteredWifi: () -> Boolean,
    onDownload: () -> Unit,
    onPause: () -> Unit,
    onCancel: () -> Unit,
    onDeleteRequest: () -> Unit,
    onSpeedTest: () -> Unit,
    onOpenHuggingFace: () -> Unit,
) {
    val c = Oi.colors
    val dark = LocalDarkUi.current

    if (item.needsNewerApp) {
        val errBg = if (dark) Color(0xFF3E1D21) else Color(0xFFFDECEC)
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(errBg)
                .border(1.dp, c.danger, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SymIcon(Sym.Error, size = 18.dp, tint = c.danger, filled = true)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("This model needs a newer Openink", style = aiText(13.5f, FontWeight.SemiBold), color = c.danger)
                Text(
                    "The file uses a newer AI engine format than this version supports. Check About for updates, or delete this file.",
                    style = aiText(12f, lineHeight = 16f),
                    color = c.textMuted,
                )
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (item.downloaded) {
                AiPill("Delete from this tablet", onDeleteRequest, AiPillKind.DangerText, height = 32.dp)
            }
            Spacer(Modifier.weight(1f))
            HuggingFaceLink(item.huggingFaceUrl, onOpenHuggingFace)
        }
        return
    }

    Text(item.bestFor, style = aiText(13.5f, lineHeight = 19f), color = c.text)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.bg).border(1.dp, c.outline, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Fact("Size", item.sizeLabel)
        Fact("Memory", item.memoryLabel)
        Fact("Languages", item.languages)
        Fact("Licence", item.licence)
    }

    if (!item.tested) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(c.field).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SymIcon(Sym.Info, size = 16.dp, tint = c.textMuted)
            Text(
                "Openink hasn't tested this model. Run the speed test after downloading to see how it runs.",
                style = aiText(12f, lineHeight = 16f),
                color = c.textMuted,
                modifier = Modifier.weight(1f),
            )
        }
    }

    Text(fitExplanation(item), style = aiText(12f), color = c.textMuted)

    when (item.status.phase) {
        Phase.NOT_DOWNLOADED -> {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AiPill(
                    "Download (${item.sizeLabel})",
                    onDownload,
                    AiPillKind.Primary,
                    height = 36.dp,
                    enabled = item.fit != Fit.NO_MEMORY && item.fit != Fit.NO_STORAGE,
                )
                Spacer(Modifier.weight(1f))
                HuggingFaceLink(item.huggingFaceUrl, onOpenHuggingFace)
            }
            if (!mobileDataAllowed) {
                Text(
                    "Downloads over Wi-Fi only. It keeps going if you leave the app; pause it here or in the notification.",
                    style = aiText(11.5f, lineHeight = 15f),
                    color = c.textMuted,
                )
            }
        }
        Phase.WAITING -> {
            DownloadProgress(item.status, if (mobileDataAllowed) "Waiting for a connection…" else "Waiting for Wi-Fi…", aiOrangeBar())
            if (!mobileDataAllowed && onMeteredWifi()) {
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
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                SmallActions {
                    AiPill("Pause", onPause, AiPillKind.Secondary)
                    AiPill("Cancel", onCancel, AiPillKind.Quiet)
                }
                Spacer(Modifier.weight(1f))
                HuggingFaceLink(item.huggingFaceUrl, onOpenHuggingFace)
            }
        }
        Phase.DOWNLOADING -> {
            DownloadProgress(item.status, null, c.primary)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                SmallActions {
                    AiPill("Pause", onPause, AiPillKind.Secondary)
                    AiPill("Cancel", onCancel, AiPillKind.Quiet)
                }
                Spacer(Modifier.weight(1f))
                HuggingFaceLink(item.huggingFaceUrl, onOpenHuggingFace)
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
            DownloadProgress(item.status, "Paused", c.primary)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                SmallActions {
                    AiPill("Resume", onDownload, AiPillKind.Primary)
                    AiPill("Cancel", onCancel, AiPillKind.Quiet)
                }
                Spacer(Modifier.weight(1f))
                HuggingFaceLink(item.huggingFaceUrl, onOpenHuggingFace)
            }
        }
        Phase.FAILED -> {
            val errBg = if (dark) Color(0xFF3E1D21) else Color(0xFFFDECEC)
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(errBg)
                    .border(1.dp, c.danger, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SymIcon(Sym.Error, size = 18.dp, tint = c.danger)
                Text(item.status.error ?: "The download failed", style = aiText(12.5f, FontWeight.Medium), color = c.danger)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                SmallActions {
                    AiPill("Try again", onDownload, AiPillKind.Primary)
                    if (item.status.done > 0) AiPill("Discard", onCancel, AiPillKind.Quiet)
                }
                Spacer(Modifier.weight(1f))
                HuggingFaceLink(item.huggingFaceUrl, onOpenHuggingFace)
            }
        }
        Phase.READY -> {
            SpeedTestBox(item.speedResult, item.isTestingSpeed, item.anyTestingSpeed, onSpeedTest)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Delete from this tablet",
                    style = aiText(12.5f, FontWeight.SemiBold),
                    color = c.danger,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onDeleteRequest).padding(vertical = 4.dp),
                )
                Spacer(Modifier.weight(1f))
                HuggingFaceLink(item.huggingFaceUrl, onOpenHuggingFace)
            }
        }
    }
}

@Composable
private fun HuggingFaceLink(url: String?, onClick: () -> Unit) {
    if (url.isNullOrBlank()) return
    val c = Oi.colors
    Row(
        Modifier.clip(RoundedCornerShape(6.dp)).clickable(role = Role.Button, onClick = onClick).padding(vertical = 4.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text("View on Hugging Face", style = aiText(12.5f, FontWeight.SemiBold), color = c.primary)
        SymIcon(Sym.OpenInNew, size = 15.dp, tint = c.primary)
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
private fun SpeedTestBox(result: SpeedResult?, isTesting: Boolean, anyTesting: Boolean, onTest: () -> Unit) {
    val c = Oi.colors
    if (isTesting) {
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
    val dark = LocalDarkUi.current
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.bg).border(1.dp, c.outline, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val again = AiPill(if (result == null) "Run speed test" else "Test again", onTest, AiPillKind.Secondary, height = 32.dp, fontSize = 12.5f, enabled = !anyTesting, render = false)
        when {
            result == null -> {
                Text("Speed not tested yet", style = aiText(13.5f, FontWeight.SemiBold), color = c.text)
                Text("The speed test loads the model and summarises a short sample note, to show how fast it really is on this tablet.", style = aiText(12f, lineHeight = 16f), color = c.textMuted)
                Row { Spacer(Modifier.weight(1f)); again() }
            }
            !result.ok -> {
                Text("Speed test failed: ${result.error}. This model may not run on this tablet.", style = aiText(12f, FontWeight.Medium, 16f), color = c.danger)
                Row { Spacer(Modifier.weight(1f)); again() }
            }
            else -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Measured: ${result.verdict}", style = aiText(13.5f, FontWeight.SemiBold), color = c.text, modifier = Modifier.weight(1f))
                    if (result.backend.isNotBlank()) {
                        TintPill(
                            result.backend,
                            if (dark) Color(0xFF1B3B2B) else Color(0xFFE2F5EB),
                            aiGreen(),
                            small = false,
                        )
                    }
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
                            if (showSample) "Hide the test summary" else "Show the test summary", style = aiText(12.5f, FontWeight.SemiBold), color = c.primary,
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
            val h = if (wide) 38.dp else 36.dp
            Row(
                Modifier.height(h).clip(RoundedCornerShape(h / 2)).background(c.field).border(1.dp, c.outline, RoundedCornerShape(19.dp))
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
    if (importing != null) {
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
            if (wide) Text(
                "Models are downloaded from Hugging Face (huggingface.co) only when you tap Download; no account is needed. " +
                    "They stay on this tablet: never synced to Google Drive and left out of Android's backup. Only one model is " +
                    "loaded at a time, and it's closed again right after use.",
                style = aiText(11.5f, lineHeight = 15f), color = c.textMuted, modifier = Modifier.weight(1f),
            ) else Text(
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
    padding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 18.dp),
    radius: Dp = 20.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = Oi.colors
    Column(
        modifier.clip(RoundedCornerShape(radius)).background(c.card).border(1.dp, c.outline, RoundedCornerShape(radius)).padding(padding),
        verticalArrangement = Arrangement.spacedBy(gap),
        content = content,
    )
}

/** A card holding one switch (20 dp corners, 20 dp at the sides): title, explanation, the panel switch. */
@Composable
internal fun AiSwitchCard(title: String, hint: String, checked: Boolean, onChange: (Boolean) -> Unit, vertical: Dp = 14.dp) {
    SettingsGroup {
        SettingsSwitchRow(title = title, hint = hint, checked = checked, onChange = onChange, vertical = vertical)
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
