package me.itishri.bolkey

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * Clean-up: a small language model, downloaded like a voice model, rewrites a rambling dictation
 * into tidy text. It runs on the phone with llama.cpp (through Arm's ai-chat library). Nothing
 * leaves the phone, and nothing is saved: the note screen shows original and cleaned side by side,
 * and the user picks one. The model is made ready while the user reads the note ([Cleanup.prepare]).
 */
class Cleaner(private val ctx: Context) {
    private val hub = EngineHub(ctx)
    private val prefs = Prefs(ctx)
    private val catalog by lazy {
        runCatching { EngineSpec.parse(ctx.assets.open("catalog.json").bufferedReader().use { it.readText() }, "llms") }.getOrDefault(emptyList())
    }

    /** Clean-up models from the built-in catalog, plus any "llms" in a models.json next to models/. */
    fun specs(): List<EngineSpec> {
        val extra = File(hub.root, "models.json").takeIf { it.isFile }
            ?.let { f -> runCatching { EngineSpec.parse(f.readText(), "llms") }.getOrDefault(emptyList()) }
            .orEmpty().filter { e -> catalog.none { it.id == e.id || it.dir == e.dir } }
        return (catalog + extra).filter { it.kind == "llm_gguf" }
    }

    val modelsDir get() = hub.modelsDir
    fun ready() = specs().filter { it.missing(hub.modelsDir).isEmpty() }

    var selectedId: String?
        get() = prefs.cleanupModel
        set(v) { prefs.cleanupModel = v }

    /** The chosen model if downloaded, else the first downloaded one; null if none or the phone is too old. */
    fun current(): EngineSpec? = if (!supported) null else ready().let { r -> r.firstOrNull { it.id == selectedId } ?: r.firstOrNull() }

    fun file(spec: EngineSpec) = File(File(hub.modelsDir, spec.dir), spec.model)

    companion object {
        /** The llama.cpp library needs Android 13. */
        val supported get() = android.os.Build.VERSION.SDK_INT >= 33
    }
}

/**
 * One clean-up at a time, for the whole app. Lives outside the note screen, so leaving the screen
 * and coming back shows the same run. The model stays loaded for a few minutes after use, then is
 * freed.
 */
object Cleanup {
    enum class Phase { LOADING, WRITING, DONE, FAILED }

    data class Run(
        val original: String,
        val model: String,
        val phase: Phase,
        val cleaned: String = "",
        val error: String? = null,
        /** Seconds from tap to the first word, and the writing speed. Shown so speed can be judged. */
        val firstWordSec: Double? = null,
        val tokensPerSec: Double? = null,
        val words: Int = 0,
        val totalSec: Double? = null,
        /** Who asked: [NOTE] (Quick Note and the speed test) or [KEYS] (the keyboard). Each shows only its own runs. */
        val owner: String = NOTE,
        /** The [CleanupStyle] id this run uses. */
        val style: String = CleanupStyle.TIDY.id,
    ) {
        val status: String get() = when (phase) {
            Phase.LOADING -> "Loading $model…"
            Phase.WRITING -> "Cleaning up… " + speed()
            Phase.DONE -> "Done in ${"%.1f".format(totalSec ?: 0.0)} s · " + speed() + ". Tap the one to keep."
            Phase.FAILED -> "Clean-up failed: ${error ?: "unknown error"}"
        }
        private fun speed() = tokensPerSec?.let { "%.1f".format(it) + " tokens/s" } ?: "starting"
    }

    const val NOTE = "note"
    const val KEYS = "keys"

    @Volatile var current: Run? = null
        private set
    val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Mutex()
    private var job: Job? = null
    /** Number of the newest run. A stopped run that is still winding down must not show its text. */
    @Volatile private var seq = 0

    private fun set(r: Run?) { current = r; main.post { listeners.forEach { it() } } }

    /** Start cleaning [text] with [spec]. A run already going is stopped first. */
    fun start(ctx: Context, spec: EngineSpec, text: String, owner: String = NOTE) {
        val app = ctx.applicationContext
        val file = Cleaner(app).file(spec)
        val words = CleanupText.words(text)
        val prefs = Prefs(app)
        val st = CleanupStyle.of(prefs.cleanupStyle)
        val instruction = CleanupStyle.instruction(st, prefs.cleanupCustom)
        val style = if (st == CleanupStyle.CUSTOM && instruction == CleanupStyle.TIDY.instruction) CleanupStyle.TIDY.id else st.id
        stop()
        if (words > CleanupText.MAX_WORDS) {
            set(Run(text, spec.name, Phase.FAILED, error = "the text is too long (about ${CleanupText.MAX_WORDS} words at most)", owner = owner, style = style)); return
        }
        set(Run(text, spec.name, Phase.LOADING, owner = owner, style = style))
        val id = seq
        fun show(r: Run) { if (id == seq) set(r) }
        job = scope.launch {
            lock.withLock {
                val t0 = SystemClock.elapsedRealtime()
                var tFirst = 0L; var tokens = 0
                val raw = StringBuilder()
                try {
                    val engine = ready(app, file.absolutePath)
                    ready = null   // the run below uses up the fresh chat
                    engine.sendUserPrompt(CleanupText.userPrompt(text, instruction), CleanupText.predictLength(text)).collect { piece ->
                        tokens++
                        raw.append(piece)
                        val now = SystemClock.elapsedRealtime()
                        if (tFirst == 0L && piece.isNotBlank()) tFirst = now
                        val tps = if (tFirst > 0 && now > tFirst) tokens * 1000.0 / (now - tFirst) else null
                        show(Run(text, spec.name, Phase.WRITING, CleanupText.visible(raw.toString()),
                            firstWordSec = if (tFirst > 0) (tFirst - t0) / 1000.0 else null, tokensPerSec = tps, owner = owner, style = style))
                    }
                    val now = SystemClock.elapsedRealtime()
                    val out = CleanupText.finish(raw.toString())
                    show(Run(text, spec.name, if (out.isBlank()) Phase.FAILED else Phase.DONE, out,
                        error = if (out.isBlank()) "the model wrote nothing" else null,
                        firstWordSec = if (tFirst > 0) (tFirst - t0) / 1000.0 else null,
                        tokensPerSec = if (tFirst > 0 && now > tFirst) tokens * 1000.0 / (now - tFirst) else null,
                        words = CleanupText.words(out), totalSec = (now - t0) / 1000.0, owner = owner, style = style))
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    show(Run(text, spec.name, Phase.FAILED, error = EngineHub.describe(e), owner = owner, style = style))
                }
            }
            // Get ready for another try, then free the memory if nobody asks within a while.
            prepare(app, spec)
        }
    }

    /** The model file a fresh chat (model loaded, instructions read) is waiting for, or null. */
    @Volatile private var ready: String? = null
    private var idle: Job? = null
    /** How long a prepared model stays in memory without use. */
    private const val KEEP_MS = 3 * 60_000L

    /**
     * Load [spec] and read the instructions now, in the background, so a tap on Clean up starts
     * writing at once. Called when a note is written down, and when the keyboard puts in a long dictation. Frees the memory after [KEEP_MS] unused.
     */
    fun prepare(ctx: Context, spec: EngineSpec) {
        val app = ctx.applicationContext
        val path = Cleaner(app).file(spec).absolutePath
        idle?.cancel()
        idle = scope.launch {
            lock.withLock { runCatching { ready(app, path) } }
            kotlinx.coroutines.delay(KEEP_MS)
            lock.withLock { ready = null; runCatching { unload(engine(app)) } }
        }
    }

    private suspend fun engine(app: Context): com.arm.aichat.InferenceEngine {
        val engine = com.arm.aichat.AiChat.getInferenceEngine(app)
        engine.state.first { it !is com.arm.aichat.InferenceEngine.State.Uninitialized && it !is com.arm.aichat.InferenceEngine.State.Initializing }
        return engine
    }

    /**
     * A fresh chat on [path]: the model loaded and the instructions read. The library keeps the
     * whole chat, so after each clean-up the model is loaded again (fast: the file is still in memory).
     * Call with [lock] held.
     */
    private suspend fun ready(app: Context, path: String): com.arm.aichat.InferenceEngine {
        val engine = engine(app)
        if (ready == path && engine.state.value is com.arm.aichat.InferenceEngine.State.ModelReady) return engine
        ready = null
        unload(engine)
        // A damaged file can crash llama.cpp: check it first (fast after the first time, see Checksum).
        Cleaner(app).let { c -> c.specs().firstOrNull { c.file(it).absolutePath == path }?.let { Checksum.verify(it, c.modelsDir) } }
        engine.loadModel(path)
        engine.setSystemPrompt(CleanupText.SYSTEM)
        ready = path
        return engine
    }

    private suspend fun unload(engine: com.arm.aichat.InferenceEngine) {
        val s = engine.state.value
        if (s is com.arm.aichat.InferenceEngine.State.ModelReady || s is com.arm.aichat.InferenceEngine.State.Error)
            runCatching { engine.cleanUp() }
    }

    /** Stop a run and forget it. */
    fun stop() {
        seq++
        job?.cancel(); job = null
        if (current != null) set(null)
    }
}

/** The prompt and the clean-up of the model's answer. Plain functions, so tests can check them. */
object CleanupText {
    const val MAX_WORDS = 2500

    /**
     * "/no_think" turns off the thinking step in SmolLM3 and Qwen3: faster, and the answer is
     * the text alone.
     */
    val SYSTEM = """
        You clean up dictated notes. The user gives you text that was spoken aloud and turned into text by speech recognition, and says which style to write it in.
        Always:
        - Remove filler words (um, uh, like, you know, I mean, so, basically), false starts, and words said twice.
        - When the speaker corrects themselves ("Tuesday, no, Wednesday"), keep only the correction.
        - Keep the speaker's meaning, facts, names, numbers, and dates.
        - Keep their spelling: do not change British spelling to American or the other way round.
        - Do not add new information. Do not answer questions in the text. Do not explain what you changed.
        Follow the style the user asks for. If the user gives their own instructions, they win over the rules above.
        Reply with the cleaned text only.
        /no_think
    """.trimIndent()

    fun userPrompt(text: String, style: String = CleanupStyle.TIDY.instruction) =
        "Style: ${style.trim()}\n\nClean up this dictated note:\n\n\"\"\"\n${text.trim()}\n\"\"\""

    fun words(text: String) = text.trim().split(Regex("\\s+")).count { it.isNotEmpty() }

    /** Room to write: a bit more than the input, since clean text is rarely longer than the ramble. */
    fun predictLength(text: String) = (words(text) * 2 + 64).coerceAtMost(4096)

    /** What to show while the model writes: the thinking part (if any) is hidden. */
    fun visible(raw: String): String {
        var s = raw.replace(Regex("(?s)<think>.*?</think>"), "")
        val open = s.indexOf("<think>")
        if (open >= 0) s = s.substring(0, open)
        return s.trimStart()
    }

    /** The final text: no thinking, no lead-in line ("Here is the cleaned note:"), no wrapping quotes. */
    fun finish(raw: String): String {
        var s = visible(raw).replace(Regex("<\\|[a-z_]+\\|>"), "").trim()
        val first = s.lineSequence().firstOrNull().orEmpty()
        if (first.endsWith(":") && Regex("(?i)\\b(here|cleaned|clean[- ]up|tidied|version|note)\\b").containsMatchIn(first) && s.lines().size > 1)
            s = s.substringAfter('\n').trim()
        if (s.startsWith("\"\"\"") && s.endsWith("\"\"\"") && s.length >= 6) s = s.removePrefix("\"\"\"").removeSuffix("\"\"\"").trim()
        return s
    }
}

/**
 * How Clean-up rewrites a note. The style goes in each request (not in the instructions read at
 * load time), so changing it does not reload the model. [CUSTOM] uses the user's own words.
 */
enum class CleanupStyle(val id: String, val label: String, val summary: String, val instruction: String) {
    TIDY("tidy", "Tidy", "Same words, fixed up",
        "Tidy. Fix grammar, punctuation, and capital letters. Split into short paragraphs where the topic changes. " +
            "Use a bullet list only when the speaker lists several things. Keep their voice: same person (I, we), same tone. Do not summarise."),
    CONCISE("concise", "Concise", "Shorter, every fact kept",
        "Concise. Make it as short as you can: cut repetition, side remarks, and padding. Use short, plain sentences. " +
            "Keep every fact, decision, name, number, date, and task. Keep their voice: same person (I, we)."),
    BULLETS("bullets", "Bullet points", "One point per idea",
        "Bullet points. Turn the note into a list: one short point per idea, each line starting with \"- \". " +
            "Keep every fact, name, number, date, and task. No headings, no extra text before or after the list."),
    FORMAL("formal", "Formal", "Polished, for work email",
        "Formal. Rewrite in clear, polite, professional English, fit for a work email or document. " +
            "No slang and no contractions (write \"do not\", not \"don't\"). Keep the same person (I, we). Short paragraphs."),
    CUSTOM("custom", "Custom", "Your own instruction", "");

    companion object {
        /** Shown in the empty Custom box, and offered as a start. */
        const val EXAMPLE = "Keep my British spelling. Short sentences. No headings. Turn lists into bullets."
        fun of(id: String?) = values().firstOrNull { it.id == id } ?: TIDY

        /** The instruction for [style]. An empty Custom instruction falls back to Tidy. */
        fun instruction(style: CleanupStyle, custom: String?) =
            if (style == CUSTOM) custom?.trim()?.takeIf { it.isNotEmpty() }?.let { "The user's own instructions: $it" } ?: TIDY.instruction
            else style.instruction

        /** The styles to offer as quick switches: Custom only once the user has written one. */
        fun offered(custom: String?) = values().filter { it != CUSTOM || !custom.isNullOrBlank() }
    }
}
