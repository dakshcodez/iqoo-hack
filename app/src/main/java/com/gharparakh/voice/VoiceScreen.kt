package com.gharparakh.voice

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.gharparakh.R
import com.gharparakh.ui.appViewModel
import com.gharparakh.ui.components.AppScaffold
import com.gharparakh.voice.android.VoicePanel
import com.gharparakh.voice.android.VoiceViewModel

/** Entry point for the voice screen, called from navigation. Findings are saved to [roomId] until the user switches room by voice. */
@Composable
fun VoiceScreen(inspectionId: String, roomId: String, onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext as android.app.Application
    val vm: VoiceViewModel = appViewModel { VoiceViewModel(app, it) }
    LaunchedEffect(vm, inspectionId, roomId) { vm.bind(inspectionId, roomId) }
    AppScaffold(stringResource(R.string.title_voice), onBack) { padding ->
        VoicePanel(vm, Modifier.padding(padding))
    }
}
