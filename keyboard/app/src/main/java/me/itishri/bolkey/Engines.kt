package me.itishri.bolkey

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineCanaryModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import org.json.JSONObject
import java.io.File

const val SAMPLE_RATE = 16_000

/**
 * One file to download: [src] path in the Hugging Face repo, [dst] name in the model folder.
 * [sha256]: the file's SHA-256 (hex), checked after download and before load. Blank if unknown.
 */
data class RemoteFile(val src: String, val dst: String, val size: Long, val sha256: String = "")

/**
 * One entry in catalog.json or models.json. Model files live under <externalFiles>/models/<dir>/.
 * Offline (whole-clip) engines only.
 * kind: offline_transducer | offline_ctc | offline_moonshine | offline_whisper | offline_canary
 */
data class EngineSpec(
    val id: String,
    val name: String,
    val kind: String,
    val dir: String = "",
    val modelType: String = "",
    val encoder: String = "",
    val decoder: String = "",
    val joiner: String = "",
    val model: String = "",
    val preprocessor: String = "",
    val uncachedDecoder: String = "",
    val cachedDecoder: String = "",
    val tokens: String = "tokens.txt",
    val threads: Int = 4,
    /** Spoken language for Whisper and Canary ("" for English-only Whisper). */
    val language: String = "en",
    val langs: List<String> = emptyList(),
    val shortTag: String = "",
    val blurb: String = "",
    val repo: String = "",
    val revision: String = "main",
    val license: String = "",
    val remote: List<RemoteFile> = emptyList(),
    /** The model writes no punctuation: Bolkey adds a capital and an end mark ([SentenceEnds]). */
    val addEnds: Boolean = false,
) {
    /** Short tag for the keyboard chip, e.g. "EN". */
    val tag get() = shortTag.ifBlank { (langs.firstOrNull() ?: id.take(2)).uppercase() }

    val downloadable get() = repo.isNotBlank() && remote.isNotEmpty()
    val sizeBytes get() = remote.sumOf { it.size }

    fun url(f: RemoteFile) = "https://huggingface.co/$repo/resolve/$revision/${f.src}"

    /** Every file the engine needs. For downloadable models this includes .onnx.data side files. */
    fun files(): List<String> = if (remote.isNotEmpty()) remote.map { it.dst } else when (kind) {
        "offline_transducer" -> listOf(encoder, decoder, joiner, tokens)
        "offline_ctc" -> listOf(model, tokens)
        "offline_moonshine" -> listOf(preprocessor, encoder, uncachedDecoder, cachedDecoder, tokens)
        "offline_whisper", "offline_canary" -> listOf(encoder, decoder, tokens)
        "llm_gguf" -> listOf(model)
        else -> emptyList()
    }

    val supported get() = kind in KINDS

    /** The same JSON shape [parse] reads. */
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("name", name); put("kind", kind); put("dir", dir)
        listOf("modelType" to modelType, "encoder" to encoder, "decoder" to decoder, "joiner" to joiner, "model" to model,
            "preprocessor" to preprocessor, "uncachedDecoder" to uncachedDecoder, "cachedDecoder" to cachedDecoder,
            "tag" to shortTag, "blurb" to blurb, "repo" to repo, "license" to license)
            .forEach { (k, v) -> if (v.isNotEmpty()) put(k, v) }
        put("tokens", tokens); put("threads", threads); put("language", language); put("revision", revision)
        put("langs", org.json.JSONArray(langs))
        if (addEnds) put("addEnds", true)
        put("files", org.json.JSONArray().apply { remote.forEach { f -> put(JSONObject().put("src", f.src).put("dst", f.dst).put("size", f.size).apply { if (f.sha256.isNotBlank()) put("sha256", f.sha256) }) } })
    }

    /** File names missing on disk. A missing file would crash native code, so check first. */
    fun missing(modelsRoot: File): List<String> =
        files().filter { it.isBlank() || !File(File(modelsRoot, dir), it).isFile }

    companion object {
        val KINDS = setOf("offline_transducer", "offline_ctc", "offline_moonshine", "offline_whisper", "offline_canary")

        /** [key]: "engines" (voice models) or "llms" (text models for Clean-up). */
        fun parse(json: String, key: String = "engines"): List<EngineSpec> {
            val arr = JSONObject(json).optJSONArray(key) ?: return emptyList()
            return (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val langs = o.optJSONArray("langs")
                val files = o.optJSONArray("files")
                EngineSpec(
                    id = o.getString("id"),
                    name = o.optString("name", o.getString("id")),
                    kind = o.getString("kind"),
                    dir = o.optString("dir"),
                    modelType = o.optString("modelType"),
                    encoder = o.optString("encoder"),
                    decoder = o.optString("decoder"),
                    joiner = o.optString("joiner"),
                    model = o.optString("model"),
                    preprocessor = o.optString("preprocessor"),
                    uncachedDecoder = o.optString("uncachedDecoder"),
                    cachedDecoder = o.optString("cachedDecoder"),
                    tokens = o.optString("tokens", "tokens.txt"),
                    threads = o.optInt("threads", 4),
                    language = o.optString("language", "en"),
                    langs = if (langs == null) emptyList() else (0 until langs.length()).map(langs::getString),
                    shortTag = o.optString("tag"),
                    blurb = o.optString("blurb"),
                    repo = o.optString("repo"),
                    revision = o.optString("revision", "main"),
                    license = o.optString("license"),
                    addEnds = o.optBoolean("addEnds"),
                    remote = if (files == null) emptyList() else (0 until files.length()).map { j ->
                        files.getJSONObject(j).let { f -> RemoteFile(f.getString("src"), f.optString("dst", f.getString("src").substringAfterLast('/')), f.optLong("size"), f.optString("sha256")) }
                    },
                )
            }
        }
    }
}

/** Whole-clip decoder (Fluid Speech Pro, Shruti). */
class OfflineEngine(val spec: EngineSpec, modelsRoot: File) : AutoCloseable {
    private val rec: OfflineRecognizer

    init {
        val d = File(modelsRoot, spec.dir)
        fun p(name: String) = File(d, name).absolutePath
        val modelConfig = when (spec.kind) {
            "offline_transducer" -> OfflineModelConfig(
                transducer = OfflineTransducerModelConfig(
                    encoder = p(spec.encoder), decoder = p(spec.decoder), joiner = p(spec.joiner),
                ),
                tokens = p(spec.tokens), numThreads = spec.threads, modelType = spec.modelType,
            )
            "offline_ctc" -> OfflineModelConfig(
                nemo = OfflineNemoEncDecCtcModelConfig(model = p(spec.model)),
                tokens = p(spec.tokens), numThreads = spec.threads, modelType = spec.modelType,
            )
            "offline_moonshine" -> OfflineModelConfig(
                moonshine = OfflineMoonshineModelConfig(
                    preprocessor = p(spec.preprocessor), encoder = p(spec.encoder),
                    uncachedDecoder = p(spec.uncachedDecoder), cachedDecoder = p(spec.cachedDecoder),
                ),
                tokens = p(spec.tokens), numThreads = spec.threads,
            )
            "offline_whisper" -> OfflineModelConfig(
                whisper = OfflineWhisperModelConfig(encoder = p(spec.encoder), decoder = p(spec.decoder), language = spec.language, task = "transcribe"),
                tokens = p(spec.tokens), numThreads = spec.threads,
            )
            "offline_canary" -> OfflineModelConfig(
                canary = OfflineCanaryModelConfig(encoder = p(spec.encoder), decoder = p(spec.decoder), srcLang = spec.language, tgtLang = spec.language, usePnc = true),
                tokens = p(spec.tokens), numThreads = spec.threads,
            )
            else -> error("Not an offline engine: ${spec.kind}")
        }
        rec = OfflineRecognizer(
            config = OfflineRecognizerConfig(
                featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                modelConfig = modelConfig,
                decodingMethod = "greedy_search",
            ),
        )
    }

    /**
     * Whisper and Canary hear at most about 30 seconds at a time, so a longer clip is cut into
     * pieces at quiet moments and the texts are joined. Other engines take the whole clip.
     */
    fun transcribe(samples: FloatArray): String =
        if (spec.kind == "offline_whisper" || spec.kind == "offline_canary")
            pieces(samples, MAX_PIECE).joinToString(" ") { decode(it) }.trim()
        else decode(samples)

    private fun decode(samples: FloatArray): String {
        val s = rec.createStream()
        try {
            // sherpa-onnx stops Whisper at 6 tokens per second of audio by default. Fast speech,
            // and Hinglish written in Roman letters, needs more, or the end of the text is cut off.
            if (spec.kind == "offline_whisper") s.setOption("max_tokens_per_second", "12")
            s.acceptWaveform(samples, SAMPLE_RATE)
            rec.decode(s)
            return rec.getResult(s).text.trim()
        } finally {
            s.release()
        }
    }

    override fun close() = rec.release()

    companion object {
        const val MAX_PIECE = 25 * SAMPLE_RATE

        /** Cut [x] into pieces of at most [max] samples, each cut at the quietest 0.1 s in its last third. */
        fun pieces(x: FloatArray, max: Int): List<FloatArray> {
            val out = ArrayList<FloatArray>()
            var start = 0
            val frame = SAMPLE_RATE / 10
            while (x.size - start > max) {
                var best = start + max; var bestE = Float.MAX_VALUE
                var f = start + max * 2 / 3
                while (f + frame <= start + max) {
                    var e = 0f; for (i in f until f + frame) e += x[i] * x[i]
                    if (e < bestE) { bestE = e; best = f + frame / 2 }
                    f += frame
                }
                out += x.copyOfRange(start, best); start = best
            }
            out += x.copyOfRange(start, x.size)
            return out
        }
    }
}
