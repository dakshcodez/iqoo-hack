"""Train the crack patch classifier and export it to LiteRT (TensorFlow Lite).

Model: MobileNetV3-Small (ImageNet weights from keras.applications) with a 1-unit sigmoid head,
fine-tuned to say whether a 224x224 patch contains a crack. On the phone, VisionInspect runs it
over a grid of tiles from the camera frame, so a positive tile becomes a box on the overlay.

Data: "Concrete Crack Images for Classification" (Ozgenel, METU; Mendeley Data
10.17632/5y9wdsg2zt.2; CC BY 4.0): 20k Positive and 20k Negative 227x227 crops of concrete
walls on the METU campus. Download and extract it outside git, then point --data at the
folder that holds Positive/ and Negative/.

Honest limits, recorded in the model card this script writes:
- The crops come from 458 source photos and the file names do not say which, so a random
  split can put crops of the same photo in train and test. The held-out numbers here are
  therefore optimistic. The real test is our own phone photos (ml/vision/eval_photos.py).
- Negatives are bare concrete. Tile grout lines, skirting edges, cables and shadows are not in
  the data and are likely false positives on real flats.

    python train_crack_classifier.py --data C:/datasets/metu --out build/crack --per-class 6000
Runs on CPU (about an hour for the defaults) or on a Kaggle/Colab GPU.
"""
from __future__ import annotations

import argparse
import datetime as dt
import hashlib
import json
import random
from pathlib import Path

import numpy as np
import tensorflow as tf

IMG = 224
SEED = 1234


def list_images(root: Path, per_class: int) -> tuple[list[str], list[int]]:
    paths, labels = [], []
    for label, name in ((1, "Positive"), (0, "Negative")):
        files = sorted(str(p) for p in (root / name).glob("*.jpg"))
        if not files:
            raise SystemExit(f"no images in {root / name}")
        random.Random(SEED).shuffle(files)
        files = files[:per_class] if per_class > 0 else files
        paths += files
        labels += [label] * len(files)
    return paths, labels


def load(path, label):
    img = tf.io.decode_jpeg(tf.io.read_file(path), channels=3)
    img = tf.image.resize(img, (IMG, IMG))
    return img, tf.cast(label, tf.float32)


augment = tf.keras.Sequential([
    tf.keras.layers.RandomFlip("horizontal_and_vertical", seed=SEED),
    tf.keras.layers.RandomRotation(0.25, fill_mode="reflect", seed=SEED),
    tf.keras.layers.RandomZoom((-0.2, 0.3), fill_mode="reflect", seed=SEED),
    tf.keras.layers.RandomBrightness(0.25, value_range=(0, 255), seed=SEED),
    tf.keras.layers.RandomContrast(0.3, seed=SEED),
], name="augment")


def make_ds(paths, labels, batch, train):
    ds = tf.data.Dataset.from_tensor_slices((paths, labels))
    if train:
        ds = ds.shuffle(len(paths), seed=SEED, reshuffle_each_iteration=True)
    ds = ds.map(load, num_parallel_calls=tf.data.AUTOTUNE)
    ds = ds.batch(batch)
    if train:
        ds = ds.map(lambda x, y: (augment(x, training=True), y), num_parallel_calls=tf.data.AUTOTUNE)
    return ds.prefetch(tf.data.AUTOTUNE)


def build_model() -> tuple[tf.keras.Model, tf.keras.Model]:
    # Input is RGB in 0..255; MobileNetV3 in Keras includes its own rescaling layer.
    base = tf.keras.applications.MobileNetV3Small(
        input_shape=(IMG, IMG, 3), include_top=False, weights="imagenet", include_preprocessing=True)
    inp = tf.keras.Input((IMG, IMG, 3), name="image")
    x = base(inp, training=False)
    x = tf.keras.layers.GlobalAveragePooling2D()(x)
    x = tf.keras.layers.Dropout(0.2)(x)
    out = tf.keras.layers.Dense(1, activation="sigmoid", name="p_crack")(x)
    return tf.keras.Model(inp, out), base


def evaluate(model, ds) -> dict:
    y_true, y_prob = [], []
    for x, y in ds:
        y_prob.append(model.predict_on_batch(x)[:, 0])
        y_true.append(y.numpy())
    y_true = np.concatenate(y_true).astype(int)
    y_prob = np.concatenate(y_prob)
    pred = (y_prob >= 0.5).astype(int)
    tp = int(((pred == 1) & (y_true == 1)).sum()); fp = int(((pred == 1) & (y_true == 0)).sum())
    fn = int(((pred == 0) & (y_true == 1)).sum()); tn = int(((pred == 0) & (y_true == 0)).sum())
    return dict(n=len(y_true), accuracy=(tp + tn) / len(y_true), precision=tp / max(tp + fp, 1),
                recall=tp / max(tp + fn, 1), tp=tp, fp=fp, fn=fn, tn=tn)


def export_tflite(model, out: Path, rep_paths: list[str]) -> dict[str, Path]:
    files = {}
    conv = tf.lite.TFLiteConverter.from_keras_model(model)
    conv.optimizations = [tf.lite.Optimize.DEFAULT]
    conv.target_spec.supported_types = [tf.float16]
    files["fp16"] = out / "crack_mnv3s_fp16.tflite"
    files["fp16"].write_bytes(conv.convert())

    def rep():
        for p in rep_paths[:200]:
            img, _ = load(p, 0)
            yield [tf.expand_dims(img, 0)]

    conv = tf.lite.TFLiteConverter.from_keras_model(model)
    conv.optimizations = [tf.lite.Optimize.DEFAULT]
    conv.representative_dataset = rep
    files["int8"] = out / "crack_mnv3s_int8.tflite"  # float input/output, int8 weights and activations
    files["int8"].write_bytes(conv.convert())
    return files


def tflite_eval(path: Path, paths: list[str], labels: list[int], limit: int = 400) -> dict:
    note = "XNNPACK"
    try:
        interp = tf.lite.Interpreter(model_path=str(path))
        interp.allocate_tensors()
    except RuntimeError:
        # Seen with the int8 export: XNNPACK refuses one node. The app ships the fp16 file;
        # record that int8 needs the plain built-in kernels.
        interp = tf.lite.Interpreter(
            model_path=str(path),
            experimental_op_resolver_type=tf.lite.experimental.OpResolverType.BUILTIN_WITHOUT_DEFAULT_DELEGATES)
        interp.allocate_tensors()
        note = "built-in kernels only (XNNPACK failed to prepare)"
    i_in = interp.get_input_details()[0]["index"]
    i_out = interp.get_output_details()[0]["index"]
    correct = 0
    for p, y in list(zip(paths, labels))[:limit]:
        img, _ = load(p, y)
        interp.set_tensor(i_in, tf.expand_dims(img, 0).numpy().astype(np.float32))
        interp.invoke()
        correct += int((interp.get_tensor(i_out)[0, 0] >= 0.5) == y)
    return dict(n=min(limit, len(paths)), accuracy=correct / min(limit, len(paths)), runtime=note)


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--data", type=Path, required=True, help="folder with Positive/ and Negative/")
    ap.add_argument("--out", type=Path, required=True)
    ap.add_argument("--per-class", type=int, default=6000, help="images per class to use; 0 = all 20000")
    ap.add_argument("--batch", type=int, default=64)
    ap.add_argument("--head-epochs", type=int, default=2)
    ap.add_argument("--fine-epochs", type=int, default=2)
    ap.add_argument("--eval-only", action="store_true",
                    help="skip training; reload crack_mnv3s.keras and split.json from --out, re-export, "
                         "evaluate and write the model card (for a run cut off after saving)")
    args = ap.parse_args()
    tf.keras.utils.set_random_seed(SEED)
    args.out.mkdir(parents=True, exist_ok=True)
    if args.eval_only:
        finish_saved(args)
        return

    paths, labels = list_images(args.data, args.per_class)
    idx = list(range(len(paths)))
    random.Random(SEED).shuffle(idx)
    n_test = len(idx) // 10
    n_val = len(idx) // 10
    split = {"test": idx[:n_test], "val": idx[n_test:n_test + n_val], "train": idx[n_test + n_val:]}
    sel = {k: ([paths[i] for i in v], [labels[i] for i in v]) for k, v in split.items()}
    (args.out / "split.json").write_text(json.dumps({k: v[0] for k, v in sel.items()}))

    train = make_ds(*sel["train"], args.batch, True)
    val = make_ds(*sel["val"], args.batch, False)

    model, base = build_model()
    base.trainable = False
    model.compile(tf.keras.optimizers.Adam(1e-3), "binary_crossentropy", metrics=["accuracy"])
    model.fit(train, validation_data=val, epochs=args.head_epochs, verbose=2)

    base.trainable = True
    for layer in base.layers[: int(len(base.layers) * 0.6)]:
        layer.trainable = False
    for layer in base.layers:
        if isinstance(layer, tf.keras.layers.BatchNormalization):
            layer.trainable = False
    model.compile(tf.keras.optimizers.Adam(1e-4), "binary_crossentropy", metrics=["accuracy"])
    model.fit(train, validation_data=val, epochs=args.fine_epochs, verbose=2)

    model.save(args.out / "crack_mnv3s.keras")
    finish(args, model, sel)


def label_of(path: str) -> int:
    return 1 if Path(path).parent.name == "Positive" else 0


def finish_saved(args) -> None:
    saved = json.loads((args.out / "split.json").read_text())
    sel = {k: (v, [label_of(p) for p in v]) for k, v in saved.items()}
    model = tf.keras.models.load_model(args.out / "crack_mnv3s.keras")
    finish(args, model, sel)


def finish(args, model, sel) -> None:
    test = make_ds(*sel["test"], args.batch, False)
    keras_test = evaluate(model, test)
    files = export_tflite(model, args.out, sel["train"][0])
    lite = {k: tflite_eval(v, *sel["test"]) for k, v in files.items()}

    card = {
        "name": "crack-mnv3s",
        "version": dt.date.today().strftime("%Y%m%d"),
        "task": "patch classification: crack vs no crack, 224x224 RGB float 0..255 in, p_crack out",
        "architecture": "MobileNetV3-Small (keras.applications, ImageNet weights) + GAP + dropout + sigmoid",
        "data": "Concrete Crack Images for Classification, Ozgenel 2019, Mendeley Data 10.17632/5y9wdsg2zt.2, CC BY 4.0",
        "per_class": args.per_class,
        "split": {k: len(v[0]) for k, v in sel.items()},
        "test_keras": keras_test,
        "test_tflite_first_400": lite,
        "files": {k: {"file": v.name, "bytes": v.stat().st_size,
                      "sha256": hashlib.sha256(v.read_bytes()).hexdigest()} for k, v in files.items()},
        "limits": [
            "Random split of crops; crops of one source photo may sit in train and test, so test numbers are optimistic.",
            "Trained on bare concrete; tiles, grout lines, paint texture and shadows are out of distribution.",
            "Real performance must be measured on our own labelled phone photos (docs/validation.md).",
        ],
        "trained_at": dt.datetime.now().isoformat(timespec="seconds"),
    }
    (args.out / "model_card.json").write_text(json.dumps(card, indent=2))
    print(json.dumps(card, indent=2))


if __name__ == "__main__":
    main()
