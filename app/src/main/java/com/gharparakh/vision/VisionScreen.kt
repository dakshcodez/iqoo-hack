package com.gharparakh.vision

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gharparakh.R
import com.gharparakh.ui.appContainer
import com.gharparakh.ui.components.AppScaffold
import com.gharparakh.vision.android.VisionFindingWriter
import com.gharparakh.vision.android.VisionPanel
import com.gharparakh.vision.android.VisionViewModel

/** Entry point for the camera screen, called from navigation. Captures are saved to [roomId]. */
@Composable
fun VisionScreen(inspectionId: String, roomId: String, onBack: () -> Unit) {
    val container = appContainer()
    val vm: VisionViewModel = viewModel()
    LaunchedEffect(vm, inspectionId, roomId) {
        vm.findingSink = VisionFindingWriter(container.findings, container.mediaStore, inspectionId, roomId, vm.viewModelScope)
    }
    AppScaffold(stringResource(R.string.title_vision), onBack) { padding ->
        VisionPanel(vm, Modifier.padding(padding))
    }
}
