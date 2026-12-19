# Licences and attribution

Every library, model and dataset we use, with its licence and where it came from. Add a row **before** using something new. Avoid AGPL and "research only" terms (CLAUDE.md rule 7).

## Libraries

| Library | Version | Licence | Used for |
| --- | --- | --- | --- |
| AndroidX (Core, Activity, Lifecycle, Navigation, Room, CameraX, Biometric) | see `gradle/libs.versions.toml` | Apache-2.0 | App framework, storage, camera, biometric prompt |
| Jetpack Compose and Material 3 | BOM 2026.12.00 | Apache-2.0 | UI |
| Material Icons Extended (`androidx.compose.material:material-icons-extended`) | BOM 2026.12.00 | Apache-2.0 | Room, tool, verdict and severity icons. R8 strips the icons the app does not use |
| Kotlin standard library, kotlinx.coroutines, kotlinx.serialization | 2.5.0 / 1.11.0 / 1.13.0 | Apache-2.0 | Language, concurrency, JSON |
| ZXing core | 3.5.4 | Apache-2.0 | QR room tags and report hash QR |
| Plus Jakarta Sans (font) | variable, from google/fonts | SIL OFL 1.1 (licence shipped at `assets/licenses/OFL-PlusJakartaSans.txt`) | App typeface, bundled for offline use |
| LiteRT (`litert`) | 2.4.2 | Apache-2.0 | On-device runtime for the crack classifier (CPU) |
| OpenCV (not used) | 5.1.0 | Apache-2.0 | Was planned for markers and crack width; GeoMeasure does this in its own Kotlin instead. Still in the version catalog, not on the classpath |
| LiteRT-LM Android (`com.google.ai.edge.litertlm:litertlm-android`) | 0.20.1 | Apache-2.0 (POM and bundled `LICENSE`) | VoiceGuide on-device LLM runtime (CPU). Brings `litert-gpu` 2.4.1 (Apache-2.0), Gson 2.14.0 (Apache-2.0) and kotlin-reflect (Apache-2.0) as dependencies; its AAR manifest asks for no permissions |
| ARCore SDK for Android (`com.google.ar:core`) | 1.58.0 | **Not Apache-2.0.** The AAR's POM names the "ARCore Additional Terms of Service" (developers.google.com/ar/develop/terms) together with the Google APIs Terms of Service. Only the SDK's sample code on GitHub is Apache-2.0, and we use none of it | Final-round 3D room capture (`room3d/`, behind a flag, off in release builds): plane detection, hit tests and camera pose. The terms require the app to tell users it uses ARCore and that this is subject to the Google Terms of Service and Privacy Policy; the AR capture screen shows that notice. The runtime is Google Play Services for AR, installed separately from the Play Store. Its AAR depends only on `androidx.annotation` (Apache-2.0). CLAUDE.md rule 7 prefers Apache-2.0, MIT or BSD, so this was a team decision: **accepted on 2026-12-19** (proposed by Prakartii in #39, agreed by Daksh when merging it) for the flagged Final-round feature only. The libraries ship in every release APK (measured in docs/validation.md), but no ARCore code runs while the flag is off |
| JUnit 4 | 4.13.2 | EPL-1.0 | JVM unit tests (test scope only, not shipped) |
| AndroidX Test runner, ext-junit | 1.7.0, 1.3.0 | Apache-2.0 | Instrumented tests on the emulator or a phone (test scope only, not shipped) |

### Training and tooling (off the phone, not shipped)

| Library | Version | Licence | Used for |
| --- | --- | --- | --- |
| TensorFlow (CPU) | 2.18.1 | Apache-2.0 | Training the crack classifier, LiteRT export |
| Keras | 3.16.0 | Apache-2.0 | Model definition, MobileNetV3-Small backbone |
| NumPy | 2.0.2 | BSD-3-Clause | Arrays in `ml/` |
| SciPy | 1.18.1 | BSD-3-Clause | WAV reading in `ml/tap` |
| pandas | 3.1.2 | BSD-3-Clause | Tap feature tables |
| scikit-learn | 1.10.0 | BSD-3-Clause | Tap logistic regression, grouped cross-validation |

## Models

| Model | Version | Licence | Source | Trained on | Notes |
| --- | --- | --- | --- | --- | --- |
| `surface-mnv3s` (`assets/models/surface_mnv3s_6016bf8a.tflite`) | 20261218, SHA-256 `6016bf8a…55aa` | Ours (weights trained by us); base weights Apache-2.0 | `ml/vision/train_surface_classifier.py` on `make_patches.py`, `add_real_sets.py` and `harvest_rooms.py` output, trained on Kaggle | METU, SDNET2018, Roboflow mold, Poly Haven textures and rooms, BD3, DataCluster Labs and Indian Residential Layouts home photos, synthetic drawings (below) | 4 classes ok / crack / damp / flaking, MobileNetV3-Small, fp16. Card: `ml/vision/model_card.json`; app-threshold scores: `ml/vision/eval_app_thresholds.json` |
| EfficientDet-Lite0, COCO, TF Hub "detection" export (`assets/models/household_det_lite0.tflite`) | SHA-256 `33a3b622…6704` | Apache-2.0 | huggingface.co/litert-community/efficientdet (`efficientdet_lite0_detection.tflite`, same file as TF Hub `tensorflow/efficientdet/lite0/detection/1`) | COCO 2017 (by Google) | Finds sink, toilet, fridge, oven, microwave, TV and furniture in view. Labels: `assets/models/coco_labels.txt` from storage.googleapis.com/mediapipe-tasks/object_detector/labelmap.txt |
| DeepLabV3+ MobileNetEdgeTPUV2-XS, ADE20K 32 classes (`assets/models/scene_seg_ade32.tflite`) | SHA-256 `b76bb2b5…e6e1` | Apache-2.0 (TensorFlow Model Garden) | storage.googleapis.com/tf_model_garden/models/edgetpu/checkpoint_and_tflite/vision/segmentation-edgetpu/tflite/fused_argmax/deeplabv3plus_mobilenet_edgetpuv2_xs_ade20k_32.tflite | ADE20K (by Google) | Wall / floor / ceiling / door / window per pixel. Index meaning checked on CC0 rooms for wall, floor, ceiling, door, sofa; the rest UNVERIFIED |
| MobileNetV3-Small ImageNet weights | `keras.applications` | Apache-2.0 | Keras | ImageNet | Starting point for `surface-mnv3s`, not shipped on its own |
| Qwen3-0.6B, LiteRT-LM int4 export (`Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm`) | litert-community export of 2026-10-31, 343,490,560 bytes, SHA-256 `bf1aba9ce8d963124407353c6aa4cbf72eba78db21ae133de983eac672ce83e0` | Apache-2.0 (model card of `Qwen/Qwen3-0.6B` and of the litert-community repo, both ungated) | https://huggingface.co/litert-community/Qwen3-0.6B (base: https://huggingface.co/Qwen/Qwen3-0.6B) | Alibaba Qwen team (not us) | VoiceGuide intent parser and summary draft. **Not in the APK**: a model pack pushed to `files/models/`; the app checks the SHA-256 before loading |
| TapSound rule classifier (`tap-rule`) | defaults, uncalibrated | Ours | `app/.../tap/TapClassifier.kt` | none yet | Decay-threshold fallback; thresholds will be fitted on our own taps |

## Datasets

| Dataset | Licence | Source | Used for |
| --- | --- | --- | --- |
| Concrete Crack Images for Classification (Özgenel, 2019) | CC BY 4.0 | Mendeley Data, doi:10.17632/5y9wdsg2zt.2 | Training and validation of `surface-mnv3s` (5000 crops per class; never in its test split because the crops cannot be grouped by source photo). Attribution: Ç. F. Özgenel and A. Gönenç Sorguç, "Performance comparison of pretrained convolutional neural networks on crack detection in buildings", ISARC 2018 |
| SDNET2018 (Dorafshan, Thomas, Maguire, 2018) | CC BY 4.0 | Utah State University, digitalcommons.usu.edu/all_datasets/48, doi:10.15142/T3TD19 | Real crack / no-crack crops of walls, bridge decks and pavements for `surface-mnv3s`; split by source photo. Attribution: S. Dorafshan, R. J. Thomas, M. Maguire, "SDNET2018: An annotated image dataset for non-contact concrete crack detection using deep convolutional neural networks", Data in Brief 21 (2018) |
| Roboflow "mold" v1 (user aravdash) | CC BY 4.0 (stated in the export's README) | universe.roboflow.com/aravdash/mold-d8s90; downloaded from its Kaggle mirror qwikfix/mold-detection, which says CC0. We follow the stricter CC BY 4.0 | Real home photos: mould and water rings -> damp, mould-free photos (pests) -> ok, for `surface-mnv3s`. Uses the export's own train / valid / test split |
| Poly Haven textures (605 x 1K diffuse maps) and indoor HDRI panoramas (53, tonemapped JPG) | CC0 | polyhaven.com (api.polyhaven.com) | Backgrounds for drawn cracks, damp stains and look-alikes, and 'ok' room crops (furniture, shelves, tiles). Assets named crack / broken / damaged / peel / moss / mould, and rusty / dirty / worn / weathered ones, were left out |
| BD3: Building Defects Detection Dataset (Kottari and Arjunan, BuildSys 2024) | MIT (licence of the authors' repository github.com/samy101/bd3-building-defects-detection-dataset) | Kaggle praveenkottari/bd3-dataset-for-building-defect-detection, linked from that repository | 3,965 smartphone photos taken about 1 m from the walls of 50+ IISc Bangalore buildings. For `surface-mnv3s` v3: plain -> ok, major and minor crack -> crack, algae -> damp, peeling and spalling -> flaking; "stain" is left out (mostly pen marks and paint). Split by blocks of 12 consecutive photos. Attribution: P. Kottari, P. Arjunan, "BD3: Building Defects Detection Dataset for Benchmarking", BuildSys '24, doi:10.1145/3671127.3698789 |
| DataCluster Labs: Kitchen Images, Doors, Windows (parts of house), Sofa, Table | CC0 (as stated on each Kaggle page) | Kaggle dataclusterlabs/kitchen-full-image-dataset, doors-doors, window-image-dataset-parts-of-house, furniture-detection-sofa-dataset, table-image-dataset-indoor-object-detection | Phone photos of Indian homes. Only wall, floor and ceiling tiles cut by our segmenter (`ml/vision/harvest_rooms.py`) are used, as 'ok' examples and as backgrounds for drawn cracks, stains and look-alikes. Processed on Kaggle; the photos are not stored by us |
| Indoor Residential Layouts and Room Interiors (Kaggle user harshdatt) | CC BY 4.0 (as stated on its Kaggle page) | Kaggle harshdatt/indoor-residential-layouts-and-room-interiors | Same use as the DataCluster photos |
| Poly Haven "En Suite" HDRI (one panorama, 2048 x 1024 JPG, 186 KB) | CC0 | polyhaven.com/a/en_suite | Shipped in the APK as `assets/samples/en_suite_360.jpg`, the sample room for the 360-photo 3D view (Final concept) |
| Poly Haven "Creepy Bathroom" and "Old Room" HDRIs (tonemapped, resized to 2048 x 1024 JPG) | CC0 | polyhaven.com/a/creepy_bathroom, polyhaven.com/a/old_room | Shipped as `assets/samples/damp_bathroom_360.jpg` and `old_room_360.jpg`, sample rooms with real damp, cracks and flaking plaster for the 360-photo 3D view. Neither was used in training (the training panoramas left out damaged and abandoned rooms) |
| Considered and not used | | | Kaggle lilliareverie/wall-crack-v2-split (labelled CC0, but a mix of road-crack sets including research-only GAPS); tasin99/crack-tiles (web-scraped images; at most an informal check, never training); zayn1999/concrete-structural-defect-imaging-dataset (a re-upload of BD3; we use the authors' copy); ziya07 heritage set (no labels) |
| COCO 2017 and ADE20K | COCO annotations CC BY 4.0, images under their own Flickr terms; ADE20K for research use | cocodataset.org, ade20k.csail.mit.edu | Only as the training data of the two Google models above. We did not download or train on either |
| Our own tap recordings | Ours | Recorded on our phones (`ml/tap/README.md`) | TapSound training; not collected yet | |
| Considered and not used (TapSound, searched 2026-12-18) | | | No openly licensed hollow-versus-solid tap audio was found, so TapSound still trains only on our own taps. Lin et al., "Real-time hollow defect detection in tiles using on-device tiny machine learning", Meas. Sci. Technol. 35 056006 (2024): 2,500 tile taps (intact / defective) on a Dropbox link, 90,227,244 bytes, an Edge Impulse export of JSON samples whose README states no licence; the article is CC BY 4.0 but the data has no licence of its own, so not used. F. Zhao, "Audio signal data", IEEE DataPort, doi:10.21227/maey-ka94 (concrete walls, intact vs preset voids, 16 kHz WAV, 11.86 MB): CC BY 4.0 but behind an IEEE DataPort subscription, not downloaded. Li, Jiang, Wang, coin-tap test (arXiv 2203.12594), github.com/PPhub-hy/torch-tapnet, data on Baidu Netdisk: no licence in the repository. Wang and Kang, tile debonding, Buildings 16(4) 870 (2026): data only on request. github.com/k-machida/deeplearning-hammering-en: code only, no audio, no open licence. Kaggle, Zenodo, Mendeley Data and figshare searches found no other hollow / solid tap set |
