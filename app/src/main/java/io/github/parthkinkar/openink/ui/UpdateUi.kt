package io.github.parthkinkar.openink.ui

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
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
import io.github.parthkinkar.openink.help.Feedback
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
fun SettingsGearIcon(waiting: Boolean = rememberUpdateWaiting()) {
    Box {
        SymIcon(Sym.Settings, size = 20.dp, tint = Oi.colors.textMuted, contentDescription = if (waiting) "Settings, update available" else "Settings")
        if (waiting) {
            Box(Modifier.align(Alignment.TopEnd).offset(x = 2.dp, y = (-2).dp).size(8.dp).background(Oi.colors.primary, CircleShape).border(1.5.dp, Oi.colors.card, CircleShape))
        }
    }
}

/**
 * Settings → About (2.0 card): version and licence, check for a new version, read what changed,
 * download and install it, and the daily check switch.
 */
@Composable
fun AboutCard(settings: AppSettings, repo: SettingsRepository) {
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

    val c = Oi.colors
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
    SettingsGroup {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Openink $version", style = aiText(15f, FontWeight.SemiBold), color = c.text, modifier = Modifier.weight(1f))
                Box(Modifier.height(24.dp).clip(RoundedCornerShape(12.dp)).background(c.field).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
                    Text("GPL-3.0 · Open source", style = aiText(12f, FontWeight.Medium), color = c.textMuted)
                }
            }
            Text(
                "Free and open source (GPL-3.0). Your notes stay on this tablet, and in Google Drive only if you connect it.",
                style = aiText(12.5f, lineHeight = 17f), color = c.textMuted, maxLines = 2,
            )
            val waiting = release != null && release.version != settings.skippedUpdate
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val busy = status is UpdateStatus.Checking || status is UpdateStatus.Downloading
                AiPill("Check for updates", { updates.check() }, AiPillKind.Secondary, height = 36.dp, fontSize = 13.5f, enabled = !busy)
                when {
                    status is UpdateStatus.Checking -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(Modifier.size(16.dp), color = c.primary, strokeWidth = 2.dp)
                        Text("Checking GitHub…", style = aiText(12.5f), color = c.textMuted)
                    }
                    waiting -> Box(
                        Modifier.height(26.dp).clip(RoundedCornerShape(13.dp)).background(c.primarySoft).padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) { Text("Version ${release.version} available", style = aiText(12f, FontWeight.SemiBold), color = c.onPrimarySoft) }
                    status is UpdateStatus.UpToDate -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SymIcon(Sym.CheckCircle, size = 17.dp, tint = aiGreen(), filled = true)
                        Text("You have the latest version.", style = aiText(12.5f, FontWeight.Medium), color = c.textMuted)
                    }
                }
            }
            (status as? UpdateStatus.Failed)?.let {
                Text(it.message, style = aiText(12.5f, FontWeight.Medium, 17f), color = c.danger)
            }

            if (release != null) {
                val box = RoundedCornerShape(14.dp)
                Column(
                    Modifier.fillMaxWidth().clip(box).background(c.bg).border(1.dp, c.outline, box).padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val s = status
                    Text(
                        if (s is UpdateStatus.Ready) "Version ${release.version} ready to install" else "Version ${release.version} is available",
                        style = aiText(14f, FontWeight.SemiBold), color = c.text,
                    )
                    if (release.notes.isNotEmpty() && s !is UpdateStatus.Downloading) {
                        Text(release.notes, style = aiText(12.5f, lineHeight = 17f), color = c.textMuted)
                    }
                    if (s is UpdateStatus.Downloading) {
                        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(2.5.dp)).background(c.field)) {
                                Box(Modifier.fillMaxWidth(s.fraction.coerceIn(0f, 1f)).height(5.dp).clip(RoundedCornerShape(2.5.dp)).background(c.primary))
                            }
                            Text("Downloading… ${(s.fraction * 100).toInt()}%", style = aiText(12f), color = c.textMuted)
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (s is UpdateStatus.Ready) {
                                AiPill("Install", { install(s.apk) }, AiPillKind.Primary, height = 36.dp, fontSize = 13f)
                            } else {
                                val mb = if (release.size > 0) " (%.0f MB)".format(release.size / 1_048_576f) else ""
                                AiPill("Update$mb", { update(release) }, AiPillKind.Primary, height = 36.dp, fontSize = 13f)
                            }
                            if (release.version == settings.skippedUpdate) {
                                AiPill("Remind me again", { repo.setSkippedUpdate(null) }, AiPillKind.Link, height = 36.dp, fontSize = 13f)
                            } else {
                                AiPill("Skip this version", { repo.setSkippedUpdate(release.version) }, AiPillKind.Quiet, height = 36.dp, fontSize = 13f)
                            }
                        }
                    }
                    Text("Installs over this version: your notes are kept. Android asks you to confirm.", style = aiText(11.5f), color = c.textFaint)
                }
            }
        }
        SettingsInsetRule()
        SettingsSwitchRow(
            title = "Check automatically",
            hint = "Ask GitHub once a day when Openink opens. A dot on Settings tells you when one is out.",
            checked = settings.autoUpdateCheck,
            onChange = { repo.setAutoUpdateCheck(it); if (it) updates.check() },
        )
    }
}

/** Settings → About: what each version changed (offline, from the app itself) and where to report things. */
@Composable
internal fun NewsCard(highlightedId: String?) {
    var open by remember { mutableStateOf(false) }
    var finding by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<Feedback.Kind?>(null) }
    SettingsGroup {
        SettingsValueChevronRow(
            title = "What's new",
            hint = "What changed in each version",
            highlighted = highlightedId == "about_news",
            onClick = { open = true },
        )
        SettingsInsetRule()
        SettingsValueChevronRow(
            title = "Find a feature",
            hint = "Everything Openink can do, and where it is",
            highlighted = highlightedId == "about_news_features",
            onClick = { finding = true },
        )
        SettingsInsetRule()
        SettingsValueChevronRow(
            title = "Report a bug",
            hint = "Something doesn't work (a short form or GitHub, in your browser)",
            highlighted = highlightedId == "about_news_feedback",
            onClick = { feedback = Feedback.Kind.BUG },
        )
        SettingsInsetRule()
        SettingsValueChevronRow(
            title = "Suggest a feature",
            hint = "Something you miss (a short form or GitHub, in your browser)",
            highlighted = highlightedId == "about_news_suggest",
            onClick = { feedback = Feedback.Kind.FEATURE },
        )
    }
    if (open) WhatsNewDialog { open = false }
    if (finding) FeaturesDialog { finding = false }
    feedback?.let { FeedbackDialog(it) { feedback = null } }
}

@Composable
private fun WhatsNewDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val c = Oi.colors
    val entries = remember {
        runCatching { io.github.parthkinkar.openink.update.Changelog.parse(context.assets.open("changelog.txt").bufferedReader().use { it.readText() }) }
            .getOrDefault(emptyList())
    }
    OiDialog(onDismiss = onDismiss, width = 560.dp, gap = 14.dp) {
        DlgTitle("What's new")
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            entries.forEach { e ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Version ${e.version}", style = aiText(15f, FontWeight.SemiBold), color = c.text)
                    e.changes.forEach { change ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("•", style = aiText(13.5f, lineHeight = 19f), color = c.textFaint)
                            Text(change, style = aiText(13.5f, lineHeight = 19f), color = c.textMuted, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        DlgActions { DlgButton("Close", onDismiss, DlgKind.Primary) }
    }
}
