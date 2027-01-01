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
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.export.NotesLayout
import io.github.parthkinkar.openink.export.PageRanges
import io.github.parthkinkar.openink.export.PdfExporter
import io.github.parthkinkar.openink.export.PngExporter
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.model.NotebookMeta
import io.github.parthkinkar.openink.storage.afterSaves
import kotlinx.coroutines.launch
import java.io.File

internal const val HiddenLayerExportNotice = "Hidden layers are left out of PDF and pictures. They remain in editable notebooks."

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
    /** The page on screen, offered as "This page" (preselected for PNG). */
    currentPageId: String? = null,
    /** The open canvas can know a layer is hidden before its registry reaches disk. */
    hasHiddenLayersNow: Boolean = false,
) {
    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    val scope = rememberCoroutineScope()
    var includeBackground by remember { mutableStateOf(true) }
    var layout by remember { mutableStateOf(PdfExporter.CanvasLayout.SPLIT_PAGES) }
    var format by remember { mutableStateOf(ExportFormat.PDF) }
    var quality by remember { mutableStateOf(PngExporter.Quality.HIGH) }
    // Null = not chosen yet: PDF starts with all pages, PNG with the page on screen.
    var pickedScope by remember { mutableStateOf<PageScope?>(null) }
    var pagesText by remember { mutableStateOf(TextFieldValue("")) }
    var busy by remember { mutableStateOf(false) }
    var pngProgress by remember { mutableStateOf<String?>(null) }
    val png = format == ExportFormat.PNG
    // Side notes of this notebook can go next to its pages.
    val library by app.library.state.collectAsState()
    val notes = if (kind == NotebookKind.PAGES) library.notesOf(notebookId) else null
    var notesLayout by remember { mutableStateOf<NotesLayout?>(null) } // null = the pages alone
    val withNotes = notesLayout != null
    val includedNotes = notes?.id?.takeIf { !png && withNotes }
    var hasHiddenLayers by remember(notebookId, includedNotes) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(notebookId, includedNotes) {
        hasHiddenLayers = afterSaves {
            listOfNotNull(notebookId, includedNotes).any { id -> app.notebookStore.readLayers(id).layers.any { !it.visible } }
        }
    }
    val allPictures by produceState<List<PngExporter.Picture>?>(null) {
        value = afterSaves {
            runCatching { PngExporter.pictures(app.notebookStore, notebookId, safeFileName(title)) }.getOrDefault(emptyList())
        }
    }
    val pageCount = allPictures?.size ?: 0
    val canPickPages = pageIds == null && pageCount > 1
    val scopes = PageScope.entries.filter { it != PageScope.THIS || currentPageId != null }
    val pageScope = pickedScope ?: if (png && currentPageId != null) PageScope.THIS else PageScope.ALL
    val typedPages = PageRanges.parse(pagesText.text, pageCount)
    // Null = all pages; empty = "Choose pages" without a valid choice yet.
    val wanted = pageIds ?: if (!canPickPages) null else when (pageScope) {
        PageScope.THIS -> setOfNotNull(currentPageId)
        PageScope.CHOOSE -> typedPages.orEmpty().mapNotNull { allPictures?.getOrNull(it - 1)?.pageId }.toSet()
        PageScope.ALL -> null
    }
    val options = PdfExporter.Options(includeBackground, layout, wanted, notesId = notes?.id?.takeIf { withNotes }, notesLayout = notesLayout ?: NotesLayout.BESIDE)
    val ready = wanted == null || wanted.isNotEmpty()
    val pictures = allPictures?.filter { wanted == null || it.pageId in wanted }
    val fileName = safeFileName(title) + when {
        wanted == null -> ""
        pageIds == null && wanted.size == 1 -> " (page ${(allPictures?.indexOfFirst { it.pageId in wanted } ?: 0) + 1})"
        else -> " (${pagesLabel(wanted.size)})"
    } + (if (withNotes && notes != null) " with notes" else "") + ".pdf"

    // Android's own "save as" screen: the user picks a folder (Downloads, Drive, …).
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val ok = afterSaves {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { PdfExporter.export(app.notebookStore, notebookId, options, it) }
                }.isSuccess
            }
            busy = false
            Toast.makeText(context, if (ok) "PDF saved" else "Couldn't save the PDF", Toast.LENGTH_SHORT).show()
            if (ok) onDismiss()
        }
    }

    val onShare = {
        busy = true
        scope.launch {
            val file = afterSaves {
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
        Unit
    }

    OiDialog(onDismiss = { if (!busy && pngProgress == null) onDismiss() }, width = 500.dp, gap = if (png) 16.dp else 18.dp) {
        DlgTitle(if (pageIds == null) "Export" else "Export ${pagesLabel(pageIds.size)}")
        ExportBody {
            FormatChoice(format, enabled = !busy && pngProgress == null) { format = it }
            // During the disk check also show the rule, so a quick export cannot bypass the notice.
            if (hasHiddenLayersNow || hasHiddenLayers != false) DlgHint(HiddenLayerExportNotice)
            if (canPickPages) {
                val bad = pageScope == PageScope.CHOOSE && pagesText.text.isNotBlank() && typedPages == null
                ChoiceGroup(
                    "Pages", scopes.map { if (it == PageScope.ALL) "All $pageCount pages" else it.label }, scopes.indexOf(pageScope),
                    hint = when {
                        pageScope == PageScope.CHOOSE && typedPages == null -> "Page numbers from 1 to $pageCount, for example 1-3, 5"
                        png -> pictureCountHint(kind, pictures)
                        else -> if (wanted == null) "The whole notebook in one PDF." else "${pagesLabel(wanted.size)} in one PDF."
                    },
                    enabled = !busy && pngProgress == null,
                    field = if (pageScope != PageScope.CHOOSE) null else ({
                        OiTextField(pagesText, { pagesText = it }, placeholder = "1-3, 5", error = bad)
                    }),
                ) { pickedScope = scopes[it] }
            } else if (png) {
                DlgHint(pictureCountHint(kind, pictures))
            }
            BackgroundSwitch(includeBackground, png, enabled = !busy && pngProgress == null) { includeBackground = it }
            if (!png && notes != null) {
                val beside = notesLayout == NotesLayout.BESIDE
                val follows = withNotes && !beside
                DlgSwitchRow("Side by side with notes", "Each page with its notes next to it.", beside, { notesLayout = if (it) NotesLayout.BESIDE else null }, !busy)
                DlgSwitchRow(
                    "Followed by its notes", "Each page at its own size, the notes on pages of their own. Links lead from one to the other.",
                    follows, { notesLayout = if (it) NotesLayout.AT_END else null }, !busy,
                )
                if (follows) SettingsSegmented(listOf(NotesLayout.AT_END.label, NotesLayout.AFTER_EACH.label), if (notesLayout == NotesLayout.AT_END) 0 else 1, fontSize = 13.5f, enabled = !busy) {
                    notesLayout = if (it == 0) NotesLayout.AT_END else NotesLayout.AFTER_EACH
                }
            }
            if (png) QualityChoice(quality, enabled = pngProgress == null) { quality = it }
            if (!png && kind == NotebookKind.CANVAS) CanvasLayoutChoice(layout, enabled = !busy) { layout = it }
            if (busy) DlgProgress("Creating PDF…")
            pngProgress?.let { DlgProgress(it) }
        }
        if (png) {
            // Cancel also stops a long PNG export (between two pictures).
            PngActions(
                pictures.orEmpty(), PngExporter.Options(includeBackground, quality),
                busy = pngProgress != null, onProgress = { pngProgress = it }, onDone = onDismiss, onCancel = onDismiss,
            )
        } else {
            DlgActions(start = { DlgButton("Cancel", onDismiss, DlgKind.Quiet, enabled = !busy) }) {
                DlgButton("Save…", { saveLauncher.launch(fileName) }, DlgKind.Secondary, sym = Sym.IosShare, enabled = !busy && ready)
                DlgButton("Share", onShare, DlgKind.Primary, sym = Sym.Share, enabled = !busy && ready)
            }
        }
    }
}

/** Which pages an export takes. */
private enum class PageScope(val label: String) { THIS("This page"), CHOOSE("Choose pages"), ALL("All pages") }

private fun pictureCountHint(kind: NotebookKind, pictures: List<PngExporter.Picture>?) = when {
    kind == NotebookKind.CANVAS -> "One picture of everything on the canvas."
    pictures == null -> "Reading pages…"
    pictures.size == 1 -> "One picture."
    else -> "${pictures.size} pictures, one per page."
}

private fun exportToShareFolder(context: Context, app: OpeninkApp, id: String, fileName: String, options: PdfExporter.Options): File {
    val dir = File(context.cacheDir, "shared").apply { mkdirs() }
    val file = File(dir, fileName)
    file.outputStream().use { PdfExporter.export(app.notebookStore, id, options, it) }
    return file
}

private fun sharePdf(context: Context, file: File) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "application/pdf"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Share PDF"))
}

internal fun pagesLabel(count: Int) = if (count == 1) "1 page" else "$count pages"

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
    val exportNotebookIds = notebooks.map { it.id }
    var hasHiddenLayers by remember(exportNotebookIds) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(exportNotebookIds) {
        hasHiddenLayers = afterSaves {
            exportNotebookIds.any { id -> app.notebookStore.readLayers(id).layers.any { !it.visible } }
        }
    }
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
        value = afterSaves {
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
            val ok = afterSaves { runCatching { write(i, fileNames[i]) }.isSuccess }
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

    val shareAll = {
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
        Unit
    }

    OiDialog(onDismiss = { if (!busy) onDismiss() }, width = 500.dp, gap = 16.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            DlgTitle("Export ${notebooksLabel(notebooks.size)}")
            DlgText(
                if (!png) "One PDF per notebook."
                else pictures?.let { "${it.size} pictures: one per page, one per canvas." } ?: "Reading pages…",
            )
        }
        ExportBody {
            FormatChoice(format, enabled = !busy) { format = it }
            if (hasHiddenLayers != false) DlgHint(HiddenLayerExportNotice)
            BackgroundSwitch(includeBackground, png, enabled = !busy) { includeBackground = it }
            if (png) QualityChoice(quality, enabled = !busy) { quality = it }
            if (!png && hasCanvas) CanvasLayoutChoice(layout, enabled = !busy, label = "Canvas layout (infinite canvases)") { layout = it }
            progress?.let { DlgProgress("Creating PDF ${it + 1} of ${notebooks.size}…") }
            pngProgress?.let { DlgProgress(it) }
        }
        if (png) {
            PngActions(
                pictures.orEmpty(), PngExporter.Options(includeBackground, quality),
                busy = pngProgress != null, onProgress = { pngProgress = it }, onDone = onDismiss, onCancel = onDismiss,
            )
        } else {
            DlgActions(start = { DlgButton("Cancel", onDismiss, DlgKind.Quiet, enabled = progress == null) }) {
                DlgButton("Save to folder…", { folderLauncher.launch(null) }, DlgKind.Secondary, sym = Sym.FolderOpen, enabled = !busy)
                DlgButton("Share", shareAll, DlgKind.Primary, sym = Sym.Share, enabled = !busy)
            }
        }
    }
}

/** The options part of an export dialog: scrolls when the screen is short, the buttons stay. */
@Composable
private fun ColumnScope.ExportBody(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        content = content,
    )
}

@Composable
private fun FormatChoice(format: ExportFormat, enabled: Boolean, onPick: (ExportFormat) -> Unit) {
    SettingsSegmented(listOf("PDF", "PNG"), ExportFormat.entries.indexOf(format), fontSize = 13.5f, enabled = enabled) {
        onPick(ExportFormat.entries[it])
    }
}

/** "PAGES" / "QUALITY": caps label, segmented pill, hint. */
@Composable
internal fun ChoiceGroup(label: String, options: List<String>, selected: Int, hint: String, enabled: Boolean = true, field: (@Composable () -> Unit)? = null, onPick: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        DlgCaps(label)
        SettingsSegmented(options, selected, fontSize = 13.5f, enabled = enabled, onSelect = onPick)
        field?.invoke()
        DlgHint(hint)
    }
}

@Composable
private fun CanvasLayoutChoice(
    layout: PdfExporter.CanvasLayout,
    enabled: Boolean,
    label: String = "Canvas layout",
    onPick: (PdfExporter.CanvasLayout) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        DlgCaps(label)
        PdfExporter.CanvasLayout.entries.forEach { option ->
            DlgRadioCard(
                option.label,
                if (option == PdfExporter.CanvasLayout.SPLIT_PAGES) "Wide content is shrunk to A4 width, then cut into pages."
                else "Everything on one page, sized to fit the content.",
                selected = layout == option, enabled = enabled,
            ) { onPick(option) }
        }
    }
}

@Composable
private fun BackgroundSwitch(checked: Boolean, png: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    DlgSwitchRow(
        "Include paper background",
        when {
            checked -> "Paper colour and its lines, grid or dots are included."
            png -> "Only ink and objects, on a transparent (see-through) background."
            else -> "Ink and objects on plain white."
        },
        checked, onChange, enabled,
    )
}

@Composable
private fun QualityChoice(quality: PngExporter.Quality, enabled: Boolean, onPick: (PngExporter.Quality) -> Unit) {
    val options = listOf(PngExporter.Quality.HIGH, PngExporter.Quality.STANDARD)
    ChoiceGroup(
        "Quality", listOf("High", "Smaller"), options.indexOf(quality),
        hint = if (quality == PngExporter.Quality.HIGH) "Sharp when zoomed in; larger files." else "Smaller files, good for chats.",
        enabled = enabled,
    ) { onPick(options[it]) }
}

private fun sharePdfs(context: Context, files: List<File>) {
    if (files.size == 1) return sharePdf(context, files.first())
    val uris = ArrayList(files.map { FileProvider.getUriForFile(context, "${context.packageName}.files", it) })
    val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
        type = "application/pdf"
        putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Share PDFs"))
}

private fun notebooksLabel(count: Int) = if (count == 1) "1 notebook" else "$count notebooks"
