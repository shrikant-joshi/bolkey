package me.itishri.bolkey

import android.app.DownloadManager
import android.content.Context
import java.io.File

/**
 * Removes what features that are gone left on the phone, once per install.
 * Sorting (GLiNER2.5 on LiteRT, 0.7.7 to 0.7.14) downloaded about 1.2 GB of model files.
 */
object Retired {
    private const val DONE_KEY = "retiredSorting"
    /** The model folders and download ids Sorting used (catalog "sorters" parts). */
    private val SORTER_DIRS = listOf("gliner25-decide", "gliner25-small")

    /** Call at start-up. Runs at most once; the delete runs off the main thread. */
    fun cleanUp(ctx: Context) {
        val sp = ctx.getSharedPreferences("bolkey", Context.MODE_PRIVATE)
        if (sp.getBoolean(DONE_KEY, false)) return
        sp.edit().putBoolean(DONE_KEY, true).remove("sortModel").remove("sortGpu").apply()
        val app = ctx.applicationContext
        Thread { removeSorting(app) }.start()
    }

    private fun removeSorting(ctx: Context) {
        runCatching {
            val dl = ctx.getSharedPreferences("bolkey-downloads", Context.MODE_PRIVATE)
            val ids = SORTER_DIRS.flatMap { id -> dl.getString(id, "").orEmpty().split(",").mapNotNull { it.toLongOrNull() } }
            if (ids.isNotEmpty()) ctx.getSystemService(DownloadManager::class.java)?.remove(*ids.toLongArray())
            dl.edit().apply { SORTER_DIRS.forEach { remove(it) } }.apply()
        }
        val root = EngineHub(ctx).appModelsDir
        SORTER_DIRS.forEach { runCatching { File(root, it).deleteRecursively() } }
    }
}
