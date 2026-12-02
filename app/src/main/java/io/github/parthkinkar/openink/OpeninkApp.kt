package io.github.parthkinkar.openink

import android.app.Application
import io.github.parthkinkar.openink.settings.SettingsRepository
import io.github.parthkinkar.openink.storage.LibraryRepository
import io.github.parthkinkar.openink.storage.NotebookStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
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

    override fun onCreate() {
        super.onCreate()
        // Private app storage: other apps can't read it. Removed if the app is uninstalled
        // (Google Drive sync will be the backup).
        val root = File(filesDir, "library")
        notebookStore = NotebookStore(root)
        library = LibraryRepository(root, notebookStore, appScope)
        settings = SettingsRepository(this, appScope)
    }
}
