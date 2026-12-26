package io.github.parthkinkar.openink.update

/** What each version changed, read from `assets/changelog.txt` ("# version", then "- change" lines). */
object Changelog {
    data class Entry(val version: String, val changes: List<String>)

    fun parse(text: String): List<Entry> {
        val entries = mutableListOf<Pair<String, MutableList<String>>>()
        for (line in text.lines()) when {
            line.startsWith("# ") -> entries += line.drop(2).trim() to mutableListOf()
            line.startsWith("- ") -> entries.lastOrNull()?.second?.add(line.drop(2).trim())
        }
        return entries.map { (version, changes) -> Entry(version, changes) }
    }
}
