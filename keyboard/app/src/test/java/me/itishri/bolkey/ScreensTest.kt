package me.itishri.bolkey

import android.content.Intent
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import org.junit.Rule
import org.junit.Test

/** Renders settings screens to PNG (app/src/test/snapshots) so the design can be judged without a phone. */
/** A typical spoken ramble, for the Clean-up screenshots. */
private const val RAMBLE = "So um I was thinking that, uh, we should probably, like, move the team meeting to Thursday, no wait, Wednesday, because, you know, Ravi is out on Thursday and and we still need to, um, finalise the budget for the podcast. Oh and also I need to buy milk and, uh, call the plumber about the, the kitchen sink."

class ScreensTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6, theme = "android:Theme.DeviceDefault.Light.NoActionBar")

    private val host = object : SettingsHost {
        override fun open(intent: Intent) {}
        override fun pickFolder(requestCode: Int) {}
        override fun askMic() {}
        override fun restart() {}
        override fun runOnUi(f: () -> Unit) = f()
    }

    private fun shot(screen: SettingsUi.Screen) {
        val ui = SettingsUi(paparazzi.context, host)
        if (screen != SettingsUi.Screen.MAIN) ui.show(screen)
        paparazzi.snapshot(ui.root, screen.name.lowercase())
    }

    @Test fun main() = shot(SettingsUi.Screen.MAIN)
    @Test fun models() = shot(SettingsUi.Screen.MODELS)

    /** Voice models after "Check the leaderboard" (sample rows; the real list comes from Hugging Face). */
    @Test fun modelsLeaderboard() {
        val ui = SettingsUi(paparazzi.context, host)
        fun e(id: String, wer: Double, kind: String, size: Long, lic: String) = Leaderboard.Entry(id, wer, 0,
            EngineSpec(id = "lb-$id", name = Leaderboard.pretty(id), kind = kind, repo = "csukuangfj/x-$id", license = lic, remote = listOf(RemoteFile("a", "a", size))))
        ui.board = Leaderboard.Result(1_764_806_400_000L, 65, listOf(
            e("moondream/parakeet-ultra", 5.32, "offline_transducer", 670_000_000, "cc-by-4.0"),
            e("nvidia/canary-180m-flash", 7.12, "offline_canary", 207_000_000, "CC BY 4.0"),
            e("openai/whisper-small.en", 8.59, "offline_whisper", 375_000_000, "MIT"),
        ))
        ui.show(SettingsUi.Screen.MODELS)
        paparazzi.snapshot(ui.root, "models_leaderboard")
    }
    @Test fun voice() = shot(SettingsUi.Screen.VOICE)
    @Test fun typing() = shot(SettingsUi.Screen.TYPING)
    @Test fun look() = shot(SettingsUi.Screen.LOOK)
    @Test fun keyLayout() = shot(SettingsUi.Screen.LAYOUT)
    @Test fun languages() = shot(SettingsUi.Screen.LANGUAGES)
    @Test fun calibrate() = shot(SettingsUi.Screen.CALIBRATE)
    @Test fun backup() = shot(SettingsUi.Screen.BACKUP)
    @Test fun learnedWords() {
        val ui = SettingsUi(paparazzi.context, host)
        ui.learnedAll = listOf(
            UserWords.Entry("Ravi", 14, 20_430), UserWords.Entry("Bolkey", 9, 20_432, heard = listOf("bulky", "bowl key")), UserWords.Entry("Koregaon Park", 0, heard = emptyList()),
            UserWords.Entry("teh", 1, 20_431, "Looks like a typo of \u201Cthe\u201D"), UserWords.Entry("befed", 1, 20_420, "Looks like \u201Cbe fed\u201D with a missed space"),
            UserWords.Entry("Shrutam", 3, 0), UserWords.Entry("zorbix", 1, 0, "Used once"),
        )
        ui.show(SettingsUi.Screen.LEARNED)
        paparazzi.snapshot(ui.root, "learned_words")
        ui.learnedSel.addAll(listOf("teh", "befed"))
        ui.render()
        paparazzi.snapshot(ui.root, "learned_words_selected")
    }
    @Test fun notes() = shot(SettingsUi.Screen.NOTES)

    private fun noteSheet(v: NoteSheet.Shown, name: String) {
        val acts = object : NoteSheet.Actions {
            override fun stop() {}; override fun dropAudio() {}; override fun share(text: String) {}
            override fun copy(text: String) {}; override fun close() {}; override fun settings() {}
            override fun save(text: String) {}; override fun discard() {}; override fun pickFolder() {}
        }
        val sheet = NoteSheet(paparazzi.context, Palette(paparazzi.context), acts)
        sheet.show(v)
        paparazzi.snapshot(sheet.root, name)
    }

    @Test fun noteListening() = noteSheet(NoteSheet.Shown(NoteSheet.Mode.LISTENING, "Call Ravi about the episode edit", "Listening… tap to stop", true), "note_listening")
    @Test fun noteReady() = noteSheet(NoteSheet.Shown(NoteSheet.Mode.READY, "Call Ravi about the episode edit before Friday.", "Not saved yet", true,
        where = "You'll choose a folder when you save"), "note_ready")
    @Test fun noteSaved() = noteSheet(NoteSheet.Shown(NoteSheet.Mode.SAVED, "Call Ravi about the episode edit before Friday.", "Saved to Documents/Vault", true,
        name = "2026-12-03 2014 Call Ravi about the episode.md"), "note_saved")
    @Test fun cleanup() = shot(SettingsUi.Screen.CLEANUP)
    @Test fun crashLog() = shot(SettingsUi.Screen.CRASHES)
    @Test fun about() = shot(SettingsUi.Screen.ABOUT)
    @Test fun noteReadyCleanUp() = noteSheet(NoteSheet.Shown(NoteSheet.Mode.READY, RAMBLE, "Not saved yet", true,
        where = "Saves to Documents/Vault", cleanWith = "SmolLM3 3B"), "note_ready_cleanup")
    @Test fun noteCleaning() = noteSheet(NoteSheet.Shown(NoteSheet.Mode.CLEANING, RAMBLE, "Cleaning up… 14.2 tokens/s", true,
        cleaned = "Move the team meeting to Wednesday, because Ravi is out on", style = CleanupStyle.TIDY.id, styles = CleanupStyle.offered("")), "note_cleaning")
    @Test fun noteCompare() = noteSheet(NoteSheet.Shown(NoteSheet.Mode.COMPARE, RAMBLE, "Done in 6.1 s · 14.2 tokens/s. Tap the one to keep.", true,
        cleaned = "Move the team meeting to Wednesday, because Ravi is out on Thursday. We still need to finalise the budget for the podcast.\n\nAlso:\n- Buy milk.\n- Call the plumber about the kitchen sink.",
        style = CleanupStyle.TIDY.id, styles = CleanupStyle.offered("")), "note_compare")

    @Test fun shortcuts() {
        shot(SettingsUi.Screen.SHORTCUTS)
    }

    @Test fun clipboard() {
        val ctx = paparazzi.context
        val prefs = Prefs(ctx)   // empty here: preferences cannot be written in screenshot tests
        val pal = Palette(ctx)
        val act = object : KeyActions {
            override fun type(text: String) {}
            override fun backspace() {}
            override fun deleteWord() {}
            override fun moveCursor(steps: Int) {}
            override fun enter() {}
            override fun showMic() {}
        }
        val p = ClipPanel(ctx, Keys(ctx, pal), pal, act, prefs, edit = {}, snippets = {}) {}
        p.refresh()
        val box = android.widget.FrameLayout(ctx).apply { setBackgroundColor(pal.bg); addView(p, android.widget.FrameLayout.LayoutParams(-1, pal.dp(260))) }
        paparazzi.snapshot(box, "clipboard")
        val sp = SnippetPanel(ctx, Keys(ctx, pal), pal, act, prefs, edit = {}, clipboard = {}) {}
        sp.refresh()
        val box2 = android.widget.FrameLayout(ctx).apply { setBackgroundColor(pal.bg); addView(sp, android.widget.FrameLayout.LayoutParams(-1, pal.dp(260))) }
        paparazzi.snapshot(box2, "snippets")
    }
}

class LanguageTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6)

    @Test fun rules() {
        fun eq(latin: String, want: String) = org.junit.Assert.assertEquals(latin, want, Translit.devanagari(latin))
        eq("namaste", "नमस्ते"); eq("kamal", "कमल"); eq("bharat", "भरत"); eq("aap", "आप"); eq("kya", "क्या"); eq("main", "मैन")
    }

    @Test fun pack() {
        val ctx = paparazzi.context
        val f = LangPacks.file(ctx, "hi-phonetic")
        java.util.zip.GZIPOutputStream(f.outputStream()).bufferedWriter().use {
            it.write("#bolkey-pack 1\thi-phonetic\tHindi\tphonetic\n")
            it.write("hai\tहै\t247\nhai\tहाई\t151\nkya\tक्या\t187\nmain\tमैं\t181\nnamaste\tनमस्ते\t90\n")
        }
        val p = Phonetic(ctx, "hi-phonetic")
        System.err.println("PHON ${listOf("hai", "kya", "mai", "namast", "kia", "xyz").map { it to p.candidates(it) }}")
        org.junit.Assert.assertEquals("है", p.candidates("hai").first())
        org.junit.Assert.assertEquals("मैं", p.candidates("mai").first())
        org.junit.Assert.assertEquals("नमस्ते", p.candidates("namast").first())
        // The full list: every word for the spelling, then spelled-out guesses (पानी from "pani").
        val many = p.candidates("hai", 48)
        org.junit.Assert.assertTrue(many.toString(), "है" in many && "हाई" in many)
        val guesses = p.candidates("pani", 48)
        org.junit.Assert.assertTrue(guesses.toString(), "पानी" in guesses && guesses.size > 4)
        f.delete()
    }

    /** A pack added by hand, rows out of order, still loads right. */
    @Test fun unsortedPack() {
        val ctx = paparazzi.context
        val f = LangPacks.file(ctx, "mr-phonetic")
        java.util.zip.GZIPOutputStream(f.outputStream()).bufferedWriter().use {
            it.write("#bolkey-pack 1\tmr-phonetic\tMarathi\tphonetic\n")
            it.write("pani\tपाणी\t186\nahe\tआहे\t240\npani\tपानी\t106\n")
        }
        val p = Phonetic(ctx, "mr-phonetic")
        org.junit.Assert.assertEquals("आहे", p.candidates("ahe").first())
        org.junit.Assert.assertEquals(listOf("पाणी", "पानी"), p.candidates("pani").take(2))
        f.delete()
    }

    @Test fun variants() {
        fun has(latin: String, want: String) = org.junit.Assert.assertTrue("$latin: ${Translit.variants(latin)}", want in Translit.variants(latin))
        has("pani", "पानी"); has("hain", "हैं"); has("tamatar", "टमाटर"); has("kal", "कल"); has("sambandh", "संबंध")
        org.junit.Assert.assertEquals(Translit.devanagari("namaste"), Translit.variants("namaste").first())
    }

    /** The full list of choices that replaces the keys (expand button on the strip). */
    @Test fun grid() {
        val ctx = paparazzi.context
        val pal = Palette(ctx)
        val words = listOf("है", "हैं", "हाई", "हैं ना", "हाईकोर्ट", "हैरान", "हैदराबाद", "हमेशा", "हिंदुस्तानी", "हाल", "हई", "है़रत")
        val box = android.widget.FrameLayout(ctx).apply {
            setBackgroundColor(pal.bg)
            addView(wordGrid(ctx, pal, words) { _, _ -> }, android.widget.FrameLayout.LayoutParams(-1, pal.dp(232)))
        }
        paparazzi.snapshot(box, "word-grid")
    }
}

/** Renders the QWERTY keys with the key preview bubble on "g". */
class KeyboardShotTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6, theme = "android:Theme.DeviceDefault.Light.NoActionBar")

    @Test fun qwerty() {
        val ctx = paparazzi.context
        val pal = Palette(ctx)
        val keys = Keys(ctx, pal)
        val act = object : KeyActions {
            override fun type(text: String) {}
            override fun backspace() {}
            override fun deleteWord() {}
            override fun moveCursor(steps: Int) {}
            override fun enter() {}
            override fun showMic() {}
        }
        val q = QwertyView(ctx, keys, pal, act)
        val content = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setBackgroundColor(pal.bg)
            setPadding(pal.dp(3), pal.dp(46), pal.dp(3), pal.dp(4))
            addView(q, android.widget.LinearLayout.LayoutParams(-1, pal.dp(232)))
        }
        val root = android.widget.FrameLayout(ctx).apply { addView(content) }
        val preview = KeyPreview(root, pal)
        val w = ctx.resources.displayMetrics.widthPixels
        root.measure(android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED))
        root.layout(0, 0, root.measuredWidth, root.measuredHeight)
        // Second row, fifth key: "g".
        val g = ((q.getChildAt(1) as android.view.ViewGroup).getChildAt(5))
        preview.show(g, listOf("g"))
        paparazzi.snapshot(root, "qwerty")
    }

    /** Top bar with the language on the globe key, and the language note after a tap: it must stay on screen. */
    private fun toolbar(lang: LangPacks.Info, name: String) {
        val ctx = paparazzi.context
        val pal = Palette(ctx)
        val keys = Keys(ctx, pal)
        fun small(label: String, icon: Int) = keys.key(label, 0f, icon = icon) {}.apply { background = pal.keyBg(pal.bg) }
        val globe = small("Language", R.drawable.ic_language).apply { badge = LangPacks.badge(lang) }
        val bar = android.widget.LinearLayout(ctx).apply {
            setBackgroundColor(pal.bg)
            listOf(R.drawable.ic_incognito, R.drawable.ic_text_snippet, R.drawable.ic_content_paste, R.drawable.ic_mood, R.drawable.ic_settings).forEach {
                addView(small("x", it), android.widget.LinearLayout.LayoutParams(0, -1, 1f))
            }
            addView(globe, android.widget.LinearLayout.LayoutParams(0, -1, 1f))
            addView(small("Keys", R.drawable.ic_keyboard), android.widget.LinearLayout.LayoutParams(pal.dp(44), -1))
        }
        val content = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setBackgroundColor(pal.bg)
            addView(bar, android.widget.LinearLayout.LayoutParams(-1, pal.dp(44)))
            addView(android.view.View(ctx), android.widget.LinearLayout.LayoutParams(-1, pal.dp(60)))
        }
        val root = android.widget.FrameLayout(ctx).apply { addView(content) }
        val preview = KeyPreview(root, pal)
        val w = ctx.resources.displayMetrics.widthPixels
        root.measure(android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED))
        root.layout(0, 0, root.measuredWidth, root.measuredHeight)
        preview.note(globe, lang.name)
        paparazzi.snapshot(root, name)
    }

    @Test fun toolbarEnglish() = toolbar(LangPacks.ENGLISH, "toolbar_en")
    @Test fun toolbarHindi() = toolbar(LangPacks.info("hi-phonetic")!!, "toolbar_hi")
    @Test fun toolbarHinglish() = toolbar(LangPacks.info("hinglish")!!, "toolbar_hinglish")

    @Test fun toolbarCopiedKeys() = scrollBar(withChip = false, name = "toolbar_copied_keys", clip = "Flat 12, Koregaon Park\nPune")
    @Test fun toolbarCopiedMic() = scrollBar(withChip = true, name = "toolbar_copied_mic", clip = "482913")

    /** The top bar as the keyboard builds it: a scrolling icon row (with Clean up), beside the voice model chip (mic) or not (keys). */
    private fun scrollBar(withChip: Boolean, name: String, clip: String? = null) {
        val ctx = paparazzi.context
        val pal = Palette(ctx)
        val keys = Keys(ctx, pal)
        fun small(label: String, icon: Int) = keys.key(label, 0f, icon = icon) {}.apply { background = pal.keyBg(pal.bg) }
        val row = ToolRow(ctx, minWidth = pal.dp(40), margin = pal.dp(2), hintColor = pal.muted).apply {
            listOf(R.drawable.ic_auto_fix, R.drawable.ic_incognito, R.drawable.ic_text_snippet, R.drawable.ic_content_paste, R.drawable.ic_mood,
                R.drawable.ic_search, R.drawable.ic_settings, R.drawable.ic_language).forEach { add(small("x", it)) }
        }
        val bar = android.widget.LinearLayout(ctx).apply {
            setBackgroundColor(pal.bg)
            if (withChip) addView(keys.key("Fluid Speech Pro", 0f, alt = true) {}.apply { setPadding(pal.dp(10), 0, pal.dp(12), 0) },
                android.widget.LinearLayout.LayoutParams(-2, -1).apply { val m = pal.dp(3); setMargins(m, m, m, m) })
            if (clip != null) addView(ClipChip(ctx, pal).apply { show(clip); visibility = android.view.View.VISIBLE },
                android.widget.LinearLayout.LayoutParams(pal.dp(if (withChip) 96 else 144), -1).apply { setMargins(pal.dp(3), 0, pal.dp(3), 0) })
            addView(row, android.widget.LinearLayout.LayoutParams(0, -1, 1f))
            addView(small("Keys", R.drawable.ic_keyboard), android.widget.LinearLayout.LayoutParams(pal.dp(44), -1))
        }
        val root = android.widget.FrameLayout(ctx).apply {
            setPadding(pal.dp(3), 0, pal.dp(3), 0); setBackgroundColor(pal.bg)
            addView(bar, android.widget.FrameLayout.LayoutParams(-1, pal.dp(44)))
        }
        paparazzi.snapshot(root, name)
    }

    @Test fun toolbarKeys() = scrollBar(false, "toolbar_scroll_keys")
    @Test fun toolbarMic() = scrollBar(true, "toolbar_scroll_mic")

    /** Clean-up inside the keyboard: the panel that takes the keys' place. */
    private fun keyCleanup(state: CleanupPanel.State, status: String, original: String, cleaned: String, name: String) {
        val ctx = paparazzi.context
        val pal = Palette(ctx)
        val keys = Keys(ctx, pal)
        val panel = CleanupPanel(ctx, keys, pal, object : CleanupPanel.Actions {
            override fun stopCleanUp() {}; override fun keepOriginal() {}; override fun useCleaned(text: String) {}; override fun cleanupSettings() {}
            override fun cleanupStyle(style: CleanupStyle) {}
        })
        panel.show(state, status, original, cleaned, CleanupStyle.CONCISE.id, CleanupStyle.offered("No headings."))
        val root = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setBackgroundColor(pal.bg)
            setPadding(pal.dp(3), pal.dp(46), pal.dp(3), pal.dp(4))
            addView(panel, android.widget.LinearLayout.LayoutParams(-1, pal.dp(232)))
        }
        paparazzi.snapshot(root, name)
    }

    @Test fun keyCleaning() = keyCleanup(CleanupPanel.State.WORKING, "Cleaning up… 14.2 tokens/s", RAMBLE,
        "Move the team meeting to Wednesday, because Ravi is out on", "key_cleaning")
    @Test fun keyCompare() = keyCleanup(CleanupPanel.State.DONE, "Done in 6.1 s · 14.2 tokens/s. Tap the one to keep.", RAMBLE,
        "Move the team meeting to Wednesday, because Ravi is out on Thursday. We still need to finalise the budget for the podcast.\n\nAlso:\n- Buy milk.\n- Call the plumber about the kitchen sink.", "key_compare")
    @Test fun keyNoModel() = keyCleanup(CleanupPanel.State.NO_MODEL, "Clean-up",
        "Clean-up needs a small language model on this phone (about 1 to 2 GB). Get one in Settings > Clean-up.", "", "key_cleanup_no_model")

    private fun field(f: QwertyView.Field, icon: Int, name: String) {
        val ctx = paparazzi.context
        val pal = Palette(ctx)
        val act = object : KeyActions {
            override fun type(text: String) {}
            override fun backspace() {}
            override fun deleteWord() {}
            override fun moveCursor(steps: Int) {}
            override fun enter() {}
            override fun showMic() {}
        }
        val q = QwertyView(ctx, Keys(ctx, pal), pal, act)
        q.reset(capitalize = false, field = f, enterIcon = icon)
        val content = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setBackgroundColor(pal.bg)
            addView(q, android.widget.LinearLayout.LayoutParams(-1, pal.dp(232)))
        }
        paparazzi.snapshot(content, name)
    }

    @Test fun phone() = field(QwertyView.Field.PHONE, R.drawable.ic_check, "phone")
    @Test fun email() = field(QwertyView.Field.EMAIL, R.drawable.ic_send, "email")
    @Test fun url() = field(QwertyView.Field.URL, R.drawable.ic_search, "url")
}

class IconShotTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6, theme = "android:Theme.DeviceDefault.Light.NoActionBar")

    @Test fun launcherIcon() {
        val ctx = paparazzi.context
        val row = android.widget.LinearLayout(ctx)
        for (px in intArrayOf(432, 144)) {
            val v = android.widget.ImageView(ctx)
            v.setImageDrawable(android.graphics.drawable.LayerDrawable(arrayOf(ctx.getDrawable(R.drawable.ic_launcher_background), ctx.getDrawable(R.drawable.ic_launcher_foreground))))
            v.scaleX = 1.5f; v.scaleY = 1.5f // show the 72dp visible area, as a launcher does
            v.clipToOutline = true
            val f = android.widget.FrameLayout(ctx)
            f.background = android.graphics.drawable.ShapeDrawable(android.graphics.drawable.shapes.OvalShape())
            f.clipToOutline = true
            f.addView(v, android.widget.FrameLayout.LayoutParams(px, px))
            row.addView(f, android.widget.LinearLayout.LayoutParams(px, px).apply { setMargins(24, 24, 24, 24) })
        }
        paparazzi.snapshot(row, "icon")
    }
}

class SuggestTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6)

    @Test fun spelling() {
        val s = Suggest(paparazzi.context)
        s.load()
        var n = 0; while (!s.ready && n++ < 100) Thread.sleep(50)
        fun has(typed: String, want: String) = org.junit.Assert.assertTrue("$typed -> ${s.suggest(typed)}", want in s.suggest(typed))
        for (w in listOf("teh", "helo", "recieve", "th", "Thanks", "dont", "adress", "becuase")) System.err.println("SUGGEST $w -> ${s.suggest(w)}")
        has("teh", "the"); has("recieve", "receive"); has("becuase", "because"); has("Thx", "Thx"); has("helo", "hello")
    }

    @Test fun autocorrect() {
        val s = Suggest(paparazzi.context)
        s.load()
        var n = 0; while (!s.ready && n++ < 100) Thread.sleep(50)
        // Words from a real fast-typing test.
        for (w in listOf("wll", "quicly", "doent", "reut", "buttr", "aded", "mke", "btter", "bjtter", "neber", "stuf", "ick", "wa", "bt", "ad", "Ten", "mh", "ao", "Pune", "Shri", "gonna"))
            System.err.println("FIX $w -> ${s.correction(w)}")
        fun eq(typed: String, want: String?) = org.junit.Assert.assertEquals(typed, want, s.correction(typed))
        for (w in listOf("corrrxtion", "befed", "realy", "tommorow", "definately", "wierd", "acommodate", "thsi", "anf", "whcih"))
            System.err.println("FIX $w -> ${s.correction(w)}")
        val t0 = System.nanoTime(); repeat(20) { s.correction("corrrxtionx") }; System.err.println("FIX time ms per word: ${(System.nanoTime() - t0) / 20 / 1_000_000.0}")
        eq("i", "I"); eq("ai", "I"); eq("im", "I'm"); eq("i'll", "I'll"); eq("dont", "don't"); eq("AI", null)
        eq("corrrxtion", "correction"); eq("befed", "be fed")
        eq("quicly", "quickly"); eq("teh", "the"); eq("Teh", "The"); eq("the", null); eq("Ten", null); eq("iPhone", null)
    }

    /** Swearing and body words are real words: left alone, never offered. Was: "Damned" became "Samne". */
    @Test fun quietWords() {
        val ctx = paparazzi.context
        val pack = LangPacks.file(ctx, "hinglish"); pack.parentFile?.mkdirs()
        val old = pack.takeIf { it.isFile }?.readBytes()
        java.util.zip.GZIPOutputStream(pack.outputStream()).bufferedWriter().use {
            it.write("# test\nsamne\t\t158\nsaamne\t\t158\ndamn\t\t103\ngay\t\t120\n")
        }
        try {
            val s = Suggest(ctx)
            s.load()
            var n = 0; while (!s.ready && n++ < 100) Thread.sleep(50)
            fun same(w: String) = org.junit.Assert.assertNull("$w -> ${s.correction(w)}", s.correction(w))
            val real = listOf("Damned", "damned", "damn", "shit", "ass", "sex", "raped", "anal", "gay", "screwed")
            real.forEach { same(it); org.junit.Assert.assertTrue(it, s.isWord(it)) }
            org.junit.Assert.assertEquals("same", s.correction("samne"))
            s.setExtra("hinglish")
            n = 0; while (!s.isWord("samne") && n++ < 100) Thread.sleep(50)
            org.junit.Assert.assertTrue("pack loaded", s.isWord("samne"))
            real.forEach(::same)
            // Hinglish words are still fixed after one slip and after two.
            org.junit.Assert.assertEquals("samne", s.correction("sanne"))
            org.junit.Assert.assertEquals("samne", s.correction("damne"))
            // Never offered, with or without the pack.
            for (w in listOf("dam", "damne", "shi", "fuc", "sexu")) for (x in s.suggest(w) + s.more(w))
                org.junit.Assert.assertTrue("$w offers $x", x == w || x !in QuietWords)
            org.junit.Assert.assertTrue("gay" in s.suggest("ga") + s.more("ga"))
        } finally { if (old != null) pack.writeBytes(old) else pack.delete() }
    }
}

class TouchTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_6)

    @Test fun everyTapLands() {
        val ctx = paparazzi.context
        val pal = Palette(ctx)
        val typed = StringBuilder()
        val act = object : KeyActions {
            override fun type(text: String) { typed.append(text) }
            override fun backspace() { typed.append('<') }
            override fun deleteWord() {}
            override fun moveCursor(steps: Int) {}
            override fun enter() {}
            override fun showMic() {}
        }
        val q = QwertyView(ctx, Keys(ctx, pal), pal, act)
        val w = ctx.resources.displayMetrics.widthPixels
        q.measure(android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(pal.dp(232), android.view.View.MeasureSpec.EXACTLY))
        q.layout(0, 0, q.measuredWidth, q.measuredHeight)
        val rows = (0 until q.childCount).map { q.getChildAt(it) as android.view.ViewGroup }
        val letterRow = rows.indexOfFirst { r -> (0 until r.childCount).any { (r.getChildAt(it) as? android.widget.TextView)?.text == "a" } }
        fun key(label: String): android.graphics.RectF {
            for (r in rows) for (i in 0 until r.childCount) { val v = r.getChildAt(i)
                if ((v as? android.widget.TextView)?.text == label || v.contentDescription == label)
                    return android.graphics.RectF((r.left + v.left).toFloat(), (r.top + v.top).toFloat(), (r.left + v.right).toFloat(), (r.top + v.bottom).toFloat()) }
            error("no key $label")
        }
        var t = 0L
        fun ev(action: Int, vararg pts: Pair<Float, Float>, index: Int = 0): android.view.MotionEvent {
            val props = Array(pts.size) { android.view.MotionEvent.PointerProperties().apply { id = it; toolType = android.view.MotionEvent.TOOL_TYPE_FINGER } }
            val coords = Array(pts.size) { android.view.MotionEvent.PointerCoords().apply { x = pts[it].first; y = pts[it].second; pressure = 1f; size = 1f } }
            val a = if (pts.size > 1 && (action == android.view.MotionEvent.ACTION_POINTER_DOWN || action == android.view.MotionEvent.ACTION_POINTER_UP)) action or (index shl android.view.MotionEvent.ACTION_POINTER_INDEX_SHIFT) else action
            return android.view.MotionEvent.obtain(0, t++, a, pts.size, props, coords, 0, 0, 1f, 1f, 0, 0, 0, 0)
        }
        fun tap(x: Float, y: Float) { q.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_DOWN, x to y)); q.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_UP, x to y)) }
        val a = key("a"); val o = key("o"); val p = key("p"); val shift = key("Shift")
        // Left of A, in the empty space before the row starts.
        tap(a.left - pal.dp(10), a.centerY())
        // In the gap between O and P.
        tap((o.right + p.left) / 2, o.centerY())
        // Just below A, in the gap between the rows.
        tap(a.centerX(), a.bottom + pal.dp(2))
        // The top edge of Shift, right under A: a finger on Shift gets Shift (types nothing).
        tap(a.centerX(), shift.top + pal.dp(4))
        // The top edge of Backspace gets Backspace, not L.
        val bs = key("Backspace")
        tap(bs.centerX(), bs.top + pal.dp(2))
        // Just above Backspace, in the gap under L: that is still L.
        val lk = key("l")
        tap(lk.centerX(), lk.bottom + pal.dp(1))
        // Rollover: H goes down, E goes down before H is up.
        val h = key("h"); val e = key("e")
        q.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_DOWN, h.centerX() to h.centerY()))
        q.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_POINTER_DOWN, h.centerX() to h.centerY(), e.centerX() to e.centerY(), index = 1))
        q.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_POINTER_UP, h.centerX() to h.centerY(), e.centerX() to e.centerY(), index = 0))
        q.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_UP, e.centerX() to e.centerY()))
        // Double letter with two thumbs on the same key.
        val l = key("l")
        q.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_DOWN, l.centerX() to l.centerY()))
        q.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_POINTER_DOWN, l.centerX() to l.centerY(), l.centerX() + 5 to l.centerY(), index = 1))
        q.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_POINTER_UP, l.centerX() to l.centerY(), l.centerX() + 5 to l.centerY(), index = 0))
        q.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_UP, l.centerX() + 5 to l.centerY()))
        System.err.println("TOUCH letterRow=$letterRow typed=$typed")
        org.junit.Assert.assertEquals("aoa<lhell", typed.toString().lowercase())
    }
}

class FillersTest {
    private fun c(s: String, all: Boolean) = Fillers.clean(s, all)

    @Test fun fillers() {
        for ((s, a) in listOf("Um, I think we should go." to false, "I was, uh, going to say" to false, "It was, like, huge, kind of." to true,
                "A kind of fruit" to true, "I like it" to true, "Hmm okay" to false, "So, um, I think. Uh, yes." to false, " we need, er, milk" to false,
                "Like, I said it was sort of fine" to true, "Ah, I see" to true, "Ah, I see" to false, "umbrella hummus" to false, "I kind of like, like it" to true))
            System.err.println("FILLER [$s] -> [${c(s, a)}] n=${Fillers.count(s)}")
        org.junit.Assert.assertEquals("I think we should go.", c("Um, I think we should go.", false))
        org.junit.Assert.assertEquals("I was going to say", c("I was, uh, going to say", false))
        org.junit.Assert.assertEquals(" we need milk", c(" we need, er, milk", false))
        org.junit.Assert.assertEquals("So I think. Yes.", c("So, um, I think. Uh, yes.", false))
        org.junit.Assert.assertEquals("It was huge.", c("It was, like, huge, kind of.", true))
        org.junit.Assert.assertEquals("A kind of fruit", c("A kind of fruit", true))
        org.junit.Assert.assertEquals("I like it", c("I like it", true))
        org.junit.Assert.assertEquals("Ah, I see", c("Ah, I see", false))
        org.junit.Assert.assertEquals("I see", c("Ah, I see", true))
        org.junit.Assert.assertEquals("umbrella hummus", c("umbrella hummus", false))
        org.junit.Assert.assertEquals("I said it was fine", c("Like, I said it was sort of fine", true))
    }

    @Test fun foldAndTaps() {
        org.junit.Assert.assertEquals("esta", Suggest.fold("Está"))
        org.junit.Assert.assertEquals("strasse", Suggest.fold("Straße"))
        org.junit.Assert.assertEquals("cig", Suggest.fold("çığ"))
        org.junit.Assert.assertEquals("don't", Suggest.fold("Don't"))
        // Later rounds weigh more: round 1 at 0, round 3 at 0.4 gives 0.3.
        val m = TapMap.fromSamples(listOf(TapMap.Sample('a', 0f, 0f, 1f), TapMap.Sample('a', 0.4f, 0.4f, 3f)))
        org.junit.Assert.assertEquals(0.3f, m['a']!![0], 0.001f)
        val back = TapMap.decode(TapMap.encode(m))
        org.junit.Assert.assertEquals(0.3f, back['a']!![1], 0.001f)
    }
}
