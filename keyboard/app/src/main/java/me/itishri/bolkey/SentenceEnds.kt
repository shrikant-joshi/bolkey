package me.itishri.bolkey

/**
 * For voice models that write no punctuation (Whisper Base Hinglish): a capital at the start and a
 * full stop at the end of each dictation, or a question mark when it is a question. Only the end of
 * the dictation gets a mark; commas inside stay the user's (say "comma").
 */
object SentenceEnds {
    /** Words that start a question, Roman Hindi and English. */
    private val ASK_FIRST = setOf(
        "kya", "kyun", "kyu", "kyon", "kyo", "kaise", "kaisa", "kaisi", "kab", "kahan", "kaha", "kidhar",
        "kaun", "kon", "kisne", "kisko", "kiska", "kiski", "kiske", "kitna", "kitne", "kitni",
        "what", "why", "how", "when", "where", "who", "whom", "whose", "which",
        "is", "are", "am", "do", "does", "did", "can", "could", "will", "would", "should", "shall", "have", "has", "may",
    )
    /** Words that end a question in Hindi word order: "tum aa rahe ho kya". */
    private val ASK_LAST = setOf("kya", "na", "naa")

    fun apply(text: String): String {
        val t = text.trimEnd(' ')
        if (t.isBlank()) return text
        val words = t.lowercase().split(' ').filter { it.isNotEmpty() }
        val first = words.first().trimStart('\n')
        val last = words.last()
        val capped = t.indexOfFirst { it.isLetter() }.let { i ->
            if (i < 0 || t.substring(0, i).any { !it.isWhitespace() }) t else t.substring(0, i) + t[i].uppercaseChar() + t.substring(i + 1)
        }
        if (capped.last() in ".,;:!?…)\n\"'") return capped
        val ask = first in ASK_FIRST || (words.size > 2 && last in ASK_LAST)
        return capped + if (ask) "?" else "."
    }
}
