"""Synthetic stress test of the TapSound pipeline (onset detector, gates, features).

    python bench_synth.py --out build/bench.md [--quick]

Uses synth_physics.py, which is a physical sketch, not tile data. The numbers this prints show
where the pipeline breaks and whether a change helps on the same synthetic set. They are NOT
accuracy, must be labelled synthetic wherever they are written down, and no model fitted here
may ship (CLAUDE.md rule 1).

Parts:
  1. Noise only: onsets per minute from fan, traffic and speech-like noise at several levels,
     raw and after the knock and clip gates (what would reach a spot result).
  2. Taps in noise: missed knocks, extra detections, and real knocks wrongly rejected by the gates.
  3. Features: per-feature AUC for solid against hollow over spots of three tools, two sample
     rates and four noise kinds; and by-spot cross-validated accuracy of the default rule and
     logistic models, including training on one tool and testing on another.
"""
from __future__ import annotations

import argparse
import sys
import warnings
from pathlib import Path

import numpy as np
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import roc_auc_score
from sklearn.model_selection import GroupKFold
from sklearn.preprocessing import StandardScaler

# scikit-learn 1.10 renamed C to alpha = 1 / C; C still works and keeps older versions working.
warnings.filterwarnings("ignore", message=".*C. was deprecated.*", category=FutureWarning)

sys.path.insert(0, str(Path(__file__).resolve().parent))
import dataset  # noqa: E402
import features  # noqa: E402
import onset  # noqa: E402
import synth_physics as sp  # noqa: E402

NOISE_LEVELS = {"fan": (-55, -45, -35), "traffic": (-55, -45, -35), "speech": (-50, -40, -30)}
MATCH_EARLY_MS, MATCH_LATE_MS = 5.0, 20.0


def match(onsets: list[int], truth: list[int], sr: int) -> tuple[list[tuple[int, int]], int, int]:
    """Pairs (truth, onset) within the match window; returns pairs, missed truth count, extra onsets."""
    lo, hi = int(sr * MATCH_EARLY_MS / 1000), int(sr * MATCH_LATE_MS / 1000)
    used = set()
    pairs = []
    for t in truth:
        cands = [o for o in onsets if t - lo <= o <= t + hi and o not in used]
        if cands:
            used.add(cands[0])
            pairs.append((t, cands[0]))
    return pairs, len(truth) - len(pairs), len(onsets) - len(used)


def gate(post: np.ndarray, sr: int) -> str:
    if dataset.is_clipped(post):
        return "clipped"
    if not onset.is_knock(post, sr):
        return "not_knock"
    return "ok"


def noise_only(rng, sr: int, seconds: float) -> list[str]:
    lines = ["### 1. Noise only (no taps)", "",
             f"{seconds:.0f} s per row at {sr} Hz. 'Raw' counts every onset; 'counted' is what passes the clip "
             "and knock gates and would enter a spot result.", "",
             "| Noise | Level (dBFS RMS) | Raw onsets / min | Counted / min |", "| --- | --- | --- | --- |"]
    n = int(sr * seconds)
    for kind, levels in NOISE_LEVELS.items():
        for lvl in levels:
            x = sp.finish(sr, rng, sp.background(sr, rng, kind, n, lvl))
            ons = onset.detect_onsets(x, sr)
            counted = sum(gate(post, sr) == "ok" for _, post in onset.cut_windows(x, sr, ons))
            lines.append(f"| {kind} | {lvl} | {len(ons) * 60 / seconds:.1f} | {counted * 60 / seconds:.1f} |")
    return lines


SNR_BINS = ((6, 12), (12, 18), (18, 24), (24, 36))


def taps_in_noise(rng, sr: int, spots: int, taps: int) -> list[str]:
    lines = ["", "### 2. Taps in noise", "",
             f"{spots} spots per row (half hollow), {taps} taps each, 3 handling-noise events per spot. Each tap's "
             "peak is 6 to 36 dB above the background RMS (quiet room: -30 to -8 dBFS). Missed: a knock with no onset "
             "within -5..+20 ms, shown per tap-peak-to-noise bin. Extra: onsets that match no knock (handling noise "
             "included). Gated: real knocks the clip or knock gate threw away. Handling passed: handling events "
             "that got through both gates.", "",
             "| Noise | Level | Tool | Knocks | Missed (all) | Missed at 6-12 / 12-18 / 18-24 / 24-36 dB | Extra onsets "
             "| Knocks gated (clip / not knock) | Handling passed |",
             "| --- | --- | --- | --- | --- | --- | --- | --- | --- |"]
    for kind, lvl in [("quiet", -90), ("fan", -50), ("fan", -38), ("traffic", -50), ("traffic", -38),
                      ("speech", -45), ("speech", -35)]:
        for tool in sp.TOOLS:
            tot = missed = extra = clip = notk = h_tot = h_pass = 0
            bins_tot = [0] * len(SNR_BINS)
            bins_miss = [0] * len(SNR_BINS)
            for s in range(spots):
                spot = sp.make_spot(rng, hollow=s % 2 == 1)
                rng_lv = (-30, -8) if kind == "quiet" else (lvl + 6, min(-3, lvl + 36))
                x, truth, handles, levels = sp.stream(sr, rng, spot, tool, taps, kind, lvl, tap_dbfs=rng_lv,
                                                      handling_events=3)
                ons = onset.detect_onsets(x, sr)
                pairs, m, e = match(ons, truth, sr)
                tot += len(truth)
                missed += m
                extra += e
                found = {t for t, _ in pairs}
                if kind != "quiet":
                    for t, lv in zip(truth, levels):
                        for i, (a, b) in enumerate(SNR_BINS):
                            if a <= lv - lvl < b:
                                bins_tot[i] += 1
                                bins_miss[i] += t not in found
                win = dict(onset.cut_windows(x, sr, [o for _, o in pairs]))
                for _, o in pairs:
                    if o in win:
                        g = gate(win[o], sr)
                        clip += g == "clipped"
                        notk += g == "not_knock"
                hp, _, _ = match(ons, handles, sr)
                h_tot += len(handles)
                hwin = dict(onset.cut_windows(x, sr, [o for _, o in hp]))
                h_pass += sum(gate(hwin[o], sr) == "ok" for _, o in hp if o in hwin)
            per_bin = " / ".join(f"{m}/{t}" for m, t in zip(bins_miss, bins_tot)) if kind != "quiet" else "-"
            lines.append(f"| {kind} | {lvl if kind != 'quiet' else '-'} | {tool} | {tot} | {missed} | {per_bin} | {extra} | "
                         f"{clip} / {notk} | {h_pass} of {h_tot} |")
    return lines


def feature_table(rng, spots_per_class: int, taps: int):
    """Feature rows for many synthetic spots: varied tool, noise kind and level, sample rate."""
    rows, y, groups, tools, conds = [], [], [], [], []
    g = 0
    for hollow in (False, True):
        for _ in range(spots_per_class):
            spot = sp.make_spot(rng, hollow)
            tool = sp.TOOLS[g % 3]
            sr = (48_000, 44_100)[(g // 3) % 2]
            kind = sp.NOISES[(g // 6) % 4]
            lvl = {"quiet": -90, "fan": rng.uniform(-55, -38), "traffic": rng.uniform(-55, -38),
                   "speech": rng.uniform(-50, -35)}[kind]
            x, truth, _, _ = sp.stream(sr, rng, spot, tool, taps, kind, lvl)
            pairs, _, _ = match(onset.detect_onsets(x, sr), truth, sr)
            win = dict(onset.cut_windows(x, sr, [o for _, o in pairs]))
            for _, o in pairs:
                if o not in win or gate(win[o], sr) != "ok":
                    continue
                rows.append(features.extract(win[o], sr))
                y.append(int(hollow))
                groups.append(g)
                tools.append(tool)
                conds.append(kind)
            g += 1
    return np.array(rows), np.array(y), np.array(groups), np.array(tools), np.array(conds)


RULE_DEFAULT = dict(decay_mid_ms=25.0, decay_scale_ms=8.0, dominant_mid_hz=1500.0,
                    dominant_scale_octaves=0.75, dominant_weight=0.5)


def rule_p(X: np.ndarray) -> np.ndarray:
    d = X[:, features.NAMES.index("decay_ms")]
    f = np.maximum(X[:, features.NAMES.index("dominant_hz")], 1.0)
    z = (d - RULE_DEFAULT["decay_mid_ms"]) / RULE_DEFAULT["decay_scale_ms"] + \
        RULE_DEFAULT["dominant_weight"] * np.log2(RULE_DEFAULT["dominant_mid_hz"] / f) / RULE_DEFAULT["dominant_scale_octaves"]
    return 1 / (1 + np.exp(-z))


def cv_logreg(X, y, groups, cols, folds=5) -> float:
    idx = [features.NAMES.index(c) for c in cols]
    Xs = X[:, idx]
    correct = 0
    for tr, te in GroupKFold(n_splits=folds).split(Xs, y, groups):
        sc = StandardScaler().fit(Xs[tr])
        m = LogisticRegression(C=0.5, class_weight="balanced", max_iter=3000).fit(sc.transform(Xs[tr]), y[tr])
        correct += int(((m.predict_proba(sc.transform(Xs[te]))[:, 1] >= 0.5) == y[te]).sum())
    return correct / len(y)


def spot_acc(p: np.ndarray, y: np.ndarray, groups: np.ndarray) -> float:
    ok = [(np.median(p[groups == g]) >= 0.5) == y[groups == g][0] for g in np.unique(groups)]
    return float(np.mean(ok))


def features_part(rng, spots_per_class: int, taps: int) -> list[str]:
    X, y, groups, tools, conds = feature_table(rng, spots_per_class, taps)
    lines = ["", "### 3. Feature separability", "",
             f"{len(np.unique(groups))} spots ({spots_per_class} per class), {len(y)} taps after the gates, "
             "tools coin / knuckle / mallet, 48 and 44.1 kHz, quiet / fan / traffic / speech noise. "
             "AUC is per tap, direction-free (max of AUC and 1 - AUC); 0.5 means no information.", "",
             "| Feature | AUC (all) | AUC coin | AUC knuckle | AUC mallet |", "| --- | --- | --- | --- | --- |"]
    aucs = []
    for i, name in enumerate(features.NAMES):
        def auc(mask):
            if len(set(y[mask])) < 2:
                return float("nan")
            a = roc_auc_score(y[mask], X[mask, i])
            return max(a, 1 - a)
        row = [auc(np.ones_like(y, bool))] + [auc(tools == t) for t in sp.TOOLS]
        aucs.append((row[0], name, row))
    for _, name, row in sorted(aucs, reverse=True):
        lines.append(f"| {name} | " + " | ".join(f"{v:.3f}" for v in row) + " |")

    lines += ["", "By-spot 5-fold cross-validation (GroupKFold, no spot in train and test):", "",
              "| Model | Tap accuracy | Spot accuracy (median p) |", "| --- | --- | --- |"]
    p = rule_p(X)
    lines.append(f"| rule, default thresholds | {((p >= 0.5) == y).mean():.3f} | {spot_acc(p, y, groups):.3f} |")
    sets = {"logreg, decay + dominant": ["decay_ms", "dominant_hz"],
            "logreg, all features": list(features.NAMES)}
    v3 = getattr(features, "V3_ADDED", [])
    if v3:
        sets["logreg, all features without the tapfeat-v3 additions"] = [n for n in features.NAMES if n not in v3]
    extra = [n for n in features.NAMES if n in getattr(features, "PHYSICS_FEATURES", [])]
    if extra:
        sets["logreg, physics features only"] = extra
    for name, cols in sets.items():
        lines.append(f"| {name} | {cv_logreg(X, y, groups, cols):.3f} | - |")

    lines += ["", "Train on one tool, test on another (logreg, all features; taps):", "",
              "| Train | Test | Accuracy |", "| --- | --- | --- |"]
    for a in sp.TOOLS:
        for b in sp.TOOLS:
            if a == b:
                continue
            tr, te = tools == a, tools == b
            sc = StandardScaler().fit(X[tr])
            m = LogisticRegression(C=0.5, class_weight="balanced", max_iter=3000).fit(sc.transform(X[tr]), y[tr])
            acc = ((m.predict_proba(sc.transform(X[te]))[:, 1] >= 0.5) == y[te]).mean()
            lines.append(f"| {a} | {b} | {acc:.3f} |")
    return lines


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--out", type=Path)
    ap.add_argument("--seed", type=int, default=11)
    ap.add_argument("--quick", action="store_true")
    ap.add_argument("--parts", default="123")
    ap.add_argument("--onset", type=Path, help="compare: an older onset.py to use instead of this folder's")
    args = ap.parse_args()
    if args.onset:
        import importlib.util
        global onset
        spec = importlib.util.spec_from_file_location("onset_alt", args.onset)
        onset = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(onset)
    sys.stdout.reconfigure(line_buffering=True)
    q = args.quick
    lines = [f"## Synthetic TapSound benchmark (features {features.VERSION}, seed {args.seed})", "",
             "SYNTHETIC SIGNALS ONLY (ml/tap/synth_physics.py). Not accuracy; no real tile was tapped.", ""]
    if "1" in args.parts:
        lines += noise_only(np.random.default_rng(args.seed), 48_000, 20.0 if q else 60.0)
    if "2" in args.parts:
        lines += taps_in_noise(np.random.default_rng(args.seed + 1), 48_000, 4 if q else 8, 10 if q else 15)
    if "3" in args.parts:
        lines += features_part(np.random.default_rng(args.seed + 2), 24 if q else 60, 6 if q else 8)
    text = "\n".join(lines) + "\n"
    print(text)
    if args.out:
        args.out.parent.mkdir(parents=True, exist_ok=True)
        args.out.write_text(text, encoding="utf-8")


if __name__ == "__main__":
    main()
