package com.gharparakh.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gharparakh.R
import com.gharparakh.ui.roomIcon

/**
 * One room of the flat: an icon from its tag code, its name, how many findings it has and a
 * status chip. The selected room is filled with the primary colour.
 */
@Composable
fun RoomCard(
    name: String,
    code: String,
    findingCount: Int,
    selected: Boolean,
    taggedWithQr: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    taggedWithNfc: Boolean = false,
    completionPercent: Int? = null,
) {
    val colors = MaterialTheme.colorScheme
    val fg = if (selected) colors.onPrimary else colors.onSurface
    val muted = if (selected) colors.onPrimary.copy(alpha = 0.85f) else colors.onSurfaceVariant
    Card(
        onClick = onClick,
        modifier = modifier.width(174.dp).heightIn(min = 160.dp),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = if (selected) colors.primary else colors.surfaceContainerLowest),
        border = if (selected) null else BorderStroke(1.dp, colors.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = if (selected) 4.dp else 0.dp),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                IconBadge(
                    roomIcon(code),
                    if (selected) Color.White.copy(alpha = 0.2f) else colors.primaryContainer,
                    if (selected) colors.onPrimary else colors.onPrimaryContainer,
                    size = 44.dp,
                    iconSize = 24.dp,
                )
                Spacer(Modifier.weight(1f))
                if (taggedWithQr || taggedWithNfc) {
                    Icon(
                        Icons.Outlined.QrCode2,
                        contentDescription = stringResource(R.string.room_tagged_qr),
                        tint = if (selected) colors.onPrimary else colors.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Spacer(Modifier.size(10.dp))
            Text(name, style = MaterialTheme.typography.titleMedium, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                buildString {
                    append(pluralStringResource(R.plurals.findings_count, findingCount, findingCount))
                    completionPercent?.let { append(" · $it%") }
                },
                style = MaterialTheme.typography.bodySmall,
                color = muted,
                maxLines = 1,
            )
            Spacer(Modifier.size(10.dp))
            if (findingCount > 0) {
                VerdictChip(stringResource(R.string.room_status_review), VerdictTone.DEFECT)
            } else {
                Pill(
                    stringResource(R.string.room_status_none),
                    container = if (selected) Color.White.copy(alpha = 0.2f) else colors.surfaceVariant,
                    content = if (selected) colors.onPrimary else colors.onSurfaceVariant,
                    icon = Icons.Outlined.RadioButtonUnchecked,
                )
            }
        }
    }
}
