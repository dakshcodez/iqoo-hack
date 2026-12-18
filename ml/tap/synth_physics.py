"""Physically motivated synthetic taps and room noise, for stress-testing the TapSound pipeline.

NOT tile data. Every parameter range below is our reading of the coin-tap and impact-echo
literature (see DECISIONS.md, 2026-12-18), not a measurement. Use it to find where the onset
detector, the gates and the features break, and to check that the fit pipeline runs. Never
report a number from it as accuracy, and never ship a model fitted on it.

Model of one tap
----------------
    microphone = mic_highpass( reverb( force_pulse(tool, contact) * modal_response(spot) ) ) + noise

* modal_response: a sum of exponentially damped sines (one per vibration mode).
  - solid (fully bedded) tile: the bed clamps the tile, so the response is short and heavily
    damped (tau 1.5 to 8 ms), with modes from about 1.5 to 7 kHz.
  - hollow (debonded) tile: the tile over the void vibrates as a plate in flexure: lower modes
    (about 250 Hz to 2.2 kHz), lightly damped (tau 8 to 60 ms), with overtones at clamped-plate
    ratios (about 2.04, 3.0, 3.7 times the fundamental).
  - The ranges overlap on purpose (a small or partial void is in between), so the benchmark is
    not trivially separable.
* force_pulse: half-sine contact force. A coin is hard (contact 0.08 to 0.35 ms, broadband, plus
  the coin's own short ring), a knuckle is soft (1.5 to 4 ms, mostly below 1 kHz, plus a flesh
  thud), a rubber mallet is in between (0.8 to 2.5 ms). Over a void the surface is less stiff, so
  the same tool stays in contact longer (Cawley and Adams, the coin-tap mechanism): x1.2 to 1.8.
* reverb: exponentially decaying noise, RT60 0.2 to 0.8 s, direct-to-reverberant ratio 6 to 20 dB
  (the phone is held within about 30 cm of the tap).
* mic_highpass: phone microphones roll off below 80 to 200 Hz.
* noise: fan (mains-harmonic hum + broadband), traffic (brown noise with slow swells and horns),
  speech-like babble (glottal pulse trains through formant filters, syllable envelopes), and
  handling noise (swelling low rumble).
"""
from __future__ import annotations

from dataclasses import dataclass

import numpy as np
from scipy import signal as sps

TOOLS = ("coin", "knuckle", "mallet")
NOISES = ("quiet", "fan", "traffic", "speech")


@dataclass
class Spot:
    hollow: bool
    freqs: np.ndarray  # Hz, one per mode
    taus: np.ndarray  # s
    amps: np.ndarray
    contact_factor: float  # how much longer the contact lasts here than on a hard surface
    reverb_rt60: float
    drr_db: float


def make_spot(rng: np.random.Generator, hollow: bool) -> Spot:
    if hollow:
        f0 = np.exp(rng.uniform(np.log(250), np.log(2200)))
        ratios = np.array([1.0, 2.04, 3.0, 3.66]) * rng.uniform(0.95, 1.05, 4)
        tau0 = np.exp(rng.uniform(np.log(0.008), np.log(0.060)))
        taus = tau0 / ratios ** rng.uniform(0.3, 0.7)  # higher modes die faster
        amps = np.array([1.0, 0.5, 0.3, 0.2]) * rng.uniform(0.5, 1.5, 4)
        contact = rng.uniform(1.2, 1.8)
    else:
        f0 = np.exp(rng.uniform(np.log(1500), np.log(7000)))
        ratios = np.array([1.0, 1.5, 2.2]) * rng.uniform(0.9, 1.1, 3)
        tau0 = np.exp(rng.uniform(np.log(0.0015), np.log(0.008)))
        taus = tau0 / ratios ** rng.uniform(0.2, 0.5)
        amps = np.array([1.0, 0.6, 0.4]) * rng.uniform(0.5, 1.5, 3)
        contact = 1.0
    return Spot(hollow, f0 * ratios, taus, amps, contact,
                reverb_rt60=rng.uniform(0.2, 0.8), drr_db=rng.uniform(6, 20))


def force_pulse(sr: int, rng: np.random.Generator, tool: str, contact_factor: float) -> np.ndarray:
    """Contact force of one tap, normalised to unit peak."""
    tc = {"coin": rng.uniform(0.08e-3, 0.35e-3), "knuckle": rng.uniform(1.5e-3, 4e-3),
          "mallet": rng.uniform(0.8e-3, 2.5e-3)}[tool] * contact_factor
    n = max(2, int(round(tc * sr)))
    pulse = np.sin(np.pi * np.arange(n) / n)
    return pulse / pulse.max()


def tool_sound(sr: int, rng: np.random.Generator, tool: str) -> np.ndarray:
    """The tool's own sound: a coin rings briefly, a knuckle adds a dull thud of flesh."""
    n = int(sr * 0.03)
    t = np.arange(n) / sr
    if tool == "coin":
        f = rng.uniform(5000, 12000)
        f = min(f, 0.45 * sr)
        return 0.15 * np.exp(-t / rng.uniform(0.001, 0.004)) * np.sin(2 * np.pi * f * t)
    if tool == "knuckle":
        return 0.3 * np.exp(-t / rng.uniform(0.003, 0.008)) * np.sin(2 * np.pi * rng.uniform(120, 250) * t)
    return np.zeros(n)


def modal_response(sr: int, rng: np.random.Generator, spot: Spot, seconds: float = 0.4) -> np.ndarray:
    n = int(sr * seconds)
    t = np.arange(n) / sr
    out = np.zeros(n)
    for f, tau, a in zip(spot.freqs, spot.taus, spot.amps):
        if f >= 0.48 * sr:
            continue
        # Each tap lands a little differently: small changes of mode weight, pitch and damping.
        ff = f * rng.uniform(0.98, 1.02)
        tt = tau * rng.uniform(0.85, 1.15)
        aa = a * rng.uniform(0.7, 1.3)
        out += aa * np.exp(-t / tt) * np.sin(2 * np.pi * ff * t + rng.uniform(0, 2 * np.pi))
    return out


def reverb(sr: int, rng: np.random.Generator, x: np.ndarray, rt60: float, drr_db: float) -> np.ndarray:
    n = int(sr * rt60)
    t = np.arange(n) / sr
    ir = rng.normal(0, 1, n) * np.exp(-6.91 * t / rt60)
    ir[: int(sr * 0.003)] = 0  # first reflections arrive a few ms after the direct sound
    wet = sps.fftconvolve(x, ir)[: len(x)]
    e_dry, e_wet = np.sum(x * x), np.sum(wet * wet) + 1e-20
    wet *= np.sqrt(e_dry / e_wet) * 10 ** (-drr_db / 20)
    return x + wet


def mic_highpass(sr: int, x: np.ndarray, cutoff: float) -> np.ndarray:
    sos = sps.butter(2, cutoff, btype="highpass", fs=sr, output="sos")
    return sps.sosfilt(sos, x)


def tap(sr: int, rng: np.random.Generator, spot: Spot, tool: str, level: float) -> np.ndarray:
    """One tap as the microphone hears it, before noise. Peak about [level]."""
    resp = modal_response(sr, rng, spot)
    force = force_pulse(sr, rng, tool, spot.contact_factor)
    x = np.convolve(resp, force)[: len(resp)]
    ts = tool_sound(sr, rng, tool)
    x /= np.max(np.abs(x)) + 1e-12
    x[: len(ts)] += ts
    x = reverb(sr, rng, x, spot.reverb_rt60, spot.drr_db)
    return level * x / (np.max(np.abs(x)) + 1e-12)


# ---------------------------------------------------------------- noise


def _pink(rng: np.random.Generator, n: int) -> np.ndarray:
    w = np.fft.rfft(rng.normal(0, 1, n))
    f = np.arange(len(w))
    w[1:] /= np.sqrt(f[1:])
    w[0] = 0
    x = np.fft.irfft(w, n)
    return x / (np.std(x) + 1e-12)


def _brown(rng: np.random.Generator, n: int) -> np.ndarray:
    w = np.fft.rfft(rng.normal(0, 1, n))
    f = np.arange(len(w))
    w[1:] /= f[1:]
    w[0] = 0
    x = np.fft.irfft(w, n)
    return x / (np.std(x) + 1e-12)


def fan(sr: int, rng: np.random.Generator, n: int) -> np.ndarray:
    t = np.arange(n) / sr
    mains = rng.choice([50.0, 100.0])
    hum = sum(np.sin(2 * np.pi * mains * k * t + rng.uniform(0, 6.28)) / k for k in range(1, 6))
    blade = 1 + 0.2 * np.sin(2 * np.pi * rng.uniform(8, 20) * t)  # blade-pass flutter
    x = 0.5 * hum / np.std(hum) + blade * _pink(rng, n)
    return x / np.std(x)


def traffic(sr: int, rng: np.random.Generator, n: int) -> np.ndarray:
    t = np.arange(n) / sr
    x = _brown(rng, n) + 0.3 * _pink(rng, n)
    swell = 1 + 0.8 * np.clip(np.sin(2 * np.pi * rng.uniform(0.05, 0.2) * t + rng.uniform(0, 6.28)), 0, None)
    x *= swell
    # Horns: a few seconds-long harmonic tones with soft attacks.
    for _ in range(int(n / sr / 15) + 1):
        start = rng.integers(0, max(1, n - sr))
        dur = int(sr * rng.uniform(0.3, 1.2))
        tt = np.arange(dur) / sr
        f = rng.uniform(300, 500)
        env = np.minimum(1, tt / 0.03) * np.minimum(1, (dur / sr - tt) / 0.05)
        horn = env * sum(np.sin(2 * np.pi * f * k * tt) / k for k in range(1, 5))
        x[start : start + dur] += 2.0 * horn[: n - start]
    return x / np.std(x)


def speech(sr: int, rng: np.random.Generator, n: int) -> np.ndarray:
    """Speech-like babble: voiced syllables (pulse train through three formants) and pauses."""
    out = np.zeros(n)
    i = int(sr * rng.uniform(0, 0.3))
    while i < n:
        dur = int(sr * rng.uniform(0.08, 0.3))
        f0 = rng.uniform(90, 250)
        tt = np.arange(dur) / sr
        phase = np.cumsum(np.full(dur, f0 / sr))
        src = (np.diff(np.floor(phase), prepend=0) > 0).astype(float)
        src += 0.05 * rng.normal(0, 1, dur)  # breath and fricatives
        y = np.zeros(dur)
        for fc, bw in ((rng.uniform(300, 900), 80), (rng.uniform(900, 2500), 120), (rng.uniform(2300, 3500), 200)):
            b, a = sps.iirpeak(fc, fc / bw, fs=sr)
            y += sps.lfilter(b, a, src)
        rise = rng.uniform(0.01, 0.05)  # syllables swell over 10 to 50 ms; plosives are faster
        if rng.random() < 0.2:
            rise = rng.uniform(0.002, 0.008)
        env = np.minimum(1, tt / rise) * np.exp(-np.maximum(0, tt - rise) / rng.uniform(0.05, 0.2))
        out[i : i + dur] += (env * y * rng.uniform(0.4, 1.0))[: n - i]
        i += dur + int(sr * rng.exponential(0.12))
    return out / (np.std(out) + 1e-12)


def handling(sr: int, rng: np.random.Generator, amp: float) -> np.ndarray:
    """Low rumble that swells over 15 to 45 ms and fades: fingers or a palm moving on the phone."""
    rise = rng.uniform(0.015, 0.045)
    dur = rng.uniform(0.08, 0.2)
    n = int(sr * (rise + dur))
    t = np.arange(n) / sr
    sos = sps.butter(2, rng.uniform(150, 500), btype="lowpass", fs=sr, output="sos")
    low = sps.sosfilt(sos, rng.normal(0, 1, n))
    low /= np.max(np.abs(low)) + 1e-9
    env = np.where(t < rise, 0.5 - 0.5 * np.cos(np.pi * t / rise), np.exp(-(t - rise) / (dur / 3)))
    return amp * env * low


def background(sr: int, rng: np.random.Generator, kind: str, n: int, dbfs: float) -> np.ndarray:
    """Background of [kind] at an RMS of [dbfs], plus the mic's own hiss at about -75 dBFS."""
    hiss = rng.normal(0, 10 ** (-75 / 20), n)
    if kind == "quiet":
        return hiss
    gen = {"fan": fan, "traffic": traffic, "speech": speech}[kind]
    return hiss + gen(sr, rng, n) * 10 ** (dbfs / 20)


def finish(sr: int, rng: np.random.Generator, x: np.ndarray) -> np.ndarray:
    """Mic high-pass, then the PCM16 converter: clip at full scale and quantise."""
    x = mic_highpass(sr, x, rng.uniform(80, 200))
    x = np.clip(x, -1.0, 32767 / 32768)
    return (np.round(x * 32768) / 32768).astype(np.float32)


def stream(sr: int, rng: np.random.Generator, spot: Spot | None, tool: str, n_taps: int, noise: str,
           noise_dbfs: float, tap_dbfs: tuple[float, float] = (-30, -8), handling_events: int = 0,
           spacing: float = 1.0, lead: float = 1.5):
    """A recording: [lead] s of background, then taps about [spacing] s apart (and handling noise).
    Returns (audio, true tap onsets, true handling onsets, tap peak levels in dBFS)."""
    events = ["tap"] * n_taps + ["handling"] * handling_events
    rng.shuffle(events)
    n = int(sr * (lead + len(events) * spacing + 1.0))
    x = background(sr, rng, noise, n, noise_dbfs)
    taps, handles, levels = [], [], []
    for i, kind in enumerate(events):
        at = int(sr * (lead + i * spacing + rng.uniform(-0.15, 0.15)))
        if kind == "tap":
            level_db = rng.uniform(*tap_dbfs)
            s = tap(sr, rng, spot, tool, 10 ** (level_db / 20))
            taps.append(at)
            levels.append(level_db)
        else:
            s = handling(sr, rng, 10 ** (rng.uniform(-30, -12) / 20))
            handles.append(at)
        end = min(n, at + len(s))
        x[at:end] += s[: end - at]
    return finish(sr, rng, x), taps, handles, levels
