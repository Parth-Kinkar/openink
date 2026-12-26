package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.ai.Links
import io.github.parthkinkar.openink.export.PageRanges
import io.github.parthkinkar.openink.update.Changelog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SmallRequestsTest {
    @Test fun pageRanges() {
        assertEquals(setOf(1, 2, 3, 5), PageRanges.parse("1-3, 5", 10))
        assertEquals(setOf(3, 4, 5), PageRanges.parse("5 – 3", 5))
        assertEquals(setOf(2), PageRanges.parse(" 2, ", 2))
    }

    @Test fun badPageRanges() {
        for (t in listOf("", " , ", "0", "11", "1-11", "a", "1-", "-3", "1 2", "99999999")) assertNull(t, PageRanges.parse(t, 10))
    }

    @Test fun ignoredLinksAreLeftOut() {
        val found = Links.find("see example.com/Page and notes.me")
        assertEquals(2, found.size)
        val ignored = setOf(Links.key("https://notes.me"))
        assertEquals(listOf("https://example.com/Page"), Links.without(found, ignored).map { it.uri })
        assertEquals(Links.key("https://Notes.me/"), Links.key("http://www.notes.me"))
    }

    @Test fun changelogStartsWithTheBuiltVersion() {
        val list = Changelog.parse(File("src/main/assets/changelog.txt").readText())
        assertTrue(list.all { it.changes.isNotEmpty() })
        assertEquals("2.10.0", list.first().version)
    }
}
