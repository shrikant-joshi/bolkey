package me.itishri.bolkey

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.File
import java.util.concurrent.Executors

/**
 * Finds engines, remembers the chosen one, and keeps one engine loaded.
 * All loading and decoding runs on one background thread, so calls queue in order.
 */
class EngineHub(private val ctx: Context) {
    // filesDir can be null outside a real device (screenshot tests); fall back to a temp folder there.
    val root: File = ctx.getExternalFilesDir(null) ?: (ctx.filesDir as File?) ?: File(System.getProperty("java.io.tmpdir"), "bolkey")
    private val prefs = Prefs(ctx)
    /** Models inside Bolkey's own storage. Removed on uninstall. */
    val appModelsDir = File(root, "models")
    /** Where models are read from: the user's folder if chosen and allowed, else app storage. */
    val modelsDir: File get() = prefs.modelFolder?.takeIf { hasAllFiles() }?.let(::File) ?: appModelsDir

    fun usingFolder() = prefs.modelFolder != null && hasAllFiles()
    private var closed = false
    private val main = Handler(Looper.getMainLooper())
    private val worker get() = sharedWorker
    private var loaded: OfflineEngine?
        get() = sharedLoaded
        set(v) { sharedLoaded = v }

    /** The built-in catalog, plus any extra engines from a models.json pushed next to models/. */
    /** The built-in catalog never changes while the app runs, so parse it once. */
    private val catalog by lazy { EngineSpec.parse(ctx.assets.open("catalog.json").bufferedReader().use { it.readText() }) }

    fun specs(): List<EngineSpec> {
        val extra = File(root, "models.json").takeIf { it.isFile }
            ?.let { f -> runCatching { EngineSpec.parse(f.readText()) }.getOrDefault(emptyList()) }
            .orEmpty().filter { e -> catalog.none { it.id == e.id || it.dir == e.dir } }
        return (catalog + extra).filter { it.supported }
    }

    fun ready(): List<EngineSpec> = runCatching { specs() }.getOrDefault(emptyList())
        .filter { it.missing(modelsDir).isEmpty() }

    var selectedId: String?
        get() = prefs.engine
        set(v) { prefs.engine = v }

    /** The chosen engine if it is ready, else the first ready one. */
    fun current(): EngineSpec? = ready().let { r -> r.firstOrNull { it.id == selectedId } ?: r.firstOrNull() }

    /** Load [spec] in the background so the first dictation is fast. */
    fun preload(spec: EngineSpec, onError: (String) -> Unit = {}) {
        if (closed) return
        worker.execute { try { ensure(spec) } catch (e: Throwable) { main.post { onError(describe(e)) } } }
    }

    fun transcribe(spec: EngineSpec, samples: FloatArray, done: (Result<String>) -> Unit) {
        if (closed) return
        worker.execute {
        val r = runCatching {
            if (spec.missing(modelsDir).isNotEmpty()) { loaded?.close(); loaded = null; error("${spec.name} was deleted. Pick another model.") }
            ensure(spec).transcribe(samples)
        }
        main.post { done(r) }
        }
    }

    /** Free the model memory (e.g. when memory is low). Skipped while a Quick Note is using it. */
    fun unload() { if (!closed) worker.execute { if (pins.get() == 0) { runCatching { loaded?.close() }; loaded = null } } }

    /** The keyboard is going away: free the model (unless a Quick Note is using it). The shared thread stays. */
    fun close() {
        if (closed) return
        unload(); closed = true
    }

    private fun ensure(spec: EngineSpec): OfflineEngine {
        loaded?.let { if (it.spec == spec) return it }
        runCatching { loaded?.close() }; loaded = null
        System.gc()
        return OfflineEngine(spec, modelsDir).also { loaded = it }
    }

    companion object {
        /**
         * The keyboard and Quick Note run in one process and share ONE loaded model and ONE engine
         * thread, so using both never holds the model in memory twice. Made on first use: Settings
         * and the setup guide only list models, so they never start this thread.
         */
        private val sharedWorker by lazy { Executors.newSingleThreadExecutor { r -> Thread(r, "bolkey-engine").apply { isDaemon = true } } }
        @Volatile private var sharedLoaded: OfflineEngine? = null
        /** How many Quick Notes are using the model now. While above 0, unload() does nothing. */
        private val pins = java.util.concurrent.atomic.AtomicInteger(0)
        fun pin() { pins.incrementAndGet() }
        fun unpin() { if (pins.decrementAndGet() < 0) pins.set(0) }

        /** "All files access" exists from Android 11. */
        fun hasAllFiles() = android.os.Build.VERSION.SDK_INT >= 30 &&
            runCatching { android.os.Environment.isExternalStorageManager() }.getOrDefault(false)

        fun describe(e: Throwable) = e.message ?: e.javaClass.simpleName
    }
}
