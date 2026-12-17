"""Cut wall, floor and ceiling tiles out of real room photos, the way the app tiles a camera frame.

Why: on a phone, plain painted walls were marked "possible damp" at 90-100% (docs/validation.md,
Galaxy F34 entry). The model had seen few real phone photos of ordinary walls, and none from
Indian flats: emulsion paint, putty patches, vitrified and ceramic tiles, granite platforms,
tiled dados, sal-wood door frames. This script turns photos of real rooms into "ok" patches of
exactly those surfaces.

How:
1. Run the app's own ADE20K segmenter (scene_seg_ade32.tflite, same squash to 512x512 and RGB-128
   input as SceneModels.kt) on each photo.
2. Cut tiles on the app's grid (TileGrid: N tiles across the short side, 25% overlap) for N in
   --across, so a patch covers the same share of the view as a phone tile does.
3. Keep a tile only if the app would judge it: at least --min-struct of its pixels are wall, floor
   or ceiling, under --max-not-surface are window, door, furniture, sky and so on
   (SceneLabels.NOT_SURFACE), and its mean luma is inside the app's 40..225 band.
4. Write the tile with the same photometric pass as make_patches.py, labelled "ok", grouped and
   split by source photo so one photo never straddles splits.

The photos are of lived-in rooms, so a few tiles may show a real crack or stain; they are labelled
ok anyway (label noise). contact_sheet() writes a grid of kept tiles for a by-eye check.

Also writes surface.csv: one row per kept tile with its structural class, for evaluation by surface.

    python -I harvest_rooms.py --seg app/src/main/assets/models/scene_seg_ade32.tflite \
        --src kitchen=D:/india/dataclusterlabs__kitchen-full-image-dataset \
        --src doors=D:/india/dataclusterlabs__doors-doors --out D:/patches_v3 --append-manifest
"""
from __future__ import annotations

import argparse
import csv
import math
import random
import sys
from collections import Counter
from pathlib import Path

import numpy as np
from PIL import Image

sys.path.insert(0, str(Path(__file__).parent))
from make_patches import S, draw_crack, draw_damp, draw_lookalike, finish, save, split_of  # noqa: E402

WALL, FLOOR, CEILING = 1, 4, 6
STRUCT = {WALL, FLOOR, CEILING}
# SceneContext.kt: ADE indices mapped to non-structural items, plus ADE_NOT_SURFACE_EXTRA.
NOT_SURFACE = {8, 9, 11, 15, 16, 18, 19, 20, 24, 25, 28, 31} | {2, 3, 5, 7, 10, 12, 13, 14, 17, 21, 22, 23, 26, 27, 29, 30}
EXTS = {".jpg", ".jpeg", ".png", ".webp"}


def load_seg(path: Path):
    try:
        from ai_edge_litert.interpreter import Interpreter
    except ImportError:
        import tensorflow as tf
        Interpreter = tf.lite.Interpreter
    it = Interpreter(model_path=str(path), num_threads=4)
    it.allocate_tensors()
    return it


def segment(it, img: Image.Image) -> np.ndarray:
    inp = it.get_input_details()[0]
    x = np.asarray(img.resize((512, 512), Image.BILINEAR), dtype=np.int16) - 128
    it.set_tensor(inp["index"], x.astype(inp["dtype"])[None])
    it.invoke()
    out = it.get_tensor(it.get_output_details()[0]["index"])[0]
    if out.ndim == 3:
        out = out.argmax(-1) if out.shape[-1] > 1 else out[..., 0]
    return out.astype(np.uint8)


def grid(w: int, h: int, across: int, overlap: float = 0.25):
    """TileGrid.tiles: evenly spread square tiles, first and last touching the frame edges."""
    short = min(w, h)
    size = min(short, round(short / (across - (across - 1) * overlap)))
    cols = max(1, math.ceil((w - size) / (size * (1 - overlap))) + 1) if w > size else 1
    rows = max(1, math.ceil((h - size) / (size * (1 - overlap))) + 1) if h > size else 1
    for r in range(rows):
        y = 0 if rows == 1 else round(r * (h - size) / (rows - 1))
        for c in range(cols):
            x = 0 if cols == 1 else round(c * (w - size) / (cols - 1))
            yield x, y, size


def harvest(it, path: Path, source: str, across: list[int], args, rng: random.Random):
    try:
        img = Image.open(path).convert("RGB")
    except Exception:
        return []
    if min(img.size) < 200:
        return []
    if max(img.size) > 1600:
        k = 1600 / max(img.size)
        img = img.resize((round(img.width * k), round(img.height * k)), Image.BILINEAR)
    mask = np.asarray(Image.fromarray(segment(it, img)).resize(img.size, Image.NEAREST))
    luma = np.asarray(img.convert("L"), dtype=np.float32)
    group = f"{source}:{path.stem}"
    split = split_of(group)
    kept = []
    for n in across:
        for x, y, s in grid(img.width, img.height, n):
            m = mask[y:y + s, x:x + s]
            struct = np.isin(m, list(STRUCT)).mean()
            notsurf = np.isin(m, list(NOT_SURFACE)).mean()
            mean_l = float(luma[y:y + s, x:x + s].mean())
            if struct < args.min_struct or notsurf >= args.max_not_surface or not 40 <= mean_l <= 225:
                continue
            vals, cnt = np.unique(m[np.isin(m, list(STRUCT))], return_counts=True)
            kind = {WALL: "wall", FLOOR: "floor", CEILING: "ceiling"}[int(vals[cnt.argmax()])]
            kept.append((x, y, s, n, kind))
    rng.shuffle(kept)
    rows = []
    for k, (x, y, s, n, kind) in enumerate(kept[:args.per_image]):
        tile = img.crop((x, y, x + s, y + s)).resize((S, S), Image.BILINEAR)
        name = f"{source}_{path.stem[:40]}_{n}x{k}"
        rel = save(args.out, split, "ok", name, finish(tile, rng))
        rows.append((rel, split, "ok", source, group, kind))
        # Paired synthetic copies of the same real surface: the model must learn that the drawn
        # crack or stain is the difference, not the paint colour or the tile pattern.
        if args.synth and rng.random() < args.synth:
            r = rng.random()
            if r < 0.4:
                lab, img2, tag = "crack", draw_crack(tile.copy(), rng), "crack"
            elif r < 0.7:
                lab, img2, tag = "damp", draw_damp(tile.copy(), rng), "damp"
            else:
                lab, img2, tag = "ok", draw_lookalike(tile.copy(), rng, None), "look"
            if img2 is not None:
                rel2 = save(args.out, split, lab, f"{name}_{tag}", finish(img2, rng))
                rows.append((rel2, split, lab, f"{source}+{tag}", group, kind))
    return rows


def contact_sheet(out: Path, rows, n=64, cols=8, px=112):
    pick = random.Random(3).sample(rows, min(n, len(rows)))
    sheet = Image.new("RGB", (cols * px, ((len(pick) + cols - 1) // cols) * px))
    for i, r in enumerate(pick):
        sheet.paste(Image.open(out / r[0]).resize((px, px)), ((i % cols) * px, (i // cols) * px))
    return sheet


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--seg", type=Path, required=True)
    ap.add_argument("--src", action="append", required=True, help="SOURCE=DIR (searched recursively)")
    ap.add_argument("--out", type=Path, required=True)
    ap.add_argument("--across", default="3,4", help="tiles across the short side, as in TileGrid")
    ap.add_argument("--min-struct", type=float, default=0.6)
    ap.add_argument("--max-not-surface", type=float, default=0.15)
    ap.add_argument("--per-image", type=int, default=4)
    ap.add_argument("--max-images", type=int, default=0, help="per source, 0 = all")
    ap.add_argument("--append-manifest", action="store_true")
    ap.add_argument("--synth", type=float, default=0.0,
                    help="chance per kept tile of also writing a drawn crack, damp stain or look-alike copy")
    args = ap.parse_args()
    across = [int(a) for a in args.across.split(",")]
    for s in ("train", "val", "test"):
        for c in ("ok", "crack", "damp"):
            (args.out / s / c).mkdir(parents=True, exist_ok=True)
    it = load_seg(args.seg)
    rng = random.Random(11)
    rows = []
    for spec in args.src:
        source, d = spec.split("=", 1)
        files = sorted(p for p in Path(d).rglob("*") if p.suffix.lower() in EXTS)
        if args.max_images:
            random.Random(5).shuffle(files)
            files = files[:args.max_images]
        before = len(rows)
        for i, f in enumerate(files):
            rows += harvest(it, f, source, across, args, rng)
            if i % 200 == 0:
                print(f"{source}: {i}/{len(files)} photos, {len(rows) - before} tiles", flush=True)
        print(f"{source}: {len(files)} photos -> {len(rows) - before} tiles", flush=True)
    if args.append_manifest:
        with open(args.out / "manifest.csv", "a", newline="") as f:
            csv.writer(f).writerows(r[:5] for r in rows)
    with open(args.out / "surface_rooms.csv", "a", newline="") as f:
        csv.writer(f).writerows(rows)
    print(Counter((r[1], r[3]) for r in rows))
    print(Counter(r[5] for r in rows))
    if rows:
        contact_sheet(args.out, [r for r in rows if "+" not in r[3]]).save(args.out / f"sheet_{'_'.join(s.split('=')[0] for s in args.src)}.jpg")


if __name__ == "__main__":
    main()
