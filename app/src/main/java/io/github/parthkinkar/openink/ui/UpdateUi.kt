package io.github.parthkinkar.openink.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.settings.AppSettings
import io.github.parthkinkar.openink.settings.SettingsRepository
import io.github.parthkinkar.openink.update.Release
import io.github.parthkinkar.openink.update.UpdateStatus
import java.io.File

/** True while a newer version is waiting (unless it was skipped): Settings shows a dot. */
@Composable
fun rememberUpdateWaiting(): Boolean {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val settings by app.settings.state.collectAsState()
    val release = app.updates.available(settings.foundUpdate)
    return release != null && release.version != settings.skippedUpdate
}

/** The Settings gear, with a `primary` dot while a newer version is waiting. */
@Composable
fun SettingsGearIcon() {
    val waiting = rememberUpdateWaiting()
    Box {
        SymIcon(Sym.Settings, size = 20.dp, tint = Oi.colors.textMuted, contentDescription = if (waiting) "Settings, update available" else "Settings")
        if (waiting) {
            Box(Modifier.align(Alignment.TopEnd).offset(x = 2.dp, y = (-2).dp).size(8.dp).background(Oi.colors.primary, CircleShape).border(1.5.dp, Oi.colors.card, CircleShape))
        }
    }
}

/** Settings → About: check for a new version, read what changed, download and install it. */
@Composable
fun UpdateSettings(settings: AppSettings, repo: SettingsRepository) {
    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    val updates = app.updates
    val status by updates.status.collectAsState()
    val release = updates.available(settings.foundUpdate)
    // Set when the user asked to update, so the installer opens as soon as the download is done.
    var installWhenReady by remember { mutableStateOf(false) }

    fun open(intent: Intent) {
        runCatching { context.startActivity(intent) }
            .onFailure { Toast.makeText(context, "Android couldn't open that screen", Toast.LENGTH_LONG).show() }
    }

    fun update(r: Release) {
        if (!updates.canInstall()) {
            Toast.makeText(context, "Allow Openink to install apps, then come back and tap Update again", Toast.LENGTH_LONG).show()
            open(updates.permissionIntent())
        } else {
            installWhenReady = true
            updates.download(r)
        }
    }

    fun install(apk: File) = if (updates.canInstall()) open(updates.installIntent(apk)) else open(updates.permissionIntent())

    LaunchedEffect(status) {
        val s = status
        if (s is UpdateStatus.Ready && installWhenReady) {
            installWhenReady = false
            install(s.apk)
        }
    }

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        FilledTonalButton(
            onClick = { updates.check() },
            enabled = status !is UpdateStatus.Checking && status !is UpdateStatus.Downloading,
        ) { Text("Check for updates") }
        when (val s = status) {
            UpdateStatus.Checking -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            UpdateStatus.UpToDate -> Text("You have the latest version.", style = MaterialTheme.typography.bodyMedium)
            is UpdateStatus.Failed -> Text(s.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
            else -> {}
        }
    }

    if (release != null) {
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Version ${release.version} is available", style = MaterialTheme.typography.titleMedium)
                if (release.notes.isNotEmpty()) Text(release.notes, style = MaterialTheme.typography.bodySmall)
                when (val s = status) {
                    is UpdateStatus.Downloading -> {
                        Text("Downloading… ${(s.fraction * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium)
                        LinearProgressIndicator(progress = { s.fraction }, modifier = Modifier.fillMaxWidth())
                    }
                    else -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (s is UpdateStatus.Ready) {
                            Button(onClick = { install(s.apk) }) { Text("Install") }
                        } else {
                            val mb = if (release.size > 0) " (%.0f MB)".format(release.size / 1_048_576f) else ""
                            Button(onClick = { update(release) }) { Text("Update$mb") }
                        }
                        if (release.version == settings.skippedUpdate) {
                            TextButton(onClick = { repo.setSkippedUpdate(null) }) { Text("Remind me again") }
                        } else {
                            TextButton(onClick = { repo.setSkippedUpdate(release.version) }) { Text("Skip this version") }
                        }
                    }
                }
                Text(
                    "Installs over this version: your notes are kept. Android asks you to confirm.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Check automatically", style = MaterialTheme.typography.bodyLarge)
            Text(
                "Once a day when you open Openink, it asks GitHub for the latest version. A dot on the Settings button tells you when there is one.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = settings.autoUpdateCheck,
            onCheckedChange = { repo.setAutoUpdateCheck(it); if (it) updates.check() },
        )
    }
}
