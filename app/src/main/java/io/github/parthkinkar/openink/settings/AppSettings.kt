package io.github.parthkinkar.openink.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import io.github.parthkinkar.openink.model.NotebookKind
import io.github.parthkinkar.openink.model.PageStyle
import io.github.parthkinkar.openink.model.PageTemplate
import io.github.parthkinkar.openink.storage.PageStyleJson
import org.json.JSONObject

enum class ThemeMode(val label: String) { SYSTEM("System"), LIGHT("Light"), DARK("Dark") }

/** How the library shows folders and notebooks. */
enum class LibraryView { GRID, LIST }

/**
 * How sharp imported PDF pages are in Drive's PDF copies (they're embedded as pictures: Android
 * can't copy another PDF's pages as they are). Ink, text and shapes stay sharp at every level.
 */
enum class DrivePdfQuality(val label: String, val dpi: Int) {
    FULL("Full", 216), SMALLER("Smaller", 150), SMALLEST("Smallest", 110);
    /** Pixels per PDF point (72 points = 1 inch). */
    val pxPerPt get() = dpi / 72f
}

/** Library sort order (folders and notebooks are sorted separately, folders first). */
enum class LibrarySort(val label: String) {
    MODIFIED("Date modified"),
    CREATED("Date created"),
    NAME_ASC("Name (A–Z)"),
    NAME_DESC("Name (Z–A)"),
    /** The hand-made order (press and hold a card, then drag). */
    CUSTOM("Custom"),
}

/** What tapping the page with two or three fingers does. */
enum class TapAction(val label: String) {
    UNDO("Undo"),
    REDO("Redo"),
    LAST_TOOL("Last tool"),
    ERASER("Eraser on/off"),
    NIGHT("Night mode on/off"),
    BACK("Back to the last place"),
    FORWARD("Forward again"),
    NONE("Nothing"),
}

enum class ToolbarPosition(val label: String) { TOP("Top"), BOTTOM("Bottom"), LEFT("Left"), RIGHT("Right") }

/**
 * Every button that can appear in the tools part of the editor toolbar. New tools get added here;
 * users can reorder and hide them in Settings. [label] is shown in the settings list.
 */
enum class ToolId(val label: String) {
    PEN("Pen"),
    HIGHLIGHTER("Highlighter"),
    ERASER("Eraser"),
    LASSO("Lasso select"),
    SHAPE("Shapes"),
    TAPE("Tape"),
    TEXT("Text"),
    IMAGE("Insert image"),
    LASER("Laser pointer"),
    STICKY("Sticky note"),
    RULER("Ruler"),
    CLIPBOARD("Clipboard"),
    TABLE("Table"),
    SPACE("Insert space"),
    ELEMENTS("Stickers and elements"),
}

data class AppSettings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val toolbarPosition: ToolbarPosition = ToolbarPosition.TOP,
    /** Every tool, in the user's order. Tools added in a later app version are appended. */
    val toolOrder: List<ToolId> = ToolId.entries,
    val hiddenTools: Set<ToolId> = emptySet(),
    /** Reset was pressed: the editor still has to put Undo and Redo, which aren't in Settings, back in their places. */
    val toolbarReset: Boolean = false,
    /** Recently opened notebooks, newest first (for the note picker). */
    val recentNotebooks: List<String> = emptyList(),
    /** Starred in the template library, in the order they were starred. */
    val favouriteTemplates: List<PageTemplate> = emptyList(),
    /** Looks used last (one per template, newest first), without a paper size. */
    val recentLooks: List<PageStyle> = emptyList(),
    /** After erasing with the eraser tool, the pen (or highlighter) comes back when the pen/finger lifts. */
    val eraserBackToPen: Boolean = true,
    /** The partial eraser gets bigger while the pen moves fast. */
    val eraserGrows: Boolean = false,
    /** Scribbling over writing with the pen erases it (off by default). */
    val scribbleToErase: Boolean = false,
    /** The pen's width follows how hard it's pressed. */
    val penPressure: Boolean = true,
    /** The highlighter draws a straight line from where it starts to where the pen is. */
    val straightHighlighter: Boolean = false,
    /** Holding the pen still at the end of a nearly straight line makes it straight (pen and highlighter). */
    val holdToStraighten: Boolean = true,
    /** A quick pen tap on a link of an imported PDF opens it (view-only: always). */
    val penOpensLinks: Boolean = true,
    /** One tap on anything linked opens the link; off: while editing, a tap on the badge shows the link first. */
    val tapOpensLinks: Boolean = true,
    /** How much the pen's shakes are evened out: 0 (off) to 10. */
    val penSmoothing: Int = 0,
    /** Addresses the user marked "Not a link" (as Links.key), on this tablet. */
    val ignoredLinks: Set<String> = emptySet(),
    /** Tapping the page with two or three fingers does [twoFingerTap] / [threeFingerTap]. */
    val fingerTaps: Boolean = true,
    /** Two quick taps with a finger switch between the whole page and its full width (while fingers scroll). */
    val doubleTapZoom: Boolean = true,
    val twoFingerTap: TapAction = TapAction.UNDO,
    val threeFingerTap: TapAction = TapAction.REDO,
    /** The tablet doesn't dim or lock while a notebook is open. */
    val keepScreenOn: Boolean = false,
    /** Holding the pen over a notebook or page shows a larger picture of it. */
    val hoverPreviews: Boolean = true,
    /** A dot under the hovering pen: the ink's colour and width, or the eraser's size. */
    val hoverDot: Boolean = true,
    /** Hovering over a tool shows its settings bar; over Back, the recent and all notebooks. */
    val hoverTools: Boolean = false,
    val hoverNotebooks: Boolean = false,
    /** Every opened notebook gets a tab; the strip shows from two on. */
    val notebookTabs: Boolean = true,
    /** The handle at the edge that flies through a long notebook. */
    val fastScroll: Boolean = true,
    /** Its side; null: right, or left while the toolbar is on the right. */
    val fastScrollLeft: Boolean? = null,
    /** How long the pen rests over something before it opens, in ms (also button names and previews). */
    val hoverDelayMs: Int = 500,
    /** Night mode also darkens inserted pictures (off: they keep their real colours). */
    val nightInvertPictures: Boolean = false,
    /** Night mode shows light paper, and the area around the pages, pure black instead of dark grey. */
    val nightBlackPaper: Boolean = false,
    /** The dark app theme on true black instead of charcoal. */
    val pureBlack: Boolean = false,
    /** Handwriting recognition and search (a model is downloaded from Google when switched on). */
    val handwritingOn: Boolean = false,
    /** Language tag of the handwriting model, e.g. "en-US". */
    val handwritingLanguage: String = "en-US",
    /** With recognition on: also find the printed text in imported PDFs. */
    val pdfTextOn: Boolean = true,
    /** Ask GitHub once a day whether a newer version exists. */
    val autoUpdateCheck: Boolean = false,
    /** The newer release found by the last check (JSON, see update/UpdateManager), or empty. */
    val foundUpdate: String = "",
    /** A version the user chose to skip: no dot for it. */
    val skippedUpdate: String = "",
    /** The Ko-fi pop-up was shown (once ever, after an update). */
    val supportShown: Boolean = false,
    /** The New Year message was shown (see [io.github.parthkinkar.openink.ui.SupportOnce]). */
    val newYearShown: Boolean = false,
    val libraryView: LibraryView = LibraryView.GRID,
    val librarySort: LibrarySort = LibrarySort.MODIFIED,
    /** The library's sidebar is folded into the narrow rail (wide screens; narrow ones always use the rail). */
    val sidebarCollapsed: Boolean = false,
    /** All notebooks is grouped by folder (notebooks without a folder first), each group in [librarySort] order. */
    val notebooksByFolder: Boolean = true,
    /** Model chosen for summaries on the AI models page (catalogue id or "import:<id>"); empty = the recommended one. */
    val summaryModel: String = "",
    /** AI model downloads may use mobile data too (off: Wi-Fi only). */
    val modelsMobileData: Boolean = false,
    /** What writes summaries and explanations: "local" (the on-device model) or a cloud provider's name (CLAUDE, GEMINI). */
    val aiEngine: String = "local",
    /** Model chosen for each cloud provider (empty = its default). */
    val claudeModel: String = "",
    val geminiModel: String = "",
    /** Cloud AI also gets a picture of the page (reads handwriting and drawings better). */
    val cloudSendPicture: Boolean = false,
    /** Cloud providers the user agreed to send notes to (asked once each). */
    val cloudConsent: Set<String> = emptySet(),
    /** Drive's PDF copies show the page template (paper colour, lines, grid, dots); off = plain white pages. */
    val drivePdfTemplate: Boolean = true,
    /** The sound of audio recordings goes to Drive too (off: only their list does). */
    val driveRecordings: Boolean = false,
    /** Playing a recording jumps over its quiet parts (the button in the player). */
    val skipSilence: Boolean = false,
    /** Opening a PDF offers to edit that file instead of importing a copy. */
    val editOriginalPdfs: Boolean = false,
    /** Sharpness of imported PDF pages in Drive's PDF copies. */
    val drivePdfQuality: DrivePdfQuality = DrivePdfQuality.FULL,
    /**
     * Colour palettes the user edited (pencil button beside a palette), by palette name, as ARGB
     * colours in order. A palette that isn't here shows its default colours. This tablet only.
     */
    val palettes: Map<String, List<Int>> = emptyMap(),
    /** The last colours chosen in the colour picker, newest first, as solid ARGB. This tablet only. */
    val recentColors: List<Int> = emptyList(),
) {
    val fastScrollOnLeft: Boolean get() = fastScrollLeft ?: (toolbarPosition == ToolbarPosition.RIGHT)
    val visibleTools: List<ToolId> get() = toolOrder.filter { it !in hiddenTools }

    fun cloudModel(provider: io.github.parthkinkar.openink.ai.cloud.CloudProvider) = when (provider) {
        io.github.parthkinkar.openink.ai.cloud.CloudProvider.CLAUDE -> claudeModel
        io.github.parthkinkar.openink.ai.cloud.CloudProvider.GEMINI -> geminiModel
    }
}

private val Context.settingsStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/**
 * App settings, saved with Jetpack DataStore (a small file in the app's private storage).
 * [state] always holds the current settings; setters save in the background.
 */
class SettingsRepository(context: Context, private val scope: CoroutineScope) {

    private val store = context.applicationContext.settingsStore

    private val keyTheme = stringPreferencesKey("theme")
    private val keyToolbar = stringPreferencesKey("toolbar_position")
    private val keyOrder = stringPreferencesKey("tool_order")
    private val keyHidden = stringPreferencesKey("hidden_tools")
    private val keyToolbarReset = booleanPreferencesKey("toolbar_reset")
    private val keyRecent = stringPreferencesKey("recent_notebooks")
    private val keyTools = stringPreferencesKey("tool_choices")
    private val keyPenLinks = booleanPreferencesKey("pen_opens_links")
    private val keyTapLinks = booleanPreferencesKey("tap_opens_links")
    private val keyEraserBack = booleanPreferencesKey("eraser_back_to_pen")
    private val keyEraserGrows = booleanPreferencesKey("eraser_grows")
    private val keyScribble = booleanPreferencesKey("scribble_to_erase")
    private val keyPenPressure = booleanPreferencesKey("pen_pressure")
    private val keyStraightHighlighter = booleanPreferencesKey("straight_highlighter")
    private val keyHoldStraight = booleanPreferencesKey("hold_to_straighten")
    private val keyPenSmoothing = androidx.datastore.preferences.core.intPreferencesKey("pen_smoothing")
    private val keyIgnoredLinks = stringPreferencesKey("ignored_links")
    private val keyDoubleTapZoom = booleanPreferencesKey("double_tap_zoom")
    private val keyFingerTaps = booleanPreferencesKey("finger_taps")
    private val keyTwoFingerTap = stringPreferencesKey("two_finger_tap")
    private val keyThreeFingerTap = stringPreferencesKey("three_finger_tap")
    private val keyKeepScreenOn = booleanPreferencesKey("keep_screen_on")
    private val keyHoverPreviews = booleanPreferencesKey("hover_previews")
    private val keyHoverDot = booleanPreferencesKey("hover_dot")
    private val keyHoverTools = booleanPreferencesKey("hover_tools")
    private val keyNotebookTabs = booleanPreferencesKey("notebook_tabs")
    private val keyFastScroll = booleanPreferencesKey("fast_scroll")
    private val keyFastScrollLeft = booleanPreferencesKey("fast_scroll_left")
    private val keyHoverNotebooks = booleanPreferencesKey("hover_notebooks")
    private val keyHoverDelay = androidx.datastore.preferences.core.intPreferencesKey("hover_delay_ms")
    private val keyNightPictures = booleanPreferencesKey("night_invert_pictures")
    private val keyNightBlack = booleanPreferencesKey("night_black_paper")
    private val keyPureBlack = booleanPreferencesKey("pure_black")
    private val keyHandwriting = booleanPreferencesKey("ai_handwriting")
    private val keyLanguage = stringPreferencesKey("ai_language")
    private val keyPdfText = booleanPreferencesKey("ai_pdf_text")
    private val keyAutoUpdate = booleanPreferencesKey("auto_update_check")
    private val keyFoundUpdate = stringPreferencesKey("found_update")
    private val keySkippedUpdate = stringPreferencesKey("skipped_update")
    private val keySupportShown = booleanPreferencesKey("support_shown")
    private val keyNewYearShown = booleanPreferencesKey("new_year_2027_shown")
    private val keyLastUpdateCheck = longPreferencesKey("last_update_check")
    private val keyNewPagesStyle = stringPreferencesKey("new_pages_style")
    private val keyNewCanvasStyle = stringPreferencesKey("new_canvas_style")
    private val keyLibraryView = stringPreferencesKey("library_view")
    private val keyLibrarySort = stringPreferencesKey("library_sort")
    private val keySidebarCollapsed = booleanPreferencesKey("library_sidebar_collapsed")
    private val keyNotebooksByFolder = booleanPreferencesKey("library_notebooks_by_folder")
    private val keySummaryModel = stringPreferencesKey("ai_summary_model")
    private val keyModelsMobileData = booleanPreferencesKey("ai_models_mobile_data")
    private val keyAiEngine = stringPreferencesKey("ai_engine")
    private val keyClaudeModel = stringPreferencesKey("ai_claude_model")
    private val keyGeminiModel = stringPreferencesKey("ai_gemini_model")
    private val keyCloudPicture = booleanPreferencesKey("ai_cloud_picture")
    private val keyCloudConsent = stringPreferencesKey("ai_cloud_consent")
    private val keyDriveRecordings = booleanPreferencesKey("drive_recordings")
    private val keyEditOriginalPdfs = booleanPreferencesKey("edit_original_pdfs")
    private val keySkipSilence = booleanPreferencesKey("skip_silence")
    private val keyDrivePdfTemplate = booleanPreferencesKey("drive_pdf_template")
    private val keyDrivePdfQuality = stringPreferencesKey("drive_pdf_quality")
    private val keyFavouriteTemplates = stringPreferencesKey("favourite_templates")
    private val keyRecentLooks = stringPreferencesKey("recent_looks")
    private val keyPalettes = stringPreferencesKey("palettes")
    private val keyRecentColors = stringPreferencesKey("recent_colors")

    private fun readTemplates(names: String?) = names.orEmpty().split(',').mapNotNull { n -> PageTemplate.entries.firstOrNull { it.name == n } }

    private fun readLooks(json: String?): List<PageStyle> = runCatching {
        val a = org.json.JSONArray(json ?: return emptyList())
        List(a.length()) { PageStyleJson.read(a.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    private fun readPalettes(json: String?): Map<String, List<Int>> = runCatching {
        val o = JSONObject(json ?: return emptyMap())
        o.keys().asSequence().associateWith { k ->
            val a = o.getJSONArray(k)
            List(a.length()) { a.getLong(it).toInt() }
        }.filterValues { it.isNotEmpty() }
    }.getOrDefault(emptyMap())

    private fun Preferences.toSettings(): AppSettings {
        val saved = this[keyOrder].orEmpty().split(',').mapNotNull { name -> ToolId.entries.firstOrNull { it.name == name } }
        val order = (saved + ToolId.entries.filter { it !in saved }).distinct()
        return AppSettings(
            theme = ThemeMode.entries.firstOrNull { it.name == this[keyTheme] } ?: ThemeMode.SYSTEM,
            toolbarPosition = ToolbarPosition.entries.firstOrNull { it.name == this[keyToolbar] } ?: ToolbarPosition.TOP,
            toolOrder = order,
            toolbarReset = this[keyToolbarReset] ?: false,
            hiddenTools = this[keyHidden].orEmpty().split(',')
                .mapNotNull { name -> ToolId.entries.firstOrNull { it.name == name } }.toSet(),
            recentNotebooks = this[keyRecent].orEmpty().split(',').filter { it.isNotEmpty() },
            favouriteTemplates = readTemplates(this[keyFavouriteTemplates]),
            recentLooks = readLooks(this[keyRecentLooks]),
            eraserBackToPen = this[keyEraserBack] ?: true,
            eraserGrows = this[keyEraserGrows] ?: false,
            scribbleToErase = this[keyScribble] ?: false,
            penPressure = this[keyPenPressure] ?: true,
            straightHighlighter = this[keyStraightHighlighter] ?: false,
            holdToStraighten = this[keyHoldStraight] ?: true,
            penOpensLinks = this[keyPenLinks] ?: true,
            tapOpensLinks = this[keyTapLinks] ?: true,
            penSmoothing = (this[keyPenSmoothing] ?: 0).coerceIn(0, 10),
            ignoredLinks = this[keyIgnoredLinks].orEmpty().split('\n').filter { it.isNotEmpty() }.toSet(),
            fingerTaps = this[keyFingerTaps] ?: true,
            doubleTapZoom = this[keyDoubleTapZoom] ?: true,
            twoFingerTap = TapAction.entries.firstOrNull { it.name == this[keyTwoFingerTap] } ?: TapAction.UNDO,
            threeFingerTap = TapAction.entries.firstOrNull { it.name == this[keyThreeFingerTap] } ?: TapAction.REDO,
            keepScreenOn = this[keyKeepScreenOn] ?: false,
            hoverPreviews = this[keyHoverPreviews] ?: true,
            hoverDot = this[keyHoverDot] ?: true,
            hoverTools = this[keyHoverTools] ?: false,
            hoverNotebooks = this[keyHoverNotebooks] ?: false,
            notebookTabs = this[keyNotebookTabs] ?: true,
            fastScroll = this[keyFastScroll] ?: true,
            fastScrollLeft = this[keyFastScrollLeft],
            hoverDelayMs = (this[keyHoverDelay] ?: 500).coerceIn(100, 1500),
            nightInvertPictures = this[keyNightPictures] ?: false,
            nightBlackPaper = this[keyNightBlack] ?: false,
            pureBlack = this[keyPureBlack] ?: false,
            handwritingOn = this[keyHandwriting] ?: false,
            handwritingLanguage = this[keyLanguage] ?: "en-US",
            pdfTextOn = this[keyPdfText] ?: true,
            autoUpdateCheck = this[keyAutoUpdate] ?: false,
            foundUpdate = this[keyFoundUpdate].orEmpty(),
            skippedUpdate = this[keySkippedUpdate].orEmpty(),
            supportShown = this[keySupportShown] ?: false,
            newYearShown = this[keyNewYearShown] ?: false,
            libraryView = LibraryView.entries.firstOrNull { it.name == this[keyLibraryView] } ?: LibraryView.GRID,
            librarySort = LibrarySort.entries.firstOrNull { it.name == this[keyLibrarySort] } ?: LibrarySort.MODIFIED,
            sidebarCollapsed = this[keySidebarCollapsed] ?: false,
            notebooksByFolder = this[keyNotebooksByFolder] ?: true,
            summaryModel = this[keySummaryModel].orEmpty(),
            modelsMobileData = this[keyModelsMobileData] ?: false,
            aiEngine = this[keyAiEngine] ?: "local",
            claudeModel = this[keyClaudeModel].orEmpty(),
            geminiModel = this[keyGeminiModel].orEmpty(),
            cloudSendPicture = this[keyCloudPicture] ?: false,
            cloudConsent = this[keyCloudConsent].orEmpty().split(',').filter { it.isNotEmpty() }.toSet(),
            driveRecordings = this[keyDriveRecordings] ?: false,
            editOriginalPdfs = this[keyEditOriginalPdfs] ?: false,
            skipSilence = this[keySkipSilence] ?: false,
            drivePdfTemplate = this[keyDrivePdfTemplate] ?: true,
            drivePdfQuality = DrivePdfQuality.entries.firstOrNull { it.name == this[keyDrivePdfQuality] } ?: DrivePdfQuality.FULL,
            palettes = readPalettes(this[keyPalettes]),
            recentColors = this[keyRecentColors].orEmpty().split(',').mapNotNull { it.toLongOrNull()?.toInt() },
        )
    }

    // The settings file is tiny; reading it once at start-up avoids a flash of the wrong theme.
    private val initialPrefs: Preferences = runBlocking(Dispatchers.IO) { store.data.first() }
    private val initial: AppSettings = initialPrefs.toSettings()

    /**
     * The editor's last pen colour, size, tool, eraser and lasso choices, as a small JSON text
     * (the editor turns it into its own types). Kept in memory and saved on every change.
     */
    val toolChoices: String get() = _toolJson.value
    private val _toolJson = MutableStateFlow(initialPrefs[keyTools].orEmpty())
    val toolJson: StateFlow<String> = _toolJson.asStateFlow()

    /** Goes up when a saved set replaced the tool choices: an open editor then starts again with them. */
    private val _toolsReplaced = MutableStateFlow(0)
    val toolsReplaced: StateFlow<Int> = _toolsReplaced.asStateFlow()

    fun saveToolChoices(json: String) {
        if (json == toolChoices) return
        _toolJson.value = json
        save { it[keyTools] = json }
    }

    /** Everything saved, by key name (for [SettingsSet]). */
    suspend fun raw(): Map<String, Any?> = store.data.first().asMap().mapKeys { it.key.name }

    /** Replaces the settings with a saved set's. What it doesn't know, and what stays on each device, isn't touched. */
    suspend fun useSet(set: SettingsSet) {
        val tools = set.toolsOver(toolChoices)
        if (tools != null) {
            _toolJson.value = tools
            _toolsReplaced.value++
        }
        for (kind in NotebookKind.entries) {
            val key = styleKey(kind).name
            if (key in set.settings) newStyles[kind] = readStyle(kind, set.settings[key] as? String)
        }
        store.edit {
            for ((name, value) in set.settings) when (SettingsSet.SAVED[name]) {
                SettingsSet.Kind.TEXT -> it.put(stringPreferencesKey(name), value as? String)
                SettingsSet.Kind.SWITCH -> it.put(booleanPreferencesKey(name), value as? Boolean)
                SettingsSet.Kind.NUMBER -> it.put(androidx.datastore.preferences.core.intPreferencesKey(name), value as? Int)
                null -> Unit
            }
            if (tools != null) it[keyTools] = tools
        }
    }

    private fun <T> androidx.datastore.preferences.core.MutablePreferences.put(key: Preferences.Key<T>, value: T?) {
        if (value == null) remove(key) else this[key] = value
    }

    private fun styleKey(kind: NotebookKind) = if (kind == NotebookKind.PAGES) keyNewPagesStyle else keyNewCanvasStyle

    /** Last layout of each notebook kind, as chosen in the New notebook dialog. */
    private val newStyles: MutableMap<NotebookKind, PageStyle> = NotebookKind.entries.associateWith { kind ->
        readStyle(kind, initialPrefs[styleKey(kind)])
    }.toMutableMap()

    private fun readStyle(kind: NotebookKind, json: String?): PageStyle =
        json?.let { runCatching { PageStyleJson.read(JSONObject(it)) }.getOrNull() }
            // First notebook ever: ruled pages, a blank canvas (the dialog's old defaults).
            ?: PageStyle(template = if (kind == NotebookKind.PAGES) PageTemplate.RULED else PageTemplate.BLANK)

    /** The layout the New notebook dialog starts with for [kind]: the one used last time. */
    fun newNotebookStyle(kind: NotebookKind): PageStyle = newStyles.getValue(kind)

    fun saveNewNotebookStyle(kind: NotebookKind, style: PageStyle) {
        if (newStyles[kind] == style) return
        newStyles[kind] = style
        val json = PageStyleJson.write(style, JSONObject()).toString()
        save { it[styleKey(kind)] = json }
    }

    fun setFavouriteTemplate(template: PageTemplate, on: Boolean) = save {
        val others = readTemplates(it[keyFavouriteTemplates]) - template
        it[keyFavouriteTemplates] = (if (on) others + template else others).joinToString(",") { t -> t.name }
    }

    /** Remembers the look of a page or canvas that was just set, for "Favourites and recent". */
    fun noteLookUsed(style: PageStyle) = save {
        // One of the user's own keeps its size: it's part of it.
        val look = if (style.own.isEmpty()) style.onSizeOf(PageStyle()) else style
        val looks = (listOf(look) + readLooks(it[keyRecentLooks]).filter { l -> l.template != style.template || l.own != style.own }).take(8)
        it[keyRecentLooks] = org.json.JSONArray(looks.map { l -> PageStyleJson.write(l, JSONObject()) }).toString()
    }

    /** Remembers that a notebook was just opened (most recent first, up to 12). */
    fun noteOpened(id: String) {
        val list = (listOf(id) + state.value.recentNotebooks.filter { it != id }).take(12)
        save { it[keyRecent] = list.joinToString(",") }
    }

    val state: StateFlow<AppSettings> = store.data
        .map { it.toSettings() }
        .stateIn(scope, SharingStarted.Eagerly, initial)

    fun setTheme(mode: ThemeMode) = save { it[keyTheme] = mode.name }

    fun setToolbarPosition(position: ToolbarPosition) = save { it[keyToolbar] = position.name }

    fun setPenOpensLinks(on: Boolean) = save { it[keyPenLinks] = on }
    fun setTapOpensLinks(on: Boolean) = save { it[keyTapLinks] = on }
    fun setEraserBackToPen(on: Boolean) = save { it[keyEraserBack] = on }
    fun setEraserGrows(on: Boolean) = save { it[keyEraserGrows] = on }

    fun setScribbleToErase(on: Boolean) = save { it[keyScribble] = on }

    fun setPenPressure(on: Boolean) = save { it[keyPenPressure] = on }

    fun setStraightHighlighter(on: Boolean) = save { it[keyStraightHighlighter] = on }

    fun setHoldToStraighten(on: Boolean) = save { it[keyHoldStraight] = on }

    fun setPenSmoothing(level: Int) = save { it[keyPenSmoothing] = level.coerceIn(0, 10) }

    /** "Not a link" for one address ([key] = Links.key). */
    fun ignoreLink(key: String) = save { it[keyIgnoredLinks] = (it[keyIgnoredLinks].orEmpty().split('\n').filter(String::isNotEmpty) + key).distinct().joinToString("\n") }

    fun clearIgnoredLinks() = save { it.remove(keyIgnoredLinks) }

    fun setDoubleTapZoom(on: Boolean) = save { it[keyDoubleTapZoom] = on }

    fun setFingerTaps(on: Boolean) = save { it[keyFingerTaps] = on }

    fun setTwoFingerTap(action: TapAction) = save { it[keyTwoFingerTap] = action.name }

    fun setThreeFingerTap(action: TapAction) = save { it[keyThreeFingerTap] = action.name }

    fun setKeepScreenOn(on: Boolean) = save { it[keyKeepScreenOn] = on }
    fun setHoverPreviews(on: Boolean) = save { it[keyHoverPreviews] = on }
    fun setHoverDot(on: Boolean) = save { it[keyHoverDot] = on }
    fun setHoverTools(on: Boolean) = save { it[keyHoverTools] = on }
    fun setNotebookTabs(on: Boolean) = save { it[keyNotebookTabs] = on }
    fun setFastScroll(on: Boolean) = save { it[keyFastScroll] = on }
    fun setFastScrollLeft(left: Boolean) = save { it[keyFastScrollLeft] = left }
    fun setHoverNotebooks(on: Boolean) = save { it[keyHoverNotebooks] = on }
    fun setHoverDelay(ms: Int) = save { it[keyHoverDelay] = ms.coerceIn(100, 1500) }

    fun setNightInvertPictures(on: Boolean) = save { it[keyNightPictures] = on }

    fun setPureBlack(on: Boolean) = save { it[keyPureBlack] = on }
    fun setNightBlackPaper(on: Boolean) = save { it[keyNightBlack] = on }

    fun setHandwritingOn(on: Boolean) = save { it[keyHandwriting] = on }

    fun setHandwritingLanguage(tag: String) = save { it[keyLanguage] = tag }

    fun setPdfTextOn(on: Boolean) = save { it[keyPdfText] = on }

    fun setAutoUpdateCheck(on: Boolean) = save { it[keyAutoUpdate] = on }

    fun setFoundUpdate(json: String?) = save { if (json == null) it.remove(keyFoundUpdate) else it[keyFoundUpdate] = json }

    fun setSupportShown() = save { it[keySupportShown] = true }

    /** The New Year message mentions Ko-fi too, so it stands in for that pop-up. */
    fun setNewYearShown() = save { it[keyNewYearShown] = true; it[keySupportShown] = true }

    fun setSkippedUpdate(version: String?) = save { if (version == null) it.remove(keySkippedUpdate) else it[keySkippedUpdate] = version }

    /** When GitHub last answered an update check (ms). */
    @Volatile
    var lastUpdateCheck: Long = initialPrefs[keyLastUpdateCheck] ?: 0L
        private set

    fun noteUpdateCheck(time: Long) {
        lastUpdateCheck = time
        save { it[keyLastUpdateCheck] = time }
    }

    fun setSummaryModel(id: String) = save { it[keySummaryModel] = id }


    fun setModelsMobileData(on: Boolean) = save { it[keyModelsMobileData] = on }

    fun setAiEngine(engine: String) = save { it[keyAiEngine] = engine }

    fun setCloudModel(provider: io.github.parthkinkar.openink.ai.cloud.CloudProvider, id: String) = save {
        it[if (provider == io.github.parthkinkar.openink.ai.cloud.CloudProvider.CLAUDE) keyClaudeModel else keyGeminiModel] = id
    }

    fun setCloudSendPicture(on: Boolean) = save { it[keyCloudPicture] = on }
    fun setDriveRecordings(on: Boolean) = save { it[keyDriveRecordings] = on }
    fun setEditOriginalPdfs(on: Boolean) = save { it[keyEditOriginalPdfs] = on }
    fun setSkipSilence(on: Boolean) = save { it[keySkipSilence] = on }
    fun setDrivePdfTemplate(on: Boolean) = save { it[keyDrivePdfTemplate] = on }

    fun setDrivePdfQuality(quality: DrivePdfQuality) = save { it[keyDrivePdfQuality] = quality.name }

    /** Saves an edited palette ([colors] as ARGB, in order); null goes back to its default colours. */
    fun setPalette(name: String, colors: List<Int>?) = save {
        val all = readPalettes(it[keyPalettes]).toMutableMap()
        if (colors.isNullOrEmpty()) all.remove(name) else all[name] = colors
        val o = JSONObject()
        all.forEach { (k, v) -> o.put(k, org.json.JSONArray(v.map { c -> c.toLong() and 0xFFFFFFFFL })) }
        it[keyPalettes] = o.toString()
    }

    fun setRecentColors(colors: List<Int>) = save { it[keyRecentColors] = colors.joinToString(",") { c -> (c.toLong() and 0xFFFFFFFFL).toString() } }

    fun addCloudConsent(provider: String) = save {
        it[keyCloudConsent] = (it[keyCloudConsent].orEmpty().split(',').filter(String::isNotEmpty) + provider).distinct().joinToString(",")
    }

    fun setLibraryView(view: LibraryView) = save { it[keyLibraryView] = view.name }
    fun setSidebarCollapsed(collapsed: Boolean) = save { it[keySidebarCollapsed] = collapsed }
    fun setNotebooksByFolder(byFolder: Boolean) = save { it[keyNotebooksByFolder] = byFolder }

    fun setLibrarySort(sort: LibrarySort) = save { it[keyLibrarySort] = sort.name }

    fun setToolOrder(order: List<ToolId>) = save { it[keyOrder] = order.joinToString(",") { t -> t.name } }

    /** Hides or shows a tool. The last visible tool can't be hidden. */
    fun setToolHidden(tool: ToolId, hidden: Boolean) {
        val current = state.value
        val next = if (hidden) current.hiddenTools + tool else current.hiddenTools - tool
        if (current.toolOrder.none { it !in next }) return
        save { it[keyHidden] = next.joinToString(",") { t -> t.name } }
    }

    /** Saves the tool order and which tools are hidden together, as the toolbar changes them. */
    fun setTools(order: List<ToolId>, hidden: Set<ToolId>) = save {
        it[keyOrder] = order.joinToString(",") { t -> t.name }
        it[keyHidden] = hidden.joinToString(",") { t -> t.name }
    }

    fun resetToolbar() = save {
        it.remove(keyOrder)
        it.remove(keyHidden)
        it.remove(keyToolbar)
        it[keyToolbarReset] = true
    }

    fun toolbarResetDone() = save { it.remove(keyToolbarReset) }

    private fun save(change: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        scope.launch { store.edit(change) }
    }
}
