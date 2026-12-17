package com.gharparakh.inspect

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.gharparakh.R
import com.gharparakh.data.Finding
import com.gharparakh.ui.components.ConfidenceChip
import com.gharparakh.ui.components.ListRowCard
import com.gharparakh.ui.icon
import com.gharparakh.ui.labelRes

/** One finding in a list: type, severity (or "not set") and note, with the model's confidence. */
@Composable
fun FindingRow(finding: Finding, onClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val severity = stringResource(finding.severity?.labelRes() ?: R.string.severity_not_set)
    val changedFrom = finding.originalType?.let { stringResource(R.string.type_changed_from, stringResource(it.labelRes())) }
    val detail = listOfNotNull(severity, changedFrom, finding.surfaceLabel, finding.note.takeIf { it.isNotBlank() }).joinToString(" · ")
    ListRowCard(
        title = stringResource(finding.type.labelRes()),
        subtitle = detail,
        icon = finding.type.icon(),
        accent = colors.onErrorContainer,
        accentContainer = colors.errorContainer,
        onClick = onClick,
        modifier = modifier,
        trailing = { finding.confidence?.let { ConfidenceChip(it, isDefect = true) } },
    )
}
