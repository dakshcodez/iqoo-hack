package com.gharparakh.inspect

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.gharparakh.R
import com.gharparakh.data.Finding
import com.gharparakh.data.FindingRepository
import com.gharparakh.data.FlatRoom
import com.gharparakh.data.Inspection
import com.gharparakh.data.InspectionRepository
import com.gharparakh.data.InspectionStatus
import com.gharparakh.report.NoticeCard
import com.gharparakh.ui.appViewModel
import com.gharparakh.ui.components.AppScaffold
import com.gharparakh.ui.components.BigButton
import com.gharparakh.ui.components.BottomActionBar
import com.gharparakh.ui.components.PagePadding
import com.gharparakh.ui.components.SectionHeader
import com.gharparakh.ui.theme.GharParakhTheme
import com.gharparakh.ui.theme.ResultColors
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class ReviewState(
    val inspection: Inspection? = null,
    /** Rooms in setup order, each with its findings (oldest first, as they go into the report). */
    val rooms: List<Pair<FlatRoom, List<Finding>>> = emptyList(),
) {
    val findings: List<Finding> get() = rooms.flatMap { it.second }
    val withoutSeverity: Int get() = findings.count { it.severity == null }
    /** Model confidence between 30% and 70%: the band the app calls uncertain. */
    val uncertain: Int get() = findings.count { c -> c.confidence?.let { it in 0.3f..0.7f } == true }
    val signed: Boolean get() = inspection?.status == InspectionStatus.SIGNED
}

class ReviewViewModel(inspectionId: String, inspections: InspectionRepository, findings: FindingRepository) : ViewModel() {
    val state: StateFlow<ReviewState> = combine(
        inspections.observe(inspectionId),
        inspections.observeRooms(inspectionId),
        findings.observeForInspection(inspectionId),
    ) { inspection, rooms, all ->
        val byRoom = all.groupBy { it.roomId }
        ReviewState(inspection, rooms.map { it to byRoom[it.id].orEmpty() })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ReviewState())
}

/**
 * The last check before signing: every finding, room by room, with what still needs the user
 * (severity not set, uncertain model results). Signing is never blocked; the notes say what the
 * report will show. After signing the same screen is a read-only view.
 */
@Composable
fun ReviewScreen(
    inspectionId: String,
    onBack: () -> Unit,
    onOpenFinding: (findingId: String) -> Unit,
    onContinue: () -> Unit,
) {
    val vm = appViewModel(key = "review-$inspectionId") { ReviewViewModel(inspectionId, it.inspections, it.findings) }
    val state by vm.state.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    val emptyRooms = state.rooms.filter { it.second.isEmpty() }.map { it.first.name }

    AppScaffold(
        title = stringResource(R.string.title_review),
        onBack = onBack,
        bottomBar = {
            BottomActionBar {
                BigButton(
                    stringResource(if (state.signed) R.string.review_view_signed else R.string.review_continue),
                    onContinue,
                    icon = Icons.Filled.Draw,
                )
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = PagePadding, end = PagePadding, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { Summary(state) }
            item {
                when {
                    state.signed -> NoticeCard(Icons.Outlined.Lock, stringResource(R.string.finding_signed_notice), colors.onSurfaceVariant)
                    state.findings.isEmpty() -> NoticeCard(Icons.Outlined.Info, stringResource(R.string.sign_empty_warning), colors.onSurfaceVariant)
                    else -> Text(stringResource(R.string.review_hint), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                }
            }
            if (!state.signed && state.findings.isNotEmpty()) {
                item {
                    if (state.withoutSeverity > 0) {
                        NoticeCard(
                            Icons.Outlined.WarningAmber,
                            pluralStringResource(R.plurals.review_missing_severity, state.withoutSeverity, state.withoutSeverity),
                            ResultColors.Uncertain,
                        )
                    } else {
                        NoticeCard(Icons.Outlined.CheckCircle, stringResource(R.string.review_all_severity), ResultColors.Ok)
                    }
                }
                if (state.uncertain > 0) {
                    item {
                        NoticeCard(
                            Icons.Outlined.Info,
                            pluralStringResource(R.plurals.review_uncertain, state.uncertain, state.uncertain),
                            ResultColors.Uncertain,
                        )
                    }
                }
            }
            state.rooms.filter { it.second.isNotEmpty() }.forEach { (room, findings) ->
                item(key = "room-${room.id}") {
                    SectionHeader(
                        room.name,
                        trailing = pluralStringResource(R.plurals.findings_count, findings.size, findings.size),
                    )
                }
                items(findings, key = { it.id }) { f -> FindingRow(f, onClick = { onOpenFinding(f.id) }) }
            }
            if (emptyRooms.isNotEmpty() && state.findings.isNotEmpty()) {
                item {
                    Text(
                        stringResource(R.string.review_rooms_clear, emptyRooms.joinToString(", ")),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun Summary(state: ReviewState) {
    val brand = GharParakhTheme.brand
    val inspection = state.inspection ?: return
    Column(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(brand.hero)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(inspection.flatLabel, style = MaterialTheme.typography.titleLarge, color = brand.onHero)
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Stat(state.rooms.size.toString(), stringResource(R.string.hub_rooms_heading))
            Stat(state.findings.size.toString(), stringResource(R.string.stat_findings))
            Stat(state.withoutSeverity.toString(), stringResource(R.string.review_stat_no_severity))
        }
    }
}

@Composable
private fun Stat(value: String, label: String) {
    val brand = GharParakhTheme.brand
    Column {
        Text(value, style = MaterialTheme.typography.headlineLarge, color = brand.onHero)
        Text(label, style = MaterialTheme.typography.labelMedium, color = brand.onHeroMuted)
    }
}
