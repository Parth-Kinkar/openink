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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember

/** Actions for selected text: copy, explain with AI, select all, highlight (not in view-only), share, search. */
@Composable
fun TextSelectionBar(surface: InkSurfaceView, canHighlight: Boolean, onSearch: (String) -> Unit, onExplain: () -> Unit, revision: Int = 0, onSend: (() -> Unit)? = null) {
    val context = LocalContext.current
    // Links in the selected text get an "Open link" button.
    val settings by (context.applicationContext as io.github.parthkinkar.openink.OpeninkApp).settings.state.collectAsState()
    val links = remember(revision, settings.ignoredLinks) {
        Links.without(surface.selectedText()?.let(Links::find).orEmpty(), settings.ignoredLinks)
    }
    ContextBar {
        ContextSymButton(Sym.ContentCopy, "Copy text") {
            val text = surface.selectedText() ?: return@ContextSymButton
            context.getSystemService<ClipboardManager>()?.setPrimaryClip(ClipData.newPlainText("Text", text))
            Toast.makeText(context, "Text copied", Toast.LENGTH_SHORT).show()
            surface.clearTextSelection()
        }
        if (onSend != null) ContextSymButton(Sym.MoveItem, "Send to notes", onClick = onSend)
        if (links.isNotEmpty()) LinkButton(links, onOpened = { surface.clearTextSelection() })
        ContextSymButton(Sym.AutoAwesome, "Explain with AI", onClick = onExplain)
        ContextSymButton(Sym.SelectAll, "Select all", onClick = surface::selectAllText)
        if (canHighlight) ContextSymButton(Sym.BorderColor, "Highlight") { surface.highlightSelectedText(HIGHLIGHT_ARGB) }
        ContextSymButton(Sym.Share, "Share text") {
            val text = surface.selectedText() ?: return@ContextSymButton
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
            context.startActivity(Intent.createChooser(send, "Share text"))
        }
        ContextSymButton(Sym.Search, "Search notes for this") {
            val text = surface.selectedText() ?: return@ContextSymButton
            surface.clearTextSelection()
            // Search finds text within one line.
            onSearch(text.substringBefore('\n').trim().trimEnd('.', ',', ':', ';').take(60))
        }
    }
}

private const val HIGHLIGHT_ARGB = 0xFFF59F00.toInt()
