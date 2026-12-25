package me.itishri.bolkey

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/**
 * First-run setup: turn Bolkey on, switch to it, allow the mic, get the English voice model.
 * Every step reads its state from the system, so the screen always resumes where the user left
 * off, even after they leave for system settings or close the app mid-download.
 */
class Onboarding(
    private val ctx: Context,
    private val host: SettingsHost,
    /** Test hook: a fixed state instead of asking the system. */
    private val probe: (() -> State)? = null,
    private val finish: () -> Unit,
) {
    data class State(
        val enabled: Boolean,
        val current: Boolean,
        val mic: Boolean,
        val model: Boolean,
        /** Download progress 0..1 while the model downloads, else null. */
        val progress: Float? = null,
        val problem: String? = null,
        /** Free space where models go, in bytes; -1 if unknown. */
        val free: Long = -1L,
    ) {
        val done get() = listOf(enabled, current, mic, model)
        val all get() = done.all { it }
        /** Index of the first step not done yet. */
        val step get() = done.indexOf(false).let { if (it < 0) 4 else it }
    }

    private val pal = Palette(ctx)
    private val prefs = Prefs(ctx)
    private val sp = ctx.getSharedPreferences("bolkey", Context.MODE_PRIVATE)
    private val hub = EngineHub(ctx)
    private val downloads = Downloads(ctx, hub.modelsDir)
    private val ui = Handler(Looper.getMainLooper())
    private var notice: String? = null

    val root = FrameLayout(ctx).apply { setBackgroundColor(pal.bg) }
    private val scroll = ScrollView(ctx).apply { isFillViewport = true }
    private val page = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(pal.dp(20), pal.dp(40), pal.dp(20), pal.dp(24))
    }
    private val tryBox = EditText(ctx).apply {
        hint = "Tap here, then tap the mic and talk"
        setTextColor(pal.text); setHintTextColor(pal.muted); textSize = 16f
        minLines = 3; gravity = Gravity.TOP
        background = pal.rounded(pal.bg, 14, pal.divider)
        setPadding(pal.dp(16), pal.dp(14), pal.dp(16), pal.dp(14))
    }

    private val poll = object : Runnable {
        override fun run() {
            render()
            if (model()?.let { downloads.isActive(it) } == true) ui.postDelayed(this, 1000)
        }
    }

    init {
        scroll.addView(page)
        root.addView(scroll)
        render()
    }

    fun resume() { ui.removeCallbacks(poll); ui.post(poll) }
    fun pause() = ui.removeCallbacks(poll)

    /** The English model we offer: Fluid Speech Pro, or failing that the first English download. */
    private fun model(): EngineSpec? = runCatching { hub.specs() }.getOrDefault(emptyList()).let { s ->
        s.firstOrNull { it.id == "fluid-speech-pro-en" } ?: s.firstOrNull { it.downloadable && "en" in it.langs }
    }

    private fun state(): State {
        probe?.let { return it() }
        val imm = runCatching { ctx.getSystemService(InputMethodManager::class.java) }.getOrNull()
        val enabled = imm?.enabledInputMethodList?.any { it.packageName == ctx.packageName } == true
        val current = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.startsWith("${ctx.packageName}/") == true
        val mic = ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        // Any ready English model counts, including one the user imported by hand.
        val ready = hub.ready().any { "en" in it.langs || it.langs.isEmpty() }
        val p = if (ready) null else model()?.let { downloads.progress(it) }?.takeIf { it.active }
        return State(enabled, current, mic, ready,
            progress = p?.let { if (it.total > 0) it.done.toFloat() / it.total else 0f },
            problem = p?.failed,
            free = runCatching { hub.modelsDir.apply { mkdirs() }.usableSpace }.getOrDefault(-1L))
    }

    fun render() {
        val y = scroll.scrollY
        page.removeAllViews()
        val s = state()
        header(s)
        notice?.let { page.addView(banner(it)) }
        if (s.all) ready() else steps(s)
        page.addView(View(ctx), LinearLayout.LayoutParams(1, 0, 1f))   // pushes the footer down
        if (!s.all) page.addView(textButton("Skip for now") { complete() }.apply {
            (layoutParams as LinearLayout.LayoutParams).gravity = Gravity.CENTER_HORIZONTAL
        })
        scroll.post { scroll.scrollTo(0, y) }
    }

    private fun header(s: State) {
        page.addView(FrameLayout(ctx).apply {
            background = pal.rounded(Color.parseColor("#173F3A"), 16)
            addView(ImageView(ctx).apply { setImageResource(R.drawable.ic_launcher_foreground) },
                FrameLayout.LayoutParams(pal.dp(84), pal.dp(84), Gravity.CENTER))
        }, LinearLayout.LayoutParams(pal.dp(56), pal.dp(56)))
        page.addView(label(if (s.all) "You're all set" else "Set up Bolkey", 28f, pal.text, medium = true).apply {
            setPadding(0, pal.dp(20), 0, pal.dp(6))
        })
        page.addView(label(
            if (s.all) "Bolkey is your keyboard now. Talk first, type when you need to."
            else "A voice-first keyboard. Everything you say stays on this phone.",
            15f, pal.muted))
        // Four segments, one per step.
        val bar = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        s.done.forEachIndexed { i, d ->
            bar.addView(View(ctx).apply { background = pal.rounded(if (d) pal.accent else pal.divider, 2) },
                LinearLayout.LayoutParams(0, pal.dp(4), 1f).apply { if (i > 0) marginStart = pal.dp(6) })
        }
        page.addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = pal.dp(24) })
        page.addView(label(if (s.all) "4 of 4 done" else "Step ${s.step + 1} of 4", 13f, pal.muted).apply { setPadding(0, pal.dp(8), 0, pal.dp(16)) })
    }

    private fun steps(s: State) {
        val card = card()
        val m = model()
        val size = m?.sizeBytes?.takeIf { it > 0 }?.let { " (${mb(it)})" } ?: ""
        step(card, 0, s, R.drawable.ic_keyboard, "Turn on Bolkey",
            "Find Bolkey in the list of keyboards and turn it on. Android warns that any keyboard can read what you type: Bolkey keeps it all on this phone. Then come back here.") {
            action(it, "Open keyboard settings") { host.open(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        }
        step(card, 1, s, R.drawable.ic_swap_horiz, "Switch to Bolkey",
            "Pick Bolkey as the keyboard you use now. You can switch back any time with the keyboard key or globe.") {
            action(it, "Choose keyboard") { ctx.getSystemService(InputMethodManager::class.java)?.showInputMethodPicker() }
        }
        step(card, 2, s, R.drawable.ic_mic, "Allow the microphone",
            "Bolkey listens only while the mic button is on. Audio is turned into text on this phone and never sent anywhere.") {
            val asks = sp.getInt("micAsks", 0)
            if (asks >= 2) {
                it.addView(label("No prompt? Open App info, then Permissions, then Microphone.", 14f, pal.muted).apply { setPadding(0, pal.dp(8), 0, 0) })
                action(it, "Open app info") {
                    host.open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")))
                }
            } else action(it, "Allow microphone") { sp.edit().putInt("micAsks", asks + 1).apply(); host.askMic() }
        }
        step(card, 3, s, R.drawable.ic_download, "Get the English voice model",
            "${m?.name ?: "The voice model"}$size runs fully offline. Download it once; it keeps working without internet.") { box ->
            when {
                m == null -> box.addView(label("No model is listed in this build.", 14f, pal.muted))
                s.progress != null -> download(box, m, s)
                else -> {
                    space(box, m.sizeBytes, s.free)
                    if (s.free >= 0 && s.free < need(m)) {
                        action(box, "Free up space") { host.open(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS)) }
                        box.addView(textButton("Check again") { render() })
                    } else {
                        box.addView(switchRow("Wi-Fi only", prefs.wifiOnly) { prefs.wifiOnly = it })
                        action(box, "Download$size") { start(m) }
                    }
                }
            }
        }
        page.addView(card)
    }

    /** One step row. Done steps fold to a single line; the current one opens with its text and action. */
    private fun step(card: LinearLayout, i: Int, s: State, icon: Int, title: String, about: String, open: (LinearLayout) -> Unit) {
        val done = s.done[i]
        val now = i == s.step
        if (card.childCount > 0) card.addView(View(ctx).apply { setBackgroundColor(pal.divider) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply { marginStart = pal.dp(68) })
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(pal.dp(16), pal.dp(16), pal.dp(16), pal.dp(16))
            gravity = if (now) Gravity.TOP else Gravity.CENTER_VERTICAL
        }
        row.addView(ImageView(ctx).apply {
            setImageResource(if (done) R.drawable.ic_check else icon)
            imageTintList = ColorStateList.valueOf(when { done -> pal.onAccent; now -> pal.accent; else -> pal.muted })
            background = when { done -> pal.rounded(pal.accent, 18); now -> pal.rounded(pal.accentSoft, 18); else -> pal.rounded(Color.TRANSPARENT, 18, pal.divider) }
            scaleType = ImageView.ScaleType.CENTER
            setPadding(pal.dp(8), pal.dp(8), pal.dp(8), pal.dp(8))
            contentDescription = if (done) "Done" else null
        }, LinearLayout.LayoutParams(pal.dp(36), pal.dp(36)).apply { marginEnd = pal.dp(16) })
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        col.addView(label(title, 16f, if (done || !now) pal.muted else pal.text, medium = now).apply {
            if (now) setPadding(0, pal.dp(7), 0, 0)
        })
        if (now) {
            col.addView(label(about, 14f, pal.muted).apply { setPadding(0, pal.dp(6), 0, 0); setLineSpacing(0f, 1.15f) })
            open(col)
        }
        row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(row)
    }

    private fun download(box: LinearLayout, m: EngineSpec, s: State) {
        val pct = ((s.progress ?: 0f) * 100).toInt().coerceIn(0, 100)
        box.addView(ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progress = pct
            progressTintList = ColorStateList.valueOf(pal.accent)
            progressBackgroundTintList = ColorStateList.valueOf(pal.divider)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, pal.dp(6)).apply { topMargin = pal.dp(16) })
        val got = (m.sizeBytes * (s.progress ?: 0f)).toLong()
        val line = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        line.addView(label(s.problem?.replaceFirstChar { it.uppercase() } ?: "${mb(got)} of ${mb(m.sizeBytes)}", 14f,
            if (s.problem != null) pal.text else pal.muted), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        line.addView(textButton("Cancel") { downloads.cancel(m); notice = null; render() })
        box.addView(line, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = pal.dp(4) })
        box.addView(label("You can leave this screen. The download carries on, and this page picks up where it is.", 13f, pal.muted))
        if (s.problem?.startsWith("download failed") == true) action(box, "Try again") { start(m) }
    }

    /** Download size against free space, with a warning when the model will not fit or only just fits. */
    private fun space(box: LinearLayout, size: Long, free: Long) {
        if (size <= 0) return
        val facts = "Download: ${human(size)}" + if (free >= 0) ". Free on this phone: ${human(free)}." else "."
        box.addView(label(facts, 14f, pal.text).apply { setPadding(0, pal.dp(10), 0, 0) })
        val warn = when {
            free < 0 -> null
            free < size + MARGIN -> "Not enough space. Free up at least ${human(size + MARGIN - free)}, then tap Check again."
            free < size + LOW -> "This fits, but leaves less than 1 GB free on the phone."
            else -> null
        }
        warn?.let { box.addView(label(it, 14f, pal.accent, medium = true).apply { setPadding(0, pal.dp(6), 0, 0) }) }
    }

    private fun need(m: EngineSpec) = m.sizeBytes + MARGIN

    private fun start(m: EngineSpec) {
        val free = hub.modelsDir.apply { mkdirs() }.usableSpace
        if (free < need(m)) {
            notice = "Not enough space: ${m.name} needs ${mb(m.sizeBytes)} and ${mb(free)} is free."
            render(); return
        }
        notice = null
        downloads.start(m, prefs.wifiOnly)
        hub.selectedId = m.id
        resume()
    }

    private fun ready() {
        val card = card()
        card.setPadding(pal.dp(16), pal.dp(16), pal.dp(16), pal.dp(16))
        card.addView(label("Try it", 16f, pal.text, medium = true))
        card.addView(label("Tap the box. Bolkey opens with the mic ready. Tap it, talk, then tap again.", 14f, pal.muted).apply {
            setPadding(0, pal.dp(4), 0, pal.dp(12))
        })
        (tryBox.parent as? LinearLayout)?.removeView(tryBox)
        card.addView(tryBox)
        page.addView(card)
        layoutQuestion()
        page.addView(label("Typing, languages, snippets and the rest are in settings. The defaults are fine to start.", 14f, pal.muted).apply {
            setPadding(pal.dp(4), pal.dp(16), pal.dp(4), 0)
        })
        page.addView(View(ctx), LinearLayout.LayoutParams(1, pal.dp(24)))
        page.addView(button("Done") { complete() }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, pal.dp(52)))
    }

    /** Optional: symbols where the user's last keyboard had them. */
    private fun layoutQuestion() {
        val card = card()
        card.setPadding(0, pal.dp(16), 0, pal.dp(8))
        card.addView(label("Which keyboard did you use before?", 16f, pal.text, medium = true).apply { setPadding(pal.dp(16), 0, pal.dp(16), 0) })
        card.addView(label("Bolkey puts the symbols where that one has them. You can change this in Look and feel.", 14f, pal.muted).apply {
            setPadding(pal.dp(16), pal.dp(4), pal.dp(16), pal.dp(8))
        })
        val now = KeyLayout.byId(prefs.keyLayout)
        KeyLayout.ALL.sortedBy { it === KeyLayout.BOLKEY }.forEach { l ->
            val on = l === now
            val name = if (l === KeyLayout.BOLKEY) "Another one" else l.name
            card.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                minimumHeight = pal.dp(48); setPadding(pal.dp(16), 0, pal.dp(16), 0)
                background = pal.keyBg(pal.surface, 0)
                contentDescription = name + if (on) ", picked" else ""
                addView(label(name, 15f, pal.text), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(ImageView(ctx).apply {
                    setImageResource(if (on) R.drawable.ic_check_circle else R.drawable.ic_radio_button_unchecked)
                    imageTintList = ColorStateList.valueOf(if (on) pal.accent else pal.muted)
                }, LinearLayout.LayoutParams(pal.dp(24), pal.dp(24)))
                setOnClickListener { prefs.keyLayout = l.id; render() }
            })
        }
        page.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = pal.dp(16) })
    }

    private fun complete() {
        sp.edit().putBoolean(DONE, true).apply()
        pause()
        finish()
    }

    // --- Small views ---

    private fun card() = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = pal.rounded(pal.surface, 20)
        clipToOutline = true
    }

    private fun action(box: LinearLayout, t: String, f: () -> Unit) =
        box.addView(button(t, f), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, pal.dp(48)).apply { topMargin = pal.dp(16) })

    private fun button(t: String, f: () -> Unit) = TextView(ctx).apply {
        text = t; textSize = 15f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER; setTextColor(pal.onAccent)
        background = pal.keyBg(pal.accent, 24)
        setPadding(pal.dp(22), 0, pal.dp(22), 0)
        setOnClickListener { f() }
    }

    private fun textButton(t: String, f: () -> Unit) = TextView(ctx).apply {
        text = t; textSize = 14f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER; setTextColor(pal.accent)
        background = pal.keyBg(Color.TRANSPARENT, 20)
        setPadding(pal.dp(16), 0, pal.dp(16), 0)
        minHeight = pal.dp(48)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        setOnClickListener { f() }
    }

    private fun switchRow(t: String, on: Boolean, f: (Boolean) -> Unit) = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(0, pal.dp(10), 0, 0)
        addView(label(t, 14f, pal.text), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(Switch(ctx).apply {
            isChecked = on
            thumbTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(pal.accent, pal.muted))
            trackTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(pal.accentSoft, pal.divider))
            setOnCheckedChangeListener { _, v -> f(v) }
        })
    }

    private fun banner(t: String) = label(t, 14f, pal.text).apply {
        background = pal.rounded(pal.accentSoft, 12)
        setPadding(pal.dp(16), pal.dp(12), pal.dp(16), pal.dp(12))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = pal.dp(12) }
    }

    private fun label(t: String, size: Float, color: Int, medium: Boolean = false) = TextView(ctx).apply {
        text = t; textSize = size; setTextColor(color)
        if (medium) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private fun mb(bytes: Long) = "${(bytes + 500_000) / 1_000_000} MB"
    /** 803 MB, 1.9 GB, 41 GB. */
    private fun human(bytes: Long) = when {
        bytes >= 10_000_000_000L -> "${bytes / 1_000_000_000} GB"
        bytes >= 1_000_000_000L -> "%.1f GB".format(java.util.Locale.ROOT, bytes / 1e9)
        else -> mb(bytes)
    }

    companion object {
        private const val DONE = "onboarded"
        /** Room kept free beyond the model itself (the download works in place, so no second copy). */
        private const val MARGIN = 200L shl 20
        /** Below this much left over, warn that the phone gets tight. */
        private const val LOW = 1L shl 30

        /**
         * Show setup on launch until the user finishes or skips it. Someone who already has
         * everything working (an update from an older build) never sees it.
         */
        fun needed(ctx: Context): Boolean {
            val sp = ctx.getSharedPreferences("bolkey", Context.MODE_PRIVATE)
            if (sp.getBoolean(DONE, false)) return false
            val hub = EngineHub(ctx)
            val imm = runCatching { ctx.getSystemService(InputMethodManager::class.java) }.getOrNull()
            val enabled = imm?.enabledInputMethodList?.any { it.packageName == ctx.packageName } == true
            val mic = ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            if (enabled && mic && hub.ready().isNotEmpty()) { sp.edit().putBoolean(DONE, true).apply(); return false }
            return true
        }
    }
}
