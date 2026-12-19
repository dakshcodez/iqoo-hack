# Device audit

Raw capability output per phone. The in-app audit (More → Device audit) writes `audit-<model>-<time>.json` and `.md` to `files/audit/`; pull them with `adb pull /sdcard/Android/data/com.gharparakh/files/audit/` and paste the Markdown here. Older entries came from `adb` and say which command was used.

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

### In-app audit (release build): samsung SM-E346B

- App: GharParakh 0.1.0 (release)
- Started: 2026-12-17T21:29:46.014944+05:30
- Duration: 21007 ms
- Every value below was read or measured on this phone by the in-app audit. Values marked UNVERIFIED or n/a were not measured.

#### Device

| Item | Value | Note |
| --- | --- | --- |
| manufacturer | samsung |  |
| model | SM-E346B |  |
| device | m34x |  |
| android | 16 (SDK 36) |  |
| security patch | 2026-08-05 |  |
| SoC | Samsung s5e8825 |  |
| hardware / board | s5e8825 / s5e8825 |  |
| ABIs | arm64-v8a, armeabi-v7a, armeabi |  |
| CPU cores | 8 |  |
| total RAM | 5388 MiB |  |
| available RAM | 1713 MiB | at the time of the audit |
| low RAM device | false |  |
| app heap limit | 256 MiB (large heap 512 MiB) |  |

#### Camera

| Item | Value | Note |
| --- | --- | --- |
| logical camera IDs | 0, 1, 2, 3 |  |
| camera 0 facing | back | hardware level LIMITED |
| camera 0 max YUV | 4080x3060 |  |
| camera 0 max JPEG | 4080x3060 |  |
| camera 0 AE fps ranges | [15,15], [15,20], [20,20], [24,24], [8,30], [10,30], [15,30], [30,30] |  |
| camera 0 focal lengths | 4.00 mm |  |
| camera 0 flash | true |  |
| camera 1 facing | front | hardware level LIMITED |
| camera 1 max YUV | 4128x3096 |  |
| camera 1 max JPEG | 4128x3096 |  |
| camera 1 AE fps ranges | [15,15], [15,20], [20,20], [24,24], [8,30], [10,30], [15,30], [30,30] |  |
| camera 1 focal lengths | 3.38 mm |  |
| camera 1 flash | false |  |
| camera 2 facing | back | hardware level LIMITED |
| camera 2 max YUV | 3264x2448 |  |
| camera 2 max JPEG | 3264x2448 |  |
| camera 2 AE fps ranges | [15,15], [15,20], [20,20], [24,24], [8,30], [10,30], [15,30], [30,30] |  |
| camera 2 focal lengths | 1.64 mm |  |
| camera 2 flash | false |  |
| camera 3 facing | front | hardware level LIMITED |
| camera 3 max YUV | 3712x2556 |  |
| camera 3 max JPEG | 3712x2556 |  |
| camera 3 AE fps ranges | [15,15], [15,20], [20,20], [24,24], [8,30], [10,30], [15,30], [30,30] |  |
| camera 3 focal lengths | 3.38 mm |  |
| camera 3 flash | false |  |

#### Sensors

| Item | Value | Note |
| --- | --- | --- |
| ICM42632M Accelerometer | android.sensor.accelerometer, TDK Invensense | minDelay 2000 µs, maxDelay 160000 µs |
| MMC5633 Magnetometer | android.sensor.magnetic_field, Memsic | minDelay 8000 µs, maxDelay 160000 µs |
| ICM42632M Gyroscope | android.sensor.gyroscope, TDK Invensense | minDelay 2000 µs, maxDelay 160000 µs |
| TCS3701 Light | android.sensor.light, AMS, Inc. | minDelay 200000 µs, maxDelay 200000 µs |
| MMC5633 Magnetometer Uncalibrated | android.sensor.magnetic_field_uncalibrated, Memsic | minDelay 8000 µs, maxDelay 160000 µs |
| ICM42632M Gyroscope Uncalibrated | android.sensor.gyroscope_uncalibrated, TDK Invensense | minDelay 2000 µs, maxDelay 160000 µs |
| Significant Motion | android.sensor.significant_motion, Samsung Inc. | minDelay -1 µs, maxDelay 0 µs, wake-up |
| Step Detector | android.sensor.step_detector, Samsung Inc. | minDelay 0 µs, maxDelay 0 µs |
| Step Counter | android.sensor.step_counter, Samsung Inc. | minDelay 0 µs, maxDelay 0 µs |
| Tilt Detector | android.sensor.tilt_detector, Samsung Inc. | minDelay 0 µs, maxDelay 0 µs, wake-up |
| Pick Up Gesture | android.sensor.pick_up_gesture, Samsung Inc. | minDelay -1 µs, maxDelay 0 µs, wake-up |
| Device Orientataion | android.sensor.device_orientation, Samsung Inc. | minDelay 0 µs, maxDelay 0 µs |
| Interrupt Gyroscope | com.samsung.sensor.interrupt_gyro, Samsung Inc. | minDelay 20000 µs, maxDelay 20000 µs |
| Scontext | com.samsung.sensor.sensorhubs, Samsung Inc. | minDelay 0 µs, maxDelay 20000 µs |
| TCS3701 Light CCT | com.samsung.sensor.light_cct, AMS, Inc. | minDelay 200000 µs, maxDelay 200000 µs |
| Call Gesture | com.samsung.sensor.call_gesture, Samsung Inc. | minDelay 0 µs, maxDelay 0 µs, wake-up |
| Wake Up Motion | com.samsung.sensor.wake_up_motion, Samsung Inc. | minDelay 0 µs, maxDelay 0 µs, wake-up |
| TCS3701 Auto Brightness Sensor | com.samsung.sensor.autobrightness, AMS, Inc. | minDelay 200000 µs, maxDelay 200000 µs |
| VDIS Gyroscope | com.samsung.sensor.vdis_gyro, Samsung Inc. | minDelay 10000 µs, maxDelay 10000 µs |
| Aois Sensor | com.samsung.sensor.gyroscope_aois, Samsung Inc. | minDelay 1000 µs, maxDelay 1000 µs |
| Device Orientataion Wake Up | android.sensor.device_orientation, Samsung Inc. | minDelay 0 µs, maxDelay 0 µs, wake-up |
| SBM | com.samsung.sensor.sar_backoff_motion, Samsung Inc. | minDelay -1 µs, maxDelay 0 µs, wake-up |
| Hover Proximity | com.samsung.sensor.hover_proximity, Samsung Inc. | minDelay 0 µs, maxDelay 0 µs, wake-up |
| Touch Pocket | com.samsung.sensor.touch_proximity_pocket, Samsung Inc. | minDelay 0 µs, maxDelay 0 µs, wake-up |
| A96T3X6 Grip sensor | com.samsung.sensor.grip, ABOV | minDelay 0 µs, maxDelay 200000 µs, wake-up |
| Grip Notifier Sensor | com.samsung.sensor.grip_reset_notifer, Virtual | minDelay 0 µs, maxDelay 0 µs, wake-up |
| Motion Sensor | , Samsung Electronics | minDelay 0 µs, maxDelay 0 µs |
| Ear Hover Proximity Sensor (ProToS) | android.sensor.proximity, Samsung Electronics. | minDelay 0 µs, maxDelay 0 µs, wake-up |
| Camera Light Sensor | , Samsung | minDelay 200000 µs, maxDelay 0 µs |
| Samsung Game Rotation Vector Sensor | android.sensor.game_rotation_vector, Samsung Electronics | minDelay 10000 µs, maxDelay 0 µs |
| Samsung Gravity Sensor | android.sensor.gravity, Samsung Electronics | minDelay 10000 µs, maxDelay 0 µs |
| Samsung Linear Acceleration Sensor | android.sensor.linear_acceleration, Samsung Electronics | minDelay 10000 µs, maxDelay 0 µs |
| Samsung Rotation Vector Sensor | android.sensor.rotation_vector, Samsung Electronics | minDelay 10000 µs, maxDelay 0 µs |
| Samsung Orientation Sensor | android.sensor.orientation, Samsung Electronics | minDelay 10000 µs, maxDelay 0 µs |
| measured accelerometer rate | 498.9 Hz | 2495 events in 5 s at SENSOR_DELAY_FASTEST, minDelay allows 500 Hz |
| measured gyroscope rate | 499.0 Hz | 2495 events in 5 s at SENSOR_DELAY_FASTEST, minDelay allows 500 Hz |
| measured rotation vector rate | 124.9 Hz | 623 events in 5 s at SENSOR_DELAY_FASTEST, minDelay allows 100 Hz |

#### Audio

| Item | Value | Note |
| --- | --- | --- |
| UNPROCESSED source supported | false | AudioManager property |
| output sample rate | 48000 Hz |  |
| output frames per buffer | 192 |  |
| capture rates accepted | 8000, 16000, 22050, 44100, 48000, 96000 | mono 16-bit, by getMinBufferSize; not recorded at each |
| start-up silence (VOICE_RECOGNITION) | 83 ms | digital zeros before the first non-zero sample |
| noise floor source | VOICE_RECOGNITION | actual rate 48000 Hz |
| noise floor (RMS) | -36.1 dBFS | 192000 samples after skipping 1000 ms; depends on the room |
| peak | -15.1 dBFS |  |

#### Haptics

| Item | Value | Note |
| --- | --- | --- |
| vibrator | present |  |
| amplitude control | false |  |
| primitive CLICK | false |  |
| primitive TICK | false |  |
| primitive THUD | false |  |
| effect EFFECT_CLICK | no |  |
| effect EFFECT_TICK | no |  |
| effect EFFECT_HEAVY_CLICK | no |  |

#### NFC

| Item | Value | Note |
| --- | --- | --- |
| FEATURE_NFC | true |  |
| adapter | present |  |
| enabled | true |  |

#### Biometric and Keystore

| Item | Value | Note |
| --- | --- | --- |
| canAuthenticate(BIOMETRIC_STRONG) | SUCCESS |  |
| canAuthenticate(BIOMETRIC_WEAK) | SUCCESS |  |
| FEATURE_STRONGBOX_KEYSTORE | false |  |
| default key generation | 44.9 ms | EC P-256, no user auth, one run |
| default key security level | TRUSTED_ENVIRONMENT (TEE) | from KeyInfo |
| default key first sign | 8.3 ms | SHA256withECDSA over 32 bytes |
| default key sign median | 7.2 ms | median of runs 2 to 6; signature verifies: true |

#### ML

| Item | Value | Note |
| --- | --- | --- |
| tap classifier | f34 | text model, not LiteRT; not timed. "f34" is an R8-renamed class name, fixed after this run: the audit now writes the model's name (tap-rule 1-uncalibrated) |
| crack model requested backend | CPU |  |
| crack model | surface-mnv3s 20261217 |  |
| crack model actual backend | CPU | what compiled, not what was requested |
| crack model median (wall) | 6.84 ms | 20 runs after 3 warm-up, 224x224 input; min 6.75, max 6.99 |
| crack model median (LiteRT native) | 6.53 ms | as LiteRT reports it |
| GPU | not attempted | litert-gpu is not on the classpath; UNVERIFIED |
| NPU | not attempted | never claimed until measured (CLAUDE.md rule 3); UNVERIFIED |

#### Thermal

| Item | Value | Note |
| --- | --- | --- |
| thermal status | NONE | at the end of the audit |
| thermal headroom (10 s) | 0.603 | 1.0 means throttling |
| battery temperature at start | 30.2 °C |  |
| battery temperature at end | 30.2 °C |  |
| battery level | 73 % |  |
| 5-minute Live Scan run | not measured here | UNVERIFIED until a Live Scan soak is logged |

## iQOO Z10 5G (I2407)

Audited in the app on 2026-12-17 by Prakartii; the summary is in `docs/validation.md` (Device audit). The raw file is still to be pasted here.

## ARCore support

For the Final-round 3D room capture (`room3d/`, behind a flag). Not measured yet: every value is UNVERIFIED until it is read on the phone, for example with `adb shell pm list packages com.google.ar.core`, `adb shell dumpsys package com.google.ar.core | grep versionName`, and the capture screen's own availability check (`ArSupport.check`, logged as `ARCore availability: ...`). The app installs and runs without ARCore: it falls back to typed room sizes.

| Phone | On Google's ARCore supported-device list | `checkAvailability` result | Google Play Services for AR installed (version) | Depth API | Floor plane found / corner taps work | Notes |
| --- | --- | --- | --- | --- | --- | --- |
| iQOO Z10 5G (I2407) | UNVERIFIED | UNVERIFIED | UNVERIFIED | UNVERIFIED | UNVERIFIED | Main demo phone |
| Samsung Galaxy F34 5G (SM-E346B) | UNVERIFIED | UNVERIFIED | UNVERIFIED | UNVERIFIED | UNVERIFIED | Verifier phone |
| iQOO 16 | UNVERIFIED | UNVERIFIED | UNVERIFIED | UNVERIFIED | UNVERIFIED | Final phone, day-zero audit |

Still to check before the pitch says anything about offline AR: capture in airplane mode with Google Play Services for AR already installed (UNVERIFIED), and whether Play Services for AR sends anything over the network during a session (UNVERIFIED). Installing it needs the Play Store once, online; the app says so, and falls back to typed sizes if AR has not started after 20 s on screen.
