package com.gharparakh.voice.android

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.gharparakh.data.Hashing
import com.gharparakh.ml.ModelInfo
import com.gharparakh.telemetry.LOG_TAG
import com.gharparakh.telemetry.LatencyTracker
import com.gharparakh.voice.LlmEngine
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors

/**
 * The VoiceGuide LLM: Qwen3-0.6B (Apache-2.0), int4 weights, as a LiteRT-LM file.
 * Not in the APK. It is a one-time model pack pushed to
 * /sdcard/Android/data/com.gharparakh/files/models/ (CLAUDE.md "Models").
 */
object VoiceLlmModel {
    const val FILE_NAME = "Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm"

    /** Context window for one exchange (prompt plus output). UNVERIFIED as the best value on the iQOO. */
    const val MAX_NUM_TOKENS = 2048
    val INFO = ModelInfo(
        name = "qwen3-0.6b-int4",
        version = "litert-community 2026-10-31",
        sha256 = "bf1aba9ce8d963124407353c6aa4cbf72eba78db21ae133de983eac672ce83e0",
        license = "Apache-2.0",
        source = "https://huggingface.co/litert-community/Qwen3-0.6B",
    )

    fun packFile(context: Context): File? = context.getExternalFilesDir("models")?.let { File(it, FILE_NAME) }
}

/** Result of looking for the model pack. */
sealed interface ModelPackStatus {
    data object Checking : ModelPackStatus
    data class Missing(val expectedPath: String) : ModelPackStatus
    data class HashMismatch(val path: String) : ModelPackStatus
    data class Ready(val file: File, val hashMs: Long) : ModelPackStatus
}

/**
 * Finds the model pack and checks its SHA-256 before anything loads it. Hashing ~340 MB takes
 * seconds, so the result is remembered for the process while the file's size and date are unchanged.
 */
object ModelPackChecker {
    private var verified: Triple<String, Long, Long>? = null

    @Synchronized
    fun check(context: Context): ModelPackStatus {
        val file = VoiceLlmModel.packFile(context)
            ?: return ModelPackStatus.Missing("/sdcard/Android/data/${context.packageName}/files/models/${VoiceLlmModel.FILE_NAME}")
        if (!file.exists()) return ModelPackStatus.Missing(file.absolutePath)
        val key = Triple(file.absolutePath, file.length(), file.lastModified())
        if (verified == key) return ModelPackStatus.Ready(file, 0)
        val start = SystemClock.elapsedRealtime()
        val hash = Hashing.sha256Hex(file)
        val ms = SystemClock.elapsedRealtime() - start
        Log.i(LOG_TAG, "voice llm pack sha256 checked in ${ms}ms")
        if (!hash.equals(VoiceLlmModel.INFO.sha256, ignoreCase = true)) {
            Log.w(LOG_TAG, "voice llm pack hash mismatch: $hash")
            return ModelPackStatus.HashMismatch(file.absolutePath)
        }
        verified = key
        return ModelPackStatus.Ready(file, ms)
    }

    /** Records [file] as checked, for a pack whose bytes were just hashed during an in-app import. */
    @Synchronized
    fun markVerified(file: File) {
        verified = Triple(file.absolutePath, file.length(), file.lastModified())
    }
}

/**
 * [LlmEngine] on LiteRT-LM, CPU backend. Everything runs on one dedicated thread (ARCHITECTURE.md 4):
 * the model loads on first use and is closed after [idleUnloadMs] without a request, so its
 * memory is only held while the inspector is talking to the app.
 *
 * Only CPU is requested and reported. GPU and NPU are not tried until measured (CLAUDE.md rule 3).
 */
class LiteRtLmEngine(
    private val modelFile: File,
    private val cacheDir: File,
    private val idleUnloadMs: Long = 90_000,
) : LlmEngine {

    override val label: String = "${VoiceLlmModel.INFO.name} (CPU)"

    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "voice-llm").apply { isDaemon = true } }
    private val dispatcher = executor.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private var engine: Engine? = null
    private var idleJob: Job? = null

    val generateLatency = LatencyTracker("voice-llm-generate")

    /** Milliseconds the last model load took, or null if it has not loaded in this session. */
    @Volatile var lastLoadMs: Long? = null
        private set

    @Volatile var loaded: Boolean = false
        private set

    override suspend fun generate(system: String, user: String, maxOutputTokens: Int): String = withContext(dispatcher) {
        idleJob?.cancel()
        try {
            val e = engine ?: load()
            val config = ConversationConfig(
                systemInstruction = Contents.of(system),
                // Near-greedy: the parser wants the most likely JSON, not variety.
                samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 0.1, seed = 0),
                // Qwen3 thinks before answering unless told not to; thinking would blow the latency budget.
                extraContext = mapOf("enable_thinking" to false),
                maxOutputToken = maxOutputTokens,
            )
            generateLatency.measure {
                e.createConversation(config).use { conversation ->
                    val reply = conversation.sendMessage(user)
                    reply.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }
                }
            }.also { Log.i(LOG_TAG, "voice llm generate ${"%.0f".format(generateLatency.lastMs)}ms, ${it.length} chars") }
        } finally {
            scheduleUnload()
        }
    }

    /** Loads now (for a "warm up" button) so the first spoken command does not pay for it. */
    suspend fun warmUp() = withContext(dispatcher) {
        if (engine == null) load()
        scheduleUnload()
    }

    private fun load(): Engine {
        val start = SystemClock.elapsedRealtime()
        val e = Engine(
            EngineConfig(
                modelPath = modelFile.absolutePath,
                backend = Backend.CPU(),
                // Bounds the KV cache: a command is about 300 tokens of prompt plus 96 out, and the
                // summary at most a few hundred more. The model's own default is larger.
                maxNumTokens = VoiceLlmModel.MAX_NUM_TOKENS,
                cacheDir = cacheDir.absolutePath,
            ),
        )
        e.initialize()
        lastLoadMs = SystemClock.elapsedRealtime() - start
        Log.i(LOG_TAG, "voice llm loaded in ${lastLoadMs}ms (CPU)")
        engine = e
        loaded = true
        return e
    }

    private fun scheduleUnload() {
        idleJob?.cancel()
        idleJob = scope.launch {
            delay(idleUnloadMs)
            unloadNow()
        }
    }

    private fun unloadNow() {
        val e = engine ?: return
        e.close()
        engine = null
        loaded = false
        Log.i(LOG_TAG, "voice llm unloaded after idle")
    }

    /** Frees the model and the thread. The engine cannot be used afterwards. */
    fun close() {
        scope.launch {
            idleJob?.cancel()
            unloadNow()
        }.invokeOnCompletion { executor.shutdown() }
    }
}
