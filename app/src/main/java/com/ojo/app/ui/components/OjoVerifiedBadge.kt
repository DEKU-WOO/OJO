package com.ojo.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Verified badge (X-style scalloped purple rosette + bold pure-white geometric "V").
 * Renders sharply on both light and dark Dreamy Purple surfaces.
 */
@Composable
fun OjoVerifiedBadge(
    modifier: Modifier = Modifier,
    size: Dp = 15.5.dp,
    badgeColor: Color = MaterialTheme.colorScheme.primary,
) {
    Canvas(
        modifier = modifier
            .size(size)
            .semantics { contentDescription = "认证大V" },
    ) {
        val w = this.size.width
        val h = this.size.height
        val cx = w / 2f
        val cy = h / 2f
        val maxRadius = minOf(w, h) / 2f

        // Smooth 8-lobe scalloped rosette contour
        val lobes = 8
        val baseRadius = maxRadius * 0.89f
        val waveAmp = maxRadius * 0.11f
        val steps = 96

        val badgePath = Path().apply {
            for (i in 0..steps) {
                val theta = (2.0 * PI * i) / steps
                val r = baseRadius + waveAmp * cos(lobes * theta).toFloat()
                val x = cx + r * cos(theta).toFloat()
                val y = cy + r * sin(theta).toFloat()
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
            close()
        }
        drawPath(path = badgePath, color = badgeColor)

        // Bold crisp pure-white "V" centered optically inside the rosette
        val vPath = Path().apply {
            moveTo(cx - maxRadius * 0.34f, cy - maxRadius * 0.24f)
            lineTo(cx, cy + maxRadius * 0.34f)
            lineTo(cx + maxRadius * 0.34f, cy - maxRadius * 0.24f)
        }
        drawPath(
            path = vPath,
            color = Color.White,
            style = Stroke(
                width = maxRadius * 0.34f,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            ),
        )
    }
}
