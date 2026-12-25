package me.itishri.bolkey

import org.junit.Assert.assertEquals
import org.junit.Test

class MyNamesTest {
    private val names = mapOf("Shrikant" to emptyList(), "Kolhapur" to emptyList(), "Koregaon Park" to emptyList(), "Tejaswini" to emptyList(),
        "Bolkey" to listOf("bulky", "bowl key"), "Gauri" to emptyList(), "Jui" to emptyList())
    private val dict = ("i use a bulky bag for all my notes is here gary and katie are coming too we go to on friday the park near " +
        "she can't come today she's call in core gone juicy fruit bowl key").split(' ').toSet()
    private fun fix(s: String) = MyNames.fix(s, names) { it in dict }

    @Test fun fixesSoundAlikes() {
        assertEquals("We go to Kolhapur on Friday.", fix("We go to Kolharpur on Friday."))
        assertEquals("Shrikant is here.", fix("Srikant is here."))
        assertEquals("near Koregaon Park.", fix("near Korigov Park."))
        assertEquals("Call Tejaswini today.", fix("Call Teja Swani today."))
    }

    @Test fun heardAsIsExact() {
        assertEquals("I use Bolkey for all my notes.", fix("I use bulky for all my notes."))
        assertEquals("I use Bolkey, today.", fix("I use Bowl key, today."))
    }

    @Test fun ordinaryWordsStay() {
        for (s in listOf("Gary and Katie are coming too.", "She can't come today.", "Juicy fruit.", "", "  ", "123, 45!")) assertEquals(s, fix(s))
        assertEquals("a bulky bag", MyNames.fix("a bulky bag", mapOf("Bolkey" to emptyList())) { it in dict })
    }

    @Test fun keepsPossessivePunctuationAndLines() {
        assertEquals("Shrikant's bag, today.", fix("Srikant's bag, today."))
        // A match never runs over a sentence end or a new line.
        assertEquals("Call Teja. Swani is here", fix("Call Teja. Swani is here"))
        assertEquals("Teja\nSwani", fix("Teja\nSwani"))
    }

    @Test fun rightSpellingStaysAndRunningTwiceChangesNothing() {
        assertEquals("Kolhapur and Shrikant", fix("kolhapur and shrikant"))
        assertEquals("CALL SHRIKANT", fix("CALL SHRIKANT"))   // spoken "all caps"
        val once = fix("Srikant and Teja Swani go to Kolharpur, bulky bag"); assertEquals(once, fix(once))
    }

    @Test fun nonLatinNames() {
        val n = mapOf("श्रीकांत" to listOf("Srikant"))
        assertEquals("श्रीकांत is here", MyNames.fix("Srikant is here", n) { false })
        assertEquals("क्या is here", MyNames.fix("क्या is here", n) { false })
    }

    @Test fun jsonRoundTrip() {
        assertEquals(names, MyNames.fromJson(MyNames.toJson(names)))
        assertEquals(emptyMap<String, List<String>>(), MyNames.fromJson("junk"))
        assertEquals(emptyMap<String, List<String>>(), MyNames.fromJson(null))
    }

    @Test fun backupAddKeepsBothLists() {
        val phone = Backup.Data(settings = mapOf(MyNames.KEY to MyNames.toJson(mapOf("Anagha" to listOf("on a car")))))
        val file = Backup.Data(settings = mapOf(MyNames.KEY to MyNames.toJson(mapOf("Anagha" to emptyList(), "Gauri" to emptyList()))))
        val out = Backup.combine(phone, file, replace = false)
        assertEquals(mapOf("Anagha" to listOf("on a car"), "Gauri" to emptyList()), MyNames.fromJson(out.settings[MyNames.KEY] as String))
        assertEquals(out, Backup.combine(out, file, replace = false))
    }
}
