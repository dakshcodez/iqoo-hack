package com.gharparakh.roomtag

import android.content.Context
import android.content.Intent
import android.print.PrintManager
import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.gharparakh.R
import com.gharparakh.data.InspectionRepository
import com.gharparakh.telemetry.LOG_TAG
import com.gharparakh.ui.appViewModel
import com.gharparakh.ui.components.AppScaffold
import com.gharparakh.ui.components.BigButton
import com.gharparakh.ui.components.BottomActionBar
import com.gharparakh.ui.components.PagePadding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class RoomTagSheetState(val flatLabel: String = "", val tags: List<SheetTag> = emptyList())

class RoomTagSheetViewModel(inspectionId: String, inspections: InspectionRepository) : ViewModel() {
    val state: StateFlow<RoomTagSheetState> = combine(
        inspections.observe(inspectionId),
        inspections.observeRooms(inspectionId),
    ) { inspection, rooms ->
        if (inspection == null) return@combine RoomTagSheetState()
        val flatId = FlatIds.fromLabel(inspection.flatLabel, inspection.id)
        RoomTagSheetState(
            flatLabel = inspection.flatLabel,
            tags = rooms.map { SheetTag(it.name, it.code, TagCodec.encode(RoomTag(flatId, it.code))) },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RoomTagSheetState())
}

/** This flat's room codes: large on screen (another phone can scan them directly), or printed. */
@Composable
fun RoomTagSheetScreen(inspectionId: String, onBack: () -> Unit) {
    val vm = appViewModel(key = "sheet:$inspectionId") { RoomTagSheetViewModel(inspectionId, it.inspections) }
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val heading = stringResource(R.string.sheet_pdf_heading, state.flatLabel)
    val footer = stringResource(R.string.sheet_pdf_footer)
    val chooser = stringResource(R.string.sheet_share_chooser)

    fun withPdf(action: (File) -> Unit) {
        scope.launch {
            val file = runCatching { withContext(Dispatchers.IO) { writeSheet(context, state, heading, footer) } }
                .onFailure { Log.e(LOG_TAG, "room tag sheet failed", it) }
                .getOrNull() ?: return@launch
            action(file)
        }
    }

    AppScaffold(
        title = stringResource(R.string.sheet_title),
        onBack = onBack,
        bottomBar = {
            BottomActionBar {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    BigButton(
                        stringResource(R.string.sheet_print),
                        { withPdf { printPdf(context, it) } },
                        Modifier.weight(1f),
                        icon = Icons.Outlined.Print,
                        enabled = state.tags.isNotEmpty(),
                    )
                    BigButton(
                        stringResource(R.string.sheet_share),
                        { withPdf { sharePdf(context, it, chooser) } },
                        Modifier.weight(1f),
                        icon = Icons.Outlined.Share,
                        primary = false,
                        enabled = state.tags.isNotEmpty(),
                    )
                }
            }
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = PagePadding, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Text(
                    stringResource(R.string.sheet_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(state.tags, key = { it.roomCode }) { TagCard(it) }
        }
    }
}

/** Always dark modules on white, even in dark mode, because scanners need that contrast. */
@Composable
private fun TagCard(tag: SheetTag) {
    val matrix = remember(tag.payload) { QrCodes.encode(tag.payload) }
    Column(
        Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(Color.White).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Canvas(Modifier.size(232.dp)) {
            val module = size.width / matrix.width
            for (y in 0 until matrix.height) for (x in 0 until matrix.width) {
                if (matrix[x, y]) {
                    drawRect(Color.Black, Offset(x * module, y * module), Size(module + 0.5f, module + 0.5f))
                }
            }
        }
        Text(tag.roomName, style = MaterialTheme.typography.titleLarge, color = Color.Black)
        Text(
            tag.payload,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = Color.DarkGray,
        )
    }
}

private fun writeSheet(context: Context, state: RoomTagSheetState, heading: String, footer: String): File {
    val dir = File(context.cacheDir, "shared").apply { mkdirs() }
    val slug = state.tags.firstOrNull()?.payload?.split(':')?.getOrNull(2) ?: "flat"
    val file = File(dir, "GharParakh-room-tags-$slug.pdf")
    file.outputStream().buffered().use { RoomTagSheetPdf.write(it, heading, footer, state.tags) }
    return file
}

private fun printPdf(context: Context, file: File) {
    val printManager = context.getSystemService(PrintManager::class.java)
    printManager.print(file.nameWithoutExtension, PdfFilePrintAdapter(file, file.name), null)
}

private fun sharePdf(context: Context, file: File, chooserTitle: String) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND)
        .setType("application/pdf")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, chooserTitle))
}
