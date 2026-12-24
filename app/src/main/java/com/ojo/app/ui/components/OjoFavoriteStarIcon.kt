package com.ojo.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Plump rounded 5-point star vector icon for favorites (24x24 viewport),
 * aligned with [OjoThumbUpIcon] stroke weight, sizing and theme tinting:
 * - Unfavorited (`favorited = false`): uniform 1.75.dp rounded outline stroke.
 * - Favorited (`favorited = true`): solid primary fill with soft rounded vertices.
 */
@Composable
fun OjoFavoriteStarIcon(
    favorited: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 18.5.dp,
    tint: Color = if (favorited) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    },
    contentDescription: String? = if (favorited) "取消收藏" else "收藏",
) {
    val semanticsModifier = if (contentDescription != null) {
        modifier.semantics { this.contentDescription = contentDescription }
    } else {
        modifier
    }

    val starPath = remember { Path() }

    Canvas(modifier = semanticsModifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val cx = w / 2f
        val cy = h * 0.52f
        val outerR = minOf(w, h) * 0.42f
        val innerR = outerR * 0.57f

        // 10 alternating outer/inner vertices starting at top (-90 deg)
        val vertices = Array(10) { i ->
            val angle = -PI / 2.0 + i * (PI / 5.0)
            val r = if (i % 2 == 0) outerR else innerR
            Offset(
                x = cx + (r * cos(angle)).toFloat(),
                y = cy + (r * sin(angle)).toFloat(),
            )
        }

        // Round every outer tip and inner valley smoothly via quadratic Beziers
        val cornerFraction = 0.28f
        starPath.reset()
        for (i in 0 until 10) {
            val prev = vertices[(i + 9) % 10]
            val curr = vertices[i]
            val next = vertices[(i + 1) % 10]

            val enterX = curr.x + (prev.x - curr.x) * cornerFraction
            val enterY = curr.y + (prev.y - curr.y) * cornerFraction
            val exitX = curr.x + (next.x - curr.x) * cornerFraction
            val exitY = curr.y + (next.y - curr.y) * cornerFraction

            if (i == 0) {
                starPath.moveTo(enterX, enterY)
            } else {
                starPath.lineTo(enterX, enterY)
            }
            starPath.quadraticTo(curr.x, curr.y, exitX, exitY)
        }
        starPath.close()

        val strokeWidthPx = 1.75.dp.toPx()
        if (favorited) {
            drawPath(path = starPath, color = tint, style = Fill)
            drawPath(
                path = starPath,
                color = tint,
                style = Stroke(
                    width = strokeWidthPx * 0.65f,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
        } else {
            drawPath(
                path = starPath,
                color = tint,
                style = Stroke(
                    width = strokeWidthPx,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )
        }
    }
}
