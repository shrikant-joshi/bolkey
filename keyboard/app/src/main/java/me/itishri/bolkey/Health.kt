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

    /** Write a plain-text report to Downloads. Returns the file name, or null if it failed. */
    fun save(ctx: Context): String? = runCatching {
        val version = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
        val sb = StringBuilder()
        sb.append("Bolkey $version on ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}\n")
        val mem = ActivityManager.MemoryInfo().also { ctx.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        sb.append("Phone memory: ${mem.availMem / 1_000_000} MB free of ${mem.totalMem / 1_000_000} MB\n\n")
        val list = problems(ctx)
        if (list.isEmpty()) sb.append("No freezes or crashes recorded.\n")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) for (e in list) {
            sb.append("== ${describe(e)}\n")
            sb.append("reason=${e.reason} status=${e.status} importance=${e.importance} pss=${e.pss / 1000} MB rss=${e.rss / 1000} MB\n")
            e.description?.let { sb.append("description: $it\n") }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) runCatching {
                e.traceInputStream?.bufferedReader()?.use { r ->
                    val trace = CharArray(400_000); val n = r.read(trace).coerceAtLeast(0)
                    sb.append(trace, 0, n).append('\n')
                }
            }
            sb.append('\n')
        }
        val log = java.io.File(ctx.filesDir, CRASH_LOG)
        sb.append("== Crash stack traces (newest last)\n")
        sb.append(if (log.isFile) log.readText() else "None saved yet. They are saved from version 0.2.7 on.\n")
        val name = "bolkey-report-${SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())}.txt"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "text/plain")
        }
        val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
        ctx.contentResolver.openOutputStream(uri)!!.use { it.write(sb.toString().toByteArray()) }
        name
    }.getOrNull()
}
