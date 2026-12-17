package me.itishri.bolkey

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView

/**
 * Quick Note: a small sheet over whatever is on screen. Opens from the home-screen widget, the Quick
 * Settings tile, or the app icon's long-press menu, and starts listening at once.
 *
 * The note is saved before anything else. Share and Copy are extras. Closing the sheet while it
 * records does not stop it (the notification has Stop).
 */
class NoteActivity : Activity() {
    private lateinit var sheet: NoteSheet
    private val listener: () -> Unit = { render() }
    /** The note from before this one was started: never shown, so an old note does not flash up. */
    private var stale: NoteSession? = null
    /** Text waiting for a folder to be picked, then saved. */
    private var saveAfterPick: String? = null
    private val cleaner by lazy { Cleaner(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        Health.installCrashLog(this)
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        sheet = NoteSheet(this, Palette(this), object : NoteSheet.Actions {
            override fun stop() { NoteSession.current?.finish() }
            override fun dropAudio() { NoteSession.current?.dropAudio() }
            override fun save(text: String) = saveNote(text)
            override fun discard() { NoteSession.current?.discard() }
            override fun share(text: String) = shareText(text)
            override fun copy(text: String) = copyText(text)
            override fun pickFolder() = unlocked { pickFolder(null) }
            override fun close() = finish()
            override fun settings() { startActivity(Intent(this@NoteActivity, SetupActivity::class.java)); finish() }
            override fun cleanUp(text: String) {
                val s = NoteSession.current ?: return
                s.edit(text)
                val spec = cleaner.current() ?: return
                Cleanup.start(this@NoteActivity, spec, s.text)
            }
            override fun stopCleanUp() { Cleanup.stop(); render() }
            override fun cleanupStyle(style: CleanupStyle) {
                val original = Cleanup.current?.original ?: return
                val spec = cleaner.current() ?: return
                Prefs(this@NoteActivity).cleanupStyle = style.id
                Cleanup.start(this@NoteActivity, spec, original)
            }
            override fun pick(text: String) {
                val cleaned = Cleanup.current?.cleaned
                Cleanup.stop()
                NoteSession.current?.edit(text)
                render()
                sheet.say(if (text == cleaned) "Cleaned version kept. Not saved yet." else "Original kept. Not saved yet.")
            }
        })
        setContentView(sheet.root)
        Shortcuts.publish(this)
        begin(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        begin(intent)
    }

    /** Show a note that is still recording or not saved yet; else start a new one. */
    private fun begin(i: Intent?) {
        NoteService.clearReady(this)
        stale = null
        if (NoteSession.current?.active == true || NoteSession.unsaved(this) != null) { render(); return }
        if (i?.getBooleanExtra(EXTRA_SHOW, false) == true && NoteSession.current != null) { render(); return }
        val want = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) want += Manifest.permission.RECORD_AUDIO
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !getSharedPreferences("bolkey", MODE_PRIVATE).getBoolean("askedNotify", false)) {
            want += Manifest.permission.POST_NOTIFICATIONS
            getSharedPreferences("bolkey", MODE_PRIVATE).edit().putBoolean("askedNotify", true).apply()
        }
        if (want.isNotEmpty()) { sheet.show(NoteSheet.Shown(NoteSheet.Mode.WAITING, "", "Bolkey needs the microphone to take notes.", false)); requestPermissions(want.toTypedArray(), 1); return }
        startNote()
    }

    private fun startNote() {
        if (EngineHub(this).current() == null) {
            sheet.show(NoteSheet.Shown(NoteSheet.Mode.NO_MODEL, "", "No voice model yet. Download one in Bolkey's settings first.", false)); return
        }
        stale = NoteSession.current
        NoteSession.startError = null
        sheet.show(NoteSheet.Shown(NoteSheet.Mode.LISTENING, "", "Listening… tap to stop", Prefs(this).noteAudio))
        try { NoteService.start(this, Prefs(this).noteAudio) }
        catch (e: Exception) { sheet.show(NoteSheet.Shown(NoteSheet.Mode.WAITING, "", "Android did not let Bolkey start recording: ${EngineHub.describe(e)}", false)) }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startNote()
        else sheet.show(NoteSheet.Shown(NoteSheet.Mode.WAITING, "", "Without the microphone Bolkey can't take notes. You can allow it in Android settings.", false))
    }

    override fun onStart() {
        super.onStart()
        NoteSession.listeners.add(listener)
        Cleanup.listeners.add(listener)
        NoteSession.levelSink = { sheet.level(it) }
        render()
    }

    override fun onStop() {
        NoteSession.listeners.remove(listener)
        Cleanup.listeners.remove(listener)
        NoteSession.levelSink = null
        sheet.text()?.let { NoteSession.current?.edit(it) }   // keep edits in the draft
        super.onStop()
    }

    private fun render() {
        val s = NoteSession.current?.takeIf { it !== stale } ?: run {
            NoteSession.startError?.let { sheet.show(NoteSheet.Shown(NoteSheet.Mode.WAITING, "", it, false)) }
            return
        }
        // A clean-up of this note is running or waiting for the user to pick a side.
        val c = Cleanup.current?.takeIf { it.owner == Cleanup.NOTE && it.original != SettingsUi.SPEED_SAMPLE }
        if (c != null && s.phase != NoteSession.Phase.READY) Cleanup.stop()
        else if (c != null) {
            val writing = c.phase == Cleanup.Phase.LOADING || c.phase == Cleanup.Phase.WRITING
            sheet.show(NoteSheet.Shown(if (writing) NoteSheet.Mode.CLEANING else NoteSheet.Mode.COMPARE, c.original, c.status, s.keepAudio, cleaned = c.cleaned,
                style = c.style, styles = CleanupStyle.offered(Prefs(this).cleanupCustom)))
            return
        }
        // A note is ready: get the Clean-up model ready while the user reads it.
        val cleanModel = if (s.phase == NoteSession.Phase.READY && s.text.isNotBlank()) cleaner.current() else null
        if (cleanModel != null && Cleanup.current == null) Cleanup.prepare(this, cleanModel)
        val store = NoteStore(this)
        val where = if (store.picked) "Saves to ${store.describe()}" else "You'll choose a folder when you save"
        sheet.show(when (s.phase) {
            NoteSession.Phase.LISTENING -> NoteSheet.Shown(NoteSheet.Mode.LISTENING, s.text, s.message.ifEmpty { "Listening… tap to stop" }, s.keepAudio)
            NoteSession.Phase.WRITING -> NoteSheet.Shown(NoteSheet.Mode.WRITING, s.text, s.message.ifEmpty { "Writing it down…" }, s.keepAudio)
            NoteSession.Phase.READY, NoteSession.Phase.SAVING ->
                NoteSheet.Shown(NoteSheet.Mode.READY, s.text, s.message.ifEmpty { "Not saved yet" }, s.keepAudio, where = where, busy = s.phase == NoteSession.Phase.SAVING,
                    cleanWith = cleanModel?.name)
            NoteSession.Phase.SAVED -> NoteSheet.Shown(NoteSheet.Mode.SAVED, s.text, s.message, s.keepAudio, name = s.savedAs)
            NoteSession.Phase.DISCARDED, NoteSession.Phase.FAILED -> NoteSheet.Shown(NoteSheet.Mode.WAITING, "", s.message, false)
        })
    }

    /** First save with no folder: ask for one (Android's folder picker), then save. */
    private fun saveNote(text: String) {
        NoteSession.current?.edit(text)
        if (NoteStore(this).picked) NoteSession.current?.save(text)
        else unlocked { pickFolder(text) }
    }

    private fun pickFolder(thenSave: String?) {
        saveAfterPick = thenSave
        sheet.say("Choose the folder for your notes, for example your Obsidian vault.")
        @Suppress("DEPRECATION")
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), PICK_FOLDER)
    }

    @Deprecated("Activity result API is fine for one picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PICK_FOLDER) return
        val text = saveAfterPick; saveAfterPick = null
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) { render(); sheet.say("No folder chosen, so the note is not saved yet."); return }
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        if (runCatching { contentResolver.takePersistableUriPermission(uri, flags) }.isFailure) {
            render(); sheet.say("Bolkey could not keep access to that folder. Try another one."); return
        }
        val prefs = Prefs(this)
        prefs.notesFolder?.takeIf { it != uri.toString() }?.let { old -> runCatching { contentResolver.releasePersistableUriPermission(android.net.Uri.parse(old), flags) } }
        prefs.notesFolder = uri.toString()
        if (text != null) NoteSession.current?.save(text) else render()
    }

    /** Run [f] now, or after the user unlocks the phone (picking a folder or sharing needs that). */
    private fun unlocked(f: () -> Unit) {
        val km = getSystemService(KeyguardManager::class.java)
        if (km.isKeyguardLocked) km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() { f() }
        }) else f()
    }

    private fun shareText(text: String) {
        NoteSession.current?.edit(text)
        unlocked {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Send note to"))
        }
    }

    private fun copyText(text: String) {
        NoteSession.current?.edit(text)
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Bolkey note", text))
        sheet.say("Copied.")
    }

    companion object {
        /** Opened from a notification: show the note, never start a new one. */
        const val EXTRA_SHOW = "show"
        private const val PICK_FOLDER = 9
    }
}

/** The Quick Note sheet. Plain views, so a screenshot test can draw it without the activity. */
class NoteSheet(private val ctx: Context, private val pal: Palette, private val act: Actions) {
    interface Actions {
        fun stop(); fun dropAudio(); fun save(text: String); fun discard(); fun share(text: String); fun copy(text: String)
        fun pickFolder(); fun close(); fun settings()
        /** Clean-up: start on [text], stop, or keep one side ([text]) and go back to the note. */
        fun cleanUp(text: String) {}
        fun stopCleanUp() {}
        fun pick(text: String) {}
        /** Clean the same note again in [style] (now the chosen style). */
        fun cleanupStyle(style: CleanupStyle) {}
    }
    /** READY: written down, not saved; the user chooses Save, Share, Copy or Discard. SAVED: in their folder. */
    /** CLEANING: the model is writing the cleaned text. COMPARE: both versions side by side, the user picks one. */
    enum class Mode { WAITING, NO_MODEL, LISTENING, WRITING, READY, SAVED, CLEANING, COMPARE }
    data class Shown(val mode: Mode, val text: String, val status: String, val audio: Boolean,
                     val name: String? = null, val where: String? = null, val busy: Boolean = false,
                     /** READY: the Clean-up model's name, or null to hide Clean up. */
                     val cleanWith: String? = null,
                     /** CLEANING and COMPARE: the cleaned text so far. */
                     val cleaned: String = "",
                     /** CLEANING and COMPARE: the style in use, and the styles to switch to. */
                     val style: String? = null,
                     val styles: List<CleanupStyle> = emptyList())

    private var shown: Shown? = null

    val root = FrameLayout(ctx).apply {
        setBackgroundColor(Color.argb(110, 0, 0, 0))
        setOnClickListener { act.close() }   // tap outside: close the sheet (a recording goes on)
        // Android 15 draws apps edge to edge: keep the sheet above the navigation bar, the status
        // bar and the on-screen keyboard (when editing the text).
        setOnApplyWindowInsetsListener { v, ins ->
            val bottom: Int; val top: Int
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                val b = ins.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.ime() or android.view.WindowInsets.Type.displayCutout())
                bottom = b.bottom; top = b.top
            } else {
                @Suppress("DEPRECATION") run { bottom = ins.systemWindowInsetBottom; top = ins.systemWindowInsetTop }
            }
            v.setPadding(0, top, 0, bottom)
            ins
        }
    }
    private val card = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = pal.rounded(pal.bg, 24)
        setPadding(pal.dp(20), pal.dp(16), pal.dp(20), pal.dp(20))
        isClickable = true   // taps on the sheet do not reach the backdrop
        root.addView(this, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
            setMargins(pal.dp(8), 0, pal.dp(8), pal.dp(8))
        })
    }
    private val title = label("Quick note", 18f, pal.text, medium = true)
    private val status = label("", 14f, pal.muted).apply { setPadding(0, pal.dp(4), 0, pal.dp(8)) }
    private val mic = MicButton(ctx, pal).apply {
        contentDescription = "Stop"
        setOnClickListener { if (shown?.mode == Mode.LISTENING) act.stop() }
    }
    private val live = label("", 15f, pal.text).apply { setPadding(0, 0, 0, pal.dp(8)); maxLines = 4 }
    private val box = EditText(ctx).apply {
        setTextColor(pal.text); textSize = 16f; gravity = Gravity.TOP
        minLines = 3; maxLines = 10
        background = pal.rounded(pal.surface, 16)
        setPadding(pal.dp(16), pal.dp(12), pal.dp(16), pal.dp(12))
    }
    private val audioRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val audioSwitch = Switch(ctx).apply {
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        thumbTintList = ColorStateList(states, intArrayOf(pal.accent, pal.muted))
        trackTintList = ColorStateList(states, intArrayOf(pal.accentSoft, pal.divider))
    }
    private val buttons = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END; setPadding(0, pal.dp(12), 0, 0) }

    init {
        card.addView(title); card.addView(status)
        audioRow.addView(label("Keep audio", 15f, pal.text).apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) })
        audioRow.addView(audioSwitch)
    }

    fun level(v: Float) = mic.setLevel(v)
    fun say(msg: String) { status.text = msg }
    /** The text in the box, while the note waits to be saved (for keeping edits). */
    fun text(): String? = if (shown?.mode == Mode.READY) box.text.toString() else null

    fun show(v: Shown) {
        val old = shown
        if (old == v) return
        shown = v
        status.text = v.status
        // Rebuild only when the mode changes, so typing in the box is never interrupted.
        if (old?.mode == v.mode && old.busy == v.busy && old.where == v.where && old.cleanWith == v.cleanWith) {
            if (v.mode == Mode.LISTENING || v.mode == Mode.WRITING) live.text = v.text
            if (v.mode == Mode.CLEANING || v.mode == Mode.COMPARE) { cleanedText.text = v.cleaned; originalText.text = v.text; v.style?.let { chips.show(it, v.styles) } }
            audioSwitch.setOnCheckedChangeListener(null); audioSwitch.isChecked = v.audio; hookSwitch(v)
            return
        }
        while (card.childCount > 2) card.removeViewAt(2)
        buttons.removeAllViews()
        when (v.mode) {
            Mode.WAITING -> { button("Close", false) { act.close() } }
            Mode.NO_MODEL -> { button("Close", false) { act.close() }; button("Open settings", true) { act.settings() } }
            Mode.LISTENING, Mode.WRITING -> {
                mic.state = if (v.mode == Mode.LISTENING) MicButton.State.LISTENING else MicButton.State.BUSY
                card.addView(mic, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, pal.dp(150)))
                live.text = v.text
                card.addView(live)
                audioSwitch.setOnCheckedChangeListener(null); audioSwitch.isChecked = v.audio; hookSwitch(v)
                card.addView(audioRow)
                button("Close", false) { act.close() }
            }
            Mode.READY -> {
                mic.state = MicButton.State.IDLE
                if (old?.mode != Mode.READY) box.setText(v.text)
                box.isEnabled = !v.busy
                card.addView(box)
                // Where it will go, and a way to change it before saving.
                v.where?.let { w ->
                    card.addView(label("$w  ·  Change", 13f, pal.accent).apply {
                        setPadding(pal.dp(4), pal.dp(10), 0, 0)
                        setOnClickListener { if (shown?.busy != true) act.pickFolder() }
                    })
                }
                if (!v.busy && v.cleanWith != null) card.addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(pal.dp(4), pal.dp(10), 0, pal.dp(2))
                    v.cleanWith?.let { m -> addView(tool(R.drawable.ic_auto_fix, "Clean up", "Clean up with $m") { act.cleanUp(box.text.toString()) }) }
                })
                audioSwitch.setOnCheckedChangeListener(null); audioSwitch.isChecked = v.audio; hookSwitch(v)
                card.addView(audioRow)
                button("Discard", false) { act.discard() }
                button("Copy", false) { act.copy(box.text.toString()) }
                button("Share", false) { act.share(box.text.toString()) }
                button(if (v.busy) "Saving…" else "Save", true) { if (shown?.busy != true) act.save(box.text.toString()) }
            }
            Mode.SAVED -> {
                mic.state = MicButton.State.IDLE
                card.addView(label(v.text, 15f, pal.text).apply { maxLines = 6; setPadding(0, 0, 0, pal.dp(8)) })
                v.name?.let { card.addView(label(it, 13f, pal.muted).apply { setPadding(pal.dp(4), 0, 0, 0) }) }
                button("Copy", false) { act.copy(v.text) }
                button("Share", false) { act.share(v.text) }
                button("Done", true) { act.close() }
            }
            Mode.CLEANING, Mode.COMPARE -> {
                originalText.text = v.text; cleanedText.text = v.cleaned
                v.style?.let { st ->
                    chips.show(st, v.styles)
                    (chips.parent as? ViewGroup)?.removeView(chips)
                    card.addView(chips, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, pal.dp(34)).apply { bottomMargin = pal.dp(8) })
                }
                card.addView(compare())
                if (v.mode == Mode.CLEANING) button("Stop", false) { act.stopCleanUp() }
                else {
                    button("Keep original", false) { act.pick(v.text) }
                    if (v.cleaned.isNotBlank()) button("Use cleaned", true) { act.pick(cleanedText.text.toString()) }
                }
            }
        }
        card.addView(buttons)
    }

    /** A small icon-and-word link under the note (Clean up). */
    private fun tool(icon: Int, t: String, desc: String, f: () -> Unit) = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(0, pal.dp(4), pal.dp(20), pal.dp(4))
        addView(android.widget.ImageView(ctx).apply {
            setImageResource(icon); imageTintList = ColorStateList.valueOf(pal.accent)
        }, LinearLayout.LayoutParams(pal.dp(18), pal.dp(18)).apply { marginEnd = pal.dp(6) })
        addView(label(t, 14f, pal.accent, medium = true))
        contentDescription = desc
        setOnClickListener { f() }
    }


    private val originalText = label("", 14f, pal.text)
    private val cleanedText = label("", 14f, pal.text)
    private val chips = StyleChips(ctx, pal) { act.cleanupStyle(it) }

    /** Original and cleaned side by side. When done, tapping a side keeps it. */
    private fun compare() = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        fun side(title: String, body: TextView, first: Boolean) = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.rounded(pal.surface, 16)
            setPadding(pal.dp(12), pal.dp(10), pal.dp(12), pal.dp(10))
            addView(label(title, 12f, pal.muted, medium = true).apply { setPadding(0, 0, 0, pal.dp(6)) })
            (body.parent as? ViewGroup)?.removeView(body)
            addView(android.widget.ScrollView(ctx).apply { addView(body) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            contentDescription = title
            setOnClickListener {
                if (shown?.mode == Mode.COMPARE && body.text.isNotBlank()) act.pick(body.text.toString())
            }
            body.setOnClickListener { performClick() }
            layoutParams = LinearLayout.LayoutParams(0, pal.dp(280), 1f).apply { if (first) marginEnd = pal.dp(8) }
        }
        addView(side("ORIGINAL", originalText, true))
        addView(side("CLEANED", cleanedText, false))
    }

    private fun hookSwitch(v: Shown) {
        // Audio can be turned off (until saved), not on (the recording started without it).
        audioSwitch.isEnabled = v.audio && !v.busy && (v.mode == Mode.LISTENING || v.mode == Mode.READY)
        audioSwitch.setOnCheckedChangeListener { _, on -> if (!on) act.dropAudio() }
    }

    private fun button(t: String, filled: Boolean, f: () -> Unit) = buttons.addView(TextView(ctx).apply {
        text = t; textSize = 15f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER
        setTextColor(if (filled) pal.onAccent else pal.accent)
        background = pal.keyBg(if (filled) pal.accent else pal.accentSoft, 20)
        setPadding(pal.dp(14), 0, pal.dp(14), 0)
        setOnClickListener { f() }
    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, pal.dp(40)).apply { marginStart = pal.dp(6) })

    private fun label(t: String, size: Float, color: Int, medium: Boolean = false) = TextView(ctx).apply {
        text = t; textSize = size; setTextColor(color)
        if (medium) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
}
