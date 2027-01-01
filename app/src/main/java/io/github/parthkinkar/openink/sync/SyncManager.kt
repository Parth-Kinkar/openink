package io.github.parthkinkar.openink.sync

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.R
import io.github.parthkinkar.openink.storage.writeAtomically
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import android.util.Log
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Notebooks open in the editor right now; sync never replaces or deletes these underneath the user. */
object OpenNotebooks {
    val ids: MutableSet<String> = ConcurrentHashMap.newKeySet()
    /** Notebooks an audio recording is being made for or saved to (open or not). */
    val recording: MutableSet<String> = ConcurrentHashMap.newKeySet()
    /** Notebooks kept ready behind their tab: saved, but shown again without reading the files. */
    val kept: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Whether sync must leave notebook [id] alone for now. */
    fun busy(id: String) = id in ids || id in recording || id in kept
}

/**
 * Optional Google Drive sync: switched on in Settings, off by default. While it's off nothing here
 * talks to Google. Runs in the background with WorkManager (only with a network, retried later
 * when offline): shortly after edits, when the app goes to the background, when it starts, and
 * every few hours.
 */
class SyncManager(private val app: OpeninkApp, private val scope: CoroutineScope) {

    /** What Settings shows. */
    data class Status(
        val enabled: Boolean = false,
        val account: String? = null,
        val running: Boolean = false,
        val lastSync: Long = 0,
        val error: String? = null,
        /** Google access was withdrawn or expired: the user has to connect again. */
        val needsReconnect: Boolean = false,
        /** While running: bytes sent to and received from Drive so far, of about [totalBytes] this run (0 = still looking). */
        val doneBytes: Long = 0,
        val totalBytes: Long = 0,
    )

    private val file = File(app.filesDir, "sync.json")
    private val lock = Any()
    private val runLock = Mutex()

    /** The one live copy of the saved state (null = sync is off). Runs and the UI share it. */
    @Volatile private var current: SyncState? = load()

    private val _status = MutableStateFlow(statusOf(current))
    val status: StateFlow<Status> = _status.asStateFlow()

    // ---- Saved state -----------------------------------------------------------------------

    private fun load(): SyncState? = synchronized(lock) {
        if (!file.exists()) null else runCatching { SyncState.parse(JSONObject(file.readText())) }.getOrNull()
    }

    /** Saves [st], unless sync was switched off (or reconnected) since: then it's stale. */
    private fun persist(st: SyncState) = synchronized(lock) {
        if (st !== current) return@synchronized
        writeAtomically(file) { it.write(st.toJson().toString(2).toByteArray()) }
    }

    private fun statusOf(st: SyncState?, running: Boolean = false, needsReconnect: Boolean = false) =
        if (st == null) Status() else Status(true, st.account, running, st.lastSync, st.lastError, needsReconnect)

    // ---- Deletes made while sync is off ----------------------------------------------------

    private val deletesFile = File(app.filesDir, "sync_deletes.json")

    private fun loadDeletes(): DeletedWhileOff? = synchronized(lock) {
        if (!deletesFile.exists()) null else runCatching { DeletedWhileOff.parse(JSONObject(deletesFile.readText())) }.getOrNull()
    }

    private fun saveDeletes(d: DeletedWhileOff) = synchronized(lock) {
        writeAtomically(deletesFile) { it.write(d.toJson().toString().toByteArray()) }
    }

    private fun liveNotebooks() = app.library.state.value.notebooks.map { it.id }.toSet()
    private fun liveItems() = app.library.state.value.let { s -> s.folders.map { it.id } + s.tags.map { it.id } }.toSet()

    // ---- Switching on and off --------------------------------------------------------------

    /** Called after the user picked an account and allowed Drive access in Settings. */
    fun connect(account: String) {
        val previous = current
        // Same account again (e.g. after "reconnect"): keep what we know about Drive's files.
        val st = if (previous != null && previous.account == account) previous.apply { lastError = null }
        else SyncState(account).also { new -> loadDeletes()?.addTo(new, liveNotebooks(), liveItems()) }
        current = st
        persist(st)
        synchronized(lock) { deletesFile.delete() }
        _status.value = statusOf(st)
        val periodic = PeriodicWorkRequestBuilder<SyncWorker>(6, TimeUnit.HOURS).setConstraints(networkOnly).build()
        WorkManager.getInstance(app).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, periodic)
        requestSync(0)
    }

    /** Stops syncing. Notes stay on this device and in Drive; Openink's access to Drive is withdrawn. */
    suspend fun disconnect() {
        val st = current
        // Deletes Drive hasn't heard of yet must survive, or connecting again would bring those notes back.
        st?.let { saveDeletes(DeletedWhileOff.from(it, liveNotebooks(), liveItems())) }
        current = null
        WorkManager.getInstance(app).apply {
            cancelUniqueWork(ONE_TIME)
            cancelUniqueWork(PERIODIC)
        }
        synchronized(lock) { file.delete() }
        _status.value = Status()
        app.settingsSets.disconnected()
        if (st != null) runCatching {
            GoogleAuth.silentToken(app, st.account)?.let {
                GoogleAuth.revoke(it)
                GoogleAuth.clearToken(app, it) // or the next Connect gets this dead token back
            }
        }
    }

    // ---- Triggers --------------------------------------------------------------------------

    /**
     * Schedules a sync [delayMs] from now (later calls push it back). Does nothing while sync is off.
     * The delay lives in WorkManager, not in this process, so it survives the app being closed.
     */
    fun requestSync(delayMs: Long) {
        if (!_status.value.enabled) return
        scope.launch(Dispatchers.IO) {
            val wm = WorkManager.getInstance(app)
            val states = runCatching { wm.getWorkInfosForUniqueWork(ONE_TIME).get().map { it.state } }.getOrDefault(emptyList())
            // A run in progress finishes first and this one is queued behind it. A job that's only
            // waiting (the earlier delay, or the back-off after an offline failure) is replaced:
            // appending to it would make "Sync now" wait for it, maybe for hours.
            val policy = if (WorkInfo.State.RUNNING in states) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE
            // "Now" runs are expedited: Android lets them start even while the tablet runs warm, when
            // ordinary background jobs wait (and falls back to an ordinary job when the quota is used up).
            val work = OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(networkOnly)
                .apply {
                    if (delayMs > 0) setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                    else setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                }
                .build()
            wm.enqueueUniqueWork(ONE_TIME, policy, work)
        }
    }

    /** The user deleted notebooks: move Drive's copies to the bin on the next sync. */
    fun notebooksDeleted(ids: List<String>) {
        val st = current ?: return rememberDeleted { it.copy(notebooks = it.notebooks + ids) }
        st.pendingDeletes += ids
        persist(st)
        requestSync(EDIT_DELAY_MS)
    }

    /** The user deleted folders or tags: other devices and Drive's library copy drop them too. */
    fun itemsDeleted(ids: Collection<String>) {
        val st = current ?: return rememberDeleted { it.copy(items = it.items + ids) }
        st.deletedItems += ids
        st.tombstones += ids
        persist(st)
        requestSync(EDIT_DELAY_MS)
    }

    /** Sync is off, but was on before: keep the delete for the next Connect. */
    private fun rememberDeleted(add: (DeletedWhileOff) -> DeletedWhileOff) {
        loadDeletes()?.let { saveDeletes(add(it)) }
    }

    // ---- Running ---------------------------------------------------------------------------

    enum class Outcome { DONE, RETRY_LATER }

    /** One sync run (from [SyncWorker]). */
    suspend fun runNow(): Outcome = runLock.withLock {
        val st = current ?: return Outcome.DONE
        _status.value = statusOf(st, running = true)
        try { try {
            var token = GoogleAuth.silentToken(app, st.account) ?: throw NeedsReconnect()
            val drive = DriveApi { token }
            val engine = SyncEngine(app, st, save = { persist(st) }) { done, total ->
                _status.value = statusOf(st, running = true).copy(doneBytes = done, totalBytes = total)
            }
            try {
                engine.run(drive)
            } catch (e: DriveAuthException) {
                // The token expired or was withdrawn: drop it, get a fresh one and go again.
                GoogleAuth.clearToken(app, token)
                token = GoogleAuth.silentToken(app, st.account) ?: throw NeedsReconnect()
                engine.run(drive)
            }
            _status.value = statusOf(st)
            Outcome.DONE
        } catch (e: NeedsReconnect) {
            st.lastError = "Google access ended. Connect again to keep syncing."
            persist(st)
            _status.value = statusOf(st, needsReconnect = true)
            Outcome.DONE
        } catch (e: DriveAuthException) {
            st.lastError = "Google access ended. Connect again to keep syncing."
            persist(st)
            _status.value = statusOf(st, needsReconnect = true)
            Outcome.DONE
        } catch (e: IOException) {
            Log.w("OpeninkSync", "Sync run failed", e)
            // Offline or a temporary Drive problem: WorkManager tries again later.
            st.lastError = if (e is DriveException) "Drive problem (${e.status}). Will try again." else "No connection. Will try again."
            persist(st)
            _status.value = statusOf(st)
            Outcome.RETRY_LATER
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.e("OpeninkSync", "Sync run failed", e)
            st.lastError = "Sync failed: ${e.message ?: e.javaClass.simpleName}"
            persist(st)
            _status.value = statusOf(st)
            Outcome.DONE
        } } finally {
            // Stopped part-way (Android stops background work when the tablet runs warm, or the
            // run was replaced): don't keep showing "Syncing…" until the next run.
            val s = _status.value
            if (s.running) _status.value = s.copy(running = false)
        }
    }

    private class NeedsReconnect : Exception()

    companion object {
        /** Wait this long after the last edit before syncing. */
        const val EDIT_DELAY_MS = 30_000L
        private const val ONE_TIME = "openink-sync"
        private const val PERIODIC = "openink-sync-periodic"
        private val networkOnly = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    }
}

/**
 * Runs one sync in the background (started by WorkManager, even if the app was closed). The run
 * moves to a foreground service (a quiet "Syncing with Google Drive" notification, which Android
 * only shows if it lasts over ~10 s): a plain background job is stopped part-way whenever the
 * tablet runs warm (thermal restriction), which left sync starting over and over.
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Google Drive sync", NotificationManager.IMPORTANCE_MIN))
        }
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_sync)
            .setContentTitle("Syncing with Google Drive")
            .setProgress(0, 0, true)
            .setOngoing(true)
            .setSilent(true)
            .build()
        return ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    override suspend fun doWork(): Result = coroutineScope {
        // Not allowed from the background on some runs (e.g. an ordinary, non-expedited job while
        // the app is closed): then it runs as a normal job, as before.
        runCatching { setForeground(getForegroundInfo()) }
            .onFailure { Log.i("OpeninkSync", "Sync runs as a background job: ${it.javaClass.simpleName}") }
        try {
            when ((applicationContext as OpeninkApp).sync.runNow()) {
                SyncManager.Outcome.DONE -> Result.success()
                SyncManager.Outcome.RETRY_LATER -> Result.retry()
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            Log.i("OpeninkSync", "Sync run stopped by the system (reason $stopReason); it runs again later")
            throw e
        }
    }

    private companion object {
        const val CHANNEL = "drive-sync"
        const val NOTIFICATION_ID = 7301
    }
}
