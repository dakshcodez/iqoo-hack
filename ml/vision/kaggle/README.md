# Kaggle notebook for the surface model

`train_v3.py` is the script that built the v3 patch set and trained `surface-mnv3s` v3 on a Kaggle GPU (notebook `gharparakh-v3-train-b`, internet off). It attaches the datasets listed in `train_v3.kernel-metadata.json`, so no photo has to be downloaded to a laptop:

- `gharparakh-tools`: a private upload of our own files: `make_patches.py`, `add_real_sets.py`, `harvest_rooms.py`, `train_surface_classifier.py`, `eval_app_thresholds.py`, the app's `scene_seg_ade32.tflite`, the v2 model (`surface_v2.tflite`) and its backbone weights as `surface_v2_backbone.npz` (plain arrays, so they load in any Keras version).
- `gharparakh-polyhaven`: a private upload of the CC0 Poly Haven textures and room panoramas.
- Public sets: METU, SDNET2018, Roboflow mould, BD3, DataCluster Labs Indian-home photos and Indian Residential Layouts (licences in `docs/licenses.md`).

To rerun:
1. Copy both files into one folder, renaming the metadata file to `kernel-metadata.json`.
2. Change the `id` to your own Kaggle user.
3. Run `kaggle kernels push -p <folder>`.

The outputs are the model, `model_card.json` and `eval_app_thresholds.json`.

Raw photos and the 100k-patch set stay off git (CLAUDE.md: large datasets stay outside git; several licences also require attribution we give in docs rather than redistributing copies).
