package com.gharparakh.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ReportProblem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gharparakh.ui.theme.ResultColors

/** How a result reads: fine, a defect, or not sure. Picks colour and default icon together. */
enum class VerdictTone { OK, DEFECT, UNCERTAIN }

/** Fill colour for a tone. Same in both themes. */
fun VerdictTone.color(): Color = when (this) {
    VerdictTone.OK -> ResultColors.Ok
    VerdictTone.DEFECT -> ResultColors.Defect
    VerdictTone.UNCERTAIN -> ResultColors.Uncertain
}

/** Text and icon colour on [color], at least 4.5:1. */
fun VerdictTone.onColor(): Color = when (this) {
    VerdictTone.OK -> ResultColors.OnOk
    VerdictTone.DEFECT -> ResultColors.OnDefect
    VerdictTone.UNCERTAIN -> ResultColors.OnUncertain
}

fun VerdictTone.defaultIcon(): ImageVector = when (this) {
    VerdictTone.OK -> Icons.Outlined.CheckCircle
    VerdictTone.DEFECT -> Icons.Outlined.ReportProblem
    VerdictTone.UNCERTAIN -> Icons.AutoMirrored.Outlined.HelpOutline
}

/** Below this a model's score on a defect is shown as Uncertain, never as a confident defect. */
const val CONFIDENT_AT = 0.7f

/**
 * The tone for a model confidence on a defect. A low score is the least certain case, so anything
 * under [CONFIDENT_AT] is Uncertain (an Uncertain tap spot stores a low pHollow, a weak damp patch
 * scores under 0.3). No confidence means a person recorded it: a defect.
 */
fun defectTone(confidence: Float?): VerdictTone =
    if (confidence != null && confidence < CONFIDENT_AT) VerdictTone.UNCERTAIN else VerdictTone.DEFECT

/**
 * A result as colour, icon and word together, never colour alone. [large] is the headline size
 * used on result screens; the small one sits in lists and cards.
 */
@Composable
fun VerdictChip(
    text: String,
    tone: VerdictTone,
    modifier: Modifier = Modifier,
    icon: ImageVector = tone.defaultIcon(),
    large: Boolean = false,
) {
    Surface(color = tone.color(), contentColor = tone.onColor(), shape = CircleShape, modifier = modifier) {
        Row(
            Modifier
                .heightIn(min = if (large) 56.dp else 28.dp)
                .padding(horizontal = if (large) 22.dp else 10.dp, vertical = if (large) 10.dp else 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (large) 10.dp else 6.dp),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(if (large) 30.dp else 16.dp))
            Text(
                text,
                style = if (large) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * A confidence bar with its percentage text beside it. The caller passes the text it already
 * shows, so the wording stays the module's own.
 */
@Composable
fun ConfidenceBar(
    confidence: Float,
    label: String,
    tone: VerdictTone,
    modifier: Modifier = Modifier,
    labelColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        LinearProgressIndicator(
            progress = { confidence.coerceIn(0f, 1f) },
            modifier = Modifier.weight(1f).height(10.dp),
            color = tone.color(),
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
            strokeCap = StrokeCap.Round,
            gapSize = 0.dp,
            drawStopIndicator = {},
        )
        Text(label, style = MaterialTheme.typography.labelLarge, color = labelColor, maxLines = 1)
    }
}
