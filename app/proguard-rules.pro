# Release builds are shrunk with R8 (app/build.gradle.kts). The libraries in use ship their own
# consumer rules (LiteRT, Room, kotlinx.serialization, CameraX, ZXing), and the whole flow was
# checked on a shrunk build: inspection, VisionInspect, TapSound, review, signing and the Verifier.
# Add keep rules here only for a crash or missing class seen in a release build, with the reason.

# LiteRT-LM (VoiceGuide LLM) ships no consumer rules. Its JNI library looks up Kotlin members by
# name: SamplerConfig.getTopK/getTopP/getTemperature/getSeed (R8 removed these getters and read
# the fields directly), the onMessage/onDone/onError callbacks, InputData$Text.getText, and the
# LiteRtLmJniException constructor it throws with (R8 removed the whole class). Without this rule
# every LLM request in a release build fails inside native code.
-keep class com.google.ai.edge.litertlm.** { *; }

# LiteRT CompiledModel (crack classifier, GPU with CPU fallback). liblitert_jni.so constructs
# LiteRtException(int, String), TensorBufferRequirements and TensorType through JNI; R8 removed
# those constructors, so a GPU failure could not be thrown back to Kotlin for the CPU fallback.
-keep class com.google.ai.edge.litert.** { *; }

# Tesseract4Android JNI bridge looks up TessBaseAPI native callbacks and fields by name.
-keep class com.googlecode.tesseract.android.** { *; }
