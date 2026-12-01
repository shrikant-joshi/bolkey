package me.itishri.bolkey

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.math.sqrt

/**
 * Records 16 kHz mono audio on its own thread until stop() or cancel().
 * [onLevel] gets a 0..1 loudness value about 10 times a second (from the record thread).
 */
class Recorder(private val onLevel: (Float) -> Unit) {
    private val chunk = SAMPLE_RATE / 10
    private val maxSamples = SAMPLE_RATE * MAX_SECONDS
    private var thread: Thread? = null
    @Volatile private var running = false
    private val parts = ArrayList<FloatArray>()
    /** Set when the 2-minute limit is reached, so the keyboard can stop listening. */
    @Volatile var full = false
    /** Set if the mic stopped delivering audio (another app took it, or it failed). */
    @Volatile var lost = false
    private var total = 0

    /** Returns false if the mic could not start (no permission, or another app holds it). */
    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), chunk * 4),
            )
        } catch (e: Exception) { return false }
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); return false }
        rec.startRecording()
        if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) { rec.release(); return false }
        synchronized(parts) { parts.clear(); total = 0 }
        running = true
        thread = Thread({
            val shorts = ShortArray(chunk)
            try {
                while (running) {
                    val n = rec.read(shorts, 0, chunk)
                    if (n < 0) { running = false; lost = true; break }   // mic taken away (call, other app)
                    if (n == 0) continue
                    val f = FloatArray(n) { shorts[it] / 32768f }
                    var sum = 0.0
                    for (x in f) sum += x * x
                    onLevel((sqrt(sum / n) * 8).toFloat().coerceIn(0f, 1f))
                    synchronized(parts) {
                        if (total < maxSamples) { parts.add(f); total += n } else full = true
                    }
                }
            } catch (e: Throwable) {
                lost = true
            } finally {
                runCatching { rec.stop() }; runCatching { rec.release() }
            }
        }, "bolkey-mic").also { it.start() }
        return true
    }

    val seconds get() = synchronized(parts) { total } / SAMPLE_RATE.toFloat()

    /** Seconds recorded since the last drain(). */
    val pendingSeconds get() = synchronized(parts) { total } / SAMPLE_RATE.toFloat()

    /** Stop and return everything recorded since the last drain(). */
    fun stop(): FloatArray {
        running = false
        thread?.join(400); thread = null   // the mic thread ends within one 100 ms chunk
        return drain()
    }

    /** Hand over what has been recorded so far and keep recording. Used to write long dictations in pieces. */
    fun drain(): FloatArray {
        full = false
        return synchronized(parts) {
            val out = FloatArray(total)
            var i = 0
            for (p in parts) { p.copyInto(out, i); i += p.size }
            parts.clear(); total = 0
            out
        }
    }

    fun cancel() { stop() }

    companion object { const val MAX_SECONDS = 120 }
}
