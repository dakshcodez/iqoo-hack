package com.gharparakh.report

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.gharparakh.R
import com.gharparakh.data.InspectionRepository
import com.gharparakh.data.InspectionStatus
import com.gharparakh.data.SignedReport
import com.gharparakh.ui.appViewModel
import com.gharparakh.ui.components.AppScaffold
import com.gharparakh.ui.components.BigButton
import com.gharparakh.ui.components.BottomActionBar
import com.gharparakh.ui.components.IconBadge
import com.gharparakh.ui.components.PagePadding
import com.gharparakh.ui.components.SectionHeader
import com.gharparakh.ui.theme.GharParakhTheme
import com.gharparakh.ui.theme.ResultColors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.security.Signature
import java.text.DateFormat
import java.util.Date

data class SignSummary(val flatLabel: String, val rooms: Int, val findings: Int, val mediaFiles: Int)

data class SignDone(val report: SignedReport, val file: File)

data class SignUiState(
    val summary: SignSummary? = null,
    val availability: SigningAvailability = SigningAvailability.READY,
    val step: SignStep? = null,
    val done: SignDone? = null,
    val error: String? = null,
    val pdf: PdfState = PdfState.Idle,
    /** SHA-256 of report.json during signing, shown as it is computed. */
    val hash: String? = null,
    /** Signed in this visit and the seal has not played yet. */
    val sealPending: Boolean = false,
)

/** Making the PDF copy for sharing. [Ready] is consumed once by the screen, which opens the share sheet. */
sealed interface PdfState {
    data object Idle : PdfState
    data object Making : PdfState
    data class Ready(val file: File) : PdfState
    data class Failed(val message: String) : PdfState
}

class SignShareViewModel(
    private val inspectionId: String,
    private val inspections: InspectionRepository,
    private val reports: ReportService,
    availability: SigningAvailability,
) : ViewModel() {

    private val _state = MutableStateFlow(SignUiState(availability = availability))
    val state: StateFlow<SignUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch { load() }
    }

    private suspend fun load() {
        val snapshot = inspections.snapshot(inspectionId) ?: return
        val summary = SignSummary(
            flatLabel = snapshot.inspection.flatLabel,
            rooms = snapshot.rooms.size,
            findings = snapshot.findings.size,
            mediaFiles = snapshot.findings.sumOf { it.media.size },
        )
        val done = if (snapshot.inspection.status == InspectionStatus.SIGNED) {
            inspections.latestReport(inspectionId)?.let { SignDone(it, reports.bundleFile(it)) }
        } else {
            null
        }
        _state.update { it.copy(summary = summary, done = done) }
    }

    fun makePdf() {
        val done = _state.value.done ?: return
        if (_state.value.pdf == PdfState.Making) return
        _state.update { it.copy(pdf = PdfState.Making) }
        viewModelScope.launch {
            val result = runCatching { reports.ensurePdf(done.report) }
            _state.update {
                it.copy(pdf = result.fold({ f -> PdfState.Ready(f) }, { e -> PdfState.Failed(e.message ?: e.javaClass.simpleName) }))
            }
        }
    }

    fun pdfShared() = _state.update { it.copy(pdf = PdfState.Idle) }

    fun sealShown() = _state.update { it.copy(sealPending = false) }

    /** The user may add a fingerprint in Settings and come back, so this is re-read on resume. */
    fun refreshAvailability(availability: SigningAvailability) {
        _state.update { it.copy(availability = availability) }
    }

    fun sign(unlock: suspend (Signature) -> AuthOutcome) {
        if (_state.value.step != null) return
        _state.update { it.copy(error = null, hash = null) }
        viewModelScope.launch {
            val outcome = reports.sign(
                inspectionId,
                onStep = { step -> _state.update { it.copy(step = step) } },
                unlock = unlock,
                onHash = { hash -> _state.update { it.copy(hash = hash) } },
            )
            _state.update {
                when (outcome) {
                    is SignOutcome.Signed -> it.copy(step = null, done = SignDone(outcome.report, outcome.bundle), sealPending = true)
                    SignOutcome.Cancelled -> it.copy(step = null)
                    is SignOutcome.Failed -> it.copy(step = null, error = outcome.message)
                }
            }
        }
    }
}

@Composable
fun SignShareScreen(inspectionId: String, onBack: () -> Unit, onVerify: (uri: String) -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current as FragmentActivity
    val vm = appViewModel(key = inspectionId) {
        SignShareViewModel(inspectionId, it.inspections, it.reports, signingAvailability(context))
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val done = state.done
    val pdf = state.pdf
    LaunchedEffect(pdf) {
        if (pdf is PdfState.Ready) {
            sharePdf(context, pdf.file)
            vm.pdfShared()
        }
    }
    LifecycleResumeEffect(vm) {
        vm.refreshAvailability(signingAvailability(context))
        onPauseOrDispose { }
    }

    val promptTitle = stringResource(R.string.sign_prompt_title)
    val promptSubtitle = stringResource(R.string.sign_prompt_subtitle)
    val promptCancel = stringResource(R.string.sign_prompt_cancel)
    val ready = state.availability == SigningAvailability.READY

    AppScaffold(
        title = stringResource(R.string.title_sign),
        onBack = onBack,
        bottomBar = {
            BottomActionBar {
                when {
                    done != null -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        BigButton(stringResource(R.string.sign_share), { shareBundle(context, done.file) }, icon = Icons.Outlined.Share)
                        BigButton(
                            stringResource(if (state.pdf == PdfState.Making) R.string.pdf_making else R.string.sign_share_pdf),
                            vm::makePdf,
                            icon = Icons.Outlined.PictureAsPdf,
                            primary = false,
                            enabled = state.pdf != PdfState.Making,
                        )
                        BigButton(
                            stringResource(R.string.sign_verify_here),
                            { onVerify(Uri.fromFile(done.file).toString()) },
                            icon = Icons.Outlined.VerifiedUser,
                            primary = false,
                        )
                    }
                    else -> BigButton(
                        text = stringResource(if (state.error != null) R.string.sign_retry else R.string.sign_action),
                        onClick = { vm.sign { sig -> activity.unlockForSigning(sig, promptTitle, promptSubtitle, promptCancel) } },
                        icon = Icons.Outlined.Fingerprint,
                        enabled = ready && state.step == null && state.summary != null,
                    )
                }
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
            if (done != null) {
                DoneCard(state.summary?.flatLabel.orEmpty(), done, animate = state.sealPending, onSealShown = vm::sealShown)
                (state.pdf as? PdfState.Failed)?.let {
                    NoticeCard(Icons.Outlined.ErrorOutline, stringResource(R.string.pdf_failed, it.message), ResultColors.Defect)
                }
            } else {
                state.summary?.let { ReadyCard(it) }
                state.step?.let { SigningProgress(it, state.hash) }
                state.error?.let { NoticeCard(Icons.Outlined.ErrorOutline, stringResource(R.string.sign_failed) + ". " + it, ResultColors.Defect) }
                if (!ready) {
                    val reason = when (state.availability) {
                        SigningAvailability.NO_HARDWARE -> R.string.sign_unavailable_no_hardware
                        SigningAvailability.NONE_ENROLLED -> R.string.sign_unavailable_none_enrolled
                        else -> R.string.sign_unavailable_other
                    }
                    NoticeCard(Icons.Outlined.WarningAmber, stringResource(reason), ResultColors.Uncertain)
                }
                if (state.summary?.findings == 0 && state.step == null) {
                    NoticeCard(Icons.Outlined.Info, stringResource(R.string.sign_empty_warning), MaterialTheme.colorScheme.onSurfaceVariant)
                }
                SectionHeader(stringResource(R.string.sign_how_heading))
                HowRow(Icons.Outlined.Lock, stringResource(R.string.sign_how_seal))
                HowRow(Icons.Outlined.Fingerprint, stringResource(R.string.sign_how_key))
                HowRow(Icons.Outlined.Share, stringResource(R.string.sign_how_share))
                Text(
                    stringResource(R.string.limit_signature),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ReadyCard(summary: SignSummary) {
    val brand = GharParakhTheme.brand
    Column(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(brand.hero).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.sign_ready_title), style = MaterialTheme.typography.labelLarge, color = brand.onHeroMuted)
        Text(summary.flatLabel, style = MaterialTheme.typography.headlineSmall, color = brand.onHero)
        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            HeroStat(summary.rooms.toString(), stringResource(R.string.hub_rooms_heading))
            HeroStat(summary.findings.toString(), stringResource(R.string.stat_findings))
            HeroStat(summary.mediaFiles.toString(), stringResource(R.string.sign_stat_media))
        }
    }
}

@Composable
private fun HeroStat(value: String, label: String) {
    val brand = GharParakhTheme.brand
    Column {
        Text(value, style = MaterialTheme.typography.headlineMedium, color = brand.onHero)
        Text(label, style = MaterialTheme.typography.labelMedium, color = brand.onHeroMuted)
    }
}

@Composable
private fun HowRow(icon: ImageVector, text: String) {
    val colors = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.Top) {
        IconBadge(icon, colors.primaryContainer, colors.onPrimaryContainer, size = 38.dp, iconSize = 20.dp)
        Spacer(Modifier.width(14.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
fun NoticeCard(icon: ImageVector, text: String, accent: Color) {
    Row(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(accent.copy(alpha = 0.12f)).padding(14.dp),
        verticalAlignment = Alignment.Top,
    ) {
        androidx.compose.material3.Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun DoneCard(flatLabel: String, done: SignDone, animate: Boolean, onSealShown: () -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val haptic = LocalHapticFeedback.current
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(
            Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(ResultColors.Ok.copy(alpha = 0.14f)).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SealStamp(
                animate = animate,
                onLanded = {
                    haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                    onSealShown()
                },
            )
            Text(stringResource(R.string.sign_done_title), style = MaterialTheme.typography.headlineSmall)
            Text(flatLabel, style = MaterialTheme.typography.titleMedium, color = colors.onSurfaceVariant)
            Text(
                stringResource(R.string.sign_sealed_in, stringResource(securityLevelLabel(done.report.keySecurityLevel))),
                style = MaterialTheme.typography.bodyMedium,
                color = ResultColors.Ok,
            )
        }
        Text(stringResource(R.string.sign_done_body), style = MaterialTheme.typography.bodyMedium)
        Column(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.sign_detail_hash) + " · SHA-256", style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            HashText(done.report.payloadSha256, animate = animate, durationMs = 1400)
        }
        DetailRow(stringResource(R.string.sign_detail_time), DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(done.report.signedAt)))
        DetailRow(stringResource(R.string.sign_detail_key), stringResource(securityLevelLabel(done.report.keySecurityLevel)))
        DetailRow(stringResource(R.string.sign_detail_file), "${done.file.name} · ${Formatter.formatShortFileSize(context, done.file.length())}")
    }
}

@Composable
fun DetailRow(label: String, value: String, mono: Boolean = false) {
    Column(Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value,
            style = if (mono) MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace) else MaterialTheme.typography.bodyLarge,
        )
    }
}

fun securityLevelLabel(level: String): Int = when (level) {
    "STRONGBOX" -> R.string.level_strongbox
    "TRUSTED_ENVIRONMENT" -> R.string.level_tee
    "SOFTWARE" -> R.string.level_software
    else -> R.string.level_unknown
}

/** First 16 hex digits in groups of four, enough to read out and compare by eye. */
fun shortHash(hex: String): String = hex.take(16).chunked(4).joinToString(" ") + " …"

/** Shares a PDF from files/reports or cache/shared, the two folders the FileProvider exposes. */
fun sharePdf(context: Context, file: File) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND)
        .setType("application/pdf")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, context.getString(R.string.pdf_share_chooser)))
}

private fun shareBundle(context: Context, file: File) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND)
        .setType(BundleLayout.MIME_TYPE)
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, context.getString(R.string.sign_share_chooser)))
}
