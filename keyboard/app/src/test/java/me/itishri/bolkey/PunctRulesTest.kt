package me.itishri.bolkey

import me.itishri.bolkey.PunctRules.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PunctRulesTest {
    private fun d(before: String, key: String, moved: Boolean = false) = PunctRules.decide(before, key, moved)

    @Test fun spaceBeforeMarkMovesAfterIt() {
        for (m in listOf(",", ".", "!", "?", ";", ":")) assertEquals(m, Action.SWAP, d("hello ", m))
        assertEquals(Action.SWAP, d("it costs 5 ", ","))
        assertEquals(Action.SWAP, d("(see this) ", ","))
        assertEquals(Action.SWAP, d("pizza \uD83C\uDF55 ", ","))
    }

    @Test fun leavesOtherCasesAlone() {
        assertEquals(Action.NONE, d("hello", ","))          // no space before: plain comma
        assertEquals(Action.NONE, d("", ","))
        assertEquals(Action.NONE, d(" ", ","))               // nothing before the space
        assertEquals(Action.NONE, d("a - ", ","))            // after a dash: leave it
        assertEquals(Action.NONE, d("hello ", "a"))
        assertEquals(Action.NONE, d("hello ", " "))          // a plain second space
        assertEquals(Action.NONE, d("hello ", "("))
    }

    @Test fun afterAMovedSpace() {
        assertEquals(Action.SKIP_SPACE, d("hello, ", " ", moved = true))
        assertEquals(Action.SWAP, d("wait? ", "!", moved = true))     // "wait?! "
        assertEquals(Action.SWAP, d("so. ", ".", moved = true))       // "so.. " then "so... "
        assertEquals(Action.SMILEY, d("hi: ", ")", moved = true))     // "hi :)"
        assertEquals(Action.SMILEY, d("ok; ", ")", moved = true))
        assertEquals(Action.NONE, d("note: ", "D", moved = true))     // a word follows: keep "note: D"
        assertEquals(Action.NONE, d("hello, ", "w", moved = true))
    }

    @Test fun britishListIsWellFormed() {
        val f = listOf(java.io.File("src/main/assets/dict_en_gb.txt"), java.io.File("keyboard/app/src/main/assets/dict_en_gb.txt")).first { it.isFile }
        val rows = f.readLines().map { it.split('\t') }
        assertTrue(rows.size > 5000)
        assertTrue(rows.all { it.size in 2..3 && it[1].toIntOrNull() != null })
        val us = rows.filter { it.size == 3 }.associate { it[0] to it[2] }
        assertEquals("color", us["colour"])
        assertEquals("center", us["centre"])
        assertEquals("organize", us["organise"])
    }
}
