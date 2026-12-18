package com.gharparakh.room3d

import com.gharparakh.BuildConfig

/**
 * Feature flag for the Final-round 3D room capture. On in debug builds; off in release builds
 * unless built with `-Pgharparakh.room3d=true`, so the Round 2 APK shows no trace of it.
 */
object Room3dFeature {
    val enabled: Boolean get() = BuildConfig.DEBUG || BuildConfig.ROOM_3D_RELEASE
}
