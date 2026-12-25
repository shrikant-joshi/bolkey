package me.itishri.bolkey

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The ready-made list of Indian names (assets/names_in.txt). */
class NamesListTest {
    private fun rows(f: String) = File("src/main/assets/$f").readLines().map { it.split('\t') }
    private val names = rows(Suggest.NAMES_FILE).associate { Suggest.fold(it[0]) to it }

    @Test fun commonNamesAreIn() {
        for (n in listOf("Vivek", "Smita", "Sunil", "Shinde", "Kolhapur", "Hinjewadi", "Mrunal")) assertEquals(n, names[n.lowercase()]?.get(0))
    }

    /** An unused name must never be an autocorrect target: the cheapest typo costs 8. */
    @Test fun scoresStayUnderAutocorrect() {
        assertTrue(names.values.all { it[1].toInt() - 8 < Suggest.MIN_FIX })
    }

    /** English words keep their own case and rank. */
    @Test fun noEnglishWords() {
        val en = (rows("dict_en.txt") + rows(Suggest.GB_FILE)).map { Suggest.fold(it[0]) }.toSet()
        assertEquals(emptyList<String>(), names.keys.filter { it in en })
    }
}
