package me.itishri.bolkey

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.File

/**
 * Where Quick Notes are saved. The folder the user picked (Android's folder picker, access to that
 * one folder only), or else Bolkey's own folder (Android/data/<app>/files/Notes) until they pick one.
 * Audio goes in an "audio" folder inside it.
 */
class NoteStore(private val ctx: Context) {
    private val prefs = Prefs(ctx)
    private val tree: Uri? = prefs.notesFolder?.let(Uri::parse)?.takeIf { u ->
        ctx.contentResolver.persistedUriPermissions.any { it.uri == u && it.isWritePermission }
    }
    private val local = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "Notes")

    /** True when the user picked a folder (and Bolkey may still write there). */
    val picked get() = tree != null

    /** Short name of the folder, for the settings screen. */
    fun describe(): String = tree?.let { DocumentsContract.getTreeDocumentId(it).substringAfter(':').ifEmpty { "Phone storage" } }
        ?: "Not chosen yet. Bolkey asks the first time you save a note."

    /** A note being written. Keeps its file and rewrites it as more text arrives. */
    inner class Note(val base: String) {
        private var doc: Uri? = null
        private var file: File? = null

        fun write(content: String) = runCatching {
            if (tree != null) {
                val d = doc ?: create(rootDoc(), "$base.md", "text/markdown").also { doc = it }
                ctx.contentResolver.openOutputStream(d, "wt")!!.use { it.write(content.toByteArray()) }
            } else {
                val f = file ?: File(local.apply { mkdirs() }, "$base.md").also { file = it }
                f.writeText(content)
            }
        }.isSuccess

        /** Copy a finished audio file into the audio folder. */
        fun saveAudio(src: File, name: String, mime: String) = runCatching {
            if (tree != null) {
                val dir = child(rootDoc(), "audio") ?: DocumentsContract.createDocument(
                    ctx.contentResolver, rootDoc(), DocumentsContract.Document.MIME_TYPE_DIR, "audio")!!
                val d = create(dir, name, mime)
                ctx.contentResolver.openOutputStream(d, "w")!!.use { o -> src.inputStream().use { it.copyTo(o) } }
            } else {
                src.copyTo(File(File(local, "audio").apply { mkdirs() }, name), overwrite = true)
            }
        }.isSuccess
    }

    /** Pick a name not used yet: "base", then "base 2", "base 3"... */
    fun unique(base: String): String {
        var n = 1
        while (exists("${name(base, n)}.md")) n++
        return name(base, n)
    }

    private fun name(base: String, n: Int) = if (n == 1) base else "$base $n"

    private fun exists(fileName: String): Boolean =
        if (tree != null) child(rootDoc(), fileName) != null else File(local, fileName).exists()

    private fun rootDoc(): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    // Always "octet-stream": with a typed MIME some folder providers add their own extension
    // (".md.txt"). With octet-stream they keep the name as given and read the type from it.
    @Suppress("UNUSED_PARAMETER")
    private fun create(parent: Uri, name: String, mime: String): Uri =
        DocumentsContract.createDocument(ctx.contentResolver, parent, "application/octet-stream", name) ?: error("Could not create $name")

    /** Find a child of [parent] by display name. */
    private fun child(parent: Uri, name: String): Uri? {
        val t = tree ?: return null
        val kids = DocumentsContract.buildChildDocumentsUriUsingTree(t, DocumentsContract.getDocumentId(parent))
        ctx.contentResolver.query(kids, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            while (c.moveToNext()) if (c.getString(1) == name) return DocumentsContract.buildDocumentUriUsingTree(t, c.getString(0))
        }
        return null
    }
}
