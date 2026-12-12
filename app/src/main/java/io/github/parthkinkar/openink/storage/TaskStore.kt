package io.github.parthkinkar.openink.storage

import io.github.parthkinkar.openink.model.Subtask
import io.github.parthkinkar.openink.model.TaskItem
import io.github.parthkinkar.openink.model.TaskLink
import io.github.parthkinkar.openink.model.TaskList
import io.github.parthkinkar.openink.model.TaskRepeat
import io.github.parthkinkar.openink.model.newId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

/**
 * Every task and task list, in memory and in `files/tasks.json`. Changes happen on the main
 * thread, show up at once through [state] and are written on the disk thread.
 *
 * Deleted tasks and lists are remembered in [State.deleted] (id → when), so Drive sync can tell
 * other devices; merging keeps whichever change is newer.
 */
class TaskStore(private val file: File, private val scope: CoroutineScope) {

    data class State(
        val tasks: List<TaskItem> = emptyList(),
        val lists: List<TaskList> = emptyList(),
        val deleted: Map<String, Long> = emptyMap(),
        /** Counts local changes, so sync knows whether to upload. */
        val rev: Long = 0,
    ) {
        fun task(id: String) = tasks.firstOrNull { it.id == id }
        fun list(id: String?) = id?.let { lists.firstOrNull { l -> l.id == it } }
        val sortedLists get() = lists.sortedWith(compareBy({ it.position }, { it.name.lowercase() }))
        val open get() = tasks.filter { !it.done }
        /** Open tasks due today or earlier. */
        fun dueToday(today: LocalDate = LocalDate.now()) = open.filter { t -> t.dueDay != null && t.dueDay <= today.toEpochDay() }
        fun ofNotebook(id: String) = tasks.filter { it.link?.notebookId == id }
        fun withMark(markId: String) = tasks.firstOrNull { it.link?.markId == markId }
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** After every local change (sync, reminders). */
    var onChanged: () -> Unit = {}

    /** True while [onChanged] runs for changes that came from Todoist (so they aren't sent back). */
    var fromTodoist = false
        private set

    init {
        _state.value = runCatching { if (file.exists()) parse(JSONObject(file.readText())) else State() }.getOrElse { State() }
    }

    private fun now() = System.currentTimeMillis()

    private fun change(transform: (State) -> State) {
        val before = _state.value
        val after = transform(before)
        if (after == before) return
        _state.value = after.copy(rev = before.rev + 1)
        persist()
        onChanged()
    }

    private fun persist() {
        val snapshot = _state.value
        scope.launch(DiskDispatcher) { writeAtomically(file) { it.write(toJson(snapshot).toString().toByteArray()) } }
    }

    private fun State.edit(id: String, f: (TaskItem) -> TaskItem) =
        copy(tasks = tasks.map { if (it.id == id) f(it).copy(updatedAt = now()) else it })

    // ---- Tasks ---------------------------------------------------------------------------------

    fun add(
        title: String,
        dueDay: Long? = null,
        dueMinute: Int? = null,
        listId: String? = null,
        link: TaskLink? = null,
        notes: String = "",
    ): TaskItem {
        val t = now()
        val first = _state.value.tasks.minOfOrNull { it.position } ?: 0.0
        val task = TaskItem(
            id = newId(), title = title.trim(), notes = notes, dueDay = dueDay, dueMinute = dueMinute?.takeIf { dueDay != null },
            listId = listId, link = link, position = first - 1.0, createdAt = t, updatedAt = t,
        )
        change { it.copy(tasks = it.tasks + task) }
        return task
    }

    fun update(id: String, f: (TaskItem) -> TaskItem) = change { it.edit(id, f) }

    /**
     * Ticks or unticks a task. A repeating task isn't finished: it moves to its next date and its
     * subtasks start over.
     */
    fun setDone(id: String, done: Boolean) = change { s ->
        s.edit(id) { t ->
            if (done && t.repeat != TaskRepeat.NONE && t.dueDay != null) {
                var next = t.repeat.next(LocalDate.ofEpochDay(t.dueDay))
                // Catch up past today, so an old repeating task lands on its next real date.
                val today = LocalDate.now()
                while (next.isBefore(today)) next = t.repeat.next(next)
                t.copy(dueDay = next.toEpochDay(), subtasks = t.subtasks.map { it.copy(done = false) })
            } else {
                t.copy(done = done, doneAt = if (done) now() else 0)
            }
        }
    }

    fun delete(id: String) = change { s ->
        if (s.task(id) == null) s else s.copy(tasks = s.tasks.filter { it.id != id }, deleted = s.deleted + (id to now()))
    }

    /** Puts a deleted task back (Undo). */
    fun restore(task: TaskItem) = change { s ->
        s.copy(tasks = s.tasks.filter { it.id != task.id } + task.copy(updatedAt = now()), deleted = s.deleted - task.id)
    }

    fun duplicate(id: String): TaskItem? {
        val src = _state.value.task(id) ?: return null
        val t = now()
        val copy = src.copy(id = newId(), done = false, doneAt = 0, link = src.link?.copy(markId = null), position = src.position + 0.5, createdAt = t, updatedAt = t,
            subtasks = src.subtasks.map { it.copy(id = newId()) })
        change { it.copy(tasks = it.tasks + copy) }
        return copy
    }

    /** Removes finished tasks (all, or those in [ids]). */
    fun clearCompleted(ids: Collection<String>) = change { s ->
        val gone = s.tasks.filter { it.done && it.id in ids }.map { it.id }.toSet()
        s.copy(tasks = s.tasks.filter { it.id !in gone }, deleted = s.deleted + gone.associateWith { now() })
    }

    /** New order for [orderedIds] (a list as shown); other tasks keep theirs. */
    fun reorder(orderedIds: List<String>) = change { s ->
        val base = orderedIds.mapNotNull { s.task(it)?.position }.minOrNull() ?: 0.0
        val pos = orderedIds.withIndex().associate { (i, id) -> id to base + i }
        s.copy(tasks = s.tasks.map { t -> pos[t.id]?.takeIf { it != t.position }?.let { t.copy(position = it, updatedAt = now()) } ?: t })
    }

    fun addSubtask(taskId: String, title: String) = update(taskId) { it.copy(subtasks = it.subtasks + Subtask(newId(), title.trim())) }
    fun setSubtask(taskId: String, subId: String, f: (Subtask) -> Subtask) = update(taskId) { t -> t.copy(subtasks = t.subtasks.map { if (it.id == subId) f(it) else it }) }
    fun removeSubtask(taskId: String, subId: String) = update(taskId) { t -> t.copy(subtasks = t.subtasks.filter { it.id != subId }) }

    /** The tick mark of a linked task is gone from its page: keep the task, drop the link to the mark. */
    fun unlinkMark(markId: String) = change { s ->
        val t = s.withMark(markId) ?: return@change s
        s.edit(t.id) { it.copy(link = it.link?.copy(markId = null)) }
    }

    /**
     * After a notebook was edited: ticks found on another page follow ([where]: tick id → page key),
     * ticks no longer anywhere drop out of their tasks' links (the tasks stay).
     */
    fun checkMarks(notebookId: String, where: Map<String, String>) = change { s ->
        s.copy(tasks = s.tasks.map { t ->
            val l = t.link
            val mark = l?.markId
            if (l == null || l.notebookId != notebookId || mark == null) t
            else when (val key = where[mark]) {
                null -> t.copy(link = l.copy(markId = null), updatedAt = now())
                l.regionKey -> t
                else -> t.copy(link = l.copy(regionKey = key), updatedAt = now())
            }
        })
    }

    /** A notebook was deleted: its tasks stay, without the link. */
    fun unlinkNotebooks(ids: Collection<String>) = change { s ->
        s.copy(tasks = s.tasks.map { t -> if (t.link?.notebookId in ids) t.copy(link = null, updatedAt = now()) else t })
    }

    /** Page numbers of a notebook's links, refreshed when it is open (labels only; no sync stamp). */
    fun refreshPageNumbers(notebookId: String, numberOf: (regionKey: String) -> Int?) {
        val s = _state.value
        var changed = false
        val tasks = s.tasks.map { t ->
            val l = t.link ?: return@map t
            if (l.notebookId != notebookId || l.regionKey == null) return@map t
            val n = numberOf(l.regionKey) ?: return@map t
            if (n == l.pageNumber) t else { changed = true; t.copy(link = l.copy(pageNumber = n)) }
        }
        if (!changed) return
        _state.value = s.copy(tasks = tasks)
        persist()
    }

    // ---- Lists ---------------------------------------------------------------------------------

    fun addList(name: String, colorArgb: Int): TaskList {
        val last = _state.value.lists.maxOfOrNull { it.position } ?: 0.0
        val list = TaskList(newId(), name.trim(), colorArgb, last + 1.0, now())
        change { it.copy(lists = it.lists + list) }
        return list
    }

    fun updateList(id: String, f: (TaskList) -> TaskList) = change { s ->
        s.copy(lists = s.lists.map { if (it.id == id) f(it).copy(updatedAt = now()) else it })
    }

    /** Deletes a list; its tasks move to Inbox. */
    fun deleteList(id: String) = change { s ->
        val t = now()
        s.copy(
            lists = s.lists.filter { it.id != id },
            tasks = s.tasks.map { if (it.listId == id) it.copy(listId = null, updatedAt = t) else it },
            deleted = s.deleted + (id to t),
        )
    }

    // ---- Sync ----------------------------------------------------------------------------------

    /** Takes [next] (built from the current state with Todoist's changes). Main thread only. */
    fun applyTodoist(next: State) {
        fromTodoist = true
        try { change { next } } finally { fromTodoist = false }
    }

    /**
     * Merges another device's tasks into ours: per task and list, the newer change wins, and a
     * delete wins over changes made before it. Returns true if anything here changed.
     */
    fun merge(remote: State): Boolean {
        val local = _state.value
        val deleted = HashMap(local.deleted)
        remote.deleted.forEach { (id, at) -> if ((deleted[id] ?: 0) < at) deleted[id] = at }
        // Forget deletes after 60 days (every device has synced by then).
        val cutoff = now() - 60L * 24 * 3600 * 1000
        deleted.entries.removeAll { it.value < cutoff }

        fun <T> pick(a: List<T>, b: List<T>, id: (T) -> String, at: (T) -> Long): List<T> {
            val byId = LinkedHashMap<String, T>()
            for (x in a) byId[id(x)] = x
            for (x in b) { val mine = byId[id(x)]; if (mine == null || at(x) > at(mine)) byId[id(x)] = x }
            return byId.values.filter { x -> (deleted[id(x)] ?: Long.MIN_VALUE) < at(x) }
        }
        val tasks = pick(local.tasks, remote.tasks, { it.id }, { it.updatedAt })
        val lists = pick(local.lists, remote.lists, { it.id }, { it.updatedAt })
        // A task in a list deleted elsewhere goes to Inbox.
        val listIds = lists.map { it.id }.toSet()
        val fixed = tasks.map { if (it.listId != null && it.listId !in listIds) it.copy(listId = null) else it }
        val merged = local.copy(tasks = fixed, lists = lists, deleted = deleted)
        if (merged == local) return false
        _state.value = merged.copy(rev = local.rev + 1)
        persist()
        return true
    }

    companion object {
        fun toJson(s: State): JSONObject = JSONObject()
            .put("version", 1)
            .put("tasks", JSONArray(s.tasks.sortedBy { it.id }.map(::taskJson)))
            .put("lists", JSONArray(s.lists.sortedBy { it.id }.map { l ->
                JSONObject().put("id", l.id).put("name", l.name).put("color", l.colorArgb).put("position", l.position).put("updatedAt", l.updatedAt)
            }))
            .put("deleted", JSONObject().apply { s.deleted.toSortedMap().forEach { (k, v) -> put(k, v) } })

        private fun taskJson(t: TaskItem) = JSONObject().apply {
            put("id", t.id); put("title", t.title)
            if (t.notes.isNotEmpty()) put("notes", t.notes)
            if (t.done) put("done", true)
            t.dueDay?.let { put("dueDay", it) }
            t.dueMinute?.let { put("dueMinute", it) }
            if (t.repeat != TaskRepeat.NONE) put("repeat", t.repeat.name)
            t.listId?.let { put("listId", it) }
            if (t.subtasks.isNotEmpty()) put("subtasks", JSONArray(t.subtasks.map { s ->
                JSONObject().put("id", s.id).put("title", s.title).put("done", s.done)
            }))
            t.link?.let { l ->
                put("link", JSONObject().put("notebookId", l.notebookId).apply {
                    l.regionKey?.let { put("region", it) }
                    l.markId?.let { put("mark", it) }
                    if (l.pageNumber > 0) put("page", l.pageNumber)
                })
            }
            put("position", t.position); put("createdAt", t.createdAt); put("updatedAt", t.updatedAt)
            if (t.doneAt > 0) put("doneAt", t.doneAt)
        }

        fun parse(o: JSONObject): State {
            val tasks = o.optJSONArray("tasks")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.orEmpty().map { j ->
                TaskItem(
                    id = j.getString("id"),
                    title = j.optString("title"),
                    notes = j.optString("notes"),
                    done = j.optBoolean("done"),
                    dueDay = if (j.has("dueDay")) j.getLong("dueDay") else null,
                    dueMinute = if (j.has("dueMinute")) j.getInt("dueMinute") else null,
                    repeat = runCatching { TaskRepeat.valueOf(j.optString("repeat", "NONE")) }.getOrDefault(TaskRepeat.NONE),
                    listId = j.optString("listId").ifEmpty { null },
                    subtasks = j.optJSONArray("subtasks")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.orEmpty().map { s ->
                        Subtask(s.getString("id"), s.optString("title"), s.optBoolean("done"))
                    },
                    link = j.optJSONObject("link")?.let { l ->
                        TaskLink(l.getString("notebookId"), l.optString("region").ifEmpty { null }, l.optString("mark").ifEmpty { null }, l.optInt("page"))
                    },
                    position = j.optDouble("position", 0.0),
                    createdAt = j.optLong("createdAt"),
                    updatedAt = j.optLong("updatedAt"),
                    doneAt = j.optLong("doneAt"),
                )
            }
            val lists = o.optJSONArray("lists")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.orEmpty().map { l ->
                TaskList(l.getString("id"), l.optString("name"), l.optInt("color"), l.optDouble("position", 0.0), l.optLong("updatedAt"))
            }
            val deleted = o.optJSONObject("deleted")?.let { d -> d.keys().asSequence().associateWith { d.getLong(it) } }.orEmpty()
            return State(tasks, lists, deleted)
        }
    }
}
