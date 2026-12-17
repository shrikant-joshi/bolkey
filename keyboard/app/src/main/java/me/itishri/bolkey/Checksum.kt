package me.itishri.bolkey

import java.io.File
import java.security.MessageDigest

/**
 * SHA-256 checks for model files. A file of the right size can still be damaged (a bad download,
 * a copy cut short and padded, a storage fault); native code then crashes or writes nonsense.
 *
 * Hashing a 2 GB file takes seconds, so each good result is remembered in a small stamp file in
 * the model folder (name, size, last-changed time, hash). Before a model loads, a file whose size
 * and time still match its stamp is trusted; any other file is hashed again.
 */
object Checksum {
    private const val STAMP = ".verified"

    fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i ->
            val buf = ByteArray(1 shl 20)
            while (true) { val n = i.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Thrown when a model file is not the file it should be. [file] is its name in the model folder. */
    class Mismatch(val file: String, val model: String) :
        IllegalStateException("$model: the file $file is damaged (its checksum does not match). Delete the model and download it again.")

    /** Stamps: file name to "size mtime sha". */
    private fun stamps(dir: File): MutableMap<String, String> =
        File(dir, STAMP).takeIf { it.isFile }?.readLines().orEmpty()
            .mapNotNull { l -> l.split('\t').takeIf { it.size == 4 }?.let { it[0] to "${it[1]} ${it[2]} ${it[3]}" } }
            .toMap(LinkedHashMap())

    private fun save(dir: File, s: Map<String, String>) = runCatching {
        File(dir, STAMP).writeText(s.entries.joinToString("") { (k, v) -> "$k\t${v.replace(' ', '\t')}\n" })
    }

    private fun key(f: File, sha: String) = "${f.length()} ${f.lastModified()} $sha"

    /** Remember that [f] (in [dir]) was checked and has hash [sha]. */
    fun stamp(dir: File, f: File, sha: String) = synchronized(this) {
        val s = stamps(dir); s[f.name] = key(f, sha); save(dir, s)
    }

    /**
     * Check every file of [spec] that has a known hash, in its folder under [root]. Files with a
     * matching stamp are skipped. Throws [Mismatch] for the first bad file. Files with no known
     * hash (an old models.json) are only size-checked elsewhere.
     */
    fun verify(spec: EngineSpec, root: File) = synchronized(this) {
        val dir = File(root, spec.dir)
        val s = stamps(dir); var changed = false
        try {
            for (r in spec.remote) {
                if (r.sha256.isBlank()) continue
                val f = File(dir, r.dst)
                if (!f.isFile) continue   // missing files are reported by EngineSpec.missing
                if (s[f.name] == key(f, r.sha256)) continue
                if (!sha256(f).equals(r.sha256, ignoreCase = true)) throw Mismatch(r.dst, spec.name)
                s[f.name] = key(f, r.sha256); changed = true
            }
        } finally { if (changed) save(dir, s) }
    }

    /** Like [verify], but returns the bad file names instead of throwing. */
    fun bad(spec: EngineSpec, root: File): List<String> {
        val out = ArrayList<String>()
        val dir = File(root, spec.dir)
        for (r in spec.remote) {
            if (r.sha256.isBlank()) continue
            val f = File(dir, r.dst).takeIf { it.isFile } ?: continue
            val sha = sha256(f)
            if (sha.equals(r.sha256, ignoreCase = true)) stamp(dir, f, sha) else out += r.dst
        }
        return out
    }
}
