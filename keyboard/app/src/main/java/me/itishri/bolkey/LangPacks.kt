package me.itishri.bolkey

import android.content.Context
import android.net.Uri
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

/**
 * Add-on language packs for the typing keys. Each pack is one gzipped text file:
 *   #bolkey-pack 1 <TAB> id <TAB> name <TAB> kind
 *   latin <TAB> native <TAB> weight (0-255)
 * kind "latin" adds words to the English keys (Hinglish, Spanish, ...); for those, native is how the
 * word is written when that differs from its folded form ("está" for "esta"). kind "phonetic" types another script
 * from English letters (Hindi, Marathi). Built by tools/packs/build_packs.py.
 */
object LangPacks {
    /**
     * [rev]: the pack's data version. A newer one gets a new file name in bolkey-packs, so older
     * app versions keep downloading the file they can handle, and this one can offer an update.
     */
    data class Info(val id: String, val name: String, val short: String, val kind: String, val file: String, val size: String, val indian: Boolean = false, val rev: Int = 1)

    private fun other(id: String, name: String, short: String, size: String) = Info(id, name, short, "latin", "$id.tsv.gz", size)

    val CATALOG = listOf(
        // rev 2 (0.7.12): 150,000 Hindi and Marathi words (was 60,000), 100,000 Hinglish spellings (was 50,000).
        Info("hinglish", "Hinglish", "Hinglish", "latin", "hinglish-2.tsv.gz", "300 KB", indian = true, rev = 2),
        Info("hi-phonetic", "हिन्दी (Hindi, phonetic)", "हिन्दी", "phonetic", "hi-phonetic-2.tsv.gz", "3.4 MB", indian = true, rev = 2),
        Info("mr-phonetic", "मराठी (Marathi, phonetic)", "मराठी", "phonetic", "mr-phonetic-2.tsv.gz", "3.9 MB", indian = true, rev = 2),
        other("es", "Español (Spanish)", "Español", "294 KB"),
        other("fr", "Français (French)", "Français", "270 KB"),
        other("de", "Deutsch (German)", "Deutsch", "385 KB"),
        other("pt", "Português (Portuguese)", "Português", "252 KB"),
        other("it", "Italiano (Italian)", "Italiano", "267 KB"),
        other("id", "Bahasa Indonesia", "Indonesia", "213 KB"),
        other("nl", "Nederlands (Dutch)", "Nederlands", "259 KB"),
        other("tr", "Türkçe (Turkish)", "Türkçe", "357 KB"),
        other("pl", "Polski (Polish)", "Polski", "341 KB"),
    )
    val ENGLISH = Info("en", "English", "English", "latin", "", "")

    /** Where packs download from: the public bolkey-packs repository. */
    const val BASE = "https://raw.githubusercontent.com/shrikant-joshi/bolkey-packs/main/"

    /** A few letters for the globe key, so the keyboard always shows which dictionary is in use. */
    fun badge(l: Info) = when (l.id) {
        "en" -> "EN"; "hinglish" -> "HING"; "hi-phonetic" -> "हिं"; "mr-phonetic" -> "मरा"
        else -> l.id.uppercase()
    }

    fun info(id: String) = if (id == "en") ENGLISH else CATALOG.firstOrNull { it.id == id }

    private fun dir(ctx: Context) = File(ctx.filesDir, "packs").apply { mkdirs() }
    fun file(ctx: Context, id: String) = File(dir(ctx), "$id.tsv.gz")
    fun installed(ctx: Context) = CATALOG.filter { file(ctx, it.id).isFile }

    /** Languages to switch between with the globe key: English first, then installed packs. */
    fun languages(ctx: Context) = listOf(ENGLISH) + installed(ctx)

    fun remove(ctx: Context, id: String) { file(ctx, id).delete(); revFile(ctx, id).delete() }

    /** Data version of the installed pack (1 when unknown: installed before 0.7.12, or added from a file). */
    private fun revFile(ctx: Context, id: String) = File(dir(ctx), "$id.rev")
    fun installedRev(ctx: Context, id: String) = runCatching { revFile(ctx, id).readText().trim().toInt() }.getOrDefault(1)
    /** A newer word list than the installed one is available. */
    fun outdated(ctx: Context, info: Info) = file(ctx, info.id).isFile && installedRev(ctx, info.id) < info.rev

    /** Download [info] (blocking; call off the main thread). Returns an error message, or null when done. */
    fun download(ctx: Context, info: Info): String? = runCatching {
        val tmp = File(dir(ctx), "${info.id}.part")
        val c = URL(BASE + info.file).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 30_000
        if (c.responseCode != 200) return "The server said ${c.responseCode}. You can add the pack from a file instead."
        c.inputStream.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
        install(ctx, tmp)?.let { return it }
        revFile(ctx, info.id).writeText(info.rev.toString())
        null
    }.getOrElse { "Could not download: ${it.message}. You can add the pack from a file instead." }

    /** Copy a pack the user picked (e.g. from Downloads). Returns an error message, or null when done. */
    fun import(ctx: Context, uri: Uri): String? = runCatching {
        val tmp = File(dir(ctx), "import.part")
        ctx.contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
        install(ctx, tmp)
    }.getOrElse { "Could not read that file: ${it.message}" }

    /** Check the header of a downloaded file and move it into place under its own id. */
    private fun install(ctx: Context, tmp: File): String? {
        val head = runCatching { GZIPInputStream(tmp.inputStream()).bufferedReader().use { it.readLine() } }.getOrNull()
        val parts = head?.split('\t').orEmpty()
        val id = parts.getOrNull(1)
        if (parts.firstOrNull() != "#bolkey-pack 1" || id == null || info(id) == null) { tmp.delete(); return "That is not a Bolkey language pack." }
        if (!tmp.renameTo(file(ctx, id))) { tmp.delete(); return "Could not save the pack." }
        return null
    }

    /** Read a pack's rows. Calls [row] with latin, native (empty for latin packs) and weight. */
    fun read(ctx: Context, id: String, row: (String, String, Int) -> Unit) {
        GZIPInputStream(file(ctx, id).inputStream()).bufferedReader().useLines { lines ->
            lines.drop(1).forEach { line ->
                val a = line.indexOf('\t'); val b = line.indexOf('\t', a + 1)
                if (a > 0 && b > a) row(line.substring(0, a), line.substring(a + 1, b), line.substring(b + 1).toIntOrNull() ?: 0)
            }
        }
    }
}

/**
 * Phonetic typing: English letters in, another script out ("namaste" to "नमस्ते").
 * Known words come from the pack, ranked by how common they are; anything else is spelled out by rule.
 *
 * A pack holds close to a million rows, so they are kept in flat arrays, not one object per row:
 * Latin spellings sorted in one string, each with its native words (best first) as indexes.
 */
class Phonetic(ctx: Context, id: String) {
    /** All Latin spellings (a to z only, one byte each), sorted, joined; spelling i is blob[keyAt[i] until keyAt[i + 1]]. */
    private val blob: ByteArray
    private val keyAt: IntArray
    /** Rows of spelling i are rowAt[i] until rowAt[i + 1]. */
    private val rowAt: IntArray
    private val rowWord: IntArray
    private val rowWeight: ByteArray
    private val words: Array<String>
    private val keyCount: Int
    /** Native words this pack knows, for checking spelled-out guesses. */
    private val known: HashMap<String, Int>
    /** Rows of one spelling may straddle two batches: keep the last spelling open until the next batch. */
    private var open: String? = null
    private val pending = ArrayList<Pair<Int, Int>>()

    init {
        val b = ByteList(); val ka = IntList(); val ra = IntList(); val rw = IntList(); val rwt = IntList()
        val index = HashMap<String, Int>(200_000); val list = ArrayList<String>(200_000)
        val rows = ArrayList<Triple<String, String, Int>>()
        var last: String? = null; var sorted = true
        LangPacks.read(ctx, id) { latin, native, w ->
            if (last != null && latin < last!!) sorted = false
            last = latin
            rows += Triple(latin, native, w)
            if (rows.size >= 4096 && sorted) { flush(rows, b, ka, ra, rw, rwt, index, list); rows.clear() }
        }
        if (!sorted) {
            // A pack added by hand may not be in order: start again from all rows, sorted.
            b.clear(); ka.clear(); ra.clear(); rw.clear(); rwt.clear(); index.clear(); list.clear(); pending.clear(); open = null
            rows.clear(); LangPacks.read(ctx, id) { l, n, w -> rows += Triple(l, n, w) }
            rows.sortBy { it.first }
        }
        flush(rows, b, ka, ra, rw, rwt, index, list, end = true)
        blob = b.toArray(); keyAt = ka.toArray(); rowAt = ra.toArray(); rowWord = rw.toArray()
        rowWeight = ByteArray(rwt.size) { rwt[it].coerceIn(0, 255).toByte() }
        words = list.toTypedArray(); keyCount = keyAt.size - 1
        known = HashMap(words.size * 2)
        for (r in rowWord.indices) known.merge(words[rowWord[r]], weightAt(r), ::maxOf)
    }

    private fun flush(rows: List<Triple<String, String, Int>>, b: ByteList, ka: IntList, ra: IntList, rw: IntList, rwt: IntList,
                      index: HashMap<String, Int>, list: ArrayList<String>, end: Boolean = false) {
        fun close() {
            val k = open ?: return
            ka.add(b.size); b.append(k); ra.add(rw.size)
            pending.sortByDescending { it.second }
            for ((w, wt) in pending) { rw.add(w); rwt.add(wt) }
            pending.clear(); open = null
        }
        for ((latin, native, w) in rows) {
            if (native.isEmpty() || latin.any { it !in 'a'..'z' }) continue
            if (latin != open) { close(); open = latin }
            val i = index.getOrPut(native) { list.add(native); list.size - 1 }
            if (pending.none { it.first == i }) pending += i to w
        }
        if (end) { close(); ka.add(b.size); ra.add(rw.size) }
    }

    private fun weightAt(r: Int) = rowWeight[r].toInt() and 0xff

    /** Compare [k] with spelling [i], like String.compareTo. */
    private fun cmp(i: Int, k: String): Int {
        val s = keyAt[i]; val e = keyAt[i + 1]; val n = minOf(e - s, k.length)
        for (j in 0 until n) { val d = blob[s + j].toInt() - k[j].code; if (d != 0) return d }
        return (e - s) - k.length
    }

    /** First spelling that is not less than [k]. */
    private fun lowerBound(k: String): Int {
        var lo = 0; var hi = keyCount
        while (lo < hi) { val m = (lo + hi) ushr 1; if (cmp(m, k) < 0) lo = m + 1 else hi = m }
        return lo
    }

    private fun startsWith(i: Int, k: String): Boolean {
        val s = keyAt[i]
        if (keyAt[i + 1] - s < k.length) return false
        for (j in k.indices) if (blob[s + j].toInt() != k[j].code) return false
        return true
    }
    private fun keyLength(i: Int) = keyAt[i + 1] - keyAt[i]
    private fun exact(k: String): Int = lowerBound(k).takeIf { it < keyCount && cmp(it, k) == 0 } ?: -1

    /**
     * Up to [n] words for the letters typed so far, best first. Never empty for a non-empty input.
     * The strip asks for a few; the full list (the expand button) asks for many, and also gets
     * spelled-out guesses for words the pack does not know.
     */
    fun candidates(typed: String, n: Int = 4): List<String> {
        val k = typed.lowercase()
        val scored = HashMap<String, Double>()
        fun add(w: String, s: Double) { scored.merge(w, s, ::maxOf) }
        val many = n > 6
        // Exact spelling: every word written this way.
        exact(k).takeIf { it >= 0 }?.let { i -> for (r in rowAt[i] until rowAt[i + 1]) add(words[rowWord[r]], weightAt(r) + 40.0) }
        // Words still being typed: spellings that start with these letters.
        var i = lowerBound(k).let { if (it < keyCount && cmp(it, k) == 0) it + 1 else it }
        var seen = 0
        val limit = if (many) 3000 else 300
        while (i < keyCount && startsWith(i, k) && seen < limit) {
            val extra = keyLength(i) - k.length
            val rows = rowAt[i] until rowAt[i + 1]
            for (r in if (many) rows else rows.first..rows.first) add(words[rowWord[r]], weightAt(r) - 6.0 * extra - if (r > rows.first) 10.0 else 0.0)
            i++; seen++
        }
        // One slip away: a small nudge when nothing matched, a weak one otherwise.
        if ((scored.size < n || many) && k.length >= 3) {
            val cost = if (scored.isEmpty()) 30.0 else 80.0
            for (e in Suggest.oneEdit(k)) exact(e).takeIf { it >= 0 }?.let { j -> add(words[rowWord[rowAt[j]]], weightAt(rowAt[j]) - cost) }
        }
        val out = scored.entries.sortedByDescending { it.value }.map { it.key }.take(n).toMutableList()
        val rule = Translit.devanagari(k)
        if (rule !in out) { if (out.size >= n) out.removeAt(out.size - 1); out += rule }
        if (many) {
            // Spelled-out guesses (त or ट, न or ण, ि or ी ...): known words first, then the rest.
            val guesses = Translit.variants(k).filter { it !in out }
            out += guesses.filter { it in known }.sortedByDescending { known[it] }
            out += guesses.filter { it !in known }.take(6)
        }
        return out.distinct()
    }
}

/** A growable list of bytes, for Latin spellings (a to z). */
private class ByteList {
    private var a = ByteArray(1 shl 16); var size = 0; private set
    fun append(s: String) {
        if (size + s.length > a.size) a = a.copyOf(maxOf(a.size * 2, size + s.length))
        for (c in s) a[size++] = c.code.toByte()
    }
    fun clear() { size = 0 }
    fun toArray() = a.copyOf(size)
}

/** A growable list of ints without boxing. */
private class IntList {
    private var a = IntArray(1024); var size = 0; private set
    fun add(v: Int) { if (size == a.size) a = a.copyOf(size * 2); a[size++] = v }
    operator fun get(i: Int) = a[i]
    fun clear() { size = 0 }
    fun toArray() = a.copyOf(size)
}

/** Rule-based English letters to Devanagari, for words the pack does not know. */
object Translit {
    private val CONS = listOf(
        "chh" to "छ", "ksh" to "क्ष", "kh" to "ख", "gh" to "घ", "ch" to "च", "jh" to "झ", "th" to "थ", "dh" to "ध",
        "ph" to "फ", "bh" to "भ", "sh" to "श", "gy" to "ज्ञ", "k" to "क", "g" to "ग", "c" to "क", "j" to "ज", "t" to "त",
        "d" to "द", "n" to "न", "p" to "प", "f" to "फ़", "b" to "ब", "m" to "म", "y" to "य", "r" to "र", "l" to "ल",
        "v" to "व", "w" to "व", "s" to "स", "h" to "ह", "z" to "ज़", "q" to "क़", "x" to "क्स",
    )
    /** Latin vowel to (letter at the start, sign after a consonant). */
    private val VOW = listOf(
        "aa" to ("आ" to "ा"), "ai" to ("ऐ" to "ै"), "au" to ("औ" to "ौ"), "ee" to ("ई" to "ी"), "ii" to ("ई" to "ी"),
        "oo" to ("ऊ" to "ू"), "uu" to ("ऊ" to "ू"), "ri" to ("ऋ" to "ृ"), "a" to ("अ" to ""), "i" to ("इ" to "ि"),
        "u" to ("उ" to "ु"), "e" to ("ए" to "े"), "o" to ("ओ" to "ो"),
    )

    /** Letters that sound alike in English letters: t is त or ट, n is न or ण, sh is श or ष, l is ल or ळ. */
    private val CONS_ALT = mapOf(
        "t" to listOf("त", "ट"), "th" to listOf("थ", "ठ"), "d" to listOf("द", "ड"), "dh" to listOf("ध", "ढ"),
        "n" to listOf("न", "ण"), "sh" to listOf("श", "ष"), "z" to listOf("ज़", "ज"), "f" to listOf("फ़", "फ"), "l" to listOf("ल", "ळ"),
    )
    /** Short and long vowels people type the same way: (letter options, sign options). */
    private val VOW_ALT = mapOf(
        "a" to (listOf("अ", "आ") to listOf("")), "i" to (listOf("इ", "ई") to listOf("ि", "ी")), "u" to (listOf("उ", "ऊ") to listOf("ु", "ू")),
        "e" to (listOf("ए", "ऐ") to listOf("े", "ै")), "o" to (listOf("ओ", "औ") to listOf("ो", "ौ")),
    )

    /**
     * Many ways to spell [latin] in Devanagari, for the full list of choices: each sound with its
     * look-alikes (त/ट, ि/ी, न/ण), and n or m before a consonant or at the end as the nasal dot (ं).
     * The plain rule spelling comes first. At most [cap] spellings.
     */
    fun variants(latin: String, cap: Int = 256): List<String> {
        val s = latin.lowercase()
        var beam = listOf("" to false)   // spelling so far, and whether it ends in a consonant
        var i = 0; var prevCons = false
        while (i < s.length) {
            val v = VOW.firstOrNull { s.startsWith(it.first, i) && !(it.first == "ri" && !prevCons && i > 0) }
            val next = ArrayList<Pair<String, Boolean>>()
            if (v != null) {
                val final = i + v.first.length == s.length
                val alt = VOW_ALT[v.first]
                for ((str, c) in beam) {
                    val opts = when {
                        c && v.first == "a" -> if (final) listOf("ा", "") else listOf("", "ा")
                        c -> alt?.second ?: listOf(v.second.second)
                        else -> alt?.first ?: listOf(v.second.first)
                    }
                    for (o in opts) next += (str + o) to false
                }
                i += v.first.length; prevCons = false
            } else {
                val c = CONS.firstOrNull { s.startsWith(it.first, i) }
                if (c == null) { for ((str, _) in beam) next += (str + s[i]) to false; i++; prevCons = false }
                else {
                    val after = i + c.first.length
                    val nasal = (c.first == "n" || c.first == "m") && !prevCons && i > 0 &&
                        (after == s.length || VOW.none { s.startsWith(it.first, after) })
                    for ((str, lastC) in beam) {
                        for (o in CONS_ALT[c.first] ?: listOf(c.second)) next += (str + (if (lastC) "्" else "") + o) to true
                        if (nasal) next += (str + "ं") to false
                    }
                    i = after; prevCons = true
                }
            }
            beam = next.distinctBy { it.first }.take(cap)
        }
        return beam.map { it.first }
    }

    fun devanagari(latin: String): String {
        val s = latin.lowercase(); val out = StringBuilder()
        var i = 0; var afterCons = false
        while (i < s.length) {
            val v = VOW.firstOrNull { s.startsWith(it.first, i) && !(it.first == "ri" && afterCons.not() && i > 0) }
            if (v != null) {
                // A word ending in "a" after a consonant means the long ा (kya, mera), as people type Hindi.
                val sign = if (v.first == "a" && afterCons && i + 1 == s.length) "ा" else v.second.second
                out.append(if (afterCons) sign else v.second.first)
                afterCons = false; i += v.first.length; continue
            }
            val c = CONS.firstOrNull { s.startsWith(it.first, i) }
            if (c != null) {
                if (afterCons) out.append('्')   // two consonants in a row join
                out.append(c.second); afterCons = true; i += c.first.length; continue
            }
            out.append(s[i]); afterCons = false; i++
        }
        return out.toString()
    }
}
