package me.itishri.bolkey

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * The learned words the user also uses in dictation (names, mostly) and how to spell them. After recognition, words that
 * sound like one of them are replaced with it. Works on text, so it is the same for every voice model.
 *
 * Two ways a name is found:
 * - "Heard as": an exact phrase the user gave ("bulky" for Bolkey). Always replaced, ordinary word or not.
 * - By sound: up to [MAX_WORDS] words in a row that sound close enough. Ordinary dictionary words
 *   need to be a much closer match, so normal sentences stay as they are.
 */
object MyNames {
    /** How alike a word must sound (0 to 1), and how much more when every word is an ordinary one. */
    private const val CLOSE = 0.72
    private const val ORDINARY_EXTRA = 0.28
    private const val MAX_WORDS = 4
    /** Shorter sounds (Jui, Sai) match too much by chance: exact spelling or "heard as" only. */
    private const val MIN_SOUND = 4
    /** From this many names on, Settings > Learned words warns that long lists cause wrong matches. */
    const val MANY = 40

    private val WORD = Regex("\\p{L}[\\p{L}\\p{M}]*(?:['\u2019]\\p{L}+)?")
    private val POSSESSIVE = Regex("['\u2019][sS]$")
    /** A match may run over a space, comma or hyphen, never over a sentence end or a line. */
    private val JOIN = Regex("[ ,\\-]+")

    private class Hit(val score: Double, val first: Int, val last: Int, val name: String)

    /** [text] with the names in [names] (name to its "heard as" phrases) spelled right. [ordinary]: is this lower-case word in the dictionary? */
    fun fix(text: String, names: Map<String, List<String>>, ordinary: (String) -> Boolean): String {
        if (names.isEmpty() || text.isBlank()) return text
        val spans = WORD.findAll(text).map { m ->
            val own = POSSESSIVE.find(m.value)?.value?.length ?: 0
            m.range.first to m.range.last + 1 - own
        }.toList()
        val words = spans.map { (a, b) -> text.substring(a, b).lowercase().replace('\u2019', '\'') }
        val known = words.map(ordinary)
        val exact = HashMap<List<String>, Pair<String, Double>>()
        for ((name, heard) in names) heard.forEach { h -> split(h).takeIf { it.isNotEmpty() }?.let { exact.putIfAbsent(it, name to 2.0) } }
        for (name in names.keys) split(name).takeIf { it.isNotEmpty() }?.let { exact[it] = name to 3.0 }
        val sounds = names.keys.map { it to sound(it) }.filter { it.second.length >= MIN_SOUND }
        val longest = maxOf(MAX_WORDS, exact.keys.maxOfOrNull { it.size } ?: 0)

        val hits = ArrayList<Hit>()
        for (i in words.indices) for (j in i until minOf(words.size, i + longest)) {
            if (j > i && !JOIN.matches(text.substring(spans[j - 1].second, spans[j].first))) break
            val here = words.subList(i, j + 1)
            exact[here]?.let { hits += Hit(it.second, i, j, it.first) }
            if (j - i >= MAX_WORDS) continue
            val bar = CLOSE + if ((i..j).all { known[it] }) ORDINARY_EXTRA else 0.0
            val s = sound(here.joinToString(""))
            for ((name, want) in sounds) {
                val score = alike(s, want, bar)
                if (score >= bar - 1e-9) hits += Hit(score, i, j, name)
            }
        }
        // Best match first; a word is used once. On a tie the shorter match wins, so no extra word is swallowed.
        hits.sortWith(compareByDescending<Hit> { it.score }.thenBy { it.last - it.first }.thenBy { it.first })
        val used = BooleanArray(words.size)
        val keep = hits.filter { h -> (h.first..h.last).none { used[it] }.also { free -> if (free) for (k in h.first..h.last) used[k] = true } }
        var out = text
        for (h in keep.sortedByDescending { it.first }) {
            val a = spans[h.first].first; val b = spans[h.last].second; val here = text.substring(a, b)
            // Spoken "all caps": SHRIKANT is already right.
            if (here.equals(h.name, ignoreCase = true) && here == here.uppercase()) continue
            out = out.replaceRange(a, b, h.name)
        }
        return out
    }

    private fun split(phrase: String) = WORD.findAll(phrase).map { it.value.lowercase().replace('\u2019', '\'') }.toList()

    /** Spellings that sound the same (or nearly, to an English voice model) written one way. Order matters. */
    private val SAME = listOf("dny" to "ny", "gny" to "ny", "sch" to "s", "sh" to "s", "ch" to "c", "ph" to "f", "bh" to "b", "dh" to "d",
        "th" to "t", "gh" to "g", "kh" to "k", "jh" to "j", "wh" to "v", "w" to "v", "ck" to "k", "q" to "k", "x" to "ks", "z" to "s",
        "ee" to "i", "oo" to "u", "ou" to "u", "ow" to "au", "aw" to "au", "ay" to "e", "ai" to "e", "ey" to "i", "y" to "i")

    private fun sound(s: String): String {
        var t = Suggest.fold(s).filter { it in 'a'..'z' }
        for ((a, b) in SAME) t = t.replace(a, b)
        return buildString { for (c in t) if (isEmpty() || last() != c) append(c) }
    }

    private fun vowel(c: Char) = c in "aeiou"
    private fun drop(c: Char) = if (vowel(c)) 0.5 else 1.0
    private val PAIRS = setOf("bp", "dt", "gk", "ck", "cs", "bv", "js")
    private fun swap(a: Char, b: Char) = when {
        a == b -> 0.0
        vowel(a) && vowel(b) -> 0.4
        "${minOf(a, b)}${maxOf(a, b)}" in PAIRS -> 0.5
        else -> 1.2
    }

    /** 1 = sounds the same, 0 = nothing alike. Vowel slips count less than consonant slips. Stops early (0) when it cannot reach [bar]. */
    private fun alike(a: String, b: String, bar: Double): Double {
        val n = maxOf(a.length, b.length)
        if (a.isEmpty() || kotlin.math.abs(a.length - b.length) * 0.5 / n > 1 - bar + 1e-9) return 0.0
        var row = DoubleArray(b.length + 1)
        for (j in b.indices) row[j + 1] = row[j] + drop(b[j])
        for (x in a) {
            val next = DoubleArray(b.length + 1); next[0] = row[0] + drop(x)
            for (j in b.indices) next[j + 1] = minOf(row[j] + swap(x, b[j]), row[j + 1] + drop(x), next[j] + drop(b[j]))
            row = next
        }
        return 1 - row[b.length] / n
    }

    // --- Storage: one JSON object in the settings, so backup carries it ---

    const val KEY = "myNames"

    fun toJson(names: Map<String, List<String>>): String =
        JSONObject().apply { names.forEach { (n, h) -> put(n, JSONArray(h)) } }.toString()

    fun fromJson(s: String?): Map<String, List<String>> = runCatching {
        val o = JSONObject(s ?: "{}")
        o.keys().asSequence().associateWith { k -> o.getJSONArray(k).let { a -> (0 until a.length()).map(a::getString) } }
            .toSortedMap(String.CASE_INSENSITIVE_ORDER)
    }.getOrDefault(emptyMap())

    // --- Phone side ---

    @Volatile private var words: Set<String>? = null

    /** The English word list, read once and only when the user has names. */
    private fun dictionary(ctx: Context): Set<String> = words ?: synchronized(this) {
        words ?: HashSet<String>(100_000).also { set ->
            ctx.assets.open("dict_en.txt").bufferedReader().useLines { l -> l.forEach { set += Suggest.fold(it.substringBefore('\t')) } }
            words = set
        }
    }

    /** Read the word list in the background when recording starts, so the text does not wait for it. */
    fun warm(ctx: Context, prefs: Prefs) {
        if (words == null && prefs.myNames.isNotEmpty()) Thread { runCatching { dictionary(ctx) } }.start()
    }

    /** [text] with the user's names fixed. If anything goes wrong the text comes back as it was heard. */
    fun apply(ctx: Context, prefs: Prefs, text: String): String {
        val names = prefs.myNames
        if (names.isEmpty()) return text
        return runCatching { val d = dictionary(ctx); fix(text, names) { Suggest.fold(it) in d } }.getOrDefault(text)
    }
}
