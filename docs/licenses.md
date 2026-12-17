# Licences and attribution

Every library, model and dataset we use, with its licence and where it came from. Add a row **before** using something new. Avoid AGPL and "research only" terms (CLAUDE.md rule 7).

## Libraries

| Library | Version | Licence | Used for |
| --- | --- | --- | --- |
| AndroidX (Core, Activity, Lifecycle, Navigation, Room, CameraX, Biometric) | see `gradle/libs.versions.toml` | Apache-2.0 | App framework, storage, camera, biometric prompt |
| Jetpack Compose and Material 3 | BOM 2026.12.00 | Apache-2.0 | UI |
| Kotlin standard library, kotlinx.coroutines, kotlinx.serialization | 2.5.0 / 1.11.0 / 1.13.0 | Apache-2.0 | Language, concurrency, JSON |
| ZXing core | 3.5.4 | Apache-2.0 | QR room tags and report hash QR |
| Plus Jakarta Sans (font) | variable, from google/fonts | SIL OFL 1.1 (licence shipped at `assets/licenses/OFL-PlusJakartaSans.txt`) | App typeface, bundled for offline use |
| LiteRT (`litert`) | 2.4.2 | Apache-2.0 | On-device runtime for the crack classifier (CPU) |
| OpenCV (not used) | 5.1.0 | Apache-2.0 | Was planned for markers and crack width; GeoMeasure does this in its own Kotlin instead. Still in the version catalog, not on the classpath |
| LiteRT-LM Android (`com.google.ai.edge.litertlm:litertlm-android`) | 0.20.1 | Apache-2.0 (POM and bundled `LICENSE`) | VoiceGuide on-device LLM runtime (CPU). Brings `litert-gpu` 2.4.1 (Apache-2.0), Gson 2.14.0 (Apache-2.0) and kotlin-reflect (Apache-2.0) as dependencies; its AAR manifest asks for no permissions |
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
| `crack-mnv3s` (`assets/models/crack_mnv3s_fp16.tflite`) | 20261217, SHA-256 `faa6dfcc…0552` | Ours (weights trained by us); base weights Apache-2.0 | `ml/vision/train_crack_classifier.py` | METU Concrete Crack Images (below) | MobileNetV3-Small with a sigmoid head, fp16. Card: `ml/vision/model_card.json` |
| MobileNetV3-Small ImageNet weights | `keras.applications` | Apache-2.0 | Keras | ImageNet | Starting point for `crack-mnv3s`, not shipped on its own |
| Qwen3-0.6B, LiteRT-LM int4 export (`Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm`) | litert-community export of 2026-10-31, 343,490,560 bytes, SHA-256 `bf1aba9ce8d963124407353c6aa4cbf72eba78db21ae133de983eac672ce83e0` | Apache-2.0 (model card of `Qwen/Qwen3-0.6B` and of the litert-community repo, both ungated) | https://huggingface.co/litert-community/Qwen3-0.6B (base: https://huggingface.co/Qwen/Qwen3-0.6B) | Alibaba Qwen team (not us) | VoiceGuide intent parser and summary draft. **Not in the APK**: a model pack pushed to `files/models/`; the app checks the SHA-256 before loading |
| TapSound rule classifier (`tap-rule`) | defaults, uncalibrated | Ours | `app/.../tap/TapClassifier.kt` | none yet | Decay-threshold fallback; thresholds will be fitted on our own taps |

## Datasets

| Dataset | Licence | Source | Used for |
| --- | --- | --- | --- |
| Concrete Crack Images for Classification (Özgenel, 2019) | CC BY 4.0 | Mendeley Data, doi:10.17632/5y9wdsg2zt.2 | Training and held-out test of `crack-mnv3s` (6000 images per class). Attribution: Ç. F. Özgenel and A. Gönenç Sorguç, "Performance comparison of pretrained convolutional neural networks on crack detection in buildings", ISARC 2018 |
| Our own tap recordings | Ours | Recorded on our phones (`ml/tap/README.md`) | TapSound training; not collected yet | |
