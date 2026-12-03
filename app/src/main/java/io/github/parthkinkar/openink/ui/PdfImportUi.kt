package io.github.parthkinkar.openink.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.storage.PdfPasswordException
import io.github.parthkinkar.openink.storage.PdfsUnreadableException
import kotlinx.coroutines.CancellationException

/** PDFs waiting to be imported: from the file picker or shared by another app (e.g. PowerPoint). */
data class PdfImportRequest(val uris: List<Uri>, val folderId: String?)

/**
 * What an import made. [openId]: the notebook to open (one notebook was made), or null when several
 * were made (show them in the library, in [folderId]).
 */
data class PdfImportResult(val openId: String?, val folderId: String?)

/**
 * Imports [request]. With several PDFs it first asks: one notebook each, or merged into one (in an
 * order the user can change). Shows "Importing…" while it works, then calls [onDone] with what it
 * made, or null if nothing was imported (cancelled, or every file failed; a message explains why).
 */
@Composable
fun PdfImportFlow(request: PdfImportRequest, onDone: (PdfImportResult?) -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    val count = request.uris.size
    val names = remember(request) { request.uris.map { displayName(context, it) ?: "PDF" } }
    // Order of the files (indexes into request.uris); merging follows it.
    var order by remember(request) { mutableStateOf(request.uris.indices.toList()) }
    // null = still asking; a single PDF needs no question.
    var merge by remember(request) { mutableStateOf<Boolean?>(if (count == 1) false else null) }
    var progress by remember(request) { mutableIntStateOf(1) }

    val chosen = merge
    if (chosen == null) {
        MultiPdfChoiceDialog(
            names = order.map { names[it] },
            onMove = { from, to -> order = order.toMutableList().apply { add(to, removeAt(from)) } },
            onChoose = { merge = it },
            onCancel = { onDone(null) },
        )
        return
    }

    LaunchedEffect(request, chosen) {
        fun opener(i: Int): () -> java.io.InputStream = {
            context.contentResolver.openInputStream(request.uris[i]) ?: error("Can't read the file")
        }
        fun title(i: Int) = names[i].removeSuffix(".pdf").removeSuffix(".PDF")

        val made = mutableListOf<String>()
        val failed = mutableListOf<Pair<Int, Exception>>() // file index → why
        if (chosen) {
            try {
                val (meta, skipped) = app.library.importPdfs(title(order.first()), request.folderId, order.map(::opener))
                made += meta.id
                failed += skipped.map { (k, e) -> order[k] to e }
                // Named after the first file that made it in.
                if (0 in skipped) app.library.renameNotebook(meta.id, title(order.first { i -> failed.none { it.first == i } }))
            } catch (e: CancellationException) {
                throw e
            } catch (e: PdfsUnreadableException) {
                failed += e.failed.map { (k, err) -> order[k] to err }
            } catch (e: Exception) {
                failed += order.map { it to e }
            }
        } else {
            for ((n, i) in order.withIndex()) {
                progress = n + 1
                try {
                    made += app.library.importPdfs(title(i), request.folderId, listOf(opener(i))).first.id
                } catch (e: CancellationException) {
                    throw e
                } catch (e: PdfsUnreadableException) {
                    failed += i to (e.failed.values.firstOrNull() ?: e)
                } catch (e: Exception) {
                    failed += i to e
                }
            }
        }

        if (count == 1) {
            failed.firstOrNull()?.let { (_, e) -> Toast.makeText(context, singleError(e), Toast.LENGTH_LONG).show() }
        } else if (failed.isNotEmpty()) {
            val list = failed.joinToString(", ") { (i, e) -> "${names[i]} (${reason(e)})" }
            val head = if (made.isEmpty()) "Couldn't import the PDFs" else "Couldn't import ${failed.size} of $count PDFs"
            Toast.makeText(context, "$head: $list", Toast.LENGTH_LONG).show()
        } else if (!chosen) {
            Toast.makeText(context, "Imported $count PDFs as $count notebooks", Toast.LENGTH_SHORT).show()
        }
        onDone(if (made.isEmpty()) null else PdfImportResult(made.singleOrNull(), request.folderId))
    }

    val label = when {
        count == 1 -> "Importing PDF…"
        chosen -> "Merging $count PDFs…"
        else -> "Importing PDF $progress of $count…"
    }
    Dialog(onDismissRequest = {}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)) {
        Surface(shape = RoundedCornerShape(20.dp), tonalElevation = 3.dp) {
            Row(
                Modifier.padding(horizontal = 28.dp, vertical = 22.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                Text(label, style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

/** "Import 3 PDFs": the files in order (arrows move them), then One notebook each / Merge into one. */
@Composable
private fun MultiPdfChoiceDialog(
    names: List<String>,
    onMove: (from: Int, to: Int) -> Unit,
    onChoose: (merge: Boolean) -> Unit,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Import ${names.size} PDFs") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Make a notebook for each PDF, or merge them into one notebook in this order.")
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                    itemsIndexed(names) { pos, name ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("${pos + 1}.", Modifier.width(28.dp), style = MaterialTheme.typography.bodyMedium)
                            Icon(Icons.Outlined.PictureAsPdf, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                            Text(
                                name,
                                Modifier.weight(1f).padding(start = 8.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            BarButton(onClick = { onMove(pos, pos - 1) }, enabled = pos > 0) {
                                Icon(Icons.Outlined.KeyboardArrowUp, "Move up")
                            }
                            BarButton(onClick = { onMove(pos, pos + 1) }, enabled = pos < names.lastIndex) {
                                Icon(Icons.Outlined.KeyboardArrowDown, "Move down")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = { onChoose(false) }) { Text("One notebook each") }
                TextButton(onClick = { onChoose(true) }) { Text("Merge into one") }
            }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

/** The message for a single PDF that couldn't be imported. */
private fun singleError(e: Exception) = when (e) {
    is PdfPasswordException -> "This PDF is password-protected. Remove the password and try again."
    is SecurityException -> "Openink wasn't allowed to read that file. Try sharing it again."
    else -> "Couldn't open that PDF"
}

/** Why one of several PDFs couldn't be imported, in a few words. */
private fun reason(e: Exception) = when (e) {
    is PdfPasswordException -> "password-protected"
    is SecurityException -> "not allowed to read it"
    else -> "can't be read"
}

/** The file's name as the other app shows it (e.g. "Lecture 3.pdf"), if it tells us. */
private fun displayName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
}.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
