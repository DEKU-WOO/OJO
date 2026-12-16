package com.ojo.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val DangoLightGradientColors = listOf(
    Color(0xFFC084FC),
    Color(0xFFA855F7),
    Color(0xFF9333EA),
)

private val DangoDarkGradientColors = listOf(
    Color(0xFFE9D5FF),
    Color(0xFFD4B8FF),
    Color(0xFFB784FF),
)

/**
 * Pure vector Dango AI assistant icon (Clannad dango dome silhouette + centered symmetric pill eyes
 * carved via [PathFillType.EvenOdd] transparency + top-right 4-point concave sparkle).
 * Viewport: 24x24, visual size: 19.dp, touch target: 36.dp x 36.dp.
 */
@Composable
fun OjoDangoAiIcon(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconSize: Dp = 19.dp,
    touchTargetSize: Dp = 36.dp,
) {
    val isDarkTheme = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val gradientColors = if (isDarkTheme) DangoDarkGradientColors else DangoLightGradientColors

    Box(
        modifier = modifier
            .size(touchTargetSize)
            .clip(CircleShape)
            .semantics { contentDescription = "大眼仔团子 AI 助手" }
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(iconSize)) {
            val sx = size.width / 24f
            val sy = size.height / 24f

            val gradientBrush = Brush.linearGradient(
                colors = gradientColors,
                start = Offset(0f, 0f),
                end = Offset(size.width, size.height),
            )

            // 1) Dango dome body + symmetric vertical pill eyes carved cleanly via EvenOdd fill
            val dangoPath = Path().apply {
                fillType = PathFillType.EvenOdd

                // Soft Clannad dango dome centered horizontally at x = 10.8f
                moveTo(2.0f * sx, 15.8f * sy)
                cubicTo(
                    2.0f * sx, 10.0f * sy,
                    5.6f * sx, 6.9f * sy,
                    10.8f * sx, 6.9f * sy,
                )
                cubicTo(
                    16.0f * sx, 6.9f * sy,
                    19.6f * sx, 10.0f * sy,
                    19.6f * sx, 15.8f * sy,
                )
                cubicTo(
                    19.6f * sx, 19.5f * sy,
                    17.1f * sx, 21.3f * sy,
                    10.8f * sx, 21.3f * sy,
                )
                cubicTo(
                    4.5f * sx, 21.3f * sy,
                    2.0f * sx, 19.5f * sy,
                    2.0f * sx, 15.8f * sy,
                )
                close()

                // Strictly symmetric vertical pill eyes around x = 10.8f
                val eyeWidth = 1.65f * sx
                val eyeHeight = 4.1f * sy
                val eyeTop = 12.0f * sy
                val eyeRadius = CornerRadius(eyeWidth / 2f, eyeWidth / 2f)
                val centerX = 10.8f * sx
                val eyeOffset = 2.75f * sx

                addRoundRect(
                    RoundRect(
                        rect = Rect(
                            left = centerX - eyeOffset - eyeWidth / 2f,
                            top = eyeTop,
                            right = centerX - eyeOffset + eyeWidth / 2f,
                            bottom = eyeTop + eyeHeight,
                        ),
                        cornerRadius = eyeRadius,
                    ),
                )
                addRoundRect(
                    RoundRect(
                        rect = Rect(
                            left = centerX + eyeOffset - eyeWidth / 2f,
                            top = eyeTop,
                            right = centerX + eyeOffset + eyeWidth / 2f,
                            bottom = eyeTop + eyeHeight,
                        ),
                        cornerRadius = eyeRadius,
                    ),
                )
            }
            drawPath(path = dangoPath, brush = gradientBrush)

            // 2) Slightly enlarged 4-point concave sparkle at top-right
            val cx = 19.1f * sx
            val cy = 5.1f * sy
            val r = 4.35f * sx
            val ctrl = 0.85f * sx
            val sparklePath = Path().apply {
                moveTo(cx, cy - r)
                quadraticTo(cx + ctrl, cy - ctrl, cx + r, cy)
                quadraticTo(cx + ctrl, cy + ctrl, cx, cy + r)
                quadraticTo(cx - ctrl, cy + ctrl, cx - r, cy)
                quadraticTo(cx - ctrl, cy - ctrl, cx, cy - r)
                close()
            }
            drawPath(path = sparklePath, brush = gradientBrush)
        }
    }
}
