package io.github.parthkinkar.openink.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.export.PdfExporter
import io.github.parthkinkar.openink.export.PngExporter
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.model.NotebookMeta
import io.github.parthkinkar.openink.storage.DiskDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class ExportFormat(val label: String) { PDF("PDF"), PNG("PNG pictures") }

/**
 * "Export": PDF or PNG, then Share (share sheet) or Save to device (Android's file picker); PNG can
 * also go to the Gallery or the clipboard. Export runs on the disk thread, so it always sees the
 * latest autosave.
 */
@Composable
fun ExportDialog(
    notebookId: String,
    title: String,
    kind: NotebookKind,
    onDismiss: () -> Unit,
    /** Export only these pages (from the page manager's selection); null = the whole notebook. */
    pageIds: Set<String>? = null,
    /** The page on screen: PNG offers "This page" (preselected) or "All pages". */
    currentPageId: String? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    val scope = rememberCoroutineScope()
    var includeBackground by remember { mutableStateOf(true) }
    var layout by remember { mutableStateOf(PdfExporter.CanvasLayout.SPLIT_PAGES) }
    var format by remember { mutableStateOf(ExportFormat.PDF) }
    var quality by remember { mutableStateOf(PngExporter.Quality.HIGH) }
    var allPages by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var pngProgress by remember { mutableStateOf<String?>(null) }
    val png = format == ExportFormat.PNG
    val options = PdfExporter.Options(includeBackground, layout, pageIds)
    val allPictures by produceState<List<PngExporter.Picture>?>(null) {
        value = withContext(DiskDispatcher) {
            runCatching { PngExporter.pictures(app.notebookStore, notebookId, safeFileName(title)) }.getOrDefault(emptyList())
        }
    }
    val canPickPages = pageIds == null && currentPageId != null && (allPictures?.size ?: 0) > 1
    val wanted = pageIds ?: currentPageId?.takeIf { canPickPages && !allPages }?.let { setOf(it) }
    val pictures = allPictures?.filter { wanted == null || it.pageId in wanted }
    val fileName = safeFileName(title) + (pageIds?.let { " (${pagesLabel(it.size)})" } ?: "") + ".pdf"

    // Android's own "save as" screen: the user picks a folder (Downloads, Drive, …).
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val ok = withContext(DiskDispatcher) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { PdfExporter.export(app.notebookStore, notebookId, options, it) }
                }.isSuccess
            }
            busy = false
            Toast.makeText(context, if (ok) "PDF saved" else "Couldn't save the PDF", Toast.LENGTH_SHORT).show()
            if (ok) onDismiss()
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy && pngProgress == null) onDismiss() },
        title = { Text(if (pageIds == null) "Export" else "Export ${pagesLabel(pageIds.size)}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Choice(ExportFormat.entries, format, { it.label }, enabled = !busy && pngProgress == null) { format = it }
                if (png && canPickPages) {
                    Text("Pages", style = MaterialTheme.typography.bodyLarge)
                    Choice(listOf(false, true), allPages, { if (it) "All ${allPictures?.size} pages" else "This page" }) { allPages = it }
                }
                if (png) {
                    Hint(
                        when {
                            kind == NotebookKind.CANVAS -> "One picture of everything on the canvas."
                            pictures == null -> "Reading pages…"
                            pictures.size == 1 -> "One picture."
                            else -> "${pictures.size} pictures, one per page."
                        },
                    )
                }
                BackgroundSwitch(includeBackground, png) { includeBackground = it }
                if (png) QualityChoice(quality) { quality = it }
                if (!png && kind == NotebookKind.CANVAS) {
                    Text("Canvas layout", style = MaterialTheme.typography.bodyLarge)
                    PdfExporter.CanvasLayout.entries.forEach { option ->
                        Row(
                            Modifier.selectable(selected = layout == option, onClick = { layout = option }),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = layout == option, onClick = { layout = option })
                            Text(option.label)
                        }
                    }
                    Text(
                        if (layout == PdfExporter.CanvasLayout.SPLIT_PAGES) "Wide content is shrunk to A4 width, then cut into pages."
                        else "Everything on one page, sized to fit the content.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (busy) ProgressRow("Creating PDF…")
                pngProgress?.let { ProgressRow(it) }
            }
        },
        confirmButton = {
            if (png) {
                PngActions(
                    pictures.orEmpty(), PngExporter.Options(includeBackground, quality),
                    busy = pngProgress != null, onProgress = { pngProgress = it }, onDone = onDismiss,
                )
            } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { saveLauncher.launch(fileName) }, enabled = !busy) {
                    Icon(Icons.Outlined.SaveAlt, null)
                    Spacer(Modifier.width(6.dp))
                    Text("Save…")
                }
                FilledTonalButton(
                    enabled = !busy,
                    onClick = {
                        busy = true
                        scope.launch {
                            val file = withContext(DiskDispatcher) {
                                runCatching { exportToShareFolder(context, app, notebookId, fileName, options) }.getOrNull()
                            }
                            busy = false
                            if (file == null) {
                                Toast.makeText(context, "Couldn't create the PDF", Toast.LENGTH_SHORT).show()
                            } else {
                                sharePdf(context, file)
                                onDismiss()
                            }
                        }
                    },
                ) {
                    Icon(Icons.Outlined.Share, null)
                    Spacer(Modifier.width(6.dp))
                    Text("Share")
                }
            }
        },
        // Cancel also stops a long PNG export (between two pictures).
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") } },
    )
}

private fun exportToShareFolder(context: Context, app: OpeninkApp, id: String, fileName: String, options: PdfExporter.Options): File {
    val dir = File(context.cacheDir, "shared").apply { mkdirs() }
    val file = File(dir, fileName)
    file.outputStream().use { PdfExporter.export(app.notebookStore, id, options, it) }
    return file
}

private fun sharePdf(context: Context, file: File) {
    val uri = FileProvider.getUriForFile(context, "io.github.parthkinkar.openink.files", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "application/pdf"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Share PDF"))
}

private fun pagesLabel(count: Int) = if (count == 1) "1 page" else "$count pages"

/** Notebook title → a file name every system accepts. */
private fun safeFileName(title: String): String =
    title.replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), "_").trim().ifEmpty { "Notebook" }.take(80)

/**
 * Export of several notebooks at once (library select mode): one PDF each, shared together
 * (share sheet) or saved into a folder the user picks (Android's folder picker); PNGs can also go
 * to the Gallery.
 */
@Composable
fun ExportManyDialog(notebooks: List<NotebookMeta>, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    val scope = rememberCoroutineScope()
    var includeBackground by remember { mutableStateOf(true) }
    var layout by remember { mutableStateOf(PdfExporter.CanvasLayout.SPLIT_PAGES) }
    var format by remember { mutableStateOf(ExportFormat.PDF) }
    var quality by remember { mutableStateOf(PngExporter.Quality.HIGH) }
    var progress by remember { mutableStateOf<Int?>(null) } // notebooks done so far, while busy
    var pngProgress by remember { mutableStateOf<String?>(null) }
    val busy = progress != null || pngProgress != null
    val png = format == ExportFormat.PNG
    val options = PdfExporter.Options(includeBackground, layout, null)
    val hasCanvas = notebooks.any { it.kind == NotebookKind.CANVAS }
    // Two notebooks with the same title get "Title (2).pdf".
    val fileNames = remember(notebooks) {
        val used = mutableSetOf<String>()
        notebooks.map { nb ->
            val base = safeFileName(nb.title)
            var name = "$base.pdf"
            var n = 2
            while (!used.add(name.lowercase())) name = "$base (${n++}).pdf"
            name
        }
    }

    val pictures by produceState<List<PngExporter.Picture>?>(null, fileNames) {
        value = withContext(DiskDispatcher) {
            notebooks.indices.flatMap { i ->
                runCatching { PngExporter.pictures(app.notebookStore, notebooks[i].id, fileNames[i].removeSuffix(".pdf")) }
                    .getOrDefault(emptyList())
            }
        }
    }

    /** Exports every notebook, calling [write] for each with its file name; returns how many failed. */
    suspend fun exportAll(write: (index: Int, fileName: String) -> Unit): Int {
        var failed = 0
        notebooks.indices.forEach { i ->
            progress = i
            val ok = withContext(DiskDispatcher) { runCatching { write(i, fileNames[i]) }.isSuccess }
            if (!ok) failed++
        }
        progress = null
        return failed
    }

    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree: Uri? ->
        if (tree == null) return@rememberLauncherForActivityResult
        scope.launch {
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            val failed = exportAll { i, name ->
                val doc = DocumentsContract.createDocument(context.contentResolver, parent, "application/pdf", name.removeSuffix(".pdf"))
                    ?: error("Couldn't create $name")
                context.contentResolver.openOutputStream(doc)!!.use { PdfExporter.export(app.notebookStore, notebooks[i].id, options, it) }
            }
            Toast.makeText(
                context,
                if (failed == 0) "${notebooksLabel(notebooks.size)} saved" else "Couldn't save $failed of ${notebooks.size} PDFs",
                Toast.LENGTH_SHORT,
            ).show()
            if (failed == 0) onDismiss()
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Export ${notebooksLabel(notebooks.size)}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Choice(ExportFormat.entries, format, { it.label }, enabled = !busy) { format = it }
                Hint(
                    if (!png) "One PDF per notebook."
                    else pictures?.let { "${it.size} pictures: one per page, one per canvas." } ?: "Reading pages…",
                )
                BackgroundSwitch(includeBackground, png) { includeBackground = it }
                if (png) QualityChoice(quality) { quality = it }
                if (!png && hasCanvas) {
                    Text("Canvas layout (infinite canvases)", style = MaterialTheme.typography.bodyLarge)
                    PdfExporter.CanvasLayout.entries.forEach { option ->
                        Row(
                            Modifier.selectable(selected = layout == option, onClick = { layout = option }),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = layout == option, onClick = { layout = option })
                            Text(option.label)
                        }
                    }
                }
                progress?.let { ProgressRow("Creating PDF ${it + 1} of ${notebooks.size}…") }
                pngProgress?.let { ProgressRow(it) }
            }
        },
        confirmButton = {
            if (png) {
                PngActions(
                    pictures.orEmpty(), PngExporter.Options(includeBackground, quality),
                    busy = pngProgress != null, onProgress = { pngProgress = it }, onDone = onDismiss,
                )
            } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { folderLauncher.launch(null) }, enabled = !busy) {
                    Icon(Icons.Outlined.SaveAlt, null)
                    Spacer(Modifier.width(6.dp))
                    Text("Save to folder…")
                }
                FilledTonalButton(
                    enabled = !busy,
                    onClick = {
                        scope.launch {
                            val files = mutableListOf<File>()
                            val failed = exportAll { i, name ->
                                files += exportToShareFolder(context, app, notebooks[i].id, name, options)
                            }
                            if (files.isEmpty()) {
                                Toast.makeText(context, "Couldn't create the PDFs", Toast.LENGTH_SHORT).show()
                            } else {
                                if (failed > 0) Toast.makeText(context, "Couldn't create $failed of ${notebooks.size} PDFs", Toast.LENGTH_SHORT).show()
                                sharePdfs(context, files)
                                onDismiss()
                            }
                        }
                    },
                ) {
                    Icon(Icons.Outlined.Share, null)
                    Spacer(Modifier.width(6.dp))
                    Text("Share")
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = progress == null) { Text("Cancel") } },
    )
}

@Composable
private fun <T> Choice(options: List<T>, selected: T, label: (T) -> String, enabled: Boolean = true, onPick: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { i, option ->
            SegmentedButton(
                selected = option == selected,
                onClick = { onPick(option) },
                enabled = enabled,
                shape = SegmentedButtonDefaults.itemShape(i, options.size),
            ) { Text(label(option)) }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun BackgroundSwitch(checked: Boolean, png: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Include paper background", style = MaterialTheme.typography.bodyLarge)
            Hint(
                when {
                    checked -> "Paper colour and its lines, grid or dots are included."
                    png -> "Only ink and objects, on a transparent (see-through) background."
                    else -> "Ink and objects on plain white."
                },
            )
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun QualityChoice(quality: PngExporter.Quality, onPick: (PngExporter.Quality) -> Unit) {
    Text("Quality", style = MaterialTheme.typography.bodyLarge)
    Choice(PngExporter.Quality.entries, quality, { it.label }, onPick = onPick)
    Hint(if (quality == PngExporter.Quality.HIGH) "Sharp when zoomed in; larger files." else "Smaller files, good for chats.")
}

@Composable
private fun ProgressRow(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(12.dp))
        Text(text)
    }
}

private fun sharePdfs(context: Context, files: List<File>) {
    if (files.size == 1) return sharePdf(context, files.first())
    val uris = ArrayList(files.map { FileProvider.getUriForFile(context, "io.github.parthkinkar.openink.files", it) })
    val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
        type = "application/pdf"
        putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Share PDFs"))
}

private fun notebooksLabel(count: Int) = if (count == 1) "1 notebook" else "$count notebooks"
