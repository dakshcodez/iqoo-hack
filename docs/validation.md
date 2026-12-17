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

_No results yet._

## Live Scan

_No results yet._
