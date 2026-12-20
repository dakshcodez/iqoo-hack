"""Systematic multi-model evaluation and export for TapSound (Phase 3.2).

Compares six classifier families under strict physical-tile / spot grouped cross-validation
(StratifiedGroupKFold or LeaveOneGroupOut — never random recording-level splits):

  1. rule-default & rule-calibrated (2-cue physics rule)
  2. logreg-physics (L2 Logistic Regression on 8 physics cues)
  3. logreg-all (L2 Logistic Regression on all 48 tapfeat-v4 features)
  4. svm-rbf (RBF Support Vector Machine with Platt probability calibration)
  5. random-forest (Random Forest, depth-bounded)
  6. gradient-boosting (Gradient Boosted Decision Trees)
  7. mlp-small (Single-hidden-layer 16-unit ReLU Neural Network)

Evaluates on out-of-fold held-out physical spots:
  - Precision, Recall, F1, Accuracy
  - Confusion matrix (TN, FP, FN, TP)
  - ROC-AUC
  - False Positive Rate (FPR) and False Negative Rate (FNR)
  - Uncertain rate & Decided accuracy (at 0.70 / 0.30 thresholds)
  - Per-tap inference latency (ms)

Can run on a real CSV from dataset.py OR with --synth-bench to benchmark the pipeline on
synth_physics.py (explicitly marked SYNTHETIC BENCHMARK, NEVER installed into APK assets).
"""
from __future__ import annotations

import argparse
import datetime as dt
import json
import sys
import time
import warnings
from pathlib import Path

import numpy as np
import pandas as pd
from sklearn.ensemble import GradientBoostingClassifier, RandomForestClassifier
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import confusion_matrix, f1_score, roc_auc_score
from sklearn.model_selection import LeaveOneGroupOut, StratifiedGroupKFold
from sklearn.neural_network import MLPClassifier
from sklearn.preprocessing import StandardScaler
from sklearn.svm import SVC

warnings.filterwarnings("ignore", category=FutureWarning)
warnings.filterwarnings("ignore", category=UserWarning)

sys.path.insert(0, str(Path(__file__).resolve().parent))
import bench_synth  # noqa: E402
import features  # noqa: E402
import train as tap_train  # noqa: E402

HOLLOW_AT, SOLID_AT = 0.70, 0.30


def full_metrics(y: np.ndarray, p: np.ndarray, latency_ms: float) -> dict:
    pred = (p >= 0.5).astype(int)
    tn, fp, fn, tp = confusion_matrix(y, pred, labels=[0, 1]).ravel()
    precision = tp / (tp + fp) if (tp + fp) > 0 else 0.0
    recall = tp / (tp + fn) if (tp + fn) > 0 else 0.0
    f1 = f1_score(y, pred, zero_division=0)
    fpr = fp / (fp + tn) if (fp + tn) > 0 else 0.0
    fnr = fn / (fn + tp) if (fn + tp) > 0 else 0.0
    auc = roc_auc_score(y, p) if len(np.unique(y)) == 2 else float("nan")
    decided = (p >= HOLLOW_AT) | (p <= SOLID_AT)
    dec_acc = float(((p[decided] >= HOLLOW_AT).astype(int) == y[decided]).mean()) if decided.any() else float("nan")
    return dict(
        n=int(len(y)),
        accuracy=float((tp + tn) / len(y)),
        precision=float(precision),
        recall=float(recall),
        f1=float(f1),
        roc_auc=float(auc),
        fpr=float(fpr),
        fnr=float(fnr),
        tn=int(tn),
        fp=int(fp),
        fn=int(fn),
        tp=int(tp),
        uncertain_rate=float(1.0 - decided.mean()),
        decided_accuracy=dec_acc,
        latency_ms=float(latency_ms),
    )


def export_forest(clf: RandomForestClassifier, version: str, out_path: Path) -> None:
    n_trees = len(clf.estimators_)
    lines = [
        f"# Random Forest exported {dt.datetime.now().isoformat(timespec='seconds')}",
        "kind forest",
        "model tap-rf",
        f"version {version}",
        f"features {features.VERSION}",
        "base_score 0.0",
    ]
    for est in clf.estimators_:
        t = est.tree_
        lines.append(f"tree {1.0 / n_trees:.9g}")
        for nid in range(t.node_count):
            left = int(t.children_left[nid])
            right = int(t.children_right[nid])
            if left == right:
                vals = t.value[nid][0]
                prob1 = float(vals[1] / np.sum(vals)) if np.sum(vals) > 0 else 0.0
                lines.append(f"node {nid} leaf {prob1:.9g}")
            else:
                fname = features.NAMES[int(t.feature[nid])]
                thr = float(t.threshold[nid])
                lines.append(f"node {nid} split {fname} {thr:.9g} {left} {right}")
    out_path.write_text("\n".join(lines) + "\n", encoding="utf-8")


def export_mlp(sc: StandardScaler, mlp: MLPClassifier, cols: list[int], version: str, out_path: Path) -> None:
    lines = [
        f"# Small MLP exported {dt.datetime.now().isoformat(timespec='seconds')}",
        "model tap-mlp",
        f"version {version}",
        f"features {features.VERSION}",
    ]
    for i, col in enumerate(cols):
        lines.append(f"input {features.NAMES[col]} {sc.mean_[i]:.9g} {sc.scale_[i]:.9g}")
    w0, b0 = mlp.coefs_[0], mlp.intercepts_[0]  # shape (n_in, n_hidden), (n_hidden,)
    w1, b1 = mlp.coefs_[1], mlp.intercepts_[1]  # shape (n_hidden, 1), (1,)
    for h in range(len(b0)):
        weights = " ".join(f"{w0[i, h]:.9g}" for i in range(w0.shape[0]))
        lines.append(f"hidden {b0[h]:.9g} {weights}")
    out_w = " ".join(f"{w1[h, 0]:.9g}" for h in range(w1.shape[0]))
    lines.append(f"output {b1[0]:.9g} {out_w}")
    out_path.write_text("\n".join(lines) + "\n", encoding="utf-8")


def evaluate_all(df: pd.DataFrame, y: np.ndarray, groups: np.ndarray, split_mode: str, folds: int):
    X = df[features.NAMES].to_numpy(dtype=float)
    phys = [features.NAMES.index(n) for n in features.PHYSICS_FEATURES]
    if split_mode == "loso":
        splits = list(LeaveOneGroupOut().split(X, y, groups))
        split_desc = f"Leave-One-Physical-Spot-Out ({len(splits)} spots)"
    else:
        splits = list(StratifiedGroupKFold(n_splits=folds, shuffle=True, random_state=42).split(X, y, groups))
        split_desc = f"{folds}-fold StratifiedGroupKFold by physical spot"

    model_names = [
        "rule-default",
        "rule-calibrated",
        "logreg-physics",
        "logreg-all",
        "svm-rbf",
        "random-forest",
        "gradient-boosting",
        "mlp-small",
    ]
    oof = {m: np.zeros(len(y)) for m in model_names}
    latencies = {m: 0.0 for m in model_names}
    sample_counts = {m: 0 for m in model_names}

    for tr, te in splits:
        # 1. Default rule
        t0 = time.perf_counter()
        oof["rule-default"][te] = tap_train.rule_p(df.iloc[te], tap_train.RULE_DEFAULT)
        latencies["rule-default"] += (time.perf_counter() - t0) * 1000.0
        sample_counts["rule-default"] += len(te)

        # 2. Calibrated rule
        fitted = tap_train.fit_rule(df.iloc[tr], y[tr]) or tap_train.RULE_DEFAULT
        t0 = time.perf_counter()
        oof["rule-calibrated"][te] = tap_train.rule_p(df.iloc[te], fitted)
        latencies["rule-calibrated"] += (time.perf_counter() - t0) * 1000.0
        sample_counts["rule-calibrated"] += len(te)

        # Standardisers
        sc_all = StandardScaler().fit(X[tr])
        Xtr_s, Xte_s = sc_all.transform(X[tr]), sc_all.transform(X[te])
        sc_phys = StandardScaler().fit(X[tr][:, phys])
        Xtr_p, Xte_p = sc_phys.transform(X[tr][:, phys]), sc_phys.transform(X[te][:, phys])

        # 3. Logistic Regression (physics subset)
        lr_p = LogisticRegression(C=0.5, class_weight="balanced", max_iter=2000).fit(Xtr_p, y[tr])
        t0 = time.perf_counter()
        oof["logreg-physics"][te] = lr_p.predict_proba(Xte_p)[:, 1]
        latencies["logreg-physics"] += (time.perf_counter() - t0) * 1000.0
        sample_counts["logreg-physics"] += len(te)

        # 4. Logistic Regression (all 48 features)
        lr_a = LogisticRegression(C=0.5, class_weight="balanced", max_iter=2000).fit(Xtr_s, y[tr])
        t0 = time.perf_counter()
        oof["logreg-all"][te] = lr_a.predict_proba(Xte_s)[:, 1]
        latencies["logreg-all"] += (time.perf_counter() - t0) * 1000.0
        sample_counts["logreg-all"] += len(te)

        # 5. RBF SVM
        svm = SVC(C=1.0, kernel="rbf", probability=True, class_weight="balanced", random_state=42).fit(Xtr_s, y[tr])
        t0 = time.perf_counter()
        oof["svm-rbf"][te] = svm.predict_proba(Xte_s)[:, 1]
        latencies["svm-rbf"] += (time.perf_counter() - t0) * 1000.0
        sample_counts["svm-rbf"] += len(te)

        # 6. Random Forest
        rf = RandomForestClassifier(
            n_estimators=40, max_depth=5, min_samples_leaf=3, class_weight="balanced", random_state=42
        ).fit(X[tr], y[tr])
        t0 = time.perf_counter()
        oof["random-forest"][te] = rf.predict_proba(X[te])[:, 1]
        latencies["random-forest"] += (time.perf_counter() - t0) * 1000.0
        sample_counts["random-forest"] += len(te)

        # 7. Gradient Boosting
        gb = GradientBoostingClassifier(
            n_estimators=40, max_depth=3, learning_rate=0.08, random_state=42
        ).fit(X[tr], y[tr])
        t0 = time.perf_counter()
        oof["gradient-boosting"][te] = gb.predict_proba(X[te])[:, 1]
        latencies["gradient-boosting"] += (time.perf_counter() - t0) * 1000.0
        sample_counts["gradient-boosting"] += len(te)

        # 8. Small MLP (16 ReLU units)
        mlp = MLPClassifier(
            hidden_layer_sizes=(16,), activation="relu", alpha=0.5, max_iter=600, random_state=42
        ).fit(Xtr_s, y[tr])
        t0 = time.perf_counter()
        oof["mlp-small"][te] = mlp.predict_proba(Xte_s)[:, 1]
        latencies["mlp-small"] += (time.perf_counter() - t0) * 1000.0
        sample_counts["mlp-small"] += len(te)

    results = {
        m: full_metrics(y, oof[m], latencies[m] / max(sample_counts[m], 1))
        for m in model_names
    }
    return results, split_desc


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("table", nargs="?", type=Path, help="CSV from dataset.py (omit when using --synth-bench)")
    ap.add_argument("--synth-bench", action="store_true", help="Run on synth_physics.py benchmark (labelled SYNTHETIC)")
    ap.add_argument("--out", type=Path, required=True)
    ap.add_argument("--folds", type=int, default=5)
    ap.add_argument("--split", choices=["kfold", "loso"], default="kfold")
    ap.add_argument("--spots-per-class", type=int, default=40)
    args = ap.parse_args()

    if args.synth_bench:
        rng = np.random.default_rng(20261220)
        X, y, groups_int, tools, conds = bench_synth.feature_table(rng, args.spots_per_class, taps=8)
        df = pd.DataFrame(X, columns=features.NAMES)
        df["label"] = np.where(y == 1, "hollow", "solid")
        df["spot"] = [f"spot_{g:03d}" for g in groups_int]
        df["tool"] = tools
        df["surface"] = conds
        groups = np.array([f"{lab}:spot_{g:03d}" for lab, g in zip(df["label"], groups_int)])
        header_note = "SYNTHETIC PHYSICS BENCHMARK ONLY (ml/tap/synth_physics.py). NOT REAL TILE ACCURACY; NO SYNTHETIC MODEL IS SHIPPED."
    else:
        if args.table is None:
            sys.exit("Provide a CSV table or --synth-bench")
        df = pd.read_csv(args.table)
        y = (df["label"] == "hollow").astype(int).to_numpy()
        groups = (df["label"] + ":" + df["spot"].astype(str)).to_numpy()
        header_note = f"Measured on recorded dataset: {args.table}"

    results, split_desc = evaluate_all(df, y, groups, args.split, args.folds)
    args.out.mkdir(parents=True, exist_ok=True)

    # Export candidate model files only when evaluated on real recordings (never from --synth-bench).
    version = dt.date.today().strftime("%Y%m%d")
    X = df[features.NAMES].to_numpy(dtype=float)
    if not args.synth_bench:
        rf_full = RandomForestClassifier(
            n_estimators=40, max_depth=5, min_samples_leaf=3, class_weight="balanced", random_state=42
        ).fit(X, y)
        export_forest(rf_full, version, args.out / "tap-tree.txt")
        sc_full = StandardScaler().fit(X)
        mlp_full = MLPClassifier(
            hidden_layer_sizes=(16,), activation="relu", alpha=0.5, max_iter=600, random_state=42
        ).fit(sc_full.transform(X), y)
        export_mlp(sc_full, mlp_full, list(range(len(features.NAMES))), version, args.out / "tap-mlp.txt")

    best_name = max(results.items(), key=lambda kv: kv[1]["f1"])[0]
    lines = [
        f"## TapSound Multi-Model Comparison ({dt.date.today().isoformat()}, {features.VERSION})",
        "",
        f"> **{header_note}**",
        "",
        f"- Samples: {len(y)} taps ({int((y == 0).sum())} solid, {int(y.sum())} hollow) across {len(np.unique(groups))} physical spots.",
        f"- Validation split: {split_desc} (zero recording-level leakage).",
        f"- Best held-out F1 model: `{best_name}` (F1 = {results[best_name]['f1']:.3f}, ROC-AUC = {results[best_name]['roc_auc']:.3f}).",
        "",
        "| Model | Accuracy | Precision | Recall | F1 | ROC-AUC | FPR | FNR | TN / FP / FN / TP | Uncertain | Decided Acc | Latency/tap |",
        "| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |",
    ]
    for name, m in results.items():
        cm = f"{m['tn']} / {m['fp']} / {m['fn']} / {m['tp']}"
        lines.append(
            f"| {name} | {m['accuracy']:.3f} | {m['precision']:.3f} | {m['recall']:.3f} | "
            f"{m['f1']:.3f} | {m['roc_auc']:.3f} | {m['fpr']:.3f} | {m['fnr']:.3f} | {cm} | "
            f"{m['uncertain_rate']:.3f} | {m['decided_accuracy']:.3f} | {m['latency_ms']:.4f} ms |"
        )
    report_text = "\n".join(lines) + "\n"
    (args.out / "comparison_report.md").write_text(report_text, encoding="utf-8")
    (args.out / "comparison_metrics.json").write_text(json.dumps(results, indent=2), encoding="utf-8")
    print(report_text)


if __name__ == "__main__":
    main()
