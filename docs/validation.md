# Validation

Every test we ran: what, how, on which phone, and the numbers, including bad ones. Numbers in the app, demo or deck must come from here (CLAUDE.md rule 1).

Entry format:

```
### <module>: <what was tested> (<date>, <phone>, <owner>)
Setup: ...
Result: ...
Notes / failures: ...
```

## TapSound

### TapSound: Kotlin and Python feature parity (2026-12-17, JVM on the dev laptop, Prakartii)
Setup: `TapFeatureParityTest` runs the Kotlin onset detector and `tapfeat-v1` extractor on `app/src/test/resources/tap/parity.wav` (synthetic taps from `ml/tap/parity_fixture.py`) and compares with `parity_expected.csv`, written by the Python port in `ml/tap/`.
Result: onset sample indices identical; all 42 features within 1e-6.
Notes / failures: this checks that training and the app compute the same features. It says nothing about accuracy. No real tap recordings exist yet, so there is **no TapSound accuracy number**.

## VisionInspect

### VisionInspect: crack patch classifier on held-out METU crops (2026-12-17, dev laptop CPU, Prakartii)
Setup: `ml/vision/train_crack_classifier.py --per-class 6000 --head-epochs 2 --fine-epochs 2 --batch 64`. 12,000 crops from the METU set, random split 9600 train / 1200 val / 1200 test, seed 1234. MobileNetV3-Small, 2 epochs head only, then 2 epochs with the top 40% of the backbone unfrozen. The run was cut off during evaluation; `--eval-only` reloaded the saved model and split and finished it.
Result: Keras model on the 1200 test crops: 1200 / 1200 correct (592 crack, 608 no crack). LiteRT fp16 on the first 400 test crops: 400 / 400 (XNNPACK, desktop). LiteRT int8 on the same 400: 391 / 400 (97.75%), and only with the plain built-in kernels because XNNPACK refused to prepare it.
Notes / failures: **This number does not describe real flats.** METU crops are clean bare concrete, and crops from one source photo can land in both train and test, so the split leaks. Tiles, grout lines, paint texture and shadows are not in the data. The app ships the fp16 file. Accuracy on our own phone photos and on-phone latency are still to be measured.

## TrustReport

### TrustReport: sign and verify on one phone (2026-12-17, Galaxy F34 5G SM-E346B, Android 16, Daksh)
Setup: debug build from branch `report/signing`. Test inspection "Signing test flat" with 6 rooms and 0 findings. Signed through the app's sign screen with a real fingerprint, then opened in the in-app Verifier.
Result:
- Fingerprint sensor reports strength 15 (`BIOMETRIC_STRONG`, Class 3) in `dumpsys biometric`; face unlock reports 255 (weak), so only the fingerprint can unlock the key.
- Per-report key generation: 317 ms (one run). Security level TRUSTED_ENVIRONMENT; the phone has no StrongBox feature. Attestation chain of 5 certificates ending at Google's "Key Attestation CA1".
- Signing after the fingerprint: 18 ms (one run). report.json: 1,352 bytes. Bundle: 3.8 kB.
- Verifier: all checks pass. The attestation record says the key needs a strong biometric for every use and was created by `com.gharparakh`.
- Tamper test (one character of the flat label changed in the Verifier's copy): Invalid; the hash check and the signature check fail.
- Independent check on a laptop: the bundle pulled with `adb`, `sha256sum report.json` equals `payloadSha256`, and `openssl dgst -sha256 -verify` with the bundled public key prints "Verified OK". The root's public key matches Google's published list.
Notes / failures: single runs, not averages. Not yet tested: a report with photos, the second phone (iQOO Z10) as the verifier, sharing the file between phones.

### TrustReport: JVM unit tests (2026-12-17, laptop, Daksh)
Setup: `./gradlew testDebugUnitTest`, software EC P-256 keys standing in for Keystore.
Result: 15 tests pass: valid bundle; one changed character fails the hash and the signature; a signature from another key fails; a swapped and a missing photo are each named; a missing signature.json and a duplicate entry fail the bundle check; non-zip input is rejected; KeyDescription parsing (security level, challenge, per-use biometric, package name, timeout, no-auth keys, truncated input); report.json field mapping.

### TrustReport: PDF copy (2026-12-17, Android emulator Medium_Phone_API_37.0, Daksh)
Setup: instrumented `ReportPdfTest` builds a signed bundle with a drawn photo and overlay, three rooms and eight findings (one with a 40-sentence note), in English and in Hindi, makes the PDF and renders every page back with `PdfRenderer` to PNG for a visual check. JVM `PdfSourceReaderTest` covers the hash checks. Then in the app: "Share PDF copy" on a report signed before the PDF existed, and "Share as PDF" in the Verifier.
Result: 3/3 instrumented and 5/5 JVM tests pass. 5 pages each; the long note breaks across pages; the overlay sits on its photo; Hindi labels, dates and Devanagari render correctly. In the app the PDF for a one-photo report was made in 231 ms (534 kB before the image size was lowered to 1.8 px per point), the camera photo came out upright, and the share sheet opened from both screens. After the tamper test the Verifier hides "Share as PDF".
Notes / failures: the first Hindi run came out in English: inside `Configuration().apply { }`, a bare `locale` named the Configuration's own field. Fixed. Not yet tried on a phone.

## Build

### Build: release APK shrunk with R8 (2026-12-17, dev laptop + Android emulator Medium_Phone_API_37.0, Daksh)
Setup: `main` at a8adf52 plus R8 minification, resource shrinking and ABI filters (release: arm64-v8a; debug: arm64-v8a and x86_64). Sizes from `ls` on the built APKs. Then a release build for x86_64 installed on the emulator and taken through: new inspection, VisionInspect (live, capture), TapSound (listening), review, sign with an emulator fingerprint, Verifier on the same phone.
Result: release APK 13.4 MB for arm64 (15.8 MB for x86_64). Debug APK 99.5 MB (arm64 + x86_64, not shrunk); for comparison, the debug APK of `livescan/core` (all open branches merged, three ABIs) was 149.6 MB. On the shrunk build every step worked: the crack model loaded and ran on CPU, the tap screen listened, signing produced a .gpr and the Verifier passed all checks (key level SOFTWARE on the emulator, as expected). No crash in logcat.
Notes / failures: emulator only; to repeat on the Galaxy F34 and the iQOO Z10. Open branches (VoiceGuide's LiteRT-LM in particular) were not part of this check and need a release-build run after they merge. Also found and fixed: the sign screen did not notice a fingerprint added in Settings while the app was open.

## About screen

### About screen: models list and privacy note (2026-12-17, Android emulator Medium_Phone_API_37.0, Daksh)
Setup: debug build on the emulator, About opened from Home, in English and in Hindi.
Result: the screen lists the crack model (crack-mnv3s, version 20261217, with its licence line and a SHA-256 fingerprint starting faa6 dfcc 88e1 6ef4) as present, and TapSound's classifier as "tap-rule 1-uncalibrated" with the note that it has not been fitted to this phone's taps. The backend line says CPU. The privacy note and the limits rows render in both languages.
Notes / failures: emulator only. The list shows what this build ships; the VoiceGuide models and the scene models will appear once their branches merge.

## Findings and review

### Findings and review: instrumented tests and a manual pass (2026-12-17, Android emulator Medium_Phone_API_37.0, x86_64, Daksh)
Setup: `./gradlew connectedDebugAndroidTest` against the emulator (no phone connected). `FindingRepositoryTest` uses an in-memory Room database; `ModelRegistryTest` uses the bundled crack model. Then a manual pass on the debug APK: new inspection, two captures from the emulator's virtual camera in VisionInspect, open a finding, set severity, change type, edit the note, delete one finding, review screen in English and Hindi, continue to the sign screen. Upgrade check: installed the `main` build, created an inspection with one finding, then installed this build over it.
Result: 6/6 instrumented tests pass (edit, original type kept and cleared, delete keeps a shared file and removes an unshared one, edit and delete refused after signing, stale cached model replaced, wrong hash refused). Manual pass: all steps worked; deleting one finding removed its photo and kept the overlay file the other finding shared (3 evidence files to 2). The database upgrade from version 1 to 2 kept the inspection and its finding, and editing worked afterwards. The crack model loaded on the emulator's CPU.
Notes / failures: emulator only. The emulator has no enrolled fingerprint, so signing was not tried; the read-only view after signing is covered by the instrumented refusal test, not by a manual pass. To repeat on the Galaxy F34 and the iQOO Z10.

## SpatialPin

### SpatialPin: QR room tags on one phone (2026-12-17, Galaxy F34 5G, Daksh)
Setup: debug build from branch `roomtag/qr`. Test inspection "QR test flat" with 6 rooms. The Bedroom 2 code was shown on a laptop screen and scanned with the F34's back camera, hand-held.
Result:
- The scan selected Bedroom 2 in the room hub and marked it as confirmed by QR. Picking Balcony from the list also selected it.
- QR decode time on 1280x720 frames: about 28 ms on average (the app's rolling average over the frames it analysed, from logcat).
- The printable A4 sheet (6 codes) was pulled off the phone, rendered with `pdftoppm` and decoded with `zbarimg`, an independent decoder: all 6 payloads read correctly. The code on the phone's screen also decoded with `zbarimg`.
Notes / failures: one scan, from a screen, not a printed sticker on a door frame. Not yet tested: printed codes in a real room, low light with the torch, the iQOO Z10.

## GeoMeasure

### GeoMeasure: maths unit tests on synthetic data (2026-12-17, JVM, Prakartii)
Setup: `GeoTest` checks level angles from gravity vectors, mm-per-metre conversion, the 4-point homography (maps corners exactly, inverse round-trips), the Euclidean distance transform, thinning, and crack width on a synthetic photo of a card and a drawn crack of known width.
Result: all 12 tests pass.
Notes / failures: synthetic only. Tilt accuracy against a spirit level and crack width against a feeler gauge on a real wall are not measured yet; until then the app shows width ranges and calls tilt a screening check.

## VoiceGuide

### VoiceGuide: JVM tests of the parsers and the summary check (2026-12-17, laptop, Daksh)
Setup: `./gradlew testDebugUnitTest --tests 'com.gharparakh.voice.*'` on `voice/llm` with the review fixes. A scripted fake stands in for the LLM; no model runs in these tests.
Result: 60 tests pass (keyword parser 27, intent validator 10, LLM parser 13, summary 10). They cover English, Hindi and Hinglish commands, negation, room names and numbers, "kamra" meaning the current room, "kitchen se bedroom 2" picking the bedroom, "split AC" not being a crack, the LLM's JSON checks, a retry when its type contradicts the words said, a fallback to the keyword parser when the native library is missing, and invented numbers (digits and number words) in the summary.
Notes / failures: parser accuracy on real speech is not measured here. Speech recognition and Qwen3-0.6B timing on the phones are still to log. Recognition now uses only Android's on-device recogniser, so which phones offer it, and for which languages, also needs checking on each phone.

### VoiceGuide: keyword parser coverage of common flat defects (2026-12-17, laptop, Prakartii)
Setup: `./gradlew testDebugUnitTest --tests 'com.gharparakh.voice.*'` on `voice/coverage`. `DefectCoverageTest` runs the keyword parser on 110 utterances **that we wrote ourselves** (not recorded from users, not from speech recognition): English, Hinglish and Devanagari Hindi (23 in Devanagari), covering plumbing, electrical, doors and windows, tiles, walls, ceilings, railings, the kitchen platform and sink, balcony slope, negation, and room changes. Each utterance is checked for the intent, the finding type, the room and the surface, all four exactly. This is a JVM test; no phone, microphone or model is involved.
Result: before the glossary changes 61 / 110 passed; after them 110 / 110 pass. All 75 VoiceGuide JVM tests pass (coverage 2, keyword parser 31, intent validator 15, LLM parser 17, summary 10).
Notes / failures: 110 / 110 means the glossary covers the sentences we thought of, not that it understands inspectors. The set was written alongside the fixes, so it is not a held-out test. Accuracy on real speech, through the on-device recogniser and with other people's wording, is still to measure on the phones. The main baseline failures were plumbing and electrical faults and pooling water read as a room change, ceiling stains read as finish defects, broken handles read as finish defects, "switch to the kitchen" read as a switch fault, and self-negating phrases ("no earthing", "no slope") read as negations.

## Live Scan

_No results yet._
