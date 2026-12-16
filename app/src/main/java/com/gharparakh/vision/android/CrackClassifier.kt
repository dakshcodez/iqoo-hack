package com.gharparakh.vision.android

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.gpu.CompatibilityList
import org.tensorflow.lite.gpu.GpuDelegate
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.security.MessageDigest

/**
 * LiteRT wrapper for the crack patch classifier from ml/vision/train_crack_classifier.py:
 * input float32 [1, 224, 224, 3] RGB in 0..255, output float32 [1, 1] probability of a crack.
 *
 * Backends: GPU delegate when the phone reports it compatible, else CPU (XNNPACK). [backend]
 * reports what actually loaded, so telemetry and the About screen never claim more than ran.
 * NPU is not attempted here (CLAUDE.md rule 3); it plugs in behind the shared ModelRunner later.
 */
class CrackClassifier private constructor(
    private val interpreter: Interpreter,
    private val gpu: GpuDelegate?,
    val backend: String,
    val modelName: String,
    val modelVersion: String,
    val sha256: String,
) : AutoCloseable {
    private val input: ByteBuffer = ByteBuffer.allocateDirect(SIZE * SIZE * 3 * 4).order(ByteOrder.nativeOrder())
    private val output = Array(1) { FloatArray(1) }
    private val pixels = IntArray(SIZE * SIZE)

    /** Probability of a crack in [patch], which is scaled to 224x224 if needed. */
    fun classify(patch: Bitmap): Float {
        val p = if (patch.width == SIZE && patch.height == SIZE) patch else Bitmap.createScaledBitmap(patch, SIZE, SIZE, true)
        p.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
        if (p !== patch) p.recycle()
        input.rewind()
        for (px in pixels) {
            input.putFloat(((px shr 16) and 0xff).toFloat())
            input.putFloat(((px shr 8) and 0xff).toFloat())
            input.putFloat((px and 0xff).toFloat())
        }
        input.rewind()
        interpreter.run(input, output)
        return output[0][0]
    }

    override fun close() {
        interpreter.close()
        gpu?.close()
    }

    companion object {
        const val SIZE = 224
        const val ASSET = "models/crack_mnv3s_fp16.tflite"
        private const val TAG = "GharParakh"

        /** Loads the model from assets, or returns null if it is not shipped yet. */
        fun load(context: Context, useGpu: Boolean = true, threads: Int = 4, asset: String = ASSET, version: String = "unknown"): CrackClassifier? {
            val buffer = try {
                mapAsset(context, asset)
            } catch (e: Exception) {
                Log.w(TAG, "crack model $asset not available: ${e.message}")
                return null
            }
            val sha = sha256(buffer)
            if (useGpu) {
                try {
                    if (CompatibilityList().isDelegateSupportedOnThisDevice) {
                        val delegate = GpuDelegate()
                        val interp = Interpreter(buffer, Interpreter.Options().addDelegate(delegate))
                        return CrackClassifier(interp, delegate, "GPU", "crack-mnv3s", version, sha)
                    }
                } catch (e: Throwable) {
                    Log.w(TAG, "GPU delegate failed, using CPU: ${e.message}")
                }
            }
            val interp = Interpreter(buffer, Interpreter.Options().setNumThreads(threads).setUseXNNPACK(true))
            return CrackClassifier(interp, null, "CPU", "crack-mnv3s", version, sha)
        }

        private fun mapAsset(context: Context, asset: String): MappedByteBuffer {
            context.assets.openFd(asset).use { fd ->
                FileInputStream(fd.fileDescriptor).use { s ->
                    return s.channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
                }
            }
        }

        private fun sha256(b: ByteBuffer): String {
            val md = MessageDigest.getInstance("SHA-256")
            md.update(b.duplicate().apply { rewind() })
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
