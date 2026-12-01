package me.itishri.bolkey

/**
 * Where this user's thumb lands on each letter key, measured from the key's centre as a fraction
 * of the key's width and height. Made by calibration (typing a sentence a few times) and, only if
 * the user turns it on, nudged by normal typing. Only these numbers are kept, never the text.
 */
class TapMap(private val prefs: Prefs) {
    private val off = HashMap<Char, FloatArray>()
    private var unsaved = 0
    /** What was in prefs when loaded: a new calibration since then wins over our learning. */
    private var stored = prefs.tapMap

    init { off.putAll(decode(stored)) }

    val calibrated get() = off.isNotEmpty()

    /** Offset for [c], or the average of all keys for one with no data (Shift, space, digits). */
    fun offset(c: Char?): FloatArray? = c?.let { off[it] } ?: mean()

    private fun mean(): FloatArray? {
        if (off.isEmpty()) return null
        return floatArrayOf(off.values.map { it[0] }.average().toFloat(), off.values.map { it[1] }.average().toFloat())
    }

    /** A tap on [c] that the user kept: move that key's centre a little toward it. */
    fun learn(c: Char, fx: Float, fy: Float) {
        val o = off[c] ?: mean() ?: floatArrayOf(0f, 0f)
        off[c] = floatArrayOf(clampX(o[0] + RATE * (fx - o[0])), clampY(o[1] + RATE * (fy - o[1])))
        if (++unsaved >= 20) save()
    }

    fun save() {
        if (unsaved == 0 || prefs.tapMap != stored) return
        stored = encode(off); prefs.tapMap = stored; unsaved = 0
    }

    companion object {
        private const val RATE = 0.04f
        fun clampX(v: Float) = v.coerceIn(-0.45f, 0.45f)
        fun clampY(v: Float) = v.coerceIn(-0.45f, 0.6f)

        /** Weighted average of calibration samples: (letter, fx, fy, weight). Later rounds weigh more. */
        fun fromSamples(samples: List<Sample>): Map<Char, FloatArray> =
            samples.groupBy { it.c }.mapValues { (_, s) ->
                val w = s.sumOf { it.w.toDouble() }.toFloat()
                floatArrayOf(clampX(s.sumOf { (it.fx * it.w).toDouble() }.toFloat() / w), clampY(s.sumOf { (it.fy * it.w).toDouble() }.toFloat() / w))
            }

        fun encode(m: Map<Char, FloatArray>) = m.entries.sortedBy { it.key }.joinToString(";") { "${it.key}:${"%.3f".format(java.util.Locale.ROOT, it.value[0])},${"%.3f".format(java.util.Locale.ROOT, it.value[1])}" }

        fun decode(s: String): Map<Char, FloatArray> = s.split(';').mapNotNull { e ->
            val p = e.split(':', ','); if (p.size != 3 || p[0].length != 1) return@mapNotNull null
            val x = p[1].toFloatOrNull() ?: return@mapNotNull null; val y = p[2].toFloatOrNull() ?: return@mapNotNull null
            p[0][0] to floatArrayOf(x, y)
        }.toMap()
    }

    data class Sample(val c: Char, val fx: Float, val fy: Float, val w: Float)
}
