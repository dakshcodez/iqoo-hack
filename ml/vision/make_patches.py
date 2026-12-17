"""Build the 3-class patch set (ok / crack / damp) for the VisionInspect tile classifier.

Real sources (downloaded outside git, see docs/licenses.md):
- METU "Concrete Crack Images for Classification" (CC BY 4.0): Positive -> crack, Negative -> ok.
  File names do not say which of the 458 source photos a crop came from, so METU goes into
  train and val only. Test never holds METU, so the test numbers are not inflated by leakage.
- SDNET2018 (Dorafshan, Thomas, Maguire 2018, CC BY 4.0): walls (W), decks (D), pavements (P);
  C* -> crack, U* -> ok. Split by source photo (file-name prefix), so no photo straddles splits.
- Poly Haven textures (CC0, 1K diffuse maps; assets named crack/broken/damaged/peel/moss/mould
  were not downloaded, and rusty/dirty/worn/weathered ones are skipped here). Split by texture.
- Poly Haven indoor HDRI tonemapped panoramas (CC0): rooms, bathrooms, shops, furniture, shelves.
  Crops are 'ok' hard negatives for clutter. Split by scene.

- Real labelled folders passed with --folders, e.g. the Roboflow "mold" export (aravdash/mold-d8s90,
  CC BY 4.0; also mirrored on Kaggle as qwikfix/mold-detection): mould and water-ring photos ->
  damp, its mould-free home photos of pests -> ok. Uses the set's own split.

Synthetic, drawn onto the textures, scene crops and real 'ok' concrete:
- crack: random-walk polylines with taper, jitter, branches and a shadowed side.
- damp: fractal-noise blobs, darkened and tinted, with a tide-mark ring, efflorescence or mould
  speckle.
- ok hard negatives: tile grout grids, cables, straight object edges, soft shadows, pencil lines,
  lamp glare and blown-out windows (glare read as a pale stain on the emulator).

Every patch, real or synthetic, goes through the same photometric pass (exposure, white
balance, blur, sensor noise, JPEG), so processing alone cannot tell a class apart.

Synthetic damp is the only damp data. Its scores say how well the model separates our drawn
stains from the rest, not how well it finds real damp. That needs our own labelled phone photos.

    python -I make_patches.py --metu D:/metu --sdnet D:/sdnet/DATA_Maguire_20180517_ALL \
        --textures D:/polyhaven/diff1k --scenes D:/polyhaven/indoor --out D:/patches
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import io
import math
import random
import re
from multiprocessing import Pool
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFilter

S = 224
Image.MAX_IMAGE_PIXELS = None


def split_of(group: str, val: float = 0.1, test: float = 0.1) -> str:
    h = int(hashlib.sha1(group.encode()).hexdigest()[:8], 16) / 0xFFFFFFFF
    return "test" if h < test else "val" if h < test + val else "train"


# ---------------------------------------------------------------- photometric pass

def finish(img: Image.Image, rng: random.Random) -> bytes:
    a = np.asarray(img.convert("RGB"), np.float32)
    a = a * rng.uniform(0.7, 1.25) + rng.uniform(-18, 18)                    # exposure
    a = a * np.array([rng.uniform(0.88, 1.12), 1.0, rng.uniform(0.85, 1.15)], np.float32)  # white balance
    m = a.mean()
    a = (a - m) * rng.uniform(0.8, 1.2) + m                                   # contrast
    if rng.random() < 0.6:
        a = a + np.random.default_rng(rng.getrandbits(32)).normal(0, rng.uniform(1, 7), a.shape)
    out = Image.fromarray(np.clip(a, 0, 255).astype(np.uint8))
    if rng.random() < 0.3:
        out = out.filter(ImageFilter.GaussianBlur(rng.uniform(0.3, 1.2)))
    if rng.random() < 0.5:
        out = out.transpose(rng.choice([Image.FLIP_LEFT_RIGHT, Image.FLIP_TOP_BOTTOM, Image.ROTATE_90]))
    buf = io.BytesIO()
    out.save(buf, "JPEG", quality=rng.randint(60, 95))
    return buf.getvalue()


def random_crop(src: Image.Image, rng: random.Random, lo: int = 160, hi: int = 700,
                band: tuple[float, float] = (0.0, 1.0)) -> Image.Image:
    w, h = src.size
    y0, y1 = int(h * band[0]), int(h * band[1])
    side = min(rng.randint(lo, hi), w, y1 - y0)
    x = rng.randint(0, w - side)
    y = rng.randint(y0, y1 - side)
    return src.crop((x, y, x + side, y + side)).resize((S, S), Image.BILINEAR)


# ---------------------------------------------------------------- noise and masks

def fractal(rng: random.Random, octaves: int = 5) -> np.ndarray:
    g = np.random.default_rng(rng.getrandbits(32))
    acc = np.zeros((S, S), np.float32)
    amp, tot = 1.0, 0.0
    for o in range(octaves):
        n = 3 * 2 ** o
        layer = Image.fromarray((g.random((n, n)) * 255).astype(np.uint8)).resize((S, S), Image.BICUBIC)
        acc += amp * np.asarray(layer, np.float32) / 255
        tot += amp
        amp *= 0.55
    acc /= tot
    return (acc - acc.min()) / (np.ptp(acc) + 1e-6)


def blob_mask(rng: random.Random) -> np.ndarray:
    """Soft blob covering roughly 15-70 % of the patch, often running off one edge."""
    n = fractal(rng)
    yy, xx = np.mgrid[0:S, 0:S] / S
    cx, cy = rng.uniform(-0.2, 1.2), rng.uniform(-0.2, 1.2)
    r = rng.uniform(0.35, 0.8)
    radial = 1 - np.sqrt((xx - cx) ** 2 + (yy - cy) ** 2) / r
    field = 0.55 * radial + 0.45 * n
    for t in np.linspace(0.6, 0.1, 11):
        m = field > t
        if m.mean() > 0.15:
            break
    if m.mean() < 0.12 or m.mean() > 0.8:
        return None
    soft = Image.fromarray((m * 255).astype(np.uint8)).filter(ImageFilter.GaussianBlur(rng.uniform(2, 7)))
    return np.asarray(soft, np.float32) / 255


# ---------------------------------------------------------------- synthetic defects

def walk(rng: random.Random, start, heading, length, step=5.0, wobble=0.35):
    pts = [start]
    x, y = start
    h = heading
    for _ in range(int(length / step)):
        h += rng.gauss(0, wobble)
        h = 0.8 * h + 0.2 * heading   # keep a general direction like a real crack
        x += math.cos(h) * step * rng.uniform(0.6, 1.4)
        y += math.sin(h) * step * rng.uniform(0.6, 1.4)
        pts.append((x, y))
    return pts


def draw_crack(img: Image.Image, rng: random.Random) -> Image.Image:
    k = 3                                 # supersample for anti-aliasing
    big = S * k
    mask = Image.new("L", (big, big), 0)
    d = ImageDraw.Draw(mask)
    edge = rng.randrange(4)
    p = rng.uniform(0.1, 0.9) * big
    start = [(p, -10), (big + 10, p), (p, big + 10), (-10, p)][edge]
    heading = [math.pi / 2, math.pi, -math.pi / 2, 0][edge] + rng.uniform(-0.7, 0.7)
    width = rng.choice([1, 1.5, 2, 2.5, 3, 4, 5, 6]) * k
    pts = walk(rng, start, heading, big * rng.uniform(0.7, 1.6), step=5 * k, wobble=rng.uniform(0.2, 0.6))
    segs = [(pts, width)]
    for _ in range(rng.choice([0, 0, 1, 1, 2, 3])):
        i = rng.randrange(len(pts) // 4, max(len(pts) // 4 + 1, len(pts) - 2))
        segs.append((walk(rng, pts[i], heading + rng.choice([-1, 1]) * rng.uniform(0.4, 1.2),
                          big * rng.uniform(0.15, 0.5), step=5 * k), max(k, width * rng.uniform(0.3, 0.7))))
    for line, w in segs:
        taper = rng.random() < 0.6
        for j in range(len(line) - 1):
            ww = w * (1 - 0.7 * j / len(line)) if taper else w * rng.uniform(0.7, 1.2)
            d.line([line[j], line[j + 1]], fill=255, width=max(1, int(ww)))
    m = np.asarray(mask.resize((S, S), Image.LANCZOS), np.float32) / 255
    a = np.asarray(img, np.float32)
    darkness = rng.uniform(0.15, 0.6)
    out = a * (1 - m[..., None] * (1 - darkness))
    # Light catches one lip of the crack.
    lip = np.roll(m, (rng.choice([-1, 1]), rng.choice([-1, 1])), (0, 1)) * (1 - m)
    out = out + lip[..., None] * rng.uniform(0, 30)
    return Image.fromarray(np.clip(out, 0, 255).astype(np.uint8))


def draw_damp(img: Image.Image, rng: random.Random) -> Image.Image | None:
    m = blob_mask(rng)
    if m is None:
        return None
    a = np.asarray(img, np.float32)
    tex = fractal(rng, 4)[..., None]
    tint = rng.choice([
        np.array([0.80, 0.72, 0.55]),  # brown water stain
        np.array([0.85, 0.80, 0.62]),  # yellowing
        np.array([0.70, 0.70, 0.70]),  # grey wet patch
        np.array([0.62, 0.66, 0.58]),  # greenish
    ]) * rng.uniform(0.75, 1.0)
    strength = rng.uniform(0.35, 0.9)
    stained = a * (tint * (0.85 + 0.3 * tex))
    out = a * (1 - strength * m[..., None]) + stained * strength * m[..., None]
    style = rng.random()
    if style < 0.45:   # tide mark: darker ring at the boundary
        ring = np.clip(1 - np.abs(m - 0.5) * 4, 0, 1)
        out = out * (1 - ring[..., None] * rng.uniform(0.15, 0.4) * np.array([1.0, 1.05, 1.25]))
    elif style < 0.65:  # efflorescence: white salt bloom inside
        g = np.random.default_rng(rng.getrandbits(32))
        salt = (fractal(rng, 5) > rng.uniform(0.55, 0.7)) * m
        salt = np.asarray(Image.fromarray((salt * 255).astype(np.uint8)).filter(ImageFilter.GaussianBlur(1.5)), np.float32) / 255
        out = out * (1 - salt[..., None] * 0.6) + 235 * salt[..., None] * 0.6 + g.normal(0, 3, out.shape) * salt[..., None]
    elif style < 0.85:  # mould: dark speckle clusters
        g = np.random.default_rng(rng.getrandbits(32))
        dots = (g.random((S, S)) < rng.uniform(0.02, 0.08)) * (fractal(rng, 3) > 0.45) * m
        dots = np.asarray(Image.fromarray((dots * 255).astype(np.uint8)).filter(ImageFilter.GaussianBlur(0.8)), np.float32) / 255
        out = out * (1 - np.clip(dots * 2.5, 0, 1)[..., None] * np.array([0.75, 0.68, 0.72]))
    return Image.fromarray(np.clip(out, 0, 255).astype(np.uint8))


def draw_lookalike(img: Image.Image, rng: random.Random, other: Image.Image | None) -> Image.Image:
    """Things that are not defects but fool a naive detector."""
    kind = rng.choice(["grout", "grout", "grout", "cable", "cable", "edge", "edge", "shadow", "shadow", "pencil",
                       "glare", "glare", "window"])
    a = img.copy()
    d = ImageDraw.Draw(a)
    if kind == "grout":
        step = rng.randint(40, 150)
        w = rng.randint(2, 7)
        shade = rng.choice([rng.randint(30, 90), rng.randint(170, 240)])
        col = (shade, shade, int(shade * rng.uniform(0.9, 1.05)))
        ox, oy = rng.randrange(step), rng.randrange(step)
        ang = rng.choice([0, 0, 0, rng.uniform(-8, 8)])
        layer = Image.new("L", (S * 2, S * 2), 0)
        ld = ImageDraw.Draw(layer)
        for x in range(ox, S * 2, step):
            ld.line([(x, 0), (x, S * 2)], fill=255, width=w)
        offset = step // 2 if rng.random() < 0.3 else 0   # staggered brick bond
        for y in range(oy, S * 2, step):
            ld.line([(0, y), (S * 2, y)], fill=255, width=w)
        layer = layer.rotate(ang, Image.BILINEAR).crop((S // 2 + offset // 4, S // 2, S // 2 + offset // 4 + S, S + S // 2))
        a.paste(Image.new("RGB", (S, S), col), (0, 0), layer.filter(ImageFilter.GaussianBlur(0.6)))
    elif kind == "cable":
        w = rng.randint(4, 14)
        col = rng.choice([(20, 20, 20), (240, 240, 240), (200, 60, 40), (40, 70, 160), (90, 90, 90)])
        p0 = (rng.uniform(-20, S + 20), -20)
        p3 = (rng.uniform(-20, S + 20), S + 20)
        c1 = (rng.uniform(0, S), rng.uniform(0, S))
        pts = [((1 - t) ** 2 * p0[0] + 2 * (1 - t) * t * c1[0] + t * t * p3[0],
                (1 - t) ** 2 * p0[1] + 2 * (1 - t) * t * c1[1] + t * t * p3[1]) for t in np.linspace(0, 1, 40)]
        if rng.random() < 0.5:
            pts = [(y, x) for x, y in pts]
        shadow = [(x + 3, y + 3) for x, y in pts]
        d.line(shadow, fill=(0, 0, 0), width=w)
        a = Image.blend(img, a, 0.35)
        d = ImageDraw.Draw(a)
        d.line(pts, fill=col, width=w, joint="curve")
        hi = tuple(min(255, c + 60) for c in col)
        d.line([(x - w / 4, y - w / 4) for x, y in pts], fill=hi, width=max(1, w // 4))
    elif kind == "glare":
        # Specular highlight or lamp glare: a soft, washed-out bright blob that clips to white.
        m = Image.new("L", (S, S), 0)
        cx, cy, r = rng.uniform(0, S), rng.uniform(0, S), rng.uniform(40, 160)
        ImageDraw.Draw(m).ellipse([cx - r, cy - r * rng.uniform(0.5, 1.5), cx + r, cy + r * rng.uniform(0.5, 1.5)],
                                  fill=int(rng.uniform(160, 255)))
        m = m.filter(ImageFilter.GaussianBlur(rng.uniform(10, 40)))
        tint = tuple(int(255 - rng.uniform(0, 25)) for _ in range(3))
        a.paste(Image.new("RGB", (S, S), tint), (0, 0), m)
    elif kind == "window":
        # Blown-out window or doorway with a hard frame edge.
        x0, y0 = rng.uniform(-S, S * 0.6), rng.uniform(-S, S * 0.6)
        x1, y1 = x0 + rng.uniform(80, 2 * S), y0 + rng.uniform(80, 2 * S)
        d.rectangle([x0, y0, x1, y1], fill=tuple(int(rng.uniform(235, 255)) for _ in range(3)))
        if rng.random() < 0.6:
            mx = (x0 + x1) / 2
            d.line([(mx, y0), (mx, y1)], fill=(rng.randint(30, 220),) * 3, width=rng.randint(3, 10))
        a = a.filter(ImageFilter.GaussianBlur(rng.uniform(0, 1.5)))
    elif kind == "edge" and other is not None:
        m = Image.new("L", (S, S), 0)
        ang = rng.uniform(0, math.pi)
        c = (rng.uniform(40, S - 40), rng.uniform(40, S - 40))
        far = 3 * S
        dx, dy = math.cos(ang) * far, math.sin(ang) * far
        nx, ny = -dy, dx
        ImageDraw.Draw(m).polygon([(c[0] - dx, c[1] - dy), (c[0] + dx, c[1] + dy),
                                   (c[0] + dx + nx, c[1] + dy + ny), (c[0] - dx + nx, c[1] - dy + ny)], fill=255)
        a.paste(other, (0, 0), m.filter(ImageFilter.GaussianBlur(rng.uniform(0.5, 2))))
    elif kind == "shadow" or other is None:
        m = Image.new("L", (S, S), 0)
        pts = [(rng.uniform(-S, 2 * S), rng.uniform(-S, 2 * S)) for _ in range(rng.randint(3, 5))]
        ImageDraw.Draw(m).polygon(pts, fill=int(rng.uniform(60, 150)))
        m = m.filter(ImageFilter.GaussianBlur(rng.uniform(4, 25)))
        a.paste(Image.new("RGB", (S, S), (10, 10, 20)), (0, 0), m)
    else:  # pencil or marker line, straight and even
        y = rng.uniform(0, S)
        ang = rng.uniform(-0.4, 0.4)
        x0, x1 = rng.uniform(-10, 60), rng.uniform(S - 60, S + 10)
        d.line([(x0, y), (x1, y + (x1 - x0) * math.tan(ang))], fill=(rng.randint(30, 90),) * 3, width=rng.randint(1, 3))
        if rng.random() < 0.5:
            a = a.rotate(90)
    return a


# ---------------------------------------------------------------- jobs

def save(out: Path, split: str, label: str, name: str, data: bytes) -> str:
    p = out / split / label / f"{name}.jpg"
    p.write_bytes(data)
    return str(p.relative_to(out)).replace("\\", "/")


def job_real(args):
    """A list of real files of one group: keep the label, optionally also make a synthetic damp copy."""
    out, files, label, source, group, split, damp_every, seed = args
    rng = random.Random(seed)
    rows = []
    for i, f in enumerate(files):
        try:
            img = Image.open(f).convert("RGB").resize((S, S), Image.BILINEAR)
        except Exception:
            continue
        stem = f"{source}_{Path(f).stem}_{seed % 10000}"
        rows.append((save(out, split, label, stem, finish(img, rng)), split, label, source, group))
        if label == "ok" and damp_every and i % damp_every == 0:
            dmp = draw_damp(img, rng)
            if dmp is not None:
                rows.append((save(out, split, "damp", stem + "_damp", finish(dmp, rng)), split, "damp", source + "+damp", group))
    return rows


def job_folder(args):
    """Real photos in a dataset that ships its own train/valid/test split (Roboflow exports keep
    augmented copies inside train, so their split has no leakage). Train images give a few
    large crops each; val/test give the whole image once."""
    out, files, label, source, split, seed = args
    rng = random.Random(seed)
    rows = []
    for f in files:
        try:
            src = Image.open(f).convert("RGB")
        except Exception:
            continue
        crops = [src.resize((S, S), Image.BILINEAR)]
        if split == "train":
            side = min(src.size)
            crops += [random_crop(src, rng, int(side * 0.6), side) for _ in range(2)]
        for k, img in enumerate(crops):
            rows.append((save(out, split, label, f"{source}_{Path(f).stem[:40]}_{seed % 10000}_{k}", finish(img, rng)),
                         split, label, source, Path(f).stem.split(".rf.")[0]))
    return rows


def job_texture(args):
    out, path, others, n, seed = args
    rng = random.Random(seed)
    src = Image.open(path).convert("RGB")
    group = Path(path).stem
    split = split_of("tex:" + group)
    rows = []
    for i in range(n["ok"]):
        img = random_crop(src, rng)
        rows.append((save(out, split, "ok", f"tex_{group}_ok{i}", finish(img, rng)), split, "ok", "polyhaven-tex", group))
    for i in range(n["look"]):
        img = random_crop(src, rng)
        other = random_crop(Image.open(rng.choice(others)).convert("RGB"), rng) if others else None
        img = draw_lookalike(img, rng, other)
        rows.append((save(out, split, "ok", f"tex_{group}_look{i}", finish(img, rng)), split, "ok", "polyhaven-tex+lookalike", group))
    for i in range(n["crack"]):
        img = random_crop(src, rng)
        if rng.random() < 0.3:   # cracks also run along or across grout
            img = draw_lookalike(img, rng, None)
        img = draw_crack(img, rng)
        rows.append((save(out, split, "crack", f"tex_{group}_crack{i}", finish(img, rng)), split, "crack", "polyhaven-tex+crack", group))
    for i in range(n["damp"]):
        img = random_crop(src, rng)
        dmp = draw_damp(img, rng)
        if dmp is None:
            continue
        rows.append((save(out, split, "damp", f"tex_{group}_damp{i}", finish(dmp, rng)), split, "damp", "polyhaven-tex+damp", group))
    return rows


def job_scene(args):
    out, path, n_ok, n_damp, n_crack, seed = args
    rng = random.Random(seed)
    src = Image.open(path).convert("RGB")
    group = Path(path).stem
    split = split_of("scene:" + group)
    rows = []
    band = (0.28, 0.72)   # skip the stretched poles of the panorama
    for i in range(n_ok):
        img = random_crop(src, rng, 120, 900, band)
        rows.append((save(out, split, "ok", f"scene_{group}_ok{i}", finish(img, rng)), split, "ok", "polyhaven-scene", group))
    for i in range(n_damp):
        dmp = draw_damp(random_crop(src, rng, 120, 600, band), rng)
        if dmp is not None:
            rows.append((save(out, split, "damp", f"scene_{group}_damp{i}", finish(dmp, rng)), split, "damp", "polyhaven-scene+damp", group))
    for i in range(n_crack):
        img = draw_crack(random_crop(src, rng, 120, 600, band), rng)
        rows.append((save(out, split, "crack", f"scene_{group}_crack{i}", finish(img, rng)), split, "crack", "polyhaven-scene+crack", group))
    return rows


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--metu", type=Path, required=True)
    ap.add_argument("--sdnet", type=Path, required=True)
    ap.add_argument("--textures", type=Path, required=True)
    ap.add_argument("--scenes", type=Path, required=True)
    ap.add_argument("--out", type=Path, required=True)
    ap.add_argument("--metu-per-class", type=int, default=5000)
    ap.add_argument("--sdnet-ok-per-cat", type=int, default=3000)
    ap.add_argument("--folders", action="append", default=[],
                    help="SOURCE=PATH=MAP for a pre-split real set, e.g. "
                         "mould=D:/kaggle_mold/x=mold:damp,pest:ok (PATH holds train/ valid/ test/)")
    ap.add_argument("--append", action="store_true",
                    help="only process --folders and append to an existing manifest")
    ap.add_argument("--exclude", default=r"rust|dirt|stain|grung|weather|worn|mud|corrod|leak")
    ap.add_argument("--workers", type=int, default=16)
    args = ap.parse_args()
    for s in ("train", "val", "test"):
        for c in ("ok", "crack", "damp"):
            (args.out / s / c).mkdir(parents=True, exist_ok=True)

    jobs_folder = []
    for spec in args.folders:
        source, path, mapping = spec.split("=")
        for pair in mapping.split(","):
            sub, label = pair.split(":")
            for sp_dir, sp in (("train", "train"), ("valid", "val"), ("test", "test")):
                files = sorted(str(p) for p in (Path(path) / sp_dir / sub).glob("*.jpg"))
                for i in range(0, len(files), 50):
                    jobs_folder.append((args.out, files[i:i + 50], label, source, sp, hash((source, sub, sp, i)) & 0x7FFFFFFF))
    if args.append:
        rows = []
        with Pool(args.workers) as pool:
            for r in pool.imap_unordered(job_folder, jobs_folder):
                rows += r
        with open(args.out / "manifest.csv", "a", newline="") as f:
            csv.writer(f).writerows(rows)
        from collections import Counter
        print("appended", Counter((r[1], r[2]) for r in rows))
        return

    rng = random.Random(7)
    jobs_real = []
    # METU: train/val only (no source ids, see docstring).
    for label, sub in (("crack", "Positive"), ("ok", "Negative")):
        files = sorted(str(p) for p in (args.metu / sub).glob("*.jpg"))
        rng.shuffle(files)
        files = files[:args.metu_per_class]
        for i in range(0, len(files), 250):
            chunk = files[i:i + 250]
            split = "val" if (i // 250) % 10 == 0 else "train"
            jobs_real.append((args.out, chunk, label, "metu", "metu", split, 4 if label == "ok" else 0, rng.getrandbits(31)))
    # SDNET: group by source photo.
    for cat in ("W", "D", "P"):
        for pre, label in (("C", "crack"), ("U", "ok")):
            files = sorted((args.sdnet / cat / f"{pre}{cat}").glob("*.jpg"))
            if label == "ok":
                rng.shuffle(files)
                files = files[:args.sdnet_ok_per_cat]
            groups: dict[str, list[str]] = {}
            for f in files:
                groups.setdefault(f"sdnet-{cat}-{f.stem.split('-')[0]}", []).append(str(f))
            for g, fs in groups.items():
                jobs_real.append((args.out, fs, label, f"sdnet{cat}", g, split_of(g), 4 if label == "ok" else 0, rng.getrandbits(31)))

    # Rusty, dirty, worn or weathered textures already carry stains that look like damp; labelling
    # them 'ok' would teach the model that stains are fine, so they are left out.
    skip = re.compile(args.exclude)
    textures = sorted(str(p) for p in args.textures.glob("*.jpg") if not skip.search(p.stem))
    print(len(textures), "textures after exclusions")
    tex_n = {"ok": 8, "look": 14, "crack": 18, "damp": 14}
    jobs_tex = [(args.out, t, [o for o in rng.sample(textures, 6) if split_of("tex:" + Path(o).stem) == split_of("tex:" + Path(t).stem)],
                 tex_n, rng.getrandbits(31)) for t in textures]
    scenes = sorted(str(p) for p in args.scenes.glob("*.jpg"))
    jobs_scene = [(args.out, s, 260, 50, 40, rng.getrandbits(31)) for s in scenes]

    rows = []
    with Pool(args.workers) as pool:
        for fn, jobs in ((job_real, jobs_real), (job_texture, jobs_tex), (job_scene, jobs_scene), (job_folder, jobs_folder)):
            for r in pool.imap_unordered(fn, jobs, chunksize=2):
                rows += r
            print(fn.__name__, len(jobs), "jobs,", len(rows), "patches so far", flush=True)
    with open(args.out / "manifest.csv", "w", newline="") as f:
        w = csv.writer(f)
        w.writerow(["path", "split", "label", "source", "group"])
        w.writerows(rows)
    from collections import Counter
    c = Counter((r[1], r[2]) for r in rows)
    for s in ("train", "val", "test"):
        print(s, {k: c[(s, k)] for k in ("ok", "crack", "damp")})


if __name__ == "__main__":
    main()
