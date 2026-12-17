package me.itishri.bolkey

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import java.io.File
import java.util.concurrent.Executors

/**
 * Model downloads through Android's DownloadManager: it shows a notification, survives the app
 * closing, and resumes after network drops. Each file downloads as <name>.part in its model folder
 * under [root], is checked against its SHA-256, and only then gets its real name. A half-done or
 * damaged file never looks ready.
 */
class Downloads(ctx: Context, private val root: File) {
    private val dm by lazy { ctx.getSystemService(DownloadManager::class.java) }
    private val sp = ctx.getSharedPreferences("bolkey-downloads", Context.MODE_PRIVATE)

    data class Progress(val done: Long, val total: Long, val failed: String?, val active: Boolean)

    fun start(spec: EngineSpec, wifiOnly: Boolean) {
        cancel(spec)
        val dir = File(root, spec.dir)
        val stage = dir.apply { mkdirs() }
        val ids = spec.remote.filter { f -> File(dir, f.dst).length() != f.size }.map { f ->
            File(stage, f.dst + ".part").delete()
            val req = DownloadManager.Request(Uri.parse(spec.url(f)))
                .setTitle("Bolkey: ${spec.name}")
                .setDescription(f.dst)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                .setAllowedOverMetered(!wifiOnly)
                .setAllowedOverRoaming(false)
                .setDestinationUri(Uri.fromFile(File(stage, f.dst + ".part")))
            dm.enqueue(req)
        }
        sp.edit().putString(spec.id, ids.joinToString(",")).apply()
    }

    fun cancel(spec: EngineSpec) {
        ids(spec).takeIf { it.isNotEmpty() }?.let { dm.remove(*it.toLongArray()) }
        sp.edit().remove(spec.id).remove(BAD + spec.id).apply()
        File(root, spec.dir).listFiles { f -> f.name.endsWith(".part") }?.forEach { it.delete() }
    }

    fun delete(spec: EngineSpec) {
        cancel(spec)
        File(root, spec.dir).deleteRecursively()
    }

    fun isActive(spec: EngineSpec) = ids(spec).isNotEmpty()

    /** Progress of a running download, or null if none. Moves finished files into place as a side effect. */
    fun progress(spec: EngineSpec): Progress? {
        val ids = ids(spec)
        if (ids.isEmpty()) return null
        val dir = File(root, spec.dir)
        fun have(f: RemoteFile) = File(dir, f.dst).length() == f.size
        var done = spec.remote.filter(::have).sumOf { it.size }
        var failed: String? = null; var running = 0
        dm.query(DownloadManager.Query().setFilterById(*ids.toLongArray()))?.use { c ->
            val iStatus = c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
            val iSoFar = c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
            val iReason = c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)
            val iUri = c.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI)
            while (c.moveToNext()) {
                when (c.getInt(iStatus)) {
                    DownloadManager.STATUS_SUCCESSFUL -> {
                        val part = c.getString(iUri)?.let { File(Uri.parse(it).path!!) }
                        if (part != null && part.isFile) { running++; done += part.length(); moveIntoPlace(spec, part, dir) }
                    }
                    DownloadManager.STATUS_FAILED -> failed = "download failed (code ${c.getInt(iReason)})"
                    DownloadManager.STATUS_PAUSED -> {
                        running++; done += c.getLong(iSoFar)
                        if (c.getInt(iReason) == DownloadManager.PAUSED_QUEUED_FOR_WIFI) failed = "waiting for Wi-Fi"
                    }
                    else -> { running++; done += c.getLong(iSoFar) }
                }
            }
        }
        sp.getString(BAD + spec.id, null)?.let { failed = "$it was damaged in the download. Cancel, then download again" }
        val complete = spec.remote.all(::have)
        if (complete || (running == 0 && failed == null)) {
            sp.edit().remove(spec.id).apply()
            dm.remove(*ids.toLongArray())   // the .part files were already moved, so nothing is deleted
        }
        return Progress(minOf(done, spec.sizeBytes), spec.sizeBytes, failed, !complete && (running > 0 || failed != null))
    }

    private val moving = HashSet<String>()

    /**
     * Check the finished .part file against its SHA-256 (in the background: big files take a few
     * seconds), then give it its real name. A damaged file is deleted and reported, never used.
     */
    private fun moveIntoPlace(spec: EngineSpec, part: File, dir: File) {
        val final = File(dir, part.name.removeSuffix(".part"))
        synchronized(moving) { if (!moving.add(part.path)) return }
        val want = spec.remote.firstOrNull { it.dst == final.name }?.sha256.orEmpty()
        mover.execute {
            try {
                val sha = if (want.isBlank()) "" else Checksum.sha256(part)
                if (want.isNotBlank() && !sha.equals(want, ignoreCase = true)) {
                    part.delete()
                    sp.edit().putString(BAD + spec.id, final.name).apply()
                    return@execute
                }
                dir.mkdirs(); final.delete()
                if (!part.renameTo(final)) {
                    part.inputStream().use { i -> final.outputStream().use { o -> i.copyTo(o, 1 shl 20) } }
                    part.delete()
                }
                if (sha.isNotBlank()) Checksum.stamp(dir, final, sha)
            } finally { synchronized(moving) { moving.remove(part.path) } }
        }
    }

    private fun ids(spec: EngineSpec): List<Long> =
        sp.getString(spec.id, "")!!.split(',').mapNotNull { it.toLongOrNull() }

    companion object {
        private val mover = Executors.newSingleThreadExecutor()
        /** Prefs key prefix: a file of this model failed its checksum. */
        private const val BAD = "bad:"
    }
}
