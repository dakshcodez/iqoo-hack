package com.gharparakh.report

import android.content.ContentResolver
import android.content.Context
import android.os.Build
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FactCheck
import androidx.compose.material.icons.outlined.ElectricalServices
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.GppBad
import androidx.compose.material.icons.outlined.GppGood
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.RemoveCircleOutline
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.gharparakh.R
import com.gharparakh.data.FindingType
import com.gharparakh.data.Hashing
import com.gharparakh.ui.appViewModel
import com.gharparakh.ui.components.AppScaffold
import com.gharparakh.ui.components.BigButton
import com.gharparakh.ui.components.BottomActionBar
import com.gharparakh.ui.components.ConfidenceChip
import com.gharparakh.ui.components.IconBadge
import com.gharparakh.ui.components.ListRowCard
import com.gharparakh.ui.components.PagePadding
import com.gharparakh.ui.components.Pill
import com.gharparakh.ui.components.SectionHeader
import com.gharparakh.ui.icon
import com.gharparakh.ui.labelRes
import com.gharparakh.ui.theme.GharParakhTheme
import com.gharparakh.ui.theme.ResultColors
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

data class VerifierUiState(
    val loading: Boolean = false,
    val fileName: String? = null,
    val original: BundleContents? = null,
    val result: VerificationResult? = null,
    /** Set while the tamper test's edited copy is shown. */
    val tamper: Tamper.Edit? = null,
    val showRaw: Boolean = false,
    val error: String? = null,
    /** Where the file came from, so the PDF copy can be made from it again. */
    val uri: Uri? = null,
    val pdf: PdfState = PdfState.Idle,
    /** SHA-256 of the report.json now being checked: the file's, or the tamper test's edited copy's. */
    val currentHash: String? = null,
) {
    val currentReportBytes: ByteArray? get() = tamper?.reportBytes ?: original?.reportBytes
}

class VerifierViewModel(private val context: Context, initialUri: String?) : ViewModel() {
    private val resolver: ContentResolver = context.contentResolver
    private val _state = MutableStateFlow(VerifierUiState())
    val state: StateFlow<VerifierUiState> = _state.asStateFlow()

    init {
        initialUri?.let { open(Uri.parse(it)) }
    }

    fun open(uri: Uri) {
        _state.value = VerifierUiState(loading = true)
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val contents = checkNotNull(resolver.openInputStream(uri)) { "No data" }.use(BundleReader::read)
                    Triple(displayName(uri), contents, ReportVerifier.verify(contents))
                }
            }
            _state.value = loaded.fold(
                onSuccess = { (name, contents, result) ->
                    VerifierUiState(
                        fileName = name,
                        original = contents,
                        result = result,
                        uri = uri,
                        currentHash = contents.reportBytes?.let(Hashing::sha256Hex),
                    )
                },
                onFailure = { VerifierUiState(error = it.message ?: it.javaClass.simpleName) },
            )
        }
    }

    /** Re-runs verification on a copy with one character changed. */
    fun tamper() {
        val original = _state.value.original ?: return
        val edit = Tamper.changeOneCharacter(original.reportBytes ?: return) ?: return
        val result = ReportVerifier.verify(original.copy(reportBytes = edit.reportBytes))
        _state.update { it.copy(tamper = edit, result = result, showRaw = true, currentHash = Hashing.sha256Hex(edit.reportBytes)) }
    }

    fun restore() {
        val original = _state.value.original ?: return
        _state.update {
            it.copy(tamper = null, result = ReportVerifier.verify(original), currentHash = original.reportBytes?.let(Hashing::sha256Hex))
        }
    }

    fun toggleRaw() = _state.update { it.copy(showRaw = !it.showRaw) }

    /**
     * Makes a PDF copy of a report that passed every check. It is drawn from the file again, and
     * only if report.json still hashes to the value that was just verified.
     */
    fun makePdf() {
        val current = _state.value
        val result = current.result ?: return
        val uri = current.uri ?: return
        val verifiedHash = result.signature?.payloadSha256 ?: return
        if (!result.valid || current.tamper != null || current.pdf == PdfState.Making) return
        _state.update { it.copy(pdf = PdfState.Making) }
        viewModelScope.launch {
            val made = withContext(Dispatchers.IO) {
                runCatching {
                    val base = (current.fileName ?: "GharParakh-report").substringBeforeLast('.').replace(Regex("[^A-Za-z0-9._-]"), "_")
                    val target = File(File(context.cacheDir, "shared"), "$base.pdf")
                    val origin = PdfOrigin.Verifier("${Build.MANUFACTURER} ${Build.MODEL}", System.currentTimeMillis())
                    ReportPdf.make(context, { checkNotNull(resolver.openInputStream(uri)) { "No data" } }, target, origin, verifiedHash)
                    target
                }
            }
            _state.update { it.copy(pdf = made.fold({ f -> PdfState.Ready(f) }, { e -> PdfState.Failed(e.message ?: e.javaClass.simpleName) })) }
        }
    }

    fun pdfShared() = _state.update { it.copy(pdf = PdfState.Idle) }

    private fun displayName(uri: Uri): String? = when (uri.scheme) {
        ContentResolver.SCHEME_CONTENT -> resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
        else -> uri.lastPathSegment
    }
}

@Composable
fun VerifierScreen(initialUri: String?, onBack: () -> Unit) {
    val context = LocalContext.current
    val vm = appViewModel(key = "verifier:$initialUri") { VerifierViewModel(context.applicationContext, initialUri) }
    val state by vm.state.collectAsStateWithLifecycle()
    val pdf = state.pdf
    LaunchedEffect(pdf) {
        if (pdf is PdfState.Ready) {
            sharePdf(context, pdf.file)
            vm.pdfShared()
        }
    }
    // .gpr has no registered MIME type, so the picker shows all files.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::open) }
    val result = state.result

    AppScaffold(
        title = stringResource(R.string.title_verify),
        onBack = onBack,
        bottomBar = {
            BottomActionBar {
                BigButton(
                    stringResource(if (result == null) R.string.verify_choose else R.string.verify_choose_another),
                    { picker.launch(arrayOf("*/*")) },
                    icon = Icons.Outlined.FolderOpen,
                    primary = result == null,
                    enabled = !state.loading,
                )
            }
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = PagePadding, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            when {
                state.loading -> Row(Modifier.fillMaxWidth().padding(24.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                    Spacer(Modifier.width(14.dp))
                    Text(stringResource(R.string.verify_loading), style = MaterialTheme.typography.titleSmall)
                }
                result != null -> ResultContent(state, result, vm)
                else -> {
                    IntroCard()
                    state.error?.let { NoticeCard(Icons.Outlined.ErrorOutline, stringResource(R.string.verify_open_failed, it), ResultColors.Defect) }
                }
            }
        }
    }
}

@Composable
private fun IntroCard() {
    val brand = GharParakhTheme.brand
    Column(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(brand.hero).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconBadge(Icons.Outlined.VerifiedUser, Color.White.copy(alpha = 0.18f), brand.onHero, size = 52.dp, iconSize = 28.dp)
        Text(stringResource(R.string.verify_intro_title), style = MaterialTheme.typography.headlineSmall, color = brand.onHero)
        Text(stringResource(R.string.verify_intro_body), style = MaterialTheme.typography.bodyLarge, color = brand.onHeroMuted)
    }
}

@Composable
private fun ResultContent(state: VerifierUiState, result: VerificationResult, vm: VerifierViewModel) {
    val report = result.report
    val signature = result.signature

    Verdict(result, edited = state.tamper != null)
    state.tamper?.let {
        NoticeCard(
            Icons.Outlined.Edit,
            stringResource(R.string.verify_tamper_note, it.field, it.before.toString(), it.after.toString()),
            ResultColors.Uncertain,
        )
        TamperDiff(Tamper.snippet(it))
    }
    val signedHash = signature?.payloadSha256
    val currentHash = state.currentHash
    if (signedHash != null && currentHash != null) {
        HashCompare(signedHash, currentHash, animationKey = state.tamper?.index ?: -1)
    }

    SectionHeader(stringResource(R.string.verify_checks))
    result.checks.forEach { CheckRow(it, result.attestation) }
    result.attestation?.let {
        Text(
            stringResource(if (it.rootIsGoogle) R.string.verify_root_google else R.string.verify_root_unknown),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    if (report != null || signature != null) {
        SectionHeader(stringResource(R.string.verify_details))
        report?.let {
            DetailRow(stringResource(R.string.verify_flat), it.flatLabel)
            DetailRow(stringResource(R.string.verify_device), "${it.device.manufacturer} ${it.device.model} · Android ${it.device.android}")
        }
        signature?.let { DetailRow(stringResource(R.string.verify_signed_at), formatIso(it.signedAt)) }
        state.fileName?.let { DetailRow(stringResource(R.string.sign_detail_file), it) }
        result.keyFingerprint?.let { DetailRow(stringResource(R.string.verify_key_id), it, mono = true) }
        val level = result.attestation?.securityLevel?.name ?: signature?.keySecurityLevel
        level?.let { DetailRow(stringResource(R.string.sign_detail_key), stringResource(securityLevelLabel(it))) }
        result.attestation?.let { a ->
            DetailRow(
                stringResource(R.string.verify_key_unlock),
                stringResource(if (a.requiresBiometricEveryUse) R.string.verify_unlock_each_use else R.string.verify_unlock_unknown),
            )
            a.packageName?.let { DetailRow(stringResource(R.string.verify_app), it) }
        }
    }

    if (report != null) {
        SectionHeader(stringResource(R.string.verify_findings), trailing = report.findings.size.toString())
        if (report.findings.isEmpty()) {
            Text(stringResource(R.string.verify_no_findings), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val roomNames = report.rooms.associate { it.code to it.name }
        report.findings.forEach { f ->
            val type = runCatching { FindingType.valueOf(f.type.uppercase()) }.getOrNull()
            val changedFrom = f.originalType?.let { o ->
                val original = runCatching { FindingType.valueOf(o.uppercase()) }.getOrNull()
                stringResource(R.string.type_changed_from, original?.let { stringResource(it.labelRes()) } ?: o)
            }
            val colors = MaterialTheme.colorScheme
            ListRowCard(
                title = type?.let { stringResource(it.labelRes()) } ?: f.type,
                subtitle = listOfNotNull(roomNames[f.room] ?: f.room, changedFrom, f.surface, f.note.takeIf { it.isNotBlank() }).joinToString(" · "),
                icon = (type ?: FindingType.OTHER).icon(),
                accent = colors.onErrorContainer,
                accentContainer = colors.errorContainer,
                onClick = null,
                trailing = { f.confidence?.let { ConfidenceChip(it, isDefect = true) } },
            )
        }
        // Commissioning sections signed into the same report.json (GharParakh 2.0).
        val tiles = report.tileMaps.orEmpty().flatMap { it.tiles }.filter { it.samples > 0 }
        val promises = report.promiseChecks.orEmpty()
        val fixtures = report.fixtureChecks.orEmpty()
        if (tiles.isNotEmpty() || promises.isNotEmpty() || fixtures.isNotEmpty()) {
            SectionHeader(stringResource(R.string.verify_checks_heading))
            val colors = MaterialTheme.colorScheme
            if (tiles.isNotEmpty()) {
                ListRowCard(
                    title = stringResource(R.string.verify_checks_tiles, tiles.size),
                    subtitle = stringResource(
                        R.string.verify_checks_tiles_detail,
                        tiles.count { it.verdict == "acoustic_anomaly" },
                        tiles.count { it.verdict == "uncertain" },
                    ),
                    icon = Icons.Outlined.GridView,
                    accent = colors.onSecondaryContainer,
                    accentContainer = colors.secondaryContainer,
                    onClick = null,
                )
            }
            if (promises.isNotEmpty()) {
                ListRowCard(
                    title = stringResource(R.string.verify_checks_promises, promises.size),
                    subtitle = stringResource(
                        R.string.pdf_promise_summary,
                        promises.count { it.status == "matched" },
                        promises.count { it.status == "possible_mismatch" },
                        promises.count { it.status == "missing" },
                        promises.count { it.status == "requires_manual_verification" },
                    ),
                    icon = Icons.AutoMirrored.Outlined.FactCheck,
                    accent = colors.onPrimaryContainer,
                    accentContainer = colors.primaryContainer,
                    onClick = null,
                )
            }
            if (fixtures.isNotEmpty()) {
                ListRowCard(
                    title = stringResource(R.string.verify_checks_fixtures, fixtures.size),
                    subtitle = stringResource(
                        R.string.verify_checks_fixtures_detail,
                        fixtures.count { it.status == "working" },
                        fixtures.count { it.status in setOf("not_working", "intermittent", "damaged") },
                    ),
                    icon = Icons.Outlined.ElectricalServices,
                    accent = colors.onTertiaryContainer,
                    accentContainer = colors.tertiaryContainer,
                    onClick = null,
                )
            }
        }

        // Room sizes from the Final-round 3D capture, worded as estimates exactly as in the PDF.
        report.rooms.forEach { room ->
            val g = room.roomGeometry ?: return@forEach
            val source = stringResource(if (g.source == "ar") R.string.room_size_source_ar else R.string.room_size_source_manual)
            val sizes = stringResource(
                R.string.room_size_estimate,
                source,
                String.format(Locale.ROOT, "%.2f", g.floorArea),
                String.format(Locale.ROOT, "%.2f", g.ceilingHeight),
            )
            Text("${room.name}: $sizes", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    Text(stringResource(R.string.limit_signature), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

    if (result.valid && state.tamper == null && state.uri != null) {
        BigButton(
            stringResource(if (state.pdf == PdfState.Making) R.string.pdf_making else R.string.verify_share_pdf),
            vm::makePdf,
            icon = Icons.Outlined.PictureAsPdf,
            primary = false,
            enabled = state.pdf != PdfState.Making,
        )
        Text(stringResource(R.string.verify_pdf_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        (state.pdf as? PdfState.Failed)?.let {
            NoticeCard(Icons.Outlined.ErrorOutline, stringResource(R.string.pdf_failed, it.message), ResultColors.Defect)
        }
    }

    if (state.original?.reportBytes != null) {
        BigButton(
            stringResource(if (state.showRaw) R.string.verify_raw_hide else R.string.verify_raw_show),
            vm::toggleRaw,
            icon = Icons.Outlined.Code,
            primary = false,
        )
        if (state.tamper == null) {
            BigButton(stringResource(R.string.verify_tamper), vm::tamper, icon = Icons.Outlined.Edit, primary = false)
        } else {
            BigButton(stringResource(R.string.verify_restore), vm::restore, icon = Icons.Outlined.Restore, primary = false)
        }
        if (state.showRaw) RawReport(state.currentReportBytes?.decodeToString().orEmpty())
    }
}

@Composable
private fun Verdict(result: VerificationResult, edited: Boolean) {
    val valid = result.valid
    val accent by animateColorAsState(if (valid) ResultColors.Ok else ResultColors.Defect, tween(350), label = "verdict")
    val failure = result.firstFailure
    // The tamper test's failure shakes the banner once, with a reject buzz, so it reads on camera.
    val shake = remember { Animatable(0f) }
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(valid, edited) {
        if (edited && !valid) {
            haptic.performHapticFeedback(HapticFeedbackType.Reject)
            shake.animateTo(
                0f,
                keyframes {
                    durationMillis = 480
                    -22f at 60
                    18f at 130
                    -14f at 200
                    10f at 270
                    -5f at 340
                },
            )
        } else if (valid) {
            shake.snapTo(0f)
        }
    }
    Column(
        Modifier
            .fillMaxWidth()
            .graphicsLayer { translationX = shake.value.dp.toPx() }
            .clip(MaterialTheme.shapes.large)
            .background(accent)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (valid) Icons.Outlined.GppGood else Icons.Outlined.GppBad, null, tint = Color.White, modifier = Modifier.size(40.dp))
            Spacer(Modifier.width(12.dp))
            Text(
                stringResource(if (valid) R.string.verify_valid_title else R.string.verify_invalid_title),
                style = MaterialTheme.typography.headlineMedium,
                color = Color.White,
                modifier = Modifier.weight(1f),
            )
            if (edited) Pill(stringResource(R.string.verify_edited_badge), Color.White.copy(alpha = 0.22f), Color.White)
        }
        val body = if (valid || failure == null) {
            stringResource(R.string.verify_valid_body)
        } else {
            stringResource(failureSentence(failure.id))
        }
        Text(body, style = MaterialTheme.typography.bodyLarge, color = Color.White)
    }
}

@Composable
private fun CheckRow(check: Check, attestation: AttestationSummary?) {
    val (icon, tint) = when (check.status) {
        CheckStatus.PASS -> Icons.Outlined.CheckCircle to ResultColors.Ok
        CheckStatus.WARN -> Icons.Outlined.WarningAmber to ResultColors.Uncertain
        CheckStatus.FAIL -> Icons.Outlined.Cancel to ResultColors.Defect
        CheckStatus.SKIPPED -> Icons.Outlined.RemoveCircleOutline to MaterialTheme.colorScheme.outline
    }
    val detail = when {
        check.id == CheckId.ATTESTATION && attestation != null -> stringResource(securityLevelLabel(attestation.securityLevel.name))
        else -> check.detail
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Icon(icon, contentDescription = check.status.name, tint = tint, modifier = Modifier.size(26.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(checkLabel(check.id)), style = MaterialTheme.typography.titleSmall)
            if (!detail.isNullOrEmpty()) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun RawReport(text: String) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .horizontalScroll(rememberScrollState())
            .padding(12.dp),
    ) {
        Text(text, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
    }
}

private fun checkLabel(id: CheckId): Int = when (id) {
    CheckId.BUNDLE -> R.string.check_bundle
    CheckId.PAYLOAD_HASH -> R.string.check_payload
    CheckId.SIGNATURE -> R.string.check_signature
    CheckId.MEDIA -> R.string.check_media
    CheckId.ATTESTATION -> R.string.check_attestation
}

/** What the first failed check means, in plain words, for the red banner. */
private fun failureSentence(id: CheckId): Int = when (id) {
    CheckId.BUNDLE -> R.string.verify_fail_bundle
    CheckId.PAYLOAD_HASH -> R.string.verify_fail_payload
    CheckId.SIGNATURE -> R.string.verify_fail_signature
    CheckId.MEDIA -> R.string.verify_fail_media
    CheckId.ATTESTATION -> R.string.verify_fail_attestation
}

private fun formatIso(iso: String): String = runCatching {
    OffsetDateTime.parse(iso).format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT))
}.getOrDefault(iso)
