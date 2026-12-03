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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.model.NotebookMeta
import io.github.parthkinkar.openink.storage.DiskDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * "Export as PDF": options, then Share (share sheet) or Save to device (Android's file picker).
 * Export runs on the disk thread, so it always sees the latest autosave.
 */
@Composable
fun ExportPdfDialog(
    notebookId: String,
    title: String,
    kind: NotebookKind,
    onDismiss: () -> Unit,
    /** Export only these pages (from the page manager's selection); null = the whole notebook. */
    pageIds: Set<String>? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    val scope = rememberCoroutineScope()
    var includeBackground by remember { mutableStateOf(true) }
    var layout by remember { mutableStateOf(PdfExporter.CanvasLayout.SPLIT_PAGES) }
    var busy by remember { mutableStateOf(false) }
    val options = PdfExporter.Options(includeBackground, layout, pageIds)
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
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(if (pageIds == null) "Export as PDF" else "Export ${pagesLabel(pageIds.size)} as PDF") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Include paper background", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            if (includeBackground) "Lines, grid or dots are printed." else "Ink and objects on plain white.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = includeBackground, onCheckedChange = { includeBackground = it })
                }
                if (kind == NotebookKind.CANVAS) {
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
                if (busy) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("Creating PDF…")
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
 * (share sheet) or saved into a folder the user picks (Android's folder picker).
 */
@Composable
fun ExportManyDialog(notebooks: List<NotebookMeta>, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    val scope = rememberCoroutineScope()
    var includeBackground by remember { mutableStateOf(true) }
    var layout by remember { mutableStateOf(PdfExporter.CanvasLayout.SPLIT_PAGES) }
    var progress by remember { mutableStateOf<Int?>(null) } // notebooks done so far, while busy
    val busy = progress != null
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
        title = { Text("Export ${notebooksLabel(notebooks.size)} as PDF") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "One PDF per notebook.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Include paper background", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            if (includeBackground) "Lines, grid or dots are printed." else "Ink and objects on plain white.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = includeBackground, onCheckedChange = { includeBackground = it })
                }
                if (hasCanvas) {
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
                progress?.let { done ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("Creating PDF ${done + 1} of ${notebooks.size}…")
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel") } },
    )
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
