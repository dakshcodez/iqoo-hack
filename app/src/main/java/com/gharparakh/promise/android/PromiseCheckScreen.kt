package com.gharparakh.promise.android

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.automirrored.outlined.FactCheck
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Remove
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gharparakh.R
import com.gharparakh.data.PromiseRequirement
import com.gharparakh.promise.PromiseComparator
import com.gharparakh.promise.PromiseStatus
import com.gharparakh.ui.components.AppScaffold
import com.gharparakh.ui.components.BigButton
import com.gharparakh.ui.components.PagePadding
import com.gharparakh.ui.components.Pill
import com.gharparakh.ui.components.SectionHeader
import com.gharparakh.ui.components.VerdictChip
import com.gharparakh.ui.components.VerdictTone
import com.gharparakh.ui.theme.GharParakhTheme
import com.gharparakh.ui.theme.ResultColors
import java.io.File

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PromiseCheckScreen(
    inspectionId: String,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val vm: PromiseCheckViewModel = viewModel(
        key = "promisecheck-$inspectionId",
        factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T =
                PromiseCheckViewModel(context.applicationContext as android.app.Application, inspectionId) as T
        },
    )
    val state by vm.state.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    var showRawOcr by rememberSaveable { mutableStateOf(false) }
    var showJson by rememberSaveable { mutableStateOf(false) }

    // Camera capture URI holder for document pages & property verification photos
    // Saveable: the activity can be recreated while the camera app is open (rotation, memory).
    var pendingDocCameraUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var pendingVerifyId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingVerifyUri by rememberSaveable { mutableStateOf<Uri?>(null) }

    fun newTempPhotoUri(prefix: String): Uri {
        val dir = File(context.cacheDir, "shared").apply { mkdirs() }
        val file = File(dir, "${prefix}_${System.currentTimeMillis()}.jpg")
        return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    }

    val pdfPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(vm::ingestPdf)
    }
    val multiImagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNotEmpty()) vm.ingestDocumentImages(uris)
    }
    val docCameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = pendingDocCameraUri
        if (ok && uri != null) vm.ingestDocumentImages(listOf(uri))
    }
    val verifyCameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val req = vm.state.value.requirements.firstOrNull { it.id == pendingVerifyId }
        val uri = pendingVerifyUri
        if (ok && req != null && uri != null) vm.inspectRequirementWithPhoto(req, uri)
    }
    var cameraPermAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val camPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) cameraPermAction?.invoke()
    }

    fun withCameraPermission(block: () -> Unit) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            block()
        } else {
            cameraPermAction = block
            camPermLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    AppScaffold(title = stringResource(R.string.title_promisecheck), onBack = onBack) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = PagePadding, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                PromiseHeroBanner(state)
            }

            if (state.processingBusy) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = colors.secondaryContainer)) {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
                            Spacer(Modifier.width(12.dp))
                            Text(state.busyMessage, style = MaterialTheme.typography.titleSmall)
                        }
                    }
                }
            }

            state.error?.let { err ->
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = colors.errorContainer)) {
                        Text(err, color = colors.onErrorContainer, modifier = Modifier.padding(14.dp))
                    }
                }
            }

            // Document Ingestion Card
            if (!state.signed) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLowest),
                        border = BorderStroke(1.dp, colors.outlineVariant),
                        shape = MaterialTheme.shapes.large,
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            SectionHeader(stringResource(R.string.promise_ingest_heading), trailing = if (state.pageCount > 0) pluralStringResource(R.plurals.promise_pages_short, state.pageCount, state.pageCount) else null)
                            Text(stringResource(R.string.promise_ingest_body), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                Button(
                                    onClick = { pdfPicker.launch(arrayOf("application/pdf")) },
                                    enabled = !state.processingBusy,
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                ) {
                                    Icon(Icons.Outlined.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.promise_upload_pdf))
                                }
                                Button(
                                    onClick = {
                                        withCameraPermission {
                                            val uri = newTempPhotoUri("spec_page")
                                            pendingDocCameraUri = uri
                                            docCameraLauncher.launch(uri)
                                        }
                                    },
                                    enabled = !state.processingBusy,
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                ) {
                                    Icon(Icons.Outlined.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.promise_scan_page))
                                }
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = { multiImagePicker.launch("image/*") },
                                    enabled = !state.processingBusy,
                                    modifier = Modifier.weight(1f).heightIn(min = 46.dp),
                                ) {
                                    Icon(Icons.Outlined.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.promise_multi_photos))
                                }
                                OutlinedButton(
                                    onClick = vm::loadSampleSpec,
                                    enabled = !state.processingBusy,
                                    modifier = Modifier.weight(1f).heightIn(min = 46.dp),
                                ) {
                                    Icon(Icons.Outlined.Description, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.promise_sample_spec))
                                }
                            }

                            if (state.llmPackAvailable) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(stringResource(R.string.promise_use_llm), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f).padding(end = 8.dp))
                                    Switch(checked = state.useLlmWhenAvailable, onCheckedChange = vm::toggleUseLlm)
                                }
                            }

                            state.lastOcrSource?.let { src ->
                                Text(
                                    state.lastOcrConfidence?.let { stringResource(R.string.promise_ocr_source, src, it) }
                                        ?: stringResource(R.string.promise_text_source, src),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = showRawOcr,
                                    onClick = { showRawOcr = !showRawOcr },
                                    label = { Text(stringResource(if (showRawOcr) R.string.promise_ocr_hide else R.string.promise_ocr_edit)) },
                                )
                                if (state.extractedJsonPreview.isNotBlank()) {
                                    FilterChip(
                                        selected = showJson,
                                        onClick = { showJson = !showJson },
                                        leadingIcon = { Icon(Icons.Outlined.Code, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                        label = { Text(stringResource(R.string.promise_structured_json)) },
                                    )
                                }
                            }

                            if (showRawOcr) {
                                OutlinedTextField(
                                    value = state.rawDocumentText,
                                    onValueChange = vm::updateRawText,
                                    label = { Text(stringResource(R.string.promise_raw_text_label)) },
                                    minLines = 5,
                                    maxLines = 10,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                BigButton(
                                    text = stringResource(R.string.promise_extract_btn),
                                    onClick = vm::extractSpecificationsFromText,
                                    icon = Icons.AutoMirrored.Outlined.FactCheck,
                                    enabled = state.rawDocumentText.isNotBlank() && !state.processingBusy,
                                )
                            }

                            if (showJson && state.extractedJsonPreview.isNotBlank()) {
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(MaterialTheme.shapes.medium)
                                        .background(colors.surfaceVariant)
                                        .horizontalScroll(rememberScrollState())
                                        .padding(12.dp),
                                ) {
                                    Text(
                                        state.extractedJsonPreview,
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Room & Status filters
            if (state.requirements.isNotEmpty()) {
                item {
                    SectionHeader(
                        stringResource(R.string.promise_comparison_heading),
                        trailing = pluralStringResource(R.plurals.promise_items_count, state.requirements.size, state.requirements.size),
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item {
                            FilterChip(
                                selected = state.filterStatus == null,
                                onClick = { vm.setFilter(status = null) },
                                label = { Text(stringResource(R.string.promise_filter_all, state.requirements.size)) },
                            )
                        }
                        item {
                            FilterChip(
                                selected = state.filterStatus == PromiseStatus.MATCHED.name,
                                onClick = { vm.setFilter(status = PromiseStatus.MATCHED.name) },
                                label = { Text(stringResource(R.string.promise_filter_matched, state.matchedCount)) },
                            )
                        }
                        item {
                            FilterChip(
                                selected = state.filterStatus == PromiseStatus.POSSIBLE_MISMATCH.name,
                                onClick = { vm.setFilter(status = PromiseStatus.POSSIBLE_MISMATCH.name) },
                                label = { Text(stringResource(R.string.promise_filter_mismatch)) },
                            )
                        }
                        item {
                            FilterChip(
                                selected = state.filterStatus == PromiseStatus.MISSING.name,
                                onClick = { vm.setFilter(status = PromiseStatus.MISSING.name) },
                                label = { Text(stringResource(R.string.promise_filter_missing)) },
                            )
                        }
                        item {
                            FilterChip(
                                selected = state.filterStatus == PromiseStatus.REQUIRES_MANUAL_VERIFICATION.name,
                                onClick = { vm.setFilter(status = PromiseStatus.REQUIRES_MANUAL_VERIFICATION.name) },
                                label = { Text(stringResource(R.string.promise_filter_manual, state.manualCount)) },
                            )
                        }
                    }
                }

                items(state.filteredRequirements, key = { it.id }) { req ->
                    RequirementComparisonCard(
                        req = req,
                        expanded = state.activeReqId == req.id,
                        signed = state.signed,
                        onToggleExpand = { vm.selectRequirement(if (state.activeReqId == req.id) null else req.id) },
                        onCameraVerify = {
                            withCameraPermission {
                                val uri = newTempPhotoUri("verify_${req.id.take(6)}")
                                pendingVerifyId = req.id
                                pendingVerifyUri = uri
                                verifyCameraLauncher.launch(uri)
                            }
                        },
                        onSaveManual = { present, qty, brand, matOk, brandOk, note ->
                            vm.updateManualVerification(req, present, qty, brand, matOk, brandOk, note)
                        },
                    )
                }
            }

            item {
                Text(
                    stringResource(R.string.promise_honest_limit),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
}

@androidx.annotation.StringRes
private fun PromiseStatus.labelRes(): Int = when (this) {
    PromiseStatus.MATCHED -> R.string.promise_status_matched
    PromiseStatus.MISSING -> R.string.promise_status_missing
    PromiseStatus.POSSIBLE_MISMATCH -> R.string.promise_status_possible_mismatch
    PromiseStatus.REQUIRES_MANUAL_VERIFICATION -> R.string.promise_status_manual
}

@Composable
private fun PromiseHeroBanner(state: PromiseCheckUiState) {
    val brand = GharParakhTheme.brand
    Column(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(brand.hero)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            stringResource(R.string.promise_hero_title),
            style = MaterialTheme.typography.headlineSmall,
            color = brand.onHero,
        )
        Text(
            stringResource(R.string.promise_hero_body),
            style = MaterialTheme.typography.bodyMedium,
            color = brand.onHeroMuted,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(stringResource(R.string.promise_pill_matched, state.matchedCount), ResultColors.Ok, ResultColors.OnOk)
            Pill(stringResource(R.string.promise_pill_discrepancies, state.mismatchCount), ResultColors.Defect, ResultColors.OnDefect)
            Pill(stringResource(R.string.promise_pill_manual, state.manualCount), ResultColors.Uncertain, ResultColors.OnUncertain)
        }
    }
}

@Composable
private fun RequirementComparisonCard(
    req: PromiseRequirement,
    expanded: Boolean,
    signed: Boolean,
    onToggleExpand: () -> Unit,
    onCameraVerify: () -> Unit,
    onSaveManual: (Boolean, Int?, String?, Boolean, Boolean, String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val status = runCatching { PromiseStatus.valueOf(req.status) }.getOrDefault(PromiseStatus.REQUIRES_MANUAL_VERIFICATION)
    val tone = when (status) {
        PromiseStatus.MATCHED -> VerdictTone.OK
        PromiseStatus.MISSING, PromiseStatus.POSSIBLE_MISMATCH -> VerdictTone.DEFECT
        PromiseStatus.REQUIRES_MANUAL_VERIFICATION -> VerdictTone.UNCERTAIN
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
                    Text(req.roomName.uppercase(), style = MaterialTheme.typography.labelSmall, color = colors.primary)
                    Text(req.itemName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
                VerdictChip(stringResource(status.labelRes()), tone)
            }

            // Contract vs Reality Table Row
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.promise_col_promised), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    Text(PromiseComparator.formatPromised(req), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                }
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.promise_col_observed), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    Text(
                        req.observedCondition.ifBlank { stringResource(R.string.promise_awaiting_check) },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            if (req.ocrLabelText != null || req.detectedObjects != null) {
                Text(
                    listOfNotNull(
                        req.detectedObjects?.let { stringResource(R.string.promise_vision_detected, it) },
                        req.ocrLabelText?.let { stringResource(R.string.promise_ocr_label_text, it.replace("\n", " ").take(70)) },
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
            }

            if (expanded && !signed) {
                HorizontalDivider(color = colors.outlineVariant, modifier = Modifier.padding(vertical = 4.dp))

                var present by remember(req.id, req.observedQuantity) { mutableStateOf((req.observedQuantity ?: 1) > 0) }
                var qty by remember(req.id, req.observedQuantity) { mutableStateOf(req.observedQuantity ?: req.expectedQuantity ?: 1) }
                var brandInput by remember(req.id, req.observedBrand) { mutableStateOf(req.observedBrand.orEmpty()) }
                var confirmBrand by remember(req.id) { mutableStateOf(false) }
                var confirmMat by remember(req.id) { mutableStateOf(false) }
                var note by remember(req.id) { mutableStateOf("") }

                Text(stringResource(R.string.promise_doc_excerpt, req.rawExcerpt), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)

                Button(
                    onClick = onCameraVerify,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Outlined.CameraAlt, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.promise_verify_camera))
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = present, onCheckedChange = { present = it })
                        Text(stringResource(R.string.promise_item_present), style = MaterialTheme.typography.bodyMedium)
                    }
                    if (present) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { if (qty > 0) qty-- }) { Icon(Icons.Outlined.Remove, contentDescription = stringResource(R.string.promise_qty_less)) }
                            Text(stringResource(R.string.promise_qty, qty), style = MaterialTheme.typography.titleSmall)
                            IconButton(onClick = { qty++ }) { Icon(Icons.Outlined.Add, contentDescription = stringResource(R.string.promise_qty_more)) }
                        }
                    }
                }

                if (present && req.expectedBrand != null) {
                    OutlinedTextField(
                        value = brandInput,
                        onValueChange = { brandInput = it },
                        label = { Text(stringResource(R.string.promise_observed_brand, req.expectedBrand.orEmpty())) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = confirmBrand, onCheckedChange = { confirmBrand = it })
                        Text(stringResource(R.string.promise_confirm_brand), style = MaterialTheme.typography.bodySmall)
                    }
                }

                val matOrFin = listOfNotNull(req.expectedMaterial, req.expectedFinish).joinToString(", ")
                if (present && matOrFin.isNotEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = confirmMat, onCheckedChange = { confirmMat = it })
                        Text(stringResource(R.string.promise_confirm_material, matOrFin), style = MaterialTheme.typography.bodySmall)
                    }
                }

                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text(stringResource(R.string.promise_note_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                BigButton(
                    text = stringResource(R.string.promise_update_status),
                    onClick = {
                        onSaveManual(present, if (present) qty else 0, brandInput, confirmMat, confirmBrand, note)
                    },
                    icon = Icons.Outlined.CheckCircle,
                )
            }
        }
    }
}
