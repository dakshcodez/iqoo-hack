package com.gharparakh.tap

import androidx.compose.runtime.Composable
import com.gharparakh.tap.soundsense.SoundSenseScreen

/**
 * Entry point for acoustic inspection from navigation: opens the upgraded SoundSense suite
 * (Acoustic Tile Integrity Mapping, DoorCheck, and WaterFlow) while preserving all TapPipeline DSP.
 */
@Composable
fun TapScreen(inspectionId: String, roomId: String, onBack: () -> Unit) {
    SoundSenseScreen(inspectionId = inspectionId, initialRoomId = roomId, onBack = onBack)
}
