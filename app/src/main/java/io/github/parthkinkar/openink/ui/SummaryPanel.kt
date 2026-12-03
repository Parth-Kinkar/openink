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
import io.github.parthkinkar.openink.ai.ModelState
import io.github.parthkinkar.openink.ai.PlacedStroke
import io.github.parthkinkar.openink.ai.Summarizer
import io.github.parthkinkar.openink.ai.SummaryStyle
import io.github.parthkinkar.openink.ai.models.LlmRunner
import io.github.parthkinkar.openink.ai.models.LlmSession
import io.github.parthkinkar.openink.ai.models.ModelTask
import io.github.parthkinkar.openink.canvas.InkSurfaceView
import io.github.parthkinkar.openink.canvas.PagedCanvasView
import io.github.parthkinkar.openink.storage.DiskDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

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
    data class Done(val text: String, val title: String) : Phase
    data class Failed(val message: String) : Phase
}

/**
 * The Summarize side panel: pick what to summarise and how, watch the summary being written by the
 * on-device model, then add it as a page, put it in a text box, or copy it. The model stays loaded
 * while the panel is open (so a second summary starts quickly) and is unloaded when it closes.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SummaryPanel(
    surface: InkSurfaceView,
    notebookId: String,
    notebookTitle: String,
    /** Opened from the lasso bar: the selection is offered (and chosen first). */
    fromSelection: Boolean,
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
    val scope = rememberCoroutineScope()
    val paged = surface as? PagedCanvasView

    // The selection as it was when the panel opened (it may change or go away later).
    val selectedInk = remember { if (fromSelection) surface.selectedInk() else emptyList() }
    val selectedTyped = remember { if (fromSelection) surface.selectedTypedText() else emptyList() }
    val selectionBounds = remember { if (fromSelection) surface.selectionDocBounds() else null }

    val scopes = buildList {
        if (fromSelection) add(SummaryScope.SELECTION)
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

    val model = app.models.chosen(ModelTask.SUMMARY, modelsState)
    val modelReady = app.models.isReady(model, modelsState)
    val busy = phase is Phase.ReadingNotes || phase is Phase.LoadingModel || phase is Phase.ReadingPart || phase is Phase.Writing

    // Leaving the panel (or the notebook) stops the summary and unloads the model.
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

    fun titleFor(range: IntRange?): String = when (what) {
        SummaryScope.SELECTION -> "Summary of the selection"
        SummaryScope.PAGE -> "Summary of page ${(range?.first ?: 0) + 1}"
        SummaryScope.PAGES -> if (range == null || range.first == range.last) "Summary of page ${(range?.first ?: 0) + 1}" else "Summary of pages ${range.first + 1}–${range.last + 1}"
        SummaryScope.NOTEBOOK, SummaryScope.CANVAS -> "Summary of $notebookTitle"
    }

    /** Collects the text to summarise. */
    suspend fun notes(range: IntRange?): String {
        if (what == SummaryScope.SELECTION) {
            val ink = if (selectedInk.isNotEmpty() && app.ai.canReadInk) app.ai.recognise(selectedInk) else ""
            return (listOf(ink) + selectedTyped).filter { it.isNotBlank() }.joinToString("\n\n")
        }
        save()
        withContext(DiskDispatcher) {} // after the save, which runs on this thread
        app.ai.indexNow(notebookId)
        val regions = app.ai.regionTexts(notebookId)
        val wanted = when (what) {
            SummaryScope.PAGE, SummaryScope.PAGES -> regions.filter { it.page != null && range != null && it.page in range }
            else -> regions
        }
        return wanted.map { it.text }.filter { it.isNotBlank() }.joinToString("\n\n")
    }

    fun start() {
        val range = when (what) {
            SummaryScope.PAGE -> paged?.currentPageIndex()?.let { it..it }
            SummaryScope.PAGES -> pageRange() ?: return
            else -> null
        }
        val title = titleFor(range)
        job = scope.launch {
            try {
                phase = Phase.ReadingNotes
                val text = notes(range)
                if (text.isBlank()) {
                    phase = Phase.Failed(
                        if (!settings.handwritingOn) "There's no typed or PDF text here. To summarise handwriting, switch on handwriting recognition above."
                        else "There's no recognised writing or text here to summarise.",
                    )
                    return@launch
                }
                if (session == null || sessionKey != model.key) {
                    session?.closeWhenIdle()
                    session = null
                    phase = Phase.LoadingModel(model.name)
                    session = LlmRunner.open(app.models.fileOf(model), File(context.cacheDir, "litertlm"))
                    sessionKey = model.key
                }
                val result = Summarizer.summarize(session!!, text, style) { p ->
                    phase = when (p) {
                        is Summarizer.Progress.Reading -> Phase.ReadingPart(p.part, p.parts)
                        is Summarizer.Progress.Writing -> Phase.Writing(p.text)
                    }
                }
                phase = if (result.isBlank()) Phase.Failed("The model didn't write anything. Try again or pick another style.") else Phase.Done(result, title)
            } catch (e: CancellationException) {
                phase = Phase.Idle
                throw e
            } catch (e: Throwable) {
                if (e is VirtualMachineError && e !is OutOfMemoryError) throw e
                Log.w("OpeninkSummary", "Summary failed", e)
                phase = Phase.Failed("The summary failed: ${e.message ?: e.javaClass.simpleName}")
            }
        }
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
                Text("Summarize", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                IconButton(onClick = onClose) { Icon(Icons.Outlined.Close, contentDescription = "Close summary panel") }
            }
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("What", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    scopes.forEach { s ->
                        FilterChip(selected = what == s, onClick = { what = s }, label = { Text(s.label) }, enabled = !busy)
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
                Text("Style", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SummaryStyle.entries.forEach { s ->
                        FilterChip(selected = style == s, onClick = { style = s }, label = { Text(s.label) }, enabled = !busy)
                    }
                }

                // Handwriting is read by handwriting recognition; without it only typed and PDF text is used.
                if (!settings.handwritingOn) {
                    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Handwriting recognition is off, so only typed text and PDF text are summarised.", style = MaterialTheme.typography.bodyMedium)
                            Hint(AI_CONSENT)
                            TextButton(onClick = { app.ai.setHandwriting(true) }) { Text("Turn on handwriting recognition") }
                        }
                    }
                } else if (ai.handwriting == ModelState.DOWNLOADING) {
                    Hint("Getting the handwriting model ready…")
                }

                if (!modelReady) {
                    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("No summary model on this tablet yet", style = MaterialTheme.typography.titleSmall)
                            Hint("Summaries are written on this tablet by a model you download once (${model.name} is chosen, ${io.github.parthkinkar.openink.ai.models.formatBytes(model.sizeBytes)}).")
                            TextButton(onClick = onOpenAiModels) { Text("Open AI models") }
                        }
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (busy) {
                            OutlinedButton(onClick = { job?.cancel() }) { Text("Stop") }
                        } else {
                            Button(onClick = ::start, enabled = what != SummaryScope.PAGES || pageRange() != null) {
                                Text(if (phase is Phase.Done) "Summarize again" else "Summarize")
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Hint("${model.name}, on this tablet")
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
                        if (p.text.isEmpty()) Working("Writing…") else SummaryText(p.text + " ▍")
                    }
                    is Phase.Done -> {
                        SummaryText(p.text)
                        Placement(
                            canEdit = !viewOnly,
                            onPage = paged != null && what != SummaryScope.SELECTION,
                            onAddPage = {
                                val p0 = paged ?: return@Placement
                                val added = p0.addTextPages(p0.currentPageIndex(), p.title + "\n\n" + p.text)
                                Toast.makeText(context, if (added == 1) "Summary added as a new page" else "Summary added on $added new pages", Toast.LENGTH_SHORT).show()
                            },
                            onTextBox = {
                                onTextBoxAdded()
                                placeTextBox(surface, selectionBounds, p.title + "\n\n" + p.text)
                                Toast.makeText(context, "Summary added as a text box: drag it to move it", Toast.LENGTH_SHORT).show()
                            },
                            onCopy = {
                                context.getSystemService<ClipboardManager>()?.setPrimaryClip(ClipData.newPlainText("Summary", p.title + "\n\n" + p.text))
                                Toast.makeText(context, "Summary copied", Toast.LENGTH_SHORT).show()
                            },
                        )
                        Hint("Written by an AI model on this tablet: it can miss or get things wrong, so check it against your notes.")
                    }
                    is Phase.Failed -> Text(p.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }
                Spacer(Modifier.size(8.dp))
            }
        }
    }
}

/** Puts the summary in a text box: under the selection, or in the middle of the screen. */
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
    if (!canEdit) Hint("View only: turn it off (eye button) to add the summary to the notebook.")
}
