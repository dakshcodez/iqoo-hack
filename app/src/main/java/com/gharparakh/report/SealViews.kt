package com.gharparakh.report

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.GppGood
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gharparakh.R
import com.gharparakh.ui.theme.ResultColors
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/*
 * The visuals of the trust moment: signing shows its real steps and the real hash of report.json
 * as it is computed, the finished report lands as a seal, and the Verifier puts the signed hash
 * next to the hash of the copy in hand. Every digit shown is the real value; the animation only
 * decides when it appears.
 */

private const val HEX = "0123456789abcdef"

/**
 * A SHA-256 hash in four lines of four groups. With [reference], groups that differ from it are
 * marked in red and the rest in green. With [animate], digits roll as random hex and settle into
 * the real ones from left to right; a new [animationKey] plays it again.
 */
@Composable
fun HashText(
    hex: String,
    modifier: Modifier = Modifier,
    reference: String? = null,
    animate: Boolean = false,
    animationKey: Any? = hex,
    color: Color = MaterialTheme.colorScheme.onSurface,
    durationMs: Int = 900,
) {
    val total = hex.length
    var revealed by remember(animationKey) { mutableIntStateOf(if (animate) 0 else total) }
    var tick by remember(animationKey) { mutableIntStateOf(0) }
    LaunchedEffect(animationKey, animate) {
        // If the animation is switched off part-way (the seal finished first), show the real hash at once.
        // Stopping here left the unrevealed half as random placeholder hex on the signed screen.
        if (!animate) { revealed = total; return@LaunchedEffect }
        val start = androidx.compose.runtime.withFrameMillis { it }
        while (revealed < total) {
            androidx.compose.runtime.withFrameMillis { now ->
                val p = ((now - start).toFloat() / durationMs).coerceIn(0f, 1f)
                revealed = (p * total).toInt()
                tick++
            }
        }
    }
    val groups = HashGroups.of(hex, reference)
    val text = buildAnnotatedString {
        groups.forEachIndexed { g, group ->
            if (g > 0) append(if (g % 4 == 0) "\n" else " ")
            val settled = (g + 1) * HashGroups.SIZE <= revealed
            val style = when {
                reference == null || !settled -> SpanStyle(color = color)
                group.matches -> SpanStyle(color = ResultColors.Ok, fontWeight = FontWeight.SemiBold)
                else -> SpanStyle(color = Color.White, background = ResultColors.Defect, fontWeight = FontWeight.SemiBold)
            }
            withStyle(style) {
                group.text.forEachIndexed { c, ch ->
                    val index = g * HashGroups.SIZE + c
                    append(if (index < revealed) ch else HEX[Random(tick * 131 + index).nextInt(16)])
                }
            }
        }
    }
    Text(
        text,
        modifier = modifier,
        style = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace, letterSpacing = 1.sp, lineHeight = 24.sp),
    )
}

/** Signing in progress: the four real steps, a turning ring around the current one, and the hash once known. */
@Composable
fun SigningProgress(step: SignStep, hash: String?, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val steps = listOf(
        Triple(SignStep.BUILDING, Icons.Outlined.Description, R.string.sign_step_building),
        Triple(SignStep.CREATING_KEY, Icons.Outlined.Key, R.string.sign_step_key),
        Triple(SignStep.WAITING_FOR_USER, Icons.Outlined.Fingerprint, R.string.sign_step_user),
        Triple(SignStep.WRITING, Icons.Outlined.Save, R.string.sign_step_writing),
    )
    val current = steps.first { it.first == step }
    Column(
        modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).background(colors.primaryContainer).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SpinningRing(current.second, pulse = step == SignStep.WAITING_FOR_USER)
            Spacer(Modifier.width(16.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                steps.forEach { (s, _, label) ->
                    val done = s.ordinal < step.ordinal
                    val now = s == step
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            if (done) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                            contentDescription = null,
                            tint = when {
                                done -> ResultColors.Ok
                                now -> colors.onPrimaryContainer
                                else -> colors.onPrimaryContainer.copy(alpha = 0.35f)
                            },
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stringResource(label),
                            style = if (now) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodySmall,
                            color = colors.onPrimaryContainer.copy(alpha = if (done || now) 1f else 0.5f),
                        )
                    }
                }
            }
        }
        if (hash != null) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.sign_detail_hash) + " · SHA-256", style = MaterialTheme.typography.labelMedium, color = colors.onPrimaryContainer)
                HashText(hash, animate = true, color = colors.onPrimaryContainer)
            }
        }
    }
}

@Composable
private fun SpinningRing(icon: ImageVector, pulse: Boolean) {
    val accent = MaterialTheme.colorScheme.onPrimaryContainer
    val transition = rememberInfiniteTransition(label = "ring")
    val angle by transition.animateFloat(0f, 360f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "angle")
    val beat by transition.animateFloat(1f, if (pulse) 1.14f else 1f, infiniteRepeatable(tween(650), RepeatMode.Reverse), label = "beat")
    Box(Modifier.size(76.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().rotate(angle)) {
            val stroke = 5.dp.toPx()
            drawCircle(accent.copy(alpha = 0.15f), radius = size.minDimension / 2 - stroke, style = Stroke(stroke))
            drawArc(
                accent,
                startAngle = 0f,
                sweepAngle = 100f,
                useCenter = false,
                topLeft = Offset(stroke, stroke),
                size = androidx.compose.ui.geometry.Size(size.width - 2 * stroke, size.height - 2 * stroke),
                style = Stroke(stroke, cap = StrokeCap.Round),
            )
        }
        Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(32.dp).scale(beat))
    }
}

/**
 * The signed report's seal. With [animate] it drops in large and tilted, settles with a bounce and
 * sends out one ring; [onLanded] fires when it settles (for the haptic tick).
 */
@Composable
fun SealStamp(animate: Boolean, onLanded: () -> Unit, modifier: Modifier = Modifier) {
    val scale = remember { Animatable(if (animate) 2.6f else 1f) }
    val alpha = remember { Animatable(if (animate) 0f else 1f) }
    val tilt = remember { Animatable(if (animate) -18f else 0f) }
    val ring = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(Unit) {
        if (!animate) return@LaunchedEffect
        kotlinx.coroutines.coroutineScope {
            launch { alpha.animateTo(1f, tween(160)) }
            launch { tilt.animateTo(0f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow)) }
            scale.animateTo(1f, spring(0.42f, Spring.StiffnessMediumLow))
        }
        onLanded()
        ring.animateTo(1f, tween(700))
    }
    val seal = ResultColors.Ok
    Box(modifier.size(150.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val r = size.minDimension / 2 * 0.62f
            // The shock ring, drawn outside the seal's own scale so it spreads past it.
            if (ring.value in 0.001f..0.999f) {
                drawCircle(seal.copy(alpha = 1f - ring.value), radius = r * (1f + 0.6f * ring.value), style = Stroke(3.dp.toPx()))
            }
        }
        Canvas(
            Modifier.fillMaxSize().graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
                rotationZ = tilt.value
                this.alpha = alpha.value
            },
        ) {
            val c = center
            val r = size.minDimension / 2 * 0.62f
            // Scalloped edge: a ring of small circles round the disc.
            val bumps = 28
            for (i in 0 until bumps) {
                val a = (2 * Math.PI * i / bumps).toFloat()
                drawCircle(seal, radius = r * 0.13f, center = Offset(c.x + r * cos(a), c.y + r * sin(a)))
            }
            drawCircle(seal, radius = r)
            drawCircle(Color.White.copy(alpha = 0.9f), radius = r * 0.80f, style = Stroke(2.dp.toPx()))
            drawCircle(Color.White.copy(alpha = 0.45f), radius = r * 0.72f, style = Stroke(1.dp.toPx()))
        }
        Icon(
            Icons.Outlined.GppGood,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(46.dp).graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
                rotationZ = tilt.value
                this.alpha = alpha.value
            },
        )
    }
}

/** The signed hash above the hash of the copy in hand, with every differing group in red. */
@Composable
fun HashCompare(signedHex: String, currentHex: String, animationKey: Any?, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val differing = HashGroups.differing(currentHex, signedHex)
    Column(
        modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(colors.surfaceContainerLowest)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.verify_hash_heading), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.verify_hash_signed), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        HashText(signedHex)
        Text(stringResource(R.string.verify_hash_now), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        HashText(currentHex, reference = signedHex, animate = true, animationKey = animationKey)
        Text(
            if (differing == 0) {
                stringResource(R.string.verify_hash_match)
            } else {
                androidx.compose.ui.res.pluralStringResource(R.plurals.verify_hash_mismatch, differing, differing)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = if (differing == 0) ResultColors.Ok else ResultColors.Defect,
        )
    }
}

/** The tamper test's one changed character, in place: the old one struck through, the new one marked. */
@Composable
fun TamperDiff(snippet: Tamper.Snippet, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val text: AnnotatedString = buildAnnotatedString {
        withStyle(SpanStyle(color = colors.onSurfaceVariant)) { append("…" + snippet.prefix) }
        withStyle(SpanStyle(color = ResultColors.Defect, textDecoration = TextDecoration.LineThrough)) { append(snippet.before) }
        withStyle(SpanStyle(color = Color.White, background = ResultColors.Defect, fontWeight = FontWeight.Bold)) { append(snippet.after) }
        withStyle(SpanStyle(color = colors.onSurfaceVariant)) { append(snippet.suffix + "…") }
    }
    Column(
        modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(ResultColors.Defect.copy(alpha = 0.08f))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.verify_tamper_diff), style = MaterialTheme.typography.titleSmall)
        Text(text, style = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace))
    }
}
