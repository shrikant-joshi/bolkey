package me.itishri.bolkey

import android.content.Context
import java.io.File

/**
 * Settings > Learned words: the user dictionary as a list to clean up. Filter, sort, find likely
 * junk, delete many at once, and undo. The list logic is pure (unit tested); files are at the end.
 */
object UserWords {
    /** One learned word. [lastDay]: day it was last typed (days since 1970), 0 when not known (learned before 0.7.10). */
    data class Entry(val word: String, val count: Int, val lastDay: Long = 0, val junk: String? = null)

    enum class Sort(val label: String) {
        MOST("Most used"), LEAST("Least used"), RECENT("Used recently"), STALE("Not used lately"), AZ("A to Z")
    }

    /** Typed one or two times only: below this, a near miss of a common word looks like a typo. */
    private const val FEW = 2
    /** AOSP frequency (0-255) a dictionary word needs before a near miss of it counts as a typo. */
    private const val COMMON = 140

    /**
     * Why [word] looks like junk, or null. [freq]: English dictionary frequency of a word, or null.
     * Order: already a dictionary word, a typo of a common word, two words run together, used once.
     */
    fun junkReason(word: String, count: Int, freq: (String) -> Int?): String? {
        if (freq(word) != null) return "Now in the dictionary"
        if (count <= FEW) {
            Suggest.oneEdit(word).mapNotNull { w -> freq(w)?.takeIf { it >= COMMON }?.let { w to it } }
                .maxByOrNull { it.second }?.let { return "Looks like a typo of “${it.first}”" }
            for (i in 2..word.length - 2) {
                val a = word.substring(0, i); val b = word.substring(i)
                if ((freq(a) ?: 0) >= COMMON && (freq(b) ?: 0) >= COMMON) return "Looks like “$a $b” with a missed space"
            }
        }
        return if (count == 1) "Used once" else null
    }

    /** The entries to show: words containing [query] (any case, accents ignored), only junk when [junkOnly], in [sort] order. */
    fun view(all: List<Entry>, query: String, junkOnly: Boolean, sort: Sort): List<Entry> {
        val q = Suggest.fold(query.trim())
        val shown = all.filter { (q.isEmpty() || q in Suggest.fold(it.word)) && (!junkOnly || it.junk != null) }
        val byWord = compareBy<Entry> { it.word }
        return shown.sortedWith(when (sort) {
            Sort.MOST -> compareByDescending<Entry> { it.count }.then(byWord)
            Sort.LEAST -> compareBy<Entry> { it.count }.then(byWord)
            // Unknown dates (0) go last when sorting by recent use, first when looking for stale words.
            Sort.RECENT -> compareByDescending<Entry> { it.lastDay }.thenByDescending { it.count }.then(byWord)
            Sort.STALE -> compareBy<Entry> { it.lastDay }.thenBy { it.count }.then(byWord)
            Sort.AZ -> byWord
        })
    }

    /** Words used at most [n] times (when [orFewer]) or at least [n] times. */
    fun byCount(all: List<Entry>, n: Int, orFewer: Boolean): Set<String> =
        all.filter { if (orFewer) it.count <= n else it.count >= n }.mapTo(HashSet()) { it.word }

    /** "Used 3 times · last used today". [today]: days since 1970. */
    fun summary(e: Entry, today: Long): String {
        val used = if (e.count == 1) "Used once" else "Used ${e.count} times"
        val ago = when {
            e.lastDay <= 0 -> null
            today - e.lastDay <= 0 -> "today"
            today - e.lastDay == 1L -> "yesterday"
            today - e.lastDay < 60 -> "${today - e.lastDay} days ago"
            else -> "${(today - e.lastDay) / 30} months ago"
        }
        return listOfNotNull(used, ago?.let { "last $it" }, e.junk?.takeIf { it != "Used once" }).joinToString(" · ")
    }

    // --- Files ---

    const val LEARNED = "learned_words.txt"
    const val FIXES = "my_fixes.txt"
    /** Day each learned word was last typed. Separate from [LEARNED] so older readers of that file still work. */
    const val LAST_USED = "learned_last.txt"

    fun today() = System.currentTimeMillis() / 86_400_000L

    /** Every learned word, with last use and junk reason. Reads the English word list: call off the main thread. */
    fun load(ctx: Context): List<Entry> {
        val last = HashMap<String, Long>()
        runCatching { File(ctx.filesDir, LAST_USED).readLines().forEach { l -> val p = l.split('\t'); if (p.size == 2) p[1].toLongOrNull()?.let { last[p[0]] = it } } }
        val dict = HashMap<String, Int>(80_000)
        runCatching {
            ctx.assets.open("dict_en.txt").bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    val tab = line.indexOf('\t'); if (tab <= 0) return@forEach
                    val k = Suggest.fold(line.substring(0, tab))
                    if (k !in dict) dict[k] = line.substring(tab + 1).toIntOrNull() ?: 0
                }
            }
        }
        return Suggest.learnedWords(ctx).map { (w, n) -> Entry(w, n, last[w] ?: 0, junkReason(w, n) { dict[it] }) }
    }

    /** What a delete took away, per file, as the lines it removed. Give it back to [restore] to undo. */
    data class Removed(val lines: Map<String, List<String>>) { val words get() = lines[LEARNED]?.size ?: 0 }

    /**
     * Delete [words] from the learned list, with their last-use dates and any hand fixes that lead to
     * them. [everything]: also the fixes and the dictionary-word usage counts (Delete all).
     */
    fun delete(ctx: Context, words: Set<String>, everything: Boolean = false): Removed = Removed(buildMap {
        fun cut(name: String, drop: (String) -> Boolean) {
            val f = File(ctx.filesDir, name); if (!f.isFile) return
            val (gone, keep) = runCatching { f.readLines().filter { it.isNotBlank() }.partition(drop) }.getOrNull() ?: return
            if (gone.isEmpty()) return
            runCatching { if (keep.isEmpty()) f.delete() else f.writeText(keep.joinToString("") { "$it\n" }) }
            put(name, gone)
        }
        // Fixes first: the keyboard reloads everything when the learned file changes, so that file goes last.
        cut(FIXES) { l -> everything || l.substringAfter('\t') in words || l.substringBefore('\t') in words }
        cut(LAST_USED) { l -> l.substringBefore('\t') in words }
        if (everything) cut(Suggest.USED_FILE) { true }
        cut(LEARNED) { l -> l.substringBefore('\t') in words }
    })

    /** Undo a [delete]: put the removed lines back, unless the same word came back since. */
    fun restore(ctx: Context, r: Removed) {
        for (name in listOf(FIXES, LAST_USED, Suggest.USED_FILE, LEARNED)) {
            val gone = r.lines[name] ?: continue
            val f = File(ctx.filesDir, name)
            runCatching {
                val now = if (f.isFile) f.readLines().filter { it.isNotBlank() } else emptyList()
                val have = now.mapTo(HashSet()) { it.substringBefore('\t') }
                f.writeText((now + gone.filter { it.substringBefore('\t') !in have }).joinToString("") { "$it\n" })
            }
        }
    }
}
