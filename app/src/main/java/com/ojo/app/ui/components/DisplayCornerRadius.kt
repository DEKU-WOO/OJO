package com.ojo.app.ui.components

import android.os.Build
import android.view.RoundedCorner
import android.view.View
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Dynamically reads the hardware display corner radius on Android 12+ (API 31+)
 * via `rootWindowInsets.getRoundedCorner(RoundedCorner.POSITION_TOP_RIGHT)`.
 * Falls back to [fallback] (40.dp) on older versions or when insets are unavailable.
 */
@Composable
fun rememberDisplayCornerRadius(fallback: Dp = 40.dp): Dp {
    val view = LocalView.current
    val density = LocalDensity.current

    fun resolveCornerRadius(): Dp {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val radiusPx = view.rootWindowInsets
                ?.getRoundedCorner(RoundedCorner.POSITION_TOP_RIGHT)
                ?.radius
            if (radiusPx != null && radiusPx > 0) {
                return with(density) { radiusPx.toDp() }
            }
        }
        return fallback
    }

    var cornerRadius by remember(view, density, fallback) {
        mutableStateOf(resolveCornerRadius())
    }

    DisposableEffect(view, density, fallback) {
        cornerRadius = resolveCornerRadius()
        val attachListener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                cornerRadius = resolveCornerRadius()
            }

            override fun onViewDetachedFromWindow(v: View) = Unit
        }
        view.addOnAttachStateChangeListener(attachListener)
        onDispose {
            view.removeOnAttachStateChangeListener(attachListener)
        }
    }

    return cornerRadius
}

/**
 * Full-width top-rounded shape matching the device's physical screen corner radius.
 */
@Composable
fun rememberDisplayTopRoundedShape(fallback: Dp = 40.dp): RoundedCornerShape {
    val radius = rememberDisplayCornerRadius(fallback = fallback)
    return remember(radius) {
        RoundedCornerShape(topStart = radius, topEnd = radius)
    }
}

/**
 * OJO unified full-width ModalBottomSheet whose top corners dynamically align
 * with the device's physical display corner radius instead of MD3's default 28.dp.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OjoModalBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    dragHandle: @Composable (() -> Unit)? = { BottomSheetDefaults.DragHandle() },
    content: @Composable ColumnScope.() -> Unit,
) {
    val sheetShape = rememberDisplayTopRoundedShape()
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        sheetState = sheetState,
        shape = sheetShape,
        containerColor = containerColor,
        contentColor = contentColor,
        dragHandle = dragHandle,
        content = content,
    )
}
