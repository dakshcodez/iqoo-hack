# GharParakh 2.0 — Demo / Sample Dataset Manifest

> **Important:** Every asset listed below is a **SYNTHETIC / DEMO TEST FIXTURE** created for smooth end-to-end walkthroughs and video recording. None of these files are real-world accuracy benchmarks or builder agreements.

## 0. Built-In One-Tap Demo Inspection (Bundled Inside the APK)

Open **GharParakh → More → Load demo inspection (Sample data)** to create **`Flat 4B, Sunshine Heights (DEMO)`** completely offline with **zero external files needed**:

- **SpatialPin:** 6 rooms (`Living room`, `Kitchen`, `Bedroom 1`, `Bedroom 2`, `Bathroom 1`, `Balcony`), 4 QR-tagged, every finding pinned on the 2D/3D floor plan with staggered timestamps (`09:12`–`09:58`).
- **TapSound / SoundSense:** Two 4×4 Acoustic Tile Heatmaps (`Kitchen`: 12 solid, 2 uncertain, 2 hollow-like; `Living room`: 10 solid, 1 uncertain, 1 hollow-like, 4 untested for live tapping) with synthesized 48 kHz WAV impact playback and heatmap PNGs attached as findings.
- **PromiseCheck:** 8 builder-spec items covering all 4 states (`MATCHED`, `POSSIBLE_MISMATCH`, `MISSING`, `REQUIRES_MANUAL_VERIFICATION`) plus bundled 3-page PDF in `assets/demo/DEMO_SYNTH_RERA_Spec_3Page.pdf`.
- **FixtureCheck:** All 4 categories populated (`ELECTRICAL` switchboards, `DOOR_WINDOW` rattle with audio WAV, `PLUMBING` dripping tap with audio WAV, `APPLIANCE` Havells geyser `MONZA-EC-25L` nameplate PNG).
- **VisionInspect:** Synthetic crack (+ 50 mm marker), damp-like stain (experimental visual screening note), and flaking paint PNGs.
- **GeoMeasure:** Floor inclination (`0.4°`), wall plumb (`0.9°`), and crack width (`1.8 mm`, range `1.5–2.1 mm`).
- **VoiceGuide:** Sample English, Hinglish, and Hindi defect logs.
- **TrustReport:** Ready-to-sign draft inspection containing real hashed photos and audio clips — tap **Continue to sign** to sign with fingerprint, export `.gpr` + PDF, verify offline, and run the 1-byte tamper demo.

## 1. On-Device Locations (pushed to iQOO Z10 `I2407`)

| Module | File | Device Path | Purpose |
| --- | --- | --- | --- |
| SoundSense / TileTap | `SYNTH_solid_tile_tap.wav`, `SYNTH_solid_vitrified_tap.wav`, `SYNTH_solid_marble_tap.wav` | `/sdcard/Music/GharParakh_Synth/` | Short-decay, higher-pitch solid baseline knocks (48 kHz mono PCM16) |
| SoundSense / TileTap | `SYNTH_hollow_tile_tap.wav`, `SYNTH_hollow_corner_tap.wav`, `SYNTH_hollow_center_tap.wav` | `/sdcard/Music/GharParakh_Synth/` | Longer-ringing low resonant hollow-like knocks (48 kHz mono PCM16) |
| SoundSense / TileTap | `SYNTH_borderline_edge_tap.wav` | `/sdcard/Music/GharParakh_Synth/` | Mixed/borderline decay knock for Uncertain screening state |
| SoundSense / DoorCheck | `SYNTH_door_knock_creak_lock.wav`, `SYNTH_window_sliding_rattle.wav` | `/sdcard/Music/GharParakh_Synth/` | Door knocks/creak/lock latch + sliding window rattle |
| SoundSense / WaterFlow | `SYNTH_water_flow_drip.wav`, `SYNTH_pipe_hiss_leak.wav` | `/sdcard/Music/GharParakh_Synth/` | Steady tap rush + resonant drips + suspected pipe hiss leak |
| VoiceGuide (EN) | `DEMO_SYNTH_voice_crack_bedroom.wav`, `DEMO_SYNTH_voice_damp_bathroom.wav`, `DEMO_SYNTH_voice_hollow_kitchen.wav` | `/sdcard/Music/GharParakh_Synth/` | English defect/room logging demo utterances |
| VoiceGuide (Hinglish) | `DEMO_SYNTH_voice_hinglish_sample.wav` | `/sdcard/Music/GharParakh_Synth/` | "Bedroom mein window ke paas crack hai" |
| PromiseCheck (PDF) | `DEMO_SYNTH_Builder_Specification_RERA.pdf`, `DEMO_SYNTH_RERA_Spec_3Page.pdf` | `/sdcard/Download/GharParakh_Demo_Fixtures/` | 1-page and 3-page selectable-text RERA sample specs |
| PromiseCheck (OCR Image) | `DEMO_SYNTH_Builder_Spec_Page1.png` | `/sdcard/Download/GharParakh_Demo_Fixtures/` | High-contrast rendered spec sheet for offline Tesseract OCR |
| PromiseCheck (Mismatch) | `DEMO_SYNTH_switches_mismatch_3of4.png` | `/sdcard/Download/GharParakh_Demo_Fixtures/` | 3 switches observed vs 4 promised demo photo |
| FixtureCheck (OCR) | `DEMO_SYNTH_appliance_geyser_label.png` | `/sdcard/Download/GharParakh_Demo_Fixtures/` | Havells MONZA-EC-25L brand/model/serial nameplate for OCR |
| VisionInspect (Stills) | `DEMO_SYNTH_wall_clean_plain.png`, `DEMO_SYNTH_wall_hairline_crack.png`, `DEMO_SYNTH_wall_damp_patch.png`, `DEMO_SYNTH_wall_flaking_paint.png` | `/sdcard/Download/GharParakh_Demo_Fixtures/` | Clean wall, hairline crack, damp-like stain, flaking paint |
| GeoMeasure | `DEMO_SYNTH_Crack_Wall_With_50mm_Marker.png` | `/sdcard/Download/GharParakh_Demo_Fixtures/` | Synthetic diagonal wall crack (~2 mm scale) with 50 mm reference square |
| VisionInspect walkthrough | `DEMO_SYNTH_VisionInspect_Wall.gif` | `/sdcard/Movies/GharParakh_Demo/` | Animated wall pan showing crack + damp-like patch |
| FixtureCheck walkthrough | `DEMO_SYNTH_FixtureCheck_Walkthrough.gif` | `/sdcard/Movies/GharParakh_Demo/` | Animated closed switchboard, door latch, and tap drip sequence |

## 2. Built-In Sample Spec (PromiseCheck)

Inside the app, tapping **Sample spec** on PromiseCheck loads the built-in *Sample RERA Annexure-B (Demo)* and extracts **23 room-wise requirements** (Balcony, Bathroom 1, Kitchen, Living Room, Master Bedroom) immediately offline with **0 cloud calls**.

## 3. Acoustic Signal Summary of Synthetic Tile Clips (NOT accuracy metrics)

| Clip | Sample Rate | Duration | Peak | RMS | Dominant Freq | Spectral Centroid |
| --- | --- | --- | --- | --- | --- | --- |
| `SYNTH_solid_tile_tap.wav` | 48 kHz | 3.00 s | -1.7 dBFS | -32.5 dBFS | 2150 Hz | 4684 Hz |
| `SYNTH_hollow_tile_tap.wav` | 48 kHz | 3.00 s | -1.7 dBFS | -22.1 dBFS | 464 Hz | 2055 Hz |
| `SYNTH_door_knock_creak_lock.wav` | 48 kHz | 4.20 s | -1.4 dBFS | -25.4 dBFS | 144 Hz | 4200 Hz |
| `SYNTH_water_flow_drip.wav` | 48 kHz | 4.50 s | -1.4 dBFS | -17.4 dBFS | 1561 Hz | 3412 Hz |

## 4. Recommended 5-Minute Live Demo Click Path

1. **Home Dashboard** — tap **More → Load demo inspection (Sample data)** to open **`Flat 4B, Sunshine Heights (DEMO)`** (progress ring, equal-height stats, quick shortcuts)
2. **Acoustic Tile Scan (`SoundSense`)** — live 48 kHz waveform + spectrogram, 4×4 colour-coded tile heatmap (solid / uncertain / hollow-like anomaly), tile inspector, replay recorded impact WAV, export map to report
3. **PromiseCheck** — tap **Sample spec** (or upload `DEMO_SYNTH_RERA_Spec_3Page.pdf`) → view all 4 states (`Matched`, `Possible mismatch`, `Missing`, `Manual verification`)
4. **FixtureCheck** — room pills, `Electrical` (Safety First banner), `Doors`, `Plumbing`, `Appliances` (Havells geyser OCR plate), linked promised specs from PromiseCheck
5. **SpatialPin** — **3D view**, **2D plan**, **Timeline** (13 events), and **360° room viewer** using the bundled sample panoramas
6. **TrustReport (`Report → Continue to sign`)** — fingerprint-gated ECDSA P-256 TEE signing, `.gpr` bundle + EN/HI PDF copy, offline Verifier, and 1-byte tamper demo (`Invalid`)

## 5. Verified Reference Hardware Summary (Round 2)

| Device | SoC | Key Measured Results (`docs/validation.md`) |
| --- | --- | --- |
| **iQOO Z10 5G (`I2407`)** | Qualcomm Snapdragon 7s Gen 3 (`SM7635`) | `398.9 Hz` IMU, `LEVEL_3` camera, `48 kHz UNPROCESSED` mic, `4.96 ms/tile` VisionInspect CPU, `59 ms` TEE key gen, `12.7 ms` ECDSA sign, thermal headroom `0.77` |
| **Samsung Galaxy F34** | Tested secondary device | `285 ms` TEE key gen, `16 ms` ECDSA sign, `527 ms` PDF w/ floor plan, `openssl verify` OK, `224–236 ms` TapSound latency |

GPU / Qualcomm NPU delegates, NFC room tags and physical lens routing are prepared for Day-0 benchmarking on the loaned **iQOO 16** at the Bengaluru Final and are not claimed as measured yet.

## 6. Honest Limits to State During the Demo

- TileTap uses an **uncalibrated baseline-comparison screening rule** until real labelled hollow-tile WAVs are collected and trained; never quote a real-world hollow-tile accuracy number.
- VisionInspect dampness detection is labelled **experimental visual screening** until retrained with clean real-wall phone photos.
- The digital signature proves a report **was not altered after signing**; it does not certify the engineering correctness of a finding.
- Synthetic/demo clips and specs are strictly for functional testing and demo playback, not accuracy validation.
