package com.gharparakh.geo.android

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.gharparakh.R
import com.gharparakh.geo.CrackProfile
import com.gharparakh.geo.CrackWidth
import com.gharparakh.geo.EdgeRefine
import com.gharparakh.geo.MarkerDetector
import com.gharparakh.geo.PlaneScale
import com.gharparakh.geo.Pt
import com.gharparakh.geo.ScaleReference
import com.gharparakh.geo.WidthEstimate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.min

/** What the measure screen hands back: the estimate, the reference used and the points tapped. */
data class CrackMeasurement(
    val estimate: WidthEstimate,
    val reference: ScaleReference,
    val corners: List<Pt>,
    val crackPoints: List<Pt>,
)

/**
 * Crack width on a still photo (ARCHITECTURE.md 5.6), starting with the manual path that needs
 * no marker detector: the user taps the four corners of a bank card (or the printed marker)
 * lying flat on the wall next to the crack, then taps the two edges of the crack. The corners
 * are snapped to the card's edges ([EdgeRefine]), and the width is measured automatically from
 * cross-sections of the crack around the tapped spot ([CrackProfile]); the tapped width is the
 * fallback. Each is shown with its range. When the printed 50 mm marker is in the photo,
 * [MarkerDetector] finds its corners first and no corner taps are needed. Corners may be tapped
 * in any order; [PlaneScale] orders them and lays the card's long side along the longer edge.
 */
@Composable
fun CrackMeasureScreen(photo: Bitmap, onSave: (CrackMeasurement) -> Unit = {}, modifier: Modifier = Modifier) {
    var reference by remember { mutableStateOf(ScaleReference.CARD_ID1) }
    val corners = remember { mutableStateListOf<Pt>() }
    val crack = remember { mutableStateListOf<Pt>() }
    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    // Luma of the whole photo, computed off the main thread (tens of MB for a full-size photo).
    var luma by remember(photo) { mutableStateOf<FloatArray?>(null) }
    // null: still looking; true/false: whether the printed marker was found automatically.
    var autoFound by remember(photo) { mutableStateOf<Boolean?>(null) }
    // True while the corners on screen are the ones the marker detector found.
    var cornersFromMarker by remember(photo) { mutableStateOf(false) }
    // True once the current measurement has been saved, so a second tap does not save it twice.
    var saved by remember(photo) { mutableStateOf(false) }
    LaunchedEffect(photo) {
        val (l, found) = withContext(Dispatchers.Default) {
            val l = lumaOf(photo)
            l to MarkerDetector.find(l, photo.width, photo.height)
        }
        luma = l
        if (found != null && corners.isEmpty()) {
            reference = ScaleReference.MARKER_50
            corners.addAll(found.corners)
            cornersFromMarker = true
        }
        autoFound = found != null
    }

    // ContentScale.Fit mapping between view and photo pixels.
    fun fit(): Triple<Float, Float, Float> {
        val s = min(viewSize.width / photo.width.toFloat(), viewSize.height / photo.height.toFloat())
        return Triple(s, (viewSize.width - photo.width * s) / 2, (viewSize.height - photo.height * s) / 2)
    }
    // Photo pixels per screen pixel: a finger tap's error grows with it.
    val photoPerView = if (viewSize.width > 0 && viewSize.height > 0) (1f / fit().first).toDouble().coerceAtLeast(1.0) else 1.0

    // Corners snapped to the reference's edges; null until tried, or if the edges were not clear.
    var refined by remember(photo) { mutableStateOf<EdgeRefine.Result?>(null) }
    var refineDone by remember(photo) { mutableStateOf(false) }
    LaunchedEffect(corners.toList(), luma, photoPerView) {
        refined = null
        refineDone = false
        val l = luma ?: return@LaunchedEffect
        if (corners.size != 4) return@LaunchedEffect
        val search = if (cornersFromMarker) 4.0 else 12.0 * photoPerView
        val c = corners.toList()
        refined = withContext(Dispatchers.Default) { runCatching { EdgeRefine.refine(l, photo.width, photo.height, c, search) }.getOrNull() }
        refineDone = true
    }

    val scale = remember(corners.toList(), refined, reference) {
        val r = refined
        val err = if (r != null || cornersFromMarker) PlaneScale.DETECTED_CORNER_ERROR_PX else PlaneScale.TAPPED_CORNER_ERROR_PX * photoPerView
        if (corners.size == 4) runCatching { PlaneScale(r?.corners ?: corners.toList(), reference, cornerErrorPx = err) }.getOrNull() else null
    }
    val manual = remember(scale, crack.toList()) {
        if (scale != null && crack.size == 2) CrackWidth.twoPoint(scale, crack[0], crack[1], CrackWidth.TAP_ERROR_PX * photoPerView) else null
    }
    // Automatic width; autoDone is false while it is being measured.
    var auto by remember(photo) { mutableStateOf<CrackProfile.Result?>(null) }
    var autoDone by remember(photo) { mutableStateOf(false) }
    LaunchedEffect(scale, crack.toList(), luma) {
        auto = null
        autoDone = false
        val l = luma ?: return@LaunchedEffect
        val sc = scale ?: return@LaunchedEffect
        if (crack.size != 2) return@LaunchedEffect
        val (a, b) = crack[0] to crack[1]
        val blur = refined?.blurPx
        auto = withContext(Dispatchers.Default) {
            runCatching { CrackProfile.measure(sc, a, b, l, photo.width, photo.height, blur, 8.0 * photoPerView) }.getOrNull()
        }
        autoDone = true
    }
    // A new measurement can be saved again.
    LaunchedEffect(corners.toList(), crack.toList(), reference) { saved = false }

    Column(modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ScaleReference.entries.forEach { r ->
                FilterChip(selected = reference == r, onClick = {
                    // The marker's corners mean nothing at the card's size: start the taps again.
                    if (r != reference && cornersFromMarker) {
                        corners.clear(); crack.clear(); cornersFromMarker = false
                    }
                    reference = r
                }, label = { Text(stringResource(labelFor(r))) })
            }
        }
        Text(
            stringResource(
                when {
                    corners.size < 4 -> R.string.geo_tap_corners
                    crack.size < 2 -> R.string.geo_tap_crack
                    else -> R.string.geo_measured
                }, corners.size
            ),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (corners.size == 4 && scale != null && !cornersFromMarker) {
            if (refined != null) Text(stringResource(R.string.geo_corners_snapped), style = MaterialTheme.typography.bodySmall)
            else if (refineDone) Text(stringResource(R.string.geo_corners_not_snapped), style = MaterialTheme.typography.bodySmall)
        }
        if (corners.size == 4 && scale == null) {
            Text(stringResource(R.string.geo_bad_outline), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
        }
        when (autoFound) {
            null -> Text(stringResource(R.string.geo_marker_searching), style = MaterialTheme.typography.bodySmall)
            true -> Text(stringResource(R.string.geo_marker_found), style = MaterialTheme.typography.bodySmall)
            false -> Text(stringResource(R.string.geo_marker_not_found), style = MaterialTheme.typography.bodySmall)
        }
        Box(
            Modifier.weight(1f).fillMaxWidth().onSizeChanged { viewSize = it }.pointerInput(photo) {
                detectTapGestures { o ->
                    val (s, dx, dy) = fit()
                    val p = Pt(((o.x - dx) / s).toDouble(), ((o.y - dy) / s).toDouble())
                    if (p.x < 0 || p.y < 0 || p.x >= photo.width || p.y >= photo.height) return@detectTapGestures
                    if (corners.size < 4) { corners += p; cornersFromMarker = false } else if (scale != null && crack.size < 2) crack += p
                }
            }
        ) {
            Image(photo.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            Canvas(Modifier.fillMaxSize()) {
                if (viewSize == IntSize.Zero) return@Canvas
                val (s, dx, dy) = fit()
                fun v(p: Pt) = Offset(dx + p.x.toFloat() * s, dy + p.y.toFloat() * s)
                corners.forEach { drawCircle(Color.Yellow, 14f, v(it)) }
                // Outline the card in the order the scale uses, not the order of the taps.
                scale?.corners?.let { c -> for (i in 0 until 4) drawLine(Color.Yellow, v(c[i]), v(c[(i + 1) % 4]), 4f) }
                crack.forEach { drawCircle(Color.Red, 12f, v(it)) }
                if (crack.size == 2) drawLine(Color.Red, v(crack[0]), v(crack[1]), 4f)
            }
        }
        manual?.let { Text(stringResource(R.string.geo_width_manual, it.valueMm, it.lowMm, it.highMm)) }
        auto?.let {
            Text(stringResource(R.string.geo_width_auto, it.estimate.valueMm, it.estimate.lowMm, it.estimate.highMm, it.sections))
            if (it.belowResolution) {
                Text(stringResource(R.string.geo_below_resolution, it.mmPerPx, it.estimate.highMm), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (manual != null && !autoDone) Text(stringResource(R.string.geo_auto_measuring), style = MaterialTheme.typography.bodySmall)
        if (manual != null && autoDone && auto == null) Text(stringResource(R.string.geo_auto_failed), style = MaterialTheme.typography.bodySmall)
        if (manual != null && autoDone) {
            Text(
                stringResource(if (saved) R.string.geo_saved_note else if (auto != null) R.string.geo_saves_auto else R.string.geo_saves_tapped),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { if (crack.isNotEmpty()) crack.clear() else { corners.clear(); cornersFromMarker = false } }, Modifier.weight(1f).heightIn(min = 56.dp)) {
                Text(stringResource(R.string.geo_redo))
            }
            Button(
                onClick = {
                    val est = auto?.estimate ?: manual ?: return@Button
                    saved = true
                    onSave(CrackMeasurement(est, reference, scale?.corners ?: corners.toList(), crack.toList()))
                },
                enabled = manual != null && autoDone && !saved,
                modifier = Modifier.weight(1f).heightIn(min = 56.dp),
            ) { Text(stringResource(R.string.geo_save)) }
        }
        Text(stringResource(R.string.geo_width_limits), style = MaterialTheme.typography.bodySmall)
    }
}

private fun labelFor(r: ScaleReference) = when (r) {
    ScaleReference.CARD_ID1 -> R.string.geo_ref_card
    ScaleReference.MARKER_50 -> R.string.geo_ref_marker
}

private fun lumaOf(b: Bitmap): FloatArray {
    val px = IntArray(b.width * b.height)
    b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
    return FloatArray(px.size) { val p = px[it]; 0.299f * ((p shr 16) and 0xff) + 0.587f * ((p shr 8) and 0xff) + 0.114f * (p and 0xff) }
}
