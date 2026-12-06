package me.itishri.bolkey

import android.content.Context

/**
 * Emoji names and keywords (Unicode CLDR, English), for emoji search and for the emoji shown next
 * to word suggestions. Data: assets/emoji_en.tsv, made by tools/emoji/build_emoji_keywords.py.
 * Lines: emoji TAB name TAB keywords (lowercase, name words first).
 */
class EmojiIndex(lines: List<String>) {
    class Item(val emoji: String, val name: String, val words: List<String>, val order: Int) {
        val nameWords = name.split(' ', ':', '-').filter { it.isNotEmpty() }
    }

    val items: List<Item> = lines.filter { it.isNotBlank() && !it.startsWith("#") }.mapIndexedNotNull { i, line ->
        val p = line.split('\t')
        if (p.size < 3) null else Item(p[0], p[1], p[2].split(' ').filter { it.isNotEmpty() }, i)
    }
    private val byName = items.groupBy { it.name }
    private val byNameWord = HashMap<String, MutableList<Item>>().apply {
        items.forEach { it -> it.nameWords.toSet().forEach { w -> getOrPut(w) { ArrayList() } += it } }
    }
    private val byEmoji = items.associateBy { it.emoji }

    /**
     * Emoji for a search: every typed word must start one of the emoji's words.
     * Name matches come before keyword matches, then short names, then the standard Unicode order.
     */
    fun search(query: String, limit: Int = 60): List<String> {
        val q = query.lowercase().split(Regex("[^\\p{L}\\p{N}']+")).filter { it.isNotEmpty() }
        if (q.isEmpty()) return emptyList()
        val whole = q.joinToString(" ")
        return items.mapNotNull { item ->
            var score = 0
            for (t in q) {
                score += when {
                    item.nameWords.any { it == t } -> 0
                    item.nameWords.any { it.startsWith(t) } -> 1
                    item.words.any { it == t } -> 2
                    item.words.any { it.startsWith(t) } -> 3
                    else -> return@mapNotNull null
                }
            }
            if (item.name == whole) score -= 10
            item to score
        }.sortedWith(compareBy({ it.second }, { it.first.nameWords.size }, { it.first.order })).take(limit).map { it.first.emoji }
    }

    /**
     * The emoji that a typed word clearly means ("pizza", "love", "india"), or null. Kept strict so
     * the strip does not fill with noise for words like "the" or "with": a short list of everyday
     * words first, then an emoji named exactly that word, then one whose name holds the word.
     * Among several, one the user already uses most wins.
     */
    fun forWord(typed: String, counts: Map<String, Int> = emptyMap()): String? {
        val w = typed.lowercase()
        if (w.length < 2 || w in STOP) return null
        COMMON[w]?.let { return it }
        for (form in listOf(w, w.removeSuffix("s"), w.removeSuffix("es")).distinct()) {
            if (form.length < 2 || form in STOP) continue
            val exact = byName[form].orEmpty()
            val loose = if (form.length >= 3) byNameWord[form].orEmpty().filter { it.nameWords.size <= 3 } else emptyList()
            val all = (exact + loose).distinct()
            if (all.isEmpty()) continue
            all.filter { (counts[it.emoji] ?: 0) > 0 }.maxByOrNull { counts[it.emoji] ?: 0 }?.let { return it.emoji }
            return (exact.minByOrNull { it.order } ?: loose.minWith(compareBy({ it.nameWords.size }, { it.order }))).emoji
        }
        return null
    }

    fun name(emoji: String): String? = byEmoji[emoji]?.name

    companion object {
        @Volatile private var loaded: EmojiIndex? = null

        /** The index, or null while it is still loading (it loads on first ask, off the main thread). */
        fun get(ctx: Context): EmojiIndex? {
            loaded?.let { return it }
            load(ctx.applicationContext)
            return null
        }

        /** The index, loading it now if needed (call off the main thread, or when it is surely loaded). */
        fun now(ctx: Context): EmojiIndex = loaded ?: synchronized(this) {
            loaded ?: EmojiIndex(ctx.assets.open("emoji_en.tsv").bufferedReader().readLines()).also { loaded = it }
        }

        private var loading = false
        private fun load(ctx: Context) = synchronized(this) {
            if (loading || loaded != null) return
            loading = true
            Thread { runCatching { now(ctx) }; synchronized(this) { loading = false } }.start()
        }

        /** Everyday words whose emoji is not named that way in Unicode's data. */
        private val COMMON = mapOf(
            "love" to "❤️", "heart" to "❤️", "happy" to "😊", "smile" to "😊", "sad" to "😢", "cry" to "😢", "crying" to "😭",
            "lol" to "😂", "haha" to "😂", "hahaha" to "😂", "lmao" to "🤣", "laugh" to "😂", "funny" to "😂",
            "thanks" to "🙏", "thank" to "🙏", "please" to "🙏", "pray" to "🙏", "namaste" to "🙏",
            "ok" to "👌", "okay" to "👌", "yes" to "👍", "good" to "👍", "great" to "👍", "nice" to "👍", "agree" to "👍",
            "cool" to "😎", "party" to "🥳", "congrats" to "🎉", "congratulations" to "🎉", "celebrate" to "🎉",
            "birthday" to "🎂", "cake" to "🎂", "sorry" to "😔", "kiss" to "😘", "hug" to "🤗", "hugs" to "🤗",
            "angry" to "😠", "wow" to "😮", "omg" to "😱", "shocked" to "😱", "think" to "🤔", "thinking" to "🤔", "hmm" to "🤔",
            "sleep" to "😴", "sleepy" to "😴", "tired" to "😩", "sick" to "🤒", "coffee" to "☕", "tea" to "🍵", "chai" to "☕",
            "money" to "💰", "home" to "🏠", "car" to "🚗", "rain" to "🌧️", "wink" to "😉", "clap" to "👏", "idea" to "💡",
            "done" to "✅", "check" to "✅", "wave" to "👋", "hi" to "👋", "hello" to "👋", "bye" to "👋", "strong" to "💪",
            "music" to "🎵", "song" to "🎵", "phone" to "📱", "call" to "📞", "mail" to "📧", "email" to "📧", "time" to "⏰",
            "sun" to "☀️", "sunny" to "☀️", "hot" to "🥵", "cold" to "🥶", "food" to "🍽️", "hungry" to "🤤", "yum" to "😋",
            "eyes" to "👀", "look" to "👀", "100" to "💯", "perfect" to "💯", "fire" to "🔥", "lit" to "🔥", "star" to "⭐",
            "dog" to "🐶", "cat" to "🐱", "baby" to "👶", "gift" to "🎁", "book" to "📖", "work" to "💼", "plane" to "✈️",
            "flight" to "✈️", "travel" to "✈️", "beach" to "🏖️", "india" to "🇮🇳", "cricket" to "🏏", "football" to "⚽",
        )

        /** Words that never get an emoji of their own (too common, too vague). */
        private val STOP = (
            "the of and in a an to is it this that for on with as at by from or but not be are was were been has have had " +
            "do does did so if then than there here where when what who why how which you your me my we our they them their " +
            "he she him her his its i one two three four five six seven eight nine ten first second third last next new old " +
            "up down left right back top end free high low over under out off in on all any some no can will just more most " +
            "also very way well like get got go going come came make made see let say said know take give use part place set " +
            "man men woman women person people play"
        ).split(' ').toSet()
    }
}

/** How often each emoji was used, for "most used" in the suggestion strip. Kept only on this phone. */
object EmojiUse {
    /** Count one use of [e] (not in incognito: the caller checks). */
    fun count(prefs: Prefs, e: String) {
        val c = prefs.emojiCounts.toMutableMap()
        c[e] = (c[e] ?: 0) + 1
        prefs.emojiCounts = c.entries.sortedByDescending { it.value }.take(MAX).associate { it.key to it.value }
    }

    fun top(prefs: Prefs): String? = prefs.emojiCounts.maxByOrNull { it.value }?.key

    private const val MAX = 64
}
