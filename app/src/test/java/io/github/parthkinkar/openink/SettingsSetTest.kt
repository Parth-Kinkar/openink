package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.settings.SettingsSet
import io.github.parthkinkar.openink.settings.SettingsSync
import io.github.parthkinkar.openink.settings.SettingsSync.Entry
import io.github.parthkinkar.openink.settings.SettingsSync.RemoteFile
import io.github.parthkinkar.openink.settings.ToolId
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Saved settings of each device: what's in a set, reading others' sets, and the files in Drive. */
class SettingsSetTest {
    private val tools = """{"penType":"BRUSH","stylusOnly":true,"penSeen":true}"""
    private fun set(name: String = "Tablet", theme: Any? = "DARK", at: Long = 5) =
        SettingsSet.of(name, at, "2.30.0", mapOf("theme" to theme, "pen_smoothing" to 4, "ai_cloud_consent" to "CLAUDE", "recent_notebooks" to "a,b"), tools, JSONObject().put("focus", 50))

    /** A new setting must be put on one of the two lists. */
    @Test fun everySettingIsEitherSavedOrStays() {
        val source = File("src/main/java/io/github/parthkinkar/openink/settings/AppSettings.kt").readText()
        val keys = Regex("""(string|boolean|int|long)PreferencesKey\("([a-z0-9_]+)"\)""").findAll(source).toList()
        assertTrue(keys.size > 60)
        for (k in keys) {
            val (type, name) = k.destructured
            assertTrue("$name is on exactly one list", (name in SettingsSet.SAVED) != (name in SettingsSet.STAYS))
            SettingsSet.SAVED[name]?.let { assertEquals(name, mapOf("string" to "TEXT", "boolean" to "SWITCH", "int" to "NUMBER")[type], it.name) }
        }
        val names = keys.map { it.groupValues[2] }.toSet()
        assertEquals(emptySet<String>(), (SettingsSet.SAVED.keys + SettingsSet.STAYS) - names)
    }

    @Test fun aSetComesBackAsItWas() {
        val back = SettingsSet.read(set().toJson().toString())!!
        assertEquals("Tablet", back.name)
        assertEquals(5L, back.savedAt)
        assertEquals("DARK", back.settings["theme"])
        assertEquals(4, back.settings["pen_smoothing"])
        assertTrue("never chosen: the default", "pen_pressure" in back.settings && back.settings["pen_pressure"] == null)
        assertEquals(50, back.focus!!.getInt("focus"))
        assertEquals("BRUSH", back.tools!!.getString("penType"))
    }

    @Test fun whatStaysOnTheDeviceIsNotInIt() {
        val text = set().toJson().toString()
        for (word in listOf("CLAUDE", "recent_notebooks", "stylusOnly", "penSeen")) assertFalse(word, word in text)
    }

    @Test fun unknownAndDamagedValuesAreSkipped() {
        val s = SettingsSet.read("""{"openink":"settings","format":9,"name":" \n ","settings":{"theme":"LIGHT","pen_smoothing":"lots","from_the_future":1,"ai_cloud_consent":"CLAUDE"}}""")!!
        assertEquals(mapOf<String, Any?>("theme" to "LIGHT"), s.settings)
        assertEquals("Unnamed device", s.name)
        assertNull(s.tools)
        for (bad in listOf("", "no", "[]", "{}", """{"openink":"settings"}""", """{"openink":"elements","settings":{}}""")) assertNull(bad, SettingsSet.read(bad))
    }

    @Test fun aSetCannotHideEveryTool() {
        val all = ToolId.entries.joinToString(",") { it.name }
        val s = SettingsSet.read("""{"openink":"settings","settings":{"hidden_tools":"$all"}}""")!!
        assertNull(s.settings["hidden_tools"])
    }

    @Test fun whetherOnlyThePenWritesStaysAsItIsHere() {
        val merged = JSONObject(set().toolsOver("""{"penType":"PENCIL","stylusOnly":false}""")!!)
        assertEquals("BRUSH", merged.getString("penType"))
        assertFalse(merged.getBoolean("stylusOnly"))
        assertFalse(merged.has("penSeen"))
        assertNull(set().copy(tools = null).toolsOver("{}"))
    }

    @Test fun savingAgainIsNotAChange() {
        assertEquals(set(at = 1).signature(), set(at = 2).signature())
        assertNotEquals(set().signature(), set(theme = "LIGHT").signature())
        assertNotEquals(set().signature(), set(name = "Phone").signature())
    }

    // ---- Drive -----------------------------------------------------------------------------

    private class Drive : SettingsSync.Remote {
        val content = linkedMapOf<String, Pair<String, String>>() // file id → device, text
        var reads = 0
        var uploads = 0
        override val files get() = content.map { (id, c) -> RemoteFile(id, c.first, c.second.hashCode().toString(), c.second.length.toLong()) }
        override fun text(id: String) = content.getValue(id).second.also { reads++ }
        override fun trash(id: String) { content.remove(id) }
        override fun upload(text: String, name: String, existingId: String?): RemoteFile {
            uploads++
            val id = existingId ?: "file$uploads"
            content[id] = "me" to text
            return files.first { it.id == id }
        }
    }

    @Test fun onlyReadsWhileSavingIsOff() {
        val drive = Drive().apply { content["p"] = "phone" to set("Phone").toJson().toString() }
        val r = SettingsSync.run(drive, "me", emptyList(), emptySet(), null, null)
        assertEquals(listOf("Phone"), r.entries.map { it.set!!.name })
        assertEquals(0, drive.uploads)
        SettingsSync.run(drive, "me", r.entries, emptySet(), null, null)
        assertEquals("unchanged files aren't read again", 1, drive.reads)
    }

    @Test fun goesUpOnceAndAgainAfterAChangeInTheSameFile() {
        val drive = Drive().apply { content["p"] = "phone" to set("Phone").toJson().toString() }
        val first = SettingsSync.run(drive, "me", emptyList(), emptySet(), null, set())
        val second = SettingsSync.run(drive, "me", first.entries, emptySet(), first.pushed, set(at = 9))
        assertEquals(1, drive.uploads)
        val third = SettingsSync.run(drive, "me", second.entries, emptySet(), second.pushed, set(theme = "LIGHT"))
        assertEquals(2, drive.uploads)
        assertEquals(2, drive.content.size)
        assertEquals("LIGHT", third.entries.single { it.deviceId == "me" }.set!!.settings["theme"])
        assertEquals("Phone", SettingsSet.read(drive.content.getValue("p").second)!!.name)
    }

    @Test fun deletedSetsStayAway() {
        val drive = Drive().apply { content["p"] = "phone" to set("Phone").toJson().toString() }
        val r = SettingsSync.run(drive, "me", emptyList(), setOf("p"), null, null)
        assertEquals(emptyList<Entry>(), r.entries)
        assertTrue(drive.content.isEmpty())
        // This device's own, deleted on another one: back only when something changes here.
        val saved = SettingsSync.run(drive, "me", emptyList(), emptySet(), null, set())
        drive.content.clear()
        val gone = SettingsSync.run(drive, "me", saved.entries, emptySet(), saved.pushed, set())
        assertEquals(emptyList<Entry>(), gone.entries)
        assertEquals(1, SettingsSync.run(drive, "me", gone.entries, emptySet(), gone.pushed, set(theme = "LIGHT")).entries.size)
    }

    @Test fun anUnreadableFileDoesNotStopTheRest() {
        val drive = Drive().apply { content["x"] = "old" to "garbage"; content["p"] = "phone" to set("Phone").toJson().toString() }
        val r = SettingsSync.run(drive, "me", emptyList(), emptySet(), null, null)
        assertEquals(listOf(null, "Phone"), r.entries.map { it.set?.name })
    }
}
