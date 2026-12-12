package io.github.parthkinkar.openink.tasks

import io.github.parthkinkar.openink.model.Subtask
import io.github.parthkinkar.openink.model.TaskItem
import io.github.parthkinkar.openink.model.TaskList
import io.github.parthkinkar.openink.model.TaskRepeat
import io.github.parthkinkar.openink.model.newId
import io.github.parthkinkar.openink.storage.TaskStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID

/*
 * Todoist sync, the merging part. Openink's list stays the main copy; one Todoist project is linked
 * to it. Openink's lists are sections in that project, subtasks are Todoist sub-tasks (one level).
 *
 * For every linked task we remember what both sides agreed on last time ([TodoFields], the
 * "snapshot"). A field that only Todoist changed comes in, a field only Openink changed goes out;
 * when both changed the same field, the newer change wins. Our own uploads come back from Todoist
 * matching the snapshot, so they change nothing.
 */

/** One task's syncable fields, in Openink's terms. */
data class TodoDue(val day: Long, val minute: Int?, val repeat: TaskRepeat)

data class TodoFields(
    val title: String,
    val notes: String,
    /** "From Openink: …" (only sent; never read back into the task). */
    val linkLine: String,
    val due: TodoDue?,
    val listId: String?,
    val done: Boolean,
)

data class SubRec(val todoistId: String, val title: String, val done: Boolean)

class TaskRec(var todoistId: String, var snap: TodoFields, val subs: HashMap<String, SubRec> = HashMap())

data class ListRec(val sectionId: String, val name: String)

/**
 * This tablet's link to Todoist (`files/todoist.json`, never synced to Drive): which project,
 * where the last read stopped, and which Openink task is which Todoist task. The token itself is
 * kept encrypted elsewhere ([io.github.parthkinkar.openink.ai.cloud.ApiKeyStore]).
 */
class TodoistLink {
    var account: String? = null
    var projectId: String? = null
    var inboxId: String? = null
    var projects: List<Pair<String, String>> = emptyList()
    var syncToken: String = "*"
    var lastSync: Long = 0
    /** The copy question (Copy / Start empty) hasn't been answered yet for this project. */
    var needsChoice: Boolean = false
    /** Tasks that stay only in Openink ("Start empty", or moved out of the project in Todoist). */
    val localOnly = HashSet<String>()
    val tasks = HashMap<String, TaskRec>()
    val lists = HashMap<String, ListRec>()

    /** Forgets every pairing (another project, or a new start). */
    fun resetPairs() {
        tasks.clear(); lists.clear(); localOnly.clear(); syncToken = "*"
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("version", 1)
        account?.let { put("account", it) }
        projectId?.let { put("projectId", it) }
        inboxId?.let { put("inboxId", it) }
        put("projects", JSONArray(projects.map { JSONObject().put("id", it.first).put("name", it.second) }))
        put("syncToken", syncToken)
        put("lastSync", lastSync)
        put("needsChoice", needsChoice)
        put("localOnly", JSONArray(localOnly.sorted()))
        put("tasks", JSONObject().apply {
            tasks.forEach { (id, r) ->
                put(id, JSONObject().put("todoistId", r.todoistId).put("snap", fieldsJson(r.snap)).put("subs", JSONObject().apply {
                    r.subs.forEach { (sid, s) -> put(sid, JSONObject().put("todoistId", s.todoistId).put("title", s.title).put("done", s.done)) }
                }))
            }
        })
        put("lists", JSONObject().apply { lists.forEach { (id, l) -> put(id, JSONObject().put("sectionId", l.sectionId).put("name", l.name)) } })
    }

    fun save(file: File) {
        val tmp = File(file.path + ".tmp")
        tmp.writeText(toJson().toString())
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    companion object {
        fun load(file: File): TodoistLink = TodoistLink().apply {
            val o = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return@apply
            account = o.str("account"); projectId = o.str("projectId"); inboxId = o.str("inboxId")
            projects = o.optJSONArray("projects").objects().map { it.optString("id") to it.optString("name") }
            syncToken = o.optString("syncToken", "*")
            lastSync = o.optLong("lastSync")
            needsChoice = o.optBoolean("needsChoice")
            o.optJSONArray("localOnly")?.let { a -> for (i in 0 until a.length()) localOnly += a.getString(i) }
            o.optJSONObject("tasks")?.let { t ->
                t.keys().forEach { id ->
                    val r = t.getJSONObject(id)
                    val subs = HashMap<String, SubRec>()
                    r.optJSONObject("subs")?.let { s -> s.keys().forEach { sid -> val j = s.getJSONObject(sid); subs[sid] = SubRec(j.getString("todoistId"), j.optString("title"), j.optBoolean("done")) } }
                    tasks[id] = TaskRec(r.getString("todoistId"), parseFields(r.getJSONObject("snap")), subs)
                }
            }
            o.optJSONObject("lists")?.let { l -> l.keys().forEach { id -> val j = l.getJSONObject(id); lists[id] = ListRec(j.getString("sectionId"), j.optString("name")) } }
        }

        private fun fieldsJson(f: TodoFields) = JSONObject().apply {
            put("title", f.title); put("notes", f.notes); put("linkLine", f.linkLine); put("done", f.done)
            f.listId?.let { put("listId", it) }
            f.due?.let { d -> put("dueDay", d.day); d.minute?.let { put("dueMinute", it) }; put("repeat", d.repeat.name) }
        }

        private fun parseFields(o: JSONObject) = TodoFields(
            title = o.optString("title"), notes = o.optString("notes"), linkLine = o.optString("linkLine"),
            due = if (o.has("dueDay")) TodoDue(o.getLong("dueDay"), if (o.has("dueMinute")) o.getInt("dueMinute") else null,
                runCatching { TaskRepeat.valueOf(o.optString("repeat")) }.getOrDefault(TaskRepeat.NONE)) else null,
            listId = o.str("listId"), done = o.optBoolean("done"),
        )
    }
}

internal fun JSONObject.str(key: String): String? = if (isNull(key)) null else optString(key).ifEmpty { null }
internal fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

/** A command for Todoist plus what to remember once it went through. */
class TodoistCommand(val type: String, val args: JSONObject, val tempId: String? = null, val onOk: (temp: Map<String, String>) -> Unit = {}) {
    val uuid: String = UUID.randomUUID().toString()
    fun json(temp: Map<String, String>): JSONObject {
        val a = JSONObject(args.toString())
        for (k in listOf("id", "parent_id", "section_id")) a.str(k)?.let { v -> temp[v]?.let { a.put(k, it) } }
        return JSONObject().put("type", type).put("uuid", uuid).put("args", a).apply { tempId?.let { put("temp_id", it) } }
    }
}

object TodoistMerge {
    private const val LINK_PREFIX = "From Openink:"

    /** The colours new lists from Todoist sections get, in turn (the folder colours). */
    private val listColors = listOf(0xFF62A0FF, 0xFFDD6BF5, 0xFFF2615D, 0xFFFF9A3D, 0xFFF2C230, 0xFF45C27A).map { it.toInt() }

    fun localFields(t: TaskItem, linkLine: String) = TodoFields(
        title = t.title, notes = t.notes.trim(), linkLine = linkLine,
        due = t.dueDay?.let { TodoDue(it, t.dueMinute, t.repeat) }, listId = t.listId, done = t.done,
    )

    // ---- Reading -------------------------------------------------------------------------------

    /** The Todoist due object → Openink's date, time and repeat. */
    fun parseDue(o: JSONObject?): TodoDue? {
        if (o == null) return null
        val raw = o.str("date") ?: return null
        val zone = ZoneId.systemDefault()
        val (day, minute) = when {
            raw.length <= 10 -> LocalDate.parse(raw).toEpochDay() to null
            raw.endsWith("Z") -> Instant.parse(raw).atZone(zone).toLocalDateTime().let { it.toLocalDate().toEpochDay() to it.hour * 60 + it.minute }
            else -> LocalDateTime.parse(raw.take(19)).let { it.toLocalDate().toEpochDay() to it.hour * 60 + it.minute }
        }
        val repeat = if (o.optBoolean("is_recurring")) repeatOf(o.optString("string")) else TaskRepeat.NONE
        return TodoDue(day, minute, repeat)
    }

    /** "every day at 9" → DAILY …; patterns Openink can't show (every 2 weeks…) → NONE (left alone in Todoist). */
    fun repeatOf(string: String): TaskRepeat {
        val s = string.lowercase().replace("every!", "every").replace(Regex("\\s+"), " ").trim()
            .replace(Regex("^ev "), "every ").substringBefore(" at ").substringBefore(" starting").substringBefore(" from ").trim()
        val days = "(monday|tuesday|wednesday|thursday|friday|saturday|sunday|mon|tue|wed|thu|fri|sat|sun)"
        return when {
            s == "every workday" || s == "every weekday" -> TaskRepeat.WEEKDAYS
            s == "every day" || s == "daily" -> TaskRepeat.DAILY
            s == "every week" || s == "weekly" || s.matches(Regex("every $days")) -> TaskRepeat.WEEKLY
            s == "every month" || s == "monthly" || s.matches(Regex("every \\d{1,2}(st|nd|rd|th)?")) -> TaskRepeat.MONTHLY
            s == "every year" || s == "yearly" || s == "annually" -> TaskRepeat.YEARLY
            else -> TaskRepeat.NONE
        }
    }

    private fun splitDescription(d: String): Pair<String, String> {
        val text = d.trimEnd()
        val i = text.lastIndexOf(LINK_PREFIX)
        if (i < 0 || (i > 0 && text[i - 1] != '\n') || text.indexOf('\n', i) >= 0) return text.trim() to ""
        return text.substring(0, i).trim() to text.substring(i).trim()
    }

    fun description(f: TodoFields) = listOf(f.notes, f.linkLine).filter { it.isNotBlank() }.joinToString("\n\n")

    fun remoteFields(item: JSONObject, listOfSection: (String?) -> String?): TodoFields {
        val (notes, line) = splitDescription(item.optString("description"))
        return TodoFields(
            title = item.optString("content"), notes = notes, linkLine = line,
            due = parseDue(item.optJSONObject("due")), listId = listOfSection(item.str("section_id")), done = item.optBoolean("checked"),
        )
    }

    private fun millis(iso: String?): Long = iso?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L

    /**
     * Brings a read's sections and items into [s]; updates the pairings in [link]. Returns the new
     * state (the same object when nothing changed).
     */
    fun applyRead(s: TaskStore.State, link: TodoistLink, resp: JSONObject, now: Long): TaskStore.State {
        val project = link.projectId ?: return s
        val tasks = LinkedHashMap<String, TaskItem>().apply { s.tasks.forEach { put(it.id, it) } }
        val lists = LinkedHashMap<String, TaskList>().apply { s.lists.forEach { put(it.id, it) } }
        val gone = HashMap<String, Long>()

        // Sections ↔ lists.
        for (sec in resp.optJSONArray("sections").objects()) {
            val sid = sec.optString("id")
            val listId = link.lists.entries.firstOrNull { it.value.sectionId == sid }?.key
            val alive = sec.str("project_id") == project && !sec.optBoolean("is_deleted") && !sec.optBoolean("is_archived")
            val name = sec.optString("name")
            if (!alive) {
                if (listId != null) {
                    link.lists.remove(listId)
                    if (sec.str("project_id") == project && lists.remove(listId) != null) {
                        gone[listId] = now
                        tasks.replaceAll { _, t -> if (t.listId == listId) t.copy(listId = null, updatedAt = now) else t }
                    }
                }
                continue
            }
            if (listId == null) {
                val same = lists.values.firstOrNull { it.name.trim().equals(name.trim(), true) && it.id !in link.lists }
                val list = same ?: TaskList(newId(), name, listColors[lists.size % listColors.size], (lists.values.maxOfOrNull { it.position } ?: 0.0) + 1.0, now)
                lists[list.id] = list
                link.lists[list.id] = ListRec(sid, name)
            } else {
                val local = lists[listId]
                if (local != null && local.name != name && name != link.lists[listId]?.name) lists[listId] = local.copy(name = name, updatedAt = now)
                link.lists[listId] = ListRec(sid, name)
            }
        }
        val listOfSection = { sid: String? -> sid?.let { id -> link.lists.entries.firstOrNull { it.value.sectionId == id }?.key?.takeIf { it in lists } } }
        val byTodoist = HashMap<String, String>().apply { link.tasks.forEach { (oid, r) -> put(r.todoistId, oid) } }

        val items = resp.optJSONArray("items").objects()
        // Tasks.
        for (it in items.filter { it.str("parent_id") == null }) {
            val tid = it.optString("id")
            val oid = byTodoist[tid]
            if (it.str("project_id") != project) {
                if (oid != null) { link.tasks.remove(oid); link.localOnly += oid }
                continue
            }
            if (it.optBoolean("is_deleted")) {
                if (oid != null) { link.tasks.remove(oid); if (tasks.remove(oid) != null) gone[oid] = now }
                continue
            }
            val r = remoteFields(it, listOfSection)
            if (oid != null) {
                val rec = link.tasks.getValue(oid)
                val local = tasks[oid] ?: continue // deleted here: the upload deletes it there
                tasks[oid] = merge(local, rec.snap, r, millis(it.str("updated_at")), now)
                // The link line is only ever sent: remember what we sent, not what Todoist shows.
                rec.snap = r.copy(linkLine = rec.snap.linkLine)
                continue
            }
            if (r.done) continue // finished before it was linked: leave it in Todoist's history
            val linked = link.tasks.keys
            val twin = tasks.values.firstOrNull { t -> !t.done && t.id !in linked && t.id !in link.localOnly && t.title.trim().equals(r.title.trim(), true) }
            if (twin != null) {
                link.tasks[twin.id] = TaskRec(tid, r)
                byTodoist[tid] = twin.id
                continue
            }
            val top = tasks.values.minOfOrNull { t -> t.position } ?: 0.0
            val t = apply(TaskItem(id = newId(), title = r.title, position = top - 1.0, createdAt = now, updatedAt = now), r, now)
            tasks[t.id] = t
            // A "From Openink" line in it belongs to a link this tablet doesn't have: leave it there.
            link.tasks[t.id] = TaskRec(tid, r.copy(linkLine = ""))
            byTodoist[tid] = t.id
        }
        // Sub-tasks (one level; deeper ones stay in Todoist only).
        for (it in items.filter { it.str("parent_id") != null }) {
            val tid = it.optString("id")
            var owner = link.tasks.entries.firstOrNull { e -> e.value.subs.values.any { s -> s.todoistId == tid } }
            var subId = owner?.value?.subs?.entries?.firstOrNull { e -> e.value.todoistId == tid }?.key
            val parent = byTodoist[it.optString("parent_id")]
            val alive = parent != null && !it.optBoolean("is_deleted") && it.str("project_id") == project
            if (owner != null && (!alive || owner.key != parent)) {
                owner.value.subs.remove(subId!!)
                tasks[owner.key]?.let { t -> tasks[t.id] = t.copy(subtasks = t.subtasks.filter { s -> s.id != subId }, updatedAt = now) }
                owner = null; subId = null
            }
            if (!alive) continue
            val task = tasks[parent!!] ?: continue
            val rec = link.tasks.getValue(parent)
            val title = it.optString("content")
            val done = it.optBoolean("checked")
            if (subId != null) {
                val was = rec.subs.getValue(subId)
                val sub = task.subtasks.firstOrNull { s -> s.id == subId } ?: continue
                val next = sub.copy(title = if (title != was.title) title else sub.title, done = if (done != was.done) done else sub.done)
                if (next != sub) tasks[task.id] = task.copy(subtasks = task.subtasks.map { s -> if (s.id == subId) next else s }, updatedAt = now)
                rec.subs[subId] = SubRec(tid, title, done)
            } else {
                val twin = task.subtasks.firstOrNull { s -> s.id !in rec.subs && s.title.trim().equals(title.trim(), true) }
                if (twin != null) {
                    rec.subs[twin.id] = SubRec(tid, twin.title, twin.done)
                } else {
                    val sub = Subtask(newId(), title, done)
                    tasks[task.id] = task.copy(subtasks = task.subtasks + sub, updatedAt = now)
                    rec.subs[sub.id] = SubRec(tid, title, done)
                }
            }
        }

        val out = s.copy(tasks = tasks.values.toList(), lists = lists.values.toList(), deleted = s.deleted + gone)
        return if (out.tasks == s.tasks && out.lists == s.lists && gone.isEmpty()) s else out
    }

    /** Three-way merge of one task: Todoist's change comes in where Openink didn't change the field. */
    private fun merge(local: TaskItem, snap: TodoFields, remote: TodoFields, remoteAt: Long, now: Long): TaskItem {
        val l = localFields(local, snap.linkLine)
        val remoteNewer = remoteAt >= local.updatedAt
        fun <T> pick(lv: T, sv: T, rv: T): T = when {
            rv == sv -> lv
            lv == sv -> rv
            else -> if (remoteNewer) rv else lv
        }
        val merged = TodoFields(
            title = pick(l.title, snap.title, remote.title),
            notes = pick(l.notes, snap.notes, remote.notes),
            linkLine = l.linkLine,
            due = pick(l.due, snap.due, remote.due),
            listId = pick(l.listId, snap.listId, remote.listId),
            done = pick(l.done, snap.done, remote.done),
        )
        return if (merged == l) local else apply(local, merged, now)
    }

    private fun apply(t: TaskItem, f: TodoFields, now: Long): TaskItem {
        val notes = if (f.notes == t.notes.trim()) t.notes else f.notes
        return t.copy(
            title = f.title, notes = notes,
            dueDay = f.due?.day, dueMinute = f.due?.minute, repeat = f.due?.repeat ?: TaskRepeat.NONE,
            listId = f.listId, done = f.done, doneAt = if (f.done) (t.doneAt.takeIf { it > 0 } ?: now) else 0, updatedAt = now,
        )
    }

    // ---- Sending -------------------------------------------------------------------------------

    private fun dueJson(d: TodoDue?): Any {
        if (d == null) return JSONObject.NULL
        val date = LocalDate.ofEpochDay(d.day).toString()
        val time = d.minute?.let { "%02d:%02d".format(it / 60, it % 60) }
        val o = JSONObject().put("date", if (time != null) "${date}T$time:00" else date).put("lang", "en")
        val every = when (d.repeat) {
            TaskRepeat.NONE -> null
            TaskRepeat.DAILY -> "every day"
            TaskRepeat.WEEKDAYS -> "every workday"
            TaskRepeat.WEEKLY -> "every week"
            TaskRepeat.MONTHLY -> "every month"
            TaskRepeat.YEARLY -> "every year"
        }
        if (every != null) o.put("string", if (time != null) "$every at $time" else every).put("is_recurring", true)
        return o
    }

    /** What Openink changed since the snapshots, as Todoist commands (in order). */
    fun buildPush(s: TaskStore.State, link: TodoistLink, linkLine: (TaskItem) -> String): List<TodoistCommand> {
        val project = link.projectId ?: return emptyList()
        val out = ArrayList<TodoistCommand>()
        val listIds = s.lists.map { it.id }.toSet()
        link.lists.keys.retainAll(listIds) // a list deleted here: its section stays in Todoist (deleting it there would delete its tasks)
        for (l in s.lists) {
            val rec = link.lists[l.id] ?: continue
            if (l.name != rec.name) out += TodoistCommand("section_update", JSONObject().put("id", rec.sectionId).put("name", l.name)) {
                link.lists[l.id] = rec.copy(name = l.name)
            }
        }
        val newSections = HashMap<String, String>()
        fun section(listId: String?): String? {
            if (listId == null) return null
            link.lists[listId]?.let { return it.sectionId }
            newSections[listId]?.let { return it }
            val list = s.lists.firstOrNull { it.id == listId } ?: return null
            val temp = UUID.randomUUID().toString()
            newSections[listId] = temp
            out += TodoistCommand("section_add", JSONObject().put("name", list.name).put("project_id", project), temp) { m ->
                m[temp]?.let { link.lists[listId] = ListRec(it, list.name) }
            }
            return temp
        }

        val ids = s.tasks.map { it.id }.toSet()
        for (t in s.tasks) {
            if (t.id in link.localOnly) continue
            val f = localFields(t, linkLine(t))
            val rec = link.tasks[t.id]
            if (rec == null) {
                if (t.done) continue
                val temp = UUID.randomUUID().toString()
                val args = JSONObject().put("content", t.title).put("description", description(f)).put("project_id", project)
                section(t.listId)?.let { args.put("section_id", it) }
                f.due?.let { args.put("due", dueJson(it)) }
                out += TodoistCommand("item_add", args, temp) { m -> m[temp]?.let { link.tasks[t.id] = TaskRec(it, f) } }
                for (sub in t.subtasks) addSub(out, link, t.id, temp, sub)
                continue
            }
            val snap = rec.snap
            val id = rec.todoistId
            if (!f.done && snap.done) out += TodoistCommand("item_uncomplete", JSONObject().put("id", id)) { rec.snap = rec.snap.copy(done = false) }
            val upd = JSONObject().put("id", id)
            if (f.title != snap.title) upd.put("content", f.title)
            if (f.notes != snap.notes || f.linkLine != snap.linkLine) upd.put("description", description(f))
            if (f.due != snap.due) upd.put("due", dueJson(f.due))
            if (upd.length() > 1) out += TodoistCommand("item_update", upd) {
                rec.snap = rec.snap.copy(title = f.title, notes = f.notes, linkLine = f.linkLine, due = f.due)
            }
            if (f.listId != snap.listId) {
                val args = JSONObject().put("id", id)
                val sec = section(f.listId)
                if (sec != null) args.put("section_id", sec) else args.put("project_id", project)
                out += TodoistCommand("item_move", args) { rec.snap = rec.snap.copy(listId = f.listId) }
            }
            val subIds = t.subtasks.map { it.id }.toSet()
            for (sub in t.subtasks) {
                val sr = rec.subs[sub.id]
                if (sr == null) { addSub(out, link, t.id, id, sub); continue }
                if (sub.title != sr.title) out += TodoistCommand("item_update", JSONObject().put("id", sr.todoistId).put("content", sub.title)) {
                    rec.subs[sub.id]?.let { rec.subs[sub.id] = it.copy(title = sub.title) }
                }
                if (sub.done != sr.done) out += TodoistCommand(if (sub.done) "item_close" else "item_uncomplete", JSONObject().put("id", sr.todoistId)) {
                    rec.subs[sub.id]?.let { rec.subs[sub.id] = it.copy(done = sub.done) }
                }
            }
            for ((subId, sr) in rec.subs.toList()) if (subId !in subIds) {
                out += TodoistCommand("item_delete", JSONObject().put("id", sr.todoistId)) { rec.subs.remove(subId) }
            }
            if (f.done && !snap.done) out += TodoistCommand("item_close", JSONObject().put("id", id)) { rec.snap = rec.snap.copy(done = true) }
        }
        // Deleted here. A finished task that was cleared away stays in Todoist's history.
        for ((oid, rec) in link.tasks.toList()) if (oid !in ids) {
            if (rec.snap.done) { link.tasks.remove(oid); continue }
            out += TodoistCommand("item_delete", JSONObject().put("id", rec.todoistId)) { link.tasks.remove(oid) }
        }
        return out
    }

    private fun addSub(out: MutableList<TodoistCommand>, link: TodoistLink, taskId: String, parent: String, sub: Subtask) {
        val temp = UUID.randomUUID().toString()
        out += TodoistCommand("item_add", JSONObject().put("content", sub.title).put("parent_id", parent), temp) { m ->
            val real = m[temp] ?: return@TodoistCommand
            link.tasks[taskId]?.subs?.put(sub.id, SubRec(real, sub.title, false))
        }
        if (sub.done) out += TodoistCommand("item_close", JSONObject().put("id", temp)) { m ->
            val real = m[temp] ?: return@TodoistCommand
            link.tasks[taskId]?.subs?.put(sub.id, SubRec(real, sub.title, true))
        }
    }
}
