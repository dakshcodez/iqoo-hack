package com.gharparakh.inspect

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.gharparakh.R
import com.gharparakh.data.RoomTemplate
import com.gharparakh.ui.appContainer
import com.gharparakh.ui.components.AppScaffold
import com.gharparakh.ui.components.BigButton
import com.gharparakh.ui.components.BottomActionBar
import com.gharparakh.ui.components.IconBadge
import com.gharparakh.ui.components.PagePadding
import com.gharparakh.ui.roomIcon
import kotlinx.coroutines.launch

private data class DefaultRoom(val code: String, @StringRes val name: Int)

/** Codes match the QR room tags (roomtag/TagCodec). */
private val DEFAULT_ROOMS = listOf(
    DefaultRoom("LIV", R.string.room_living),
    DefaultRoom("KIT", R.string.room_kitchen),
    DefaultRoom("BR1", R.string.room_bedroom_1),
    DefaultRoom("BR2", R.string.room_bedroom_2),
    DefaultRoom("BA1", R.string.room_bathroom_1),
    DefaultRoom("BAL", R.string.room_balcony),
)

private val LANGUAGES = listOf("en" to R.string.language_en, "hi" to R.string.language_hi)

@Composable
fun NewInspectionScreen(onBack: () -> Unit, onStarted: (String) -> Unit) {
    val container = appContainer()
    // Read in composition so the names follow the current configuration (language).
    val roomNames = DEFAULT_ROOMS.associate { it.code to stringResource(it.name) }
    val scope = rememberCoroutineScope()

    var flatLabel by rememberSaveable { mutableStateOf("") }
    var language by rememberSaveable { mutableStateOf("en") }
    val selected = remember { mutableStateListOf(*DEFAULT_ROOMS.map { it.code }.toTypedArray()) }
    var starting by remember { mutableStateOf(false) }

    AppScaffold(
        title = stringResource(R.string.setup_title),
        onBack = onBack,
        bottomBar = {
            BottomActionBar {
                BigButton(
                    text = stringResource(R.string.setup_start),
                    icon = Icons.AutoMirrored.Filled.ArrowForward,
                    enabled = flatLabel.isNotBlank() && selected.isNotEmpty() && !starting,
                    onClick = {
                        starting = true
                        val rooms = DEFAULT_ROOMS.filter { it.code in selected }
                            .map { RoomTemplate(it.code, roomNames.getValue(it.code)) }
                        scope.launch { onStarted(container.inspections.start(flatLabel.trim(), language, rooms)) }
                    },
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
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.setup_flat_section), style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(
                value = flatLabel,
                onValueChange = { flatLabel = it },
                label = { Text(stringResource(R.string.setup_flat_label)) },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.size(4.dp))
            Text(stringResource(R.string.setup_language), style = MaterialTheme.typography.titleLarge)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                LANGUAGES.forEachIndexed { index, (code, label) ->
                    SegmentedButton(
                        selected = language == code,
                        onClick = { language = code },
                        shape = SegmentedButtonDefaults.itemShape(index, LANGUAGES.size),
                        colors = SegmentedButtonDefaults.colors(
                            activeContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            activeContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            activeBorderColor = MaterialTheme.colorScheme.primary,
                        ),
                        modifier = Modifier.heightIn(min = 52.dp),
                    ) { Text(stringResource(label), style = MaterialTheme.typography.titleSmall) }
                }
            }

            Spacer(Modifier.size(4.dp))
            Text(stringResource(R.string.setup_rooms), style = MaterialTheme.typography.titleLarge)
            Text(
                stringResource(R.string.setup_rooms_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            DEFAULT_ROOMS.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pair.forEach { room ->
                        RoomToggle(
                            name = stringResource(room.name),
                            code = room.code,
                            selected = room.code in selected,
                            onToggle = { if (room.code in selected) selected.remove(room.code) else selected.add(room.code) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun RoomToggle(name: String, code: String, selected: Boolean, onToggle: () -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Card(
        onClick = onToggle,
        modifier = modifier.heightIn(min = 72.dp),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = if (selected) colors.primaryContainer else colors.surfaceContainerLowest,
        ),
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) colors.primary else colors.outlineVariant),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBadge(
                roomIcon(code),
                if (selected) colors.primary else colors.surfaceVariant,
                if (selected) colors.onPrimary else colors.onSurfaceVariant,
                size = 40.dp,
                iconSize = 20.dp,
            )
            Spacer(Modifier.size(10.dp))
            Text(name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), maxLines = 2)
            Spacer(Modifier.size(6.dp))
            Icon(
                if (selected) Icons.Filled.CheckCircle else Icons.Outlined.Circle,
                contentDescription = null,
                tint = if (selected) colors.primary else colors.outline,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}
