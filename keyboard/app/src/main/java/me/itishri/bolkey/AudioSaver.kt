package me.itishri.bolkey

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Saves the mic audio of a Quick Note as AAC while you talk.
 *
 * It writes an ADTS stream (.aac): every frame stands alone, so if Android kills Bolkey mid-note,
 * the file on disk still plays up to the last frame. When the note ends, [toM4a] repacks it (no
 * re-encoding) as .m4a, which Obsidian plays on every platform.
 */
class AudioSaver(val file: File, private val rate: Int, bitRate: Int) {
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    private val out = BufferedOutputStream(FileOutputStream(file))
    private val info = MediaCodec.BufferInfo()
    private val freqIndex = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000).indexOf(rate)
    @Volatile private var closed = false

    init {
        require(freqIndex >= 0) { "Unsupported rate $rate" }
        val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, rate / 5 * 2)
        }
        codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
    }

    /** Called from the mic thread with each raw block. */
    @Synchronized fun write(pcm: ShortArray, n: Int) {
        if (closed) return
        try {
            var off = 0
            while (off < n) {
                val i = codec.dequeueInputBuffer(10_000)
                if (i < 0) { drain(); continue }
                val buf = codec.getInputBuffer(i)!!.apply { clear(); order(ByteOrder.LITTLE_ENDIAN) }
                val count = minOf(n - off, buf.remaining() / 2)
                buf.asShortBuffer().put(pcm, off, count)
                codec.queueInputBuffer(i, 0, count * 2, 0, 0)
                off += count
                drain()
            }
        } catch (e: Exception) { abandon() }
    }

    /** End the stream and close the file. Safe to call twice. */
    @Synchronized fun finish() {
        if (closed) return
        try {
            val i = codec.dequeueInputBuffer(50_000)
            if (i >= 0) codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            val until = System.currentTimeMillis() + 2000
            while (System.currentTimeMillis() < until && !drain(eos = true)) { /* wait for the last frames */ }
        } catch (_: Exception) { }
        abandon()
    }

    private fun abandon() {
        closed = true
        runCatching { codec.stop() }; runCatching { codec.release() }
        runCatching { out.flush() }; runCatching { out.close() }
    }

    /** Write out every finished frame. Returns true once the end of the stream came out. */
    private fun drain(eos: Boolean = false): Boolean {
        while (true) {
            val o = codec.dequeueOutputBuffer(info, if (eos) 10_000 else 0)
            if (o < 0) return false
            val done = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                val buf: ByteBuffer = codec.getOutputBuffer(o)!!
                val frame = ByteArray(info.size)
                buf.position(info.offset); buf.get(frame)
                out.write(adts(frame.size)); out.write(frame)
            }
            codec.releaseOutputBuffer(o, false)
            if (done) { out.flush(); return true }
        }
    }

    private fun adts(len: Int): ByteArray {
        val full = len + 7
        val profile = 2 // AAC LC
        val chan = 1
        return byteArrayOf(
            0xFF.toByte(), 0xF1.toByte(),
            (((profile - 1) shl 6) + (freqIndex shl 2) + (chan shr 2)).toByte(),
            (((chan and 3) shl 6) + (full shr 11)).toByte(),
            ((full and 0x7FF) shr 3).toByte(),
            (((full and 7) shl 5) + 0x1F).toByte(),
            0xFC.toByte(),
        )
    }

    companion object {
        /** Repack an ADTS .aac file as .m4a without re-encoding. Returns false if Android could not. */
        fun toM4a(aac: File, m4a: File): Boolean = runCatching {
            val ex = MediaExtractor().apply { setDataSource(aac.path) }
            try {
                if (ex.trackCount < 1) return false
                ex.selectTrack(0)
                val mux = MediaMuxer(m4a.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                try {
                    val track = mux.addTrack(ex.getTrackFormat(0))
                    mux.start()
                    val buf = ByteBuffer.allocate(64 * 1024)
                    val info = MediaCodec.BufferInfo()
                    var samples = 0
                    while (true) {
                        val n = ex.readSampleData(buf, 0)
                        if (n < 0) break
                        info.set(0, n, ex.sampleTime, if (ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                        mux.writeSampleData(track, buf, info)
                        samples++
                        ex.advance()
                    }
                    mux.stop()
                    samples > 0
                } finally { runCatching { mux.release() } }
            } finally { ex.release() }
        }.getOrDefault(false)
    }
}
