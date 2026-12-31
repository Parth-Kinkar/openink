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
import java.time.LocalDate
import java.time.Month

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

/** The New Year message is shown in January 2027 only: a later update shouldn't bring it. */
internal fun isNewYearTime(today: LocalDate) = today.year == 2027 && today.month == Month.JANUARY

private enum class OncePopup { NEW_YEAR, SUPPORT }

/**
 * Pop-ups shown once ever, the first time the library is open after an update ([quiet] = nothing
 * else is open over it): the New Year message, else the Ko-fi one. Never both. A first install shows
 * neither; Android tells the two apart by the install and update times.
 */
@Composable
fun SupportOnce(settings: AppSettings, repo: SettingsRepository, quiet: Boolean) {
    val context = LocalContext.current
    val updated = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).let { it.lastUpdateTime > it.firstInstallTime } }.getOrDefault(false)
    }
    // Saved, so turning the tablet doesn't close it.
    var open by rememberSaveable { mutableStateOf<OncePopup?>(null) }
    LaunchedEffect(quiet, settings.supportShown, settings.newYearShown) {
        if (!quiet || !updated || open != null) return@LaunchedEffect
        if (!settings.newYearShown && isNewYearTime(LocalDate.now())) {
            open = OncePopup.NEW_YEAR
            repo.setNewYearShown()
        } else if (!settings.supportShown) {
            open = OncePopup.SUPPORT
            repo.setSupportShown()
        }
    }
    val close = { open = null }
    val kofi = { open = null; openKofi(context) }
    when (open) {
        OncePopup.NEW_YEAR -> NewYearDialog(onOpen = kofi, onDismiss = close)
        OncePopup.SUPPORT -> SupportDialog(onOpen = kofi, onDismiss = close)
        null -> {}
    }
}

@Composable
private fun NewYearDialog(onOpen: () -> Unit, onDismiss: () -> Unit) {
    OiDialog(onDismiss = onDismiss, gap = 14.dp) {
        DlgTitle("Happy New Year!", sym = Sym.AutoAwesome)
        Text(
            "Thank you for using Openink, and thank you to everyone who sent ideas, reported bugs or wrote code for it. " +
                "I wish you a happy and healthy 2027, with plenty of good notes.\n\nParth",
            style = aiText(14f, lineHeight = 20f), color = Oi.colors.text,
        )
        Text(
            "Openink is free, without ads or subscriptions. If it helps you, you can support my work with a coffee on Ko-fi.",
            style = aiText(14f, lineHeight = 20f), color = Oi.colors.textMuted,
        )
        Text("You'll see this only once. The link stays in Settings › About.", style = aiText(12.5f, lineHeight = 17f), color = Oi.colors.textFaint)
        DlgActions {
            DlgButton("Close", onDismiss, DlgKind.Quiet)
            DlgButton("Open Ko-fi", onOpen, DlgKind.Primary, sym = Sym.Coffee)
        }
    }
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
