package com.gharparakh.ui.home

import android.text.format.DateUtils
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.FactCheck
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ElectricalServices
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gharparakh.R
import com.gharparakh.ui.theme.ResultColors

/** The inspection in progress: progress ring, three counts, the latest activity and shortcuts. */
@Composable
fun ActiveInspectionCard(
    a: ActiveInspection,
    onContinue: () -> Unit,
    onTileScan: (() -> Unit)?,
    onPromiseCheck: () -> Unit,
    onFixtureCheck: (() -> Unit)?,
    onReport: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLowest),
        border = BorderStroke(1.dp, colors.outlineVariant),
        shape = MaterialTheme.shapes.extraLarge,
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        stringResource(R.string.home_active_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.primary,
                    )
                    Text(
                        a.inspection.flatLabel,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    a.lastActivityAt?.let { t ->
                        Text(
                            stringResource(
                                R.string.home_active_last,
                                DateUtils.getRelativeTimeSpanString(t, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString(),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.size(12.dp))
                ProgressRing(a.progressPercent)
            }

            Row(
                modifier = Modifier.height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Stat(
                    "${a.roomsComplete}/${a.roomsTotal}",
                    stringResource(R.string.home_active_rooms_done),
                    colors.onSurface,
                    Modifier.weight(1f).fillMaxHeight(),
                )
                Stat(
                    a.findings.toString(),
                    if (a.highSeverity > 0) stringResource(R.string.home_active_findings_high, a.highSeverity) else stringResource(R.string.home_active_findings),
                    if (a.highSeverity > 0) ResultColors.Defect else colors.onSurface,
                    Modifier.weight(1f).fillMaxHeight(),
                )
                Stat(
                    a.pendingChecks.toString(),
                    stringResource(R.string.home_active_pending),
                    if (a.pendingChecks > 0) ResultColors.Uncertain else colors.onSurface,
                    Modifier.weight(1f).fillMaxHeight(),
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Shortcut(stringResource(R.string.home_action_tiles), Icons.Outlined.GridView, onTileScan, Modifier.weight(1f))
                Shortcut(stringResource(R.string.home_action_promise), Icons.AutoMirrored.Outlined.FactCheck, onPromiseCheck, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Shortcut(stringResource(R.string.home_action_fixture), Icons.Outlined.ElectricalServices, onFixtureCheck, Modifier.weight(1f))
                Shortcut(stringResource(R.string.home_action_report), Icons.Outlined.Description, onReport, Modifier.weight(1f))
            }
            a.focusRoomName?.takeIf { onTileScan != null }?.let {
                Text(
                    stringResource(R.string.home_active_focus, it),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            Button(
                onClick = onContinue,
                modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
                shape = MaterialTheme.shapes.medium,
            ) {
                Text(stringResource(R.string.home_active_continue), style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.size(8.dp))
                Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = null)
            }
        }
    }
}

@Composable
private fun ProgressRing(percent: Int) {
    var target by remember { mutableStateOf(0f) }
    LaunchedEffect(percent) { target = percent / 100f }
    val sweep by animateFloatAsState(target, tween(900), label = "progress")
    val track = MaterialTheme.colorScheme.surfaceVariant
    val fill = if (percent >= 100) ResultColors.Ok else MaterialTheme.colorScheme.primary
    val label = stringResource(R.string.home_active_progress, percent)
    Box(Modifier.size(76.dp).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(76.dp)) {
            val stroke = 8.dp.toPx()
            val inset = stroke / 2
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(track, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(stroke))
            drawArc(fill, -90f, 360f * sweep, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
        }
        Text("$percent%", style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun Stat(value: String, label: String, valueColor: Color, modifier: Modifier) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 10.dp)) {
            Text(value, style = MaterialTheme.typography.titleLarge, color = valueColor)
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun Shortcut(text: String, icon: ImageVector, onClick: (() -> Unit)?, modifier: Modifier) {
    FilledTonalButton(
        onClick = { onClick?.invoke() },
        enabled = onClick != null,
        modifier = modifier.heightIn(min = 52.dp),
        shape = MaterialTheme.shapes.medium,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.size(6.dp))
        Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
