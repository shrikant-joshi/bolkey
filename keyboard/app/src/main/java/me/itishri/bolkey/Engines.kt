package me.itishri.bolkey

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import org.json.JSONObject
import java.io.File

const val SAMPLE_RATE = 16_000

/** One file to download: [src] path in the Hugging Face repo, [dst] name in the model folder. */
data class RemoteFile(val src: String, val dst: String, val size: Long)

/**
 * One entry in catalog.json or models.json. Model files live under <externalFiles>/models/<dir>/.
 * Offline (whole-clip) engines only.
 * kind: offline_transducer | offline_ctc | offline_moonshine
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
    val langs: List<String> = emptyList(),
    val shortTag: String = "",
    val blurb: String = "",
    val repo: String = "",
    val revision: String = "main",
    val license: String = "",
    val remote: List<RemoteFile> = emptyList(),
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
        else -> emptyList()
    }

    val supported get() = kind in setOf("offline_transducer", "offline_ctc", "offline_moonshine")

    /** File names missing on disk. A missing file would crash native code, so check first. */
    fun missing(modelsRoot: File): List<String> =
        files().filter { it.isBlank() || !File(File(modelsRoot, dir), it).isFile }

    companion object {
        fun parse(json: String): List<EngineSpec> {
            val arr = JSONObject(json).getJSONArray("engines")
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
                    langs = if (langs == null) emptyList() else (0 until langs.length()).map(langs::getString),
                    shortTag = o.optString("tag"),
                    blurb = o.optString("blurb"),
                    repo = o.optString("repo"),
                    revision = o.optString("revision", "main"),
                    license = o.optString("license"),
                    remote = if (files == null) emptyList() else (0 until files.length()).map { j ->
                        files.getJSONObject(j).let { f -> RemoteFile(f.getString("src"), f.optString("dst", f.getString("src").substringAfterLast('/')), f.optLong("size")) }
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

    fun transcribe(samples: FloatArray): String {
        val s = rec.createStream()
        try {
            s.acceptWaveform(samples, SAMPLE_RATE)
            rec.decode(s)
            return rec.getResult(s).text.trim()
        } finally {
            s.release()
        }
    }

    override fun close() = rec.release()
}
