package me.itishri.bolkey

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.inputmethodservice.InputMethodService
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Bolkey: voice first. Tap the mic, talk, tap again. The text lands once, at the cursor.
 * The QWERTY view is one tap away to fix words.
 */
class BolkeyIme : InputMethodService(), KeyActions, CleanupPanel.Actions {
    private lateinit var hub: EngineHub
    private lateinit var prefs: Prefs
    private var appliedLook = ""
    private lateinit var pal: Palette
    private lateinit var keys: Keys

    private lateinit var langChip: TextView
    private lateinit var status: TextView
    private lateinit var modeKey: KeyView
    private lateinit var mic: MicButton
    private lateinit var micPanel: View
    private lateinit var qwerty: QwertyView
    private lateinit var undoKey: KeyView
    private lateinit var redoKey: KeyView
    private lateinit var toolIcons: ToolRow
    private lateinit var strip: LinearLayout
    private lateinit var suggest: Suggest
    private lateinit var emojiPanel: EmojiPanel
    private lateinit var clipPanel: ClipPanel
    private lateinit var clipChip: ClipChip
    private lateinit var snippetPanel: SnippetPanel
    private lateinit var emojiSearch: EmojiSearchPanel
    private lateinit var webSearch: WebSearchPanel
    private lateinit var webKey: KeyView
    private lateinit var cleanKey: KeyView
    private lateinit var cleanPanel: CleanupPanel
    private val cleaner by lazy { Cleaner(this) }
    /** The text being cleaned up: where it starts in the box, the text itself, and the box it is in. */
    private data class CleanTarget(val start: Int, val text: String, val field: String)
    private var cleanTarget: CleanTarget? = null
    /** The panel to go back to after Clean-up (keys or mic). */
    private var beforeClean: View? = null
    private val cleanListener: () -> Unit = { renderCleanup() }
    private lateinit var incognitoKey: KeyView
    private lateinit var globe: KeyView
    /** Not named "top"/"body" alone: inside a View's apply {} "top" means View.getTop(). */
    private lateinit var topBar: LinearLayout
    private lateinit var panelArea: FrameLayout
    /** Height of the panel area, without the extra room emoji search borrows from the top bar. */
    private var bodyHeight = 0
    /** Height of the gesture bar, as last reported. */
    private var navInset = 0
    private val panels get() = listOf(micPanel, qwerty, emojiPanel, clipPanel, snippetPanel, emojiSearch, webSearch, cleanPanel)

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val unloadLater = Runnable { hub.unload() }
    private var lastSpaceAt = 0L
    private val clipboard by lazy { getSystemService(android.content.ClipboardManager::class.java) }
    private val clipListener = android.content.ClipboardManager.OnPrimaryClipChangedListener { captureClip() }

    private var recorder: Recorder? = null
    private var engine: EngineSpec? = null
    /**
     * Dictations in a row, newest last. Undo takes them back one at a time (newest first), so a
     * long talk in pieces can be trimmed back step by step. Any typing in between ends the run.
     */
    private val undoStack = ArrayDeque<String>()
    private var lastInsert: String?
        get() = undoStack.lastOrNull()
        set(v) { if (v == null) undoStack.clear() else { undoStack.addLast(v); while (undoStack.size > 20) undoStack.removeFirst() } }
    /** Texts removed by undo (newest last), and where the cursor was right after, so redo can put them back. */
    private val redoStack = ArrayDeque<String>()
    private var undone: String?
        get() = redoStack.lastOrNull()
        set(v) { if (v == null) redoStack.clear() else redoStack.addLast(v) }
    private var undoneAt = -1
    /** Cursor position, as last reported by the app. Saves asking the app again (each ask is a cross-app call). */
    private var selStart = -1
    private var selEnd = -1
    /**
     * Up to 64 characters before the cursor, and the one after it. Kept in step locally while
     * typing, so a key press does not have to ask the app (a cross-app call that gets slow when
     * the app is busy with a long message). Dropped whenever the cursor moves in a way we did not cause.
     */
    private var beforeCache: String? = null
    private var afterCache: String? = null
    /** Cursor positions our own edits will report, oldest first (fast typing runs ahead of the app). */
    private val expected = ArrayDeque<Int>()

    private fun textBefore(): String = beforeCache
        ?: currentInputConnection?.getTextBeforeCursor(64, 0)?.toString().orEmpty().also { beforeCache = it }

    private fun textAfter(): String = afterCache
        ?: currentInputConnection?.getTextAfterCursor(1, 0)?.toString().orEmpty().also { afterCache = it }

    /** We just changed the text: remember what is now before the cursor and where the cursor will be. */
    private fun expect(newBefore: String?, delta: Int) {
        beforeCache = newBefore?.takeLast(64)
        if (selStart < 0 || selStart != selEnd) { forgetText(); return }
        // Move our own idea of the cursor now: the app reports it later, often several keys behind.
        selStart += delta; selEnd = selStart
        expected.addLast(selStart); while (expected.size > 64) expected.removeFirst()
    }

    private fun forgetText() { beforeCache = null; afterCache = null; expected.clear(); settleCorrection() }

    /**
     * Letters typed on the keys in a row, just now. Autocorrect fixes a word only when all of it was
     * typed this way: never a word the cursor was moved onto, a dictated word, or one partly retyped.
     */
    private var wordKeys = 0
    /** Recent autocorrects: where the word starts, what it became, when. A word changed again by hand there is left alone. */
    private val fixSpots = ArrayDeque<Triple<Int, String, Long>>()
    /** The last key was punctuation that got its space moved after it ("word ," became "word, "). */
    private var autoSpaced = false

    /** The last autocorrect, so a backspace right after it can put the typed word back. */
    private class Correction(val typed: String, val fixed: String, val sep: String)
    private var corrected: Correction? = null

    /** An unknown word left as typed, and where it starts, in case the user goes back and fixes it by hand. */
    private var leftTypo: Triple<String, Int, Long>? = null

    /**
     * A word just ended. If it sits where an unknown word was left a moment ago and is now a real
     * word, the user fixed that typo by hand: remember the fix for next time.
     */
    private fun noteHandFix(word: String) {
        val start = if (selStart >= 0) selStart - word.length else -1
        leftTypo?.let { (typo, at, time) ->
            if (at == start && System.currentTimeMillis() - time < 120_000 && suggest.isWord(word)) correctedLater(typo, word)
        }
        leftTypo = if (start >= 0 && !suggest.isWord(word)) Triple(word, start, System.currentTimeMillis()) else leftTypo?.takeIf { it.second != start }
    }

    /** The user moved on from the last fix without undoing it: count it as a good one. */
    private fun settleCorrection() { if (corrected != null) { corrected = null; fixKept() } }

    /**
     * Autocorrect tunes itself on this phone: each fix kept or undone nudges how sure it must be.
     * Recent fixes count most (old ones fade), so it follows how you type now. Nothing leaves the phone.
     */
    private fun fixKept() { if (learningOff()) return; prefs.fixKept = prefs.fixKept * FIX_FADE + 1f; prefs.fixUndone *= FIX_FADE }
    private fun fixUndone() { if (learningOff()) return; prefs.fixUndone = prefs.fixUndone * FIX_FADE + 1f; prefs.fixKept *= FIX_FADE }

    /** How sure a fix must be: about 80 by default, up to 140 if fixes are often undone, down to 60 if never. */
    private fun fixBar(): Double {
        // Start as if 9 of 10 fixes were kept, so a few early undos do not swing it.
        val kept = prefs.fixKept + 9f; val undone = prefs.fixUndone + 1f
        val undoRate = undone / (kept + undone)
        return (Suggest.MIN_FIX + 300.0 * (undoRate - 0.1)).coerceIn(60.0, 140.0)
    }
    private val suggestSoon = Runnable { refreshSuggestionsNow() }
    private var decoding = false

    /**
     * One dictation, from mic tap to text. Long ones are cut at pauses into pieces that are written
     * down in the background while you keep talking; the text lands all at once when you stop.
     */
    private class Dictation(val spec: EngineSpec, val field: String, val private: Boolean) {
        val pieces = ArrayList<String?>()
        var ended = false
        var error: Throwable? = null
        var seconds = 0f
        var stoppedAt = 0L
    }
    private var dictation: Dictation? = null
    /** Text written down while the keyboard was hidden (screen off, app switch): (field, text, private), typed when that box opens again. */
    private var held: Triple<String, String, Boolean>? = null
    /** Text of the dictation so far, kept on disk so a killed keyboard can still give it back. Never used for private fields. */
    private val draftFile by lazy { java.io.File(filesDir, "dictation_draft.txt") }

    override fun onCreate() {
        super.onCreate()
        Health.installCrashLog(this)
        NoteSession.imeAlive = true
        Retired.cleanUp(this)
        Shortcuts.publish(this)
        hub = EngineHub(this)
        prefs = Prefs(this)
        clipboard.addPrimaryClipChangedListener(clipListener)
        suggest = Suggest(this).also { it.load() }
        EmojiIndex.get(this)   // starts loading emoji names in the background
        Cleanup.listeners.add(cleanListener)
    }

    override fun onDestroy() {
        NoteSession.imeAlive = false
        clipboard.removePrimaryClipChangedListener(clipListener)
        Cleanup.listeners.remove(cleanListener)
        if (Cleanup.current?.owner == Cleanup.KEYS) Cleanup.stop()
        // Android can end this keyboard and start a new one in the same process (switching keyboards,
        // updates). Free the model (hundreds of MB) and the threads now, or each restart keeps a copy.
        recorder?.cancel(); recorder = null; dictation = null
        main.removeCallbacksAndMessages(null)
        hub.close()
        suggest.close()
        super.onDestroy()
    }

    /** Save the current clipboard text to history (only works while Bolkey is the active keyboard). */
    private fun captureClip() {
        if (!prefs.clipboardHistory || learningOff() || currentInputEditorInfo?.let(::isPassword) == true) return
        // Taken in before: do not bring back one that was deleted or has cleared.
        val stamp = runCatching { clipboard.primaryClipDescription }.getOrNull()?.timestamp ?: return
        if (stamp != 0L && stamp == prefs.clipStamp) return
        val clip = runCatching { clipboard.primaryClip }.getOrNull() ?: return
        val sensitive = clip.description?.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true
        if (sensitive || clip.itemCount == 0) return
        // A copied picture or file has no text, only an address nobody wants to paste.
        if (clip.getItemAt(0).let { it.text == null && it.htmlText == null }) return
        // coerceToText can open another app's content (e.g. a copied image) and throw; never let that crash us.
        runCatching { clip.getItemAt(0).coerceToText(this)?.toString() }.getOrNull()?.let {
            // Bolkey's own rescue of a dictation must not clear by itself.
            val at = if (clip.description?.label == RESCUED) ClipRules.KEPT else if (stamp > 0) stamp else System.currentTimeMillis()
            prefs.clipStamp = stamp
            ClipPanel.remember(prefs, it, at)
        }
        syncClips()
    }

    /** The newest copied text still in the history, shown in the top bar when no words are suggested. */
    private var freshClip: String? = null
    private val clipsLater = Runnable { syncClips() }

    /** Clear copies whose time is up (from Android's clipboard too), and set the next check. */
    private fun syncClips() {
        main.removeCallbacks(clipsLater)
        val now = System.currentTimeMillis(); val keep = prefs.clipKeepMin * 60_000L
        val old = prefs.clips; val times = prefs.clipTimes
        val r = ClipRules.prune(old, times, now, keep)
        if (r.clips != old) prefs.clips = r.clips
        if (r.times != times) prefs.clipTimes = r.times
        if (r.gone.isNotEmpty()) runCatching {
            val text = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
            if (text != null && text in r.gone && text !in prefs.pinnedClips) clipboard.clearPrimaryClip()
        }
        freshClip = if (prefs.clipboardHistory) ClipRules.fresh(r.clips, r.times) else null
        ClipRules.nextIn(r.times, now, keep)?.let { main.postDelayed(clipsLater, it + 500) }
        if (r.gone.isNotEmpty() && ::clipPanel.isInitialized && clipPanel.visibility == View.VISIBLE) clipPanel.refresh()
        showClipChip()
    }

    /** The copied text sits left of the icons on the keys and mic screens, never in password boxes. */
    private fun showClipChip() {
        if (!::clipChip.isInitialized) return
        val clip = freshClip?.takeIf {
            strip.visibility != View.VISIBLE && (qwerty.visibility == View.VISIBLE || micPanel.visibility == View.VISIBLE) &&
                currentInputEditorInfo?.let(::isPassword) != true
        }
        if (clip != null) {
            clipChip.show(clip)
            // The voice model chip shares the bar on the mic screen, so less room there.
            val w = pal.dp(if (micPanel.visibility == View.VISIBLE) 96 else 144)
            if (clipChip.layoutParams.width != w) { clipChip.layoutParams.width = w; clipChip.requestLayout() }
        }
        clipChip.visibility = if (clip != null) View.VISIBLE else View.GONE
    }

    private fun pasteFresh() {
        val c = freshClip ?: return
        type(c); ClipPanel.touch(prefs, c); syncClips()
    }

    override fun onCreateInputView(): View {
        pal = Palette(this)
        keys = Keys(this, pal)
        appliedLook = prefs.lookKey

        // Top bar: voice model chip, then flat icons for clipboard, emoji, settings, keyboard switch, mic/keys.
        langChip = keys.key("--", 0f, alt = true) { cycleEngine() }.apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT).apply {
                val m = pal.dp(3); setMargins(m, m, m, m)
            }
            textSize = 14f
            setPadding(pal.dp(10), 0, pal.dp(12), 0)
            // A voice-wave glyph and a swap arrow say "voice model, tap to change".
            fun glyph(res: Int, size: Int) = getDrawable(res)!!.mutate().apply { setTint(pal.text); setBounds(0, 0, pal.dp(size), pal.dp(size)) }
            setCompoundDrawablesRelative(glyph(R.drawable.ic_graphic_eq, 18), null, glyph(R.drawable.ic_swap_horiz, 16), null)
            compoundDrawablePadding = pal.dp(4)
            contentDescription = "Voice model. Tap to switch, hold for settings."
            setOnLongClickListener { openSetup(); true }
        }
        status = TextView(this).apply {
            setTextColor(pal.muted); textSize = 14f; gravity = Gravity.CENTER
            setPadding(pal.dp(12), pal.dp(8), pal.dp(12), 0); maxLines = 2
            // Screen readers read each new status ("Writing it down…", errors) without moving focus.
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        fun small(label: String, icon: Int, f: () -> Unit) = keys.key(label, 0f, icon = icon) { f() }.apply {
            layoutParams = LinearLayout.LayoutParams(pal.dp(48), LinearLayout.LayoutParams.MATCH_PARENT).apply { val m = pal.dp(2); setMargins(m, 0, m, 0) }
            background = pal.keyBg(pal.bg)   // flat toolbar icons
        }
        val clipKey = small("Clipboard", R.drawable.ic_content_paste) { showPanel(clipPanel) }
        val snippetKey = small("Snippets", R.drawable.ic_text_snippet) { showPanel(snippetPanel) }
        val emojiKey = small("Emoji", R.drawable.ic_mood) { showPanel(emojiPanel) }
        val settingsKey = small("Bolkey settings", R.drawable.ic_settings) { openSetup() }
        webKey = small("Search the web", R.drawable.ic_search) { openWebSearch() }
        cleanKey = small("Clean up", R.drawable.ic_auto_fix) { openCleanUp() }
        incognitoKey = small("Incognito", R.drawable.ic_incognito) { toggleIncognito() }
        // Globe: next typing language (English, Hinglish, Hindi, ...). Hold it to switch to another keyboard app.
        globe = small("Language. Hold to switch keyboard.", R.drawable.ic_language) { nextLanguage() }.apply {
            setOnLongClickListener { (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker(); true }
        }
        modeKey = small("Keys", R.drawable.ic_keyboard) { if (micPanel.visibility == View.VISIBLE) showKeys() else showMic() }
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            // 48 dp: the smallest touch target Android's accessibility guidelines ask for.
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, pal.dp(48))
            addView(langChip)
            clipChip = ClipChip(this@BolkeyIme, pal).apply { setOnClickListener { v -> keys.flushPending(); keys.feedback(v); pasteFresh() } }
            addView(clipChip, LinearLayout.LayoutParams(pal.dp(144), LinearLayout.LayoutParams.MATCH_PARENT).apply { val m = pal.dp(3); setMargins(m, 0, m, 0) })
            // While typing a word, suggestions take the place of the icons.
            // Icons share the bar evenly; when they do not fit (beside the voice model chip), the row scrolls sideways.
            toolIcons = ToolRow(this@BolkeyIme, minWidth = pal.dp(44), margin = pal.dp(2), hintColor = pal.muted).apply {
                listOf(cleanKey, incognitoKey, snippetKey, clipKey, emojiKey, webKey, settingsKey, globe).forEach(::add)
            }
            strip = LinearLayout(this@BolkeyIme).apply { visibility = View.GONE }
            stripSlots.clear(); stripDividers.clear(); emojiSlot = null; emojiDivider = null; moreKey = null
            addView(toolIcons, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
            addView(strip, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
            addView(modeKey)
        }

        // Mic panel: status line over the big mic, then undo / redo / space / backspace / enter.
        mic = MicButton(this, pal).apply {
            setOnClickListener { v -> keys.feedback(v, mic = true); onMicTap() }
        }
        val micArea = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 3f)
            addView(mic, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            addView(status, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        }
        undoKey = keys.key("Undo", 1.2f, alt = true, icon = R.drawable.ic_undo) { undoDictation() }
        redoKey = keys.key("Redo", 1.2f, alt = true, icon = R.drawable.ic_redo) { redoDictation() }
        micPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(micArea)
            addView(keys.row(
                undoKey,
                redoKey,
                keys.key("Remove fillers", 1.2f, alt = true, icon = R.drawable.ic_ink_eraser) { removeFillers() },
                keys.spaceKey(2.0f, this@BolkeyIme),
                keys.backspaceKey(1.5f, this@BolkeyIme),
                keys.key("Enter", 1.5f, alt = true, icon = R.drawable.ic_keyboard_return) { enter() }.primary(),
            ))
        }
        qwerty = QwertyView(this, keys, pal, this).apply { visibility = View.GONE }
        emojiPanel = EmojiPanel(this, keys, pal, prefs, this, used = ::emojiUsed, search = { showPanel(emojiSearch) }) { showKeys() }.apply { visibility = View.GONE }
        emojiSearch = EmojiSearchPanel(this, keys, pal, prefs, this, used = ::emojiUsed) { showPanel(emojiPanel) }.apply { visibility = View.GONE }
        webSearch = WebSearchPanel(this, keys, pal, this, spell = ::spellings) { showKeys() }.apply { visibility = View.GONE }
        clipPanel = ClipPanel(this, keys, pal, this, prefs, edit = { c -> editClip(c) }, snippets = { showPanel(snippetPanel) }) { showKeys() }.apply { visibility = View.GONE }
        snippetPanel = SnippetPanel(this, keys, pal, this, prefs, edit = { k -> editSnippet(k) }, clipboard = { showPanel(clipPanel) }) { showKeys() }.apply { visibility = View.GONE }
        cleanPanel = CleanupPanel(this, keys, pal, this).apply { visibility = View.GONE }

        val rows = if (prefs.numberRow) 5f / 4f else 1f   // number row adds a fifth row
        bodyHeight = pal.dp(232 * prefs.height * rows)
        panelArea = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, bodyHeight)
            panels.forEach(::addView)
            // The full list of word choices lies over the keys (the keys stay underneath, ready).
            moreGrid = android.widget.ScrollView(this@BolkeyIme).apply {
                visibility = View.GONE; isClickable = true; setBackgroundColor(pal.bg); isVerticalScrollBarEnabled = true
            }
            addView(moreGrid, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pal.bg)
            setPadding(pal.dp(3), pal.dp(2), pal.dp(3), pal.dp(4))
            addView(topBar); addView(panelArea)
            // Keep keys clear of the gesture bar on edge-to-edge devices.
            // A new keyboard view (after a height or theme change) gets no insets until something
            // asks again, so it starts with the last known gesture bar height and asks at once.
            // A small dead gap above the nav bar too: taps there do nothing, instead of Back or Home.
            val gap = pal.dp(4 + prefs.bottomGap)
            setPadding(pal.dp(3), pal.dp(2), pal.dp(3), gap + navInset)
            setOnApplyWindowInsetsListener { v, insets ->
                // Android 10 has no per-type insets (calling them there crashes the keyboard).
                val nav = if (android.os.Build.VERSION.SDK_INT >= 30) insets.getInsets(WindowInsets.Type.navigationBars()).bottom
                          else @Suppress("DEPRECATION") insets.systemWindowInsetBottom
                navInset = nav
                v.setPadding(pal.dp(3), pal.dp(2), pal.dp(3), gap + nav)
                insets
            }
            post { requestApplyInsets(); requestLayout() }
        }
        // One-handed: the keys shrink to one side; the other side holds "move" and "full width" buttons.
        val side = prefs.oneHand
        val shell: View = if (side == 0) content else LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(pal.bg)
            val rail = LinearLayout(this@BolkeyIme).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                fun railKey(desc: String, icon: Int, f: () -> Unit) = keys.key(desc, 0f, icon = icon) { f() }.apply {
                    background = pal.keyBg(pal.bg)
                    layoutParams = LinearLayout.LayoutParams(pal.dp(48), pal.dp(56))
                }
                addView(railKey(if (side == 1) "Move keys right" else "Move keys left", R.drawable.ic_swap_horiz) { prefs.oneHand = 3 - side; setInputView(onCreateInputView()); currentInputEditorInfo?.let { onStartInputView(it, true) } })
                addView(railKey("Full width", R.drawable.ic_keyboard) { prefs.oneHand = 0; setInputView(onCreateInputView()); currentInputEditorInfo?.let { onStartInputView(it, true) } })
            }
            if (side == 1) { addView(content, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.82f)); addView(rail, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.18f)) }
            else { addView(rail, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.18f)); addView(content, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.82f)) }
        }
        // Overlay on top of the keys, for the key preview bubble.
        return FrameLayout(this).apply {
            addView(shell)
            keys.preview = KeyPreview(this, pal)
        }
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (prefs.lookKey != appliedLook) setInputView(onCreateInputView())   // theme or height changed
        suggest.sync()   // words deleted in Settings
        suggest.setSpelling(prefs.spelling)
        main.removeCallbacks(unloadLater)
        lastInsert = null
        updateUndo()
        engine = hub.current()
        if (prefs.perAppModel) info.packageName?.let(prefs::appModel)?.let { id -> hub.ready().firstOrNull { it.id == id } }?.let { engine = it }
        refreshChip()
        forgetText()
        wordKeys = 0; autoSpaced = false; fixSpots.clear()
        selStart = info.initialSelStart; selEnd = info.initialSelEnd
        val field = fieldOf(info)
        keys.previewAllowed = !isPassword(info)
        // Passwords and number-type fields open on keys. Otherwise: the mode used last, or the user's pick.
        refreshIncognito()
        val keysFirst = when {
            isPassword(info) || field != QwertyView.Field.TEXT && field != QwertyView.Field.EMAIL && field != QwertyView.Field.URL -> true
            prefs.openWith == "keys" -> true
            prefs.openWith == "mic" -> false
            else -> prefs.lastMode == "keys"
        }
        if (keysFirst) showKeys(remember = false) else showMic(remember = false)
        if (decoding) mic.state = MicButton.State.BUSY
        when {
            isPassword(info) -> say("Password field. Nothing is saved or learned.")
            prefs.incognito -> say("Incognito is on. Nothing is saved or learned.")
            incognito(info) -> say("Incognito. Nothing is saved or learned.")
            else -> idleStatus()
        }
        val (icon, label) = enterFor(info)
        latin.clear()
        applyLanguage()
        qwerty.reset(capitalize = wantsCap(), field = field, enterIcon = icon, enterLabel = label)
        captureClip(); syncClips()   // copied while Bolkey was not running, or its time is up
        refreshSuggestions()
        giveBackHeld(info)
        if (prefs.unloadAfterMin != UNLOAD_ON_KEYS || micPanel.visibility == View.VISIBLE)
            engine?.let { e -> hub.preload(e) { msg -> say("Could not load ${e.name}: $msg") } }
    }

    /** Cursor or text changed (also after key events land): keep the suggestions in step. */
    override fun onUpdateSelection(oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int, candidatesStart: Int, candidatesEnd: Int) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        // Our own edit landing (maybe a few keys late): keep the cached text and our cursor, which
        // may already be ahead. Anything else (a tap in the text, the app changed it): start over.
        // Phonetic word being typed, but the cursor left it (a tap elsewhere): let it go as it is.
        if (latin.isNotEmpty() && candidatesEnd >= 0 && newSelEnd != candidatesEnd) { latin.clear(); currentInputConnection?.finishComposingText() }
        val idx = if (newSelStart == newSelEnd) expected.indexOf(newSelStart) else -1
        if (idx >= 0) repeat(idx + 1) { expected.removeFirst() } else { forgetText(); wordKeys = 0; autoSpaced = false }
        if (expected.isEmpty()) { selStart = newSelStart; selEnd = newSelEnd }
        if (selStart == selEnd) refreshSuggestions() else if (::strip.isInitialized) { strip.visibility = View.GONE; toolIcons.visibility = View.VISIBLE; showClipChip() }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        // Hidden mid-dictation (power button, app switch): stop, but keep every word. The text is
        // written down now and typed when this box opens again (see giveBackHeld).
        if (recorder != null) finishRecording()
        main.removeCallbacks(suggestSoon); suggestSeq++
        if (latin.isNotEmpty()) { latin.clear(); currentInputConnection?.finishComposingText() }
        closeMore()
        if (!decoding) mic.state = MicButton.State.IDLE
        // Web search leaves nothing behind once the keyboard goes away.
        if (::webSearch.isInitialized && webSearch.visibility == View.VISIBLE) showKeys(remember = false)
        // Clean-up too: the app or box may change before the keyboard is back.
        if (::cleanPanel.isInitialized && cleanPanel.visibility == View.VISIBLE) showKeys(remember = false)
        when (val m = prefs.unloadAfterMin) {
            UNLOAD_ON_KEYS -> if (!decoding) hub.unload()
            0 -> {}
            else -> main.postDelayed(unloadLater, m * 60_000L)
        }
        super.onFinishInputView(finishingInput)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_COMPLETE) hub.unload()
    }

    // --- Voice ---

    private fun onMicTap() {
        when {
            recorder != null -> finishRecording()
            decoding -> say("Still working on the last one…")
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED -> {
                say("Allow the mic in Bolkey setup"); openSetup()
            }
            engine == null -> { say("No models found. Opening setup…"); openSetup() }
            else -> startRecording()
        }
    }

    private fun startRecording() {
        val spec = engine ?: return
        // Start listening at once; if the model was freed, it loads while you talk.
        hub.preload(spec) { msg -> say("Could not load ${spec.name}: $msg") }
        MyNames.warm(this, prefs)
        val stopAfterMs = prefs.autoStop * 1000L
        var heard = false; var lastLoud = System.currentTimeMillis(); var fired = false
        val cutting = java.util.concurrent.atomic.AtomicBoolean(false)
        val info = currentInputEditorInfo
        val d = Dictation(spec, fieldKey(info), info == null || learningOff() || isPassword(info))
        lateinit var r: Recorder
        r = Recorder { lvl ->
            mic.setLevel(lvl)
            val now = System.currentTimeMillis()
            if (lvl > SPEECH_LEVEL) { heard = true; lastLoud = now }
            if ((r.full || r.lost) && !fired) { fired = true; mic.post { if (recorder === r) finishRecording() } }
            // Long dictation: hand a piece to the model at a natural pause (or at the latest after 30 s).
            val pending = r.pendingSeconds
            if (!fired && !cutting.get() && (pending >= PIECE_MAX_S || (pending >= PIECE_MIN_S && now - lastLoud >= PIECE_PAUSE_MS))) {
                cutting.set(true)
                mic.post { if (recorder === r) addPiece(d, r.drain()); cutting.set(false) }
            }
            if (stopAfterMs > 0 && !fired && heard && now - lastLoud > stopAfterMs) {
                fired = true
                mic.post { if (recorder === r) finishRecording() }
            }
        }
        if (!r.start()) { say("Mic is busy or blocked"); return }
        dictation = d
        recorder = r
        mic.state = MicButton.State.LISTENING
        say(if (stopAfterMs > 0) "Listening… stops when you pause" else "Listening… tap to finish")
    }

    private fun finishRecording() {
        val r = recorder ?: return
        recorder = null
        val d = dictation ?: return
        addPiece(d, r.stop())
        d.ended = true; d.stoppedAt = System.nanoTime()
        if (d.pieces.isEmpty()) { dictation = null; mic.state = MicButton.State.IDLE; say("Too short. Tap and talk."); return }
        decoding = true
        mic.state = MicButton.State.BUSY
        say("Writing it down…")
        maybeFinish(d)
    }

    /** Send one piece of audio to the model. Pieces queue up and are written down in order. */
    private fun addPiece(d: Dictation, audio: FloatArray) {
        if (audio.size < SAMPLE_RATE / 4) return
        val i = d.pieces.size
        d.pieces.add(null)
        d.seconds += audio.size / SAMPLE_RATE.toFloat()
        hub.transcribe(d.spec, audio) { res ->
            d.pieces[i] = res.getOrElse { e -> d.error = e; "" }
            saveDraft(d)
            maybeFinish(d)
        }
    }

    /** When you have stopped and every piece is written down, put the text in. */
    private fun maybeFinish(d: Dictation) {
        if (dictation !== d || !d.ended || d.pieces.any { it == null }) return
        dictation = null
        decoding = false
        mic.state = MicButton.State.IDLE
        val text = d.pieces.filterNotNull().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
        if (text.isNotEmpty() && !isInputViewShown) { held = Triple(d.field, text, d.private); return }   // typed on return; draft stays on disk
        clearDraft()
        when {
            // The user moved to another text box (or app) while it was being written down: never type it there.
            text.isNotEmpty() && fieldKey(currentInputEditorInfo) != d.field -> {
                if (!d.private && prefs.clipboardHistory) { ClipPanel.remember(prefs, text); say("You left that text box, so the text went to the clipboard panel.") }
                else say("You left that text box, so the text was not typed.")
            }
            text.isNotEmpty() -> {
                insertDictation(text)
                warmCleanup(text)
                say("%.1f s of speech, %.1f s to write".format(d.seconds, (System.nanoTime() - d.stoppedAt) / 1e9))
            }
            d.error != null -> say("Error: ${EngineHub.describe(d.error!!)}")
            else -> say("Didn't catch that. Try again?")
        }
    }

    /** Save the pieces written down so far, so nothing is lost if Android ends the keyboard mid-dictation. */
    private fun saveDraft(d: Dictation) {
        if (d.private) return
        val text = d.pieces.filterNotNull().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
        if (text.isNotEmpty()) runCatching { draftFile.writeText(text) }
    }

    private fun clearDraft() { runCatching { draftFile.delete() } }

    /**
     * Give back dictated text that could not be typed yet: held text goes into the same box it was
     * meant for (else the clipboard), and a draft left by a keyboard that Android ended goes to the clipboard.
     */
    private fun giveBackHeld(info: EditorInfo) {
        val h = held
        if (h != null) {
            held = null; clearDraft()
            if (fieldKey(info) == h.first) { insertDictation(h.second); say("Typed what you said before the keyboard closed.") }
            else if (h.third) say("You left that text box, so the text was not typed.")
            else toClipboard(h.second, "You left that text box, so the text is on the clipboard.")
            return
        }
        if (dictation != null) return
        val draft = runCatching { if (draftFile.exists()) draftFile.readText() else "" }.getOrDefault("")
        clearDraft()
        if (draft.isNotBlank()) toClipboard(draft, "Found your last unfinished dictation. It is on the clipboard.")
    }

    private fun toClipboard(text: String, msg: String) {
        runCatching { clipboard.setPrimaryClip(android.content.ClipData.newPlainText(RESCUED, text)) }
        say(msg)
    }

    /** Insert at the cursor, adding a space if we are right after a word, and fitting the case to the sentence. */
    private fun insertDictation(heard: String) {
        val ic = currentInputConnection ?: return
        val cleaned = if (prefs.dropUm) Fillers.clean(heard, all = false) else heard
        if (cleaned.isBlank()) { say("Only heard \u201C${heard.trim()}\u201D"); return }
        val cmd = VoiceCommands.apply(cleaned, ic.getTextBeforeCursor(200, 0)?.toString().orEmpty(), prefs.commandGroups)
        if (cmd.undoLast) {
            if (undoStack.isNotEmpty()) undoDictation() else say("Nothing to scratch")
            if (cmd.text.isEmpty()) return
        }
        val named = MyNames.apply(this, prefs, cmd.text)
        val raw = if (engine?.addEnds == true) SentenceEnds.apply(named) else named
        if (raw.isEmpty()) { say("Scratched that"); return }
        var before = ic.getTextBeforeCursor(200, 0)?.toString().orEmpty()
        // Punctuation or a new line hugs the text before it, so spaces left before the cursor go.
        val hug = raw.first() in HUG
        if (hug) {
            val spaces = before.takeLastWhile { it == ' ' }.length
            if (spaces > 0) {
                ic.deleteSurroundingText(spaces, 0); before = before.dropLast(spaces); forgetText()
                if (cursorAt() >= 0) { selStart -= spaces; selEnd = selStart }
            }
        }
        wordKeys = 0; autoSpaced = false
        val text = if (prefs.fitDictation) fitCase(raw, before) else raw
        val out = if (before.isNotEmpty() && !before.last().isWhitespace() && !hug) " $text" else text
        ic.commitText(out, 1)
        expect(before + out, out.length)
        lastInsert = out; undone = null
        updateUndo(); refreshCaps()
    }

    private val HUG = ",.;:!?…)\n"

    /** Which text box this is: the app and the box's id. */
    private fun fieldKey(info: EditorInfo?) = info?.let { "${it.packageName}:${it.fieldId}" } ?: ""

    /** Capital at a sentence start, small letter mid-sentence. Leaves "I", names in caps like "NASA", and non-Latin text alone. */
    private fun fitCase(text: String, before: String): String {
        val first = text.firstOrNull() ?: return text
        if (!first.isLetter() || first.uppercaseChar() == first.lowercaseChar()) return text
        val prev = before.trimEnd()
        val sentenceStart = prev.isEmpty() || prev.last() in ".!?\n" || before.endsWith("\n")
        if (sentenceStart) return first.uppercase() + text.drop(1)
        val word = text.takeWhile { it.isLetter() || it == '\'' }
        val keep = prefs.myNames.keys.any { text.startsWith(it) && text.getOrNull(it.length)?.isLetter() != true } || word == "I" || word.startsWith("I'") || (word.length > 1 && word.all { !it.isLetter() || it.isUpperCase() })
        return if (keep) text else first.lowercase() + text.drop(1)
    }

    /** Remove the last dictation, if the cursor is still right after it. */
    private fun undoDictation() {
        val ic = currentInputConnection ?: return
        val last = undoStack.lastOrNull() ?: return
        if (ic.getTextBeforeCursor(last.length, 0)?.toString() == last) {
            ic.deleteSurroundingText(last.length, 0)
            undoStack.removeLast()
            forgetText()
            if (cursorAt() >= 0) { selStart -= last.length; selEnd = selStart }
            redoStack.addLast(last)
            undoneAt = cursorAt()
            val gist = last.trim().let { if (it.length > 28) it.take(26) + "…" else it }
            say("Removed \u201C$gist\u201D" + if (undoStack.isNotEmpty()) ". Tap undo again for the one before." else "")
        } else { say("Cursor moved, nothing to undo"); undoStack.clear() }
        updateUndo()
    }

    /** The last dictation as it was before the fillers key cleaned it: cleaned text to original. */
    private var fillerUndo: Pair<String, String>? = null

    /** Take like, kind of, sort of, um and the rest out of the last dictation. A second tap puts them back. */
    private fun removeFillers() {
        val ic = currentInputConnection ?: return
        val last = undoStack.lastOrNull()
        val here = last != null && ic.getTextBeforeCursor(last.length, 0)?.toString() == last
        fillerUndo?.let { (clean, orig) ->
            if (here && last == clean) { swapLast(clean, orig); fillerUndo = null; say("Put the fillers back"); return }
        }
        fillerUndo = null
        if (last == null) { say("This cleans your last dictation. Dictate something first."); return }
        if (!here) { say("Cursor moved, so I left the text alone"); return }
        val clean = Fillers.clean(last, all = true)
        if (clean == last) { say("No fillers found"); return }
        val n = Fillers.count(last)
        swapLast(last, clean); fillerUndo = clean to last
        say("Removed $n filler${if (n == 1) "" else "s"}. Tap again to put them back.")
    }

    /** Replace the last dictation [old], right before the cursor, with [new]. */
    private fun swapLast(old: String, new: String) {
        val ic = currentInputConnection ?: return
        ic.beginBatchEdit(); ic.deleteSurroundingText(old.length, 0); ic.commitText(new, 1); ic.endBatchEdit()
        forgetText()
        undoStack.removeLast(); undoStack.addLast(new)
        if (cursorAt() >= 0) { selStart += new.length - old.length; selEnd = selStart }
        updateUndo()
    }

    /** Put back what undo removed, if the cursor has not moved since. */
    private fun redoDictation() {
        val ic = currentInputConnection ?: return
        val text = redoStack.lastOrNull() ?: return
        if (cursorAt() != undoneAt) { say("Cursor moved, nothing to redo"); redoStack.clear(); updateUndo(); return }
        ic.commitText(text, 1)
        redoStack.removeLast()
        forgetText()
        if (cursorAt() >= 0) { selStart += text.length; selEnd = selStart }
        undoneAt = cursorAt()
        undoStack.addLast(text)
        say("Put it back")
        updateUndo()
    }

    private fun cursorAt(): Int = selStart

    private fun updateUndo() {
        if (::undoKey.isInitialized) undoKey.alpha = if (lastInsert != null) 1f else 0.35f
        if (::redoKey.isInitialized) redoKey.alpha = if (undone != null) 1f else 0.35f
    }

    private fun cycleEngine() {
        if (recorder != null || decoding) { say("Finish this one first"); return }
        val ready = hub.ready()
        if (ready.isEmpty()) { say("No voice model yet. Tap the gear to get one."); return }
        val i = ready.indexOfFirst { it.id == engine?.id }
        val next = ready[(i + 1) % ready.size]
        engine = next; hub.selectedId = next.id
        if (!learningOff()) currentInputEditorInfo?.packageName?.let { prefs.setAppModel(it, next.id) }
        refreshChip()
        say(next.name)
        keys.preview?.note(langChip, "Voice model: ${next.name}")
        hub.preload(next) { msg -> say("Could not load ${next.name}: $msg") }
    }

    private fun refreshChip() {
        langChip.text = engine?.tag ?: "--"
        langChip.contentDescription = engine?.let { "Voice model: ${it.name}. Tap to switch, hold for settings." } ?: "No voice model. Hold for settings."
        mic.state = if (engine == null) MicButton.State.DISABLED else MicButton.State.IDLE
    }

    private fun idleStatus() = say(engine?.let { "${it.name}. Tap to talk." } ?: "No voice model yet. Tap the gear to get one.")

    private fun say(msg: String) { status.text = msg }

    private fun openSetup() = startActivity(Intent(this, SetupActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    // --- Keys ---

    private fun showPanel(p: View) {
        val leavingWeb = ::webSearch.isInitialized && webSearch.visibility == View.VISIBLE && p !== webSearch
        closeMore()
        // Leaving Clean-up (another icon, or done): stop its run, the app's text stays as it is.
        if (::cleanPanel.isInitialized && cleanPanel.visibility == View.VISIBLE && p !== cleanPanel) {
            cleanTarget = null
            if (Cleanup.current?.owner == Cleanup.KEYS) Cleanup.stop()
        }
        panels.forEach { it.visibility = if (it === p) View.VISIBLE else View.GONE }
        // The voice model chip only matters on the mic screen.
        langChip.visibility = if (p === micPanel) View.VISIBLE else View.GONE
        // Emoji search takes the top bar's room for its search box, so its keys stay a usable size.
        if (leavingWeb) webSearch.close()
        val searching = p === emojiSearch || p === webSearch
        topBar.visibility = if (searching) View.GONE else View.VISIBLE
        val h = bodyHeight + if (searching) pal.dp(44) else 0
        if (panelArea.layoutParams.height != h) { panelArea.layoutParams.height = h; panelArea.requestLayout() }
        if (p === emojiSearch) emojiSearch.open()
        // "Free model memory: when I switch to keys": the model is only held while the mic screen is up.
        if (prefs.unloadAfterMin == UNLOAD_ON_KEYS && ::hub.isInitialized) {
            if (p === micPanel) engine?.let { e -> hub.preload(e) { msg -> say("Could not load ${e.name}: $msg") } }
            else if (recorder == null && !decoding) hub.unload()
        }
        syncClips()   // an item may have been deleted or pasted in the clipboard panel
        refreshSuggestions()
        if (p === micPanel) modeKey.setIcon(R.drawable.ic_keyboard, "Keys") else modeKey.setIcon(R.drawable.ic_mic, "Voice")
        if (p === clipPanel) { captureClip(); clipPanel.refresh() }
        if (p === snippetPanel) snippetPanel.refresh()
    }

    /** The web search panel, starting from the selected text, if any. */
    private fun openWebSearch() {
        val selected = currentInputConnection?.getSelectedText(0)?.toString()?.takeIf { it.isNotBlank() && it.length <= 200 }
        showPanel(webSearch)
        webSearch.open(selected)
    }

    // --- Clean-up ---

    /**
     * Clean up the selected text, or all the text in the box if nothing is selected, with the
     * Clean-up model (the same one as Quick Note). Shows both side by side; the app's text is only
     * changed when the user picks "Use cleaned".
     */
    private fun openCleanUp() {
        val ic = currentInputConnection ?: return
        if (latin.isNotEmpty()) commitComposing()
        keys.flushPending()
        ic.finishComposingText()
        beforeClean = if (micPanel.visibility == View.VISIBLE) micPanel else qwerty
        val spec = cleaner.current()
        if (spec == null) {
            showPanel(cleanPanel)
            cleanPanel.show(CleanupPanel.State.NO_MODEL, "Clean-up",
                "Clean-up needs a small language model on this phone (about 1 to 2 GB). Get one in Settings > Clean-up.")
            return
        }
        val target = cleanTargetNow() ?: run { keys.preview?.note(cleanKey, "Nothing to clean up here"); return }
        cleanTarget = target
        prefs.keyCleanupUsed = true
        showPanel(cleanPanel)
        Cleanup.start(this, spec, target.text, Cleanup.KEYS)
    }

    /** The selected text, or else all the text in the box, and where it starts. Null if the box is empty. */
    private fun cleanTargetNow(): CleanTarget? {
        val ic = currentInputConnection ?: return null
        val field = fieldKey(currentInputEditorInfo)
        val et = runCatching { ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0) }.getOrNull()
        val selected = ic.getSelectedText(0)?.toString()
        if (!selected.isNullOrBlank()) {
            val start = et?.let { it.startOffset + minOf(it.selectionStart, it.selectionEnd) } ?: minOf(selStart, selEnd)
            return if (start < 0) null else CleanTarget(start, selected, field)
        }
        if (et?.text != null && et.partialStartOffset < 0) {
            val text = et.text.toString()
            return if (text.isBlank()) null else CleanTarget(et.startOffset, text, field)
        }
        // Some apps do not share their text in one piece: read around the cursor instead.
        val before = ic.getTextBeforeCursor(CLEAN_MAX_CHARS, 0)?.toString().orEmpty()
        val after = ic.getTextAfterCursor(CLEAN_MAX_CHARS, 0)?.toString().orEmpty()
        val cursor = et?.let { it.startOffset + it.selectionStart } ?: selStart
        if (cursor < 0 || (before + after).isBlank()) return null
        return CleanTarget(cursor - before.length, before + after, field)
    }

    /** Show the keyboard's clean-up run in its panel. */
    private fun renderCleanup() {
        if (!::cleanPanel.isInitialized || cleanPanel.visibility != View.VISIBLE) return
        val r = Cleanup.current?.takeIf { it.owner == Cleanup.KEYS } ?: return
        val state = when (r.phase) {
            Cleanup.Phase.LOADING, Cleanup.Phase.WRITING -> CleanupPanel.State.WORKING
            Cleanup.Phase.DONE -> CleanupPanel.State.DONE
            Cleanup.Phase.FAILED -> CleanupPanel.State.FAILED
        }
        cleanPanel.show(state, r.status, r.original, r.cleaned, r.style, CleanupStyle.offered(prefs.cleanupCustom))
    }

    /** A style chip in the Clean-up panel: keep it as the style, and clean the same text again. */
    override fun cleanupStyle(style: CleanupStyle) {
        val target = cleanTarget ?: return
        val spec = cleaner.current() ?: return
        prefs.cleanupStyle = style.id
        Cleanup.start(this, spec, target.text, Cleanup.KEYS)
    }

    private fun leaveCleanup() { showPanel(beforeClean?.takeIf { it === micPanel } ?: qwerty) }

    override fun stopCleanUp() { Cleanup.stop(); leaveCleanup() }

    override fun keepOriginal() = leaveCleanup()

    override fun cleanupSettings() { leaveCleanup(); openSetup() }

    /**
     * Put the cleaned text in place of the original. Only if the original is still there, untouched:
     * the user may have typed elsewhere or the app may have changed it.
     */
    override fun useCleaned(text: String) {
        val t = cleanTarget
        val ic = currentInputConnection
        leaveCleanup()
        if (t == null || ic == null || text.isBlank()) return
        if (fieldKey(currentInputEditorInfo) != t.field) { keys.preview?.note(cleanKey, "This is another text box now. Nothing changed."); return }
        val oldS = selStart; val oldE = selEnd
        // Select the original's place, check it still holds the original, then type over it.
        ic.setSelection(t.start, t.start + t.text.length)
        val ok = ic.getSelectedText(0)?.toString() == t.text
        if (ok) ic.commitText(text, 1) else if (oldS >= 0) ic.setSelection(oldS, oldE)
        forgetText()
        val msg = when {
            !ok -> "The text changed, so it was not replaced"
            // The original stays at hand in the clipboard panel, unless nothing may be kept.
            !learningOff() && prefs.clipboardHistory && currentInputEditorInfo?.let(::isPassword) != true ->
                { ClipPanel.remember(prefs, t.text); "Cleaned. The original is in the clipboard panel." }
            else -> "Cleaned"
        }
        say(msg)
        if (::cleanKey.isInitialized && cleanKey.isShown) keys.preview?.note(cleanKey, msg) else keys.preview?.note(modeKey, msg)
    }

    /**
     * A long dictation just landed: load the Clean-up model now, so a tap on Clean up starts writing
     * at once. Only for people who have used Clean-up in the keyboard: the model takes 1 to 2 GB of memory.
     */
    private fun warmCleanup(text: String) {
        if (!Cleaner.supported || !prefs.keyCleanupUsed || CleanupText.words(text) < WARM_WORDS || Cleanup.current != null) return
        cleaner.current()?.let { Cleanup.prepare(this, it) }
    }

    /** Spelling row in web search: the word itself if it is a real word, then the closest known words. On the phone only. */
    private fun spellings(word: String): List<String> =
        ((if (suggest.isWord(word)) listOf(word) else emptyList()) + suggest.closest(word, 5)).distinct().take(6)

    /** [remember]: a choice the user made, kept for next time ("open with what I used last"). */
    private fun showKeys(remember: Boolean = true) { showPanel(qwerty); if (remember) prefs.lastMode = "keys" }

    override fun showMic() = showMic(remember = true)
    override val openEmoji: (() -> Unit) = { showPanel(emojiPanel) }

    private fun showMic(remember: Boolean) { showPanel(micPanel); if (remember) prefs.lastMode = "mic" }

    /** Which keys the field wants, from its input type. */
    private fun fieldOf(info: EditorInfo): QwertyView.Field {
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        val v = info.inputType and InputType.TYPE_MASK_VARIATION
        return when (cls) {
            InputType.TYPE_CLASS_NUMBER ->
                if (info.inputType and InputType.TYPE_NUMBER_FLAG_DECIMAL != 0) QwertyView.Field.DECIMAL else QwertyView.Field.NUMBER
            InputType.TYPE_CLASS_PHONE -> QwertyView.Field.PHONE
            InputType.TYPE_CLASS_DATETIME -> QwertyView.Field.DATETIME
            InputType.TYPE_CLASS_TEXT -> when (v) {
                InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS -> QwertyView.Field.EMAIL
                InputType.TYPE_TEXT_VARIATION_URI -> QwertyView.Field.URL
                else -> QwertyView.Field.TEXT
            }
            else -> QwertyView.Field.TEXT
        }
    }

    /** Enter shows what it will do in this app: search, send, go, next or done. */
    private fun enterFor(info: EditorInfo): Pair<Int, String> {
        if (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) return R.drawable.ic_keyboard_return to "Enter"
        return when (info.imeOptions and EditorInfo.IME_MASK_ACTION) {
            EditorInfo.IME_ACTION_SEARCH -> R.drawable.ic_search to "Search"
            EditorInfo.IME_ACTION_SEND -> R.drawable.ic_send to "Send"
            EditorInfo.IME_ACTION_GO -> R.drawable.ic_arrow_forward to "Go"
            EditorInfo.IME_ACTION_NEXT -> R.drawable.ic_arrow_forward to "Next"
            EditorInfo.IME_ACTION_DONE -> R.drawable.ic_check to "Done"
            else -> R.drawable.ic_keyboard_return to "Enter"
        }
    }

    /** The app asked for no learning (incognito tabs, private chats). */
    private fun incognito(info: EditorInfo?) = (info?.imeOptions ?: 0) and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0

    /** Nothing may be learned or kept now: the user's incognito switch, or the app asked for it. */
    private fun learningOff() = prefs.incognito || incognito(currentInputEditorInfo)

    private fun toggleIncognito() {
        prefs.incognito = !prefs.incognito
        // Forget what was waiting to be learned from the last few words.
        corrected = null; leftTypo = null
        refreshIncognito()
        val msg = if (prefs.incognito) "Incognito on. Nothing is saved or learned." else "Incognito off"
        say(msg); keys.preview?.note(incognitoKey, msg)
    }

    /** The incognito key: filled and tinted while incognito is on, so the state is clear at a glance. */
    private fun refreshIncognito() {
        if (!::incognitoKey.isInitialized) return
        // Web search is hidden where nothing may leave the phone: password fields and incognito.
        val noWeb = learningOff() || currentInputEditorInfo?.let(::isPassword) == true
        webKey.visibility = if (noWeb) View.GONE else View.VISIBLE
        // Clean-up needs Android 13, and makes no sense in a password box.
        cleanKey.visibility = if (Cleaner.supported && currentInputEditorInfo?.let(::isPassword) != true) View.VISIBLE else View.GONE
        if (noWeb && ::webSearch.isInitialized && webSearch.visibility == View.VISIBLE) showKeys(remember = false)
        val on = prefs.incognito
        incognitoKey.background = pal.keyBg(if (on) pal.accentSoft else pal.bg)
        incognitoKey.iconTint = if (on) pal.accent else pal.text
        incognitoKey.contentDescription = if (on) "Incognito is on. Tap to turn off." else "Incognito is off. Tap to turn on."
    }

    /** An emoji was typed: keep it in Recent and count it for the suggestion strip (not in incognito). */
    private fun emojiUsed(e: String) {
        if (learningOff()) return
        prefs.recentEmoji = (listOf(e) + prefs.recentEmoji.filter { it != e }).take(EmojiPanel.RECENT_MAX)
        EmojiUse.count(prefs, e)
    }

    override fun type(text: String) {
        val ic = currentInputConnection ?: return
        // Phonetic typing: English letters build up a word, shown in the other script as you go.
        if (phoneticOn()) {
            if (text.length == 1 && text[0].lowercaseChar() in 'a'..'z') { compose(text[0]); return }
            if (latin.isNotEmpty()) commitComposing()
        }
        settleCorrection()
        val now = System.currentTimeMillis()
        val before = textBefore()
        val keyedRun = wordKeys
        wordKeys = if (text.length == 1 && (text[0].isLetter() || text[0] == '\'')) wordKeys + 1 else 0
        if (punctSpacing(ic, text, before)) return
        if (text == " " && prefs.doubleSpace && now - lastSpaceAt < 700) {
            // Second quick space after a word: turn "word " into "word. "
            if (before.length >= 2 && before.last() == ' ' && before[before.length - 2].isLetterOrDigit()) {
                ic.deleteSurroundingText(1, 0); ic.commitText(". ", 1)
                expect(before.dropLast(1) + ". ", 1)
                lastSpaceAt = 0; lastInsert = null; updateUndo(); refreshCaps(); return
            }
        }
        lastSpaceAt = if (text == " ") now else 0
        // Text shortcuts: "@@" and a space becomes your email, and so on. Backspace right after undoes it.
        if (text == " ") {
            val token = before.takeLastWhile { !it.isWhitespace() }
            val full = if (token.isNotEmpty()) prefs.shortcuts[token] else null
            if (full != null) {
                ic.beginBatchEdit(); ic.deleteSurroundingText(token.length, 0); ic.commitText(full + text, 1); ic.endBatchEdit()
                expect(before.dropLast(token.length) + full + text, full.length - token.length + text.length)
                corrected = Correction(token, full, text)
                lastInsert = null; updateUndo(); refreshCaps(); refreshSuggestions()
                return
            }
        }
        if (text.isNotEmpty() && !text[0].isLetter() && text[0] != '\'' && language.kind != "phonetic") {
            val word = currentWord()
            // A capital in mid-sentence is likely a name (Pune, Shri): leave it alone.
            val pre = before.dropLast(word.length).trimEnd()
            val name = word.isNotEmpty() && word[0].isUpperCase() && pre.isNotEmpty() && pre.last() !in ".!?\n"
            // Only a word typed in full just now, and not one the user already changed back by hand.
            val start = if (selStart >= 0) selStart - word.length else -1
            val fresh = keyedRun >= word.length && !refixed(word, start)
            val fix = if (word.isNotEmpty() && fresh && !name && prefs.autoCorrect && suggestionsAllowed()) suggest.correction(word, fixBar()) else null
            if (fix != null) {
                if (start >= 0) { fixSpots.addLast(Triple(start, fix, now)); while (fixSpots.size > 8) fixSpots.removeFirst() }
                // Autocorrect: swap the slip for the fix as the word ends.
                ic.beginBatchEdit(); ic.deleteSurroundingText(word.length, 0); ic.commitText(fix + text, 1); ic.endBatchEdit()
                expect(before.dropLast(word.length) + fix + text, fix.length - word.length + text.length)
                corrected = Correction(word, fix, text)
                lastInsert = null; updateUndo(); refreshCaps(); refreshSuggestions()
                return
            }
            if (word.isNotEmpty() && canLearn()) {
                learnTyped(word)
                noteHandFix(word)
            }
        }
        ic.commitText(text, 1)
        expect(before + text, text.length)
        lastInsert = null; updateUndo(); refreshCaps(); refreshSuggestions()
    }

    /**
     * [word] starts at [start], where autocorrect changed a word a short while ago, and the user has
     * since made it something else by hand: their word wins. Counts as an undone fix, and a hand fix
     * that made it is forgotten.
     */
    private fun refixed(word: String, start: Int): Boolean {
        if (start < 0) return false
        val now = System.currentTimeMillis()
        fixSpots.removeAll { now - it.third > 10 * 60_000L }
        val spot = fixSpots.firstOrNull { it.first == start } ?: return false
        if (spot.second.equals(word, ignoreCase = true)) return false
        fixSpots.remove(spot)
        fixUndone()
        if (!learningOff()) suggest.forgetFix(word)
        return true
    }

    /** Text boxes for prose: not passwords, web addresses or email addresses. */
    private fun proseField(): Boolean {
        val info = currentInputEditorInfo ?: return false
        if (isPassword(info) || (info.inputType and InputType.TYPE_MASK_CLASS) != InputType.TYPE_CLASS_TEXT) return false
        val v = info.inputType and InputType.TYPE_MASK_VARIATION
        return v != InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS && v != InputType.TYPE_TEXT_VARIATION_URI &&
            v != InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
    }

    /**
     * Spaces around punctuation. "word ," becomes "word, " (the space before was a slip), and a
     * space typed right after that is not doubled. Marks typed in a row stay together ("word?! ").
     * ":" or ";" then a symbol is a smiley, so "word :)" stays as typed. True when it handled [text].
     */
    private fun punctSpacing(ic: android.view.inputmethod.InputConnection, text: String, before: String): Boolean {
        val moved = autoSpaced; autoSpaced = false
        if (!moved && (text.length != 1 || text[0] !in PunctRules.SPACE_AFTER) || !proseField()) return false
        val prev = before.dropLast(1)
        when (PunctRules.decide(before, text, moved)) {
            PunctRules.Action.NONE -> return false
            PunctRules.Action.SKIP_SPACE -> { lastSpaceAt = 0; refreshSuggestions(); return true }
            PunctRules.Action.SMILEY -> {
                val out = " ${prev.last()}$text"
                ic.beginBatchEdit(); ic.deleteSurroundingText(2, 0); ic.commitText(out, 1); ic.endBatchEdit()
                expect(prev.dropLast(1) + out, out.length - 2)
            }
            PunctRules.Action.SWAP -> {
                ic.beginBatchEdit(); ic.deleteSurroundingText(1, 0); ic.commitText("$text ", 1); ic.endBatchEdit()
                expect("$prev$text ", 1)
                autoSpaced = true
            }
        }
        lastSpaceAt = 0; lastInsert = null; updateUndo(); refreshCaps(); refreshSuggestions()
        return true
    }

    // --- Suggestions ---

    /** The letters right before the cursor, if the cursor sits at the end of a word. */
    private fun currentWord(): String {
        if (currentInputConnection == null) return ""
        val before = textBefore()
        if (before.isEmpty() || !before.last().isLetter() && before.last() != '\'') return ""
        val after = textAfter()
        if (after.isNotEmpty() && after[0].isLetter()) return ""
        var i = before.length
        while (i > 0 && (before[i - 1].isLetter() || before[i - 1] == '\'')) i--
        return before.substring(i)
    }

    /**
     * The word the cursor sits in or right after, split at the cursor: (letters before, letters
     * after). Used when the cursor is moved onto a word to fix it. Empty when not on a word.
     */
    private fun wordAtCursor(): Pair<String, String> {
        val ic = currentInputConnection ?: return "" to ""
        val before = textBefore()
        var i = before.length
        while (i > 0 && (before[i - 1].isLetter() || before[i - 1] == '\'')) i--
        val head = before.substring(i)
        if (!textAfter().let { it.isNotEmpty() && it[0].isLetter() }) return head to ""
        val after = ic.getTextAfterCursor(48, 0)?.toString().orEmpty()
        return head to after.takeWhile { it.isLetter() || it == '\'' }
    }

    /** Unknown words the user typed and left as they were, this session (they may come back to fix them). */
    private val leftAsTyped = LinkedHashMap<String, Int>()

    /** The user typed [word] themselves: learn it, and remember it if it is not a known word. */
    private fun learnTyped(word: String) {
        if (!suggest.isWord(word)) {
            val k = Suggest.fold(word)
            leftAsTyped[k] = (leftAsTyped[k] ?: 0) + 1
            while (leftAsTyped.size > 200) leftAsTyped.remove(leftAsTyped.keys.first())
        }
        suggest.learn(word)
    }

    /**
     * The strip replaced [typo] with [word]. If [typo] was a word the user typed and left as it was,
     * it was a mistake: take it back out of the learned words, and fix it this way next time.
     * The picked word itself is never learned (it came from the keyboard, not the user).
     */
    private fun correctedLater(typo: String, word: String) {
        val k = Suggest.fold(typo)
        val n = leftAsTyped[k] ?: return
        if (n <= 1) leftAsTyped.remove(k) else leftAsTyped[k] = n - 1
        if (learningOff()) return
        suggest.unlearn(typo)
        suggest.learnFix(typo, word)
    }

    private fun suggestionsAllowed(): Boolean {
        val info = currentInputEditorInfo ?: return false
        if (!prefs.suggestions || isPassword(info)) return false
        if ((info.inputType and InputType.TYPE_MASK_CLASS) != InputType.TYPE_CLASS_TEXT) return false
        val v = info.inputType and InputType.TYPE_MASK_VARIATION
        return v != InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS && v != InputType.TYPE_TEXT_VARIATION_URI &&
            v != InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS && (info.inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) == 0
    }

    /** Coalesce bursts (typing, key repeat, cursor moves) into one update per frame. */
    /** Learn words only where suggestions are allowed, and never in incognito fields. */
    private fun canLearn(): Boolean = suggestionsAllowed() && !learningOff()

    private fun refreshSuggestions() {
        if (!::strip.isInitialized) return
        main.removeCallbacks(suggestSoon); main.post(suggestSoon)
    }

    private fun refreshSuggestionsNow() {
        if (!::strip.isInitialized) return
        if (moreFor.isNotEmpty() && moreFor != (if (latin.isNotEmpty()) latin.toString() else currentWord())) closeMore()
        if (latin.isNotEmpty()) { phoneticCands.takeIf { it.isNotEmpty() }?.let { showSuggestions(latin.toString(), listOf(latin.toString()) + it.take(3), plain = true) }; return }
        val on = qwerty.visibility == View.VISIBLE && suggestionsAllowed()
        var word = if (on) currentWord() else ""
        var tail = ""
        // Cursor moved into the middle of a word (to fix it): suggest for the whole word.
        if (on && word.isEmpty()) wordAtCursor().let { (head, after) -> if (after.isNotEmpty()) { word = head + after; tail = after } }
        val seq = ++suggestSeq
        if (word.isEmpty()) { stripTail = ""; showSuggestions(word, emptyList()); return }
        // Look up words off the main thread, so fast typing never waits for the dictionary.
        suggest.suggestAsync(word) { list -> main.post { if (seq == suggestSeq) { stripTail = tail; showSuggestions(word, list) } } }
    }

    /** Letters of the shown word that are after the cursor (cursor in mid-word), else empty. */
    private var stripTail = ""

    private var suggestSeq = 0

    private fun showSuggestions(word: String, list: List<String>, plain: Boolean = false) {
        if (list.isEmpty()) {
            if (strip.visibility != View.GONE) { strip.visibility = View.GONE; toolIcons.visibility = View.VISIBLE }
            showClipChip()
            return
        }
        // Slots built once and reused, so a key press only changes text (no new views, no re-layout).
        // Three for English letters; four for Hindi and Marathi, whose words are short on screen.
        if (stripSlots.isEmpty()) for (i in 0 until 4) {
            if (i > 0) stripDividers += divider().also { strip.addView(it) }
            stripSlots += TextView(this).apply {
                textSize = 16f; gravity = Gravity.CENTER; maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                background = pal.keyBg(pal.bg)
                setOnClickListener { v -> keys.flushPending(); (tag as? Pair<*, *>)?.let { (typed, w) -> keys.feedback(v); pick(typed as String, w as String) } }
            }.also { strip.addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)) }
        }
        if (emojiSlot == null) {
            emojiDivider = divider().also { strip.addView(it) }
            emojiSlot = TextView(this).apply {
                textSize = 20f; gravity = Gravity.CENTER; maxLines = 1
                background = pal.keyBg(pal.bg)
                setOnClickListener { v -> keys.flushPending(); (tag as? Pair<*, *>)?.let { (typed, e) -> keys.feedback(v); appendEmoji(typed as String, e as String) } }
            }.also { strip.addView(it, LinearLayout.LayoutParams(pal.dp(52), LinearLayout.LayoutParams.MATCH_PARENT)) }
        }
        if (moreKey == null) {
            // Expand: swap the keys for many more word choices (tap again to go back to the keys).
            moreKey = keys.key("More words", 0f, icon = R.drawable.ic_expand_more) { toggleMore() }.apply {
                background = pal.keyBg(pal.bg)
            }.also { strip.addView(it, LinearLayout.LayoutParams(pal.dp(40), LinearLayout.LayoutParams.MATCH_PARENT)) }
        }
        val slots = if (plain) 4 else 3
        stripSlots.forEachIndexed { i, tv -> tv.visibility = if (i < slots) View.VISIBLE else View.GONE }
        stripDividers.forEachIndexed { i, d -> d.visibility = if (i + 1 < slots) View.VISIBLE else View.GONE }
        moreKey?.visibility = if (word.isNotEmpty() && stripTail.isEmpty() && (plain || language.kind == "latin" && language.id != "en")) View.VISIBLE else View.GONE
        // Smart emoji: one that means the word ("pizza"), else the one used most. Tapping adds it after the word.
        val emoji = if (plain || !prefs.emojiSuggest || word.isEmpty() || stripTail.isNotEmpty()) null
            else EmojiIndex.get(this)?.forWord(word, prefs.emojiCounts) ?: EmojiUse.top(prefs)
        emojiSlot?.apply {
            text = emoji.orEmpty(); tag = emoji?.let { word to it }
            contentDescription = emoji?.let { e -> "Add ${EmojiIndex.get(this@BolkeyIme)?.name(e) ?: "emoji"} after the word" }
            visibility = if (emoji != null) View.VISIBLE else View.GONE
        }
        emojiDivider?.visibility = emojiSlot?.visibility ?: View.GONE
        stripSlots.forEachIndexed { i, tv ->
            val w = list.getOrNull(i)
            val best = list.size > 1 && i == 1
            tv.text = when { w == null -> ""; plain || suggest.isWord(w) -> w; else -> "\u201C$w\u201D" }
            tv.tag = w?.let { word to it }
            tv.isEnabled = w != null
            tv.contentDescription = w?.let { "Use $it" }
            tv.setTextColor(if (best) pal.text else pal.muted)
            tv.typeface = if (best) medium else android.graphics.Typeface.DEFAULT
        }
        if (strip.visibility != View.VISIBLE) { toolIcons.visibility = View.GONE; strip.visibility = View.VISIBLE; showClipChip() }
    }

    private val stripSlots = ArrayList<TextView>()
    private val stripDividers = ArrayList<View>()
    private var moreKey: KeyView? = null
    private lateinit var moreGrid: android.widget.ScrollView
    /** The word the open list of choices is for (empty when the list is closed). */
    private var moreFor = ""

    /** Open or close the full list of word choices for the word being typed. */
    private fun toggleMore() { if (moreFor.isNotEmpty()) closeMore() else openMore() }

    private fun openMore() {
        val typed = if (latin.isNotEmpty()) latin.toString() else currentWord()
        if (typed.isEmpty()) return
        val list = if (latin.isNotEmpty()) phonetic?.candidates(typed, 48).orEmpty() else suggest.more(typed, 40)
        if (list.isEmpty()) return
        moreFor = typed
        val box = wordGrid(this, pal, list) { v, w -> keys.feedback(v); closeMore(); pick(typed, w) }
        moreGrid.removeAllViews(); moreGrid.addView(box); moreGrid.scrollTo(0, 0)
        moreGrid.visibility = View.VISIBLE
        moreKey?.setIcon(R.drawable.ic_expand_less, "Back to the keys")
    }

    private fun closeMore() {
        if (!::moreGrid.isInitialized) return
        moreFor = ""
        if (moreGrid.visibility != View.GONE) { moreGrid.visibility = View.GONE; moreGrid.removeAllViews() }
        moreKey?.setIcon(R.drawable.ic_expand_more, "More words")
    }
    private var emojiSlot: TextView? = null
    private var emojiDivider: View? = null

    private fun divider() = View(this).apply {
        setBackgroundColor(pal.divider)
        layoutParams = LinearLayout.LayoutParams(pal.dp(1), pal.dp(20)).apply { gravity = Gravity.CENTER_VERTICAL }
    }

    /** Strip emoji tapped: keep the word as typed and add the emoji after it ("pizza 🍕 "). */
    private fun appendEmoji(typed: String, e: String) {
        val ic = currentInputConnection ?: return
        settleCorrection()
        val before = textBefore()
        if (!before.endsWith(typed)) { type(e); emojiUsed(e); return }   // the word moved on: just type the emoji
        wordKeys = 0; autoSpaced = false
        val add = " $e "
        ic.commitText(add, 1)
        expect(before + add, add.length)
        if (canLearn()) { learnTyped(typed); noteHandFix(typed) }
        emojiUsed(e)
        lastSpaceAt = 0; lastInsert = null; updateUndo(); refreshCaps(); refreshSuggestions()
    }
    private val medium by lazy { android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL) }

    /** Replace the word being typed with [w], plus a space. */
    private fun pick(typed: String, w: String) {
        val ic = currentInputConnection ?: return
        if (latin.isNotEmpty()) {
            // Phonetic: the picked word (or the English letters as typed) replaces the word being built.
            ic.commitText("$w ", 1); latin.clear(); forgetText()
            lastSpaceAt = System.currentTimeMillis(); lastInsert = null; updateUndo(); refreshSuggestions()
            return
        }
        settleCorrection()
        wordKeys = 0; autoSpaced = false
        val tail = stripTail.takeIf { it.isNotEmpty() && typed.endsWith(it) && textAfter().startsWith(it.take(1)) }.orEmpty()
        val head = typed.dropLast(tail.length)
        val before = textBefore()
        if (!before.endsWith(head)) { refreshSuggestions(); return }   // the text moved on under the tap
        // An old word, not the one being typed: the cursor was moved onto it (mid-word, or right after
        // a word typed and left earlier). Swap the word in place, no extra space.
        val revisit = tail.isNotEmpty() || Suggest.fold(typed) in leftAsTyped
        val add = if (revisit && (tail.isNotEmpty() || textAfter().firstOrNull()?.isWhitespace() == true)) w else "$w "
        ic.beginBatchEdit()
        ic.deleteSurroundingText(head.length, tail.length)
        ic.commitText(add, 1)
        ic.endBatchEdit()
        if (tail.isNotEmpty()) forgetText() else expect(before.dropLast(head.length) + add, add.length - head.length)
        stripTail = ""
        if (canLearn()) {
            when {
                // The user kept their own spelling on purpose: it is their word now.
                w == typed && !suggest.isWord(w) -> { repeat(Suggest.LEARN_AFTER) { suggest.learn(w) }; leftAsTyped.remove(Suggest.fold(w)) }
                w != typed -> correctedLater(typed, w)
            }
        }
        lastSpaceAt = if (add.endsWith(" ")) System.currentTimeMillis() else 0
        lastInsert = null; updateUndo(); refreshCaps(); refreshSuggestions()
    }

    override fun moveCursor(steps: Int) {
        val code = if (steps < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
        repeat(kotlin.math.abs(steps)) { sendDownUpKeyEvents(code) }
        forgetText(); wordKeys = 0; autoSpaced = false
        lastInsert = null; updateUndo(); refreshCaps(); refreshSuggestions()
    }

    /** Delete the word before the cursor, plus the spaces before it. */
    override fun deleteWord() {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(100, 0)?.toString() ?: return
        if (before.isEmpty()) return
        var i = before.length
        while (i > 0 && before[i - 1].isWhitespace()) i--
        while (i > 0 && !before[i - 1].isWhitespace()) i--
        ic.deleteSurroundingText(before.length - i, 0)
        forgetText(); wordKeys = 0; autoSpaced = false
        lastInsert = null; updateUndo(); refreshCaps(); refreshSuggestions()
    }

    /** Shift with text selected: lowercase, then UPPERCASE, then Title Case, then round again. The text stays selected. */
    override fun cycleSelectionCase(): String? {
        val ic = currentInputConnection ?: return null
        if (selStart < 0 || selStart == selEnd) return null
        val text = ic.getSelectedText(0)?.toString()?.takeIf { t -> t.any { it.lowercaseChar() != it.uppercaseChar() } } ?: return null
        val start = minOf(selStart, selEnd)
        val next = when (text) {
            text.lowercase() -> text.uppercase()
            text.uppercase() -> titleCase(text)
            else -> text.lowercase()
        }
        ic.beginBatchEdit(); ic.commitText(next, 1); ic.setSelection(start, start + next.length); ic.endBatchEdit()
        forgetText()
        lastInsert = null; updateUndo()
        return when (next) { text.uppercase() -> "UPPER"; text.lowercase() -> "LOWER"; else -> "TITLE" }
    }

    private fun titleCase(t: String): String {
        val sb = StringBuilder(t.length); var startOfWord = true
        for (c in t) { sb.append(if (startOfWord) c.uppercaseChar() else c.lowercaseChar()); startOfWord = c.isWhitespace() || c == '-' || c == '(' || c == '"' }
        return sb.toString()
    }

    /** Backspace slide: where the cursor was when it began, and the text before it then. */
    private var slideEnd = -1
    private var slideText = ""

    override fun selectWordsBack(n: Int) {
        val ic = currentInputConnection ?: return
        if (slideEnd < 0) {
            if (latin.isNotEmpty()) commitComposing()
            slideEnd = cursorAt(); slideText = ic.getTextBeforeCursor(500, 0)?.toString().orEmpty()
            if (slideEnd < 0) return
        }
        var i = slideText.length
        repeat(n) {
            while (i > 0 && slideText[i - 1].isWhitespace()) i--
            while (i > 0 && !slideText[i - 1].isWhitespace()) i--
        }
        ic.setSelection(slideEnd - (slideText.length - i), slideEnd)
    }

    override fun endWordSlide(delete: Boolean) {
        val ic = currentInputConnection ?: return
        if (slideEnd < 0) return
        if (delete) ic.commitText("", 1) else ic.setSelection(slideEnd, slideEnd)
        slideEnd = -1; slideText = ""
        forgetText(); wordKeys = 0; autoSpaced = false
        lastInsert = null; updateUndo(); refreshCaps(); refreshSuggestions()
    }

    // --- Languages ---

    private val latin = StringBuilder()
    private var phoneticCands: List<String> = emptyList()
    private var phonetic: Phonetic? = null
    private var phoneticId: String? = null
    private var phoneticStamp = 0L
    private var language: LangPacks.Info = LangPacks.ENGLISH

    /** Phonetic typing applies to plain text fields on the keys page, once the pack is loaded. */
    private fun phoneticOn(): Boolean = language.kind == "phonetic" && phonetic != null && phoneticId == language.id &&
        ::qwerty.isInitialized && qwerty.visibility == View.VISIBLE && suggestionsAllowed()

    /** Load the chosen language (falls back to English if its pack was removed). */
    private fun applyLanguage() {
        val langs = LangPacks.languages(this)
        language = langs.firstOrNull { it.id == prefs.language } ?: LangPacks.ENGLISH
        if (::qwerty.isInitialized) qwerty.spaceLabel = if (langs.size > 1) language.short else "space"
        // The globe key always shows the language in use, on both the keys and the mic screen.
        if (::globe.isInitialized) { globe.badge = LangPacks.badge(language); globe.contentDescription = "Language: ${language.name}. Tap for next, hold to switch keyboard." }
        suggest.setExtra(if (language.kind == "latin" && language.id != "en") language.id else null)
        // Load again when the pack file changed (an update with a bigger word list).
        val stamp = LangPacks.file(this, language.id).lastModified()
        if (language.kind == "phonetic" && (phoneticId != language.id || phoneticStamp != stamp)) {
            val id = language.id
            phonetic = null; phoneticId = null; phoneticStamp = stamp
            Thread {
                val p = runCatching { Phonetic(this, id) }.getOrNull()
                main.post { if (language.id == id && p != null) { phonetic = p; phoneticId = id } }
            }.start()
        }
    }

    private fun nextLanguage() {
        val langs = LangPacks.languages(this)
        if (langs.size < 2) { say("Only English is installed. Add languages in Bolkey settings, Languages."); keys.preview?.note(globe, "Add languages in settings"); return }
        if (latin.isNotEmpty()) commitComposing()
        val i = langs.indexOfFirst { it.id == language.id }
        prefs.language = langs[(i + 1) % langs.size].id
        applyLanguage()
        keys.preview?.note(globe, language.name)
        refreshCaps(); refreshSuggestions()
    }

    private fun compose(c: Char) {
        settleCorrection()
        latin.append(c.lowercaseChar())
        showComposing()
    }

    /** Show the best word for the letters so far, in the text (underlined, not final yet) and in the strip. */
    private fun showComposing() {
        val ic = currentInputConnection ?: return
        val p = phonetic ?: return
        phoneticCands = p.candidates(latin.toString())
        ic.setComposingText(phoneticCands.first(), 1)
        forgetText()
        lastInsert = null; updateUndo()
        showSuggestions(latin.toString(), listOf(latin.toString()) + phoneticCands.take(3), plain = true)
    }

    /** Keep the word as shown and start a new one. */
    private fun commitComposing() {
        currentInputConnection?.finishComposingText()
        latin.clear(); phoneticCands = emptyList(); forgetText()
    }

    /** Clipboard "Edit": open a small editor in Bolkey's settings app. */
    /** Opens the snippet editor in settings. [key] null makes a new snippet. */
    private fun editSnippet(key: String?) {
        startActivity(Intent(this, SetupActivity::class.java).putExtra(SetupActivity.EDIT_SNIPPET, key ?: "").putExtra(SetupActivity.TOKEN, SetupActivity.newToken()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun editClip(c: String) {
        startActivity(Intent(this, SetupActivity::class.java).putExtra(SetupActivity.EDIT_CLIP, c).putExtra(SetupActivity.TOKEN, SetupActivity.newToken()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Should the next typed letter be a capital? Uses Android's own sentence rules. */
    private fun wantsCap(): Boolean {
        val info = currentInputEditorInfo ?: return false
        if (language.kind == "phonetic") return false   // Devanagari has no capitals
        if (!prefs.autoCap || (info.inputType and InputType.TYPE_MASK_CLASS) != InputType.TYPE_CLASS_TEXT) return false
        val v = info.inputType and InputType.TYPE_MASK_VARIATION
        if (v == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS || v == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS ||
            v == InputType.TYPE_TEXT_VARIATION_URI || isPassword(info)) return false
        // Same rule as Android's sentence caps, from the text we already hold: start of the field,
        // a new line, or a space after . ! ?
        val b = textBefore()
        if (b.isEmpty() || b.endsWith("\n")) return true
        val t = b.trimEnd()
        return t.length < b.length && (t.isEmpty() || t.last() in ".!?")
    }

    private fun refreshCaps() { if (::qwerty.isInitialized) qwerty.autoCap(wantsCap()) }

    override fun backspace() {
        val ic = currentInputConnection ?: return
        if (latin.isNotEmpty()) {
            latin.deleteCharAt(latin.length - 1)
            if (latin.isEmpty()) { ic.setComposingText("", 1); ic.finishComposingText(); forgetText(); refreshSuggestions() }
            else showComposing()
            return
        }
        wordKeys = (wordKeys - 1).coerceAtLeast(0); autoSpaced = false
        corrected?.let { c ->
            corrected = null
            val before = textBefore()
            if (selStart != selEnd || !before.endsWith(c.fixed + c.sep)) fixKept()
            else {
                fixUndone()
                // Backspace right after an autocorrect: put the typed word back, and learn it.
                val n = c.fixed.length + c.sep.length
                ic.beginBatchEdit(); ic.deleteSurroundingText(n, 0); ic.commitText(c.typed + c.sep, 1); ic.endBatchEdit()
                expect(before.dropLast(n) + c.typed + c.sep, c.typed.length - c.fixed.length)
                if (canLearn()) repeat(Suggest.LEARN_AFTER) { suggest.learn(c.typed) }
                wordKeys = 0; fixSpots.removeAll { it.second == c.fixed }
                lastSpaceAt = 0; lastInsert = null; updateUndo(); refreshCaps(); refreshSuggestions()
                return
            }
        }
        if (selStart != selEnd && selStart >= 0) { ic.commitText("", 1); forgetText() }
        else {
            val before = beforeCache
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            // Keep the cache only while it still holds enough text to be trusted.
            if (before != null && before.isNotEmpty() && !before.last().isSurrogate() && (before.length > 24 || before.length >= selStart)) expect(before.dropLast(1), -1)
            else forgetText()
        }
        lastInsert = null; updateUndo(); refreshCaps(); refreshSuggestions()
    }

    override fun enter() {
        val ei = currentInputEditorInfo ?: return
        val action = ei.imeOptions and EditorInfo.IME_MASK_ACTION
        val noAction = (ei.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        if (!noAction && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
            currentInputConnection?.performEditorAction(action)
        } else sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
        forgetText()
        lastInsert = null; updateUndo(); refreshCaps()
    }

    companion object {
        /** Label on Android's clipboard for a dictation Bolkey could not type. */
        private const val RESCUED = "Bolkey dictation"
        private const val SPEECH_LEVEL = 0.12f
        /** unloadAfterMin value meaning "free the model when I switch to keys or close the keyboard". */
        const val UNLOAD_ON_KEYS = -1
        /** Each older kept or undone fix weighs a bit less (about the last 50 count). */
        private const val FIX_FADE = 0.98f
        private const val PIECE_MIN_S = 20f
        private const val PIECE_MAX_S = 30f
        private const val PIECE_PAUSE_MS = 600L
        /** Clean-up reads at most this much text on each side of the cursor (when the app does not share it all). */
        private const val CLEAN_MAX_CHARS = 20_000
        /** A dictation this long (in words) gets the Clean-up model loaded, ready for a tap. */
        private const val WARM_WORDS = 12
    }

    private fun isPassword(info: EditorInfo): Boolean {
        val v = info.inputType and InputType.TYPE_MASK_VARIATION
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        return (cls == InputType.TYPE_CLASS_TEXT && (v == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            v == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD || v == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) ||
            (cls == InputType.TYPE_CLASS_NUMBER && v == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
    }
}
