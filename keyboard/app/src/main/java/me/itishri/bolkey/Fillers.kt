package me.itishri.bolkey

/**
 * Filler words in dictation. "Um", "uh", "er" and "hmm" carry no meaning, so they can go every time.
 * "Like", "kind of", "sort of" and "ah" are often real words, so they go only on request
 * (the fillers key), and only where they look like fillers.
 */
object Fillers {
    private const val SOUND = "u+m+|u+h+m*|e+r+m*|h+m+|m{2,}"
    private val SOUNDS = Regex("(?i)\\b($SOUND)\\b")
    private val SOUNDS_ALL = Regex("(?i)\\b($SOUND|a+h+)\\b")
    private val HEDGE = Regex("(?i)\\b(kind|sort) of\\b")
    /** "like" set off by a comma: "it was, like, huge", "like, I said". Plain "I like it" stays. */
    private val LIKE = Regex("(?i)(,\\s*like\\b|\\blike\\s*,)")
    /** "a kind of fruit", "this sort of thing": real uses, kept. */
    private val KEEP_BEFORE = setOf("a", "the", "this", "that", "what", "some", "any", "every", "one", "no", "each", "which",
        "all", "these", "those", "same", "other", "certain", "different", "new", "my", "your", "his", "her", "our", "their", "its", "of")

    /** [text] without fillers. [all]: also like, kind of, sort of and ah. */
    fun clean(text: String, all: Boolean): String {
        val lead = text.takeWhile { it.isWhitespace() }
        var t = text.substring(lead.length)
        val sounds = if (all) SOUNDS_ALL else SOUNDS
        // Between commas ("I went, um, home") the commas go too.
        t = Regex("(?i),\\s*(${sounds.pattern.removePrefix("(?i)")})\\s*,").replace(t, " ")
        t = sounds.replace(t, "")
        if (all) {
            t = Regex("(?i),\\s*like\\s*,").replace(t, " ")
            t = LIKE.replace(t, "")
            val src = t
            t = HEDGE.replace(src) { m ->
                val prev = src.substring(0, m.range.first).trimEnd().substringAfterLast(' ').trim(',', '.').lowercase()
                if (prev in KEEP_BEFORE) m.value else ""
            }
        }
        return if (t == text.substring(lead.length)) text else lead + tidy(t, text.substring(lead.length))
    }

    /** How many fillers [clean] with all would take out (for the key's label). */
    fun count(text: String): Int = SOUNDS_ALL.findAll(text).count() + LIKE.findAll(text).count() +
        HEDGE.findAll(text).count { m -> text.substring(0, m.range.first).trimEnd().substringAfterLast(' ').trim(',', '.').lowercase() !in KEEP_BEFORE }

    private fun tidy(t0: String, original: String): String {
        var t = t0
        t = Regex("[ \\t]{2,}").replace(t, " ")
        t = Regex(",\\s*([.!?])").replace(t, "$1")
        t = Regex("[ \\t]+([,.!?])").replace(t, "$1")
        t = Regex(",{2,}").replace(t, ",")
        t = Regex("([.!?])[ \\t]*,[ \\t]*").replace(t, "$1 ")
        t = t.trimStart(' ', ',').trimEnd(' ', ',')
        // A sentence that lost its first word starts with a capital again.
        t = Regex("([.!?]\\s+)(\\p{Ll})").replace(t) { it.groupValues[1] + it.groupValues[2].uppercase() }
        if (original.firstOrNull()?.isUpperCase() == true) t = t.replaceFirstChar { it.uppercaseChar() }
        return t
    }
}
