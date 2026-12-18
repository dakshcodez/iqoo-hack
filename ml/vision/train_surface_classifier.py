"""Train the surface patch classifier (ok / crack / damp, and from v3 flaking) and export it to LiteRT.

Input: the patch set from make_patches.py (manifest.csv with path, split, label, source, group).
Model: MobileNetV3-Small (keras.applications, ImageNet weights) + GAP + dropout + softmax over
--classes. Input is a 224x224 RGB float tensor in 0..255 (the model rescales internally), output
is one probability per class in --classes order, e.g. [p_ok, p_crack, p_damp, p_flaking].

--init-from copies the backbone of an earlier model (a 3-class one is fine) and trains a new head,
so a 4-class model starts from what the 3-class one already learnt.

The script writes, next to the .tflite files, a model card with:
- the test confusion matrix and per-class precision and recall,
- the same numbers split by source (real SDNET photos vs synthetic drawings vs scene crops),
- an fp16 TFLite check against Keras on test patches.

Read the per-source table before quoting any number. Damp is synthetic only, so damp scores
measure how well the model finds our drawn stains, not real damp.

    python -I train_surface_classifier.py --patches D:/patches --out build/surface
"""
from __future__ import annotations

import argparse
import csv
import datetime as dt
import hashlib
import json
from collections import Counter, defaultdict
from pathlib import Path

import numpy as np
import tensorflow as tf

IMG = 224
SEED = 1234
CLASSES = ["ok", "crack", "damp"]  # replaced by --classes in main()


def read_manifest(root: Path) -> dict[str, list[dict]]:
    out = defaultdict(list)
    with open(root / "manifest.csv", newline="") as f:
        for r in csv.DictReader(f):
            r["path"] = str(root / r["path"])
            r["y"] = CLASSES.index(r["label"])
            out[r["split"]].append(r)
    return out


def load(path, y):
    img = tf.io.decode_jpeg(tf.io.read_file(path), channels=3)
    img = tf.image.resize(img, (IMG, IMG))
    return img, y


def augment(img, y):
    img = tf.image.random_flip_left_right(img)
    img = tf.image.random_flip_up_down(img)
    img = tf.image.rot90(img, tf.random.uniform([], 0, 4, tf.int32))
    # Small zoom: crop 80-100 % and resize back, so scale varies a little more.
    frac = tf.random.uniform([], 0.8, 1.0)
    side = tf.cast(frac * IMG, tf.int32)
    img = tf.image.random_crop(img, (side, side, 3))
    img = tf.image.resize(img, (IMG, IMG))
    img = tf.image.random_brightness(img, 20.0)
    img = tf.image.random_contrast(img, 0.85, 1.15)
    return tf.clip_by_value(img, 0, 255), y


def make_ds(rows, batch, train):
    ds = tf.data.Dataset.from_tensor_slices(([r["path"] for r in rows], [r["y"] for r in rows]))
    if train:
        ds = ds.shuffle(len(rows), seed=SEED, reshuffle_each_iteration=True)
    ds = ds.map(load, num_parallel_calls=tf.data.AUTOTUNE)
    if train:
        ds = ds.map(augment, num_parallel_calls=tf.data.AUTOTUNE)
    return ds.batch(batch).prefetch(tf.data.AUTOTUNE)


def build_model(weights="imagenet"):
    # weights=None when --init-from supplies the backbone: Kaggle runs without internet.
    base = tf.keras.applications.MobileNetV3Small(
        input_shape=(IMG, IMG, 3), include_top=False, weights=weights, include_preprocessing=True)
    inp = tf.keras.Input((IMG, IMG, 3), name="image")
    x = base(inp, training=False)
    x = tf.keras.layers.GlobalAveragePooling2D()(x)
    x = tf.keras.layers.Dropout(0.25)(x)
    out = tf.keras.layers.Dense(len(CLASSES), activation="softmax", name="probs")(x)
    return tf.keras.Model(inp, out), base


def predict(model, rows, batch) -> np.ndarray:
    probs = []
    for x, _ in make_ds(rows, batch, False):
        probs.append(model.predict_on_batch(x))
    return np.concatenate(probs)


def report(rows, probs) -> dict:
    y = np.array([r["y"] for r in rows])
    pred = probs.argmax(1)
    k = len(CLASSES)
    cm = np.zeros((k, k), int)
    for t, p in zip(y, pred):
        cm[t, p] += 1
    per = {}
    for i, c in enumerate(CLASSES):
        tp = cm[i, i]
        per[c] = dict(n=int(cm[i].sum()), precision=round(tp / max(cm[:, i].sum(), 1), 4),
                      recall=round(tp / max(cm[i].sum(), 1), 4))
    by_source = {}
    for src, lab in sorted({(r["source"], r["label"]) for r in rows}):
        idx = [i for i, r in enumerate(rows) if r["source"] == src and r["label"] == lab]
        cnt = Counter(CLASSES[p] for p in pred[idx])
        by_source[f"{src}:{lab}"] = dict(n=len(idx), true=lab,
                              accuracy=round(float((pred[idx] == y[idx]).mean()), 4),
                              predicted=dict(cnt))
    return dict(n=len(rows), accuracy=round(float((pred == y).mean()), 4),
                confusion_rows_true_cols_pred=cm.tolist(), classes=CLASSES, per_class=per, by_source=by_source)


def export(model, out: Path) -> Path:
    conv = tf.lite.TFLiteConverter.from_keras_model(model)
    conv.optimizations = [tf.lite.Optimize.DEFAULT]
    conv.target_spec.supported_types = [tf.float16]
    f = out / "surface_mnv3s_fp16.tflite"
    f.write_bytes(conv.convert())
    return f


def tflite_check(path: Path, rows, keras_probs, limit=300) -> dict:
    interp = tf.lite.Interpreter(model_path=str(path))
    interp.allocate_tensors()
    i_in = interp.get_input_details()[0]["index"]
    i_out = interp.get_output_details()[0]["index"]
    agree, maxdiff = 0, 0.0
    step = max(1, len(rows) // limit)
    sel = list(range(0, len(rows), step))[:limit]
    for i in sel:
        img, _ = load(rows[i]["path"], 0)
        interp.set_tensor(i_in, img.numpy()[None].astype(np.float32))
        interp.invoke()
        p = interp.get_tensor(i_out)[0]
        agree += int(p.argmax() == keras_probs[i].argmax())
        maxdiff = max(maxdiff, float(np.abs(p - keras_probs[i]).max()))
    return dict(n=len(sel), argmax_agreement=round(agree / len(sel), 4), max_abs_prob_diff=round(maxdiff, 4))


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--patches", type=Path, required=True)
    ap.add_argument("--out", type=Path, required=True)
    ap.add_argument("--batch", type=int, default=64)
    ap.add_argument("--head-epochs", type=int, default=1)
    ap.add_argument("--fine-epochs", type=int, default=3)
    ap.add_argument("--oversample", action="append", default=[],
                    help="SOURCE=N repeats training rows of that source N times (scarce real photos)")
    ap.add_argument("--train-limit", type=int, default=0, help="for timing runs")
    ap.add_argument("--resume-epochs", type=int, default=0,
                    help="reload surface_mnv3s.keras and fine-tune this many more epochs with more layers unfrozen")
    ap.add_argument("--eval-only", action="store_true", help="reload surface_mnv3s.keras from --out")
    ap.add_argument("--classes", default="ok,crack,damp")
    ap.add_argument("--init-from", type=Path, help="earlier .keras model whose backbone weights start this one")
    ap.add_argument("--fine-unfreeze", type=float, default=0.5, help="fraction of the backbone trained after the head")
    args = ap.parse_args()
    CLASSES[:] = args.classes.split(",")
    tf.keras.utils.set_random_seed(SEED)
    args.out.mkdir(parents=True, exist_ok=True)
    m = read_manifest(args.patches)
    train, val, test = m["train"], m["val"], m["test"]
    if args.train_limit:
        rng = np.random.default_rng(SEED)
        train = [train[i] for i in rng.permutation(len(train))[:args.train_limit]]
        val = val[:: max(1, len(val) // 1000)]
    for spec in args.oversample:
        src, n = spec.split("=")
        extra = [r for r in train if r["source"] == src] * (int(n) - 1)
        print(f"oversample {src}: +{len(extra)} rows", flush=True)
        train = train + extra
    counts = Counter(r["y"] for r in train)
    weights = {c: len(train) / (len(CLASSES) * counts[c]) for c in counts}
    print("train", dict(counts), "val", len(val), "test", len(test), "class weights", weights, flush=True)

    ckpt = args.out / "surface_mnv3s.keras"
    if args.eval_only:
        model = tf.keras.models.load_model(ckpt)
    elif args.resume_epochs:
        model = tf.keras.models.load_model(ckpt)
        base = next(l for l in model.layers if isinstance(l, tf.keras.Model))
        base.trainable = True
        for layer in base.layers[: int(len(base.layers) * 0.25)]:
            layer.trainable = False
        for layer in base.layers:
            if isinstance(layer, tf.keras.layers.BatchNormalization):
                layer.trainable = False
        tr, va = make_ds(train, args.batch, True), make_ds(val, args.batch, False)
        best = model.evaluate(va, verbose=0)[1]
        print("resume from val_accuracy", best, flush=True)
        lr = tf.keras.optimizers.schedules.CosineDecay(1e-4, args.resume_epochs * len(tr))
        model.compile(tf.keras.optimizers.Adam(lr), "sparse_categorical_crossentropy", metrics=["accuracy"])
        cb = tf.keras.callbacks.ModelCheckpoint(ckpt, monitor="val_accuracy", save_best_only=True,
                                                initial_value_threshold=best)
        model.fit(tr, validation_data=va, epochs=args.resume_epochs, class_weight=weights, verbose=2, callbacks=[cb])
        model = tf.keras.models.load_model(ckpt)
    else:
        tr, va = make_ds(train, args.batch, True), make_ds(val, args.batch, False)
        model, base = build_model(None if args.init_from else "imagenet")
        if args.init_from:
            if args.init_from.suffix == ".npz":   # plain arrays: loads across Keras versions
                z = np.load(args.init_from)
                base.set_weights([z[f"arr_{i}"] for i in range(len(z.files))])
            else:
                old = tf.keras.models.load_model(args.init_from)
                old_base = next(l for l in old.layers if isinstance(l, tf.keras.Model))
                base.set_weights(old_base.get_weights())
            print("backbone from", args.init_from, flush=True)
        base.trainable = False
        model.compile(tf.keras.optimizers.Adam(1e-3), "sparse_categorical_crossentropy", metrics=["accuracy"])
        model.fit(tr, validation_data=va, epochs=args.head_epochs, class_weight=weights, verbose=2)
        base.trainable = True
        for layer in base.layers[: int(len(base.layers) * (1 - args.fine_unfreeze))]:
            layer.trainable = False
        for layer in base.layers:
            if isinstance(layer, tf.keras.layers.BatchNormalization):
                layer.trainable = False
        steps = args.fine_epochs * len(tr)
        lr = tf.keras.optimizers.schedules.CosineDecay(3e-4, steps)
        model.compile(tf.keras.optimizers.Adam(lr), "sparse_categorical_crossentropy", metrics=["accuracy"])
        model.fit(tr, validation_data=va, epochs=args.fine_epochs, class_weight=weights, verbose=2,
                  callbacks=[tf.keras.callbacks.ModelCheckpoint(ckpt, monitor="val_accuracy", save_best_only=True)])
        model = tf.keras.models.load_model(ckpt)

    test_probs = predict(model, test, args.batch)
    val_probs = predict(model, val, args.batch)
    f = export(model, args.out)
    card = {
        "name": "surface-mnv3s",
        "version": dt.date.today().strftime("%Y%m%d"),
        "task": f"patch classification {'/'.join(CLASSES)}; input 224x224 RGB float 0..255; output [{', '.join('p_' + c for c in CLASSES)}]",
        "classes": CLASSES,
        "architecture": f"MobileNetV3-Small (keras.applications, ImageNet weights) + GAP + dropout + softmax({len(CLASSES)})",
        "init_from": str(args.init_from) if args.init_from else None,
        "data": ("see ml/vision/make_patches.py, add_real_sets.py and harvest_rooms.py: METU (CC BY 4.0), SDNET2018 (CC BY 4.0), "
                 "Poly Haven textures and indoor HDRIs (CC0), Roboflow mould (CC BY 4.0), synthetic cracks, damp and look-alikes; "
                 "from v3 also BD3 (MIT, phone photos of IISc Bangalore buildings) and wall/floor/ceiling tiles cut from "
                 "DataCluster Labs photos of Indian homes (CC0)"),
        "split_counts": {s: dict(Counter(r["label"] for r in m[s])) for s in ("train", "val", "test")},
        "train_used": len(train),
        "epochs": {"head": args.head_epochs, "fine": args.fine_epochs, "resumed": args.resume_epochs},
        "oversample": args.oversample,
        "test": report(test, test_probs),
        "val": report(val, val_probs),
        "tflite_fp16_vs_keras_on_test": tflite_check(f, test, test_probs),
        "file": {"file": f.name, "bytes": f.stat().st_size, "sha256": hashlib.sha256(f.read_bytes()).hexdigest()},
        "limits": [
            "Test holds whole SDNET source photos, Poly Haven textures and scenes never seen in training; METU is train/val only.",
            "Damp training data is drawn stains plus real mould and BD3 algae photos; real seepage stains are scarce. Read the by_source rows, not the overall accuracy.",
            "Synthetic cracks are drawn; real-crack performance is the sdnet* and bd3-* rows of by_source.",
            "Indian-home 'ok' tiles come from lived-in rooms and may hold a few unlabelled defects.",
            "None of this is our own labelled phone footage of a flat; on-phone accuracy is measured separately (docs/validation.md).",
        ],
        "trained_at": dt.datetime.now().isoformat(timespec="seconds"),
    }
    (args.out / "model_card.json").write_text(json.dumps(card, indent=2))
    print(json.dumps(card, indent=2))


if __name__ == "__main__":
    main()
