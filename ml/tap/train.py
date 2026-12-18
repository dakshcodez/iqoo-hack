"""Train and evaluate the TapSound classifiers on a feature table from dataset.py.

Evaluation is always split BY SPOT (StratifiedGroupKFold, or leave one spot out with --split
loso), never by tap, so taps from one spot never sit on both sides of a split (CLAUDE.md, ARCHITECTURE.md 5.1).

It evaluates four models on the same folds:
  * rule-default:    RuleClassifier with its uncalibrated default thresholds (what the app ships first)
  * rule-calibrated: the same rule with thresholds fitted on the training folds
  * logreg-physics:  L2 logistic regression on the few features the tap-test literature ties to
                     debonding (features.PHYSICS_FEATURES); with few spots it overfits far less
  * logreg:          L2 logistic regression on all features

and writes:
  * <out>/tap-logreg.txt  model file the app loads (LogisticTapClassifier.parse)
  * <out>/tap-logreg-physics.txt  the same format, physics features only
  * <out>/tap-rule.txt    calibrated rule thresholds (RuleClassifier.Params.parse)
  * <out>/report.md       metrics to copy into docs/validation.md, with the data summary
  * <out>/metrics.json    the out-of-fold metrics per model, for pull_and_fit.py

    python train.py build/tap_features.csv --out build/tap_model
"""
from __future__ import annotations

import argparse
import json
import datetime as dt
import sys
import warnings
from pathlib import Path

import numpy as np
import pandas as pd
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import confusion_matrix
from sklearn.model_selection import LeaveOneGroupOut, StratifiedGroupKFold
from sklearn.preprocessing import StandardScaler

sys.path.insert(0, str(Path(__file__).resolve().parent))
import features  # noqa: E402

# scikit-learn 1.10 renamed C to alpha = 1 / C; C still works and keeps older versions working.
warnings.filterwarnings("ignore", message=".*C. was deprecated.*", category=FutureWarning)

HOLLOW_AT, SOLID_AT = 0.70, 0.30
RULE_DEFAULT = dict(decay_mid_ms=25.0, decay_scale_ms=8.0, dominant_mid_hz=1500.0,
                    dominant_scale_octaves=0.75, dominant_weight=0.5)


def sigmoid(z):
    return 1.0 / (1.0 + np.exp(-z))


def rule_p(df: pd.DataFrame, p: dict) -> np.ndarray:
    decay = (df["decay_ms"].to_numpy() - p["decay_mid_ms"]) / p["decay_scale_ms"]
    dom = np.maximum(df["dominant_hz"].to_numpy(), 1.0)
    freq = p["dominant_weight"] * np.log2(p["dominant_mid_hz"] / dom) / p["dominant_scale_octaves"]
    return sigmoid(decay + freq)


def fit_rule(df: pd.DataFrame, y: np.ndarray) -> dict | None:
    """Fit z = a + b*decay - c*log2(f) and map it onto RuleClassifier.Params (mid freq fixed at 1500 Hz)."""
    X = np.column_stack([df["decay_ms"], -np.log2(np.maximum(df["dominant_hz"], 1.0))])
    m = LogisticRegression(C=1.0, class_weight="balanced").fit(X, y)
    a, (b, c) = m.intercept_[0], m.coef_[0]
    if b <= 0:
        return None  # longer decay did not mean more hollow on this data: keep the default and say so
    mid_hz = 1500.0
    scale = 1.0 / b
    # Rule: z = (decay - mid)/scale + c*(log2(mid_hz) - log2(f)), so a = -mid/scale + c*log2(mid_hz).
    return dict(decay_mid_ms=float(scale * (c * np.log2(mid_hz) - a)), decay_scale_ms=float(scale),
                dominant_mid_hz=mid_hz, dominant_scale_octaves=1.0, dominant_weight=float(c))


def metrics(y: np.ndarray, p: np.ndarray) -> dict:
    pred = (p >= 0.5).astype(int)
    tn, fp, fn, tp = confusion_matrix(y, pred, labels=[0, 1]).ravel()
    decided = (p >= HOLLOW_AT) | (p <= SOLID_AT)
    dec_pred = (p[decided] >= HOLLOW_AT).astype(int)
    return dict(
        n=len(y), accuracy=(tp + tn) / len(y),
        precision=tp / (tp + fp) if tp + fp else float("nan"),
        recall=tp / (tp + fn) if tp + fn else float("nan"),
        tn=int(tn), fp=int(fp), fn=int(fn), tp=int(tp),
        uncertain_rate=1.0 - decided.mean(),
        decided_accuracy=(dec_pred == y[decided]).mean() if decided.any() else float("nan"),
    )


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("table", type=Path)
    ap.add_argument("--out", type=Path, required=True)
    ap.add_argument("--folds", type=int, default=5)
    ap.add_argument("--split", choices=["kfold", "loso"], default="kfold",
                    help="kfold: StratifiedGroupKFold by spot; loso: leave one spot out (best for few spots)")
    ap.add_argument("--C", type=float, default=0.5, help="inverse L2 strength for logreg")
    ap.add_argument("--version", default=dt.date.today().strftime("%Y%m%d"))
    args = ap.parse_args()

    df = pd.read_csv(args.table)
    bad = set(df["features_version"]) - {features.VERSION}
    if bad:
        sys.exit(f"table has features {bad}, this code is {features.VERSION}: rebuild it with dataset.py")
    y = (df["label"] == "hollow").astype(int).to_numpy()
    groups = (df["label"] + ":" + df["spot"].astype(str)).to_numpy()
    X = df[features.NAMES].to_numpy(dtype=float)
    n_spots = {lab: df.loc[df.label == lab, "spot"].nunique() for lab in ("solid", "hollow")}
    folds = min(args.folds, n_spots["solid"], n_spots["hollow"])
    if folds < 2:
        sys.exit(f"need at least 2 spots per class for a by-spot split, have {n_spots}")

    if args.split == "loso":
        splits = list(LeaveOneGroupOut().split(X, y, groups))
        split_text = f"leave one spot out ({len(splits)} folds; each test fold is one spot no model saw)"
    else:
        splits = list(StratifiedGroupKFold(n_splits=folds, shuffle=True, random_state=0).split(X, y, groups))
        split_text = f"{folds}-fold StratifiedGroupKFold by spot (no spot in both train and test)"

    oof = {k: np.zeros(len(y)) for k in ("rule-default", "rule-calibrated", "logreg-physics", "logreg")}
    phys = [features.NAMES.index(n) for n in features.PHYSICS_FEATURES]
    rule_notes = []
    for tr, te in splits:
        oof["rule-default"][te] = rule_p(df.iloc[te], RULE_DEFAULT)
        fitted = fit_rule(df.iloc[tr], y[tr])
        if fitted is None:
            rule_notes.append("a fold's fit gave non-positive decay weight; default rule used in that fold")
        oof["rule-calibrated"][te] = rule_p(df.iloc[te], fitted or RULE_DEFAULT)
        sc = StandardScaler().fit(X[tr])
        lr = LogisticRegression(C=args.C, class_weight="balanced", max_iter=2000).fit(sc.transform(X[tr]), y[tr])
        oof["logreg"][te] = lr.predict_proba(sc.transform(X[te]))[:, 1]
        scp = StandardScaler().fit(X[tr][:, phys])
        lrp = LogisticRegression(C=args.C, class_weight="balanced", max_iter=2000).fit(scp.transform(X[tr][:, phys]), y[tr])
        oof["logreg-physics"][te] = lrp.predict_proba(scp.transform(X[te][:, phys]))[:, 1]

    args.out.mkdir(parents=True, exist_ok=True)

    # Final models on all data.
    for file, model, cols in (("tap-logreg.txt", "tap-logreg", list(range(len(features.NAMES)))),
                              ("tap-logreg-physics.txt", "tap-logreg-physics", phys)):
        sc = StandardScaler().fit(X[:, cols])
        lr = LogisticRegression(C=args.C, class_weight="balanced", max_iter=2000).fit(sc.transform(X[:, cols]), y)
        with open(args.out / file, "w", encoding="utf-8") as f:
            f.write(f"# trained {dt.datetime.now().isoformat(timespec='seconds')} on {len(y)} taps, "
                    f"{n_spots['solid']} solid spots, {n_spots['hollow']} hollow spots\n")
            f.write(f"model {model}\nversion {args.version}\nfeatures {features.VERSION}\n")
            f.write(f"bias {lr.intercept_[0]:.9g}\n")
            for c, mean, std, wgt in zip(cols, sc.mean_, sc.scale_, lr.coef_[0]):
                f.write(f"feature {features.NAMES[c]} {mean:.9g} {std:.9g} {wgt:.9g}\n")
    rule = fit_rule(df, y)
    with open(args.out / "tap-rule.txt", "w", encoding="utf-8") as f:
        if rule is None:
            f.write("# calibration failed: decay did not increase with hollowness on this data\n")
            rule = RULE_DEFAULT
        else:
            f.write(f"# calibrated on {len(y)} taps\ncalibrated true\n")
        for k, v in rule.items():
            f.write(f"{k} {v:.9g}\n")

    lines = [
        f"## TapSound classifier evaluation ({dt.date.today().isoformat()})",
        "",
        f"- Data: {len(y)} taps; {int((y == 0).sum())} solid from {n_spots['solid']} spots, "
        f"{int(y.sum())} hollow from {n_spots['hollow']} spots.",
        f"- Surfaces: {', '.join(sorted(df['surface'].astype(str).unique()))}. "
        f"Tools: {', '.join(sorted(df['tool'].astype(str).unique()))}.",
        f"- Split: {split_text}.",
        f"- Decision rule: Hollow at p >= {HOLLOW_AT}, Solid at p <= {SOLID_AT}, otherwise Uncertain.",
        "",
        "| Model | Accuracy (p>=0.5) | Precision (hollow) | Recall (hollow) | TN | FP | FN | TP | Uncertain rate | Accuracy when decided |",
        "| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |",
    ]
    for name, p in oof.items():
        m = metrics(y, p)
        lines.append(f"| {name} | {m['accuracy']:.3f} | {m['precision']:.3f} | {m['recall']:.3f} | {m['tn']} | {m['fp']} | "
                     f"{m['fn']} | {m['tp']} | {m['uncertain_rate']:.3f} | {m['decided_accuracy']:.3f} |")
    lines += [""] + [f"- Note: {n}" for n in sorted(set(rule_notes))]
    lines += [
        "",
        "Per spot, out of fold (share of the spot's taps on the right side of p = 0.5; "
        "verdict is the spot's median p with the app's 0.70 / 0.30 rule):",
        "",
        "| Spot | Label | Taps | " + " | ".join(f"{k} acc | {k} verdict" for k in oof) + " |",
        "| --- | --- | --- | " + " | ".join("--- | ---" for _ in oof) + " |",
    ]
    for g in sorted(set(groups), key=lambda s: (s.split(":")[0], s.split(":", 1)[1])):
        idx = groups == g
        label, spot = g.split(":", 1)
        cells = []
        for p in oof.values():
            acc = ((p[idx] >= 0.5).astype(int) == y[idx]).mean()
            med = float(np.median(p[idx]))
            verdict = "Hollow" if med >= HOLLOW_AT else "Solid" if med <= SOLID_AT else "Uncertain"
            cells.append(f"{acc:.2f} | {verdict} ({med:.2f})")
        lines.append(f"| {spot} | {label} | {int(idx.sum())} | " + " | ".join(cells) + " |")
    (args.out / "report.md").write_text("\n".join(lines) + "\n", encoding="utf-8")
    (args.out / "metrics.json").write_text(json.dumps(
        {name: {k: (None if isinstance(v, float) and np.isnan(v) else float(v)) for k, v in metrics(y, p).items()}
         for name, p in oof.items()}, indent=2), encoding="utf-8")
    print("\n".join(lines))


if __name__ == "__main__":
    main()
