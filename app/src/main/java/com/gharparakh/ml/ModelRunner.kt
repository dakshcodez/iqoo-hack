package com.gharparakh.ml

import java.nio.ByteBuffer

/** Where a model actually ran. Telemetry and the About screen show the actual backend, never the requested one. */
enum class Backend { CPU, GPU, NPU }

data class ModelInfo(
    val name: String,
    val version: String,
    /** Lowercase hex SHA-256 of the model file. */
    val sha256: String,
    val license: String,
    val source: String,
)

/**
 * A loaded model. Implementations wrap a runtime (LiteRT first) and one backend.
 * Inputs and outputs are direct ByteBuffers in the model's own tensor order and layout.
 *
 * Never claim NPU use unless [backend] reports NPU from a real run (CLAUDE.md rule 3).
 */
interface ModelRunner : AutoCloseable {
    val info: ModelInfo
    val backend: Backend
    fun run(inputs: List<ByteBuffer>, outputs: List<ByteBuffer>)
}

/** Opens a model on a requested backend. Implementations fall back NPU → GPU → CPU and report what they got. */
fun interface ModelLoader {
    fun load(modelFile: java.io.File, info: ModelInfo, preferred: Backend): ModelRunner
}
