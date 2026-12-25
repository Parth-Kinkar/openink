package io.github.parthkinkar.openink.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.RectF
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.content.getSystemService
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.ai.CANVAS_REGION
import io.github.parthkinkar.openink.ai.Explainer
import io.github.parthkinkar.openink.ai.ModelState
import io.github.parthkinkar.openink.ai.Summarizer
import io.github.parthkinkar.openink.ai.SummaryStyle
import io.github.parthkinkar.openink.ai.TextGenerator
import io.github.parthkinkar.openink.ai.cloud.CloudAi
import io.github.parthkinkar.openink.ai.cloud.CloudAiException
import io.github.parthkinkar.openink.ai.cloud.CloudProvider
import io.github.parthkinkar.openink.ai.models.DeviceInfo
import io.github.parthkinkar.openink.ai.models.LlmRunner
import io.github.parthkinkar.openink.ai.models.LlmSession
import io.github.parthkinkar.openink.ai.models.ModelTask
import io.github.parthkinkar.openink.canvas.InkSurfaceView
import io.github.parthkinkar.openink.canvas.PagedCanvasView
import io.github.parthkinkar.openink.export.PngExporter
import io.github.parthkinkar.openink.storage.DiskDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Where the AI panel was opened from. */
sealed interface AiPanelSource {
    /** The sparkle button in the left cluster: summaries of pages or the notebook. */
    data object Notebook : AiPanelSource
    /** The lasso bar: the selection can be summarised or explained. */
    data object Lasso : AiPanelSource
    /** "Explain" on text selected with a long press. [bounds] are in document coordinates. */
    data class Text(val text: String, val regionKey: String, val bounds: RectF?) : AiPanelSource
}

private enum class AiTask(val label: String) { SUMMARIZE("Summarize"), EXPLAIN("Explain") }

/** What the Summarize panel summarises. */
private enum class SummaryScope(val label: String) {
    SELECTION("Selection"),
    PAGE("This page"),
    NOTEBOOK("Whole notebook"),
    PAGES("Pages…"),
    CANVAS("Whole canvas"),
}

private sealed interface Phase {
    data object Idle : Phase
    data object ReadingNotes : Phase
    data class LoadingModel(val name: String) : Phase
    data class ReadingPart(val part: Int, val parts: Int) : Phase
    data class Writing(val text: String, val title: String = "") : Phase
    data class Done(val text: String, val title: String, val by: String, val cloud: Boolean) : Phase
    data class Failed(val message: String) : Phase
}

/**
 * The AI side panel: summarise pages, the notebook or a selection, or explain selected text, then
 * add the result as a page, put it in a text box, or copy it. Written by the on-device model or,
 * when the user saved a key, by Claude or Gemini. The on-device model stays loaded while the panel
 * is open (so a second answer starts quickly) and is unloaded when it closes.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SummaryPanel(
    surface: InkSurfaceView,
    notebookId: String,
    notebookTitle: String,
    source: AiPanelSource,
    viewOnly: Boolean,
    /** Saves the notebook (on the disk thread). */
    save: () -> Unit,
    onOpenAiModels: () -> Unit,
    /** A text box is about to be added (the editor switches to the lasso, so it ends up selected and can be moved). */
    onTextBoxAdded: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    val settings by app.settings.state.collectAsState()
    val ai by app.ai.state.collectAsState()
    val modelsState by app.models.state.collectAsState()
    val cloudState by app.cloud.state.collectAsState()
    val scope = rememberCoroutineScope()
    val paged = surface as? PagedCanvasView
    val fromLasso = source == AiPanelSource.Lasso
    val textSource = source as? AiPanelSource.Text

    // The selection as it was when the panel opened (it may change or go away later).
    val selectedInk = remember { if (fromLasso) surface.selectedInk() else emptyList() }
    val selectedTyped = remember { if (fromLasso) surface.selectedTypedText() else emptyList() }
    val selectionBounds = remember { if (fromLasso) surface.selectionDocBounds() else textSource?.bounds }
    /** The page (or "canvas") the selection is on: context for Explain, and the picture sent to a cloud model. */
    val selectionRegion = remember {
        when {
            textSource != null -> textSource.regionKey
            fromLasso && paged != null -> surface.selectionRegionKey()
            fromLasso -> CANVAS_REGION
            else -> null
        }
    }

    var task by remember { mutableStateOf(if (textSource != null) AiTask.EXPLAIN else AiTask.SUMMARIZE) }
    val scopes = buildList {
        if (source != AiPanelSource.Notebook) add(SummaryScope.SELECTION)
        if (paged != null) addAll(listOf(SummaryScope.PAGE, SummaryScope.NOTEBOOK, SummaryScope.PAGES)) else add(SummaryScope.CANVAS)
    }
    var what by remember { mutableStateOf(scopes.first()) }
    var style by remember { mutableStateOf(SummaryStyle.KEY_POINTS) }
    val pageCount = paged?.pageCount() ?: 0
    var fromPage by remember { mutableStateOf(((paged?.currentPageIndex() ?: 0) + 1).toString()) }
    var toPage by remember { mutableStateOf(pageCount.toString()) }
    var phase by remember { mutableStateOf<Phase>(Phase.Idle) }
    var job by remember { mutableStateOf<Job?>(null) }
    var session by remember { mutableStateOf<LlmSession?>(null) }
    var sessionKey by remember { mutableStateOf<String?>(null) }
    var askConsent by remember { mutableStateOf<CloudProvider?>(null) }

    val model = app.models.chosen(ModelTask.SUMMARY, modelsState)
    val modelReady = app.models.isReady(model, modelsState)
    // This tablet, or a cloud provider the user saved a key for.
    val cloud: CloudProvider? = CloudProvider.entries.firstOrNull { it.name == settings.aiEngine && it in cloudState.keys }
    val busy = phase is Phase.ReadingNotes || phase is Phase.LoadingModel || phase is Phase.ReadingPart || phase is Phase.Writing
    val selectionScope = task == AiTask.EXPLAIN || what == SummaryScope.SELECTION

    // Leaving the panel (or the notebook) stops the answer and unloads the model.
    DisposableEffect(Unit) {
        onDispose {
            job?.cancel()
            session?.let { s -> app.appScope.launch { runCatching { s.closeWhenIdle() } } }
        }
    }
    BackHandler {
        if (busy) job?.cancel() else onClose()
    }

    fun pageRange(): IntRange? {
        val a = fromPage.toIntOrNull() ?: return null
        val b = toPage.toIntOrNull() ?: return null
        if (a < 1 || b > pageCount || a > b) return null
        return (a - 1)..(b - 1)
    }

    fun titleFor(range: IntRange?, explained: String): String = when {
        task == AiTask.EXPLAIN -> "Explanation of “" + explained.replace('\n', ' ').trim().let { if (it.length > 50) it.take(48).trimEnd() + "…" else it } + "”"
        what == SummaryScope.SELECTION -> "Summary of the selection"
        what == SummaryScope.PAGE -> "Summary of page ${(range?.first ?: 0) + 1}"
        what == SummaryScope.PAGES -> if (range == null || range.first == range.last) "Summary of page ${(range?.first ?: 0) + 1}" else "Summary of pages ${range.first + 1}–${range.last + 1}"
        else -> "Summary of $notebookTitle"
    }

    /** Saves the notebook and brings its search index (where page text comes from) up to date. */
    suspend fun readNotebook() {
        save()
        withContext(DiskDispatcher) {} // after the save, which runs on this thread
        app.ai.indexNow(notebookId)
    }

    /** The selected text (lasso: recognised writing + text boxes; long press: the words). */
    suspend fun selectedText(): String {
        textSource?.let { return it.text }
        val ink = if (selectedInk.isNotEmpty() && app.ai.canReadInk) app.ai.recognise(selectedInk) else ""
        return (listOf(ink) + selectedTyped).filter { it.isNotBlank() }.joinToString("\n\n")
    }

    /** Collects the text to summarise. */
    suspend fun notes(range: IntRange?): String {
        if (what == SummaryScope.SELECTION) return selectedText()
        readNotebook()
        val regions = app.ai.regionTexts(notebookId)
        val wanted = when (what) {
            SummaryScope.PAGE, SummaryScope.PAGES -> regions.filter { it.page != null && range != null && it.page in range }
            else -> regions
        }
        return wanted.map { it.text }.filter { it.isNotBlank() }.joinToString("\n\n")
    }

    /** The text of the page the selection is on (the whole canvas on a canvas), for Explain. */
    suspend fun selectionPageText(): String {
        readNotebook()
        val region = if (paged == null) CANVAS_REGION else selectionRegion
        return app.ai.regionTexts(notebookId).firstOrNull { it.regionKey == region }?.text.orEmpty()
    }

    /**
     * The page to give the model a picture of: the page on screen or the selection's page; the
     * whole canvas for "Whole canvas". Null = no picture for this choice.
     */
    fun pictureTarget(range: IntRange?): Pair<String?, Boolean>? = when {
        selectionScope -> if (paged != null) selectionRegion?.let { it to true } else null
        what == SummaryScope.PAGE -> paged?.pageList()?.getOrNull(range?.first ?: return null)?.id?.let { it to true }
        what == SummaryScope.PAGES && range != null && range.first == range.last -> paged?.pageList()?.getOrNull(range.first)?.id?.let { it to true }
        what == SummaryScope.CANVAS -> null to true
        else -> null
    }

    /**
     * The picture itself. Cloud models get one only when that's switched on. On the tablet it never
     * leaves the device, so a model that reads pictures gets one whenever the page's text was
     * recognised (handwriting, PDF) and may be misread. Not for a whole canvas (too small to read at
     * the detail these models use) or a summary of a selection (they'd summarise the whole page).
     */
    suspend fun picture(range: IntRange?, model: TextGenerator): ByteArray? {
        val (pageId, _) = pictureTarget(range) ?: return null
        if (cloud != null) {
            if (!settings.cloudSendPicture) return null
        } else {
            if (!model.readsImages || pageId == null || (selectionScope && task == AiTask.SUMMARIZE)) return null
            if (app.ai.regionTexts(notebookId).none { it.regionKey == pageId && it.recognised }) return null
        }
        save()
        return withContext(DiskDispatcher) {
            runCatching { PngExporter.jpegForAi(app.notebookStore, notebookId, pageId) }
                .onFailure { Log.w("OpeninkSummary", "Couldn't draw the page for the AI", it) }.getOrNull()
        }
    }

    /** The model to use: a cloud model, or the on-device one (loaded the first time). */
    suspend fun generator(): TextGenerator {
        if (cloud != null) return app.cloud.generator(cloud) ?: throw CloudAiException("The ${cloud.title} key is missing. Add it again in Settings → AI models.")
        if (session == null || sessionKey != model.key) {
            session?.closeWhenIdle()
            session = null
            phase = Phase.LoadingModel(model.name)
            val pictures = DeviceInfo.read(context, app.models.dir).totalRamBytes >= LlmRunner.PICTURE_RAM_BYTES
            session = LlmRunner.open(app.models.fileOf(model), File(context.cacheDir, "litertlm"), pictures).also { it.label = "${model.name}, on this tablet" }
            sessionKey = model.key
        }
        return session!!
    }

    fun start() {
        if (cloud != null && cloud.name !in settings.cloudConsent) {
            askConsent = cloud
            return
        }
        val range = when {
            task == AiTask.EXPLAIN -> null
            what == SummaryScope.PAGE -> paged?.currentPageIndex()?.let { it..it }
            what == SummaryScope.PAGES -> pageRange() ?: return
            else -> null
        }
        job = scope.launch {
            try {
                phase = Phase.ReadingNotes
                val text = if (task == AiTask.EXPLAIN) selectedText() else notes(range)
                if (text.isBlank()) {
                    phase = Phase.Failed(
                        when {
                            !settings.handwritingOn -> "There's no typed or PDF text here. To use handwriting, switch on handwriting recognition above."
                            else -> "There's no recognised writing or text here."
                        },
                    )
                    return@launch
                }
                val pageText = if (task == AiTask.EXPLAIN) selectionPageText() else ""
                val title = titleFor(range, text)
                val model = generator()
                val image = picture(range, model)
                phase = Phase.Writing("", title)
                val result = if (task == AiTask.EXPLAIN) {
                    Explainer.explain(model, text, pageText, image) { phase = Phase.Writing(it, title) }
                } else {
                    Summarizer.summarize(model, text, style, image) { p ->
                        phase = when (p) {
                            is Summarizer.Progress.Reading -> Phase.ReadingPart(p.part, p.parts)
                            is Summarizer.Progress.Writing -> Phase.Writing(p.text, title)
                        }
                    }
                }
                phase = if (result.isBlank()) Phase.Failed("The model didn't write anything. Try again or pick another style.")
                else Phase.Done(result, title, model.label, cloud != null)
            } catch (e: CancellationException) {
                phase = Phase.Idle
                throw e
            } catch (e: CloudAiException) {
                Log.w("OpeninkSummary", "Cloud AI failed", e)
                phase = Phase.Failed(e.message.orEmpty())
            } catch (e: Throwable) {
                if (e is VirtualMachineError && e !is OutOfMemoryError) throw e
                Log.w("OpeninkSummary", "Summary failed", e)
                phase = Phase.Failed("It didn't work: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }


    askConsent?.let { provider ->
        CloudConsentDialog(
            provider = provider,
            withPicture = settings.cloudSendPicture,
            onSend = {
                app.settings.addCloudConsent(provider.name)
                askConsent = null
                // The consent is saved in the background; start once it's in.
                scope.launch {
                    app.settings.state.first { provider.name in it.cloudConsent }
                    start()
                }
            },
            onDismiss = { askConsent = null },
        )
    }

    val c = Oi.colors
    val rangeOk = task == AiTask.EXPLAIN || what != SummaryScope.PAGES || pageRange() != null
    val canStart = (cloud != null || modelReady) && rangeOk
    val currentRange = when (what) {
        SummaryScope.PAGE -> paged?.currentPageIndex()?.let { it..it }
        SummaryScope.PAGES -> pageRange()
        else -> null
    }
    val pictureOn = cloud != null && settings.cloudSendPicture && pictureTarget(currentRange) != null
    // FigCraft "AI": 396 dp beside the landscape page, 380 dp in portrait.
    val panelWidth = if (LocalConfiguration.current.screenWidthDp >= 1100) 396.dp else 380.dp
    val shape = RoundedCornerShape(24.dp)

    Column(
        modifier
            .width(panelWidth)
            .fillMaxHeight()
            .shadow(20.dp, shape, ambientColor = Color.Black, spotColor = Color.Black)
            .clip(shape)
            .background(c.card)
            .border(1.dp, c.outline, shape)
            // Swallow touches so they don't reach the page under the panel.
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
    ) {
        // Header: sparkle badge, task title, close.
        Row(
            Modifier.fillMaxWidth().padding(start = 18.dp, end = 16.dp, top = 14.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(c.primarySoft), contentAlignment = Alignment.Center) {
                SymIcon(Sym.AutoAwesome, size = 18.dp, tint = c.onPrimarySoft, filled = true)
            }
            Text(task.label, style = OiType.Section.copy(fontSize = 19.sp), color = c.text, modifier = Modifier.weight(1f))
            OiIconButton(Sym.Close, "Close AI panel", onClose, size = 36.dp, iconSize = 18.dp)
        }
        PanelDivider()

        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // A selection can be summarised or explained.
            if (source != AiPanelSource.Notebook) {
                TaskSwitcher(task, enabled = !busy) { task = it; phase = Phase.Idle }
            }
            if (task == AiTask.EXPLAIN) {
                textSource?.let { Quote(it.text) }
                AiHint("Explains the selection in simple words, with the rest of its page as context.")
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CapsLabel("What")
                    ChipRow {
                        scopes.forEach { s ->
                            val label = if (s == SummaryScope.SELECTION && textSource != null) "Selected text" else s.label
                            AiChip(label, what == s, enabled = !busy) { what = s }
                        }
                    }
                    if (what == SummaryScope.PAGES) {
                        val invalid = pageRange() == null
                        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            RangeText("From page")
                            PageField(fromPage, { fromPage = it }, enabled = !busy, invalid = invalid)
                            RangeText("to")
                            PageField(toPage, { toPage = it }, enabled = !busy, invalid = invalid)
                            RangeText("of $pageCount")
                        }
                        if (invalid) AiHint("Enter page numbers from 1 to $pageCount, the first one not after the second.", color = c.danger)
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CapsLabel("Style")
                    ChipRow {
                        SummaryStyle.entries.forEach { s -> AiChip(s.label, style == s, enabled = !busy) { style = s } }
                    }
                }
            }

            // This tablet, or Claude / Gemini with the user's key.
            if (cloudState.keys.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CapsLabel("Use", Modifier.weight(1f))
                        AiModelsLink(onOpenAiModels)
                    }
                    ChipRow {
                        AiChip("This tablet", cloud == null, enabled = !busy) { app.settings.setAiEngine(CloudAi.LOCAL) }
                        CloudProvider.entries.filter { it in cloudState.keys }.forEach { p ->
                            AiChip(p.title, cloud == p, enabled = !busy) { app.settings.setAiEngine(p.name) }
                        }
                    }
                    if (cloud != null) {
                        InsetCard(Modifier.fillMaxWidth(), radius = 16.dp, padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp), gap = 10.dp) {
                            AiHint("Sent to ${cloud.company} with your key (${app.cloud.chosenModel(cloud)}). Needs the internet.")
                            PanelDivider()
                            Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text("Send a picture of the page too", style = Inter(13.5f, FontWeight.Medium), color = c.text)
                                    Text(
                                        if (task == AiTask.SUMMARIZE && what in setOf(SummaryScope.NOTEBOOK, SummaryScope.PAGES)) "Only for one page or a selection; text only here."
                                        else if (paged == null && selectionScope) "Not for a selection on the canvas; text only."
                                        else "Reads handwriting, formulas and drawings better.",
                                        style = Inter(11.5f, lineHeight = 16f), color = c.textMuted,
                                    )
                                }
                                PanelSwitch(settings.cloudSendPicture, app.settings::setCloudSendPicture, enabled = !busy)
                            }
                        }
                    }
                }
            }

            // Handwriting is read by handwriting recognition; without it only typed and PDF text is used.
            if (!settings.handwritingOn) {
                SetupBanner(
                    title = "Handwriting recognition is off, so only typed text and PDF text are used.",
                    body = AI_CONSENT,
                    action = "Turn on handwriting recognition",
                    onAction = { app.ai.setHandwriting(true) },
                )
            } else if (ai.handwriting == ModelState.DOWNLOADING) {
                StatusPill("Getting the handwriting model ready…")
            }

            if (cloud == null && !modelReady) {
                SetupBanner(
                    title = "No AI model on this tablet yet",
                    body = "Summaries and explanations are written on this tablet by a model you download once (${model.name} is chosen, " +
                        "${io.github.parthkinkar.openink.ai.models.formatBytes(model.sizeBytes)}). Or add your own Claude or Gemini key there.",
                    action = "Open AI models",
                    onAction = onOpenAiModels,
                )
            } else if (cloudState.keys.isEmpty() && phase == Phase.Idle) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AiHint("Or use Claude or Gemini with your own API key.", Modifier.weight(1f))
                    AiModelsLink(onOpenAiModels)
                }
            }

            when (val p = phase) {
                Phase.Idle -> {}
                Phase.ReadingNotes -> StatusPill("Reading your notes…")
                is Phase.LoadingModel -> StatusPill("Loading ${p.name}… (up to 15 s the first time)")
                is Phase.ReadingPart -> InsetCard(Modifier.fillMaxWidth(), radius = 14.dp, padding = PaddingValues(12.dp), gap = 8.dp) {
                    Text("Long notes · reading part ${p.part} of ${p.parts}", style = Inter(12.5f, FontWeight.SemiBold), color = c.text)
                    ProgressTrack((p.part - 1f) / p.parts)
                    Text("Then writing the summary in your chosen style…", style = Inter(11.5f), color = c.textMuted)
                }
                is Phase.Writing -> {
                    if (p.text.isEmpty()) StatusPill(if (cloud != null) "Waiting for ${cloud.title}…" else "Writing…")
                    else ResultCard(p.title, p.text + " ▍", streaming = true)
                }
                is Phase.Done -> {
                    ResultCard(p.title, p.text, streaming = false)
                    val full = p.title + "\n\n" + p.text
                    Placement(
                        canEdit = !viewOnly,
                        onPage = paged != null && (task == AiTask.SUMMARIZE && !selectionScope || task == AiTask.EXPLAIN),
                        onAddPage = {
                            val p0 = paged ?: return@Placement
                            val added = p0.addTextPages(p0.currentPageIndex(), full)
                            Toast.makeText(context, if (added == 1) "Added as a new page" else "Added on $added new pages", Toast.LENGTH_SHORT).show()
                        },
                        onTextBox = {
                            onTextBoxAdded()
                            placeTextBox(surface, selectionBounds, full)
                            Toast.makeText(context, "Added as a text box: drag it to move it", Toast.LENGTH_SHORT).show()
                        },
                        onCopy = {
                            context.getSystemService<ClipboardManager>()?.setPrimaryClip(ClipData.newPlainText(p.title, full))
                            Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
                        },
                    )
                    Text(
                        "Written by AI (${p.by}): it can miss or get things wrong, so check it against your notes.",
                        style = Inter(11.5f, lineHeight = 16f), color = c.textMuted,
                    )
                }
                is Phase.Failed -> FailedBanner(p.message)
            }
        }

        // Footer: who writes it, and the main action.
        PanelDivider()
        Row(
            Modifier.fillMaxWidth().padding(start = 18.dp, end = 16.dp, top = 12.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(cloud?.title ?: model.name, style = Inter(13f, FontWeight.SemiBold), color = c.text, maxLines = 1)
                val status = when (val p = phase) {
                    Phase.ReadingNotes -> "Reading your notes…"
                    is Phase.LoadingModel -> "Loading the model…"
                    is Phase.ReadingPart -> "Reading part ${p.part} of ${p.parts}…"
                    is Phase.Writing -> "Writing…"
                    else -> null
                }
                Text(
                    status ?: when {
                        cloud != null -> app.cloud.chosenModel(cloud) + (if (pictureOn) " · Page image on" else " · With your key")
                        !modelReady -> "Download needed"
                        else -> "On this tablet"
                    },
                    style = Inter(11.5f, if (status != null) FontWeight.Medium else FontWeight.Normal),
                    color = if (status != null) c.primary else c.textMuted, maxLines = 2,
                )
            }
            if (busy) {
                FooterButton("Stop", primary = false, onClick = { job?.cancel() })
            } else {
                FooterButton(
                    if (phase is Phase.Done) "${task.label} again" else task.label,
                    primary = true, enabled = canStart, sym = Sym.AutoAwesome, onClick = ::start,
                )
            }
        }
    }
}

/** Puts the text in a text box: under the selection, or in the middle of the screen. */
private fun placeTextBox(surface: InkSurfaceView, selection: RectF?, text: String) {
    if (selection != null) {
        surface.insertTextBox(text, selection.left, selection.bottom + 16f, selection.width().coerceIn(240f, 420f))
    } else {
        val (cx, cy, w, h) = surface.visibleCenterAndSize().let { listOf(it[0], it[1], it[2], it[3]) }
        val width = (w * 0.6f).coerceIn(200f, 420f)
        surface.insertTextBox(text, cx - width / 2, cy - h / 4, width)
    }
}

// ---- Pieces (FigCraft page "AI") ----------------------------------------------------------------

private fun Inter(size: Float, weight: FontWeight = FontWeight.Normal, lineHeight: Float? = null) =
    OiType.Body.copy(fontSize = size.sp, fontWeight = weight, lineHeight = lineHeight?.sp ?: androidx.compose.ui.unit.TextUnit.Unspecified)

@Composable
private fun PanelDivider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Oi.colors.outline))
}

/** WHAT / STYLE / USE: 11.5 caps in `primary`. */
@Composable
private fun CapsLabel(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), style = Inter(11.5f, FontWeight.SemiBold).copy(letterSpacing = 0.08.em), color = Oi.colors.primary, modifier = modifier)
}

@Composable
private fun AiHint(text: String, modifier: Modifier = Modifier, color: Color = Oi.colors.textMuted) {
    Text(text, style = Inter(12f, lineHeight = 17f), color = color, modifier = modifier)
}

@Composable
private fun AiModelsLink(onClick: () -> Unit) {
    Text(
        "AI models ▸", style = Inter(12f, FontWeight.SemiBold), color = Oi.colors.primary,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onClick).padding(horizontal = 2.dp, vertical = 2.dp),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipRow(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}

/** 32 dp choice chip: `primarySoft` with a tick when picked, else `bg` with an outline. */
@Composable
private fun AiChip(label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val c = Oi.colors
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier
            .height(32.dp)
            .clip(shape)
            .background(if (selected) c.primarySoft else c.bg)
            .then(if (selected) Modifier else Modifier.border(1.dp, c.outline, shape))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(start = if (selected) 10.dp else 12.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (selected) SymIcon(Sym.Check, size = 15.dp, tint = c.onPrimarySoft)
        Text(
            label, style = Inter(12.5f, if (selected) FontWeight.SemiBold else FontWeight.Medium),
            color = (if (selected) c.onPrimarySoft else c.text).let { if (enabled) it else it.copy(alpha = 0.5f) },
        )
    }
}

/** Summarize | Explain, a 40 dp `field` track with two halves. */
@Composable
private fun TaskSwitcher(task: AiTask, enabled: Boolean, onPick: (AiTask) -> Unit) {
    val c = Oi.colors
    Row(
        Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(20.dp)).background(c.field).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AiTask.entries.forEach { t ->
            val on = t == task
            Row(
                Modifier.weight(1f).height(32.dp).clip(RoundedCornerShape(16.dp))
                    .background(if (on) c.primarySoft else Color.Transparent)
                    .clickable(enabled = enabled && !on) { onPick(t) },
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (on) SymIcon(Sym.AutoAwesome, size = 15.dp, tint = c.onPrimarySoft, filled = true)
                Text(t.label, style = Inter(13f, if (on) FontWeight.SemiBold else FontWeight.Medium), color = if (on) c.onPrimarySoft else c.textMuted)
            }
        }
    }
}

/** A `bg` card with an outline, used for every inset block in the panel. */
@Composable
private fun InsetCard(
    modifier: Modifier,
    radius: Dp,
    padding: PaddingValues,
    gap: Dp,
    border: Color = Oi.colors.outline,
    borderWidth: Dp = 1.dp,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(radius)
    Column(
        modifier.clip(shape).background(Oi.colors.bg).border(borderWidth, border, shape).padding(padding),
        verticalArrangement = Arrangement.spacedBy(gap),
    ) { content() }
}

/** The text picked with a long press, with a `primary` bar on its left. */
@Composable
private fun Quote(text: String) {
    val c = Oi.colors
    val shape = RoundedCornerShape(14.dp)
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(shape).background(c.bg).border(1.dp, c.outline, shape)) {
        Box(Modifier.width(4.dp).fillMaxHeight().background(c.primary))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("SELECTED TEXT", style = Inter(10.5f, FontWeight.SemiBold).copy(letterSpacing = 0.08.em), color = c.primary)
            Text(
                if (text.length > 300) text.take(298).trimEnd() + "…" else text,
                style = Inter(13.5f, FontWeight.Medium, lineHeight = 19f), color = c.text,
            )
        }
    }
}

@Composable
private fun RangeText(text: String) {
    Text(text, style = Inter(13f, FontWeight.Medium), color = Oi.colors.textMuted)
}

/** 56 × 36 number field: `primary` ring while typing, `danger` when the range is wrong. */
@Composable
private fun PageField(value: String, onValue: (String) -> Unit, enabled: Boolean, invalid: Boolean) {
    val c = Oi.colors
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(10.dp)
    BasicTextField(
        value, { v -> onValue(v.filter(Char::isDigit).take(4)) },
        enabled = enabled, singleLine = true,
        interactionSource = interaction,
        textStyle = Inter(14f, FontWeight.SemiBold).copy(color = c.text, textAlign = TextAlign.Center),
        cursorBrush = SolidColor(c.primary),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        decorationBox = { inner ->
            Box(
                Modifier.size(56.dp, 36.dp).clip(shape).background(c.field)
                    .border(
                        if (invalid || focused) 1.5.dp else 1.dp,
                        when { invalid -> c.danger; focused -> c.primary; else -> c.outline },
                        shape,
                    )
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) { inner() }
        },
    )
}

/** Handwriting off / no model: what's missing and the one button that fixes it. */
@Composable
private fun SetupBanner(title: String, body: String, action: String, onAction: () -> Unit) {
    val c = Oi.colors
    InsetCard(Modifier.fillMaxWidth(), radius = 16.dp, padding = PaddingValues(14.dp), gap = 8.dp) {
        Text(title, style = Inter(13.5f, FontWeight.SemiBold, lineHeight = 18f), color = c.text)
        Text(body, style = Inter(12f, lineHeight = 17f), color = c.textMuted)
        Box(
            Modifier.padding(top = 2.dp).height(34.dp).clip(RoundedCornerShape(17.dp)).background(c.primarySoft)
                .clickable(onClick = onAction).padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(action, style = Inter(12.5f, FontWeight.SemiBold), color = c.onPrimarySoft)
        }
    }
}

/** A spinner and a line of status ("Loading Gemma…", "Reading your notes…"). */
@Composable
private fun StatusPill(label: String) {
    val c = Oi.colors
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(c.bg).border(1.dp, c.outline, shape).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CircularProgressIndicator(Modifier.size(14.dp), color = c.primary, strokeWidth = 2.dp, trackColor = c.field)
        Text(label, style = Inter(12.5f, FontWeight.Medium), color = c.textMuted)
    }
}

@Composable
private fun ProgressTrack(fraction: Float) {
    val c = Oi.colors
    Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(c.field)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(c.primary))
    }
}

/** The answer: heading, a line, then the text (selectable). Ringed in `primary` while it streams in. */
@Composable
private fun ResultCard(title: String, text: String, streaming: Boolean) {
    val c = Oi.colors
    InsetCard(
        Modifier.fillMaxWidth(), radius = 16.dp, padding = PaddingValues(14.dp), gap = 10.dp,
        border = if (streaming) c.primary else c.outline, borderWidth = if (streaming) 1.5.dp else 1.dp,
    ) {
        if (title.isNotEmpty()) {
            Text(title, style = Inter(14f, FontWeight.SemiBold), color = c.text)
            PanelDivider()
        }
        SelectionContainer { Text(text, style = Inter(13.5f, lineHeight = 20f), color = c.text) }
    }
}

@Composable
private fun FailedBanner(message: String) {
    val c = Oi.colors
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(c.bg).border(1.dp, c.danger, shape).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SymIcon(Sym.Error, size = 18.dp, tint = c.danger)
        Text(message, style = Inter(12.5f, FontWeight.Medium, lineHeight = 17f), color = c.danger)
    }
}

/** 36 dp `field` pill with a `primary` icon: Add as page, Text box, Copy. */
@Composable
private fun PlacementPill(sym: String, label: String, onClick: () -> Unit) {
    val c = Oi.colors
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.height(36.dp).clip(shape).background(c.field).border(1.dp, c.outline, shape).clickable(onClick = onClick)
            .padding(start = 10.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SymIcon(sym, size = 16.dp, tint = c.primary)
        Text(label, style = Inter(12.5f, FontWeight.SemiBold), color = c.text)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Placement(canEdit: Boolean, onPage: Boolean, onAddPage: () -> Unit, onTextBox: () -> Unit, onCopy: () -> Unit) {
    if (canEdit) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (onPage) PlacementPill(Sym.NoteAdd, "Add as page", onAddPage)
            PlacementPill(Sym.TextFields, "Text box", onTextBox)
            PlacementPill(Sym.ContentCopy, "Copy", onCopy)
        }
    } else {
        // View only: copy, and how to get the other choices back.
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PlacementPill(Sym.ContentCopy, "Copy", onCopy)
            Text(
                "View only: turn it off (eye button) to add it to the notebook.",
                style = Inter(11.5f, lineHeight = 16f), color = Oi.colors.textMuted, modifier = Modifier.weight(1f),
            )
        }
    }
}

/** The footer's 40 dp button: `primary` (grey when it can't start yet) or the outlined Stop. */
@Composable
private fun FooterButton(label: String, primary: Boolean, onClick: () -> Unit, enabled: Boolean = true, sym: String? = null) {
    val c = Oi.colors
    val shape = RoundedCornerShape(20.dp)
    val filled = primary && enabled
    Row(
        Modifier.height(40.dp).clip(shape)
            .background(if (filled) c.primary else c.field)
            .then(if (!primary) Modifier.border(1.dp, c.outline, shape) else Modifier)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(start = if (filled && sym != null) 16.dp else 18.dp, end = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (filled && sym != null) SymIcon(sym, size = 16.dp, tint = c.onPrimary, filled = true)
        Text(label, style = Inter(13.5f, FontWeight.SemiBold), color = if (filled) c.onPrimary else if (primary) c.textFaint else c.text, maxLines = 1)
    }
}

/** Asked once per provider, before notes first go to Claude or Gemini. */
@Composable
private fun CloudConsentDialog(provider: CloudProvider, withPicture: Boolean, onSend: () -> Unit, onDismiss: () -> Unit) {
    val c = Oi.colors
    OiDialog(onDismiss = onDismiss) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(c.primarySoft), contentAlignment = Alignment.Center) {
                SymIcon(Sym.AutoAwesome, size = 18.dp, tint = c.onPrimarySoft, filled = true)
            }
            Text("Send notes to ${provider.title}?", style = OiType.Section.copy(fontSize = 20.sp), color = c.text)
        }
        Text(
            "The text of what you summarise or explain" + (if (withPicture) ", and a picture of the page," else "") +
                " will be sent to ${provider.company} (${provider.title}) with your API key, and billed to your account there. " +
                "${provider.company}'s terms and privacy policy apply. Openink itself receives nothing.",
            style = Inter(14f, lineHeight = 20f), color = c.textMuted,
        )
        InsetCard(Modifier.fillMaxWidth(), radius = 14.dp, padding = PaddingValues(12.dp), gap = 6.dp) {
            Text(
                "Only asked once per provider. Switch back to \"This tablet\" any time to keep everything on the tablet.",
                style = Inter(12.5f, FontWeight.Medium, lineHeight = 18f), color = c.text,
            )
            if (provider == CloudProvider.GEMINI) {
                Text(
                    "With a free Gemini key, Google may use what you send to improve its products, and people may read it; " +
                        "with billing set up on the key, it doesn't.",
                    style = Inter(12f, lineHeight = 17f), color = c.textMuted,
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
            DialogPill("Cancel", primary = false, onClick = onDismiss)
            DialogPill("Send", primary = true, onClick = onSend)
        }
    }
}

@Composable
private fun DialogPill(label: String, primary: Boolean, onClick: () -> Unit) {
    val c = Oi.colors
    Box(
        Modifier.height(42.dp).clip(RoundedCornerShape(21.dp)).background(if (primary) c.primary else c.field)
            .clickable(onClick = onClick).padding(horizontal = if (primary) 20.dp else 18.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = Inter(14f, FontWeight.SemiBold), color = if (primary) c.onPrimary else c.text)
    }
}
