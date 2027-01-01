package io.github.parthkinkar.openink.ui

import android.content.Context
import android.net.Uri
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.settings.SettingsSet
import io.github.parthkinkar.openink.settings.SettingsSync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings → Google Drive → Settings of your devices: saving this device's settings, the sets in
 * Drive, going back after using one, and the same as a file (works without Drive).
 */
@Composable
internal fun SettingsSetsCard(highlighted: Boolean) {
    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    val sets = app.settingsSets
    val st by sets.state.collectAsState()
    val drive by app.sync.status.collectAsState()
    var renaming by remember { mutableStateOf(false) }
    var toUse by remember { mutableStateOf<SettingsSet?>(null) }
    var toDelete by remember { mutableStateOf<SettingsSync.Entry?>(null) }
    var goingBack by remember { mutableStateOf(false) }

    fun say(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

    val saveFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        // appScope: the file is written even if Settings is closed meanwhile.
        if (uri != null) app.appScope.launch {
            val text = sets.capture().toJson().toString(1)
            val saved = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) } }.isSuccess
            }
            say(if (saved) "Settings saved" else "Couldn't write this file")
        }
    }
    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) app.appScope.launch {
            val set = withContext(Dispatchers.IO) { readSet(context, uri) }
            if (set != null) toUse = set else say("This isn't a file with Openink settings")
        }
    }

    SettingsGroup {
        SettingsSwitchRow(
            "Save this device's settings",
            if (drive.enabled) "Your settings, pens, colours and toolbar are saved in your Drive whenever they change. Other devices only use them if you choose so there."
            else "Connect Google Drive first, or use a file below.",
            st.on && drive.enabled, sets::setOn, enabled = drive.enabled, highlighted = highlighted,
        )
        if (st.on && drive.enabled) {
            SettingsInsetRule()
            SettingsValueChevronRow("Name of this device", value = st.name, trailingSym = Sym.Edit) { renaming = true }
            SettingsInsetRule()
            val mine = st.mine?.set
            SettingsActionPillRow(
                "In your Drive",
                when {
                    drive.running && st.pushed == null -> "Saving…"
                    mine == null || st.pushed == null -> "Not saved yet"
                    else -> "Saved ${whenSaved(context, mine.savedAt)}"
                },
                "Save now", enabled = !drive.running, onClick = sets::saveNow,
            )
        }
        if (drive.enabled) st.entries.sortedWith(compareBy({ it.deviceId != st.deviceId }, { -(it.set?.savedAt ?: 0) })).forEach { entry ->
            SettingsInsetRule()
            SavedSetRow(entry, mine = entry.deviceId == st.deviceId, onUse = { toUse = entry.set }, onDelete = { toDelete = entry })
        }
        if (st.before != null) {
            SettingsInsetRule()
            SettingsActionPillRow(
                "Your earlier settings", "From before you used \"${st.using}\", ${whenSaved(context, st.before!!.savedAt)}",
                "Go back", actionSym = Sym.Undo, onClick = { goingBack = true },
            )
        }
        SettingsInsetRule()
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("As a file", style = aiText(14.5f, FontWeight.Medium), color = Oi.colors.text)
                Text("The same settings without an account.", style = aiText(12.5f, lineHeight = 17f), color = Oi.colors.textMuted)
            }
            AiPill("Open", { runCatching { openFile.launch(arrayOf("*/*")) } }, AiPillKind.Secondary, height = 36.dp, fontSize = 13f)
            AiPill("Save", { runCatching { saveFile.launch("Openink settings (${st.name.replace('/', '-')}).json") } }, AiPillKind.Secondary, height = 36.dp, fontSize = 13f)
        }
        SettingsInsetRule()
        Text(
            "Not included: your notes, and the choices about Google Drive, AI, handwriting recognition, Todoist and updates. Keys never leave this device.",
            Modifier.padding(horizontal = 20.dp, vertical = 14.dp), style = aiText(12f, lineHeight = 17f), color = Oi.colors.textMuted,
        )
    }

    if (renaming) RenameDialog2("Name of this device", st.name, { sets.rename(it); renaming = false }, { renaming = false }, confirmLabel = "Save")
    toUse?.let { set ->
        SetDialog(
            "Use \"${set.name}\"?",
            "These settings, saved ${whenSaved(context, set.savedAt)}, replace the ones on this device: settings, pens, colours and toolbar. Your notes stay as they are. You can go back afterwards.",
            "Use",
            {
                toUse = null
                app.appScope.launch { sets.use(set); say("Now using \"${set.name}\"") }
            },
        ) { toUse = null }
    }
    if (goingBack) SetDialog(
        "Go back to your earlier settings?", "Changes you made to settings, pens, colours and toolbar since you used \"${st.using}\" are lost.", "Go back",
        {
            goingBack = false
            app.appScope.launch { sets.goBack(); say("Your earlier settings are back") }
        },
    ) { goingBack = false }
    toDelete?.let { entry ->
        val mine = entry.deviceId == st.deviceId
        AiConfirmDialog(
            "Delete \"${entry.set?.name ?: "this set"}\"?",
            if (mine) "It moves to your Drive's bin, and this device's settings aren't saved any more. The settings here stay as they are."
            else "It moves to your Drive's bin. The settings on that device stay as they are. If saving is still on there, they come back here the next time something changes.",
            "Delete", { toDelete = null; sets.delete(entry) },
        ) { toDelete = null }
    }
}

/** One device's saved settings: name, date, Use and the bin. */
@Composable
private fun SavedSetRow(entry: SettingsSync.Entry, mine: Boolean, onUse: () -> Unit, onDelete: () -> Unit) {
    val c = Oi.colors
    val context = LocalContext.current
    val set = entry.set
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 20.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                (set?.name ?: "Unreadable settings") + if (mine) " (this device)" else "",
                style = aiText(14.5f, FontWeight.Medium), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (set != null) Text(
                "Saved ${whenSaved(context, set.savedAt)}" + if (set.version.isNotEmpty()) " · Openink ${set.version}" else "",
                style = aiText(12.5f, lineHeight = 17f), color = c.textMuted,
            )
        }
        if (set != null && !mine) AiPill("Use", onUse, AiPillKind.Secondary, height = 36.dp, fontSize = 13f)
        OiIconButton(Sym.Delete, "Delete the settings of ${set?.name ?: "this device"}", onDelete, size = 44.dp)
    }
}

@Composable
private fun SetDialog(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) = AiDialog(onDismiss) {
    Text(title, style = OiType.DialogTitle, color = Oi.colors.text)
    Text(text, style = aiText(14.5f, lineHeight = 20f), color = Oi.colors.textMuted)
    AiDialogButtons {
        AiPill("Cancel", onDismiss, AiPillKind.Secondary, height = 42.dp, fontSize = 14f, padH = 20.dp, border = false)
        AiPill(confirm, onConfirm, AiPillKind.Primary, height = 42.dp, fontSize = 14f, padH = 22.dp)
    }
}

private fun whenSaved(context: Context, time: Long): String =
    DateUtils.formatDateTime(context, time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)

/** The settings in a file the user picked; null if it isn't one of ours. */
private fun readSet(context: Context, uri: Uri): SettingsSet? = runCatching {
    context.contentResolver.openInputStream(uri)!!.use { input ->
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > SettingsSet.MAX_BYTES) return null
        }
        SettingsSet.read(out.toString("UTF-8"))
    }
}.getOrNull()
