package me.itishri.bolkey

import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The "magnifier": a bubble above the pressed key showing what it will type.
 * Takes a list so it can later show alternates (accents, other scripts) with one selected.
 *
 * Built for speed: the bubble and its labels are reused, it moves with translation (no layout
 * pass), and it hides with INVISIBLE (no layout pass). Only a change of size re-lays it out.
 */
class KeyPreview(private val overlay: FrameLayout, private val pal: Palette) {
    private val bubble = LinearLayout(overlay.context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        // Accent fill so it stands out from both the keys and the background, in light and dark.
        background = pal.rounded(pal.accent, 12)
        elevation = pal.dp(10).toFloat()
        visibility = View.INVISIBLE
    }
    private val labels = ArrayList<TextView>()
    private val note = TextView(overlay.context).apply {
        textSize = 15f; gravity = Gravity.CENTER; setTextColor(pal.onAccent)
        setPadding(pal.dp(14), 0, pal.dp(14), 0)
    }
    private val hideNow = Runnable { bubble.visibility = View.INVISIBLE }

    init { overlay.addView(bubble, FrameLayout.LayoutParams(0, 0)) }

    private fun label(i: Int): TextView {
        while (labels.size <= i) labels += TextView(overlay.context).apply {
            textSize = 30f; gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(pal.onAccent)
        }
        return labels[i]
    }

    /** Position of [v] inside the overlay, by walking up the parents (works before attach too). */
    private fun offset(v: View): Pair<Int, Int> {
        var x = 0; var y = 0; var p: View? = v
        while (p != null && p !== overlay) { x += p.left - p.scrollX; y += p.top - p.scrollY; p = p.parent as? View }
        return x to y
    }

    /** Make the bubble [w] x [h] holding exactly [children]; touches layout only if something changed. */
    private fun shape(w: Int, h: Int, children: List<View>, weighted: Boolean) {
        val same = bubble.childCount == children.size && children.indices.all { bubble.getChildAt(it) === children[it] }
        if (!same) {
            bubble.removeAllViews()
            children.forEach { c ->
                bubble.addView(c, if (weighted) LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                                  else LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT))
            }
        }
        val lp = bubble.layoutParams
        if (lp.width != w || lp.height != h) { lp.width = w; lp.height = h; bubble.layoutParams = lp }
    }

    /** Show [items] above [key]; [selected] is highlighted when there is more than one. */
    fun show(key: View, items: List<String>, selected: Int = 0) {
        bubble.removeCallbacks(hideNow)
        val views = items.mapIndexed { i, t ->
            label(i).apply {
                if (text != t) text = t
                textSize = if (items.size > 5 || t.length > 2) 22f else 30f
                background = if (items.size > 1 && i == selected) pal.rounded(pal.onAccent and 0x33FFFFFF, 10) else null
            }
        }
        cellW = maxOf(key.width + pal.dp(12), pal.dp(52)).let { if (items.size > 1) minOf(it, overlay.width / items.size) else it }
        cells = items.size
        val w = cellW * items.size
        val h = key.height + pal.dp(10)
        shape(w, h, views, weighted = true)
        val (kx, ky) = offset(key)
        bubble.translationX = (kx + key.width / 2 - w / 2).coerceIn(0, maxOf(0, overlay.width - w)).toFloat()
        bubble.translationY = (ky - h + pal.dp(4)).coerceAtLeast(0).toFloat()
        bubble.visibility = View.VISIBLE
    }

    private var cellW = 1
    private var cells = 1

    /** Which of the shown items is above [localX] (a point in [key]'s own coordinates). */
    fun indexAt(key: View, localX: Float): Int {
        val x = offset(key).first + localX - bubble.translationX
        return (x / cellW).toInt().coerceIn(0, cells - 1)
    }

    /** Show a short line of text (e.g. a model name) under [anchor] for a moment, inside the keyboard's width. */
    fun note(anchor: View, msg: String) {
        bubble.removeCallbacks(hideNow)
        note.text = msg
        // Measure now, so the bubble can be centred on the key and kept on screen (a right-edge key
        // used to push it off the side). Long text is cut with "…" rather than going off screen.
        val room = maxOf(pal.dp(80), overlay.width - pal.dp(16))
        note.maxLines = 1; note.ellipsize = android.text.TextUtils.TruncateAt.END
        note.measure(View.MeasureSpec.makeMeasureSpec(room, View.MeasureSpec.AT_MOST), View.MeasureSpec.UNSPECIFIED)
        val w = minOf(note.measuredWidth, room)
        shape(w, pal.dp(36), listOf(note), weighted = false)
        note.layoutParams = (note.layoutParams as LinearLayout.LayoutParams).also { it.width = w }
        val (kx, ky) = offset(anchor)
        bubble.translationX = (kx + anchor.width / 2 - w / 2).coerceIn(pal.dp(8), maxOf(pal.dp(8), overlay.width - w - pal.dp(8))).toFloat()
        bubble.translationY = (ky + anchor.height + pal.dp(2)).toFloat()
        bubble.visibility = View.VISIBLE
        bubble.postDelayed(hideNow, 1500)
    }

    /** Hide after a short beat, so a quick tap is still seen. */
    fun hide() { bubble.removeCallbacks(hideNow); bubble.postDelayed(hideNow, 90) }
}
