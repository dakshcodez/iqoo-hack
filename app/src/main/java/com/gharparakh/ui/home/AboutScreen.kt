package com.gharparakh.ui.home

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Engineering
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.gharparakh.tap.RuleClassifier
import com.gharparakh.tap.android.TapModelStore
import com.gharparakh.ui.appViewModel
import com.gharparakh.vision.android.CrackClassifier
import com.gharparakh.vision.android.HouseholdDetector
import com.gharparakh.vision.android.SurfaceSegmenter
import com.gharparakh.voice.android.VoiceLlmModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.gharparakh.BuildConfig
import com.gharparakh.R
import com.gharparakh.ui.components.AppScaffold
import com.gharparakh.ui.components.IconBadge
import com.gharparakh.ui.components.PagePadding
import com.gharparakh.ui.components.SectionHeader
import com.gharparakh.ui.theme.GharParakhTheme

/** One on-device model or rule, as the About screen lists it. */
data class AboutModel(
    @StringRes val title: Int,
    val name: String,
    val version: String,
    /** Null for a rule written in the app's code, which has no file and no separate licence. */
    val license: String?,
    val sha256: String?,
    /** Whether the model file ships in this build. A missing file means the fallback runs. */
    val present: Boolean,
    @StringRes val note: Int,
    /** What to say when the file is not there. */
    @StringRes val missing: Int = R.string.about_model_missing,
)

/**
 * Lists what actually runs: the tap classifier TapSound would load now, and each bundled model
 * file with its licence and fingerprint. Read off the main thread (asset reads).
 */
class AboutViewModel(private val context: Context) : ViewModel() {
    private val _models = MutableStateFlow<List<AboutModel>>(emptyList())
    val models: StateFlow<List<AboutModel>> = _models.asStateFlow()

    init {
        viewModelScope.launch { _models.value = withContext(Dispatchers.IO) { load() } }
    }

    private fun load(): List<AboutModel> {
        val assets = runCatching { context.assets.list("models")?.toSet() }.getOrNull().orEmpty()
        val tap = TapModelStore.load(context)
        val tapIsRule = tap is RuleClassifier
        return listOf(
            AboutModel(
                R.string.about_model_vision,
                CrackClassifier.INFO.name,
                CrackClassifier.INFO.version,
                CrackClassifier.INFO.license,
                CrackClassifier.INFO.sha256,
                present = CrackClassifier.FILE in assets,
                note = R.string.about_model_vision_note,
            ),
            AboutModel(
                R.string.about_model_scene_seg,
                SurfaceSegmenter.INFO.name,
                SurfaceSegmenter.INFO.version,
                SurfaceSegmenter.INFO.license,
                SurfaceSegmenter.INFO.sha256,
                present = SurfaceSegmenter.FILE in assets,
                note = R.string.about_model_scene_note,
            ),
            AboutModel(
                R.string.about_model_scene_det,
                HouseholdDetector.INFO.name,
                HouseholdDetector.INFO.version,
                HouseholdDetector.INFO.license,
                HouseholdDetector.INFO.sha256,
                present = HouseholdDetector.FILE in assets,
                note = R.string.about_model_scene_note,
            ),
            AboutModel(
                R.string.about_model_voice,
                VoiceLlmModel.INFO.name,
                VoiceLlmModel.INFO.version,
                VoiceLlmModel.INFO.license,
                VoiceLlmModel.INFO.sha256,
                // A one-time model pack, not in the APK: present only once it has been copied in.
                present = VoiceLlmModel.packFile(context)?.isFile == true,
                note = R.string.about_model_voice_note,
                missing = R.string.about_model_voice_missing,
            ),
            AboutModel(
                R.string.about_model_tap,
                tap.modelName,
                tap.modelVersion,
                license = null,
                sha256 = null,
                present = true,
                note = when {
                    tap.modelVersion.contains("uncalibrated") -> R.string.about_model_tap_uncalibrated
                    tapIsRule -> R.string.about_model_tap_fitted_rule
                    else -> R.string.about_model_tap_learned
                },
            ),
        )
    }
}

/** Honest limits (CLAUDE.md rule 5), what runs on the phone, and privacy. */
@Composable
fun AboutScreen(onBack: () -> Unit) {
    val brand = GharParakhTheme.brand
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val vm = appViewModel { AboutViewModel(context.applicationContext) }
    val models by vm.models.collectAsStateWithLifecycle()
    AppScaffold(stringResource(R.string.title_about), onBack) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = PagePadding, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(brand.hero).padding(18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconBadge(Icons.Outlined.CloudOff, Color.White.copy(alpha = 0.18f), Color.White)
                Spacer(Modifier.width(14.dp))
                Text(stringResource(R.string.about_offline), style = MaterialTheme.typography.bodyLarge, color = brand.onHero)
            }

            SectionHeader(stringResource(R.string.about_limits_heading))
            LimitRow(Icons.Outlined.VerifiedUser, R.string.limit_signature, colors.tertiaryContainer, colors.onTertiaryContainer)
            LimitRow(Icons.Outlined.Fingerprint, R.string.limit_fingerprint, colors.primaryContainer, colors.onPrimaryContainer)
            LimitRow(Icons.Outlined.Straighten, R.string.limit_crack, colors.secondaryContainer, colors.onSecondaryContainer)
            LimitRow(Icons.Outlined.GraphicEq, R.string.limit_tap, colors.secondaryContainer, colors.onSecondaryContainer)
            LimitRow(Icons.Outlined.Engineering, R.string.limit_survey, colors.surfaceVariant, colors.onSurfaceVariant)

            SectionHeader(stringResource(R.string.about_models_heading))
            Text(stringResource(R.string.about_model_backend), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            models.forEach { ModelCard(it) }

            SectionHeader(stringResource(R.string.about_privacy_heading))
            LimitRow(Icons.Outlined.Lock, R.string.about_privacy_body, colors.primaryContainer, colors.onPrimaryContainer)

            Text(
                stringResource(R.string.about_version, BuildConfig.VERSION_NAME),
                style = MaterialTheme.typography.labelMedium,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

@Composable
private fun ModelCard(m: AboutModel) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(colors.surfaceContainerLowest)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(stringResource(m.title), style = MaterialTheme.typography.titleSmall)
        Text("${m.name} ${m.version}", style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace))
        Text(stringResource(m.note), style = MaterialTheme.typography.bodyMedium)
        if (!m.present) Text(stringResource(m.missing), style = MaterialTheme.typography.bodyMedium, color = colors.error)
        if (m.license == null) {
            Text(stringResource(R.string.about_model_rule), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        } else {
            Text(stringResource(R.string.about_model_license, m.license), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        m.sha256?.let {
            Text(
                stringResource(R.string.about_model_hash, it.take(16).chunked(4).joinToString(" ")),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LimitRow(icon: ImageVector, text: Int, container: Color, content: Color) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .padding(14.dp),
        verticalAlignment = Alignment.Top,
    ) {
        IconBadge(icon, container, content, size = 40.dp, iconSize = 20.dp)
        Spacer(Modifier.width(14.dp))
        Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 2.dp))
    }
}
