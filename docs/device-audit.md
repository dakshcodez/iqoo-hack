# Device audit

Raw capability output per phone. The in-app audit (`audit/`) will write this automatically; until it exists, entries come from `adb` and are marked with the command used.

## Samsung Galaxy F34 5G (SM-E346B), Android 16 (API 36), 2026-12-17, Daksh

Source: `adb shell dumpsys biometric`, `adb shell pm list features`, and a real signing run in the app.

| Item | Value |
| --- | --- |
| Fingerprint sensor | strength 15 = `BIOMETRIC_STRONG` (Class 3) |
| Face unlock | strength 255 = `BIOMETRIC_WEAK` (Class 2), cannot unlock the signing key |
| Keystore feature | `android.hardware.hardware_keystore` = 100 (KeyMint 1.0) |
| StrongBox | not present (no `android.hardware.strongbox_keystore`) |
| App attest key | `android.hardware.keystore.app_attest_key` present |
| Signing key security level | TRUSTED_ENVIRONMENT |
| Attestation chain | 5 certificates, root "Key Attestation CA1" (Google) |
| Key generation | 317 ms (one run) |
| Signing after fingerprint | 18 ms (one run) |
| NFC | yes (not used in Round 2) |

## iQOO Z10 5G (I2407)

_Not audited yet._
