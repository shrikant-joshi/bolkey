package me.itishri.bolkey

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SentenceEndsTest {
    @Test fun fullStopAndCapital() {
        assertEquals("Kal main office nahi aaunga.", SentenceEnds.apply("kal main office nahi aaunga"))
        assertEquals("Bhai report bhej di hai.", SentenceEnds.apply("bhai report bhej di hai "))
    }

    @Test fun questions() {
        assertEquals("Kya tum aaj free ho?", SentenceEnds.apply("kya tum aaj free ho"))
        assertEquals("Tum aa rahe ho kya?", SentenceEnds.apply("tum aa rahe ho kya"))
        assertEquals("What about you?", SentenceEnds.apply("what about you"))
        assertEquals("Kaise ho?", SentenceEnds.apply("kaise ho"))
    }

    @Test fun keepsMarksTheUserSaid() {
        assertEquals("Theek hai,", SentenceEnds.apply("theek hai,"))
        assertEquals("Haan na?", SentenceEnds.apply("haan na?"))
        assertEquals("Ok\n", SentenceEnds.apply("ok\n"))
        assertEquals("", SentenceEnds.apply(""))
        assertEquals(", phir milte hain.", SentenceEnds.apply(", phir milte hain"))
    }

    @Test fun onlyTheHinglishModelAsks() {
        val specs = EngineSpec.parse(File("src/main/assets/catalog.json").readText())
        assertEquals(listOf("whisper-base-hinglish"), specs.filter { it.addEnds }.map { it.id })
        assertTrue(EngineSpec.parse("""{"engines":[${specs.first { it.addEnds }.toJson()}]}""").single().addEnds)
    }
}
