package io.github.parthkinkar.openink.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.settings.AppSettings
import io.github.parthkinkar.openink.settings.SettingsRepository

private const val KOFI_URL = "https://ko-fi.com/whydoiexist_20"

private fun openKofi(context: Context) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(KOFI_URL))) }
        .onFailure { Toast.makeText(context, "No browser found", Toast.LENGTH_SHORT).show() }
}

/** Settings → About → Support Openink: opens the Ko-fi page in the browser. */
@Composable
internal fun SupportCard(highlighted: Boolean) {
    val context = LocalContext.current
    SettingsGroup {
        SettingsValueChevronRow(
            title = "Support Openink on Ko-fi",
            hint = "Openink is free. If it helps you, you can buy me a coffee (opens your browser)",
            highlighted = highlighted,
            onClick = { openKofi(context) },
        )
    }
}

/**
 * The Ko-fi pop-up: once ever, the first time the library is open after an update ([quiet] = nothing
 * else is open over it). A first install doesn't show it; Android tells the two apart by the
 * install and update times.
 */
@Composable
fun SupportOnce(settings: AppSettings, repo: SettingsRepository, quiet: Boolean) {
    val context = LocalContext.current
    val updated = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).let { it.lastUpdateTime > it.firstInstallTime } }.getOrDefault(false)
    }
    // Saved, so turning the tablet doesn't close it.
    var open by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(quiet, settings.supportShown) {
        if (quiet && updated && !settings.supportShown) {
            open = true
            repo.setSupportShown()
        }
    }
    if (open) SupportDialog(onOpen = { open = false; openKofi(context) }, onDismiss = { open = false })
}

@Composable
private fun SupportDialog(onOpen: () -> Unit, onDismiss: () -> Unit) {
    OiDialog(onDismiss = onDismiss, gap = 14.dp) {
        DlgTitle("Enjoying Openink?", sym = Sym.Coffee)
        Text(
            "Openink is free, without ads or subscriptions. If it helps you, you can support my work with a coffee on Ko-fi.",
            style = aiText(14f, lineHeight = 20f), color = Oi.colors.textMuted,
        )
        Text("You'll see this only once. The link stays in Settings › About.", style = aiText(12.5f, lineHeight = 17f), color = Oi.colors.textFaint)
        DlgActions {
            DlgButton("Not now", onDismiss, DlgKind.Quiet)
            DlgButton("Open Ko-fi", onOpen, DlgKind.Primary, sym = Sym.Coffee)
        }
    }
}
