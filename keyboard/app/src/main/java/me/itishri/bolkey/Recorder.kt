package me.itishri.bolkey

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.math.sqrt

/**
 * Records mono audio on its own thread until stop() or cancel(). The models always get 16 kHz.
 * [rate] is what the mic records at: 16 kHz, or 48 kHz for Quick Note's High audio quality (then a
 * 16 kHz copy is made for the model). [onPcm] gets every raw block at [rate] (for saving the audio).
 * [onLevel] gets a 0..1 loudness value about 10 times a second (from the record thread).
 */
class Recorder(
    private val rate: Int = SAMPLE_RATE,
    private val onPcm: ((ShortArray, Int) -> Unit)? = null,
    private val onLevel: (Float) -> Unit,
) {
    private val chunk = rate / 10
    private val down = if (rate == SAMPLE_RATE) null else Downsampler(rate / SAMPLE_RATE)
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
                    onPcm?.invoke(shorts, n)
                    val raw = FloatArray(n) { shorts[it] / 32768f }
                    var sum = 0.0
                    for (x in raw) sum += x * x
                    onLevel((sqrt(sum / n) * 8).toFloat().coerceIn(0f, 1f))
                    val f = down?.process(raw) ?: raw
                    synchronized(parts) {
                        if (total < maxSamples) { parts.add(f); total += f.size } else full = true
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

/**
 * Makes 16 kHz from a higher rate that is a whole multiple of it (48 kHz -> factor 3): a low-pass
 * filter (windowed sinc, cut at 7.2 kHz) so nothing above 8 kHz folds back, then every [factor]-th
 * sample. Keeps its state between blocks, so pieces join without clicks.
 */
class Downsampler(private val factor: Int) {
    private val taps: FloatArray = run {
        val n = 16 * factor + 1
        val fc = 0.45 / factor   // cut-off as a fraction of the input rate
        val m = (n - 1) / 2.0
        val h = DoubleArray(n) { i ->
            val x = i - m
            val sinc = if (x == 0.0) 2 * fc else kotlin.math.sin(2 * Math.PI * fc * x) / (Math.PI * x)
            sinc * (0.54 - 0.46 * kotlin.math.cos(2 * Math.PI * i / (n - 1)))   // Hamming window
        }
        val sum = h.sum()
        FloatArray(n) { (h[it] / sum).toFloat() }
    }
    private val hist = FloatArray(taps.size - 1)
    private var phase = 0

    fun process(input: FloatArray): FloatArray {
        val buf = hist + input
        val out = ArrayList<Float>(input.size / factor + 1)
        var i = phase
        while (i < input.size) {
            var acc = 0f
            for (k in taps.indices) acc += taps[k] * buf[i + k]
            out.add(acc); i += factor
        }
        phase = i - input.size
        buf.copyInto(hist, 0, buf.size - hist.size, buf.size)
        return out.toFloatArray()
    }
}
