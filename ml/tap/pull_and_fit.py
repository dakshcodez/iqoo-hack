"""One command from labelled taps on the phone to fitted TapSound files in the app's assets.

    python ml/tap/pull_and_fit.py --serial <adb serial>

Steps:
  1. Checks that ml/tap/features.py and TapFeatures.kt compute the same feature version.
  2. adb pull of the collection-mode folder (TapCollector.kt):
         /sdcard/Android/data/com.gharparakh/files/tapdata/<yyyyMMdd-HHmmss>-<model>/
             manifest.csv, <label>_<spot>_<NNNN>.wav (one per tap)
     into ml/tap/build/fit-<time>/pulled/ (git-ignored: room audio never goes into git).
  3. dataset.py: one feature row per tap; clipped taps and handling noise are dropped as in the app.
  4. train.py --split loso: leave-one-spot-out evaluation of the default rule, the fitted rule and
     the logistic model, and final files fitted on all taps.
  5. Copies the fitted rule to app/src/main/assets/models/tap-rule.txt. The better of the two
     logistic models (physics features only, or all features) is copied as tap-logreg.txt only if
     it did at least as well as the fitted rule on held-out spots (--install auto); otherwise any
     older tap-logreg.txt is removed, because the app prefers it over the rule.

Rebuild and install the APK afterwards, and copy report.md into docs/validation.md with the
recording conditions. Use --from-dir to skip adb and fit a folder already on the laptop, and
--install none to look at the numbers without touching assets.
"""
from __future__ import annotations

import argparse
import datetime as dt
import json
import os
import re
import shutil
import subprocess
import sys
from collections import Counter
from pathlib import Path

HERE = Path(__file__).resolve().parent
REPO = HERE.parent.parent
sys.path.insert(0, str(HERE))
import features  # noqa: E402

PHONE_DIR = "/sdcard/Android/data/com.gharparakh/files/tapdata"
ASSETS = REPO / "app/src/main/assets/models"
KOTLIN_FEATURES = REPO / "app/src/main/java/com/gharparakh/tap/TapFeatures.kt"
WINDOWS_ADB = Path(os.path.expandvars(r"%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe"))


def fail(msg: str) -> None:
    sys.exit(f"pull_and_fit: {msg}")


def check_feature_version() -> None:
    m = re.search(r'const val VERSION = "([^"]+)"', KOTLIN_FEATURES.read_text(encoding="utf-8"))
    if not m:
        fail(f"could not find VERSION in {KOTLIN_FEATURES}")
    if m.group(1) != features.VERSION:
        fail(f"feature versions differ: app {m.group(1)}, ml/tap/features.py {features.VERSION}")
    print(f"feature version {features.VERSION} matches the app")


def find_adb(arg: str | None) -> str:
    for cand in (arg, os.environ.get("ADB")):
        if cand:
            return cand
    if WINDOWS_ADB.exists():
        return str(WINDOWS_ADB)
    found = shutil.which("adb")
    if not found:
        fail("adb not found: pass --adb or set ADB")
    return found


def pull(adb: str, serial: str | None, dest: Path) -> None:
    env = dict(os.environ, MSYS_NO_PATHCONV="1")  # Git Bash must not rewrite /sdcard/...
    base = [adb] + (["-s", serial] if serial else [])
    devices = subprocess.run(base + ["get-state"], capture_output=True, text=True, env=env)
    if devices.returncode != 0:
        fail(f"no phone ({devices.stderr.strip()}). Check `adb devices -l` and pass --serial")
    dest.mkdir(parents=True, exist_ok=True)
    print(f"pulling {PHONE_DIR} -> {dest}")
    try:
        r = subprocess.run(base + ["pull", PHONE_DIR, str(dest)], env=env, timeout=600)
    except subprocess.TimeoutExpired:
        fail("adb pull hung for 10 min. Unplug and replug the phone, accept the USB debugging prompt, retry")
    if r.returncode != 0:
        fail("adb pull failed (adb's message is above).\n"
             "  'does not exist': no taps collected yet (long-press the model label on Tap test to start).\n"
             "  'connect failed' or a hang: the phone refused the adb connection. Unlock it, replug the cable,\n"
             "  run `adb kill-server`, accept the USB debugging prompt, and retry.\n"
             "  Fallback: copy Android/data/com.gharparakh/files/tapdata with a file manager and use --from-dir.")


def summarise_manifests(root: Path) -> None:
    import csv

    manifests = sorted(root.rglob("manifest.csv"))
    if not manifests:
        fail(f"no manifest.csv under {root}: nothing was collected")
    taps = Counter()
    for m in manifests:
        with open(m, newline="", encoding="utf-8") as f:
            for row in csv.DictReader(f):
                taps[(row["label"], row["spot"])] += 1
    print(f"{len(manifests)} collection session(s); saved taps per spot (before the clip and knock checks):")
    for (label, spot), n in sorted(taps.items()):
        print(f"  {label:6s} {spot:8s} {n}")
    per_class = Counter(label for label, _ in taps)
    if per_class["solid"] < 2 or per_class["hollow"] < 2:
        fail(f"need at least 2 spots of each label for a by-spot evaluation, have {dict(per_class)}")


def run(args: list[str]) -> None:
    print("$ " + " ".join(args))
    if subprocess.run(args).returncode != 0:
        fail(f"{Path(args[1]).name} failed")


def install(model_dir: Path, mode: str) -> None:
    metrics = json.loads((model_dir / "metrics.json").read_text(encoding="utf-8"))
    rule_text = (model_dir / "tap-rule.txt").read_text(encoding="utf-8")
    rule_ok = "calibrated true" in rule_text
    acc = {k: v["accuracy"] for k, v in metrics.items()}
    print("\nleave-one-spot-out accuracy (p >= 0.5, every tap of a spot scored by a model that never saw the spot):")
    for k, v in acc.items():
        print(f"  {k:16s} {v:.3f}   uncertain rate {metrics[k]['uncertain_rate']:.3f}")
    if mode == "none":
        print("\n--install none: assets untouched")
        return
    ASSETS.mkdir(parents=True, exist_ok=True)
    if rule_ok:
        shutil.copyfile(model_dir / "tap-rule.txt", ASSETS / "tap-rule.txt")
        print(f"installed {ASSETS / 'tap-rule.txt'}")
    else:
        print("rule calibration failed (longer decay did not mean hollow on this data): tap-rule.txt NOT installed")
    # The physics-only model wins ties: fewer weights to get wrong on spots it has not seen.
    best = "logreg-physics" if acc.get("logreg-physics", -1.0) >= acc["logreg"] else "logreg"
    logreg_ok = mode == "both" or (mode == "auto" and acc[best] >= acc["rule-calibrated"])
    target = ASSETS / "tap-logreg.txt"
    if logreg_ok:
        shutil.copyfile(model_dir / f"tap-{best}.txt", target)
        print(f"installed {target} ({best})")
    else:
        why = "--install rule" if mode == "rule" else \
            f"{best} {acc[best]:.3f} < fitted rule {acc['rule-calibrated']:.3f} on held-out spots"
        print(f"logistic model NOT installed ({why})")
        if target.exists():
            target.unlink()
            print(f"removed the older {target}, so the app runs the fitted rule")


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--serial", default=os.environ.get("ANDROID_SERIAL"),
                    help="adb serial of the phone (default: $ANDROID_SERIAL, or the only phone connected)")
    ap.add_argument("--adb", help="path to adb (default: $ADB, the Android SDK's adb, or adb on PATH)")
    ap.add_argument("--from-dir", type=Path, help="fit a folder already on the laptop instead of pulling")
    ap.add_argument("--work", type=Path, help="working folder (default ml/tap/build/fit-<time>)")
    ap.add_argument("--install", choices=["auto", "rule", "both", "none"], default="auto")
    args = ap.parse_args()

    sys.stdout.reconfigure(line_buffering=True)  # keep our lines in order with the child scripts
    check_feature_version()
    work = args.work or HERE / "build" / f"fit-{dt.datetime.now():%Y%m%d-%H%M%S}"
    work.mkdir(parents=True, exist_ok=True)
    if args.from_dir:
        data = args.from_dir
    else:
        data = work / "pulled"
        pull(find_adb(args.adb), args.serial, data)
    summarise_manifests(data)

    table = work / "tap_features.csv"
    model_dir = work / "model"
    py = sys.executable
    run([py, str(HERE / "dataset.py"), str(data), "-o", str(table)])
    run([py, str(HERE / "train.py"), str(table), "--out", str(model_dir), "--split", "loso"])
    install(model_dir, args.install)
    print(f"\nreport: {model_dir / 'report.md'} (copy it into docs/validation.md with the recording conditions)")
    if args.install != "none":
        print("next: rebuild and install the app, e.g.  ./gradlew installDebug")


if __name__ == "__main__":
    main()
