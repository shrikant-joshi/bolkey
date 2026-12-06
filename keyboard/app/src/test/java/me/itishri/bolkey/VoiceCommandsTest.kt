package me.itishri.bolkey

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCommandsTest {
    private fun run(s: String, before: String = "", on: VoiceCommands.Groups = VoiceCommands.Groups()) =
        VoiceCommands.apply(s, before, on).text

    @Test fun punctuation() {
        assertEquals("Hello, how are you?", run("Hello comma how are you question mark"))
        assertEquals("Wait! Stop.", run("Wait exclamation mark Stop full stop"))
        assertEquals("Note: buy milk; eggs", run("Note colon buy milk semicolon eggs"))
    }

    @Test fun periodIsAPlainWord() {
        assertEquals("The trial period ends Monday.", run("The trial period ends Monday full stop"))
        assertEquals("Period.", run("Period."))
    }

    @Test fun modelPunctuationAroundCommandsGoes() {
        assertEquals("Hello, how are you?", run("Hello. Comma, how are you, question mark."))
        assertEquals("Hello, how are you?", run("Hello, comma. How are you? Question mark."))
    }

    @Test fun quotesBracketsDashes() {
        assertEquals("He said \"hi\" (twice)", run("He said open quote hi close quote open bracket twice close bracket"))
        assertEquals("Pune - India", run("Pune dash India"))
        assertEquals("well-known", run("well hyphen known"))
    }

    @Test fun lines() {
        assertEquals("Hi\nThere", run("Hi new line there"))
        assertEquals("Hi\nThere.", run("Hi. New paragraph. There."))
    }

    @Test fun bullets() {
        assertEquals("Shopping:\n• Milk\n• Eggs", run("Shopping colon bullet point milk bullet point eggs"))
        assertEquals("• Milk\n• Eggs.", run("Bullet milk. Bullet eggs."))
        assertEquals("A bullet hit the wall", run("A bullet hit the wall"))
    }

    @Test fun numbered() {
        assertEquals("To do\n1. Call\n2. Email\nDone", run("To do numbered list call next item email end list done"))
        assertEquals("\n4. Fourth", run("next item fourth", before = "x\n3. Third"))
        assertEquals("Next item please", run("Next item please"))
    }

    @Test fun caps() {
        assertEquals("I like NASA a lot", run("I like all caps nasa a lot"))
        assertEquals("The Lord Of The Rings is long", run("The caps on lord of the rings caps off is long"))
        assertEquals("SHOUT now", run("all caps on shout all caps off now"))
    }

    @Test fun literal() {
        assertEquals("Say comma please", run("Say literal comma please"))
        assertEquals("type new line here", run("type literal new line here"))
        assertEquals("the literal meaning", run("the literal meaning"))
    }

    @Test fun scratch() {
        assertEquals("Hi there.", run("Hi there. I went home. Scratch that."))
        assertEquals("good", run("Bad scratch that good"))
        val r = VoiceCommands.apply("Scratch that.", "", VoiceCommands.Groups())
        assertTrue(r.undoLast); assertEquals("", r.text)
        assertTrue(VoiceCommands.apply("Undo.", "", VoiceCommands.Groups()).undoLast)
        assertTrue(VoiceCommands.apply("Delete that", "", VoiceCommands.Groups()).undoLast)
        assertEquals("Please delete that file", run("Please delete that file"))
    }

    @Test fun groupsOff() {
        val noPunct = VoiceCommands.Groups(punctuation = false)
        assertEquals("Hello comma world\nNext", run("Hello comma world new line next", on = noPunct))
        val off = VoiceCommands.Groups(false, false, false)
        assertEquals("Literal comma new line", run("Literal comma new line", on = off))
        assertTrue(!VoiceCommands.apply("undo", "", off).undoLast)
    }

    @Test fun symbols() {
        assertEquals("Tom & Jerry 🙂", run("Tom ampersand Jerry smiley face"))
    }
}
