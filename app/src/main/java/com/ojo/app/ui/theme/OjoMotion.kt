package com.ojo.app.ui.theme

import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween
import androidx.compose.ui.unit.IntOffset
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Unified motion design system for OJO (大眼仔).
 *
 * Weight tiers:
 * - Heavy (full-page transitions & shared-element bounds): 320ms enter / 270ms exit (floor >= 240ms)
 * - Medium (sheets, drawers, fullscreen media, in-app WebView): 290ms enter / 240ms exit (floor >= 220ms)
 * - Light (bars, tabs, menus, floating capsules): 190ms enter / 170ms exit (floor >= 160ms)
 *
 * Intuitive easing curves:
 * - [EnterEasing]: brisk acceleration, soft settling deceleration
 * - [ExitEasing]: decisive launch, gentle finish (no abrupt tail pop)
 */
object OjoMotion {
    val EnterEasing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1.0f)
    val ExitEasing = CubicBezierEasing(0.25f, 0.0f, 0.2f, 1.0f)

    // Heavy: full-page spatial transitions
    const val PageEnterMs = 320
    const val PageExitMs = 270
    const val PageMinExitMs = 240

    // SharedTransitionLayout bounds transform
    const val SharedBoundsEnterMs = 340
    const val SharedBoundsExitMs = 280
    const val SharedBoundsMinExitMs = 260

    // Medium: sheets, drawers, fullscreen media, in-app WebView
    const val SheetEnterMs = 290
    const val SheetExitMs = 240
    const val SheetMinExitMs = 220

    // Minimum duration floor for gesture release settle animations (no instant flick jumps)
    const val GestureSettleMinMs = 220
    const val GestureSettleMaxMs = 300

    // Light: bars, tabs, menus, toast/status capsules
    const val MicroEnterMs = 190
    const val MicroExitMs = 170
    const val MicroMinExitMs = 160

    fun pageEnterIntOffsetSpec(): FiniteAnimationSpec<IntOffset> =
        tween(durationMillis = PageEnterMs, easing = EnterEasing)

    fun pageExitIntOffsetSpec(): FiniteAnimationSpec<IntOffset> =
        tween(durationMillis = PageExitMs.coerceAtLeast(PageMinExitMs), easing = ExitEasing)

    fun pageEnterFadeSpec(): FiniteAnimationSpec<Float> =
        tween(durationMillis = PageEnterMs, easing = EnterEasing)

    fun pageExitFadeSpec(): FiniteAnimationSpec<Float> =
        tween(durationMillis = PageExitMs.coerceAtLeast(PageMinExitMs), easing = ExitEasing)

    fun sharedBoundsEnterSpec(): FiniteAnimationSpec<Float> =
        tween(durationMillis = SharedBoundsEnterMs, easing = EnterEasing)

    fun sharedBoundsExitSpec(): FiniteAnimationSpec<Float> =
        tween(
            durationMillis = SharedBoundsExitMs.coerceAtLeast(SharedBoundsMinExitMs),
            easing = ExitEasing,
        )

    val SharedBoundsTransform: BoundsTransform = BoundsTransform { _, _ ->
        tween(durationMillis = SharedBoundsEnterMs, easing = EnterEasing)
    }

    fun sheetEnterIntOffsetSpec(): FiniteAnimationSpec<IntOffset> =
        tween(durationMillis = SheetEnterMs, easing = EnterEasing)

    fun sheetExitIntOffsetSpec(): FiniteAnimationSpec<IntOffset> =
        tween(durationMillis = SheetExitMs.coerceAtLeast(SheetMinExitMs), easing = ExitEasing)

    fun sheetEnterFloatSpec(): FiniteAnimationSpec<Float> =
        tween(durationMillis = SheetEnterMs, easing = EnterEasing)

    fun sheetExitFloatSpec(): FiniteAnimationSpec<Float> =
        tween(durationMillis = SheetExitMs.coerceAtLeast(SheetMinExitMs), easing = ExitEasing)

    fun sheetEnterFadeSpec(): FiniteAnimationSpec<Float> =
        tween(durationMillis = SheetEnterMs, easing = EnterEasing)

    fun sheetExitFadeSpec(): FiniteAnimationSpec<Float> =
        tween(durationMillis = SheetExitMs.coerceAtLeast(SheetMinExitMs), easing = ExitEasing)

    fun microEnterIntOffsetSpec(): FiniteAnimationSpec<IntOffset> =
        tween(durationMillis = MicroEnterMs, easing = EnterEasing)

    fun microExitIntOffsetSpec(): FiniteAnimationSpec<IntOffset> =
        tween(durationMillis = MicroExitMs.coerceAtLeast(MicroMinExitMs), easing = ExitEasing)

    fun microEnterFloatSpec(): FiniteAnimationSpec<Float> =
        tween(durationMillis = MicroEnterMs, easing = EnterEasing)

    fun microExitFloatSpec(): FiniteAnimationSpec<Float> =
        tween(durationMillis = MicroExitMs.coerceAtLeast(MicroMinExitMs), easing = ExitEasing)

    fun microEnterFadeSpec(): FiniteAnimationSpec<Float> =
        tween(durationMillis = MicroEnterMs, easing = EnterEasing)

    fun microExitFadeSpec(): FiniteAnimationSpec<Float> =
        tween(durationMillis = MicroExitMs.coerceAtLeast(MicroMinExitMs), easing = ExitEasing)

    /**
     * Computes a comfortable settle duration for gesture release (drawer & image viewer drag).
     * Never allows fast flicks to collapse beneath [GestureSettleMinMs].
     */
    fun gestureSettleDurationMs(
        distanceFraction: Float,
        velocityPxPerSec: Float = 0f,
    ): Int {
        val clampedFraction = distanceFraction.coerceIn(0f, 1f)
        val baseMs = GestureSettleMinMs + ((GestureSettleMaxMs - GestureSettleMinMs) * clampedFraction)
        val velocityDiscount = (abs(velocityPxPerSec) / 4_000f).coerceIn(0f, 1f) * 50f
        return (baseMs - velocityDiscount).roundToInt().coerceAtLeast(GestureSettleMinMs)
    }
}
