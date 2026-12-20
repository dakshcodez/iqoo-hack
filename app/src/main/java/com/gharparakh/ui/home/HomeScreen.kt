package com.gharparakh.ui.home

import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.HomeWork
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.gharparakh.R
import com.gharparakh.data.Inspection
import com.gharparakh.data.InspectionRepository
import com.gharparakh.data.InspectionStatus
import com.gharparakh.data.InspectionSummary
import com.gharparakh.ui.appViewModel
import com.gharparakh.telemetry.LOG_TAG
import com.gharparakh.ui.components.DeleteInspectionDialog
import com.gharparakh.ui.components.IconBadge
import com.gharparakh.ui.components.ListRowCard
import com.gharparakh.ui.components.PagePadding
import com.gharparakh.ui.components.PreviewSurface
import com.gharparakh.ui.components.ThemePreviews
import com.gharparakh.ui.components.Pill
import com.gharparakh.ui.components.SectionHeader
import com.gharparakh.ui.theme.GharParakhTheme
import com.gharparakh.ui.theme.ResultColors
import com.gharparakh.AppContainer
import com.gharparakh.data.FindingRepository
import com.gharparakh.data.FixtureRepository
import com.gharparakh.data.PromiseRepository
import com.gharparakh.data.TileMapRepository
import com.gharparakh.demo.DemoDatasetSeeder
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModel(
    private val container: AppContainer,
    private val inspections: InspectionRepository,
    findings: FindingRepository,
    tiles: TileMapRepository,
    promises: PromiseRepository,
    fixtures: FixtureRepository,
) : ViewModel() {
    val recent: StateFlow<List<InspectionSummary>> = inspections.observeSummaries()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** The newest unsigned inspection, summarised for the dashboard card; null when there is none. */
    val active: StateFlow<ActiveInspection?> = recent
        .map { list -> list.firstOrNull { it.inspection.status == InspectionStatus.DRAFT }?.inspection }
        .distinctUntilChanged()
        .flatMapLatest { inspection ->
            if (inspection == null) {
                flowOf(null)
            } else {
                val id = inspection.id
                combine(
                    inspections.observeRooms(id),
                    findings.observeForInspection(id),
                    tiles.observeInspectionTiles(id),
                    promises.observeForInspection(id),
                    fixtures.observeForInspection(id),
                ) { rooms, f, t, p, x -> HomeDashboard.compute(inspection, rooms, f, t, p, x) }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun delete(inspectionId: String, onFailed: () -> Unit) {
        viewModelScope.launch {
            try {
                inspections.delete(inspectionId)
            } catch (e: Exception) {
                Log.e(LOG_TAG, "inspection delete failed", e)
                onFailed()
            }
        }
    }

    fun loadDemoInspection(language: String, onLoaded: (String) -> Unit, onFailed: () -> Unit) {
        viewModelScope.launch {
            try {
                val id = DemoDatasetSeeder.createDemoInspection(container, language)
                onLoaded(id)
            } catch (e: Exception) {
                Log.e(LOG_TAG, "demo dataset load failed", e)
                onFailed()
            }
        }
    }
}

@Composable
fun HomeScreen(
    onNewInspection: () -> Unit,
    onOpenInspection: (String) -> Unit,
    onVerify: () -> Unit,
    onAudit: () -> Unit,
    onAbout: () -> Unit,
    onTileScan: (inspectionId: String, roomId: String) -> Unit = { id, _ -> onOpenInspection(id) },
    onPromiseCheck: (inspectionId: String) -> Unit = onOpenInspection,
    onFixtureCheck: (inspectionId: String, roomId: String) -> Unit = { id, _ -> onOpenInspection(id) },
    onReport: (inspectionId: String) -> Unit = onOpenInspection,
) {
    val vm = appViewModel { HomeViewModel(it, it.inspections, it.findings, it.tileMaps, it.promises, it.fixtures) }
    val recent by vm.recent.collectAsStateWithLifecycle()
    val active by vm.active.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    var loadingDemo by rememberSaveable { mutableStateOf(false) }
    // The row long-pressed for deleting, by id, so the dialog survives rotation.
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }
    val deleting = recent.firstOrNull { it.inspection.id == deletingId }?.inspection

    Scaffold(containerColor = colors.background) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = PagePadding,
                end = PagePadding,
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { BrandHeader() }
            item { HeroCard(onNewInspection) }
            active?.let { a ->
                item(key = "active-${a.inspection.id}") {
                    ActiveInspectionCard(
                        a,
                        onContinue = { onOpenInspection(a.inspection.id) },
                        onTileScan = a.focusRoomId?.let { room -> { onTileScan(a.inspection.id, room) } },
                        onPromiseCheck = { onPromiseCheck(a.inspection.id) },
                        onFixtureCheck = a.focusRoomId?.let { room -> { onFixtureCheck(a.inspection.id, room) } },
                        onReport = { onReport(a.inspection.id) },
                    )
                }
            }

            item { SectionHeader(stringResource(R.string.home_recent)) }
            if (recent.isEmpty()) {
                item { EmptyRecent() }
            }
            items(recent, key = { it.inspection.id }) { summary ->
                RecentInspectionRow(
                    summary,
                    onClick = { onOpenInspection(summary.inspection.id) },
                    onLongClick = { deletingId = summary.inspection.id },
                )
            }

            item { SectionHeader(stringResource(R.string.home_more)) }
            item {
                ListRowCard(
                    stringResource(R.string.action_load_demo),
                    stringResource(R.string.action_load_demo_desc),
                    Icons.Outlined.PlayCircleOutline,
                    colors.onPrimaryContainer,
                    colors.primaryContainer,
                    onClick = if (loadingDemo) null else {
                        {
                            loadingDemo = true
                            val lang = if (java.util.Locale.getDefault().language == "hi") "hi" else "en"
                            vm.loadDemoInspection(
                                language = lang,
                                onLoaded = { id ->
                                    loadingDemo = false
                                    Toast.makeText(context, R.string.demo_loaded_toast, Toast.LENGTH_SHORT).show()
                                    onOpenInspection(id)
                                },
                                onFailed = {
                                    loadingDemo = false
                                    Toast.makeText(context, R.string.demo_load_failed, Toast.LENGTH_LONG).show()
                                },
                            )
                        }
                    },
                )
            }
            item {
                ListRowCard(
                    stringResource(R.string.action_verify_report),
                    stringResource(R.string.action_verify_report_desc),
                    Icons.Outlined.VerifiedUser,
                    colors.onTertiaryContainer,
                    colors.tertiaryContainer,
                    onVerify,
                )
            }
            item {
                ListRowCard(
                    stringResource(R.string.action_device_audit),
                    stringResource(R.string.action_device_audit_desc),
                    Icons.Outlined.PhoneAndroid,
                    colors.onSecondaryContainer,
                    colors.secondaryContainer,
                    onAudit,
                )
            }
            item {
                ListRowCard(
                    stringResource(R.string.action_about),
                    stringResource(R.string.action_about_desc),
                    Icons.Outlined.Info,
                    colors.onPrimaryContainer,
                    colors.primaryContainer,
                    onAbout,
                )
            }
        }
    }

    if (deleting != null) {
        DeleteInspectionDialog(
            flatLabel = deleting.flatLabel,
            signed = deleting.status == InspectionStatus.SIGNED,
            onConfirm = {
                deletingId = null
                vm.delete(deleting.id) {
                    Toast.makeText(context, R.string.inspection_delete_failed, Toast.LENGTH_LONG).show()
                }
            },
            onDismiss = { deletingId = null },
        )
    }
}

@Composable
private fun BrandHeader() {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
        IconBadge(
            Icons.Outlined.HomeWork,
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.onPrimary,
            size = 40.dp,
            iconSize = 22.dp,
        )
        Spacer(Modifier.size(12.dp))
        Text(
            stringResource(R.string.app_name),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground,
        )
    }
}

@Composable
private fun HeroCard(onStart: () -> Unit) {
    val brand = GharParakhTheme.brand
    Box(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.extraLarge)
            .background(brand.hero),
    ) {
        SoundRipples(Modifier.matchParentSize())
        Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill(stringResource(R.string.badge_offline), Color.White.copy(alpha = 0.16f), brand.onHero, icon = Icons.Outlined.CloudOff)
                Pill(stringResource(R.string.badge_on_device), Color.White.copy(alpha = 0.16f), brand.onHero, icon = Icons.Outlined.Memory)
            }
            Text(stringResource(R.string.home_hero_title), style = MaterialTheme.typography.headlineLarge, color = brand.onHero)
            Text(stringResource(R.string.home_hero_body), style = MaterialTheme.typography.bodyLarge, color = brand.onHeroMuted)
            Button(
                onClick = onStart,
                modifier = Modifier.fillMaxWidth().heightIn(min = 58.dp),
                shape = MaterialTheme.shapes.medium,
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = MaterialTheme.colorScheme.primary),
            ) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Spacer(Modifier.size(8.dp))
                Text(stringResource(R.string.action_new_inspection), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/** Decorative rings in the hero's corner: the "knock and listen" idea, drawn rather than shipped as an image. */
@Composable
private fun SoundRipples(modifier: Modifier) {
    Canvas(modifier) {
        val center = Offset(size.width * 0.92f, size.height * 0.08f)
        for (i in 1..5) {
            drawCircle(
                color = Color.White.copy(alpha = 0.10f - i * 0.012f),
                radius = i * 46.dp.toPx(),
                center = center,
                style = Stroke(width = 1.5.dp.toPx()),
            )
        }
    }
}

@Composable
private fun EmptyRecent() {
    ListRowCard(
        title = stringResource(R.string.home_empty_title),
        subtitle = stringResource(R.string.home_empty_body),
        icon = Icons.Outlined.HomeWork,
        accent = MaterialTheme.colorScheme.onSurfaceVariant,
        accentContainer = MaterialTheme.colorScheme.surfaceVariant,
        onClick = null,
    )
}

@Composable
private fun RecentInspectionRow(summary: InspectionSummary, onClick: () -> Unit, onLongClick: (() -> Unit)? = null) {
    val inspection = summary.inspection
    val signed = inspection.status == InspectionStatus.SIGNED
    val started = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(inspection.startedAt))
    val counts = pluralStringResource(R.plurals.rooms_count, summary.roomCount, summary.roomCount) + " · " +
        pluralStringResource(R.plurals.findings_count, summary.findingCount, summary.findingCount)
    val colors = MaterialTheme.colorScheme
    ListRowCard(
        title = inspection.flatLabel,
        subtitle = "$started · $counts",
        icon = if (signed) Icons.Outlined.VerifiedUser else Icons.Outlined.HomeWork,
        accent = if (signed) colors.onPrimaryContainer else colors.onSecondaryContainer,
        accentContainer = if (signed) colors.primaryContainer else colors.secondaryContainer,
        onClick = onClick,
        onLongClick = onLongClick,
        onLongClickLabel = stringResource(R.string.inspection_delete),
        trailing = {
            if (signed) {
                Pill(stringResource(R.string.status_signed), ResultColors.Ok.copy(alpha = 0.15f), ResultColors.Ok, icon = Icons.Outlined.CheckCircle)
            } else {
                Pill(stringResource(R.string.status_draft), colors.secondaryContainer, colors.onSecondaryContainer)
            }
        },
    )
}

@ThemePreviews
@Composable
private fun HomeTopPreview() = PreviewSurface {
    BrandHeader()
    HeroCard(onStart = {})
    RecentInspectionRow(
        InspectionSummary(Inspection("p", "Flat 4B, Tower 2", 0L, language = "en", appVersion = "preview", deviceModel = "preview"), 5, 3),
        onClick = {},
    )
    RecentInspectionRow(
        InspectionSummary(
            Inspection("q", "Villa 12", 0L, language = "en", appVersion = "preview", deviceModel = "preview", status = InspectionStatus.SIGNED),
            4,
            1,
        ),
        onClick = {},
    )
}
