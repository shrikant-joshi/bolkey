package me.itishri.bolkey

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Emoji in the standard Unicode (CLDR) groups and order, with a Recent tab.
 * Data: assets/emoji.txt, made from Unicode's emoji-test.txt.
 */
class EmojiPanel(ctx: Context, private val keys: Keys, private val pal: Palette, private val prefs: Prefs, private val act: KeyActions,
                 private val used: (String) -> Unit, private val search: () -> Unit, private val back: () -> Unit) : LinearLayout(ctx) {
    private data class Group(val name: String, val icon: Int, val items: List<String>)

    private val groups: List<Group>
    private val tabs = LinearLayout(ctx).apply { orientation = HORIZONTAL }
    private val grid = LinearLayout(ctx).apply { orientation = VERTICAL }
    private val scroll = ScrollView(ctx)
    private var current = 0

    init {
        orientation = VERTICAL
        val icons = mapOf(
            "Smileys & Emotion" to R.drawable.ic_emoji_emotions, "People & Body" to R.drawable.ic_emoji_people,
            "Animals & Nature" to R.drawable.ic_emoji_nature, "Food & Drink" to R.drawable.ic_emoji_food_beverage,
            "Travel & Places" to R.drawable.ic_emoji_transportation, "Activities" to R.drawable.ic_emoji_events,
            "Objects" to R.drawable.ic_emoji_objects, "Symbols" to R.drawable.ic_emoji_symbols, "Flags" to R.drawable.ic_flag,
        )
        val loaded = ctx.assets.open("emoji.txt").bufferedReader().readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { line -> line.split('\t', limit = 2).let { (n, e) -> Group(n, icons[n] ?: R.drawable.ic_mood, e.split(' ')) } }
        groups = listOf(Group("Recent", R.drawable.ic_schedule, emptyList())) + loaded
        current = if (prefs.recentEmoji.isEmpty()) 1 else 0

        tabs.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, pal.dp(40))
        addView(tabs)
        scroll.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, 4f)
        scroll.addView(grid)
        addView(scroll)
        addView(keys.row(
            keys.key("ABC", 1.5f, alt = true) { back() },
            keys.key("Search emoji", 1.2f, alt = true, icon = R.drawable.ic_search) { search() },
            keys.spaceKey(3f, act),
            keys.backspaceKey(1.5f, act),
        ))
        show(current)
    }

    private fun show(i: Int) {
        current = i
        tabs.removeAllViews()
        groups.forEachIndexed { j, g ->
            tabs.addView(keys.key(g.name, 1f, icon = g.icon) { show(j) }.apply {
                background = null
                iconTint = if (j == i) pal.accent else pal.muted
            })
        }
        grid.removeAllViews()
        val items = if (i == 0) prefs.recentEmoji else groups[i].items
        if (items.isEmpty()) {
            grid.addView(TextView(context).apply {
                text = "Emoji you use show up here."; textSize = 13f; setTextColor(pal.muted); gravity = Gravity.CENTER
                setPadding(0, pal.dp(24), 0, 0)
            })
        }
        items.chunked(COLS).forEach { chunk ->
            grid.addView(LinearLayout(context).apply {
                orientation = HORIZONTAL
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, pal.dp(46))
                chunk.forEach { e ->
                    addView(keys.key(e) { pick(e) }.apply { textSize = 24f; background = pal.keyBg(pal.bg) })
                }
                repeat(COLS - chunk.size) { addView(android.view.View(context).apply { layoutParams = LayoutParams(0, 1, 1f) }) }
            })
        }
        scroll.scrollTo(0, 0)
    }

    private fun pick(e: String) {
        act.type(e)
        used(e)
    }

    companion object { private const val COLS = 8; const val RECENT_MAX = 32 }
}

/**
 * Emoji search: a search box, a row of matching emoji, and letter keys that type into the box
 * (not into the app). Tap an emoji to type it into the app. Names and keywords: Unicode CLDR.
 */
class EmojiSearchPanel(ctx: Context, private val keys: Keys, private val pal: Palette, private val prefs: Prefs, private val act: KeyActions,
                       private val used: (String) -> Unit, private val back: () -> Unit) : LinearLayout(ctx) {
    private val query = StringBuilder()
    private val box = TextView(ctx)
    private val clear: KeyView
    private val results = LinearLayout(ctx).apply { orientation = HORIZONTAL }
    private val resultScroll = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false }
    private val letters: QwertyView

    /** Keys here edit the search words, not the app's text. */
    private val searchKeys = object : KeyActions {
        override fun type(text: String) { if (query.length < 40) { query.append(text.lowercase()); update() } }
        override fun backspace() { if (query.isNotEmpty()) { query.setLength(query.length - 1); update() } }
        override fun deleteWord() {
            val t = query.trimEnd(); val cut = t.lastIndexOf(' ') + 1
            query.setLength(cut); update()
        }
        override fun moveCursor(steps: Int) {}
        override fun enter() { first()?.let(::pick) }
        override fun showMic() {}
    }

    init {
        orientation = VERTICAL
        box.apply {
            textSize = 16f; setTextColor(pal.text); setHintTextColor(pal.muted); hint = "Search emoji"
            gravity = Gravity.CENTER_VERTICAL; maxLines = 1; ellipsize = TextUtils.TruncateAt.START
            background = pal.rounded(pal.key, 20)
            setPadding(pal.dp(12), 0, pal.dp(12), 0)
            val glass = context.getDrawable(R.drawable.ic_search)!!.mutate().apply { setTint(pal.muted); setBounds(0, 0, pal.dp(18), pal.dp(18)) }
            setCompoundDrawablesRelative(glass, null, null, null); compoundDrawablePadding = pal.dp(8)
        }
        clear = keys.key("Clear search", 0f, icon = R.drawable.ic_close) { query.setLength(0); update() }.apply { background = pal.keyBg(pal.bg) }
        addView(LinearLayout(ctx).apply {
            orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, pal.dp(2), 0, pal.dp(2))
            addView(keys.key("Back to emoji", 0f, icon = R.drawable.ic_arrow_back) { back() }.apply { background = pal.keyBg(pal.bg) },
                LayoutParams(pal.dp(44), LayoutParams.MATCH_PARENT))
            addView(box, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { val m = pal.dp(3); setMargins(m, m, m, m) })
            addView(clear, LayoutParams(pal.dp(44), LayoutParams.MATCH_PARENT))
        }, LayoutParams(LayoutParams.MATCH_PARENT, pal.dp(44)))
        resultScroll.addView(results, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        addView(resultScroll, LayoutParams(LayoutParams.MATCH_PARENT, pal.dp(48)))
        letters = QwertyView(ctx, keys, pal, searchKeys)
        addView(letters, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        letters.spaceLabel = "space"
        letters.reset(capitalize = false, enterIcon = R.drawable.ic_check, enterLabel = "Use first")
        update()
    }

    /** Opened from the emoji panel: start with an empty search. */
    fun open() { query.setLength(0); letters.reset(capitalize = false, enterIcon = R.drawable.ic_check, enterLabel = "Use first"); update() }

    /** Show the results for [q], as if typed. */
    fun searchFor(q: String) { query.setLength(0); query.append(q.lowercase()); update() }

    private var shown: List<String> = emptyList()
    private fun first() = shown.firstOrNull()

    private fun update() {
        val q = query.toString()
        box.text = q
        clear.visibility = if (q.isEmpty()) View.INVISIBLE else View.VISIBLE
        results.removeAllViews()
        val index = EmojiIndex.get(context)
        shown = when {
            q.isBlank() -> prefs.recentEmoji
            index == null -> emptyList()
            else -> index.search(q)
        }
        if (shown.isEmpty()) {
            results.addView(TextView(context).apply {
                text = when {
                    q.isBlank() -> "Type a word, like heart or pizza"
                    index == null -> "Loading emoji names…"
                    else -> "No emoji for “${q.trim()}”"
                }
                textSize = 13f; setTextColor(pal.muted); gravity = Gravity.CENTER_VERTICAL
                setPadding(pal.dp(12), 0, pal.dp(12), 0)
            }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
            if (index == null && q.isNotBlank()) postDelayed({ update() }, 300)
        }
        shown.forEach { e ->
            results.addView(keys.key(e, 0f) { pick(e) }.apply {
                textSize = 24f; background = pal.keyBg(pal.bg)
                contentDescription = index?.name(e) ?: e
            }, LayoutParams(pal.dp(46), LayoutParams.MATCH_PARENT))
        }
        resultScroll.scrollTo(0, 0)
    }

    private fun pick(e: String) {
        act.type(e)
        used(e)
    }
}

/**
 * Copied texts. Tap one to paste it. Hold one for pin, edit and delete. Pinned ones stay at the top
 * and are never pushed out by new copies. Stored only on this phone.
 */
class ClipPanel(ctx: Context, private val keys: Keys, private val pal: Palette, private val act: KeyActions, private val prefs: Prefs,
                private val edit: (String) -> Unit, private val snippets: () -> Unit, private val back: () -> Unit) : LinearLayout(ctx) {
    private val list = LinearLayout(ctx).apply { orientation = VERTICAL }
    private val cells = TwoColumns(list)
    /** The item whose actions are showing, if any. */
    private var open: String? = null

    init {
        orientation = VERTICAL
        addView(ScrollView(ctx).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, 4f)
            addView(list)
        })
        addView(keys.row(
            keys.key("ABC", 1.5f, alt = true) { back() },
            keys.key("Clear unpinned", 2f, alt = true) { prefs.clips = emptyList(); open = null; refresh() },
            keys.key("Snippets", 1.5f, alt = true, icon = R.drawable.ic_text_snippet) { snippets() },
            keys.backspaceKey(1.5f, act),
        ))
    }

    fun refresh() {
        cells.clear()
        if (!prefs.clipboardHistory) { note("Clipboard history is off. Turn it on in Bolkey settings."); return }
        val pinned = prefs.pinnedClips
        val recent = prefs.clips.filter { it !in pinned }
        if (pinned.isEmpty() && recent.isEmpty()) { note("Nothing copied yet. Copy some text and it shows up here."); return }
        pinned.forEach { item(it, true) }
        recent.forEach { item(it, false) }
        val min = prefs.clipKeepMin
        note("Hold an item to pin, edit or delete it." + if (min > 0) " Copies clear $min minutes after you copy or paste them. Pinned ones stay." else "")
    }

    private fun item(c: String, pinned: Boolean) {
        cells.add(TextView(context).apply {
            text = c
            if (pinned) {
                val pin = context.getDrawable(R.drawable.ic_keep)!!.mutate().apply { setTint(pal.accent); setBounds(0, 0, pal.dp(16), pal.dp(16)) }
                setCompoundDrawablesRelative(pin, null, null, null); compoundDrawablePadding = pal.dp(8)
            }
            maxLines = if (open == c) 8 else 3; ellipsize = TextUtils.TruncateAt.END
            textSize = 15f; setTextColor(pal.text)
            background = pal.keyBg(if (open == c) pal.keyAlt else pal.key)
            setPadding(pal.dp(12), pal.dp(10), pal.dp(12), pal.dp(10))
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { val m = pal.dp(3); setMargins(m, m, m, m) }
            contentDescription = (if (pinned) "Pinned: " else "") + c
            setOnClickListener { keys.flushPending(); keys.feedback(it); act.type(c); touch(prefs, c) }
            setOnLongClickListener { keys.feedback(it); open = if (open == c) null else c; refresh(); true }
        })
        if (open != c) return
        fun action(label: String, f: () -> Unit) = keys.key(label, 1f, alt = true) { f() }
        cells.full(keys.row(
            action(if (pinned) "Unpin" else "Pin") {
                prefs.pinnedClips = if (pinned) prefs.pinnedClips - c else listOf(c) + prefs.pinnedClips
                if (pinned) remember(prefs, c, System.currentTimeMillis())
                open = null; refresh()
            },
            action("Edit") { open = null; edit(c) },
            action("Delete") { prefs.pinnedClips = prefs.pinnedClips - c; prefs.clips = prefs.clips - c; open = null; refresh() },
        ).apply { layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, pal.dp(48)) })
    }

    private fun note(t: String) = cells.full(TextView(context).apply {
        text = t; textSize = 13f; setTextColor(pal.muted); gravity = Gravity.CENTER
        setPadding(pal.dp(12), pal.dp(12), pal.dp(12), pal.dp(12))
    })

    companion object {
        const val MAX = 20

        /**
         * Add a text to the history (newest first, no duplicates). Pinned items do not use up space.
         * [at]: when it was copied, or [ClipRules.KEPT] for one that must not clear by itself.
         */
        fun remember(prefs: Prefs, text: String, at: Long = ClipRules.KEPT) {
            if (!prefs.clipboardHistory || text.isBlank() || text in prefs.pinnedClips) return
            prefs.clips = (listOf(text) + prefs.clips.filter { it != text }).take(MAX).also { left ->
                prefs.clipTimes = prefs.clipTimes.filterKeys { it in left } + (text to at)
            }
        }

        /** [text] was pasted: its time to clear starts again. */
        fun touch(prefs: Prefs, text: String) {
            val t = prefs.clipTimes
            if ((t[text] ?: ClipRules.KEPT) != ClipRules.KEPT) prefs.clipTimes = t + (text to System.currentTimeMillis())
        }

        /** Replace [old] with [new] wherever it is (pinned or recent). Empty [new] deletes it. */
        fun replace(prefs: Prefs, old: String, new: String) {
            fun List<String>.swap() = if (new.isBlank()) filter { it != old } else map { if (it == old) new else it }.distinct()
            prefs.pinnedClips = prefs.pinnedClips.swap()
            prefs.clips = prefs.clips.swap()
            prefs.clipTimes[old]?.let { at -> prefs.clipTimes = (prefs.clipTimes - old).let { if (new.isBlank()) it else it + (new to at) } }
        }
    }
}

/**
 * Snippets: text you saved on purpose (an address, a sign-off), one tap to insert. A snippet can
 * also have a typed shortcut ("@@" then space). Pinned clipboard items show here too.
 * Saved as prefs.shortcuts; a snippet with no shortcut has a hidden key (see [Snippets.newKey]).
 */
class SnippetPanel(ctx: Context, private val keys: Keys, private val pal: Palette, private val act: KeyActions, private val prefs: Prefs,
                   private val edit: (String?) -> Unit, private val clipboard: () -> Unit, private val back: () -> Unit) : LinearLayout(ctx) {
    private val list = LinearLayout(ctx).apply { orientation = VERTICAL }
    private val cells = TwoColumns(list)
    private var open: String? = null

    init {
        orientation = VERTICAL
        addView(ScrollView(ctx).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, 4f)
            addView(list)
        })
        addView(keys.row(
            keys.key("ABC", 1.5f, alt = true) { back() },
            keys.key("New snippet", 2f, alt = true) { open = null; edit(null) },
            keys.key("Clipboard", 1.5f, alt = true, icon = R.drawable.ic_content_paste) { clipboard() },
            keys.backspaceKey(1.5f, act),
        ))
    }

    fun refresh() {
        cells.clear()
        val all = prefs.shortcuts
        val pinned = prefs.pinnedClips
        if (all.isEmpty() && pinned.isEmpty()) {
            note("No snippets yet. Tap New snippet to save text you write often, like your address.")
            return
        }
        all.forEach { (k, v) -> item(k, v) }
        if (pinned.isNotEmpty()) {
            heading("Pinned from the clipboard")
            pinned.forEach { item(null, it) }
        }
        note("Tap to insert. Hold a snippet to edit or delete it.")
    }

    private fun item(key: String?, text: String) {
        val id = key ?: "clip:$text"
        cells.add(TextView(context).apply {
            val tag = if (key != null && Snippets.typed(key)) "\n$key + space" else ""
            this.text = android.text.SpannableString(text + tag).apply {
                if (tag.isNotEmpty()) {
                    setSpan(android.text.style.ForegroundColorSpan(pal.muted), text.length, length, 0)
                    setSpan(android.text.style.RelativeSizeSpan(0.8f), text.length, length, 0)
                }
            }
            if (key == null) {
                val pin = context.getDrawable(R.drawable.ic_keep)!!.mutate().apply { setTint(pal.accent); setBounds(0, 0, pal.dp(16), pal.dp(16)) }
                setCompoundDrawablesRelative(pin, null, null, null); compoundDrawablePadding = pal.dp(8)
            }
            maxLines = if (open == id) 12 else 4; ellipsize = TextUtils.TruncateAt.END
            textSize = 15f; setTextColor(pal.text)
            background = pal.keyBg(if (open == id) pal.keyAlt else pal.key)
            setPadding(pal.dp(12), pal.dp(10), pal.dp(12), pal.dp(10))
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { val m = pal.dp(3); setMargins(m, m, m, m) }
            contentDescription = text
            setOnClickListener { keys.flushPending(); keys.feedback(it); act.type(text) }
            if (key != null) setOnLongClickListener { keys.feedback(it); open = if (open == id) null else id; refresh(); true }
        })
        if (open != id || key == null) return
        fun action(label: String, f: () -> Unit) = keys.key(label, 1f, alt = true) { f() }
        cells.full(keys.row(
            action("Edit") { open = null; edit(key) },
            action("Delete") { prefs.shortcuts = prefs.shortcuts - key; open = null; refresh() },
        ).apply { layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, pal.dp(48)) })
    }

    private fun heading(t: String) = cells.full(TextView(context).apply {
        text = t; textSize = 12f; setTextColor(pal.muted)
        setPadding(pal.dp(12), pal.dp(12), pal.dp(12), pal.dp(2))
    })

    private fun note(t: String) = cells.full(TextView(context).apply {
        text = t; textSize = 13f; setTextColor(pal.muted); gravity = Gravity.CENTER
        setPadding(pal.dp(12), pal.dp(12), pal.dp(12), pal.dp(12))
    })
}

object Snippets {
    /** Starts the key of a snippet that has no typed shortcut. Nobody types this character. */
    private const val NO_SHORTCUT = '\u2063'

    fun newKey() = NO_SHORTCUT + System.currentTimeMillis().toString(36)

    /** True when [key] is a shortcut you can type, false for a tap-only snippet. */
    fun typed(key: String) = !key.startsWith(NO_SHORTCUT)
}

/** Items two to a row, for the clipboard and snippets. A full-width view (a note, an item's actions) ends the row. */
class TwoColumns(private val list: LinearLayout) {
    private var row: LinearLayout? = null

    fun clear() { list.removeAllViews(); row = null }

    fun add(v: android.view.View) {
        val r = row ?: LinearLayout(list.context).apply { orientation = LinearLayout.HORIZONTAL; isBaselineAligned = false }.also { list.addView(it); row = it }
        val m = (v.layoutParams as? android.view.ViewGroup.MarginLayoutParams)
        r.addView(v, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
            if (m != null) setMargins(m.leftMargin, m.topMargin, m.rightMargin, m.bottomMargin)
        })
        if (r.childCount == 2) row = null
    }

    fun full(v: android.view.View) {
        row?.let { if (it.childCount == 1) it.addView(android.view.View(list.context), LinearLayout.LayoutParams(0, 1, 1f)) }
        row = null
        list.addView(v)
    }
}

/**
 * The full list of word choices (the expand button on the strip): rows of up to four short words,
 * a long word takes two or three places. Tapping a word calls [onPick].
 */
fun wordGrid(ctx: Context, pal: Palette, words: List<String>, onPick: (View, String) -> Unit): LinearLayout {
    val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(0, pal.dp(2), 0, pal.dp(2)) }
    var row: LinearLayout? = null; var used = 4
    for (w in words) {
        val units = when { w.length <= 5 -> 1; w.length <= 9 -> 2; else -> 3 }
        if (row == null || used + units > 4) {
            // Pad a short row, so one place is the same width in every row.
            if (row != null && used < 4) row.addView(View(ctx), LinearLayout.LayoutParams(0, 1, (4 - used).toFloat()))
            row = LinearLayout(ctx).also { box.addView(it, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, pal.dp(48))) }
            used = 0
        }
        used += units
        row.addView(TextView(ctx).apply {
            text = w; textSize = 18f; gravity = Gravity.CENTER; maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(pal.text); background = pal.keyBg(pal.key)
            contentDescription = "Use $w"
            setOnClickListener { v -> onPick(v, w) }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, units.toFloat()).apply { val m = pal.dp(3); setMargins(m, m, m, m) })
    }
    if (used < 4) row?.addView(View(ctx), LinearLayout.LayoutParams(0, 1, (4 - used).toFloat()))
    return box
}
