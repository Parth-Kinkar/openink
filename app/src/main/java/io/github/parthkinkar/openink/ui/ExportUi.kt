package io.github.parthkinkar.openink.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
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
