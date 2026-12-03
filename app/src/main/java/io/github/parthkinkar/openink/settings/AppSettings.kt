package io.github.parthkinkar.openink.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

enum class ThemeMode(val label: String) { SYSTEM("System"), LIGHT("Light"), DARK("Dark") }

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
    TEXT("Text"),
    IMAGE("Insert image"),
}

data class AppSettings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val toolbarPosition: ToolbarPosition = ToolbarPosition.TOP,
    /** Every tool, in the user's order. Tools added in a later app version are appended. */
    val toolOrder: List<ToolId> = ToolId.entries,
    val hiddenTools: Set<ToolId> = emptySet(),
    /** Recently opened notebooks, newest first (for the note picker). */
    val recentNotebooks: List<String> = emptyList(),
    /** After erasing with the eraser tool, the pen (or highlighter) comes back when the pen/finger lifts. */
    val eraserBackToPen: Boolean = true,
) {
    val visibleTools: List<ToolId> get() = toolOrder.filter { it !in hiddenTools }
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
    private val keyRecent = stringPreferencesKey("recent_notebooks")
    private val keyTools = stringPreferencesKey("tool_choices")
    private val keyEraserBack = booleanPreferencesKey("eraser_back_to_pen")

    private fun Preferences.toSettings(): AppSettings {
        val saved = this[keyOrder].orEmpty().split(',').mapNotNull { name -> ToolId.entries.firstOrNull { it.name == name } }
        val order = (saved + ToolId.entries.filter { it !in saved }).distinct()
        return AppSettings(
            theme = ThemeMode.entries.firstOrNull { it.name == this[keyTheme] } ?: ThemeMode.SYSTEM,
            toolbarPosition = ToolbarPosition.entries.firstOrNull { it.name == this[keyToolbar] } ?: ToolbarPosition.TOP,
            toolOrder = order,
            hiddenTools = this[keyHidden].orEmpty().split(',')
                .mapNotNull { name -> ToolId.entries.firstOrNull { it.name == name } }.toSet(),
            recentNotebooks = this[keyRecent].orEmpty().split(',').filter { it.isNotEmpty() },
            eraserBackToPen = this[keyEraserBack] ?: true,
        )
    }

    // The settings file is tiny; reading it once at start-up avoids a flash of the wrong theme.
    private val initialPrefs: Preferences = runBlocking(Dispatchers.IO) { store.data.first() }
    private val initial: AppSettings = initialPrefs.toSettings()

    /**
     * The editor's last pen colour, size, tool, eraser and lasso choices, as a small JSON text
     * (the editor turns it into its own types). Kept in memory and saved on every change.
     */
    var toolChoices: String = initialPrefs[keyTools].orEmpty()
        private set

    fun saveToolChoices(json: String) {
        if (json == toolChoices) return
        toolChoices = json
        save { it[keyTools] = json }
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

    fun setEraserBackToPen(on: Boolean) = save { it[keyEraserBack] = on }

    fun setToolOrder(order: List<ToolId>) = save { it[keyOrder] = order.joinToString(",") { t -> t.name } }

    /** Hides or shows a tool. The last visible tool can't be hidden. */
    fun setToolHidden(tool: ToolId, hidden: Boolean) {
        val current = state.value
        val next = if (hidden) current.hiddenTools + tool else current.hiddenTools - tool
        if (current.toolOrder.none { it !in next }) return
        save { it[keyHidden] = next.joinToString(",") { t -> t.name } }
    }

    fun resetToolbar() = save {
        it.remove(keyOrder)
        it.remove(keyHidden)
        it.remove(keyToolbar)
    }

    private fun save(change: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        scope.launch { store.edit(change) }
    }
}
