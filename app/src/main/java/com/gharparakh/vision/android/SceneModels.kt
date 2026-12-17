package com.gharparakh.vision.android

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.gharparakh.ml.ModelInfo
import com.gharparakh.ml.ModelRegistry
import com.gharparakh.telemetry.LOG_TAG
import com.gharparakh.vision.NRect
import com.gharparakh.vision.SceneLabels
import com.gharparakh.vision.SceneObject
import com.gharparakh.vision.SurfaceMask
import org.tensorflow.lite.Interpreter
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Room-surface segmenter: DeepLabV3+ MobileNetEdgeTPUV2-XS trained on ADE20K (32 classes), from
 * the TensorFlow Model Garden (Apache-2.0). Input int8 [1, 512, 512, 3] = RGB - 128; output
 * float32 [1, 512, 512] class indices (argmax fused in the model). CPU through the LiteRT
 * Interpreter. Phone latency UNVERIFIED.
 */
class SurfaceSegmenter private constructor(private val interpreter: Interpreter) : Closeable {
    private val input = ByteBuffer.allocateDirect(SIZE * SIZE * 3).order(ByteOrder.nativeOrder())
    private val output = ByteBuffer.allocateDirect(SIZE * SIZE * 4).order(ByteOrder.nativeOrder())
    private val pixels = IntArray(SIZE * SIZE)

    /** Segments [frame] (any size, squashed to 512x512) into a [MASK] x [MASK] class mask. */
    fun segment(frame: Bitmap): SurfaceMask {
        val s = Bitmap.createScaledBitmap(frame, SIZE, SIZE, true)
        s.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
        if (s !== frame) s.recycle()
        input.rewind()
        for (px in pixels) {
            input.put((((px shr 16) and 0xff) - 128).toByte())
            input.put((((px shr 8) and 0xff) - 128).toByte())
            input.put(((px and 0xff) - 128).toByte())
        }
        input.rewind()
        output.rewind()
        interpreter.run(input, output)
        output.rewind()
        val f = output.asFloatBuffer()
        val step = SIZE / MASK
        val classes = ByteArray(MASK * MASK) { i ->
            val y = (i / MASK) * step + step / 2
            val x = (i % MASK) * step + step / 2
            f.get(y * SIZE + x).toInt().toByte()
        }
        return SurfaceMask(MASK, MASK, classes)
    }

    override fun close() = interpreter.close()

    companion object {
        const val SIZE = 512
        const val MASK = 128
        const val FILE = "scene_seg_ade32.tflite"
        val INFO = ModelInfo(
            name = "deeplabv3plus-mnedgetpuv2-xs-ade20k32",
            version = "tf-model-garden",
            sha256 = "b76bb2b5895b922868b5b7a20225f37a182ec796878b1242400761deecd2e6e1",
            license = "Apache-2.0 (TensorFlow Model Garden); trained on ADE20K",
            source = "storage.googleapis.com/tf_model_garden/models/edgetpu/checkpoint_and_tflite/vision/segmentation-edgetpu/tflite/fused_argmax/deeplabv3plus_mobilenet_edgetpuv2_xs_ade20k_32.tflite",
        )

        fun load(registry: ModelRegistry): SurfaceSegmenter? = try {
            registry.resolve(FILE, INFO)?.let { SurfaceSegmenter(Interpreter(it, Interpreter.Options().setNumThreads(SCENE_THREADS))) }
                ?: null.also { Log.w(LOG_TAG, "segmenter $FILE missing or hash mismatch") }
        } catch (e: Throwable) {
            Log.w(LOG_TAG, "segmenter failed to load: ${e.message}")
            null
        }
    }
}

/**
 * Household object detector: EfficientDet-Lite0 (COCO), TF Hub "detection" export with the
 * built-in TFLite_Detection_PostProcess op, Apache-2.0. Input uint8 [1, 320, 320, 3] RGB;
 * outputs boxes [1, 25, 4] (ymin, xmin, ymax, xmax, normalised), classes, scores, count.
 * Only items in [SceneLabels.COCO] are kept. Phone latency UNVERIFIED.
 */
class HouseholdDetector private constructor(
    private val interpreter: Interpreter,
    private val labels: List<String>,
) : Closeable {
    private val input = ByteBuffer.allocateDirect(SIZE * SIZE * 3).order(ByteOrder.nativeOrder())
    private val pixels = IntArray(SIZE * SIZE)
    private val boxes = Array(1) { Array(MAX) { FloatArray(4) } }
    private val classes = Array(1) { FloatArray(MAX) }
    private val scores = Array(1) { FloatArray(MAX) }
    private val count = FloatArray(1)
    private val outIndex: IntArray = run {
        // Output order of this export, checked on the desktop: boxes, classes, scores, count.
        // Map by tensor name when the names carry the usual suffixes, else keep that order.
        val names = (0 until interpreter.outputTensorCount).map { interpreter.getOutputTensor(it).name() }
        val bySuffix = listOf(":3", ":2", ":1", ":0").map { suf -> names.indexOfFirst { it.endsWith(suf) } }
        if (bySuffix.all { it >= 0 } && bySuffix.toSet().size == 4) bySuffix.toIntArray() else intArrayOf(0, 1, 2, 3)
    }

    fun detect(frame: Bitmap, minScore: Float = 0.45f): List<SceneObject> {
        val s = Bitmap.createScaledBitmap(frame, SIZE, SIZE, true)
        s.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
        if (s !== frame) s.recycle()
        input.rewind()
        for (px in pixels) {
            input.put(((px shr 16) and 0xff).toByte())
            input.put(((px shr 8) and 0xff).toByte())
            input.put((px and 0xff).toByte())
        }
        input.rewind()
        val outputs = mapOf<Int, Any>(outIndex[0] to boxes, outIndex[1] to classes, outIndex[2] to scores, outIndex[3] to count)
        interpreter.runForMultipleInputsOutputs(arrayOf(input), outputs)
        val n = count[0].toInt().coerceIn(0, MAX)
        return (0 until n).mapNotNull { i ->
            val score = scores[0][i]
            val label = labels.getOrNull(classes[0][i].toInt()) ?: return@mapNotNull null
            val item = SceneLabels.COCO[label] ?: return@mapNotNull null
            if (score < minScore) return@mapNotNull null
            val b = boxes[0][i]
            SceneObject(item, label, score, NRect(b[1].coerceIn(0f, 1f), b[0].coerceIn(0f, 1f), b[3].coerceIn(0f, 1f), b[2].coerceIn(0f, 1f)))
        }
    }

    override fun close() = interpreter.close()

    companion object {
        const val SIZE = 320
        const val MAX = 25
        const val FILE = "household_det_lite0.tflite"
        const val LABELS = "models/coco_labels.txt"
        val INFO = ModelInfo(
            name = "efficientdet-lite0-coco",
            version = "tfhub-detection-1",
            sha256 = "33a3b622c7cac0762f96089353cd61495f3e993968d133af7871bfc2d5396704",
            license = "Apache-2.0 (TensorFlow Hub / litert-community); trained on COCO",
            source = "huggingface.co/litert-community/efficientdet/resolve/main/efficientdet_lite0_detection.tflite",
        )

        fun load(context: Context, registry: ModelRegistry): HouseholdDetector? = try {
            val labels = context.assets.open(LABELS).bufferedReader().readLines()
            registry.resolve(FILE, INFO)?.let { HouseholdDetector(Interpreter(it, Interpreter.Options().setNumThreads(SCENE_THREADS)), labels) }
                ?: null.also { Log.w(LOG_TAG, "detector $FILE missing or hash mismatch") }
        } catch (e: Throwable) {
            Log.w(LOG_TAG, "detector failed to load: ${e.message}")
            null
        }
    }
}

/**
 * Threads per scene model. Two each: they share the CPU with the defect model, audio capture and
 * the UI, and both run on the same scene thread one after the other. UNVERIFIED as the best value
 * on the iQOO Z10.
 */
internal const val SCENE_THREADS = 2
