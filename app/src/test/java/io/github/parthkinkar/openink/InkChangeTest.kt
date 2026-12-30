package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.InkChange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** What of a very full page is drawn again after an edit. */
class InkChangeTest {
    private class S
    private val all = List(100) { S() }

    private fun touched(old: List<S>, new: List<S>) = InkChange.of(old, new)!!.touched

    @Test fun onlyWhatDiffersIsTouched() {
        assertNull(InkChange.of(all, all.toList()))
        val new = S()
        assertEquals("written", listOf(new), touched(all, all + new))
        assertEquals("erased", listOf(all[7]), touched(all, all - all[7]))
        assertEquals("cut in two", 3, touched(all, all.take(7) + S() + S() + all.drop(8))!!.size)
        assertEquals("two far apart are hidden", listOf(all[3], all[90]), touched(all, all - all[3] - all[90]))
        assertNull("another order: everything", touched(all, all.reversed()))
        assertEquals("the first ink", 100, touched(emptyList(), all)!!.size)
        assertEquals("all cleared", 100, touched(all, emptyList())!!.size)
    }

    /** Groups as InkTiles keeps them. */
    private fun regroup(groups: List<List<S>>, new: List<S>): List<List<S>> {
        val change = InkChange.of(groups.flatten(), new) ?: return groups
        val kept = InkChange.regroup(groups.map { it.size }, change, 32)
        return groups.subList(0, kept.first) + new.subList(kept.from, kept.to).chunked(32) + groups.subList(groups.size - kept.last, groups.size)
    }

    @Test fun groupsAlwaysHoldAllInkInOrder() {
        val random = Random(4)
        var ink = all
        var groups = regroup(emptyList(), ink)
        repeat(2000) {
            val at = random.nextInt(ink.size + 1)
            ink = when (random.nextInt(5)) {
                0 -> if (ink.size > 5) ink - ink[random.nextInt(ink.size)] else ink
                1 -> ink.take(at) + S() + S() + ink.drop(at + 1)
                2 -> if (random.nextInt(20) == 0) ink.shuffled(random) else ink + S()
                3 -> if (ink.size > 60) ink.filterIndexed { i, _ -> i % 9 != 0 } else ink
                else -> ink + S()
            }
            groups = regroup(groups, ink)
            val flat = groups.flatten()
            assertEquals(ink.size, flat.size)
            assertTrue(ink.indices.all { ink[it] === flat[it] })
            assertTrue(groups.all { it.size in 1..32 })
        }
    }

    @Test fun writingOnFillsTheLastGroup() {
        var ink = emptyList<S>()
        var groups = emptyList<List<S>>()
        repeat(200) { ink = ink + S(); groups = regroup(groups, ink) }
        assertEquals(7, groups.size)
        val first = groups[0]
        groups = regroup(groups, ink - ink[100])
        assertTrue("groups away from an edit are kept", groups[0] === first)
    }
}
