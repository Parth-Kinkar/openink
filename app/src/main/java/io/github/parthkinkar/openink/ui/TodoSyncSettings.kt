package io.github.parthkinkar.openink.ui

import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.tasks.TodoistApi

/** Settings → To-do: [TodoSyncCard] connected to Todoist sync (Google Tasks comes in step 3). */
@Composable
internal fun TodoSyncSettings() {
    val context = LocalContext.current
    val app = context.applicationContext as OpeninkApp
    val st by app.todoist.status.collectAsState()
    val tasks by app.tasks.state.collectAsState()
    var provider by remember { mutableStateOf(if (st.tokenSaved) TodoSyncProvider.TODOIST else TodoSyncProvider.NONE) }
    var token by remember { mutableStateOf("") }
    var googleNote by remember { mutableStateOf<String?>(null) }
    /** Waiting for "Stop syncing?": the provider to switch to once confirmed. */
    var confirmStop by remember { mutableStateOf<TodoSyncProvider?>(null) }
    LaunchedEffect(st.tokenSaved) {
        if (st.tokenSaved) { provider = TodoSyncProvider.TODOIST; token = "" }
    }

    TodoSyncCard(
        state = TodoSyncUi(
            provider = provider,
            todoistTokenSaved = st.tokenSaved,
            todoistAccount = st.account,
            token = token,
            checking = st.checking,
            error = if (provider == TodoSyncProvider.GOOGLE_TASKS) googleNote else st.error,
            projects = st.projects,
            projectId = st.projectId,
            lastSync = st.lastSync,
            syncing = st.syncing,
            taskCount = tasks.open.size,
        ),
        onProvider = { p ->
            if (st.tokenSaved && p != TodoSyncProvider.TODOIST) {
                confirmStop = p
            } else {
                provider = p
                googleNote = null
            }
        },
        onAllowGoogle = { googleNote = "Google Tasks sync comes in a later update." },
        onTokenChange = { token = it },
        onPasteToken = {
            val cm = context.getSystemService(ClipboardManager::class.java)
            cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
                ?.takeIf { it.isNotEmpty() }?.let { token = it }
        },
        onCheckToken = { app.todoist.checkToken(token) },
        onWhereToken = {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(TodoistApi.TOKEN_PAGE)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        },
        onProject = { app.todoist.setProject(it) },
        onSyncNow = { app.todoist.request(0) },
        onDisconnect = { confirmStop = TodoSyncProvider.NONE },
    )

    if (st.needsChoice) {
        CopyTasksDialog(
            count = tasks.open.size,
            service = "Todoist",
            onCopy = { app.todoist.choose(copy = true) },
            onStartEmpty = { app.todoist.choose(copy = false) },
            onCancel = { app.todoist.cancelChoice() },
        )
    }
    confirmStop?.let { next ->
        StopSyncDialog(
            service = "Todoist",
            onOk = {
                app.todoist.disconnect()
                provider = next
                googleNote = null
                confirmStop = null
            },
            onCancel = { confirmStop = null },
        )
    }
}
