package com.ojo.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Modern rounded two-state thumb-up vector icon (24x24 viewport):
 * - Outline (`liked = false`): uniform 1.75.dp rounded stroke with crisp vertical cuff divider.
 * - Filled (`liked = true`): primary solid fill with a clean transparent gap between cuff and palm.
 */
@Composable
fun OjoThumbUpIcon(
    liked: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 18.dp,
    tint: Color = if (liked) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    },
    contentDescription: String? = if (liked) "已点赞" else "点赞",
) {
    val semanticsModifier = if (contentDescription != null) {
        modifier.semantics { this.contentDescription = contentDescription }
    } else {
        modifier
    }

    Canvas(modifier = semanticsModifier.size(size)) {
        val sx = this.size.width / 24f
        val sy = this.size.height / 24f

        fun x(v: Float) = v * sx
        fun y(v: Float) = v * sy

        if (liked) {
            // Left rounded cuff (x = 3.5..6.9)
            val cuffPath = Path().apply {
                addRoundRect(
                    RoundRect(
                        left = x(3.5f),
                        top = y(10.5f),
                        right = x(6.9f),
                        bottom = y(20.5f),
                        cornerRadius = CornerRadius(x(1.35f), y(1.35f)),
                    ),
                )
            }
            drawPath(path = cuffPath, color = tint)

            // Right thumb & palm silhouette (starts at x = 8.3 to leave crisp transparent slit)
            val palmPath = Path().apply {
                moveTo(x(8.3f), y(10.8f))
                lineTo(x(10.9f), y(5.2f))
                cubicTo(x(11.5f), y(4.0f), x(12.8f), y(3.7f), x(13.8f), y(4.1f))
                cubicTo(x(14.7f), y(4.5f), x(15.0f), y(5.6f), x(14.6f), y(6.8f))
                lineTo(x(13.8f), y(9.3f))
                lineTo(x(18.0f), y(9.3f))
                cubicTo(x(19.7f), y(9.3f), x(20.4f), y(10.5f), x(20.1f), y(12.2f))
                lineTo(x(19.0f), y(18.0f))
                cubicTo(x(18.7f), y(19.6f), x(17.5f), y(20.5f), x(15.9f), y(20.5f))
                lineTo(x(9.4f), y(20.5f))
                cubicTo(x(8.6f), y(20.5f), x(8.3f), y(20.1f), x(8.3f), y(19.3f))
                close()
            }
            drawPath(path = palmPath, color = tint)
        } else {
            val stroke = Stroke(
                width = 1.75.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            )

            // Left rounded cuff outline (x = 3.5..7.5, y = 10.5..20.5)
            val cuffPath = Path().apply {
                addRoundRect(
                    RoundRect(
                        left = x(3.5f),
                        top = y(10.5f),
                        right = x(7.5f),
                        bottom = y(20.5f),
                        cornerRadius = CornerRadius(x(1.3f), y(1.3f)),
                    ),
                )
            }
            drawPath(path = cuffPath, color = tint, style = stroke)

            // Right thumb & palm outline sharing vertical divider at x = 7.5
            val palmPath = Path().apply {
                moveTo(x(7.5f), y(10.8f))
                lineTo(x(10.7f), y(5.1f))
                cubicTo(x(11.3f), y(4.0f), x(12.6f), y(3.7f), x(13.6f), y(4.1f))
                cubicTo(x(14.5f), y(4.5f), x(14.8f), y(5.6f), x(14.4f), y(6.8f))
                lineTo(x(13.6f), y(9.3f))
                lineTo(x(18.0f), y(9.3f))
                cubicTo(x(19.6f), y(9.3f), x(20.4f), y(10.5f), x(20.1f), y(12.2f))
                lineTo(x(19.0f), y(18.0f))
                cubicTo(x(18.7f), y(19.6f), x(17.5f), y(20.5f), x(15.8f), y(20.5f))
                lineTo(x(7.5f), y(20.5f))
            }
            drawPath(path = palmPath, color = tint, style = stroke)
        }
    }
}
