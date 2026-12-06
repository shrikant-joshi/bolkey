package me.itishri.bolkey

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

/*
 * Dictation clean-up (Fillers.clean, then VoiceCommands.apply, the order BolkeyIme.insertDictation uses).
 *
 * The laws. Each is one promise, with where it is written. This test checks them over many generated
 * dictations (histories), not a few examples. A failing law prints the seed and the smallest history.
 *
 * F1 Filler removal keeps every real word.
 *    For every dictation of plain words, numbers, acronyms and filler sounds (um, uh, er, erm, hmm, mm;
 *    with the fillers key, also ah), the words left are the original words in order, minus the filler
 *    sounds; but a word in capitals of 2+ letters (ER, UM, ERM), a word right after a number (35 mm,
 *    5 Ah), and "err" (the verb) are words, not fillers. With the fillers key, the key's count equals the
 *    number of words removed.
 *    Authority: Fillers.kt doc ("um, uh, er and hmm carry no meaning"); Fillers.count doc ("how many
 *    fillers clean with all would take out"); Shri (shrikant-joshi), 2026-12-05: deleting ER, mm, err,
 *    UM is a bug.
 *
 * V1 "literal" types the command's words.
 *    For every command phrase P, every setting with voice commands on (any group on), and plain words
 *    around it, "literal P" types P's words, removes "literal", and undoes nothing. This holds even when
 *    P's own group is off.
 *    Authority: VoiceCommands.kt doc ("literal comma" gives "comma"); Shri (shrikant-joshi), 2026-12-05:
 *    drop "literal" even when that group is off. With every group off (master switch off) nothing is a
 *    command, "literal" included (VoiceCommandsTest.groupsOff).
 *
 * V2 Every sentence starts with a capital.
 *    For every dictation in which the speech model starts each of its own sentences with a capital,
 *    every sentence in the output starts with a capital: after . ? ! and a space, after a line break,
 *    and after a bullet or list number. The very first letter is left out: the keyboard fits it to the
 *    text before the cursor (BolkeyIme.fitCase).
 *    Authority: VoiceCommandsTest (lines, bullets, numbered); Shri (shrikant-joshi), 2026-12-05:
 *    "We met. we left." after "scratch that" is a bug.
 *
 * V3 "next item" continues the list.
 *    For every text before the cursor whose last line is a list item ("n. " or a bullet), or whose last
 *    line is empty right after such an item (Enter was pressed), "next item X" gives the next number
 *    (or a bullet) and X with a capital, on a new line only if the cursor is not already on one.
 *    Authority: VoiceCommandsTest.numbered; Shri (shrikant-joshi), 2026-12-05: continue the list on the
 *    fresh line.
 *
 * N1 No crash. For every input text, text before the cursor and group setting, clean, count and apply
 *    return without throwing. Authority: the keyboard must never crash on dictation (0.3.4 lesson).
 *
 * Limits (not checked here, and why):
 * - "like", "kind of", "sort of" with the fillers key: the rules for when they are real words are
 *   heuristics nobody has decided in full; the histories never use them.
 * - A blank line between the list item and the cursor: undecided; V3 covers one fresh line only.
 * - Punctuation and spacing in the output, apart from what V1-V3 state.
 */
class DictationRulesTest {
    private val seed = System.getProperty("rules.seed")?.toLongOrNull() ?: 20261205L
    private val runs = 3000

    // ---- Shared: run many histories, shrink the first failure, report it with its seed.

    private fun <T> forAll(name: String, gen: (Random) -> List<T>, show: (List<T>) -> String, check: (List<T>) -> String?) {
        val r = Random(seed)
        var failed = 0
        var smallest: List<T>? = null
        repeat(runs) {
            val h = gen(r)
            if (check(h) != null) { failed++; val s = shrink(h, check); if (smallest == null || s.size < smallest!!.size) smallest = s }
        }
        smallest?.let { throw AssertionError("$name failed in $failed of $runs histories (seed $seed). Smallest:\n  ${show(it)}\n  ${check(it)}") }
    }

    /** Remove one item at a time while the history still fails. */
    private fun <T> shrink(h0: List<T>, check: (List<T>) -> String?): List<T> {
        var h = h0
        var again = true
        while (again) {
            again = false
            for (i in h.indices) {
                val c = h.toMutableList().apply { removeAt(i) }
                if (c.isNotEmpty() && check(c) != null) { h = c; again = true; break }
            }
        }
        return h
    }

    // ---- F1 filler removal

    private val plain = listOf("I", "went", "to", "the", "last", "night", "we", "met", "at", "use", "a", "lens", "gap", "is",
        "wide", "human", "think", "so", "home", "call", "Ravi", "about", "it", "was", "huge", "battery", "of")
    private val numbers = listOf("2", "35", "5000")
    private val acronyms = listOf("ER", "UM", "ERM", "MM", "UH", "HMM", "AH")
    private val sounds = listOf("um", "Um", "umm", "uh", "Uh", "uhh", "uhm", "er", "Er", "erm", "Erm", "errr", "hmm", "Hmm", "hm", "mm", "Mm", "mmm")
    private val ahs = listOf("ah", "Ah", "ahh")

    /** One word and the punctuation the speech model put after it. */
    private data class W(val w: String, val sep: String)

    private fun core(t: String) = t.trim { !it.isLetterOrDigit() && it != '\'' }.lowercase()
    private val soundRx = Regex("(?i)u+m+|u+h+m*|e+r+m*|h+m+|m{2,}")
    private val ahRx = Regex("(?i)a+h+")

    /** The model: which words a filler-free reading keeps. */
    private fun expectedWords(h: List<W>, all: Boolean): List<String> = h.indices.filter { i ->
        val w = h[i].w
        val afterNumber = i > 0 && h[i - 1].w.last().isDigit() && h[i - 1].sep == " "
        val isSound = soundRx.matches(w) || (all && ahRx.matches(w))
        val realWord = (w.length >= 2 && w.all { it.isUpperCase() }) || afterNumber || w.lowercase() == "err"
        !isSound || realWord
    }.map { core(h[it].w) }

    private fun fillerText(h: List<W>) = h.joinToString("") { it.w + it.sep }.trim()

    private fun genFillers(r: Random, all: Boolean): List<W> = List(1 + r.nextInt(10)) {
        val pool = when (r.nextInt(10)) {
            0, 1, 2 -> sounds; 3 -> if (all) ahs else sounds; 4 -> numbers; 5 -> acronyms
            6 -> listOf("err", "Err") else -> plain
        }
        W(pool[r.nextInt(pool.size)], listOf(" ", " ", " ", ", ", ". ", "? ")[r.nextInt(6)])
    }

    private fun checkFillers(h: List<W>, all: Boolean): String? {
        val text = fillerText(h)
        val out = Fillers.clean(text, all)
        val got = out.split(Regex("\\s+")).map(::core).filter { it.isNotEmpty() }
        val want = expectedWords(h, all)
        if (got != want) return "text [$text] gave [$out]: words $got, expected $want"
        if (all) {
            val n = Fillers.count(text)
            val removed = h.size - want.size
            if (n != removed) return "text [$text]: count $n, but $removed filler words removed"
        }
        return null
    }

    @Test fun f1_fillerRemovalKeepsRealWords() =
        forAll("F1 (on every dictation)", { genFillers(it, false) }, { fillerText(it) }) { checkFillers(it, false) }

    @Test fun f1_fillersKeyKeepsRealWordsAndCountsRight() =
        forAll("F1 (fillers key)", { genFillers(it, true) }, { fillerText(it) }) { checkFillers(it, true) }

    // ---- V1 literal

    private val phrases = listOf("comma", "full stop", "question mark", "exclamation mark", "exclamation point",
        "colon", "semicolon", "semi colon", "ellipsis", "dot dot dot", "close bracket", "close brackets", "close paren",
        "close parenthesis", "close quote", "end quote", "unquote", "open bracket", "open brackets", "open paren",
        "open parenthesis", "open quote", "begin quote", "dash", "hyphen", "ampersand", "smiley face", "sad face",
        "winky face", "new line", "newline", "next line", "new paragraph", "next paragraph", "bullet point", "new bullet",
        "next bullet", "bullet", "numbered list", "number list", "next item", "next point", "next number", "end list",
        "end of list", "stop list", "all caps on", "all caps off", "all caps", "caps on", "caps off", "scratch that", "literal")
    private val words = listOf("say", "type", "the", "word", "please", "here", "now", "we", "went", "home")

    private data class Lit(val before: List<String>, val phrase: String, val after: List<String>, val stop: Boolean, val groups: VoiceCommands.Groups)

    private fun genLiteral(r: Random): List<Lit> {
        var g: VoiceCommands.Groups
        do { g = VoiceCommands.Groups(r.nextBoolean(), r.nextBoolean(), r.nextBoolean()) } while (!g.punctuation && !g.formatting && !g.editing)
        return listOf(Lit(List(1 + r.nextInt(3)) { words[r.nextInt(words.size)] }, phrases[r.nextInt(phrases.size)],
            List(r.nextInt(3)) { words[r.nextInt(words.size)] }, r.nextBoolean(), g))
    }

    private fun litText(l: Lit) = (l.before + "literal" + l.phrase + if (l.stop) "." else "").joinToString(" ").replace(" .", ".") +
        l.after.joinToString(" ", prefix = if (l.after.isEmpty()) "" else " ")

    private fun checkLiteral(h: List<Lit>): String? {
        val l = h.single()
        val text = litText(l)
        val res = VoiceCommands.apply(text, "", l.groups)
        val got = res.text.split(Regex("\\s+")).map(::core).filter { it.isNotEmpty() }
        val want = (l.before + l.phrase.split(' ') + l.after).map { it.lowercase() }
        if (res.undoLast || got != want) return "groups ${l.groups}: [$text] gave [${res.text}] undo=${res.undoLast}, expected words $want"
        return null
    }

    @Test fun v1_literalTypesTheCommandWords() =
        forAll("V1", ::genLiteral, { litText(it.single()) }, ::checkLiteral)

    // ---- V2 sentence starts

    /** One piece of speech: a plain word, or a command, with the model's punctuation after it. */
    private data class P(val text: String, val cmd: Boolean, val sep: String)

    private val v2Cmds = listOf("comma", "full stop", "question mark", "colon", "new line", "new paragraph", "scratch that",
        "bullet point", "numbered list", "next item", "end list", "dash", "smiley face", "open quote", "close quote", "semicolon")
    private val v2Words = listOf("we", "met", "went", "home", "left", "it", "rained", "call", "mom", "then", "buy", "milk", "eggs")

    private fun genSpeech(r: Random): List<P> = List(2 + r.nextInt(12)) {
        if (r.nextInt(3) == 0) P(v2Cmds[r.nextInt(v2Cmds.size)], true, listOf(" ", ", ", ". ", "! ")[r.nextInt(4)])
        else P(v2Words[r.nextInt(v2Words.size)], false, listOf(" ", " ", " ", ", ", ". ", "? ")[r.nextInt(6)])
    }

    /** What the speech model writes: it starts each of its own sentences with a capital. */
    private fun speechText(h: List<P>): String {
        val sb = StringBuilder()
        var cap = true
        for (p in h) {
            sb.append(if (cap) p.text.replaceFirstChar { it.uppercase() } else p.text).append(p.sep)
            cap = p.sep.trim().let { it.isNotEmpty() && it.last() in ".!?" }
        }
        return sb.toString().trim()
    }

    /** Positions in [out] where a sentence starts, after the first letter of the output. */
    private fun badStart(out: String): Int? {
        val start = Regex("(?:[.!?] +|\\n(?:• |\\d+\\. )?)(\\S)")
        return start.findAll(out).map { it.groups[1]!! }.firstOrNull { g ->
            val c = out[g.range.first]
            g.range.first > 0 && c.isLetter() && c.isLowerCase()
        }?.range?.first
    }

    private fun checkStarts(h: List<P>): String? {
        val text = speechText(h)
        val out = VoiceCommands.apply(text, "").text
        val at = badStart(out) ?: return null
        return "[$text] gave [${out.replace("\n", "\\n")}]: sentence starts lowercase at $at"
    }

    @Test fun v2_everySentenceStartsWithACapital() =
        forAll("V2", ::genSpeech, { speechText(it) }, ::checkStarts)

    // ---- V3 list continuation

    private data class L(val bullet: Boolean, val n: Int, val freshLine: Boolean, val form: Int, val item: String)

    private fun genList(r: Random) = listOf(L(r.nextBoolean(), 1 + r.nextInt(30), r.nextBoolean(), r.nextInt(3),
        listOf("fourth", "milk", "call mom", "eggs")[r.nextInt(4)]))

    private fun listBefore(l: L) = "Shopping\n" + (if (l.bullet) VoiceCommands.BULLET + "Bread" else "${l.n}. Bread") + if (l.freshLine) "\n" else ""
    private fun listHeard(l: L) = when (l.form) { 0 -> "next item ${l.item}"; 1 -> "Next item. ${l.item.replaceFirstChar { it.uppercase() }}."; else -> "Next item, ${l.item}." }

    private fun checkList(h: List<L>): String? {
        val l = h.single()
        val out = VoiceCommands.apply(listHeard(l), listBefore(l)).text
        val marker = if (l.bullet) VoiceCommands.BULLET else "${l.n + 1}. "
        val want = (if (l.freshLine) "" else "\n") + marker + l.item.replaceFirstChar { it.uppercase() } + if (l.form == 0) "" else "."
        return if (out == want) null else "before [${listBefore(l).replace("\n", "\\n")}] heard [${listHeard(l)}] gave [${out.replace("\n", "\\n")}], expected [${want.replace("\n", "\\n")}]"
    }

    @Test fun v3_nextItemContinuesTheList() =
        forAll("V3", ::genList, { "${listBefore(it.single())} | ${listHeard(it.single())}" }, ::checkList)

    // ---- N1 no crash

    private val junk = listOf("", " ", "\n", ".", ",", "?", "…", "literal", "comma", "scratch", "that", "next", "item", "bullet",
        "new", "line", "all", "caps", "on", "off", "dash", "hyphen", "open", "quote", "um", "ER", "mm", "5", "🙂", "I", "Hello.", "1.", "•", "'", "-", "like,")

    @Test fun n1_noCrash() {
        val befores = listOf("", "\n", "x\n3. Third", "x\n3. Third\n", VoiceCommands.BULLET + "Milk", "Hi. ", "1. ")
        forAll("N1", { r -> List(r.nextInt(12)) { junk[r.nextInt(junk.size)] } + befores[r.nextInt(befores.size)] + r.nextInt(16).toString() },
            { it.toString() }) { h ->
            val bits = h.last().toInt(); val before = h[h.size - 2]; val text = h.dropLast(2).joinToString(" ")
            try {
                val g = VoiceCommands.Groups(bits and 1 != 0, bits and 2 != 0, bits and 4 != 0)
                VoiceCommands.apply(Fillers.clean(text, bits and 8 != 0), before, g); Fillers.count(text); null
            } catch (e: Throwable) { "[$text] before [$before]: ${e::class.simpleName}: ${e.message}" }
        }
    }

    // ---- Constructed histories: the edge cases Shri decided, every run.

    @Test fun constructed() {
        assertNull(checkFillers(listOf(W("I", " "), W("went", " "), W("to", " "), W("the", " "), W("ER", ".")), false))
        assertNull(checkFillers(listOf(W("Use", " "), W("a", " "), W("35", " "), W("mm", " "), W("lens", ".")), false))
        assertNull(checkFillers(listOf(W("To", " "), W("err", " "), W("is", " "), W("human", ".")), false))
        assertNull(checkFillers(listOf(W("A", " "), W("5", " "), W("Ah", " "), W("battery", ".")), true))
        assertNull(checkStarts(listOf(P("we", false, " "), P("met", false, ". "), P("home", false, ". "), P("scratch that", true, ", "), P("we", false, " "), P("left", false, "."))))
        assertNull(checkLiteral(listOf(Lit(listOf("say"), "comma", listOf("please"), false, VoiceCommands.Groups(punctuation = false)))))
        assertNull(checkList(listOf(L(false, 3, true, 0, "fourth"))))
    }

    // ---- Calibration: a planted wrong answer must be rejected, or the checks prove nothing.

    @Test fun calibration() {
        assertNotNull(badStart("We met. we left."))
        assertNull(badStart("we met. We left."))
        assertEquals(listOf("the", "er"), expectedWords(listOf(W("the", " "), W("ER", ".")), false))
        assertEquals(listOf("the"), expectedWords(listOf(W("the", " "), W("um", ".")), false))
    }
}
