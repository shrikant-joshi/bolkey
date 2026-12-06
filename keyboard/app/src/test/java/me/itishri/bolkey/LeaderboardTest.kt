package me.itishri.bolkey

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** File lists below are real Hugging Face answers (resources/leaderboard), saved 2026-12-04. */
class LeaderboardTest {
    private fun info(repo: String) = JSONObject(javaClass.getResource("/leaderboard/$repo.json")!!.readText())
    private fun engine(repo: String, id: String) = Leaderboard.engineFor("csukuangfj/$repo", info(repo), id)

    @Test fun parakeetUltraIsANemoTransducerWithInt8Files() {
        val e = engine("sherpa-onnx-nemo-parakeet-tdt-0.6b-ultra-int8", "moondream/parakeet-ultra")!!
        assertEquals("offline_transducer", e.kind)
        assertEquals("nemo_transducer", e.modelType)
        assertEquals("encoder.int8.onnx", e.encoder)
        assertEquals("joiner.int8.onnx", e.joiner)
        assertEquals("Parakeet Ultra", e.name)
        assertEquals(4, e.remote.size)   // no test wavs
        assertEquals("402e1190ce85b9793118ee223db21fb0d12f52db", e.revision)
        assertEquals("CC BY 4.0", e.license)
    }

    @Test fun whisperEnglishOnlyHasNoLanguageAndPicksInt8() {
        val e = engine("sherpa-onnx-whisper-small.en", "openai/whisper-small.en")!!
        assertEquals("offline_whisper", e.kind)
        assertEquals("small.en-encoder.int8.onnx", e.encoder)
        assertEquals("small.en-decoder.int8.onnx", e.decoder)
        assertEquals("small.en-tokens.txt", e.tokens)
        assertEquals("", e.language)
        assertEquals("MIT", e.license)
    }

    @Test fun canaryMoonshineAndCtc() {
        assertEquals("offline_canary", engine("sherpa-onnx-nemo-canary-180m-flash-en-es-de-fr-int8", "nvidia/canary-180m-flash")!!.kind)
        val m = engine("sherpa-onnx-moonshine-base-en-int8", "moonshine-ai/moonshine-base")!!
        assertEquals("offline_moonshine", m.kind)
        assertEquals("encode.int8.onnx", m.encoder)
        assertEquals("cached_decode.int8.onnx", m.cachedDecoder)
        val c = engine("sherpa-onnx-nemo-ctc-en-conformer-large", "nvidia/stt_en_conformer_ctc_large")!!
        assertEquals("offline_ctc", c.kind)
        assertEquals("model.int8.onnx", c.model)
        assertEquals("Conformer CTC Large", c.name)
    }

    @Test fun engineWeCannotRunIsLeftOut() {
        assertNull(engine("sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09", "FunAudioLLM/SenseVoiceSmall"))
    }

    @Test fun linksPreferInt8AndUseTheFirstBaseModel() {
        val exports = JSONArray("""[
          {"id":"csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-ultra","cardData":{"base_model":["moondream/parakeet-ultra","nvidia/parakeet-tdt-0.6b-v3"]}},
          {"id":"csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-ultra-int8","cardData":{"base_model":["moondream/parakeet-ultra","nvidia/parakeet-tdt-0.6b-v3"]}},
          {"id":"csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-fp16","cardData":{"base_model":"nvidia/parakeet-tdt-0.6b-v2"}},
          {"id":"csukuangfj/sherpa-onnx-other"}
        ]""")
        val l = Leaderboard.links(exports, JSONObject("""{"map":{"openai/whisper-tiny.en":"csukuangfj/sherpa-onnx-whisper-tiny.en"}}"""))
        assertEquals("csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-ultra-int8", l["moondream/parakeet-ultra"])
        assertNull(l["nvidia/parakeet-tdt-0.6b-v3"])   // a parent, not the exported model
        assertNull(l["nvidia/parakeet-tdt-0.6b-v2"])   // fp16 only
        assertEquals("csukuangfj/sherpa-onnx-whisper-tiny.en", l["openai/whisper-tiny.en"])
    }

    @Test fun cacheRoundTripsAndModelsJsonParses() {
        val e = engine("sherpa-onnx-whisper-small.en", "openai/whisper-small.en")!!
        val r = Leaderboard.Result(1L, 65, listOf(Leaderboard.Entry("openai/whisper-small.en", 8.59, 42, e)))
        val back = Leaderboard.parseResult(Leaderboard.toJson(r).toString())
        assertEquals(e, back.entries.single().engine)
        val dir = kotlin.io.path.createTempDirectory().toFile()
        Leaderboard.addToModels(dir, e); Leaderboard.addToModels(dir, e)   // twice: still one entry
        val specs = EngineSpec.parse(java.io.File(dir, "models.json").readText())
        assertEquals(listOf(e), specs)
    }

    @Test fun longClipsAreCutIntoPiecesThatFit() {
        val x = FloatArray(70 * SAMPLE_RATE) { 0.1f }
        val p = OfflineEngine.pieces(x, OfflineEngine.MAX_PIECE)
        assertTrue(p.all { it.size <= OfflineEngine.MAX_PIECE })
        assertEquals(x.size, p.sumOf { it.size })
        assertEquals(1, OfflineEngine.pieces(FloatArray(10), OfflineEngine.MAX_PIECE).size)
    }
}
