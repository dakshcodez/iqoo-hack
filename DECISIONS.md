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
