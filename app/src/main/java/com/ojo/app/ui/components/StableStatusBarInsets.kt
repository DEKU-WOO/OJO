package com.ojo.app.ui.components

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Returns a stable status bar top inset that NEVER drops to `0.dp` when fullscreen media
 * temporarily hides the system status bar.
 *
 * Uses [WindowInsets.statusBarsIgnoringVisibility] reinforced with a non-zero latch so
 * underlying pages (`OjoHomeScreen`, `PostDetailScreen`, etc.) experience 0px layout shift
 * when entering or exiting fullscreen video/image viewers.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun rememberStableStatusBarHeight(): Dp {
    val rawTop = WindowInsets.statusBarsIgnoringVisibility.asPaddingValues().calculateTopPadding()
    var latchedTop by remember { mutableStateOf(rawTop) }
    if (rawTop > 0.dp && rawTop != latchedTop) {
        latchedTop = rawTop
    }
    return if (rawTop > 0.dp) rawTop else latchedTop
}

fun Modifier.stableStatusBarsPadding(): Modifier = composed {
    padding(top = rememberStableStatusBarHeight())
}
