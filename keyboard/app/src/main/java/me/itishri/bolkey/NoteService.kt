package me.itishri.bolkey

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import java.io.File
import java.time.ZonedDateTime

/**
 * Records one Quick Note. A foreground service of type "microphone", so the mic keeps going with the
 * screen off. Android only lets an app start this while one of its screens is visible, so it is
 * always started by [NoteActivity], never straight from the widget or tile.
 *
 * Nothing is saved to the user's folder until they tap Save. Until then the text and audio are a
 * private draft (see [NoteSession.Draft]), kept after every pause, so a crash loses nothing.
 */
class NoteService : Service() {
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        Health.installCrashLog(this)
        super.onCreate()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { NoteSession.current?.finish(); return START_NOT_STICKY }
            ACTION_DONE -> { goAway(); return START_NOT_STICKY }
        }
        val note = notification("Recording a note", "Tap Stop when you are done.", stop = true)
        try {
            if (android.os.Build.VERSION.SDK_INT >= 30) startForeground(ID, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            else startForeground(ID, note)
        } catch (e: Exception) {
            // Android refused (Bolkey was not on screen, or no mic permission).
            NoteSession.failToStart("Android did not let Bolkey use the mic: ${EngineHub.describe(e)}")
            stopSelf(); return START_NOT_STICKY
        }
        wake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "bolkey:note").apply { acquire(3 * 60 * 60 * 1000L) }
        val keepAudio = intent?.getBooleanExtra(EXTRA_AUDIO, true) ?: true
        if (NoteSession.current?.active != true) NoteSession.begin(applicationContext, keepAudio)
        return START_NOT_STICKY
    }

    private fun goAway() {
        runCatching { wake?.takeIf { it.isHeld }?.release() }; wake = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        runCatching { wake?.takeIf { it.isHeld }?.release() }
        // Killed mid-note (rare with a foreground service): keep what was written down.
        NoteSession.current?.takeIf { it.active }?.finish()
        super.onDestroy()
    }

    private fun notification(title: String, text: String, stop: Boolean): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Quick Note", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while Bolkey records a note"
            })
        val open = PendingIntent.getActivity(this, 0, Intent(this, NoteActivity::class.java).putExtra(NoteActivity.EXTRA_SHOW, true).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(title).setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
        if (stop) {
            val s = PendingIntent.getService(this, 1, Intent(this, NoteService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
            b.addAction(Notification.Action.Builder(null, "Stop", s).build())
        }
        return b.build()
    }

    companion object {
        private const val ID = 42
        private const val CHANNEL = "quick_note"
        const val ACTION_STOP = "me.itishri.bolkey.note.STOP"
        const val ACTION_DONE = "me.itishri.bolkey.note.DONE"
        const val EXTRA_AUDIO = "audio"

        fun start(ctx: Context, keepAudio: Boolean) {
            ctx.startForegroundService(Intent(ctx, NoteService::class.java).putExtra(EXTRA_AUDIO, keepAudio))
        }

        /** Recording stopped while the sheet was closed: a plain notification says a note waits for Save or Discard. */
        fun ready(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) return
            val open = PendingIntent.getActivity(ctx, 2, Intent(ctx, NoteActivity::class.java).putExtra(NoteActivity.EXTRA_SHOW, true)
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            runCatching {
                nm.notify(READY_ID, Notification.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_mic)
                    .setContentTitle("Your note is ready").setContentText("Tap to save, share or discard it. Nothing is saved yet.")
                    .setContentIntent(open).setAutoCancel(true).build())
            }
        }

        fun clearReady(ctx: Context) { runCatching { ctx.getSystemService(NotificationManager::class.java).cancel(READY_ID) } }
        private const val READY_ID = 43

        /** Recording is over: drop the notification and end the service. */
        fun done(ctx: Context) {
            runCatching { ctx.startService(Intent(ctx, NoteService::class.java).setAction(ACTION_DONE)) }
        }
    }
}

/**
 * One Quick Note: mic, model, text and files. Lives in the process (not in the screen or service),
 * so the screen can close and reopen while it records, and edits after the end still reach the file.
 * All state changes happen on the main thread.
 */
/**
 * One Quick Note: mic, model and text. Lives in the process (not in the screen or service), so the
 * screen can close and reopen while it records.
 *
 * Nothing goes to the user's folder until they tap Save. While it records and until they choose, the
 * text and audio are kept only in Bolkey's private storage (a draft), so a crash or a closed sheet
 * loses nothing: the next Quick Note shows the unsaved note first, with Save and Discard.
 * All state changes happen on the main thread.
 */
class NoteSession private constructor(private val app: Context, private val draft: Draft) {
    /** LISTENING -> WRITING -> READY (choose) -> SAVING -> SAVED, or DISCARDED. */
    enum class Phase { LISTENING, WRITING, READY, SAVING, SAVED, DISCARDED, FAILED }

    var phase = Phase.LISTENING; private set
    var message: String = ""; private set
    /** The text so far (what the model wrote, after fillers and voice commands, and the user's edits). */
    var text: String = draft.text; private set
    /** The saved note's file name (with ".md"), once saved. */
    var savedAs: String? = null; private set
    val active get() = phase == Phase.LISTENING || phase == Phase.WRITING
    /** Written down but not saved or discarded yet: the user still has to choose. */
    val waiting get() = phase == Phase.READY || phase == Phase.SAVING
    /** Keep the audio with the note when it is saved. */
    var keepAudio = draft.audio; private set
    val stem get() = draft.stem

    private val main = Handler(Looper.getMainLooper())
    private val prefs = Prefs(app)
    private val hub = EngineHub(app)
    private val spec = hub.current()
    private val high = prefs.noteQuality == "high"
    private val parts = ArrayList<String?>()
    private var ended = false
    private var recorder: Recorder? = null
    private var saver: AudioSaver? = null
    private var audioDone = !draft.audio
    private var pinned = false
    /** One thread for all file work, so it happens in order. */
    private val io = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "bolkey-note-io").apply { isDaemon = true } }

    private fun start() {
        if (spec == null) return fail("No voice model yet. Open Bolkey and download one.")
        draft.model = spec.name
        EngineHub.pin(); pinned = true
        MyNames.warm(app, prefs)
        hub.preload(spec) { msg -> message = "Could not load ${spec.name}: $msg"; changed() }
        if (keepAudio) saver = runCatching { AudioSaver(draft.aac, if (high) 48_000 else SAMPLE_RATE, if (high) 160_000 else 32_000) }.getOrNull()
        if (keepAudio && saver == null) { keepAudio = false; draft.audio = false; audioDone = true; message = "Could not record audio. Text only this time." }
        io.execute { draft.store() }
        var lastLoud = System.currentTimeMillis()
        val cutting = java.util.concurrent.atomic.AtomicBoolean(false)
        lateinit var r: Recorder
        r = Recorder(if (high) 48_000 else SAMPLE_RATE, saver?.let { s -> { pcm, n -> s.write(pcm, n) } }) { lvl ->
            levelSink?.invoke(lvl)
            val now = System.currentTimeMillis()
            if (lvl > SPEECH_LEVEL) lastLoud = now
            if (r.lost) { main.post { if (recorder === r) { message = "The mic stopped (a call or another app?). Kept what was heard."; finish() } }; return@Recorder }
            val pending = r.pendingSeconds
            if (!cutting.get() && (r.full || pending >= PIECE_MAX_S || (pending >= PIECE_MIN_S && now - lastLoud >= PIECE_PAUSE_MS))) {
                cutting.set(true)
                main.post { if (recorder === r) addPiece(r.drain()); cutting.set(false) }
            }
        }
        if (!r.start()) { saver?.finish(); io.execute { draft.delete() }; return fail("The mic is busy or blocked.") }
        recorder = r
        changed()
    }

    /** Stop listening and write down the rest. */
    fun finish() {
        val r = recorder ?: return
        recorder = null
        addPiece(r.stop())
        ended = true
        phase = Phase.WRITING
        changed()
        val s = saver
        // Close the audio and repack it as .m4a, still in private storage.
        if (s != null) io.execute { s.finish(); draft.packAudio(); main.post { audioDone = true; maybeReady() } }
        maybeReady()
    }

    /** Leave the audio out of the note (it is thrown away). */
    fun dropAudio() {
        if (!keepAudio || !(active || phase == Phase.READY)) return
        keepAudio = false; draft.audio = false
        io.execute { draft.store() }
        changed()
    }

    /** The user changed the text in the box (kept in the draft until Save). */
    fun edit(newText: String) {
        if (newText == text || !waiting) return
        text = newText; draft.text = newText
        io.execute { draft.store() }
    }

    /** Save to the user's notes folder. The screen makes sure a folder is picked first. */
    fun save(finalText: String) {
        if (phase != Phase.READY) return
        text = finalText; draft.text = finalText
        phase = Phase.SAVING; message = "Saving…"; changed()
        val store = NoteStore(app)
        io.execute {
            val r = runCatching { draft.saveTo(store) }
            main.post {
                r.onSuccess { name ->
                    savedAs = name; phase = Phase.SAVED
                    message = "Saved to ${store.describe()}"
                }.onFailure { e ->
                    phase = Phase.READY
                    message = "Could not save: ${EngineHub.describe(e)}. Try again, or pick another folder."
                }
                changed()
            }
        }
    }

    /** Throw the note and its audio away. */
    fun discard() {
        if (!waiting && !active) return
        recorder?.cancel(); recorder = null; saver?.finish()
        phase = Phase.DISCARDED; message = "Discarded."
        io.execute { draft.delete() }
        release(); changed()
    }

    private fun addPiece(audio: FloatArray) {
        if (audio.size < SAMPLE_RATE / 4 || spec == null) return
        val i = parts.size
        parts.add(null)
        draft.seconds += audio.size / SAMPLE_RATE.toFloat()
        hub.transcribe(spec, audio) { res ->
            val heard = res.getOrElse { e -> message = "Error: ${EngineHub.describe(e)}"; "" }
            parts[i] = clean(heard, i)
            text = NoteFormat.join(parts.filterNotNull()); draft.text = text
            io.execute { draft.store() }
            changed()
            maybeReady()
        }
    }

    /** Same clean-up as the keyboard: fillers out, spoken commands applied. "Scratch that" drops the piece before. */
    private fun clean(heard: String, i: Int): String {
        val t = if (prefs.dropUm) Fillers.clean(heard, all = false) else heard
        if (t.isBlank()) return ""
        val cmd = VoiceCommands.apply(t, NoteFormat.join(parts.take(i).filterNotNull()), prefs.commandGroups)
        if (cmd.undoLast) (i - 1 downTo 0).firstOrNull { !parts[it].isNullOrEmpty() }?.let { parts[it] = "" }
        val named = MyNames.apply(app, prefs, cmd.text)
        return if (spec?.addEnds == true) SentenceEnds.apply(named) else named
    }

    /** All text written down and the audio closed: let the user choose. */
    private fun maybeReady() {
        if (!ended || parts.any { it == null } || !audioDone || phase != Phase.WRITING) return
        if (text.isBlank() && !keepAudio) {
            phase = Phase.DISCARDED
            if (message.isEmpty()) message = "Didn't catch anything."
            io.execute { draft.delete() }
        } else {
            phase = Phase.READY
            if (listeners.isEmpty()) NoteService.ready(app)   // stopped from the notification: say a note waits
        }
        release(); changed()
    }

    /** Recording is over: free the model (unless the keyboard uses it) and end the service. */
    private fun release() {
        if (pinned) { EngineHub.unpin(); pinned = false; if (!imeAlive) hub.unload() }
        NoteService.done(app)
    }

    private fun fail(msg: String) {
        message = msg; phase = Phase.FAILED
        recorder?.cancel(); recorder = null
        release(); changed()
    }

    private fun changed() = listeners.forEach { it() }

    /**
     * The private draft of one note, in Bolkey's own storage (filesDir/notes-tmp):
     * <stem>.txt (text), <stem>.meta (time, model, seconds, keep audio), <stem>.aac or .m4a (audio).
     */
    class Draft(val dir: File, val stem: String, val at: ZonedDateTime, var audio: Boolean) {
        var text = ""
        var model: String? = null
        var seconds = 0f
        val aac get() = File(dir, "$stem.aac")
        val m4a get() = File(dir, "$stem.m4a")
        private val txt get() = File(dir, "$stem.txt")
        private val meta get() = File(dir, "$stem.meta")

        fun store() = runCatching {
            dir.mkdirs()
            txt.writeText(text)
            meta.writeText(listOf(at.toString(), model.orEmpty(), seconds.toString(), audio.toString()).joinToString("\n"))
        }

        /** .aac (crash-safe while recording) to .m4a (plays in Obsidian everywhere). Keeps the .aac if that fails. */
        fun packAudio() { if (aac.exists() && AudioSaver.toM4a(aac, m4a)) aac.delete() else m4a.delete() }

        /** Write the note (and audio) into [store]. Returns the note's file name. Deletes the draft after. */
        fun saveTo(store: NoteStore): String {
            check(store.picked) { "No notes folder" }
            val base = store.unique(NoteFormat.baseName(at, text))
            val n = store.Note(base)
            if (audio && aac.exists() && !m4a.exists()) packAudio()
            val src = if (m4a.exists()) m4a else aac
            val audioName = if (audio && src.exists() && src.length() > 0) "$base.${src.extension}" else null
            if (audioName != null) check(n.saveAudio(src, audioName, if (src == m4a) "audio/mp4" else "audio/aac")) { "the audio could not be written" }
            check(n.write(NoteFormat.markdown(at, text, model?.ifEmpty { null }, seconds.toInt(), audioName))) { "the note could not be written" }
            delete()
            return "$base.md"
        }

        fun delete() { for (f in listOf(txt, meta, aac, m4a)) f.delete() }

        companion object {
            /** The newest draft left in [dir] (a note that was never saved or discarded), if any. */
            fun newest(dir: File, except: String?): Draft? {
                val m = dir.listFiles { f -> f.name.endsWith(".meta") && f.nameWithoutExtension != except }
                    ?.maxByOrNull { it.lastModified() } ?: return null
                return runCatching {
                    val l = m.readText().split("\n")
                    Draft(dir, m.nameWithoutExtension, ZonedDateTime.parse(l[0]), l.getOrNull(3) == "true").apply {
                        model = l.getOrNull(1); seconds = l.getOrNull(2)?.toFloatOrNull() ?: 0f
                        text = runCatching { File(dir, "$stem.txt").readText() }.getOrDefault("")
                        if (aac.exists() && !m4a.exists()) packAudio()   // closed by a crash: the frames on disk still play
                        audio = audio && (aac.exists() || m4a.exists())
                    }
                }.getOrNull()
            }
        }
    }

    companion object {
        private const val SPEECH_LEVEL = 0.12f
        // Shorter pieces than the keyboard: each piece is kept in the draft at once.
        private const val PIECE_MIN_S = 8f
        private const val PIECE_MAX_S = 30f
        private const val PIECE_PAUSE_MS = 600L

        // Holds the application context only, never a screen, so this does not leak.
        @android.annotation.SuppressLint("StaticFieldLeak")
        @Volatile var current: NoteSession? = null; private set
        /** Set by the keyboard while it runs, so a note does not free the model the keyboard is using. */
        @Volatile var imeAlive = false
        /** Screens that want to hear about changes (main thread). */
        val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
        /** Gets the mic loudness about 10 times a second, from the mic thread (for the breathing rings). */
        @Volatile var levelSink: ((Float) -> Unit)? = null
        /** Why the last note could not start (shown by the sheet), or null. */
        @Volatile var startError: String? = null

        private fun dir(ctx: Context) = File(ctx.filesDir, "notes-tmp")

        fun begin(app: Context, keepAudio: Boolean) {
            Handler(Looper.getMainLooper()).post {
                if (current?.active == true || current?.waiting == true) return@post
                val s = NoteSession(app, Draft(dir(app), "note-${System.currentTimeMillis()}", ZonedDateTime.now(), keepAudio))
                current = s
                s.start()
            }
        }

        /**
         * A note that was written down but never saved or discarded (the sheet was closed, or Android
         * ended Bolkey). Becomes [current] so the sheet can offer Save and Discard. Main thread only.
         */
        fun unsaved(app: Context): NoteSession? {
            current?.let { if (it.active || it.waiting) return it }
            val d = Draft.newest(dir(app), current?.stem) ?: return null
            if (d.text.isBlank() && !d.audio) { d.delete(); return null }
            return NoteSession(app, d).apply {
                phase = Phase.READY; ended = true
                message = "You didn't save this note yet."
                current = this
            }
        }

        fun failToStart(msg: String) {
            Handler(Looper.getMainLooper()).post {
                startError = msg
                current?.takeIf { it.active }?.fail(msg)
                listeners.forEach { it() }
            }
        }
    }
}
