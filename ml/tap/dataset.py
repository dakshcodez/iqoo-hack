"""Build a tap feature table from recordings.

Two input layouts are accepted, and both can be mixed in one run:

1. Long recordings from any recorder app, one file per spot, named
       <label>_<spot>_<surface>_<tool>[_anything].wav
   for example  hollow_s03_vitrified-floor_coin.wav  or  solid_s11_wall-tile_mallet_take2.wav.
   label is solid or hollow. Taps are found with the same onset detector the phone uses.

2. The app's own export from the tap collection screen: a folder with manifest.csv
   (columns: file,label,spot,surface,tool,position,pre_samples) and one WAV per tap.

Output: one CSV row per tap with metadata columns followed by the tapfeat-v2 features.
Clipped taps are skipped, and so are sounds the knock gate rejects (onset.is_knock, the same gate
as TapKnockGate in the app: handling noise), unless --keep-not-knock is given.

    python dataset.py data/taps/ -o build/tap_features.csv
"""
from __future__ import annotations

import argparse
import csv
import sys
from pathlib import Path

import numpy as np
from scipy.io import wavfile

sys.path.insert(0, str(Path(__file__).resolve().parent))
import features  # noqa: E402
import onset  # noqa: E402

META = ["source", "onset", "label", "spot", "surface", "tool", "position"]


def read_wav(path: Path) -> tuple[int, np.ndarray]:
    sr, data = wavfile.read(path)
    if data.dtype == np.int16:
        x = data.astype(np.float32) / 32768.0
    elif data.dtype == np.int32:
        x = data.astype(np.float32) / 2147483648.0
    elif data.dtype == np.uint8:
        x = (data.astype(np.float32) - 128.0) / 128.0
    else:
        x = data.astype(np.float32)
    if x.ndim == 2:
        x = x.mean(axis=1)
    return sr, x


CLIP_LEVEL = 0.99  # mirrors TapClipping in TapPipeline.kt
CLIP_MIN_SAMPLES = 3


def is_clipped(post: np.ndarray) -> bool:
    """True if the tap hit the top of the recorder's range: its features are distorted."""
    return int(np.count_nonzero(np.abs(post) >= np.float32(CLIP_LEVEL))) >= CLIP_MIN_SAMPLES


KEEP_NOT_KNOCK = False
SKIPPED = {"clipped": 0, "not_knock": 0, "short": 0}


def usable(post: np.ndarray, sr: int) -> bool:
    """The app's own rejections: clipped taps and sounds that are not knocks."""
    if is_clipped(post):
        SKIPPED["clipped"] += 1
        return False
    if not KEEP_NOT_KNOCK and not onset.is_knock(post, sr):
        SKIPPED["not_knock"] += 1
        return False
    return True


def from_long_recording(path: Path):
    parts = path.stem.split("_")
    if len(parts) < 4 or parts[0] not in ("solid", "hollow"):
        print(f"skip {path.name}: name is not <label>_<spot>_<surface>_<tool>.wav", file=sys.stderr)
        return
    label, spot, surface, tool = parts[:4]
    sr, x = read_wav(path)
    taps = onset.cut_windows(x, sr, onset.detect_onsets(x, sr))
    print(f"{path.name}: {len(taps)} taps at {sr} Hz", file=sys.stderr)
    for o, post in taps:
        if not usable(post, sr):
            continue
        yield [path.name, o, label, spot, surface, tool, ""], features.extract(post, sr)


def from_app_export(folder: Path):
    with open(folder / "manifest.csv", newline="", encoding="utf-8") as f:
        for row in csv.DictReader(f):
            sr, x = read_wav(folder / row["file"])
            pre = int(row["pre_samples"])
            post_len = int(round(sr * onset.POST_MS / 1000.0))
            post = x[pre : pre + post_len]
            if len(post) < post_len:
                SKIPPED["short"] += 1
                continue
            if not usable(post, sr):
                continue
            yield [row["file"], pre, row["label"], row["spot"], row["surface"], row["tool"], row.get("position", "")], \
                features.extract(post, sr)


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("inputs", nargs="+", type=Path, help="WAV files or folders")
    ap.add_argument("-o", "--out", type=Path, required=True)
    ap.add_argument("--keep-not-knock", action="store_true",
                    help="keep sounds the knock gate rejects (to study the gate, not to train)")
    args = ap.parse_args()
    global KEEP_NOT_KNOCK
    KEEP_NOT_KNOCK = args.keep_not_knock

    rows = []
    for inp in args.inputs:
        if inp.is_dir() and (inp / "manifest.csv").exists():
            rows.extend(from_app_export(inp))
        elif inp.is_dir():
            for p in sorted(inp.rglob("*.wav")):
                if (p.parent / "manifest.csv").exists():
                    continue
                rows.extend(from_long_recording(p))
            for m in sorted(inp.rglob("manifest.csv")):
                rows.extend(from_app_export(m.parent))
        else:
            rows.extend(from_long_recording(inp))

    args.out.parent.mkdir(parents=True, exist_ok=True)
    with open(args.out, "w", newline="", encoding="utf-8") as f:
        w = csv.writer(f)
        w.writerow(META + features.NAMES + ["features_version"])
        for meta, vec in rows:
            w.writerow(meta + [f"{v:.6g}" for v in vec] + [features.VERSION])
    labels = [m[2] for m, _ in rows]
    spots = {(m[2], m[3]) for m, _ in rows}
    print(f"wrote {len(rows)} taps ({labels.count('solid')} solid, {labels.count('hollow')} hollow) "
          f"from {len(spots)} spots to {args.out}", file=sys.stderr)
    print(f"skipped {SKIPPED['clipped']} clipped, {SKIPPED['not_knock']} not a knock (handling noise?), "
          f"{SKIPPED['short']} too short", file=sys.stderr)


if __name__ == "__main__":
    main()
