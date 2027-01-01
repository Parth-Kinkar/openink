package io.github.parthkinkar.openink.ui

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.canvas.PagedCanvasView
import io.github.parthkinkar.openink.export.PageRanges
import io.github.parthkinkar.openink.storage.DiskDispatcher
import io.github.parthkinkar.openink.storage.InsertPlace
import io.github.parthkinkar.openink.storage.PdfInsert
import io.github.parthkinkar.openink.storage.StagedPdf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Imports PDFs into the open notebook: Android's file picker, then a window that asks which pages
 * and where. They go after page [afterId] unless another place is chosen. [insert] puts the pages
 * in at a position; [onDone] is called at the end, also when nothing was imported.
 */
@Composable
fun PdfInsertFlow(canvas: PagedCanvasView, notebookId: String, afterId: String, insert: (Int, List<io.github.parthkinkar.openink.model.Page>) -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    val scope = rememberCoroutineScope()
    // Each run has its own folder, so closing one can't take the files of the next.
    val dir = remember { File(context.cacheDir, "pdf_insert/${System.nanoTime()}") }
    var reading by remember { mutableStateOf<String?>(null) }
    var pdfs by remember { mutableStateOf<List<StagedPdf>?>(null) }

    DisposableEffect(Unit) { onDispose { app.appScope.launch(DiskDispatcher) { dir.deleteRecursively() } } }

    fun read(uris: List<Uri>) {
        scope.launch {
            val failed = mutableListOf<Pair<String, Exception>>()
            val read = mutableListOf<StagedPdf>()
            uris.forEachIndexed { i, uri ->
                reading = if (uris.size == 1) "Reading PDF…" else "Reading PDF ${i + 1} of ${uris.size}…"
                val name = withContext(Dispatchers.IO) { displayName(context, uri) } ?: "PDF"
                try {
                    read += withContext(Dispatchers.IO) {
                        (context.contentResolver.openInputStream(uri) ?: error("Can't read the file")).use { app.notebookStore.stagePdf(dir, name, it) }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failed += name to e
                }
            }
            reading = null
            if (failed.isNotEmpty()) {
                val text = if (uris.size == 1) singleError(failed[0].second)
                else "Couldn't read " + failed.joinToString(", ") { (name, e) -> "$name (${reason(e)})" }
                Toast.makeText(context, text, Toast.LENGTH_LONG).show()
            }
            if (read.isEmpty()) onDone() else pdfs = read
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) onDone() else read(uris)
    }
    LaunchedEffect(Unit) {
        runCatching { picker.launch(arrayOf("application/pdf")) }.onFailure {
            Toast.makeText(context, "This tablet has no file picker", Toast.LENGTH_LONG).show()
            onDone()
        }
    }

    reading?.let {
        Dialog(onDismissRequest = {}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)) { DlgBusyCard(it) }
    }
    pdfs?.let { list ->
        PdfInsertDialog(
            list, after = (canvas.indexOfPage(afterId) + 1).takeIf { it > 0 } ?: canvas.pageCount(), count = canvas.pageCount(),
            onMove = { from, to -> pdfs = list.toMutableList().apply { add(to, removeAt(from)) } },
            onImport = { position, chosen ->
                scope.launch {
                    pdfs = null
                    reading = if (list.size == 1) "Importing PDF…" else "Importing ${list.size} PDFs…"
                    val pages = withContext(DiskDispatcher) {
                        runCatching { list.flatMap { app.notebookStore.addStagedPdf(notebookId, it, chosen) } }.getOrNull()
                    }
                    if (pages == null) Toast.makeText(context, "Couldn't import the PDF. Is the tablet's storage full?", Toast.LENGTH_LONG).show()
                    else insert(position, pages)
                    onDone()
                }
            },
            onCancel = onDone,
        )
    }
}

/** "Import PDF": the file (or files, in order), which of its pages, and where they go. */
@Composable
private fun PdfInsertDialog(
    pdfs: List<StagedPdf>,
    /** The page (1-based) they go after unless something else is picked, and how many pages there are. */
    after: Int,
    count: Int,
    onMove: (from: Int, to: Int) -> Unit,
    onImport: (position: Int, chosen: Set<Int>?) -> Unit,
    onCancel: () -> Unit,
) {
    val c = Oi.colors
    val single = pdfs.singleOrNull()
    val total = pdfs.sumOf { it.sizes.size }
    var choosing by remember { mutableStateOf(false) }
    var pagesText by remember { mutableStateOf(TextFieldValue("")) }
    val typed = PageRanges.parse(pagesText.text, total)
    val chosen = if (choosing) typed else null
    val added = if (choosing) typed?.size ?: 0 else total

    val places = PdfInsert.places(after, count)
    var place by remember { mutableStateOf(InsertPlace.AFTER) }
    var otherText by remember { mutableStateOf(TextFieldValue("")) }
    val position = PdfInsert.position(place, after, otherText.text, count)

    OiDialog(onDismiss = onCancel, width = 500.dp) {
        DlgTitle(if (single != null) "Import PDF" else "Import ${pdfs.size} PDFs")
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            if (single != null) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.field).padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SymIcon(Sym.PictureAsPdf, size = 20.dp, tint = c.primary)
                    Text(single.name, Modifier.weight(1f), style = aiText(14f, FontWeight.Medium), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(pagesLabel(total), style = aiText(12.5f), color = c.textMuted, maxLines = 1)
                }
                if (total > 1) ChoiceGroup(
                    "Pages", listOf("All $total pages", "Choose pages"), if (choosing) 1 else 0,
                    hint = when {
                        !choosing -> "The whole PDF."
                        typed == null -> "Page numbers from 1 to $total, for example 1-3, 5"
                        else -> "${pagesLabel(added)} of the PDF."
                    },
                    field = if (!choosing) null else ({
                        OiTextField(pagesText, { pagesText = it }, placeholder = "1-3, 5", error = pagesText.text.isNotBlank() && typed == null)
                    }),
                ) { choosing = it == 1 }
            } else {
                PdfOrderList(pdfs.map { it.name }, pdfs.map { pagesLabel(it.sizes.size) }, onMove = onMove)
            }
            ChoiceGroup(
                "Where",
                places.map {
                    when (it) {
                        InsertPlace.AFTER -> "After page $after"
                        InsertPlace.START -> "Start"
                        InsertPlace.END -> "End"
                        InsertPlace.OTHER -> "After page…"
                    }
                },
                places.indexOf(place),
                hint = when {
                    position == null -> "A page number from 1 to $count"
                    added == 0 -> "Choose the pages first."
                    else -> PdfInsert.outcome(position, added)
                },
                field = if (place != InsertPlace.OTHER) null else ({
                    OiTextField(
                        otherText, { v -> otherText = v.copy(text = v.text.filter(Char::isDigit).take(5)) }, placeholder = "Page number",
                        error = otherText.text.isNotEmpty() && position == null, keyboardType = KeyboardType.Number,
                    )
                }),
            ) { place = places[it] }
        }
        DlgActions(start = { DlgButton("Cancel", onCancel, DlgKind.Quiet) }) {
            DlgButton("Import", { position?.let { onImport(it, chosen) } }, DlgKind.Primary, enabled = position != null && added > 0)
        }
    }
}
