package com.gharparakh.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.gharparakh.R
import com.gharparakh.data.Inspection
import com.gharparakh.data.InspectionRepository
import com.gharparakh.data.InspectionStatus
import com.gharparakh.ui.appViewModel
import com.gharparakh.ui.components.BigButton
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import java.text.DateFormat
import java.util.Date

class HomeViewModel(inspections: InspectionRepository) : ViewModel() {
    val recent: StateFlow<List<Inspection>> = inspections.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}

@Composable
fun HomeScreen(
    onNewInspection: () -> Unit,
    onOpenInspection: (String) -> Unit,
    onVerify: () -> Unit,
    onAudit: () -> Unit,
    onAbout: () -> Unit,
) {
    val vm = appViewModel { HomeViewModel(it.inspections) }
    val recent by vm.recent.collectAsStateWithLifecycle()

    Scaffold { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(Modifier.padding(vertical = 12.dp)) {
                    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
                    Text(
                        stringResource(R.string.home_tagline),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item { BigButton(stringResource(R.string.action_new_inspection), onNewInspection, icon = Icons.Filled.Add) }
            item { BigButton(stringResource(R.string.action_verify_report), onVerify, icon = Icons.Filled.VerifiedUser, primary = false) }
            item {
                Text(
                    stringResource(R.string.home_recent),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            if (recent.isEmpty()) {
                item { Text(stringResource(R.string.home_recent_empty), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            items(recent, key = { it.id }) { inspection ->
                InspectionCard(inspection, onClick = { onOpenInspection(inspection.id) })
            }
            item { BigButton(stringResource(R.string.action_device_audit), onAudit, icon = Icons.Filled.PhoneAndroid, primary = false) }
            item { BigButton(stringResource(R.string.action_about), onAbout, icon = Icons.Filled.Info, primary = false) }
        }
    }
}

@Composable
private fun InspectionCard(inspection: Inspection, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.padding(16.dp)) {
            Text(inspection.flatLabel, style = MaterialTheme.typography.titleMedium)
            val status = stringResource(
                if (inspection.status == InspectionStatus.SIGNED) R.string.status_signed else R.string.status_draft,
            )
            val started = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(inspection.startedAt))
            Text("$status · $started", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
