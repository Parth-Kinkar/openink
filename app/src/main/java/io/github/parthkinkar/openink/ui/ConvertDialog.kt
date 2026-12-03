package io.github.parthkinkar.openink.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.ai.ModelState
import io.github.parthkinkar.openink.canvas.InkSurfaceView
import kotlin.coroutines.cancellation.CancellationException

/**
 * The selected handwriting as text: shown for correcting first, then either put on the page as a
 * text box in place of the ink, or copied. Offers to switch recognition on if it's off.
 */
@Composable
fun ConvertDialog(surface: InkSurfaceView, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    val settings by app.settings.state.collectAsState()
    val state by app.ai.state.collectAsState()
    val ink = remember { surface.selectedInk() }
    var text by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    val ready = settings.handwritingOn && state.handwriting == ModelState.READY

    LaunchedEffect(ready) {
        if (!ready || text != null) return@LaunchedEffect
        try {
            text = app.ai.recognise(ink)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = e.message ?: "Recognition failed"
        }
    }

    val result = text
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (!settings.handwritingOn) "Handwriting recognition is off" else "Convert to text") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                when {
                    !settings.handwritingOn -> Text(AI_CONSENT)
                    state.handwriting == ModelState.FAILED -> Text("Couldn't download the language model. Check the connection, then try again.")
                    failure != null -> Text("Couldn't read this writing: $failure")
                    result == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(if (ready) "Reading your writing…" else "Downloading the language model…")
                    }
                    result.isEmpty() -> Text("No writing was recognised in the selection.")
                    else -> OutlinedTextField(
                        result, { text = it }, label = { Text("Check the text") },
                        modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp),
                    )
                }
            }
        },
        confirmButton = {
            Row {
                when {
                    !settings.handwritingOn -> TextButton(onClick = { app.ai.setHandwriting(true) }) { Text("Turn on") }
                    state.handwriting == ModelState.FAILED -> TextButton(onClick = app.ai::retry) { Text("Try again") }
                    !result.isNullOrBlank() -> {
                        TextButton(onClick = {
                            context.getSystemService<ClipboardManager>()?.setPrimaryClip(ClipData.newPlainText("Text", result))
                            Toast.makeText(context, "Text copied", Toast.LENGTH_SHORT).show()
                            onDismiss()
                        }) { Text("Copy") }
                        TextButton(onClick = { surface.replaceSelectedInk(result); onDismiss() }) { Text("Replace with text box") }
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
