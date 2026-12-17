package dev.kettu.hyangsang.playback.supertonic

import android.content.Context
import android.os.Process
import java.io.File

/**
 * Where the Supertonic model is kept: the files of the release's zip, unpacked in the app's
 * no-backup folder, so cloud backups leave it out.
 */
object SupertonicModel {
    /** The version of the model zip the app reads, `supertonic-3-int8-v1.zip` in the releases. */
    const val VERSION = 1

    /** The models, in the order they run. */
    val MODELS = listOf("duration_predictor", "text_encoder", "vector_estimator", "vocoder")

    private val CONFIG = listOf("tts.json", "unicode_indexer.json")

    private const val VOICES = "voice_styles"

    fun dir(context: Context): File = File(context.noBackupFilesDir, "supertonic/$VERSION")

    /**
     * Whether Supertonic can run here. It's only fast enough on 64-bit ARM, and the app's ONNX
     * Runtime for 32-bit ARM is only there so the app installs.
     */
    fun isSupported(): Boolean = Process.is64Bit()

    /** Whether [dir] has every file the model needs, and a voice. */
    fun isInstalled(dir: File): Boolean =
        MODELS.all { File(dir, "$it.ort").isFile } && CONFIG.all { File(dir, it).isFile } && voices(dir).isNotEmpty()

    /** The names of the voices in [dir], such as F1 and M1. */
    fun voices(dir: File): List<String> =
        File(dir, VOICES).listFiles { file -> file.extension == "json" }.orEmpty()
            .map { it.nameWithoutExtension }
            .sorted()

    fun voiceFile(dir: File, name: String): File = File(dir, "$VOICES/$name.json")
}
