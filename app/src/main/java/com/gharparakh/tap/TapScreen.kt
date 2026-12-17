package com.gharparakh.tap

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gharparakh.R
import com.gharparakh.tap.android.TapFindingWriter
import com.gharparakh.tap.android.TapPanel
import com.gharparakh.tap.android.TapViewModel
import com.gharparakh.ui.appContainer
import com.gharparakh.ui.components.AppScaffold

/** Entry point for the tap screen, called from navigation. Findings are saved to [roomId]. */
@Composable
fun TapScreen(inspectionId: String, roomId: String, onBack: () -> Unit) {
    val container = appContainer()
    val vm: TapViewModel = viewModel()
    LaunchedEffect(vm, inspectionId, roomId) {
        vm.findingSink = TapFindingWriter(container.findings, container.mediaStore, inspectionId, roomId, vm.viewModelScope)
    }
    AppScaffold(stringResource(R.string.title_tap), onBack) { padding ->
        TapPanel(vm, Modifier.padding(padding))
    }
}
