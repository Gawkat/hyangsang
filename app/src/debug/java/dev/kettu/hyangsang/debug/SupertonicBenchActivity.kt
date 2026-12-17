package dev.kettu.hyangsang.debug

import android.app.Activity
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import android.widget.ScrollView
import android.widget.TextView
import dev.kettu.hyangsang.playback.supertonic.Supertonic
import dev.kettu.hyangsang.playback.supertonic.SupertonicAudio
import dev.kettu.hyangsang.playback.supertonic.SupertonicModel
import dev.kettu.hyangsang.playback.supertonic.SupertonicText
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

/**
 * Measures Supertonic on fixed sentences: how long each takes to make against how long it plays,
 * and the memory the app uses. Only in debug builds, started from adb:
 *
 *     adb shell am start -n dev.kettu.hyangsang.debug/dev.kettu.hyangsang.debug.SupertonicBenchActivity \
 *         --ei steps 5 --es voice F1
 *
 * Results go to the screen and the log, with the tag SupertonicBench.
 *
 * With `--ez samples true`, it instead saves each voice reading the same few sentences, to compare
 * them by ear, as WAV files in `no_backup/supertonic/samples` of the app's data.
 */
class SupertonicBenchActivity : Activity() {
    private lateinit var output: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        output = TextView(this).apply {
            setPadding(32, 32, 32, 32)
            setTextIsSelectable(true)
        }
        setContentView(ScrollView(this).apply { addView(output) })
        val steps = intent.getIntExtra("steps", 5)
        val voice = intent.getStringExtra("voice") ?: "F1"
        if (intent.getBooleanExtra("samples", false)) {
            thread(name = "supertonic-samples") { samples(steps) }
        } else {
            thread(name = "supertonic-bench") { run(steps, voice) }
        }
    }

    private fun report(line: String) {
        Log.i(TAG, line)
        runOnUiThread { output.append(line + "\n") }
    }

    private fun run(steps: Int, voice: String) {
        try {
            val dir = SupertonicModel.dir(this)
            if (!SupertonicModel.isInstalled(dir)) {
                report("No model in $dir")
                return
            }
            report("Steps $steps, voice $voice. Memory: ${memory()}")
            val start = SystemClock.elapsedRealtime()
            Supertonic.load(dir).use { model ->
                report("Loaded in ${SystemClock.elapsedRealtime() - start} ms. Memory: ${memory()}")
                model.loadStyle(SupertonicModel.voiceFile(dir, voice)).use { style ->
                    // Warm-up, not counted: the first run sets up kernels and memory
                    model.synthesize(SupertonicText.prepare(SENTENCES.first()), style, 1.05f, steps) { false }
                    var madeMillis = 0L
                    var playMillis = 0L
                    for ((i, sentence) in SENTENCES.withIndex()) {
                        val t = SystemClock.elapsedRealtime()
                        val audio = model.synthesize(SupertonicText.prepare(sentence), style, 1.05f, steps) { false }!!
                        val made = SystemClock.elapsedRealtime() - t
                        val trimmed = SupertonicAudio.trim(audio, model.sampleRate)
                        val plays = trimmed.size * 1000L / model.sampleRate
                        madeMillis += made
                        playMillis += plays
                        report("#$i ${sentence.length} chars: $made ms for $plays ms, ${"%.3f".format(made.toFloat() / plays)}")
                    }
                    report("Total: $madeMillis ms for $playMillis ms, ${"%.3f".format(madeMillis.toFloat() / playMillis)}")
                }
                report("Memory after: ${memory()}")
            }
            report("Memory after unloading: ${memory()}")
            report("Done")
        } catch (e: Throwable) {
            Log.e(TAG, "Failed", e)
            report("Failed: $e")
        }
    }

    private fun samples(steps: Int) {
        try {
            val dir = SupertonicModel.dir(this)
            val out = File(dir.parentFile, "samples").apply { mkdirs() }
            Supertonic.load(dir).use { model ->
                for (voice in SupertonicModel.voices(dir)) {
                    model.loadStyle(SupertonicModel.voiceFile(dir, voice)).use { style ->
                        val pause = FloatArray(model.sampleRate * 2 / 5)
                        val parts = SAMPLE_SENTENCES.flatMap { sentence ->
                            val audio = model.synthesize(SupertonicText.prepare(sentence), style, 1.05f, steps) { false }!!
                            listOf(SupertonicAudio.trim(audio, model.sampleRate), pause)
                        }
                        val file = File(out, "$voice.wav")
                        writeWav(file, parts, model.sampleRate)
                        report("Saved $file")
                    }
                }
            }
            report("Done")
        } catch (e: Throwable) {
            Log.e(TAG, "Failed", e)
            report("Failed: $e")
        }
    }

    // 16-bit mono PCM
    private fun writeWav(file: File, parts: List<FloatArray>, sampleRate: Int) {
        val frames = parts.sumOf { it.size }
        val buffer = ByteBuffer.allocate(44 + frames * 2).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("RIFF".toByteArray()).putInt(36 + frames * 2).put("WAVE".toByteArray())
        buffer.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(sampleRate).putInt(sampleRate * 2).putShort(2).putShort(16)
        buffer.put("data".toByteArray()).putInt(frames * 2)
        for (part in parts) {
            for (sample in part) buffer.putShort((sample.coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort())
        }
        file.writeBytes(buffer.array())
    }

    // The app's resident memory now and at its peak
    private fun memory(): String {
        val status = try {
            File("/proc/self/status").readLines()
        } catch (_: Exception) {
            return "unknown"
        }
        fun field(name: String) = status.firstOrNull { it.startsWith("$name:") }
            ?.substringAfter(':')?.trim()?.removeSuffix(" kB")?.trim()?.toLongOrNull()?.let { "${it / 1024} MB" }
        return "${field("VmRSS")}, peak ${field("VmHWM")}"
    }

    private companion object {
        const val TAG = "SupertonicBench"

        // News, numbers, a story and speech, which voices can suit differently
        val SAMPLE_SENTENCES = listOf(
            "정부는 내년부터 청년 주거 지원을 늘리겠다고 밝혔습니다.",
            "한국은행은 기준금리를 연 3.5%로 동결했다고 발표했습니다.",
            "그는 어린 시절 할머니 댁에서 보낸 여름을 떠올리며 잠시 말을 잇지 못했다.",
            "\"정말 그렇게 생각해요?\" 그녀가 웃으며 물었다."
        )

        val SENTENCES = listOf(
            "오늘 서울은 대체로 맑겠습니다.",
            "정부는 내년부터 청년 주거 지원을 늘리겠다고 밝혔습니다.",
            "한국은행은 기준금리를 연 3.5%로 동결했다고 발표했습니다.",
            "전문가들은 이번 결정이 물가와 경기 사이의 균형을 고려한 것이라고 분석했습니다.",
            "축제는 다음 달 1일부터 열흘 동안 열리며, 공연과 전시, 체험 행사가 함께 마련됩니다.",
            "그는 어린 시절 할머니 댁에서 보낸 여름을 떠올리며 잠시 말을 잇지 못했다.",
            "연구팀은 새로운 배터리 소재가 기존보다 두 배 이상 오래 견딘다고 설명했습니다."
        )
    }
}
