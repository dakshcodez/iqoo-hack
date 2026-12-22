# GharParakh 2.0

An offline, on-device AI property commissioning and handover inspector for new flats, built for the iQOO Builders Cup (Smart Living track).

Knock on tiles to build a colour-coded acoustic tile heatmap, scan builder specification PDFs with offline OCR to verify promised fixtures, run guided electrical/plumbing/door/appliance checks, measure tilt and crack width, and log findings by voice in English, Hindi or Hinglish. At the end the phone produces a report signed with a hardware-backed key unlocked by your fingerprint, and a second phone can verify that nobody altered a single byte afterwards. Everything runs locally on the phone: the app has no internet permission.

**Status:** Round 2 prototype (GharParakh 2.0 merged into `main`). Measured numbers, and what has not been measured yet, are in [docs/validation.md](docs/validation.md).

## What it does

| Module | What you get | Runs on |
| --- | --- | --- |
| **TapSound & SoundSense** | Raw 48 kHz `UNPROCESSED` knock capture, live waveform & spectrogram, 4×4 acoustic tile heatmap with 3-tap median & room baseline calibration, WAV export, plus **DoorCheck** and **WaterFlow** audio evidence | 48-feature Kotlin DSP (exact parity with Python) + baseline screening rule |
| **PromiseCheck** | Offline builder specification PDF & image OCR extraction, room-wise requirement comparison across 4 states (`Matched`, `Possible mismatch`, `Missing`, `Manual verification`) with exact source excerpts | `PdfStreamTextExtractor` + bundled Tesseract 4 (`eng.traineddata`) |
| **FixtureCheck** | Guided room commissioning across **Electrical** (Safety First banner, closed switches only), **Doors & Windows** (audio evidence), **Plumbing** (flow/leak audio & video keyframe) and **Appliances** (brand/model/serial OCR), auto-linked to PromiseCheck specs | On-device OCR, CameraX & AudioRecord |
| **VisionInspect** | Live camera overlay of possible cracks, peeling plaster and possible damp (labelled experimental visual screening), only on walls, floors and ceilings | Our surface model (MobileNetV3-Small) plus DeepLabV3+ segmenter and EfficientDet-Lite0, CPU |
| **GeoMeasure** | Live inclinometer with 180° flip-test bias calibration, repeated readings, and crack width from a photo with a bank card or printed 50 mm marker | Phone motion sensors and our own geometry code |
| **VoiceGuide** | Hold to talk or type in English, Hinglish or Hindi ("kitchen mein seelan hai") to create structured room findings | Android's on-device recogniser; keyword parser, plus optional Qwen3-0.6B model pack |
| **SpatialPin** | QR room tags (NFC reader/writer prepared for iQOO 16), interactive **3D & 2D floor plan** with numbered pins, chronological **evidence timeline**, room completion %, and **360° room viewer** | ZXing, Compose 2D/3D layout & bundled sample panoramas |
| **Live Scan** | Camera, tap test and level on one screen, with thermal back-off and a telemetry CSV | All of the above |
| **TrustReport** | Review findings, sign with your fingerprint, share a `.gpr` bundle and EN/HI PDF copy (with floor plan, pins, tile maps & commissioning results); offline Verifier checks signature, attestation, hashes and runs a 1-byte tamper demo | Android Keystore (ECDSA P-256, TEE or StrongBox) |

Also: a **Device Audit** measuring sensors, cameras, mics, speakers, Keystore TEE, thermal headroom and OCR readiness; an **About** screen with licences and model hashes; and full English / Hindi UI resources.

## Install

Requirements: an Android phone on Android 10 or later (arm64), with a fingerprint enrolled for signing.

**From source** (Android Studio provides the SDK and the JDK):

```bash
export JAVA_HOME=/opt/android-studio/jbr   # Android Studio's bundled JDK; the path differs by OS
./gradlew assembleRelease                  # shrunk arm64 APK, signed with the debug key
adb install -r app/build/outputs/apk/release/app-release.apk
```

`./gradlew installDebug` gives a debug build instead. For the Android emulator (x86_64), add `-Pgharparakh.abis=x86_64` to `assembleRelease`.

**Optional language model** (343 MB, one-time setup, not needed for the inspection flow). Without it, VoiceGuide uses its keyword parser:

```bash
curl -LO https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm
adb push Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm /sdcard/Android/data/com.gharparakh/files/models/
```

The app checks the file's SHA-256 before loading it (`docs/licenses.md`). Speech recognition needs the phone's offline speech pack for the language (Settings, usually under Languages or Google voice typing).

## Try it

**Fastest walkthrough (no flat or printed spec needed):**

1. Install the APK and open GharParakh (it opens clean by default).
2. Tap **More → Load demo inspection (Sample data)** to create **`Flat 4B, Sunshine Heights (DEMO)`** offline with all features populated (all seeded items are clearly labelled synthetic demo data — see [docs/DEMO_DATASET.md](docs/DEMO_DATASET.md)).

**Real inspection:**

1. Turn on airplane mode.
2. **New inspection**: name the flat and choose rooms. Optionally print room QR codes from the room hub.
3. In a room: **Tile scan (SoundSense)**, **PromiseCheck**, **FixtureCheck**, **Camera scan (VisionInspect)**, **Measure (GeoMeasure)** or **Voice (VoiceGuide)**.
4. Review pins on the **3D / 2D Floor plan** and **Timeline**.
5. **Review and sign**: touch the fingerprint sensor to seal the `.gpr` bundle and EN/HI PDF copy.
6. On a second phone, open **Verify a report** and try the **tamper test** to see one changed byte fail.

## Honest limits

- A signature proves the report was not changed after signing. It does not prove a photo is genuine or a finding is correct.
- The fingerprint only unlocks the signing key. The app never sees fingerprint data.
- Tap results depend on the surface, the room and how you knock. The rule is not yet fitted on real recordings.
- Camera boxes are suggestions from a model trained on public photos, not yet tested on Indian flats. "Possible damp" is not a diagnosis.
- Crack width is an estimate with a range, only as good as the scale reference in the photo.
- Every model runs on the CPU. GPU and NPU are not used yet.
- This is a screening and evidence tool, not an engineer's survey.

## Repository

- How we work and what matters: [CLAUDE.md](CLAUDE.md)
- How it is built: [ARCHITECTURE.md](ARCHITECTURE.md)
- What we decided and why: [DECISIONS.md](DECISIONS.md)
- What we measured: [docs/validation.md](docs/validation.md)
- GharParakh 2.0 development log: [docs/gharparakh-2.0-devlog.md](docs/gharparakh-2.0-devlog.md)
- Built-in demo / sample dataset: [docs/DEMO_DATASET.md](docs/DEMO_DATASET.md)
- What each phone can do: [docs/device-audit.md](docs/device-audit.md)
- Licences and attribution: [docs/licenses.md](docs/licenses.md)
- Training scripts for the models: [ml/](ml/)

Tests: `./gradlew testDebugUnitTest` (JVM) and `./gradlew connectedDebugAndroidTest` (needs a phone or emulator).

Team: Daksh and Prakartii.
