package me.itishri.bolkey

/**
 * Where the space goes around punctuation, as a pure rule (tested on its own). The keyboard does
 * the edit; this only decides it.
 */
object PunctRules {
    enum class Action {
        /** Type the key as it is. */
        NONE,
        /** A space typed right after a moved space: it is already there, type nothing. */
        SKIP_SPACE,
        /** "word :" then ")" was a smiley: make it "word :)". */
        SMILEY,
        /** "word ," becomes "word, ": the space before the mark was a slip. */
        SWAP,
    }

    /** Punctuation that takes a space after it, not before. */
    const val SPACE_AFTER = ",.!?;:"
    /** A space-then-mark after these is a slip too: "(see this) ," and "pizza 🍕 ,". */
    private const val CLOSERS = ")]}\"'\u201D\u2019"
    /** ":" or ";" followed by a symbol is a smiley, not punctuation. */
    private const val SMILEY_EYES = ":;"

    /**
     * [before] is the text before the cursor, [text] the key typed, [moved] true when the last key
     * was a mark whose space this rule moved after it.
     */
    fun decide(before: String, text: String, moved: Boolean): Action {
        if (!before.endsWith(" ")) return Action.NONE
        val prev = before.dropLast(1)
        if (moved && text == " ") return Action.SKIP_SPACE
        val c = text.singleOrNull() ?: return Action.NONE
        val p = prev.lastOrNull() ?: return Action.NONE
        if (moved && p in SMILEY_EYES && !c.isLetterOrDigit() && !c.isWhitespace() && c !in SPACE_AFTER) return Action.SMILEY
        if (c !in SPACE_AFTER) return Action.NONE
        // Marks typed one after another stay together: "word?! ", "word... ".
        val joins = if (moved) p in SPACE_AFTER else p.isLetterOrDigit() || p in CLOSERS || p.isSurrogate()
        return if (joins) Action.SWAP else Action.NONE
    }
}
