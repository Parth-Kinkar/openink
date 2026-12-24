package io.github.parthkinkar.openink.graph

import kotlin.math.ceil
import kotlin.math.ln

/** How often a term is in one note, and on which pages (0-based, in order; empty for a canvas). */
class TermUse(val count: Int, val pages: List<Int>)

/** The words and two-word phrases of one note. */
class NoteTerms(val uses: Map<String, TermUse>)

/** A term several notes have in common. [score]: higher = says more about those notes. */
class SharedTerm(val term: String, val uses: Map<String, TermUse>, val score: Float)

/**
 * Key terms: words and two-word phrases that a few notes share and the rest don't ("eigenvalue",
 * "gradient descent"). Plain counting, no AI model: a term scores high when it's used often in its
 * notes and by few notes overall (the idea behind tf-idf).
 */
object KeyTerms {

    /** Counts the terms of one note: [pages] in order, each with its lines of text ([canvas]: no page numbers). */
    fun read(pages: List<List<String>>, canvas: Boolean = false): NoteTerms {
        val repeated = repeatedLines(pages)
        val counts = HashMap<String, Int>()
        val where = HashMap<String, MutableList<Int>>()
        fun add(term: String, page: Int) {
            counts[term] = (counts[term] ?: 0) + 1
            if (!canvas) where.getOrPut(term) { ArrayList(2) }.let { if (it.lastOrNull() != page) it.add(page) }
        }
        pages.forEachIndexed { page, lines ->
            for (line in lines) {
                if (repeated.isNotEmpty() && lineKey(line) in repeated) continue
                var previous: String? = null
                var previousEnd = -1
                for (m in WORD.findAll(line)) {
                    val word = normalise(m.value)
                    val joined = previousEnd >= 0 && line.substring(previousEnd, m.range.first).all { it == ' ' || it == '-' }
                    previousEnd = m.range.last + 1
                    if (word == null) { previous = null; continue }
                    if (word.length >= MIN_WORD || word[0].isUpperCase()) add(word, page)
                    if (joined && previous != null && previous != word) add("$previous $word", page)
                    previous = word
                }
            }
        }
        return NoteTerms(counts.mapValues { (t, n) -> TermUse(n, where[t].orEmpty()) })
    }

    /** The terms at least two of [notes] share, best first. */
    fun shared(notes: Map<String, NoteTerms>): List<SharedTerm> {
        val byTerm = HashMap<String, HashMap<String, TermUse>>()
        for ((id, note) in notes) for ((term, use) in note.uses) byTerm.getOrPut(term) { HashMap(2) }[id] = use
        val total = notes.values.count { it.uses.isNotEmpty() }
        // A word most notes have says nothing about any of them.
        val most = if (total <= 5) total else maxOf(5, ceil(total * MOST_NOTES).toInt())
        val found = byTerm.filterValues { it.size in 2..most }
        // "gradient" adds nothing beside "gradient descent" when it's in the same notes and rarely alone.
        val covered = HashSet<String>()
        for ((phrase, uses) in found) {
            if (' ' !in phrase) continue
            val n = uses.values.sumOf { it.count }
            for (word in phrase.split(' ')) {
                val alone = found[word] ?: continue
                if (alone.keys == uses.keys && alone.values.sumOf { it.count } <= n * 1.5f) covered += word
            }
        }
        return found.filterKeys { it !in covered }.map { (term, uses) ->
            val often = uses.values.sumOf { ln(1.0 + it.count) } / uses.size
            val rare = ln(1.0 + total.toDouble() / uses.size)
            val reach = ln(1.0 + uses.size)
            SharedTerm(term, uses, (often * rare * reach * if (' ' in term) 1.5 else 1.0).toFloat())
        }.sortedWith(compareByDescending<SharedTerm> { it.score }.thenBy { it.term })
    }

    /** How many of [available] terms the graph shows for the "fewer – more" slider (0–1). */
    fun shownCount(level: Float, available: Int): Int {
        val few = minOf(available, FEWEST)
        // Even steps up to 40, then faster: a small library shows about half its terms at the middle.
        val even = minOf(available, 40)
        return few + (level * (even - few) + level * level * (minOf(available, MOST) - even)).toInt()
    }

    /** Lines on most pages of a longer note: headers and footers ("Lecture 4 · Physics dept."). */
    private fun repeatedLines(pages: List<List<String>>): Set<String> {
        if (pages.size < 4) return emptySet()
        val seen = HashMap<String, Int>()
        for (p in pages) p.map(::lineKey).filter { it.isNotEmpty() }.toSet().forEach { seen[it] = (seen[it] ?: 0) + 1 }
        return seen.filterValues { it >= 4 && it > pages.size / 2 }.keys
    }

    /** Page numbers change on a header line; its words don't. */
    private fun lineKey(line: String) = line.lowercase().filter { it.isLetter() || it == ' ' }.trim()

    /** One spelling per word (lower case, singular; short all-capitals words stay: "SVD"), or null if it's no term. */
    internal fun normalise(raw: String): String? {
        val lower = raw.lowercase()
        if (lower in STOP) return null
        if (raw.length in 2..5 && raw.all { it.isUpperCase() }) return raw
        if (lower.length < 3) return null
        val word = singular(lower)
        return word.takeIf { it !in STOP && it.length >= 3 }
    }

    private fun singular(w: String): String = when {
        w.length < 5 || w in KEEP_S || !w.endsWith("s") -> w
        w.endsWith("ss") || w.endsWith("us") || w.endsWith("is") -> w
        w.endsWith("ies") -> w.dropLast(3) + "y"
        w.endsWith("sses") || w.endsWith("xes") || w.endsWith("ches") || w.endsWith("shes") -> w.dropLast(2)
        else -> w.dropLast(1)
    }

    private val WORD = Regex("""\p{L}[\p{L}\p{M}]*""")
    private const val MIN_WORD = 4
    private const val MOST_NOTES = 0.35
    private const val FEWEST = 6
    private const val MOST = 120
    private val KEEP_S = setOf("series", "species", "bias", "atlas", "canvas", "lens", "physics", "mathematics", "statistics", "dynamics", "mechanics", "electronics", "economics", "thermodynamics", "optics", "kinetics", "genetics")

    /** Everyday words, and words every study note has ("example", "chapter"). */
    private val STOP: Set<String> = (
        "the and for are but not you all any can had her was one our out day get has him his how man new now old see two way who boy did its let put say she too use " +
        "that with have this will your from they know want been good much some time very when come here just like long make many more only over such take than them well were what " +
        "about above after again against also although always among another anyone anything around because become becomes been before begin behind being below beside best better between beyond both bring brought " +
        "cannot could does doesn doing done down during each either else enough even ever every everyone everything except few find first following follow follows found four five give given gives goes going gone great had having hence hers herself himself however " +
        "http https www com org instead into itself keep kind last later least left less likely little look made mainly makes making maybe mean means might mine most must myself near need needs neither never next none nothing often once ones onto other others ought ours ourselves own " +
        "part perhaps possible quite rather really right same second seem seems seen several shall should show shown shows side since small something sometimes still stop sure taken tell their theirs themselves then there therefore these thing things think third those though three through thus together toward towards tried true try " +
        "under until upon used useful user uses using usually various want wants wasn went were weren whatever where whereas whether which while whom whose why within without won work works would wouldn yes yet you yours yourself " +
        "example examples figure figures chapter chapters section sections page pages lecture lectures lesson note notes notebook question questions answer answers exercise exercises assignment homework class course unit topic topics summary introduction conclusion contents table slide slides " +
        "name date number numbers total value values case cases type types form forms line lines word words point points step steps important remember definition define defined called consider suppose assume assuming let denote denotes write written read reading different simple simply general generally specific similar example " +
        "today tomorrow yesterday week month year monday tuesday wednesday thursday friday saturday sunday january february march april june july august september october november december " +
        "add added able across actually ago almost along already based basic big bit call change check common complete contain contains correct create current data end etc fact false fig get gets getting got high idea increase kept large level list low main max min move non per place problem problems real reason result results run set sets start state student students system test text top turn undefined untitled view"
        ).split(' ').toSet()
}
