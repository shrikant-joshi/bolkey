package me.itishri.bolkey

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class NoteTest {
    private val at = ZonedDateTime.of(2026, 12, 3, 20, 14, 5, 123, ZoneOffset.ofHoursMinutes(5, 30))

    @Test fun nameUsesFirstFiveWords() =
        assertEquals("2026-12-03 2014 Call Ravi about the episode", NoteFormat.baseName(at, "Call Ravi about the episode edit before Friday."))

    @Test fun nameDropsBadCharacters() =
        assertEquals("2026-12-03 2014 Buy milk eggs", NoteFormat.baseName(at, "Buy: milk / eggs?"))

    @Test fun emptyTextGetsVoiceNote() =
        assertEquals("2026-12-03 2014 Voice note", NoteFormat.baseName(at, "  "))

    @Test fun markdownWithAudio() {
        val md = NoteFormat.markdown(at, "Hello there.", "Fluid Speech Pro", 42, "x.m4a")
        assertEquals("""---
created: 2026-12-03T20:14:05+05:30
source: bolkey
model: Fluid Speech Pro
duration: 42s
tags: [voice-note]
audio: "[[x.m4a]]"
---

Hello there.

![[x.m4a]]
""", md)
    }

    @Test fun markdownWithoutAudioHasNoLink() =
        assertTrue(!NoteFormat.markdown(at, "Hi", null, 1, null).contains("[["))

    @Test fun joinPieces() =
        assertEquals("First bit. Second bit,\nthird", NoteFormat.join(listOf("first bit.", "", "Second bit", ",", "\nthird")))

    @Test fun downsamplerKeepsSpeechAndDropsHighTones() {
        fun tone(f: Double) = FloatArray(48_000) { sin(2 * PI * f * it / 48_000).toFloat() * 0.5f }
        fun peak(x: FloatArray) = x.drop(200).maxOf { abs(it) }
        // Fed in uneven blocks, like the mic does.
        fun run(input: FloatArray): FloatArray {
            val d = Downsampler(3); val out = ArrayList<Float>()
            var i = 0; var step = 4801
            while (i < input.size) { val n = minOf(step, input.size - i); out += d.process(input.copyOfRange(i, i + n)).toList(); i += n; step = 1601 + (step % 977) }
            return out.toFloatArray()
        }
        val low = run(tone(1000.0)); val high = run(tone(12_000.0))
        assertTrue("about a third of the samples: ${low.size}", abs(low.size - 16_000) <= 2)
        assertTrue("1 kHz kept: ${peak(low)}", peak(low) > 0.45f)
        assertTrue("12 kHz removed: ${peak(high)}", peak(high) < 0.05f)
    }

    @Test fun unsavedDraftComesBack() {
        val dir = java.nio.file.Files.createTempDirectory("notes").toFile()
        val d = NoteSession.Draft(dir, "note-1", at, audio = false).apply { text = "Buy milk"; model = "Fluid"; seconds = 3.5f }
        d.store()
        val back = NoteSession.Draft.newest(dir, except = null)!!
        assertEquals("Buy milk", back.text); assertEquals("Fluid", back.model); assertEquals(3.5f, back.seconds)
        assertEquals(at, back.at); assertEquals(false, back.audio)
        assertEquals(null, NoteSession.Draft.newest(dir, except = "note-1"))
        back.delete()
        assertEquals(null, NoteSession.Draft.newest(dir, except = null))
    }
}
