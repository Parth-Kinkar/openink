package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.LayerDrawing
import io.github.parthkinkar.openink.canvas.IdentityInputsMemo
import io.github.parthkinkar.openink.canvas.HiddenLinkMembers
import io.github.parthkinkar.openink.model.LayerDefinition
import io.github.parthkinkar.openink.model.LayerPolicy
import io.github.parthkinkar.openink.model.LayerRegistry
import io.github.parthkinkar.openink.model.NOTES_LAYER_ID
import org.junit.Assert.*
import org.junit.Test

class LayerDrawingTest {
    private data class Item(val name: String, val layer: String?, val highlight: Boolean = false)
    private val notes = LayerDefinition(NOTES_LAYER_ID, "Notes")
    private val top = LayerDefinition("top", "Top")
    private val hidden = LayerDefinition("hidden", "Hidden", visible = false)
    private val locked = LayerDefinition("locked", "Locked", locked = true)

    @Test fun ordinaryNotesPathReturnsSameListWithoutMembershipLookup() {
        val input = listOf(Item("first", null), Item("second", "top"))
        assertSame(input, LayerDrawing.ordered(LayerPolicy(LayerRegistry()), input) {
            error("Notes-only drawing must not look up layer membership")
        })
    }

    @Test fun stableProjectionDropsHiddenButIncludesLockedAndUnknownFallback() {
        val policy = LayerPolicy(LayerRegistry(listOf(notes, hidden, top, locked)))
        val firstTop = Item("top first", "top")
        val secondTop = Item("top second", "top")
        val legacy = Item("legacy", "missing")
        val base = Item("base", NOTES_LAYER_ID)
        val lockedItem = Item("locked", "locked")
        val input = listOf(firstTop, Item("hidden", "hidden"), legacy, lockedItem, secondTop, base)
        val output = LayerDrawing.ordered(policy, input, Item::layer)
        assertEquals(listOf(legacy, base, firstTop, secondTop, lockedItem), output)
        assertSame(firstTop, output[2])
        assertSame(secondTop, output[3])
    }

    @Test fun reorderingChangesOnlyLayerPositionNotOrderWithinEachLayer() {
        val policy = LayerPolicy(LayerRegistry(listOf(top, notes, locked)))
        val input = listOf(Item("n1", null), Item("t1", "top"), Item("l1", "locked"), Item("n2", null), Item("t2", "top"))
        assertEquals(listOf("t1", "t2", "n1", "n2", "l1"), LayerDrawing.ordered(policy, input, Item::layer).map(Item::name))
    }

    @Test fun globalHighlighterBandRemainsUnderAllPenInkAcrossStorageRegions() {
        val policy = LayerPolicy(LayerRegistry(listOf(notes, top, locked, hidden)))
        // Canvas storage tile order may interleave layers, and ink may extend beyond a tile.
        val regions = listOf(
            listOf(Item("top pen a", "top"), Item("base highlight", null, true)),
            listOf(Item("base pen", null), Item("top highlight", "top", true), Item("top pen b", "top"), Item("locked highlight", "locked", true), Item("hidden pen", "hidden"))
        )
        val ordered = LayerDrawing.ordered(policy, regions.flatten(), Item::layer)
        val (highlights, pen) = ordered.partition(Item::highlight)
        assertEquals(listOf("base highlight", "top highlight", "locked highlight", "base pen", "top pen a", "top pen b"), (highlights + pen).map(Item::name))
    }

    @Test fun allHiddenProducesAnEmptyVisualProjection() {
        val policy = LayerPolicy(LayerRegistry(listOf(notes.copy(visible = false), hidden)))
        assertEquals(emptyList<Item>(), LayerDrawing.ordered(policy, listOf(Item("legacy", null), Item("hidden", "hidden")), Item::layer))
    }

    @Test fun largeMixedListLooksUpEachMembershipOnlyOnceAndPreservesReferences() {
        val policy = LayerPolicy(LayerRegistry(listOf(notes, top, hidden, locked)))
        val input = List(100_000) { i -> Item("$i", listOf("top", "hidden", NOTES_LAYER_ID, "locked")[i % 4]) }
        var lookupCount = 0
        val order = LayerDrawing.indices(policy, input.size) { i -> lookupCount++; input[i].layer }
        assertEquals(input.size, lookupCount)
        assertEquals(75_000, order.size)
        assertEquals(input.indices.filter { it % 4 == 2 }, order.take(25_000))
        assertEquals(input.indices.filter { it % 4 == 0 }, order.drop(25_000).take(25_000))
        assertEquals(input.indices.filter { it % 4 == 3 }, order.drop(50_000))
    }

    @Test fun visibleLinkBadgesWithHiddenMembersDoNotExposeSavedGeometry() {
        val hidden = HiddenLinkMembers(setOf("ink_link"), setOf("hidden_shape"))
        assertTrue(hidden.hides("ink_link", emptyList()))
        assertTrue(hidden.hides("object_link", listOf("visible_text", "hidden_shape")))
        assertFalse(hidden.hides("standalone", emptyList()))
        assertFalse(hidden.hides("visible_link", listOf("visible_text")))
        assertFalse(HiddenLinkMembers(emptySet(), emptySet()).hides("ink_link", listOf("hidden_shape")))
    }

    @Test fun unchangedRegionProjectionIdentitySkipsAllBandWorkEvenWhenListWrapperChanges() {
        class Region(val n: Int)
        val first = Region(1)
        val second = Region(2)
        val memo = IdentityInputsMemo<Region, Any>()
        var builds = 0
        fun get(vararg regions: Region): Any = memo.get(regions.toList()) { builds++; Any() }
        val initial = get(first, second)
        repeat(60) { assertSame(initial, get(first, second)) }
        assertEquals(1, builds)
        assertNotSame(initial, get(first, Region(2))) // equal content is not a revision identity
        assertNotSame(initial, get(second, first))
        assertEquals(3, builds)
    }

    @Test fun sixtySteadyFramesOn100KInkDoNotRepeatMembershipLookup() {
        class Region
        val region = Region()
        val policy = LayerPolicy(LayerRegistry(listOf(notes, hidden, top)))
        val memo = IdentityInputsMemo<Region, IntArray>()
        var lookups = 0
        repeat(60) {
            val order = memo.get(listOf(region)) {
                LayerDrawing.indices(policy, 100_000) { i -> lookups++; if (i % 2 == 0) "top" else NOTES_LAYER_ID }
            }
            assertEquals(100_000, order.size)
        }
        assertEquals(100_000, lookups) // not 6,000,000 on these sixty frames
    }
}
