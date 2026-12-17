# TapSound training (`ml/tap/`)

Turns tap recordings into the on-device classifier files the app loads. Everything here runs
on a laptop, Kaggle or Colab with `pip install -r requirements.txt`.

| File | What it does |
| --- | --- |
| `features.py` | Python port of `TapFeatures.kt` (tapfeat-v2). Must stay identical to the Kotlin code |
| `onset.py` | Python port of `OnsetDetector.kt` and `TapSegmenter.kt` |
| `dataset.py` | Recordings → one CSV row per tap (metadata + features) |
| `train.py` | By-spot cross-validation of the rule and logistic models, writes model files and `report.md` |
| `parity_fixture.py` | Regenerates the fixture that `TapFeatureParityTest.kt` checks the Kotlin code against |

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
