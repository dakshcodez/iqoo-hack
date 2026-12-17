# Release builds are shrunk with R8 (app/build.gradle.kts). The libraries in use ship their own
# consumer rules (LiteRT, Room, kotlinx.serialization, CameraX, ZXing), and the whole flow was
# checked on a shrunk build: inspection, VisionInspect, TapSound, review, signing and the Verifier.
# Add keep rules here only for a crash or missing class seen in a release build, with the reason.

# LiteRT-LM 0.20.1 ships no consumer rules, and its native library calls Kotlin getters and
# constructors by name over JNI (seen: NoSuchMethodError SamplerConfig.getTopK() in
# nativeCreateConversation, a native abort on the first VoiceGuide LLM call in a release build).
-keep class com.google.ai.edge.litertlm.** { *; }
