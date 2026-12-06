package me.itishri.bolkey

/**
 * Spoken commands in dictation: "comma", "new line", "bullet point", "scratch that" and the rest.
 * Runs on the finished text of one dictation. The voice model often adds its own punctuation around
 * a command word ("Hello. Comma, how are you?"), so punctuation right next to a command is dropped.
 * "literal" before a command types the words instead ("literal comma" gives "comma").
 * English only: other languages never match these words.
 */
object VoiceCommands {

    /** Which groups are on. */
    data class Groups(val punctuation: Boolean = true, val formatting: Boolean = true, val editing: Boolean = true)

    /** [text] to insert. [undoLast]: first remove the dictation before this one. */
    data class Result(val text: String, val undoLast: Boolean = false)

    private enum class Kind {
        ATTACH, OPEN, DASH, HYPHEN, SYMBOL_WORD,
        BREAK, BULLET, NUMBERED, NEXT_ITEM, END_LIST,
        CAPS_ON, CAPS_OFF, ALL_CAPS_ON, ALL_CAPS_OFF, ALL_CAPS_WORD,
        SCRATCH, LITERAL,
    }

    private enum class Group { PUNCT, FORMAT, EDIT, ALWAYS }

    private class Cmd(phrase: String, val kind: Kind, val symbol: String = "") {
        val words = phrase.split(' ')
        val group = when (kind) {
            Kind.ATTACH, Kind.OPEN, Kind.DASH, Kind.HYPHEN, Kind.SYMBOL_WORD -> Group.PUNCT
            Kind.SCRATCH -> Group.EDIT
            Kind.LITERAL -> Group.ALWAYS
            else -> Group.FORMAT
        }
        val endsSentence get() = kind == Kind.ATTACH && symbol in setOf(".", "?", "!")
    }

    private val COMMANDS = listOf(
        Cmd("comma", Kind.ATTACH, ","),
        Cmd("full stop", Kind.ATTACH, "."),   // not "period": too common as a plain word
        Cmd("question mark", Kind.ATTACH, "?"),
        Cmd("exclamation mark", Kind.ATTACH, "!"), Cmd("exclamation point", Kind.ATTACH, "!"),
        Cmd("colon", Kind.ATTACH, ":"),
        Cmd("semicolon", Kind.ATTACH, ";"), Cmd("semi colon", Kind.ATTACH, ";"),
        Cmd("ellipsis", Kind.ATTACH, "…"), Cmd("dot dot dot", Kind.ATTACH, "…"),
        Cmd("close bracket", Kind.ATTACH, ")"), Cmd("close brackets", Kind.ATTACH, ")"),
        Cmd("close paren", Kind.ATTACH, ")"), Cmd("close parenthesis", Kind.ATTACH, ")"),
        Cmd("close quote", Kind.ATTACH, "\""), Cmd("end quote", Kind.ATTACH, "\""), Cmd("unquote", Kind.ATTACH, "\""),
        Cmd("open bracket", Kind.OPEN, "("), Cmd("open brackets", Kind.OPEN, "("),
        Cmd("open paren", Kind.OPEN, "("), Cmd("open parenthesis", Kind.OPEN, "("),
        Cmd("open quote", Kind.OPEN, "\""), Cmd("begin quote", Kind.OPEN, "\""),
        Cmd("dash", Kind.DASH, "-"),
        Cmd("hyphen", Kind.HYPHEN, "-"),
        Cmd("ampersand", Kind.SYMBOL_WORD, "&"),
        Cmd("smiley face", Kind.SYMBOL_WORD, "🙂"), Cmd("sad face", Kind.SYMBOL_WORD, "🙁"),
        Cmd("winky face", Kind.SYMBOL_WORD, "😉"),
        Cmd("new line", Kind.BREAK, "\n"), Cmd("newline", Kind.BREAK, "\n"), Cmd("next line", Kind.BREAK, "\n"),
        Cmd("new paragraph", Kind.BREAK, "\n"), Cmd("next paragraph", Kind.BREAK, "\n"),
        Cmd("bullet point", Kind.BULLET), Cmd("new bullet", Kind.BULLET), Cmd("next bullet", Kind.BULLET),
        Cmd("bullet", Kind.BULLET),
        Cmd("numbered list", Kind.NUMBERED), Cmd("number list", Kind.NUMBERED),
        Cmd("next item", Kind.NEXT_ITEM), Cmd("next point", Kind.NEXT_ITEM), Cmd("next number", Kind.NEXT_ITEM),
        Cmd("end list", Kind.END_LIST), Cmd("end of list", Kind.END_LIST), Cmd("stop list", Kind.END_LIST),
        Cmd("all caps on", Kind.ALL_CAPS_ON), Cmd("all caps off", Kind.ALL_CAPS_OFF), Cmd("all caps", Kind.ALL_CAPS_WORD),
        Cmd("caps on", Kind.CAPS_ON), Cmd("caps off", Kind.CAPS_OFF),
        Cmd("scratch that", Kind.SCRATCH),
        Cmd("literal", Kind.LITERAL),
    ).sortedByDescending { it.words.size }

    /** A whole dictation that is only one of these removes the one before. */
    private val WHOLE_UNDO = setOf("undo", "undo that", "delete that", "scratch that")

    const val BULLET = "• "
    private const val TAIL = ",.;:!?…"
    private val NUMBERED_LINE = Regex("^(\\d+)\\. ")

    private class Tok(val text: String) {
        val tail = text.takeLastWhile { it in TAIL }
        val body = text.dropLast(tail.length)
        val key = text.lowercase().filter { it.isLetter() }
    }

    /** Apply the commands in [heard]. [before]: the text before the cursor, for list numbers. */
    fun apply(heard: String, before: String, on: Groups = Groups()): Result {
        val toks = heard.split(Regex("\\s+")).filter { it.isNotEmpty() }.map(::Tok)
        if (on.editing && toks.joinToString(" ") { it.key } in WHOLE_UNDO) return Result("", undoLast = true)

        val out = StringBuilder()
        var tail = ""                 // the model's punctuation after the last word, held until we know what follows
        var glue = false              // next word sticks to what is before it (after "(" or a hyphen)
        var upperNext = false
        var lowerNext = false
        var title = false
        var allCaps = false
        var capsWord = false
        var undoLast = false
        var lastWasCmd = false
        // The line the list is on: the cursor's line, or the line above when Enter was just pressed after an item.
        val lines = before.split('\n')
        val lastLine = if (lines.size >= 2 && lines.last().isEmpty()) lines[lines.size - 2] else lines.last()
        var list = when {                 // 0 none, -1 bullets, n numbered (last number)
            lastLine.startsWith(BULLET) -> -1
            else -> NUMBERED_LINE.find(lastLine)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        }

        fun trimSpaces() { while (out.isNotEmpty() && out.last() == ' ') out.setLength(out.length - 1) }
        fun atLineStart() = if (out.isEmpty()) before.isEmpty() || before.endsWith("\n") else out.endsWith("\n")
        fun lineBreak() { trimSpaces(); if (!atLineStart()) out.append('\n') }
        fun word(w0: String) {
            var w = w0
            if (allCaps || capsWord) w = w.uppercase()
            else if (title || upperNext) w = w.replaceFirstChar { it.uppercaseChar() }
            else if (lowerNext) {
                val core = w.takeWhile { it.isLetter() || it == '\'' }
                val keep = core == "I" || core.startsWith("I'") || (core.length > 1 && core.all { it.isUpperCase() || !it.isLetter() })
                if (!keep) w = w.replaceFirstChar { it.lowercaseChar() }
            }
            upperNext = false; lowerNext = false; capsWord = false
            if (out.isNotEmpty() && !out.last().isWhitespace() && !glue) out.append(' ')
            out.append(w); glue = false
        }
        fun enabled(c: Cmd) = when (c.group) {
            Group.PUNCT -> on.punctuation
            Group.FORMAT -> on.formatting
            Group.EDIT -> on.editing
            Group.ALWAYS -> on.punctuation || on.formatting || on.editing
        }
        /** [any]: also commands whose group is off (after "literal", which always types the words). */
        fun match(i: Int, any: Boolean = false): Cmd? = COMMANDS.firstOrNull { c ->
            (any || enabled(c)) && i + c.words.size <= toks.size && c.words.indices.all { toks[i + it].key == c.words[it] }
        }

        var i = 0
        while (i < toks.size) {
            val c = match(i)
            val atStart = i == 0 || lastWasCmd || tail.any { it in ".!?" } || atLineStart()
            // "bullet" alone counts only where a list item can start; "next item" only inside a list.
            val real = c != null && !(c.kind == Kind.BULLET && c.words.size == 1 && !atStart) &&
                !(c.kind == Kind.NEXT_ITEM && list == 0)
            if (c == null || !real) {
                if (tail.isNotEmpty()) { trimSpaces(); out.append(tail) }
                word(toks[i].body); tail = toks[i].tail
                lastWasCmd = false; i++; continue
            }
            val n = c.words.size
            if (c.kind == Kind.LITERAL) {
                val next = if (i + 1 < toks.size) match(i + 1, any = true) else null
                if (next == null) {   // "the literal meaning": a plain word
                    if (tail.isNotEmpty()) { trimSpaces(); out.append(tail) }
                    word(toks[i].body); tail = toks[i].tail; lastWasCmd = false; i++; continue
                }
                if (tail.isNotEmpty()) { trimSpaces(); out.append(tail) }
                tail = ""
                for (k in 1..next.words.size) {
                    if (tail.isNotEmpty()) out.append(tail)
                    word(toks[i + k].body); tail = toks[i + k].tail
                }
                lastWasCmd = false; i += 1 + next.words.size; continue
            }
            // The model's own punctuation around a command goes.
            val droppedStop = tail.any { it in ".!?" } || toks[i + n - 1].tail.any { it in ".!?" }
            tail = ""
            if (droppedStop && !c.endsSentence && c.kind != Kind.SCRATCH) lowerNext = true
            when (c.kind) {
                Kind.ATTACH -> {
                    trimSpaces(); out.append(c.symbol)
                    if (c.endsSentence) { upperNext = true; lowerNext = false }
                }
                Kind.OPEN -> {
                    if (out.isNotEmpty() && !out.last().isWhitespace() && !glue) out.append(' ')
                    out.append(c.symbol); glue = true
                }
                Kind.DASH -> { trimSpaces(); out.append(" - "); glue = true }
                Kind.HYPHEN -> { trimSpaces(); out.append('-'); glue = true }
                Kind.SYMBOL_WORD -> {   // a symbol does not use up "capital next"
                    val u = upperNext; val l = lowerNext; val w = capsWord
                    word(c.symbol)
                    upperNext = u; lowerNext = l; capsWord = w
                }
                Kind.BREAK, Kind.END_LIST -> {
                    trimSpaces(); out.append('\n'); list = 0; upperNext = true; lowerNext = false; glue = true
                }
                Kind.BULLET -> { lineBreak(); out.append(BULLET); list = -1; upperNext = true; lowerNext = false; glue = true }
                Kind.NUMBERED -> { lineBreak(); list = 1; out.append("1. "); upperNext = true; lowerNext = false; glue = true }
                Kind.NEXT_ITEM -> {
                    lineBreak()
                    if (list < 0) out.append(BULLET) else { list++; out.append("$list. ") }
                    upperNext = true; lowerNext = false; glue = true
                }
                Kind.CAPS_ON -> title = true
                Kind.CAPS_OFF -> { title = false; allCaps = false }
                Kind.ALL_CAPS_ON -> allCaps = true
                Kind.ALL_CAPS_OFF -> allCaps = false
                Kind.ALL_CAPS_WORD -> capsWord = true
                Kind.SCRATCH -> {
                    // Drop the last sentence of this dictation; with nothing before it, the last dictation.
                    val s = out.toString().trimEnd()
                    if (s.isEmpty()) undoLast = true
                    val body = if (s.isNotEmpty() && s.last() in ".!?") s.dropLast(1) else s
                    val cut = body.indexOfLast { it in ".!?\n" }
                    out.setLength(0)
                    if (cut >= 0) out.append(body, 0, cut + 1)
                    // What follows starts a sentence when an earlier one is kept; at the start, the keyboard fits the case.
                    lowerNext = false; upperNext = out.isNotEmpty(); glue = false
                }
                Kind.LITERAL -> Unit
            }
            lastWasCmd = true
            i += n
        }
        if (tail.isNotEmpty()) { trimSpaces(); out.append(tail) }
        return Result(out.toString().trimEnd(' '), undoLast)
    }
}
