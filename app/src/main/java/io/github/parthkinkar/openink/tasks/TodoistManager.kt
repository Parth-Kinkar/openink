package io.github.parthkinkar.openink.tasks

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.ai.cloud.ApiKeyStore
import io.github.parthkinkar.openink.model.TaskItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Optional Todoist sync (Settings → To-do): the token check, the linked project, and when sync runs
 * (a few seconds after each change, when the app comes to the front, every 15 minutes while it's
 * open, hourly in the background, and Sync now). Nothing contacts Todoist until the user saves a token.
 */
class TodoistManager(private val app: OpeninkApp, private val scope: CoroutineScope) {

    data class Status(
        val tokenSaved: Boolean = false,
        val account: String? = null,
        val projects: List<Pair<String, String>> = emptyList(),
        val projectId: String? = null,
        val lastSync: Long = 0,
        val syncing: Boolean = false,
        val checking: Boolean = false,
        val error: String? = null,
        /** Waiting for Copy / Start empty. */
        val needsChoice: Boolean = false,
    )

    private val keys = ApiKeyStore(app)
    private val file = File(app.filesDir, "todoist.json")
    private val lock = Mutex()
    private var link = TodoistLink.load(file)
    /** The project to go back to if the copy question is cancelled after picking another project. */
    private var previousProject: String? = null

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status.asStateFlow()

    private var debounce: Job? = null
    private var ticker: Job? = null

    init {
        publish()
        if (connected) schedulePeriodic()
    }

    /** The token, read once from the encrypted store ("" = none saved). */
    @Volatile private var cachedToken: String? = null

    private fun token(): String? =
        (cachedToken ?: (keys.getSecret(TOKEN_KEY) ?: "").also { cachedToken = it }).ifEmpty { null }

    val tokenSaved get() = token() != null
    private val connected get() = tokenSaved && link.projectId != null && !link.needsChoice

    private fun publish(error: String? = _status.value.error) = _status.update {
        it.copy(
            tokenSaved = tokenSaved, account = link.account, projects = link.projects, projectId = link.projectId,
            lastSync = link.lastSync, needsChoice = tokenSaved && link.needsChoice, error = error,
        )
    }

    private fun save() = runCatching { link.save(file) }.onFailure { Log.w(TAG, "Couldn't save the Todoist link", it) }

    /** Checks a pasted token; on success saves it (encrypted) and links the Inbox project. */
    fun checkToken(token: String) {
        val t = token.trim()
        if (t.isEmpty()) return
        _status.update { it.copy(checking = true, error = null) }
        scope.launch {
            lock.withLock {
                try {
                    val resp = withContext(Dispatchers.IO) { TodoistApi.read(t, "*", listOf("user", "projects")) }
                    withContext(Dispatchers.IO) { keys.setSecret(TOKEN_KEY, t) }
                    cachedToken = t
                    link = TodoistLink()
                    readMeta(resp)
                    link.projectId = link.inboxId ?: link.projects.firstOrNull()?.first
                    link.needsChoice = true
                    previousProject = null
                    save()
                    publish(error = null)
                } catch (e: Exception) {
                    publish(error = message(e, checking = true))
                } finally {
                    _status.update { it.copy(checking = false) }
                }
            }
            // Nothing to copy: no need to ask.
            if (link.needsChoice && app.tasks.state.value.open.isEmpty()) choose(copy = true)
        }
    }

    /** Another project: everything is paired again from scratch (asks Copy / Start empty again). */
    fun setProject(id: String) {
        if (id == link.projectId) return
        scope.launch {
            lock.withLock {
                if (!link.needsChoice) previousProject = link.projectId
                link.resetPairs()
                link.projectId = id
                link.needsChoice = true
                save()
                publish(error = null)
            }
            if (app.tasks.state.value.open.isEmpty()) choose(copy = true)
        }
    }

    /** The copy question: [copy] sends Openink's tasks to Todoist, else they stay only here. */
    fun choose(copy: Boolean) {
        scope.launch {
            lock.withLock {
                link.localOnly.clear()
                if (!copy) app.tasks.state.value.tasks.forEach { link.localOnly += it.id }
                link.needsChoice = false
                previousProject = null
                save()
                publish(error = null)
            }
            schedulePeriodic()
            request(0)
        }
    }

    /** Cancel on the copy question: back to the old project, or (first time) no Todoist at all. */
    fun cancelChoice() {
        val back = previousProject
        if (back == null) { disconnect(); return }
        scope.launch {
            lock.withLock {
                link.resetPairs()
                link.projectId = back
                link.needsChoice = false
                previousProject = null
                save()
                publish(error = null)
            }
            request(0)
        }
    }

    /** Forgets the token and every pairing. Tasks stay in Openink (and in Todoist). */
    fun disconnect() {
        debounce?.cancel()
        scope.launch {
            lock.withLock {
                withContext(Dispatchers.IO) { keys.removeSecret(TOKEN_KEY); file.delete() }
                cachedToken = ""
                link = TodoistLink()
                previousProject = null
                val wm = WorkManager.getInstance(app)
                wm.cancelUniqueWork(PERIODIC); wm.cancelUniqueWork(RETRY)
                _status.value = Status()
            }
        }
    }

    /** Syncs [delayMs] from now (later calls push it back). Does nothing unless linked. */
    fun request(delayMs: Long) {
        if (!connected) return
        debounce?.cancel()
        debounce = scope.launch {
            if (delayMs > 0) delay(delayMs)
            runNow()
        }
    }

    /** While the app is on screen: sync now and every 15 minutes. */
    fun onForeground() {
        request(0)
        ticker?.cancel()
        ticker = scope.launch {
            while (isActive) { delay(15 * 60_000L); request(0) }
        }
    }

    fun onBackground() {
        ticker?.cancel(); ticker = null
    }

    private fun schedulePeriodic() {
        val work = PeriodicWorkRequestBuilder<TodoistWorker>(1, TimeUnit.HOURS).setConstraints(NETWORK).build()
        WorkManager.getInstance(app).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, work)
    }

    /** One sync: read Todoist's changes, merge them in, send ours. False = try again later. */
    suspend fun runNow(): Boolean = lock.withLock {
        val token = token() ?: return true
        if (!connected) return true
        _status.update { it.copy(syncing = true) }
        try {
            val resp = withContext(Dispatchers.IO) { TodoistApi.read(token, link.syncToken, listOf("user", "projects", "sections", "items")) }
            readMeta(resp)
            if (link.projects.none { it.first == link.projectId }) {
                publish(error = "The Todoist project was deleted or archived. Pick another project.")
                return true
            }
            withContext(Dispatchers.Main) {
                val before = app.tasks.state.value
                val after = TodoistMerge.applyRead(before, link, resp, System.currentTimeMillis())
                if (after !== before) app.tasks.applyTodoist(after)
            }
            resp.str("sync_token")?.let { link.syncToken = it }
            save()
            val commands = withContext(Dispatchers.Main) { TodoistMerge.buildPush(app.tasks.state.value, link, ::linkLine) }
            val failed = send(token, commands)
            link.lastSync = System.currentTimeMillis()
            save()
            publish(error = failed)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Todoist sync failed: ${e.javaClass.simpleName}")
            publish(error = message(e, checking = false))
            if (e is IOException && e !is TodoistApi.AuthException) retryLater()
            false
        } finally {
            _status.update { it.copy(syncing = false) }
        }
    }

    /** Sends [commands] in batches; returns the first refusal's message, if any. */
    private suspend fun send(token: String, commands: List<TodoistCommand>): String? {
        val temp = HashMap<String, String>()
        var failed: String? = null
        for (chunk in commands.chunked(TodoistApi.MAX_COMMANDS)) {
            val body = JSONArray(chunk.map { it.json(temp) })
            val resp = withContext(Dispatchers.IO) { TodoistApi.write(token, body) }
            resp.optJSONObject("temp_id_mapping")?.let { m -> m.keys().forEach { k -> temp[k] = m.getString(k) } }
            val st = resp.optJSONObject("sync_status") ?: JSONObject()
            for (c in chunk) {
                val r = st.opt(c.uuid)
                if (r == "ok") c.onOk(temp)
                else if (r is JSONObject && failed == null) failed = "Todoist refused a change: " + r.optString("error", "unknown error")
            }
            save()
        }
        return failed
    }

    private fun readMeta(resp: JSONObject) {
        resp.optJSONObject("user")?.let { u -> (u.str("full_name") ?: u.str("email"))?.let { link.account = it } }
        val changed = resp.optJSONArray("projects").objects()
        if (changed.isEmpty()) return
        val byId = LinkedHashMap<String, String>()
        if (!resp.optBoolean("full_sync")) link.projects.forEach { byId[it.first] = it.second }
        for (p in changed) {
            val id = p.optString("id")
            if (p.optBoolean("is_deleted") || p.optBoolean("is_archived")) { byId.remove(id); continue }
            byId[id] = p.optString("name")
            if (p.optBoolean("inbox_project")) link.inboxId = id
        }
        // Inbox first, then by name.
        link.projects = byId.entries.map { it.key to it.value }.sortedWith(compareBy({ it.first != link.inboxId }, { it.second.lowercase() }))
    }

    private fun linkLine(t: TaskItem): String {
        val l = t.link ?: return ""
        val title = app.library.state.value.notebook(l.notebookId)?.title ?: return ""
        return "From Openink: " + TaskFormat.linkLabel(title, l)
    }

    private fun retryLater() {
        val work = OneTimeWorkRequestBuilder<TodoistWorker>().setConstraints(NETWORK).setInitialDelay(5, TimeUnit.MINUTES).build()
        WorkManager.getInstance(app).enqueueUniqueWork(RETRY, ExistingWorkPolicy.REPLACE, work)
    }

    private fun message(e: Exception, checking: Boolean): String = when (e) {
        is TodoistApi.AuthException -> if (checking) "Todoist didn't accept this token. Copy it again from Todoist's settings."
            else "Todoist no longer accepts the saved token. Disconnect and paste a new one."
        is TodoistApi.RateLimitException -> "Todoist asked Openink to slow down. It tries again in a few minutes."
        is java.net.UnknownHostException, is java.net.SocketTimeoutException, is java.net.ConnectException ->
            "Couldn't reach Todoist. Check the internet connection."
        is IOException -> e.message ?: "Couldn't reach Todoist."
        else -> "Something went wrong talking to Todoist."
    }

    companion object {
        private const val TAG = "OpeninkTodoist"
        private const val TOKEN_KEY = "todoist_token"
        private const val PERIODIC = "openink-todoist-periodic"
        private const val RETRY = "openink-todoist-retry"
        /** After an edit, wait this long for more before syncing. */
        const val EDIT_DELAY_MS = 4_000L
        private val NETWORK = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    }
}

/** Background run (hourly, or a retry after a failed run). */
class TodoistWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    // A failed run books its own retry (when online again), so this always reports success.
    override suspend fun doWork(): Result {
        (applicationContext as OpeninkApp).todoist.runNow()
        return Result.success()
    }
}
