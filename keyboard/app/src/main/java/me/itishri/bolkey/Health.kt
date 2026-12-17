package me.itishri.bolkey

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Problem reports. Android keeps a short history of why the app last stopped (freeze, crash,
 * out of memory), with a thread dump for freezes. Bolkey reads it on request and can save it
 * to Downloads so it can be shared. Nothing is sent anywhere.
 */
object Health {
    private const val CRASH_LOG = "crash-log.txt"

    /**
     * Keep the stack trace of any crash in a small file, then let Android handle the crash as usual.
     * Android's own exit history does not include Java stack traces, so this fills the gap.
     */
    fun installCrashLog(ctx: Context) {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        if (prev is CrashLogger) return
        Thread.setDefaultUncaughtExceptionHandler(CrashLogger(java.io.File(ctx.applicationContext.filesDir, CRASH_LOG), prev))
    }

    private class CrashLogger(private val file: java.io.File, private val prev: Thread.UncaughtExceptionHandler?) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(t: Thread, e: Throwable) {
            runCatching {
                val old = if (file.isFile) file.readText().takeLast(60_000) else ""
                val sw = java.io.StringWriter(); e.printStackTrace(java.io.PrintWriter(sw))
                file.writeText(old + "== ${Date()} on thread ${t.name}\n$sw\n")
            }
            prev?.uncaughtException(t, e)
        }
    }

    private val BAD = setOf(
        ApplicationExitInfo.REASON_ANR, ApplicationExitInfo.REASON_CRASH,
        ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_LOW_MEMORY,
    )

    /** Recent freezes and crashes, newest first. Empty before Android 11. */
    fun problems(ctx: Context): List<ApplicationExitInfo> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        val am = ctx.getSystemService(ActivityManager::class.java) ?: return emptyList()
        return runCatching { am.getHistoricalProcessExitReasons(ctx.packageName, 0, 16) }.getOrDefault(emptyList())
            .filter { it.reason in BAD }
    }

    @android.annotation.SuppressLint("NewApi")   // only given items from problems(), which is empty before Android 11
    fun describe(e: ApplicationExitInfo): String {
        val kind = when (e.reason) {
            ApplicationExitInfo.REASON_ANR -> "Stopped responding"
            ApplicationExitInfo.REASON_CRASH -> "Crashed"
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "Crashed in the speech engine"
            ApplicationExitInfo.REASON_LOW_MEMORY -> "Closed by Android to free memory"
            else -> "Stopped"
        }
        return "$kind, ${time(e.timestamp)}"
    }

    private fun time(ms: Long) = SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(ms))

    /**
     * The whole report as plain text: app version, phone model, Android version, free memory,
     * Android's list of recent stops (with the thread dump for freezes) and the saved crash stack
     * traces. This exact text is what Share and Save hand over, and what the Crash log screen shows.
     */
    fun report(ctx: Context): String {
        val version = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
        val sb = StringBuilder()
        sb.append("Bolkey $version on ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}\n")
        runCatching {
            val mem = ActivityManager.MemoryInfo().also { ctx.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
            sb.append("Phone memory: ${mem.availMem / 1_000_000} MB free of ${mem.totalMem / 1_000_000} MB\n")
        }
        sb.append('\n')
        val list = problems(ctx)
        sb.append("== Recent stops recorded by Android (newest first)\n")
        if (list.isEmpty()) sb.append("None.\n")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) for (e in list) {
            sb.append("-- ${describe(e)}\n")
            sb.append("reason=${e.reason} status=${e.status} importance=${e.importance} pss=${e.pss / 1000} MB rss=${e.rss / 1000} MB\n")
            e.description?.let { sb.append("description: $it\n") }
            // Freezes come with a plain-text thread dump. Native crashes come with a binary file: left out.
            if (e.reason == ApplicationExitInfo.REASON_ANR) runCatching {
                e.traceInputStream?.bufferedReader()?.use { r ->
                    val trace = CharArray(400_000); val n = r.read(trace).coerceAtLeast(0)
                    sb.append(trace, 0, n).append('\n')
                }
            }
            sb.append('\n')
        }
        sb.append("== Crash stack traces saved by Bolkey (newest last)\n")
        val log = crashFile(ctx)
        sb.append(if (log.isFile && log.length() > 0) log.readText() else "None.\n")
        return sb.toString()
    }

    private fun crashFile(ctx: Context) = java.io.File(ctx.filesDir, CRASH_LOG)

    /** Crashes Bolkey saved itself (each starts with "== "). */
    fun savedCrashes(ctx: Context): Int = crashFile(ctx).takeIf { it.isFile }?.useLines { l -> l.count { it.startsWith("== ") } } ?: 0

    /** Delete the saved stack traces. Android's own list of stops cannot be cleared; old ones drop off by themselves. */
    fun clear(ctx: Context) { crashFile(ctx).delete() }

    private fun fileName() = "bolkey-report-${SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())}.txt"

    /** Write a plain-text report to Downloads. Returns the file name, or null if it failed. */
    fun save(ctx: Context): String? = runCatching {
        val text = report(ctx)
        val name = fileName()
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "text/plain")
        }
        val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
        ctx.contentResolver.openOutputStream(uri)!!.use { it.write(text.toByteArray()) }
        name
    }.getOrNull()

    /**
     * A share-sheet intent for the report, as a text file attachment. Nothing is sent until the user
     * picks an app and sends it there. The file lives in app cache and only the picked app may read it.
     */
    fun shareIntent(ctx: Context): android.content.Intent {
        val dir = java.io.File(ctx.cacheDir, ReportProvider.DIR).apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }   // only the newest report is kept
        val f = java.io.File(dir, fileName()).apply { writeText(report(ctx)) }
        val uri = ReportProvider.uri(ctx, f.name)
        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(android.content.Intent.EXTRA_SUBJECT, "Bolkey problem report")
            putExtra(android.content.Intent.EXTRA_STREAM, uri)
            clipData = android.content.ClipData.newRawUri(f.name, uri)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return android.content.Intent.createChooser(send, "Share the crash log")
    }
}
