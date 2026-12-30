package io.github.parthkinkar.openink.canvas

import android.graphics.Typeface

/**
 * The user's own fonts for drawing. A text's font is then "own:" and the font's id; [find] is set by
 * the app and gives null when the font isn't on this tablet (the text shows in Sans until it is).
 */
object OwnFonts {
    private const val PREFIX = "own:"

    @Volatile var find: (id: String) -> Typeface? = { null }

    fun key(id: String) = PREFIX + id
    fun idOf(font: String): String? = if (font.startsWith(PREFIX)) font.removePrefix(PREFIX) else null
    fun typeface(font: String): Typeface? = idOf(font)?.let { find(it) }
}
