package dev.kettu.hyangsang.playback.supertonic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SupertonicDownloadTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun zip(vararg entries: Pair<String, String>): File {
        val file = folder.newFile()
        ZipOutputStream(file.outputStream()).use { out ->
            for ((name, text) in entries) {
                out.putNextEntry(ZipEntry(name))
                out.write(text.toByteArray())
                out.closeEntry()
            }
        }
        return file
    }

    @Test
    fun `hashes as sha256sum does`() {
        val file = folder.newFile().apply { writeText("abc") }
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", SupertonicDownload.sha256(file))
    }

    @Test
    fun `unpacks into an emptied folder`() {
        val into = folder.newFolder("unpacked")
        File(into, "left-over").writeText("old")

        SupertonicDownload.unpack(zip("tts.json" to "{}", "voice_styles/F1.json" to "[]"), into)

        assertEquals("{}", File(into, "tts.json").readText())
        assertEquals("[]", File(into, "voice_styles/F1.json").readText())
        assertFalse(File(into, "left-over").exists())
    }

    @Test
    fun `refuses entries outside the folder`() {
        val into = File(folder.root, "unpacked")

        assertThrows(IOException::class.java) {
            SupertonicDownload.unpack(zip("../outside.json" to "{}"), into)
        }
        assertFalse(File(folder.root, "outside.json").exists())
    }

    @Test
    fun `installing replaces the version and removes the others`() {
        val root = folder.newFolder("supertonic")
        val unpacked = File(root, "download/unpacked").apply { mkdirs() }
        File(unpacked, "tts.json").writeText("new")
        File(root, "1").mkdirs()
        File(root, "1/tts.json").writeText("broken")
        File(root, "0/tts.json").apply { parentFile!!.mkdirs() }.writeText("old")

        SupertonicDownload.install(unpacked, File(root, "1"), root)

        assertEquals("new", File(root, "1/tts.json").readText())
        assertFalse(File(root, "0").exists())
        assertFalse(unpacked.exists())
        assertTrue(File(root, "download").exists())
    }
}
