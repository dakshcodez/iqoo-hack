package com.gharparakh.inspect

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.gharparakh.R
import com.gharparakh.data.RoomTemplate
import com.gharparakh.ui.appContainer
import com.gharparakh.ui.components.AppScaffold
import com.gharparakh.ui.components.BigButton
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

@Composable
fun NewInspectionScreen(onBack: () -> Unit, onStarted: (String) -> Unit) {
    val container = appContainer()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var flatLabel by rememberSaveable { mutableStateOf("") }
    var language by rememberSaveable { mutableStateOf("en") }
    val selected = remember { mutableStateListOf(*DEFAULT_ROOMS.map { it.code }.toTypedArray()) }
    var starting by remember { mutableStateOf(false) }

    AppScaffold(stringResource(R.string.setup_title), onBack) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            OutlinedTextField(
                value = flatLabel,
                onValueChange = { flatLabel = it },
                label = { Text(stringResource(R.string.setup_flat_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            Text(stringResource(R.string.setup_language), style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(language == "en", { language = "en" }, label = { Text(stringResource(R.string.language_en)) })
                FilterChip(language == "hi", { language = "hi" }, label = { Text(stringResource(R.string.language_hi)) })
            }

            Text(stringResource(R.string.setup_rooms), style = MaterialTheme.typography.titleMedium)
            DEFAULT_ROOMS.forEach { room ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = room.code in selected,
                        onCheckedChange = { checked -> if (checked) selected.add(room.code) else selected.remove(room.code) },
                    )
                    Text(stringResource(room.name), style = MaterialTheme.typography.bodyLarge)
                }
            }

            BigButton(
                text = stringResource(R.string.setup_start),
                enabled = flatLabel.isNotBlank() && selected.isNotEmpty() && !starting,
                onClick = {
                    starting = true
                    val rooms = DEFAULT_ROOMS.filter { it.code in selected }
                        .map { RoomTemplate(it.code, context.getString(it.name)) }
                    scope.launch {
                        val id = container.inspections.start(flatLabel.trim(), language, rooms)
                        onStarted(id)
                    }
                },
            )
        }
    }
}
