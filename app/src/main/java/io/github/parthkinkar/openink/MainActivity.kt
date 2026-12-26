package io.github.parthkinkar.openink

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.core.content.IntentCompat
import io.github.parthkinkar.openink.ui.PdfImportFlow
import io.github.parthkinkar.openink.ui.PdfImportRequest
import android.view.WindowManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import io.github.parthkinkar.openink.ui.EditorScreen
import io.github.parthkinkar.openink.ui.LibraryScreen
import io.github.parthkinkar.openink.ui.SettingsPanel
import io.github.parthkinkar.openink.ui.LibrarySettingsScreen
import io.github.parthkinkar.openink.ui.SettingsPage
import io.github.parthkinkar.openink.ui.OpeninkTheme
import io.github.parthkinkar.openink.ui.isDarkUi

class MainActivity : ComponentActivity() {

    /** PDFs another app shared with us or asked us to open, waiting to be imported. */
    private var incomingPdfs by mutableStateOf<List<Uri>>(emptyList())

    private fun takePdfs(intent: Intent?) {
        val uris = when (intent?.action) {
            Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE ->
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty().filterNotNull()
            Intent.ACTION_VIEW -> listOfNotNull(intent.data)
            else -> emptyList()
        }
        if (uris.isNotEmpty()) incomingPdfs = uris.distinct()
    }

    /** A task reminder was tapped: show the Tasks page. */
    private var openTasks by mutableStateOf(false)

    private fun takeTaskIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(io.github.parthkinkar.openink.tasks.TaskReminders.EXTRA_OPEN_TASKS, false) == true) {
            intent.removeExtra(io.github.parthkinkar.openink.tasks.TaskReminders.EXTRA_OPEN_TASKS)
            openTasks = true
        }
    }

    // Drive sync (if switched on): fetch other devices' changes on return, send ours on leaving.
    override fun onStart() {
        super.onStart()
        io.github.parthkinkar.openink.tasks.TaskFormat.use24h = android.text.format.DateFormat.is24HourFormat(this)
        (application as OpeninkApp).sync.requestSync(0)
        (application as OpeninkApp).todoist.onForeground()
        (application as OpeninkApp).focus.repost()
        (application as OpeninkApp).updates.autoCheckIfDue()
    }

    override fun onStop() {
        super.onStop()
        (application as OpeninkApp).sync.requestSync(0)
        (application as OpeninkApp).notesFolder.request(0)
        (application as OpeninkApp).todoist.onBackground()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        takePdfs(intent)
        takeTaskIntent(intent)
    }

    /**
     * Full screen ("immersive" mode): the status bar and navigation bar are hidden. Swiping in from
     * the top or bottom edge shows them for a moment, then they hide again by themselves.
     */
    private fun enterFullScreen() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Some system UI (keyboard, share sheet, permission prompts) can bring the bars back.
        if (hasFocus) enterFullScreen()
    }
    // Debug builds log the stylus's buttons here (see PenButtonLog); release builds skip it.
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        PenButtonLog.motion(ev, "touch")
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        PenButtonLog.motion(ev, "hover")
        return super.dispatchGenericMotionEvent(ev)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        PenButtonLog.key(event)
        if (StylusButtons.handle(event)) return true
        return super.dispatchKeyEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PenButtonLog.init(this)
        enableEdgeToEdge()
        // Draw into the camera cutout area too, like full-screen reading/writing apps.
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        enterFullScreen()
        // Only on a fresh start: after a restart Android re-delivers the same intent.
        if (savedInstanceState == null) { takePdfs(intent); takeTaskIntent(intent) }
        setContent {
            val app = application as OpeninkApp
            val settings by app.settings.state.collectAsState()
            // Colour palettes as the user edited them (pencil beside the swatches), for every screen.
            val palettes = remember { io.github.parthkinkar.openink.ui.Palettes(app.settings) }
            // Focus timer: "3 ×" on task rows, and the screen kept on while a timer runs (if set).
            io.github.parthkinkar.openink.ui.FocusKeepScreenOn()
            val focusCounts = io.github.parthkinkar.openink.ui.focusCounts()
            androidx.compose.runtime.CompositionLocalProvider(
                io.github.parthkinkar.openink.ui.LocalPalettes provides palettes,
                io.github.parthkinkar.openink.ui.LocalFocusCounts provides focusCounts,
            ) {
            OpeninkTheme(dark = isDarkUi(settings.theme), black = settings.pureBlack) {
                // The settings panel floats over whichever screen is open.
                var showSettings by rememberSaveable { mutableStateOf(false) }
                // The library's settings are a full-screen page with sub-pages (AI models).
                var settingsPage by rememberSaveable { mutableStateOf(SettingsPage.MAIN) }
                // Which category the full Settings opens at (null = the last one), and whether the
                // full Settings shows over an open notebook (its own gear opens the panel instead).
                var settingsAt by rememberSaveable { mutableStateOf<io.github.parthkinkar.openink.ui.SettingsCategory?>(null) }
                var fullSettings by rememberSaveable { mutableStateOf(false) }
                // Navigation: which folder the library shows, and which notebook (if any) is open.
                // rememberSaveable keeps both if Android restarts the app in the background.
                var folderId by rememberSaveable { mutableStateOf<String?>(null) }
                var openNotebookId by rememberSaveable { mutableStateOf<String?>(null) }

                // PDF import (library button or another app): import, then open the new notebook
                // (or, when several notebooks were made, show them in the library).
                var importRequest by remember { mutableStateOf<PdfImportRequest?>(null) }
                // Library → New → Import folder: the picked folder, and the library folder it goes into.
                var folderImport by remember { mutableStateOf<Pair<android.net.Uri, String?>?>(null) }
                val shared = incomingPdfs
                LaunchedEffect(shared) {
                    if (shared.isNotEmpty()) {
                        importRequest = PdfImportRequest(shared, folderId)
                        incomingPdfs = emptyList()
                    }
                }

                // From a task reminder: close what's open and show the Tasks page.
                LaunchedEffect(openTasks) {
                    if (openTasks) {
                        openNotebookId = null
                        showSettings = false
                        folderId = null
                        io.github.parthkinkar.openink.ui.TaskJump.openPage = io.github.parthkinkar.openink.ui.TaskViews.TODAY
                        openTasks = false
                    }
                }

                val notebookId = openNotebookId
                // Keeps the library's own saved state (page, search, tag filter, scroll spots) while
                // a notebook is open, so closing it returns to the view the user left.
                val libraryState = rememberSaveableStateHolder()
                // The app-wide Surface gives all text the theme's colour (light text in dark mode).
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Box(Modifier.fillMaxSize()) {
                    if (notebookId == null) {
                        libraryState.SaveableStateProvider("library") {
                            LibraryScreen(
                                folderId = folderId,
                                onOpenFolder = { folderId = it },
                                onOpenNotebook = { openNotebookId = it },
                                onOpenSettings = { settingsPage = SettingsPage.MAIN; settingsAt = null; showSettings = true },
                                onImportPdfs = { uris, folder -> importRequest = PdfImportRequest(uris, folder) },
                                onImportFolder = { tree, folder -> folderImport = tree to folder },
                                onOpenSettingsAt = { settingsPage = SettingsPage.MAIN; settingsAt = it; showSettings = true },
                            )
                        }
                    } else {
                        // key: switching notebooks (note picker) builds a fresh editor for the new one.
                        key(notebookId) {
                            EditorScreen(
                                notebookId = notebookId,
                                settings = settings,
                                onClose = { io.github.parthkinkar.openink.ui.NoteJump.clear(); openNotebookId = null },
                                onOpenSettings = { settingsPage = SettingsPage.MAIN; fullSettings = false; showSettings = true },
                                onOpenNotebook = { openNotebookId = it },
                                onOpenAiModels = {
                                    settingsPage = SettingsPage.MAIN; settingsAt = io.github.parthkinkar.openink.ui.SettingsCategory.AI
                                    fullSettings = true; showSettings = true
                                },
                                onOpenHandwritingSettings = {
                                    settingsPage = SettingsPage.MAIN; settingsAt = io.github.parthkinkar.openink.ui.SettingsCategory.HANDWRITING
                                    fullSettings = true; showSettings = true
                                },
                            )
                        }
                    }
                    importRequest?.let { request ->
                        PdfImportFlow(request) { result ->
                            importRequest = null
                            when {
                                result == null -> {}
                                result.openId != null -> openNotebookId = result.openId
                                else -> {
                                    openNotebookId = null
                                    folderId = result.folderId
                                }
                            }
                        }
                    }
                    folderImport?.let { (tree, into) ->
                        io.github.parthkinkar.openink.ui.FolderImportFlow(tree, into) { made ->
                            folderImport = null
                            if (made != null) { openNotebookId = null; folderId = made }
                        }
                    }
                    io.github.parthkinkar.openink.ui.SupportOnce(
                        settings, app.settings,
                        quiet = notebookId == null && !showSettings && importRequest == null && folderImport == null && incomingPdfs.isEmpty() && !openTasks,
                    )
                    io.github.parthkinkar.openink.ui.HoverNameHost()
                    if (showSettings) {
                        if (notebookId == null || fullSettings) {
                            LibrarySettingsScreen(
                                settings, app.settings, settingsPage,
                                onPage = { settingsPage = it },
                                onClose = { showSettings = false; fullSettings = false; settingsAt = null; settingsPage = SettingsPage.MAIN },
                                initialCategory = settingsAt,
                            )
                        } else {
                            SettingsPanel(
                                settings, app.settings, onClose = { showSettings = false },
                                onOpenAllSettings = { settingsAt = null; settingsPage = SettingsPage.MAIN; fullSettings = true },
                            )
                        }
                    }
                }
                }
            }
            }
        }
    }
}
