package io.github.parthkinkar.openink.ui

import android.net.Uri
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.storage.FolderScan
import io.github.parthkinkar.openink.storage.PdfsUnreadableException
import io.github.parthkinkar.openink.storage.ScannedFolder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

private sealed interface FolderImportStep {
    data object Scanning : FolderImportStep
    data class Ask(val found: ScannedFolder, val others: Int) : FolderImportStep
    /** [now]: the number of the PDF being imported; [stopping]: it's the last one. */
    data class Working(val found: ScannedFolder, val now: Int, val name: String, val stopping: Boolean = false) : FolderImportStep
    /** [failed]: file name and why. */
    data class Finished(val folderId: String, val made: Int, val total: Int, val failed: List<Pair<String, String>>) : FolderImportStep
    data class Problem(val text: String) : FolderImportStep
}

/**
 * Imports the folder [tree] from the tablet into the library folder [into]: its subfolders become
 * folders, every PDF a notebook. First shows what it found. [onDone] gets the new library folder,
 * or null if nothing was made.
 */
@Composable
fun FolderImportFlow(tree: Uri, into: String?, onDone: (folderId: String?) -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    var step by remember(tree) { mutableStateOf<FolderImportStep>(FolderImportStep.Scanning) }
    var stop by remember(tree) { mutableStateOf(false) }

    LaunchedEffect(tree) {
        step = try {
            val all = withContext(Dispatchers.IO) { FolderScan.scan(context.contentResolver, tree) }
            if (all.pdfCount == 0) FolderImportStep.Problem("There are no PDFs in “${all.name}” or its subfolders.")
            else FolderImportStep.Ask(all.onlyWithPdfs(), all.otherCount)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FolderImportStep.Problem("Openink couldn't read that folder. Try picking it again.")
        }
    }

    val working = step as? FolderImportStep.Working
    LaunchedEffect(tree, working != null) {
        val found = working?.found ?: return@LaunchedEffect
        val failed = mutableListOf<Pair<String, String>>()
        var made = 0
        var now = 0
        /** Makes the library folder for [f] and imports what's in it. */
        suspend fun bring(f: ScannedFolder, parent: String?): String {
            val id = app.library.createFolder(f.name, parent).id
            for (pdf in f.pdfs) {
                if (stop) return id
                now++
                step = FolderImportStep.Working(found, now, pdf.title)
                try {
                    // A PDF that was started is finished, so no half-made notebook stays behind.
                    withContext(NonCancellable) {
                        app.library.importPdfs(pdf.title, id, listOf {
                            context.contentResolver.openInputStream(Uri.parse(pdf.source)) ?: error("Can't read the file")
                        })
                    }
                    made++
                } catch (e: PdfsUnreadableException) {
                    failed += pdf.name to reason(e.failed.values.firstOrNull() ?: e)
                } catch (e: Exception) {
                    failed += pdf.name to reason(e)
                }
            }
            for (sub in f.folders) if (!stop) bring(sub, id)
            return id
        }
        val id = bring(found, into)
        if (failed.isEmpty() && !stop) onDone(id)
        else step = FolderImportStep.Finished(id, made, found.pdfCount, failed)
    }

    fun mb(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    when (val s = step) {
        FolderImportStep.Scanning -> OiDialog(onDismiss = { onDone(null) }, width = 440.dp, gap = 16.dp) {
            DlgTitle("Import folder")
            DlgProgress("Looking for PDFs…")
            DlgActions { DlgButton("Cancel", { onDone(null) }, DlgKind.Quiet, padding = PaddingValues(horizontal = 12.dp)) }
        }

        is FolderImportStep.Ask -> {
            val f = s.found
            val free = remember(f) { context.filesDir.usableSpace }
            // Some room must stay for page previews and the rest of the tablet.
            val fits = f.bytes + ROOM_LEFT < free
            OiDialog(onDismiss = { onDone(null) }, width = 490.dp, gap = 16.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DlgTitle("Import “${f.name}”")
                    DlgText(
                        "${plural(f.pdfCount, "PDF")} in ${plural(f.folderCount, "folder")}" + (if (f.bytes > 0) ", ${mb(f.bytes)}" else "") +
                            ". Folders stay as they are, and each PDF becomes a notebook.",
                    )
                }
                FolderList(f, s.others)
                if (!fits) DlgError("There isn't enough free space: ${mb(free)} left on this tablet.")
                DlgActions(start = { DlgButton("Cancel", { onDone(null) }, DlgKind.Quiet, padding = PaddingValues(horizontal = 12.dp)) }) {
                    DlgButton("Import", { step = FolderImportStep.Working(f, 1, "") }, DlgKind.Primary, enabled = fits, padding = PaddingValues(horizontal = 24.dp))
                }
            }
        }

        is FolderImportStep.Working -> OiDialog(onDismiss = {}, width = 440.dp, gap = 16.dp) {
            DlgTitle("Importing PDF ${s.now} of ${s.found.pdfCount}")
            DlgProgress(if (stop) "Finishing this one…" else s.name)
            DlgActions { DlgButton("Stop", { stop = true }, DlgKind.Quiet, enabled = !stop, padding = PaddingValues(horizontal = 12.dp)) }
        }

        is FolderImportStep.Finished -> OiDialog(onDismiss = { onDone(s.folderId) }, width = 490.dp, gap = 16.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DlgTitle("Imported ${s.made} of ${plural(s.total, "PDF")}")
                if (s.failed.isNotEmpty()) DlgText("These couldn't be imported:") else DlgText("You stopped the import. What came in before is in your library.")
            }
            if (s.failed.isNotEmpty()) ImportListBox {
                items(s.failed) { (name, why) -> ListLine(Sym.PictureAsPdf, name, why, 0) }
            }
            DlgActions { DlgButton("OK", { onDone(s.folderId) }, DlgKind.Primary, padding = PaddingValues(horizontal = 24.dp)) }
        }

        is FolderImportStep.Problem -> OiDialog(onDismiss = { onDone(null) }, width = 440.dp, gap = 16.dp) {
            DlgTitle("Import folder")
            DlgText(s.text)
            DlgActions { DlgButton("OK", { onDone(null) }, DlgKind.Primary, padding = PaddingValues(horizontal = 24.dp)) }
        }
    }
}

/** The folders that will be made, indented, with how many PDFs are right in each. */
@Composable
private fun FolderList(root: ScannedFolder, others: Int) {
    val rows = remember(root) {
        buildList {
            fun add(f: ScannedFolder, depth: Int) { add(f to depth); f.folders.forEach { add(it, depth + 1) } }
            add(root, 0)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ImportListBox { items(rows) { (f, depth) -> ListLine(Sym.Folder, f.name, if (f.pdfs.isEmpty()) "" else plural(f.pdfs.size, "PDF"), depth) } }
        if (others > 0) DlgHint("${plural(others, "file")} that ${if (others == 1) "isn't a PDF" else "aren't PDFs"} will be left out.")
    }
}

@Composable
internal fun ImportListBox(content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    val c = Oi.colors
    val shape = RoundedCornerShape(16.dp)
    Box(Modifier.fillMaxWidth().clip(shape).background(c.field).border(1.dp, c.outline, shape)) {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 300.dp).padding(horizontal = 6.dp), contentPadding = PaddingValues(vertical = 8.dp), content = content)
    }
}

@Composable
private fun ListLine(sym: String, name: String, note: String, depth: Int) {
    val c = Oi.colors
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp + 20.dp * depth.coerceAtMost(8), end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SymIcon(sym, size = 19.dp, tint = c.primary, filled = sym == Sym.Folder)
        Text(name, Modifier.weight(1f), style = aiText(13.5f, FontWeight.Medium), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (note.isNotEmpty()) Text(note, style = aiText(12.5f), color = c.textMuted)
    }
}

internal fun plural(n: Int, word: String) = if (n == 1) "1 $word" else "$n ${word}s"

private const val ROOM_LEFT = 300L * 1024 * 1024
