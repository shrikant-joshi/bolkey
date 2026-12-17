package me.itishri.bolkey

import me.itishri.bolkey.UserWords.Entry
import me.itishri.bolkey.UserWords.Sort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UserWordsTest {
    private val dict = mapOf("the" to 250, "fed" to 200, "be" to 240, "pine" to 90, "kept" to 180)
    private fun junk(w: String, n: Int) = UserWords.junkReason(w, n) { dict[it] }

    @Test fun junkReasons() {
        assertEquals("Now in the dictionary", junk("the", 9))
        assertEquals("Looks like a typo of “the”", junk("teh", 1))
        assertEquals("Looks like “be fed” with a missed space", junk("befed", 2))
        assertEquals("Used once", junk("zorbix", 1))
        // A rare dictionary word nearby is not enough: "Pune" is a city, not a typo of "pine".
        assertNull(junk("pune", 2))
        // Typed many times on purpose: not junk even if it looks like a typo.
        assertNull(junk("teh", 5))
    }

    private val all = listOf(
        Entry("ravi", 12, lastDay = 100),
        Entry("teh", 1, lastDay = 90, junk = "Looks like a typo"),
        Entry("Está", 3, lastDay = 0),
        Entry("pune", 3, lastDay = 120),
    )

    @Test fun filterAndSort() {
        assertEquals(listOf("ravi", "Está", "pune", "teh"), UserWords.view(all, "", false, Sort.MOST).map { it.word })
        assertEquals(listOf("teh", "Está", "pune", "ravi"), UserWords.view(all, "", false, Sort.LEAST).map { it.word })
        assertEquals(listOf("pune", "ravi", "teh", "Está"), UserWords.view(all, "", false, Sort.RECENT).map { it.word })
        assertEquals(listOf("Está", "teh", "ravi", "pune"), UserWords.view(all, "", false, Sort.STALE).map { it.word })
        assertEquals(listOf("teh"), UserWords.view(all, "", true, Sort.MOST).map { it.word })
        assertEquals(listOf("Está"), UserWords.view(all, " ESTA ", false, Sort.AZ).map { it.word })
    }

    @Test fun byCount() {
        assertEquals(setOf("teh"), UserWords.byCount(all, 1, orFewer = true))
        assertEquals(setOf("teh", "Está", "pune"), UserWords.byCount(all, 3, orFewer = true))
        assertEquals(setOf("ravi"), UserWords.byCount(all, 10, orFewer = false))
    }

    @Test fun summary() {
        assertEquals("Used once · last today · Looks like a typo", UserWords.summary(all[1], 90))
        assertEquals("Used 12 times · last 5 days ago", UserWords.summary(all[0], 105))
        assertEquals("Used 3 times", UserWords.summary(all[2], 105))
    }
}
