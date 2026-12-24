# GharParakh 2.0 Development Log

Branch: `feature/gharparakh-2.0-intelligent-inspection` (branched from `main` at `7874474`)

## Positioning

**GharParakh 2.0 — On-Device Property Commissioning and Handover Intelligence.**
One smartphone that helps homebuyers verify whether a newly constructed flat has been delivered as promised — fully offline in airplane mode, with hardware-backed cryptographic signing (`TrustReport`).

## Development Milestones & Log

### Phase 1 — Branch Setup & Baseline Audit (2026-12-20)
- Created `feature/gharparakh-2.0-intelligent-inspection` from `main` (`7874474`).
- Audited all existing packages (`tap`, `vision`, `geo`, `voice`, `roomtag`, `livescan`, `room3d`, `report`, `data`, `ml`, `telemetry`, `audit`, `inspect`, `ui`), Room schema v2, LiteRT models, and Python training pipelines (`ml/tap`, `ml/vision`).
- Fixed cross-platform path separator assertion in `InspectionFilesTest` (`invariantSeparatorsPath` instead of OS-dependent `path`) so the entire 356-test JVM suite passes cleanly on Windows as well as Linux.

### Phase 2, 3 & 6 — Room v3 Commissioning Schema, TapSound Multi-Model Upgrade & SoundSense Suite (2026-12-20)
- **Room Database v3 (`MIGRATION_2_3`)**: Added `tile_cells`, `promise_requirements`, and `fixture_checks` tables, extended `findings` with `userConfirmed`, `verificationStatus`, `expectedSpec`, and `observedCondition`, and extended `tap_samples` with physical tile metadata (`tileType`, `tapPosition`, `tapForce`, `ambientCondition`). Exported Room schema `3.json`.
- **TapSound `tapfeat-v4` (48 features)**: Added spectral bandwidth (`bandwidth_hz`) and spectral flatness (`flatness_db`) in exact 1e-6 parity between Kotlin (`TapFeatures.kt`) and Python (`ml/tap/features.py`), verified by `TapFeatureParityTest`.
- **Multi-Model Classifier Evaluation (`ml/tap/compare_models.py` & `TapClassifier.kt`)**:
  - Audited open repositories (Zenodo, Figshare, Mendeley, Hugging Face, IEEE DataPort) — confirmed no openly licensed labelled ceramic hollow-tile tap WAV dataset exists; preserved strict physical-tile separation so no unrelated dataset or synthetic weights are shipped as real accuracy.
  - Added Kotlin runtime parsers & evaluators for Random Forest / Gradient Boosted Trees (`TreeEnsembleTapClassifier`) and single-hidden-layer ReLU Neural Networks (`MlpTapClassifier`) alongside `LogisticTapClassifier` and `RuleClassifier`.
  - Benchmarked 8 classifier families on **synthetic taps** from `ml/tap/synth_physics.py` (627 generated taps in 90 generated "spots", 5-fold StratifiedGroupKFold by spot). **SYNTHETIC, NOT ACCURACY:** the generator's class ranges were set by us, so these numbers only rank pipelines on identical signals and must never be quoted as TapSound accuracy. On that set gradient boosting had the best F1 (0.878, ROC-AUC 0.953) and the small MLP the best ROC-AUC (0.958). No learned model ships: with no real labelled taps, the app runs the rule classifier plus same-room baseline comparison.
- **Acoustic Tile Integrity Mapping & SoundSense (`tap/TileIntegrityMap.kt`, `tap/soundsense/`)**:
  - Built room-calibrated `BaselineAnomalyScreener` (comparing tile decay, dominant frequency, attack centroid, low-band attack share, peak Q, and tonal flatness against solid baseline reference tiles in the same room) + `ThreeTapTileAggregator` (3-tap median + disagreement guard).
  - Built interactive visual Tile Integrity Heatmap (`3x3` to `6x4`), per-tile tap history, WAV playback, retest, physical-tile dataset labelling, room-level anomaly percentage, and SHA-256-hashed PNG heatmap + WAV export to findings.
  - Integrated **DoorCheck** (guided door/window operation audio recording + user lock/alignment confirmation) and **WaterFlow** (plumbing flow audio recording + controlled stereo speaker chirp sweep via `AudioTrack`).

### Phase 4 — PromiseCheck: Contract vs Reality AI (2026-12-20)
- **Offline Document Ingestion (`PdfStreamTextExtractor.kt`, `OfflineOcrEngine.kt`)**:
  - Added Apache-2.0 `tesseract4android:4.9.0` and bundled `tessdata_fast/eng.traineddata` (SHA-256 verified before loading, staged on-demand memory lifecycle, zero network or Play Services).
  - Implemented pure-Kotlin `/FlateDecode` digital PDF text stream extractor with automatic fallback to Android `PdfRenderer` + Tesseract LSTM OCR for scanned PDFs and multi-page camera photographs.
- **Structured AI Specification Extraction (`SpecExtractor.kt`)**:
  - Built deterministic Indian English RERA specification parser extracting room names, fixture names, quantities, Indian residential brands, dimensions, materials, finishes, and installation requirements with exact document excerpts.
  - Added optional Qwen3-0.6B LLM JSON extraction with strict anti-hallucination source-grounding validator (`SpecExtractor.parseAndValidateLlmJson`) that strips any brand, material, dimension, or item not verbatim grounded in the source document.
- **4-State Comparison Engine & TrustReport Sync (`PromiseComparator.kt`, `PromiseCheckViewModel.kt`, `PromiseCheckScreen.kt`)**:
  - Implemented `MATCHED`, `MISSING`, `POSSIBLE_MISMATCH`, and `REQUIRES_MANUAL_VERIFICATION`, enforcing the rule that materials/finishes (e.g. granite, SS 304, teak wood) are never certified from visual appearance alone.
  - Verified with `PromiseCheckTest` (5/5 JVM unit tests passing) and integrated discrepancies automatically into `FindingRepository` with hashed document and verification photos.

### Phase 5 — FixtureCheck: Guided Property Commissioning (2026-12-20)
- **Electrical, Door/Window, Plumbing & Appliance Workflows (`fixture/FixtureCommissioningLogic.kt`, `fixture/android/`)**:
  - Added prominent electrical safety guard forbidding opening panels or touching exposed wiring.
  - Added camera switchboard identification (`analyzeSwitchboardImage` + rating/brand OCR) and total-vs-working electrical point checklists.
  - Added door/window 48 kHz operation audio capture + playback with mandatory user lock/alignment confirmation.
  - Added plumbing flow/leakage/drainage checks with photo, video keyframe (`MediaMetadataRetriever`), and audio evidence plus AI dampness visual assist.
  - Added appliance nameplate verification (`OfflineOcrEngine` + `ApplianceLabelParser` + `HouseholdDetector`) capturing brand, model number, and serial number and comparing against `PromiseRequirement` specifications.
  - Verified with `FixtureCheckTest` (4/4 JVM unit tests passing) and synced all malfunctions/mismatches automatically into `FindingRepository`.

### Phase 7 — Spatial Evidence Timeline & NFC Readiness (2026-12-20)
- **Chronological Room-wise Timeline (`inspect/SpatialTimeline.kt`, `inspect/FloorPlanScreen.kt`)**:
  - Built unified 3D Floor Plan / 2D Floor Plan / Chronological Evidence Timeline experience showing timestamp (`HH:mm`), room, category, measurements, confidence chip, photo/audio counts, expected-vs-observed details, and user confirmation checkboxes.
  - Added 4-pillar room-wise commissioning completion percentages (0–100%) rendered on 2D/3D plans, `RoomCard`, and room progress bars.
- **NFC Reader & Sticker Writer Prepared for iQOO 16 (`roomtag/NfcRoomTagSupport.kt`, `RoomTagScanScreen.kt`)**:
  - Added NFC Forum Well-Known Text NDEF codec (`NfcPayloadCodec`) and foreground `NfcAdapter.enableReaderMode` + NTAG213/215 writer on NFC-equipped phones while preserving full QR room tag fallback on non-NFC phones.
  - Verified with `SpatialTimelineAndNfcTest` (3/3 JVM unit tests passing).

### Phase 10, 11, 9, 8, 12 — Report integration, home dashboard, level calibration, vision guard, audit (2026-12-20, Daksh)
- **TrustReport**: `tileMaps`, `promiseChecks` and `fixtureChecks` are signed into report.json (optional keys, so older reports keep their bytes); their recordings and photos go into the `.gpr` bundle and the Verifier's media check covers them. The PDF draws each room's tile grid (green, amber, red, grey, reference tiles starred) and lists promised against observed and each commissioning test; the Verifier shows what else was signed. `ReportCommissioningTest` (4 tests).
- **Navigation**: PromiseCheck and FixtureCheck were not reachable; they now open from the inspection page ("Handover checks") and from the home dashboard.
- **Home**: a card for the inspection in progress with completion, rooms complete, findings (high severity), pending checks, last activity and shortcuts. `HomeDashboardTest` (2 tests).
- **GeoMeasure**: flip-test (reversal) calibration of the phone's level bias, and repeated readings with mean, spread and range. `ReversalCalibrationTest` (4 tests).
- **VisionInspect**: labelled experimental screening; a model's possible-damp box is kept only when it is visibly darker than the surrounding wall (`DampEvidence`, 5 tests). No retrain: there is still no held-out set of real phone photos to validate one against.
- **Device audit**: microphones with reported positions, speaker outputs, connectivity and location features, the OCR engine.
- **Database**: the v2 to v3 migration was simulated against the exported schemas: 10 tables, 0 differences (docs/validation.md).
- **Strings**: every user-visible string in PromiseCheck, FixtureCheck, SoundSense, the timeline and NFC text moved to resources with Hindi (about 219 keys per language).
- **Review fixes** (a read-only crash and data-loss review of the 2.0 modules): deleting a finding no longer deletes evidence files a tile, promise or fixture still uses; a room's tile grid keeps its size when SoundSense reopens; fixture, promise and tile writes re-read the stored row under a lock, so a slow photo analysis or recording cannot overwrite a Save; tile export and spec extraction replace instead of duplicating; background failures are caught and shown; camera targets survive activity recreation; a promised item is "present" only on a detector box or a buyer's count.
- **Release build**: `assembleRelease` (3D room flag off), arm64, 52,303,296 bytes. Tesseract adds about 7.5 MB of native libraries and 4.1 MB of language data. Not yet installed on a phone.

### Phase 13 — Round 2 Merge, Built-In Demo Dataset & Real-Phone Verification (2026-12-20 – 2026-12-24)
- **Built-in Demo Mode (`demo/DemoDatasetSeeder.kt`)**: Added optional one-tap **More → Load demo inspection (Sample data)** creating `Flat 4B, Sunshine Heights (DEMO)` offline with 6 rooms, 13 findings, QR tags, two 4×4 tile heatmaps with playable 48 kHz WAVs, 8 PromiseCheck items across all 4 states, 5 FixtureCheck checks (with audio & Havells geyser nameplate PNG), VisionInspect synthetic scenes, GeoMeasure readings, VoiceGuide EN/Hinglish/Hindi logs, floor-plan pins, timeline, and a ready-to-sign TrustReport. Bundled `assets/demo/DEMO_SYNTH_RERA_Spec_3Page.pdf`.
- **UI/UX & Copy Polish**: Equal-height Home Dashboard stat cards (`ActiveInspectionCard.kt`), fixed `SoundSense` chip/tab wrapping and suppressed false quiet-room bursty-noise warning (`<= -60 dBFS`), fixed `FixtureCheck` 4-tab clipping, and simplified EN/HI strings across SoundSense, PromiseCheck, and FixtureCheck.
- **On-Device Verification (`iQOO Z10 5G / I2407`)**: Installed `app-release.apk` (`52,323,776` bytes, `d807171`), confirmed DB v2→v3 upgrade preserved existing inspections, verified SoundSense 48 kHz `UNPROCESSED` live capture + tile heatmap, PromiseCheck (23 items extracted across 4 states), FixtureCheck, 3D/2D Floor Plan, Timeline, Report review, and one-tap Demo Loader with zero crashes.
- **Merge & Docs**: Merged PR #47 into `main` (`da27c76`), updated `README.md` (`04106e5`) and `docs/DEMO_DATASET.md` (`a474338`) with verified iQOO Z10 (`SM7635`) and Galaxy F34 summaries, and cleaned unused `runCatching` return warnings in `FixtureCheckViewModel.kt` and `NfcRoomTagSupport.kt`.
