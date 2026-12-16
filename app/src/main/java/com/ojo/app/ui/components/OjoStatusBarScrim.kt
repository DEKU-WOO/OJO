package com.ojo.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

/**
 * Shared persistent top status bar vertical gradient scrim aligned 1:1 with [WindowInsets.statusBars].
 * Ensures feed and detail content fade smoothly beneath the status bar once the rigid header slides away.
 */
@Composable
fun OjoStatusBarScrim(
    modifier: Modifier = Modifier,
    backgroundColor: Color = MaterialTheme.colorScheme.background,
) {
    val statusBarTopDp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val scrimBrush = remember(backgroundColor) {
        Brush.verticalGradient(
            0.0f to backgroundColor.copy(alpha = 0.92f),
            0.35f to backgroundColor.copy(alpha = 0.68f),
            0.70f to backgroundColor.copy(alpha = 0.36f),
            1.0f to Color.Transparent,
        )
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(statusBarTopDp)
            .background(scrimBrush),
    )
}
