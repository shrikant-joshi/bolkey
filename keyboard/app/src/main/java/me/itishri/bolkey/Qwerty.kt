package me.itishri.bolkey

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** What a key press asks the keyboard to do. */
interface KeyActions {
    fun type(text: String)
    fun backspace()
    fun deleteWord()
    fun moveCursor(steps: Int)
    fun enter()
    fun showMic()
    /** Backspace slide: select the last [n] words (0 = none), so the user sees what will go. */
    fun selectWordsBack(n: Int) {}
    /** Backspace slide ended: delete the selected words, or put the cursor back if [delete] is false. */
    fun endWordSlide(delete: Boolean) {}
    /** Shift with text selected: change its case instead. Returns true if it did. */
    /** Shift with text selected: change its case. Returns the new case (LOWER, UPPER, TITLE), or null when nothing changed. */
    fun cycleSelectionCase(): String? = null
    /** The emoji panel, for layouts with an emoji key. Null where there is none (search boxes): no key is shown. */
    val openEmoji: (() -> Unit)? get() = null
}

/** Shared key factory, used by every keyboard view. Reads feedback and timing settings live. */
class Keys(private val ime: android.content.Context, private val pal: Palette) {
    // Not named "handler": inside a View's apply {} that name means View.getHandler(),
    // which is null whenever the view is not attached, and crashed backspace in 0.2.x.
    private val timer = Handler(Looper.getMainLooper())
    private val prefs = Prefs(ime)
    private val audio by lazy { ime.getSystemService(android.media.AudioManager::class.java) }
    private val vibrator by lazy { runCatching { ime.getSystemService(Vibrator::class.java) }.getOrNull() }

    /** Set by the keyboard once its overlay exists. Null means no magnifier (e.g. in tests). */
    var preview: KeyPreview? = null
    /**
     * The key press waiting for its finger to lift. Fast typists put the next finger down before the
     * last one is up ("rollover"); when that happens the waiting press is typed at once, so letters
     * always land in the order they were pressed and none are lost.
     */
    private var pending: Press? = null
    private class Press(val view: View, val commit: () -> Unit)

    /** Type the waiting press now (another key went down). */
    fun flushPending() { pending?.let { pending = null; it.commit() } }

    /** Start a press on [v]; [commit] runs on lift, or earlier if another key goes down first. */
    private fun press(v: View, commit: () -> Unit) { flushPending(); pending = Press(v, commit) }

    /** The finger on [v] lifted: type its press if it is still waiting. */
    private fun release(v: View) { pending?.takeIf { it.view === v }?.let { pending = null; it.commit() } }

    /** The press on [v] was cancelled (keyboard changed under it): drop it. */
    private fun drop(v: View) { if (pending?.view === v) pending = null }

    /** Off in password fields, so the magnifier never shows what is typed there. */
    var previewAllowed = true

    /** Vibrate and/or click, as the user set it. */
    fun feedback(@Suppress("UNUSED_PARAMETER") v: View? = null, mic: Boolean = false) {
        val effect = when (prefs.vibration) {
            1 -> VibrationEffect.EFFECT_TICK
            2 -> VibrationEffect.EFFECT_CLICK
            3 -> VibrationEffect.EFFECT_HEAVY_CLICK
            else -> null
        }
        if (effect != null) vibrator?.vibrate(VibrationEffect.createPredefined(if (mic && effect == VibrationEffect.EFFECT_TICK) VibrationEffect.EFFECT_CLICK else effect))
        val vol = prefs.soundVolume
        if (vol > 0f) audio.playSoundEffect(android.media.AudioManager.FX_KEYPRESS_STANDARD, vol)
    }

    /** A soft tick for slides (cursor moves, word deletes). */
    fun tick() { if (prefs.vibrate) vibrator?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)) }

    /**
     * A key. [hint] shows small in the corner; [onLong] fires after the long-press delay instead of [onTap].
     */
    @SuppressLint("ClickableViewAccessibility")
    fun key(label: String, weight: Float = 1f, alt: Boolean = false, hint: String? = null, icon: Int? = null, pop: Boolean = false,
            onLong: (() -> Unit)? = null, alts: (() -> List<String>)? = null, onPick: ((String) -> Unit)? = null, onTap: (View) -> Unit): KeyView =
        KeyView(ime, pal).apply {
            text = label
            this.hint = hint
            lowPriority = alt
            if (icon != null) setIcon(icon, label)
            gravity = Gravity.CENTER
            textSize = if (label.length > 2) 14f else 20f
            setTextColor(pal.text)
            background = pal.typingKeyBg(alt)
            isSoundEffectsEnabled = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, weight).apply {
                val m = pal.dp(3); setMargins(m, m, m, m)
            }
            if (onLong == null && alts == null && !pop) setOnClickListener { v -> flushPending(); feedback(v); onTap(v) }
            else {
                // Long-press alternates (accents, symbols): a row above the key; slide to one and lift to type it.
                var picking: List<String>? = null; var pick = 0; var downX = 0f
                // Typing keys: feedback and magnifier on touch-down, type on release (or when the next
                // key goes down), long-press after the delay. A second finger on the same key (double
                // letters typed with two thumbs) counts as a new press, not a lost one.
                val long = Runnable {
                    if (pending?.view !== this) return@Runnable
                    pending = null; feedback(this)
                    val list = alts?.invoke()
                    if (list != null && list.isNotEmpty()) {
                        val p = preview
                        // No bubble in password fields: the first alternate goes in straight away.
                        if (p == null || !previewAllowed || list.size == 1) { onPick?.invoke(list[0]); preview?.hide(); return@Runnable }
                        picking = list
                        p.show(this, list, 0)
                        pick = p.indexAt(this, downX); p.show(this, list, pick)
                        return@Runnable
                    }
                    hint?.let { h -> if (prefs.keyPreview && previewAllowed) preview?.show(this, listOf(h)) }
                    onLong?.invoke()
                }
                setOnTouchListener { v, e ->
                    when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                            timer.removeCallbacks(long)
                            picking = null; downX = e.x
                            press(v) { onTap(v) }
                            v.isPressed = true; feedback(v)
                            if (pop && prefs.keyPreview && previewAllowed) preview?.show(v, listOf(text.toString()))
                            if (onLong != null || alts != null) timer.postDelayed(long, prefs.longPressMs.toLong())
                        }
                        MotionEvent.ACTION_MOVE -> picking?.let { list ->
                            val i = preview?.indexAt(this, e.x) ?: 0
                            if (i != pick) { pick = i; preview?.show(this, list, pick); tick() }
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                            if (e.actionMasked == MotionEvent.ACTION_UP) { v.isPressed = false; preview?.hide() }
                            timer.removeCallbacks(long)
                            val list = picking
                            if (list != null) { picking = null; v.isPressed = false; preview?.hide(); onPick?.invoke(list[pick.coerceIn(0, list.size - 1)]) }
                            else release(v)
                        }
                        MotionEvent.ACTION_CANCEL -> { v.isPressed = false; picking = null; timer.removeCallbacks(long); preview?.hide(); drop(v) }
                    }
                    true
                }
                // Screen readers (TalkBack) do not send touches: they ask the key to click or long-click.
                // Real touches never reach these, since the touch listener above takes them all.
                setOnClickListener { v -> flushPending(); onTap(v) }
                if (onLong != null) setOnLongClickListener { onLong(); true }
            }
        }

    /** Space bar: tap types a space, slide left or right moves the cursor. */
    @SuppressLint("ClickableViewAccessibility")
    fun spaceKey(weight: Float, act: KeyActions): KeyView = key("space", weight) {}.apply {
        textSize = 13f; setTextColor(pal.muted)
        background = pal.keyBg(pal.key)   // keeps its shape in themes where letters have none
        contentDescription = "Space"
        setOnClickListener { flushPending(); act.type(" ") }   // screen readers; touches go to the listener below
        val step = pal.dp(10).toFloat()
        // A fast tap wobbles a few dp; only a deliberate slide (24 dp) moves the cursor.
        val slideStart = pal.dp(24).toFloat()
        var startX = 0f; var moved = 0; var sliding = false; var origin = 0f
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                    v.isPressed = true; startX = e.getX(e.actionIndex); moved = 0; sliding = false; feedback(v)
                    press(v) { act.type(" ") }
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.getX(0) - startX
                    if (!sliding && pending?.view === v && kotlin.math.abs(dx) >= slideStart) {
                        // Count from where the slide began, so the cursor does not jump two places at once.
                        sliding = true; drop(v); origin = startX + kotlin.math.sign(dx) * (slideStart - step); moved = 0
                    }
                    if (sliding) {
                        val want = ((e.getX(0) - origin) / step).toInt()
                        if (want != moved) { act.moveCursor(want - moved); moved = want; tick() }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                    if (e.actionMasked == MotionEvent.ACTION_UP) v.isPressed = false
                    if (!sliding) release(v)
                }
                MotionEvent.ACTION_CANCEL -> { v.isPressed = false; drop(v) }
            }
            true
        }
    }

    /** Backspace: tap or hold deletes letters; slide left deletes whole words, one per step. */
    @SuppressLint("ClickableViewAccessibility")
    fun backspaceKey(weight: Float, act: KeyActions): KeyView = key("Backspace", weight, alt = true, icon = R.drawable.ic_backspace) {}.apply {
        val step = pal.dp(24).toFloat()
        var startX = 0f; var words = 0; var slid = false
        setOnClickListener { flushPending(); act.backspace() }   // screen readers; touches go to the listener below
        val repeat = object : Runnable {
            override fun run() {
                if (!isAttachedToWindow || !isPressed) return   // keyboard closed or finger lifted: stop deleting
                act.backspace(); timer.postDelayed(this, 50)
            }
        }
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                    flushPending()   // a letter still under another finger is typed first
                    v.isPressed = true; startX = e.getX(e.actionIndex); words = 0; slid = false
                    timer.removeCallbacks(repeat)
                    feedback(v); act.backspace(); timer.postDelayed(repeat, prefs.longPressMs.toLong())
                }
                MotionEvent.ACTION_MOVE -> {
                    // Slide left: words are selected one by one (slide back to give them back), and go on release.
                    val want = ((startX - e.getX(0)) / step).toInt().coerceAtLeast(0)
                    if (want > 0) { timer.removeCallbacks(repeat); slid = true }
                    if (slid && want != words) { words = want; act.selectWordsBack(want); tick() }
                }
                MotionEvent.ACTION_UP -> { v.isPressed = false; timer.removeCallbacks(repeat); if (slid) act.endWordSlide(words > 0) }
                MotionEvent.ACTION_CANCEL -> { v.isPressed = false; timer.removeCallbacks(repeat); if (slid) act.endWordSlide(false) }
            }
            true
        }
    }

    fun row(vararg views: View) = LinearLayout(ime).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        views.forEach(::addView)
    }
}

/** Plain QWERTY with a symbols page. Here to fix words, not to be the main input. */
class QwertyView(ctx: android.content.Context, private val keys: Keys, private val pal: Palette, private val act: KeyActions,
                 /** A fixed layout and number row, for the preview in Settings and tests. Null follows the settings. */
                 private val fixed: KeyLayout? = null, private val fixedNumberRow: Boolean? = null) : LinearLayout(ctx) {
    /** What the text box asked for. Each kind gets the keys it needs. */
    enum class Field { TEXT, EMAIL, URL, NUMBER, DECIMAL, PHONE, DATETIME }
    private var field = Field.TEXT
    /** Icon and label for Enter, from the app's requested action (search, send, go, next, done). */
    private var enterIcon = R.drawable.ic_keyboard_return
    private var enterLabel = "Enter"
    private enum class Shift { OFF, ONCE, LOCK }
    private var shift = Shift.OFF
    private var autoShifted = false
    private var lastShiftTap = 0L
    /** 0 letters, 1 numbers and common symbols, 2 more symbols. */
    private var page = 0
    private val symbols get() = page > 0
    private val prefs = Prefs(ctx)
    private var layout = KeyLayout.BOLKEY
    /** Letter keys and the shift key on the letters page, so shift changes relabel them in place. */
    private val letterKeys = ArrayList<Pair<Char, TextView>>()
    private var shiftKey: KeyView? = null
    private var spaceKey: KeyView? = null
    /** The number pad, opened by hand (not because the field asked for numbers). */
    private var manualPad = false
    /** Shown on the space bar: the typing language. */
    var spaceLabel = "space"
        set(v) { field = v; spaceKey?.apply { text = v; contentDescription = if (v == "space") "Space" else "Space, $v" } }

    init {
        orientation = VERTICAL
        build()
    }

    // --- Touch routing ---
    // Keys have gaps between them (and beside A and L). A fast thumb often lands in a gap, and a
    // tap there used to hit nothing. Here every finger is sent to the nearest key instead.

    private companion object {
        const val THUMB_LIFT_DP = 5
        /** Accented letters for the languages Bolkey has packs for. */
        val LETTER_ALTS = mapOf('a' to "àáâäãåæā", 'c' to "çćč", 'e' to "éèêëēę", 'g' to "ğ", 'i' to "íìîïı", 'l' to "ł",
            'n' to "ñń", 'o' to "óòôöõøœ", 's' to "ßśšş", 'u' to "úùûüū", 'y' to "ýÿ", 'z' to "żźž")
        /** Currencies offered on the currency key (¥ is both yen and yuan/RMB). */
        val CURRENCIES = listOf("₹", "$", "€", "£", "¥", "¢")

        /** The phone's own currency sign, from its region: ₹ in India, € in Germany. */
        fun localCurrency(): String = runCatching {
            val loc = java.util.Locale.getDefault()
            java.util.Currency.getInstance(loc).getSymbol(loc).takeIf { it.length <= 3 && it.none { c -> c.isLetter() && c.code < 128 } }
        }.getOrNull() ?: "$"

        /** Marks after which the symbols page goes back to letters. */
        val BACK_TO_LETTERS = setOf(".", ",", "!", "?", ";", ":", "'", "\"", "\u2026", "\u00BF", "\u00A1")
        /** Marks that can sit inside a number (3.5, 1,000, 12:30): after a digit they keep the symbols page. */
        val NUMBER_MARKS = setOf(".", ",", ":")
    }

    private class Route(val key: View, val dx: Float, val dy: Float, val downTime: Long)
    private val routes = android.util.SparseArray<Route>()
    private val hitKeys = ArrayList<KeyView>()
    private val hitRects = ArrayList<android.graphics.RectF>()

    private fun collectKeys(v: View, x: Float, y: Float) {
        if (v.visibility != View.VISIBLE) return
        if (v is KeyView) { hitKeys += v; hitRects += android.graphics.RectF(x, y, x + v.width, y + v.height); return }
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) {
            val c = v.getChildAt(i); collectKeys(c, x + c.left, y + c.top)
        }
    }

    /** This user's tap positions, when calibrated. Reloaded each time the keyboard opens on a field. */
    private var taps = TapMap(prefs)
    /** Calibration watches where each finger goes down (in this view's coordinates). */
    var onRawDown: ((Float, Float) -> Unit)? = null
    /** A kept-or-not tap, waiting for the next key: Backspace next means it was a slip. */
    private var pendingTap: TapMap.Sample? = null

    private fun letterOf(v: View): Char? = letterKeys.firstOrNull { it.second === v }?.first

    /**
     * The key a touch at [x],[y] (in this view) is meant for, with its rectangle. With [learned],
     * each key is moved to where this user's thumb really lands on it.
     */
    private fun keyAt(x: Float, y: Float, learned: Boolean = false): Int {
        hitKeys.clear(); hitRects.clear()
        for (i in 0 until childCount) getChildAt(i).let { collectKeys(it, it.left.toFloat(), it.top.toFloat()) }
        var best = -1; var bestD = Float.MAX_VALUE
        for (i in hitKeys.indices) {
            var r = hitRects[i]
            if (learned) taps.offset(letterOf(hitKeys[i]))?.let { o ->
                r = android.graphics.RectF(r).apply { offset(o[0] * r.width(), o[1] * r.height()) }
            }
            val dx = maxOf(r.left - x, 0f, x - r.right); val dy = maxOf(r.top - y, 0f, y - r.bottom)
            val d = kotlin.math.hypot(dx, dy)
            if (d < bestD) { bestD = d; best = i }
        }
        return best
    }

    /** Opt-in learning: keep where this tap landed unless the next key is Backspace. */
    private fun learnFrom(key: KeyView, rect: android.graphics.RectF, x: Float, y: Float) {
        if (!prefs.learnTaps || prefs.incognito || onRawDown != null) return
        pendingTap?.let { if (key.contentDescription != "Backspace") taps.learn(it.c, it.fx, it.fy) }
        pendingTap = letterOf(key)?.let { c ->
            val fx = (x - rect.centerX()) / rect.width(); val fy = (y - rect.centerY()) / rect.height()
            TapMap.Sample(c, fx, fy, 1f).takeIf { kotlin.math.abs(fx) < 0.9f && kotlin.math.abs(fy) < 0.9f }
        }
    }

    /** Where letter [c] is, in this view's coordinates. */
    fun letterRect(c: Char): android.graphics.RectF? {
        val v = letterKeys.firstOrNull { it.first == c }?.second ?: return null
        var x = 0f; var y = 0f; var p: View = v
        while (p !== this) { x += p.left; y += p.top; p = p.parent as? View ?: return null }
        return android.graphics.RectF(x, y, x + v.width, y + v.height)
    }

    private fun send(r: Route, action: Int, x: Float, y: Float, time: Long) {
        val ev = MotionEvent.obtain(r.downTime, time, action, x + r.dx, y + r.dy, 0)
        r.key.dispatchTouchEvent(ev); ev.recycle()
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex; val x = e.getX(i); val y = e.getY(i)
                // Thumbs land a little below where the eye aims, so look a few dp higher. But a finger
                // that is really on Shift or Backspace gets that key: those are big targets, and
                // typing "l" when you meant to delete is worse than the other way round.
                onRawDown?.invoke(x, y)
                val raw = keyAt(x, y)
                val k = (when {
                    raw >= 0 && hitKeys[raw].lowPriority && hitRects[raw].contains(x, y) -> raw
                    taps.calibrated -> keyAt(x, y, learned = true)
                    else -> keyAt(x, y - pal.dp(THUMB_LIFT_DP))
                }).takeIf { it >= 0 } ?: return true
                val rect = hitRects[k]; val key = hitKeys[k]
                learnFrom(key, rect, x, y)
                // Start inside the key (clicks need that); later moves keep the same offset.
                val lx = (x - rect.left).coerceIn(1f, maxOf(1f, rect.width() - 1)); val ly = (y - rect.top).coerceIn(1f, maxOf(1f, rect.height() - 1))
                val r = Route(key, lx - x, ly - y, e.eventTime)
                routes.put(e.getPointerId(i), r)
                send(r, MotionEvent.ACTION_DOWN, x, y, e.eventTime)
            }
            MotionEvent.ACTION_MOVE -> for (p in 0 until e.pointerCount) {
                routes[e.getPointerId(p)]?.let { send(it, MotionEvent.ACTION_MOVE, e.getX(p), e.getY(p), e.eventTime) }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val i = e.actionIndex; val id = e.getPointerId(i)
                routes[id]?.let { routes.remove(id); send(it, MotionEvent.ACTION_UP, e.getX(i), e.getY(i), e.eventTime) }
            }
            MotionEvent.ACTION_CANCEL -> {
                for (j in 0 until routes.size()) routes.valueAt(j).let { send(it, MotionEvent.ACTION_CANCEL, 0f, 0f, e.eventTime) }
                routes.clear()
            }
        }
        return true
    }

    /** Called when the keyboard opens on a new field. */
    fun reset(capitalize: Boolean, field: Field = Field.TEXT, enterIcon: Int = R.drawable.ic_keyboard_return, enterLabel: String = "Enter") {
        this.field = field; this.enterIcon = enterIcon; this.enterLabel = enterLabel
        page = 0; manualPad = false; lastSymbol = ' '
        shift = Shift.OFF; autoShifted = false
        taps.save(); taps = TapMap(prefs); pendingTap = null
        autoCap(capitalize)
        build()
    }

    /** Turn shift on at the start of a sentence, and off again if the user moved on. Never touches caps lock. */
    fun autoCap(cap: Boolean) {
        val next = when {
            shift == Shift.LOCK -> return
            cap && shift == Shift.OFF -> { autoShifted = true; Shift.ONCE }
            !cap && shift == Shift.ONCE && autoShifted -> { autoShifted = false; Shift.OFF }
            else -> return
        }
        shift = next
        if (!symbols) refreshShift()
    }

    /**
     * Show the shift state without rebuilding the keyboard. A rebuild while a finger is down
     * (e.g. auto-capitals after backspace) would pull the pressed key out from under it.
     */
    private fun refreshShift() {
        for ((ch, v) in letterKeys) v.text = if (shift == Shift.OFF) ch.toString() else ch.uppercase()
        shiftKey?.apply {
            when (shift) {
                Shift.OFF -> setIcon(R.drawable.ic_shift, "Shift")
                Shift.ONCE -> setIcon(R.drawable.ic_shift_on, "Shift on", pal.accent)
                Shift.LOCK -> setIcon(R.drawable.ic_shift_lock, "Caps lock on", pal.accent)
            }
        }
    }

    private fun build() {
        removeAllViews()
        letterKeys.clear(); shiftKey = null
        spaceKey = null
        if (manualPad || field == Field.NUMBER || field == Field.DECIMAL || field == Field.PHONE || field == Field.DATETIME) { buildPad(); return }
        layout = fixed ?: KeyLayout.byId(prefs.keyLayout)
        val numberRow = fixedNumberRow ?: prefs.numberRow
        if (page > 0) {
            layout.rows(page, numberRow).forEach { addView(plain(it)) }
            val other = if (page == 1) 2 else 1
            val mid = layout.mid(page)
            addView(keys.row(
                keys.key(if (page == 1) layout.more else layout.back, 1.5f, alt = true) { page = other; build() }
                    .apply { contentDescription = if (other == 2) "More symbols" else "Numbers and symbols" },
                // Fewer keys are wider, so Backspace stays in its corner at its usual size.
                *mid.map { symbolKey(it, 7f / mid.length) }.toTypedArray(),
                keys.backspaceKey(1.5f, act),
            ))
        } else {
            if (numberRow) addView(plain("1234567890"))
            // Without the number row, long-press the top row for numbers (shown as small hints).
            addView(letters("qwertyuiop", top = if (numberRow) layout.topSymbols else "1234567890"))
            addView(letters("asdfghjkl", pad = 0.5f))
            val sk = keys.key("Shift", 1.5f, alt = true) { onShift() }
            shiftKey = sk
            addView(keys.row(
                sk,
                *"zxcvbnm".map { ch -> letterKey(ch, null) }.toTypedArray(),
                keys.backspaceKey(1.5f, act),
            ))
            refreshShift()
        }
        // Bottom row. No mic key here: the mic is the top-right button.
        // ?123 opens symbols; hold it for the number pad. The symbols pages also show a number pad key.
        val pageKey = keys.key(if (symbols) "ABC" else layout.back.takeIf { it == "123" } ?: "?123", 1.5f, alt = true, onLong = { openPad() }) { page = if (symbols) 0 else 1; lastSymbol = ' '; build() }
        val enter = enterKey(1.5f)
        // In web addresses, hold the dot for .com, .in and the rest (no .com key to squeeze the space bar).
        val web = field == Field.URL || field == Field.EMAIL
        val dotMark = if (page == 2) layout.dot2 else "."
        val dotHold = layout.dotHold
        val dot = when {
            web -> keys.key(".", pop = true, hint = ".com", alts = { listOf(".", ".com", ".in", ".org", ".net", ".co.in", ".co.uk") }, onPick = { act.type(it) }) { act.type(".") }
            dotHold != null && !symbols -> keys.key(".", pop = true, hint = dotHold.first(), alts = { dotHold }, onPick = { typeSymbol(it) }) { typeSymbol(".") }
            else -> keys.key(dotMark, pop = true) { typeSymbol(dotMark) }
        }
        val commaMark = if (page == 2) layout.comma2 else ","
        val comma = when (field) {
            Field.EMAIL -> keys.key("@", pop = true) { act.type("@") }
            Field.URL -> keys.key("/", pop = true) { act.type("/") }
            else -> keys.key(commaMark, pop = true, onLong = if (layout.commaMic && !symbols) ({ act.showMic() }) else null) { typeSymbol(commaMark) }
        }
        val padKey = if (symbols && layout.padKey) keys.key("Number pad", 1f, alt = true, icon = R.drawable.ic_dialpad) { openPad() } else null
        val emoji = act.openEmoji?.takeIf { layout.emojiKey && !symbols }?.let { open -> keys.key("Emoji", 1f, alt = true, icon = R.drawable.ic_mood) { open() } }
        val space = keys.spaceKey(if (padKey != null || emoji != null) 4f else 5f, act).also { spaceKey = it; spaceLabel = spaceLabel }
        addView(keys.row(*listOfNotNull(pageKey, emoji, comma, padKey, space, dot, enter).toTypedArray()))
    }

    /** Settings preview and tests: show this page (0 letters, 1 and 2 symbols). */
    fun showPage(p: Int) { page = p; build() }

    private fun openPad() { manualPad = true; build() }

    /** The key typed before on a symbols page, to tell 3.5 and 12:30 from the end of a sentence. */
    private var lastSymbol = ' '

    /**
     * A key on a symbols page. After a mark that ends a word (full stop, comma, ? ! ; : and quotes)
     * the letters come back, since a word comes next. Not inside a number: 3.5, 1,000, 12:30.
     */
    private fun typeSymbol(t: String) {
        act.type(t)
        val inNumber = lastSymbol.isDigit() && t in NUMBER_MARKS
        lastSymbol = t.lastOrNull() ?: ' '
        if (symbols && !manualPad && t in BACK_TO_LETTERS && !inNumber) { page = 0; lastSymbol = ' '; build() }
    }

    private fun enterKey(weight: Float) = keys.key(enterLabel, weight, alt = true, icon = enterIcon) { act.enter() }.primary()

    /** Number, phone and date fields: a big-key pad, like a phone dialler. */
    private fun buildPad() {
        fun k(t: String, w: Float = 1f) = keys.key(t, w, pop = true) { act.type(t) }.apply { textSize = 24f }
        val (extra1, extra2, extra3) = when (field) {
            Field.PHONE -> Triple("*", "#", "+")
            Field.DATETIME -> Triple("/", ":", "-")
            Field.DECIMAL -> Triple("-", ".", ",")
            else -> Triple("-", ".", ",")
        }
        addView(keys.row(k("1"), k("2"), k("3"), k(extra1, 0.8f)))
        addView(keys.row(k("4"), k("5"), k("6"), k(extra2, 0.8f)))
        addView(keys.row(k("7"), k("8"), k("9"), keys.backspaceKey(0.8f, act)))
        addView(keys.row(
            keys.key("ABC", 1f, alt = true) { if (manualPad) manualPad = false else field = Field.TEXT; page = 0; build() },
            k("0"), k(extra3), enterKey(0.8f),
        ))
    }

    private fun plain(chars: String) = keys.row().apply { chars.forEach { addView(symbolKey(it)) } }

    private fun symbolKey(ch: Char, weight: Float = 1f): KeyView {
        if (ch == KeyLayout.LOCAL) {
            // The local currency on the key (₹ in India); hold it for the others.
            val local = localCurrency()
            val others = CURRENCIES.filter { it != local }
            return keys.key(local, weight, pop = true, hint = others[0], alts = { listOf(local) + others }, onPick = { typeSymbol(it) }) { typeSymbol(local) }
        }
        if (ch == '\t') return keys.key("Tab", weight) { typeSymbol("\t") }
        val more = layout.holds[ch]
        return keys.key(ch.toString(), weight, pop = true, hint = more?.get(0), alts = more?.let { m -> { listOf(ch.toString()) + m } }, onPick = { typeSymbol(it) }) { typeSymbol(ch.toString()) }
    }

    private fun letters(chars: String, pad: Float = 0f, top: String? = null): LinearLayout {
        val row = keys.row()
        if (pad > 0) row.addView(View(context).apply { layoutParams = LayoutParams(0, 1, pad) })
        chars.forEachIndexed { i, ch -> row.addView(letterKey(ch, top?.get(i)?.toString())) }
        if (pad > 0) row.addView(View(context).apply { layoutParams = LayoutParams(0, 1, pad) })
        return row
    }

    private fun letterKey(ch: Char, top: String?): TextView {
        val label = if (shift == Shift.OFF) ch.toString() else ch.uppercase()
        val symbol = layout.letterSymbols[ch]
        // Hold for the digit or symbol (top row) or a symbol, then accents: e gives 3 é è ê ë ē.
        val alts = {
            val up = shift != Shift.OFF
            listOfNotNull(top, symbol) + (LETTER_ALTS[ch] ?: "").map { if (up) it.uppercase() else it.toString() }
        }
        val pick = { t: String ->
            if (shift == Shift.ONCE && t.any { it.isLetter() }) { shift = Shift.OFF; autoShifted = false; refreshShift() }
            act.type(t)
        }
        return keys.key(label, hint = top ?: symbol, pop = true, alts = alts, onPick = pick) {
            val shifted = shift != Shift.OFF
            if (shift == Shift.ONCE) { shift = Shift.OFF; autoShifted = false; refreshShift() }
            act.type(if (shifted) ch.uppercase() else ch.toString())
        }.also { letterKeys += ch to it }
    }

    private fun onShift() {
        // With text selected, Shift changes its case, and the keys show the same case.
        act.cycleSelectionCase()?.let { c ->
            shift = when (c) { "UPPER" -> Shift.LOCK; "TITLE" -> Shift.ONCE; else -> Shift.OFF }
            autoShifted = false; refreshShift(); return
        }
        val now = System.currentTimeMillis()
        shift = when {
            shift == Shift.LOCK -> Shift.OFF
            shift == Shift.ONCE && now - lastShiftTap < 400 -> Shift.LOCK   // double tap locks caps
            shift == Shift.ONCE -> Shift.OFF
            else -> Shift.ONCE
        }
        lastShiftTap = now
        autoShifted = false
        refreshShift()
    }
}
