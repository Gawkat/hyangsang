/*
 * Supertonic 3 text-to-speech with ONNX Runtime.
 *
 * The inference steps are adapted from Supertonic's Java example (java/Helper.java in
 * github.com/supertone-inc/supertonic), Copyright (c) 2025 Supertone Inc., MIT License.
 * The model weights are under the BigScience OpenRAIL-M License and are downloaded separately.
 */
package dev.kettu.hyangsang.playback.supertonic

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Random
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/**
 * The Supertonic model in [SupertonicModel]'s folder, loaded into ONNX Runtime. Not thread-safe:
 * use it from one thread at a time.
 */
class Supertonic private constructor(
    private val env: OrtEnvironment,
    private val durationPredictor: OrtSession,
    private val textEncoder: OrtSession,
    private val vectorEstimator: OrtSession,
    private val vocoder: OrtSession,
    private val indexer: LongArray,
    val sampleRate: Int,
    private val chunkSize: Int,
    private val latentDim: Int
) : AutoCloseable {

    /** A voice: what the model reads text and decides durations with. */
    class Style(internal val ttl: OnnxTensor, internal val dp: OnnxTensor) : AutoCloseable {
        override fun close() {
            ttl.close()
            dp.close()
        }
    }

    fun loadStyle(file: File): Style {
        val root = JSONObject(file.readText())
        val ttl = tensorOf(root.getJSONObject("style_ttl"))
        return try {
            Style(ttl, tensorOf(root.getJSONObject("style_dp")))
        } catch (e: Exception) {
            ttl.close()
            throw e
        }
    }

    private fun tensorOf(json: JSONObject): OnnxTensor {
        val dimsJson = json.getJSONArray("dims")
        val dims = LongArray(dimsJson.length()) { dimsJson.getLong(it) }
        val flat = FloatArray(dims.fold(1L) { a, b -> a * b }.toInt())
        var i = 0
        fun walk(array: JSONArray) {
            for (j in 0 until array.length()) {
                val value = array.get(j)
                if (value is JSONArray) walk(value) else flat[i++] = (value as Number).toFloat()
            }
        }
        walk(json.getJSONArray("data"))
        return OnnxTensor.createTensor(env, FloatBuffer.wrap(flat), dims)
    }

    /**
     * Reads [text], which [SupertonicText.prepare] has prepared, in [style] at [speed] with
     * [steps] denoising steps, more of which sound clearer and take longer. The audio has about
     * half a second of silence at both ends. Returns null if [isStopped] turns true on the way.
     */
    fun synthesize(text: String, style: Style, speed: Float, steps: Int, isStopped: () -> Boolean): FloatArray? {
        val ids = textIds(text)
        if (ids.isEmpty()) return FloatArray(0)
        val n = ids.size.toLong()
        val opened = ArrayList<AutoCloseable>()
        try {
            val idsTensor = OnnxTensor.createTensor(env, LongBuffer.wrap(ids), longArrayOf(1, n)).also(opened::add)
            val textMask = OnnxTensor.createTensor(env, FloatBuffer.wrap(FloatArray(ids.size) { 1f }), longArrayOf(1, 1, n))
                .also(opened::add)

            val durationResult = durationPredictor.run(
                mapOf("text_ids" to idsTensor, "style_dp" to style.dp, "text_mask" to textMask)
            ).also(opened::add)
            val duration = (durationResult.get(0) as OnnxTensor).floatBuffer.get(0) / speed

            val encoded = textEncoder.run(
                mapOf("text_ids" to idsTensor, "style_ttl" to style.ttl, "text_mask" to textMask)
            ).also(opened::add)
            val textEmb = encoded.get(0) as OnnxTensor

            val wavLength = (duration * sampleRate).toLong()
            val latentLength = ((wavLength + chunkSize - 1) / chunkSize).toInt().coerceAtLeast(1)
            val latentShape = longArrayOf(1, latentDim.toLong(), latentLength.toLong())
            // Starts from noise, which each step makes more like speech
            val rng = Random()
            var latent = FloatArray(latentDim * latentLength) {
                val u1 = max(1e-10, rng.nextDouble())
                val u2 = rng.nextDouble()
                (sqrt(-2.0 * ln(u1)) * cos(2.0 * Math.PI * u2)).toFloat()
            }
            val latentMask = OnnxTensor.createTensor(
                env, FloatBuffer.wrap(FloatArray(latentLength) { 1f }), longArrayOf(1, 1, latentLength.toLong())
            ).also(opened::add)
            val totalStep = OnnxTensor.createTensor(env, floatArrayOf(steps.toFloat())).also(opened::add)

            for (step in 0 until steps) {
                if (isStopped()) return null
                OnnxTensor.createTensor(env, floatArrayOf(step.toFloat())).use { currentStep ->
                    OnnxTensor.createTensor(env, FloatBuffer.wrap(latent), latentShape).use { noisy ->
                        vectorEstimator.run(
                            mapOf(
                                "noisy_latent" to noisy,
                                "text_emb" to textEmb,
                                "style_ttl" to style.ttl,
                                "latent_mask" to latentMask,
                                "text_mask" to textMask,
                                "current_step" to currentStep,
                                "total_step" to totalStep
                            )
                        ).use { result ->
                            val out = (result.get(0) as OnnxTensor).floatBuffer
                            latent = FloatArray(out.remaining()).also { out.get(it) }
                        }
                    }
                }
            }

            if (isStopped()) return null
            return OnnxTensor.createTensor(env, FloatBuffer.wrap(latent), latentShape).use { finalLatent ->
                vocoder.run(mapOf("latent" to finalLatent)).use { result ->
                    val out = (result.get(0) as OnnxTensor).floatBuffer
                    FloatArray(minOf(out.remaining().toLong(), wavLength).toInt()).also { out.get(it) }
                }
            }
        } finally {
            opened.asReversed().forEach { it.close() }
        }
    }

    // Code points the model doesn't know are left out
    private fun textIds(text: String): LongArray =
        text.codePoints().toArray()
            .map { cp -> if (cp < indexer.size) indexer[cp] else -1L }
            .filter { it >= 0 }
            .toLongArray()

    override fun close() {
        durationPredictor.close()
        textEncoder.close()
        vectorEstimator.close()
        vocoder.close()
    }

    companion object {
        // As fast as four on a Galaxy S23+, and leaves cores for the rest of the phone
        private const val THREADS = 2

        /** Loads the model in [dir], in ONNX Runtime's ORT format, which the app's minimal runtime needs. */
        fun load(dir: File): Supertonic {
            val env = OrtEnvironment.getEnvironment()
            val options = OrtSession.SessionOptions().apply {
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                setIntraOpNumThreads(THREADS)
                // The memory pool keeps what the longest sentence needed; without it, reading
                // takes about 60 MB less and is as fast
                setCPUArenaAllocator(false)
                setMemoryPatternOptimization(false)
            }
            val config = JSONObject(File(dir, "tts.json").readText())
            val ae = config.getJSONObject("ae")
            val ttl = config.getJSONObject("ttl")
            val compress = ttl.getInt("chunk_compress_factor")
            val indexerJson = JSONArray(File(dir, "unicode_indexer.json").readText())
            val indexer = LongArray(indexerJson.length()) { indexerJson.getLong(it) }

            val sessions = ArrayList<OrtSession>()
            try {
                for (name in SupertonicModel.MODELS) {
                    sessions += env.createSession(File(dir, "$name.ort").absolutePath, options)
                }
            } catch (e: Exception) {
                sessions.forEach { it.close() }
                throw e
            } finally {
                options.close()
            }
            return Supertonic(
                env = env,
                durationPredictor = sessions[0],
                textEncoder = sessions[1],
                vectorEstimator = sessions[2],
                vocoder = sessions[3],
                indexer = indexer,
                sampleRate = ae.getInt("sample_rate"),
                chunkSize = ae.getInt("base_chunk_size") * compress,
                latentDim = ttl.getInt("latent_dim") * compress
            )
        }
    }
}
