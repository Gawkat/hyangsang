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

    /** The folder of every version of the model, and of a download in progress. */
    fun root(context: Context): File = File(context.noBackupFilesDir, "supertonic")

    /** The folder of the version the app reads. */
    fun dir(context: Context): File = File(root(context), "$VERSION")

    /**
     * Whether Supertonic can run here. It's only fast enough on 64-bit ARM, and the app's ONNX
     * Runtime for 32-bit ARM is only there so the app installs.
     */
    fun isSupported(): Boolean = Process.is64Bit()

    /** Whether [dir] has every file the model needs, and a voice. */
    fun isInstalled(dir: File): Boolean =
        MODELS.all { File(dir, "$it.ort").isFile } && CONFIG.all { File(dir, it).isFile } && voices(dir).isNotEmpty()

    /** The ids of the voices the app offers that are in [dir], in [SupertonicVoice]'s order. */
    fun voices(dir: File): List<String> =
        SupertonicVoice.entries.map { it.id }.filter { voiceFile(dir, it).isFile }

    fun voiceFile(dir: File, name: String): File = File(dir, "$VOICES/$name.json")
}
