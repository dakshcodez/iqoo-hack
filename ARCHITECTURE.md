# Architecture

How GharParakh is built. `CLAUDE.md` covers the rules and priorities; this file covers the design. Keep it in step with the code: when a design changes, update this file in the same commit.

## 1. Overview

GharParakh is a single native Android app with no backend. Every sensor stream, model and report stays on the phone, and the manifest does not request the `INTERNET` permission. A second copy of the same app, in Verifier mode, checks a signed report offline. Cloud models (for example the organisers' API credits) are used only off the phone, for development work such as test data and coding help, never in the app.

```
                 ┌──────────────────────────── Phone (offline) ────────────────────────────┐
 Camera ───────► │ vision/   surface model + scene context ──┐                               │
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

### Build status (2026-12-25 · GharParakh 2.0)

| Part | State |
| --- | --- |
| Scaffold: navigation, Room database (v3, `MIGRATION_2_3`), `ModelRunner`, telemetry base | On `main` |
| TrustReport: sign, bundle, verify, tamper test, PDF copy (incl. tile maps, promises, fixtures) | On `main`. Signing & `openssl` checked on Galaxy F34; `12.7 ms` TEE sign measured on iQOO Z10 |
| SpatialPin: QR tags, NFC helper for iQOO 16, 2D/3D floor plan, chronological Timeline, 360° room viewer | On `main`. QR checked on F34; 3D/2D/Timeline verified on iQOO Z10 |
| TapSound & SoundSense: 48 kHz `UNPROCESSED`, 48-feat DSP (`tapfeat-v4`), 4×4 tile heatmap, DoorCheck, WaterFlow | On `main`. End-to-end pipeline verified on iQOO Z10 (`209–342 ms`); awaiting real hollow-tile WAVs |
| PromiseCheck: digital PDF stream + offline Tesseract 4 OCR, 4-state comparator, grounded JSON validator | On `main`. 5/5 JVM tests; verified live on iQOO Z10 (23 items extracted) |
| FixtureCheck: guided Electrical (Safety First), Doors, Plumbing & Appliance OCR checks | On `main`. 4/4 JVM tests; cross-linked to PromiseCheck live on iQOO Z10 |
| VisionInspect: 4-class surface model + segmenter + detector + `DampEvidence` guard | On `main`. CPU (`4.96 ms/tile` Z10); dampness labelled experimental visual screening |
| GeoMeasure: level with 180° flip-test calibration, repeated readings, crack width (bank card / 50 mm marker) | On `main`. 4/4 calibration tests; physical spirit-level check pending |
| VoiceGuide: on-device speech, keyword parser (EN/Hinglish/Hindi), optional Qwen3-0.6B model pack | On `main`. 38/46 held-out sentences on keyword parser |
| DemoDatasetSeeder: optional one-tap `More → Load demo inspection (Sample data)` | On `main`. Verified on iQOO Z10 (`Flat 4B, Sunshine Heights (DEMO)`) |
| Device audit: sensors, cameras, mics, speakers, Keystore TEE, thermal headroom, OCR engine | On `main`; run on iQOO Z10 (`SM7635`) and Galaxy F34 |
| Live Scan, Finding review, About and limits screen | On `main` |

## 2. Stack

| Layer | Choice | Notes |
| --- | --- | --- |
| Language and UI | Kotlin, Jetpack Compose, Navigation Compose with type-safe routes | Single activity; dependencies come from a hand-written `AppContainer` |
| SDK levels | `minSdk 29`, `compileSdk 37.2`, `targetSdk 37` | Some paths branch on API 30+ (biometric key parameters, thermal headroom) |
| Build | Gradle (Kotlin DSL), version catalog | Single `:app` module |
| Persistence | Room (SQLite) for records; app-private files for media | No external storage until the user shares a report |
| Camera | CameraX (`Preview`, `ImageAnalysis`, `ImageCapture`); `CameraXViewfinder` (camera-compose) for VisionInspect, `PreviewView` for the QR scanner | Camera2 interop only if we need a specific physical lens |
| Audio | `AudioRecord`, 48 kHz mono PCM16 | `UNPROCESSED` source when supported, else `VOICE_RECOGNITION` |
| Sensors | `SensorManager`: `TYPE_ROTATION_VECTOR`, `TYPE_GRAVITY` | Standard rates; high rates are a bonus |
| On-device ML | LiteRT 2.4.2 `CompiledModel` behind the `ModelRunner` interface | CPU (XNNPACK) for Round 2. LiteRT 2.x has no `GpuDelegate`; GPU needs the separate `litert-gpu` library, not added until measured. Qualcomm NPU tried later. The TapSound classifier is plain Kotlin, not LiteRT |
| Geometry | Our own Kotlin: homography, marker detector, distance transform, thinning | OpenCV is not used, which keeps the APK smaller |
| Crypto | Android Keystore, `BiometricPrompt` with `CryptoObject` | ECDSA P-256, `SHA256withECDSA` |
| QR | ZXing core 3.5.4, encoding and decoding | No ML Kit, so no Play Services dependency. Room tags; the report hash QR comes with the PDF |
| Peer transfer | Android share sheet first; Nearby Connections as a stretch | Wi-Fi Direct only if Nearby is not enough |

Libraries and models are recorded in `docs/licenses.md` before use.

## 3. Packages

```
app/src/main/java/com/gharparakh/
  App.kt, MainActivity.kt
  ui/          theme, navigation, shared components (big buttons, confidence chip, level bubble)
  inspect/     inspection setup, room hub, findings list, floor plan with pins, review screen
  vision/      tile grid, surface classifier and scene-model wrappers, surface gating, damp rule, smoothing, overlay, capture
  tap/         audio capture, ring buffer, onset detection, 48 features (tapfeat-v4), classifiers, tile heatmap & soundsense/
  promise/     PDF text extraction, offline Tesseract OCR, spec parser, 4-state comparator
  fixture/     guided electrical, door/window, plumbing and appliance commissioning
  demo/        optional one-tap offline DemoDatasetSeeder (clearly labelled sample data)
  voice/       push-to-talk, speech-to-text engines, keyword parser, LLM intent parser, summary drafter
  geo/         level and tilt, flatness check, marker detection, crack width measurement
  roomtag/     RoomTagSource interface, QR room tags and printable sheet, tag payload codec (NFC source added for the Final)
  report/      report.json builder, media hashing, signer, bundle zip, PDF, verifier, sharing
  data/        Room entities, DAOs, repositories, media file store
  ml/          ModelRunner interface, model registry with hash checks; LiteRT wrappers live with their module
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
Pure logic lives in `tap/` and `tap/dsp/` (JVM-tested); Android parts (capture, haptics, view model, screen) live in `tap/android/`.

1. **Capture** (`AudioCapture`): `AudioRecord` at 48 kHz mono PCM16 (falling back to 44.1 kHz), from `UNPROCESSED` when the phone reports support, else `VOICE_RECOGNITION`, else `MIC`. It runs on its own thread at `THREAD_PRIORITY_URGENT_AUDIO` and hands 10 ms blocks to one coroutine on `Dispatchers.Default`. Blocks are dropped rather than queued if processing falls behind.
2. **Onset** (`OnsetDetector`, `TapSegmenter`): RMS energy in 5 ms frames against a running-median noise floor over the last second. An onset needs 15 dB above the floor, 6 dB above the 90th percentile of the background (the 300 ms after each onset left out), and -55 dBFS absolute, with a 250 ms debounce and a 50 ms re-arm (the energy must stay below the threshold that long before another onset, so the beat of a ringing hollow tile cannot count one knock twice), refined to the first sample at 30% of the frame peak. A frame 10 dB above every frame since the last onset (from 20 ms after it) starts a new onset even inside the debounce, so a weak false trigger cannot hide a knock. A 2 s ring buffer gives a window from 10 ms before the onset to 200 ms after. Thresholds are UNVERIFIED until tuned on iQOO recordings.
3. **Features** (`tapfeat-v4`, 48 values, `TapFeatures`):
   - level: peak and RMS in dBFS
   - ringing: `decay_ms` (envelope peak to 20 dB below, 2 ms hops) and `ring_ratio_db` (energy in 50–200 ms over 0–50 ms)
   - spectrum: centroid, 85% rolloff, dominant frequency, zero crossings per second, spectral bandwidth (`bandwidth_hz`), spectral flatness (`flatness_db`), 8 log-spaced band shares (100 Hz to 16 kHz)
   - 13 MFCCs of the first 50 ms (mel bands 20 Hz to 16 kHz, energy normalised by sample rate), and 13 deltas (later part minus early part)
   - attack (first 20 ms): share of energy from 50 Hz to 1 kHz and the spectral centroid; the Q of the dominant peak; the centroid shift from the first 50 ms to the rest, in octaves (DECISIONS.md, 2026-12-18)

   Every feature is defined in Hz, ms or dB, never per sample, so 44.1 kHz and 48 kHz audio give the same values (`TapFeaturesTest`).

   The same features are implemented in Python in `ml/tap/features.py`. A parity test on a shared WAV fixture keeps the two within 1e-6, so a model trained in Python reads the same numbers on the phone.
4. **Classifier, in two tiers** (`TapModelStore` picks one at start):
   - `RuleClassifier` (fallback, built first): log-odds from decay time and dominant frequency. Its default thresholds are a physical guess, shown in the app as "uncalibrated"; `assets/models/tap-rule.txt` replaces them once fitted on our recordings.
   - `LogisticTapClassifier`: logistic regression on the standardised features (all of them, or only the 6 physics cues, whichever did better on held-out spots), trained by `ml/tap/train.py` with splits grouped by spot, and shipped as a plain-text file (`assets/models/tap-logreg.txt`). It refuses a file trained on a different feature version. Used whenever the file exists.
5. **Decision:** `p >= 0.70` gives Hollow, `p <= 0.30` gives Solid, anything else is Uncertain. The spot result is the median of the last 5 taps; "New spot" clears it. If some of those taps say hollow and some solid, with the smaller side more than a quarter of them, the spot is Uncertain and the screen asks for more taps. When the background is bursty (90th percentile 6 dB or more over the median), the screen warns that knocks may be missed or miscounted. A tap with 3 or more samples at |x| >= 0.99 has clipped the microphone: it is shown as Uncertain with a "tap more gently" message, left out of the spot median, and not saved in collection mode (`dataset.py` skips it too).
6. **Feedback:** a short tick on each detected tap and a double pulse for a hollow spot (composition primitives where supported).
7. **Saving:** a hollow or uncertain spot becomes a `HOLLOW_TILE` finding with confidence p(hollow), the model name and version, and the last tap's 210 ms window as WAV evidence. Solid spots are not saved.

**Data collection mode.** Hidden behind a long press on the model line. Each detected tap window is written as a WAV with a row in `manifest.csv` (label, spot ID, surface, tool, phone position), in the app-specific external folder `Android/data/com.gharparakh/files/tapdata/`, which `adb pull` reads without extra permissions. Each tap is also indexed in the `TapSample` table. Train/test splits are **by spot, never by individual tap**. The recording protocol is in `ml/tap/README.md`.

**Spectrogram.** A streaming STFT (1024-point, Hann, hop 256), 64 bins, drawn as a scrolling Compose `Canvas` with tap markers on top.

### 5.2 TrustReport (P0)

**Bundle format** (`<inspectionId>.gpr`, a zip file):

```
report.json          signed payload (UTF-8), written once and never rewritten
signature.json       signature, public key, attestation chain, metadata
media/<sha256>.jpg   evidence photos (no overlay)
media/<sha256>.png   overlay images
media/<sha256>.wav   tap clips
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
  "rooms": [{"code": "BR2", "name": "Bedroom 2", "tag": "nfc|qr|manual",
    "roomGeometry": {"version": 1, "source": "ar|manual", "estimate": true, "unit": "m",
      "corners": [{"x": 0.0, "y": 0.0}, {"x": 4.21, "y": 0.0}, "..."], "ceilingHeight": 2.8, "floorArea": 13.05,
      "pins": [{"findingId": "uuid", "wall": 1, "along": 1.2, "height": 0.4}]}}],
  "findings": [{
    "id": "uuid", "room": "BR2", "type": "hollow_tile", "originalType": "other (only if the user changed the type)", "source": "tap",
    "confidence": 0.82, "severity": "medium", "surface": "north wall",
    "plan": {"x": 0.31, "y": 0.64}, "note": "near window",
    "createdAt": "...", "model": "tap-rule-v1",
    "media": [{"kind": "audio", "file": "media/ab12….wav", "sha256": "ab12…"}],
    "measurements": [{"kind": "crack_width", "value": 1.4, "unit": "mm", "low": 1.0, "high": 1.9, "method": "two-point-v1"}]
  }],
  "summary": {"text": "...", "language": "en", "draftedBy": "template|llm", "confirmedByUser": true},
  "models": [{"name": "tap-rule", "version": "1", "sha256": "..."}],
  "disclaimer": "A signature proves this report was not changed after signing. It does not prove that a photo is genuine or that a finding is correct."
}
```

`roomGeometry` is optional (Final-round 3D capture, `room3d/`, behind a flag, and only read when the flag is on): metres and square metres rounded to 1 cm, corners counter-clockwise from above with wall *i* running from corner *i* to the next, pins placed by wall, distance along it and height above the floor. `estimate` is always true; the PDF and the Verifier show the same sizes as "an estimate". `source` is `ar` (tapped in AR) or `manual` (typed in). A room without one has no `roomGeometry` key, so reports without it are byte-for-byte as before.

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
5. Zip the bundle, make the PDF copy from it, and offer to share either.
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

**PDF.** A readable copy for people without the app (the builder, a bank, a lawyer), built with Android `PdfDocument` in the report's language:
- Contents: the flat and the phone; a box with the signing time, the claimed key level, the full report hash and a QR of it; the summary; counts by severity; then room by room every finding with severity, source, model and confidence (30 to 70% marked uncertain), a changed type, note, measurements with range and method, photos with their detection overlay, and evidence hashes; finally the honest limits and the models used.
- **Made from the bundle, never from the database** (`PdfSourceReader`), so it shows exactly what was signed. report.json must hash to `payloadSha256`, and an image whose hash differs from its listing is left out with a note.
- **Kept beside the bundle, not inside it** (`reports/<name>.pdf`). An unsigned file inside a valid bundle could be edited while the Verifier still says Valid.
- The signing phone makes it right after signing (or later on request). The Verifier offers "Share as PDF" only for a file that passed every check, re-reads the file, and refuses if report.json no longer hashes to the value it just verified. The PDF says which phone made it.
- It is not signed and says so, pointing to the `.gpr` file and the hash to compare. Photos are drawn at about 130 dpi because `PdfDocument` stores images losslessly.

### 5.3 VisionInspect (P0)

Pure logic lives in `vision/` (JVM-tested); CameraX, LiteRT and the screen live in `vision/android/`.

- **Camera:** preview, analysis and capture all use 4:3, so overlay boxes line up with the preview. Analysis runs at about 960x720, RGBA, `STRATEGY_KEEP_ONLY_LATEST`, on one executor owned by the view model.
- **Surface model: a patch classifier, not a detector.** The crack data with clear licences is labelled per crop, not with boxes.
  - `surface-mnv3s` is MobileNetV3-Small with a 3-way softmax.
  - Input: float32 224x224 RGB in 0..255. Output: [p_ok, p_crack, p_damp].
  - Trained by `ml/vision/train_surface_classifier.py` on the patch set from `ml/vision/make_patches.py`. The data is METU and SDNET2018 cracks, real mould and water-stain photos, CC0 textures and rooms, and drawn cracks, stains and look-alikes, held out by source.
  - Shipped as fp16 (1.9 MB) under a hash-versioned file name, with `ml/vision/model_card.json`. `ModelRegistry` checks the SHA-256 before loading.
  - An older 1-output crack model is still accepted; then the damp rule runs instead.
- **Tiles:** each frame is cut into overlapping squares (3 across, 25% overlap) and each square is scored.
  - Crack squares at or above 0.6 and damp squares at or above 0.7 are kept. Touching squares merge into one box, scored by its best square.
  - If more than half the squares score as cracks, the frame is a busy texture and no crack boxes are drawn.
  - If more than half the squares judged for damp score as damp, no damp box is drawn and the screen asks the user to step back: a damp patch must stand out from clean wall around it. On the Galaxy F34, plain white walls indoors scored 90 to 100% damp across the whole view.
- **Scene context:** two Google models (Apache-2.0) run on their own thread about once a second, on CPU through the LiteRT `Interpreter`. Each defect frame uses the latest result.
  - DeepLabV3+ ADE20K-32 segmenter: wall, floor, ceiling, door, window, cabinet ... per pixel.
  - EfficientDet-Lite0 COCO detector: sink, toilet, fridge, oven, microwave, TV, furniture.
  - A tile gets no crack score unless it is at least 40% wall, floor or ceiling, and no damp score unless it is at least 40% wall or ceiling. Either way it must be less than 30% a named non-surface: window, door, furniture, cabinet, shelf, mirror, curtain, rug, painting, person, or anything outdoor such as sky or a building seen through a window.
  - Without a fresh mask (none yet, or older than three scene intervals) nothing is judged while the segmenter is loaded; still mode waits for its own scene pass. Without a segmenter, tiles pass ungated and the screen says so.
  - Tiles more than 25% blown out (luma at or above 240), or with a mean luma below 40 or above 225, are skipped as well.
  - Boxes are labelled with the surface they sit on ("possible crack on wall").
  - The screen lists the items in view, with fixed inspection checks we wrote for each item, in English and Hindi.
- **Possible damp:** comes from the model. It is always labelled "possible damp", never a diagnosis. The colour-and-texture rule (score capped at 0.5) is the fallback when no damp-capable model is loaded.
- **Frame filtering:** frames with a Laplacian variance below a threshold are skipped as blurred; low mean brightness suggests the torch.
- **Temporal smoothing:** a box must match (same class, IoU >= 0.3) in 3 consecutive frames before it is drawn, and is held for 2 frames after it was last seen.
- **Overlay:** drawn in a Compose `Canvas` over the centre-cropped preview (`OverlayMapping`, JVM-tested), with label, surface and score; boxes in the cropped margin are hidden. The screen says when nothing is being judged and why. A status line shows fps, model time, scene-model time and the backend that actually compiled.
- **Capture:** `ImageCapture` saves the full-resolution photo without the overlay, and the overlay is drawn on the matching analysis frame as a separate PNG.
  - One capture becomes a `CRACK` and/or `DAMP_PATCH` finding (or `OTHER` if nothing was detected), with both images as evidence through `MediaFileStore`.
  - The finding note records the surface and the items in view. The temporary files are deleted afterwards.
- **Fallback:** Still mode analyses one frame on request when live inference is too slow.
- **Known limits** (`docs/validation.md`):
  - Real-photo accuracy is reported only for SDNET walls, decks and pavements.
  - Damp has been checked on only a few hundred real mould photos.
  - No photos of Indian flats yet, and no phone latency yet.

### 5.4 SpatialPin (P1)

- **Tag payload:** `gharparakh:v1:<flatId>:<roomCode>`, for example `gharparakh:v1:b1204:BR2`. Parsing it is one function in `roomtag/TagCodec`.
- **Round 2 (prototype):** QR and manual only. No NFC stickers are being bought for the proof of concept.
  - **QR:** the payload printed as a QR code on paper and stuck to the door frame, scanned from the camera (CameraX analysis, ZXing on the Y plane). `QrCodes.decode` reads only codes centred inside the viewfinder, with extra passes for diagonal, cluttered and low-contrast views, and a room changes only after two agreeing decodes (`StableReads`). The app generates the codes itself: shown large on screen, printed through the system print dialog, or shared as an A4 PDF with six per page.
  - **`flatId`** is derived from the flat label (`FlatIds.fromLabel`), so codes printed for a flat still work when it is inspected again. A scan selects the room in the open inspection and records `tagSource = QR`; another flat's code or an unknown room only shows a message.
  - **Manual:** pick the room from a list.
- **Final (planned, not built):** NFC on phones with `PackageManager.FEATURE_NFC`. `NfcAdapter.enableReaderMode` reads an NDEF text record carrying the same payload from NTAG213/215 stickers, and a writer screen programs them. It plugs into the same `RoomTagSource` interface as QR, so nothing downstream changes.
- **Floor plan:** a schematic drawn from the room list (`inspect/PlanLayout`): one box per room, in room order, in a grid of up to three columns, not to scale. Each finding is a pin numbered as in the report and the PDF (room by room, then by time), coloured by type. A pin is stored on the finding as plan coordinates `planX`, `planY` (0..1 across the whole plan) and goes into report.json as `plan`. Pins the user placed are filled; a finding with no pin is drawn hollow in its room. The user places a pin from the finding's screen with a tap inside its room. The PDF draws the same plan from report.json's rooms, so both match. Planned, not built: importing a photo of the builder's plan, which would need the image in the signed bundle.

### 5.5 VoiceGuide (P1)

- **Push-to-talk:** a large on-screen button plus the volume key.
- **Speech-to-text** sits behind `SpeechToText`. Candidates, decided by measurement and logged in `DECISIONS.md`:
  - Vosk small Hindi and English (Apache-2.0)
  - whisper.cpp tiny or base multilingual via JNI
  - Android's on-device `SpeechRecognizer` where offline packs exist
- **Intent parsing:**
  - `KeywordParser`, built first: a glossary of rooms, surfaces, defect types and commands in English, Hindi and Hinglish. Phrases may have a short gap ("inspection .. khatam"), and longer Latin-script words match a near spelling. When it cannot act it says why: nothing heard, not understood, negated ("no crack"), an undo request (voice cannot take a finding back), a room this flat does not have, or a room that could be either of two.
  - `LlmParser`: a small instruction model (~0.5–1.5B, 4-bit) via LiteRT-LM/MediaPipe or llama.cpp, prompted to output **JSON only**. It is validated against the schema, retried once, then falls back to `KeywordParser`. It may only use values present in the transcript or app state. It is not asked at all when the keyword parser has already settled that nothing should happen (negated, undo, unknown or ambiguous room).
  - Accuracy is measured on the JVM against two sets we wrote: `dev_v1.tsv` (tuned on) and `blind_v1.tsv` (frozen before the tuning). See `docs/validation.md`.
- **Intents:** `add_finding`, `set_room`, `start_tap_mode`, `capture_photo`, `finish_inspection`, `read_summary`.
- **Report summary:** drafted from structured findings, never raw transcripts, in Hindi or English. A template is the fallback. The user confirms the draft before it goes into `report.json`.
- **Latency budget:** speech-to-text under 2 s and parsing under 3 s for a short utterance. Measured results go in `docs/validation.md`.

### 5.6 GeoMeasure (P1)

In review in PR #3; this describes that branch. Pure maths in `geo/` (JVM-tested), sensors and screens in `geo/android/`. No OpenCV: the homography, marker detector, distance transform and thinning are our own Kotlin.

- **Level:** gravity from `TYPE_ROTATION_VECTOR`, falling back to `TYPE_GRAVITY` and then the raw accelerometer, low-pass filtered and drawn as a bubble level. The numbers, wall points and saves use the mean gravity of the last second, and only when the phone was still for it (`SteadyGravity`). The measured sensor rate is shown, never assumed. Wall mode (phone back flat on the wall) and floor mode.
- **Flatness (screening):** in wall mode the user adds the wall's lean at several points; the app reports the spread in degrees and approximate mm per metre.
- **Findings:** tilt and flatness save as `UNEVEN_SURFACE` with a `TILT` or `FLATNESS` measurement. Their range is not calibrated yet, so low equals high and the method says so.
- **Crack width** on a still photo from the camera app or the photo picker:
  1. **Scale reference** in the same plane as the crack: a bank card (ID-1, 85.60 × 53.98 mm) or our printed 50 mm square (`docs/print/geo-marker-50mm.svg`). The printed square is found automatically (Otsu threshold and corner search in `MarkerDetector`); otherwise the user taps the four corners.
  2. **Corner snapping** (`EdgeRefine`): along the middle 70% of each side the strongest edge step is found to sub-pixel precision, a robust line is fitted per side, and the corners are where the lines meet. The edge steps also give the photo's blur. If the edges are unclear, the raw taps are used with a larger corner error.
  3. A 4-point homography maps the photo to the wall plane in mm.
  4. **Width** (`crack-profile-v1`, `CrackProfile`): the user taps the two edges of the crack. Around that spot a patch of the wall is resampled in true mm; a black top-hat finds the crack; at up to 15 points along its centreline the luma profile perpendicular to the local direction gives the full width at half depth, corrected for the blur measured on the card's edges. The width is the median over the sections. The tapped width (`two-point-v2`) is the fallback.
  5. **Range:** the FWHM's and the blur's uncertainty carried through the blur correction (so a hairline near the photo's resolution gets a wide range), plus the reference's corner error over its size in the photo, plus a 5% non-planarity allowance (UNVERIFIED). Constants calibrated on synthetic photos (docs/validation.md). A crack thinner than one photo pixel is flagged, and the app says to treat it as under the range's upper end.
  - The result saves as a `CRACK` finding with a `CRACK_WIDTH` measurement and the original photo as evidence.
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
    val info: ModelInfo                 // name, version, sha256, license, source
    val backend: Backend                // where it actually runs, never the requested one
    fun run(inputs: List<ByteBuffer>, outputs: List<ByteBuffer>)
}
enum class Backend { CPU, GPU, NPU }
fun interface ModelLoader { fun load(modelFile: File, info: ModelInfo, preferred: Backend): ModelRunner }
```

- `ModelRegistry` resolves a model file from the model pack directory (`files/models/` on external app storage) or, for small models, from APK assets copied once to no-backup storage. It verifies the SHA-256 against the model's `ModelInfo` before anything loads, and returns nothing on a mismatch.
- Each model wrapper picks its backend and records the one that actually compiled. `CrackClassifier` is the first: it asks LiteRT `CompiledModel` for CPU, would try GPU only if asked and fall back to CPU, and never tries the NPU (CLAUDE.md rule 3). A shared selector that falls back NPU → GPU → CPU comes with the second LiteRT model. Telemetry and the vision status line show the **actual** backend, and so will the About screen.
- Not every model goes through LiteRT: the TapSound classifier is a few dozen weights in a text file, evaluated in plain Kotlin.
- **Staged loading:** the vision model is resident only in vision and Live Scan screens; speech-to-text loads for a voice session; the LLM loads on demand and unloads after idle. Peak memory is recorded.
- Training code lives in `ml/` as notebooks or scripts that run on Kaggle or Colab and end with a LiteRT export plus a model card (data, licence, metrics on a held-out set).

## 7. Data model (Room)

```
Inspection(id, flatLabel, startedAt, endedAt?, language, appVersion, deviceModel, status[draft|signed])
Room(id, inspectionId, code, name, tagSource[nfc|qr|manual]?, floorPlanPath?)
Finding(id, roomId, type, originalType?, severity, confidence?, source[vision|tap|voice|manual|measure],
        planX?, planY?, surfaceLabel?, note, createdAt, modelName?, modelVersion?)
Media(id, findingId, kind[photo|overlay|audio|plan], path, sha256, createdAt)
Measurement(id, findingId, kind[crack_width|tilt|flatness], value, unit, low, high, method)
Report(id, inspectionId, bundlePath, payloadSha256, signedAt, keySecurityLevel)
TapSample(id, label?, spotId, surface, tool, wavPath, features, createdAt)   // data collection mode
```

- Finding types: `crack`, `hollow_tile`, `damp_patch`, `uneven_surface`, `finish_defect`, `other`.
- Severity (`low`, `medium`, `high`) is set by the user. The app may suggest one but never finalises it.
- The user may correct a finding's type. The type the app first recorded is kept in `originalType` and written to `report.json`, so a model's name and confidence are never shown next to a type the model did not report as if it had.
- Once an inspection is signed it is read-only: `FindingRepository` refuses adds, edits and deletes. Further changes need a new inspection, which produces a new report.
- Deleting a finding removes its media and measurement rows (foreign keys cascade) and any evidence file no other finding uses (files are named by hash, so one photo can back two findings).
- Schema changes ship with a Room migration (version 2 added `originalType`), so inspections already on a phone survive an update.

## 8. Screens

Home (new inspection, continue, verify a report) → Setup (flat label, language, floor plan, rooms, tags) → Room hub (Live Scan, Tap, Voice, Photo, Measure, Notes, findings list) → Finding (evidence with overlay toggle and evidence hashes, playback of tap audio, measurements, model and confidence; set severity, correct type, edit note, delete) → Review (every finding room by room; counts findings without severity and with uncertain model results; never blocks signing; confirm the summary) → Sign and share → Verifier. Also About/Models (models, versions, licences, backends, honest limits), Device audit, and hidden Tap data collection and Tag writer screens.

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

- The app does not request the `INTERNET` permission. If an optional feature ever needs it, it is off by default, outside the inspection flow, and documented here. API keys never go in the APK or the repository.
- Media stays in app-private storage until the user shares a bundle. No analytics SDKs. The one exception is hidden tap data collection, which writes labelled WAVs to the app-specific external folder for `adb pull`, and only while it is switched on.
- Signing keys are non-exportable and need a strong biometric for every use.
- Debug-only telemetry CSV logs contain metrics, never audio, images or transcripts.

## 11. Testing

| Layer | How |
| --- | --- |
| DSP, features, classifiers | JVM unit tests on synthetic taps, plus a Kotlin/Python feature parity test on a shared WAV fixture in `app/src/test/resources/tap/`. Recorded taps are added as fixtures once collected |
| Vision logic | JVM tests: tile grid and merging, busy-texture rule, smoothing, damp rule, surface / glass / exposure gates, scene summary |
| GeoMeasure maths (PR #3) | JVM tests on synthetic data: level angles, homography, distance transform, thinning, corner snapping, crack width on a drawn card and crack; a crack-width benchmark that renders card or marker photos at random poses (`CrackWidthBenchmarkTest`); level readings under simulated sensor noise (`LevelNoiseTest`) |
| QR room tags | JVM round trip: encode, decode from a luminance plane, payload matching; wrong-room safety (foreign, damaged and other-flat codes, a neighbouring tag in view); `QrDecodeBenchmark` on synthetic camera frames, run on demand |
| Report building, hashing, verification, tamper cases | JVM unit tests, using a software key in place of Keystore |
| Intent parser | JVM tests over a fixed utterance list (English, Hindi, Hinglish) |
| Repository rules and model loading | Instrumented tests (`app/src/androidTest`) on the emulator or a phone: review edits, original type, delete with shared evidence files, refusals after signing, stale model copy replaced |
| Keystore, biometric, camera, mic, QR | Manual checks on both phones, logged in `docs/validation.md` |
| Live Scan stability | 10-minute soak on the iQOO Z10: crashes, peak memory, temperature, fps |
