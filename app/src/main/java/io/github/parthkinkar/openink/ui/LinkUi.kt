package io.github.parthkinkar.openink.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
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
 * browser or mail app), Copy, Cancel.
 */
@Composable
fun LinkDialog(uri: String, onDismiss: () -> Unit, onOpened: () -> Unit = {}) {
    val context = LocalContext.current
    val mail = uri.startsWith("mailto:", ignoreCase = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Link, null) },
        title = { Text(if (mail) "Write an email?" else "Open link?") },
        text = { SelectionContainer { Text(if (mail) uri.substringAfter(':') else uri, style = MaterialTheme.typography.bodyLarge) } },
        confirmButton = {
            TextButton(onClick = {
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    onOpened()
                } catch (e: ActivityNotFoundException) {
                    Toast.makeText(context, if (mail) "No email app found" else "No app can open this link", Toast.LENGTH_SHORT).show()
                    onDismiss()
                }
            }) { Text(if (mail) "Write" else "Open") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    context.getSystemService<ClipboardManager>()?.setPrimaryClip(ClipData.newPlainText("Link", if (mail) uri.substringAfter(':') else uri))
                    Toast.makeText(context, "Link copied", Toast.LENGTH_SHORT).show()
                    onDismiss()
                }) { Text("Copy") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}
