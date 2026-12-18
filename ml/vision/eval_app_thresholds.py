"""Score LiteRT surface models on the held-out test patches the way the app uses them.

The model card's accuracy is argmax over classes. The app instead draws a box when a class
probability passes its own threshold (VisionAnalyzer: crack 0.6, damp 0.7; flaking uses the damp
threshold). So for each test source this prints:
- on 'ok' rows: the share of tiles that would draw any box (false alarms per tile);
- on defect rows: the share that would draw the right box (recall at the app threshold).

Several models can be compared on the same rows; a 3-class model simply has no flaking output.

--dump DIR also saves, per model, every scored row's probabilities for the plain tile and its left-right
and up-down flips (DIR/NAME_SPLIT.npz), so per-class thresholds and test-time flips can be chosen
later on the validation split without rerunning the model. --labels ok with --max-per-source 0
scores every 'ok' training row, which is how hard negatives are mined.

    python -I eval_app_thresholds.py --patches D:/p3 --model v2=old.tflite --model v3=new.tflite --out eval.json
"""
from __future__ import annotations

import argparse
import csv
import json
from collections import defaultdict
from pathlib import Path

import numpy as np
from PIL import Image

TH = {"crack": 0.6, "damp": 0.7, "flaking": 0.7}


def interp(path):
    try:
        from ai_edge_litert.interpreter import Interpreter
    except ImportError:
        import tensorflow as tf
        Interpreter = tf.lite.Interpreter
    it = Interpreter(model_path=str(path), num_threads=4)
    it.allocate_tensors()
    return it


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--patches", type=Path, required=True)
    ap.add_argument("--model", action="append", required=True, help="NAME=PATH[=class,class,...]")
    ap.add_argument("--split", default="test")
    ap.add_argument("--max-per-source", type=int, default=600)
    ap.add_argument("--out", type=Path)
    ap.add_argument("--dump", type=Path, help="directory for per-row probabilities")
    ap.add_argument("--labels", default="", help="only rows with these labels, e.g. ok")
    ap.add_argument("--no-flips", action="store_true", help="with --dump, skip the flipped copies")
    args = ap.parse_args()
    keep = set(filter(None, args.labels.split(",")))
    rows = defaultdict(list)
    with open(args.patches / "manifest.csv", newline="") as f:
        for r in csv.DictReader(f):
            if r["split"] == args.split and (not keep or r["label"] in keep):
                rows[(r["source"], r["label"])].append(r)
    rng = np.random.default_rng(0)
    for k in rows:
        if args.max_per_source and len(rows[k]) > args.max_per_source:
            rows[k] = [rows[k][i] for i in rng.permutation(len(rows[k]))[:args.max_per_source]]
    result = {}
    for spec in args.model:
        parts = spec.split("=")
        name, path = parts[0], parts[1]
        it = interp(path)
        i_in, i_out = it.get_input_details()[0]["index"], it.get_output_details()[0]["index"]
        n_out = it.get_output_details()[0]["shape"][-1]
        classes = parts[2].split(",") if len(parts) > 2 else ["ok", "crack", "damp", "flaking"][:n_out]
        res = {}
        dump = dict(path=[], source=[], label=[], p=[], p_lr=[], p_ud=[])

        def run(a):
            it.set_tensor(i_in, a[None])
            it.invoke()
            return it.get_tensor(i_out)[0].copy()

        for (src, lab), rs in sorted(rows.items()):
            fired, right = 0, 0
            for r in rs:
                img = Image.open(args.patches / r["path"]).convert("RGB").resize((224, 224), Image.BILINEAR)
                a = np.asarray(img, np.float32)
                p = run(a)
                if args.dump:
                    dump["path"].append(r["path"]); dump["source"].append(src); dump["label"].append(lab)
                    dump["p"].append(p)
                    if not args.no_flips:
                        dump["p_lr"].append(run(np.ascontiguousarray(a[:, ::-1])))
                        dump["p_ud"].append(run(np.ascontiguousarray(a[::-1])))
                hits = {c for c, v in zip(classes, p) if c in TH and v >= TH[c]}
                fired += bool(hits)
                right += lab in hits
            n = len(rs)
            res[f"{src}:{lab}"] = (dict(n=n, false_alarm_rate=round(fired / n, 4)) if lab == "ok"
                                   else dict(n=n, recall_at_threshold=round(right / n, 4) if lab in classes else None,
                                             any_box_rate=round(fired / n, 4)))
            print(name, f"{src}:{lab}", res[f"{src}:{lab}"], flush=True)
        result[name] = res
        if args.dump:
            args.dump.mkdir(parents=True, exist_ok=True)
            np.savez_compressed(args.dump / f"{name}_{args.split}.npz", classes=np.array(classes),
                                **{k: np.array(v) for k, v in dump.items()})
    if args.out:
        args.out.write_text(json.dumps(result, indent=2))


if __name__ == "__main__":
    main()
