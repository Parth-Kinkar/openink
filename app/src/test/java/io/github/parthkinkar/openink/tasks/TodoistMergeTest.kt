package io.github.parthkinkar.openink.tasks

import io.github.parthkinkar.openink.model.Subtask
import io.github.parthkinkar.openink.model.TaskItem
import io.github.parthkinkar.openink.model.TaskList
import io.github.parthkinkar.openink.model.TaskRepeat
import io.github.parthkinkar.openink.storage.TaskStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class TodoistMergeTest {
    private val day = LocalDate.of(2026, 12, 20).toEpochDay()

    private fun link() = TodoistLink().apply { projectId = "P"; inboxId = "P" }

    private fun item(id: String, content: String, vararg extra: Pair<String, Any?>) = JSONObject().apply {
        put("id", id); put("content", content); put("project_id", "P"); put("description", "")
        put("checked", false); put("is_deleted", false); put("updated_at", "2026-12-13T10:00:00Z")
        put("parent_id", JSONObject.NULL); put("section_id", JSONObject.NULL); put("due", JSONObject.NULL)
        extra.forEach { (k, v) -> put(k, v ?: JSONObject.NULL) }
    }

    private fun resp(items: List<JSONObject> = emptyList(), sections: List<JSONObject> = emptyList()) =
        JSONObject().put("items", JSONArray(items)).put("sections", JSONArray(sections))

    /** Pretends Todoist accepted every command: temp ids get real ids "R1", "R2"… */
    private fun acceptAll(cmds: List<TodoistCommand>): Map<String, String> {
        val temp = HashMap<String, String>()
        var n = 0
        cmds.forEach { c -> c.tempId?.let { temp[it] = "R${++n}" } }
        cmds.forEach { it.onOk(temp) }
        return temp
    }

    @Test fun repeatStrings() {
        assertEquals(TaskRepeat.DAILY, TodoistMerge.repeatOf("every day at 9am"))
        assertEquals(TaskRepeat.DAILY, TodoistMerge.repeatOf("ev day"))
        assertEquals(TaskRepeat.WEEKDAYS, TodoistMerge.repeatOf("every workday"))
        assertEquals(TaskRepeat.WEEKLY, TodoistMerge.repeatOf("every monday"))
        assertEquals(TaskRepeat.WEEKLY, TodoistMerge.repeatOf("every week starting dec 20"))
        assertEquals(TaskRepeat.MONTHLY, TodoistMerge.repeatOf("every 15th"))
        assertEquals(TaskRepeat.YEARLY, TodoistMerge.repeatOf("every! year"))
        assertEquals(TaskRepeat.NONE, TodoistMerge.repeatOf("every 2 weeks"))
    }

    @Test fun dueFormats() {
        assertEquals(TodoDue(day, null, TaskRepeat.NONE), TodoistMerge.parseDue(JSONObject().put("date", "2026-12-20")))
        assertEquals(TodoDue(day, 14 * 60 + 30, TaskRepeat.NONE), TodoistMerge.parseDue(JSONObject().put("date", "2026-12-20T14:30:00.000000")))
        assertEquals(TodoDue(day, 9 * 60, TaskRepeat.DAILY),
            TodoistMerge.parseDue(JSONObject().put("date", "2026-12-20T09:00:00").put("is_recurring", true).put("string", "every day at 9")))
    }

    @Test fun newRemoteTaskWithSectionAndSubtask() {
        val l = link()
        val r = resp(
            items = listOf(
                item("T1", "Read chapter 4", "section_id" to "S1", "description" to "Pages 40-60\n\nFrom Openink: Physics · p. 3",
                    "due" to JSONObject().put("date", "2026-12-20")),
                item("T2", "Make notes", "parent_id" to "T1", "checked" to true),
            ),
            sections = listOf(JSONObject().put("id", "S1").put("name", "Physics").put("project_id", "P")),
        )
        val s = TodoistMerge.applyRead(TaskStore.State(), l, r, 1000)
        assertEquals(1, s.tasks.size)
        val t = s.tasks[0]
        assertEquals("Read chapter 4", t.title)
        assertEquals("Pages 40-60", t.notes)
        assertEquals(day, t.dueDay)
        assertEquals("Physics", s.list(t.listId)!!.name)
        assertEquals(listOf("Make notes" to true), t.subtasks.map { it.title to it.done })
        // Nothing to send back.
        assertTrue(TodoistMerge.buildPush(s, l) { "" }.isEmpty())
    }

    @Test fun bothSidesChangeDifferentFields() {
        val l = link()
        var s = TodoistMerge.applyRead(TaskStore.State(), l, resp(listOf(item("T1", "Essay"))), 1000)
        val id = s.tasks[0].id
        // Openink renames it; Todoist adds a date.
        s = s.copy(tasks = s.tasks.map { it.copy(title = "Essay draft", updatedAt = 2000) })
        s = TodoistMerge.applyRead(s, l, resp(listOf(item("T1", "Essay", "due" to JSONObject().put("date", "2026-12-20")))), 3000)
        val t = s.task(id)!!
        assertEquals("Essay draft", t.title)
        assertEquals(day, t.dueDay)
        val cmds = TodoistMerge.buildPush(s, l) { "" }
        assertEquals(listOf("item_update"), cmds.map { it.type })
        assertEquals("Essay draft", cmds[0].args.getString("content"))
        assertFalse(cmds[0].args.has("due"))
        acceptAll(cmds)
        // Todoist echoes our rename: nothing changes, nothing to send.
        val again = TodoistMerge.applyRead(s, l, resp(listOf(item("T1", "Essay draft", "due" to JSONObject().put("date", "2026-12-20")))), 4000)
        assertSame(s, again)
        assertTrue(TodoistMerge.buildPush(again, l) { "" }.isEmpty())
    }

    @Test fun sameFieldNewerWins() {
        val l = link()
        var s = TodoistMerge.applyRead(TaskStore.State(), l, resp(listOf(item("T1", "A"))), 1000)
        // Local edit is older than Todoist's (updated_at 2026-12-13T10:00Z ≈ 1.8e12 ms).
        s = s.copy(tasks = s.tasks.map { it.copy(title = "Local", updatedAt = 5000) })
        s = TodoistMerge.applyRead(s, l, resp(listOf(item("T1", "Remote"))), 6000)
        assertEquals("Remote", s.tasks[0].title)
    }

    @Test fun localNewTaskInNewList() {
        val l = link()
        val list = TaskList("L1", "Exams", 0, 1.0, 1)
        val task = TaskItem("A", "Revise", listId = "L1", dueDay = day, dueMinute = 9 * 60, repeat = TaskRepeat.WEEKLY,
            subtasks = listOf(Subtask("s1", "Ch 1", done = true)), updatedAt = 1)
        val s = TaskStore.State(tasks = listOf(task), lists = listOf(list))
        val cmds = TodoistMerge.buildPush(s, l) { "" }
        assertEquals(listOf("section_add", "item_add", "item_add", "item_close"), cmds.map { it.type })
        val add = cmds[1]
        assertEquals(cmds[0].tempId, add.args.getString("section_id"))
        val due = add.args.getJSONObject("due")
        assertEquals("2026-12-20T09:00:00", due.getString("date"))
        assertEquals("every week at 09:00", due.getString("string"))
        assertEquals(add.tempId, cmds[2].args.getString("parent_id"))
        // A later batch gets the real ids in place of temp ones.
        val temp = acceptAll(cmds)
        assertEquals(temp[add.tempId], cmds[2].json(temp).getJSONObject("args").getString("parent_id"))
        assertEquals("R1", l.lists["L1"]!!.sectionId)
        assertEquals("R2", l.tasks["A"]!!.todoistId)
        assertEquals(SubRec("R3", "Ch 1", true), l.tasks["A"]!!.subs["s1"])
        assertTrue(TodoistMerge.buildPush(s, l) { "" }.isEmpty())
    }

    @Test fun doneThenCleared() {
        val l = link()
        var s = TodoistMerge.applyRead(TaskStore.State(), l, resp(listOf(item("T1", "Buy ink"))), 1000)
        s = s.copy(tasks = s.tasks.map { it.copy(done = true, updatedAt = 2000) })
        val cmds = TodoistMerge.buildPush(s, l) { "" }
        assertEquals(listOf("item_close"), cmds.map { it.type })
        acceptAll(cmds)
        // Clear completed: forgotten here, left in Todoist's history.
        s = s.copy(tasks = emptyList())
        assertTrue(TodoistMerge.buildPush(s, l) { "" }.isEmpty())
        assertTrue(l.tasks.isEmpty())
    }

    @Test fun remoteDeleteAndLocalDelete() {
        val l = link()
        var s = TodoistMerge.applyRead(TaskStore.State(), l, resp(listOf(item("T1", "One"), item("T2", "Two"))), 1000)
        s = TodoistMerge.applyRead(s, l, resp(listOf(item("T1", "One", "is_deleted" to true))), 2000)
        assertEquals(listOf("Two"), s.tasks.map { it.title })
        s = s.copy(tasks = emptyList())
        val cmds = TodoistMerge.buildPush(s, l) { "" }
        assertEquals(listOf("item_delete"), cmds.map { it.type })
        assertEquals("T2", cmds[0].args.getString("id"))
    }

    @Test fun twinsAreLinkedNotDuplicated() {
        val l = link()
        val local = TaskItem("A", "Call Sam", updatedAt = 1)
        val s = TodoistMerge.applyRead(TaskStore.State(tasks = listOf(local)), l, resp(listOf(item("T9", "call sam"))), 1000)
        assertEquals(1, s.tasks.size)
        assertEquals("T9", l.tasks["A"]!!.todoistId)
    }

    @Test fun linkLineIsSentNotRead() {
        val l = link()
        val task = TaskItem("A", "Sketch", notes = "Draft", updatedAt = 1)
        val s = TaskStore.State(tasks = listOf(task))
        val cmds = TodoistMerge.buildPush(s, l) { "From Openink: Art · p. 2" }
        assertEquals("Draft\n\nFrom Openink: Art · p. 2", cmds[0].args.getString("description"))
        acceptAll(cmds)
        val back = TodoistMerge.applyRead(s, l, resp(listOf(item("R1", "Sketch", "description" to "Draft\n\nFrom Openink: Art · p. 2"))), 2000)
        assertSame(s, back)
        assertNull(back.tasks[0].link)
    }

    @Test fun unknownRepeatIsLeftAlone() {
        val l = link()
        val due = JSONObject().put("date", "2026-12-20").put("is_recurring", true).put("string", "every 2 weeks")
        var s = TodoistMerge.applyRead(TaskStore.State(), l, resp(listOf(item("T1", "Water plants", "due" to due))), 1000)
        s = s.copy(tasks = s.tasks.map { it.copy(title = "Water the plants", updatedAt = 2000) })
        val cmds = TodoistMerge.buildPush(s, l) { "" }
        assertEquals(1, cmds.size)
        assertFalse(cmds[0].args.has("due"))
    }
}
