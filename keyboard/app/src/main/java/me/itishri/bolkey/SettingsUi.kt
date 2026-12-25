package me.itishri.bolkey

import android.Manifest
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/** What the settings UI needs from its Activity. A fake host lets screenshot tests render it. */
interface SettingsHost {
    fun open(intent: Intent)
    fun pickFolder(requestCode: Int)
    /** Pick a folder, starting the picker at [initial] when the phone allows it. */
    fun pickFolderAt(requestCode: Int, initial: Uri?) = pickFolder(requestCode)
    fun askMic()
    fun restart()
    fun runOnUi(f: () -> Unit)
    /** Pick one file (a language pack). Result comes back through [SettingsUi.onFilePicked]. */
    fun pickFile(requestCode: Int) {}
    /** Ask where to save a new file. The chosen place comes back through [SettingsUi.onFilePicked]. */
    fun createFile(requestCode: Int, name: String, mime: String) {}
    /** The screen was opened for one job (e.g. editing a clipboard item) and it is done. */
    fun done() {}
}

/**
 * Bolkey's settings. A main list (status, then one row per area) and one sub-screen per area,
 * the way keyboard apps usually lay settings out.
 */
class SettingsUi(private val ctx: Context, private val host: SettingsHost) {
    enum class Screen(val title: String) { MAIN("Bolkey"), MODELS("Voice models"), VOICE("Voice"), TYPING("Typing"), LANGUAGES("Languages"), SHORTCUTS("Snippets"), LOOK("Look and feel"), ABOUT("About"), CALIBRATE("Tap accuracy"), LEARNED("Learned words"), BACKUP("Backup"), NOTES("Quick Note"), CLEANUP("Clean-up"), CRASHES("Crash log"), LAYOUT("Key layout") }

    private val pal = Palette(ctx)
    private val prefs = Prefs(ctx)
    private val hub = EngineHub(ctx)
    private val downloads = Downloads(ctx, hub.modelsDir)
    private val cleaner = Cleaner(ctx)
    /** Every model the Downloads poll watches: voice and Clean-up. */
    private fun allSpecs() = hub.specs() + cleaner.specs()
    private val handler = Handler(Looper.getMainLooper())

    var screen = Screen.MAIN
        private set
    private var notice: String? = null
    private var storageStatus: String? = null
    @Volatile private var busy = false
    /** Last leaderboard check (from the cache file), or null if never checked. */
    internal var board: Leaderboard.Result? = runCatching { Leaderboard.cached(ctx.filesDir) }.getOrNull()
    private var boardStatus: String? = null
    @Volatile private var boardBusy = false

    val root = FrameLayout(ctx).apply { setBackgroundColor(pal.bg) }
    private val scroll = ScrollView(ctx).apply { isFillViewport = true }
    private val page = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(pal.dp(16), pal.dp(8), pal.dp(16), pal.dp(32)) }
    private val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val header = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val tryBox = EditText(ctx).apply {
        hint = "Tap here, then tap the mic"
        setTextColor(pal.text); setHintTextColor(pal.muted); textSize = 16f
        minLines = 3; gravity = Gravity.TOP
        background = pal.rounded(pal.surface, 16)
        setPadding(pal.dp(16), pal.dp(14), pal.dp(16), pal.dp(14))
    }

    private val poll = object : Runnable {
        override fun run() {
            if (screen == Screen.MODELS || screen == Screen.MAIN || screen == Screen.CLEANUP) render()
            if (allSpecs().any { downloads.isActive(it) }) handler.postDelayed(this, 1000)
        }
    }

    init {
        page.addView(header); page.addView(body)
        scroll.addView(page)
        root.addView(scroll)
        render()
    }

    fun resume() {
        handler.removeCallbacks(poll); handler.post(poll)
        Cleanup.listeners.remove(speedListener); Cleanup.listeners.add(speedListener)
    }
    fun pause() { handler.removeCallbacks(poll); Cleanup.listeners.remove(speedListener) }

    /** Go to a sub-screen. */
    fun show(s: Screen) { screen = s; notice = null; render(); scroll.scrollTo(0, 0) }

    /** System back: sub-screen to main. Returns false on main, so the Activity closes. */
    fun back(): Boolean {
        if (screen == Screen.MAIN) return false
        if (screen == Screen.LEARNED) { learnedAll = null; learnedSel.clear(); learnedUndo = null; learnedQuery = ""; learnedJunkOnly = false; learnedVoiceOnly = false; show(learnedFrom); return true }
        if (screen == Screen.CALIBRATE) { calib = null; show(Screen.TYPING); return true }
        if (screen == Screen.CRASHES) { show(Screen.ABOUT); return true }
        if (screen == Screen.LAYOUT) { show(Screen.LOOK); return true }
        show(Screen.MAIN); return true
    }

    fun render() {
        val y = scroll.scrollY
        header.removeAllViews(); body.removeAllViews()
        calibKeys?.let { root.removeView(it) }; calibKeys = null
        learnedBar?.let { root.removeView(it) }; learnedBar = null
        if (screen == Screen.MAIN) {
            header.setPadding(pal.dp(4), pal.dp(24), 0, pal.dp(4))
            header.addView(label("Bolkey", 32f, pal.text, medium = true))
        } else {
            header.setPadding(0, pal.dp(8), 0, pal.dp(4))
            header.addView(iconButton(R.drawable.ic_arrow_back, "Back") { back() })
            header.addView(label(screen.title, 22f, pal.text, medium = true).apply { setPadding(pal.dp(4), 0, 0, 0) })
        }
        notice?.let { body.addView(banner(it)) }
        when (screen) {
            Screen.MAIN -> main()
            Screen.MODELS -> models()
            Screen.VOICE -> voice()
            Screen.TYPING -> typing()
            Screen.LANGUAGES -> languages()
            Screen.SHORTCUTS -> shortcuts()
            Screen.LOOK -> look()
            Screen.ABOUT -> about()
            Screen.CALIBRATE -> calibrate()
            Screen.LEARNED -> learnedWords()
            Screen.BACKUP -> backup()
            Screen.NOTES -> notes()
            Screen.CLEANUP -> cleanup()
            Screen.CRASHES -> crashes()
            Screen.LAYOUT -> layouts()
        }
        scroll.post { scroll.scrollTo(0, y) }
    }

    // --- Main ---

    private fun main() {
        val imm = runCatching { ctx.getSystemService(InputMethodManager::class.java) }.getOrNull()
        val micOk = ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val enabled = imm?.enabledInputMethodList?.any { it.packageName == ctx.packageName } == true
        val current = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            ?.startsWith("${ctx.packageName}/") == true
        val model = hub.current()

        if (!(micOk && enabled && current)) {
            section("Finish setup") { c ->
                step(c, 1, "Allow the microphone", micOk, "Allow") { host.askMic() }
                step(c, 2, "Turn on Bolkey", enabled, "Open") { host.open(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
                step(c, 3, "Switch to Bolkey", current, "Switch") { imm?.showInputMethodPicker() }
            }
        } else if (model == null && prefs.modelFolder != null) {
            body.addView(banner("Your voice models are in a folder Bolkey can no longer read. Open Voice models, then Storage, to copy them in."))
        } else if (model == null) {
            body.addView(banner("Bolkey is on. Download a voice model to start talking."))
        }

        section(null) { c ->
            val ready = hub.ready()
            val active = hub.specs().firstOrNull { downloads.isActive(it) }
            val sum = when {
                active != null -> "Downloading ${active.name}…"
                model != null -> "${model.name}" + if (ready.size > 1) " · ${ready.size} downloaded" else ""
                else -> "None yet. Tap to download one."
            }
            navRow(c, R.drawable.ic_graphic_eq, "Voice models", sum) { show(Screen.MODELS) }
            navRow(c, R.drawable.ic_mic, "Voice", voiceSummary()) { show(Screen.VOICE) }
            navRow(c, R.drawable.ic_keyboard, "Typing", typingSummary()) { show(Screen.TYPING) }
            navRow(c, R.drawable.ic_language, "Languages", LangPacks.languages(ctx).joinToString(", ") { it.short }) { show(Screen.LANGUAGES) }
            navRow(c, R.drawable.ic_mic, "Quick Note", "One tap to dictate a note. " + if (prefs.notesFolder == null) "Pick a folder" else "Saved to your folder") { show(Screen.NOTES) }
            if (Cleaner.supported) navRow(c, R.drawable.ic_auto_fix, "Clean-up", cleanupSummary()) { show(Screen.CLEANUP) }
            navRow(c, R.drawable.ic_text_snippet, "Snippets", prefs.shortcuts.size.let { if (it == 0) "Your address, email and more, one tap away" else "$it saved" }) { show(Screen.SHORTCUTS) }
            navRow(c, R.drawable.ic_palette, "Look and feel", lookSummary()) { show(Screen.LOOK) }
            navRow(c, R.drawable.ic_settings_backup_restore, "Backup", "Save what Bolkey learned to a file") { show(Screen.BACKUP) }
            navRow(c, R.drawable.ic_info, "About", "Version, privacy, licences") { show(Screen.ABOUT) }
        }
    }

    private fun voiceSummary() = listOf(
        if (prefs.autoStop == 0) "Tap to stop" else "Stops after a ${prefs.autoStop} s pause",
        if (prefs.fitDictation) "fits the sentence" else null,
    ).filterNotNull().joinToString(", ")

    private fun typingSummary() = listOfNotNull(
        "Auto-capitals".takeIf { prefs.autoCap },
        "number row".takeIf { prefs.numberRow },
        "clipboard".takeIf { prefs.clipboardHistory },
    ).joinToString(", ").replaceFirstChar { it.uppercase() }.ifEmpty { "Plain keys" }

    private fun lookSummary() = listOf(
        Theme.of(prefs.colors).label,
        mapOf("system" to "System light or dark", "light" to "Light", "dark" to "Dark")[prefs.theme],
        mapOf(0.85f to "short", 1f to "normal height", 1.15f to "tall", 1.3f to "extra tall")[prefs.height],
        mapOf(1 to "one-handed left", 2 to "one-handed right")[prefs.oneHand],
        if (prefs.vibration == 0) "no vibration" else "vibration on",
    ).filterNotNull().joinToString(", ")

    private fun step(card: LinearLayout, n: Int, title: String, done: Boolean, action: String, f: () -> Unit) {
        val row = rowFrame(card)
        row.addView(TextView(ctx).apply {
            text = if (done) "✓" else n.toString(); gravity = Gravity.CENTER; textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (done) pal.onAccent else pal.accent)
            background = pal.rounded(if (done) pal.accent else pal.accentSoft, 12)
            layoutParams = LinearLayout.LayoutParams(pal.dp(24), pal.dp(24)).apply { marginEnd = pal.dp(16) }
        })
        row.addView(label(title, 16f, if (done) pal.muted else pal.text).apply { layoutParams = weighted() })
        if (!done) row.addView(pill(action, filled = true, f))
    }

    // --- Voice models ---

    private fun models() {
        val specs = runCatching { hub.specs() }.getOrElse {
            section(null) { c -> info(c, "The model list could not be read: ${EngineHub.describe(it)}") }; return
        }
        val inUse = hub.current()?.id
        val (ready, missing) = specs.partition { it.missing(hub.modelsDir).isEmpty() }
        // A model with no download host yet is listed only once its files are imported.
        val rest = missing.filter { it.downloadable }
        if (ready.isNotEmpty()) {
            // Try a model right here: tap the box, then the mic on the keyboard.
            body.addView(sectionLabel("Try it"))
            (tryBox.parent as? LinearLayout)?.removeView(tryBox)
            body.addView(tryBox)
        }
        if (ready.isNotEmpty()) section("Downloaded", "Tap one to use it. The chip on the keyboard switches between them.") { c ->
            ready.forEach { modelRow(c, it, it.id == inUse) }
        }
        if (rest.isNotEmpty()) section(if (ready.isEmpty()) "Pick one to download" else "Available") { c -> rest.forEach { modelRow(c, it, false) } }
        leaderboard(specs)
        storage()
    }

    // --- Find more models: the Open ASR Leaderboard, phone-ready models only ---

    private fun leaderboard(specs: List<EngineSpec>) {
        val b = board
        section("Find more models", if (b == null) null else "Ranked by word errors on the Open ASR Leaderboard: lower is better. Only models that can run on this phone are shown.") { c ->
            if (b == null) {
                actionRow(c, "Check the leaderboard", "See which top speech models on Hugging Face can run on this phone, and how accurate they are. Uses the internet once.", if (boardBusy) null else "Check") { checkBoard() }
            } else {
                b.entries.forEach { e -> boardRow(c, e, specs.firstOrNull { it.repo == e.engine.repo }) }
                if (b.entries.isEmpty()) info(c, "None of the leaderboard models has a phone version yet.")
                val day = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(b.checkedAt))
                actionRow(c, "Checked $day", "${b.entries.size} of ${b.total} leaderboard models can run on a phone.", if (boardBusy) null else "Check again") { checkBoard() }
                actionRow(c, "See the full leaderboard", "Opens Hugging Face in the browser.", "Open") {
                    host.open(Intent(Intent.ACTION_VIEW, Uri.parse(Leaderboard.PAGE)))
                }
            }
            boardStatus?.let { info(c, it, accent = true) }
        }
    }

    private fun boardRow(card: LinearLayout, e: Leaderboard.Entry, have: EngineSpec?) {
        val row = rowFrame(card)
        val s = e.engine
        val by = e.modelId.substringBefore('/')
        val facts = listOfNotNull("${"%.1f".format(e.wer)}% errors", "by $by", mb(s.sizeBytes), s.license.takeIf { it.isNotBlank() }).joinToString(" · ")
        row.addView(texts(s.name, facts))
        if (have != null) row.addView(label(if (have.missing(hub.modelsDir).isEmpty()) "Downloaded" else "In list", 14f, pal.muted).apply { setPadding(pal.dp(12), 0, pal.dp(8), 0) })
        else row.addView(iconButton(R.drawable.ic_download, "Download ${s.name}", pal.accent) { addFromBoard(e) })
    }

    private fun addFromBoard(e: Leaderboard.Entry) {
        val s = e.engine
        fun go() {
            runCatching { Leaderboard.addToModels(hub.root, s) }.onFailure { notice = "Could not add ${s.name}: ${EngineHub.describe(it)}"; render(); return }
            startDownload(hub.specs().firstOrNull { it.id == s.id } ?: s)
        }
        if (s.sizeBytes < BIG) return go()
        AlertDialog.Builder(ctx)
            .setMessage("${s.name} is ${mb(s.sizeBytes)}. Big models can take several seconds to turn speech into text on a phone. Download it anyway?")
            .setPositiveButton("Download") { _, _ -> go() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Network, only when the user taps Check. Runs off the main thread. */
    private fun checkBoard() {
        val dir = ctx.filesDir ?: return
        boardBusy = true; boardStatus = "Connecting to Hugging Face…"; render()
        Thread {
            val map = runCatching { ctx.assets.open("leaderboard-map.json").bufferedReader().use { it.readText() } }.getOrDefault("{}")
            val r = runCatching { Leaderboard.fetch(dir, map) { p -> host.runOnUi { boardStatus = p; render() } } }
            host.runOnUi {
                boardBusy = false
                r.onSuccess { board = it; boardStatus = null }
                    .onFailure { boardStatus = "Could not check: ${EngineHub.describe(it)}. Are you online?" }
                render()
            }
        }.start()
    }

    /** One compact line per model: state mark, name and facts, one trailing action. */
    private fun modelRow(card: LinearLayout, s: EngineSpec, inUse: Boolean, pick: (EngineSpec) -> Unit = { hub.selectedId = it.id }) {
        val ready = s.missing(hub.modelsDir).isEmpty()
        val p = downloads.progress(s)
        val downloading = p != null && p.active
        val row = rowFrame(card, onClick = if (ready && !inUse) ({ pick(s); render() }) else null)
        if (ready) row.addView(ImageView(ctx).apply {
            setImageResource(if (inUse) R.drawable.ic_check_circle else R.drawable.ic_radio_button_unchecked)
            imageTintList = ColorStateList.valueOf(if (inUse) pal.accent else pal.muted)
            contentDescription = if (inUse) "In use" else "Not in use"
            layoutParams = LinearLayout.LayoutParams(pal.dp(22), pal.dp(22)).apply { marginEnd = pal.dp(16) }
        })
        val facts = when {
            downloading -> {
                val pct = if (p!!.total > 0) (p.done * 100 / p.total).toInt() else 0
                "$pct% of ${mb(p.total)}" + (p.failed?.let { " · $it" } ?: "")
            }
            else -> listOfNotNull(board?.entries?.firstOrNull { it.engine.repo == s.repo && s.repo.isNotBlank() }?.let { "${"%.1f".format(it.wer)}% errors" },
                mb(s.sizeBytes).takeIf { s.sizeBytes > 0 }, s.blurb.substringAfter(". ", s.blurb).removeSuffix(".").takeIf { it.isNotBlank() }).joinToString(" · ")
        }
        val texts = texts(s.name, facts)
        if (downloading) texts.addView(ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progress = if (p!!.total > 0) (p.done * 100 / p.total).toInt() else 0
            progressTintList = ColorStateList.valueOf(pal.accent)
            progressBackgroundTintList = ColorStateList.valueOf(pal.divider)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, pal.dp(4)).apply { topMargin = pal.dp(8) }
        })
        row.addView(texts)
        when {
            ready -> row.addView(iconButton(R.drawable.ic_delete, "Delete ${s.name}", pal.muted) { confirmDelete(s) })
            downloading -> row.addView(iconButton(R.drawable.ic_close, "Cancel download", pal.muted) { downloads.cancel(s); render() })
            s.downloadable -> row.addView(iconButton(R.drawable.ic_download, "Download ${s.name}", pal.accent) { startDownload(s) })
        }
    }

    private fun storage() {
        val old = prefs.modelFolder
        section("Storage") { c ->
            switchRow(c, "Download on Wi-Fi only", null, prefs.wifiOnly) { prefs.wifiOnly = it }
            if (old != null) oldFolderRows(c, old)
            actionRow(c, "Import model files", "Copy model folders you already have.", if (busy) null else "Import") { host.pickFolder(PICK_IMPORT) }
            storageStatus?.let { info(c, it, accent = true) }
        }
    }

    /**
     * Until 0.7.14, models could be used in place from a folder of the user's own, with All files
     * access. Bolkey no longer asks for that permission, so it can no longer read that folder: offer
     * to copy the models in (the folder picker opens there), or to forget the folder.
     */
    private fun oldFolderRows(c: LinearLayout, old: String) {
        val shown = old.removePrefix("/storage/emulated/0/")
        info(c, "Your models were in $shown. Bolkey no longer has access to all files, so it can't read them there. Import copies them into Bolkey (they need the same space again). You can delete that folder afterwards.", accent = true)
        actionRow(c, "Copy models from $shown", null, if (busy) null else "Import") {
            val start = runCatching {
                android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:$shown")
            }.getOrNull()
            host.pickFolderAt(PICK_IMPORT, start)
        }
        actionRow(c, "Forget that folder", "Download the models again instead.", if (busy) null else "Forget") { prefs.modelFolder = null; render() }
    }

    private fun startDownload(s: EngineSpec) {
        val free = hub.modelsDir.apply { mkdirs() }.usableSpace
        if (free < s.sizeBytes + (200L shl 20)) { notice = "Not enough space for ${s.name}: it needs ${mb(s.sizeBytes)} and ${mb(free)} is free."; render(); return }
        notice = if (prefs.wifiOnly) "Downloading ${s.name} on Wi-Fi. You can leave this screen." else "Downloading ${s.name}. You can leave this screen."
        downloads.start(s, prefs.wifiOnly)
        resume()
    }

    private fun confirmDelete(s: EngineSpec) {
        AlertDialog.Builder(ctx)
            .setMessage("Delete ${s.name}? You can download it again later.")
            .setPositiveButton("Delete") { _, _ -> downloads.delete(s); notice = "Deleted ${s.name}."; render() }
            .setNegativeButton("Keep", null)
            .show()
    }

    /** Called by the Activity with a folder the user picked. */
    fun onFolderPicked(requestCode: Int, tree: Uri) {
        if (requestCode == PICK_NOTES_FOLDER) return useNotesFolder(tree)
        if (requestCode == PICK_IMPORT) import(tree)
    }

    private fun import(uri: Uri) = work("Starting import…") { report ->
        val names = ModelImport(ctx.contentResolver, hub.modelsDir, report).run(uri)
        // Check the copies of known models against their SHA-256 before anyone loads them.
        val known = allSpecs().filter { it.dir in names }
        val bad = known.flatMap { sp -> report("Checking ${sp.name}…"); Checksum.bad(sp, hub.modelsDir).map { "${sp.name}: $it" } }
        prefs.modelFolder = null   // the old in-place folder (if any) is copied in now
        if (bad.isNotEmpty()) "Imported ${names.joinToString(", ")}, but these files are damaged: ${bad.joinToString("; ")}. Delete those models and download them again."
        else "Imported ${names.joinToString(", ")}. You can delete the copy in that folder now."
    }

    /** Run a storage job off the main thread, showing progress in the Storage card. */
    private fun work(start: String, job: ((String) -> Unit) -> String) {
        busy = true; storageStatus = start; render()
        Thread {
            val msg = try { job { p -> host.runOnUi { storageStatus = p; render() } } } catch (e: Throwable) { "That didn't work: ${EngineHub.describe(e)}" }
            host.runOnUi { busy = false; storageStatus = msg; render() }
        }.start()
    }

    // --- Voice, Typing, Look, About ---

    private fun voice() {
        section(null) { c ->
            choiceRow(c, "Stop listening", listOf("When I tap" to 0, "After a 2 s pause" to 2, "After a 3 s pause" to 3, "After a 5 s pause" to 5), prefs.autoStop) { prefs.autoStop = it }
            switchRow(c, "Fit text to the sentence", "Small letter mid-sentence, capital after a full stop", prefs.fitDictation) { prefs.fitDictation = it }
            switchRow(c, "Leave out um and uh", "For like, kind of and the rest, tap the eraser key after you speak", prefs.dropUm) { prefs.dropUm = it }
            switchRow(c, "Remember the model per app", null, prefs.perAppModel) { prefs.perAppModel = it }
            choiceRow(c, "Open with", listOf("What I used last" to "last", "The mic" to "mic", "The keys" to "keys"), prefs.openWith) { prefs.openWith = it }
        }
        section("Names", "People, places and things the voice model does not know how to spell.") { c ->
            val n = prefs.myNames.size
            actionRow(c, "Learned words", when (n) { 0 -> "None used in dictation yet"; 1 -> "1 used in dictation"; else -> "$n used in dictation" }, "Show") { openLearned(voice = true) }
        }
        section("Voice commands", "Say \u201Ccomma\u201D, \u201Cnew line\u201D or \u201Cbullet point\u201D as you talk. To type the word itself, say \u201Cliteral\u201D first: \u201Cliteral comma\u201D. English only.") { c ->
            switchRow(c, "Voice commands", null, prefs.voiceCommands) { prefs.voiceCommands = it; render() }
            if (prefs.voiceCommands) {
                switchRow(c, "Punctuation", "comma, full stop, question mark, exclamation mark, colon, semicolon, dash, hyphen, open/close quote, open/close bracket, dot dot dot, smiley face", prefs.vcPunctuation) { prefs.vcPunctuation = it }
                switchRow(c, "Lines, lists and caps", "new line, new paragraph, bullet point, numbered list, next item, end list, all caps (next word), all caps on/off, caps on/off", prefs.vcFormatting) { prefs.vcFormatting = it }
                switchRow(c, "Editing", "scratch that: removes the last sentence. Say only \u201Cundo\u201D or \u201Cdelete that\u201D to remove the last dictation.", prefs.vcEditing) { prefs.vcEditing = it }
            }
        }
        section("Memory", "The voice model needs about 1 GB while loaded. If it was freed, it loads again as you start talking, so you never wait to speak, only a few seconds more for the text.") { c ->
            choiceRow(c, "Free model memory", listOf("Keep it loaded (fastest)" to 0, "When I switch to keys or close the keyboard" to BolkeyIme.UNLOAD_ON_KEYS, "5 minutes after closing the keyboard" to 5, "15 minutes after closing" to 15, "1 hour after closing" to 60), prefs.unloadAfterMin) { prefs.unloadAfterMin = it }
        }
    }

    private fun typing() {
        section(null, "Slide on the space bar to move the cursor. Slide left from backspace to delete whole words.") { c ->
            switchRow(c, "Capitalize sentences", null, prefs.autoCap) { prefs.autoCap = it }
            switchRow(c, "Two spaces type a full stop", null, prefs.doubleSpace) { prefs.doubleSpace = it }
            switchRow(c, "Number row", "When off, hold the top row for 1 to 0", prefs.numberRow) { prefs.numberRow = it }
            switchRow(c, "Key preview", "Show a larger letter above the key you press", prefs.keyPreview) { prefs.keyPreview = it }
        }
        section("Tap accuracy", "Teach Bolkey where your thumbs really land on each key.") { c ->
            val done = prefs.tapMap.isNotEmpty()
            actionRow(c, "Calibrate my taps", if (done) "Done. You can run it again any time." else "Type one sentence a few times. About a minute.", if (done) "Again" else "Start") { calib = null; show(Screen.CALIBRATE) }
            switchRow(c, "Keep learning as I type", "Off unless you turn it on. Keeps only where your thumb lands on each key, never what you type, and only on this phone.", prefs.learnTaps) { prefs.learnTaps = it }
            if (done) actionRow(c, "Tap positions", "Learned on this phone", "Reset") { prefs.tapMap = ""; render() }
        }
        section("Suggestions", "Words you type often are learned on this phone and never leave it.") { c ->
            switchRow(c, "Word suggestions", "Tap a word above the keys to use it", prefs.suggestions) { prefs.suggestions = it }
            choiceRow(c, "English spelling", listOf("US (color)" to "us", "UK (colour)" to "uk", "India (colour, crore, names)" to "in"), prefs.spelling) { prefs.spelling = it }
            switchRow(c, "Fix typos as I type", "Fixes a clear slip when you press space. Backspace right after puts your word back.", prefs.autoCorrect) { prefs.autoCorrect = it }
            switchRow(c, "Emoji with suggestions", "Shows an emoji that matches the word, or the one you use most. Tap it to add it after the word.", prefs.emojiSuggest) { prefs.emojiSuggest = it }
            val spell = bolkeySpellCheckerOn(ctx)
            actionRow(c, "Underline unknown words",
                when (spell) {
                    true -> "On. Apps show a red line under words Bolkey does not know. Tap the word, or move the cursor onto it, for the closest words."
                    false -> "Off. In Android settings, pick Bolkey as the spell checker. Apps then show a red line under words Bolkey does not know."
                    null -> "In Android settings, pick Bolkey as the spell checker. Apps then show a red line under words Bolkey does not know."
                }, if (spell == true) "Change" else "Set up") { openSpellCheckerSettings(ctx) }
            val n = (Suggest.learnedWords(ctx).map { Suggest.fold(it.first) } + prefs.myNames.keys.map(Suggest::fold)).distinct().size
            actionRow(c, "Learned words", if (n == 0) "None yet. Kept only on this phone." else "$n words, kept only on this phone", "Show") { openLearned(voice = false) }
        }
        section("Incognito", "Also on the keyboard: the hat-and-glasses key in the top bar. It stays on until you turn it off.") { c ->
            switchRow(c, "Incognito", "Nothing is learned or kept: no new words, typo fixes, tap positions, clipboard history, recent emoji or dictation drafts.", prefs.incognito) { prefs.incognito = it }
        }
        section("Clipboard") { c ->
            switchRow(c, "Clipboard history", "Recent copies, kept only on this phone", prefs.clipboardHistory) {
                prefs.clipboardHistory = it; if (!it) { prefs.clips = emptyList(); prefs.clipTimes = emptyMap() }
            }
            choiceRow(c, "Clear copied text", listOf("10 minutes after copying or pasting" to 10, "20 minutes after copying or pasting" to 20,
                "30 minutes after copying or pasting" to 30, "Never" to 0), prefs.clipKeepMin) { prefs.clipKeepMin = it }
        }
    }

    // --- Learned words ---

    /** Learned words as read from disk, or null while loading. Tests set it directly. */
    internal var learnedAll: List<UserWords.Entry>? = null
    @Volatile private var learnedLoading = false
    private var learnedQuery = ""
    private var learnedJunkOnly = false
    /** Show only the words dictation uses. */
    private var learnedVoiceOnly = false
    /** The screen Learned words was opened from. */
    private var learnedFrom = Screen.TYPING
    private var learnedSort = UserWords.Sort.MOST
    internal val learnedSel = LinkedHashSet<String>()
    /** The last delete, while its Undo is still on screen. */
    private var learnedUndo: UserWords.Removed? = null
    private val learnedUndoEnd = Runnable { learnedUndo = null; learnedBarPaint() }
    /** Everything below the filter box; redrawn on each change so the box keeps focus. */
    private val learnedPane = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    /** Pinned to the bottom: "12 selected, Delete", or "Deleted 12 words, Undo". */
    private var learnedBar: LinearLayout? = null

    private fun openLearned(voice: Boolean) {
        learnedFrom = if (voice) Screen.VOICE else Screen.TYPING
        learnedVoiceOnly = voice && prefs.myNames.isNotEmpty()
        show(Screen.LEARNED)
    }

    private fun loadLearned() {
        if (learnedLoading) return
        learnedLoading = true
        Thread {
            val all = runCatching { UserWords.load(ctx) }.getOrDefault(emptyList())
            host.runOnUi { learnedLoading = false; learnedAll = all; learnedSel.retainAll(all.mapTo(HashSet()) { it.word }); if (screen == Screen.LEARNED) render() }
        }.start()
    }

    private fun learnedWords() {
        val all = learnedAll ?: run { loadLearned(); emptyList() }
        section(null, "Your own words, kept only on this phone. A word you type twice is suggested and never \u201Cfixed\u201D. Tap Edit to use one in dictation too: words that sound like it are then replaced with your spelling. Tap words to select and delete them.") { c ->
            when {
                learnedAll == null -> info(c, "Loading\u2026")
                all.isEmpty() -> info(c, "No learned words yet. You can add one, for example Shrikant or Koregaon Park.")
            }
        }
        if (learnedAll != null) body.addView(LinearLayout(ctx).apply {
            gravity = Gravity.END; setPadding(0, pal.dp(12), 0, 0)
            addView(pill("Add a word", filled = true) { editWord(null) })
        })
        if (all.isEmpty()) return
        body.addView(EditText(ctx).apply {
            hint = "Filter words"; setText(learnedQuery); setSelection(learnedQuery.length)
            setSingleLine(); textSize = 16f
            setTextColor(pal.text); setHintTextColor(pal.muted)
            background = pal.rounded(pal.surface, 16)
            setPadding(pal.dp(16), pal.dp(12), pal.dp(16), pal.dp(12))
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0)
            compoundDrawablePadding = pal.dp(12)
            compoundDrawableTintList = ColorStateList.valueOf(pal.muted)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = pal.dp(12) }
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(t: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(e: android.text.Editable?) { learnedQuery = e?.toString() ?: ""; learnedPaneFill() }
            })
        })
        (learnedPane.parent as? ViewGroup)?.removeView(learnedPane)
        body.addView(learnedPane)
        learnedPaneFill()
        learnedBar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = pal.rounded(pal.text, 16); elevation = pal.dp(6).toFloat()
            setPadding(pal.dp(20), pal.dp(8), pal.dp(8), pal.dp(8))
        }
        root.addView(learnedBar, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
            setMargins(pal.dp(16), 0, pal.dp(16), pal.dp(16))
        })
        learnedBarPaint()
    }

    private fun learnedPaneFill() {
        val pane = learnedPane; pane.removeAllViews()
        val all = learnedAll ?: return
        val junk = all.count { it.junk != null }
        val voice = all.count { it.heard != null }
        val shown = UserWords.view(all, learnedQuery, learnedJunkOnly, learnedSort).filter { !learnedVoiceOnly || it.heard != null }
        fun chip(t: String, on: Boolean, f: () -> Unit) = pill(t, filled = on, f).apply {
            (layoutParams as LinearLayout.LayoutParams).apply { marginStart = 0; marginEnd = pal.dp(8) }
        }
        pane.addView(android.widget.HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, pal.dp(12), 0, 0)
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(chip("All %,d".format(all.size), !learnedJunkOnly && !learnedVoiceOnly) { learnedJunkOnly = false; learnedVoiceOnly = false; learnedPaneFill() })
                if (voice > 0 || learnedVoiceOnly) addView(chip("In dictation %,d".format(voice), learnedVoiceOnly) { learnedVoiceOnly = true; learnedJunkOnly = false; learnedPaneFill() })
                addView(chip("Likely junk %,d".format(junk), learnedJunkOnly) { learnedJunkOnly = true; learnedVoiceOnly = false; learnedPaneFill() })
                addView(chip("Sort: ${learnedSort.label}", false) {
                    val opts = UserWords.Sort.values()
                    AlertDialog.Builder(ctx).setTitle("Sort learned words")
                        .setSingleChoiceItems(opts.map { it.label }.toTypedArray(), learnedSort.ordinal) { d, i -> learnedSort = opts[i]; d.dismiss(); learnedPaneFill() }
                        .setNegativeButton("Cancel", null).show()
                })
            })
        })
        if (learnedJunkOnly) pane.addView(label("Words typed only once, near misses of common words, and two words run together. Check before you delete: names and slang can land here too.", 14f, pal.muted).apply {
            setPadding(pal.dp(16), pal.dp(12), pal.dp(16), 0)
        })
        if (learnedVoiceOnly && voice >= MyNames.MANY) pane.addView(label("Many words are used in dictation. The more there are, the more often an ordinary word is mistaken for one. Keep the names you say often.", 14f, pal.muted).apply {
            setPadding(pal.dp(16), pal.dp(12), pal.dp(16), 0)
        })
        val allShownOn = shown.isNotEmpty() && shown.all { it.word in learnedSel }
        pane.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(pal.dp(16), pal.dp(12), 0, pal.dp(8))
            addView(label(if (shown.size == all.size) "%,d words".format(all.size) else "%,d of %,d words".format(shown.size, all.size), 14f, pal.muted).apply { layoutParams = weighted() })
            if (shown.isNotEmpty()) addView(pill(if (allShownOn) "Select none" else "Select all %,d".format(shown.size), filled = false) {
                if (allShownOn) shown.forEach { learnedSel.remove(it.word) } else shown.forEach { learnedSel.add(it.word) }
                learnedUndo = null; learnedPaneFill()
            })
        })
        val card = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = pal.rounded(pal.surface, 16); clipToOutline = true }
        val today = UserWords.today()
        if (shown.isEmpty()) info(card, if (learnedJunkOnly && learnedQuery.isBlank()) "Nothing looks like junk." else "No words match.")
        shown.take(MAX_ROWS).forEach { e ->
            val on = e.word in learnedSel
            val row = rowFrame(card) { if (!learnedSel.remove(e.word)) learnedSel.add(e.word); learnedUndo = null; learnedPaneFill() }
            row.addView(ImageView(ctx).apply {
                setImageResource(if (on) R.drawable.ic_check_circle else R.drawable.ic_radio_button_unchecked)
                imageTintList = ColorStateList.valueOf(if (on) pal.accent else pal.muted)
                contentDescription = if (on) "Selected" else "Not selected"
                layoutParams = LinearLayout.LayoutParams(pal.dp(24), pal.dp(24)).apply { marginEnd = pal.dp(16) }
            })
            row.addView(texts(e.word, UserWords.summary(e, today)))
            row.addView(pill("Edit", filled = false) { editWord(e) }.apply { contentDescription = "Edit ${e.word}" })
        }
        if (shown.size > MAX_ROWS) info(card, "Showing the first %,d. Filter or sort to see the rest. Select all still covers all %,d.".format(MAX_ROWS, shown.size))
        pane.addView(card)

        pane.addView(sectionLabel("More ways to clean up"))
        val more = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = pal.rounded(pal.surface, 16); clipToOutline = true }
        actionRow(more, "Select by how often used", "For example every word used only once, or 3 times or fewer", "Choose") { pickByCount(all) }
        actionRow(more, "Delete all", "Every word here, also the ones used in dictation, and your own typo fixes. You can undo right after.", "Delete all") {
            AlertDialog.Builder(ctx).setTitle("Delete all %,d learned words?".format(all.size))
                .setMessage("Your own typo fixes go too. You can undo this for a few seconds after.")
                .setPositiveButton("Delete all") { _, _ -> deleteLearned(all.mapTo(HashSet()) { it.word }, everything = true) }
                .setNegativeButton("Cancel", null).show()
        }
        pane.addView(more)
        // Room so the pinned bar never hides the last row.
        pane.addView(View(ctx), LinearLayout.LayoutParams(1, pal.dp(80)))
        learnedBarPaint()
    }

    private fun pickByCount(all: List<UserWords.Entry>) {
        val opts = listOf(1 to true, 2 to true, 3 to true, 5 to true, 10 to false, 25 to false, 50 to false)
            .map { (n, fewer) -> Triple(n, fewer, UserWords.byCount(all, n, fewer)) }
            .filter { it.third.isNotEmpty() }
        if (opts.isEmpty()) return
        val names = opts.map { (n, fewer, w) ->
            val what = when { n == 1 && fewer -> "Used once"; fewer -> "Used $n times or fewer"; else -> "Used $n times or more" }
            "$what (%,d)".format(w.size)
        }
        AlertDialog.Builder(ctx).setTitle("Select words")
            .setItems(names.toTypedArray()) { _, i ->
                val (_, fewer, words) = opts[i]
                learnedSel.clear(); learnedSel.addAll(words)
                learnedQuery = ""; learnedJunkOnly = false; learnedVoiceOnly = false
                learnedSort = if (fewer) UserWords.Sort.LEAST else UserWords.Sort.MOST
                learnedUndo = null; render()
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun deleteLearned(words: Set<String>, everything: Boolean = false) {
        val removed = UserWords.delete(ctx, words, everything)
        learnedAll = learnedAll?.filter { it.word !in words }
        learnedSel.removeAll(words)
        learnedUndo = removed.takeIf { it.lines.isNotEmpty() || it.names.isNotEmpty() }
        handler.removeCallbacks(learnedUndoEnd); handler.postDelayed(learnedUndoEnd, UNDO_MS)
        learnedPaneFill()
    }

    /** Add a word by hand, or set how [e] is spelled and heard in dictation. */
    private fun editWord(e: UserWords.Entry?) {
        fun field(h: String, t: String, caps: Int) = EditText(ctx).apply {
            hint = h; setText(t); setTextColor(pal.text); setHintTextColor(pal.muted)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or caps
        }
        val n = field("Word or name, spelled your way", e?.word.orEmpty(), android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        val h = field("Often heard as (optional), e.g. bulky", e?.heard.orEmpty().joinToString(", "), 0)
        val tip = label("If Bolkey keeps writing something else for this word, put that here, with commas between. Those words are then always replaced, so avoid words you really use.", 13f, pal.muted)
            .apply { setPadding(0, pal.dp(8), 0, 0) }
        // A word added by hand is always for dictation too; a typed one can go back to typing only.
        val use = if (e == null || e.count == 0) null else Switch(ctx).apply {
            text = "Use in dictation"; textSize = 16f; setTextColor(pal.text); minHeight = pal.dp(48)
            isChecked = e.heard != null
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = ColorStateList(states, intArrayOf(pal.accent, pal.muted)); trackTintList = ColorStateList(states, intArrayOf(pal.accentSoft, pal.divider))
        }
        fun fit() { val on = use?.isChecked != false; listOf(n, h, tip).forEach { it.visibility = if (on) View.VISIBLE else View.GONE } }
        use?.setOnCheckedChangeListener { _, on ->
            // Learned words are kept in small letters; most words said by name want a capital.
            if (on && n.text.toString() == e?.word) n.setText(n.text.toString().replaceFirstChar { it.uppercaseChar() })
            fit()
        }
        fit()
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(pal.dp(20), pal.dp(8), pal.dp(20), 0); use?.let { addView(it) }; addView(n); addView(h); addView(tip) }
        AlertDialog.Builder(ctx).setTitle(if (e == null) "New word" else e.word).setView(box)
            .setPositiveButton("Save") { _, _ ->
                val nn = n.text.toString().trim().replace(Regex("\\s+"), " ")
                val on = use?.isChecked != false
                if (on && nn.none { it.isLetter() }) { notice = "A word needs at least one letter."; render(); return@setPositiveButton }
                val hh = h.text.toString().split(',', '\n').map { it.trim() }.filter { p -> p.any { it.isLetter() } }.distinct()
                // The same word in other capitals or accents is the same word.
                val rest = prefs.myNames.filterKeys { it != e?.word && Suggest.fold(it) != Suggest.fold(nn) }
                prefs.myNames = if (on) rest + (nn to hh) else rest
                notice = null; learnedUndo = null; learnedSel.clear(); learnedAll = null; render()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun learnedBarPaint() {
        val bar = learnedBar ?: return
        bar.removeAllViews()
        val undo = learnedUndo
        fun text(t: String) = label(t, 15f, pal.bg, medium = true).apply { layoutParams = weighted() }
        fun action(t: String, filled: Boolean, f: () -> Unit) = pill(t, filled, f).apply {
            if (!filled) { setTextColor(pal.bg); background = pal.keyBg(android.graphics.Color.TRANSPARENT, 20) }
        }
        when {
            undo != null -> {
                bar.addView(text(if (undo.words == 1) "Deleted 1 word" else "Deleted %,d words".format(undo.words)))
                bar.addView(action("Undo", filled = true) {
                    handler.removeCallbacks(learnedUndoEnd); learnedUndo = null
                    UserWords.restore(ctx, undo)
                    learnedAll = null; loadLearned(); learnedBarPaint()
                })
            }
            learnedSel.isNotEmpty() -> {
                bar.addView(text("%,d selected".format(learnedSel.size)))
                bar.addView(action("Clear", filled = false) { learnedSel.clear(); learnedPaneFill() })
                bar.addView(action("Delete", filled = true) { deleteLearned(learnedSel.toSet()) })
            }
        }
        bar.visibility = if (bar.childCount > 0) View.VISIBLE else View.GONE
    }

    // --- Tap calibration ---

    /** Calibration in progress: round (1 based), position in the sentence, and the samples so far. */
    private class Calib { var round = 1; var pos = 0; val samples = ArrayList<TapMap.Sample>() }
    private var calib: Calib? = null
    private var calibKeys: FrameLayout? = null

    private fun calibrate() {
        val cal = calib ?: Calib().also { calib = it }
        val progress = label("", 13f, pal.muted).apply { setPadding(pal.dp(4), pal.dp(8), pal.dp(4), pal.dp(4)) }
        val line = label("", 22f, pal.text).apply { setPadding(pal.dp(4), pal.dp(8), pal.dp(4), pal.dp(16)) }
        fun paint() {
            progress.text = "Round ${cal.round} of $ROUNDS. Type at your normal speed. Slips are fine, keep going."
            line.text = android.text.SpannableString(SENTENCE).apply {
                setSpan(android.text.style.ForegroundColorSpan(pal.muted), 0, cal.pos, 0)
                if (cal.pos < SENTENCE.length) {
                    setSpan(android.text.style.ForegroundColorSpan(pal.accent), cal.pos, cal.pos + 1, 0)
                    setSpan(android.text.style.UnderlineSpan(), cal.pos, cal.pos + 1, 0)
                }
            }
        }
        body.addView(progress); body.addView(line)
        val keys = Keys(ctx, pal).apply { previewAllowed = false }
        val none = object : KeyActions {
            override fun type(text: String) {}
            override fun backspace() {}
            override fun deleteWord() {}
            override fun moveCursor(steps: Int) {}
            override fun enter() {}
            override fun showMic() {}
        }
        val q = QwertyView(ctx, keys, pal, none)
        q.onRawDown = { x, y ->
            val ch = SENTENCE[cal.pos].lowercaseChar()
            if (ch != ' ') q.letterRect(ch)?.let { r ->
                val fx = (x - r.centerX()) / r.width(); val fy = (y - r.centerY()) / r.height()
                // Far from the letter means a slip, not an aim: leave it out.
                if (kotlin.math.abs(fx) < 1.2f && kotlin.math.abs(fy) < 1.0f) cal.samples += TapMap.Sample(ch, fx, fy, cal.round.toFloat())
            }
            cal.pos++
            if (cal.pos >= SENTENCE.length) {
                cal.pos = 0; cal.round++
                if (cal.round > ROUNDS) finishCalibration(cal)
            }
            if (calib != null) paint()
        }
        paint()
        val rows = if (prefs.numberRow) 5f / 4f else 1f
        // At the bottom, full width and the keyboard's own height, so the keys are where they are when typing.
        val h = pal.dp(232 * prefs.height * rows)
        calibKeys = FrameLayout(ctx).apply {
            setBackgroundColor(pal.bg); setPadding(pal.dp(3), pal.dp(2), pal.dp(3), pal.dp(4 + prefs.bottomGap))
            addView(q, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h))
        }
        root.addView(calibKeys, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
    }

    private fun finishCalibration(cal: Calib) {
        calib = null
        prefs.tapMap = TapMap.encode(TapMap.fromSamples(cal.samples))
        handler.post { show(Screen.TYPING); notice = "Done. Bolkey now knows where your thumbs land. It takes effect the next time the keyboard opens."; render() }
    }

    // --- Languages ---

    @Volatile private var packBusy: String? = null

    private fun languages() {
        val installed = LangPacks.installed(ctx)
        section("On this phone", "Tap the globe key above the keys to switch. In Hindi and Marathi, type in English letters (namaste) and get Devanagari (नमस्ते). Other languages add their words to suggestions and autocorrect, with accents (esta gives está).") { c ->
            info(c, "English: built in")
            installed.forEach { p ->
                actionRow(c, p.name, "Installed", "Remove") { LangPacks.remove(ctx, p.id); if (prefs.language == p.id) prefs.language = "en"; render() }
                // A bigger word list came out since this pack was downloaded.
                if (LangPacks.outdated(ctx, p)) {
                    if (packBusy == p.id) actionRow(c, "Bigger word list", "Downloading ${p.size}…", null) {}
                    else actionRow(c, "Bigger word list", "More words and suggestions, ${p.size}", if (packBusy == null) "Update" else null) { downloadPack(p) }
                }
            }
        }
        fun available(title: String, list: List<LangPacks.Info>) {
            val todo = list.filter { it !in installed }
            if (todo.isEmpty()) return
            section(title) { c ->
                todo.forEach { p ->
                    if (packBusy == p.id) actionRow(c, p.name, "Downloading ${p.size}…", null) {}
                    else actionRow(c, p.name, p.size, if (packBusy == null) "Download" else null) { downloadPack(p) }
                }
            }
        }
        available("Indian languages", LangPacks.CATALOG.filter { it.indian })
        available("More languages", LangPacks.CATALOG.filter { !it.indian })
        section("Add from a file", "If a download does not work, save the pack file on the phone (for example from the bolkey-packs page on GitHub) and add it here.") { c ->
            actionRow(c, "Add a language pack", "A .tsv.gz file", "Choose") { host.pickFile(PICK_PACK) }
        }
    }

    private fun downloadPack(p: LangPacks.Info) {
        packBusy = p.id; render()
        Thread {
            val err = LangPacks.download(ctx, p)
            host.runOnUi { packBusy = null; notice = err ?: "${p.name} is ready. Tap the globe key to switch to it."; render() }
        }.start()
    }

    fun onFilePicked(requestCode: Int, uri: Uri) {
        if (requestCode == PICK_BACKUP_SAVE) return saveBackup(uri)
        if (requestCode == PICK_BACKUP_OPEN) return openBackup(uri)
        if (requestCode != PICK_PACK) return
        Thread {
            val err = LangPacks.import(ctx, uri)
            host.runOnUi { notice = err ?: "Language pack added. Tap the globe key to switch to it."; show(Screen.LANGUAGES) }
        }.start()
    }

    // --- Backup ---

    private fun backup() {
        section(null, "One file with everything Bolkey learned on this phone and all your settings. Keep it safe: it holds your snippets and pinned clips.") { c ->
            actionRow(c, "Export", "Learned words, typing fixes, snippets, pinned clips, tap calibration and settings. You choose where the file goes.", "Export") {
                host.createFile(PICK_BACKUP_SAVE, Backup.fileName(), Backup.MIME)
            }
            actionRow(c, "Import", "Load a backup file. You can add it to what is here or replace it.", "Import") { host.pickFile(PICK_BACKUP_OPEN) }
        }
        section("Not in the backup") { c ->
            info(c, "Voice models and language packs. They are big, so download them again in Voice models and Languages.")
            info(c, "Clipboard history you did not pin.")
        }
    }

    private fun saveBackup(uri: Uri) {
        notice = runCatching { "Backup saved: " + Backup.export(ctx, uri) + "." }.getOrElse { "Could not save the backup. ${it.message ?: ""}".trim() }
        show(Screen.BACKUP)
    }

    private fun openBackup(uri: Uri) {
        val file = runCatching { Backup.open(ctx, uri) }.getOrElse {
            notice = if (it is IllegalArgumentException) it.message else "Could not read that file."
            show(Screen.BACKUP); return
        }
        fun restore(replace: Boolean) {
            val done = runCatching { Backup.write(ctx, Backup.combine(Backup.read(ctx), file, replace)) }
            android.widget.Toast.makeText(ctx, if (done.isSuccess) "Backup restored. Close and reopen the keyboard to use it." else "Could not restore the backup.", android.widget.Toast.LENGTH_LONG).show()
            host.restart()   // theme and other settings may have changed
        }
        AlertDialog.Builder(ctx)
            .setTitle("Restore this backup?")
            .setMessage("It holds ${file.summary()}.\n\nAdd: keep what is on this phone and add what is new.\n\nReplace: this phone ends up exactly like the backup.")
            .setPositiveButton("Add") { _, _ -> restore(false) }
            .setNeutralButton("Replace") { _, _ -> restore(true) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // --- Text shortcuts ---

    private fun shortcuts() {
        val all = prefs.shortcuts
        section(null, "Text you write often. Tap the snippets key above the keyboard to insert one. Give a snippet a shortcut, and typing it then space also works. Kept only on this phone.") { c ->
            if (all.isEmpty()) info(c, "No snippets yet. For example: your address, or your email with the shortcut @@.")
            all.forEach { (k, v) -> actionRow(c, v.replace('\n', ' '), if (Snippets.typed(k)) "Shortcut: $k" else "No shortcut", "Edit") { editShortcut(k, v) } }
        }
        body.addView(LinearLayout(ctx).apply {
            gravity = Gravity.END; setPadding(0, pal.dp(12), 0, 0)
            addView(pill("Add a snippet", filled = true) { editShortcut(null, null) })
        })
    }

    /** Add or edit a snippet. [fromKeyboard]: opened from the keyboard, so close settings when done. */
    fun editShortcut(key: String?, value: String?, fromKeyboard: Boolean = false) {
        fun field(h: String, t: String?, lines: Int) = EditText(ctx).apply {
            hint = h; setText(t.orEmpty()); minLines = lines; setTextColor(pal.text); setHintTextColor(pal.muted)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                (if (lines > 1) android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES else android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        }
        val v = field("Text, e.g. your address", value, 3)
        val k = field("Shortcut (optional), e.g. @@", key?.takeIf { Snippets.typed(it) }, 1)
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(pal.dp(20), pal.dp(8), pal.dp(20), 0); addView(v); addView(k) }
        val d = AlertDialog.Builder(ctx).setTitle(if (key == null) "New snippet" else "Edit snippet").setView(box)
            .setPositiveButton("Save") { _, _ ->
                val nk = k.text.toString().trim(); val nv = v.text.toString()
                if (nv.isBlank() || nk.any { it.isWhitespace() }) { notice = "A snippet needs some text, and a shortcut cannot have spaces."; render(); return@setPositiveButton }
                // Keep a tap-only snippet's hidden key when it is edited, so its place in the list stays.
                val newKey = nk.ifEmpty { key?.takeIf { !Snippets.typed(it) } ?: Snippets.newKey() }
                prefs.shortcuts = prefs.shortcuts.toMutableMap().apply { key?.let { remove(it) }; put(newKey, nv) }
                render()
            }
            .setNegativeButton("Cancel", null)
        if (key != null) d.setNeutralButton("Delete") { _, _ -> prefs.shortcuts = prefs.shortcuts - key; render() }
        if (fromKeyboard) d.setOnDismissListener { host.done() }
        d.show()
    }

    // --- Clipboard item editor (opened from the keyboard's clipboard) ---

    fun editClip(old: String) {
        val box = EditText(ctx).apply { setText(old); minLines = 3; setTextColor(pal.text); setSelection(old.length) }
        val frame = FrameLayout(ctx).apply { setPadding(pal.dp(20), pal.dp(8), pal.dp(20), 0); addView(box) }
        AlertDialog.Builder(ctx).setTitle("Edit clipboard item").setView(frame)
            .setPositiveButton("Save") { _, _ -> ClipPanel.replace(prefs, old, box.text.toString()) }
            .setNeutralButton("Delete") { _, _ -> ClipPanel.replace(prefs, old, "") }
            .setNegativeButton("Cancel", null)
            .setOnDismissListener { host.done() }
            .show()
    }

    private fun look() {
        section("Theme") { c -> themeGrid(c) }
        section(null) { c ->
            choiceRow(c, "Light or dark", listOf("System" to "system", "Light" to "light", "Dark" to "dark"), prefs.theme) { prefs.theme = it; host.restart() }
            actionRow(c, "Key layout", KeyLayout.byId(prefs.keyLayout).name.let { if (it == "Bolkey") "Bolkey's own. Or match the keyboard you used before." else "Symbols where $it has them" }, "Change") { show(Screen.LAYOUT) }
            choiceRow(c, "Keyboard height", listOf("Short" to 0.85f, "Normal" to 1f, "Tall" to 1.15f, "Extra tall" to 1.3f), prefs.height) { prefs.height = it }
            choiceRow(c, "Space above navigation bar", listOf("None" to 0, "Small" to 12, "Large" to 24), prefs.bottomGap) { prefs.bottomGap = it }
            choiceRow(c, "One-handed", listOf("Off" to 0, "Keys on the left" to 1, "Keys on the right" to 2), prefs.oneHand) { prefs.oneHand = it }
        }
        section("Feedback") { c ->
            choiceRow(c, "Vibration", listOf("Off" to 0, "Light" to 1, "Medium" to 2, "Strong" to 3), prefs.vibration) { prefs.vibration = it }
            choiceRow(c, "Key sound", listOf("Off" to 0f, "Quiet" to 0.2f, "Medium" to 0.5f, "Loud" to 1f), prefs.soundVolume) { prefs.soundVolume = it }
            choiceRow(c, "Long-press delay", listOf("Short" to 250, "Normal" to 350, "Long" to 550), prefs.longPressMs) { prefs.longPressMs = it }
        }
    }

    /** Pick where the symbols sit, with a live keyboard below to look around in. */
    private fun layouts() {
        val now = KeyLayout.byId(prefs.keyLayout)
        section(null, "Coming from another keyboard? Pick it, and the symbols sit where your thumbs expect them. The letters stay where they are.") { c ->
            KeyLayout.ALL.forEach { l ->
                val on = l === now
                val row = rowFrame(c) { prefs.keyLayout = l.id; render() }
                row.addView(texts(l.name, l.about))
                row.addView(ImageView(ctx).apply {
                    setImageResource(if (on) R.drawable.ic_check_circle else R.drawable.ic_radio_button_unchecked)
                    imageTintList = ColorStateList.valueOf(if (on) pal.accent else pal.muted)
                    layoutParams = LinearLayout.LayoutParams(pal.dp(24), pal.dp(24)).apply { marginStart = pal.dp(12) }
                })
                row.contentDescription = "${l.name}. ${l.about}" + if (on) ". In use" else ""
            }
        }
        body.addView(sectionLabel("Preview"))
        body.addView(label("These keys type nothing. Tap them to look around.", 14f, pal.muted).apply { setPadding(pal.dp(16), 0, pal.dp(16), pal.dp(10)) })
        val none = object : KeyActions {
            override fun type(text: String) {}
            override fun backspace() {}
            override fun deleteWord() {}
            override fun moveCursor(steps: Int) {}
            override fun enter() {}
            override fun showMic() {}
            override val openEmoji: (() -> Unit) = {}
        }
        val q = QwertyView(ctx, Keys(ctx, pal), pal, none, fixed = now).apply { showPage(1) }
        body.addView(FrameLayout(ctx).apply {
            background = pal.rounded(pal.bg, 12, pal.divider); setPadding(pal.dp(3), pal.dp(4), pal.dp(3), pal.dp(4))
            addView(q, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, pal.dp(232 * (if (prefs.numberRow) 5f / 4f else 1f))))
        })
        body.addView(label("Gboard, SwiftKey, Samsung Keyboard and iPhone are trademarks of their owners. Bolkey is not connected to them.", 12f, pal.muted).apply { setPadding(pal.dp(16), pal.dp(12), pal.dp(16), 0) })
    }

    /** Every theme as a small keyboard, two to a row. Tap one to use it. */
    private fun themeGrid(card: LinearLayout) {
        val grid = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(pal.dp(10), pal.dp(10), pal.dp(10), pal.dp(10)) }
        Theme.ALL.chunked(2).forEach { pair ->
            val row = LinearLayout(ctx)
            pair.forEach { t ->
                val on = t.id == pal.theme.id
                row.addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(pal.dp(6), pal.dp(6), pal.dp(6), pal.dp(6))
                    background = pal.keyBg(if (on) pal.accentSoft else pal.surface, 14)
                    contentDescription = "${t.label} theme" + if (on) ", in use" else ""
                    addView(ThemeThumb(ctx, Palette(ctx, t, pal.dark)), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, pal.dp(92)))
                    addView(label(t.label, 14f, if (on) pal.accent else pal.text, medium = on).apply { gravity = Gravity.CENTER; setPadding(0, pal.dp(6), 0, pal.dp(2)) })
                    setOnClickListener { if (!on) { prefs.colors = t.id; host.restart() } }
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(pal.dp(2), pal.dp(2), pal.dp(2), pal.dp(2)) })
            }
            if (pair.size == 1) row.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
            grid.addView(row)
        }
        card.addView(grid)
    }

    private fun about() {
        val version = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
        section(null) { c ->
            info(c, "Bolkey $version")
            info(c, "What you say and type stays on this phone. Bolkey goes online only when you ask: to download models (Hugging Face) and language packs (GitHub), to check the model list, and for web search (DuckDuckGo). No ads, no tracking, no automatic reports.")
        }
        section("Problem reports") { c ->
            val list = Health.problems(ctx)
            val saved = Health.savedCrashes(ctx)
            val sum = when {
                list.isEmpty() && saved == 0 -> "No freezes or crashes recorded."
                list.isNotEmpty() -> "Last: ${Health.describe(list.first())}"
                else -> "$saved crash${if (saved == 1) "" else "es"} saved."
            }
            navRow(c, R.drawable.ic_info, "Crash log", "$sum Kept on this phone only.") { show(Screen.CRASHES) }
        }
        section("Licences") { c ->
            hub.specs().filter { it.license.isNotBlank() }.forEach { info(c, "${it.name}: ${it.license}") }
            info(c, "Speech runtime: sherpa-onnx (Apache 2.0) with ONNX Runtime (MIT)")
            cleaner.specs().filter { it.license.isNotBlank() }.forEach { info(c, "${it.name} (Clean-up): ${it.license}") }
            info(c, "Clean-up runtime: AI Chat by Arm (Apache 2.0) with llama.cpp (MIT) and KleidiAI (Apache 2.0)")
            info(c, "Kotlin standard library and kotlinx.coroutines: Apache 2.0")
            info(c, "Icons: Material Symbols, Apache 2.0")
            info(c, "Emoji order, names and search words: Unicode emoji data and CLDR, Unicode License v3")
            info(c, "English word list: Android Open Source Project, Apache License 2.0")
            info(c, "Language packs: AI4Bharat Aksharantar (CC BY 4.0) spellings and Leipzig Corpora Collection word counts (CC BY 4.0; Goldhahn, Eckart and Quasthoff, LREC 2012)")
            info(c, "Indian names and places: Wikidata (CC0), GeoNames (CC BY 4.0) and AI4Bharat Aksharantar (CC BY 4.0)")
        }
    }

    // --- Crash log ---

    /**
     * What Bolkey and Android noted about freezes and crashes, shown in full: the exact text that
     * Share and Save hand over. Nothing leaves the phone unless the user shares it.
     */
    private fun crashes() {
        val text = Health.report(ctx)
        section(null, "When Bolkey crashes, it saves the technical details on this phone. Android also keeps a short list of why the app stopped. Nothing is sent anywhere. To help fix a problem, share the log with the developer. Read it first: below is exactly what gets shared.") { c ->
            actionRow(c, "Share the log", "Opens the share sheet. You pick the app and send it yourself.", "Share") {
                runCatching { host.open(Health.shareIntent(ctx)) }.onFailure { notice = "Could not share: ${EngineHub.describe(it)}"; render() }
            }
            actionRow(c, "Save to Downloads", "A text file you can attach anywhere.", "Save") {
                notice = Health.save(ctx)?.let { "Saved $it to Downloads." } ?: "Could not save the log."
                render()
            }
            if (Health.savedCrashes(ctx) > 0) actionRow(c, "Clear saved crashes", "Android's own list clears itself over time.", "Clear") {
                AlertDialog.Builder(ctx)
                    .setMessage("Delete the saved crash details?")
                    .setPositiveButton("Delete") { _, _ -> Health.clear(ctx); notice = "Saved crashes deleted."; render() }
                    .setNegativeButton("Keep", null)
                    .show()
            }
        }
        // Long freeze dumps can run to hundreds of KB: show the start in full, then the end.
        val shown = if (text.length <= MAX_LOG_SHOWN) text
            else text.take(MAX_LOG_SHOWN / 2) + "\n\n[… ${(text.length - MAX_LOG_SHOWN) / 1000} KB not shown here, but included when you share or save …]\n\n" + text.takeLast(MAX_LOG_SHOWN / 2)
        section("The log") { c ->
            c.addView(TextView(ctx).apply {
                this.text = shown; textSize = 12f; setTextColor(pal.text)
                typeface = Typeface.MONOSPACE; setTextIsSelectable(true)
                setPadding(pal.dp(16), pal.dp(12), pal.dp(16), pal.dp(12))
            })
        }
    }

    // --- Quick Note ---

    private fun notes() {
        val store = NoteStore(ctx)
        section(null, "Tap the widget, the Quick Settings tile, or long-press the Bolkey icon. Bolkey listens at once. When you stop, you choose: Save (as a Markdown file in your folder), Share, Copy or Discard. Nothing is saved until you tap Save.") { c ->
            actionRow(c, "Notes folder", store.describe(), if (store.picked) "Change" else "Choose") { host.pickFolder(PICK_NOTES_FOLDER) }
            info(c, "Tip: pick your Obsidian vault (or a folder inside it). Audio goes in an \"audio\" folder next to the notes.")
        }
        section("Audio") { c ->
            switchRow(c, "Keep audio", "Save the recording with each note you save. You can turn it off on any note before saving.", prefs.noteAudio) { prefs.noteAudio = it; render() }
            if (prefs.noteAudio) choiceRow(c, "Audio quality", listOf(
                "Standard: 16 kHz, about 15 MB per hour" to "standard",
                "High: 48 kHz, about 70 MB per hour (for media work)" to "high",
            ), prefs.noteQuality) { prefs.noteQuality = it }
        }
        section("Ways to start") { c ->
            actionRow(c, "Home-screen widget", "A round mic button", "Add") {
                if (!NoteWidget.requestPin(ctx)) { notice = "Your launcher can't add it from here. Long-press the home screen, tap Widgets, find Bolkey."; render() }
            }
            if (android.os.Build.VERSION.SDK_INT >= 33) actionRow(c, "Quick Settings tile", "Swipe down from any app, even the lock screen", "Add") { NoteTile.requestAdd(ctx) }
            else info(c, "Quick Settings tile: swipe down twice, tap the pencil, and drag \"Quick note\" in.")
            info(c, "App icon: long-press Bolkey's icon and tap \"Quick note\". You can drag it to the home screen too.")
            actionRow(c, "Try it now", null, "Start") { host.open(NoteEntry.intent(ctx)) }
        }
    }

    private fun useNotesFolder(tree: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val ok = runCatching { ctx.contentResolver.takePersistableUriPermission(tree, flags) }.isSuccess
        if (!ok) { notice = "Bolkey could not keep access to that folder. Try another one."; render(); return }
        // Let go of the old folder, so Android's list of granted folders stays short.
        prefs.notesFolder?.takeIf { it != tree.toString() }?.let { old ->
            runCatching { ctx.contentResolver.releasePersistableUriPermission(Uri.parse(old), flags) }
        }
        prefs.notesFolder = tree.toString()
        notice = "New notes go to ${NoteStore(ctx).describe()}."
        render()
    }

    // --- UI kit: section label + rounded card of rows ---

    // --- Clean-up: a small text model tidies a Quick Note, on the phone ---

    private fun cleanupSummary(): String {
        val active = cleaner.specs().firstOrNull { downloads.isActive(it) }
        return when {
            active != null -> "Downloading ${active.name}…"
            else -> cleaner.current()?.let { "Tidy a note with ${it.name}" } ?: "Tidy a rambling note. Needs a model"
        }
    }

    /** Last speed test, kept while Settings is open. */
    private var speed: Cleanup.Run? = null
    private val speedListener: () -> Unit = {
        val r = Cleanup.current
        if (r != null && r.original == SPEED_SAMPLE) speed = r
        if (screen == Screen.CLEANUP) render()
    }

    private fun cleanup() {
        section(null) { c ->
            info(c, "After a Quick Note, or in the keyboard's top bar (the wand), tap Clean up. A small language model on this phone removes filler words and false starts, and rewrites the text in the style you pick (Tidy keeps your words). You see both versions side by side and pick one. Nothing leaves the phone, and nothing is saved until you tap Save.")
        }
        val style = CleanupStyle.of(prefs.cleanupStyle)
        section("Style", "How Clean-up rewrites your text. You can also switch style on the Clean-up screen. Every style keeps your own spelling.") { c ->
            choiceRow(c, "Clean-up style", CleanupStyle.values().map { "${it.label}: ${it.summary}" to it.id }, style.id) { id ->
                prefs.cleanupStyle = id
                if (id == CleanupStyle.CUSTOM.id && prefs.cleanupCustom.isBlank()) editCustomStyle()
            }
            val custom = prefs.cleanupCustom
            actionRow(c, "Custom instruction", custom.ifBlank { "Not written yet. Tell the model in plain words how you want your text." },
                if (custom.isBlank()) "Write" else "Edit") { editCustomStyle() }
        }
        val specs = cleaner.specs()
        val inUse = cleaner.current()?.id
        section("Models", "Tap a downloaded model to use it. They need about as much memory as their size while cleaning up.") { c ->
            specs.forEach { modelRow(c, it, it.id == inUse) { s -> cleaner.selectedId = s.id } }
        }
        val model = cleaner.current()
        section("Speed test", "Cleans up a short sample note and shows how fast this phone runs the model.") { c ->
            if (model == null) { info(c, "Download a model first."); return@section }
            val r = speed
            val running = r != null && (r.phase == Cleanup.Phase.LOADING || r.phase == Cleanup.Phase.WRITING)
            actionRow(c, "Test ${model.name}", if (running) r!!.status else null, if (running) "Stop" else "Test") {
                if (running) { Cleanup.stop(); speed = null; render(); return@actionRow }
                Cleanup.listeners.remove(speedListener); Cleanup.listeners.add(speedListener)
                speed = null
                Cleanup.start(ctx, model, SPEED_SAMPLE)
            }
            if (r != null && !running) {
                if (r.phase == Cleanup.Phase.FAILED) info(c, r.status, accent = true)
                else {
                    info(c, "${r.model}: first word after ${"%.1f".format(r.firstWordSec ?: 0.0)} s, then ${"%.1f".format(r.tokensPerSec ?: 0.0)} tokens a second. All done in ${"%.1f".format(r.totalSec ?: 0.0)} s.", accent = true)
                    info(c, "Before: $SPEED_SAMPLE")
                    info(c, "After: ${r.cleaned}")
                }
            }
        }
        storage()
    }

    /** Write or change the Custom Clean-up instruction. Saving it also makes Custom the style in use. */
    private fun editCustomStyle() {
        val box = EditText(ctx).apply {
            hint = "For example: ${CleanupStyle.EXAMPLE}"
            setText(prefs.cleanupCustom); setSelection(text.length)
            minLines = 3; setTextColor(pal.text); setHintTextColor(pal.muted)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        val tips = label("Write short orders, one idea each: what to keep, what to change, and how it should look. The model still removes filler words and keeps your facts.", 13f, pal.muted)
            .apply { setPadding(0, pal.dp(8), 0, 0) }
        val frame = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(pal.dp(20), pal.dp(8), pal.dp(20), 0); addView(box); addView(tips) }
        val d = AlertDialog.Builder(ctx).setTitle("Custom Clean-up").setView(frame)
            .setPositiveButton("Save") { _, _ ->
                val t = box.text.toString().trim()
                prefs.cleanupCustom = t
                prefs.cleanupStyle = if (t.isEmpty()) CleanupStyle.TIDY.id else CleanupStyle.CUSTOM.id
                render()
            }
            .setNeutralButton("Use example", null)
            .setNegativeButton("Cancel", null)
            .create()
        // Custom with nothing written means Tidy: do not leave "Custom" showing.
        d.setOnDismissListener {
            if (prefs.cleanupCustom.isBlank() && prefs.cleanupStyle == CleanupStyle.CUSTOM.id) prefs.cleanupStyle = CleanupStyle.TIDY.id
            render()
        }
        // "Use example" fills the box and keeps the dialog open, so the user can change it.
        d.setOnShowListener {
            d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { box.setText(CleanupStyle.EXAMPLE); box.setSelection(box.text.length) }
        }
        d.show()
    }

    private fun sectionLabel(t: String) = label(t, 14f, pal.accent, medium = true).apply { setPadding(pal.dp(16), pal.dp(24), pal.dp(16), pal.dp(8)) }

    private fun section(title: String?, note: String? = null, fill: (LinearLayout) -> Unit) {
        if (title != null) body.addView(sectionLabel(title)) else body.addView(View(ctx), LinearLayout.LayoutParams(1, pal.dp(12)))
        note?.let { body.addView(label(it, 14f, pal.muted).apply { setPadding(pal.dp(16), 0, pal.dp(16), pal.dp(10)) }) }
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = pal.rounded(pal.surface, 16)
            clipToOutline = true
        }
        fill(card)
        body.addView(card)
    }

    private fun rowFrame(card: LinearLayout, onClick: (() -> Unit)? = null): LinearLayout {
        if (card.childCount > 0) card.addView(View(ctx).apply {
            setBackgroundColor(pal.divider)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply { marginStart = pal.dp(16); marginEnd = pal.dp(16) }
        })
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            minimumHeight = pal.dp(56)
            setPadding(pal.dp(16), pal.dp(12), pal.dp(12), pal.dp(12))
            if (onClick != null) { background = pal.keyBg(pal.surface, 0); setOnClickListener { onClick() } }
            card.addView(this)
        }
    }

    private fun texts(title: String, summary: String?) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL; layoutParams = weighted()
        addView(label(title, 16f, pal.text))
        summary?.takeIf { it.isNotBlank() }?.let { addView(label(it, 14f, pal.muted).apply { setPadding(0, pal.dp(2), 0, 0) }) }
    }

    private fun navRow(card: LinearLayout, icon: Int, title: String, summary: String, go: () -> Unit) {
        val row = rowFrame(card, go)
        row.minimumHeight = pal.dp(64)
        row.addView(ImageView(ctx).apply {
            setImageResource(icon); imageTintList = ColorStateList.valueOf(pal.accent)
            layoutParams = LinearLayout.LayoutParams(pal.dp(24), pal.dp(24)).apply { marginEnd = pal.dp(20) }
        })
        row.addView(texts(title, summary))
        row.addView(ImageView(ctx).apply {
            setImageResource(R.drawable.ic_chevron_right); imageTintList = ColorStateList.valueOf(pal.muted)
            layoutParams = LinearLayout.LayoutParams(pal.dp(20), pal.dp(20))
        })
    }

    private fun switchRow(card: LinearLayout, title: String, summary: String?, value: Boolean, set: (Boolean) -> Unit) {
        lateinit var sw: Switch
        val row = rowFrame(card) { sw.isChecked = !sw.isChecked }
        row.addView(texts(title, summary))
        sw = Switch(ctx).apply {
            isChecked = value
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            thumbTintList = ColorStateList(states, intArrayOf(pal.accent, pal.muted))
            trackTintList = ColorStateList(states, intArrayOf(pal.accentSoft, pal.divider))
            setOnCheckedChangeListener { _, v -> set(v); row.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_CLICKED) }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = pal.dp(12) }
            // The row speaks for the switch (title, summary, on or off), so screen readers stop once per setting.
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        row.addView(sw)
        row.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = Switch::class.java.name
                info.isCheckable = true; info.isChecked = sw.isChecked
            }
            override fun onInitializeAccessibilityEvent(host: View, event: android.view.accessibility.AccessibilityEvent) {
                super.onInitializeAccessibilityEvent(host, event)
                event.className = Switch::class.java.name; event.isChecked = sw.isChecked
            }
        }
    }

    /** Shows the current value as the summary; tap opens a single-choice dialog. */
    private fun <T> choiceRow(card: LinearLayout, title: String, options: List<Pair<String, T>>, current: T, set: (T) -> Unit) {
        val idx = options.indexOfFirst { it.second == current }.coerceAtLeast(0)
        val row = rowFrame(card) {
            AlertDialog.Builder(ctx)
                .setTitle(title)
                .setSingleChoiceItems(options.map { it.first }.toTypedArray(), idx) { d, which -> set(options[which].second); d.dismiss(); render() }
                .setNegativeButton("Cancel", null)
                .show()
        }
        row.addView(texts(title, options[idx].first))
    }

    private fun actionRow(card: LinearLayout, title: String, summary: String?, action: String?, f: () -> Unit) {
        val row = rowFrame(card)
        row.addView(texts(title, summary))
        if (action != null) row.addView(pill(action, filled = false, f))
    }

    private fun info(card: LinearLayout, t: String, accent: Boolean = false) {
        val row = rowFrame(card)
        row.addView(label(t, 14f, if (accent) pal.accent else pal.muted).apply { layoutParams = weighted() })
    }

    private fun banner(t: String) = label(t, 14f, pal.text).apply {
        background = pal.rounded(pal.accentSoft, 12)
        setPadding(pal.dp(16), pal.dp(12), pal.dp(16), pal.dp(12))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = pal.dp(12) }
    }

    private fun pill(t: String, filled: Boolean, f: () -> Unit) = TextView(ctx).apply {
        text = t; textSize = 14f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER
        setTextColor(if (filled) pal.onAccent else pal.accent)
        // Looks 36 dp tall, but takes touches over 48 dp (the accessibility minimum).
        background = android.graphics.drawable.InsetDrawable(pal.keyBg(if (filled) pal.accent else pal.accentSoft, 20), 0, pal.dp(6), 0, pal.dp(6))
        setPadding(pal.dp(16), 0, pal.dp(16), 0)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, pal.dp(48)).apply { marginStart = pal.dp(12) }
        setOnClickListener { f() }
    }

    private fun iconButton(icon: Int, desc: String, tint: Int = pal.text, f: () -> Unit) = ImageView(ctx).apply {
        setImageResource(icon); imageTintList = ColorStateList.valueOf(tint)
        contentDescription = desc
        scaleType = ImageView.ScaleType.CENTER
        background = pal.keyBg(android.graphics.Color.TRANSPARENT, 24)
        layoutParams = LinearLayout.LayoutParams(pal.dp(48), pal.dp(48))
        setOnClickListener { f() }
    }

    private fun label(t: String, size: Float, color: Int, medium: Boolean = false) = TextView(ctx).apply {
        text = t; textSize = size; setTextColor(color)
        if (medium) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private fun weighted() = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)

    private fun mb(bytes: Long) = "${(bytes + 500_000) / 1_000_000} MB"

    companion object {
        private const val SENTENCE = "the quick brown fox jumps over the lazy dog"
        private const val ROUNDS = 4
        /** Rows drawn at once in Learned words; filter or sort to reach the rest. */
        private const val MAX_ROWS = 300
        /** How long Undo stays after deleting learned words. */
        private const val UNDO_MS = 10_000L
        /** Characters of the crash log drawn on screen (Share and Save always send all of it). */
        private const val MAX_LOG_SHOWN = 40_000
        /** Ask before downloading a model bigger than this. */
        private const val BIG = 1_200_000_000L
        /** A typical ramble for the Clean-up speed test (about 60 words). */
        const val SPEED_SAMPLE = "So um I was thinking that, uh, we should probably, like, move the team meeting to Thursday, no wait, Wednesday, because, you know, Ravi is out on Thursday and and we still need to, um, finalise the budget for the podcast. Oh and also I need to buy milk and, uh, call the plumber about the, the kitchen sink."
        const val PICK_IMPORT = 2; const val PICK_PACK = 4; const val PICK_BACKUP_SAVE = 5; const val PICK_BACKUP_OPEN = 6; const val PICK_NOTES_FOLDER = 7 }
}
