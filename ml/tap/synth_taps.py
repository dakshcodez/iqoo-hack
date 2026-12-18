"""Synthetic tap recordings in the exact layout the app's collection mode writes.

ONLY for exercising the pipeline (pull_and_fit.py, dataset.py, train.py) before real taps exist.
The signals are decaying sinusoids, not tiles: any accuracy measured on them is meaningless and
must never be reported, and a model trained on them must never ship.

    python synth_taps.py build/synth_tapdata

writes build/synth_tapdata/<yyyyMMdd-HHmmss>-<model>/manifest.csv plus one WAV per tap, the same
as /sdcard/Android/data/com.gharparakh/files/tapdata/ on the phone (see TapCollector.kt).
The taps come from synth_physics.py (damped modal sums, tool contact, room reverb, background
noise, the phone mic's roll-off and PCM16 clipping). Spots s01.. are solid, h01.. hollow. Each spot
also gets a few handling-noise events, which the app's detector picks up and collection mode saves
under the spot's label, like the real thing.
"""
from __future__ import annotations

import argparse
from pathlib import Path

import numpy as np
from scipy.io import wavfile

import onset
import synth_physics as sp

MANIFEST_HEADER = "file,label,spot,surface,tool,position,pre_samples,sample_rate,onset_index,model,p_hollow"


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("out", type=Path)
    ap.add_argument("--sr", type=int, default=48_000)
    ap.add_argument("--taps", type=int, default=20)
    ap.add_argument("--handling", type=int, default=4, help="handling-noise events per spot")
    ap.add_argument("--spots", type=int, default=3, help="spots per label")
    ap.add_argument("--tool", default="coin", choices=sp.TOOLS)
    ap.add_argument("--noise", default="fan", choices=sp.NOISES)
    ap.add_argument("--seed", type=int, default=7)
    args = ap.parse_args()

    rng = np.random.default_rng(args.seed)
    session = args.out / "20261218-120000-SYNTHETIC"
    session.mkdir(parents=True, exist_ok=True)
    pre_n = int(np.floor(args.sr * onset.PRE_MS / 1000.0 + 0.5))
    post_n = int(np.floor(args.sr * onset.POST_MS / 1000.0 + 0.5))
    rows = [MANIFEST_HEADER]
    count = 0
    for label in ("solid", "hollow"):
        for k in range(args.spots):
            spot = f"{label[0]}{k + 1:02d}"
            x, _, _, _ = sp.stream(args.sr, rng, sp.make_spot(rng, label == "hollow"), args.tool, args.taps,
                                   args.noise, -55.0, handling_events=args.handling)
            for o in onset.detect_onsets(x, args.sr):
                start = max(0, o - pre_n)
                if o + post_n > len(x):
                    continue
                window = x[start : o + post_n]
                count += 1
                name = f"{label}_{spot}_{count:04d}.wav"
                pcm = np.clip(np.round(window * 32768.0), -32768, 32767).astype(np.int16)
                wavfile.write(session / name, args.sr, pcm)
                rows.append(f"{name},{label},{spot},synthetic,{args.tool},,{o - start},{args.sr},{o},tap-rule/1-uncalibrated,0.5000")
    (session / "manifest.csv").write_text("\n".join(rows) + "\n", encoding="utf-8")
    print(f"wrote {count} synthetic tap windows to {session}")


if __name__ == "__main__":
    main()
