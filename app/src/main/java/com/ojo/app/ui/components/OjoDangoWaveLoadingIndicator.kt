package com.ojo.app.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val DANGO_COUNT = 4
private const val PHASE_STEP_RAD = 1.45f // ~83 degrees between adjacent dangos for continuous S-wave

/**
 * Pure tray-less 4-dango continuous traveling sine-wave loading indicator.
 * - Zero circular container, pill tray, or background card.
 * - 4 cute dango domes with EvenOdd transparent vertical pill eyes float freely along:
 *   `offsetY_i = amplitude * sin(phase - i * 1.45f)` with subtle wave-tangent tilt.
 * - Supports optional [progress] (`0f..1f`) to scrub wave motion during pull-to-refresh.
 */
@Composable
fun OjoDangoWaveLoadingIndicator(
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    progress: Float? = null,
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val gradientColors = remember(primaryColor) {
        listOf(
            lerp(primaryColor, Color.White, 0.28f),
            primaryColor,
            lerp(primaryColor, Color.Black, 0.18f),
        )
    }
    val totalWidth = if (compact) 46.dp else 66.dp
    val totalHeight = if (compact) 18.dp else 28.dp
    val dangoWidthDp = if (compact) 9.5.dp else 13.5.dp
    val amplitudeDp = if (compact) 3.0.dp else 5.2.dp

    val animatedPhase: Float = if (progress == null) {
        val transition = rememberInfiniteTransition(label = "dangoWaveTransition")
        val value by transition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1100, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "dangoWavePhase",
        )
        value
    } else {
        (progress.coerceIn(0f, 1f) * (2.1 * PI).toFloat())
    }

    val reusablePath = remember { Path() }

    Canvas(
        modifier = modifier
            .size(width = totalWidth, height = totalHeight)
            .semantics { contentDescription = "正在加载" },
    ) {
        val dangoW = dangoWidthDp.toPx()
        val dangoH = dangoW * 0.78f
        val maxAmp = amplitudeDp.toPx()
        val effectiveAmp = if (progress != null) {
            maxAmp * progress.coerceIn(0f, 1f)
        } else {
            maxAmp
        }
        val baseScale = if (progress != null) {
            0.70f + 0.30f * progress.coerceIn(0f, 1f)
        } else {
            1f
        }

        val totalSlotSpan = (size.width - dangoW).coerceAtLeast(0f)
        val stepX = if (DANGO_COUNT > 1) totalSlotSpan / (DANGO_COUNT - 1) else 0f
        val centerYBase = size.height / 2f

        for (i in 0 until DANGO_COUNT) {
            val theta = animatedPhase - i * PHASE_STEP_RAD
            val offsetY = effectiveAmp * sin(theta)
            val tiltDegrees = (cos(theta) * (if (progress != null) 7.5f * progress.coerceIn(0f, 1f) else 8.5f))

            val cx = dangoW / 2f + i * stepX
            val cy = centerYBase + offsetY

            // Build local dango silhouette (centered at 0,0) with EvenOdd transparent vertical pill eyes
            reusablePath.reset()
            reusablePath.fillType = PathFillType.EvenOdd

            val halfW = dangoW / 2f
            val halfH = dangoH / 2f

            reusablePath.moveTo(-halfW, halfH * 0.24f)
            reusablePath.cubicTo(
                -halfW, -halfH * 0.56f,
                -halfW * 0.58f, -halfH,
                0f, -halfH,
            )
            reusablePath.cubicTo(
                halfW * 0.58f, -halfH,
                halfW, -halfH * 0.56f,
                halfW, halfH * 0.24f,
            )
            reusablePath.cubicTo(
                halfW, halfH * 0.78f,
                halfW * 0.72f, halfH,
                0f, halfH,
            )
            reusablePath.cubicTo(
                -halfW * 0.72f, halfH,
                -halfW, halfH * 0.78f,
                -halfW, halfH * 0.24f,
            )
            reusablePath.close()

            // Symmetric vertical pill eyes carved transparently via EvenOdd
            val eyeW = dangoW * 0.115f
            val eyeH = dangoH * 0.32f
            val eyeOffset = dangoW * 0.175f
            val eyeTop = -halfH * 0.22f
            val eyeRadius = CornerRadius(eyeW / 2f, eyeW / 2f)

            reusablePath.addRoundRect(
                RoundRect(
                    rect = Rect(
                        left = -eyeOffset - eyeW / 2f,
                        top = eyeTop,
                        right = -eyeOffset + eyeW / 2f,
                        bottom = eyeTop + eyeH,
                    ),
                    cornerRadius = eyeRadius,
                ),
            )
            reusablePath.addRoundRect(
                RoundRect(
                    rect = Rect(
                        left = eyeOffset - eyeW / 2f,
                        top = eyeTop,
                        right = eyeOffset + eyeW / 2f,
                        bottom = eyeTop + eyeH,
                    ),
                    cornerRadius = eyeRadius,
                ),
            )

            val brush = Brush.linearGradient(
                colors = gradientColors,
                start = Offset(-halfW, -halfH),
                end = Offset(halfW, halfH),
            )

            withTransform({
                translate(left = cx, top = cy)
                rotate(degrees = tiltDegrees, pivot = Offset.Zero)
                if (baseScale != 1f) {
                    scale(scaleX = baseScale, scaleY = baseScale, pivot = Offset.Zero)
                }
            }) {
                drawPath(path = reusablePath, brush = brush)
            }
        }
    }
}
