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
- **LiteRT 2.4.2 and CameraX `camera-view` are on the classpath** for VisionInspect. LiteRT 2.x keeps the classic CPU `Interpreter` but drops `org.tensorflow.lite.gpu.GpuDelegate`; GPU and NPU go through `CompiledModel` with `Accelerator`, which also fits the swappable-backend rule. No separate GPU artifact is added.
- **The tag's `flatId` is derived from the flat label** ("Tower B, 1204" becomes `tower-b-1204`) instead of being stored. Codes printed for a flat keep working when the same flat is inspected again, and the schema does not change. A label with no Latin letters or digits falls back to an id from the inspection, so its codes only work for that inspection.
- **A scanned code only selects a room in the open inspection.** A code from another flat or for a room that is not in this inspection shows a message and changes nothing. A room confirmed by QR records `tagSource = QR`, which the signed report lists as `"tag": "qr"`; signed inspections are never modified.
- **Room codes are shown on screen as well as printed.** Another phone can scan them straight off the screen, which makes the demo work without a printer. The sheet prints through Android's print dialog (which also offers "Save as PDF") or is shared as an A4 PDF with six codes per page.
- **The QR scanner decodes only the Y (brightness) plane of 1280x720 frames with ZXing**, keeping only the latest frame. No ML Kit, so there is no Play Services dependency and nothing leaves the phone.

