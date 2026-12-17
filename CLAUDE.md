# CLAUDE.md

Working instructions for anyone, human or agent, building in this repository. Read this first, then `ARCHITECTURE.md`.

## What this is

**GharParakh** turns an Android phone into an offline, on-device AI inspector for new flats. The user knocks on a wall or tile, and the phone listens, looks and measures. At the end it issues a tamper-evident defect report, signed with a hardware-backed key that the user's fingerprint unlocks.

- Event: iQOO Builders Cup, India Edition (Reskilll x iQOO). Track: Smart Living.
- Stage: **Round 2, the prototype.** Any Android phone may be used.
- Round 2 deliverables: working prototype (APK), demo video, team video, this repo, pitch deck.
- If we qualify: a 30-hour Final on Dec 26–27, 2026 in Bengaluru, on a loaned iQOO 16. HackTracker records device metrics for the whole window.

### Dates

| Date | What |
| --- | --- |
| Dec 17–19 | Build. Feature-complete by the evening of Dec 19 |
| Dec 19–20 | Validation numbers, demo video, team video, pitch deck, submit |
| Dec 22 | Top 15 announced |
| Dec 26–27 | Final on the iQOO 16 |

### Round 2 scoring

Technical merit and feasibility 35, innovation 20, business viability 20, phone readiness 15, team video 10.

## Team and devices

Two people: Daksh and Prakartii.

| Phone | Owner | SoC | NFC | Role |
| --- | --- | --- | --- | --- |
| iQOO Z10 5G (I2407), OriginOS 6, 8 GB RAM | Prakartii | Snapdragon 7s Gen 3 (Hexagon NPU) | **No** | Main inspector phone; stand-in for the iQOO 16's Snapdragon |
| Samsung Galaxy F34 5G | Daksh | Exynos 1280 | **Yes** | Second phone for verifying, cross-vendor check |

Target device for the Final: iQOO 16 (Snapdragon 8 Elite Extreme Gen 6, NFC, ultrasonic fingerprint). Every iQOO 16 capability is **UNVERIFIED** until the day-zero audit.

Training compute: Kaggle free tier or Google Colab.

## Who owns what

The work splits along the phones. Prakartii holds the iQOO, which is the demo phone, so Prakartii owns the modules that have to be tuned on its microphone and camera. Daksh owns the shared foundations and the two-phone signing flow, which the Samsung covers as the verifier.

| Area | Owner | Packages |
| --- | --- | --- |
| Project scaffold: Gradle, theme, navigation, Room database, `ModelRunner`, telemetry base | **Daksh** (lands first, by midday Dec 17) | `ui/`, `data/`, `ml/`, `telemetry/` |
| TrustReport (P0): report.json, Keystore signing, attestation, bundle, PDF, Verifier, tamper demo | **Daksh** | `report/` |
| SpatialPin (P1): QR room tags, printable QR sheet, room list, floor plan with pins | **Daksh** | `roomtag/`, `inspect/` |
| VoiceGuide (P1): speech-to-text, keyword parser, LLM parser, summary draft | **Daksh** | `voice/` |
| Live Scan assembly, thermal back-off, device audit | **Daksh** | `livescan/`, `telemetry/`, `audit/` |
| TapSound (P0): audio capture, spectrogram, onset, features, classifiers, tap data collection and training | **Prakartii** | `tap/`, `ml/tap/` |
| VisionInspect (P0): crack and damp model training on Kaggle, CameraX pipeline, overlay, capture | **Prakartii** | `vision/`, `ml/vision/` |
| GeoMeasure (P1): level, flatness, crack width scaled from a card or printed marker | **Prakartii** | `geo/` |
| Demo video, README, `docs/submission.md` | **Daksh** | |
| Pitch deck, business section | **Prakartii** | |
| Team video | Both | |

Each owner logs their own module's tests in `docs/validation.md` and their own models and libraries in `docs/licenses.md`.

### Schedule per person

| Day | Daksh | Prakartii |
| --- | --- | --- |
| Dec 17 | Scaffold and push by midday. Then TrustReport: Keystore key, BiometricPrompt signing, report.json, Verifier | Before the scaffold lands: start crack-model training on Kaggle, and record taps with any recorder app (48 kHz WAV, one file per spot, labelled solid or hollow). Find a known hollow spot or build the rig. After it lands: TapSound capture, onset detection, spectrogram |
| Dec 18 | TrustReport bundle, attestation, tamper demo, tests on both phones. QR room tags and room list | TapSound features, rule classifier, then learned classifier on the collected data. Tap result with confidence and haptics |
| Dec 19 | Floor plan and pins, PDF, VoiceGuide keyword parser (LLM if time), Live Scan assembly, device audit on both phones. **Feature-complete by evening** | VisionInspect overlay and capture on the iQOO, GeoMeasure level and crack width. **Feature-complete by evening** |
| Dec 20 | Validation numbers, demo video, submission | Validation numbers, pitch deck. Both: team video, submit |

If one P0 module is behind on Dec 19, the other person stops P1 work and helps finish it.

### Working together in git

- Each person works on a short-lived branch per module (`tap/onset`, `report/signing`, and so on), merged into `main` often, at least once a day.
- Stay inside your own packages. Shared files (`build.gradle.kts`, `libs.versions.toml`, the navigation graph, `AndroidManifest.xml`, `strings.xml`) belong to Daksh. Keep edits to them small, and pull before touching them.
- The shared contract is the `Finding` model and `FindingRepository` in `data/`. Change them only after agreeing with the other person.

## Non-negotiable rules

1. **Honesty over polish.** Never invent accuracy numbers, benchmark results, user counts or market statistics. Every figure in the app, demo, deck or docs comes from a test we ran, and the setup is written in `docs/validation.md`. A weak model shows its confidence and says so.
2. **Real on-device AI.** Speech, language, vision and audio models run on the phone. No cloud calls anywhere in the inspection flow. The whole app must work in airplane mode.
3. **Never claim NPU use** until it has been measured running on the NPU. The model layer must let us swap CPU, GPU and NPU backends.
4. **Every risky part has a fallback, built first.** For example, the decay-threshold classifier comes before the learned TapSound model, and the keyword parser before the LLM.
5. **Honest limits appear in the app and the pitch.** A signature proves the report was not changed after signing. It does not prove a photo is genuine or a finding is correct. Crack width is an estimate with a range. Tap sound depends on surface and room. This is a screening and evidence tool, not an engineer's survey.
6. **The fingerprint only authorises use of the key.** The app never sees fingerprint data. Never write "signed with your fingerprint".
7. **Licences.** Record every model, dataset and library with its licence in `docs/licenses.md` before using it. Avoid AGPL (for example Ultralytics YOLO) and unclear "research only" weights. Prefer Apache-2.0, MIT or BSD.
8. **Originality.** All code is written by us in the hackathon window. Do not copy code or assets from existing snagging apps.
9. **On the loaned iQOO 16:** do not root it, sign in to personal accounts, or touch HackTracker.
10. **No AI attribution** anywhere: no `Co-Authored-By` trailers or "generated with" lines in commits, PRs, code comments or docs.

## Priorities and build order

| Priority | Module |
| --- | --- |
| P0 | TapSound, TrustReport, VisionInspect |
| P1 | SpatialPin (QR room tags, floor plan), VoiceGuide, GeoMeasure |
| Deferred to the Final | NFC room tags |
| P1, finale emphasis | Live Scan (combined view, telemetry, thermal back-off) |
| Optional, only after P0 and P1 | Endoscope, carpet-area check |

Do not start a lower-priority module while a higher-priority one is broken. If time slips, cut in this order: Live Scan polish, then GeoMeasure crack width, then the VoiceGuide LLM (keep the keyword parser). **Never cut TapSound or TrustReport.**

## Decisions so far

Full reasoning lives in `DECISIONS.md`. Short version:

- **Native Android:** Kotlin and Jetpack Compose, single Gradle module, `minSdk 29`, package `com.gharparakh`. No cross-platform framework, no backend.
- **Round 2 room tags are printed QR codes plus a manual room list. No NFC stickers.** This is a prototype and proof of concept, and the iQOO Z10 has no NFC anyway. The tag payload and room-setting code path are designed so NFC can be added for the Final (the iQOO 16 has NFC) without changing anything else. Until then, the pitch describes NFC as planned, never as built.
- **TrustReport signs the exact bytes of `report.json`.** The verifier hashes the bytes it received, so there is no re-canonicalisation step to drift between phones.
- **The key is ECDSA P-256 in Android Keystore,** needs strong biometric authentication for every use, and is requested with key attestation. The verifier shows the attested security level (TEE or StrongBox).
- **Models:** small ones (tap classifier, vision) ship inside the APK. Large ones (speech, LLM) arrive as a one-time model pack, either by `adb push` or an in-app import. This is setup, not part of the offline inspection flow.
- **Round 2 runs models on CPU and GPU.** On the iQOO Z10, try the Qualcomm NPU path only after the P0 modules work.

## Repository map

```
CLAUDE.md            this file
ARCHITECTURE.md      system design, modules, data flow, formats
DECISIONS.md         dated log of choices and why
docs/
  validation.md      every test we ran: setup, numbers, failures
  licenses.md        every model, dataset and library with its licence
  device-audit.md    raw audit output per phone
  submission.md      exact Round 2 submission requirements and checklist
app/                 Android app (see ARCHITECTURE.md for packages)
ml/                  training notebooks and scripts (Kaggle/Colab), export to LiteRT
data/                small sample data only; large datasets stay outside git
```

Some of these files do not exist yet. Create each one when the first content for it arrives.

## Commands

Gradle needs a JDK: use the one bundled with Android Studio, not the system Java.

```bash
export JAVA_HOME=/opt/android-studio/jbr    # Android Studio's JDK on Arch
./gradlew assembleDebug                 # build the debug APK
./gradlew installDebug                  # install on the connected phone
./gradlew assembleRelease               # shrunk arm64 APK for the phones and the submission (debug-key signed)
./gradlew assembleRelease -Pgharparakh.abis=x86_64   # the same, for the emulator
./gradlew testDebugUnitTest             # JVM unit tests (DSP, report hashing, parsers)
./gradlew lint
adb devices -l                          # list connected phones
adb -s <serial> logcat -s GharParakh    # app logs
adb push <model-pack> /sdcard/Android/data/com.gharparakh/files/models/
```

Tools on the dev machine (Arch/Omarchy): `adb` from `android-tools`, and Android Studio from the AUR, which provides the SDK and the JDK. The SDK lives in `~/Android/Sdk`; `local.properties` points at it and is not committed.

`compileSdk` is 37.2 (Compose needs API 37.1 or later to compile against) and `targetSdk` is 37.

## Conventions

- **Logging tag:** `GharParakh`. Measurements of latency, fps, temperature and memory go through `telemetry/`, never ad hoc `Log` calls.
- **Threads:** keep inference, audio capture and camera analysis off the main thread, with one dispatcher each, as described in ARCHITECTURE.md.
- **Strings:** every user-facing string goes in `strings.xml` with a Hindi version in `values-hi`, from day one.
- **UI:** large touch targets and one-handed use, because the user holds a coin or mallet in the other hand. High contrast.
- **Tests:** unit-test the pure logic (onset detection, features, the classifier, report hashing and verification, the intent parser) on the JVM. Hardware paths are checked on the phones and logged in `docs/validation.md`.
- **Mark unknowns as UNVERIFIED** in code comments and docs until they are measured on a real device.
- **Commits:** small and dated by real work, because originality may be checked against git history. Commit messages are imperative and describe the change. No AI attribution.
- **Keep the logs current:** add a line to `DECISIONS.md` whenever you pick between options, and an entry to `docs/validation.md` whenever you measure something.

## Open questions

1. Round 2 deadline time on Dec 20, and the format for each deliverable. Record both in `docs/submission.md`.
2. How much prototype work may carry into the Final, given the "no pre-built product" rule.
3. Whether passive items are allowed at the Final: NFC stickers, a mallet, a printed marker, a second phone.
4. Whether both phones' fingerprint sensors count as Class 3 (`BIOMETRIC_STRONG`). Keystore per-use keys need this. **UNVERIFIED**; the device audit checks it.
