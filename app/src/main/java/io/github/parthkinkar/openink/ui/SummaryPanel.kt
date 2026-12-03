package io.github.parthkinkar.openink.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.RectF
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.NoteAdd
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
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
    data class Writing(val text: String) : Phase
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
     * The page to send a picture of (cloud only, when switched on): the page on screen or the
     * selection's page; the whole canvas for "Whole canvas". Null = no picture for this choice.
     */
    fun pictureTarget(range: IntRange?): Pair<String?, Boolean>? = when {
        selectionScope -> if (paged != null) selectionRegion?.let { it to true } else null
        what == SummaryScope.PAGE -> paged?.pageList()?.getOrNull(range?.first ?: return null)?.id?.let { it to true }
        what == SummaryScope.PAGES && range != null && range.first == range.last -> paged?.pageList()?.getOrNull(range.first)?.id?.let { it to true }
        what == SummaryScope.CANVAS -> null to true
        else -> null
    }

    suspend fun picture(range: IntRange?): ByteArray? {
        if (cloud == null || !settings.cloudSendPicture) return null
        val (pageId, _) = pictureTarget(range) ?: return null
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
            session = LlmRunner.open(app.models.fileOf(model), File(context.cacheDir, "litertlm")).also { it.label = "${model.name}, on this tablet" }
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
                val image = picture(range)
                val model = generator()
                phase = Phase.Writing("")
                val result = if (task == AiTask.EXPLAIN) {
                    Explainer.explain(model, text, pageText, image) { phase = Phase.Writing(it) }
                } else {
                    Summarizer.summarize(model, text, style, image) { p ->
                        phase = when (p) {
                            is Summarizer.Progress.Reading -> Phase.ReadingPart(p.part, p.parts)
                            is Summarizer.Progress.Writing -> Phase.Writing(p.text)
                        }
                    }
                }
                phase = if (result.isBlank()) Phase.Failed("The model didn't write anything. Try again or pick another style.")
                else Phase.Done(result, titleFor(range, text), model.label, cloud != null)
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
        AlertDialog(
            onDismissRequest = { askConsent = null },
            title = { Text("Send notes to ${provider.title}?") },
            text = {
                Text(
                    "The text of what you summarise or explain" + (if (settings.cloudSendPicture) ", and a picture of the page," else "") +
                        " will be sent to ${provider.company} (${provider.title}) with your API key, and billed to your account there. " +
                        "${provider.company}'s terms and privacy policy apply. Openink itself receives nothing.\n\n" +
                        (if (provider == CloudProvider.GEMINI) "With a free Gemini key, Google may use what you send to improve its products, and people may read it; " +
                            "with billing set up on the key, it doesn't.\n\n" else "") +
                        "Only asked once; switch back to \"This tablet\" any time to keep everything on the tablet.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    app.settings.addCloudConsent(provider.name)
                    askConsent = null
                    // The consent is saved in the background; start once it's in.
                    scope.launch {
                        app.settings.state.first { provider.name in it.cloudConsent }
                        start()
                    }
                }) { Text("Send") }
            },
            dismissButton = { TextButton(onClick = { askConsent = null }) { Text("Cancel") } },
        )
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        tonalElevation = 2.dp,
        shadowElevation = 8.dp,
        modifier = modifier.width(380.dp).fillMaxHeight()
            // Swallow touches so they don't reach the page under the panel.
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
    ) {
        Column(Modifier.fillMaxHeight()) {
            Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.AutoAwesome, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(task.label, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, contentDescription = "Close AI panel") }
            }
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // A selection can be summarised or explained.
                if (source != AiPanelSource.Notebook) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AiTask.entries.forEach { t ->
                            FilterChip(selected = task == t, onClick = { task = t; phase = Phase.Idle }, label = { Text(t.label) }, enabled = !busy)
                        }
                    }
                }
                if (task == AiTask.EXPLAIN) {
                    textSource?.let { Quote(it.text) }
                    Hint("Explains the selection in simple words, with the rest of its page as context.")
                } else {
                    Label("What")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        scopes.forEach { s ->
                            val label = if (s == SummaryScope.SELECTION && textSource != null) "Selected text" else s.label
                            FilterChip(selected = what == s, onClick = { what = s }, label = { Text(label) }, enabled = !busy)
                        }
                    }
                    if (what == SummaryScope.PAGES) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("From page ")
                            PageField(fromPage, { fromPage = it }, enabled = !busy)
                            Text(" to ")
                            PageField(toPage, { toPage = it }, enabled = !busy)
                            Text(" of $pageCount")
                        }
                        if (pageRange() == null) Hint("Enter page numbers from 1 to $pageCount, the first one not after the second.")
                    }
                    Label("Style")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SummaryStyle.entries.forEach { s ->
                            FilterChip(selected = style == s, onClick = { style = s }, label = { Text(s.label) }, enabled = !busy)
                        }
                    }
                }

                // This tablet, or Claude / Gemini with the user's key.
                if (cloudState.keys.isNotEmpty()) {
                    Label("Use")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = cloud == null, onClick = { app.settings.setAiEngine(CloudAi.LOCAL) }, label = { Text("This tablet") }, enabled = !busy)
                        CloudProvider.entries.filter { it in cloudState.keys }.forEach { p ->
                            FilterChip(selected = cloud == p, onClick = { app.settings.setAiEngine(p.name) }, label = { Text(p.title) }, enabled = !busy)
                        }
                    }
                    if (cloud != null) {
                        Hint("Sent to ${cloud.company} with your key (${app.cloud.chosenModel(cloud)}). Needs the internet.")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Send a picture of the page too", style = MaterialTheme.typography.bodyMedium)
                                Hint(
                                    if (task == AiTask.SUMMARIZE && what in setOf(SummaryScope.NOTEBOOK, SummaryScope.PAGES)) "Only for one page or a selection; text only here."
                                    else if (paged == null && selectionScope) "Not for a selection on the canvas; text only."
                                    else "Reads handwriting, formulas and drawings better.",
                                )
                            }
                            Switch(checked = settings.cloudSendPicture, onCheckedChange = app.settings::setCloudSendPicture, enabled = !busy)
                        }
                    }
                }

                // Handwriting is read by handwriting recognition; without it only typed and PDF text is used.
                if (!settings.handwritingOn) {
                    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Handwriting recognition is off, so only typed text and PDF text are used.", style = MaterialTheme.typography.bodyMedium)
                            Hint(AI_CONSENT)
                            TextButton(onClick = { app.ai.setHandwriting(true) }) { Text("Turn on handwriting recognition") }
                        }
                    }
                } else if (ai.handwriting == ModelState.DOWNLOADING) {
                    Hint("Getting the handwriting model ready…")
                }

                if (cloud == null && !modelReady) {
                    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("No AI model on this tablet yet", style = MaterialTheme.typography.titleSmall)
                            Hint(
                                "Summaries and explanations are written on this tablet by a model you download once (${model.name} is chosen, " +
                                    "${io.github.parthkinkar.openink.ai.models.formatBytes(model.sizeBytes)}). Or add your own Claude or Gemini key there.",
                            )
                            TextButton(onClick = onOpenAiModels) { Text("Open AI models") }
                        }
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (busy) {
                            OutlinedButton(onClick = { job?.cancel() }) { Text("Stop") }
                        } else {
                            Button(onClick = ::start, enabled = task == AiTask.EXPLAIN || what != SummaryScope.PAGES || pageRange() != null) {
                                Text((if (phase is Phase.Done) "${task.label} again" else task.label))
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Hint(if (cloud != null) "${cloud.title}, with your key" else "${model.name}, on this tablet")
                    }
                    if (cloud == null && cloudState.keys.isEmpty()) {
                        Hint("Or use Claude or Gemini with your own API key: Settings → AI models.")
                    }
                }

                when (val p = phase) {
                    Phase.Idle -> {}
                    Phase.ReadingNotes -> Working("Reading your notes…")
                    is Phase.LoadingModel -> Working("Loading ${p.name}… (up to 15 s the first time)")
                    is Phase.ReadingPart -> {
                        LinearProgressIndicator(progress = { (p.part - 1f) / p.parts }, modifier = Modifier.fillMaxWidth())
                        Hint("Long notes: reading part ${p.part} of ${p.parts}, then writing the summary…")
                    }
                    is Phase.Writing -> {
                        if (p.text.isEmpty()) Working(if (cloud != null) "Waiting for ${cloud.title}…" else "Writing…") else SummaryText(p.text + " ▍")
                    }
                    is Phase.Done -> {
                        SummaryText(p.text)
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
                        Hint(
                            "Written by AI (${p.by}): it can miss or get things wrong, so check it against your notes.",
                        )
                    }
                    is Phase.Failed -> Text(p.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }
                Spacer(Modifier.size(8.dp))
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

@Composable
private fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Quote(text: String) {
    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.fillMaxWidth()) {
        Text(
            if (text.length > 300) text.take(298).trimEnd() + "…" else text,
            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(10.dp),
        )
    }
}

@Composable
private fun PageField(value: String, onValue: (String) -> Unit, enabled: Boolean) {
    OutlinedTextField(
        value, { v -> onValue(v.filter(Char::isDigit).take(4)) },
        enabled = enabled, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.width(76.dp),
    )
}

@Composable
private fun Working(label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(10.dp))
        Hint(label)
    }
}

@Composable
private fun SummaryText(text: String) {
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.fillMaxWidth()) {
        SelectionContainer { Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(12.dp)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Placement(canEdit: Boolean, onPage: Boolean, onAddPage: () -> Unit, onTextBox: () -> Unit, onCopy: () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (canEdit && onPage) {
            OutlinedButton(onClick = onAddPage) {
                Icon(Icons.Outlined.NoteAdd, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Add as page")
            }
        }
        if (canEdit) {
            OutlinedButton(onClick = onTextBox) {
                Icon(Icons.Outlined.TextFields, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Text box")
            }
        }
        OutlinedButton(onClick = onCopy) {
            Icon(Icons.Outlined.ContentCopy, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Copy")
        }
    }
    if (!canEdit) Hint("View only: turn it off (eye button) to add it to the notebook.")
}
