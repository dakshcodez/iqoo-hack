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

### TapSound: the peak-over-floor rule on synthetic knocks and bursts (2026-12-18, JVM on the dev laptop, Daksh)

- Setup: the live pipeline (`TapPipeline` with the 1 s start-up hold, `RuleClassifier`, -40 dBFS minimum peak) fed 960-sample blocks of synthetic 48 kHz audio: Gaussian noise at 0.0018 RMS (the detector's floor settled at -54.8 dBFS), plus either five 20 ms white-noise bursts at 4, 6, 8, 10 or 16 times the noise RMS, or one 2 kHz knock (8 ms decay) peaking at -50.5, -44.4, -40.0, -34.0 or -26.0 dBFS. Each case run with the rule at 30 dB and at 20 dB.
- Result: knocks peaking at -40 dBFS or below fired no onset at either setting. The -34 and -26 dBFS knocks (about 21 and 29 dB over the floor) fired and were rejected as "not a knock" at 30 dB; at 20 dB both got a verdict. Bursts at 4x fired nothing; bursts at 6x to 16x fired all 5 onsets, all rejected at 30 dB and all given a Solid or Hollow verdict at 20 dB (one Uncertain at 16x).
- Notes: on level alone the rule cannot tell a short noise burst from a knock; 30 dB only separated them here by also rejecting real-sized knocks. The rule is now 20 dB: missing real knocks is the worse failure for a P0 module, and the start-up hold, the haptic mute and the knock-shape gate cover the false verdicts seen on the iQOO. Synthetic only; nothing here is an accuracy figure. Real coin knocks on both phones are still needed to set it.

### TapSound: false taps with nobody knocking (2026-12-18, iQOO Z10 I2407, Android 16, release build, Prakartii)

- Setup: Tap screen opened three times over adb with the phone lying still, nobody touching it and no knocking, about 6 s each.
- Result before the fix: a verdict on 2 of 3 opens ("Solid, 71%" and "Hollow, 80%"), plus "Uncertain, 61% (1 tap)" on an earlier open. The device audit shows the UNPROCESSED mic starts with 285 ms of digital zeros, so the noise floor warmed up on silence and the first live frames read as an onset. The app also vibrated for every detected sound, a sharp transient a few cm from the mic.
- Fix: digital-silence frames are kept out of the floor; no onset for the first 1 s of live audio; a knock must peak above -40 dBFS and 30 dB over the floor; onsets within 400 ms after the app vibrates are dropped; rejected sounds never vibrate. JVM tests cover a synthetic start-up pop, ambient bursts and the mute.
- Not yet measured on the phone: the 60 s no-knock check and real knocks after the fix (the USB link dropped during the check). Until then TapSound has no on-phone accuracy figure.

### TapSound: microphone path on the phone (2026-12-17, iQOO Z10 I2407, Android 16, Prakartii)
Setup: Tap test screen over adb, phone lying on a desk, no deliberate taps; room noise only.
Result: capture opens on `UNPROCESSED` at 48 000 Hz; noise floor -65 to -63 dBFS. Result shown 222 to 342 ms after an onset (processing 17 to 142 ms). Vibration pulses fired through the vibrator service while listening (40 ms, 80 ms and 12 ms, all confirmed in `dumpsys vibrator_manager`) produced no tap detections.
Notes / failures: the uncalibrated rule showed "Hollow, 100%" for an ordinary sound; it is now capped at 20 to 80% until calibrated. While WhatsApp held the microphone (active capture in `dumpsys media.audio_policy`), every source returned exact digital zeros (-99 dBFS); the app now says the microphone is in use by another app instead of showing nothing. No labelled solid/hollow taps recorded yet, so **no accuracy figure exists**. The vibration test was with the phone on a desk, not hand-held.


### TapSound: Kotlin and Python feature parity (2026-12-17, JVM on the dev laptop, Prakartii)
Setup: `TapFeatureParityTest` runs the Kotlin onset detector and `tapfeat-v1` extractor on `app/src/test/resources/tap/parity.wav` (synthetic taps from `ml/tap/parity_fixture.py`) and compares with `parity_expected.csv`, written by the Python port in `ml/tap/`.
Result: onset sample indices identical; all 42 features within 1e-6.
Notes / failures: this checks that training and the app compute the same features. It says nothing about accuracy. No real tap recordings exist yet, so there is **no TapSound accuracy number**.

### TapSound: first knocks on a phone (2026-12-17, Galaxy F34 5G SM-E346B, Android 16, Daksh)
Setup: release build, Tap test, phone on the floor, knocks with a coin about 1 s apart within 30 cm. Spot A: a floor tile known to be solid. Spot B: a wooden surface as a hollow stand-in (no known hollow tile nearby).
Result: noise floor -50 to -52 dBFS on VOICE_RECOGNITION at 48 kHz; result 224 to 236 ms after the tap, processing 17 to 29 ms. Spot A: Solid, 76% (median of 3 taps); one knock clipped the microphone and the new message said it was not counted. Spot B: Hollow, 77% (median of 3), saved as a Hollow tile finding with its recording. Opening the screen and the Live Scan screen each logged one stray "Hollow 80%" from handling sounds before any knock.
Notes / failures: one solid and one hollow spot, and the hollow one was wood, not a tile; this shows the path works on the phone, not accuracy. The uncalibrated rule calls stray handling sounds hollow; a "New spot" before knocking avoids it. Recorded taps on real hollow tiles are still needed to fit the rule.

### TapSound: synthetic stress test of onsets, gates and features (2026-12-18, laptop, Prakartii). SYNTHETIC, NOT ACCURACY
Setup: `ml/tap/bench_synth.py` (seed 11) on signals from `ml/tap/synth_physics.py`, a physical sketch built from the tap-test literature (DECISIONS.md, 2026-12-18): damped modal sums (solid: 1.5 to 7 kHz, tau 1.5 to 8 ms; hollow: 250 Hz to 2.2 kHz plate modes, tau 8 to 60 ms; the ranges overlap), coin, knuckle and mallet contact pulses (longer over a void), room reverb (RT60 0.2 to 0.8 s, direct-to-reverberant 6 to 20 dB), a phone-mic high-pass at 80 to 200 Hz, PCM16 clipping, and fan, traffic and speech-like noise. No real tile was tapped. The same signals were run through the onset detector before this change (`main` at 27b461f) and after it.
Result, noise only (60 s per row, onsets per minute, raw and after the clip and knock gates):

| Noise | Before: raw / counted | After: raw / counted |
| --- | --- | --- |
| Fan, -55 to -35 dBFS | 0 / 0 | 0 / 0 |
| Traffic, -55 to -35 dBFS | 3 to 5 / 3 | 3 to 5 / 3 |
| Speech-like, -50 to -30 dBFS | 78 to 83 / 39 to 42 | 47 to 51 / 32 to 38 |

Result, taps in noise (2,520 knocks: 8 spots × 15 taps for each of 3 tools in a quiet room, fan, traffic and speech-like noise at two levels; each tap peak 6 to 36 dB over the noise RMS; 3 handling events per spot). Missed knocks by tap-peak-to-noise ratio, before → after: 6 to 12 dB 347 → 356 of 421; 12 to 18 dB 312 → 330 of 478; 18 to 24 dB 161 → 143 of 438; 24 to 36 dB 96 → 39 of 823. Most of the gain is in speech-like noise (for example coin at -45 dBFS, 24 to 36 dB: 15 → 2 of 50 missed). Onsets that matched no knock: 1,431 → 1,001. Real knocks thrown away by the gates: 12 → 3. Handling events that passed both gates: 60 → 63 of 504. Quiet room: 0 of 360 missed before and after.
Result, features (120 spots, 60 per class, 804 taps after the gates, 48 and 44.1 kHz). Direction-free AUC per tap: decay_ms 0.93, attack_centroid_hz 0.81 (new), zcr_hz 0.81, centroid_shift_oct 0.76 (new), attack_low_db 0.70 (new), centroid_hz 0.67, ring_ratio_db 0.60, peak_q 0.58 (new; 0.73 to 0.80 within one tool), dominant_hz 0.56 (0.71 to 0.81 within one tool). By-spot 5-fold logistic regression on taps: tapfeat-v2 features 0.905, tapfeat-v3 0.925, the 6 physics features alone 0.873, decay and dominant only 0.863. The default rule scored 0.785. Training on one tool and testing on another gave 0.72 to 0.89.
Notes / failures: these numbers describe our sketch, not tiles. They show where the pipeline breaks and whether a change helps on identical signals; they are not, and must never be quoted as, TapSound accuracy. The generator's class ranges were set by us, so separability depends on our own choices. What it does show: (1) taps less than about 18 dB above the noise are mostly missed by design (the 15 dB threshold on 5 ms frames), before and after. (2) Speech-like babble is the worst case. It still produces 32 to 38 counted false knocks a minute, because fast-rising syllables pass the knock gate. The app now warns about bursty noise, and the spot disagreement check turns mixed taps into Uncertain. (3) Whole-window cues (ring ratio, centroid, Schroeder decay) lose to reverb, so v3 measures in the first 20 ms. (4) The dominant frequency changes direction between tools (a knuckle's flesh thud is low), so a rule fitted with one tool should not be used with another. In the bench a 300 Hz detection high-pass and a 12 dB jump re-arm did not help, and both were dropped. `pull_and_fit.py --from-dir` ran end to end on 6 synthetic spots in the app's export layout. Its outputs (feature table, models, and the two asset files it installed) were deleted, and no model was kept.

## VisionInspect

### VisionInspect: scene labels on a real room (2026-12-18, iQOO Z10 I2407, Android 16, release build, Prakartii)

- Setup: camera scan in a lived-in room, the app's scene log read over adb (one line every 2 s, about 50 s).
- What the log showed: the segmenter named wall in every frame (20 to 80% of the frame), with floor, ceiling, window and door where they were in view; the COCO detector returned no box in that stretch. Earlier the user saw a plain wall listed as "Furniture" and a floor listed as "Wall"; no per-frame log existed then, so which model caused it is not known.
- Changes, not yet checked on the phone: Furniture split into Chair, Table, Bed, Sofa and Bag; detector boxes below 0.55 dropped; a large weak box on a mostly-wall mask overruled; non-structural segmenter classes listed only from 6% of the frame; the phone's tilt relabels wall and ceiling as floor when the camera points more than 55 degrees down (ceiling when up); the room being inspected drops unlikely items. Hit and miss counts per item are still to be logged.

### VisionInspect: crack patch classifier on held-out METU crops (2026-12-17, dev laptop CPU, Prakartii)
Setup: `ml/vision/train_crack_classifier.py --per-class 6000 --head-epochs 2 --fine-epochs 2 --batch 64`. 12,000 crops from the METU set, random split 9600 train / 1200 val / 1200 test, seed 1234. MobileNetV3-Small, 2 epochs head only, then 2 epochs with the top 40% of the backbone unfrozen. The run was cut off during evaluation; `--eval-only` reloaded the saved model and split and finished it.
Result: Keras model on the 1200 test crops: 1200 / 1200 correct (592 crack, 608 no crack). LiteRT fp16 on the first 400 test crops: 400 / 400 (XNNPACK, desktop). LiteRT int8 on the same 400: 391 / 400 (97.75%), and only with the plain built-in kernels because XNNPACK refused to prepare it.
Notes / failures: **This number does not describe real flats.** METU crops are clean bare concrete, and crops from one source photo can land in both train and test, so the split leaks. Tiles, grout lines, paint texture and shadows are not in the data. The app ships the fp16 file. Accuracy on our own phone photos and on-phone latency are still to be measured.

### VisionInspect: 3-class surface model (ok / crack / damp) on held-out sources (2026-12-17, dev laptop CPU, Prakartii)
Setup: `ml/vision/make_patches.py` built 79,513 patches at 224 px:
- METU (train / val only);
- SDNET2018, split by source photo;
- 558 Poly Haven CC0 textures and 53 CC0 room panoramas, split by asset;
- drawn cracks, damp stains and look-alikes (grout grids, cables, object edges, shadows, pencil lines).

Every patch went through the same exposure, white-balance, noise and JPEG pass. `train_surface_classifier.py`: MobileNetV3-Small, 1 epoch head only, 3 epochs with the top half unfrozen, then 5 more with the top 75% unfrozen (best by validation kept, epoch 3). Batch 64, class weights.

Result on the test split (7740 patches from photos, textures and rooms never seen in training):
- Accuracy 92.8%.
- Recall: ok 94.0%, crack 89.4%, damp 94.5%.
- Precision: ok 92.8%, crack 92.3%, damp 93.4%.
- Confusion matrix (rows true ok / crack / damp, columns predicted): [[3858, 157, 90], [225, 1952, 7], [74, 6, 1371]].

Real photos only (SDNET2018 test photos):
- Wall cracks 293 / 357 (82.1%), clean walls 212 / 240 (88.3%).
- Deck cracks 157 / 217 (72.4%), clean decks 386 / 422 (91.5%).
- Pavement cracks 172 / 196 (87.8%), clean pavements 215 / 237 (90.7%).

Clean room crops (Poly Haven, real photos): 1753 / 1820 (96.3%) called ok.

LiteRT fp16 agrees with Keras on 300 / 300 test patches (largest probability difference 0.0343).

Notes / failures:
- **Damp: the 94% above is for drawn stains, not real damp.** The first version of this model (damp trained on drawn stains only) was run on the 658 real mould and water-stain photos of the Roboflow "mold" set. It called only 137 (21%) of them damp from the whole image. It also called 88 of 630 mould-free home photos damp. Real mould photos are now in training (next entry).
- On the emulator's virtual room, a blown-out window was marked "possible damp on wall 93%". Two fixes: the app now ignores over-exposed tiles, and glare and bright-window patches were added to training as "ok".
- No photos of Indian flats yet. On-phone latency is still to be measured on the iQOO Z10.

### VisionInspect: surface model v2 with real mould photos (2026-12-17, dev laptop CPU, Prakartii)
Setup: patch set v2 has 85,577 patches: the v1 sources, glare and bright-window look-alikes, and the Roboflow "mold" export with its own split. Mould and water-ring photos count as damp and mould-free home photos as ok; real mould rows are oversampled 3x in training. Training resumed from the previous best checkpoint for 4 epochs with the top 75% of the backbone unfrozen; the best validation epoch (1) was kept.
Result on test (7,789 patches):
- Accuracy 92.1%.
- Recall: ok 92.5%, crack 89.9%, damp 94.1%.
- Real SDNET photos:
  - wall cracks 301 / 357 (84.3%), clean walls 192 / 240 (80.0%);
  - deck cracks 167 / 217 (77.0%), clean decks 362 / 422 (85.8%);
  - pavement cracks 166 / 196 (84.7%), clean pavements 210 / 237 (88.6%).
- Real mould set, valid and test images together, called damp from the whole image (fp16 LiteRT):
  - mould photos: 61 / 82 for v2, against 11 / 82 for the previous model;
  - mould-free home photos: 4 / 75 for v2, against 6 / 75.
Notes / failures:
- v2 calls fewer clean SDNET walls ok than the previous model (80.0% against 88.3%). It was still shipped because it is the first model that finds most real mould.
- The emulator's rendered window still scores damp 0.94 with both models. Not yet checked on a real phone.
- The mould test split has only 25 + 27 images, so these rates are rough.

### VisionInspect: scene models on CC0 room panoramas (2026-12-17, dev laptop CPU, Prakartii)
Setup: EfficientDet-Lite0 (COCO) and DeepLabV3+ ADE20K-32 (both Apache-2.0, Google) run with the TFLite Python interpreter on crops of Poly Haven room panoramas.
Result:
- Detector at score 0.35 or more:
  - bathroom: sink 0.59, toilet 0.37;
  - hotel room: chair 0.69, tv 0.61;
  - café: couch 0.46, potted plant 0.46;
  - modern bathroom: nothing found;
  - en-suite: a false "person 0.35".
- Segmenter: index 1 lies on walls, 4 on floors (bottom of the image), 6 on ceilings (top), 15 on a door and 24 on a sofa. These match the ADE20K order. The bathtub was labelled 8 ("bed").
- On the emulator (x86_64, with a training job using every core), the app ran the surface model at 554 ms per frame and the two scene models at 1321–1551 ms per pass. This is not phone data.

Notes / failures: the detector does not know doors, windows, taps, switchboards or fans; the segmenter covers doors and windows. Item checks shown in the app are fixed text per item, not model output.

### VisionInspect: capture on a phone (2026-12-17, Galaxy F34 5G SM-E346B, Android 16, Daksh)
Setup: same release build. Camera scan in the Living room with the phone lying on a desk (camera facing down, dark), Live mode, then Capture.
Result: the camera ran at 16 to 18 fps (analysis frames), every frame was skipped as blurred or dark so the surface model did not run, and the scene models took 560 ms per pass. Capture saved the photo as a finding with 0 marked areas. The device audit on the same phone timed the surface model at 6.84 ms median per 224x224 tile on the CPU.
Notes / failures: this checks the capture path on real hardware, not detection; a run pointed at real walls is still to do.

### VisionInspect: real walls on a phone (2026-12-17, Galaxy F34 5G SM-E346B, Android 16, Daksh)
Setup: release build from `main` after PR #19, Camera scan in Live mode, phone held 30 to 50 cm from plain white plastered walls in indoor light at night. Screenshots over adb every few seconds; one capture.
Result: the surface model ran at 143 to 192 ms per frame (all tiles), 5 to 8 fps; the segmenter named the view "Wall". On a plain wall with a soft shadow the whole frame was marked "Possible damp on wall" at 100%, and the capture saved it as a Damp-like patch finding (deleted in review before signing). On a second, evenly lit stretch of plain wall with pen marks, most of the frame was again marked possible damp at 90 to 95%; the pen lines were not marked as cracks. A desk, a shelf and a chair got no boxes. After the whole-view rule (DECISIONS.md), one small "possible damp 84%" box still appeared on plain wall in one sampled frame; the same plain wall could not be re-checked because it then read as blurred (a featureless wall has almost no texture for the sharpness check) and the model did not run. In that blurred view the segmenter's chips read Wall, Furniture and Mirror.
Notes / failures: a false-positive rate this high would mark most walls in a demo; the whole-view rule hides the worst of it but does not fix the model. The damp class needs phone photos of clean walls as negatives. No real crack or damp patch was available to test true positives.

### VisionInspect: surface model v3 with BD3 and Indian-home tiles, 4 classes (2026-12-18, Kaggle 2x T4 GPU, Prakartii)
Setup:
- Patch set built on Kaggle (notebook `gharparakh-v3-train-b`), so no source photo came to the laptop:
  - the v2 sources (METU, SDNET2018, Poly Haven textures and rooms, Roboflow mould, drawn cracks, stains and look-alikes);
  - BD3 (MIT, smartphone photos of IISc Bangalore buildings): plain -> ok, cracks -> crack, algae -> damp, peeling and spalling -> a new class "flaking"; split by blocks of 12 consecutive photos;
  - 8,405 wall, floor and ceiling tiles cut by our segmenter on the app's tile grid from DataCluster Labs Indian-home photos (CC0, up to 1,200 per set) and the Indian Residential Layouts set (CC BY 4.0), as ok, with 35% also given a drawn crack, stain or look-alike copy.
- Splits:
  - train {'crack': 25307, 'ok': 41674, 'damp': 15212, 'flaking': 3456};
  - val {'crack': 2711, 'ok': 4362, 'damp': 1531, 'flaking': 96};
  - test {'crack': 2421, 'ok': 4809, 'damp': 1576, 'flaking': 60}.
- Training: MobileNetV3-Small, backbone copied from v2, new 4-way head. One epoch head only, then 8 epochs with the whole backbone unfrozen, batch 128, class weights, real BD3 and mould rows oversampled 2-3x. Best validation epoch kept.
- A second run (5 epochs, top 75% unfrozen) was compared and did slightly worse on held-out Indian-home tiles; its numbers are not shipped.

Result on the test split (8866 patches from photos, assets and blocks never seen in training):
- Accuracy 92.7%.
- Recall: ok 91.3%, crack 93.7%, damp 95.4%, flaking 90.0%.
- Precision: ok 95.6%, crack 89.9%, damp 90.0%, flaking 65.8%.
- LiteRT fp16 agrees with Keras on 300 / 300 test patches.

The same held-out rows at the app's own thresholds (crack 0.6, damp and flaking 0.7), `ml/vision/eval_app_thresholds.py`, v2 against v3.

Share of clean tiles that would draw a box (false alarms):

| Clean tiles | n | v2 | v3 |
| --- | --- | --- | --- |
| Indian Residential rooms | 320 | 10.9% | 2.2% |
| DataCluster kitchens | 60 | 15.0% | 1.7% |
| DataCluster doors | 76 | 10.5% | 4.0% |
| DataCluster sofas | 34 | 17.6% | 0% |
| DataCluster tables | 36 | 22.2% | 16.7% |
| DataCluster windows | 44 | 25.0% | 11.4% |
| BD3 plain walls | 48 | 4.2% | 0% |

Share of real defects found:

| Real defects | n | v2 | v3 |
| --- | --- | --- | --- |
| BD3 major cracks | 72 | 66.7% | 97.2% |
| BD3 minor cracks | 72 | 56.9% | 97.2% |
| BD3 algae (damp) | 36 | 36.1% | 91.7% |
| BD3 peeling (flaking) | 24 | not available | 87.5% |
| BD3 spalling (flaking) | 36 | not available | 88.9% |
| Real mould photos (damp) | 25 | 68.0% | 68.0% |

Real crack recall on SDNET also rose:
- walls 82.1 -> 86.8%;
- decks 66.8 -> 78.8%;
- pavements 81.1 -> 86.7%.

False alarms on clean SDNET walls rose from 11.7% to 15.0%, and on mould-free home photos from 7.4% to 14.8% (27 photos).

Notes / failures:
- The flaking class has few test photos (60); its precision is low (66%) because some ok and crack patches are called flaking.
- The BD3 test blocks are small (36 to 72 photos per class), so each figure moves by several points with a handful of photos.
- Indian-home tiles come from lived-in rooms and may hold a few unlabelled defects.
- None of this is our own phone footage of a new flat; the on-phone check on real walls is still to do.

### VisionInspect: damp evidence rule on synthetic walls (2026-12-20, JVM on the dev laptop, Daksh)
Setup: `DampEvidenceTest` on 80x60 synthetic grey walls (luma 200 with ±6 noise): a plain wall, a darker patch at 150, a soft shadow at 190, a box covering 99 % of the frame, and a mixed list of detections.
Result: 5 of 5 pass. Plain wall and the 95 % shadow are dropped, the 75 % patch is kept, a box with no wall around it is dropped, and crack detections are never touched by the rule.
Notes / failures: synthetic images only; this checks the rule does what it says, not how many real damp patches it keeps. The 0.90 ratio is UNVERIFIED on phone photos.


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

### TrustReport: a report with photos and recordings, signed and checked on a phone (2026-12-17, Galaxy F34 5G SM-E346B, Android 16, Daksh)
Setup: release build. Inspection "F34 phone check" with 4 findings after review (a voice crack, a voice plumbing fault, a camera capture, a hollow tap) and 3 evidence files (photo, overlay, tap recording). Signed with a real fingerprint, then Verify on this phone, then the tamper test.
Result: key generated in the TEE in 285 ms with a 5-certificate chain; signing 16 ms after the fingerprint; report.json 4,035 bytes; bundle 4.0 MB; PDF copy made in 527 ms, 264 kB. Verifier: Valid, all checks pass, evidence 3/3 unchanged, key in secure hardware (TEE), signing phone samsung SM-E346B. Tamper test ('F' to 'G' in the flat label): Invalid, hash and signature checks fail, evidence still 3/3.
Notes / failures: the PDF could not be pulled to the laptop (app-private storage in a release build), so its layout was not re-checked on the phone. The second phone as the verifier is still to do.

### TrustReport: commissioning sections in report.json (2026-12-20, JVM on the dev laptop, Daksh)
Setup: `ReportCommissioningTest` builds report.json from a snapshot with a 2x2 tile map (one reference tile, one hollow-like tile with a WAV, one untested, one uncertain), one PromiseCheck item and one FixtureCheck item with a nameplate photo, signs it with a software EC P-256 key, writes and reads the bundle, and verifies it.
Result: 4 of 4 tests pass. A report with no checks has no `tileMaps`, `promiseChecks` or `fixtureChecks` key. The Verifier counts 3 media files and passes; with the tap WAV removed, or the nameplate photo's bytes changed, the media check fails. The existing report golden tests still pass.
Notes / failures: JVM only. Signing with the Keystore key on a phone, and the PDF's new tile grid and tables, are not checked yet.


## Build

### Build: release APK shrunk with R8 (2026-12-17, dev laptop + Android emulator Medium_Phone_API_37.0, Daksh)
Setup: `main` at a8adf52 plus R8 minification, resource shrinking and ABI filters (release: arm64-v8a; debug: arm64-v8a and x86_64). Sizes from `ls` on the built APKs. Then a release build for x86_64 installed on the emulator and taken through: new inspection, VisionInspect (live, capture), TapSound (listening), review, sign with an emulator fingerprint, Verifier on the same phone.
Result: release APK 13.4 MB for arm64 (15.8 MB for x86_64). Debug APK 99.5 MB (arm64 + x86_64, not shrunk); for comparison, the debug APK of `livescan/core` (all open branches merged, three ABIs) was 149.6 MB. On the shrunk build every step worked: the crack model loaded and ran on CPU, the tap screen listened, signing produced a .gpr and the Verifier passed all checks (key level SOFTWARE on the emulator, as expected). No crash in logcat.
Notes / failures: emulator only; to repeat on the Galaxy F34 and the iQOO Z10. Open branches (VoiceGuide's LiteRT-LM in particular) were not part of this check and need a release-build run after they merge. Also found and fixed: the sign screen did not notice a fingerprint added in Settings while the app was open.

### Build: release APK size after every module merged (2026-12-17, dev laptop, Daksh)
Setup: `main` at 5815a44 (VoiceGuide with LiteRT-LM, VisionInspect scene models, Live Scan and the floor plan merged). `./gradlew assembleRelease`, size from `ls -l`.
Result: release APK 37,936,067 bytes (37.9 MB) for arm64, up from 13.4 MB in the entry above. The growth is the LiteRT-LM native library and the bundled scene models (wall/floor segmenter, object detector). The Qwen3 model pack (343 MB) is not in the APK.
Notes / failures: the release build with the LLM was run on the emulator (x86_64) in the VoiceGuide entry; the arm64 APK still has to be installed and run on both phones.

### Build: a blank screen after a double Back (2026-12-17, Galaxy F34 5G SM-E346B, Daksh)
Setup: release build. On New inspection, keys typed with no text field focused (`adb shell input text`) pressed the focused Back button twice during the exit animation.
Result: the app showed an empty screen: the second pop removed the start screen. Reproduced 3 times. After the fix (Back pops only when there is a screen behind it) the same keys land on the home screen, 3 of 3 runs. A fast double tap on Back takes the same path.
Notes / failures: found by driving the phone over adb, not by a user.

### Build: R8 release build with every module merged (2026-12-17, Android emulator sdk_gphone64_x86_64, API 36, Prakartii)
Setup: `livescan/core` at 423733e. Read `build/outputs/mapping/release/usage.txt` and `mapping.txt` against the class and method names in the strings of `liblitert_jni.so`, `liblitertlm_jni.so` and `libLiteRt.so`. Then a release build for x86_64 (`-Pgharparakh.abis=x86_64`) installed on the emulator and taken through: Home, About, Device audit (full run), Verifier, room hub, TapSound, VisionInspect, GeoMeasure level and crack width, VoiceGuide (keyword parser, then the Qwen3 pack pushed by adb with the LLM parser), room QR scan, Live Scan, review, sign screen.
Result: before the fix, R8 had removed `SamplerConfig.getTopK/getTopP/getTemperature/getSeed` and `LiteRtLmJniException`, which `liblitertlm_jni.so` looks up by name, and the `LiteRtException(int, String)` constructor that `liblitert_jni.so` throws with. The LiteRT-LM rule was found and added on `main` at the same time; this check adds the LiteRT rule (`com.google.ai.edge.litert.**`) to `app/proguard-rules.pro`. After the fix, the LLM parser turned "kitchen wall has a crack" into a Crack finding for the Kitchen wall in the release build, the audit's crack model ran through CompiledModel on CPU, and no screen crashed.
Notes / failures: LLM times on this emulator (load 242 s, parse 797 s) come from a 3 GB emulator that was swapping, not from a phone. The arm64 release APK, run on the emulator through ARM translation, crashed natively in `LiteRtCreateCompiledModel` during the audit; the x86_64 build of the same code did not, so this is put down to the translation layer. To confirm on the iQOO Z10 with the arm64 APK. Signing itself was not run: enrolling an emulator fingerprint through Settings stalled. To repeat on a phone: sign, then Verifier.

### Build: release APK size with ARCore added, flag off (2026-12-19, dev laptop, Daksh)
Setup: `./gradlew assembleRelease` (arm64-v8a, R8, room3d flag off) on `main` at dd0b1ce and on `final/room3d` (#39) with main merged in. Sizes from `ls -l`; native libraries from `unzip -l`.
Result: 39,323,031 bytes on main, 40,011,445 bytes with #39: **688,414 bytes (0.66 MB) larger** even though the 3D capture is switched off. Of that, ARCore's native libraries are 168,872 bytes (`libarcore_sdk_c.so` 68,072, `libarcore_sdk_jni.so` 100,800); the rest is ARCore's Java classes and #39's own code and strings, which R8 keeps because the flag is read at run time. The Round 2 APK is therefore not byte-for-byte unchanged; no ARCore code runs while the flag is off. Not measured: installed size on a phone.

### Database upgrade from version 2 to 3, simulated (2026-12-20, Python sqlite3 on the dev laptop, Daksh)
Setup: created every table and index of schema 2 from `app/schemas/.../2.json` in an in-memory SQLite database, ran the 18 SQL statements of `MIGRATION_2_3` as written in `GharParakhDatabase.kt`, and compared each table's `PRAGMA table_info` (name, type, not null, primary key), `foreign_key_list` and `index_list`/`index_info` with a fresh database built from `3.json`.
Result: 10 tables, 0 differences. No column in schema 3 declares a SQL default, so the `DEFAULT` clauses the migration adds to `tap_samples` are not compared by Room.
Notes / failures: a simulation of Room's schema check, not Room itself. The real upgrade on a phone with version 2 data is still to be run (install the 2.0 build over the `main` build on the F34 and open an old inspection).

### Database upgrade from version 2 to 3, on a phone (2026-12-20, Samsung Galaxy F34, Daksh)
Setup: the 2.0 release APK (`feature/gharparakh-2.0-intelligent-inspection` at 89e676a) installed with `adb install -r` over the `main` build of 2026-12-19, which held one draft inspection ("bx209", 2 rooms) in database version 2. App opened from the launcher; home screen checked by screenshot; `logcat -b crash` read.
Result: the app opened with no crash. "bx209" is still listed under Recent inspections (Dec 19, 2026, 2 rooms, 0 findings, In progress), and the new in-progress card shows it with 0/2 rooms complete, 0 findings and 0 checks pending. A second `install -r` of a rebuilt APK kept the data again.
Notes / failures: the card's "PromiseCheck" and "FixtureCheck" shortcut labels were cut off at this phone's font size; renamed "Promises" and "Fixtures" (Hindi "वादे", "फिटिंग") with less button padding, then fit. Only one old inspection was on the phone, with no findings, so findings and media surviving the upgrade were not checked here. The iQOO Z10 upgrade was not run.

### PromiseCheck with the sample specification, on a phone (2026-12-20, Samsung Galaxy F34, Daksh)
Setup: release build of `feature/gharparakh-2.0-intelligent-inspection`, inspection "bx209". Opened PromiseCheck from the home card, tapped Sample spec, scrolled the list and read it by screenshot and `uiautomator dump`. Rule-based extractor (the Qwen3 switch off).
Result: 23 promises across Living room, Kitchen, Bedroom 1, Bathroom 1 and Balcony, every one "Manual verification" with "Awaiting on-site check", which is right with no photos taken. No crash. Found and fixed: (1) the Kitchen sentence "4 nos. … electrical points (Havells / Legrand) and ceramic wall dado tiles up to 2 ft" was read as one clause, so the electrical points were listed as "Ceramic … 2 ft dado height" and the dado tiles as Havells / Legrand. The extractor now splits at "and" / "with" when each side names a different item; after the fix the phone lists "4x Electrical points [Havells / Legrand]" and "Ceramic Wall dado tiles — 2 ft dado height", and reloading the sample replaced the two misread rows instead of adding to them. (2) The sample showed "OCR confidence 100%" and text from a digital PDF was given a fixed 98%; no OCR runs in either case, so those numbers were invented. Both now say "text read directly, no OCR". (3) At this phone's font size the title, the Manual count pill, two button labels and the Qwen3 switch were cut off or broke mid-word; all fit after the change.
Notes / failures: not run here: Upload PDF, Scan Page, Page photos (Tesseract on a real page), the Qwen3 path, and the photo check of a promise.

### FixtureCheck walk-through, on a phone (2026-12-20, Samsung Galaxy F34, Daksh)
Setup: release build of `feature/gharparakh-2.0-intelligent-inspection`, inspection "bx209" with the sample specification already read in PromiseCheck. Opened FixtureCheck from the home card; looked at every category in Living room and Bedroom 1 by screenshot and `uiautomator dump`; opened the Living room switchboard check. Nothing was saved.
Result: no crash. The electrical tab shows the safety rule (never open panels or touch exposed wiring) and the doors tab the lock-honesty note. Living room has 4 checks, Bedroom 1 has 5; Living room has no plumbing check, as expected. Links to promises: switchboard "6x Electrical points [Havells / Legrand]", fan "2x Ceiling fan", Bedroom 1 window "Window [Fenesta] UPVC", fan "1x Ceiling fan". Found and fixed: (1) an untested check opened with "Working" already chosen and "4/4 working points", so ticking "I physically tested" was enough to save an untested switchboard as fully working. It now opens with no status and 0 working points; Save needs a status and the tick (checked on the phone: tick alone left Save disabled, choosing Working enabled it and set 4/4). (2) The main entrance door was linked to "Internal door [Godrej]", the first promise containing "door". A main door now matches the main entrance door promise and a room door an internal door; the saved Living room check changed to "Main entrance door Teak wood" when the room was reopened. (3) Links were made only when a room's checks were first created, so promises read later never appeared; untested checks now refresh their link each time the room opens.
Notes / failures: not run here: Scan Switchboard, label OCR on an appliance, door or plumbing audio, plumbing video, saving a result and the finding it creates. The default total of 4 points is a template guess, not read from the promise.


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

### SpatialPin: floor plan and pins (2026-12-17, Android emulator Medium_Phone_API_37.0, Daksh)
Setup: JVM `PlanLayoutTest` (layouts for 1 to 12 rooms, pins). Instrumented `ReportPdfTest` with two findings carrying plan points, in English and Hindi. In the app: open Floor plan from the room hub of an inspection with six rooms and four findings, place one finding's pin from its screen, tap in another room, tap the placed pin; then the same in Hindi.
Result: 5/5 JVM and 3/3 instrumented tests pass. The rooms tile the plan with no gap or overlap for every count from 1 to 12. The PDF's first page shows the plan with pins numbered as the findings below it, filled where placed and hollow otherwise. In the app the placed pin moved where tapped; a tap in another room was ignored; tapping the pin opened its finding (from GeoMeasure, as expected); the Hindi screen read correctly.
Notes / failures: first try drew unplaced pins over the room's bottom edge and a placed pin under a hollow one; both fixed. Not yet tried on a phone.

### SpatialPin: QR decode robustness on synthetic frames (2026-12-18, JVM on the laptop, Prakartii)
Setup: `QrDecodeBenchmark` (run with `QR_BENCH=1 QR_BENCH_N=60 QR_BENCH_EC=1 ./gradlew testDebugUnitTest --tests '*QrDecodeBenchmark*'`; table in `app/build/reports/qr-bench.md`). `TagScene` draws a room tag exactly as `RoomTagSheetPdf` prints it (150 pt QR, error correction M, room name and payload below) and views it through a pinhole camera with a 70° field of view into a 640x480 Y plane with row padding. Every frame also gets some hand-held nuisance: ±15° tilt, ±10° pitch, any in-plane rotation, up to 50 px off centre, Gaussian blur σ 0.5 to 0.9 px, read noise σ 2 to 3, a lighting gradient and vignetting, a wall and a door frame behind. Each sweep then pushes one nuisance further. 60 frames per level, seeded, so every variant sees the same frames. Frames go through `QrCodes.decode`, the function the camera analyzer calls. "Wrong room" means another valid room tag was returned.
Result (share of frames decoded to the right payload; before = the old single HybridBinarizer pass, after = the new default):

| Sweep | Level | Before | After |
|---|---|---|---|
| Perspective tilt | 0° / 30° / 45° / 55° / 60° | 90 / 73 / 8 / 0 / 0% | 100 / 93 / 53 / 15 / 6% |
| In-plane rotation | 0° / 22° / 45° / 90° | 96 / 90 / 70 / 95% | 100 / 100 / 100 / 100% |
| QR width in frame | 160 / 110 / 80 / 60 / 48 / 40 px | 96 / 91 / 33 / 0 / 0 / 0% | 100 / 100 / 61 / 8 / 6 / 0% |
| Gaussian blur | σ 0.5 / 1.0 / 1.5 / 2.0 px | 98 / 71 / 20 / 3% | 100 / 90 / 45 / 6% |
| Motion blur | 0 / 3 / 6 / 9 px | 83 / 48 / 5 / 0% | 98 / 76 / 23 / 3% |
| Sensor noise | σ 2 / 16 / 24 | 90 / 76 / 58% | 100 / 91 / 85% |
| Low light (auto exposure makes up at most 4x) | ×1 / 0.25 / 0.12 / 0.06 / 0.03 | 91 / 91 / 51 / 0 / 0% | 100 / 95 / 88 / 33 / 0% |
| Low contrast | ×1 / 0.5 / 0.3 / 0.2 / 0.12 | 86 / 83 / 83 / 33 / 0% | 100 / 98 / 96 / 41 / 0% |
| Glare blob on the paper | peak 0 / 0.5 / 1 / 2× white | 86 / 90 / 30 / 0% | 96 / 95 / 33 / 0% |
| JPEG round trip | raw / q90 / q50 / q30 | 88 / 86 / 91 / 95% | 98 / 93 / 100 / 100% |
| Finger over the code | 0 / 5 / 10 / 14% of its area | 90 / 48 / 31 / 6% | 98 / 55 / 38 / 8% |
| Paper curl | 0 / 8 / 16 mm | 88 / 80 / 63% | 98 / 98 / 81% |
| Other things in frame | text / one foreign QR / two foreign QR and text / another room's tag | 86 / 28 / 20 / 28% | 96 / 98 / 100 / 100% |
| Several at once, drawn at random | moderate / hard | 16 / 3% | 33 / 3% |
| **All 70 levels** | | **51%** | **64%** |
| Wrong-room reads, all 4200 frames | | **45** (39 from another room's tag in view, 6 in the mixes) | **0** |
| Another QR code returned instead of the tag | | 93 | 0 |

Each option alone, all levels: TRY_HARDER 51% (no change), GlobalHistogram fallback 56%, plus inverted retry 56% (no change), plus 45° pass on the whole frame 61%, on the middle 75% 62%, plus centre crop 58%, plus half-size retry 56%, plus every code in view 58% (wrong-room reads 45 → 16), plus the aim zone 58% (wrong-room reads 0). The 45° pass exists because ZXing missed 8 of 288 perfectly sharp frames at rotations near 45°, 135°, 225° and 315°. With the pass, it missed none.
Decode time per frame on the laptop JVM, a proxy only: before, mean 3.3 ms on frames with a tag and 3.6 ms on frames without one. After, 7.2 ms and 13.0 ms (p95 14.3 and 15.0 ms). Empty frames cost most, because every pass runs. Timing varies between runs: in the first full run the old decoder averaged 6.9 ms on frames with a tag. Take the ratios as rough.
Error correction at the printed 150 pt size, new decoder, sweeps for size, blur, glare, occlusion and the mixes: M 42%, Q 40%, H 35%. Q and H have more and smaller modules, so they lose on small, blurred codes. They win only when a finger covers 14% of the code: M 11%, Q 38%, H 41%.
Notes / failures: **synthetic frames, not phone camera frames. No phone check yet.** The renderer is a model: no lens distortion, no autofocus hunting, no rolling shutter, no colour, and the noise and exposure model is invented. The numbers rank decoder settings against each other. They are not decode rates to quote. The frame is 640x480, but the analyzer asks for 1280x720, so a tag at the same distance covers about twice the pixels on the phone. The mixes are harsher than a careful scan by design. Still to do on the iQOO Z10 and the Galaxy F34: decode time with the new default (the F34 took about 28 ms per 1280x720 frame with the old one), a printed sheet at several distances and angles, under the torch, and with another tag at the edge of the view. Also check that the 0.3 aim zone matches the corner marks on screen. Quiet zone and module size on the sheet were not changed or measured beyond the EC comparison. The quiet zone above the code is 22 pt. That is 3.7 modules for the shortest payloads, which fit a version 2 code (25 modules), and 4.25 or more from version 3 up. The standard asks for 4, so a slightly larger top margin is worth trying once phone numbers exist.

### SpatialPin: review fixes to the QR scan screen (2026-12-18, JVM on the laptop, Daksh)
Setup: `roomtag/` after the decoder work above. Two agreeing reads may now be up to 2 s apart (was 1 s), so slow decodes in dim light still switch rooms. Other QR codes no longer break a tag's run of reads; they only show "not a room tag". A room tag seen outside the aim zone now shows "move it into the middle" instead of nothing (`QrCodes.decodeAimed`). `./gradlew testDebugUnitTest`.
Result: new JVM tests pass: two reads 1.8 s apart fire; a tag drawn at the corner of a 640x480 frame is reported off centre and not read, and the same tag in the middle is read. The safety tests and the benchmark code are unchanged and pass.
Notes / failures: no phone check yet. Decode time per frame on the phones, with the 4-pass decoder, is still to log from `qr-decode`. The 0.3 aim zone is unchanged.

## GeoMeasure

### GeoMeasure: level sensor on the phone (2026-12-17, iQOO Z10 I2407, Prakartii)
Setup: Measure → Level, phone lying on a desk on its camera bump.
Result: rotation vector delivered at 50 Hz as requested (`SENSOR_DELAY_GAME`); the device audit measured 99.7 Hz at FASTEST, accelerometer and gyroscope at 398.9 Hz. Floor mode settled at 3.0° (pitch -2.25°, roll 3.0°), consistent with the camera bump.
Notes / failures: wall mode with the phone flat showed "122029 mm per metre"; readings past 10° now say "rest the phone flat on the surface" and disable Add point and Save. Right after switching mode the reading showed a 44.8° transient for under a second. Not yet compared against a spirit level.


### GeoMeasure: maths unit tests on synthetic data (2026-12-17, JVM, Prakartii)
Setup: `GeoTest` checks level angles from gravity vectors, mm-per-metre conversion, the 4-point homography (maps corners exactly, inverse round-trips), the Euclidean distance transform, thinning, and crack width on a synthetic photo of a card and a drawn crack of known width.
Result: all 12 tests pass.
Notes / failures: synthetic only. Tilt accuracy against a spirit level and crack width against a feeler gauge on a real wall are not measured yet; until then the app shows width ranges and calls tilt a screening check.

### GeoMeasure and TapSound: sensing correctness fixes (2026-12-17, JVM, Prakartii)
Setup: new JVM tests on synthetic signals and vectors, each written to fail on the old code before the fix: `OnsetDetectorTest.aBeatingRingFromOneKnockTriggersOnce`, `TapFeaturesTest.featuresDoNotDependOnTheSampleRate`, `TapPipelineTest.aClippedTapIsUncertainAndLeftOutOfTheSpot`, `GeoTest.floorSlopeCombinesBothAxes`, `GeoTest.rateMeterIgnoresTheTimeTheSensorWasStopped`, `GeoTest.cardScaleRejectsOutlinesThatAreNotACard`, and `ForegroundOnlyTest`. The parity fixture was regenerated for `tapfeat-v2`.
Result: before the fixes, a two-mode ring (1000 and 1002 Hz, tau 120 ms) gave 2 onsets 275 ms apart. The same tap at 44.1 and 48 kHz gave MFCCs up to 2 units apart (zero-crossing rate 0.062 against 0.068 per sample). A clipped tap measured a decay of 62 ms against 36 ms unclipped, and a centroid of 3125 Hz against 1500 Hz. A 3° + 3° floor tilt read 3.0° against 4.24°. A concave outline and a near-collinear outline were both accepted. After the fixes: 1 onset; MFCCs within 0.25 (Python port: within 0.08 over three synthetic taps); clipped taps Uncertain and kept out of the spot; slope 4.24°; bad outlines rejected. Full `testDebugUnitTest` passes.
Notes / failures: synthetic only, and **no accuracy claim**. The 50 ms re-arm, the 0.99 clip level and the outline limits are not yet checked against real taps or photos. The floor reading logged above (pitch -2.25°, roll 3.0°, shown as 3.0°) would show about 3.7° with the combined slope; that figure is computed from the logged angles, not re-measured. The lifecycle change (mic and sensors stop on pause) is tested on the JVM through `ForegroundOnly` only. It has not yet been checked on a phone, for example with `dumpsys media.audio_policy` after pressing Home.

### GeoMeasure: crack-width benchmark on synthetic photos, before and after (2026-12-18, JVM on the dev laptop, Prakartii)
Setup: `CrackWidthBenchmarkTest` with `GEO_BENCH_N=600` (seed 20261218). Each scene is a 1280 × 960 photo through a pinhole camera (focal 1000 px):
- plaster value-noise texture, a lighting gradient and vignetting;
- a bank card (rounded corners, chip, stripe) or the 50 mm printed marker, alternately, tilted 0 to 45° about a random axis and rotated at random, at a distance giving 150 to 600 px across its long side;
- a crack polyline 40 mm long in the same plane, 45 to 80 mm from the reference, true width log-uniform 0.2 to 5 mm, 12 to 50% as bright as the wall;
- 4 × 4 supersampling near the crack and reference, Gaussian blur sigma 0.6 to 1.6 px, noise 1.5 to 5 grey levels, JPEG quality 70 to 92.

The app's pipeline runs on the decoded luma: `MarkerDetector` for the marker (the user's taps if it fails), the user's corner taps for the card, and two taps on the crack's edges. Each simulated tap is off by 3 to 8 photo pixels in a random direction. "Covered" means the true width lay inside the range the app shows. "Before" is commit 69e223c (mask and distance transform, maximum saved); "after" is this branch. Both use the same 600 scenes, with taps drawn independently from the same distribution.

Result, the width the app saves:

| | Before (`mask-edt-v1`) | After (`crack-profile-v1`) |
| --- | --- | --- |
| Failed (no width) | 0% (auto failed 2.3%, tapped used) | 0% |
| Median absolute error | 0.227 mm | 0.020 mm |
| Median relative error | 40.4% | 1.6% |
| 90th percentile relative error | 89.9% | 79.8% |
| True width inside the range | 65.8% | 95.5% (92.2% without the 5% non-planar allowance) |
| Median range width / true width | 0.63 | 0.29 |
| Reference corner error (median, 90th pct) | 4.11 px, 6.25 px | 0.08 px, 0.20 px |

By true width, median relative error and coverage, before → after:
- 0.2 to 0.5 mm: 68.0%, 78.5% → 49.8%, 88.3%;
- 0.5 to 1 mm: 16.0%, 99.2% → 5.9%, 93.6%;
- 1 to 2 mm: 11.2%, 90.2% → 0.8%, 100%;
- 2 to 5 mm: 72.8%, 12.8% → 0.3%, 100%. Before, wide cracks were underestimated by about 73%, because the adaptive threshold's window was narrower than the crack.

By how many photo pixels the crack spans (after): under 1 px, 130.9% median error, 72.7% covered (44 scenes); 1 to 2 px, 46.7%, 92.0%; 2 to 4 px, 8.1%, 95.6%; over 4 px, 0.4%, 99.7%. Of the 21 scenes flagged as thinner than one photo pixel, the true width was under the range's upper end (the figure the app tells the user to use) in 90.5%.

By tilt (after, coverage): 0 to 15°, 93.0%; 15 to 30°, 95.3%; 30 to 45°, 97.7%. By reference size: 150 to 300 px, 93.2%; 300 to 450 px, 96.9%; 450 to 650 px, 99.0%. The marker was detected in 297 of 300 scenes.

The tapped width (the fallback) covered the truth in 38.5% of scenes before, with a 2 px tap error assumed. It now uses a 6 px tap error at the crack's own scale, and covers it in 87.5%. Its median error is 72%, which is why the automatic width is preferred.

Range calibration (`calibrateRange`, `GEO_CALIBRATE=1 GEO_BENCH_N=500`): we grid-searched the constants on 500 scenes from a different seed (777), then checked them on the 500 benchmark scenes. Without the non-planar allowance, the chosen setting (FWHM ±0.2 photo px, blur ±10%, no extra relative term) covered 94.2% of the fitting scenes and 92.2% of the held-out ones. Held-out coverage by crack size: under 1 px, 75.0%; 1 to 2 px, 90.4%; 2 to 4 px, 91.2%; over 4 px, 95.5%.

What helped:
- snapping corners to fitted edge lines: corner error went from 4.1 px to 0.08 px;
- the top-hat and cross-section FWHM in place of a fixed-window threshold: this fixed the wide cracks;
- correcting for blur measured on the card's edges;
- the median over sections.

Notes / failures:
- **Synthetic only; the phone check is still to do.** Our renderer has clean straight card edges, a uniform crack and Gaussian blur. Real cards have printed borders and glare, real cracks vary in width and depth and are not exactly in the card's plane, and phone photos have lens distortion and sharpening. None of this is modelled, so the real error will be larger.
- The taps are simulated in photo pixels as if the photo filled the screen. On the phone, the app scales the snap search and the tap error by the photo-to-screen ratio; this is UNVERIFIED.
- Cracks under about 2 photo pixels are not resolved: the width there is mostly an upper bound, and the app says so.
- To reach this check on a phone: a printed line set of known widths (0.2, 0.5, 1, 2 and 4 mm, checked with a ruler) on a wall, photographed with the card at several angles and distances.

### GeoMeasure: level readings of a stationary phone under simulated sensor noise (2026-12-18, JVM, Prakartii)
Setup: `LevelNoiseTest`. A stationary phone, either flat with a true slope of 0° or on a wall leaning 0.5°. White Gaussian noise on each axis of 0.02 m/s² (an assumed figure for a phone accelerometer) or 0.05 m/s² (pessimistic); neither is measured on our phones. Sampled at 50 Hz (the rotation-vector rate measured on the iQOO Z10 at `SENSOR_DELAY_GAME`) or 200 Hz. 20 runs of 30 s, scored after 2 s. "lp" is the low-pass value the screen used before (tau 0.12 s for rotation vector and gravity, 0.25 s for the raw accelerometer). "steady" is the mean of the last still second (`SteadyGravity`), which the numbers, wall points and saves now use.
Result:
- At 50 Hz, sigma 0.02, tau 0.12, floor: lp worst error 0.153°, outside ±0.1° for 1.4% of the time, mean bias +0.042°. Steady: worst 0.078°, never outside, bias +0.021°.
- The same on a wall: lp worst 0.141°, outside 0.3% of the time. Steady: worst 0.065°.
- At sigma 0.05 and 50 Hz, steady's worst error is 0.196° (floor) and 0.163° (wall), outside ±0.1° for 5.8% and 1.4% of readings. At 200 Hz it stays under 0.11°.
- The floor slope's bias comes from the slope being a magnitude, which cannot go below 0, so noise only adds to it. Averaging halves it but does not remove it.
- mm per metre is tan(angle) × 1000. It was checked again and is correct: 1 in 100 gives 10 mm per metre.

Notes / failures: simulated noise only. The still limit (0.08 m/s² standard deviation per axis), the 1 s window and the noise figures are UNVERIFIED. Next: log a still phone's raw sensor for a minute on both phones to get the real noise, then compare against a spirit level. Sensor offset and the camera bump are not reduced by averaging; a reading taken twice with the phone turned 180° would cancel them, and is not built.

### GeoMeasure: flip-test calibration maths (2026-12-20, JVM on the dev laptop, Daksh)
Setup: `ReversalCalibrationTest` simulates a flat phone on a surface tilted 1.2° and 0.7° with a sensor bias of 0.42° and -0.31°, read once and again after a 180° turn about vertical; checks the slope formula against `Level.floorSlopeDeg` on four gravity vectors up to about 10°; and the repeated-readings statistics.
Result: the bias is recovered to within 0.001° and the corrected tilt to within 0.01°. The per-axis slope equals `floorSlopeDeg` to 1e-9 (a first version using tangents was off by 0.05° at 9° and was replaced). 4 of 4 tests pass.
Notes / failures: synthetic, so it checks the maths only. Not yet compared with a spirit level or a known-angle board on a phone; no accuracy figure exists for the level.


## VoiceGuide

### VoiceGuide: JVM tests of the parsers and the summary check (2026-12-17, laptop, Daksh)
Setup: `./gradlew testDebugUnitTest --tests 'com.gharparakh.voice.*'` on `voice/llm` with the review fixes. A scripted fake stands in for the LLM; no model runs in these tests.
Result: 60 tests pass (keyword parser 27, intent validator 10, LLM parser 13, summary 10). They cover English, Hindi and Hinglish commands, negation, room names and numbers, "kamra" meaning the current room, "kitchen se bedroom 2" picking the bedroom, "split AC" not being a crack, the LLM's JSON checks, a retry when its type contradicts the words said, a fallback to the keyword parser when the native library is missing, and invented numbers (digits and number words) in the summary.
Notes / failures: parser accuracy on real speech is not measured here. Speech recognition and Qwen3-0.6B timing on the phones are still to log. Recognition now uses only Android's on-device recogniser, so which phones offer it, and for which languages, also needs checking on each phone.

### VoiceGuide: release build with the LLM on the emulator (2026-12-17, Android emulator Medium_Phone_API_37.0, x86_64, Daksh)
Setup: `./gradlew assembleRelease -Pgharparakh.abis=x86_64` (R8) installed on the emulator; the Qwen3-0.6B pack downloaded from the litert-community repo (SHA-256 matched `docs/licenses.md`) and pushed to `files/models/`. Typed "big crack on the kitchen wall" with the LLM switched on, and "is kamre mein seelan hai" with the keyword parser.
Result: the first release build aborted natively on the first LLM call: R8 had renamed LiteRT-LM getters that its JNI code calls by name (`NoSuchMethodError SamplerConfig.getTopK()`). A keep rule for `com.google.ai.edge.litertlm.**` fixed it. After that: pack hash check 4.2 s, model load 15.3 s, one generation 49.2 s, 64.6 s end to end; the result was a crack in the Kitchen on the wall with the note as said. The keyword parser answered in 14 ms and put the "kamra" sentence in the current room. Release APK for x86_64 grew from 15.8 MB to 33.3 MB with the LiteRT-LM native library.
Notes / failures: emulator timings on the laptop CPU under emulation, not phone numbers; to measure on the iQOO Z10 and the Galaxy F34. The emulator's on-device recogniser returned a generic error for held-to-talk with no audio input.

### VoiceGuide: keyword parser coverage of common flat defects (2026-12-17, laptop, Prakartii)
Setup: `./gradlew testDebugUnitTest --tests 'com.gharparakh.voice.*'` on `voice/coverage`. `DefectCoverageTest` runs the keyword parser on 110 utterances **that we wrote ourselves** (not recorded from users, not from speech recognition): English, Hinglish and Devanagari Hindi (23 in Devanagari), covering plumbing, electrical, doors and windows, tiles, walls, ceilings, railings, the kitchen platform and sink, balcony slope, negation, and room changes. Each utterance is checked for the intent, the finding type, the room and the surface, all four exactly. This is a JVM test; no phone, microphone or model is involved.
Result: before the glossary changes 61 / 110 passed; after them 110 / 110 pass. All 75 VoiceGuide JVM tests pass (coverage 2, keyword parser 31, intent validator 15, LLM parser 17, summary 10).
Notes / failures: 110 / 110 means the glossary covers the sentences we thought of, not that it understands inspectors. The set was written alongside the fixes, so it is not a held-out test. Accuracy on real speech, through the on-device recogniser and with other people's wording, is still to measure on the phones. The main baseline failures were plumbing and electrical faults and pooling water read as a room change, ceiling stains read as finish defects, broken handles read as finish defects, "switch to the kitchen" read as a switch fault, and self-negating phrases ("no earthing", "no slope") read as negations.

### VoiceGuide: the LLM in the release build on a phone (2026-12-17, Galaxy F34 5G SM-E346B, Exynos 1280, Android 16, Daksh)
Setup: release arm64 APK from `main` after PRs #16 to #18, installed with `adb install -r`; the Qwen3-0.6B pack pushed with `adb push` (343,490,560 bytes, 7.2 s over USB). VoiceGuide, typed commands, LLM switch on, current room Living room. Times from the app's `GharParakh` log lines.
Result: the screen showed the on-device recogniser as available. The pack check passed and the model loaded in 3,767 ms on the CPU. "big crack on the kitchen wall near the window": generation 25,800 ms, 29,597 ms from Understand to the result, parsed as Crack in the Kitchen on the wall with the full sentence as the note; saved. "bathroom ka nal tapak raha hai" with the model already loaded: generation 22,527 ms, 22,543 ms in all, parsed as Other in Bathroom 1, note "nal tapak raha hai"; saved.
Notes / failures: two runs, not an average. The second sentence is one of the prompt's own examples, so it shows the path works, not that the model understands Hinglish. 22 to 30 s per command is too slow to use while walking a flat; the keyword parser (14 ms on the emulator) stays the default answer and the LLM is the slower second opinion. The iQOO Z10 (Snapdragon 7s Gen 3) is still to measure.

### VoiceGuide: keyword parser on 46 held-out sentences (2026-12-18, laptop, Daksh)
Setup: `app/src/androidTest/assets/voice/heldout.tsv`, 46 sentences (22 English, 13 Hinglish, 11 Devanagari Hindi) **that we wrote ourselves** as a buyer might say them to an on-device recogniser: lower case, no punctuation, mixed spellings. They were labelled and committed (c890bc6) before any parser ran on them, and none of them is in the tuned tests or the LLM prompt (`VoiceHeldOutTest.theSetIsHeldOut` checks this). Rooms: Living room, Kitchen, Bedroom 1 and 2, Bathroom 1, Balcony; current room Living room. Scored on the intent, the finding type and the room the finding lands in; the surface only where labelled. `./gradlew testDebugUnitTest --tests 'com.gharparakh.voice.VoiceHeldOutTest'`. JVM only; no phone, microphone or model.
Result: 35 / 46 (76%): English 15 / 22, Hinglish 10 / 13, Hindi 10 / 11. The 11 misses:
- **A defect the glossary does not know, said with a room, became a room change** (4): "water is collecting near the bathroom drain", "the fan in bedroom one makes a grinding noise", "bedroom 1 ki khidki band nahi ho rahi", "kitchen ke sink ke neeche se paani aa raha hai". The app would move to that room and record nothing.
- **Commands phrased differently** (3): "that's it we're done with the inspection", "read me everything we found", "निरीक्षण यहीं खत्म करते हैं" were not understood.
- **A command word inside a defect** (1): "is tile ko thokne par khokhli awaaz aa rahi hai" started tap mode ("thok*") instead of recording a hollow tile.
- **Wrong type** (1): "skirting tile has come loose in bedroom two" became other, not hollow_tile ("loose" alone is other; only "loose tile" or "tile loose" is hollow).
- **Wrong room** (1): "the floor in the hall is not level near the balcony door" went to the Balcony: a room's own name ("Balcony") is matched before glossary words ("hall"), so the room said second won.
- **Not understood** (1): "the geyser isn't heating".
Notes / failures: written by us, so this measures coverage of our own wording, not accuracy on recorded speech or other people's words. The pass count is a regression floor (`KEYWORD_BASELINE = 35`); the glossary must not be tuned on these sentences, or they stop being held out. The LLM parser on the same file runs on a phone with `VoiceHeldOutLlmTest` (see its comment for the command); not yet run.
### VoiceGuide: keyword parser on a blind set written before the tuning (2026-12-18, laptop, Prakartii)
Setup: two sets of typed utterances **that we wrote ourselves**, not recorded from users and not passed through a speech recogniser. Both imitate a buyer walking a new flat: English, Hinglish in Latin script and Devanagari Hindi, with filler ("umm", "haan", "dekho"), speech-engine slips we expect ("seal in" for seelan, "dump" for damp, "too" for two, numbers as words), commands (room changes, photo, tap mode, summary, finish, undo), negations, rooms the flat does not have, and sentences with two or three defects. Context: the app's six default rooms, current room Living room. A row passes only if the intent, finding type(s), room and surface all match (`VoiceEvalSet`; for a sentence with several defects, the set of types heard must match and the surface is not scored).
- `app/src/test/resources/voice/blind_v1.tsv`, 217 rows (91 English, 78 Hinglish, 48 Devanagari), frozen and committed (d78abd4) before any parser change. `BlindEvalTest` prints totals only, so its failing rows were not seen while tuning. It was measured twice: the baseline, and once at the end.
- `app/src/test/resources/voice/dev_v1.tsv`, 214 rows written separately with different wording. All tuning was done against its failures (`DevEvalTest` prints them).
`./gradlew testDebugUnitTest`, JVM only.
Result:
| Set | Before | After |
| --- | --- | --- |
| blind_v1, exact | 175 / 217 (80.6%) | 208 / 217 (95.9%) |
| blind_v1, intent only | 179 / 217 | 210 / 217 |
| dev_v1, exact (tuned on) | 145 / 208 | 214 / 214 (6 rows added during tuning) |

Blind after, by language: English 85 / 91, Hinglish 77 / 78, Devanagari 46 / 48. By intent: add_finding 133 / 142; none (negated, undo, unknown or ambiguous room) 30 / 30; set_room 18 / 18; every command 27 / 27. All 223 JVM tests pass.
Notes / failures: 95.9% is an upper bound, not an accuracy figure for real use. The same two people wrote the blind set, the dev set and the fixes, so the blind set is held out from tuning but not independent of us: our phrasing habits are in both. Real speech through the on-device recogniser, and other people's wording, are still to measure on the phones. The 9 blind failures after the change, listed once after the final measurement and not fixed: water "collecting in the corner of the balcony" read as a room change; "edges ... don't match, one is higher", "the door rubs against the floor", "the finish on the door is bad" (five words between finish and bad, above the 3-word gap), "darwaza theek se band nahi ho raha", "फर्श समतल नहीं है" and "टाइल्स के बीच ग्राउट नहीं है" not understood; "the toilet is leaking from the bottom" read as damp (toilet is a room word, not a fixture, in the glossary); "broken tile near the shower" read as Other. That last row's label (crack) contradicts the team's existing rule that a broken tile is a finish defect (`KeywordParserTest`), so it would fail either way; the rule was kept and the frozen file was not edited. The LLM path was changed (see DECISIONS.md) but its accuracy was not measured: it can only be measured on a phone.
Second check, on a set none of the tuning saw: Daksh's 46 held-out sentences (entry above, merged into `main` while this work was under way and not opened before the final blind measurement) go from 35 / 46 to 38 / 46 with these changes (English 16 / 22, Hinglish 11 / 13, Hindi 11 / 11). Written by Daksh rather than by the person who tuned the parser, so it is the more independent of the two numbers. `KEYWORD_BASELINE` in `VoiceHeldOutTest` is raised to 38, as its comment allows for a change not tuned on those sentences.

### VoiceGuide: review fixes to the forgiving keyword parser (2026-12-18, laptop, Daksh)
Setup: `voice/` after the review of the blind-set work. Changes: a negation more than one word back counts only through "any" or a seeing word, and "no" followed by "it", "this" or "there" is an interjection; "too" at the end of a finding means "also"; pooja, mandir, study and servant name a room only with a word for room; chatkani, dabba and dummy are kept out of near-spelling matches; a Finish phrase does not fire when it is denied or follows a room; a room counts as left only when "done" follows it directly; a fitting is a fault only with a negation next to it and no "fine" or "theek". 27 new test sentences in `KeywordParserTest`, written for these fixes and in none of the eval sets (checked by script). `./gradlew testDebugUnitTest`, JVM only.
Result: Daksh's held-out set 38 / 46, unchanged. dev_v1 214 / 214, after one label change: d068 "seepage in bedroom too" was labelled Bedroom 2 and is now labelled an ambiguous room, because a sentence ending in "too" now means "also". blind_v1 208 → 207 / 217, one English add_finding row lost. The blind failures were not opened; the only blind row seen during this work is b068 "crack in bedroom too" (it came up in a search for "bedroom too"), labelled Bedroom 2, which this change deliberately reads as "also", so it is very likely the lost row.
Notes / failures: the eval sets were not tuned on. "too" is a judgement call: a recogniser may write "two" as "too", which is why "bedroom too mein" and a bare "bedroom too" still mean Bedroom 2. Still on the keyword parser only; the LLM has not been measured on any of these sets.

## Live Scan

### Live Scan: first run (2026-12-17, Android emulator sdk_gphone64_x86_64, Prakartii)
Setup: Live Scan on the emulator's virtual room scene; camera, microphone and rotation vector together.
Result: runs without crashing; status shows fps, model and scene times, app heap 22 to 24 MB, battery 25 °C, thermal none, headroom 0.90; a CSV row per second goes to `files/telemetry/`. Emulator speed (1 fps, model 2 to 3.5 s) says nothing about a phone.
Notes / failures: detection boxes spilled over the controls below the preview (now clipped). The surface model marked the virtual scene's hazy window and wood floor as possible damp, the known false positive on rendered scenes. Not yet run on the iQOO; the 10-minute soak and the thermal back-off under real heat are not measured.

### Live Scan: review fixes on the emulator (2026-12-17, Android emulator Medium_Phone_API_37.0, x86_64, Daksh)
Setup: debug build of `livescan/core` merged with `main`, on the emulator's virtual scene. A capture at full rate. Home, wait 8 s, back. Battery temperature set with `adb shell dumpsys battery set temp` to 48.0 °C, then 45.5, then 41.5, then reset, with a capture while paused.
Result: the capture at full rate saved a photo with 2 marked areas from a freshly analysed frame, and the screen said so. No CSV rows were written in the 8 s away, and rows resumed on return. At 48.0 °C vision paused within a second: the banner showed, the boxes went, and the CSV rows logged no fps or model time with `PAUSED`. A capture while paused saved the photo with 0 marked areas, not the old boxes. At 45.5 °C it went to `HALF`, not `FULL` (hysteresis), and at 41.5 °C back to `FULL`. Emulator rate 1 to 3 fps, surface model 590 to 950 ms per frame, scene models about 1.0 to 1.3 s.
Notes / failures: the first try still logged the last frame's numbers while paused, because a frame already being analysed finished after the pause; frames are now dropped while paused. Battery temperature was simulated; real heat on the iQOO and the 10-minute soak are still to run.

### Live Scan: 77 s on a phone (2026-12-17, Galaxy F34 5G SM-E346B, Android 16, Daksh)
Setup: release build, Live Scan from a signed inspection (nothing saved), phone held at a wall, on charge at 100%. Telemetry CSV pulled from `files/telemetry/`.
Result: 74 rows over 77.6 s. Analysis fps median 5 (4 to 18); surface model median 170.6 ms per frame (159.8 to 205.1); scene models median 298 ms (230 to 640); app heap median 25 MB (max 38.5); free memory 844 to 1,089 MB; battery 32.2 °C throughout, thermal status NONE, headroom 0.65 to 0.75, rate FULL the whole time.
Notes / failures: too short and too cool to exercise the back-off; the 10-minute soak is still to run, ideally off the charger.

## Device audit

### Device audit: in-app audit (2026-12-17, iQOO Z10 I2407, Android 16, Prakartii)
Setup: Home → Device audit → Run audit; files pulled from `files/audit/`.
Result: SoC QTI SM7635, 7401 MiB RAM, 8 cores. Back camera LEVEL_3, max 4096x3072, flash. Accelerometer and gyroscope 398.9 Hz, rotation vector 99.7 Hz (measured over 5 s). UNPROCESSED audio supported. No amplitude control and no haptic primitives or predefined effects. No NFC. `BIOMETRIC_STRONG` = SUCCESS, no StrongBox; probe key in the TEE, generation 59 ms, ECDSA sign median 12.7 ms. Surface model 4.96 ms median per 224x224 tile on CPU (20 runs after 3 warm-up). Thermal none, headroom 0.77, battery 34.6 °C. Whole audit 17.9 s.
Notes / failures: the noise floor read -inf: every source returned exact zeros because WhatsApp held the microphone at the time; the audit now reports the silence and tries the next source. GPU and NPU not attempted.

### Device audit: in-app audit (2026-12-17, Galaxy F34 5G SM-E346B, Android 16, Daksh)
Setup: release arm64 build; Home → Device audit → Run audit, phone on a desk; files pulled from `files/audit/` (raw output in `docs/device-audit.md`).
Result: SoC Samsung s5e8825 (Exynos 1280), 5388 MiB RAM, 8 cores. Back camera LIMITED, max 4080x3060, flash. Accelerometer and gyroscope 498.9 / 499.0 Hz, rotation vector 124.9 Hz. UNPROCESSED audio not supported; VOICE_RECOGNITION gave 83 ms of start-up zeros, then a noise floor of -36.1 dBFS (the room was not quiet). No amplitude control, no haptic primitives or effects. NFC present and on. `BIOMETRIC_STRONG` = SUCCESS, no StrongBox; probe key in the TEE, generation 44.9 ms, sign median 7.2 ms. Surface model 6.84 ms median per tile on the CPU. Thermal none, headroom 0.603, battery 30.2 °C. Whole audit 21.0 s.
Notes / failures: the release build named the tap classifier "f34", an R8-renamed class name; the audit now writes the model's own name and version. A noise floor taken in a quiet room is still to do. GPU and NPU not attempted.


### Tile scan and device audit in airplane mode (2026-12-20, Samsung Galaxy F34 SM-E346B, release build, Daksh)
Setup: airplane mode on, release arm64 build on the F34, laptop speaker playing short synthetic clicks (2.8 kHz, 4 ms decay) at the phone for the tile scan. The clicks test the pipeline, not tiles, so no accuracy figure comes from them.
Result: the device audit ran offline in 20,966 ms: 2 built-in microphones (bottom and back) plus a peripheral one, noise floor -41.5 dBFS, `BIOMETRIC_STRONG` = SUCCESS, key in the TEE (no StrongBox), sign median 9.2 ms, crack model 6.72 ms median on the CPU, thermal none, headroom 0.730. Tile scan: microphone VOICE_RECOGNITION at 48 kHz, floor -52 to -56 dBFS, live spectrogram, a tile result about 221 to 231 ms after the last tap.
Notes / failures: with nobody knocking, sharp sounds in the room (about one a second) passed the knock gate and the screen recorded them as taps, painting tiles as "80% acoustic anomaly". Auto-advance and Retest kept listening, so the next tile filled with room sounds too, and an uncertain tile showed "100%". Fixed: knocks count only for 15 s after the buyer taps a tile, listening stops when a tile has its 3 taps or is retested, a tile without a reference tile can only be uncertain under the uncalibrated rule, and an uncertain tile shows "?" with confidence 0. After the fix, sounds with no tile chosen were ignored with a hint. The knock gate itself still needs tuning on real recordings.


### Demo dataset walkthrough for the video, airplane mode (2026-12-20, Samsung Galaxy F34 SM-E346B, release build, Daksh)
Setup: release arm64 build at the branch head with the built-in demo inspection (sample data), airplane mode on, screen recorded with scrcpy. Sounds came from the demo kit's synthetic WAV clips played from a laptop speaker near the phone. These are pipeline checks on synthetic sounds, not accuracy figures.
Result:
- Tile scan, live: a played synthetic hollow knock was measured on the phone at a 466 Hz pitch and a 182 ms ring (the clip's own analysis gives about 469 Hz and 205 ms to fall 20 dB). With the uncalibrated rule the tile came out Uncertain, as it should. A played synthetic solid knock read as 144 Hz and 76 ms, so the laptop speaker does not reproduce that click; it also came out Uncertain.
- DoorCheck and WaterFlow recorded 4.0 s clips of the played door and water sounds (door peak -29 dB, water average -38 dB).
- VoiceGuide: the phone's on-device speech recogniser returned an error in airplane mode, so speech was not tested. The typed sentence "Bedroom mein window ke paas crack hai" made the keyword parser ask which bedroom (46 ms) instead of guessing. "Bedroom 1 mein window ke paas crack hai" with the on-device language model (qwen3-0.6b-int4, CPU) gave Crack, Bedroom 1, note "window ke paas" in 42,852 ms, model load included.
- PromiseCheck: the kit's 3-page sample PDF, picked from Downloads, was read by offline OCR in 4,525 ms (OCR confidence 94%) and gave 30 promises.
- GeoMeasure: phone flat on a desk read 0.4° (7 mm per metre) before any flip-test calibration.
- Device audit offline: 21.0 s, key in the TEE, sign median 6.3 ms, crack model 6.87 ms median on the CPU, noise floor -54.6 dBFS.
- Signing with a fingerprint, Verify (Valid) and the one-character tamper test (Invalid, flatLabel F to G) all worked on the phone.
Notes / failures: (1) Opening a finished tile to read it re-armed listening, and a room sound then replaced that tile's three saved taps with a new uncertain one; fixed so only a tile with fewer than 3 taps listens. (2) The "Report signed" screen showed the right first half of the report hash and random hex for the second half: the hash reveal stopped when the seal animation ended first. The Verifier showed the true hash. Fixed; after the fix both screens showed the same hash.

### TapSound live gate on real knocks, iQOO Z10 (2026-12-19, Prakartii)

Setup: release build with the beige theme, Tap screen in a bedroom at night, knuckle and coin knocks on a painted wall, phone held. Read from the `tap event` log lines.

- Quiet before knocking: no verdict was shown (start-up hold and gate held).
- 14 real knocks peaked at -40.4 to -45.3 dBFS over a -69.3 to -74.9 dBFS floor, rising in 0 to 4 ms. The -40 dBFS loudness gate rejected **all 14** as "not a knock", and the screen wrongly blamed a slow rise.
- One sound at -24.2 dBFS rose in 16 ms and was rejected by the knock-shape gate (likely the phone being handled).
- Change: loudness gate lowered to -50 dBFS (the 20 dB over-floor rule and the shape gate stay), and a too-soft sound now gets its own "knock a little harder" message. Re-test on the phone is pending.
