"""Choose per-class thresholds, test-time flips and the v4 model on the validation split, then
read the test split once for the chosen candidates.

Input: the per-row probability dumps written by eval_app_thresholds.py --dump (NAME_val.npz and
NAME_test.npz, with plain, left-right and up-down flipped probabilities).

Rules, fixed before any test number was read:
- Clean rows are 'ok' rows from real photos (sources without '+', i.e. not drawn copies). Real
  defects are crack / damp / flaking rows from real photos. Each source counts equally (macro mean),
  so a small set of home photos weighs as much as SDNET. Sources with fewer than 20 rows are left
  out of the means but still listed.
- Per-class thresholds: for each defect class, the lowest threshold on a 0.01 grid from 0.30 to
  0.99 whose macro false-alarm rate on clean val rows is at most --budget (default 1 %, so the three
  classes together stay at or under about 3 %).
- Score: macro recall on real val defects at those thresholds, MBDD2025 left out so models trained
  with and without it are compared on the same footing (MBDD is listed separately).
- Flips (mean of the plain and flipped tiles) are only kept if they add at least 1 point of val
  score, because each flip costs another model run per tile on the phone.
- The winner must beat v3, scored the same way (its own tuned thresholds), on val.

    python -I pick_v4.py --dumps build/v4/dumps --models v3,s_hn,... --out build/v4/pick.json
"""
from __future__ import annotations

import argparse
import json
from pathlib import Path

import numpy as np

CLASSES = ["ok", "crack", "damp", "flaking"]
APP_TH = {"crack": 0.6, "damp": 0.7, "flaking": 0.7}
GRID = np.round(np.arange(0.30, 0.995, 0.01), 2)
MIN_N = 20


def load(path: Path, tta: str):
    z = np.load(path)
    p = z["p"]
    if tta == "lr":
        p = (p + z["p_lr"]) / 2
    elif tta == "lr+ud":
        p = (p + z["p_lr"] + z["p_ud"]) / 3
    return dict(p=p, source=z["source"], label=z["label"])


def groups(d):
    out = {}
    for s, l in sorted(set(zip(d["source"], d["label"]))):
        out[(str(s), str(l))] = np.where((d["source"] == s) & (d["label"] == l))[0]
    return out


def is_real(src: str) -> bool:
    return "+" not in src


def fa_rates(d, th):
    """Per clean source: share of rows with any class at or above its threshold."""
    hit = np.zeros(len(d["p"]), bool)
    for c, t in th.items():
        hit |= d["p"][:, CLASSES.index(c)] >= t
    return {f"{s}:{l}": (len(ix), float(hit[ix].mean())) for (s, l), ix in groups(d).items() if l == "ok"}


def recall_rates(d, th):
    out = {}
    for (s, l), ix in groups(d).items():
        if l != "ok":
            out[f"{s}:{l}"] = (len(ix), float((d["p"][ix, CLASSES.index(l)] >= th[l]).mean()))
    return out


def macro(rates, keep):
    v = [r for k, (n, r) in rates.items() if n >= MIN_N and keep(k)]
    return float(np.mean(v)) if v else float("nan")


def real_ok(k):
    return is_real(k.split(":")[0])


def real_defect_core(k):
    return is_real(k.split(":")[0]) and not k.startswith("mbdd")


def tune(d, budget):
    th = {}
    for c in APP_TH:
        col = d["p"][:, CLASSES.index(c)]
        best = 0.99
        for t in GRID:
            rates = [float((col[ix] >= t).mean()) for (s, l), ix in groups(d).items()
                     if l == "ok" and is_real(s) and len(ix) >= MIN_N]
            if np.mean(rates) <= budget:
                best = float(t)
                break
        th[c] = best
    return th


def summary(d, th):
    fa, rc = fa_rates(d, th), recall_rates(d, th)
    return dict(thresholds=th,
                clean_false_alarm_macro=round(macro(fa, real_ok), 4),
                real_defect_recall_macro=round(macro(rc, real_defect_core), 4),
                mbdd_leakage_recall=round(rc.get("mbdd-leakage:damp", (0, float("nan")))[1], 4),
                lookalike_false_alarm_macro=round(macro(fa, lambda k: not real_ok(k)), 4),
                synthetic_defect_recall_macro=round(macro(rc, lambda k: not is_real(k.split(":")[0])), 4),
                false_alarm={k: dict(n=n, rate=round(r, 4)) for k, (n, r) in fa.items()},
                recall={k: dict(n=n, rate=round(r, 4)) for k, (n, r) in rc.items()})


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--dumps", type=Path, required=True)
    ap.add_argument("--models", required=True)
    ap.add_argument("--budget", type=float, default=0.01)
    ap.add_argument("--out", type=Path, required=True)
    args = ap.parse_args()
    val = {}
    for m in args.models.split(","):
        for tta in ("none", "lr", "lr+ud"):
            d = load(args.dumps / f"{m}_val.npz", tta)
            th = tune(d, args.budget)
            val[(m, tta)] = dict(app=summary(d, APP_TH), tuned=summary(d, th))
            print(f"val {m:14s} flips={tta:6s} app: FA {val[(m, tta)]['app']['clean_false_alarm_macro']:.3f} "
                  f"R {val[(m, tta)]['app']['real_defect_recall_macro']:.3f} | tuned {th}: "
                  f"FA {val[(m, tta)]['tuned']['clean_false_alarm_macro']:.3f} "
                  f"R {val[(m, tta)]['tuned']['real_defect_recall_macro']:.3f} "
                  f"mbdd {val[(m, tta)]['tuned']['mbdd_leakage_recall']:.3f}", flush=True)

    def score(key):
        return val[key]["tuned"]["real_defect_recall_macro"]

    def best_tta(m):
        k = (m, "none")
        for tta in ("lr", "lr+ud"):
            if score((m, tta)) >= score(k) + 0.01:
                k = (m, tta)
        return k

    picks = {m: best_tta(m) for m in args.models.split(",")}
    winner = max((k for m, k in picks.items() if m != "v3"), key=score)
    beats = score(winner) > score(picks["v3"])
    print("val pick per model", {m: k[1] for m, k in picks.items()})
    print("winner on val", winner, round(score(winner), 4), "v3", picks["v3"], round(score(picks["v3"]), 4),
          "beats v3:", beats, flush=True)

    # Test, read once, for v3 and the winner, at the app thresholds and at their val-tuned ones.
    test = {}
    for name, (m, tta) in (("v3", picks["v3"]), ("v4", winner)):
        d = load(args.dumps / f"{m}_test.npz", tta)
        test[name] = dict(model=m, flips=tta, app=summary(d, APP_TH),
                          tuned=summary(d, val[(m, tta)]["tuned"]["thresholds"]))
        # The shipped app runs no flips; also report the winner without them at its own tuned thresholds.
        if tta != "none":
            d0 = load(args.dumps / f"{m}_test.npz", "none")
            test[name]["tuned_no_flips"] = summary(d0, val[(m, "none")]["tuned"]["thresholds"])
    out = dict(rules=__doc__.split("Rules, fixed before any test number was read:")[1].split("    python")[0].strip(),
               budget=args.budget,
               val={f"{m}|{t}": v for (m, t), v in val.items()},
               val_pick={m: k[1] for m, k in picks.items()}, winner=dict(model=winner[0], flips=winner[1]),
               winner_beats_v3_on_val=bool(beats), test=test)
    args.out.write_text(json.dumps(out, indent=2))
    for name, t in test.items():
        for mode in ("app", "tuned"):
            s = t[mode]
            print(f"test {name} ({t['model']}, flips {t['flips']}) {mode} {s['thresholds']}: FA {s['clean_false_alarm_macro']:.3f} "
                  f"R {s['real_defect_recall_macro']:.3f} mbdd {s['mbdd_leakage_recall']:.3f}")


if __name__ == "__main__":
    main()
