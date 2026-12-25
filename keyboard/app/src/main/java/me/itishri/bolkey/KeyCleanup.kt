package me.itishri.bolkey

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** The newest copied text, in the top bar while no words are suggested. Tap to paste it. */
class ClipChip(ctx: Context, pal: Palette) : TextView(ctx) {
    init {
        textSize = 14f; setTextColor(pal.text); maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_VERTICAL
        // The pill is drawn a little smaller; the whole bar height (48 dp) stays the touch target.
        background = android.graphics.drawable.InsetDrawable(pal.keyBg(pal.keyAlt), 0, pal.dp(5), 0, pal.dp(5))
        val icon = ctx.getDrawable(R.drawable.ic_content_paste)!!.mutate().apply { setTint(pal.muted); setBounds(0, 0, pal.dp(16), pal.dp(16)) }
        setCompoundDrawablesRelative(icon, null, null, null); compoundDrawablePadding = pal.dp(6)
        setPadding(pal.dp(10), 0, pal.dp(10), 0)
        visibility = View.GONE
    }

    /** Show the start of [clip] on one line. */
    fun show(clip: String) {
        val t = clip.trim().take(60).replace(Regex("\\s+"), " ")
        if (text.toString() != t) { text = t; contentDescription = "Paste: $t" }
    }
}

/**
 * The top bar's icons, in one row that scrolls sideways when they do not all fit. When they fit,
 * they share the width evenly, as before. Each icon is at least [minWidth] wide, so it stays easy to hit.
 * When some icons are hidden, that edge fades and shows a small chevron in [hintColor].
 */
class ToolRow(ctx: Context, private val minWidth: Int, private val margin: Int, hintColor: Int) : HorizontalScrollView(ctx) {
    val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
    private val density = ctx.resources.displayMetrics.density
    private val chevronPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = hintColor; style = Paint.Style.STROKE; strokeWidth = 1.75f * density
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val chevron = Path()

    init {
        isHorizontalScrollBarEnabled = false
        isHorizontalFadingEdgeEnabled = true   // a soft edge says "more this way"
        setFadingEdgeLength((minWidth * 0.7f).toInt())
        overScrollMode = OVER_SCROLL_NEVER
        addView(row, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
    }

    /** No top or bottom margin: the whole bar height (48 dp) is the touch target. */
    fun add(v: View) = row.addView(v, LinearLayout.LayoutParams(minWidth, LinearLayout.LayoutParams.MATCH_PARENT).apply { setMargins(margin, 0, margin, 0) })

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED) {
            val room = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
            val shown = (0 until row.childCount).map(row::getChildAt).filter { it.visibility != View.GONE }
            if (shown.isNotEmpty()) {
                val each = maxOf(minWidth, room / shown.size - 2 * margin)
                shown.forEach { (it.layoutParams as LinearLayout.LayoutParams).width = each }
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    /** Drawn after the fading edge, so the chevron itself does not fade. Only on a side that has hidden icons. */
    override fun draw(canvas: Canvas) {
        super.draw(canvas)
        val left = canScrollHorizontally(-1)
        val right = canScrollHorizontally(1)
        if (!left && !right) return
        val cy = height / 2f
        val half = 4f * density      // half the chevron's height
        val depth = 3f * density     // how far the point sticks out
        val inset = 6f * density     // from the edge to the point
        if (right) drawChevron(canvas, scrollX + width - inset, cy, -depth, half)
        if (left) drawChevron(canvas, scrollX + inset, cy, depth, half)
    }

    /** A chevron with its point at ([tipX], [cy]); its arms go back by [dx] (negative = arms to the left, so it points right). */
    private fun drawChevron(canvas: Canvas, tipX: Float, cy: Float, dx: Float, half: Float) {
        chevron.reset()
        chevron.moveTo(tipX + dx, cy - half)
        chevron.lineTo(tipX, cy)
        chevron.lineTo(tipX + dx, cy + half)
        canvas.drawPath(chevron, chevronPaint)
    }
}

/**
 * A row of Clean-up styles (Tidy, Concise, ...). The one in use is filled. Tapping another runs
 * Clean-up again in that style, and makes it the style used from then on. Used by the keyboard's
 * Clean-up panel and the Quick Note sheet.
 */
class StyleChips(ctx: Context, private val pal: Palette, private val pick: (CleanupStyle) -> Unit) : HorizontalScrollView(ctx) {
    private val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private var drawn: String? = null

    init {
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        addView(row, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
    }

    /** Show [styles] with [current] (a [CleanupStyle] id) filled. */
    fun show(current: String, styles: List<CleanupStyle>) {
        val key = current + styles.joinToString { it.id }
        if (key == drawn) return
        drawn = key
        row.removeAllViews()
        styles.forEach { st ->
            val on = st.id == current
            row.addView(TextView(context).apply {
                text = st.label; textSize = 13f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                gravity = Gravity.CENTER
                setTextColor(if (on) pal.onAccent else pal.accent)
                background = pal.keyBg(if (on) pal.accent else pal.accentSoft, 16)
                setPadding(pal.dp(12), 0, pal.dp(12), 0)
                contentDescription = "Clean up style: ${st.label}" + if (on) ", in use" else ""
                setOnClickListener { if (!on) pick(st) }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, pal.dp(30)).apply { marginEnd = pal.dp(6) })
        }
    }
}

/**
 * Clean-up in the keyboard: the selected text (or all the text in the box) and the model's cleaned
 * version side by side. When it is done, tap a side, or a button, to keep it. Nothing is changed in
 * the app until the user picks "Use cleaned".
 */
class CleanupPanel(ctx: Context, private val keys: Keys, private val pal: Palette, private val act: Actions) : LinearLayout(ctx) {
    interface Actions {
        fun stopCleanUp()
        /** Leave the panel. The text in the app stays as it was. */
        fun keepOriginal()
        fun useCleaned(text: String)
        fun cleanupSettings()
        /** Run again in [style] (now the chosen style). */
        fun cleanupStyle(style: CleanupStyle)
    }

    enum class State { WORKING, DONE, FAILED, NO_MODEL }

    private val statusLine = label(13f, pal.muted).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val originalText = label(14f, pal.text)
    private val cleanedText = label(14f, pal.text)
    private val cleanedScroll = ScrollView(ctx)
    private val sides = LinearLayout(ctx).apply { orientation = HORIZONTAL }
    private val message = label(14f, pal.text).apply { gravity = Gravity.CENTER; setPadding(pal.dp(16), 0, pal.dp(16), 0) }
    private val buttons = LinearLayout(ctx).apply { orientation = HORIZONTAL }
    private val chips = StyleChips(ctx, pal) { act.cleanupStyle(it) }
    private var state: State? = null

    init {
        orientation = VERTICAL
        addView(statusLine, LayoutParams(LayoutParams.MATCH_PARENT, pal.dp(24)).apply { marginStart = pal.dp(6); marginEnd = pal.dp(6) })
        statusLine.gravity = Gravity.CENTER_VERTICAL
        addView(chips, LayoutParams(LayoutParams.MATCH_PARENT, pal.dp(34)).apply { marginStart = pal.dp(4); marginEnd = pal.dp(4); bottomMargin = pal.dp(2) })
        sides.addView(side("ORIGINAL", originalText, ScrollView(ctx), true))
        sides.addView(side("CLEANED", cleanedText, cleanedScroll, false))
        addView(sides, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(message, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(buttons, LayoutParams(LayoutParams.MATCH_PARENT, pal.dp(48)))
    }

    /** Show a run: [original] and the [cleaned] text so far, with [status] above, in [style] (null: no style row). */
    fun show(state: State, status: String, original: String = "", cleaned: String = "", style: String? = null, styles: List<CleanupStyle> = emptyList()) {
        statusLine.text = status
        val twoSides = state == State.WORKING || state == State.DONE
        chips.visibility = if (style != null && state != State.NO_MODEL) View.VISIBLE else View.GONE
        if (style != null) chips.show(style, styles)
        sides.visibility = if (twoSides) View.VISIBLE else View.GONE
        message.visibility = if (twoSides) View.GONE else View.VISIBLE
        if (!twoSides) message.text = if (state == State.NO_MODEL) original else status
        if (twoSides) {
            if (originalText.text.toString() != original) originalText.text = original
            if (cleanedText.text.toString() != cleaned) {
                cleanedText.text = cleaned
                if (state == State.WORKING) cleanedScroll.post { cleanedScroll.fullScroll(View.FOCUS_DOWN) }
            }
        }
        if (state == this.state) return
        this.state = state
        buttons.removeAllViews()
        when (state) {
            State.WORKING -> {
                buttons.addView(button("Stop", false) { act.stopCleanUp() })
            }
            State.DONE -> {
                buttons.addView(button("Keep original", false) { act.keepOriginal() })
                buttons.addView(button("Use cleaned", true) { act.useCleaned(cleanedText.text.toString()) })
            }
            State.FAILED -> {
                buttons.addView(button("Back", false) { act.keepOriginal() })
            }
            State.NO_MODEL -> {
                buttons.addView(button("Back", false) { act.keepOriginal() })
                buttons.addView(button("Get a model", true) { act.cleanupSettings() })
            }
        }
    }

    private fun side(title: String, body: TextView, scroll: ScrollView, first: Boolean) = LinearLayout(context).apply {
        orientation = VERTICAL
        background = pal.rounded(pal.surface, 12)
        setPadding(pal.dp(10), pal.dp(6), pal.dp(10), pal.dp(6))
        addView(label(11f, pal.muted).apply {
            text = title; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); setPadding(0, 0, 0, pal.dp(4))
        })
        scroll.addView(body)
        addView(scroll, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        contentDescription = title
        // When done, tapping a side keeps it.
        setOnClickListener {
            if (state != State.DONE) return@setOnClickListener
            if (first) act.keepOriginal() else if (cleanedText.text.isNotBlank()) act.useCleaned(cleanedText.text.toString())
        }
        body.setOnClickListener { performClick() }
        layoutParams = LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
            val m = pal.dp(3); setMargins(m, m, m, m)
        }
    }

    private fun button(t: String, filled: Boolean, f: () -> Unit) = TextView(context).apply {
        text = t; textSize = 15f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER
        setTextColor(if (filled) pal.onAccent else pal.accent)
        background = pal.keyBg(if (filled) pal.accent else pal.accentSoft, 20)
        setOnClickListener { v -> keys.feedback(v); f() }
        layoutParams = LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { val m = pal.dp(4); setMargins(m, m, m, m) }
    }

    private fun label(size: Float, color: Int) = TextView(context).apply { textSize = size; setTextColor(color) }
}
