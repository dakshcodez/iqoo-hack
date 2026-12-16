package com.gharparakh.ui.home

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
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Engineering
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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

/** Honest limits (CLAUDE.md rule 5). The models list is added here as models land. */
@Composable
fun AboutScreen(onBack: () -> Unit) {
    val brand = GharParakhTheme.brand
    val colors = MaterialTheme.colorScheme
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
