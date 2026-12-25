package me.itishri.bolkey

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.widget.TextView

/** A key: centered label or icon, plus an optional small hint in the top-right corner. */
class KeyView(ctx: Context, private val pal: Palette) : TextView(ctx) {
    var hint: String? = null
        set(v) { field = v; invalidate() }
    var icon: Drawable? = null
        set(v) { field = v?.mutate(); invalidate() }
    /** Shift, backspace and the like: a tap on their top edge goes to the letter above. */
    var lowPriority = false
    var iconTint: Int = pal.text
        set(v) { field = v; invalidate() }
    /** A short word under the icon, e.g. the typing language on the globe key. */
    var badge: String? = null
        set(v) { field = v; invalidate() }

    /** The main key (Enter): takes the theme's action colour, in themes that have one. */
    fun primary() = apply { if (pal.theme.fillEnter) { background = pal.keyBg(pal.action); iconTint = pal.onAction } }

    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = pal.dp(10).toFloat()
        isFakeBoldText = true
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.RIGHT
        textSize = pal.dp(10).toFloat()
    }

    /** Show [res] as the key's icon, with [desc] for screen readers. */
    fun setIcon(res: Int, desc: String, tint: Int = pal.text) {
        icon = context.getDrawable(res); iconTint = tint; contentDescription = desc; text = ""
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val b = badge
        icon?.let { d ->
            // With a badge: a smaller icon, raised, and the badge under it.
            val s = pal.dp(if (b == null) 22 else 17)
            val gap = pal.dp(1); val bh = if (b == null) 0 else gap + badgePaint.textSize.toInt()
            val l = (width - s) / 2; val t = (height - s - bh) / 2
            d.setBounds(l, t, l + s, t + s)
            d.setTint(iconTint)
            d.draw(c)
            if (b != null) {
                badgePaint.color = iconTint
                c.drawText(b, width / 2f, (t + s + gap).toFloat() - badgePaint.ascent(), badgePaint)
            }
        }
        hint?.let { h ->
            hintPaint.color = pal.muted
            c.drawText(h, width - pal.dp(6).toFloat(), pal.dp(5) + hintPaint.textSize, hintPaint)
        }
    }
}
