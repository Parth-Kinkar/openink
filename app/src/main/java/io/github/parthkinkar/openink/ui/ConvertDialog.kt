package io.github.parthkinkar.openink.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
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
    val c = Oi.colors
    OiDialog(onDismiss = onDismiss, width = 480.dp, gap = 14.dp) {
        when {
            !settings.handwritingOn -> {
                DlgTitle("Handwriting recognition is off", size = 20f)
                DlgText(AI_CONSENT, size = 14f)
                DlgActions {
                    DlgButton("Cancel", onDismiss, DlgKind.Secondary)
                    DlgButton("Turn on", { app.ai.setHandwriting(true) }, DlgKind.Primary)
                }
            }
            state.handwriting == ModelState.FAILED || failure != null -> {
                DlgTitle("Convert to text", size = 20f)
                DlgError(
                    if (state.handwriting == ModelState.FAILED) "Couldn't download the language model. Check the connection, then try again."
                    else "Couldn't read this writing: $failure",
                )
                DlgActions {
                    DlgButton("Cancel", onDismiss, DlgKind.Secondary)
                    if (state.handwriting == ModelState.FAILED) DlgButton("Try again", app.ai::retry, DlgKind.Primary)
                }
            }
            result == null -> {
                DlgTitle("Convert to text", size = 20f)
                DlgProgress(if (ready) "Reading your writing…" else "Downloading the language model…")
                DlgActions { DlgButton("Cancel", onDismiss, DlgKind.Secondary) }
            }
            result.isEmpty() -> {
                DlgTitle("Convert to text", size = 20f)
                DlgText("No writing was recognised in the selection.", size = 14f)
                DlgActions { DlgButton("Close", onDismiss, DlgKind.Secondary) }
            }
            else -> {
                DlgTitle("Convert to text", Sym.TextFields)
                DlgCaps("Check the text", c.primary)
                val interaction = remember { MutableInteractionSource() }
                val focused by interaction.collectIsFocusedAsState()
                val shape = RoundedCornerShape(14.dp)
                BasicTextField(
                    value = result,
                    onValueChange = { text = it },
                    textStyle = aiText(14.5f, lineHeight = 21f).copy(color = c.text),
                    cursorBrush = SolidColor(c.primary),
                    interactionSource = interaction,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp).clip(shape).background(c.field)
                        .border(if (focused) 1.5.dp else 1.dp, if (focused) c.primary else c.outline, shape)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                )
                DlgActions(start = { DlgButton("Cancel", onDismiss, DlgKind.Quiet, padding = PaddingValues(horizontal = 14.dp)) }) {
                    DlgButton(
                        "Copy",
                        {
                            context.getSystemService<ClipboardManager>()?.setPrimaryClip(ClipData.newPlainText("Text", result))
                            Toast.makeText(context, "Text copied", Toast.LENGTH_SHORT).show()
                            onDismiss()
                        },
                        DlgKind.Secondary, sym = Sym.ContentCopy, fontSize = 13.5f, iconSize = 17.dp,
                        padding = PaddingValues(start = 14.dp, end = 18.dp),
                    )
                    DlgButton("Replace with text box", { surface.replaceSelectedInk(result); onDismiss() }, DlgKind.Primary, fontSize = 13.5f, padding = PaddingValues(horizontal = 20.dp))
                }
            }
        }
    }
}
