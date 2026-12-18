package com.gharparakh.ui.components

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.gharparakh.R
import com.gharparakh.ui.theme.GharParakhTheme

/** Light and dark previews of the same composable. Sample values only; nothing here ships as data. */
@Preview(name = "Light", showBackground = true)
@Preview(name = "Dark", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES or Configuration.UI_MODE_TYPE_NORMAL)
annotation class ThemePreviews

/** Theme and page background for a preview. */
@Composable
fun PreviewSurface(content: @Composable () -> Unit) {
    GharParakhTheme {
        Surface(color = MaterialTheme.colorScheme.background) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
        }
    }
}

@ThemePreviews
@Composable
private fun VerdictChipsPreview() = PreviewSurface {
    VerdictChip(stringResource(R.string.tap_verdict_solid), VerdictTone.OK, large = true)
    VerdictChip(stringResource(R.string.tap_verdict_hollow), VerdictTone.DEFECT, large = true)
    VerdictChip(stringResource(R.string.tap_verdict_uncertain), VerdictTone.UNCERTAIN, large = true)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ConfidenceChip(0.91f, isDefect = true)
        ConfidenceChip(0.55f, isDefect = true)
        ConfidenceChip(0.88f, isDefect = false)
    }
    ConfidenceBar(0.82f, stringResource(R.string.confidence_value, 82), VerdictTone.DEFECT, Modifier.fillMaxWidth())
    ConfidenceBar(0.55f, stringResource(R.string.confidence_value, 55), VerdictTone.UNCERTAIN, Modifier.fillMaxWidth())
}

@ThemePreviews
@Composable
private fun RoomCardsPreview() = PreviewSurface {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        RoomCard("Living room", "LIV", findingCount = 2, selected = true, taggedWithQr = true, onClick = {})
        RoomCard("Kitchen", "KIT", findingCount = 0, selected = false, taggedWithQr = false, onClick = {})
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        RoomCard("Bedroom 1", "BR1", findingCount = 1, selected = false, taggedWithQr = true, onClick = {})
        RoomCard("Balcony", "BAL", findingCount = 0, selected = false, taggedWithQr = false, onClick = {})
    }
}

/** The room hub's four tools, as laid out there. */
@ThemePreviews
@Composable
private fun ActionTilesPreview() = PreviewSurface {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.width(360.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ActionTile(
                stringResource(R.string.tool_tap), stringResource(R.string.tool_tap_desc), Icons.Outlined.GraphicEq,
                colors.onSecondaryContainer, colors.secondaryContainer, {}, Modifier.weight(1f),
            )
            ActionTile(
                stringResource(R.string.tool_vision), stringResource(R.string.tool_vision_desc), Icons.Outlined.CameraAlt,
                colors.onPrimaryContainer, colors.primaryContainer, {}, Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ActionTile(
                stringResource(R.string.tool_measure), stringResource(R.string.tool_measure_desc), Icons.Outlined.Straighten,
                colors.onTertiaryContainer, colors.tertiaryContainer, {}, Modifier.weight(1f),
            )
            ActionTile(
                stringResource(R.string.tool_voice), stringResource(R.string.tool_voice_desc), Icons.Outlined.Mic,
                colors.onSurfaceVariant, colors.surfaceVariant, {}, Modifier.weight(1f),
            )
        }
    }
}
