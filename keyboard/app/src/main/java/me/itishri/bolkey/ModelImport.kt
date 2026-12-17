package me.itishri.bolkey

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.File

/**
 * Copies model folders from a folder the user picked (e.g. Download/bolkey-models) into the
 * app's models/ folder. Native code needs real file paths, so we copy instead of reading in place.
 *
 * Accepts: a folder of model folders, a folder holding a "models" folder, or one model folder.
 */
class ModelImport(private val cr: ContentResolver, private val modelsDir: File, private val progress: (String) -> Unit) {
    private data class Entry(val id: String, val name: String, val isDir: Boolean, val size: Long)

    private lateinit var tree: Uri
    private var copied = 0L
    private var total = 0L

    /** Returns the names of the model folders imported. */
    fun run(treeUri: Uri): List<String> {
        tree = treeUri
        var rootId = DocumentsContract.getTreeDocumentId(treeUri)
        var rootName = rootId.substringAfterLast('/').substringAfterLast(':')
        var kids = list(rootId)
        kids.firstOrNull { it.isDir && it.name == "models" }?.let { rootId = it.id; rootName = it.name; kids = list(it.id) }

        // One model folder picked directly (has .onnx files): import it under its own name.
        val targets: List<Pair<String, String>> =
            if (kids.any { !it.isDir && it.name.endsWith(".onnx") }) listOf(rootId to rootName)
            else kids.filter { it.isDir }.map { it.id to it.name }
        require(targets.isNotEmpty()) { "No model folders found there" }

        total = targets.sumOf { size(it.first) }
        val free = modelsDir.apply { mkdirs() }.usableSpace
        require(free > total + (200L shl 20)) { "Not enough space: the models need ${total / 1_000_000} MB and ${free / 1_000_000} MB is free" }
        targets.forEach { (id, name) -> copyDir(id, File(modelsDir, name)) }
        return targets.map { it.second }
    }

    private fun list(docId: String): List<Entry> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val cols = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE)
        val out = ArrayList<Entry>()
        cr.query(uri, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                // A name is used as a file name here, so it must not climb out of the models folder.
                if (name.isEmpty() || name == "." || name == ".." || '/' in name || '\\' in name) continue
                out += Entry(c.getString(0), name, c.getString(2) == Document.MIME_TYPE_DIR, if (c.isNull(3)) 0 else c.getLong(3))
            }
        }
        return out
    }

    private fun size(docId: String): Long = list(docId).sumOf { if (it.isDir) size(it.id) else it.size }

    private fun copyDir(docId: String, dest: File) {
        dest.mkdirs()
        for (e in list(docId)) {
            if (e.isDir) { copyDir(e.id, File(dest, e.name)); continue }
            val out = File(dest, e.name)
            if (out.isFile && out.length() == e.size) { copied += e.size; continue }   // already there
            val part = File(dest, e.name + ".part")
            cr.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, e.id))!!.use { input ->
                part.outputStream().use { o ->
                    val buf = ByteArray(1 shl 20)
                    var lastReport = 0L
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        o.write(buf, 0, n); copied += n
                        if (copied - lastReport > 16L shl 20) { lastReport = copied; report(dest.name) }
                    }
                }
            }
            out.delete()
            check(part.renameTo(out)) { "Could not save ${e.name}" }
        }
        report(dest.name)
    }

    private fun report(name: String) {
        val pct = if (total > 0) copied * 100 / total else 100
        progress("Copying $name… $pct% (${copied shr 20} of ${total shr 20} MB)")
    }
}

