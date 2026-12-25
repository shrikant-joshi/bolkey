package me.itishri.bolkey

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupTest {
    private val full = Backup.Data(
        words = mapOf("pune" to 5, "bolkey" to 3),
        fixes = mapOf("teh" to "the"),
        snippets = mapOf("@@" to "me@example.com", "⁣abc" to "Line one\nLine two"),
        pinned = listOf("pinned one", "pinned \"two\""),
        tapMap = "a:1,2;b:-3,0",
        fixKept = 4.5f, fixUndone = 0.25f,
        used = mapOf("the" to 40, "to" to 12),
        settings = mapOf("theme" to "dark", "height" to 1.15f, "vibration" to 2, "autoCap" to false,
            "someLong" to 123456789012L, "tags" to setOf("x", "y"), "app:com.whatsapp" to "fluid-speech-pro"),
    )

    @Test fun roundTrip() {
        val json = Backup.toJson(full, "0.5.3", "2026-12-01T12:00:00+05:30")
        assertTrue(json.contains("1.15") && !json.contains("1.149"))
        assertEquals(full, Backup.fromJson(json))
    }

    @Test fun phoneOnlyKeysAreIgnored() {
        val json = Backup.toJson(full.copy(settings = full.settings + ("clips" to "[\"secret\"]") + ("clipTimes" to "{\"secret\":1}") + ("onboarded" to true)), "0.5.3", "now")
        val back = Backup.fromJson(json)
        assertTrue("clips" !in back.settings && "clipTimes" !in back.settings && "onboarded" !in back.settings)
    }

    @Test fun rejectsOtherFiles() {
        assertThrows(IllegalArgumentException::class.java) { Backup.fromJson("{\"hello\": 1}") }
        assertThrows(IllegalArgumentException::class.java) { Backup.fromJson("not json") }
        assertThrows(IllegalArgumentException::class.java) { Backup.fromJson("{\"app\":\"bolkey\",\"format\":99}") }
    }

    @Test fun addKeepsPhoneAndAddsNew() {
        val phone = Backup.Data(words = mapOf("pune" to 9, "hello" to 2), snippets = mapOf("@@" to "new@example.com"),
            pinned = listOf("mine"), settings = mapOf("theme" to "light"))
        val out = Backup.combine(phone, full, replace = false)
        assertEquals(mapOf("pune" to 9, "hello" to 2, "bolkey" to 3), out.words)
        assertEquals("new@example.com", out.snippets["@@"])
        assertEquals("Line one\nLine two", out.snippets["⁣abc"])
        assertEquals(listOf("mine", "pinned one", "pinned \"two\""), out.pinned)
        assertEquals("light", out.settings["theme"])
        assertEquals(1.15f, out.settings["height"])
        assertEquals(full.tapMap, out.tapMap)
        assertEquals(4.5f, out.fixKept)
        // Adding the same file twice changes nothing.
        assertEquals(out, Backup.combine(out, full, replace = false))
    }

    @Test fun replaceIsExactlyTheFile() {
        val phone = Backup.Data(words = mapOf("hello" to 2), settings = mapOf("theme" to "light"))
        assertEquals(full, Backup.combine(phone, full, replace = true))
    }

    @Test fun summary() {
        assertEquals("2 learned words, 1 typing fix, 2 snippets, 2 pinned clips, tap calibration, 7 settings", full.summary())
    }
}
