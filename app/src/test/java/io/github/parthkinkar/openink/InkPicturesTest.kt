package io.github.parthkinkar.openink

import io.github.parthkinkar.openink.canvas.InkChange
import io.github.parthkinkar.openink.canvas.InkWork
import io.github.parthkinkar.openink.canvas.PagedCanvasView
import io.github.parthkinkar.openink.storage.StrokeCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Drawing ink on helper threads, and building strokes on all cores when a notebook opens. */
class InkPicturesTest {
    private class Job(val work: () -> Unit) : InkWork.Job() { override fun run() = work() }

    private fun waitFor(what: () -> Boolean) {
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!what() && System.nanoTime() < until) Thread.sleep(2)
        assertTrue(what())
    }

    @Test fun everyPictureIsMadeOnceEvenWhenAskedForAgainAndAgain() {
        val made = AtomicInteger()
        val told = AtomicInteger()
        val work = InkWork { told.incrementAndGet() }
        val jobs = List(40) { Job { made.incrementAndGet(); Thread.sleep(1) } }
        repeat(20) { work.want(jobs); Thread.sleep(1) } // as every frame does
        waitFor { jobs.all { it.done } && told.get() == 40 }
        assertEquals(40, made.get())
    }

    @Test fun whatIsNoLongerWantedIsLeftOut() {
        val go = CountDownLatch(1)
        val work = InkWork {}
        val first = List(30) { Job { go.await() } }
        work.want(first)
        val second = List(3) { Job { go.await() } }
        work.want(second)
        go.countDown()
        waitFor { second.all { it.done } }
        assertTrue(first.count { it.done } <= 2) // at most the ones already begun
    }

    @Test fun aFailureIsDoneTooSoNothingWaitsForever() {
        val work = InkWork {}
        val broken = Job { error("no") }
        work.want(listOf(broken))
        waitFor { broken.done }
        // And the helper goes on working.
        val next = Job {}
        work.want(listOf(next))
        waitFor { next.done }
    }

    @Test fun onlyInkAddedOnTopIsDrawnOverAPicture() {
        val a = Any(); val b = Any(); val c = Any()
        assertTrue(InkChange.of(listOf(a, b), listOf(a, b, c))!!.onTop)
        assertFalse(InkChange.of(listOf(a, b), listOf(a, c, b))!!.onTop) // an undo that puts it back below
        assertFalse(InkChange.of(listOf(a, b, c), listOf(a, b))!!.onTop)
        assertFalse(InkChange.of(listOf(a, b), listOf(a, c))!!.onTop)
    }

    @Test fun pagesAreReadAroundTheOneOnScreen() {
        fun order(from: Int, count: Int): List<Int> {
            val left = (0 until count).toMutableSet()
            return buildList { while (true) { val n = PagedCanvasView.PageState.nextToRead(left, from) ?: break; add(n); left -= n } }
        }
        assertEquals(listOf(0, 1, 2, 3), order(0, 4))
        assertEquals(listOf(2, 3, 1, 4, 0), order(2, 5))
        assertEquals(listOf(4, 3, 2, 1, 0), order(4, 5))
    }

    @Test fun strokesKeepTheirOrderWhenBuiltTogether() {
        val items = List(5_000) { it }
        assertEquals(items.map { it * 2 }, StrokeCodec.inOrder(items, together = true) { it * 2 })
        assertEquals(items.map { it * 2 }, StrokeCodec.inOrder(items, together = false) { it * 2 })
        assertEquals(emptyList<Int>(), StrokeCodec.inOrder(emptyList<Int>(), together = true) { it })
    }

    @Test fun aBrokenStrokeStillFailsTheWholePage() {
        assertThrows(IllegalArgumentException::class.java) {
            StrokeCodec.inOrder(List(500) { it }, together = true) { require(it != 321); it }
        }
    }
}
