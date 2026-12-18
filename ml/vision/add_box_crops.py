"""Add square crops around labelled boxes of a detection set (PASCAL VOC XML) to a patch set.

Used from v4 for MBDD2025 (Zha et al. 2025, CC BY 4.0, doi:10.5281/zenodo.15622584): UAV photos of
building walls with boxes for crack, leakage, abscission, corrosion and bulge. Only 'leakage' is
taken, as real damp: water stains and seepage on facades, which the patch set otherwise has only as
drawn stains, mould photos and BD3 algae.

Each box gives one square crop centred on it, 1.25x its longer side and at least --min-side pixels,
kept inside the photo. Boxes smaller than --min-box pixels on their longer side are skipped: a UAV
box that small, scaled up to 224, no longer looks like a phone tile. Train boxes also give one
jittered crop. Frames are numbered per city and neighbouring numbers are often the same wall, so
the split is by blocks of --block consecutive numbers.

    python -I add_box_crops.py --out /tmp/p4 --set mbdd=ANNOTATIONS=JPEGIMAGES=leakage:damp --block 50
"""
from __future__ import annotations

import argparse
import csv
import random
import re
import sys
import xml.etree.ElementTree as ET
from collections import Counter
from pathlib import Path

from PIL import Image

sys.path.insert(0, str(Path(__file__).parent))
from make_patches import S, finish, save, split_of  # noqa: E402


def square(box, w, h, scale, min_side, rng=None):
    x0, y0, x1, y1 = box
    side = max(max(x1 - x0, y1 - y0) * scale, min_side)
    side = min(side, w, h)
    cx, cy = (x0 + x1) / 2, (y0 + y1) / 2
    if rng is not None:   # jitter the centre by up to a fifth of the side
        cx += rng.uniform(-0.2, 0.2) * side
        cy += rng.uniform(-0.2, 0.2) * side
    left = min(max(cx - side / 2, 0), w - side)
    top = min(max(cy - side / 2, 0), h - side)
    return int(left), int(top), int(left + side), int(top + side)


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--out", type=Path, required=True)
    ap.add_argument("--set", action="append", default=[], help="SOURCE=ANNDIR=IMGDIR=box:label,...")
    ap.add_argument("--block", type=int, default=50)
    ap.add_argument("--min-box", type=int, default=64)
    ap.add_argument("--min-side", type=int, default=160)
    ap.add_argument("--max-per-image", type=int, default=3)
    ap.add_argument("--max-crops", type=int, default=4000, help="cap per source and label, over all splits")
    args = ap.parse_args()
    rng = random.Random(4)
    added = []
    for spec in args.set:
        source, ann_dir, img_dir, mapping = spec.split("=")
        want = dict(pair.split(":") for pair in mapping.split(","))
        for sp in ("train", "val", "test"):
            for lab in set(want.values()):
                (args.out / sp / lab).mkdir(parents=True, exist_ok=True)
        images = {p.stem: p for p in Path(img_dir).rglob("*") if p.suffix.lower() in (".jpg", ".jpeg", ".png")}
        xmls = sorted(Path(ann_dir).rglob("*.xml"))
        print(source, len(xmls), "annotations", len(images), "images", flush=True)
        jobs = []
        for x in xmls:
            root = ET.parse(x).getroot()
            boxes = []
            for o in root.iter("object"):
                lab = want.get((o.findtext("name") or "").strip().lower())
                bb = o.find("bndbox")
                if lab is None or bb is None:
                    continue
                b = [float(bb.findtext(k)) for k in ("xmin", "ymin", "xmax", "ymax")]
                if max(b[2] - b[0], b[3] - b[1]) >= args.min_box:
                    boxes.append((lab, b))
            if boxes:
                jobs.append((x, boxes[: args.max_per_image]))
        rng.shuffle(jobs)
        count = Counter()
        for x, boxes in jobs:
            img_path = images.get(x.stem) or images.get(Path(ET.parse(x).getroot().findtext("filename") or "").stem)
            if img_path is None:
                continue
            m = re.match(r"(\D*)(\d+)", x.stem)
            city, num = (m.group(1), int(m.group(2))) if m else (x.stem, 0)
            group = f"{source}:{city}:{num // args.block}"
            split = split_of(group)
            img = Image.open(img_path).convert("RGB")
            w, h = img.size
            for k, (lab, b) in enumerate(boxes):
                if count[lab] >= args.max_crops:
                    continue
                crops = [square(b, w, h, 1.25, args.min_side)]
                if split == "train":
                    crops.append(square(b, w, h, rng.uniform(1.1, 1.6), args.min_side, rng))
                for j, c in enumerate(crops):
                    tile = img.crop(c).resize((S, S), Image.BILINEAR)
                    rel = save(args.out, split, lab, f"{source}_{x.stem}_{k}_{j}", finish(tile, rng))
                    added.append((rel, split, lab, f"{source}-{[n for n, l in want.items() if l == lab][0]}", group))
                count[lab] += 1
    with open(args.out / "manifest.csv", "a", newline="") as f:
        csv.writer(f).writerows(added)
    print("added", Counter((r[1], r[2]) for r in added), flush=True)


if __name__ == "__main__":
    main()
