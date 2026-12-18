"""Write the Kotlin/Python parity fixture.

Creates a deterministic synthetic recording (damped-sine taps in noise, a weak click just before
a knock, and knocks inside bursts of noise), runs the
Python onset detector and feature extractor on it, and writes:

    app/src/test/resources/tap/parity.wav           16-bit PCM, 48 kHz
    app/src/test/resources/tap/parity_expected.csv  onset index + tapfeat-v3 per tap

TapFeatureParityTest.kt runs the Kotlin pipeline on the same WAV and must reproduce the CSV.
Re-run this after changing features.py or onset.py, then run the Kotlin tests.
The audio is synthetic: it checks code parity only and says nothing about real tiles.
"""
from __future__ import annotations

import csv
import sys
from pathlib import Path

import numpy as np
from scipy.io import wavfile

sys.path.insert(0, str(Path(__file__).resolve().parent))
import features  # noqa: E402
import onset  # noqa: E402

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "app" / "src" / "test" / "resources" / "tap"
SR = 48_000


def main() -> None:
    rng = np.random.default_rng(7)
    seconds = 10.0
    x = rng.uniform(-1, 1, int(SR * seconds)) * 0.002
    # 6.0 to 9.5 s: bursts of noise, like nearby speech, so the busy-room threshold is exercised.
    t0 = int(6.0 * SR)
    while t0 < int(9.5 * SR):
        n = int(SR * rng.uniform(0.04, 0.12))
        env = np.minimum(1.0, np.arange(n) / (0.004 * SR)) * np.exp(-np.arange(n) / n)
        x[t0 : t0 + n] += rng.uniform(0.005, 0.02) * env * rng.uniform(-1, 1, n) * np.sqrt(3)
        t0 += n + int(SR * rng.uniform(0.03, 0.15))
    taps = [(0.6, 3200.0, 3.0, 0.5), (1.6, 800.0, 35.0, 0.4), (2.7, 1500.0, 12.0, 0.6),
            (3.8, 450.0, 60.0, 0.3), (4.9, 5000.0, 5.0, 0.7),
            # a weak click, then a loud knock 100 ms later (the debounce override)
            (5.4, 3000.0, 2.0, 0.05), (5.5, 2000.0, 8.0, 0.6),
            # knocks inside the bursts
            (6.8, 1200.0, 20.0, 0.6), (8.1, 2500.0, 6.0, 0.5)]
    for at, f, tau, amp in taps:
        n = int(SR * 0.3)
        t = np.arange(n) / SR
        s = amp * np.exp(-t / (tau / 1000)) * np.sin(2 * np.pi * f * t)
        i = int(at * SR)
        x[i : i + n] += s
    pcm = np.clip(np.round(x * 32768), -32768, 32767).astype(np.int16)
    OUT.mkdir(parents=True, exist_ok=True)
    wavfile.write(OUT / "parity.wav", SR, pcm)

    xf = pcm.astype(np.float32) / 32768.0
    windows = onset.cut_windows(xf, SR, onset.detect_onsets(xf, SR))
    with open(OUT / "parity_expected.csv", "w", newline="", encoding="utf-8") as f:
        w = csv.writer(f)
        w.writerow(["onset"] + features.NAMES)
        for o, post in windows:
            w.writerow([o] + [repr(float(v)) for v in features.extract(post, SR)])
    print(f"wrote {len(windows)} taps to {OUT}")


if __name__ == "__main__":
    main()
