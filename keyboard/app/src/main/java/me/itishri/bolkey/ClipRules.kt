package me.itishri.bolkey

/**
 * How long copied texts stay. Each copy has a time (when it was copied, or last pasted from Bolkey).
 * [KEPT] means it never clears by itself: texts Bolkey put there so nothing is lost (a dictation
 * whose text box was gone, the original of a clean-up). Pinned items live in their own list.
 */
object ClipRules {
    const val KEPT = 0L

    class Result(val clips: List<String>, val times: Map<String, Long>, val gone: List<String>)

    /** Drop copies older than [keepMs] (0 = keep all). One with no time yet (from an older Bolkey) starts its clock now. */
    fun prune(clips: List<String>, times: Map<String, Long>, now: Long, keepMs: Long): Result {
        // A time in the future (the phone's clock was moved back) also starts again from now.
        val t = clips.associateWith { c -> (times[c] ?: now).let { if (it > now) now else it } }
        val (gone, left) = clips.partition { keepMs > 0 && t[it] != KEPT && now - t.getValue(it) >= keepMs }
        return Result(left, left.associateWith { t.getValue(it) }, gone)
    }

    /** The newest text the user copied that is still there, for the suggestion row ([clips] is newest first). */
    fun fresh(clips: List<String>, times: Map<String, Long>): String? =
        clips.firstOrNull { (times[it] ?: KEPT) != KEPT }

    /** Milliseconds until the next copy clears, or null when none will. */
    fun nextIn(times: Map<String, Long>, now: Long, keepMs: Long): Long? =
        if (keepMs <= 0) null else times.values.filter { it != KEPT }.minOrNull()?.let { (it + keepMs - now).coerceAtLeast(0) }
}
