package io.github.parthkinkar.openink.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import io.github.parthkinkar.openink.ai.Link

/** "Open link" on the text bar: one link → its dialog; several → pick one first. */
@Composable
internal fun LinkButton(links: List<Link>, onOpened: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf<String?>(null) }
    Box {
        // The dot says the selection holds a link.
        ContextSymButton(Sym.Link, if (links.size == 1) "Open link" else "Open a link", selected = menu, badge = true) {
            if (links.size == 1) chosen = links.first().uri else menu = true
        }
        OiMenu(expanded = menu, onDismiss = { menu = false }, width = 260.dp) {
            OiMenuLabel("Links")
            links.forEach { l ->
                OiMenuItem(l.label, if (l.uri.startsWith("mailto:")) Sym.Mail else Sym.Link, onClick = { menu = false; chosen = l.uri })
            }
        }
    }
    chosen?.let { uri -> LinkDialog(uri, onDismiss = { chosen = null }, onOpened = { chosen = null; onOpened() }) }
}

/**
 * Shows where a link goes before opening it (handwriting and scans can be misread): Open (the
 * browser or mail app), Copy, Cancel, or "Not a link" (this address is never offered again).
 */
@Composable
fun LinkDialog(uri: String, onDismiss: () -> Unit, onOpened: () -> Unit = {}) {
    val context = LocalContext.current
    val mail = uri.startsWith("mailto:", ignoreCase = true)
    val c = Oi.colors
    val shown = if (mail) uri.substringAfter(':') else uri
    OiDialog(onDismiss = onDismiss, width = 500.dp, gap = 14.dp) {
        DlgTitle(if (mail) "Write an email?" else "Open link?", if (mail) Sym.Mail else Sym.Link)
        val shape = RoundedCornerShape(14.dp)
        Box(Modifier.fillMaxWidth().clip(shape).background(c.field).border(1.dp, c.outline, shape).padding(horizontal = 14.dp, vertical = 12.dp)) {
            SelectionContainer { Text(shown, style = aiText(14f, lineHeight = 20f), color = c.text) }
        }
        DlgActions(start = {
            DlgButton("Cancel", onDismiss, DlgKind.Quiet, padding = PaddingValues(horizontal = 14.dp))
            // For text that only looks like an address (handwriting read as "notes.me").
            DlgButton(
                "Not a link",
                {
                    (context.applicationContext as io.github.parthkinkar.openink.OpeninkApp).settings.ignoreLink(io.github.parthkinkar.openink.ai.Links.key(uri))
                    Toast.makeText(context, "Openink won't treat this as a link. Undo in Settings > Notebooks", Toast.LENGTH_LONG).show()
                    onDismiss()
                },
                DlgKind.Quiet, padding = PaddingValues(horizontal = 14.dp),
            )
        }) {
            DlgButton(
                "Copy",
                {
                    context.getSystemService<ClipboardManager>()?.setPrimaryClip(ClipData.newPlainText("Link", shown))
                    Toast.makeText(context, "Link copied", Toast.LENGTH_SHORT).show()
                    onDismiss()
                },
                DlgKind.Secondary, sym = Sym.ContentCopy, iconSize = 17.dp, padding = PaddingValues(start = 14.dp, end = 18.dp),
            )
            DlgButton(
                if (mail) "Write" else "Open",
                {
                    try {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        onOpened()
                    } catch (e: ActivityNotFoundException) {
                        Toast.makeText(context, if (mail) "No email app found" else "No app can open this link", Toast.LENGTH_SHORT).show()
                        onDismiss()
                    }
                },
                DlgKind.Primary, sym = if (mail) Sym.Mail else Sym.ArrowForward, iconSize = 17.dp,
            )
        }
    }
}
