package me.itishri.bolkey

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * "Find more models": the Hugging Face Open ASR Leaderboard, cut down to the models this phone
 * can run.
 *
 * Most leaderboard models are PyTorch or NeMo checkpoints, which cannot run on a phone. A model is
 * listed only when a sherpa-onnx (ONNX) export of it exists and its files match an engine Bolkey
 * runs. Exports come from the sherpa-onnx maintainer only (author [TRUSTED]), never from random
 * uploads. A leaderboard model is linked to its export by the export's `base_model` card field, or
 * by the small hand-made map in assets/leaderboard-map.json for older exports without that field.
 *
 * Network: only when the user taps Check ([fetch]). The result is cached in a file, so the list
 * still shows offline, with the date it was checked. Nothing here runs in the background.
 */
object Leaderboard {
    const val PAGE = "https://huggingface.co/spaces/hf-audio/open_asr_leaderboard"
    private const val BOARD = "https://huggingface.co/api/datasets/hf-audio/open-asr-leaderboard/leaderboard"
    private const val TRUSTED = "csukuangfj"
    private const val EXPORTS = "https://huggingface.co/api/models?author=$TRUSTED&search=sherpa-onnx&limit=1000&expand[]=cardData"
    private fun repoInfo(repo: String) = "https://huggingface.co/api/models/$repo?blobs=true"

    /** One leaderboard model with a phone version. [wer]: average word error rate in percent (lower is better). */
    data class Entry(val modelId: String, val wer: Double, val rank: Int, val engine: EngineSpec)

    /** [total]: how many models the leaderboard has, so the screen can say how many are left out. */
    data class Result(val checkedAt: Long, val total: Int, val entries: List<Entry>)

    private fun cacheFile(dir: File) = File(dir, "leaderboard.json")

    fun cached(dir: File?): Result? = dir?.let { d ->
        runCatching { parseResult(cacheFile(d).readText()) }.getOrNull()
    }

    /** Blocking; call off the main thread. [map]: the text of assets/leaderboard-map.json. */
    fun fetch(cacheDir: File, map: String, progress: (String) -> Unit): Result {
        progress("Reading the leaderboard…")
        val board = JSONArray(get(BOARD))
        progress("Looking for phone versions…")
        val links = links(JSONArray(get(EXPORTS)), JSONObject(map))
        val rows = (0 until board.length()).map { board.getJSONObject(it) }
        val picked = rows.mapNotNull { r -> links[r.optString("modelId")]?.let { r to it } }
            .distinctBy { it.second }
        val entries = picked.mapIndexedNotNull { i, (r, repo) ->
            progress("Checking ${i + 1} of ${picked.size}…")
            val info = runCatching { JSONObject(get(repoInfo(repo))) }.getOrNull() ?: return@mapIndexedNotNull null
            val engine = engineFor(repo, info, r.optString("modelId")) ?: return@mapIndexedNotNull null
            Entry(r.optString("modelId"), r.optDouble("value"), r.optInt("rank"), engine)
        }.sortedBy { it.wer }
        val result = Result(System.currentTimeMillis(), rows.map { it.optString("modelId") }.distinct().size, entries)
        cacheFile(cacheDir).writeText(toJson(result).toString())
        return result
    }

    /**
     * Leaderboard model id to export repo. Prefers an int8 export (smaller, faster on a phone);
     * skips fp16 ones (slow on phone CPUs). The hand-made map fills gaps.
     */
    fun links(exports: JSONArray, map: JSONObject): Map<String, String> {
        val out = HashMap<String, String>()
        fun score(repo: String) = when { repo.endsWith("-int8") -> 2; "fp16" in repo -> 0; else -> 1 }
        for (i in 0 until exports.length()) {
            val o = exports.getJSONObject(i)
            val repo = o.optString("id")
            val base = o.optJSONObject("cardData")?.opt("base_model") ?: continue
            // The first base model is the one exported; later ones are its parents.
            val id = (if (base is JSONArray) base.optString(0) else base.toString()).takeIf { it.isNotBlank() } ?: continue
            if (score(repo) == 0) continue
            val have = out[id]
            if (have == null || score(repo) > score(have)) out[id] = repo
        }
        map.optJSONObject("map")?.let { m -> m.keys().forEach { k -> out.putIfAbsent(k, m.getString(k)) } }
        return out
    }

    /**
     * Work out which Bolkey engine runs [repo] from its file list. Returns null when none does.
     * [info]: the Hugging Face model info with sizes (`?blobs=true`).
     */
    fun engineFor(repo: String, info: JSONObject, modelId: String): EngineSpec? {
        val sib = info.optJSONArray("siblings") ?: return null
        val sizes = (0 until sib.length()).map { sib.getJSONObject(it) }
            .filter { '/' !in it.optString("rfilename") }   // skips test_wavs/ and the like
            .associate { it.optString("rfilename") to it.optLong("size") }
        // Big (LFS) files carry their SHA-256; small files have only a git hash, so they are size-checked only.
        val shas = (0 until sib.length()).map { sib.getJSONObject(it) }
            .associate { it.optString("rfilename") to it.optJSONObject("lfs")?.optString("sha256").orEmpty() }
        val names = sizes.keys
        val name = repo.substringAfter('/')
        val lower = name.lowercase()

        /** The int8 file for [role] if there is one, else the plain one. "small.en-encoder.onnx" counts as "encoder". */
        fun pick(role: String): String? {
            val c = names.filter { n -> n.endsWith(".onnx") && n.removeSuffix(".onnx").removeSuffix(".int8").let { it == role || it.endsWith("-$role") } }
            return c.firstOrNull { ".int8." in it } ?: c.firstOrNull()
        }
        val tokens = names.firstOrNull { it == "tokens.txt" || it.endsWith("-tokens.txt") } ?: return null

        val kind: String; val f = LinkedHashMap<String, String>()
        when {
            pick("preprocess") != null && pick("uncached_decode") != null -> {
                kind = "offline_moonshine"
                f["preprocessor"] = pick("preprocess")!!; f["encoder"] = pick("encode") ?: return null
                f["uncachedDecoder"] = pick("uncached_decode")!!; f["cachedDecoder"] = pick("cached_decode") ?: return null
            }
            pick("joiner") != null -> {
                kind = "offline_transducer"
                f["encoder"] = pick("encoder") ?: return null; f["decoder"] = pick("decoder") ?: return null; f["joiner"] = pick("joiner")!!
            }
            "whisper" in lower -> {
                kind = "offline_whisper"
                f["encoder"] = pick("encoder") ?: return null; f["decoder"] = pick("decoder") ?: return null
            }
            "canary" in lower -> {
                kind = "offline_canary"
                f["encoder"] = pick("encoder") ?: return null; f["decoder"] = pick("decoder") ?: return null
            }
            "nemo" in lower && pick("model") != null -> { kind = "offline_ctc"; f["model"] = pick("model")!! }
            else -> return null
        }
        // An .onnx file may keep its weights in a side file with the same name plus ".data".
        val files = (f.values + tokens).flatMap { n -> listOf(n) + listOfNotNull("$n.data".takeIf { it in names }) }
        if (files.any { (sizes[it] ?: 0L) <= 0L }) return null
        return EngineSpec(
            id = "lb-$name", name = pretty(modelId), kind = kind, dir = name,
            modelType = if (kind == "offline_transducer" && "nemo" in lower) "nemo_transducer" else "",
            encoder = f["encoder"].orEmpty(), decoder = f["decoder"].orEmpty(), joiner = f["joiner"].orEmpty(),
            model = f["model"].orEmpty(), preprocessor = f["preprocessor"].orEmpty(),
            uncachedDecoder = f["uncachedDecoder"].orEmpty(), cachedDecoder = f["cachedDecoder"].orEmpty(),
            tokens = tokens, threads = 4, langs = listOf("en"),
            // English-only Whisper models take no language token.
            language = if (kind == "offline_whisper" && lower.endsWith(".en")) "" else "en",
            shortTag = "EN·" + pretty(modelId).first().uppercaseChar(),
            blurb = "",
            repo = repo, revision = info.optString("sha", "main"),
            license = licence(info.optJSONObject("cardData")?.optString("license").orEmpty())
                .ifBlank { LICENSES.entries.firstOrNull { lower.contains(it.key) }?.value ?: "" },
            remote = files.map { RemoteFile(it, it, sizes[it]!!, shas[it].orEmpty()) },
        )
    }

    /** Hugging Face licence ids ("cc-by-4.0") as people write them ("CC BY 4.0"). */
    fun licence(id: String) = when (id.lowercase()) {
        "" -> ""; "mit" -> "MIT"; "apache-2.0" -> "Apache-2.0"
        else -> if (id.lowercase().startsWith("cc-")) id.uppercase().replace('-', ' ').replace(" 4.0", " 4.0") else id
    }

    /** Licences of the original models, for exports whose card does not say. */
    private val LICENSES = mapOf("whisper" to "MIT", "moonshine" to "MIT", "conformer" to "CC BY 4.0", "canary" to "CC BY 4.0")

    /** "moondream/parakeet-ultra" to "Parakeet Ultra"; "nvidia/stt_en_conformer_ctc_large" to "Conformer CTC Large". */
    fun pretty(modelId: String) = modelId.substringAfter('/').split('-', '_').filter { it.isNotEmpty() }
        .joinToString(" ") { it.replaceFirstChar(Char::uppercaseChar) }
        .replace("Tdt", "TDT").replace("Ctc", "CTC").replace("Rnnt", "RNNT").removePrefix("Stt En ")

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 30_000
        c.setRequestProperty("Accept", "application/json")
        try {
            if (c.responseCode != 200) error("Hugging Face said ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }

    // --- Cache file ---

    fun toJson(r: Result) = JSONObject().put("checkedAt", r.checkedAt).put("total", r.total).put("entries", JSONArray().apply {
        r.entries.forEach { e -> put(JSONObject().put("modelId", e.modelId).put("wer", e.wer).put("rank", e.rank).put("engine", e.engine.toJson())) }
    })

    fun parseResult(text: String): Result {
        val o = JSONObject(text)
        val arr = o.getJSONArray("entries")
        return Result(o.getLong("checkedAt"), o.optInt("total"), (0 until arr.length()).map { i ->
            val e = arr.getJSONObject(i)
            Entry(e.getString("modelId"), e.getDouble("wer"), e.optInt("rank"),
                EngineSpec.parse(JSONObject().put("engines", JSONArray().put(e.getJSONObject("engine"))).toString()).first())
        })
    }

    /** Add [spec] to models.json in [root], next to models/, so the model list shows it. */
    fun addToModels(root: File, spec: EngineSpec) {
        val f = File(root, "models.json")
        val o = runCatching { JSONObject(f.readText()) }.getOrNull() ?: JSONObject()
        val arr = o.optJSONArray("engines") ?: JSONArray()
        val keep = JSONArray()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.takeIf { it.optString("id") != spec.id }?.let { keep.put(it) }
        keep.put(spec.toJson())
        root.mkdirs()
        val tmp = File(root, "models.json.part")
        tmp.writeText(o.put("engines", keep).toString(1))
        if (!tmp.renameTo(f)) { f.writeText(tmp.readText()); tmp.delete() }
    }
}
