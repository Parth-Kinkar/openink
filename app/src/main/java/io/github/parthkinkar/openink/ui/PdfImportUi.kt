package io.github.parthkinkar.openink.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.storage.PdfPasswordException

/** A PDF waiting to be imported: from the file picker or shared by another app (e.g. PowerPoint). */
data class PdfImportRequest(val uri: Uri, val folderId: String?)

/**
 * Imports [request] as a new notebook while showing "Importing PDF…", then calls [onDone] with the
 * new notebook's id, or null if it failed (a message explains why).
 */
@Composable
fun PdfImportDialog(request: PdfImportRequest, onDone: (String?) -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    LaunchedEffect(request) {
        val title = displayName(context, request.uri)?.removeSuffix(".pdf")?.removeSuffix(".PDF") ?: "Imported PDF"
        val id = try {
            app.library.importPdf(title, request.folderId) {
                context.contentResolver.openInputStream(request.uri) ?: error("Can't read the file")
            }.id
        } catch (e: PdfPasswordException) {
            Toast.makeText(context, "This PDF is password-protected. Remove the password and try again.", Toast.LENGTH_LONG).show()
            null
        } catch (e: SecurityException) {
            Toast.makeText(context, "Openink wasn't allowed to read that file. Try sharing it again.", Toast.LENGTH_LONG).show()
            null
        } catch (e: Exception) {
            Toast.makeText(context, "Couldn't open that PDF", Toast.LENGTH_LONG).show()
            null
        }
        onDone(id)
    }
    Dialog(onDismissRequest = {}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)) {
        Surface(shape = RoundedCornerShape(20.dp), tonalElevation = 3.dp) {
            Row(
                Modifier.padding(horizontal = 28.dp, vertical = 22.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                Text("Importing PDF…", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

/** The file's name as the other app shows it (e.g. "Lecture 3.pdf"), if it tells us. */
private fun displayName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
}.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
