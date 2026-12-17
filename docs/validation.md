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

## Live Scan

_No results yet._
