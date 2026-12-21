package com.ojo.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Shared visual tokens for OJO purple-toned dialogs, dropdown menus, and floating toast capsules.
 */
object OjoDialogTokens {
    val DialogShape = RoundedCornerShape(24.dp)
    val DialogTonalElevation = 0.dp
    val DropdownMenuShape = RoundedCornerShape(18.dp)
    val DropdownMenuTonalElevation = 0.dp
    val DropdownMenuShadowElevation = 8.dp
    val SnackbarShape = RoundedCornerShape(24.dp)
}

@Composable
fun ojoDropdownMenuBorder(): BorderStroke = BorderStroke(
    width = 0.8.dp,
    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
)

/**
 * Unified floating purple-toned capsule Snackbar host replacing MD3's harsh inverseSurface rectangle.
 * Automatically adapts to OJO's active Light / Dark theme and clears navigation bars + IME.
 */
@Composable
fun OjoSnackbarHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val containerColor = if (isDark) {
        MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.95f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.97f)
    }
    val borderColor = if (isDark) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
    }

    SnackbarHost(
        hostState = hostState,
        modifier = modifier
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 24.dp, vertical = 16.dp),
    ) { snackbarData ->
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                shape = OjoDialogTokens.SnackbarShape,
                color = containerColor,
                tonalElevation = 0.dp,
                shadowElevation = 6.dp,
                border = BorderStroke(width = 1.dp, color = borderColor),
            ) {
                Row(
                    modifier = Modifier.padding(
                        start = 18.dp,
                        end = if (snackbarData.visuals.actionLabel != null) 8.dp else 18.dp,
                        top = if (snackbarData.visuals.actionLabel != null) 6.dp else 11.dp,
                        bottom = if (snackbarData.visuals.actionLabel != null) 6.dp else 11.dp,
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = snackbarData.visuals.message,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 13.5.sp,
                        lineHeight = 19.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    val actionLabel = snackbarData.visuals.actionLabel
                    if (actionLabel != null) {
                        TextButton(
                            onClick = { snackbarData.performAction() },
                        ) {
                            Text(
                                text = actionLabel,
                                color = MaterialTheme.colorScheme.primary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
    }
}
