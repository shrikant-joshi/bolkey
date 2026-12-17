package me.itishri.bolkey

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ChecksumTest {
    private val abcSha = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

    private fun model(sha: String): Pair<File, EngineSpec> {
        val root = Files.createTempDirectory("models").toFile()
        File(root, "m").mkdirs()
        File(root, "m/a.onnx").writeText("abc")
        return root to EngineSpec(id = "m", name = "Test model", kind = "offline_ctc", dir = "m", remote = listOf(RemoteFile("a.onnx", "a.onnx", 3, sha)))
    }

    @Test fun hash() {
        val f = File.createTempFile("sha", ".bin").apply { writeText("abc") }
        assertEquals(abcSha, Checksum.sha256(f))
    }

    @Test fun goodFilePassesAndIsStamped() {
        val (root, spec) = model(abcSha)
        Checksum.verify(spec, root)
        assertTrue(File(root, "m/.verified").readText().contains(abcSha))
        Checksum.verify(spec, root)   // second time: from the stamp
    }

    @Test fun damagedFileFails() {
        val (root, spec) = model("0".repeat(64))
        val e = runCatching { Checksum.verify(spec, root) }.exceptionOrNull()
        assertTrue(e is Checksum.Mismatch)
        assertEquals(listOf("a.onnx"), Checksum.bad(spec, root))
    }

    @Test fun changedFileIsCheckedAgain() {
        val (root, spec) = model(abcSha)
        Checksum.verify(spec, root)
        File(root, "m/a.onnx").apply { writeText("abd"); setLastModified(lastModified() + 5000) }
        assertTrue(runCatching { Checksum.verify(spec, root) }.exceptionOrNull() is Checksum.Mismatch)
    }

    @Test fun noKnownHashIsSkipped() {
        val (root, spec) = model("")
        Checksum.verify(spec, root)
        assertTrue(Checksum.bad(spec, root).isEmpty())
    }

    @Test fun catalogHasHashesForEveryFile() {
        val json = File("src/main/assets/catalog.json").readText()
        val all = EngineSpec.parse(json) + EngineSpec.parse(json, "llms")
        assertTrue(all.isNotEmpty())
        all.forEach { s -> s.remote.forEach { assertEquals("${s.id} ${it.dst}", 64, it.sha256.length) } }
    }
}
