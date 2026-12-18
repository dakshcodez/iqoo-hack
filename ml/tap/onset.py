"""Python port of the on-device onset detector and tap segmenter.

Mirrors OnsetDetector.kt and TapSegmenter.kt so taps recorded with any recorder app (before the
app's own collection screen existed) are cut exactly the way the phone cuts them.
"""
from __future__ import annotations

import numpy as np

FRAME_MS = 5.0
FLOOR_WINDOW_MS = 1000.0
THRESHOLD_DB = 15.0
MIN_LEVEL_DBFS = -55.0
DEBOUNCE_MS = 250.0
WARMUP_MS = 100.0
REARM_MS = 50.0
PRE_MS = 10.0
POST_MS = 200.0


def _r(x: float) -> int:
    return int(np.floor(x + 0.5))


def detect_onsets(x: np.ndarray, sr: int) -> list[int]:
    """Absolute sample indices of tap onsets, frame-by-frame as the Kotlin detector does."""
    frame = _r(sr * FRAME_MS / 1000.0)
    floor_frames = max(1, _r(FLOOR_WINDOW_MS / FRAME_MS))
    warmup = max(1, _r(WARMUP_MS / FRAME_MS))
    debounce = int(sr * DEBOUNCE_MS / 1000.0)
    rearm = max(1, _r(REARM_MS / FRAME_MS))
    ratio = 10.0 ** (THRESHOLD_DB / 10.0)
    min_energy = 10.0 ** (MIN_LEVEL_DBFS / 10.0)

    x = np.asarray(x, dtype=np.float32).astype(np.float64)
    n_frames = len(x) // frame
    history: list[float] = []
    last_onset = -(1 << 62)
    quiet = 1 << 62  # frames below the threshold since the last frame above it
    onsets: list[int] = []
    for f in range(n_frames):
        start = f * frame
        fr = x[start : start + frame]
        energy = float(np.sum(fr * fr) / frame)
        if len(history) >= warmup:
            floor = float(np.median(history))
            above = energy > floor * ratio and energy > min_energy
            if above:
                if quiet >= rearm and start - last_onset >= debounce:
                    peak = float(np.max(np.abs(fr)))
                    hit = np.nonzero(np.abs(fr) >= np.float32(0.3) * np.float32(peak))[0]
                    onset = start + (int(hit[0]) if hit.size else 0)
                    last_onset = onset
                    onsets.append(onset)
                quiet = 0
            else:
                quiet += 1
        history.append(energy)
        if len(history) > floor_frames:
            history.pop(0)
    return onsets


def cut_windows(x: np.ndarray, sr: int, onsets: list[int]) -> list[tuple[int, np.ndarray]]:
    """(onset, post-onset samples) for every onset with a full window after it."""
    post = _r(sr * POST_MS / 1000.0)
    out = []
    for o in onsets:
        if o + post <= len(x):
            out.append((o, np.asarray(x[o : o + post], dtype=np.float32)))
    return out


MAX_RISE_MS = 6.0  # mirrors TapKnockGate in TapPipeline.kt; UNVERIFIED on recorded taps
RISE_HOP_MS = 2.0


def rise_ms(post: np.ndarray, sr: int) -> float:
    """ms from the onset to the first 2 ms hop with half the peak hop energy (TapKnockGate.riseMs)."""
    hop = max(1, _r(sr * RISE_HOP_MS / 1000.0))
    hops = len(post) // hop
    if hops == 0:
        return 0.0
    x = np.asarray(post[: hops * hop], dtype=np.float32).astype(np.float64)
    env = np.sum((x * x).reshape(hops, hop), axis=1)
    first = int(np.nonzero(env >= 0.5 * env.max())[0][0])
    return first * hop * 1000.0 / sr


def is_knock(post: np.ndarray, sr: int) -> bool:
    """False for sounds that swell too slowly to be an impact (handling noise)."""
    return rise_ms(post, sr) <= MAX_RISE_MS
