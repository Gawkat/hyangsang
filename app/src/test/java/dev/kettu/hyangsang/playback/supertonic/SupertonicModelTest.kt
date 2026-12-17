package dev.kettu.hyangsang.playback.supertonic

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SupertonicModelTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `only the voices the app offers are listed, in its order`() {
        val dir = folder.root
        for (id in listOf("M5", "F3", "F1", "M1")) {
            SupertonicModel.voiceFile(dir, id).apply { parentFile!!.mkdirs() }.writeText("{}")
        }

        assertEquals(listOf("F1", "M1", "M5"), SupertonicModel.voices(dir))
    }

    @Test
    fun `no voices without the voice folder`() {
        assertEquals(emptyList<String>(), SupertonicModel.voices(folder.root))
    }
}
