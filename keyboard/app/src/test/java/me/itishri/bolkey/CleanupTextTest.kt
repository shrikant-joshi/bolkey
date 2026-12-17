package me.itishri.bolkey

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.json.JSONObject
import org.junit.Test
import java.io.File

class CleanupTextTest {
    @Test fun hidesThinking() {
        assertEquals("Buy milk.", CleanupText.finish("<think>\n\n</think>\n\nBuy milk."))
        assertEquals("", CleanupText.visible("<think>the user wants"))
        assertEquals("Buy", CleanupText.visible("<think>x</think> Buy"))
    }

    @Test fun dropsLeadInAndQuotes() {
        assertEquals("Buy milk.\nCall Ravi.", CleanupText.finish("Here is the cleaned note:\nBuy milk.\nCall Ravi."))
        assertEquals("Buy milk.", CleanupText.finish("\"\"\"\nBuy milk.\n\"\"\""))
        assertEquals("Buy milk.", CleanupText.finish("Buy milk.<|im_end|>"))
    }

    @Test fun keepsANoteThatEndsInAColonOnItsFirstLine() {
        // One line only: nothing to drop.
        assertEquals("Shopping list:", CleanupText.finish("Shopping list:"))
        // A first line with no "here/cleaned/version" words is the user's own.
        assertEquals("Shopping:\n- milk", CleanupText.finish("Shopping:\n- milk"))
    }

    @Test fun lengthLimits() {
        assertEquals(3, CleanupText.words("  one two\nthree "))
        assertEquals(64 + 6, CleanupText.predictLength("one two three"))
        assertTrue(CleanupText.predictLength("w ".repeat(10_000)) <= 4096)
    }

    @Test fun catalogListsCleanupModelsApartFromVoiceModels() {
        val json = File("src/main/assets/catalog.json").readText()
        val llms = EngineSpec.parse(json, "llms")
        assertTrue(llms.isNotEmpty())
        llms.forEach {
            assertEquals("llm_gguf", it.kind)
            assertEquals(listOf(it.model), it.files())
            assertTrue(it.downloadable && it.sizeBytes > 500_000_000)
            assertEquals(40, it.revision.length)
        }
        assertTrue(EngineSpec.parse(json).none { it.kind == "llm_gguf" })
        assertTrue(JSONObject(json).has("engines"))
    }

    @Test fun styles() {
        assertEquals(CleanupStyle.TIDY, CleanupStyle.of(null))
        assertEquals(CleanupStyle.CONCISE, CleanupStyle.of("concise"))
        // Custom with nothing written falls back to Tidy; with text, the user's words go in the prompt.
        assertEquals(CleanupStyle.TIDY.instruction, CleanupStyle.instruction(CleanupStyle.CUSTOM, "  "))
        assertTrue(CleanupStyle.instruction(CleanupStyle.CUSTOM, "No headings.").endsWith("No headings."))
        assertTrue(CleanupStyle.CUSTOM !in CleanupStyle.offered(""))
        assertTrue(CleanupStyle.CUSTOM in CleanupStyle.offered("No headings."))
        val p = CleanupText.userPrompt("um buy milk", CleanupStyle.BULLETS.instruction)
        assertTrue(p.startsWith("Style: Bullet points.") && p.contains("um buy milk"))
        // The spelling rule holds for every style, so it lives in the instructions read at load time.
        assertTrue(CleanupText.SYSTEM.contains("Keep their spelling"))
    }
}
