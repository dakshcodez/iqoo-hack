package com.gharparakh.geo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.gharparakh.R
import com.gharparakh.geo.android.CrackMeasureScreen
import com.gharparakh.geo.android.LevelScreen
import com.gharparakh.geo.android.MeasureFindingWriter
import com.gharparakh.telemetry.LOG_TAG
import com.gharparakh.ui.appContainer
import com.gharparakh.ui.components.AppScaffold
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Entry point for the measure screen, called from navigation: level and flatness, and crack width. */
@Composable
fun MeasureScreen(inspectionId: String, roomId: String, onBack: () -> Unit) {
    val container = appContainer()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val writer = remember(inspectionId, roomId) {
        MeasureFindingWriter(container.findings, container.mediaStore, inspectionId, roomId)
    }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val savedText = stringResource(R.string.geo_saved)
    val signedText = stringResource(R.string.geo_save_signed)
    val failedText = stringResource(R.string.geo_save_failed)

    fun saved(block: suspend () -> Unit) {
        scope.launch {
            val message = try {
                withContext(Dispatchers.IO) { block() }
                savedText
            } catch (e: IllegalStateException) {
                // FindingRepository refuses findings once the inspection is signed.
                Log.w(LOG_TAG, "measurement refused: ${e.message}")
                signedText
            } catch (e: Exception) {
                Log.w(LOG_TAG, "measurement not saved", e)
                failedText
            }
            snackbar.showSnackbar(message)
        }
    }

    AppScaffold(stringResource(R.string.title_measure), onBack) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            PrimaryTabRow(selectedTabIndex = tab) {
                Tab(tab == 0, { tab = 0 }, text = { Text(stringResource(R.string.geo_tab_level)) })
                Tab(tab == 1, { tab = 1 }, text = { Text(stringResource(R.string.geo_tab_width)) })
            }
            when (tab) {
                0 -> LevelScreen(onSave = { m -> saved { writer.saveLevel(m) } }, modifier = Modifier.weight(1f))
                else -> CrackWidthTab(context, Modifier.weight(1f)) { m, jpeg -> saved { writer.saveCrackWidth(m, jpeg) } }
            }
            SnackbarHost(snackbar)
        }
    }
}

/** Gets a photo from the camera app or the photo picker, then runs the tap-to-measure flow on it. */
@Composable
private fun CrackWidthTab(
    context: Context,
    modifier: Modifier,
    onSave: (com.gharparakh.geo.android.CrackMeasurement, ByteArray?) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    var jpeg by remember { mutableStateOf<ByteArray?>(null) }
    var failed by remember { mutableStateOf(false) }
    val shotFile = remember { File(context.cacheDir, "shared/geo_crack.jpg").apply { parentFile?.mkdirs() } }
    val shotUri = remember { FileProvider.getUriForFile(context, "${context.packageName}.files", shotFile) }

    fun open(uri: Uri) {
        scope.launch {
            val loaded = withContext(Dispatchers.IO) { runCatching { loadPhoto(context, uri) }.getOrNull() }
            failed = loaded == null
            photo = loaded?.first
            jpeg = loaded?.second
            if (uri == shotUri) shotFile.delete()
        }
    }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) open(shotUri) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let(::open) }

    Column(modifier.fillMaxSize()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (photo == null) Text(stringResource(R.string.geo_photo_hint))
            if (failed) Text(stringResource(R.string.geo_photo_failed))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(onClick = { camera.launch(shotUri) }, Modifier.weight(1f).heightIn(min = 56.dp)) {
                    Text(stringResource(R.string.geo_take_photo))
                }
                OutlinedButton(
                    onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    Modifier.weight(1f).heightIn(min = 56.dp),
                ) { Text(stringResource(R.string.geo_choose_photo)) }
            }
        }
        photo?.let { bmp ->
            CrackMeasureScreen(bmp, onSave = { m -> onSave(m, jpeg) }, modifier = Modifier.fillMaxWidth().weight(1f))
        }
    }
}

private const val MAX_SIDE = 3000

/**
 * Decodes the photo upright (ImageDecoder applies EXIF rotation) and capped at [MAX_SIDE] pixels,
 * and returns it with the original file bytes, which become the finding's evidence.
 */
private fun loadPhoto(context: Context, uri: Uri): Pair<Bitmap, ByteArray> {
    val bytes = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val side = maxOf(info.size.width, info.size.height)
        if (side > MAX_SIDE) {
            val s = MAX_SIDE.toFloat() / side
            decoder.setTargetSize((info.size.width * s).toInt(), (info.size.height * s).toInt())
        }
    }
    return bitmap to bytes
}
