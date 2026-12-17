package me.itishri.bolkey

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * The big round mic. No live text by design: while listening it shows slow, soft rings
 * that breathe and swell a little with your voice. While decoding, a thin arc turns.
 */
class MicButton(ctx: Context, private val pal: Palette) : View(ctx) {
    enum class State { IDLE, LISTENING, BUSY, DISABLED }

    var state = State.IDLE
        // Keep the screen on while listening or writing down, so a screen timeout never cuts a dictation.
        set(v) {
            val was = field
            field = v
            contentDescription = when (v) {
                State.IDLE -> "Microphone. Tap to talk."
                State.LISTENING -> "Listening. Tap to stop."
                State.BUSY -> "Writing it down."
                State.DISABLED -> "Microphone off: no voice model."
            }
            // Screen readers: say when listening starts and stops (the status line says the rest).
            if (was != v && (v == State.LISTENING || was == State.LISTENING)) announceForAccessibility(if (v == State.LISTENING) "Listening" else "Stopped listening")
            keepScreenOn = v == State.LISTENING || v == State.BUSY; invalidate()
        }

    init { contentDescription = "Microphone. Tap to talk." }

    private var level = 0f      // smoothed 0..1
    @Volatile private var target = 0f
    private val start = System.nanoTime()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val oval = RectF()

    /** Called from any thread with the latest mic loudness. */
    fun setLevel(v: Float) { target = v }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f
        val r = min(width, height) * 0.26f
        val t = (System.nanoTime() - start) / 1e9

        if (state == State.LISTENING) {
            level += (target - level) * 0.08f   // heavy smoothing keeps it calm
            for (i in 0 until 3) {
                val phase = ((t / 2.4 + i / 3.0) % 1.0).toFloat()   // one slow wave every 2.4 s
                val rr = r * (1f + phase * (0.55f + level * 0.5f))
                ring.color = pal.accent
                ring.alpha = ((1f - phase) * 110).toInt()
                ring.strokeWidth = pal.dp(2).toFloat()
                c.drawCircle(cx, cy, rr, ring)
            }
            val breathe = 1f + 0.03f * sin(t * 2 * PI / 2.4).toFloat() + level * 0.06f
            fill.color = pal.accent
            c.drawCircle(cx, cy, r * breathe, fill)
        } else {
            fill.color = when (state) { State.DISABLED -> pal.keyAlt; State.BUSY -> pal.keyAlt; else -> pal.accent }
            c.drawCircle(cx, cy, r, fill)
        }

        if (state == State.BUSY) {
            ring.color = pal.accent; ring.alpha = 255; ring.strokeWidth = pal.dp(3).toFloat()
            val rr = r * 1.18f
            oval.set(cx - rr, cy - rr, cx + rr, cy + rr)
            c.drawArc(oval, ((t * 270) % 360).toFloat(), 90f, false, ring)
        }

        drawMic(c, cx, cy, r, if (state == State.IDLE || state == State.LISTENING) pal.onAccent else pal.muted)
        if (state == State.LISTENING || state == State.BUSY) postInvalidateOnAnimation()
    }

    private fun drawMic(c: Canvas, cx: Float, cy: Float, r: Float, color: Int) {
        glyph.color = color
        glyph.strokeWidth = r * 0.09f
        val w = r * 0.22f; val h = r * 0.62f
        // capsule
        oval.set(cx - w, cy - h * 0.75f, cx + w, cy + h * 0.25f)
        c.drawRoundRect(oval, w, w, glyph)
        // cradle
        val cw = r * 0.38f
        oval.set(cx - cw, cy - h * 0.35f, cx + cw, cy + h * 0.45f)
        c.drawArc(oval, 0f, 180f, false, glyph)
        // stem and base
        c.drawLine(cx, cy + h * 0.45f, cx, cy + h * 0.68f, glyph)
        c.drawLine(cx - w, cy + h * 0.68f, cx + w, cy + h * 0.68f, glyph)
    }
}
