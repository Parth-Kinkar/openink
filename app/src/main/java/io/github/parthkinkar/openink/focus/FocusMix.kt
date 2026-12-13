package io.github.parthkinkar.openink.focus

/*
 * What can play: the generated sounds (always there), the nature sounds (downloads) and the user's
 * own files, and the rules for mixing up to three of them. Pure (no Android), unit-tested.
 */

/** One sound in the mix and its own volume (0–1, drawn as volume²). */
data class MixLayer(val id: String, val volume: Float = DEFAULT_VOLUME) {
    companion object {
        const val DEFAULT_VOLUME = 0.7f
    }
}

enum class SoundSource { GENERATED, NATURE, OWN }

/** Sounds made on the tablet; [id] is what settings store. */
enum class GeneratedSound(val id: String, val label: String) {
    BINAURAL("binaural", "Binaural beats"),
    WHITE("white", "White noise"),
    PINK("pink", "Pink noise"),
    BROWN("brown", "Brown noise"),
    WIND("wind", "Wind"),
    OCEAN("ocean", "Ocean waves");

    companion object {
        fun of(id: String) = entries.firstOrNull { it.id == id }
    }
}

/**
 * A recorded nature sound, downloaded on demand from the project's "sounds-1" GitHub release.
 * Each file is a seamless Opus loop cut from a CC0 recording on Freesound (see `tools/sounds/`).
 */
data class NatureSound(
    val id: String,
    val label: String,
    val bytes: Long,
    val sha256: String,
    val author: String,
    val freesoundId: Int,
) {
    val fileName get() = "$id.opus"
    val url get() = "$BASE_URL/$fileName"
    val sourceUrl get() = "https://freesound.org/people/$author/sounds/$freesoundId/"

    companion object {
        const val BASE_URL = "https://github.com/Parth-Kinkar/openink/releases/download/sounds-1"

        val ALL = listOf(
            NatureSound("rain", "Rain", 931072, "f5764d47ca08e5e69ea6353fa8ae24d86392d94203608af6445b6dc72d3e371b", "timothyd4y", 527500),
            NatureSound("thunder", "Thunder", 1606262, "6fbf65fef63be435f469bff84780c83de977b28e1231cc423db23b51f35db16f", "fran_marenco", 796529),
            NatureSound("birds", "Forest birds", 1589664, "deb7757d75eb471513f18459bb8158b690e98301170dad2b17ee521705620cb3", "vhio", 798395),
            NatureSound("stream", "Stream", 1610422, "db0c666b23320ddcf50b3f017174f5fcd0880c009cf0ddbb0691a4f2d8918d01", "Petrosilia", 592995),
            NatureSound("fire", "Fireplace", 1683648, "8a2588d264b66fa987c712872a5fc5eb7bd3d958967cf6c408daed304e891cfe", "yfjesse", 734248),
            NatureSound("cafe", "Café", 1638586, "103e17c9c516a772a039a57456ae50f0a3552015ab00f449dfdfcf651df8c7b3", "bittermelonheart", 732984),
            NatureSound("crickets", "Night crickets", 1688448, "81dc017b97643a841c60e83ec6d00c1125449ea1d658077b43a94800a99de764", "ES335-001", 440574),
            NatureSound("train", "Train", 1660379, "f077ab494aeee34296dc4f5c103c633ec55141f07d334b3523f437d87b4d5c01", "nicotep", 559337),
        )

        fun of(id: String) = ALL.firstOrNull { it.id == id }
    }
}

/** A sound the user added from a file. [id] starts with [PREFIX]. */
data class OwnSound(val id: String, val name: String, val file: String, val seconds: Int) {
    companion object {
        const val PREFIX = "own:"
    }
}

object FocusMix {
    const val MAX = 3

    fun sourceOf(id: String) = when {
        GeneratedSound.of(id) != null -> SoundSource.GENERATED
        NatureSound.of(id) != null -> SoundSource.NATURE
        else -> SoundSource.OWN
    }

    /** Result of tapping a sound: the new mix, or [full] when a 4th sound was tapped (mix unchanged). */
    data class Toggle(val mix: List<MixLayer>, val added: Boolean, val full: Boolean)

    fun toggle(mix: List<MixLayer>, id: String, max: Int = MAX): Toggle = when {
        mix.any { it.id == id } -> Toggle(mix.filterNot { it.id == id }, added = false, full = false)
        mix.size >= max -> Toggle(mix, added = false, full = true)
        else -> Toggle(mix + MixLayer(id), added = true, full = false)
    }

    fun setVolume(mix: List<MixLayer>, id: String, v: Float) =
        mix.map { if (it.id == id) it.copy(volume = v.coerceIn(0f, 1f)) else it }

    /** Soft limit for the mixed sound: untouched below 0.7, then bends smoothly towards 1 (loud layers never clip). */
    fun soften(x: Float): Float {
        val a = kotlin.math.abs(x)
        if (a <= 0.7f) return x
        val y = 0.7f + 0.3f * kotlin.math.tanh((a - 0.7f) / 0.3f)
        return if (x < 0) -y else y
    }

    /** "Rain + Café", with the names given by [name] (null = unknown sound, left out). */
    fun label(mix: List<MixLayer>, name: (String) -> String?) = mix.mapNotNull { name(it.id) }.joinToString(" + ")
}
