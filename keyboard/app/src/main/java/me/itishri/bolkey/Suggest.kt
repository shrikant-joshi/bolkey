package me.itishri.bolkey

import android.content.Context
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.ln

/**
 * Word suggestions from a frequency list (AOSP English word list, Apache 2.0) plus words this
 * phone has learned from the user. Suggests only: nothing is ever replaced without a tap.
 */
class Suggest(private val ctx: Context) {
    /** Lower-case word to frequency (0-255 in the AOSP list). */
    @Volatile private var freq: Map<String, Int> = emptyMap()
    /** Lower-case words, sorted, for prefix search. */
    @Volatile private var sorted: Array<String> = emptyArray()
    /** How each word is usually written (keeps "I", "Pune", "don't"). */
    private val display = java.util.concurrent.ConcurrentHashMap<String, String>()
    /** The user's own words: typed by them and not in the dictionary. This is the user dictionary. */
    private val learned = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val learnedFile = File(ctx.filesDir, "learned_words.txt")
    /** Day (since 1970) each learned word was last typed, for Settings > Learned words. */
    private val lastDay = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val lastFile = File(ctx.filesDir, UserWords.LAST_USED)
    /** How often the user typed dictionary words. Only nudges the order of suggestions; never shown as learned words. */
    private val used = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val usedFile = File(ctx.filesDir, USED_FILE)
    private val io = Executors.newSingleThreadScheduledExecutor()

    val ready get() = sorted.isNotEmpty()

    /** Run on the background thread. After [close] there is no thread, so late work is skipped, not a crash. */
    private fun bg(f: () -> Unit) { runCatching { io.execute(f) } }
    private fun bgLookup(f: () -> Unit) { runCatching { lookup.execute(f) } }

    /** Load the word list off the main thread. */
    fun load() = bg { runCatching { loadNow() } }

    private fun loadNow() {
        if (ready) return
        val f = HashMap<String, Int>(80_000)
        ctx.assets.open("dict_en.txt").bufferedReader().useLines { lines ->
            lines.forEach { line ->
                val tab = line.indexOf('\t'); if (tab <= 0) return@forEach
                val w = line.substring(0, tab); val k = fold(w)
                if (k !in f) { f[k] = line.substring(tab + 1).toInt(); display[k] = w }
            }
        }
        seen = learnedFile.lastModified()
        runCatching { readCounts(usedFile, used) }
        runCatching { readCounts(learnedFile, learned) }
        runCatching { readDays(lastFile, lastDay) }
        // Before 0.7.4 every typed word went into the learned list, so "to" topped it. Move
        // dictionary words to the usage counts; the learned list keeps only the user's own words.
        val moved = learned.keys.filter { it in f }
        if (moved.isNotEmpty()) {
            for (k in moved) used.merge(k, learned.remove(k) ?: 0, ::maxOf)
            runCatching {
                writeCounts(usedFile, used); writeCounts(learnedFile, learned)
                seen = learnedFile.lastModified()
            }
        }
        for ((k, _) in learned) if (k !in f) display.putIfAbsent(k, k)
        runCatching { mineFile.readLines().forEach { line -> val p = line.split('\t'); if (p.size == 2) mine[p[0]] = p[1] } }
        base = f; readOwn()
        // British or Indian spelling on top of the US list (the learned-word move above uses the US list only).
        val sp = wantSpelling ?: Prefs(ctx).spelling
        freq = withSpelling(f, sp); spelling = sp; useNames()
        sorted = (freq.keys + learned.keys + extra.keys + names.keys + own.keys).distinct().sorted().toTypedArray()
    }

    /** The US word list alone, as read from the app. */
    @Volatile private var base: Map<String, Int> = emptyMap()
    /** Spelling in use: "us", "uk" or "in". */
    @Volatile private var spelling = ""
    /** Spelling asked for before the list was loaded. */
    @Volatile private var wantSpelling: String? = null

    /**
     * Use US, British ("uk") or Indian ("in") spelling. British and Indian add the British forms
     * (colour, centre, organise) and put them ahead of the US forms in suggestions. The US forms stay
     * known words, so autocorrect never changes them (meter and program are British words too).
     */
    fun setSpelling(sp: String) { wantSpelling = sp; bg { runCatching {
        if (!ready || sp == spelling) return@runCatching
        freq = withSpelling(base, sp); spelling = sp; useNames()
        sorted = (freq.keys + learned.keys + extra.keys + names.keys + own.keys).distinct().sorted().toTypedArray()
    } } }

    private fun withSpelling(us: Map<String, Int>, sp: String): Map<String, Int> {
        if (sp != "uk" && sp != "in") return us
        val f = HashMap(us)
        ctx.assets.open(GB_FILE).bufferedReader().useLines { lines ->
            lines.forEach { line ->
                val p = line.split('\t'); if (p.size < 2) return@forEach
                val k = fold(p[0]); val n = p[1].toIntOrNull() ?: return@forEach
                val usForm = p.getOrNull(2)?.let(::fold)
                val usN = usForm?.let { us[it] }
                // The British form ranks where the US form did; the US form drops just below it.
                val gb = maxOf(n, usN ?: 0)
                f.merge(k, gb, ::maxOf); display.putIfAbsent(k, p[0])
                if (usForm != null && usN != null) f[usForm] = minOf(usN, gb - 25).coerceAtLeast(1)
            }
        }
        if (sp == "in") for ((w, n) in INDIAN) { f.merge(w, n, ::maxOf); display.putIfAbsent(w, w) }
        return f
    }

    /** Extra words from a Latin language pack (Hinglish, Spanish, ...), while that language is on. */
    @Volatile private var extra: Map<String, Int> = emptyMap()
    /** How the pack writes its words, when not as typed ("esta" is written "está"). */
    @Volatile private var extraDisplay: Map<String, String> = emptyMap()

    /** Use the words of pack [id] (a "latin" pack) on top of English, or none when null. */
    fun setExtra(id: String?) = bg { runCatching {
        val m = HashMap<String, Int>(60_000); val d = HashMap<String, String>()
        if (id != null) LangPacks.read(ctx, id) { latin, native, w ->
            if (id == "hinglish" && QuietWords.hiddenInHinglish(latin)) return@read
            m.merge(latin, w, ::maxOf); if (native.isNotEmpty()) d[latin] = native
        }
        extra = m; extraDisplay = d; hinglish = id == "hinglish"; useNames()
        sorted = (freq.keys + learned.keys + m.keys + names.keys + own.keys).distinct().sorted().toTypedArray()
    } }

    /**
     * Common Indian names and places (assets/names_in.txt, built by tools/names). They extend the
     * dictionary for Indian English and Hinglish: known words, so autocorrect leaves them alone, and
     * suggested with their capital. Scores are too low for autocorrect to force one on the user.
     */
    @Volatile private var names: Map<String, Int> = emptyMap()
    @Volatile private var hinglish = false

    private fun useNames() {
        val want = spelling == "in" || hinglish
        if (want == names.isNotEmpty()) return
        if (!want) { names = emptyMap(); return }
        val m = HashMap<String, Int>(24_000)
        ctx.assets.open(NAMES_FILE).bufferedReader().useLines { lines ->
            lines.forEach { line ->
                val w = line.substringBefore('\t'); val k = fold(w)
                m[k] = line.substringAfter('\t').toInt(); display[k] = w
            }
        }
        names = m
    }

    /** Words the user set up for dictation (Settings > Learned words), as they spell them. Known from the start. */
    @Volatile private var own: Map<String, String> = emptyMap()

    /** Read [own] again. True when it changed. */
    private fun readOwn(): Boolean {
        val now = Prefs(ctx).myNames.keys.filter { w -> w.none { it == ' ' } }.associateBy { fold(it) }
        return (now != own).also { own = now }
    }

    /** Score of a known word, or null. Learned words count as common once used a few times. */
    private fun score(k: String): Double? {
        val base = freq[k] ?: extra[k] ?: names[k]
        val mine = learned[k] ?: 0
        if (base == null && mine < LEARN_AFTER && k !in own) return null
        return (base ?: 120) + 12.0 * ln(1.0 + mine + (used[k] ?: 0))
    }

    fun isWord(word: String) = known(fold(word))

    /** A real word: in a list, learned, or one Bolkey knows but never suggests. */
    private fun known(k: String) = k in QuietWords || score(k) != null

    /** In the dictionary (English or the language pack in use), not only learned from the user. */
    private fun inDictionary(k: String) = k in freq || k in extra || k in names || k in QuietWords

    /**
     * The closest known words to [typed], best first, for a word the user left as typed (red
     * underline, cursor on the word). Includes the two-slip and missed-space fixes autocorrect knows.
     */
    fun closest(typed: String, n: Int = 5): List<String> {
        if (!ready || typed.isEmpty()) return emptyList()
        val k = fold(typed)
        val out = LinkedHashSet<String>()
        runCatching { correction(typed) }.getOrNull()?.let { out += it }
        for (w in ranked(k)) { if (out.size >= n) break; out += fitCase(w, typed) }
        return out.filter { fold(it) != k }.take(n)
    }

    /** Known words near [k] (completions and one-typo fixes), best first. */
    private fun ranked(k: String): List<String> {
        val cands = HashMap<String, Double>()
        // Completions: words that start with what was typed.
        var i = java.util.Arrays.binarySearch(sorted, k).let { if (it < 0) -it - 1 else it }
        var seen = 0
        while (i < sorted.size && sorted[i].startsWith(k) && seen < 4000) {
            val w = sorted[i]; i++; seen++
            if (w == k) continue
            score(w)?.let { s -> cands[w] = s - 4.0 * (w.length - k.length).coerceAtMost(6) }
        }
        // Corrections: one typo away (swap, drop, add or change a letter).
        for ((e, cost) in edits(k)) score(e)?.let { s -> cands.merge(e, s - cost, ::maxOf) }
        return cands.entries.sortedByDescending { it.value }.map { it.key }.filter { it != k }
    }

    /**
     * Up to 3 suggestions for the word being typed. The middle one is the best guess.
     * The typed word itself comes first when it is a real word, so a tap on it is always safe.
     */
    fun suggest(typed: String): List<String> {
        if (!ready || typed.isEmpty()) return emptyList()
        val k = fold(typed)
        val best = ranked(k).take(2)
        // Layout: the middle slot is the best guess. A real typed word wins the middle; an unknown one sits left.
        val out = if (known(k)) listOfNotNull(best.getOrNull(0), k, best.getOrNull(1))
                  else listOf(k) + best
        return out.distinct().map { if (it == k) typed else fitCase(it, typed) }
    }

    /** Many choices for [typed] (the expand button): the word as typed, then known words near it, best first. */
    fun more(typed: String, n: Int = 40): List<String> {
        if (!ready || typed.isEmpty()) return emptyList()
        return (listOf(typed) + ranked(fold(typed)).take(n).map { fitCase(it, typed) }).distinct()
    }

    private val lookup = Executors.newSingleThreadExecutor()

    /** [suggest] on a background thread. [done] runs on that thread. */
    fun suggestAsync(typed: String, done: (List<String>) -> Unit) =
        bgLookup { done(runCatching { suggest(typed) }.getOrDefault(emptyList())) }

    /**
     * Autocorrect: the word one typo away from [typed], when [typed] is not a word and the fix is a
     * common one. Null when unsure. Never touches known words, names in mid-word capitals, or numbers.
     */
    fun correction(typed: String, bar: Double = MIN_FIX): String? {
        if (!ready || typed.isEmpty()) return null
        // Fixed forms: "i" is always "I", and "ai" is a thumb that hit A on its way to Shift.
        if (typed == typed.lowercase()) {
            // In Hinglish, "ai" and the like can be real words: then they stay.
            ALWAYS[typed]?.takeIf { typed == "i" || typed !in extra }?.let { return it }
            if (typed.startsWith("i'") && typed.length > 2) return "I" + typed.drop(1)
        }
        if (typed.drop(1).any { it.isUpperCase() } || typed.any { !it.isLetter() && it != '\'' }) return null
        val k = fold(typed)
        // Words this user fixed by hand before win over everything else.
        mine[k]?.let { return fitCase(it, typed) }
        // Very long runs of letters are not words to fix, and checking them would stall typing.
        if (typed.length < 2 || typed.length > MAX_FIX_LEN || known(k)) return null
        var best: String? = null; var bestS = Double.NEGATIVE_INFINITY
        fun consider(w: String, s: Double) { if (s > bestS) { bestS = s; best = w } }
        val one = edits(k)
        for ((e, cost) in one) if (e.length >= 2) score(e)?.let { consider(e, it - cost) }
        if (bestS < bar && k.length >= 5 && k.length <= MAX_TWO_SLIP_LEN) {
            // Two slips in a longer word ("corrrxtion"): a second, likely typo on top of the first.
            for ((e1, c1) in one) if (c1 <= 36) for ((e2, c2) in likelyEdits(e1)) {
                if (e2.length >= 5) score(e2)?.let { consider(e2, it - maxOf(c1, c2) - 4) }
            }
            // A missed space ("befed"): two common words run together.
            for (i in 1 until k.length) {
                val a = k.substring(0, i); val b = k.substring(i)
                if ((a.length < 2 && a != "a") || (b.length < 2 && b != "a")) continue
                val sa = score(a) ?: continue; val sb = score(b) ?: continue
                consider("$a $b", minOf(sa, sb) - 15)
            }
        }
        return best?.takeIf { bestS >= bar }?.let { fitCase(it, typed) }
    }

    /** Typos one step away that are likely (doubled, swapped, missed letters, next-door keys): a small set for a second step. */
    private fun likelyEdits(w: String): List<Pair<String, Double>> {
        val out = ArrayList<Pair<String, Double>>()
        for (i in w.indices) {
            out += w.removeRange(i, i + 1) to (if (i > 0 && w[i] == w[i - 1]) 8.0 else 36.0)
            if (i < w.length - 1) out += (w.substring(0, i) + w[i + 1] + w[i] + w.substring(i + 2)) to 8.0
            for (c in NEXT_TO[w[i]] ?: "") out += (w.substring(0, i) + c + w.substring(i + 1)) to 22.0
        }
        return out
    }

    /** Fixes the user made by hand: typo to word. Kept only on this phone. */
    private val mine = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val mineFile = File(ctx.filesDir, "my_fixes.txt")

    /** The user replaced [typo] with [word] by hand: fix it that way from now on. */
    fun learnFix(typo: String, word: String) {
        val t = fold(typo); val w = fold(word)
        if (t == w || t.length < 2 || !known(w) || known(t)) return
        mine[t] = w
        bg { runCatching { mineFile.writeText(mine.entries.joinToString("") { "${it.key}\t${it.value}\n" }) } }
    }

    /** The user changed an autocorrect back by hand: stop making that hand fix for [typo]. */
    fun forgetFix(typo: String) {
        if (mine.remove(fold(typo)) == null) return
        bg { runCatching { mineFile.writeText(mine.entries.joinToString("") { "${it.key}\t${it.value}\n" }) } }
    }

    /**
     * The user typed [word] themselves. A dictionary word only counts toward the order of
     * suggestions; a word not in the dictionary goes in the user's own list (the user dictionary).
     * Never call this for words the keyboard put in (autocorrect, a picked suggestion).
     */
    fun learn(word: String) {
        val shown = word.lowercase().trim('\'', '-'); val k = fold(shown)
        if (k.length < 2 || !k.all { it.isLetter() || it == '\'' || it == '-' }) return
        bg { runCatching {
            if (inDictionary(k)) { used[k] = (used[k] ?: 0) + 1; dirty = true; return@runCatching }
            learned[k] = (learned[k] ?: 0) + 1
            lastDay[k] = UserWords.today()
            display.putIfAbsent(k, shown)
            if (k !in freq) {
                // Insert in place (one copy) instead of re-sorting 60,000 words.
                val at = java.util.Arrays.binarySearch(sorted, k)
                if (at < 0) {
                    val i = -at - 1
                    val next = arrayOfNulls<String>(sorted.size + 1)
                    System.arraycopy(sorted, 0, next, 0, i); next[i] = k
                    System.arraycopy(sorted, i, next, i + 1, sorted.size - i)
                    @Suppress("UNCHECKED_CAST")
                    sorted = next as Array<String>
                }
            }
            dirty = true
        } }
        // Write the learned words at most every few seconds, not on every word.
        if (!saveQueued) { saveQueued = true; runCatching { io.schedule({ saveQueued = false; save() }, 5, java.util.concurrent.TimeUnit.SECONDS) } }
    }

    /**
     * Take back one [learn] of [word]: it was a typo the user later replaced with a suggestion.
     * Only touches the user's own words, never dictionary counts.
     */
    fun unlearn(word: String) {
        val k = fold(word.lowercase().trim('\'', '-'))
        bg { runCatching {
            val n = learned[k] ?: return@runCatching
            if (n <= 1) learned.remove(k) else learned[k] = n - 1
            dirty = true
        } }
        if (!saveQueued) { saveQueued = true; runCatching { io.schedule({ saveQueued = false; save() }, 5, java.util.concurrent.TimeUnit.SECONDS) } }
    }

    @Volatile private var dirty = false
    @Volatile private var saveQueued = false

    private fun save() = runCatching {
        if (!dirty) return@runCatching
        dirty = false
        // Settings changed the file since we read it (words deleted, backup imported): take that, not our older copy.
        writeCounts(usedFile, used)
        if (learnedFile.lastModified() != seen) { reloadNow(); return@runCatching }
        writeCounts(learnedFile, learned)
        lastDay.keys.retainAll(learned.keys)
        runCatching { lastFile.writeText(lastDay.entries.joinToString("") { "${it.key}\t${it.value}\n" }) }
        seen = learnedFile.lastModified()
    }

    /** When the file was last read or written here. Settings can change it (delete words). */
    @Volatile private var seen = 0L

    /** Pick up words deleted in Settings since we last looked (call when the keyboard opens). */
    fun sync() = bg { runCatching { if (ready && (readOwn() || learnedFile.lastModified() != seen)) reloadNow() } }

    /** Read the learned words and hand fixes again from disk (they changed in Settings: delete, or a backup import). */
    private fun reloadNow() {
        seen = learnedFile.lastModified()
        val now = HashMap<String, Int>()
        if (learnedFile.isFile) runCatching { readCounts(learnedFile, now) }
        learned.keys.retainAll(now.keys); learned.putAll(now)
        val days = HashMap<String, Long>(); runCatching { readDays(lastFile, days) }
        for ((k, d) in days) lastDay.merge(k, d, ::maxOf)
        lastDay.keys.retainAll(learned.keys)
        val use = HashMap<String, Int>()
        if (usedFile.isFile) runCatching { readCounts(usedFile, use) }
        used.keys.retainAll(use.keys); used.putAll(use)
        mine.clear(); runCatching { mineFile.readLines().forEach { line -> val p = line.split('\t'); if (p.size == 2) mine[p[0]] = p[1] } }
        sorted = (freq.keys + learned.keys + extra.keys + names.keys + own.keys).distinct().sorted().toTypedArray()
    }

    /** The keyboard is going away: write unsaved words, then end the threads. */
    fun close() {
        bg { save() }
        io.shutdown()   // queued work (and the delayed save) still runs
        lookup.shutdown()
    }


    private fun fitCase(k: String, typed: String): String {
        // An English word keeps its English form; a pack word takes the pack's ("está", "Haus").
        // A pack word that is also a name (kiran, asha) stays as the pack writes it.
        val w = (if (k in freq) display[k] else own[k] ?: extraDisplay[k] ?: display[k].takeUnless { k in extra && k in names }) ?: k
        return when {
            typed.length > 1 && typed.all { !it.isLetter() || it.isUpperCase() } -> w.uppercase()
            typed.first().isUpperCase() -> w.replaceFirstChar { it.uppercase() }
            else -> w
        }
    }

    /** Every word one typo away, with a cost. Swapped or doubled letters are the cheapest typos. */
    private fun edits(w: String): Map<String, Double> {
        val out = HashMap<String, Double>()
        fun add(e: String, cost: Double) { if (e != w) out.merge(e, cost, ::minOf) }
        val abc = "abcdefghijklmnopqrstuvwxyz'"
        for (i in 0..w.length) {
            // An extra letter is rarer than a missed one: fast thumbs drop taps more than they add them.
            if (i < w.length) add(w.removeRange(i, i + 1), if (i > 0 && w[i] == w[i - 1]) 8.0 else 36.0)
            if (i < w.length - 1) add(w.substring(0, i) + w[i + 1] + w[i] + w.substring(i + 2), 8.0)
            for (c in abc) {
                if (i < w.length) add(w.substring(0, i) + c + w.substring(i + 1), if (near(w[i], c)) 22.0 else 50.0)
                add(w.substring(0, i) + c + w.substring(i), if ((i > 0 && w[i - 1] == c) || (i < w.length && w[i] == c)) 8.0 else 18.0)
            }
        }
        return out
    }

    companion object {
        const val LEARN_AFTER = 2
        /** Counts of dictionary words the user typed (order of suggestions only). */
        const val USED_FILE = "word_use.txt"

        private fun readCounts(f: File, into: MutableMap<String, Int>) {
            if (!f.isFile) return
            f.readLines().forEach { line -> val p = line.split('\t'); if (p.size == 2) into[p[0]] = p[1].toIntOrNull() ?: 0 }
        }
        private fun readDays(f: File, into: MutableMap<String, Long>) {
            if (!f.isFile) return
            f.readLines().forEach { line -> val p = line.split('\t'); if (p.size == 2) p[1].toLongOrNull()?.let { into[p[0]] = it } }
        }
        private fun writeCounts(f: File, m: Map<String, Int>) = f.writeText(m.entries.joinToString("") { "${it.key}\t${it.value}\n" })

        /** Learned words with how often they were used, most used first (for Settings). */
        fun learnedWords(ctx: Context): List<Pair<String, Int>> = runCatching {
            File(ctx.filesDir, "learned_words.txt").readLines().mapNotNull { line ->
                val p = line.split('\t'); if (p.size == 2) p[0] to (p[1].toIntOrNull() ?: 0) else null
            }.sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
        }.getOrDefault(emptyList())

        private val MARKS = Regex("\\p{Mn}+")
        private val FOLD = mapOf('ß' to "ss", 'ı' to "i", 'ø' to "o", 'æ' to "ae", 'œ' to "oe", 'ł' to "l", 'đ' to "d")
        /** Lower case without accents, so "Está" and "esta" are the same word. Same as fold() in tools/packs/build_packs.py. */
        /** British words not in the US list, with frequency and the US form they replace (AOSP en_GB list). */
        const val GB_FILE = "dict_en_gb.txt"
        /** Common Indian names and places, not in the English lists. */
        const val NAMES_FILE = "names_in.txt"
        /** Indian English words missing from both lists. */
        val INDIAN = mapOf("crore" to 120, "crores" to 110, "prepone" to 90, "preponed" to 90, "prepones" to 70, "preponing" to 70)

        fun fold(w: String): String {
            val l = w.lowercase()
            if (l.all { it < '\u00c0' }) return l
            val n = MARKS.replace(java.text.Normalizer.normalize(l, java.text.Normalizer.Form.NFD), "")
            return if (n.any { it in FOLD }) buildString { for (c in n) append(FOLD[c] ?: c) } else n
        }
        /** Always fixed, whatever the score. Only applies to all-lowercase typing. */
        private val ALWAYS = mapOf(
            "i" to "I", "ai" to "I", "im" to "I'm", "ive" to "I've",
            "dont" to "don't", "doesnt" to "doesn't", "didnt" to "didn't", "cant" to "can't", "wont" to "won't",
            "isnt" to "isn't", "wasnt" to "wasn't", "arent" to "aren't", "werent" to "weren't",
            "havent" to "haven't", "hasnt" to "hasn't", "hadnt" to "hadn't", "couldnt" to "couldn't",
            "wouldnt" to "wouldn't", "shouldnt" to "shouldn't", "thats" to "that's", "whats" to "what's",
            "youre" to "you're", "theyre" to "they're", "youve" to "you've", "theyve" to "they've", "shes" to "she's",
        )
        /** Spellings one likely typo away from [w]: a letter dropped, added, swapped, or a next-door key. */
        fun oneEdit(w: String): Set<String> {
            val out = HashSet<String>()
            for (i in 0..w.length) {
                if (i < w.length) out += w.removeRange(i, i + 1)
                if (i < w.length - 1) out += w.substring(0, i) + w[i + 1] + w[i] + w.substring(i + 2)
                for (c in 'a'..'z') {
                    out += w.substring(0, i) + c + w.substring(i)
                    if (i < w.length && near(w[i], c)) out += w.substring(0, i) + c + w.substring(i + 1)
                }
            }
            out.remove(w); return out
        }

        /** Keys next to each key on QWERTY. */
        private val NEXT_TO: Map<Char, String> by lazy { "abcdefghijklmnopqrstuvwxyz".associateWith { a -> "abcdefghijklmnopqrstuvwxyz".filter { b -> b != a && near(a, b) } } }
        /** Lowest score (frequency minus typo cost) a fix needs. Rare words are not forced on anyone. */
        const val MIN_FIX = 80.0
        /** Longest word autocorrect looks at, and longest for the slower two-slip check. */
        private const val MAX_FIX_LEN = 24
        private const val MAX_TWO_SLIP_LEN = 14
        private val ROWS = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
        /** Are [a] and [b] next to each other on the QWERTY layout? Fat-finger typos are likelier. */
        fun near(a: Char, b: Char): Boolean {
            val (ra, ca) = pos(a) ?: return false; val (rb, cb) = pos(b) ?: return false
            return kotlin.math.abs(ra - rb) <= 1 && kotlin.math.abs(ca - cb) <= 1
        }
        private fun pos(c: Char): Pair<Int, Int>? { ROWS.forEachIndexed { r, row -> row.indexOf(c).takeIf { it >= 0 }?.let { return r to it } }; return null }
    }
}
