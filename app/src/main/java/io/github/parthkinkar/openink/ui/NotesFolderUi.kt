package io.github.parthkinkar.openink.ui

import android.net.Uri
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.folder.NewerFormat
import io.github.parthkinkar.openink.folder.NotesFolderEngine
import io.github.parthkinkar.openink.folder.NotesFolderManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Opens Android's folder picker, then [NotesFolderFlow] for what was picked. Returns what a button
 * calls. Must stay on screen while notes are brought in, so not inside the empty library's welcome.
 */
@Composable
internal fun rememberNotesFolderPicker(): () -> Unit {
    val context = LocalContext.current
    var picked by remember { mutableStateOf<Uri?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> picked = uri }
    picked?.let { tree -> NotesFolderFlow(tree) { picked = null } }
    return {
        runCatching { picker.launch(null) }.onFailure { Toast.makeText(context, "This tablet has no folder picker", Toast.LENGTH_LONG).show() }
    }
}

/** On the empty library: bring notes back from a folder, or start saving to one. */
@Composable
internal fun NotesFolderWelcome(pick: () -> Unit) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val status by app.notesFolder.status.collectAsState()
    if (!status.enabled) OiButton("Use a notes folder", pick, kind = OiButtonKind.Text, sym = Sym.FolderOpen)
}

/** Settings → Storage & privacy → Notes folder. */
@Composable
internal fun NotesFolderCard(highlighted: Boolean) {
    val app = LocalContext.current.applicationContext as OpeninkApp
    val folder = app.notesFolder
    val status by folder.status.collectAsState()
    val pick = rememberNotesFolderPicker()
    var confirmStop by remember { mutableStateOf(false) }
    var showDeleted by remember { mutableStateOf(false) }
    val c = Oi.colors

    SettingsGroup {
        Row(
            Modifier.fillMaxWidth().background(settingsHighlightBackground(highlighted)).padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val failed = status.error != null && !status.running
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(
                    when { failed -> c.danger.copy(alpha = 0.14f); status.running -> c.primarySoft; status.enabled -> AiGreenBase.copy(alpha = 0.14f); else -> c.field },
                ),
                contentAlignment = Alignment.Center,
            ) {
                SymIcon(Sym.FolderOpen, size = 20.dp, tint = when { failed -> c.danger; status.running -> c.primary; status.enabled -> aiGreen(); else -> c.textMuted })
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(if (status.enabled) status.label else "Off", style = aiText(15f, FontWeight.SemiBold), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                when {
                    !status.enabled -> Text(
                        "Also save every notebook in a folder you pick, for Syncthing, a NAS or an SD card. No account needed.",
                        style = aiText(12.5f, lineHeight = 17f), color = c.textMuted,
                    )
                    status.running -> Text(
                        if (status.total > 0) "Saving… ${status.done} of ${status.total}" else "Saving…",
                        style = aiText(12.5f, FontWeight.Medium), color = c.primary,
                    )
                    failed -> Text(status.error!!, style = aiText(12.5f, FontWeight.Medium, 17f), color = c.danger)
                    else -> Text(
                        (if (status.lastSaved > 0) "Last saved " + relativeTime(status.lastSaved).replaceFirstChar { it.lowercase() } else "Waiting to save") +
                            " · Openink saves here by itself after you write. Other apps can read this folder.",
                        style = aiText(12.5f, lineHeight = 17f), color = c.textMuted,
                    )
                }
            }
            if (!status.enabled) AiPill("Choose folder", pick, AiPillKind.Primary, height = 38.dp, fontSize = 13.5f)
        }
        if (!status.enabled) return@SettingsGroup
        SettingsInsetRule()
        SettingsSwitchRow(
            "PDF copies",
            "A PDF of every notebook, in the same folders as in your library. They take the most space. Off: they're removed from the folder and only the editable notes stay.",
            status.pdfCopies,
            { folder.setPdfCopies(it) },
        )
        if (!status.pickAgain) {
            SettingsInsetRule()
            SettingsValueChevronRow(
                title = "Deleted notebooks",
                hint = "Kept in the folder for ${NotesFolderEngine.KEEP_DAYS} days. Bring them back from here.",
                onClick = { showDeleted = true },
            )
        }
        SettingsInsetRule()
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            if (status.pickAgain) AiPill("Choose folder", pick, AiPillKind.Primary, height = 36.dp, fontSize = 13.5f)
            else {
                AiPill("Save now", { folder.request(0, full = true) }, AiPillKind.Secondary, height = 36.dp, fontSize = 13.5f, enabled = !status.running)
                AiPill("Change folder", pick, AiPillKind.Secondary, height = 36.dp, fontSize = 13.5f, enabled = !status.running)
            }
            AiPill("Stop using this folder", { confirmStop = true }, AiPillKind.DangerText, height = 36.dp, fontSize = 13.5f)
        }
    }

    if (confirmStop) AiConfirmDialog(
        "Stop using this folder?",
        "Your notes stay on this tablet, and everything in “${status.label}” stays there too. Openink just stops saving new changes to it. You can choose the same folder again later.",
        "Stop",
        onConfirm = { confirmStop = false; folder.stop() },
        onDismiss = { confirmStop = false },
    )
    if (showDeleted) DeletedNotebooksDialog(folder) { showDeleted = false }
}

private sealed interface NotesFolderStep {
    data object Looking : NotesFolderStep
    data class Ask(val pick: NotesFolderManager.Pick) : NotesFolderStep
    data class Restoring(val pick: NotesFolderManager.Pick, val incomplete: Boolean) : NotesFolderStep
    data class Finished(val pick: NotesFolderManager.Pick, val failed: List<NotesFolderEngine.Failed>, val incomplete: Boolean) : NotesFolderStep
    data class Connecting(val pick: NotesFolderManager.Pick, val aside: List<String>) : NotesFolderStep
    data class Problem(val text: String) : NotesFolderStep
}

/** After a folder was picked: an empty one is used right away; one with notes asks about them first. */
@Composable
private fun NotesFolderFlow(tree: Uri, onDone: () -> Unit) {
    val context = LocalContext.current
    val folder = (context.applicationContext as OpeninkApp).notesFolder
    var step by remember(tree) { mutableStateOf<NotesFolderStep>(NotesFolderStep.Looking) }
    var now by remember(tree) { mutableIntStateOf(0) }
    var name by remember(tree) { mutableStateOf("") }
    var missing by remember(tree) { mutableStateOf<String?>(null) }
    fun cancel() { folder.forget(tree); onDone() }

    LaunchedEffect(step) {
        try {
            when (val s = step) {
                NotesFolderStep.Looking -> {
                    val pick = folder.look(tree)
                    step = if ((pick.found?.news ?: 0) > 0) NotesFolderStep.Ask(pick) else NotesFolderStep.Connecting(pick, emptyList())
                }
                is NotesFolderStep.Restoring -> {
                    val failed = folder.restore(s.pick, s.incomplete) { n, title -> now = n + 1; name = title }
                    step = if (failed.isEmpty()) NotesFolderStep.Connecting(s.pick, emptyList()) else NotesFolderStep.Finished(s.pick, failed, s.incomplete)
                }
                is NotesFolderStep.Connecting -> {
                    withContext(NonCancellable) { folder.connect(s.pick, s.aside) }
                    Toast.makeText(context, "Your notes are now also saved in “${s.pick.label}”", Toast.LENGTH_LONG).show()
                    onDone()
                }
                else -> Unit
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: NewerFormat) {
            folder.forget(tree)
            step = NotesFolderStep.Problem("A newer version of Openink saved this folder. Update Openink on this tablet, then choose it again.")
        } catch (e: Exception) {
            android.util.Log.w("OpeninkFolder", "Folder can't be used", e)
            folder.forget(tree)
            missing = e.message
            step = NotesFolderStep.Problem("Openink can't use that folder. Choose another one, or make a new folder for your notes.")
        }
    }

    val cancelButton: @Composable () -> Unit = { DlgButton("Cancel", ::cancel, DlgKind.Quiet, padding = PaddingValues(horizontal = 12.dp)) }
    when (val s = step) {
        NotesFolderStep.Looking -> OiDialog(onDismiss = ::cancel, width = 440.dp, gap = 16.dp) {
            DlgTitle("Notes folder")
            DlgProgress("Looking in the folder…")
            DlgActions { cancelButton() }
        }
        is NotesFolderStep.Connecting -> OiDialog(onDismiss = {}, width = 440.dp, gap = 16.dp) {
            DlgTitle("Notes folder")
            DlgProgress("Setting up the folder…")
        }

        is NotesFolderStep.Ask -> {
            val f = s.pick.found!!
            var bring by remember(s) { mutableStateOf(true) }
            OiDialog(onDismiss = ::cancel, width = 520.dp, gap = 16.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DlgTitle("This folder has Openink notes")
                    DlgText(
                        "${plural(f.total, "notebook")}" +
                            (if (f.savedAt > 0) ", last saved " + DateUtils.formatDateTime(context, f.savedAt, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_ABBREV_MONTH) else "") +
                            (if (f.deviceName.isNotEmpty()) " from ${f.deviceName}" else "") + ". " +
                            listOfNotNull(
                                f.missing.size.takeIf { it > 0 }?.let { if (it == 1) "1 isn't on this tablet" else "$it aren't on this tablet" },
                                f.different.size.takeIf { it > 0 }?.let { if (it == 1) "1 is different here" else "$it are different here" },
                            ).joinToString(", ") + ".",
                    )
                }
                DlgRadioCard(
                    "Bring them into my library",
                    "With their folders, tags and tasks." + if (f.different.isNotEmpty()) " Notebooks that are different here arrive as a copy, so nothing is lost." else "",
                    bring,
                ) { bring = true }
                DlgRadioCard(
                    "Leave them out",
                    "They move to “Deleted” in the folder and stay there for ${NotesFolderEngine.KEEP_DAYS} days.",
                    !bring,
                ) { bring = false }
                DlgHint("Openink then saves this tablet's notes in this folder. If another tablet still saves here, it will stop and ask for a new folder.")
                DlgActions(start = cancelButton) {
                    DlgButton(
                        if (bring) "Bring in ${f.news}" else "Leave out",
                        { step = if (bring) NotesFolderStep.Restoring(s.pick, false) else NotesFolderStep.Connecting(s.pick, f.missing + f.different) },
                        DlgKind.Primary, padding = PaddingValues(horizontal = 24.dp),
                    )
                }
            }
        }

        is NotesFolderStep.Restoring -> OiDialog(onDismiss = {}, width = 440.dp, gap = 16.dp) {
            DlgTitle("Bringing in $now of ${s.pick.found!!.news}")
            DlgProgress(name.ifEmpty { "Reading…" })
            // Those already in the library stay; choosing the folder again goes on with the rest.
            DlgActions { DlgButton("Stop", ::cancel, DlgKind.Quiet, padding = PaddingValues(horizontal = 12.dp)) }
        }

        is NotesFolderStep.Finished -> OiDialog(onDismiss = {}, width = 520.dp, gap = 16.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DlgTitle("${plural(s.failed.size, "notebook")} couldn't be brought in")
                DlgText("They're still in the folder. If another app is still copying the folder to this tablet, let it finish, then choose the folder again.")
            }
            ImportListBox {
                items(s.failed) { f ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                        Text(f.title, style = aiText(13.5f, FontWeight.Medium), color = Oi.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(f.reason, style = aiText(12.5f, lineHeight = 17f), color = Oi.colors.textMuted)
                    }
                }
            }
            DlgActions(start = { DlgButton("Try later", ::cancel, DlgKind.Quiet, padding = PaddingValues(horizontal = 12.dp)) }) {
                if (!s.incomplete) DlgButton("Bring in what's there", { step = NotesFolderStep.Restoring(s.pick, true) }, DlgKind.Secondary, padding = PaddingValues(horizontal = 18.dp))
                // Another tablet's version of a notebook that's here too must not be written over.
                DlgButton("Go on without them", { step = NotesFolderStep.Connecting(s.pick, s.failed.map { it.id }.filter { it in s.pick.found!!.different }) }, DlgKind.Primary, padding = PaddingValues(horizontal = 18.dp))
            }
        }

        is NotesFolderStep.Problem -> OiDialog(onDismiss = onDone, width = 440.dp, gap = 16.dp) {
            DlgTitle("Notes folder")
            DlgText(s.text)
            missing?.let { DlgHint(it) }
            DlgActions { DlgButton("OK", onDone, DlgKind.Primary, padding = PaddingValues(horizontal = 24.dp)) }
        }
    }
}

/** What was deleted in the last 30 days and is still in the folder. */
@Composable
private fun DeletedNotebooksDialog(folder: NotesFolderManager, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<NotesFolderEngine.DeletedNotebook>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        try { list = folder.deleted() } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = "Openink can't read the folder right now." }
    }
    OiDialog(onDismiss = { if (working == null) onDone() }, width = 520.dp, gap = 16.dp) {
        DlgTitle("Deleted notebooks")
        val l = list
        when {
            problem != null -> DlgError(problem!!)
            l == null -> DlgProgress("Looking in the folder…")
            l.isEmpty() -> DlgText("Nothing deleted in the last ${NotesFolderEngine.KEEP_DAYS} days.")
            else -> ImportListBox {
                items(l, key = { it.entryId }) { d ->
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(d.title.ifEmpty { "Notebook" }, style = aiText(13.5f, FontWeight.Medium), color = Oi.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("Deleted " + relativeTime(d.deletedAt).replaceFirstChar { it.lowercase() }, style = aiText(12.5f), color = Oi.colors.textMuted)
                        }
                        AiPill(
                            if (working == d.entryId) "Restoring…" else "Restore",
                            {
                                working = d.entryId
                                scope.launch {
                                    try {
                                        withContext(NonCancellable) { folder.undelete(d) }
                                        list = list?.filter { it.entryId != d.entryId }
                                        Toast.makeText(context, "“${d.title}” is back in your library", Toast.LENGTH_SHORT).show()
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        problem = "“${d.title}” couldn't be restored: ${e.message}"
                                    } finally { working = null }
                                }
                            },
                            AiPillKind.Secondary, height = 34.dp, fontSize = 13f, enabled = working == null,
                        )
                    }
                }
            }
        }
        DlgActions { DlgButton("Close", onDone, DlgKind.Primary, enabled = working == null, padding = PaddingValues(horizontal = 24.dp)) }
    }
}
