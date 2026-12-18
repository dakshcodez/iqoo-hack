# TapSound training (`ml/tap/`)

Turns tap recordings into the on-device classifier files the app loads. Everything here runs
on a laptop, Kaggle or Colab with `pip install -r requirements.txt`.

## Quick start: record on the phone, fit with one command

**On the phone** (the app's collection mode):

1. Open **Tap test**. Long-press the small model line ("Model: tap-rule …") at the bottom.
   The **Record training taps** panel opens.
2. Pick **solid** or **hollow**, type the **Spot ID** (`s01`, `s02`, `s03` for solid spots,
   `h01`, `h02`, `h03` for hollow ones), and set surface (`floor-tile`, `wall-tile`, …), tool
   (`coin`) and phone position (`handheld`). Use the same tool and hold for every spot.
3. Tap **Start recording taps**. Knock about 20 times at that one spot, roughly one second apart.
   Keep the phone still and the room quiet: every sound the detector catches is saved under this
   label. The panel counts the saved taps. Clipped taps are not saved. Taps the app marks "did not
   sound like a knock" are saved, and the fit drops them with the same check.
4. Tap **Stop recording**, change the spot ID (and the label when you move to a hollow spot), then
   **Start** again. Repeat for all six spots. Only label a spot hollow if it is known to be hollow
   (see "Record taps" below). Write each spot's location down.

**On the laptop**, with the phone on USB and USB debugging allowed, from the repo root (Git Bash):

```bash
python ml/tap/pull_and_fit.py --serial <serial from `adb devices -l`>
```

This pulls `/sdcard/Android/data/com.gharparakh/files/tapdata/` into `ml/tap/build/fit-<time>/`
(git-ignored), builds the feature table, evaluates leave-one-spot-out, and prints the accuracy per
model plus a per-spot table. It then writes `app/src/main/assets/models/tap-rule.txt` (the
fitted rule, so the app drops the 20–80 % cap of the uncalibrated rule), and
`tap-logreg.txt` only if a logistic model (all features, or the 6 physics cues alone, whichever
did better) did at least as well as the fitted rule on held-out spots. Then rebuild and install the app (`./gradlew installDebug`) and copy
`build/fit-<time>/model/report.md` into `docs/validation.md` with the recording conditions.

- `--install none` shows the numbers without touching the assets.
- If `adb pull` fails, copy `Android/data/com.gharparakh/files/tapdata` off the phone any other way
  and run `python ml/tap/pull_and_fit.py --from-dir <that folder>`.
- Six spots is the minimum, not a real evaluation: with 3 spots per class, one odd spot moves
  accuracy by a third. Say so wherever the numbers are used.
- `synth_taps.py` writes synthetic recordings in the same layout, to test this pipeline only.
  Never report numbers from them or ship a model trained on them.

| File | What it does |
| --- | --- |
| `features.py` | Python port of `TapFeatures.kt` (tapfeat-v3). Must stay identical to the Kotlin code |
| `onset.py` | Python port of `OnsetDetector.kt`, `TapSegmenter.kt` and the knock gate (`TapKnockGate`) |
| `dataset.py` | Recordings → one CSV row per tap (metadata + features) |
| `train.py` | By-spot cross-validation of the rule and logistic models, writes model files and `report.md` |
| `parity_fixture.py` | Regenerates the fixture that `TapFeatureParityTest.kt` checks the Kotlin code against |
| `pull_and_fit.py` | adb pull of the phone's collected taps, then `dataset.py`, `train.py --split loso`, and install into assets |
| `synth_taps.py` | Synthetic recordings in the app's layout, only to test the pipeline |
| `synth_physics.py` | Physical sketch of a tap: damped modes, tool contact, room reverb, fan, traffic and speech-like noise, handling noise, mic roll-off, PCM16 clipping |
| `bench_synth.py` | Synthetic stress test: false onsets per minute in noise, missed knocks, gate errors, per-feature separability. Not accuracy |

## 1. Record taps

Until the app's collection screen is on the phone, use any recorder app that saves **WAV, 48 kHz**
(44.1 kHz also works), with any noise suppression or "voice" mode **off**.

- **One file per spot.** A spot is one place on one tile or wall. Name the file
  `<label>_<spot>_<surface>_<tool>.wav`, for example `hollow_s03_vitrified-floor_coin.wav`.
  Use `-` inside a field, never `_`. Add `_take2` and so on for extra files of the same spot.
- **label** is `solid` or `hollow`. Only label a spot hollow if we know it is (a tile that is
  loose, sounds clearly hollow to a person **and** is confirmed, or the test rig below).
- **spot** IDs must be unique across the whole dataset (`s01`, `s02`, ...). Write each spot's
  location in a notes file so it can be found again.
- In each file: 1 to 2 s of quiet first (the noise floor needs it), then about 20 taps, roughly
  1 s apart, with the same tool. Hold the phone the same way each time and note it.
- Aim for at least 200 taps per class across at least 8 spots per class, over more than one day
  and more than one room. Fewer spots make the by-spot evaluation meaningless.

**Test rig, if we cannot find enough real hollow tiles:** one tile bedded fully on mortar or
tile adhesive (solid), and an identical tile resting on spacers or with a void under part of it
(hollow). This is a controlled setup; say so wherever its numbers are used.

Keep raw recordings **outside git** (`data/` holds only small samples), for example in a shared
drive or a Kaggle dataset.

## 2. Build the feature table

```bash
python dataset.py path/to/recordings/ -o build/tap_features.csv
```

The app's own export (a folder with `manifest.csv` and one WAV per tap) can be passed too.

## 3. Train and evaluate

```bash
python train.py build/tap_features.csv --out build/tap_model
```

Outputs:

- `tap-logreg.txt`: logistic model for `LogisticTapClassifier.parse`. Ship it as
  `app/src/main/assets/models/tap-logreg.txt`.
- `tap-logreg-physics.txt`: the same on `features.PHYSICS_FEATURES` only (decay, dominant frequency,
  peak Q, attack low-frequency share, attack centroid, centroid shift). It needs far fewer spots
  than the full model; `pull_and_fit.py` ships it as `tap-logreg.txt` when it does at least as well.
- `tap-rule.txt`: calibrated thresholds for `RuleClassifier.Params.parse`
  (`assets/models/tap-rule.txt`).
- `report.md`: by-spot cross-validated metrics. Copy it into `docs/validation.md` with the
  recording conditions. Do not quote any other number.

The split is by spot. A model that only does well when taps from the same spot are in both
train and test has learned the spot, not hollowness.

## 4. Parity with the app

The model is trained on Python features and runs on Kotlin features, so both must agree.
After touching `features.py`, `onset.py`, `TapFeatures.kt`, `OnsetDetector.kt` or
`TapSegmenter.kt`:

```bash
python parity_fixture.py           # rewrites app/src/test/resources/tap/
./gradlew testDebugUnitTest        # TapFeatureParityTest must pass
```

If a definition changes, bump `VERSION` in both places: the app refuses a model trained on a
different feature version.

## 5. Synthetic stress test

```bash
python bench_synth.py --out build/bench.md            # about 10 minutes; --quick for a smaller run
python bench_synth.py --parts 12 --onset old_onset.py  # compare another onset detector on the same signals
```

It runs the onset detector, the clip and knock gates and the features on `synth_physics.py`
signals: false onsets per minute in fan, traffic and speech-like noise, missed knocks by tap-to-noise
ratio, gate errors, per-feature AUC and by-spot cross-validation across tools and sample rates.
Use it to see whether a change to `onset.py` or `features.py` breaks something or helps on the same
signals. Its numbers are about a physical sketch, not tiles: label them synthetic, never call them
accuracy, and never ship a model fitted on them.
