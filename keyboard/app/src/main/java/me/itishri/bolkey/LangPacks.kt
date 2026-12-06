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
    data class Info(val id: String, val name: String, val short: String, val kind: String, val file: String, val size: String, val indian: Boolean = false)

    private fun other(id: String, name: String, short: String, size: String) = Info(id, name, short, "latin", "$id.tsv.gz", size)

    val CATALOG = listOf(
        Info("hinglish", "Hinglish", "Hinglish", "latin", "hinglish.tsv.gz", "150 KB", indian = true),
        Info("hi-phonetic", "हिन्दी (Hindi, phonetic)", "हिन्दी", "phonetic", "hi-phonetic.tsv.gz", "1.3 MB", indian = true),
        Info("mr-phonetic", "मराठी (Marathi, phonetic)", "मराठी", "phonetic", "mr-phonetic.tsv.gz", "1.5 MB", indian = true),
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

    fun remove(ctx: Context, id: String) { file(ctx, id).delete() }

    /** Download [info] (blocking; call off the main thread). Returns an error message, or null when done. */
    fun download(ctx: Context, info: Info): String? = runCatching {
        val tmp = File(dir(ctx), "${info.id}.part")
        val c = URL(BASE + info.file).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 30_000
        if (c.responseCode != 200) return "The server said ${c.responseCode}. You can add the pack from a file instead."
        c.inputStream.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
        install(ctx, tmp)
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
 */
class Phonetic(ctx: Context, id: String) {
    /** Latin spelling to native words (best first). */
    private val map = HashMap<String, MutableList<Pair<String, Int>>>(200_000)
    private val keys: Array<String>

    init {
        LangPacks.read(ctx, id) { latin, native, w -> map.getOrPut(latin) { ArrayList(2) } += native to w }
        for (l in map.values) l.sortByDescending { it.second }
        keys = map.keys.sorted().toTypedArray()
    }

    /** Up to [n] words for the letters typed so far, best first. Never empty for a non-empty input. */
    fun candidates(typed: String, n: Int = 4): List<String> {
        val k = typed.lowercase()
        val scored = HashMap<String, Double>()
        fun add(w: String, s: Double) { scored.merge(w, s, ::maxOf) }
        map[k]?.forEach { (w, s) -> add(w, s + 40.0) }
        // Words still being typed: spellings that start with these letters.
        var i = java.util.Arrays.binarySearch(keys, k).let { if (it < 0) -it - 1 else it + 1 }
        var seen = 0
        while (i < keys.size && keys[i].startsWith(k) && seen < 300) {
            val extra = keys[i].length - k.length
            map[keys[i]]?.firstOrNull()?.let { (w, s) -> add(w, s - 6.0 * extra) }
            i++; seen++
        }
        // One slip away (only when little else matched).
        // One slip away: a small nudge when nothing matched, a weak one otherwise.
        if (scored.size < n && k.length >= 3) {
            val cost = if (scored.isEmpty()) 30.0 else 80.0
            for (e in Suggest.oneEdit(k)) map[e]?.firstOrNull()?.let { (w, s) -> add(w, s - cost) }
        }
        val out = scored.entries.sortedByDescending { it.value }.map { it.key }.take(n).toMutableList()
        val rule = Translit.devanagari(k)
        if (rule !in out) { if (out.size >= n) out.removeAt(out.size - 1); out += rule }
        return out
    }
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
