package me.itishri.bolkey

/**
 * Where the symbols sit, so that people coming from another keyboard find them by habit. Letters
 * are QWERTY in every layout and never move, so a tap calibration (see [TapMap]) stays valid.
 * Only positions are matched: no artwork, logos or colours of the other keyboards.
 *
 * Rows are strings, one character per key; [LOCAL] stands for the phone's own currency sign.
 */
class KeyLayout(
    val id: String,
    val name: String,
    /** One line for Settings: what is different. */
    val about: String,
    /** Full-width rows of the first and second symbols page, without the number row setting. */
    private val page1: List<String>,
    private val page2: List<String>,
    /** The row between the page key and Backspace. */
    val mid1: String,
    val mid2: String,
    /** The same pages with the number row on, so all pages have as many rows as the letters. */
    private val tall1: List<String>,
    private val tall2: List<String>,
    /** Labels of the page keys: on page 1 to go to page 2, and back. */
    val more: String = "=\\<",
    val back: String = "?123",
    /** Symbol on each letter key (hold it). [topSymbols] is used when the digits have their own row. */
    val letterSymbols: Map<Char, String> = GBOARD_LETTERS,
    val topSymbols: String? = null,
    /** What the comma and full stop keys become on the second symbols page. */
    val comma2: String = ",",
    val dot2: String = ".",
    /** Hold the full stop for these. */
    val dotHold: List<String>? = null,
    /** Hold the comma to dictate. */
    val commaMic: Boolean = false,
    /** An emoji key next to the symbols key, on the letters page. */
    val emojiKey: Boolean = false,
    /** A number pad key on the symbols pages. Holding the symbols key opens the pad in every layout. */
    val padKey: Boolean = true,
    /** More choices on symbol keys (hold). */
    val holds: Map<Char, List<String>> = HOLDS,
) {
    fun rows(page: Int, numberRow: Boolean) = when {
        page == 1 -> if (numberRow) tall1 else page1
        else -> if (numberRow) tall2 else page2
    }
    fun mid(page: Int) = if (page == 1) mid1 else mid2

    companion object {
        const val LOCAL = '\u0000'
        private const val DIGITS = "1234567890"
        private val GBOARD_LETTERS = letters("@#$" + "_&-+()", "*\"':;!?")
        private val HOLDS = mapOf('-' to listOf("–", "—"), '/' to listOf("\\"), '(' to listOf("[", "{", "<"), ')' to listOf("]", "}", ">"))

        private fun letters(home: String, bottom: String) =
            ("asdfghjkl".zip(home) + "zxcvbnm".zip(bottom)).associate { it.first to it.second.toString() }

        /** Bolkey's own: what the app always had. */
        val BOLKEY = KeyLayout("bolkey", "Bolkey", "Bolkey's own places, with % on the first symbols page",
            page1 = listOf(DIGITS, "@#${LOCAL}_&-+()/"), mid1 = "*\"':;!?%",
            page2 = listOf("~`|•√π÷×¶∆", "^°={}[]<>\\"), mid2 = "…–—«»¿¡",
            tall1 = listOf("~`|•√π÷×¶∆", DIGITS, "@#${LOCAL}_&-+()/"),
            tall2 = listOf("©®™✓¢€£¥$§", "~`|•√π÷×¶∆", "^°={}[]<>\\"))

        val GBOARD = run {
            val top = "~`|•√π÷×¶∆"; val main = "@#${LOCAL}_&-+()/"; val money = "£¢€¥^°={}\\"
            KeyLayout("gboard", "Gboard", "% moves to the second symbols page, so ? and ! are where Gboard has them",
                page1 = listOf(DIGITS, main), mid1 = "*\"':;!?",
                page2 = listOf(top, money), mid2 = "%©®™✓[]",
                tall1 = listOf(DIGITS, top, main), tall2 = listOf(DIGITS, top, money),
                topSymbols = "%\\|=[]<>{}", comma2 = "<", dot2 = ">",
                holds = HOLDS + ('¶' to listOf("§")))
        }

        val SWIFTKEY = run {
            val main = "@#${LOCAL}&_-()=%"; val a = "£€¥¢©®™~¿"; val b = "\t[]{}<>^¡"
            KeyLayout("swiftkey", "SwiftKey", "Emoji key by the space bar. Hold the comma to talk, the full stop for ! and ?",
                page1 = listOf(DIGITS, main), mid1 = "\"*':/!?+",
                page2 = listOf(a, b), mid2 = "`÷\\|¦¬",
                tall1 = listOf(DIGITS, "•√π×§¶∆°…–", main), tall2 = listOf(DIGITS, a, b),
                more = "{&=", back = "123",
                letterSymbols = letters("@#&*-+=()", "_$\"':;/"), topSymbols = "%^~|[]<>{}",
                dotHold = listOf("!", ",", "?"), commaMic = true, emojiKey = true, padKey = false,
                holds = HOLDS + (':' to listOf(";")))
        }

        /** Samsung's first page has five rows. Its second page could not be checked against a phone yet. */
        val SAMSUNG = run {
            val one = listOf(DIGITS, "+×÷=/_<>[]", "!@#${LOCAL}%^&*()"); val two = listOf(DIGITS, "`~\\|{}€£¥$", "°•○●□■♤♡◇♧")
            KeyLayout("samsung", "Samsung Keyboard", "Maths signs in their own row, ! @ # under them",
                page1 = one, mid1 = "-'\":;,?", page2 = two, mid2 = "☆▪¤《》¡¿",
                tall1 = one, tall2 = two, more = "1/2", back = "2/2")
        }

        val IPHONE = run {
            val main = "-/:;()${LOCAL}&@\""; val a = "[]{}#%^*+="; val b = "_\\|~<>€£¥•"
            KeyLayout("iphone", "iPhone", "Full stop, comma, ? and ! in big keys. Bolkey keeps its comma and full stop by the space bar",
                page1 = listOf(DIGITS, main), mid1 = ".,?!'", page2 = listOf(a, b), mid2 = ".,?!'",
                tall1 = listOf(DIGITS, a, main), tall2 = listOf(DIGITS, a, b),
                more = "#+=", back = "123", padKey = false,
                holds = HOLDS + ('\'' to listOf("`")))
        }

        val ALL = listOf(BOLKEY, GBOARD, SWIFTKEY, SAMSUNG, IPHONE)
        /** An unknown id (from a backup of a newer version) gives Bolkey's own layout. */
        fun byId(id: String) = ALL.firstOrNull { it.id == id } ?: BOLKEY
    }
}
