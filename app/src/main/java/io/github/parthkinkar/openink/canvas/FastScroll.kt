package io.github.parthkinkar.openink.canvas

/**
 * Rules of the fast-scroll handle at the edge of a page notebook. A *share* is how far the notebook
 * is scrolled: 0 at its start, 1 at its end. Lengths on the edge are in pixels.
 */
internal object FastScroll {
    /** Shorter notebooks have no handle: a swipe is enough there. */
    const val MIN_PAGES = 5

    /** Where the handle's top is on an edge of length [track]. */
    fun handleTop(share: Float, track: Float, handle: Float): Float = share.coerceIn(0f, 1f) * (track - handle).coerceAtLeast(0f)

    /** The share for a finger at [y] on the edge that took hold of the handle [grip] below its top. */
    fun shareAt(y: Float, grip: Float, track: Float, handle: Float): Float {
        val room = track - handle
        return if (room <= 0f) 0f else ((y - grip) / room).coerceIn(0f, 1f)
    }
}
