package me.itishri.bolkey

import android.content.Context

/** All user settings in one place. Stored in SharedPreferences "bolkey". */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("bolkey", Context.MODE_PRIVATE)

    var engine: String?
        get() = sp.getString("engine", null)
        set(v) = sp.edit().putString("engine", v).apply()

    /** system | light | dark */
    var theme: String
        get() = sp.getString("theme", "system")!!
        set(v) = sp.edit().putString("theme", v).apply()

    /** Colour theme, an id from [Theme.ALL]. Light or dark is [theme]. */
    var colors: String
        get() = sp.getString("colors", "calm")!!
        set(v) = sp.edit().putString("colors", v).apply()

    /** Keyboard height factor: 0.85 small, 1.0 normal, 1.15 tall. */
    var height: Float
        get() = sp.getFloat("height", 1f)
        set(v) = sp.edit().putFloat("height", v).apply()

    /** Extra space (dp) between the bottom keys and the system navigation bar, so a low tap
     *  on Enter or Space does not press Back or Home. */
    var bottomGap: Int
        get() = sp.getInt("bottomGap", 0)
        set(v) = sp.edit().putInt("bottomGap", v).apply()

    /** Key vibration: 0 off, 1 light, 2 medium, 3 strong. */
    var vibration: Int
        get() = sp.getInt("vibration", 1)
        set(v) = sp.edit().putInt("vibration", v).apply()
    val vibrate get() = vibration > 0

    /** Key sound volume, 0 = off. */
    var soundVolume: Float
        get() = sp.getFloat("soundVolume", 0f)
        set(v) = sp.edit().putFloat("soundVolume", v).apply()

    /** How long to hold a key before its long-press action (ms). */
    var longPressMs: Int
        get() = sp.getInt("longPressMs", 350)
        set(v) = sp.edit().putInt("longPressMs", v).apply()

    /** Magnifier bubble above the pressed key. */
    var suggestions: Boolean
        get() = sp.getBoolean("suggestions", true)
        set(v) = sp.edit().putBoolean("suggestions", v).apply()
    var keyPreview: Boolean
        get() = sp.getBoolean("keyPreview", true)
        set(v) = sp.edit().putBoolean("keyPreview", v).apply()

    var numberRow: Boolean
        get() = sp.getBoolean("numberRow", false)
        set(v) = sp.edit().putBoolean("numberRow", v).apply()

    /** Where the symbols sit: a [KeyLayout] id. "bolkey" until the user picks the keyboard they know. */
    var keyLayout: String
        get() = sp.getString("keyLayout", null) ?: "bolkey"
        set(v) = sp.edit().putString("keyLayout", v).apply()

    /** Two spaces in a row type ". " */
    var autoCorrect: Boolean
        get() = sp.getBoolean("autoCorrect", true)
        set(v) = sp.edit().putBoolean("autoCorrect", v).apply()

    /** English spelling: "us", "uk" (British) or "in" (Indian, British spelling plus crore, prepone). Default from the phone's region. */
    var spelling: String
        get() = sp.getString("spelling", null) ?: defaultSpelling()
        set(v) = sp.edit().putString("spelling", v).apply()

    private fun defaultSpelling() = when (java.util.Locale.getDefault().country) {
        "IN" -> "in"
        "US", "PH", "PR" -> "us"
        "" -> "us"
        else -> "uk"
    }

    /** Autocorrect's own tally (fading counts) of fixes kept and fixes undone. */
    var fixKept: Float
        get() = sp.getFloat("fixKept", 0f)
        set(v) = sp.edit().putFloat("fixKept", v).apply()
    var fixUndone: Float
        get() = sp.getFloat("fixUndone", 0f)
        set(v) = sp.edit().putFloat("fixUndone", v).apply()

    var doubleSpace: Boolean
        get() = sp.getBoolean("doubleSpace", true)
        set(v) = sp.edit().putBoolean("doubleSpace", v).apply()

    /** Remember the last model used in each app. */
    var perAppModel: Boolean
        get() = sp.getBoolean("perAppModel", true)
        set(v) = sp.edit().putBoolean("perAppModel", v).apply()

    fun appModel(pkg: String): String? = sp.getString("app:$pkg", null)
    fun setAppModel(pkg: String, id: String) = sp.edit().putString("app:$pkg", id).apply()

    /** Free the model's memory after this many minutes with the keyboard closed. 0 = never. */
    var unloadAfterMin: Int
        get() = sp.getInt("unloadAfterMin", 0)
        set(v) = sp.edit().putInt("unloadAfterMin", v).apply()

    var clipboardHistory: Boolean
        get() = sp.getBoolean("clipboardHistory", true)
        set(v) = sp.edit().putBoolean("clipboardHistory", v).apply()

    /** Recent copied texts, newest first. Kept only on this phone. */
    /** Clipboard items the user pinned: kept until unpinned, shown first. */
    var pinnedClips: List<String>
        get() = runCatching {
            val a = org.json.JSONArray(sp.getString("pinnedClips", "[]"))
            (0 until a.length()).map(a::getString)
        }.getOrDefault(emptyList())
        set(v) = sp.edit().putString("pinnedClips", org.json.JSONArray(v).toString()).apply()

    /** Text shortcuts: what you type (e.g. "@@") to what it becomes (e.g. your email). */
    var shortcuts: Map<String, String>
        get() = runCatching {
            val o = org.json.JSONObject(sp.getString("shortcuts", "{}"))
            o.keys().asSequence().associateWith { o.getString(it) }.toSortedMap()
        }.getOrDefault(emptyMap())
        set(v) = sp.edit().putString("shortcuts", org.json.JSONObject(v).toString()).apply()

    /** The user's own names, each with the phrases it is often heard as (see [MyNames]). */
    var myNames: Map<String, List<String>>
        get() = MyNames.fromJson(sp.getString(MyNames.KEY, null))
        set(v) = sp.edit().putString(MyNames.KEY, MyNames.toJson(v)).apply()

    /** Where the thumb lands on each letter key (see TapMap). Empty until calibrated. */
    var tapMap: String
        get() = sp.getString("tapMap", "") ?: ""
        set(v) = sp.edit().putString("tapMap", v).apply()

    /** Keep learning tap positions from normal typing. Off unless the user turns it on. */
    var learnTaps: Boolean
        get() = sp.getBoolean("learnTaps", false)
        set(v) = sp.edit().putBoolean("learnTaps", v).apply()

    /** Drop "um" and "uh" from dictation. */
    var dropUm: Boolean
        get() = sp.getBoolean("dropUm", true)
        set(v) = sp.edit().putBoolean("dropUm", v).apply()

    /** Spoken commands in dictation (see VoiceCommands): master switch and the three groups. */
    var voiceCommands: Boolean
        get() = sp.getBoolean("voiceCommands", true)
        set(v) = sp.edit().putBoolean("voiceCommands", v).apply()
    var vcPunctuation: Boolean
        get() = sp.getBoolean("vcPunctuation", true)
        set(v) = sp.edit().putBoolean("vcPunctuation", v).apply()
    var vcFormatting: Boolean
        get() = sp.getBoolean("vcFormatting", true)
        set(v) = sp.edit().putBoolean("vcFormatting", v).apply()
    var vcEditing: Boolean
        get() = sp.getBoolean("vcEditing", true)
        set(v) = sp.edit().putBoolean("vcEditing", v).apply()
    val commandGroups get() = if (!voiceCommands) VoiceCommands.Groups(false, false, false)
        else VoiceCommands.Groups(vcPunctuation, vcFormatting, vcEditing)

    /** Typing language: "en" or an installed pack id (see LangPacks). */
    var language: String
        get() = sp.getString("language", "en") ?: "en"
        set(v) = sp.edit().putString("language", v).apply()

    /** One-handed keyboard: 0 off, 1 left, 2 right. */
    var oneHand: Int
        get() = sp.getInt("oneHand", 0)
        set(v) = sp.edit().putInt("oneHand", v).apply()

    /** When each recent clip was copied or last pasted (see ClipRules). */
    var clipTimes: Map<String, Long>
        get() = runCatching {
            val o = org.json.JSONObject(sp.getString("clipTimes", "{}")!!)
            o.keys().asSequence().associateWith { o.getLong(it) }
        }.getOrDefault(emptyMap())
        set(v) = sp.edit().putString("clipTimes", org.json.JSONObject(v).toString()).apply()

    /** Clear a copied text this many minutes after it was copied or pasted. 0 = never. */
    var clipKeepMin: Int
        get() = sp.getInt("clipKeepMin", 20)
        set(v) = sp.edit().putInt("clipKeepMin", v).apply()

    /** Android's time stamp of the last copy taken into the history, so a deleted one does not come back. */
    var clipStamp: Long
        get() = sp.getLong("clipStamp", 0)
        set(v) = sp.edit().putLong("clipStamp", v).apply()

    var clips: List<String>
        get() = runCatching {
            val a = org.json.JSONArray(sp.getString("clips", "[]"))
            (0 until a.length()).map(a::getString)
        }.getOrDefault(emptyList())
        set(v) = sp.edit().putString("clips", org.json.JSONArray(v).toString()).apply()

    /** Seconds of silence after speech that end a recording. 0 = off (tap to stop). */
    var autoStop: Int
        get() = sp.getInt("autoStop", 0)
        set(v) = sp.edit().putInt("autoStop", v).apply()

    /** Open the keyboard on keys instead of the mic. */
    /** "last" (whatever was used last), "mic" or "keys". */
    var openWith: String
        get() = sp.getString("openWith", null) ?: if (sp.getBoolean("startWithKeys", false)) "keys" else "last"
        set(v) = sp.edit().putString("openWith", v).apply()
    var lastMode: String
        get() = sp.getString("lastMode", "mic") ?: "mic"
        set(v) { if (v != lastMode) sp.edit().putString("lastMode", v).apply() }
    var startWithKeys: Boolean
        get() = sp.getBoolean("startWithKeys", false)
        set(v) = sp.edit().putBoolean("startWithKeys", v).apply()

    /** Small first letter mid-sentence, capital after a full stop. */
    var fitDictation: Boolean
        get() = sp.getBoolean("fitDictation", true)
        set(v) = sp.edit().putBoolean("fitDictation", v).apply()

    /** Shift turns on by itself at the start of a sentence when typing. */
    var autoCap: Boolean
        get() = sp.getBoolean("autoCap", true)
        set(v) = sp.edit().putBoolean("autoCap", v).apply()

    var wifiOnly: Boolean
        get() = sp.getBoolean("wifiOnly", true)
        set(v) = sp.edit().putBoolean("wifiOnly", v).apply()

    /** Chosen Clean-up model (catalog "llms" id), or null for the first downloaded one. */
    var cleanupModel: String?
        get() = sp.getString("cleanupModel", null)
        set(v) = sp.edit().putString("cleanupModel", v).apply()

    /** Clean-up style ([CleanupStyle] id). Tidy by default. */
    var cleanupStyle: String
        get() = sp.getString("cleanupStyle", null) ?: "tidy"
        set(v) = sp.edit().putString("cleanupStyle", v).apply()

    /** The user's own Clean-up instruction, used by the Custom style. */
    var cleanupCustom: String
        get() = sp.getString("cleanupCustom", null) ?: ""
        set(v) = sp.edit().putString("cleanupCustom", v).apply()

    /** Clean-up was used from the keyboard at least once: from then on, long dictations warm the model up. */
    var keyCleanupUsed: Boolean
        get() = sp.getBoolean("keyCleanupUsed", false)
        set(v) = sp.edit().putBoolean("keyCleanupUsed", v).apply()

    /**
     * Until 0.7.14: the real path of a user folder the models were used from in place (All files
     * access). Kept only so Settings can offer to copy those models in. Null when not used.
     */
    var modelFolder: String?
        get() = sp.getString("modelFolder", null)
        set(v) = sp.edit().putString("modelFolder", v).apply()

    /** Recently used emoji, newest first. */
    var recentEmoji: List<String>
        get() = sp.getString("recentEmoji", "")!!.split(' ').filter { it.isNotEmpty() }
        set(v) = sp.edit().putString("recentEmoji", v.joinToString(" ")).apply()

    /** How often each emoji was used ("emoji=count" pairs), for the most-used emoji in the suggestion strip. */
    var emojiCounts: Map<String, Int>
        get() = sp.getString("emojiCounts", "")!!.split(' ').mapNotNull { p ->
            val i = p.lastIndexOf('='); if (i <= 0) null else p.substring(0, i) to (p.substring(i + 1).toIntOrNull() ?: return@mapNotNull null)
        }.toMap()
        set(v) = sp.edit().putString("emojiCounts", v.entries.joinToString(" ") { "${it.key}=${it.value}" }).apply()

    /** Emoji next to word suggestions: one that matches the word, else the one used most. */
    var emojiSuggest: Boolean
        get() = sp.getBoolean("emojiSuggest", true)
        set(v) = sp.edit().putBoolean("emojiSuggest", v).apply()

    /**
     * Incognito, turned on by the user: nothing typed or used is learned or kept (words, typo fixes,
     * autocorrect tuning, tap positions, clipboard history, emoji use, dictation drafts).
     */
    var incognito: Boolean
        get() = sp.getBoolean("incognito", false)
        set(v) = sp.edit().putBoolean("incognito", v).apply()

    /** Quick Note: the folder notes are saved in (a tree URI from Android's folder picker), or null. */
    var notesFolder: String?
        get() = sp.getString("notesFolder", null)
        set(v) = sp.edit().putString("notesFolder", v).apply()

    /** Quick Note: keep the audio next to the note. On unless the user turns it off. */
    var noteAudio: Boolean
        get() = sp.getBoolean("noteAudio", true)
        set(v) = sp.edit().putBoolean("noteAudio", v).apply()

    /** Quick Note audio quality: "standard" (16 kHz, 32 kbps) or "high" (48 kHz, 160 kbps). */
    var noteQuality: String
        get() = sp.getString("noteQuality", "standard") ?: "standard"
        set(v) = sp.edit().putString("noteQuality", v).apply()

    /** Changes when a setting that needs a new keyboard view changes. */
    val lookKey get() = "$theme|$colors|$height|$numberRow|$oneHand|$bottomGap|$keyLayout"
}
