# GharParakh v4 surface-model experiments, run on Kaggle with internet off.
# 1. Rebuild the v3 patch set (same scripts and seeds, so the same splits) and add MBDD2025
#    'leakage' crops as real damp.
# 2. Score the shipped v3 model on the val and test rows (plain and flipped), and on every 'ok'
#    training row to find hard negatives: clean tiles on which v3 draws a box at the app's thresholds.
# 3. Train the variants of GROUP and score each the same way. Per-class thresholds, flips and the
#    final pick are chosen afterwards on the val dumps (ml/vision/pick_v4.py); test is read once.
# GROUP "small" and "large" ran as two notebooks at the same time (gharparakh-v4-small, -large).
import glob, os, shutil, subprocess, sys, time
GROUP = "small"
I = "/kaggle/input"
t0 = time.time()
def find_dir(pred, label):
    for root, dirs, files in os.walk(I):
        if pred(root, dirs, files):
            print(label, "->", root); return root
    raise SystemExit(f"not found: {label}")
def run(args, check=True):
    print(">>", " ".join(args), f"t={time.time()-t0:.0f}s", flush=True)
    return subprocess.run([sys.executable, *args], check=check).returncode
S = "/kaggle/working/src"
T = find_dir(lambda r, d, f: "add_box_crops.py" in f, "tools")
shutil.copytree(T, S, dirs_exist_ok=True)

# ---------------------------------------------------------------- 1. patches (as v3, plus MBDD2025)
metu = find_dir(lambda r, d, f: "Positive" in d and "Negative" in d, "metu")
sd_root = find_dir(lambda r, d, f: any(x.lower().startswith("wall") for x in d) and any(x.lower().startswith("deck") for x in d), "sdnet")
SD = "/kaggle/working/sdnet"
for cat, name in (("W", "wall"), ("D", "deck"), ("P", "pave")):
    top = next(os.path.join(sd_root, x) for x in os.listdir(sd_root) if x.lower().startswith(name))
    subs = os.listdir(top)
    crack = next(x for x in subs if x.lower().startswith("crack") or x.upper() == "C" + cat)
    unc = next(x for x in subs if x != crack)
    os.makedirs(f"{SD}/{cat}", exist_ok=True)
    os.symlink(os.path.join(top, crack), f"{SD}/{cat}/C{cat}")
    os.symlink(os.path.join(top, unc), f"{SD}/{cat}/U{cat}")
mould = find_dir(lambda r, d, f: {"train", "valid", "test"} <= set(d) and os.path.isdir(os.path.join(r, "train", "mold")), "mould")
tex = find_dir(lambda r, d, f: os.path.basename(r) == "diff1k", "textures")
scenes = find_dir(lambda r, d, f: os.path.basename(r) == "indoor" and any(x.endswith(".jpg") for x in f), "scenes")
bd3 = find_dir(lambda r, d, f: {"plain", "algae", "peeling"} <= set(d), "bd3")
mb_ann = find_dir(lambda r, d, f: os.path.basename(r) == "Annotations" and any(x.endswith(".xml") for x in f), "mbdd annotations")
mb_img = find_dir(lambda r, d, f: os.path.basename(r) == "JPEGImages", "mbdd images")
P = "/tmp/p4"
run([f"{S}/make_patches.py", "--metu", metu, "--sdnet", SD, "--textures", tex, "--scenes", scenes,
     "--out", P, "--workers", "4", "--folders", f"mould={mould}=mold:damp,pest:ok"])
run([f"{S}/add_real_sets.py", "--out", P, "--block", "12", "--set",
     f"bd3={bd3}=plain:ok,major_crack:crack,minor_crack:crack,algae:damp,peeling:flaking,spalling:flaking"])
srcs = []
for slug, name in [("kitchen-full-image-dataset", "dcl-kitchen"), ("doors-doors", "dcl-doors"),
                   ("window-image-dataset-parts-of-house", "dcl-windows"), ("furniture-detection-sofa-dataset", "dcl-sofa"),
                   ("table-image-dataset-indoor-object-detection", "dcl-table"),
                   ("indoor-residential-layouts-and-room-interiors", "hd-rooms")]:
    hits = [p for p in glob.glob(f"{I}/**/{slug}", recursive=True) if os.path.isdir(p)]
    if hits: srcs += ["--src", f"{name}={hits[0]}"]
    else: print("MISSING", slug)
run([f"{S}/harvest_rooms.py", "--seg", f"{S}/scene_seg_ade32.tflite", "--out", P, "--append-manifest",
     "--per-image", "4", "--max-images", "1200", "--synth", "0.35", *srcs])
run([f"{S}/add_box_crops.py", "--out", P, "--block", "50", "--set", f"mbdd={mb_ann}={mb_img}=leakage:damp"])
print("patches done", f"t={time.time()-t0:.0f}s", flush=True)

# ---------------------------------------------------------------- 2. v3 scores and hard negatives
OUT = "/kaggle/working/v4"
D = f"{OUT}/dumps"
os.makedirs(D, exist_ok=True)
shutil.copy(f"{P}/manifest.csv", f"{OUT}/manifest.csv")
V3 = f"{S}/surface_v3.tflite"
def score(name, tfl):
    for split in ("val", "test"):
        run([f"{S}/eval_app_thresholds.py", "--patches", P, "--split", split, "--max-per-source", "0",
             "--model", f"{name}={tfl}", "--dump", D, "--out", f"{D}/{name}_{split}.json"], check=False)
score("v3", V3)
run([f"{S}/eval_app_thresholds.py", "--patches", P, "--split", "train", "--labels", "ok", "--max-per-source", "0",
     "--no-flips", "--model", f"v3={V3}", "--dump", f"{OUT}/mine"])
import numpy as np
z = np.load(f"{OUT}/mine/v3_train.npz")
th = np.array([9.0, 0.6, 0.7, 0.7])          # ok never fires; crack 0.6, damp 0.7, flaking 0.7
fired = (z["p"] >= th).any(1)
HN = f"{OUT}/hard_negatives_v3.txt"
with open(HN, "w") as f:
    f.write("\n".join(z["path"][fired]))
from collections import Counter
print("hard negatives", int(fired.sum()), "of", len(fired), Counter(z["source"][fired]).most_common(12), flush=True)

# ---------------------------------------------------------------- 3. variants
import tensorflow as tf
print("tf", tf.__version__, "gpus", tf.config.list_physical_devices("GPU"), flush=True)
OVERS = ["--oversample", "mould=3", "--oversample", "bd3-algae=3", "--oversample", "bd3-peeling=3",
         "--oversample", "bd3-spalling=3", "--oversample", "bd3-plain=3",
         "--oversample", "bd3-major_crack=2", "--oversample", "bd3-minor_crack=2"]
V3_RECIPE = ["--init-from", f"{S}/surface_v2_backbone.npz", "--head-epochs", "1", "--fine-epochs", "8",
             "--fine-unfreeze", "1.0", "--batch", "128", *OVERS]
LARGE = ["--arch", "large", "--init-from", f"{S}/mnv3l_imagenet_backbone.npz", "--head-epochs", "1",
         "--fine-epochs", "8", "--fine-unfreeze", "1.0", "--batch", "128", *OVERS]
HNx3 = ["--hard-neg", f"{HN}=3"]
NO_MBDD = ["--exclude-source", "mbdd-leakage"]
VARIANTS = {
    "small": {
        "s_hn": V3_RECIPE + HNx3 + NO_MBDD,
        "s_hn_ls": V3_RECIPE + HNx3 + NO_MBDD + ["--loss", "ls"],
        "s_hn_ls_mbdd": V3_RECIPE + HNx3 + ["--loss", "ls"],
        "s_hn_focal": V3_RECIPE + HNx3 + NO_MBDD + ["--loss", "focal"],
        "s_ft_hn_ls": ["--init-model", f"{S}/surface_v3.keras", "--fine-epochs", "3", "--fine-unfreeze", "1.0",
                       "--lr", "1e-4", "--batch", "128", *OVERS, *HNx3, *NO_MBDD, "--loss", "ls"],
    },
    "large": {
        "l_hn_ls": LARGE + HNx3 + NO_MBDD + ["--loss", "ls"],
        "l_hn_ls_mbdd": LARGE + HNx3 + ["--loss", "ls"],
    },
}[GROUP]
for name, extra in VARIANTS.items():
    out = f"{OUT}/{name}"
    rc = run([f"{S}/train_surface_classifier.py", "--patches", P, "--out", out, "--classes", "ok,crack,damp,flaking",
              "--tflite-name", "model_fp16.tflite", *extra], check=False)
    if rc == 0:
        score(name, f"{out}/model_fp16.tflite")
    print("variant", name, "rc", rc, f"t={time.time()-t0:.0f}s", flush=True)
print("done", f"t={time.time()-t0:.0f}s")
