package com.gharparakh.livescan

import androidx.compose.runtime.Composable
import com.gharparakh.R
import com.gharparakh.ui.components.PlaceholderScreen

/** Entry point for the Live Scan screen. Owner: Daksh (assembly), using Prakartii's vision, tap and geo parts. Replace the placeholder; keep the signature so navigation keeps working. */
@Composable
fun LiveScanScreen(inspectionId: String, roomId: String, onBack: () -> Unit) {
    PlaceholderScreen(R.string.title_live, onBack)
}
