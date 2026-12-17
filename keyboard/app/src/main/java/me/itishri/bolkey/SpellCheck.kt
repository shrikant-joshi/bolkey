package me.itishri.bolkey

import android.service.textservice.SpellCheckerService
import android.view.textservice.SentenceSuggestionsInfo
import android.view.textservice.SuggestionsInfo
import android.view.textservice.TextInfo

/**
 * Bolkey as Android's spell checker: apps draw a red underline under words Bolkey does not know,
 * and show Bolkey's closest words when the user taps one. Same word list and learned words as the
 * keyboard; it only reads them. Works once the user picks Bolkey as the spell checker in Android
 * settings (Android allows one spell checker at a time).
 */
class SpellCheck : SpellCheckerService() {
    /** One word list for every session; loaded once, off the caller's thread. */
    private val words by lazy { Suggest(this).also { it.load() } }

    override fun createSession(): Session = Checker()

    override fun onDestroy() { runCatching { words.close() }; super.onDestroy() }

    private inner class Checker : Session() {
        override fun onCreate() {
            // Use the language pack in use on the keyboard too, so Spanish words in Spanish are fine.
            val lang = LangPacks.languages(this@SpellCheck).firstOrNull { it.id == Prefs(this@SpellCheck).language }
            words.setExtra(lang?.takeIf { it.kind == "latin" && it.id != "en" }?.id)
            words.setSpelling(Prefs(this@SpellCheck).spelling)
        }

        override fun onGetSuggestions(textInfo: TextInfo, suggestionsLimit: Int): SuggestionsInfo =
            check(textInfo.text.orEmpty(), suggestionsLimit, textInfo.cookie, textInfo.sequence)

        override fun onGetSentenceSuggestionsMultiple(textInfos: Array<out TextInfo>, suggestionsLimit: Int): Array<SentenceSuggestionsInfo> {
            waitReady()
            words.sync()
            return textInfos.map { ti ->
                val text = ti.text.orEmpty()
                val infos = ArrayList<SuggestionsInfo>(); val offs = ArrayList<Int>(); val lens = ArrayList<Int>()
                for ((start, end) in SpellRules.words(text)) {
                    infos += check(text.substring(start, end), suggestionsLimit, ti.cookie, ti.sequence)
                    offs += start; lens += end - start
                }
                SentenceSuggestionsInfo(infos.toTypedArray(), offs.toIntArray(), lens.toIntArray())
            }.toTypedArray()
        }

        private fun check(raw: String, limit: Int, cookie: Int, seq: Int): SuggestionsInfo {
            waitReady()
            val word = raw.replace('\u2019', '\'')
            // Not sure (still loading, a number, a name in capitals): say nothing, so no underline.
            if (!words.ready || !SpellRules.checkable(word)) return SuggestionsInfo(0, emptyArray(), cookie, seq)
            if (words.isWord(word)) return SuggestionsInfo(SuggestionsInfo.RESULT_ATTR_IN_THE_DICTIONARY, emptyArray(), cookie, seq)
            val near = runCatching { words.closest(word, limit.coerceIn(1, 5)) }.getOrDefault(emptyList())
            val attrs = SuggestionsInfo.RESULT_ATTR_LOOKS_LIKE_TYPO or
                (if (near.isNotEmpty()) SuggestionsInfo.RESULT_ATTR_HAS_RECOMMENDED_SUGGESTIONS else 0)
            return SuggestionsInfo(attrs, near.toTypedArray(), cookie, seq)
        }

        /** The first check after start waits up to 3 s for the word list (this runs on a binder thread). */
        private fun waitReady() {
            if (words.ready) return
            val until = System.currentTimeMillis() + 3000
            while (!words.ready && System.currentTimeMillis() < until) Thread.sleep(50)
        }
    }
}

/** Is this app Android's chosen spell checker? Null when Android cannot say (before Android 12). */
fun bolkeySpellCheckerOn(ctx: android.content.Context): Boolean? {
    if (android.os.Build.VERSION.SDK_INT < 31) return null
    return runCatching {
        val tsm = ctx.getSystemService(android.view.textservice.TextServicesManager::class.java) ?: return null
        tsm.isSpellCheckerEnabled && tsm.currentSpellCheckerInfo?.packageName == ctx.packageName
    }.getOrNull()
}

/** Open Android's spell checker screen; if this phone hides it, the keyboard settings next to it. */
fun openSpellCheckerSettings(ctx: android.content.Context) {
    val direct = android.content.Intent().setClassName("com.android.settings", "com.android.settings.Settings\$SpellCheckersSettingsActivity")
    val tries = listOf(direct, android.content.Intent(android.provider.Settings.ACTION_INPUT_METHOD_SETTINGS))
    for (i in tries) if (runCatching { ctx.startActivity(i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
}

/** Which bits of text the spell checker looks at. Pure, unit tested. */
object SpellRules {
    /** Word spans (start, end) in [text]: letters and inner apostrophes. */
    fun words(text: String): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>()
        var i = 0
        while (i < text.length) {
            if (!text[i].isLetter()) { i++; continue }
            val s = i
            while (i < text.length && (text[i].isLetter() || (text[i] == '\'' || text[i] == '’') && i + 1 < text.length && text[i + 1].isLetter())) i++
            // Skip a word glued to digits, @, / or a dot and letter (links, emails, file names, v2).
            val prev = text.getOrNull(s - 1); val next = text.getOrNull(i)
            val glued = { c: Char? -> c != null && (c.isDigit() || c in "@/_#\\" ) }
            val dotted = next == '.' && text.getOrNull(i + 1)?.isLetterOrDigit() == true || prev == '.' && text.getOrNull(s - 2)?.isLetterOrDigit() == true
            if (!glued(prev) && !glued(next) && !dotted) out += s to i
        }
        return out
    }

    /** Worth checking: Latin letters, 2+ long, not an acronym or a word with capitals inside (iPhone). */
    fun checkable(word: String): Boolean {
        if (word.length < 2) return false
        if (word.drop(1).any { it.isUpperCase() }) return false
        val k = Suggest.fold(word.replace('’', '\''))
        return k.all { it in 'a'..'z' || it == '\'' }
    }
}
