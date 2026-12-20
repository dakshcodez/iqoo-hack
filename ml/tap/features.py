"""Python port of the on-device tap features (tapfeat-v3).

This must match app/src/main/java/com/gharparakh/tap/TapFeatures.kt exactly: same names,
order and definitions. The parity test (TapFeatureParityTest.kt) checks the Kotlin code
against a fixture this module writes, so a drift between the two fails the build.

Only numpy is needed, so it runs on Kaggle, Colab or a laptop.
"""
from __future__ import annotations

import numpy as np

VERSION = "tapfeat-v4"
BAND_COUNT = 8
MFCC_COUNT = 13
EARLY_MS = 50.0
ENVELOPE_HOP_MS = 2.0
DECAY_DB = 20.0
ROLLOFF = 0.85
DOMINANT_MIN_HZ = 50.0
BAND_LO_HZ = 100.0
BAND_HI_HZ = 16_000.0
MEL_BANDS = 40
MEL_LO_HZ = 20.0
MEL_HI_HZ = 16_000.0
EPS = 1e-12

NAMES = (
    ["peak_dbfs", "rms_dbfs", "decay_ms", "ring_ratio_db", "centroid_hz", "rolloff_hz", "dominant_hz", "zcr_hz"]
    + [f"band{i}" for i in range(BAND_COUNT)]
    + [f"mfcc{i}" for i in range(MFCC_COUNT)]
    + [f"dmfcc{i}" for i in range(MFCC_COUNT)]
    + ["attack_low_db", "attack_centroid_hz", "peak_q", "centroid_shift_oct", "bandwidth_hz", "flatness_db"]
)
V3_ADDED = ["attack_low_db", "attack_centroid_hz", "peak_q", "centroid_shift_oct", "bandwidth_hz", "flatness_db"]
# The few cues the tap-test literature ties to debonding (DECISIONS.md, 2026-12-18). train.py fits
# a small model on these alone, which needs far fewer spots than one on all features.
PHYSICS_FEATURES = ["decay_ms", "dominant_hz", "peak_q", "attack_low_db", "attack_centroid_hz",
                    "centroid_shift_oct", "bandwidth_hz", "flatness_db"]
ATTACK_MS = 20.0
LOW_HZ = 1000.0


def _samples_for(sr: int, ms: float) -> int:
    # Kotlin's roundToInt rounds half up; these values are never exactly .5 in practice.
    return int(np.floor(sr * ms / 1000.0 + 0.5))


def _next_pow2(n: int) -> int:
    p = 1
    while p < n:
        p <<= 1
    return p


def _hann(n: int) -> np.ndarray:
    # Periodic Hann, as Fft.hann in Kotlin.
    return 0.5 - 0.5 * np.cos(2.0 * np.pi * np.arange(n) / n)


def _power(x: np.ndarray, nfft: int) -> np.ndarray:
    w = x.astype(np.float64) * _hann(len(x))
    return np.abs(np.fft.rfft(w, n=nfft)) ** 2


def _db10(e: float) -> float:
    return 10.0 * np.log10(max(e, 1e-20))


def _db20(a: float) -> float:
    return 20.0 * np.log10(max(a, 1e-10))


def hz_to_mel(hz):
    return 2595.0 * np.log10(1.0 + np.asarray(hz) / 700.0)


def mel_to_hz(mel):
    return 700.0 * (10.0 ** (np.asarray(mel) / 2595.0) - 1.0)


_MEL_CACHE: dict[tuple[int, int], np.ndarray] = {}


def _mel_bank(sr: int, nfft: int) -> np.ndarray:
    key = (sr, nfft)
    if key not in _MEL_CACHE:
        bins = nfft // 2 + 1
        f = np.arange(bins) * sr / nfft
        lo, hi = hz_to_mel(MEL_LO_HZ), hz_to_mel(min(MEL_HI_HZ, sr / 2.0))
        pts = mel_to_hz(lo + (hi - lo) * np.arange(MEL_BANDS + 2) / (MEL_BANDS + 1))
        bank = np.zeros((MEL_BANDS, bins))
        for m in range(MEL_BANDS):
            l, c, r = pts[m], pts[m + 1], pts[m + 2]
            up = (f > l) & (f <= c)
            down = (f > c) & (f < r)
            bank[m, up] = (f[up] - l) / (c - l)
            bank[m, down] = (r - f[down]) / (r - c)
        _MEL_CACHE[key] = bank
    return _MEL_CACHE[key]


def mfcc(x: np.ndarray, sr: int) -> np.ndarray:
    nfft = _next_pow2(max(len(x), 2))
    p = _power(x, nfft)
    # Divided by sr * nfft so the mel energies do not depend on the sample rate or the padding.
    log_mel = np.log((_mel_bank(sr, nfft) @ p) / (sr * nfft) + 1e-20)
    m = np.arange(MEL_BANDS)
    out = np.empty(MFCC_COUNT)
    for c in range(MFCC_COUNT):
        s = np.sum(log_mel * np.cos(np.pi * c * (m + 0.5) / MEL_BANDS))
        out[c] = s * (np.sqrt(1.0 / MEL_BANDS) if c == 0 else np.sqrt(2.0 / MEL_BANDS))
    return out


def decay_ms(x: np.ndarray, sr: int) -> float:
    hop = max(1, _samples_for(sr, ENVELOPE_HOP_MS))
    hops = len(x) // hop
    if hops == 0:
        return 0.0
    xx = x[: hops * hop].astype(np.float64)
    env = (xx.reshape(hops, hop) ** 2).sum(axis=1) / hop
    peak = int(np.argmax(env))
    target = env[peak] * 10.0 ** (-DECAY_DB / 10.0)
    end = hops
    below = np.nonzero(env[peak + 1 :] <= target)[0]
    if below.size:
        end = peak + 1 + int(below[0])
    return (end - peak) * hop * 1000.0 / sr


def _spectrum(x: np.ndarray, sr: int):
    nfft = _next_pow2(max(len(x), 2))
    p = _power(x, nfft)
    return p, sr / nfft


def _centroid(p: np.ndarray, bin_hz: float) -> float:
    mag = np.sqrt(p)
    s = float(np.sum(mag))
    return float(np.sum(mag * np.arange(len(p)) * bin_hz) / s) if s > 0 else 0.0


def _dominant_bin(p: np.ndarray, bin_hz: float) -> int:
    min_k = int(np.ceil(DOMINANT_MIN_HZ / bin_hz))
    return min_k + int(np.argmax(p[min_k:]))


def peak_q(p: np.ndarray, bin_hz: float) -> float:
    """Dominant peak frequency over its half-power bandwidth (interpolated between bins)."""
    min_k = int(np.ceil(DOMINANT_MIN_HZ / bin_hz))
    k0 = _dominant_bin(p, bin_hz)
    half = p[k0] / 2.0
    if half <= 0:
        return 0.0
    k = k0
    while k > min_k and p[k - 1] > half:
        k -= 1
    left = float(k - 1) + (half - p[k - 1]) / (p[k] - p[k - 1]) if k > min_k else float(min_k)
    k = k0
    while k < len(p) - 1 and p[k + 1] > half:
        k += 1
    right = float(k) + (p[k] - half) / (p[k] - p[k + 1]) if k < len(p) - 1 else float(len(p) - 1)
    bw = max(right - left, 1.0) * bin_hz
    return k0 * bin_hz / bw


def extract(post_onset: np.ndarray, sr: int) -> np.ndarray:
    """Features of the samples after a tap onset (float, -1..1). Returns a vector in NAMES order."""
    x = np.asarray(post_onset, dtype=np.float32).astype(np.float64)
    if x.size == 0:
        raise ValueError("empty window")
    v = np.zeros(len(NAMES))
    v[0] = _db20(float(np.max(np.abs(x))))
    v[1] = _db10(float(np.mean(x * x)))
    v[2] = decay_ms(x, sr)

    early_end = min(len(x), _samples_for(sr, EARLY_MS))
    early, late = x[:early_end], x[early_end:]
    v[3] = _db10(float(np.sum(late * late)) + EPS) - _db10(float(np.sum(early * early)) + EPS)

    nfft = _next_pow2(len(x))
    p = _power(x, nfft)
    bin_hz = sr / nfft
    freqs = np.arange(len(p)) * bin_hz
    mag = np.sqrt(p)
    total = float(np.sum(p))
    v[4] = float(np.sum(mag * freqs) / np.sum(mag)) if np.sum(mag) > 0 else 0.0
    cum = np.cumsum(p)
    idx = np.nonzero(cum >= ROLLOFF * total)[0]
    v[5] = float(idx[0] * bin_hz) if idx.size else 0.0
    min_k = int(np.ceil(DOMINANT_MIN_HZ / bin_hz))
    v[6] = float((min_k + int(np.argmax(p[min_k:]))) * bin_hz)

    signs = x >= 0
    # Crossings per second, not per sample, so 44.1 kHz and 48 kHz give the same value.
    v[7] = float(np.count_nonzero(signs[1:] != signs[:-1]) * sr / (len(x) - 1)) if len(x) > 1 else 0.0

    hi_edge = min(BAND_HI_HZ, sr / 2.0)
    for b in range(BAND_COUNT):
        lo = BAND_LO_HZ * (hi_edge / BAND_LO_HZ) ** (b / BAND_COUNT)
        hi = BAND_LO_HZ * (hi_edge / BAND_LO_HZ) ** ((b + 1) / BAND_COUNT)
        e = float(np.sum(p[(freqs >= lo) & (freqs < hi)]))
        v[8 + b] = _db10(e / (total + EPS) + EPS)

    m_early = mfcc(early, sr)
    m_late = mfcc(late, sr) if late.size else m_early
    base = 8 + BAND_COUNT
    v[base : base + MFCC_COUNT] = m_early
    v[base + MFCC_COUNT : base + 2 * MFCC_COUNT] = m_late - m_early

    i = base + 2 * MFCC_COUNT
    pa, ba = _spectrum(x[: min(len(x), _samples_for(sr, ATTACK_MS))], sr)
    fa = np.arange(len(pa)) * ba
    low = float(np.sum(pa[(fa >= DOMINANT_MIN_HZ) & (fa < LOW_HZ)]))
    v[i] = _db10(low / (float(np.sum(pa)) + EPS) + EPS)
    v[i + 1] = _centroid(pa, ba)
    v[i + 2] = peak_q(p, bin_hz)
    ce = _centroid(*_spectrum(early, sr))
    cl = _centroid(*_spectrum(late, sr)) if late.size else ce
    v[i + 3] = float(np.log2((cl + 1.0) / (ce + 1.0)))

    mag_sum = float(np.sum(mag))
    if mag_sum > 0.0:
        df = freqs - v[4]
        v[i + 4] = float(np.sqrt(np.sum(mag * df * df) / mag_sum))
    else:
        v[i + 4] = 0.0

    flat_mask = (freqs >= DOMINANT_MIN_HZ) & (freqs < hi_edge)
    flat_p = p[flat_mask] + EPS
    if flat_p.size > 0 and float(np.mean(flat_p)) > 0.0:
        log_geom = float(np.mean(np.log(flat_p)))
        arith = float(np.mean(flat_p))
        v[i + 5] = float(10.0 * (log_geom / np.log(10.0) - np.log10(arith)))
    else:
        v[i + 5] = 0.0
    return v
