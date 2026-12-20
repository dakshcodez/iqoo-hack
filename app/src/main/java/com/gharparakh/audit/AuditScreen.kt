package com.gharparakh.audit

import android.Manifest
import android.content.pm.PackageManager
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewModelScope
import com.gharparakh.R
import com.gharparakh.telemetry.LOG_TAG
import com.gharparakh.ui.appViewModel
import com.gharparakh.ui.components.AppScaffold
import com.gharparakh.ui.components.BigButton
import com.gharparakh.ui.components.BottomActionBar
import com.gharparakh.ui.components.PagePadding
import com.gharparakh.ui.theme.ResultColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AuditViewModel(private val auditor: DeviceAuditor) : ViewModel() {
    var running by mutableStateOf(false)
        private set
    var report by mutableStateOf<AuditReport?>(null)
        private set
    var savedPath by mutableStateOf<String?>(null)
        private set
    var saveError by mutableStateOf<String?>(null)
        private set
    var micAllowed by mutableStateOf(true)
        private set
    /** True when the last run was stopped because the app left the foreground. */
    var interrupted by mutableStateOf(false)
        private set
    val states = mutableStateMapOf<AuditSectionId, SectionState>()
    private var job: Job? = null

    fun run(micAllowed: Boolean) {
        if (running) return
        running = true
        this.micAllowed = micAllowed
        report = null
        savedPath = null
        saveError = null
        interrupted = false
        AuditSectionId.entries.forEach { states[it] = SectionState.PENDING }
        job = viewModelScope.launch {
            try {
                val r = withContext(Dispatchers.Default) {
                    auditor.run(micAllowed) { id, state -> launch(Dispatchers.Main) { states[id] = state } }
                }
                report = r
                withContext(Dispatchers.IO) {
                    runCatching { auditor.save(r) }
                }.onSuccess { savedPath = it.absolutePath.removeSuffix(".json") + ".{json,md}" }
                    .onFailure {
                        Log.w(LOG_TAG, "audit save failed", it)
                        saveError = it.message ?: it.javaClass.simpleName
                    }
            } finally {
                running = false
            }
        }
    }

    /**
     * Android silences the microphone and slows sensor events for apps in the background, so a
     * run that continues there would save wrong numbers. Stop it and say so instead.
     */
    fun stopInBackground() {
        if (!running) return
        job?.cancel()
        interrupted = true
        states.clear()
    }
}

@StringRes
private fun AuditSectionId.titleRes(): Int = when (this) {
    AuditSectionId.DEVICE -> R.string.audit_section_device
    AuditSectionId.CAMERA -> R.string.audit_section_camera
    AuditSectionId.SENSORS -> R.string.audit_section_sensors
    AuditSectionId.AUDIO -> R.string.audit_section_audio
    AuditSectionId.HAPTICS -> R.string.audit_section_haptics
    AuditSectionId.NFC -> R.string.audit_section_nfc
    AuditSectionId.CONNECTIVITY -> R.string.audit_section_connectivity
    AuditSectionId.KEYSTORE -> R.string.audit_section_keystore
    AuditSectionId.ML -> R.string.audit_section_ml
    AuditSectionId.THERMAL -> R.string.audit_section_thermal
}

/** Entry point for the audit screen. Keep the signature so navigation keeps working. */
@Composable
fun AuditScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val vm = appViewModel { AuditViewModel(DeviceAuditor(context.applicationContext, it.models, it.telemetry)) }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> vm.run(granted) }
    val start = {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (granted) vm.run(true) else micPermission.launch(Manifest.permission.RECORD_AUDIO)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.stopInBackground() }

    AppScaffold(
        stringResource(R.string.title_audit),
        onBack,
        bottomBar = {
            BottomActionBar {
                BigButton(
                    text = stringResource(
                        when {
                            vm.running -> R.string.audit_running
                            vm.report != null -> R.string.audit_run_again
                            else -> R.string.audit_run
                        },
                    ),
                    onClick = start,
                    icon = Icons.Outlined.PlayArrow,
                    enabled = !vm.running,
                )
            }
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = PagePadding, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(stringResource(R.string.audit_intro), style = MaterialTheme.typography.bodyLarge)
            }
            if (vm.states.isNotEmpty()) {
                item { ProgressCard(vm.states) }
            }
            if (vm.interrupted) {
                item { Text(stringResource(R.string.audit_interrupted), style = MaterialTheme.typography.bodyLarge, color = ResultColors.Uncertain) }
            }
            if (!vm.micAllowed) {
                item { Text(stringResource(R.string.audit_mic_denied), style = MaterialTheme.typography.bodyLarge, color = ResultColors.Uncertain) }
            }
            vm.savedPath?.let { path ->
                item {
                    AuditCard {
                        Text(stringResource(R.string.audit_saved), style = MaterialTheme.typography.titleMedium)
                        SelectionContainer {
                            Text(path, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            }
            vm.saveError?.let { err ->
                item { Text(stringResource(R.string.audit_save_failed, err), color = ResultColors.Defect, style = MaterialTheme.typography.bodyLarge) }
            }
            vm.report?.let { report ->
                item {
                    Text(
                        stringResource(R.string.audit_finished, AuditFormat.num(report.durationMs / 1000.0)),
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
                item { Text(stringResource(R.string.audit_honest_note), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(report.sections, key = { it.id }) { section -> SectionCard(section) }
            }
        }
    }
}

@Composable
private fun AuditCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

@Composable
private fun ProgressCard(states: Map<AuditSectionId, SectionState>) {
    AuditCard {
        Text(stringResource(R.string.audit_progress_title), style = MaterialTheme.typography.titleLarge)
        for (id in AuditSectionId.entries) {
            val state = states[id] ?: SectionState.PENDING
            val (label, color) = when (state) {
                SectionState.PENDING -> R.string.audit_state_pending to MaterialTheme.colorScheme.onSurfaceVariant
                SectionState.RUNNING -> R.string.audit_state_running to MaterialTheme.colorScheme.primary
                SectionState.DONE -> R.string.audit_state_done to ResultColors.Ok
                SectionState.FAILED -> R.string.audit_state_failed to ResultColors.Defect
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(id.titleRes()), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(stringResource(label), style = MaterialTheme.typography.titleMedium, color = color, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun SectionCard(section: AuditSection) {
    val id = AuditSectionId.entries.firstOrNull { it.id == section.id }
    AuditCard {
        Text(id?.let { stringResource(it.titleRes()) } ?: section.title, style = MaterialTheme.typography.headlineSmall)
        section.error?.let {
            Text(stringResource(R.string.audit_section_error, it), color = ResultColors.Defect, style = MaterialTheme.typography.bodyLarge)
        }
        section.items.forEachIndexed { i, item ->
            if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SelectionContainer {
                Column {
                    Text(item.key, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(item.value, style = MaterialTheme.typography.titleMedium)
                    item.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
    }
}
