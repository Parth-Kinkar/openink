package io.github.parthkinkar.openink.ui

import android.app.Activity
import android.text.format.DateUtils
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings → Google Drive. Off by default; connecting shows Google's own account picker and
 * permission sheet inside the app. Disconnecting keeps all notes, here and in Drive.
 */
@Composable
fun DriveSyncSettings() {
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

    if (!status.enabled) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.CloudOff, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text("Off", style = MaterialTheme.typography.bodyLarge)
                SettingsHint("Back up every notebook to your own Google Drive, with a PDF copy you can open anywhere. Optional: Openink works fully without it.")
            }
            Button(onClick = { retried = false; connect() }, enabled = !connecting) {
                if (connecting) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text("Connect")
            }
        }
        return
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            if (status.running) Icons.Outlined.CloudSync else Icons.Outlined.CloudDone, null,
            tint = if (status.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        )
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(status.account.orEmpty(), style = MaterialTheme.typography.bodyLarge)
            val line = when {
                status.running -> "Syncing…"
                status.error != null -> status.error!!
                status.lastSync > 0 -> "Last synced " + DateUtils.getRelativeTimeSpanString(status.lastSync, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
                else -> "Waiting to sync"
            }
            SettingsHint(line)
            SettingsHint("Notebooks and PDF copies are in the \"Openink\" folder in your Drive.")
        }
    }
    // PDF copies: with the page template or plain. Placeholder look until the Settings redesign.
    val settings by app.settings.state.collectAsState()
    Text("PDF copies", style = MaterialTheme.typography.bodyLarge)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        listOf(true to "With page template", false to "Plain").forEachIndexed { i, (template, label) ->
            SegmentedButton(
                selected = settings.drivePdfTemplate == template,
                onClick = {
                    if (settings.drivePdfTemplate == template) return@SegmentedButton
                    app.settings.setDrivePdfTemplate(template)
                    // Redraw every PDF copy once the choice is saved (the sync run reads it when it starts).
                    scope.launch {
                        app.settings.state.first { it.drivePdfTemplate == template }
                        app.sync.requestSync(0)
                    }
                },
                shape = SegmentedButtonDefaults.itemShape(i, 2),
            ) { Text(label) }
        }
    }
    SettingsHint("With page template: paper colour and lines, grid or dots, as in the app. Plain: ink, text and pictures on white pages. Changing it redraws every PDF copy on the next sync.")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (status.needsReconnect) {
            Button(onClick = { retried = false; connect(status.account) }, enabled = !connecting) { Text("Connect again") }
        } else {
            FilledTonalButton(onClick = { app.sync.requestSync(0) }, enabled = !status.running) { Text("Sync now") }
        }
        OutlinedButton(onClick = { confirmDisconnect = true }) { Text("Disconnect") }
    }

    if (confirmDisconnect) {
        AlertDialog(
            onDismissRequest = { confirmDisconnect = false },
            title = { Text("Stop syncing with Google Drive?") },
            text = { Text("Your notebooks stay on this tablet, and everything already in Drive stays there. Openink's access to your Drive is withdrawn.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDisconnect = false
                    scope.launch { app.sync.disconnect() }
                }) { Text("Disconnect") }
            },
            dismissButton = { TextButton(onClick = { confirmDisconnect = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SettingsHint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
