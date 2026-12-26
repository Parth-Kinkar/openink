package io.github.parthkinkar.openink.ui

import android.app.Activity
import android.text.format.DateUtils
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.common.api.ApiException
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.sync.DriveApi
import io.github.parthkinkar.openink.sync.DriveAuthException
import io.github.parthkinkar.openink.sync.GoogleAuth
import io.github.parthkinkar.openink.sync.UploadEstimate
import io.github.parthkinkar.openink.settings.DrivePdfQuality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings → Google Drive (2.0 card). Off by default; connecting shows Google's own account picker and
 * permission sheet inside the app. Disconnecting keeps all notes, here and in Drive.
 */
@Composable
fun DriveSyncCard() {
    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    val status by app.sync.status.collectAsState()
    val scope = rememberCoroutineScope()
    var connecting by remember { mutableStateOf(false) }
    var confirmDisconnect by remember { mutableStateOf(false) }
    // Google handed out a token that no longer works: it was dropped, so connect once more.
    var retried by remember { mutableStateOf(false) }
    var retry by remember { mutableStateOf(false) }

    fun fail(e: Throwable) {
        connecting = false
        Log.w("OpeninkSync", "Connect failed", e)
        val message = when ((e as? ApiException)?.statusCode) {
            // DEVELOPER_ERROR: the app isn't registered (package name + SHA-1) in Google Cloud.
            10 -> "Google doesn't recognise this build of Openink yet (Google Cloud setup)."
            7 -> "No connection. Try again when you're online."
            else -> "Couldn't connect to Google Drive: ${e.message ?: e.javaClass.simpleName}"
        }
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    suspend fun finish(result: AuthorizationResult) {
        val token = result.accessToken ?: error("No access")
        val email = try {
            withContext(Dispatchers.IO) { DriveApi { token }.userEmail() }
        } catch (e: DriveAuthException) {
            if (retried) throw e
            retried = true
            GoogleAuth.clearToken(context, token)
            retry = true
            return
        }
        app.sync.connect(email)
        connecting = false
    }

    // Google's account picker / "allow Openink to use Drive" sheet.
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (res.resultCode != Activity.RESULT_OK) { connecting = false; return@rememberLauncherForActivityResult }
        scope.launch {
            try { finish(GoogleAuth.resultFromIntent(context, res.data)) } catch (e: Exception) { fail(e) }
        }
    }

    fun connect(email: String? = null) {
        connecting = true
        scope.launch {
            try {
                val result = GoogleAuth.authorize(context, email)
                val pending = result.pendingIntent
                if (result.hasResolution() && pending != null) {
                    consent.launch(IntentSenderRequest.Builder(pending.intentSender).build())
                } else {
                    finish(result)
                }
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    LaunchedEffect(retry) {
        if (retry) {
            retry = false
            connect()
        }
    }

    val c = Oi.colors

    if (!status.enabled) {
        // Off (and Connecting…, while Google's sheet is up): badge, explanation, Connect.
        SettingsGroup {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                DriveBadge(Sym.CloudOff, c.field, c.textMuted)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(if (connecting) "Off · Connecting…" else "Off", style = aiText(15f, FontWeight.SemiBold), color = c.text)
                    Text(
                        if (connecting) "Waiting for Google account sheet…"
                        else "Back up notebooks to your Google Drive with PDF copies. Optional: Openink works fully without it.",
                        style = aiText(12.5f, lineHeight = 17f), color = c.textMuted, maxLines = 2,
                    )
                }
                val pill = RoundedCornerShape(19.dp)
                Box(
                    Modifier.height(38.dp).clip(pill).background(c.primary)
                        .clickable(enabled = !connecting) { retried = false; connect() }.padding(horizontal = 18.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (connecting) CircularProgressIndicator(Modifier.size(16.dp), color = c.onPrimary, strokeWidth = 2.dp)
                    else Text("Connect", style = aiText(13.5f, FontWeight.SemiBold), color = c.onPrimary)
                }
            }
        }
        return
    }

    val settings by app.settings.state.collectAsState()
    val failed = status.needsReconnect || status.error != null
    SettingsGroup {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when {
                status.running -> DriveBadge(Sym.CloudSync, c.primarySoft, c.primary)
                failed -> DriveBadge(Sym.CloudOff, Color(0xFFE5484D).copy(alpha = 0.14f), c.danger)
                else -> DriveBadge(Sym.CloudDone, AiGreenBase.copy(alpha = 0.14f), aiGreen(), filled = true)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(status.account.orEmpty(), style = aiText(15f, FontWeight.SemiBold), color = c.text, maxLines = 1)
                val folder = "Notebooks and PDF copies are in the \"Openink\" folder in your Drive."
                when {
                    status.running -> Text(
                        if (status.totalBytes > 0) {
                            val percent = (status.doneBytes * 100 / status.totalBytes).toInt().coerceIn(0, 99)
                            "Syncing… $percent% · ${megabytes(status.doneBytes)} of ${megabytes(status.totalBytes)} MB"
                        } else "Syncing…",
                        style = aiText(12.5f, FontWeight.Medium), color = c.primary,
                    )
                    status.needsReconnect -> Text(
                        "Google Drive access expired. Tap Connect again to continue syncing.",
                        style = aiText(12.5f, FontWeight.Medium, 17f), color = c.danger,
                    )
                    status.error != null -> Text(status.error!!, style = aiText(12.5f, FontWeight.Medium, 17f), color = c.danger)
                    else -> Text(
                        (if (status.lastSync > 0) "Last synced " + relativeTime(status.lastSync).replaceFirstChar { it.lowercase() } else "Waiting to sync") + " · " + folder,
                        style = aiText(12.5f, lineHeight = 17f), color = c.textMuted, maxLines = 2,
                    )
                }
            }
        }
        SettingsInsetRule()
        SettingsSegmentedRow(
            title = "PDF copies",
            options = listOf("With page template", "Plain"),
            selected = if (settings.drivePdfTemplate) 0 else 1,
            fontSize = 13f,
            hint = "With template: paper colour and lines. Plain: ink and text on white pages. Changing redraws PDFs.",
        ) { i ->
            val template = i == 0
            if (settings.drivePdfTemplate == template) return@SettingsSegmentedRow
            app.settings.setDrivePdfTemplate(template)
            // Redraw every PDF copy once the choice is saved (the sync run reads it when it starts).
            scope.launch {
                app.settings.state.first { it.drivePdfTemplate == template }
                app.sync.requestSync(0)
            }
        }
        SettingsInsetRule()
        // About how much the whole library uploads at each level (measured in the background).
        var estimate by remember { mutableStateOf<UploadEstimate.Result?>(null) }
        LaunchedEffect(Unit) { estimate = withContext(Dispatchers.IO) { runCatching { UploadEstimate.compute(app) }.getOrNull() } }
        val levels = DrivePdfQuality.entries
        SettingsSegmentedRow(
            title = "Quality of imported PDF pages",
            options = levels.map { q -> estimate?.let { "${q.label} · ${megabytes(it.total(q))} MB" } ?: q.label },
            selected = levels.indexOf(settings.drivePdfQuality),
            fontSize = 13f,
            hint = (estimate?.let { "Includes notes & imported PDFs (${megabytes(it.baseBytes)} MB at every level). " }
                ?: "Working out the upload size… ") +
                "Full ${DrivePdfQuality.FULL.dpi} dpi, Smaller ${DrivePdfQuality.SMALLER.dpi} dpi, Smallest ${DrivePdfQuality.SMALLEST.dpi} dpi. Handwriting stays sharp.",
        ) { i ->
            val quality = levels[i]
            if (settings.drivePdfQuality == quality) return@SettingsSegmentedRow
            app.settings.setDrivePdfQuality(quality)
            // Redraw the PDF copies of imported PDFs once the choice is saved.
            scope.launch {
                app.settings.state.first { it.drivePdfQuality == quality }
                app.sync.requestSync(0)
            }
        }
        SettingsInsetRule()
        SettingsSwitchRow(
            "Sync recordings",
            "Audio recordings go to Drive too, about 30 MB an hour. Off: their sound stays on this tablet.",
            settings.driveRecordings,
            { on ->
                app.settings.setDriveRecordings(on)
                if (on) scope.launch {
                    app.settings.state.first { it.driveRecordings }
                    app.sync.requestSync(0)
                }
            },
        )
        SettingsInsetRule()
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (status.needsReconnect) {
                AiPill("Connect again", { retried = false; connect(status.account) }, AiPillKind.Primary, height = 36.dp, fontSize = 13.5f, enabled = !connecting)
            } else {
                // "Sync now" with its icon (FigCraft: 36 dp, padding 14 / 16, gap 8).
                val pill = RoundedCornerShape(18.dp)
                val enabled = !status.running
                Row(
                    Modifier.height(36.dp).clip(pill).background(c.field)
                        .then(if (enabled) Modifier.border(1.dp, c.outline, pill) else Modifier)
                        .clickable(enabled = enabled) { app.sync.requestSync(0) }
                        .padding(start = 14.dp, end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SymIcon(Sym.CloudSync, size = 18.dp, tint = if (enabled) c.primary else c.textFaint)
                    Text("Sync now", style = aiText(13.5f, FontWeight.SemiBold), color = if (enabled) c.text else c.textFaint)
                }
            }
            AiPill("Disconnect", { confirmDisconnect = true }, AiPillKind.DangerText, height = 36.dp, fontSize = 13.5f)
        }
    }

    if (confirmDisconnect) {
        AiConfirmDialog(
            "Stop syncing with Google Drive?",
            "Your notebooks stay on this tablet, and everything already in Drive stays there. Openink's access to your Drive is withdrawn. If you connect this account again, notes you deleted on this tablet in the meantime move to Drive's bin.",
            "Disconnect",
            onConfirm = {
                confirmDisconnect = false
                scope.launch { app.sync.disconnect() }
            },
            onDismiss = { confirmDisconnect = false },
        )
    }
}

/** The 40 dp icon square at the start of the Drive card. */
@Composable
private fun DriveBadge(sym: String, bg: Color, tint: Color, filled: Boolean = false) {
    Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(bg), contentAlignment = Alignment.Center) {
        SymIcon(sym, size = 20.dp, tint = tint, filled = filled)
    }
}

/** Bytes as megabytes for the sync progress: one decimal below 10 MB, whole numbers above. */
private fun megabytes(bytes: Long): String {
    val mb = bytes / 1_048_576.0
    return if (mb < 10) "%.1f".format(mb) else "%.0f".format(mb)
}
