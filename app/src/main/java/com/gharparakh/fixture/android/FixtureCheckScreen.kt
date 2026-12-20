package com.gharparakh.fixture.android

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DoorFront
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Kitchen
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gharparakh.R
import com.gharparakh.data.FixtureCommissionCheck
import com.gharparakh.fixture.FixtureCategory
import com.gharparakh.fixture.FixtureCommissioningLogic
import com.gharparakh.fixture.FixtureOpStatus
import com.gharparakh.ui.components.AppScaffold
import com.gharparakh.ui.components.BigButton
import com.gharparakh.ui.components.PagePadding
import com.gharparakh.ui.components.Pill
import com.gharparakh.ui.components.VerdictChip
import com.gharparakh.ui.components.VerdictTone
import com.gharparakh.ui.theme.GharParakhTheme
import com.gharparakh.ui.theme.ResultColors
import java.io.File

@Composable
fun FixtureCheckScreen(
    inspectionId: String,
    initialRoomId: String? = null,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val vm: FixtureCheckViewModel = viewModel(
        key = "fixture-$inspectionId",
        factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                FixtureCheckViewModel(context.applicationContext as android.app.Application, inspectionId, initialRoomId) as T
        },
    )
    val state by vm.state.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme

    // Saveable: the activity can be recreated while the camera app is open (rotation, memory).
    var pendingPhotoId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingPhotoUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var pendingVideoId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingVideoUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var pendingAudioItem by remember { mutableStateOf<FixtureCommissionCheck?>(null) }
    var newFixtureName by remember { mutableStateOf("") }

    fun newTempUri(ext: String): Uri {
        val dir = File(context.cacheDir, "shared").apply { mkdirs() }
        val file = File(dir, "fixture_${System.currentTimeMillis()}.$ext")
        return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    }

    val photoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val item = vm.state.value.items.firstOrNull { it.id == pendingPhotoId }
        val uri = pendingPhotoUri
        if (ok && item != null && uri != null) vm.attachPhotoAndAnalyze(item, uri)
    }
    val videoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CaptureVideo()) { ok ->
        val item = vm.state.value.items.firstOrNull { it.id == pendingVideoId }
        val uri = pendingVideoUri
        if (ok && item != null && uri != null) vm.attachPlumbingVideoKeyframe(item, uri)
    }
    var camAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val camPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) camAction?.invoke()
    }
    val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val item = pendingAudioItem
        if (granted && item != null) {
            @Suppress("MissingPermission")
            vm.recordOperationAudio(item)
        }
    }

    fun withCamera(action: () -> Unit) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            action()
        } else {
            camAction = action
            camPerm.launch(Manifest.permission.CAMERA)
        }
    }

    fun triggerAudio(item: FixtureCommissionCheck) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            @Suppress("MissingPermission")
            vm.recordOperationAudio(item)
        } else {
            pendingAudioItem = item
            micPerm.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val player = remember { mutableStateOf<MediaPlayer?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            player.value?.release()
            player.value = null
        }
    }

    AppScaffold(title = stringResource(R.string.title_fixturecheck), onBack = onBack) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = PagePadding, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                val brand = GharParakhTheme.brand
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.large)
                        .background(brand.hero)
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(stringResource(R.string.fixture_hero_title), style = MaterialTheme.typography.headlineSmall, color = brand.onHero)
                    Text(stringResource(R.string.fixture_hero_body), style = MaterialTheme.typography.bodyMedium, color = brand.onHeroMuted)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Pill(stringResource(R.string.fixture_pill_tested, state.testedCount, state.items.size), ResultColors.Ok, ResultColors.OnOk)
                        Pill(stringResource(R.string.fixture_pill_issues, state.issueCount), ResultColors.Defect, ResultColors.OnDefect)
                    }
                }
            }

            // Room selector
            if (state.rooms.isNotEmpty()) {
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(state.rooms, key = { it.id }) { room ->
                            FilterChip(
                                selected = room.id == state.activeRoom?.id,
                                onClick = { vm.selectRoom(room.id) },
                                label = { Text(room.name) },
                            )
                        }
                    }
                }
            }

            // 4 Commissioning Category Tabs
            item {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    val cats = listOf(
                        FixtureCategory.ELECTRICAL to Icons.Outlined.Bolt,
                        FixtureCategory.DOOR_WINDOW to Icons.Outlined.DoorFront,
                        FixtureCategory.PLUMBING to Icons.Outlined.WaterDrop,
                        FixtureCategory.APPLIANCE to Icons.Outlined.Kitchen,
                    )
                    cats.forEachIndexed { idx, (cat, icon) ->
                        SegmentedButton(
                            selected = state.activeCategory == cat,
                            onClick = { vm.selectCategory(cat) },
                            shape = SegmentedButtonDefaults.itemShape(idx, cats.size),
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                            icon = {},
                        ) {
                            Text(
                                stringResource(cat.shortTitleRes()),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
            }

            // Mandatory Electrical Safety Guard Banner
            if (state.activeCategory == FixtureCategory.ELECTRICAL) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = colors.errorContainer),
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.WarningAmber, contentDescription = null, tint = colors.error, modifier = Modifier.size(26.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(stringResource(R.string.fixture_electrical_safety), style = MaterialTheme.typography.bodySmall, color = colors.onErrorContainer, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            } else if (state.activeCategory == FixtureCategory.DOOR_WINDOW) {
                item {
                    Text(stringResource(R.string.fixture_lock_honesty), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }

            state.busyMessage?.let { msg ->
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = colors.secondaryContainer)) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(msg, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }

            items(state.categoryItems, key = { it.id }) { item ->
                FixtureItemCard(
                    item = item,
                    expanded = state.expandedId == item.id,
                    signed = state.signed,
                    isRecordingAudio = state.recordingForId == item.id,
                    aiHint = state.aiHintByItem[item.id],
                    onToggleExpand = { vm.toggleExpand(item.id) },
                    onCapturePhoto = {
                        withCamera {
                            val uri = newTempUri("jpg")
                            pendingPhotoId = item.id
                            pendingPhotoUri = uri
                            photoLauncher.launch(uri)
                        }
                    },
                    onCaptureVideo = {
                        withCamera {
                            val uri = newTempUri("mp4")
                            pendingVideoId = item.id
                            pendingVideoUri = uri
                            videoLauncher.launch(uri)
                        }
                    },
                    onRecordAudio = { triggerAudio(item) },
                    onPlayAudio = {
                        vm.resolveMediaFile(item.audioPath)?.let { f ->
                            player.value?.release()
                            player.value = runCatching {
                                MediaPlayer().apply { setDataSource(f.absolutePath); prepare(); start() }
                            }.getOrNull()
                        }
                    },
                    onSave = { status, tot, work, brand, model, serial, confirmed, notes ->
                        vm.saveFixtureEvaluation(item, status, tot, work, brand, model, serial, confirmed, notes)
                    },
                )
            }

            if (!state.signed) {
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = newFixtureName,
                            onValueChange = { newFixtureName = it },
                            label = { Text(stringResource(R.string.fixture_add_item_label, stringResource(state.activeCategory.titleRes()), state.activeRoom?.name.orEmpty())) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = {
                                vm.addCustomFixture(newFixtureName)
                                newFixtureName = ""
                            },
                            enabled = newFixtureName.isNotBlank(),
                            modifier = Modifier.heightIn(min = 52.dp),
                        ) {
                            Icon(Icons.Outlined.Add, contentDescription = stringResource(R.string.fixture_add_cd))
                        }
                    }
                }
            }
        }
    }
}

@androidx.annotation.StringRes
private fun FixtureCategory.titleRes(): Int = when (this) {
    FixtureCategory.ELECTRICAL -> R.string.fixture_cat_electrical
    FixtureCategory.DOOR_WINDOW -> R.string.fixture_cat_door_window
    FixtureCategory.PLUMBING -> R.string.fixture_cat_plumbing
    FixtureCategory.APPLIANCE -> R.string.fixture_cat_appliance
}

@androidx.annotation.StringRes
private fun FixtureCategory.shortTitleRes(): Int =
    if (this == FixtureCategory.DOOR_WINDOW) R.string.fixture_cat_door_window_short else titleRes()

@androidx.annotation.StringRes
private fun FixtureOpStatus.labelRes(): Int = when (this) {
    FixtureOpStatus.UNTESTED -> R.string.fixture_status_untested
    FixtureOpStatus.WORKING -> R.string.fixture_status_working
    FixtureOpStatus.NOT_WORKING -> R.string.fixture_status_not_working
    FixtureOpStatus.INTERMITTENT -> R.string.fixture_status_intermittent
    FixtureOpStatus.DAMAGED -> R.string.fixture_status_damaged
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FixtureItemCard(
    item: FixtureCommissionCheck,
    expanded: Boolean,
    signed: Boolean,
    isRecordingAudio: Boolean,
    aiHint: String?,
    onToggleExpand: () -> Unit,
    onCapturePhoto: () -> Unit,
    onCaptureVideo: () -> Unit,
    onRecordAudio: () -> Unit,
    onPlayAudio: () -> Unit,
    onSave: (FixtureOpStatus, Int?, Int?, String?, String?, String?, Boolean, String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val curStatus = runCatching { FixtureOpStatus.valueOf(item.status) }.getOrDefault(FixtureOpStatus.UNTESTED)
    val tone = when (curStatus) {
        FixtureOpStatus.WORKING -> if (FixtureCommissioningLogic.shouldCreateFinding(item)) VerdictTone.DEFECT else VerdictTone.OK
        FixtureOpStatus.UNTESTED -> VerdictTone.UNCERTAIN
        else -> VerdictTone.DEFECT
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLowest),
        border = BorderStroke(1.dp, if (expanded) colors.primary else colors.outlineVariant),
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onToggleExpand),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(item.fixtureName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    item.promisedSpec?.let { spec ->
                        Text(stringResource(R.string.fixture_promised_spec, spec), style = MaterialTheme.typography.labelSmall, color = colors.primary)
                    }
                }
                VerdictChip(stringResource(curStatus.labelRes()), tone)
            }

            if (curStatus != FixtureOpStatus.UNTESTED) {
                Text(
                    FixtureCommissioningLogic.formatObservedSummary(item),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }

            aiHint?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = colors.primary)
            }

            if (expanded && !signed) {
                HorizontalDivider(color = colors.outlineVariant, modifier = Modifier.padding(vertical = 4.dp))

                // An untested item starts with nothing chosen: the buyer picks what they saw.
                var status by remember(item.id, item.status) {
                    mutableStateOf(if (curStatus == FixtureOpStatus.UNTESTED) null else curStatus)
                }
                var totalPts by remember(item.id, item.totalPoints) { mutableStateOf(item.totalPoints ?: 4) }
                var workingPts by remember(item.id, item.workingPoints) {
                    mutableStateOf(if (curStatus == FixtureOpStatus.UNTESTED) 0 else item.workingPoints ?: item.totalPoints ?: 4)
                }
                var brand by remember(item.id, item.brand) { mutableStateOf(item.brand.orEmpty()) }
                var modelNo by remember(item.id, item.modelNumber) { mutableStateOf(item.modelNumber.orEmpty()) }
                var serialNo by remember(item.id, item.serialNumber) { mutableStateOf(item.serialNumber.orEmpty()) }
                var confirmed by remember(item.id, item.userConfirmed) { mutableStateOf(item.userConfirmed) }
                var notes by remember(item.id, item.notes) { mutableStateOf(item.notes) }

                // Evidence Capture Actions
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(onClick = onCapturePhoto, modifier = Modifier.weight(1f).heightIn(min = 46.dp)) {
                        Icon(Icons.Outlined.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            stringResource(
                                when (item.category) {
                                    FixtureCategory.ELECTRICAL.name -> R.string.fixture_scan_switchboard
                                    FixtureCategory.APPLIANCE.name -> R.string.fixture_scan_label
                                    else -> R.string.fixture_capture_photo
                                },
                            ),
                        )
                    }
                    if (item.category == FixtureCategory.DOOR_WINDOW.name || item.category == FixtureCategory.PLUMBING.name) {
                        OutlinedButton(
                            onClick = onRecordAudio,
                            enabled = !isRecordingAudio,
                            modifier = Modifier.weight(1f).heightIn(min = 46.dp),
                        ) {
                            Icon(Icons.Outlined.GraphicEq, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(if (isRecordingAudio) R.string.fixture_recording else R.string.fixture_record_audio))
                        }
                    }
                }

                if (item.category == FixtureCategory.PLUMBING.name) {
                    OutlinedButton(onClick = onCaptureVideo, modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)) {
                        Icon(Icons.Outlined.Videocam, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.fixture_record_video))
                    }
                }

                if (item.audioPath != null) {
                    OutlinedButton(onClick = onPlayAudio, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.fixture_play_audio))
                    }
                }

                Text(stringResource(R.string.fixture_op_status), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(FixtureOpStatus.WORKING, FixtureOpStatus.NOT_WORKING, FixtureOpStatus.INTERMITTENT, FixtureOpStatus.DAMAGED).forEach { opt ->
                        FilterChip(
                            selected = status == opt,
                            onClick = {
                                status = opt
                                if (opt == FixtureOpStatus.WORKING && workingPts == 0) workingPts = totalPts
                            },
                            label = { Text(stringResource(opt.labelRes())) },
                        )
                    }
                }

                if (item.category == FixtureCategory.ELECTRICAL.name) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.fixture_total_points))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { if (totalPts > 1) { totalPts--; workingPts = minOf(workingPts, totalPts) } }) {
                                Icon(Icons.Outlined.Remove, contentDescription = null)
                            }
                            Text("$totalPts", fontWeight = FontWeight.Bold)
                            IconButton(onClick = { totalPts++ }) { Icon(Icons.Outlined.Add, contentDescription = null) }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.fixture_working_points))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { if (workingPts > 0) workingPts-- }) { Icon(Icons.Outlined.Remove, contentDescription = null) }
                            Text("$workingPts / $totalPts", fontWeight = FontWeight.Bold)
                            IconButton(onClick = { if (workingPts < totalPts) workingPts++ }) { Icon(Icons.Outlined.Add, contentDescription = null) }
                        }
                    }
                }

                if (item.category == FixtureCategory.APPLIANCE.name || item.category == FixtureCategory.ELECTRICAL.name) {
                    OutlinedTextField(
                        value = brand,
                        onValueChange = { brand = it },
                        label = { Text(stringResource(R.string.fixture_brand_label)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (item.category == FixtureCategory.APPLIANCE.name) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = modelNo,
                            onValueChange = { modelNo = it },
                            label = { Text(stringResource(R.string.fixture_model_no)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = serialNo,
                            onValueChange = { serialNo = it },
                            label = { Text(stringResource(R.string.fixture_serial_no)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text(stringResource(R.string.fixture_notes_label)) },
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = confirmed, onCheckedChange = { confirmed = it })
                    Text(stringResource(R.string.fixture_confirm_tested), style = MaterialTheme.typography.bodySmall)
                }

                BigButton(
                    text = stringResource(R.string.fixture_save_result),
                    onClick = {
                        val chosen = status ?: return@BigButton
                        onSave(
                            chosen,
                            if (item.category == FixtureCategory.ELECTRICAL.name) totalPts else item.totalPoints,
                            if (item.category == FixtureCategory.ELECTRICAL.name) workingPts else item.workingPoints,
                            brand,
                            modelNo,
                            serialNo,
                            confirmed,
                            notes,
                        )
                    },
                    icon = Icons.Outlined.CheckCircle,
                    enabled = confirmed && status != null,
                )
            }
        }
    }
}
