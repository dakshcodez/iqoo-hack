"""Add real, class-foldered photo sets to a patch set, and start a v3 manifest from an older one.

BD3 (Kottari and Arjunan, BuildSys 2024; MIT licence, github.com/samy101/bd3-building-defects-
detection-dataset) is the main one: 3,965 smartphone photos taken about 1 m from the walls of
more than 50 buildings on the IISc Bangalore campus, indoors and outdoors. Indian plaster, paint,
stone and concrete, shot the way GharParakh is used. Its folders map to our classes:

    plain -> ok          major_crack, minor_crack -> crack
    algae -> damp        peeling, spalling -> flaking
    stain -> left out: most "stain" photos are pen marks, paint drips and posters, not water.

Photos are numbered in capture order, and neighbouring numbers are often the same spot from a
slightly different angle (checked by eye on a contact sheet). The split is therefore by blocks of
--block consecutive photos per class, so near-duplicates never straddle train and test.

Train photos give the whole image plus --crops random crops of 55-100% of the short side (BD3
photos span roughly a phone tile's view at 1 m); val and test photos give the whole image once.

    python -I add_real_sets.py --base D:/patches_v2 --out D:/patches_v3 \
        --set bd3=D:/india/bd3/BD3_original_dataset/train=plain:ok,major_crack:crack,minor_crack:crack,algae:damp,peeling:flaking,spalling:flaking
"""
from __future__ import annotations

import argparse
import csv
import random
import re
import sys
from collections import Counter
from pathlib import Path

from PIL import Image

sys.path.insert(0, str(Path(__file__).parent))
from make_patches import S, finish, random_crop, save, split_of  # noqa: E402

LABELS = ("ok", "crack", "damp", "flaking")


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--base", type=Path, help="older patch set whose manifest rows are copied (as absolute paths)")
    ap.add_argument("--out", type=Path, required=True)
    ap.add_argument("--set", action="append", default=[], help="SOURCE=DIR=folder:label,...")
    ap.add_argument("--block", type=int, default=25)
    ap.add_argument("--crops", type=int, default=3)
    args = ap.parse_args()
    for s in ("train", "val", "test"):
        for c in LABELS:
            (args.out / s / c).mkdir(parents=True, exist_ok=True)
    rows = []
    if args.base:
        with open(args.base / "manifest.csv", newline="") as f:
            for r in csv.DictReader(f):
                rows.append((str((args.base / r["path"]).resolve()).replace("\\", "/"), r["split"], r["label"], r["source"], r["group"]))
        print("base rows", len(rows), flush=True)
    rng = random.Random(21)
    added = []
    for spec in args.set:
        source, d, mapping = spec.split("=")
        for pair in mapping.split(","):
            folder, label = pair.split(":")
            files = sorted(Path(d, folder).glob("*.jpg"), key=lambda p: [int(t) if t.isdigit() else t for t in re.split(r"(\d+)", p.stem)])
            for i, f in enumerate(files):
                group = f"{source}:{folder}:{i // args.block}"
                split = split_of(group)
                img = Image.open(f).convert("RGB")
                crops = [img.resize((S, S), Image.BILINEAR)]
                if split == "train":
                    side = min(img.size)
                    crops += [random_crop(img, rng, int(side * 0.55), side) for _ in range(args.crops)]
                for k, c in enumerate(crops):
                    rel = save(args.out, split, label, f"{source}_{folder}_{f.stem}_{k}", finish(c, rng))
                    added.append((rel, split, label, f"{source}-{folder}", group))
    man = args.out / "manifest.csv"
    if man.exists() and not args.base:   # append to a patch set make_patches.py already wrote
        with open(man, "a", newline="") as f:
            csv.writer(f).writerows(added)
    else:
        with open(man, "w", newline="") as f:
            w = csv.writer(f)
            w.writerow(["path", "split", "label", "source", "group"])
            w.writerows(rows + added)
    print("added", Counter((r[1], r[2]) for r in added))


if __name__ == "__main__":
    main()
