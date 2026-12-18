package com.gharparakh.inspect

import com.gharparakh.ui.components.CONFIDENT_AT
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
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
import com.gharparakh.data.FindingSource
import com.gharparakh.data.FindingType
import com.gharparakh.data.FlatRoom
import com.gharparakh.data.Inspection
import com.gharparakh.data.InspectionRepository
import com.gharparakh.data.InspectionStatus
import com.gharparakh.data.Severity
import com.gharparakh.report.NoticeCard
import com.gharparakh.ui.appViewModel
import com.gharparakh.ui.components.AppScaffold
import com.gharparakh.ui.components.BigButton
import com.gharparakh.ui.components.BottomActionBar
import com.gharparakh.ui.components.PagePadding
import com.gharparakh.ui.components.PreviewSurface
import com.gharparakh.ui.components.ThemePreviews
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
    val uncertain: Int get() = findings.count { c -> c.confidence?.let { it < CONFIDENT_AT } == true }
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
        if (state.findings.isNotEmpty()) SeverityBreakdown(state.findings)
    }
}

/** Findings counted by severity, highest first, from the same list the screen shows. */
@Composable
private fun SeverityBreakdown(findings: List<Finding>) {
    val brand = GharParakhTheme.brand
    val counts = findings.groupingBy { it.severity }.eachCount()
    Column(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(Color.White.copy(alpha = 0.14f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Full onHero, not the muted one: muted text over the white wash measured about 4.1:1.
        Text(stringResource(R.string.review_by_severity), style = MaterialTheme.typography.labelMedium, color = brand.onHero)
        Row(Modifier.fillMaxWidth()) {
            SeverityCount(Icons.Outlined.ErrorOutline, counts[Severity.HIGH] ?: 0, stringResource(R.string.severity_high), Modifier.weight(1f))
            SeverityCount(Icons.Outlined.WarningAmber, counts[Severity.MEDIUM] ?: 0, stringResource(R.string.severity_medium), Modifier.weight(1f))
            SeverityCount(Icons.Outlined.Info, counts[Severity.LOW] ?: 0, stringResource(R.string.severity_low), Modifier.weight(1f))
            SeverityCount(Icons.AutoMirrored.Outlined.HelpOutline, counts[null] ?: 0, stringResource(R.string.severity_unset_short), Modifier.weight(1f))
        }
    }
}

@Composable
private fun SeverityCount(icon: ImageVector, count: Int, label: String, modifier: Modifier) {
    val brand = GharParakhTheme.brand
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(icon, contentDescription = null, tint = brand.onHero, modifier = Modifier.size(18.dp))
            Text(count.toString(), style = MaterialTheme.typography.titleLarge, color = brand.onHero)
        }
        Text(label, style = MaterialTheme.typography.labelMedium, color = brand.onHero, maxLines = 1, overflow = TextOverflow.Ellipsis)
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

@ThemePreviews
@Composable
private fun SummaryPreview() = PreviewSurface {
    val flat = Inspection("p", "Flat 4B, Tower 2", 0L, language = "en", appVersion = "preview", deviceModel = "preview")
    val living = FlatRoom("r1", "p", "LIV", "Living room", 0)
    val kitchen = FlatRoom("r2", "p", "KIT", "Kitchen", 1)
    fun f(id: String, room: String, type: FindingType, severity: Severity?) =
        Finding(id, "p", room, type, FindingSource.MANUAL, severity = severity, createdAt = 0L)
    Summary(
        ReviewState(
            flat,
            listOf(
                living to listOf(f("a", "r1", FindingType.CRACK, Severity.HIGH), f("b", "r1", FindingType.DAMP_PATCH, Severity.MEDIUM)),
                kitchen to listOf(f("c", "r2", FindingType.HOLLOW_TILE, Severity.HIGH), f("d", "r2", FindingType.OTHER, null)),
            ),
        ),
    )
}
