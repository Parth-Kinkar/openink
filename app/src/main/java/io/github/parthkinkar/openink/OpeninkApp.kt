package io.github.parthkinkar.openink

import android.app.Application
import io.github.parthkinkar.openink.ai.AiManager
import io.github.parthkinkar.openink.ai.models.ModelManager
import io.github.parthkinkar.openink.settings.SettingsRepository
import io.github.parthkinkar.openink.storage.LibraryRepository
import io.github.parthkinkar.openink.storage.NotebookStore
import io.github.parthkinkar.openink.sync.SyncManager
import io.github.parthkinkar.openink.update.UpdateManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import java.io.File

/**
 * Created once when the app process starts, before any screen. It holds the objects that live as
 * long as the app: the library and the notebook storage.
 */
class OpeninkApp : Application() {
    /** For background work that must finish even after a screen closes (e.g. a final save). */
    val appScope: CoroutineScope = MainScope()

    lateinit var notebookStore: NotebookStore
        private set
    lateinit var library: LibraryRepository
        private set
    lateinit var settings: SettingsRepository
        private set
    /** The to-do list (Openink's own; synced through Drive with the notes). */
    lateinit var tasks: io.github.parthkinkar.openink.storage.TaskStore
        private set

    /** Optional Google Drive sync (off until the user connects it in Settings). */
    lateinit var sync: SyncManager
        private set

    /** Optional copy of all notes in a folder the user picked. */
    lateinit var notesFolder: io.github.parthkinkar.openink.folder.NotesFolderManager
        private set

    /** Optional Todoist sync of the to-do list. */
    lateinit var todoist: io.github.parthkinkar.openink.tasks.TodoistManager
        private set

    /** The focus timer (runs on with the app closed: alarm + notification). */
    lateinit var focus: io.github.parthkinkar.openink.focus.FocusManager
        private set

    /** Handwriting recognition and search, on the tablet. */
    lateinit var ai: AiManager
        private set

    /** What connects the notes: links, key terms (Graph page, Related notes panel). */
    lateinit var graph: io.github.parthkinkar.openink.graph.GraphManager
        private set

    /** Optional AI models (summaries, explanations): downloads, imports, speed tests. */
    lateinit var models: ModelManager
        private set

    /** Optional cloud AI with the user's own key (Claude, Gemini); off without a key. */
    lateinit var cloud: io.github.parthkinkar.openink.ai.cloud.CloudAi
        private set

    /** Where each notebook was left (position, zoom, zoom lock); this tablet only. */
    lateinit var viewStates: io.github.parthkinkar.openink.storage.ViewStates
        private set

    /** What was open beside each notebook (side by side); this tablet only. */
    lateinit var splitStates: io.github.parthkinkar.openink.storage.SplitStates
        private set

    /** The last selections copied in Openink (clipboard panel); this tablet only. */
    lateinit var clipboard: io.github.parthkinkar.openink.storage.ClipboardHistory
        private set

    /** Audio recordings of notebooks: recording, playing, their lists. */
    lateinit var recordings: io.github.parthkinkar.openink.audio.RecordingManager
        private set

    /** New versions from GitHub: checked only on request, or daily if switched on. */
    lateinit var updates: UpdateManager
        private set

    override fun onCreate() {
        super.onCreate()
        // Private app storage: other apps can't read it. Removed if the app is uninstalled
        // (optional Google Drive sync is the backup).
        val root = File(filesDir, "library")
        notebookStore = NotebookStore(root)
        library = LibraryRepository(root, notebookStore, appScope)
        settings = SettingsRepository(this, appScope)
        tasks = io.github.parthkinkar.openink.storage.TaskStore(File(filesDir, "tasks.json"), appScope)
        io.github.parthkinkar.openink.canvas.TaskMarks.isDone = { id -> tasks.state.value.task(id)?.done == true }
        sync = SyncManager(this, appScope)
        updates = UpdateManager(this, settings, appScope)
        ai = AiManager(this, settings, library, notebookStore, appScope)
        graph = io.github.parthkinkar.openink.graph.GraphManager(this, library, notebookStore, ai, appScope)
        graph.store.onChanged = { sync.requestSync(SyncManager.EDIT_DELAY_MS) }
        models = ModelManager(this, settings, appScope)
        cloud = io.github.parthkinkar.openink.ai.cloud.CloudAi(this, settings)
        library.onChanged = { sync.requestSync(SyncManager.EDIT_DELAY_MS) }
        viewStates = io.github.parthkinkar.openink.storage.ViewStates(File(filesDir, "view_states.json"))
        splitStates = io.github.parthkinkar.openink.storage.SplitStates(File(filesDir, "split_states.json"))
        clipboard = io.github.parthkinkar.openink.storage.ClipboardHistory(File(filesDir, "clipboard"))
        appScope.launch(io.github.parthkinkar.openink.storage.DiskDispatcher) { clipboard.load() }
        todoist = io.github.parthkinkar.openink.tasks.TodoistManager(this, appScope)
        tasks.onChanged = {
            sync.requestSync(SyncManager.EDIT_DELAY_MS)
            if (!tasks.fromTodoist) todoist.request(io.github.parthkinkar.openink.tasks.TodoistManager.EDIT_DELAY_MS)
            io.github.parthkinkar.openink.tasks.TaskReminders.schedule(this, tasks.state.value)
        }
        io.github.parthkinkar.openink.tasks.TaskReminders.schedule(this, tasks.state.value)
        focus = io.github.parthkinkar.openink.focus.FocusManager(this, appScope)
        recordings = io.github.parthkinkar.openink.audio.RecordingManager(this, appScope)
        recordings.recover()
        notesFolder = io.github.parthkinkar.openink.folder.NotesFolderManager(this, appScope)
        library.onItemsDeleted = { ids -> sync.itemsDeleted(ids) }
        library.onNotebooksDeleted = { ids ->
            sync.notebooksDeleted(ids)
            tasks.unlinkNotebooks(ids)
            recordings.notebooksDeleted(ids)
            appScope.launch(io.github.parthkinkar.openink.storage.DiskDispatcher) { viewStates.remove(ids); splitStates.remove(ids); splitStates.save() }
        }
    }
}
