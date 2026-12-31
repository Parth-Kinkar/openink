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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.original.OriginalPdfs
import io.github.parthkinkar.openink.original.Problem
import kotlinx.coroutines.launch

/** Android's file picker for one PDF, starting where [near] is. */
private class PickPdf(var near: Uri? = null) : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent = super.createIntent(context, input)
        .addCategory(Intent.CATEGORY_OPENABLE)
        .apply { near?.takeIf { DocumentsContract.isDocumentUri(context, it) }?.let { putExtra(DocumentsContract.EXTRA_INITIAL_URI, it) } }
}

/** What to call to pick a PDF file; [onPicked] gets null when the user went back. */
@Composable
private fun rememberPdfPicker(near: Uri?, onPicked: (Uri?) -> Unit): () -> Unit {
    val context = LocalContext.current
    val contract = remember { PickPdf() }
    contract.near = near
    val launcher = rememberLauncherForActivityResult(contract) { onPicked(it) }
    return { runCatching { launcher.launch(arrayOf("application/pdf")) }.onFailure { Toast.makeText(context, "This tablet has no file picker", Toast.LENGTH_LONG).show() } }
}

private enum class OpenStep { LOOK, ASK, PICK, READ_ONLY, COPY, EDIT }

/**
 * PDFs from the library's button or another app. One that is edited in its original file already
 * opens its notebook. With Settings → Edit PDFs in their original file on, a single PDF asks: edit
 * this file, or import a copy. Everything else is imported as before ([PdfImportFlow]).
 */
@Composable
fun PdfOpenFlow(request: PdfImportRequest, onDone: (PdfImportResult?) -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    val scope = rememberCoroutineScope()
    val single = request.uris.singleOrNull()
    var step by remember(request) { mutableStateOf(if (single == null) OpenStep.COPY else OpenStep.LOOK) }
    // The file to edit: the one asked for, or the same one picked again to be allowed to write to it.
    var file by remember(request) { mutableStateOf(single) }
    val name = remember(request) { single?.let { displayName(context, it) } ?: "PDF" }
    val pick = rememberPdfPicker(single) { uri ->
        when {
            uri == null -> Unit
            displayName(context, uri) != name -> Toast.makeText(context, "That's another file. Choose “$name”.", Toast.LENGTH_LONG).show()
            else -> {
                file = uri
                step = if (app.originals.keepAccess(uri)) OpenStep.EDIT else OpenStep.READ_ONLY
            }
        }
    }

    when (step) {
        OpenStep.LOOK -> LaunchedEffect(request) {
            val known = app.originals.find(single!!)
            if (known != null) onDone(PdfImportResult(known, null))
            else step = if (app.settings.state.value.editOriginalPdfs) OpenStep.ASK else OpenStep.COPY
        }
        OpenStep.ASK -> OiDialog(onDismiss = { onDone(null) }, width = 500.dp, gap = 16.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DlgTitle("Open $name")
                DlgText("Edit this file: what you write is saved into the PDF itself when you leave the notebook. Pages you add, move or delete change in it too.")
                DlgText("Import a copy: your PDF stays as it is.")
            }
            DlgActions(start = { DlgButton("Cancel", { onDone(null) }, DlgKind.Quiet, padding = PaddingValues(horizontal = 12.dp)) }) {
                DlgButton("Import a copy", { step = OpenStep.COPY }, DlgKind.Secondary, fontSize = 13.5f)
                DlgButton("Edit this file", { step = if (app.originals.keepAccess(single!!)) OpenStep.EDIT else OpenStep.PICK }, DlgKind.Primary, fontSize = 13.5f)
            }
        }
        OpenStep.PICK -> OiDialog(onDismiss = { onDone(null) }, width = 480.dp, gap = 16.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DlgTitle("Choose the file once")
                DlgText("The other app only lent “$name” to Openink. To be allowed to save into it, choose the same file in Android's file picker.")
            }
            DlgActions(start = { DlgButton("Cancel", { onDone(null) }, DlgKind.Quiet, padding = PaddingValues(horizontal = 12.dp)) }) {
                DlgButton("Import a copy", { step = OpenStep.COPY }, DlgKind.Secondary, fontSize = 13.5f)
                DlgButton("Choose file", pick, DlgKind.Primary, fontSize = 13.5f)
            }
        }
        OpenStep.READ_ONLY -> OiDialog(onDismiss = { onDone(null) }, width = 480.dp, gap = 16.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DlgTitle("Openink can't save there")
                DlgText("“$name” is in a place that only lets other apps read it. You can import a copy, or move the file to another folder and open it from there.")
            }
            DlgActions(start = { DlgButton("Cancel", { onDone(null) }, DlgKind.Quiet, padding = PaddingValues(horizontal = 12.dp)) }) {
                DlgButton("Import a copy", { step = OpenStep.COPY }, DlgKind.Primary, fontSize = 13.5f)
            }
        }
        OpenStep.COPY -> PdfImportFlow(request, onDone)
        OpenStep.EDIT -> {
            val uri = file!!
            PdfImportFlow(remember(uri) { PdfImportRequest(listOf(uri), request.folderId) }) { made ->
                val id = made?.openId ?: return@PdfImportFlow onDone(made)
                scope.launch {
                    when (app.originals.connect(id, uri, justImported = true)) {
                        OriginalPdfs.Connected.OK -> Unit
                        OriginalPdfs.Connected.UNSUPPORTED ->
                            Toast.makeText(context, "Openink can't add to this PDF (it's protected or damaged), so it was imported as a copy", Toast.LENGTH_LONG).show()
                        else -> Toast.makeText(context, "Openink can't save into this file, so it was imported as a copy", Toast.LENGTH_LONG).show()
                    }
                    onDone(made)
                }
            }
        }
    }
}

/**
 * The row in the ⋯ panel of a notebook made from one PDF: its text, and whether to show it at all
 * (null: no). Shown when the notebook is connected, or could be and the switch in Settings is on.
 */
@Composable
internal fun originalPdfHint(notebookId: String, onePdf: Boolean): String? {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val link = app.originals.links.collectAsState().value[notebookId]
    val on = app.settings.state.collectAsState().value.editOriginalPdfs
    return when {
        link == null -> if (on && onePdf) "Not saved into a file" else null
        link.problem != null -> "Needs your attention"
        else -> link.name
    }
}

/** ⋯ → Original PDF: where the writing goes, Save now, restore, stop; or connecting an earlier import. */
@Composable
internal fun OriginalPdfDialog(notebookId: String, hasHiddenLayers: Boolean = false, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    val scope = rememberCoroutineScope()
    val link = app.originals.links.collectAsState().value[notebookId]
    val saving = app.originals.saving.collectAsState().value == notebookId
    val modified = app.library.state.collectAsState().value.notebook(notebookId)?.modifiedAt ?: 0
    var restoring by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val connect = rememberConnect(notebookId, onBusy = { busy = it }, onError = { error = it })

    busy?.let { text ->
        Dialog(onDismissRequest = {}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)) { DlgBusyCard(text) }
        return
    }
    if (link == null) {
        OiDialog(onDismiss = onDismiss, width = 480.dp, gap = 16.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DlgTitle("Save into the original PDF")
                DlgText("Choose the PDF this notebook was made from. From then on, what you write is saved into that file when you leave the notebook, starting with what is here already.")
                if (hasHiddenLayers) DlgHint("Only visible layers are saved into the PDF. Hidden content remains in this notebook.")
            }
            error?.let { DlgError(it) }
            DlgActions(start = { DlgButton("Cancel", onDismiss, DlgKind.Quiet, padding = PaddingValues(horizontal = 12.dp)) }) {
                DlgButton("Choose file", { error = null; connect() }, DlgKind.Primary)
            }
        }
        return
    }
    if (restoring) {
        OiDialog(onDismiss = { restoring = false }, width = 480.dp, gap = 16.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DlgTitle("Restore the original PDF?")
                DlgText("“${link.name}” goes back to what it was before Openink wrote into it, and Openink stops saving there. Changes other apps made to it since are lost too. Your writing stays in this notebook.")
            }
            DlgActions(start = { DlgButton("Cancel", { restoring = false }, DlgKind.Quiet, padding = PaddingValues(horizontal = 12.dp)) }) {
                DlgButton("Restore", {
                    busy = "Restoring the PDF…"
                    scope.launch {
                        val ok = app.originals.restore(notebookId)
                        busy = null; restoring = false
                        if (ok) { Toast.makeText(context, "${link.name} is as it was before", Toast.LENGTH_SHORT).show(); onDismiss() }
                        else error = "Couldn't write to the file. It may have been moved or deleted."
                    }
                }, DlgKind.Danger)
            }
        }
        return
    }
    OiDialog(onDismiss = onDismiss, width = 520.dp, gap = 16.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            DlgTitle("Original PDF")
            DlgText("Your writing is saved into “${link.name}” when you leave this notebook or the app.")
            if (hasHiddenLayers) DlgHint("Only visible layers are saved into the PDF. Hidden content remains in this notebook.")
        }
        val trouble = error ?: link.problem?.let(::problemText)
        when {
            saving -> DlgProgress("Saving into the PDF…")
            trouble != null -> DlgError(trouble)
            link.due(modified) -> DlgHint(if (link.savedAt > 0) "Last saved ${relativeTime(link.savedAt).replaceFirstChar { it.lowercase() }}. There is something new since." else "Nothing was saved into the file yet.")
            link.savedAt > 0 -> DlgHint("Saved ${relativeTime(link.savedAt).replaceFirstChar { it.lowercase() }}. The file is up to date.")
            else -> DlgHint("Nothing is written yet, so the file is as it was.")
        }
        DlgActions(start = {
            DlgButton("Stop saving there", { app.originals.disconnect(notebookId); onDismiss() }, DlgKind.Quiet, fontSize = 13.5f, padding = PaddingValues(horizontal = 12.dp))
        }) {
            if (link.savedAt > 0) DlgButton("Restore original", { error = null; restoring = true }, DlgKind.Secondary, fontSize = 13.5f, enabled = !saving)
            when (link.problem) {
                Problem.NO_ACCESS -> DlgButton("Choose file", { error = null; connect() }, DlgKind.Primary, fontSize = 13.5f)
                Problem.CHANGED -> DlgButton("Replace it", { scope.launch { app.originals.save(notebookId, force = true) } }, DlgKind.Danger, fontSize = 13.5f, enabled = !saving)
                else -> DlgButton("Save now", { error = null; app.originals.request(now = notebookId) }, DlgKind.Primary, fontSize = 13.5f, enabled = !saving)
            }
        }
    }
}

private fun problemText(p: Problem) = when (p) {
    Problem.CHANGED -> "Another app changed the file, so Openink didn't save into it. “Replace it” puts your version there; the other app's changes are lost."
    Problem.NO_ACCESS -> "Openink can't reach the file. It may have been moved, renamed or deleted. Your writing is safe in this notebook."
    Problem.FAILED -> "Saving into the file didn't work. Openink tries again when you leave. Your writing is safe in this notebook."
}

/** Picks the PDF notebook [id] was made from and connects them. */
@Composable
private fun rememberConnect(id: String, onBusy: (String?) -> Unit, onError: (String) -> Unit): () -> Unit {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val scope = rememberCoroutineScope()
    val near = app.originals.links.collectAsState().value[id]?.uri?.let(Uri::parse)
    return rememberPdfPicker(near) { uri ->
        if (uri != null) scope.launch {
            onBusy("Comparing the PDFs…")
            val result = app.originals.connect(id, uri, justImported = false)
            onBusy(null)
            when (result) {
                OriginalPdfs.Connected.OK -> Unit
                OriginalPdfs.Connected.NOT_WRITABLE -> onError("This file is in a place that only lets other apps read it.")
                OriginalPdfs.Connected.OTHER_FILE -> onError("This isn't the PDF the notebook was made from, or it was changed since then.")
                OriginalPdfs.Connected.UNSUPPORTED -> onError("Openink can't add to this PDF: it's protected, or built in an unusual way.")
            }
        }
    }
}

/** Looks at the original PDF when its notebook opens, and asks if another app changed it or it can't be reached. */
@Composable
internal fun OriginalPdfCheck(notebookId: String) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val scope = rememberCoroutineScope()
    var ask by remember(notebookId) { mutableStateOf<Problem?>(null) }
    LaunchedEffect(notebookId) {
        if (notebookId !in app.originals.links.value) return@LaunchedEffect
        app.originals.look(notebookId)
        ask = app.originals.links.value[notebookId]?.problem?.takeIf { it != Problem.FAILED }
    }
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val connect = rememberConnect(notebookId, onBusy = { busy = it; if (it == null && error == null) ask = null }, onError = { error = it; ask = Problem.NO_ACCESS })
    busy?.let { text ->
        Dialog(onDismissRequest = {}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)) { DlgBusyCard(text) }
    }
    val name = app.originals.links.collectAsState().value[notebookId]?.name ?: return
    fun stop() { app.originals.disconnect(notebookId); ask = null }
    when (if (busy == null) ask else null) {
        Problem.CHANGED -> OiDialog(onDismiss = { ask = null }, width = 520.dp, gap = 16.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DlgTitle("Another app changed the PDF")
                DlgText("“$name” isn't as Openink left it. This notebook doesn't show those changes. Openink can put your version in its place, or leave the file alone from now on.")
            }
            DlgActions(start = { DlgButton("Later", { ask = null }, DlgKind.Quiet, padding = PaddingValues(horizontal = 12.dp)) }) {
                DlgButton("Leave it alone", ::stop, DlgKind.Secondary, fontSize = 13.5f)
                DlgButton("Replace it", { ask = null; scope.launch { app.originals.save(notebookId, force = true) } }, DlgKind.Danger, fontSize = 13.5f)
            }
        }
        Problem.NO_ACCESS -> OiDialog(onDismiss = { ask = null }, width = 520.dp, gap = 16.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DlgTitle("Openink can't reach the PDF")
                DlgText("“$name” may have been moved, renamed or deleted. Your writing is safe here. Choose the file again to go on saving into it.")
            }
            error?.let { DlgError(it) }
            DlgActions(start = { DlgButton("Later", { ask = null }, DlgKind.Quiet, padding = PaddingValues(horizontal = 12.dp)) }) {
                DlgButton("Stop saving there", ::stop, DlgKind.Secondary, fontSize = 13.5f)
                DlgButton("Choose file", { error = null; connect() }, DlgKind.Primary, fontSize = 13.5f)
            }
        }
        else -> Unit
    }
}

/** Settings → Storage & privacy → Original PDFs. */
@Composable
internal fun OriginalPdfsCard(highlighted: Boolean) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val settings by app.settings.state.collectAsState()
    SettingsGroup {
        SettingsSwitchRow(
            "Edit PDFs in their original file",
            "Opening a PDF asks whether to edit that file or import a copy. When you edit the file, your writing is saved into it as you leave the notebook, and other apps see it. Off: PDFs are always imported as a copy.",
            settings.editOriginalPdfs, { app.settings.setEditOriginalPdfs(it) }, highlighted = highlighted,
        )
    }
}
