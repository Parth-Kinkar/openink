package io.github.parthkinkar.openink.settings

import android.os.Build
import android.provider.Settings
import android.util.Log
import io.github.parthkinkar.openink.OpeninkApp
import io.github.parthkinkar.openink.focus.FocusSettings
import io.github.parthkinkar.openink.storage.DiskDispatcher
import io.github.parthkinkar.openink.storage.writeAtomically
import io.github.parthkinkar.openink.sync.SyncManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Saved settings of the user's devices (Settings → Google Drive). Off until switched on; then this
 * device's settings go to the user's Drive with the normal sync, under the device's name. Devices
 * never change each other's settings: a set is only used when the user picks it.
 */
class SettingsSets(private val app: OpeninkApp, private val scope: CoroutineScope) {

    data class State(
        val on: Boolean = false,
        val name: String = "",
        /** Names this device's file in Drive; a random number, new after a reinstall. */
        val deviceId: String = "",
        /** [SettingsSet.signature] of what Drive has of this device. */
        val pushed: String? = null,
        /** What Drive had at the last sync. */
        val entries: List<SettingsSync.Entry> = emptyList(),
        /** Files the user deleted here that Drive still has. */
        val deleted: Set<String> = emptySet(),
        /** The settings before a saved set was used, and that set's name. */
        val before: SettingsSet? = null,
        val using: String = "",
    ) {
        val mine get() = entries.firstOrNull { it.deviceId == deviceId }
    }

    // Left out of Android's own backup, or two devices could end up with the same number.
    private val file = File(app.noBackupFilesDir, "settings_sets.json")
    private val _state = MutableStateFlow(load())
    val state: StateFlow<State> = _state.asStateFlow()

    /** Watches the settings while saving is on. Called once everything in [app] exists. */
    fun start() {
        scope.launch {
            // Only these wake it, not a sync's progress or failure: a failed run already tries again by itself.
            val wanted = combine(_state, app.sync.status) { st, sync -> st.on && sync.enabled }.distinctUntilChanged()
            combine(wanted, app.settings.state, app.settings.toolJson, app.focus.settings) { on, _, _, _ -> on }
                .collectLatest { on ->
                    if (!on) return@collectLatest
                    delay(3000) // several changes in a row are one
                    if (capture().signature() != _state.value.pushed) app.sync.requestSync(SyncManager.EDIT_DELAY_MS)
                }
        }
    }

    // ---- What the user does ----------------------------------------------------------------

    fun setOn(on: Boolean) {
        change { it.copy(on = on) }
        if (on) app.sync.requestSync(0)
    }

    fun rename(name: String) {
        val clean = SettingsSet.cleanName(name).ifEmpty { return }
        change { it.copy(name = clean) }
        if (_state.value.on) app.sync.requestSync(0)
    }

    fun saveNow() {
        change { it.copy(pushed = null) }
        app.sync.requestSync(0)
    }

    /** Deletes a saved set from Drive (to its bin). Deleting this device's own also stops saving it. */
    fun delete(entry: SettingsSync.Entry) {
        change {
            val mine = entry.deviceId == it.deviceId
            it.copy(
                on = it.on && !mine, pushed = if (mine) null else it.pushed,
                entries = it.entries.filter { e -> e.id != entry.id }, deleted = it.deleted + entry.id,
            )
        }
        app.sync.requestSync(0)
    }

    /** Uses [set] on this device; [goBack] undoes it. */
    suspend fun use(set: SettingsSet) {
        val before = capture()
        apply(set)
        change { it.copy(before = before, using = set.name) }
    }

    suspend fun goBack() {
        val before = _state.value.before ?: return
        apply(before)
        change { it.copy(before = null, using = "") }
    }

    private suspend fun apply(set: SettingsSet) {
        app.settings.useSet(set)
        set.focus?.let { f -> app.focus.updateSettings { now -> FocusSettings.from(f).copy(soundOpen = now.soundOpen) } }
    }

    /** This device's settings as they are now. */
    suspend fun capture(): SettingsSet = SettingsSet.of(
        _state.value.name, System.currentTimeMillis(), app.updates.installedVersion,
        app.settings.raw(), app.settings.toolJson.value, app.focus.settings.value.json().apply { remove("soundOpen") },
    )

    // ---- Sync ------------------------------------------------------------------------------

    /** Part of a Drive sync run. */
    suspend fun sync(remote: SettingsSync.Remote) {
        val st = _state.value
        val result = SettingsSync.run(remote, st.deviceId, st.entries, st.deleted, st.pushed, if (st.on) capture() else null)
        change {
            it.copy(
                // Deleted while this ran: gone from the list already, and moved to the bin next time.
                entries = result.entries.filter { e -> e.id !in it.deleted },
                deleted = it.deleted - st.deleted,
                // "Save now" or a delete during the run still counts.
                pushed = if (it.pushed == st.pushed) result.pushed else it.pushed,
            )
        }
    }

    /** Drive was disconnected: nothing is saved there any more until the user asks again. */
    fun disconnected() = change { it.copy(on = false, pushed = null, entries = emptyList(), deleted = emptySet()) }

    // ---- Kept on this device ---------------------------------------------------------------

    private fun deviceName() = SettingsSet.cleanName(
        runCatching { Settings.Global.getString(app.contentResolver, Settings.Global.DEVICE_NAME) }.getOrNull().orEmpty(),
    ).ifEmpty { Build.MODEL }

    private fun load(): State {
        val o = runCatching { JSONObject(file.readText()) }.getOrNull()
        fun set(v: JSONObject?) = v?.let { SettingsSet.read(it.toString()) }
        val entries = o?.optJSONArray("entries")
        return State(
            on = o?.optBoolean("on") ?: false,
            name = o?.optString("name").orEmpty().ifEmpty { deviceName() },
            deviceId = o?.optString("deviceId").orEmpty().ifEmpty { UUID.randomUUID().toString() },
            pushed = o?.optString("pushed").orEmpty().ifEmpty { null },
            entries = (0 until (entries?.length() ?: 0)).mapNotNull { entries!!.optJSONObject(it) }.map { e ->
                SettingsSync.Entry(e.optString("id"), e.optString("deviceId"), e.optString("md5").ifEmpty { null }, set(e.optJSONObject("set")))
            },
            deleted = o?.optJSONArray("deleted")?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() }.orEmpty(),
            before = set(o?.optJSONObject("before")),
            using = o?.optString("using").orEmpty(),
        )
    }

    private fun change(f: (State) -> State) {
        _state.update(f)
        scope.launch(DiskDispatcher) {
            val st = _state.value
            val o = JSONObject().put("on", st.on).put("name", st.name).put("deviceId", st.deviceId).put("pushed", st.pushed.orEmpty())
                .put("deleted", JSONArray(st.deleted.toList())).put("using", st.using)
                .put("entries", JSONArray().apply {
                    st.entries.forEach { e -> put(JSONObject().put("id", e.id).put("deviceId", e.deviceId).put("md5", e.md5.orEmpty()).put("set", e.set?.toJson())) }
                })
                .put("before", st.before?.toJson())
            runCatching { writeAtomically(file) { it.write(o.toString().toByteArray()) } }.onFailure { Log.w("OpeninkSync", "Couldn't keep the saved settings", it) }
        }
    }
}
