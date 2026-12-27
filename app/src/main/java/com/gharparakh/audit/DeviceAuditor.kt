package com.gharparakh.audit

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.nfc.NfcAdapter
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.biometric.BiometricManager
import com.gharparakh.BuildConfig
import com.gharparakh.ml.Backend
import com.gharparakh.ml.ModelRegistry
import com.gharparakh.promise.android.OfflineOcrEngine
import com.gharparakh.tap.android.TapModelStore
import com.gharparakh.telemetry.LOG_TAG
import com.gharparakh.telemetry.Telemetry
import com.gharparakh.vision.android.CrackClassifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.currentCoroutineContext

enum class SectionState { PENDING, RUNNING, DONE, FAILED }

/**
 * Reads and measures what this phone can do (ARCHITECTURE.md section 9). Everything here runs on
 * the phone; nothing is estimated. Each section catches its own failure and keeps what it measured
 * before failing, so one missing API never hides the rest.
 */
class DeviceAuditor(
    private val context: Context,
    private val models: ModelRegistry,
    private val telemetry: Telemetry,
) {

    suspend fun run(micAllowed: Boolean, onState: (AuditSectionId, SectionState) -> Unit): AuditReport {
        val started = ZonedDateTime.now()
        val t0 = SystemClock.elapsedRealtime()
        val batteryAtStart = telemetry.batteryTemperatureC()
        val sections = AuditSectionId.entries.map { id ->
            onState(id, SectionState.RUNNING)
            val items = mutableListOf<AuditItem>()
            val error = try {
                when (id) {
                    AuditSectionId.DEVICE -> device(items)
                    AuditSectionId.CAMERA -> camera(items)
                    AuditSectionId.SENSORS -> withContext(Dispatchers.IO) { sensors(items) }
                    AuditSectionId.AUDIO -> withContext(Dispatchers.IO) { audio(items, micAllowed) }
                    AuditSectionId.HAPTICS -> haptics(items)
                    AuditSectionId.NFC -> nfc(items)
                    AuditSectionId.CONNECTIVITY -> connectivity(items)
                    AuditSectionId.KEYSTORE -> withContext(Dispatchers.IO) { keystore(items) }
                    AuditSectionId.ML -> withContext(Dispatchers.Default) { ml(items) }
                    AuditSectionId.THERMAL -> thermal(items, batteryAtStart)
                }
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.w(LOG_TAG, "audit section ${id.id} failed", e)
                "${e.javaClass.simpleName}: ${e.message}"
            }
            onState(id, if (error == null) SectionState.DONE else SectionState.FAILED)
            AuditSection(id.id, id.title, items.toList(), error)
        }
        return AuditReport(
            app = "GharParakh ${BuildConfig.VERSION_NAME} (${BuildConfig.BUILD_TYPE})",
            device = "${Build.MANUFACTURER} ${Build.MODEL}",
            startedAt = started.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
            durationMs = SystemClock.elapsedRealtime() - t0,
            sections = sections,
        )
    }

    /** Writes `audit-<model>-<timestamp>.json` and `.md` to the app's external files dir, for adb pull. Returns the JSON file. */
    fun save(report: AuditReport): File {
        val dir = context.getExternalFilesDir("audit") ?: File(context.filesDir, "audit")
        dir.mkdirs()
        val stamp = ZonedDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
        val base = AuditFormat.fileBaseName(Build.MODEL, stamp)
        val json = File(dir, "$base.json")
        json.writeText(AuditFormat.toJson(report))
        File(dir, "$base.md").writeText(AuditFormat.toMarkdown(report))
        return json
    }

    // --- Device ---------------------------------------------------------------------------------

    private fun device(items: MutableList<AuditItem>) {
        items += AuditItem("manufacturer", Build.MANUFACTURER)
        items += AuditItem("model", Build.MODEL)
        items += AuditItem("device", Build.DEVICE)
        items += AuditItem("android", "${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
        items += AuditItem("security patch", Build.VERSION.SECURITY_PATCH)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            items += AuditItem("SoC", "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}")
        } else {
            items += AuditItem("SoC", "n/a", "Build.SOC_MODEL needs API 31")
        }
        items += AuditItem("hardware / board", "${Build.HARDWARE} / ${Build.BOARD}")
        items += AuditItem("ABIs", Build.SUPPORTED_ABIS.joinToString())
        items += AuditItem("CPU cores", Runtime.getRuntime().availableProcessors().toString())
        val am = context.getSystemService(ActivityManager::class.java)
        val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        items += AuditItem("total RAM", "${mem.totalMem / MIB} MiB")
        items += AuditItem("available RAM", "${mem.availMem / MIB} MiB", "at the time of the audit")
        items += AuditItem("low RAM device", am.isLowRamDevice.toString())
        items += AuditItem("app heap limit", "${am.memoryClass} MiB (large heap ${am.largeMemoryClass} MiB)")
    }

    // --- Camera ---------------------------------------------------------------------------------

    private fun camera(items: MutableList<AuditItem>) {
        val cm = context.getSystemService(CameraManager::class.java)
        val ids = cm.cameraIdList
        items += AuditItem("logical camera IDs", ids.joinToString().ifEmpty { "none" })
        for (id in ids) {
            val chars = cm.getCameraCharacteristics(id)
            describeCamera(items, "camera $id", chars)
            val physical = chars.physicalCameraIds
            if (physical.isNotEmpty()) {
                items += AuditItem("camera $id physical IDs", physical.joinToString())
                for (pid in physical) {
                    runCatching { cm.getCameraCharacteristics(pid) }
                        .onSuccess { describeCamera(items, "camera $id → physical $pid", it) }
                        .onFailure { items += AuditItem("camera $id → physical $pid", "unreadable", it.message) }
                }
            }
        }
    }

    private fun describeCamera(items: MutableList<AuditItem>, label: String, c: CameraCharacteristics) {
        val facing = when (c.get(CameraCharacteristics.LENS_FACING)) {
            CameraCharacteristics.LENS_FACING_BACK -> "back"
            CameraCharacteristics.LENS_FACING_FRONT -> "front"
            CameraCharacteristics.LENS_FACING_EXTERNAL -> "external"
            else -> "unknown"
        }
        val level = when (c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
            else -> "unknown"
        }
        val logical = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
            ?.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA) == true
        items += AuditItem("$label facing", facing, "hardware level $level" + if (logical) ", logical multi-camera" else "")
        val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        fun maxSize(format: Int) = map?.getOutputSizes(format)?.maxByOrNull { it.width.toLong() * it.height }
            ?.let { "${it.width}x${it.height}" } ?: "none"
        items += AuditItem("$label max YUV", maxSize(ImageFormat.YUV_420_888))
        items += AuditItem("$label max JPEG", maxSize(ImageFormat.JPEG))
        val fps = c.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?.joinToString { "[${it.lower},${it.upper}]" } ?: "none"
        items += AuditItem("$label AE fps ranges", fps)
        c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.let { f ->
            items += AuditItem("$label focal lengths", f.joinToString { AuditFormat.num(it.toDouble(), 2) + " mm" })
        }
        items += AuditItem("$label flash", (c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true).toString())
    }

    // --- Sensors --------------------------------------------------------------------------------

    private suspend fun sensors(items: MutableList<AuditItem>) {
        val sm = context.getSystemService(SensorManager::class.java)
        for (s in sm.getSensorList(Sensor.TYPE_ALL)) {
            items += AuditItem(
                s.name,
                "${s.stringType}, ${s.vendor}",
                "minDelay ${s.minDelay} µs, maxDelay ${s.maxDelay} µs" + if (s.isWakeUpSensor) ", wake-up" else "",
            )
        }
        val thread = HandlerThread("audit-sensors").apply { start() }
        try {
            val handler = Handler(thread.looper)
            for ((type, name) in RATE_SENSORS) {
                val sensor = sm.getDefaultSensor(type)
                if (sensor == null) {
                    items += AuditItem("measured $name rate", "no sensor")
                    continue
                }
                val count = AtomicInteger()
                val first = AtomicLong(0)
                val last = AtomicLong(0)
                val listener = object : SensorEventListener {
                    override fun onSensorChanged(event: SensorEvent) {
                        if (count.getAndIncrement() == 0) first.set(event.timestamp)
                        last.set(event.timestamp)
                    }
                    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
                }
                val registered = sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_FASTEST, handler)
                if (!registered) {
                    items += AuditItem("measured $name rate", "listener refused")
                    continue
                }
                try {
                    delay(RATE_WINDOW_MS)
                } finally {
                    sm.unregisterListener(listener)
                }
                val n = count.get()
                val hz = AuditFormat.rateHz(n, first.get(), last.get())
                val nominal = if (sensor.minDelay > 0) ", minDelay allows ${AuditFormat.num(1e6 / sensor.minDelay, 0)} Hz" else ""
                items += AuditItem(
                    "measured $name rate",
                    hz?.let { "${AuditFormat.num(it)} Hz" } ?: "n/a",
                    "$n events in ${RATE_WINDOW_MS / 1000} s at SENSOR_DELAY_FASTEST$nominal",
                )
            }
        } finally {
            thread.quitSafely()
        }
    }

    // --- Audio ----------------------------------------------------------------------------------

    @SuppressLint("MissingPermission") // only called after the caller checked RECORD_AUDIO
    private suspend fun audio(items: MutableList<AuditItem>, micAllowed: Boolean) {
        val am = context.getSystemService(AudioManager::class.java)
        val unprocessed = am.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        items += AuditItem("UNPROCESSED source supported", unprocessed.toString(), "AudioManager property")
        items += AuditItem("output sample rate", am.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.let { "$it Hz" } ?: "n/a")
        items += AuditItem("output frames per buffer", am.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER) ?: "n/a")
        val rates = CAPTURE_RATES.filter {
            AudioRecord.getMinBufferSize(it, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT) > 0
        }
        audioDevices(items, am)
        items += AuditItem("capture rates accepted", rates.joinToString { "$it" }, "mono 16-bit, by getMinBufferSize; not recorded at each")
        if (!micAllowed) {
            items += AuditItem("noise floor", "n/a", "microphone permission not granted")
            return
        }
        val sources = buildList {
            if (unprocessed) add(MediaRecorder.AudioSource.UNPROCESSED to "UNPROCESSED")
            add(MediaRecorder.AudioSource.VOICE_RECOGNITION to "VOICE_RECOGNITION")
        }
        for ((source, sourceName) in sources) {
            val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (minBuf <= 0) {
                items += AuditItem("noise floor", "n/a", "48 kHz mono capture not supported")
                return
            }
            val rec = try {
                AudioRecord(source, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, SAMPLE_RATE / 5 * 2))
            } catch (e: Exception) {
                items += AuditItem("recorder ($sourceName)", "failed", e.message)
                continue
            }
            try {
                if (rec.state != AudioRecord.STATE_INITIALIZED) {
                    items += AuditItem("recorder ($sourceName)", "not initialised")
                    continue
                }
                val samples = ShortArray(SAMPLE_RATE * NOISE_SECONDS)
                rec.startRecording()
                var filled = 0
                while (filled < samples.size) {
                    currentCoroutineContext().ensureActive()
                    val n = rec.read(samples, filled, minOf(4096, samples.size - filled))
                    if (n < 0) break
                    filled += n
                }
                rec.stop()
                var firstNonZero = -1
                for (i in 0 until filled) if (samples[i].toInt() != 0) { firstNonZero = i; break }
                items += AuditItem(
                    "start-up silence ($sourceName)",
                    if (firstNonZero < 0) "whole recording" else "${firstNonZero * 1000L / SAMPLE_RATE} ms",
                    "digital zeros before the first non-zero sample",
                )
                if (firstNonZero < 0 || firstNonZero >= filled - SAMPLE_RATE) {
                    items += AuditItem("recorder ($sourceName)", "muted", "no usable audio in ${NOISE_SECONDS} s; trying the next source")
                    continue
                }
                // The first second can be muted or hold a start-up transient: on the iQOO Z10 the
                // UNPROCESSED stream returned digital zeros for at least its first 2 s. Skip the
                // first second, or the zeros plus 250 ms if they last longer, so they never reach
                // the RMS. At least 750 ms of audio is left (checked above).
                val skip = minOf(filled, maxOf(SAMPLE_RATE * NOISE_SKIP_SECONDS, firstNonZero + SAMPLE_RATE / 4))
                items += AuditItem("noise floor source", sourceName, "actual rate ${rec.sampleRate} Hz")
                items += AuditItem(
                    "noise floor (RMS)",
                    "${AuditFormat.num(AuditFormat.rmsDbfs(samples, skip, filled))} dBFS",
                    "${filled - skip} samples after skipping ${skip * 1000L / SAMPLE_RATE} ms; depends on the room",
                )
                items += AuditItem("peak", "${AuditFormat.num(AuditFormat.peakDbfs(samples, skip, filled))} dBFS")
                return
            } finally {
                rec.release()
            }
        }
        items += AuditItem("noise floor", "n/a", "no audio source could record")
    }

    // --- Haptics --------------------------------------------------------------------------------

    private fun haptics(items: MutableList<AuditItem>) {
        val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        }
        if (vibrator == null || !vibrator.hasVibrator()) {
            items += AuditItem("vibrator", "none")
            return
        }
        items += AuditItem("vibrator", "present")
        items += AuditItem("amplitude control", vibrator.hasAmplitudeControl().toString())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            for ((primitive, name) in primitives()) {
                items += AuditItem("primitive $name", vibrator.areAllPrimitivesSupported(primitive).toString())
            }
            val effects = vibrator.areEffectsSupported(*EFFECTS.map { it.first }.toIntArray())
            EFFECTS.forEachIndexed { i, (_, name) ->
                val v = when (effects[i]) {
                    Vibrator.VIBRATION_EFFECT_SUPPORT_YES -> "yes"
                    Vibrator.VIBRATION_EFFECT_SUPPORT_NO -> "no"
                    else -> "unknown"
                }
                items += AuditItem("effect $name", v)
            }
        } else {
            items += AuditItem("composition primitives", "n/a", "needs API 30")
        }
    }

    // --- NFC ------------------------------------------------------------------------------------

    /**
     * Built-in microphones and speakers as the system lists them, for the dual-microphone and stereo
     * speaker claims. Listing a device is not a measurement of it; positions are what the vendor reports.
     */
    private fun audioDevices(items: MutableList<AuditItem>, am: AudioManager) {
        val inputs = am.getDevices(AudioManager.GET_DEVICES_INPUTS).filter { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
        items += AuditItem("built-in mic devices", inputs.size.toString(), "AudioDeviceInfo TYPE_BUILTIN_MIC; one device can hold several capsules")
        inputs.forEach { d ->
            items += AuditItem(
                "mic ${d.id} (${d.address.ifBlank { "-" }})",
                "channels ${d.channelCounts.joinToString().ifEmpty { "any" }}",
                "rates ${d.sampleRates.joinToString().ifEmpty { "any" }}",
            )
        }
        runCatching { am.microphones }.onSuccess { mics ->
            items += AuditItem("microphones (MicrophoneInfo)", mics.size.toString(), "AudioManager.getMicrophones")
            mics.forEach { m ->
                val pos = m.position
                val location = when (m.location) {
                    android.media.MicrophoneInfo.LOCATION_MAINBODY -> "main body"
                    android.media.MicrophoneInfo.LOCATION_MAINBODY_MOVABLE -> "movable"
                    android.media.MicrophoneInfo.LOCATION_PERIPHERAL -> "peripheral"
                    else -> "unknown"
                }
                items += AuditItem(
                    "mic ${m.id}",
                    "$location, ${m.description}",
                    if (pos == android.media.MicrophoneInfo.POSITION_UNKNOWN) "position not reported"
                    else "position x=${AuditFormat.num(pos.x.toDouble(), 3)} y=${AuditFormat.num(pos.y.toDouble(), 3)} z=${AuditFormat.num(pos.z.toDouble(), 3)} m",
                )
            }
        }.onFailure { items += AuditItem("microphones (MicrophoneInfo)", "unreadable", it.message) }
        val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val speakers = outputs.filter { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER || it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE }
        items += AuditItem(
            "built-in speaker outputs",
            speakers.size.toString(),
            "channels ${speakers.flatMap { it.channelCounts.toList() }.distinct().joinToString().ifEmpty { "any" }}; stereo playback is not proof of two drivers",
        )
        items += AuditItem("earpiece", outputs.any { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }.toString())
    }

    // --- Connectivity ---------------------------------------------------------------------------

    /** Feature flags only. The inspection flow uses none of these radios; this is for the Final audit. */
    private fun connectivity(items: MutableList<AuditItem>) {
        val pm = context.packageManager
        listOf(
            PackageManager.FEATURE_WIFI to "Wi-Fi",
            PackageManager.FEATURE_WIFI_DIRECT to "Wi-Fi Direct",
            PackageManager.FEATURE_WIFI_AWARE to "Wi-Fi Aware",
            PackageManager.FEATURE_BLUETOOTH to "Bluetooth",
            PackageManager.FEATURE_BLUETOOTH_LE to "Bluetooth LE",
            PackageManager.FEATURE_LOCATION_GPS to "GPS",
            PackageManager.FEATURE_SENSOR_COMPASS to "compass",
            PackageManager.FEATURE_SENSOR_GYROSCOPE to "gyroscope",
            PackageManager.FEATURE_CAMERA_AR to "camera AR",
            "android.hardware.uwb" to "UWB",
            PackageManager.FEATURE_NFC_HOST_CARD_EMULATION to "NFC card emulation",
        ).forEach { (feature, name) -> items += AuditItem(name, pm.hasSystemFeature(feature).toString(), feature) }
    }

    private fun nfc(items: MutableList<AuditItem>) {
        val feature = context.packageManager.hasSystemFeature(PackageManager.FEATURE_NFC)
        items += AuditItem("FEATURE_NFC", feature.toString())
        val adapter = NfcAdapter.getDefaultAdapter(context)
        items += AuditItem("adapter", if (adapter == null) "none" else "present")
        if (adapter != null) items += AuditItem("enabled", adapter.isEnabled.toString())
    }

    // --- Biometric and Keystore -----------------------------------------------------------------

    private fun keystore(items: MutableList<AuditItem>) {
        val bm = BiometricManager.from(context)
        items += AuditItem("canAuthenticate(BIOMETRIC_STRONG)", biometricResult(bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)))
        items += AuditItem("canAuthenticate(BIOMETRIC_WEAK)", biometricResult(bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK)))
        val strongBox = context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
        items += AuditItem("FEATURE_STRONGBOX_KEYSTORE", strongBox.toString())
        probeKey(items, strongBox = false)
        if (strongBox) probeKey(items, strongBox = true)
    }

    /**
     * Generates a throwaway P-256 key with no auth requirement under [PROBE_ALIAS], reads where it
     * lives, times generation and signing, and deletes it. The report signing key is never touched.
     */
    private fun probeKey(items: MutableList<AuditItem>, strongBox: Boolean) {
        val label = if (strongBox) "StrongBox key" else "default key"
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        if (ks.containsAlias(PROBE_ALIAS)) ks.deleteEntry(PROBE_ALIAS)
        try {
            val spec = KeyGenParameterSpec.Builder(PROBE_ALIAS, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setIsStrongBoxBacked(strongBox)
                .build()
            val kpg = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEYSTORE)
            kpg.initialize(spec)
            val g0 = System.nanoTime()
            val pair = try {
                kpg.generateKeyPair()
            } catch (e: Exception) {
                items += AuditItem("$label generation", "failed", "${e.javaClass.simpleName}: ${e.message}")
                return
            }
            val genMs = (System.nanoTime() - g0) / 1e6
            items += AuditItem("$label generation", "${AuditFormat.num(genMs)} ms", "EC P-256, no user auth, one run")
            val info = KeyFactory.getInstance(pair.private.algorithm, ANDROID_KEYSTORE)
                .getKeySpec(pair.private, KeyInfo::class.java)
            val level = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                when (info.securityLevel) {
                    KeyProperties.SECURITY_LEVEL_SOFTWARE -> "SOFTWARE"
                    KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> "TRUSTED_ENVIRONMENT (TEE)"
                    KeyProperties.SECURITY_LEVEL_STRONGBOX -> "STRONGBOX"
                    KeyProperties.SECURITY_LEVEL_UNKNOWN_SECURE -> "UNKNOWN_SECURE"
                    else -> "UNKNOWN"
                }
            } else {
                @Suppress("DEPRECATION")
                if (info.isInsideSecureHardware) "secure hardware (TEE or StrongBox)" else "software"
            }
            items += AuditItem("$label security level", level, "from KeyInfo")
            val message = ByteArray(32) { it.toByte() }
            val times = mutableListOf<Double>()
            var signature = ByteArray(0)
            repeat(SIGN_RUNS) {
                val s0 = System.nanoTime()
                signature = Signature.getInstance("SHA256withECDSA").run {
                    initSign(pair.private)
                    update(message)
                    sign()
                }
                times += (System.nanoTime() - s0) / 1e6
            }
            val verified = Signature.getInstance("SHA256withECDSA").run {
                initVerify(pair.public)
                update(message)
                verify(signature)
            }
            items += AuditItem("$label first sign", "${AuditFormat.num(times.first())} ms", "SHA256withECDSA over 32 bytes")
            items += AuditItem(
                "$label sign median",
                "${AuditFormat.num(AuditFormat.median(times.drop(1)))} ms",
                "median of runs 2 to $SIGN_RUNS; signature verifies: $verified",
            )
        } finally {
            try { ks.deleteEntry(PROBE_ALIAS) } catch (_: Exception) {}
        }
    }

    private fun biometricResult(code: Int): String = when (code) {
        BiometricManager.BIOMETRIC_SUCCESS -> "SUCCESS"
        BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> "ERROR_NO_HARDWARE"
        BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE -> "ERROR_HW_UNAVAILABLE"
        BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> "ERROR_NONE_ENROLLED"
        BiometricManager.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED -> "ERROR_SECURITY_UPDATE_REQUIRED"
        BiometricManager.BIOMETRIC_ERROR_UNSUPPORTED -> "ERROR_UNSUPPORTED"
        BiometricManager.BIOMETRIC_STATUS_UNKNOWN -> "STATUS_UNKNOWN"
        else -> "code $code"
    }

    // --- ML -------------------------------------------------------------------------------------

    private suspend fun ml(items: MutableList<AuditItem>) {
        val tap = TapModelStore.load(context)
        // The model's own name and version: a class name is renamed by R8 in release builds.
        items += AuditItem("tap classifier", "${tap.modelName} ${tap.modelVersion}", "text model, not LiteRT; not timed")
        val ocr = runCatching { context.assets.openFd(OfflineOcrEngine.TRAINEDDATA_ASSET).use { it.length } }.getOrNull()
        items += AuditItem(
            "OCR engine",
            if (ocr != null) "Tesseract (tessdata_fast eng), ${ocr / 1024} KiB" else "traineddata missing",
            "CPU; loaded only while PromiseCheck or FixtureCheck reads text; not timed here",
        )
        items += AuditItem("crack model requested backend", Backend.CPU.name)
        val clf = CrackClassifier.load(models, Backend.CPU)
        if (clf == null) {
            items += AuditItem("crack model", "not loaded", "file missing or hash mismatch")
            return
        }
        clf.use { model ->
            items += AuditItem("crack model", "${model.info.name} ${model.info.version}")
            items += AuditItem("crack model actual backend", model.backend.name, "what compiled, not what was requested")
            val input = ByteBuffer.allocateDirect(CrackClassifier.SIZE * CrackClassifier.SIZE * 3 * 4).order(ByteOrder.nativeOrder())
            val fb = input.asFloatBuffer()
            for (i in 0 until fb.capacity()) fb.put(i, ((i * 31) % 256).toFloat()) // fixed pattern, not a real photo
            // Room for the 1-output crack model and the 3-class ok/crack/damp model alike.
            val output = ByteBuffer.allocateDirect(4 * MAX_OUTPUTS).order(ByteOrder.nativeOrder())
            repeat(ML_WARMUP) { model.run(listOf(input), listOf(output)) }
            val wall = mutableListOf<Double>()
            val native = mutableListOf<Double>()
            repeat(ML_RUNS) {
                currentCoroutineContext().ensureActive()
                val t = System.nanoTime()
                model.run(listOf(input), listOf(output))
                wall += (System.nanoTime() - t) / 1e6
                native += model.lastInferenceMs
            }
            items += AuditItem(
                "crack model median (wall)",
                "${AuditFormat.num(AuditFormat.median(wall), 2)} ms",
                "$ML_RUNS runs after $ML_WARMUP warm-up, 224x224 input; min ${AuditFormat.num(wall.min(), 2)}, max ${AuditFormat.num(wall.max(), 2)}",
            )
            items += AuditItem("crack model median (LiteRT native)", "${AuditFormat.num(AuditFormat.median(native), 2)} ms", "as LiteRT reports it")
        }
        items += AuditItem("GPU", "not attempted", "litert-gpu is not on the classpath; UNVERIFIED")
        items += AuditItem("NPU", "not attempted", "never claimed until measured (CLAUDE.md rule 3); UNVERIFIED")
    }

    // --- Thermal --------------------------------------------------------------------------------

    private fun thermal(items: MutableList<AuditItem>, batteryAtStart: Float?) {
        val pm = context.getSystemService(PowerManager::class.java)
        val status = when (pm.currentThermalStatus) {
            PowerManager.THERMAL_STATUS_NONE -> "NONE"
            PowerManager.THERMAL_STATUS_LIGHT -> "LIGHT"
            PowerManager.THERMAL_STATUS_MODERATE -> "MODERATE"
            PowerManager.THERMAL_STATUS_SEVERE -> "SEVERE"
            PowerManager.THERMAL_STATUS_CRITICAL -> "CRITICAL"
            PowerManager.THERMAL_STATUS_EMERGENCY -> "EMERGENCY"
            PowerManager.THERMAL_STATUS_SHUTDOWN -> "SHUTDOWN"
            else -> "unknown"
        }
        items += AuditItem("thermal status", status, "at the end of the audit")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            items += AuditItem("thermal headroom (10 s)", telemetry.thermalHeadroom(10)?.let { AuditFormat.num(it.toDouble(), 3) } ?: "unsupported", "1.0 means throttling")
        } else {
            items += AuditItem("thermal headroom (10 s)", "n/a", "needs API 30")
        }
        items += AuditItem("battery temperature at start", batteryAtStart?.let { "${AuditFormat.num(it.toDouble())} °C" } ?: "n/a")
        items += AuditItem("battery temperature at end", telemetry.batteryTemperatureC()?.let { "${AuditFormat.num(it.toDouble())} °C" } ?: "n/a")
        items += AuditItem("battery level", telemetry.batteryPercent()?.let { "$it %" } ?: "n/a")
        items += AuditItem("5-minute Live Scan run", "not measured here", "UNVERIFIED until a Live Scan soak is logged")
    }

    private companion object {
        const val MIB = 1024L * 1024L
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        /** Throwaway probe key; deliberately different from any report signing alias. */
        const val PROBE_ALIAS = "audit-probe"
        const val SIGN_RUNS = 6
        const val SAMPLE_RATE = 48_000
        const val NOISE_SECONDS = 5
        const val NOISE_SKIP_SECONDS = 1
        const val RATE_WINDOW_MS = 5_000L
        const val ML_WARMUP = 3
        const val ML_RUNS = 20
        const val MAX_OUTPUTS = 8
        val CAPTURE_RATES = listOf(8_000, 16_000, 22_050, 44_100, 48_000, 96_000)
        val RATE_SENSORS = listOf(
            Sensor.TYPE_ACCELEROMETER to "accelerometer",
            Sensor.TYPE_GYROSCOPE to "gyroscope",
            Sensor.TYPE_ROTATION_VECTOR to "rotation vector",
        )

        /** VibrationEffect.Composition is API 30 (THUD is API 31); only read it behind the SDK check. */
        @RequiresApi(Build.VERSION_CODES.R)
        fun primitives() = buildList {
            add(VibrationEffect.Composition.PRIMITIVE_CLICK to "CLICK")
            add(VibrationEffect.Composition.PRIMITIVE_TICK to "TICK")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(VibrationEffect.Composition.PRIMITIVE_THUD to "THUD")
        }

        val EFFECTS = listOf(
            VibrationEffect.EFFECT_CLICK to "EFFECT_CLICK",
            VibrationEffect.EFFECT_TICK to "EFFECT_TICK",
            VibrationEffect.EFFECT_HEAVY_CLICK to "EFFECT_HEAVY_CLICK",
        )
    }
}
