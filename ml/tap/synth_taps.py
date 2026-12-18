"""Synthetic tap recordings in the exact layout the app's collection mode writes.

ONLY for exercising the pipeline (pull_and_fit.py, dataset.py, train.py) before real taps exist.
The signals are decaying sinusoids, not tiles: any accuracy measured on them is meaningless and
must never be reported, and a model trained on them must never ship.

    python synth_taps.py build/synth_tapdata

writes build/synth_tapdata/<yyyyMMdd-HHmmss>-<model>/manifest.csv plus one WAV per tap, the same
as /sdcard/Android/data/com.gharparakh/files/tapdata/ on the phone (see TapCollector.kt).
Spots s01..s03 are solid (short, high ring), h01..h03 hollow (longer, lower ring). Each spot also
gets a few handling-noise events (slow low rumble, as when fingers shift on the phone), which the
app's detector picks up and collection mode saves under the spot's label, like the real thing.
"""
from __future__ import annotations

import argparse
from pathlib import Path

import numpy as np
from scipy.io import wavfile

import onset

MANIFEST_HEADER = "file,label,spot,surface,tool,position,pre_samples,sample_rate,onset_index,model,p_hollow"


def knock(sr: int, rng: np.random.Generator, freq: float, tau_ms: float, amp: float) -> np.ndarray:
    n = int(sr * 0.3)
    t = np.arange(n) / sr
    tau = tau_ms / 1000.0 * rng.uniform(0.85, 1.15)
    f1 = freq * rng.uniform(0.97, 1.03)
    f2 = f1 * rng.uniform(1.6, 2.4)
    ring = np.exp(-t / tau) * np.sin(2 * np.pi * f1 * t) + 0.35 * np.exp(-t / (tau * 0.6)) * np.sin(2 * np.pi * f2 * t)
    # The coin's contact click: a millisecond of broadband noise at the start.
    click = rng.normal(0, 0.6, n) * np.exp(-t / 0.0007)
    return (amp * (ring + click)).astype(np.float32)


def handling(sr: int, rng: np.random.Generator, amp: float) -> np.ndarray:
    """Low rumble that swells over 20-40 ms and dies over ~100 ms: fingers or palm moving on the phone."""
    rise = rng.uniform(0.02, 0.04)
    dur = rng.uniform(0.08, 0.15)
    n = int(sr * (rise + dur))
    t = np.arange(n) / sr
    noise = rng.normal(0, 1, n)
    # Crude low-pass (moving average over ~2.5 ms) leaves mostly < 400 Hz.
    k = int(sr * 0.0025)
    low = np.convolve(noise, np.ones(k) / k, mode="same")
    low /= np.max(np.abs(low)) + 1e-9
    env = np.where(t < rise, 0.5 - 0.5 * np.cos(np.pi * t / rise), np.exp(-(t - rise) / (dur / 3)))
    return (amp * env * low).astype(np.float32)


def spot_stream(sr: int, rng: np.random.Generator, hollow: bool, taps: int, handling_events: int) -> np.ndarray:
    freq = rng.uniform(500, 1000) if hollow else rng.uniform(1800, 3000)
    tau = rng.uniform(15, 30) if hollow else rng.uniform(4, 9)
    events = ["tap"] * taps + ["handling"] * handling_events
    rng.shuffle(events)
    total = 1.5 + len(events) * 1.0 + 1.0
    x = rng.normal(0, 0.001, int(sr * total)).astype(np.float32)
    for i, kind in enumerate(events):
        at = int(sr * (1.5 + i * 1.0 + rng.uniform(-0.1, 0.1)))
        amp = rng.uniform(0.15, 0.4)
        sig = knock(sr, rng, freq, tau, amp) if kind == "tap" else handling(sr, rng, amp * 0.6)
        end = min(len(x), at + len(sig))
        x[at:end] += sig[: end - at]
    return x


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("out", type=Path)
    ap.add_argument("--sr", type=int, default=48_000)
    ap.add_argument("--taps", type=int, default=20)
    ap.add_argument("--handling", type=int, default=4, help="handling-noise events per spot")
    ap.add_argument("--seed", type=int, default=7)
    args = ap.parse_args()

    rng = np.random.default_rng(args.seed)
    session = args.out / "20261218-120000-SYNTHETIC"
    session.mkdir(parents=True, exist_ok=True)
    pre_n = int(np.floor(args.sr * onset.PRE_MS / 1000.0 + 0.5))
    post_n = int(np.floor(args.sr * onset.POST_MS / 1000.0 + 0.5))
    rows = [MANIFEST_HEADER]
    count = 0
    for label, spots in (("solid", ["s01", "s02", "s03"]), ("hollow", ["h01", "h02", "h03"])):
        for spot in spots:
            x = spot_stream(args.sr, rng, label == "hollow", args.taps, args.handling)
            for o in onset.detect_onsets(x, args.sr):
                start = max(0, o - pre_n)
                if o + post_n > len(x):
                    continue
                window = x[start : o + post_n]
                count += 1
                name = f"{label}_{spot}_{count:04d}.wav"
                pcm = np.clip(np.round(window * 32768.0), -32768, 32767).astype(np.int16)
                wavfile.write(session / name, args.sr, pcm)
                rows.append(f"{name},{label},{spot},synthetic,coin,,{o - start},{args.sr},{o},tap-rule/1-uncalibrated,0.5000")
    (session / "manifest.csv").write_text("\n".join(rows) + "\n", encoding="utf-8")
    print(f"wrote {count} synthetic tap windows to {session}")


if __name__ == "__main__":
    main()
