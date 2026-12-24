package io.github.parthkinkar.openink.ui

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Task sync backend shown in Settings → To-do. */
enum class TodoSyncProvider(val label: String) {
    NONE("None"),
    GOOGLE_TASKS("Google Tasks"),
    TODOIST("Todoist"),
}

/** UI state for [TodoSyncCard]. */
@Immutable
data class TodoSyncUi(
    val provider: TodoSyncProvider = TodoSyncProvider.NONE,
    val googleAccount: String? = null,
    val googleConnected: Boolean = false,
    val todoistTokenSaved: Boolean = false,
    val todoistAccount: String? = null,
    val token: String = "",
    val checking: Boolean = false,
    val error: String? = null,
    val projects: List<Pair<String, String>> = emptyList(),
    val projectId: String? = null,
    val lastSync: Long = 0L,
    val syncing: Boolean = false,
    val taskCount: Int = 0,
)

/**
 * Settings → To-do card (FigCraft page "Tasks": `Settings · To-do` & `Settings · To-do · States`).
 * Placed inside `SettingsBlock("To-do")` below Google Drive.
 */
@Composable
fun TodoSyncCard(
    state: TodoSyncUi,
    onProvider: (TodoSyncProvider) -> Unit,
    onAllowGoogle: () -> Unit,
    onTokenChange: (String) -> Unit,
    onPasteToken: () -> Unit,
    onCheckToken: () -> Unit,
    onWhereToken: () -> Unit,
    onProject: (String) -> Unit,
    onSyncNow: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val c = Oi.colors
    SettingsGroup {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Sync tasks with", style = aiText(14.5f, FontWeight.Medium), color = c.text)
            // Google Tasks is left out (owner, 2026-12-13: it needs Google's app verification); its
            // section below stays for a possible later return.
            val shown = listOf(TodoSyncProvider.NONE, TodoSyncProvider.TODOIST)
            SettingsSegmented(
                options = shown.map { it.label },
                selected = shown.indexOf(state.provider),
                fontSize = 13f,
                enabled = !state.checking && !state.syncing,
            ) { index ->
                val picked = shown[index]
                if (picked != state.provider) onProvider(picked)
            }
            when (state.provider) {
                TodoSyncProvider.NONE -> Text(
                    "Tasks stay in Openink and sync between devices when Google Drive backup is on.",
                    style = aiText(12.5f, lineHeight = 17f),
                    color = c.textMuted,
                    maxLines = 2,
                )
                TodoSyncProvider.GOOGLE_TASKS -> GoogleTasksSection(state, onAllowGoogle, onSyncNow, onDisconnect)
                TodoSyncProvider.TODOIST -> TodoistSection(
                    state = state,
                    onTokenChange = onTokenChange,
                    onPasteToken = onPasteToken,
                    onCheckToken = onCheckToken,
                    onWhereToken = onWhereToken,
                    onProject = onProject,
                    onSyncNow = onSyncNow,
                    onDisconnect = onDisconnect,
                )
            }
        }
    }
}

@Composable
private fun GoogleTasksSection(
    state: TodoSyncUi,
    onAllowGoogle: () -> Unit,
    onSyncNow: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val c = Oi.colors
    if (!state.googleConnected) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.field).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SymIcon(Sym.AccountCircle, size = 18.dp, tint = c.textMuted)
            Text(
                state.googleAccount?.let { "Using Google account: $it" }
                    ?: "Uses your Google account. Sign in when you allow access.",
                style = aiText(13f, FontWeight.Medium, lineHeight = 17f),
                color = if (state.googleAccount != null) c.text else c.textMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        state.error?.let { DlgError(it) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OiButton(
                label = "Allow access to Google Tasks",
                onClick = onAllowGoogle,
                kind = OiButtonKind.Primary,
                enabled = !state.checking,
            )
            if (state.checking) CheckingIndicator("Connecting…")
        }
        return
    }
    ConnectedStatusRow(
        title = state.googleAccount ?: "Google account",
        detail = null,
        lastSync = state.lastSync,
        syncing = state.syncing,
        error = state.error,
    )
    SettingsRule()
    SyncActionsRow(syncing = state.syncing, onSyncNow = onSyncNow, onDisconnect = onDisconnect)
}

@Composable
private fun TodoistSection(
    state: TodoSyncUi,
    onTokenChange: (String) -> Unit,
    onPasteToken: () -> Unit,
    onCheckToken: () -> Unit,
    onWhereToken: () -> Unit,
    onProject: (String) -> Unit,
    onSyncNow: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val c = Oi.colors
    if (!state.todoistTokenSaved) {
        var revealToken by remember { mutableStateOf(false) }
        var field by remember { mutableStateOf(TextFieldValue(state.token)) }
        LaunchedEffect(state.token) {
            if (field.text != state.token) field = TextFieldValue(state.token, TextRange(state.token.length))
        }

        Text("API token", style = aiText(14f, FontWeight.SemiBold), color = c.text)
        OiTextField(
            value = field,
            onValueChange = { next ->
                field = next
                if (next.text != state.token) onTokenChange(next.text)
            },
            placeholder = "Paste Todoist API token",
            error = state.error != null,
            keyboardType = KeyboardType.Password,
            visualTransformation = if (revealToken) VisualTransformation.None else PasswordVisualTransformation(),
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    OiIconButton(
                        sym = if (revealToken) Sym.VisibilityOff else Sym.Visibility,
                        contentDescription = if (revealToken) "Hide token" else "Show token",
                        onClick = { revealToken = !revealToken },
                        size = 34.dp,
                        iconSize = 18.dp,
                        background = Color.Transparent,
                        tint = c.textMuted,
                    )
                    Row(
                        Modifier.height(30.dp).clip(RoundedCornerShape(15.dp)).background(c.card)
                            .border(1.dp, c.outline, RoundedCornerShape(15.dp))
                            .clickable(enabled = !state.checking, onClick = onPasteToken)
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Paste", style = aiText(12f, FontWeight.SemiBold), color = c.text)
                    }
                }
            },
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "Where do I find it?",
                style = aiText(12.5f, FontWeight.Medium),
                color = c.primary,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onWhereToken).padding(horizontal = 4.dp, vertical = 4.dp),
            )
            Spacer(Modifier.weight(1f))
            if (state.checking) CheckingIndicator("Checking…")
            OiButton(
                label = "Check",
                onClick = onCheckToken,
                kind = OiButtonKind.Primary,
                enabled = state.token.isNotBlank() && !state.checking,
            )
        }
        state.error?.let { DlgError(it) }
        return
    }

    val projectName = state.projects.firstOrNull { it.first == state.projectId }?.second
    ConnectedStatusRow(
        title = "${state.todoistAccount ?: "Todoist account"} · Todoist",
        detail = projectName?.let { "Syncing project: $it" },
        lastSync = state.lastSync,
        syncing = state.syncing,
        error = state.error,
    )
    SettingsRule()
    TodoistProjectPicker(projects = state.projects, selectedId = state.projectId, enabled = !state.syncing, onPick = onProject)
    SyncActionsRow(syncing = state.syncing, onSyncNow = onSyncNow, onDisconnect = onDisconnect)
}

@Composable
private fun ConnectedStatusRow(
    title: String,
    detail: String?,
    lastSync: Long,
    syncing: Boolean,
    error: String?,
) {
    val c = Oi.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val (badgeSym, badgeBg, badgeTint, badgeFilled) = when {
            syncing -> QuadBadge(Sym.CloudSync, c.primarySoft, c.primary, false)
            error != null -> QuadBadge(Sym.Error, OiAccent.DeleteRed.copy(alpha = 0.14f), c.danger, true)
            else -> QuadBadge(Sym.Checklist, AiGreenBase.copy(alpha = 0.14f), aiGreen(), true)
        }
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(badgeBg), contentAlignment = Alignment.Center) {
            SymIcon(badgeSym, size = 20.dp, tint = badgeTint, filled = badgeFilled)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = aiText(15f, FontWeight.SemiBold), color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            when {
                syncing -> Text("Syncing…", style = aiText(12f, FontWeight.Medium), color = c.primary)
                error != null -> Text(error, style = aiText(12f, FontWeight.Medium, 16f), color = c.danger)
                else -> {
                    val synced = if (lastSync > 0L) "Last synced " + relativeTime(lastSync).replaceFirstChar { it.lowercase() } else "Waiting to sync"
                    val line = if (detail != null) "$synced · $detail" else synced
                    Text(line, style = aiText(12f, lineHeight = 16f), color = c.textMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

private data class QuadBadge(val sym: String, val bg: Color, val tint: Color, val filled: Boolean)

@Composable
private fun TodoistProjectPicker(
    projects: List<Pair<String, String>>,
    selectedId: String?,
    enabled: Boolean,
    onPick: (String) -> Unit,
) {
    val c = Oi.colors
    var open by remember { mutableStateOf(false) }
    val selectedName = projects.firstOrNull { it.first == selectedId }?.second ?: "Inbox"
    val canPick = enabled && projects.isNotEmpty()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Sync with project", style = aiText(14f, FontWeight.SemiBold), color = c.text, modifier = Modifier.weight(1f))
        Box {
            val shape = RoundedCornerShape(14.dp)
            Row(
                Modifier.height(38.dp).clip(shape).background(c.field)
                    .border(1.dp, c.outline, shape)
                    .clickable(enabled = canPick) { open = true }
                    .padding(start = 14.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    selectedName,
                    style = aiText(13f, FontWeight.Medium),
                    color = if (canPick) c.text else c.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                SymIcon(Sym.ExpandMore, size = 18.dp, tint = if (canPick) c.textMuted else c.textFaint)
            }
            OiMenu(expanded = open, onDismiss = { open = false }, width = 240.dp) {
                OiMenuLabel("Todoist project")
                projects.forEach { (id, name) ->
                    OiMenuItem(
                        label = name,
                        sym = null,
                        selected = id == selectedId,
                        onClick = { onPick(id); open = false },
                    )
                }
            }
        }
    }
}

@Composable
private fun SyncActionsRow(syncing: Boolean, onSyncNow: () -> Unit, onDisconnect: () -> Unit) {
    val c = Oi.colors
    val pill = RoundedCornerShape(18.dp)
    val enabled = !syncing
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.height(36.dp).clip(pill).background(c.field)
                .then(if (enabled) Modifier.border(1.dp, c.outline, pill) else Modifier)
                .clickable(enabled = enabled, onClick = onSyncNow)
                .padding(start = 14.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SymIcon(Sym.CloudSync, size = 18.dp, tint = if (enabled) c.primary else c.textFaint)
            Text("Sync now", style = aiText(13.5f, FontWeight.SemiBold), color = if (enabled) c.text else c.textFaint)
        }
        AiPill("Disconnect", onDisconnect, AiPillKind.DangerText, height = 36.dp, fontSize = 13.5f)
    }
}

@Composable
private fun CheckingIndicator(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DlgSpinner(14.dp, 1.5.dp)
        Text(text, style = aiText(12f), color = Oi.colors.textMuted)
    }
}

/** Confirmation shown when enabling task sync with existing Openink tasks. */
@Composable
fun CopyTasksDialog(
    count: Int,
    service: String,
    onCopy: () -> Unit,
    onStartEmpty: () -> Unit,
    onCancel: () -> Unit,
) {
    OiDialog(onDismiss = onCancel) {
        val title = if (count > 0) {
            "Copy your $count ${if (count == 1) "task" else "tasks"} to $service?"
        } else {
            "Start syncing tasks with $service?"
        }
        DlgTitle(title)
        DlgText("Keep your existing Openink tasks in $service, or start with an empty link and only sync new changes.")
        DlgActions(start = { DlgButton("Cancel", onCancel, DlgKind.Quiet) }) {
            DlgButton("Start empty", onStartEmpty, DlgKind.Secondary)
            DlgButton("Copy", onCopy, DlgKind.Primary)
        }
    }
}

/**
 * Confirmation shown before turning off or disconnecting task sync. With [onCancel] it asks first
 * (Cancel / Stop syncing); without, it's a note with OK.
 */
@Composable
fun StopSyncDialog(
    service: String,
    onOk: () -> Unit,
    onCancel: (() -> Unit)? = null,
) {
    OiDialog(onDismiss = onCancel ?: onOk) {
        DlgTitle("Stop syncing with $service?")
        DlgText("Your tasks stay in Openink. They still sync across your devices with Google Drive when Drive backup is on.")
        if (onCancel != null) {
            DlgActions(start = { DlgButton("Cancel", onCancel, DlgKind.Quiet) }) {
                DlgButton("Stop syncing", onOk, DlgKind.Danger)
            }
        } else {
            DlgActions {
                DlgButton("OK", onOk, DlgKind.Primary)
            }
        }
    }
}
