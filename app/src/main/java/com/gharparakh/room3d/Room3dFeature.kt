package com.gharparakh.room3d

import com.gharparakh.BuildConfig

/**
 * Feature flag for the Final-round 3D room capture. On in debug builds; off in release builds
 * unless built with `-Pgharparakh.room3d=true`, so the Round 2 app shows no trace of it. The
 * ARCore libraries still ship in the APK (docs/validation.md has the size).
 */
object Room3dFeature {
    val enabled: Boolean get() = BuildConfig.DEBUG || BuildConfig.ROOM_3D_RELEASE
}
