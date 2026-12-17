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

_No results yet._

## VisionInspect

_No results yet._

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

_No results yet._

## VoiceGuide

_No results yet._

## Live Scan

_No results yet._
