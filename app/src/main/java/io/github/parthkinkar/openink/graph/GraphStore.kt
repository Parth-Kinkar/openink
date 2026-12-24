package io.github.parthkinkar.openink.graph

import io.github.parthkinkar.openink.storage.DiskDispatcher
import io.github.parthkinkar.openink.storage.writeAtomically
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File

/**
 * The user's choices for the graph, in `files/graph.json`: key terms they hid. Synced through
 * Drive; for each term the newer choice wins. Changed on the main thread, written on the disk thread.
 */
class GraphStore(private val file: File, private val scope: CoroutineScope) {
    data class Choice(val hidden: Boolean, val at: Long)
    data class State(val terms: Map<String, Choice> = emptyMap(), val rev: Long = 0) {
        val hidden: Set<String> get() = terms.filterValues { it.hidden }.keys
    }

    private val _state = MutableStateFlow(runCatching { if (file.exists()) parse(JSONObject(file.readText())) else State() }.getOrElse { State() })
    val state: StateFlow<State> = _state.asStateFlow()

    /** After a local change (asks for a sync). */
    var onChanged: () -> Unit = {}

    fun setHidden(term: String, hidden: Boolean) {
        val s = _state.value
        _state.value = State(s.terms + (term to Choice(hidden, System.currentTimeMillis())), s.rev + 1)
        persist()
        onChanged()
    }

    fun merge(remote: State) {
        val local = _state.value
        val merged = merged(local, remote)
        if (merged == local.terms) return
        _state.value = State(merged, local.rev + 1)
        persist()
    }

    private fun persist() {
        val s = _state.value
        scope.launch(DiskDispatcher) { writeAtomically(file) { it.write(toJson(s).put("rev", s.rev).toString().toByteArray()) } }
    }

    companion object {
        fun merged(local: State, remote: State): Map<String, Choice> {
            val out = HashMap(local.terms)
            for ((t, c) in remote.terms) if ((out[t]?.at ?: -1) < c.at) out[t] = c
            return out
        }

        fun toJson(s: State): JSONObject = JSONObject().put("version", 1).put("terms", JSONObject().apply {
            for ((t, c) in s.terms.toSortedMap()) put(t, JSONObject().put("hidden", c.hidden).put("at", c.at))
        })

        fun parse(o: JSONObject): State {
            val terms = o.optJSONObject("terms") ?: return State(rev = o.optLong("rev"))
            return State(terms.keys().asSequence().associateWith { t -> terms.getJSONObject(t).let { Choice(it.optBoolean("hidden"), it.optLong("at")) } }, o.optLong("rev"))
        }
    }
}
