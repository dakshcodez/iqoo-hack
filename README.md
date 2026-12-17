# GharParakh

An offline, on-device AI inspector for new flats, built for the iQOO Builders Cup (Smart Living track).

Knock on a tile and the phone tells you whether it sounds hollow. Point the camera at a wall and it marks cracks and damp-like patches. Measure tilt and crack width, and say findings out loud in English, Hindi or Hinglish. At the end the phone produces a defect report signed with a hardware-backed key that your fingerprint unlocks, and a second phone can check that nobody changed it afterwards. Everything runs on the phone: the app has no internet permission.

**Status:** Round 2 prototype. Every module below is on `main`. Measured numbers, and what has not been measured yet, are in [docs/validation.md](docs/validation.md).

## What it does

| Module | What you get | Runs on |
| --- | --- | --- |
| **TapSound** | Knock near the phone; it hears the tap and rates the spot as solid, hollow or uncertain, with a spectrogram | A decay-time rule (starting thresholds, not yet fitted on recorded taps) |
| **VisionInspect** | Live camera overlay of possible cracks and possible damp, only on walls, floors and ceilings; capture saves the photo and the overlay as evidence | Our surface model (MobileNetV3-Small) plus Google's wall/floor segmenter and object detector, CPU |
| **GeoMeasure** | Level and tilt, wall flatness from several points, crack width from a photo with a bank card or our printed marker for scale (with a range) | Phone sensors and our own geometry code |
| **VoiceGuide** | Hold to talk or type: "kitchen mein seelan hai" becomes a damp finding in the kitchen; a summary draft from the saved findings | Android's on-device recogniser; a keyword parser, and Qwen3-0.6B when its model pack is installed |
| **SpatialPin** | QR room tags you print and stick on door frames, a room list, and a schematic floor plan with a numbered pin per finding | ZXing, our own layout code |
| **Live Scan** | Camera, tap test and level on one screen, with thermal back-off and a telemetry CSV | All of the above |
| **TrustReport** | Review findings, sign the report with your fingerprint, share a `.gpr` file and a PDF copy; a Verifier on any phone checks the signature, the key's attestation and every evidence file, and has a tamper demo | Android Keystore (ECDSA P-256, TEE or StrongBox) |

Also: a device audit that measures what the phone's sensors, camera, microphone and chip can do, and an About screen that lists every model and rule actually running, with licences and file fingerprints.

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

1. Turn on airplane mode.
2. **New inspection**: name the flat, keep the default rooms. Optionally print the room QR codes from the room hub.
3. In a room: **Tap test** (knock near the phone on a floor tile), **Camera scan** (point at a wall, Capture), **Measure** (level, or crack width with a bank card next to the crack), **Voice** ("crack on the kitchen wall").
4. Open a finding to set its severity, correct its type, or place it on the **Floor plan**.
5. **Review and sign**: confirm the summary and touch the fingerprint sensor. Share the `.gpr` file and the PDF copy.
6. On a second phone, **Verify a report** and open the `.gpr`. Try **tamper test** to see one changed byte fail.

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
- What each phone can do: [docs/device-audit.md](docs/device-audit.md)
- Licences and attribution: [docs/licenses.md](docs/licenses.md)
- Training scripts for the models: [ml/](ml/)

Tests: `./gradlew testDebugUnitTest` (JVM) and `./gradlew connectedDebugAndroidTest` (needs a phone or emulator).

Team: Daksh and Prakartii.
