package io.github.parthkinkar.openink.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.ai.models.formatBytes
import io.github.parthkinkar.openink.storage.StorageScanner
import io.github.parthkinkar.openink.storage.StorageUsage
import io.github.parthkinkar.openink.update.UpdateStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Settings → Storage & privacy: sizes from [StorageScanner] (scanned when Settings opens) and Clear cache. */
class SettingsStorageWiring(val ui: SettingsStorageUi, val clearCache: () -> Unit)

@Composable
fun rememberSettingsStorage(): SettingsStorageWiring {
    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    val scope = rememberCoroutineScope()
    var usage by remember { mutableStateOf<StorageUsage?>(null) }
    var clearing by remember { mutableStateOf(false) }
    var freed by remember { mutableStateOf<Long?>(null) }
    var scans by remember { mutableIntStateOf(0) }
    LaunchedEffect(scans) { usage = withContext(Dispatchers.IO) { StorageScanner.scan(context) } }

    val c = Oi.colors
    val u = usage
    val ui = if (u == null) {
        SettingsStorageUi(totalLabel = "Working out the space used…", freeLabel = "", cacheLabel = "", cacheEmpty = true)
    } else {
        fun seg(id: String, label: String, hint: String?, size: Long, color: Color, target: SettingsCategory? = null, sounds: Boolean = false, cache: Boolean = false) =
            StorageSegmentUi(id, label, hint, size, formatBytes(size), color, targetCategory = target, isFocusSounds = sounds, isCache = cache)
        SettingsStorageUi(
            totalLabel = "${formatBytes(u.total)} used on this tablet",
            freeLabel = "${formatBytes(u.free)} free",
            cacheLabel = formatBytes(u.cache),
            cacheEmpty = u.cache < 1_000,
            clearingCache = clearing,
            cacheClearedNote = freed?.let { "Cache cleared: ${formatBytes(it)} freed" },
            segments = listOf(
                seg("notebooks", "Notebooks", "Ink, pages, thumbnails", u.notebooks, OiAccent.Star),
                seg("pdfs", "Imported PDFs and pictures", null, u.pdfsAndPictures, AiGreenBase),
                seg("ai", "AI models", "Manage or delete in AI", u.aiModels, c.primary, target = SettingsCategory.AI),
                seg("hw", "Handwriting models and search", "Manage in Handwriting & search", u.handwriting, Color(0xFFA78BFA), target = SettingsCategory.HANDWRITING),
                seg("sounds", "Focus sounds", "Delete them in the timer's sound library", u.focusSounds, Color(0xFFF59E42)),
                seg("cache", "Cache", "Shared copies and update downloads", u.cache, c.textMuted, cache = true),
                seg("other", "Other app data", "Settings, clipboard history, sync files", u.other, c.outline),
            ),
        )
    }
    return SettingsStorageWiring(ui) {
        if (clearing) return@SettingsStorageWiring
        clearing = true
        scope.launch {
            val before = usage?.cache ?: 0L
            val keepUpdates = app.updates.status.value.let { it is UpdateStatus.Downloading || it is UpdateStatus.Ready }
            val after = withContext(Dispatchers.IO) {
                StorageScanner.clearCache(context, keepUpdates)
                StorageScanner.scan(context)
            }
            usage = after
            freed = (before - after.cache).coerceAtLeast(0L)
            clearing = false
        }
    }
}

/** The privacy policy on the project's website, in the browser. */
fun openPrivacyPolicy(context: android.content.Context) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://parth-kinkar.github.io/openink/privacy.html")))
    }.onFailure { Toast.makeText(context, "No browser to open the privacy policy", Toast.LENGTH_LONG).show() }
}
