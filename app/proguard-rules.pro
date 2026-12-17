# Release builds are shrunk with R8 (app/build.gradle.kts). The libraries in use ship their own
# consumer rules (LiteRT, Room, kotlinx.serialization, CameraX, ZXing), and the whole flow was
# checked on a shrunk build: inspection, VisionInspect, TapSound, review, signing and the Verifier.
# Add keep rules here only for a crash or missing class seen in a release build, with the reason.
