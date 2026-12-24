package com.ojo.app.ui.theme

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType

/**
 * Global toggle for all interactive haptic feedback across OJO.
 */
val LocalOjoHapticsEnabled = staticCompositionLocalOf { true }

internal object NoOpHapticFeedback : HapticFeedback {
    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) = Unit
}
