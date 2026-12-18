package com.gharparakh.vision.android

import android.graphics.Bitmap
import android.util.Log
import com.gharparakh.ml.Backend
import com.gharparakh.ml.ModelInfo
import com.gharparakh.ml.ModelRegistry
import com.gharparakh.ml.ModelRunner
import com.gharparakh.telemetry.LOG_TAG
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.TensorBuffer
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * LiteRT wrapper for the surface patch classifier from ml/vision/train_surface_classifier.py:
 * input float32 [1, 224, 224, 3] RGB in 0..255, output float32 [1, 3] = [p_ok, p_crack, p_damp].
 * An older 1-output crack model (p_crack only) is also accepted; then p_damp is 0 and [hasDamp]
 * is false, so the caller keeps the damp heuristic.
 *
 * The file comes from [ModelRegistry], which refuses it if its SHA-256 differs from [INFO].
 * Backends: CPU (XNNPACK) by default. GPU is tried only when asked for, and needs litert-gpu.
 * [backend] is what compiled, never what was requested. Whether a GPU compile can silently run
 * parts of the graph on CPU is UNVERIFIED on our phones. NPU is not attempted (CLAUDE.md rule 3).
 */
class CrackClassifier private constructor(
    private val model: CompiledModel,
    override val backend: Backend,
    override val info: ModelInfo,
) : ModelRunner {
    private val inputs: List<TensorBuffer> = model.createInputBuffers()
    private val outputs: List<TensorBuffer> = model.createOutputBuffers()
    private val pixels = IntArray(SIZE * SIZE)
    private val floats = FloatArray(SIZE * SIZE * 3)

    val modelName: String get() = info.name
    val modelVersion: String get() = info.version

    /** Native time of the last inference, as LiteRT reports it. */
    val lastInferenceMs: Double get() = model.lastNativeInferenceDurationNanoseconds / 1e6

    /** True when the model also scores damp (3- or 4-class model). Known after the first [scores] call. */
    var hasDamp: Boolean = false
        private set

    /** True when the model also scores peeling paint or broken plaster (4-class model). Known after the first [scores] call. */
    var hasFlaking: Boolean = false
        private set

    /** Probability of a crack in [patch]. Not thread-safe. */
    fun classify(patch: Bitmap): Float = scores(patch).crack

    /** Class probabilities for [patch], which is scaled to 224x224 if needed. Not thread-safe. */
    fun scores(patch: Bitmap): PatchScores {
        val p = if (patch.width == SIZE && patch.height == SIZE) patch else Bitmap.createScaledBitmap(patch, SIZE, SIZE, true)
        p.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
        if (p !== patch) p.recycle()
        var j = 0
        for (px in pixels) {
            floats[j++] = ((px shr 16) and 0xff).toFloat()
            floats[j++] = ((px shr 8) and 0xff).toFloat()
            floats[j++] = (px and 0xff).toFloat()
        }
        inputs[0].writeFloat(floats)
        model.run(inputs, outputs)
        return toScores(outputs[0].readFloat())
    }

    private fun toScores(out: FloatArray): PatchScores = if (out.size >= 3) {
        hasDamp = true
        hasFlaking = out.size >= 4
        PatchScores(ok = out[0], crack = out[1], damp = out[2], flaking = if (out.size >= 4) out[3] else 0f)
    } else {
        PatchScores(ok = 1f - out[0], crack = out[0], damp = 0f)
    }

    /**
     * [ModelRunner] form: [inputs] holds one float32 NHWC tensor [1, 224, 224, 3] (RGB 0..255),
     * [outputs] receives the model's output floats ([p_ok, p_crack, p_damp], or p_crack for the
     * older 1-output model). Buffers are read and written from position 0.
     */
    override fun run(inputs: List<ByteBuffer>, outputs: List<ByteBuffer>) {
        val src = inputs[0].duplicate().order(ByteOrder.nativeOrder()).apply { rewind() }.asFloatBuffer()
        require(src.remaining() >= floats.size) { "input needs ${floats.size} floats, got ${src.remaining()}" }
        src.get(floats)
        this.inputs[0].writeFloat(floats)
        model.run(this.inputs, this.outputs)
        val dst = outputs[0].duplicate().order(ByteOrder.nativeOrder()).apply { rewind() }
        for (v in this.outputs[0].readFloat()) dst.putFloat(v)
    }

    override fun close() {
        inputs.forEach { it.close() }
        outputs.forEach { it.close() }
        model.close()
    }

    companion object {
        const val SIZE = 224
        /**
         * The name carries the first 8 hex digits of the SHA-256. ModelRegistry caches asset models
         * by file name, so a new model under an old name would meet the stale cached copy, fail
         * the hash check and not load (seen on the emulator after an update).
         */
        const val FILE = "surface_mnv3s_6016bf8a.tflite"

        /**
         * CPU for Round 2. The GPU accelerator library (litert-gpu) is not on the classpath, and
         * GPU use has not been measured on our phones, so the app does not ask for it (rule 3).
         */
        val DEFAULT_BACKEND = Backend.CPU

        /** Must match ml/vision/model_card.json; ModelRegistry checks the hash before loading. */
        val INFO = ModelInfo(
            name = "surface-mnv3s",
            version = "20261218",
            sha256 = "6016bf8adf9ae03579cc441d30abae9f7ce2b74269e24991996ad345b3ec55aa",
            license = "weights ours; base MobileNetV3-Small ImageNet weights Apache-2.0; data CC BY 4.0 and CC0 (docs/licenses.md)",
            source = "ml/vision/train_surface_classifier.py on make_patches.py, add_real_sets.py and harvest_rooms.py output (METU, SDNET2018, Roboflow mold, Poly Haven, BD3, DataCluster Labs Indian homes, synthetic)",
        )

        /** Loads the model, or returns null if the file is missing or its hash does not match. */
        fun load(registry: ModelRegistry, preferred: Backend = DEFAULT_BACKEND): CrackClassifier? {
            val file = registry.resolve(FILE, INFO) ?: run {
                Log.w(LOG_TAG, "crack model $FILE missing or hash mismatch")
                return null
            }
            if (preferred != Backend.CPU) {
                try {
                    val m = CompiledModel.create(file.absolutePath, CompiledModel.Options(Accelerator.GPU))
                    return CrackClassifier(m, Backend.GPU, INFO)
                } catch (e: Throwable) {
                    Log.w(LOG_TAG, "GPU compile failed, using CPU: ${e.message}")
                }
            }
            return try {
                CrackClassifier(CompiledModel.create(file.absolutePath, CompiledModel.Options(Accelerator.CPU)), Backend.CPU, INFO)
            } catch (e: Throwable) {
                Log.w(LOG_TAG, "crack model failed to load: ${e.message}")
                null
            }
        }
    }
}

/** Softmax scores of one patch. They sum to 1 for the 3- and 4-class models. */
data class PatchScores(val ok: Float, val crack: Float, val damp: Float, val flaking: Float = 0f)
