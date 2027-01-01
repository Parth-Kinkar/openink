package io.github.parthkinkar.openink.ui

import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import android.text.format.DateUtils
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import io.github.parthkinkar.openink.canvas.InkClipboard
import io.github.parthkinkar.openink.storage.ClipEntry
import io.github.parthkinkar.openink.storage.ClipboardHistory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/** What a long press would paste: the newest of Openink's own clipboard and Android's. */
sealed class PasteSource(val label: String) {
    /** Openink ink/objects: the current copy, or the newest clipboard-panel entry after a restart. */
    class Ink(val entry: ClipEntry?) : PasteSource("Paste")
    /** A picture on Android's clipboard (copied in a browser, the gallery, a screenshot…). */
    object Picture : PasteSource("Paste picture")
    /** Plain text on Android's clipboard: pasted as a text box. */
    object Text : PasteSource("Paste text")
}

/**
 * The newest pasteable thing, or null. Only the clipboard's description is read here (no
 * "app pasted from your clipboard" notice); its content is read when the user taps Paste.
 */
fun findPasteSource(context: Context, history: List<ClipEntry>): PasteSource? {
    val newestEntry = history.firstOrNull()
    val inkTime = when {
        !InkClipboard.isEmpty() -> InkClipboard.copiedAt
        newestEntry != null -> newestEntry.time
        else -> -1L
    }
    val cm = context.getSystemService(ClipboardManager::class.java)
    val desc = runCatching { if (cm.hasPrimaryClip()) cm.primaryClipDescription else null }.getOrNull()
    var android: PasteSource? = null
    var androidTime = -1L
    if (desc != null) {
        android = when {
            (0 until desc.mimeTypeCount).any { desc.getMimeType(it).startsWith("image/") } -> PasteSource.Picture
            desc.hasMimeType("text/*") -> PasteSource.Text
            else -> null
        }
        // Android gives the copy time as time since boot (or wall-clock on some builds): compare in wall-clock time.
        val ts = desc.timestamp
        androidTime = when {
            ts <= 0L -> 0L
            ts > 1_000_000_000_000L -> ts
            else -> System.currentTimeMillis() - SystemClock.elapsedRealtime() + ts
        }
    }
    return when {
        android != null && androidTime > inkTime -> android
        inkTime >= 0 -> PasteSource.Ink(if (InkClipboard.isEmpty() || (newestEntry != null && newestEntry.time >= InkClipboard.copiedAt - 5000)) newestEntry else null)
        else -> android
    }
}

/** The bubble shown where a finger was held on empty paper: what will be pasted, tap to paste. */
@Composable
fun PasteBubble(screenX: Float, screenY: Float, source: PasteSource, thumb: File?, onPaste: () -> Unit, onDismiss: () -> Unit) {
    val density = LocalDensity.current
    val offset = with(density) { IntOffset((screenX - 70.dp.toPx()).roundToInt().coerceAtLeast(8), (screenY - 96.dp.toPx()).roundToInt().coerceAtLeast(8)) }
    Popup(offset = offset, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        val c = Oi.colors
        // Room around the bubble so its shadow isn't clipped by the popup window.
        Box(Modifier.padding(16.dp)) {
            FloatingSurface(24.dp, Modifier.clickable(onClick = onPaste)) {
                Row(Modifier.padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val bitmap = thumb?.let { rememberThumb(it) }
                    Box(
                        Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(elementPaper()).border(1.dp, c.outline, RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (bitmap != null) CopyPicture(bitmap, null, Modifier.padding(4.dp).size(36.dp))
                        else SymIcon(Sym.ContentPaste, size = 20.dp, tint = if (LocalDarkUi.current) c.textMuted else Color(0xFF6C6F7C))
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        when (source) {
                            is PasteSource.Ink -> source.entry?.let { "Paste ${it.label.lowercase()}" } ?: "Paste"
                            else -> source.label
                        },
                        style = OiType.Label.copy(fontSize = 13.5.sp), color = c.text,
                    )
                }
            }
        }
    }
}

@Composable
private fun rememberThumb(file: File): Bitmap? {
    val bitmap by produceState<Bitmap?>(null, file) { value = withContext(Dispatchers.IO) { ClipboardHistory.loadThumb(file) } }
    return bitmap
}

/** A copy's picture: as it is on white, and on a dark tile so that it can be seen, like the library's. */
@Composable
private fun CopyPicture(bitmap: Bitmap, name: String?, modifier: Modifier) {
    if (LocalDarkUi.current) ElementPicture(bitmap, name.orEmpty(), modifier)
    else Image(bitmap.asImageBitmap(), name, contentScale = ContentScale.Fit, modifier = modifier)
}

/** One copy in the clipboard card: its picture, name and age; ✕ removes it. */
@Composable
internal fun ClipTile(entry: ClipEntry, thumb: File, modifier: Modifier, onPaste: () -> Unit, onDelete: () -> Unit) {
    val c = Oi.colors
    val shape = RoundedCornerShape(14.dp)
    Column(modifier.clip(shape).border(1.dp, c.outline, shape).background(c.field).clickable(onClick = onPaste)) {
        Box(Modifier.fillMaxWidth().height(84.dp).background(elementPaper()), contentAlignment = Alignment.Center) {
            rememberThumb(thumb)?.let {
                CopyPicture(it, entry.label, Modifier.padding(8.dp).fillMaxWidth().height(68.dp))
            }
            Box(
                Modifier.align(Alignment.TopEnd).padding(5.dp).size(22.dp).clip(CircleShape)
                    .background(Color(0x99000000)).clickable(onClick = onDelete),
                contentAlignment = Alignment.Center,
            ) { SymIcon(Sym.Close, size = 15.dp, tint = Color.White, contentDescription = "Remove from clipboard") }
        }
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(entry.label, style = OiType.CardTitle.copy(fontSize = 13.sp), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val now = System.currentTimeMillis()
            Text(
                if (now - entry.time < DateUtils.MINUTE_IN_MILLIS) "Just now"
                else DateUtils.getRelativeTimeSpanString(entry.time, now, DateUtils.MINUTE_IN_MILLIS).toString(),
                style = OiType.Meta.copy(fontSize = 11.5.sp), color = c.textMuted,
            )
        }
    }
}
