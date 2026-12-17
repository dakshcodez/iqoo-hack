# Architecture

How GharParakh is built. `CLAUDE.md` covers the rules and priorities; this file covers the design. Keep it in step with the code: when a design changes, update this file in the same commit.

## 1. Overview

GharParakh is a single native Android app with no backend. Every sensor stream, model and report stays on the phone. A second copy of the same app, in Verifier mode, checks a signed report offline.

```
                 ┌──────────────────────────── Phone (offline) ────────────────────────────┐
 Camera ───────► │ vision/   detector + overlay ──┐                                          │
 Microphone ───► │ tap/      onset → features → classifier ──┤                               │
 IMU ──────────► │ geo/      level, flatness, crack width ──┼──► Finding ──► data/ (Room + files)
 QR room tag ──► │ roomtag/  room id ────────────────────────┤                    │          │
 Microphone ───► │ voice/    speech-to-text → intent parser / LLM ─┘              ▼          │
                 │                                              report/ build report.json   │
                 │                                                      │                   │
 Fingerprint ──► │                       BiometricPrompt → Keystore ECDSA signature         │
                 │                                                      │                   │
                 │                                     bundle (.gpr zip) + PDF               │
                 └──────────────────────────────────────────────────────┼───────────────────┘
                                                                        ▼
                                 share sheet / QR / Nearby ──► Verifier mode on a second phone
```

## 2. Stack

| Layer | Choice | Notes |
| --- | --- | --- |
| Language and UI | Kotlin, Jetpack Compose, Navigation Compose with type-safe routes | Single activity; dependencies come from a hand-written `AppContainer` |
| SDK levels | `minSdk 29`, `compileSdk 37.2`, `targetSdk 37` | Some paths branch on API 30+ (biometric key parameters, thermal headroom) |
| Build | Gradle (Kotlin DSL), version catalog | Single `:app` module |
| Persistence | Room (SQLite) for records; app-private files for media | No external storage until the user shares a report |
| Camera | CameraX (`Preview`, `ImageAnalysis`, `ImageCapture`) | Camera2 interop only if we need a specific physical lens |
| Audio | `AudioRecord`, 48 kHz mono PCM16 | `UNPROCESSED` source when supported, else `VOICE_RECOGNITION` |
| Sensors | `SensorManager`: `TYPE_ROTATION_VECTOR`, `TYPE_GRAVITY` | Standard rates; high rates are a bonus |
| On-device ML | LiteRT (TensorFlow Lite) behind a `ModelRunner` interface | CPU and GPU delegates now; Qualcomm NPU (QNN) delegate tried later |
| Geometry | OpenCV for Android (ArUco, homography, distance transform) | Apache-2.0 |
| Crypto | Android Keystore, `BiometricPrompt` with `CryptoObject` | ECDSA P-256, `SHA256withECDSA` |
| QR | ZXing core, or CameraX with ML Kit barcode if bundled offline | Room tags and the report hash |
| Peer transfer | Android share sheet first; Nearby Connections as a stretch | Wi-Fi Direct only if Nearby is not enough |

Libraries and models are recorded in `docs/licenses.md` before use.

## 3. Packages

```
app/src/main/java/com/gharparakh/
  App.kt, MainActivity.kt
  ui/          theme, navigation, shared components (big buttons, confidence chip, level bubble)
  inspect/     inspection setup, room hub, findings list, floor plan with pins, review screen
  vision/      camera pipeline, frame preprocessing, detector wrapper, temporal smoothing, overlay
  tap/         audio capture, ring buffer, onset detection, features, classifiers, spectrogram
  voice/       push-to-talk, speech-to-text engines, keyword parser, LLM intent parser, summary drafter
  geo/         level and tilt, flatness check, marker detection, crack width measurement
  roomtag/     RoomTagSource interface, QR room tags and printable sheet, tag payload codec (NFC source added for the Final)
  report/      report.json builder, media hashing, signer, bundle zip, PDF, verifier, sharing
  data/        Room entities, DAOs, repositories, media file store
  ml/          ModelRunner interface, LiteRT backends (CPU, GPU, NPU), model registry, model pack loader
  livescan/    Live Scan screen composing vision, tap and geo parts, telemetry panel
  telemetry/   fps, latency, memory, battery temperature, thermal status, back-off controller, CSV log
  audit/       device audit screen and report writer
```

Rules:
- Feature packages depend on `data/`, `ml/` and `telemetry/`, never on each other. Shared types such as `Finding` live in `data/`.
- Screens hold no business logic. Each has a `ViewModel` exposing `StateFlow` UI state.
- Hardware access (camera, mic, sensors, NFC, Keystore) sits behind small interfaces, so pure logic can be unit-tested on the JVM with recorded inputs.

## 4. Threading and lifecycle

| Work | Where |
| --- | --- |
| UI and Compose | Main thread |
| Camera analysis and vision inference | Single-thread executor given to `ImageAnalysis` (`STRATEGY_KEEP_ONLY_LATEST`) |
| Audio capture | Dedicated thread with `THREAD_PRIORITY_URGENT_AUDIO`, writing into a ring buffer |
| Tap feature extraction and classification | `Dispatchers.Default` |
| Speech-to-text and LLM | Their own single-thread dispatcher; models load on demand and unload when idle |
| Database and file I/O, hashing, zip, PDF | `Dispatchers.IO` |

Sensor and audio sessions are tied to the screen lifecycle, started in `onResume`-equivalent effects and stopped when the screen leaves. Nothing records in the background.

## 5. Modules

### 5.1 TapSound (P0)

**Pipeline.**
1. **Capture:** `AudioRecord` at 48 kHz mono PCM16 (falling back to 44.1 kHz), feeding a ~2 s ring buffer.
2. **Onset:** short-time energy (5 ms frames) against an adaptive noise floor (running median times k), with a 250 ms debounce. Cut a window from 10 ms before the onset to 200 ms after.
3. **Features:**
   - energy and loudness: peak level, RMS
   - shape of the spectrum: spectral centroid, rolloff (85%), dominant frequency, band energies (log-spaced), zero-crossing rate, 13 MFCCs
   - how long it rings: **decay time**, the time for the envelope to drop 20 dB
4. **Classifier, in two tiers:**
   - `RuleClassifier` (fallback, built first): thresholds on decay time and dominant frequency, calibrated on our own recordings.
   - `LearnedClassifier`: logistic regression or small gradient-boosted trees on the feature vector, trained in `ml/tap/` and exported as coefficients (plain Kotlin) or a LiteRT model. A tiny CNN on log-mel is optional if we have enough data.
5. **Decision:** `p >= 0.70` gives Hollow, `p <= 0.30` gives Solid, anything else is Uncertain. When there are 3 taps at the same spot, use the median.
6. **Feedback:** a short haptic pulse on each detected tap, and a distinct pattern for a hollow result.

**Data collection mode.** A hidden screen records each detected tap window as WAV, along with its label (solid or hollow), spot ID, surface type, tool and phone position. Files go into app-private storage and are exported for training. Train/test splits are **by spot, never by individual tap**.

**Spectrogram.** An FFT over the ring buffer (1024-point, hop 256) is drawn as a scrolling Compose `Canvas`, with tap markers on top.

### 5.2 TrustReport (P0)

**Bundle format** (`<inspectionId>.gpr`, a zip file):

```
report.json          signed payload (UTF-8), written once and never rewritten
signature.json       signature, public key, attestation chain, metadata
media/<sha256>.jpg   evidence photos (no overlay)
media/<sha256>.png   overlay images
media/<sha256>.wav   tap clips
report.pdf           human-readable copy (not signed; it carries the report hash and a QR)
```

**`report.json`** (schema version 1):

```json
{
  "schema": "gharparakh.report/1",
  "inspectionId": "uuid",
  "flatLabel": "Tower B, 1204",
  "startedAt": "2026-12-19T10:02:11+05:30",
  "endedAt": "2026-12-19T10:41:50+05:30",
  "app": {"version": "0.1.0", "build": 12},
  "device": {"manufacturer": "vivo", "model": "I2407", "android": "16", "sdk": 36},
  "language": "en",
  "rooms": [{"code": "BR2", "name": "Bedroom 2", "tag": "nfc|qr|manual"}],
  "findings": [{
    "id": "uuid", "room": "BR2", "type": "hollow_tile", "source": "tap",
    "confidence": 0.82, "severity": "medium", "surface": "north wall",
    "plan": {"x": 0.31, "y": 0.64}, "note": "near window",
    "createdAt": "...", "model": "tap-rule-v1",
    "media": [{"kind": "audio", "file": "media/ab12….wav", "sha256": "ab12…"}],
    "measurements": [{"kind": "crack_width", "value": 1.4, "unit": "mm", "low": 1.0, "high": 1.9, "method": "aruco-v1"}]
  }],
  "summary": {"text": "...", "language": "en", "draftedBy": "template|llm", "confirmedByUser": true},
  "models": [{"name": "tap-rule", "version": "1", "sha256": "..."}],
  "disclaimer": "A signature proves this report was not changed after signing. It does not prove that a photo is genuine or that a finding is correct."
}
```

**Signing flow:**
1. Build `report.json` once, write its bytes to disk, and compute `payloadSha256 = SHA-256(bytes)`. Media files are listed by name and SHA-256 inside it, so the signature covers them indirectly.
2. Generate a fresh per-report EC P-256 key in Keystore (`PURPOSE_SIGN`, `DIGEST_SHA256`), with:
   - per-use strong-biometric authentication: on API 30+, `setUserAuthenticationRequired(true)` with `setUserAuthenticationParameters(0, AUTH_BIOMETRIC_STRONG)`; on API 29, `setUserAuthenticationValidityDurationSeconds(-1)`
   - `setAttestationChallenge(payloadSha256)`, so the attestation certificate binds this hardware key to this exact report
   - StrongBox when available (`setIsStrongBoxBacked(true)`), retrying in the TEE if it is not
3. Initialise `Signature("SHA256withECDSA")` with the private key and show `BiometricPrompt` with a `CryptoObject`. On success, sign the `report.json` bytes.
4. Write `signature.json`:
   ```json
   {
     "alg": "ES256",
     "payload": "report.json",
     "payloadSha256": "hex",
     "signature": "base64 DER",
     "publicKey": "base64 X.509 SubjectPublicKeyInfo",
     "attestationChain": ["base64 DER cert", "..."],
     "keySecurityLevel": "TRUSTED_ENVIRONMENT|STRONGBOX|SOFTWARE",
     "signedAt": "ISO-8601"
   }
   ```
5. Zip the bundle, generate the PDF, and offer to share. (PDF: not built yet.)
6. Delete the key. The public key and chain are in `signature.json`, so no key ever signs a second report.

Key generation tries StrongBox (when the phone has it), then the TEE, then the TEE without attestation as a last resort; the verifier warns in that last case. Measured on the Galaxy F34: Class 3 fingerprint, no StrongBox, TEE key in 317 ms, chain of 5 to Google's root (`docs/validation.md`). UNVERIFIED on the iQOO Z10.

**Verifier (same app, Verifier mode):**
1. Import the `.gpr` bundle from the share sheet or a file picker; Nearby is a stretch goal.
2. Check `SHA-256(report.json bytes) == payloadSha256`.
3. Verify the ECDSA signature over the `report.json` bytes with `publicKey`.
4. For every media entry, recompute its SHA-256 and compare it with the hash in `report.json`.
5. Attestation: parse the chain, confirm the leaf's public key equals `publicKey` and its challenge equals `payloadSha256`, check each certificate's signature up the chain, and check that the root's public key is one of Google's published attestation roots (pinned in `ReportVerifier`). Display the attested security level, whether the key needs a strong biometric for every use, and the package that created it. A missing chain or unknown root is a warning; a mismatch is a failure. Revocation is not checked offline.
6. Show **Valid: report unchanged since signing**, or **Invalid** with the first failing item (payload hash, signature, or a named media file). Also show a short key fingerprint, the device model and the signing time.

**Tamper demo.** The Verifier has a "View raw report" screen with an explicit "Edit (for tamper test)" action that changes one character in its own copy and then re-runs verification.

**PDF.** Built with Android `PdfDocument` from the same data, grouped room by room, including photos, measurements with ranges, confidences, the disclaimer, the payload hash and a QR of the hash. The PDF is a convenience copy. Only the bundle is verifiable.

### 5.3 VisionInspect (P0)

- `ImageAnalysis` frames are downscaled to the model's input size (320–640 px on the long side) and passed to `Detector.detect(frame): List<Detection>`.
- **Model:** a small detection or segmentation network trained in `ml/vision/` on public crack datasets with clear licences, exported to LiteRT (float16 or int8). Damp-like patches use a small custom dataset if we collect one; otherwise a colour and texture heuristic labelled "possible damp" with low confidence. Damp output is never presented as a diagnosis.
- **Frame filtering:** skip blurred frames (Laplacian variance below a threshold) and suggest the torch in low light.
- **Temporal smoothing:** a detection must appear in N consecutive frames, matched by IoU, before it is drawn.
- **Overlay:** drawn in Compose `Canvas` with boxes or masks, a label and confidence.
- **Capture:** `ImageCapture` saves the full-resolution photo without the overlay, and the overlay is saved as a separate PNG. Both are hashed and attached to the finding with the model version.
- **Fallback:** tap to analyse a single still when live inference is too slow.

### 5.4 SpatialPin (P1)

- **Tag payload:** `gharparakh:v1:<flatId>:<roomCode>`, for example `gharparakh:v1:b1204:BR2`. Parsing it is one function in `roomtag/TagCodec`.
- **Round 2 (prototype):** QR and manual only. No NFC stickers are being bought for the proof of concept.
  - **QR:** the payload printed as a QR code on paper and stuck to the door frame, scanned from the camera (CameraX analysis, ZXing on the Y plane). The app generates the codes itself: shown large on screen, printed through the system print dialog, or shared as an A4 PDF with six per page.
  - **`flatId`** is derived from the flat label (`FlatIds.fromLabel`), so codes printed for a flat still work when it is inspected again. A scan selects the room in the open inspection and records `tagSource = QR`; another flat's code or an unknown room only shows a message.
  - **Manual:** pick the room from a list.
- **Final (planned, not built):** NFC on phones with `PackageManager.FEATURE_NFC`. `NfcAdapter.enableReaderMode` reads an NDEF text record carrying the same payload from NTAG213/215 stickers, and a writer screen programs them. It plugs into the same `RoomTagSource` interface as QR, so nothing downstream changes.
- **Floor plan:** an imported image or a quick room-rectangle editor. Pins are stored as normalised (x, y) on the plan and coloured by type and confidence.

### 5.5 VoiceGuide (P1)

- **Push-to-talk:** a large on-screen button plus the volume key.
- **Speech-to-text** sits behind `SpeechToText`. Candidates, decided by measurement and logged in `DECISIONS.md`:
  - Vosk small Hindi and English (Apache-2.0)
  - whisper.cpp tiny or base multilingual via JNI
  - Android's on-device `SpeechRecognizer` where offline packs exist
- **Intent parsing:**
  - `KeywordParser`, built first: a glossary of rooms, surfaces, defect types and commands in English, Hindi and Hinglish.
  - `LlmParser`: a small instruction model (~0.5–1.5B, 4-bit) via LiteRT-LM/MediaPipe or llama.cpp, prompted to output **JSON only**. It is validated against the schema, retried once, then falls back to `KeywordParser`. It may only use values present in the transcript or app state.
- **Intents:** `add_finding`, `set_room`, `start_tap_mode`, `capture_photo`, `finish_inspection`, `read_summary`.
- **Report summary:** drafted from structured findings, never raw transcripts, in Hindi or English. A template is the fallback. The user confirms the draft before it goes into `report.json`.
- **Latency budget:** speech-to-text under 2 s and parsing under 3 s for a short utterance. Measured results go in `docs/validation.md`.

### 5.6 GeoMeasure (P1)

- **Level:** pitch and roll from `TYPE_ROTATION_VECTOR` (falling back to `TYPE_GRAVITY`), low-pass filtered and drawn as a bubble level at the display rate.
- **Flatness (screening):** the phone edge is held against the wall at several points; we record tilt at each and report the spread in degrees and approximate mm per metre.
- **Crack width:**
  1. Detect a printed ArUco marker of known size (or a credit card, 85.60 × 53.98 mm) in the same plane as the crack.
  2. Compute the homography, rectify the patch and derive mm per pixel.
  3. Segment the crack (vision mask or adaptive threshold), skeletonise, and use a distance transform to report max and median width.
  4. The uncertainty range includes ±1 px in mm, a marker-corner error term and a non-planarity allowance.
  - Fallback: the user taps two points across the crack.
  - The minimum reliable width is found by testing printed lines.

### 5.7 Live Scan (P1)

One screen composing the vision overlay, level bubble and spectrogram strip, plus a status line showing fps, model latency, memory, battery temperature, thermal status and the active delegate.

**Back-off controller** (`telemetry/ThermalGovernor`), driven by `PowerManager.addThermalStatusListener` plus battery temperature, and `getThermalHeadroom` on API 30+:

| Thermal status | Action |
| --- | --- |
| None or light | Full vision rate |
| Moderate | Halve vision fps |
| Severe or worse | Pause vision; keep sensors and audio running |

Every back-off event is logged.

## 6. ML layer

```kotlin
interface ModelRunner : AutoCloseable {
    val info: ModelInfo                 // name, version, sha256, license, backend
    fun run(inputs: Array<Any>, outputs: Map<Int, Any>)
}
enum class Backend { CPU, GPU, NPU }
```

- `ModelRegistry` resolves a model name to a file, from APK assets for small models or the model pack directory `files/models/` for large ones, and verifies its SHA-256 before loading.
- `BackendSelector` tries the requested backend and falls back NPU → GPU → CPU, recording which backend actually ran. Telemetry and the About screen show the **actual** backend.
- **Staged loading:** the vision model is resident only in vision and Live Scan screens; speech-to-text loads for a voice session; the LLM loads on demand and unloads after idle. Peak memory is recorded.
- Training code lives in `ml/` as notebooks or scripts that run on Kaggle or Colab and end with a LiteRT export plus a model card (data, licence, metrics on a held-out set).

## 7. Data model (Room)

```
Inspection(id, flatLabel, startedAt, endedAt?, language, appVersion, deviceModel, status[draft|signed])
Room(id, inspectionId, code, name, tagSource[nfc|qr|manual]?, floorPlanPath?)
Finding(id, roomId, type, severity, confidence?, source[vision|tap|voice|manual|measure],
        planX?, planY?, surfaceLabel?, note, createdAt, modelName?, modelVersion?)
Media(id, findingId, kind[photo|overlay|audio|plan], path, sha256, createdAt)
Measurement(id, findingId, kind[crack_width|tilt|flatness], value, unit, low, high, method)
Report(id, inspectionId, bundlePath, payloadSha256, signedAt, keySecurityLevel)
TapSample(id, label?, spotId, surface, tool, wavPath, features, createdAt)   // data collection mode
```

- Finding types: `crack`, `hollow_tile`, `damp_patch`, `uneven_surface`, `finish_defect`, `other`.
- Severity (`low`, `medium`, `high`) is set by the user. The app may suggest one but never finalises it.
- Once an inspection is signed it is read-only. Further changes need a new inspection, which produces a new report.

## 8. Screens

Home (new inspection, continue, verify a report) → Setup (flat label, language, floor plan, rooms, tags) → Room hub (Live Scan, Tap, Voice, Photo, Measure, Notes, findings list) → Review (edit findings, confirm the summary) → Sign and share → Verifier. Also About/Models (models, versions, licences, backends, honest limits), Device audit, and hidden Tap data collection and Tag writer screens.

## 9. Device audit

`audit/` runs on any phone and writes JSON plus Markdown to app storage; we copy it into `docs/device-audit.md`. It records:

- **Device:** model, Android version, SoC, total and available RAM
- **Camera:** Camera2 logical and physical IDs, resolutions and fps ranges
- **Sensors:** each sensor's min and max delay, plus measured gyro and accelerometer rates over 10 s
- **Audio:** supported sample rates, `UNPROCESSED` support, measured noise floor
- **Haptics:** vibrator amplitude control and composition primitives
- **NFC:** presence
- **Biometric and Keystore:** `canAuthenticate(BIOMETRIC_STRONG)`, StrongBox presence, key security level, key generation and signing latency
- **ML:** LiteRT delegates available and per-model latency on each
- **Thermal:** thermal status and battery temperature during a 5-minute Live Scan run

## 10. Privacy and security

- No `INTERNET` permission in the core flow. If an optional feature ever needs it, it is off by default and documented here.
- Media stays in app-private storage until the user shares a bundle. No analytics SDKs.
- Signing keys are non-exportable and need a strong biometric for every use.
- Debug-only telemetry CSV logs contain metrics, never audio, images or transcripts.

## 11. Testing

| Layer | How |
| --- | --- |
| DSP, features, classifiers | JVM unit tests on recorded WAV fixtures in `app/src/test/resources/` |
| Report building, hashing, verification, tamper cases | JVM unit tests, using a software key in place of Keystore |
| Intent parser | JVM tests over a fixed utterance list (English, Hindi, Hinglish) |
| Keystore, biometric, camera, mic, QR | Manual checks on both phones, logged in `docs/validation.md` |
| Live Scan stability | 10-minute soak on the iQOO Z10: crashes, peak memory, temperature, fps |
