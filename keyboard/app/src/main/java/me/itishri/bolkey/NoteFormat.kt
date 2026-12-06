package me.itishri.bolkey

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * How a Quick Note looks on disk: an Obsidian-friendly Markdown file.
 *
 * Name: "2026-12-03 2014 Call Ravi about the.md" (date, time, first five words).
 * Body: YAML front matter, the text, and an embedded player when the audio is kept.
 */
object NoteFormat {
    private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HHmm")
    /** Not allowed in file names on Android/Windows, or they break Obsidian links. */
    private val bad = Regex("""[\\/:*?"<>|#^\[\]{}\u0000-\u001F]""")

    /** File name without extension. Uses the first [words] words of the text, or "Voice note". */
    fun baseName(at: ZonedDateTime, text: String, words: Int = 5): String {
        val head = text.replace(bad, " ").split(Regex("\\s+")).filter { w -> w.any { it.isLetterOrDigit() } }
            .take(words).joinToString(" ") { it.trim('.', ',', ';', '!', '-', '\'') }.trim()
        return "${stamp.format(at)} ${head.ifEmpty { "Voice note" }}".take(100).trim()
    }

    /** The whole note file. [audio] is the audio file name (e.g. "x.m4a") when the audio is kept. */
    fun markdown(at: ZonedDateTime, text: String, model: String?, seconds: Int, audio: String?): String = buildString {
        append("---\n")
        append("created: ").append(at.withNano(0).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)).append('\n')
        append("source: bolkey\n")
        if (model != null) append("model: ").append(yaml(model)).append('\n')
        append("duration: ").append(seconds).append("s\n")
        append("tags: [voice-note]\n")
        if (audio != null) append("audio: \"[[").append(audio).append("]]\"\n")
        append("---\n\n")
        append(text.trim())
        if (audio != null) append("\n\n![[").append(audio).append("]]")
        append('\n')
    }

    /** Join decoded pieces of speech the way the keyboard does: one space, new lines kept tight. */
    fun join(parts: List<String>): String {
        val sb = StringBuilder()
        for (p in parts.map { it.trim('_', ' ') }.filter { it.isNotEmpty() }) {
            if (sb.isNotEmpty() && !sb.endsWith("\n") && p.first() !in ".,;:!?\n") sb.append(' ')
            sb.append(p)
        }
        return sb.toString().replaceFirstChar { it.uppercase() }
    }

    private fun yaml(s: String) = if (s.any { it in ":#\"'[]{}" }) "\"" + s.replace("\"", "'") + "\"" else s
}
