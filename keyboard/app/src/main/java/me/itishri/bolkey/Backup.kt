package me.itishri.bolkey

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Settings > Backup: what Bolkey learned on this phone and every setting, in one readable JSON file
 * the user saves where they want (system file picker, no permission needed).
 *
 * Not in the file: voice models and language packs (big; download them again), clipboard history
 * that is not pinned, the models folder path and setup state (they only mean something on this phone).
 * Android's own cloud backup stays off on purpose: this file is the only copy, and the user holds it.
 */
object Backup {
    /** Bump when the file layout changes in a way older code cannot read. */
    const val FORMAT = 1
    const val MIME = "application/json"

    /** Keys in prefs "bolkey" that never go in [Data.settings]. The first four have their own place in the file. */
    private val OWN = setOf("pinnedClips", "shortcuts", "tapMap", "fixKept", "fixUndone")
    private val PHONE_ONLY = setOf("clips", "clipTimes", "clipStamp", "modelFolder", "onboarded", "incognito")
    private fun isSetting(k: String) = k !in OWN && k !in PHONE_ONLY

    data class Data(
        val words: Map<String, Int> = emptyMap(),
        val fixes: Map<String, String> = emptyMap(),
        val snippets: Map<String, String> = emptyMap(),
        val pinned: List<String> = emptyList(),
        val tapMap: String = "",
        val fixKept: Float = 0f,
        val fixUndone: Float = 0f,
        /** Boolean, Int, Long, Float, String or Set<String>, as SharedPreferences holds them. */
        val settings: Map<String, Any> = emptyMap(),
        /** How often dictionary words were typed: only orders suggestions. Not learned words. */
        val used: Map<String, Int> = emptyMap(),
    ) {
        /** One line for the user: what this holds. */
        fun summary(): String = listOfNotNull(
            count(words.size, "learned word"),
            count(fixes.size, "typing fix", "typing fixes").takeIf { fixes.isNotEmpty() },
            count(snippets.size, "snippet"),
            count(pinned.size, "pinned clip"),
            "tap calibration".takeIf { tapMap.isNotEmpty() },
            count(settings.size, "setting"),
        ).joinToString(", ")
    }

    private fun count(n: Int, one: String, many: String = one + "s") = "%,d %s".format(n, if (n == 1) one else many)

    // --- JSON (pure, unit tested) ---

    fun toJson(d: Data, appVersion: String, saved: String): String = JSONObject().apply {
        put("app", "bolkey"); put("format", FORMAT); put("appVersion", appVersion); put("saved", saved)
        put("learnedWords", JSONObject().apply { d.words.toSortedMap().forEach { (k, v) -> put(k, v) } })
        put("wordUse", JSONObject().apply { d.used.toSortedMap().forEach { (k, v) -> put(k, v) } })
        put("typingFixes", JSONObject().apply { d.fixes.toSortedMap().forEach { (k, v) -> put(k, v) } })
        put("snippets", JSONObject().apply { d.snippets.forEach { (k, v) -> put(k, v) } })
        put("pinnedClips", JSONArray(d.pinned))
        put("tapCalibration", d.tapMap)
        put("autocorrectTuning", JSONObject().apply { put("kept", num(d.fixKept)); put("undone", num(d.fixUndone)) })
        put("settings", JSONObject().apply {
            d.settings.toSortedMap().forEach { (k, v) ->
                val typed = when (v) {
                    is Boolean -> JSONObject().put("bool", v)
                    is Int -> JSONObject().put("int", v)
                    is Long -> JSONObject().put("long", v)
                    is Float -> JSONObject().put("float", num(v))
                    is String -> JSONObject().put("string", v)
                    is Set<*> -> JSONObject().put("strings", JSONArray(v.map { it.toString() }.sorted()))
                    else -> null
                }
                if (typed != null) put(k, typed)
            }
        })
    }.toString(2)

    /** 1.15f as 1.15 in the file, not 1.149999976158142. */
    private fun num(f: Float) = f.toString().toDouble()

    /** Read a backup file. Throws IllegalArgumentException with a message for the user when it is not one. */
    fun fromJson(text: String): Data {
        val o = runCatching { JSONObject(text) }.getOrNull()
        require(o != null && o.optString("app") == "bolkey") { "This is not a Bolkey backup file." }
        require(o.optInt("format", 0) in 1..FORMAT) { "This backup was made by a newer Bolkey. Update Bolkey, then try again." }
        fun obj(name: String) = o.optJSONObject(name) ?: JSONObject()
        val words = obj("learnedWords").let { w -> w.keys().asSequence().associateWith { w.optInt(it) }.filter { it.key.isNotBlank() && it.value > 0 } }
        val used = obj("wordUse").let { w -> w.keys().asSequence().associateWith { w.optInt(it) }.filter { it.key.isNotBlank() && it.value > 0 } }
        val fixes = obj("typingFixes").let { f -> f.keys().asSequence().associateWith { f.optString(it) }.filter { it.key.isNotBlank() && it.value.isNotBlank() } }
        val snippets = obj("snippets").let { s -> s.keys().asSequence().associateWith { s.optString(it) }.filter { it.value.isNotEmpty() } }
        val pinned = o.optJSONArray("pinnedClips")?.let { a -> (0 until a.length()).map(a::optString).filter { it.isNotEmpty() } } ?: emptyList()
        val tune = obj("autocorrectTuning")
        val s = obj("settings")
        val settings = s.keys().asSequence().filter(::isSetting).mapNotNull { k ->
            val t = s.optJSONObject(k) ?: return@mapNotNull null
            val v: Any? = when {
                t.has("bool") -> t.optBoolean("bool")
                t.has("int") -> t.optInt("int")
                t.has("long") -> t.optLong("long")
                t.has("float") -> t.optDouble("float").toFloat()
                t.has("string") -> t.optString("string")
                t.has("strings") -> t.optJSONArray("strings")?.let { a -> (0 until a.length()).map(a::optString).toSet() }
                else -> null
            }
            v?.let { k to it }
        }.toMap()
        return Data(words, fixes, snippets, pinned, o.optString("tapCalibration", ""),
            tune.optDouble("kept", 0.0).toFloat(), tune.optDouble("undone", 0.0).toFloat(), settings, used)
    }

    /**
     * What the phone should hold after an import. [replace]: exactly the backup.
     * Otherwise add the backup to what is here; where both have something, this phone's own wins
     * (learned words keep the higher count, so importing the same file twice changes nothing).
     */
    fun combine(phone: Data, file: Data, replace: Boolean): Data = if (replace) file else Data(
        words = file.words + phone.words.mapValues { (k, v) -> maxOf(v, file.words[k] ?: 0) },
        fixes = file.fixes + phone.fixes,
        snippets = (file.snippets.filterKeys { k -> phone.snippets.values.none { it == file.snippets[k] } }) + phone.snippets,
        pinned = phone.pinned + file.pinned.filter { it !in phone.pinned },
        tapMap = phone.tapMap.ifEmpty { file.tapMap },
        fixKept = if (phone.fixKept == 0f && phone.fixUndone == 0f) file.fixKept else phone.fixKept,
        fixUndone = if (phone.fixKept == 0f && phone.fixUndone == 0f) file.fixUndone else phone.fixUndone,
        settings = file.settings + phone.settings + names(phone, file),
        used = file.used + phone.used.mapValues { (k, v) -> maxOf(v, file.used[k] ?: 0) },
    )

    /** Words used in dictation live in the settings but are a list the user built, so both lists are kept. */
    private fun names(phone: Data, file: Data): Map<String, Any> {
        val a = phone.settings[MyNames.KEY] as? String; val b = file.settings[MyNames.KEY] as? String
        return if (a == null || b == null) emptyMap() else mapOf(MyNames.KEY to MyNames.toJson(MyNames.fromJson(b) + MyNames.fromJson(a)))
    }

    // --- Phone side ---

    private fun learnedFile(ctx: Context) = File(ctx.filesDir, "learned_words.txt")
    private fun fixesFile(ctx: Context) = File(ctx.filesDir, "my_fixes.txt")
    private fun usedFile(ctx: Context) = File(ctx.filesDir, Suggest.USED_FILE)

    private fun readTsv(f: File): Map<String, String> = runCatching {
        f.readLines().mapNotNull { l -> l.split('\t').takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
    }.getOrDefault(emptyMap())

    /** Everything this phone holds that goes in a backup. */
    fun read(ctx: Context): Data {
        val prefs = Prefs(ctx)
        val all = ctx.getSharedPreferences("bolkey", Context.MODE_PRIVATE).all
        return Data(
            words = readTsv(learnedFile(ctx)).mapValues { it.value.toIntOrNull() ?: 0 }.filterValues { it > 0 },
            fixes = readTsv(fixesFile(ctx)),
            snippets = prefs.shortcuts,
            pinned = prefs.pinnedClips,
            tapMap = prefs.tapMap,
            fixKept = prefs.fixKept,
            fixUndone = prefs.fixUndone,
            settings = all.filterKeys(::isSetting).filterValues { it != null }.mapValues { it.value!! },
            used = readTsv(usedFile(ctx)).mapValues { it.value.toIntOrNull() ?: 0 }.filterValues { it > 0 },
        )
    }

    /** Make the phone hold [d]. Clipboard history, the models folder and setup state are left alone. */
    fun write(ctx: Context, d: Data) {
        learnedFile(ctx).writeText(d.words.entries.joinToString("") { "${it.key}\t${it.value}\n" })
        usedFile(ctx).writeText(d.used.entries.joinToString("") { "${it.key}\t${it.value}\n" })
        fixesFile(ctx).writeText(d.fixes.entries.joinToString("") { "${it.key}\t${it.value}\n" })
        val sp = ctx.getSharedPreferences("bolkey", Context.MODE_PRIVATE)
        val e = sp.edit()
        sp.all.keys.filter { isSetting(it) && it !in d.settings }.forEach { e.remove(it) }
        d.settings.forEach { (k, v) ->
            @Suppress("UNCHECKED_CAST")
            when (v) {
                is Boolean -> e.putBoolean(k, v); is Int -> e.putInt(k, v); is Long -> e.putLong(k, v)
                is Float -> e.putFloat(k, v); is String -> e.putString(k, v); is Set<*> -> e.putStringSet(k, v as Set<String>)
            }
        }
        e.putString("shortcuts", JSONObject(d.snippets).toString())
        e.putString("pinnedClips", JSONArray(d.pinned).toString())
        e.putString("tapMap", d.tapMap)
        e.putFloat("fixKept", d.fixKept); e.putFloat("fixUndone", d.fixUndone)
        e.commit()
    }

    /** Write a backup to [uri] (from the file picker). Returns what was saved, or throws. */
    fun export(ctx: Context, uri: Uri): String {
        val d = read(ctx)
        val version = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
        val saved = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", java.util.Locale.US).format(java.util.Date())
        val out = ctx.contentResolver.openOutputStream(uri, "wt") ?: error("Could not open the file.")
        out.use { it.write(toJson(d, version, saved).toByteArray()) }
        return d.summary()
    }

    /** Read a backup from [uri]. Files over 20 MB are refused (a real one is far smaller). */
    fun open(ctx: Context, uri: Uri): Data {
        val text = ctx.contentResolver.openInputStream(uri)?.use { s ->
            val b = s.readBytes(); require(b.size < 20_000_000) { "This file is too big to be a Bolkey backup." }; String(b)
        } ?: throw IllegalArgumentException("Could not open the file.")
        return fromJson(text)
    }

    fun fileName(): String = "bolkey-backup-" + java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()) + ".json"
}
