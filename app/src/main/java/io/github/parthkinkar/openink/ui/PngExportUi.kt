package io.github.parthkinkar.openink.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.export.PngExporter
import io.github.parthkinkar.openink.storage.DiskDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.OutputStream

/** Folder in the tablet's Gallery for "Gallery". */
private val GALLERY_FOLDER = "${Environment.DIRECTORY_PICTURES}/Openink"

/**
 * Where PNG pictures can go: the clipboard (a single picture), the Gallery, a file or folder the
 * user picks, or the share sheet. [onProgress] gets a status line while working (null = idle).
 */
@Composable
fun PngActions(
    pictures: List<PngExporter.Picture>,
    options: PngExporter.Options,
    busy: Boolean,
    onProgress: (String?) -> Unit,
    onDone: () -> Unit,
    onCancel: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    // Cancelled when the dialog closes, which stops a long export between two pictures.
    val scope = rememberCoroutineScope()
    val single = pictures.singleOrNull()
    val enabled = !busy && pictures.isNotEmpty()

    fun toast(message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()

    fun render(picture: PngExporter.Picture, out: OutputStream) = PngExporter.export(app.notebookStore, picture, options, out)

    /** Makes the pictures one by one (each its own disk-thread job), then reports how many failed. */
    fun run(write: (PngExporter.Picture) -> Unit, finished: (failed: Int) -> Unit) {
        scope.launch {
            var failed = 0
            pictures.forEachIndexed { i, picture ->
                onProgress(if (pictures.size == 1) "Creating picture…" else "Creating picture ${i + 1} of ${pictures.size}…")
                // runCatching also catches running out of memory on a huge picture.
                if (!withContext(DiskDispatcher) { runCatching { write(picture) }.isSuccess }) failed++
            }
            onProgress(null)
            finished(failed)
        }
    }

    fun report(failed: Int, success: String) {
        if (failed == 0) {
            toast(success)
            onDone()
        } else {
            toast(if (pictures.size == 1) "Couldn't create the picture" else "Couldn't create $failed of ${pictures.size} pictures")
        }
    }

    val saveFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri: Uri? ->
        if (uri == null || single == null) return@rememberLauncherForActivityResult
        run({ picture -> context.contentResolver.openOutputStream(uri)!!.use { render(picture, it) } }) { report(it, "Picture saved") }
    }
    val saveFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree: Uri? ->
        if (tree == null) return@rememberLauncherForActivityResult
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        run({ picture ->
            val doc = DocumentsContract.createDocument(context.contentResolver, parent, "image/png", picture.fileName.removeSuffix(".png"))
                ?: error("Couldn't create ${picture.fileName}")
            context.contentResolver.openOutputStream(doc)!!.use { render(picture, it) }
        }) { report(it, "${pictures.size} pictures saved") }
    }

    /** Renders into the share folder, then hands the files that worked to [then]. */
    fun toCache(then: (List<Uri>) -> Unit) {
        val uris = mutableListOf<Uri>()
        run({ picture -> uris += writeShared(context, picture.fileName) { render(picture, it) } }) { failed ->
            if (uris.isEmpty()) {
                report(failed, "")
            } else {
                if (failed > 0) toast("Couldn't create $failed of ${pictures.size} pictures")
                runCatching { then(uris) }
                    .onSuccess { onDone() }
                    .onFailure { toast("Too much to share at once. Use Gallery or Save instead.") }
            }
        }
    }

    // Where to: Copy (one picture only), Gallery, Save; then Cancel … Share.
    Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (single != null) {
                Destination(Sym.ContentCopy, "Copy", enabled) {
                    toCache { uris ->
                        context.getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(ClipData.newUri(context.contentResolver, "Openink picture", uris.first()))
                        toast("Picture copied")
                    }
                }
            }
            Destination(Sym.PhotoLibrary, "Gallery", enabled) {
                run({ picture -> addToGallery(context, picture.fileName) { render(picture, it) } }) { failed ->
                    report(failed, if (pictures.size == 1) "Saved to $GALLERY_FOLDER" else "${pictures.size} pictures saved to $GALLERY_FOLDER")
                }
            }
            Destination(if (single != null) Sym.IosShare else Sym.FolderOpen, if (single != null) "Save…" else "Save to folder…", enabled) {
                if (single != null) saveFile.launch(single.fileName) else saveFolder.launch(null)
            }
        }
        DlgActions(start = { DlgButton("Cancel", onCancel, DlgKind.Quiet) }) {
            DlgButton(
                "Share", { toCache { sharePngs(context, it) } }, DlgKind.Primary, sym = Sym.Share, enabled = enabled,
                padding = PaddingValues(start = 20.dp, end = 24.dp),
            )
        }
    }
}

/** One of the equal-width `field` buttons above Share. */
@Composable
private fun RowScope.Destination(sym: String, label: String, enabled: Boolean, onClick: () -> Unit) {
    DlgButton(
        label, onClick, DlgKind.Secondary, Modifier.weight(1f), sym = sym, enabled = enabled,
        height = 40.dp, fontSize = 13.5f, iconSize = 17.dp, padding = PaddingValues(start = 12.dp, end = 14.dp),
    )
}

/** Writes a file into the share folder and returns a content:// link other apps can read. */
private fun writeShared(context: Context, fileName: String, write: (OutputStream) -> Unit): Uri {
    val dir = File(context.cacheDir, "shared").apply { mkdirs() }
    // Old exports are only needed while another app reads them; keep the folder small.
    dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 60 * 60 * 1000 }?.forEach { it.delete() }
    val file = File(dir, fileName)
    file.outputStream().use(write)
    return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
}

/**
 * Adds a picture to the tablet's shared photo collection (MediaStore). Apps may add their own
 * pictures without any permission. IS_PENDING hides it from the Gallery until it's complete.
 */
private fun addToGallery(context: Context, fileName: String, write: (OutputStream) -> Unit) {
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        put(MediaStore.Images.Media.RELATIVE_PATH, GALLERY_FOLDER)
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("Couldn't add to the Gallery")
    try {
        resolver.openOutputStream(uri)!!.use(write)
        resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
    } catch (t: Throwable) {
        resolver.delete(uri, null, null)
        throw t
    }
}

private fun sharePngs(context: Context, uris: List<Uri>) {
    val send = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.first())
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
    }
    send.type = "image/png"
    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, if (uris.size == 1) "Share picture" else "Share pictures"))
}
