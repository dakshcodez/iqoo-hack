# Decisions

A dated log of choices and why. Newest at the bottom. One entry per decision; if a decision is reversed, add a new entry instead of editing the old one.

## 2026-12-17

- **Native Android with Kotlin and Jetpack Compose, single `:app` module, `minSdk 29`.** Sensors, Keystore, BiometricPrompt, CameraX and on-device ML are first-class on native Android; a cross-platform layer would add risk without benefit for a two-person, four-day build.
- **No NFC stickers for Round 2.** It is a prototype; room tags are printed QR codes plus a manual room list. NFC plugs into the same `RoomTagSource` interface for the Final, where the iQOO 16 has NFC. The iQOO Z10 (main demo phone) has no NFC anyway.
- **Work split by phone.** Prakartii (iQOO Z10, the demo phone) owns TapSound, VisionInspect and GeoMeasure; Daksh (Galaxy F34, the verifier) owns the scaffold, TrustReport, SpatialPin, VoiceGuide, Live Scan assembly and the device audit. See CLAUDE.md.
- **Sign the exact bytes of `report.json`; no re-canonicalisation.** The verifier hashes what it received, so two phones cannot disagree about canonical form.
- **One fresh signing key per report, attested with the report hash as the challenge.** The attestation certificate then binds a hardware-backed key to that exact report. Cheap to do and answers "anyone could sign anything" better than one long-lived key. UNVERIFIED: key generation latency on both phones.
- **Small models in the APK, large models in a one-time model pack.** Speech and LLM models are hundreds of MB; bundling them would make the APK impractical for judges to install.
- **Toolchain versions (latest stable on this date):** AGP 9.5.3 (built-in Kotlin), Kotlin 2.5.0, KSP 2.3.16, Gradle 9.9.4, Compose BOM 2026.12.00, Room 2.8.5, CameraX 1.7.0, Navigation Compose 2.10.2 with type-safe routes, `compileSdk` 37.2 (Compose 1.13 refuses to compile against 37.0) and `targetSdk` 37.
- **No DI framework.** A hand-written `AppContainer` is enough for this size and avoids annotation-processing build time.
- **Room enums are stored by name and the database wipes on schema change** (`fallbackToDestructiveMigration`). Acceptable for the prototype; real migrations before anyone keeps real data.
- **Live Scan gets its own `livescan/` package** instead of living in `vision/`, because Daksh assembles it while Prakartii owns `vision/`.
- **LiteRT and OpenCV are in the version catalog but not yet on the classpath.** They are large; each is added in the commit that first uses it.
- **Visual design:** deep green for trust and saffron for action, warm paper background, Plus Jakarta Sans bundled (OFL) because the app is offline. No dynamic colour, so every phone looks the same in the demo. Light and dark themes; Devanagari falls back to the phone's system font. Main actions sit in a bottom bar that stays above the keyboard.
- **`MainActivity` is a `FragmentActivity`.** The classic `BiometricPrompt` with a `CryptoObject` needs one; it is still a `ComponentActivity`, so Compose is unaffected. The newer `AuthenticationRequest` API in biometric 1.4.0 was not needed.
- **The per-report key is deleted right after signing.** Its public key and attestation chain travel in `signature.json`, so nothing needs the private key again, and no key can ever sign a second report.
- **Key generation order: StrongBox, then TEE, then TEE without attestation as a last resort.** A phone whose attestation fails can still sign, and the verifier shows a warning instead of "secure hardware". The F34 has no StrongBox and attests fine from the TEE.
- **The verifier pins Google's attestation roots** by SHA-256 of their public keys, taken from `https://android.googleapis.com/attestation/root` on 2026-12-17 (three roots, including "Key Attestation CA1" that the F34 chains to). An unknown root is a warning, not a failure: the hash and signature checks still stand, only the hardware claim is unproven. Revocation is not checked, because that needs the network.
- **Verdict rules:** valid means no check failed. A missing or unrecognised attestation is a warning. The red banner states the first failure in plain words ("The report was changed after it was signed"); the technical detail stays in the check list.
- **`report.json` `device` carries `android` (release string) and `sdk` (API level)** instead of one number, because release names such as "16" and API levels such as 36 differ.
- **`.gpr` files open in the Verifier from the share sheet or a file manager**, through `SEND` and `VIEW` intent filters for `application/zip` and `application/octet-stream`. There is no registered MIME type for `.gpr`, so the in-app picker shows all files.
- **The report disclaimer is written in the report's language**, not the phone's, by resolving the string in a locale-specific context.
- **VisionInspect uses a patch classifier over a tile grid, not a detector.** The open crack data with a clear licence (METU, CC BY 4.0) is labelled per crop, not with boxes. Tiles that score above threshold are merged into boxes and must persist for 3 frames before they are drawn. This avoids AGPL detectors such as Ultralytics YOLO.
- **"Possible damp" is a colour and texture heuristic, capped at 0.5 confidence.** There is no licence-clean damp dataset to train on in the time available. The UI never calls it damp, only "possible damp".
- **The app ships the fp16 crack model, not int8.** The int8 export failed XNNPACK preparation on the desktop and scored lower on the same test crops (see docs/validation.md). fp16 is 1.9 MB.
- **TapSound features are one contract, `tapfeat-v1`, implemented twice.** Kotlin in the app and Python in `ml/tap/`. A parity test with a shared WAV fixture keeps them identical, so a model trained in Python reads the same numbers on the phone. Changing a feature means bumping the version, and the classifier refuses a model trained on a different version.
- **The TapSound classifier is a text file, not a LiteRT model.** Logistic regression on 42 standardised features is a dot product; a text model avoids a runtime dependency and is easy to read in review. The rule classifier is the fallback when no trained model is shipped.
- **Each of Prakartii's modules keeps its strings in its own resource file** (`strings_tap.xml`, `strings_vision.xml`, `strings_geo.xml`, with Hindi copies), so the shared `strings.xml` stays conflict-free.
- **GeoMeasure crack width uses four tapped card corners for now.** OpenCV ArUco detection would remove the taps but adds a large dependency; the tapped homography is the fallback built first. Width is always shown with a range.
- **The crack model was trained on the dev laptop's CPU instead of Kaggle.** It was ready sooner than a Kaggle session; the script runs unchanged on a Kaggle GPU for longer runs.
