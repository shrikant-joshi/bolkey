package me.itishri.bolkey

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File

/**
 * Hands the crash report file to the app the user picks in the share sheet, read-only, and only
 * for that share (the Intent grants the read). Not exported: no other app can ask for anything.
 */
class ReportProvider : ContentProvider() {
    companion object {
        /** Folder in app cache that holds the report being shared. */
        const val DIR = "reports"
        private fun authority(ctx: Context) = ctx.packageName + ".reports"
        fun uri(ctx: Context, name: String): Uri = Uri.Builder().scheme("content").authority(authority(ctx)).appendPath(name).build()
    }

    /** The file for [uri], only if it is directly inside the reports folder. */
    private fun file(uri: Uri): File? {
        val ctx = context ?: return null
        val name = uri.lastPathSegment ?: return null
        if (uri.pathSegments.size != 1 || name.contains('/') || name.startsWith(".")) return null
        return File(File(ctx.cacheDir, DIR), name).takeIf { it.isFile }
    }

    override fun onCreate() = true
    override fun getType(uri: Uri) = "text/plain"

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        require(mode == "r") { "Read only" }
        val f = file(uri) ?: throw java.io.FileNotFoundException(uri.toString())
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val f = file(uri) ?: return null
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(cols).apply {
            addRow(cols.map { c -> when (c) { OpenableColumns.DISPLAY_NAME -> f.name; OpenableColumns.SIZE -> f.length(); else -> null } })
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}
