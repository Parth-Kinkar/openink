package io.github.parthkinkar.openink.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BorderColor
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import io.github.parthkinkar.openink.canvas.InkSurfaceView
import io.github.parthkinkar.openink.ai.Links
import androidx.compose.runtime.remember

/** Actions for selected text: copy, explain with AI, select all, highlight (not in view-only), share, search. */
@Composable
fun TextSelectionBar(surface: InkSurfaceView, canHighlight: Boolean, onSearch: (String) -> Unit, onExplain: () -> Unit, revision: Int = 0) {
    val context = LocalContext.current
    // Links in the selected text get an "Open link" button.
    val links = remember(revision) { surface.selectedText()?.let(Links::find).orEmpty() }
    Surface(shape = RoundedCornerShape(22.dp), tonalElevation = 3.dp, shadowElevation = 8.dp) {
        Row(Modifier.padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            BarButton(onClick = {
                val text = surface.selectedText() ?: return@BarButton
                context.getSystemService<ClipboardManager>()?.setPrimaryClip(ClipData.newPlainText("Text", text))
                Toast.makeText(context, "Text copied", Toast.LENGTH_SHORT).show()
                surface.clearTextSelection()
            }) { Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy text") }
            if (links.isNotEmpty()) LinkButton(links, onOpened = { surface.clearTextSelection() })
            BarButton(onClick = onExplain) { Icon(Icons.Outlined.AutoAwesome, contentDescription = "Explain with AI") }
            BarButton(onClick = surface::selectAllText) { Icon(Icons.Outlined.SelectAll, contentDescription = "Select all") }
            if (canHighlight) {
                BarButton(onClick = { surface.highlightSelectedText(HIGHLIGHT_ARGB) }) {
                    Icon(Icons.Outlined.BorderColor, contentDescription = "Highlight")
                }
            }
            BarButton(onClick = {
                val text = surface.selectedText() ?: return@BarButton
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                context.startActivity(Intent.createChooser(send, "Share text"))
            }) { Icon(Icons.Outlined.Share, contentDescription = "Share text") }
            BarButton(onClick = {
                val text = surface.selectedText() ?: return@BarButton
                surface.clearTextSelection()
                // Search finds text within one line.
                onSearch(text.substringBefore('\n').trim().trimEnd('.', ',', ':', ';').take(60))
            }) { Icon(Icons.Outlined.Search, contentDescription = "Search notes for this") }
        }
    }
}

private const val HIGHLIGHT_ARGB = 0xFFF59F00.toInt()
