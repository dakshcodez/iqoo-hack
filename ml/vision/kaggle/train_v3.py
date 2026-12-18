# GharParakh v3 patch set, built on Kaggle so no photo has to cross the laptop's connection.
# Sources (all attached as Kaggle inputs): METU, SDNET2018, Roboflow mould, Poly Haven (our CC0
# upload), BD3 (IISc Bangalore phone photos), DataCluster Labs Indian-home photos (CC0).
import glob, os, shutil, subprocess, sys, zipfile, time
I = "/kaggle/input"
t0 = time.time()
for d in sorted(glob.glob(f"{I}/*")) + sorted(glob.glob(f"{I}/*/*")):
    print(d)
def find_dir(pred, label):
    for root, dirs, files in os.walk(I):
        if pred(root, dirs, files):
            print(label, "->", root); return root
    raise SystemExit(f"not found: {label}")
S = "/kaggle/working/src"
T = find_dir(lambda r, d, f: "harvest_rooms.py" in f, "tools")
shutil.copytree(T, S, dirs_exist_ok=True)
metu = find_dir(lambda r, d, f: "Positive" in d and "Negative" in d, "metu")
sd_root = find_dir(lambda r, d, f: any(x.lower().startswith("wall") for x in d) and any(x.lower().startswith("deck") for x in d), "sdnet")
# Rebuild the original SDNET layout (W/CW, W/UW, D/CD ...) that make_patches.py expects.
SD = "/kaggle/working/sdnet"
for cat, name in (("W", "wall"), ("D", "deck"), ("P", "pave")):
    top = next(os.path.join(sd_root, x) for x in os.listdir(sd_root) if x.lower().startswith(name))
    subs = os.listdir(top); print(top, subs)
    crack = next(x for x in subs if x.lower().startswith("crack") or x.upper() == "C" + cat)
    unc = next(x for x in subs if x != crack)
    os.makedirs(f"{SD}/{cat}", exist_ok=True)
    os.symlink(os.path.join(top, crack), f"{SD}/{cat}/C{cat}")
    os.symlink(os.path.join(top, unc), f"{SD}/{cat}/U{cat}")
mould = find_dir(lambda r, d, f: {"train", "valid", "test"} <= set(d) and os.path.isdir(os.path.join(r, "train", "mold")), "mould")
tex = find_dir(lambda r, d, f: os.path.basename(r) == "diff1k", "textures")
scenes = find_dir(lambda r, d, f: os.path.basename(r) == "indoor" and any(x.endswith(".jpg") for x in f), "scenes")
bd3 = find_dir(lambda r, d, f: {"plain", "algae", "peeling"} <= set(d), "bd3")
OUT = "/tmp/p3"
def run(args):
    print(">>", " ".join(args), f"t={time.time()-t0:.0f}s", flush=True)
    subprocess.run([sys.executable, *args], check=True)
run([f"{S}/make_patches.py", "--metu", metu, "--sdnet", SD, "--textures", tex, "--scenes", scenes,
     "--out", OUT, "--workers", "4", "--folders", f"mould={mould}=mold:damp,pest:ok"])
run([f"{S}/add_real_sets.py", "--out", OUT, "--block", "12", "--set",
     f"bd3={bd3}=plain:ok,major_crack:crack,minor_crack:crack,algae:damp,peeling:flaking,spalling:flaking"])
srcs = []
for slug, name in [("kitchen-full-image-dataset", "dcl-kitchen"), ("doors-doors", "dcl-doors"),
                   ("window-image-dataset-parts-of-house", "dcl-windows"), ("furniture-detection-sofa-dataset", "dcl-sofa"),
                   ("table-image-dataset-indoor-object-detection", "dcl-table"),
                   ("indoor-residential-layouts-and-room-interiors", "hd-rooms")]:
    hits = [p for p in glob.glob(f"{I}/**/{slug}", recursive=True) if os.path.isdir(p)]
    d = hits[0] if hits else None
    if d: srcs += ["--src", f"{name}={d}"]
    else: print("MISSING", slug)
run([f"{S}/harvest_rooms.py", "--seg", f"{S}/scene_seg_ade32.tflite", "--out", OUT, "--append-manifest",
     "--per-image", "4", "--max-images", "1200", "--synth", "0.35", *srcs])
for p in glob.glob(f"{OUT}/sheet_*.jpg"):
    shutil.copy(p, "/kaggle/working/")
print("patches done", f"t={time.time()-t0:.0f}s", flush=True)

import tensorflow as tf
print("tf", tf.__version__, "gpus", tf.config.list_physical_devices("GPU"), flush=True)
OUT_P = OUT
OUT = "/kaggle/working/v3"
T = S
def run(args):
    print(">>", " ".join(args), f"t={time.time()-t0:.0f}s", flush=True)
    subprocess.run([sys.executable, *args], check=True)
run([f"{T}/train_surface_classifier.py", "--patches", OUT_P, "--out", OUT, "--classes", "ok,crack,damp,flaking",
     "--init-from", f"{T}/surface_v2_backbone.npz", "--head-epochs", "1", "--fine-epochs", "8", "--fine-unfreeze", "1.0",
     "--batch", "128",
     "--oversample", "mould=3", "--oversample", "bd3-algae=3", "--oversample", "bd3-peeling=3",
     "--oversample", "bd3-spalling=3", "--oversample", "bd3-plain=3",
     "--oversample", "bd3-major_crack=2", "--oversample", "bd3-minor_crack=2"])
run([f"{T}/eval_app_thresholds.py", "--patches", OUT_P, "--out", f"{OUT}/eval_app_thresholds.json",
     "--model", f"v2={T}/surface_v2.tflite=ok,crack,damp", "--model", f"v3={OUT}/surface_mnv3s_fp16.tflite"])
os.remove(f"{OUT}/surface_mnv3s.keras") if False else None
print("done", os.listdir(OUT), f"t={time.time()-t0:.0f}s")
