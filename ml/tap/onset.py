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
# Busy-room threshold (OnsetConfig.busyPercentile and friends; UNVERIFIED on recorded taps): an
# onset must also be BUSY_MARGIN_DB above the BUSY_PERCENTILE of the background frame energies,
# leaving out the EVENT_HOLD_MS after each onset so earlier knocks do not raise the bar.
BUSY_PERCENTILE = 0.9
BUSY_MARGIN_DB = 6.0
EVENT_HOLD_MS = 300.0
# A frame this far above every frame since the last onset starts a new onset even inside the
# debounce and re-arm: a loud knock right after a weak false trigger (a syllable, a click).
# Only from OVERRIDE_AFTER_MS after the onset, so the knock's own peak (the onset frame can catch
# just its first samples) is already in that maximum.
OVERRIDE_DB = 10.0
OVERRIDE_AFTER_MS = 20.0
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
    hold = _r(EVENT_HOLD_MS / FRAME_MS)
    ratio = 10.0 ** (THRESHOLD_DB / 10.0)
    busy_ratio = 10.0 ** (BUSY_MARGIN_DB / 10.0)
    min_energy = 10.0 ** (MIN_LEVEL_DBFS / 10.0)
    override_ratio = 10.0 ** (OVERRIDE_DB / 10.0)
    override_after = _r(OVERRIDE_AFTER_MS / FRAME_MS)

    x = np.asarray(x, dtype=np.float32).astype(np.float64)
    n_frames = len(x) // frame
    history: list[float] = []
    in_event: list[bool] = []  # frame was within EVENT_HOLD_MS after an onset
    last_onset = -(1 << 62)
    quiet = 1 << 62  # frames below the threshold since the last frame above it
    since_onset = 1 << 62  # frames since the last onset
    event_peak = float("inf")  # loudest frame since the last onset
    onsets: list[int] = []
    for f in range(n_frames):
        start = f * frame
        fr = x[start : start + frame]
        energy = float(np.sum(fr * fr) / frame)
        if len(history) >= warmup:
            threshold = max(_median(history) * ratio, _busy(history, in_event) * busy_ratio, min_energy)
            if energy > threshold:
                ready = quiet >= rearm and start - last_onset >= debounce
                if ready or (since_onset >= override_after and energy > event_peak * override_ratio):
                    peak = float(np.max(np.abs(fr)))
                    hit = np.nonzero(np.abs(fr) >= np.float32(0.3) * np.float32(peak))[0]
                    onset = start + (int(hit[0]) if hit.size else 0)
                    last_onset = onset
                    onsets.append(onset)
                    since_onset = 0
                    event_peak = energy
                quiet = 0
            else:
                quiet += 1
        event_peak = max(event_peak, energy) if since_onset > 0 else event_peak
        history.append(energy)
        in_event.append(since_onset < hold)
        if len(history) > floor_frames:
            history.pop(0)
            in_event.pop(0)
        since_onset += 1
    return onsets


def _median(h: list[float]) -> float:
    s = sorted(h)
    n = len(s)
    return s[n // 2] if n % 2 == 1 else 0.5 * (s[n // 2 - 1] + s[n // 2])


def _busy(h: list[float], in_event: list[bool]) -> float:
    """BUSY_PERCENTILE of the background frames (knock frames left out); 0 if there are none."""
    s = sorted(e for e, ev in zip(h, in_event) if not ev)
    return s[int(BUSY_PERCENTILE * (len(s) - 1))] if s else 0.0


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
