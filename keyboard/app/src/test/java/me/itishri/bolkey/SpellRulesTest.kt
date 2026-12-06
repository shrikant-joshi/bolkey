package me.itishri.bolkey

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpellRulesTest {
    private fun spans(t: String) = SpellRules.words(t).map { (s, e) -> t.substring(s, e) }

    @Test fun splitsWords() {
        assertEquals(listOf("I", "dont", "know", "what", "teh", "plan", "is"), spans("I dont know, what teh plan is?"))
        assertEquals(listOf("don't", "it’s"), spans("don't it’s"))
        assertEquals(listOf("quoted"), spans("'quoted'"))
    }

    @Test fun skipsLinksEmailsAndCode() {
        assertEquals(listOf("see"), spans("see example.com"))
        assertEquals(listOf("mail"), spans("mail me@site.org"))
        assertEquals(listOf("try"), spans("try v2 and/or"))
        assertEquals(emptyList<String>(), spans("#tag"))
    }

    @Test fun whatIsChecked() {
        assertTrue(SpellRules.checkable("teh"))
        assertTrue(SpellRules.checkable("Teh"))
        assertTrue(SpellRules.checkable("don’t"))
        assertFalse(SpellRules.checkable("a"))
        assertFalse(SpellRules.checkable("NASA"))
        assertFalse(SpellRules.checkable("iPhone"))
        assertFalse(SpellRules.checkable("नमस्ते"))
    }
}
