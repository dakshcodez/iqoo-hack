package com.gharparakh.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.gharparakh.BuildConfig
import com.gharparakh.R
import com.gharparakh.ui.components.AppScaffold

/** Honest limits (CLAUDE.md rule 5). The models list is added here as models land. */
@Composable
fun AboutScreen(onBack: () -> Unit) {
    AppScaffold(stringResource(R.string.title_about), onBack) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(stringResource(R.string.about_offline), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.about_limits_heading), style = MaterialTheme.typography.titleLarge)
            listOf(
                R.string.limit_signature,
                R.string.limit_fingerprint,
                R.string.limit_crack,
                R.string.limit_tap,
                R.string.limit_survey,
            ).forEach { Text("• " + stringResource(it), style = MaterialTheme.typography.bodyLarge) }
            Text(
                stringResource(R.string.about_version, BuildConfig.VERSION_NAME),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
