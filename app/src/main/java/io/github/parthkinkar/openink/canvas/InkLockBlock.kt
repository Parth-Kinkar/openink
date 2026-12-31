package io.github.parthkinkar.openink.canvas

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

/**
 * Which strokes are locked: the part of an `.ink` file after the layers, only there if any are. Older versions of
 * the app don't read this far, so there the ink isn't locked.
 *
 * ```
 * int  magic "LOCK"
 * int  number of locked strokes, then the index of each
 * ```
 */
object InkLockBlock {
    private const val MAGIC = 0x4C4F434B // "LOCK"

    fun write(out: DataOutputStream, locked: List<Boolean>) {
        if (locked.none { it }) return
        out.writeInt(MAGIC)
        out.writeInt(locked.count { it })
        locked.forEachIndexed { i, on -> if (on) out.writeInt(i) }
    }

    /** The locked strokes; empty for files without them ([data] must support mark/reset). Damage here never costs the ink. */
    fun read(data: DataInputStream): Set<Int> {
        val out = HashSet<Int>()
        try {
            data.mark(4)
            if (data.readInt() != MAGIC) data.reset() else repeat(data.readInt()) { out += data.readInt() }
        } catch (_: IOException) {
            // What was read so far still counts.
        }
        return out
    }
}
