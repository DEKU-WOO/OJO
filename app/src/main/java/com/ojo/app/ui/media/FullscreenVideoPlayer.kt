package com.ojo.app.ui.media

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import com.ojo.app.ui.theme.LocalOjoHapticsEnabled
import com.ojo.app.ui.theme.OjoMotion
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BrightnessMedium
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ScreenRotation
import androidx.compose.material.icons.outlined.VolumeOff
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.zIndex
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import com.ojo.app.data.feed.WeiboFeedParser
import com.ojo.app.data.media.MediaQualityManager
import com.ojo.app.data.media.MediaSaveResult
import com.ojo.app.data.media.OjoMediaSaveManager
import com.ojo.app.data.media.OjoPlayerPool
import com.ojo.app.ui.components.OjoDangoWaveLoadingIndicator
import com.ojo.app.ui.components.stableStatusBarsPadding
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

private val PlayerBgBlack = Color(0xFF000000)
private val PlayerPurpleBright = Color(0xFFD4B8FF)
// Exact match with FullscreenImageViewer.ViewerSurfaceDark & ViewerSurfaceBorder
private val PlayerGlassBg = Color(0xCC21142B)
private val PlayerGlassBorder = Color(0x4DD4B8FF)
private val PlayerGlassBorderStrong = Color(0xB3D4B8FF)
private val TrackUnbufferedColor = Color.White.copy(alpha = 0.22f)
private val TrackBufferedColor = Color.White.copy(alpha = 0.48f)

private val PlaybackSpeedOptions = MediaQualityManager.PLAYBACK_SPEED_OPTIONS

private enum class GestureZone {
    NONE,
    BRIGHTNESS,
    VOLUME,
    SEEK,
    ORIENTATION,
}

private enum class ActiveBubbleType {
    NONE,
    SPEED,
    QUALITY,
}

private data class BubbleOption(
    val label: String,
    val valueIndex: Int,
)

/**
 * Gravity tilt gate adapted from COBO 75f5884:
 * When manually locking into landscape (`requireMatchedSideBeforeFlip = true`), waits until
 * the physical accelerometer sample actually aligns with [initialSide] before arming 180°
 * debounced flipping, preventing lagged opposite-side sensor events from causing a second flip.
 */
private class TiltFlipGate(
    initialSide: Int,
    requireMatchedSideBeforeFlip: Boolean,
) {
    var currentSide: Int = initialSide
        private set
    var baselineConfirmed: Boolean = !requireMatchedSideBeforeFlip || initialSide == 0
        private set
    private var pendingSide: Int? = null
    private var pendingSinceMs: Long = 0L

    fun onSample(
        observedSide: Int?,
        nowMs: Long,
        debounceMs: Long,
    ): Int? {
        if (!baselineConfirmed) {
            if (observedSide != null && observedSide == currentSide) {
                baselineConfirmed = true
            }
            pendingSide = null
            pendingSinceMs = 0L
            return null
        }
        if (observedSide == null || observedSide == currentSide) {
            pendingSide = null
            pendingSinceMs = 0L
            return null
        }
        if (pendingSide != observedSide) {
            pendingSide = observedSide
            pendingSinceMs = nowMs
            return null
        }
        if (nowMs - pendingSinceMs >= debounceMs) {
            currentSide = observedSide
            pendingSide = null
            pendingSinceMs = 0L
            return currentSide
        }
        return null
    }
}

private fun resolveCurrentWindowLandscapeSide(activity: Activity?): Int? {
    val rotation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        activity?.display?.rotation
    } else {
        @Suppress("DEPRECATION")
        activity?.windowManager?.defaultDisplay?.rotation
    } ?: return null
    return when (rotation) {
        Surface.ROTATION_90 -> 1
        Surface.ROTATION_270 -> -1
        else -> null
    }
}

private fun applyFixedLandscapeSide(activity: Activity?, side: Int) {
    activity?.requestedOrientation = if (side == -1) {
        ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
    } else {
        ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
    }
}

private class CrownHapticController(
    private val view: View,
    private val isEnabled: () -> Boolean,
) {
    private var lastTickUptimeMs = 0L

    fun tick() {
        if (!isEnabled()) return
        val now = SystemClock.uptimeMillis()
        if (now - lastTickUptimeMs >= 25L) {
            lastTickUptimeMs = now
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }

    fun confirm() {
        if (!isEnabled()) return
        lastTickUptimeMs = SystemClock.uptimeMillis()
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.LONG_PRESS
        }
        view.performHapticFeedback(code)
    }

    fun rowCross() {
        if (!isEnabled()) return
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            HapticFeedbackConstants.TEXT_HANDLE_MOVE
        } else {
            HapticFeedbackConstants.CLOCK_TICK
        }
        view.performHapticFeedback(code)
    }
}

private fun formatDurationMs(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0L) / 1000L)
    val hrs = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return if (hrs > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
    } else {
        String.format(Locale.US, "%02d:%02d", mins, secs)
    }
}

private fun formatSpeedLabel(speed: Float): String = MediaQualityManager.formatPlaybackSpeed(speed)

@OptIn(UnstableApi::class)
@Composable
fun FullscreenVideoPlayer(
    request: VideoPlayerRequest,
    okHttpClient: OkHttpClient,
    onDismiss: () -> Unit,
    onFullscreenSystemBarStateChange: (active: Boolean, barsHidden: Boolean) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val hapticsEnabled = LocalOjoHapticsEnabled.current
    val latestHapticsEnabled by rememberUpdatedState(hapticsEnabled)
    val crownHaptic = remember(view) { CrownHapticController(view) { latestHapticsEnabled } }
    val scope = rememberCoroutineScope()
    val activity = remember(context) { context.findActivity() }
    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }

    val primaryPurple = MaterialTheme.colorScheme.primary
    val qualityConfig = LocalMediaQualityConfig.current
    val networkType = LocalOjoNetworkType.current
    val playerState by OjoPlayerPool.state.collectAsStateWithLifecycle()

    val requestDedupedVariants = remember(request.media.videoVariants) {
        WeiboFeedParser.dedupeVideoVariants(request.media.videoVariants)
    }
    val preferredVariant = remember(requestDedupedVariants, qualityConfig, networkType) {
        MediaQualityManager.selectPreferredVideoVariant(
            requestDedupedVariants,
            qualityConfig,
            networkType,
        ) ?: requestDedupedVariants.firstOrNull()
    }

    // Local authoritative ended state: always starts false on fullscreen entry so an ended
    // inline video immediately restarts from 00:00 without flashing the replay overlay.
    var isPlaybackEnded by remember(request.postId) { mutableStateOf(false) }
    var initialBindReady by remember(request.postId) { mutableStateOf(false) }

    // Hand off the exact same ExoPlayer instance seamlessly (unmuting automatically in fullscreen).
    // Automatically restarts from 00:00 if the shared player already reached STATE_ENDED or near end.
    LaunchedEffect(request.postId, preferredVariant?.url) {
        isPlaybackEnded = false
        val target = preferredVariant
        if (target != null) {
            OjoPlayerPool.prepareOrReuse(
                context = context,
                postId = request.postId,
                variants = requestDedupedVariants,
                preferredVariant = target,
                muted = false,
                fallbackWidth = request.media.width,
                fallbackHeight = request.media.height,
                restartIfEnded = true,
                qualityPolicy = qualityConfig.videoQuality,
            )
        } else {
            OjoPlayerPool.triggerRefreshForMissingStream(
                context = context,
                postId = request.postId,
                muted = false,
                fallbackWidth = request.media.width,
                fallbackHeight = request.media.height,
            )
        }
        val player = OjoPlayerPool.currentPlayer
        if (player != null) {
            val dur = player.duration.takeIf { it > 0L } ?: OjoPlayerPool.state.value.durationMs
            if (player.playbackState == Player.STATE_ENDED ||
                OjoPlayerPool.state.value.isEnded ||
                (dur > 0L && player.currentPosition >= dur - 300L)
            ) {
                isPlaybackEnded = false
                OjoPlayerPool.markNotEnded()
                player.seekTo(0L)
                player.playWhenReady = true
                player.play()
            }
        }
        initialBindReady = true
    }

    LaunchedEffect(initialBindReady, playerState.isEnded) {
        if (initialBindReady) {
            isPlaybackEnded = playerState.isEnded
        }
    }

    val rawActiveVariants = if (playerState.activePostId == request.postId && playerState.variants.isNotEmpty()) {
        playerState.variants
    } else {
        requestDedupedVariants
    }
    val availableVariants = remember(rawActiveVariants) {
        WeiboFeedParser.dedupeVideoVariants(rawActiveVariants)
    }
    val activeVariant = playerState.activeVariant ?: preferredVariant

    // Prefer the exact same URL currently playing in the main player so SimpleCache hits 0ms locally.
    val previewUrl = remember(activeVariant?.url, availableVariants) {
        val current = activeVariant
        if (current != null && !current.isHls && current.url.isNotBlank()) {
            current.url
        } else {
            val validMp4s = availableVariants.filter {
                !it.isHls && it.url.isNotBlank() && !WeiboFeedParser.isVideoUrlExpired(it.url)
            }
            val mp4Pool = validMp4s.ifEmpty {
                availableVariants.filter { !it.isHls && it.url.isNotBlank() }
            }
            mp4Pool.firstOrNull()?.url
                ?: current?.url.orEmpty()
        }
    }
    val previewCoverUrl = remember(request.media.bmiddleUrl, request.media.thumbnailUrl, request.media.largeUrl) {
        request.media.bmiddleUrl
            .ifBlank { request.media.thumbnailUrl }
            .ifBlank { request.media.largeUrl }
    }

    // Persistent muted secondary ExoPlayer sharing SimpleCache with the main player
    var hasRenderedPreviewFrame by remember { mutableStateOf(false) }
    var previewFailed by remember { mutableStateOf(false) }
    var warmedUpPreviewUrl by remember { mutableStateOf("") }
    val previewPlayer = remember(context) { OjoPlayerPool.createPreviewPlayer(context) }

    DisposableEffect(previewPlayer) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                hasRenderedPreviewFrame = true
                previewFailed = false
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0 && previewPlayer.playbackState == Player.STATE_READY) {
                    hasRenderedPreviewFrame = true
                    previewFailed = false
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    val vs = previewPlayer.videoSize
                    if (vs.width > 0 && vs.height > 0) {
                        hasRenderedPreviewFrame = true
                        previewFailed = false
                    }
                    val currentMediaUrl = previewPlayer.currentMediaItem?.localConfiguration?.uri?.toString().orEmpty()
                    if (!hasRenderedPreviewFrame && !previewFailed && currentMediaUrl.isNotBlank() && warmedUpPreviewUrl != currentMediaUrl) {
                        warmedUpPreviewUrl = currentMediaUrl
                        val warmupPos = OjoPlayerPool.currentPlayer?.currentPosition?.coerceAtLeast(0L) ?: 0L
                        previewPlayer.seekTo(warmupPos)
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                previewFailed = true
            }
        }
        previewPlayer.addListener(listener)
        onDispose {
            previewPlayer.removeListener(listener)
            runCatching {
                previewPlayer.stop()
                previewPlayer.release()
            }
        }
    }

    LaunchedEffect(previewUrl) {
        previewFailed = false
        warmedUpPreviewUrl = ""
        if (previewUrl.isNotBlank()) {
            val currentMediaUrl = previewPlayer.currentMediaItem?.localConfiguration?.uri?.toString()
            if (currentMediaUrl != previewUrl) {
                hasRenderedPreviewFrame = false
                previewPlayer.setMediaItem(MediaItem.fromUri(previewUrl))
                previewPlayer.prepare()
                previewPlayer.playWhenReady = false
            }
        } else {
            hasRenderedPreviewFrame = false
            previewPlayer.stop()
            previewPlayer.clearMediaItems()
        }
    }

    var controlsVisible by remember { mutableStateOf(false) }
    var interactionTick by remember { mutableIntStateOf(0) }

    // Unified scrubbing state (supports both direct bar drag & lower-half blind swipe)
    var isScrubbing by remember { mutableStateOf(false) }
    var isBlindScrubbing by remember { mutableStateOf(false) }
    var scrubOriginPosMs by remember { mutableLongStateOf(0L) }
    var scrubTargetPosMs by remember { mutableLongStateOf(0L) }
    var scrubThumbFraction by remember { mutableFloatStateOf(0f) }

    var currentPosMs by remember { mutableLongStateOf(0L) }
    var lastStablePosMs by remember(request.postId) { mutableLongStateOf(0L) }
    var bufferedPosMs by remember { mutableLongStateOf(0L) }
    var totalDurationMs by remember {
        mutableLongStateOf((request.media.videoDurationSeconds * 1000L).coerceAtLeast(0L))
    }

    // Throttled 100ms keyframe preview seek (>=400ms delta) while scrubbing so decoder never stalls
    val latestScrubTargetMs by rememberUpdatedState(scrubTargetPosMs)
    LaunchedEffect(isScrubbing, previewUrl, previewFailed) {
        if (!isScrubbing || previewUrl.isBlank() || previewFailed) return@LaunchedEffect
        var lastSeekPos = -1L
        var lastSeekUptime = 0L
        while (isScrubbing) {
            val target = latestScrubTargetMs
            val now = SystemClock.uptimeMillis()
            val deltaSufficient = lastSeekPos < 0L || abs(target - lastSeekPos) >= 400L
            if (deltaSufficient && (lastSeekUptime == 0L || now - lastSeekUptime >= 100L)) {
                previewPlayer.seekTo(target)
                lastSeekPos = target
                lastSeekUptime = now
            }
            delay(35L)
        }
    }

    // Timeout fallback: never keep spinning longer than 2500ms if first preview frame cannot render
    LaunchedEffect(isScrubbing, previewUrl, hasRenderedPreviewFrame, previewFailed) {
        if (isScrubbing && previewUrl.isNotBlank() && !hasRenderedPreviewFrame && !previewFailed) {
            delay(2_500L)
            if (!hasRenderedPreviewFrame) {
                previewFailed = true
            }
        }
    }

    // Gesture HUD state (brightness / volume / orientation only; seek uses frame preview window)
    var hudText by remember { mutableStateOf<String?>(null) }
    var hudIconType by remember { mutableStateOf(GestureZone.NONE) }
    var hudSeq by remember { mutableIntStateOf(0) }

    // Toast feedback capsule
    var toastMessage by remember { mutableStateOf<String?>(null) }
    var toastSeq by remember { mutableIntStateOf(0) }
    var isDownloading by remember { mutableStateOf(false) }

    // Long-press bubble picker state (root-level overlay with absolute coordinate hit-testing)
    var activeBubble by remember { mutableStateOf(ActiveBubbleType.NONE) }
    var bubbleHighlightedRow by remember { mutableIntStateOf(-1) }
    var speedPillBounds by remember { mutableStateOf(Rect.Zero) }
    var qualityPillBounds by remember { mutableStateOf(Rect.Zero) }
    var bubbleBoundsInRoot by remember { mutableStateOf(Rect.Zero) }
    var bubbleSizePx by remember { mutableStateOf(IntSize.Zero) }
    val optionYRanges = remember { mutableStateMapOf<Int, ClosedFloatingPointRange<Float>>() }

    // Track progress bar root position & width for accurate preview window clamping
    var controlsBarTopY by remember { mutableFloatStateOf(0f) }
    var controlsBarHorizontalBounds by remember { mutableStateOf(Rect.Zero) }
    var blindTrackTopY by remember { mutableFloatStateOf(0f) }
    var rootSizePx by remember { mutableStateOf(IntSize.Zero) }

    // Orientation tracking with TiltFlipGate (prevents opposite-side sensor double-flip)
    var isLandscapeMode by remember { mutableStateOf(false) }
    var lockedLandscapeSide by remember { mutableIntStateOf(1) }
    var manualLandscapeLocked by remember { mutableStateOf(false) }

    // Brightness cache
    var currentBrightness by remember {
        mutableFloatStateOf(
            runCatching {
                val attr = activity?.window?.attributes?.screenBrightness ?: -1f
                if (attr in 0.01f..1f) {
                    attr
                } else {
                    Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f
                }
            }.getOrDefault(0.5f).coerceIn(0.05f, 1f),
        )
    }

    val showToast: (String) -> Unit = remember {
        { msg ->
            toastMessage = msg
            toastSeq++
        }
    }

    val showHud: (GestureZone, String) -> Unit = remember {
        { zone, text ->
            hudIconType = zone
            hudText = text
            hudSeq++
        }
    }

    LaunchedEffect(hudSeq) {
        if (hudText != null) {
            delay(1_100L)
            hudText = null
        }
    }

    LaunchedEffect(toastSeq) {
        if (toastMessage != null) {
            delay(2_200L)
            toastMessage = null
        }
    }

    // Auto-hide controls after 3 seconds of inactivity (paused during scrubbing or bubble drag)
    LaunchedEffect(controlsVisible, interactionTick, isScrubbing, activeBubble, isPlaybackEnded) {
        if (controlsVisible && !isScrubbing && activeBubble == ActiveBubbleType.NONE && !isPlaybackEnded) {
            delay(3_000L)
            controlsVisible = false
        }
    }

    // Poll playback position & buffered progress smoothly (main player stays playing during scrub)
    LaunchedEffect(request.postId, initialBindReady, playerState.isPlaying, isPlaybackEnded) {
        while (true) {
            val player = OjoPlayerPool.currentPlayer
            if (player != null) {
                val stateSnap = OjoPlayerPool.state.value
                val rawPlayerDur = player.duration.takeIf { it > 0L } ?: 0L
                val fallbackDur = stateSnap.durationMs.takeIf { it > 0L }
                    ?: (request.media.videoDurationSeconds * 1000L).coerceAtLeast(0L)
                val dur = when {
                    rawPlayerDur > 1_000L -> rawPlayerDur
                    fallbackDur > 1_000L -> fallbackDur
                    rawPlayerDur > 0L -> rawPlayerDur
                    else -> fallbackDur
                }
                val pendingSeek = stateSnap.pendingSeekPositionMs
                val pos = if (pendingSeek != null && (player.playbackState != Player.STATE_READY || rawPlayerDur <= 0L)) {
                    pendingSeek
                } else if (!initialBindReady && (player.playbackState == Player.STATE_ENDED ||
                        (dur > 0L && player.currentPosition >= dur - 300L))
                ) {
                    0L
                } else {
                    player.currentPosition.coerceAtLeast(0L)
                }
                if (player.playbackState == Player.STATE_READY &&
                    rawPlayerDur > 1_000L &&
                    pos > 500L &&
                    pendingSeek == null
                ) {
                    lastStablePosMs = pos
                }
                val buf = player.bufferedPosition.coerceAtLeast(0L)
                currentPosMs = pos
                bufferedPosMs = buf
                totalDurationMs = dur
            }
            delay(200L)
        }
    }

    var savedPrevOrientation by remember { mutableIntStateOf(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) }
    var isClosingPlayer by remember { mutableStateOf(false) }

    fun restoreOrientationSynchronously() {
        val act = activity ?: return
        val wasLandscape = isLandscapeMode || resolveCurrentWindowLandscapeSide(act) != null
        isLandscapeMode = false
        manualLandscapeLocked = false
        if (savedPrevOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
            act.requestedOrientation = savedPrevOrientation
        } else if (wasLandscape) {
            // Synchronously snap back to portrait first so underlying detail screen re-measures cleanly
            act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            val autoRotateOn = runCatching {
                Settings.System.getInt(
                    context.contentResolver,
                    Settings.System.ACCELEROMETER_ROTATION,
                    0,
                ) == 1
            }.getOrDefault(false)
            val releaseDelayMs = if (autoRotateOn) 450L else 0L
            act.window?.decorView?.postDelayed(
                {
                    if (act.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_PORTRAIT) {
                        act.requestedOrientation = savedPrevOrientation
                    }
                },
                releaseDelayMs,
            )
        } else {
            act.requestedOrientation = savedPrevOrientation
        }
    }

    // Gravity tilt alignment gate while manually locked in landscape: wait until physical tilt
    // aligns with lockedLandscapeSide before arming 400ms debounced 180° landscape flipping.
    DisposableEffect(isLandscapeMode, manualLandscapeLocked, lockedLandscapeSide, isClosingPlayer, activity) {
        if (!isLandscapeMode || isClosingPlayer) {
            return@DisposableEffect onDispose {}
        }
        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (sensorManager == null || accelerometer == null) {
            return@DisposableEffect onDispose {}
        }
        val gate = TiltFlipGate(
            initialSide = lockedLandscapeSide,
            requireMatchedSideBeforeFlip = manualLandscapeLocked,
        )
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val values = event.values
                if (values.size < 3) return
                val ax = values[0]
                val ay = values[1]
                val az = values[2]
                val total = sqrt(ax * ax + ay * ay + az * az)
                val observedSide: Int? = if (total < 3f || abs(az) > 8.6f) {
                    null
                } else {
                    val absAx = abs(ax)
                    val currentSide = gate.currentSide
                    if (!gate.baselineConfirmed) {
                        when {
                            currentSide == 1 && absAx > abs(ay) * 1.45f && ax > 5.0f -> 1
                            currentSide == -1 && absAx > abs(ay) * 1.45f && ax < -5.0f -> -1
                            else -> null
                        }
                    } else {
                        when {
                            currentSide == 1 && absAx > abs(ay) * 1.55f && ax < -5.5f -> -1
                            currentSide == -1 && absAx > abs(ay) * 1.55f && ax > 5.5f -> 1
                            else -> currentSide
                        }
                    }
                }
                val emitted = gate.onSample(
                    observedSide = observedSide,
                    nowMs = SystemClock.uptimeMillis(),
                    debounceMs = 400L,
                )
                if (emitted != null && (emitted == 1 || emitted == -1)) {
                    lockedLandscapeSide = emitted
                    manualLandscapeLocked = false
                    applyFixedLandscapeSide(activity, emitted)
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        sensorManager.registerListener(listener, accelerometer, SensorManager.SENSOR_DELAY_UI)
        onDispose {
            sensorManager.unregisterListener(listener)
        }
    }

    // Single authoritative system bar synchronization delegated to MainActivity (zero multi-writer races)
    DisposableEffect(activity) {
        savedPrevOrientation = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        onFullscreenSystemBarStateChange(true, !controlsVisible)
        onDispose {
            if (!isClosingPlayer) {
                restoreOrientationSynchronously()
                OjoPlayerPool.setMuted(true)
                onFullscreenSystemBarStateChange(false, false)
            }
        }
    }

    LaunchedEffect(controlsVisible, isClosingPlayer) {
        if (!isClosingPlayer) {
            onFullscreenSystemBarStateChange(true, !controlsVisible)
        }
    }

    val toggleOrientation: () -> Unit = {
        val nextLandscape = !isLandscapeMode
        if (nextLandscape) {
            val initialSide = resolveCurrentWindowLandscapeSide(activity) ?: 1
            lockedLandscapeSide = initialSide
            manualLandscapeLocked = true
            isLandscapeMode = true
            applyFixedLandscapeSide(activity, initialSide)
        } else {
            isLandscapeMode = false
            manualLandscapeLocked = false
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        crownHaptic.rowCross()
        showHud(GestureZone.ORIENTATION, if (nextLandscape) "横屏全屏" else "竖屏模式")
    }

    val resolvedVideoWidth = if (playerState.videoWidth > 0) playerState.videoWidth else request.media.width
    val resolvedVideoHeight = if (playerState.videoHeight > 0) playerState.videoHeight else request.media.height
    val isLandscapeVideo = remember(resolvedVideoWidth, resolvedVideoHeight) {
        resolvedVideoWidth > 0 && resolvedVideoHeight > 0 && resolvedVideoWidth > resolvedVideoHeight
    }

    val dismissImmediately: () -> Unit = {
        if (!isClosingPlayer) {
            isClosingPlayer = true
            // Restore orientation, system bars & theme icon contrast synchronously BEFORE removing fullscreen
            restoreOrientationSynchronously()
            OjoPlayerPool.setMuted(true)
            onFullscreenSystemBarStateChange(false, false)
            onDismiss()
        }
    }

    BackHandler(enabled = true) {
        if (activeBubble != ActiveBubbleType.NONE) {
            activeBubble = ActiveBubbleType.NONE
            bubbleHighlightedRow = -1
            optionYRanges.clear()
            bubbleBoundsInRoot = Rect.Zero
            bubbleSizePx = IntSize.Zero
        } else if (isLandscapeMode) {
            isLandscapeMode = false
            manualLandscapeLocked = false
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            dismissImmediately()
        }
    }

    val latestIsLandscapeVideo by rememberUpdatedState(isLandscapeVideo)
    val latestToggleOrientation by rememberUpdatedState(toggleOrientation)
    val latestTotalDuration by rememberUpdatedState(totalDurationMs)
    val latestActiveBubble by rememberUpdatedState(activeBubble)

    val edgeGuardPx = remember(density) { with(density) { 24.dp.toPx() } }
    val crownStepPx = remember(density) { with(density) { 9.dp.toPx() } }
    val touchSlopPx = remember(context) { ViewConfiguration.get(context).scaledTouchSlop.toFloat() }
    val cancelHorizontalPx = remember(density) { with(density) { 72.dp.toPx() } }

    val activePlayer = OjoPlayerPool.currentPlayer
    DisposableEffect(activePlayer, request.postId) {
        val player = activePlayer
        if (player == null) {
            onDispose {}
        } else {
            val listener = object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (!initialBindReady) return
                    when (playbackState) {
                        Player.STATE_ENDED -> {
                            val poolSnap = OjoPlayerPool.state.value
                            val validEnd = poolSnap.isEnded &&
                                poolSnap.pendingSeekPositionMs == null &&
                                (player.duration > 1_000L || poolSnap.durationMs > 1_000L)
                            if (validEnd) {
                                isPlaybackEnded = true
                            }
                        }
                        Player.STATE_READY, Player.STATE_BUFFERING -> {
                            val dur = player.duration.takeIf { it > 0L } ?: 0L
                            if (dur <= 0L || player.currentPosition < dur - 300L) {
                                isPlaybackEnded = false
                            }
                        }
                    }
                }
            }
            player.addListener(listener)
            onDispose {
                player.removeListener(listener)
            }
        }
    }
    val speedOptions = PlaybackSpeedOptions
    val currentSpeedIndex = remember(playerState.playbackSpeed) {
        speedOptions.indexOfFirst { abs(it - playerState.playbackSpeed) < 0.05f }.coerceAtLeast(1)
    }
    val currentQualityIndex = remember(activeVariant?.url, availableVariants) {
        val byUrl = availableVariants.indexOfFirst { it.url == activeVariant?.url }
        if (byUrl >= 0) {
            byUrl
        } else {
            availableVariants.indexOfFirst { it.label == activeVariant?.label }.coerceAtLeast(0)
        }
    }

    // Bubble rows arranged ergonomically top-to-bottom (higher speed / higher quality at top)
    val speedBubbleOptions = remember {
        speedOptions.indices.reversed().map { idx ->
            BubbleOption(label = formatSpeedLabel(speedOptions[idx]), valueIndex = idx)
        }
    }
    val qualityBubbleOptions = remember(availableVariants) {
        availableVariants.indices.map { idx ->
            BubbleOption(label = availableVariants[idx].label, valueIndex = idx)
        }
    }

    val onSelectSpeed: (Int) -> Unit = { idx ->
        val nextSpeed = speedOptions.getOrNull(idx)
        if (nextSpeed != null) {
            OjoPlayerPool.setPlaybackSpeed(nextSpeed)
            showToast("倍速 ${formatSpeedLabel(nextSpeed)}")
        }
        interactionTick++
    }
    val onSelectQuality: (Int) -> Unit = { idx ->
        val nextVariant = availableVariants.getOrNull(idx)
        if (nextVariant != null) {
            val playerNow = OjoPlayerPool.currentPlayer
            val liveGoodPos = if (playerNow != null &&
                playerNow.playbackState == Player.STATE_READY &&
                playerNow.duration > 1_000L &&
                playerNow.currentPosition > 500L
            ) {
                playerNow.currentPosition
            } else {
                0L
            }
            val pendingSeek = OjoPlayerPool.state.value.pendingSeekPositionMs
            val targetPos = when {
                liveGoodPos > 500L -> liveGoodPos
                pendingSeek != null && pendingSeek > 500L -> pendingSeek
                lastStablePosMs > 500L -> lastStablePosMs
                else -> currentPosMs.coerceAtLeast(0L)
            }
            currentPosMs = targetPos
            if (targetPos > 500L) {
                lastStablePosMs = targetPos
            }
            isPlaybackEnded = false
            OjoPlayerPool.switchVariant(nextVariant, targetPositionMs = targetPos)
            showToast("清晰度切换至 ${nextVariant.label}")
        }
        interactionTick++
    }

    val pendingSeekPos = playerState.pendingSeekPositionMs
    val effectivePosMs = when {
        isScrubbing -> scrubTargetPosMs
        pendingSeekPos != null -> pendingSeekPos
        else -> currentPosMs
    }
    val displayedPlayedFraction = when {
        isScrubbing -> scrubThumbFraction
        totalDurationMs <= 0L -> 0f
        isPlaybackEnded -> 1f
        else -> (effectivePosMs.toFloat() / totalDurationMs.toFloat()).coerceIn(0f, 1f)
    }
    val originMarkerFraction = if (isScrubbing && totalDurationMs > 0L) {
        (scrubOriginPosMs.toFloat() / totalDurationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        null
    }
    val bufferedFraction = if (totalDurationMs > 0L) {
        (bufferedPosMs.toFloat() / totalDurationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val remainingMs = if (totalDurationMs > 0L) {
        (totalDurationMs - effectivePosMs).coerceAtLeast(0L)
    } else {
        0L
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(PlayerBgBlack)
            .onSizeChanged { rootSizePx = it },
    ) {
        // Video surface seamlessly reusing ExoPlayer from OjoPlayerPool
        if (activePlayer != null) {
            AndroidView(
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        setBackgroundColor(AndroidColor.BLACK)
                        setShutterBackgroundColor(AndroidColor.BLACK)
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        player = activePlayer
                    }
                },
                update = { pv ->
                    if (pv.player !== activePlayer) {
                        pv.player = activePlayer
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Blind gesture layer:
        // - Lower half (50% ~ 92% height) horizontal swipe scrubs progress with live frame preview
        // - Left / Right 1/3 vertical swipe adjusts brightness / volume
        // - Middle 1/3 downward swipe toggles landscape/portrait (landscape videos only)
        // First-frame axis locking after touchSlop ensures smooth coexistence.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(edgeGuardPx, touchSlopPx, crownStepPx) {
                    var lastTapTime = 0L
                    var singleTapJob: kotlinx.coroutines.Job? = null

                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (latestActiveBubble != ActiveBubbleType.NONE) return@awaitEachGesture

                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val h = size.height.toFloat().coerceAtLeast(1f)
                        val startX = down.position.x
                        val startY = down.position.y

                        val inEdgeGuard = startX < edgeGuardPx ||
                            startX > w - edgeGuardPx ||
                            startY < edgeGuardPx ||
                            startY > h - edgeGuardPx

                        val inSeekBand = startY in (h * 0.50f)..(h * 0.92f)
                        val isLeftThird = startX < w * 0.33f
                        val isRightThird = startX > w * 0.67f
                        val isMiddleThird = !isLeftThird && !isRightThird

                        var activeZone = GestureZone.NONE
                        var totalDx = 0f
                        var totalDy = 0f
                        var startBrightness = currentBrightness
                        var startVolume = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
                        val maxVolume = (audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15).coerceAtLeast(1)
                        var seekStartPos = 0L
                        var seekTargetPos = 0L
                        var lastCrownStep = 0
                        var lastDeltaMs = 0L
                        var movedAwayFromOrigin = false
                        var edgePulseState = 0 // -1 start, 1 end, 0 middle
                        var orientationTriggered = false

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                if (activeZone == GestureZone.SEEK) {
                                    OjoPlayerPool.seekTo(seekTargetPos)
                                    currentPosMs = seekTargetPos
                                    lastStablePosMs = seekTargetPos
                                    isScrubbing = false
                                    isBlindScrubbing = false
                                } else if (activeZone == GestureZone.NONE) {
                                    val now = System.currentTimeMillis()
                                    if (now - lastTapTime < 260L) {
                                        singleTapJob?.cancel()
                                        lastTapTime = 0L
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        if (isPlaybackEnded) {
                                            isPlaybackEnded = false
                                            OjoPlayerPool.replay()
                                        } else {
                                            OjoPlayerPool.togglePlayPause()
                                        }
                                        controlsVisible = true
                                        interactionTick++
                                    } else {
                                        lastTapTime = now
                                        singleTapJob = scope.launch {
                                            delay(250L)
                                            controlsVisible = !controlsVisible
                                            if (controlsVisible) interactionTick++
                                        }
                                    }
                                }
                                break
                            }

                            if (inEdgeGuard) continue
                            val delta = change.positionChange()
                            totalDx += delta.x
                            totalDy += delta.y

                            if (activeZone == GestureZone.NONE) {
                                val absX = abs(totalDx)
                                val absY = abs(totalDy)
                                if (absX > touchSlopPx || absY > touchSlopPx) {
                                    activeZone = when {
                                        inSeekBand && absX > absY -> GestureZone.SEEK
                                        absY > absX && isLeftThird -> GestureZone.BRIGHTNESS
                                        absY > absX && isRightThird -> GestureZone.VOLUME
                                        absY > absX && isMiddleThird && totalDy > 0f && latestIsLandscapeVideo -> {
                                            GestureZone.ORIENTATION
                                        }
                                        else -> GestureZone.NONE
                                    }
                                    when (activeZone) {
                                        GestureZone.SEEK -> {
                                            seekStartPos = OjoPlayerPool.currentPlayer?.currentPosition?.coerceAtLeast(0L) ?: currentPosMs
                                            seekTargetPos = seekStartPos
                                            val dur = latestTotalDuration.coerceAtLeast(1_000L)
                                            scrubOriginPosMs = seekStartPos
                                            scrubTargetPosMs = seekTargetPos
                                            scrubThumbFraction = (seekTargetPos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                                            isScrubbing = true
                                            isBlindScrubbing = !controlsVisible
                                            lastCrownStep = 0
                                            lastDeltaMs = 0L
                                            movedAwayFromOrigin = false
                                            edgePulseState = 0
                                        }
                                        GestureZone.BRIGHTNESS -> startBrightness = currentBrightness
                                        GestureZone.VOLUME -> {
                                            startVolume = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
                                        }
                                        else -> Unit
                                    }
                                }
                            }

                            when (activeZone) {
                                GestureZone.BRIGHTNESS -> {
                                    change.consume()
                                    val fraction = -totalDy / (h * 0.55f)
                                    val next = (startBrightness + fraction).coerceIn(0.02f, 1f)
                                    currentBrightness = next
                                    activity?.window?.let { win ->
                                        win.attributes = win.attributes.apply {
                                            screenBrightness = next
                                        }
                                    }
                                    showHud(GestureZone.BRIGHTNESS, "亮度 ${(next * 100f).roundToInt()}%")
                                }
                                GestureZone.VOLUME -> {
                                    change.consume()
                                    val fraction = -totalDy / (h * 0.55f)
                                    val nextVol = (startVolume + fraction * maxVolume).roundToInt().coerceIn(0, maxVolume)
                                    audioManager?.setStreamVolume(AudioManager.STREAM_MUSIC, nextVol, 0)
                                    val pct = ((nextVol.toFloat() / maxVolume.toFloat()) * 100f).roundToInt()
                                    showHud(GestureZone.VOLUME, "音量 $pct%")
                                }
                                GestureZone.SEEK -> {
                                    change.consume()
                                    val dur = latestTotalDuration.coerceAtLeast(1_000L)
                                    val maxSpanMs = dur.coerceIn(15_000L, 120_000L)
                                    val deltaMs = ((totalDx / w) * maxSpanMs.toFloat()).toLong()
                                    seekTargetPos = (seekStartPos + deltaMs).coerceIn(0L, dur)
                                    val actualDeltaMs = seekTargetPos - seekStartPos
                                    scrubTargetPosMs = seekTargetPos
                                    scrubThumbFraction = (seekTargetPos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)

                                    val currentStep = (totalDx / crownStepPx).toInt()
                                    val newEdgeState = when {
                                        seekTargetPos <= 0L -> -1
                                        seekTargetPos >= dur -> 1
                                        else -> 0
                                    }
                                    if (abs(actualDeltaMs) > 800L) {
                                        movedAwayFromOrigin = true
                                    }
                                    val crossedOrigin = movedAwayFromOrigin && (
                                        (lastDeltaMs < 0L && actualDeltaMs >= 0L) ||
                                            (lastDeltaMs > 0L && actualDeltaMs <= 0L)
                                        )
                                    when {
                                        newEdgeState != 0 && newEdgeState != edgePulseState -> {
                                            crownHaptic.confirm()
                                        }
                                        crossedOrigin -> {
                                            crownHaptic.confirm()
                                        }
                                        currentStep != lastCrownStep -> {
                                            crownHaptic.tick()
                                        }
                                    }
                                    lastCrownStep = currentStep
                                    lastDeltaMs = actualDeltaMs
                                    edgePulseState = newEdgeState
                                }
                                GestureZone.ORIENTATION -> {
                                    change.consume()
                                    if (!orientationTriggered && totalDy > touchSlopPx * 4.2f) {
                                        orientationTriggered = true
                                        latestToggleOrientation()
                                    }
                                }
                                GestureZone.NONE -> Unit
                            }
                        }
                    }
                },
        )

        // Buffering indicator when loading or silently refreshing expired stream
        if ((playerState.isBuffering || playerState.isRefreshingStream) &&
            !isPlaybackEnded &&
            playerState.errorMessage == null
        ) {
            OjoDangoWaveLoadingIndicator(
                compact = true,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        // Ended state cover backdrop + centered replay button (never show bare black screen)
        if (isPlaybackEnded) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(PlayerBgBlack),
            ) {
                val endedCoverUrl = previewCoverUrl.ifBlank { request.media.largeUrl }
                if (endedCoverUrl.isNotBlank()) {
                    AsyncImage(
                        model = endedCoverUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.35f)),
                )
            }
            Surface(
                shape = CircleShape,
                color = PlayerGlassBg,
                border = BorderStroke(0.75.dp, PlayerGlassBorder),
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(64.dp)
                    .clip(CircleShape)
                    .clickable {
                        crownHaptic.rowCross()
                        isPlaybackEnded = false
                        OjoPlayerPool.replay()
                        controlsVisible = false
                    },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Replay,
                        contentDescription = "重新播放",
                        tint = Color.White,
                        modifier = Modifier.size(34.dp),
                    )
                }
            }
        }

        // Error message fallback
        val errorMsg = playerState.errorMessage
        if (errorMsg != null) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = PlayerGlassBg,
                border = BorderStroke(0.75.dp, PlayerGlassBorder),
                modifier = Modifier.align(Alignment.Center),
            ) {
                Text(
                    text = errorMsg,
                    fontSize = 13.5.sp,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                )
            }
        }

        // Soft centered HUD for brightness / volume / orientation
        val activeHud = hudText
        androidx.compose.animation.AnimatedVisibility(
            visible = activeHud != null && !isScrubbing,
            enter = fadeIn(OjoMotion.microEnterFadeSpec()),
            exit = fadeOut(OjoMotion.microExitFadeSpec()),
            modifier = Modifier
                .align(Alignment.Center)
                .offset(y = (-64).dp)
                .zIndex(8f),
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = PlayerGlassBg,
                border = BorderStroke(0.75.dp, PlayerGlassBorder),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    when (hudIconType) {
                        GestureZone.BRIGHTNESS -> Icon(
                            imageVector = Icons.Outlined.BrightnessMedium,
                            contentDescription = null,
                            tint = PlayerPurpleBright,
                            modifier = Modifier.size(18.dp),
                        )
                        GestureZone.VOLUME -> Icon(
                            imageVector = Icons.Outlined.VolumeUp,
                            contentDescription = null,
                            tint = PlayerPurpleBright,
                            modifier = Modifier.size(18.dp),
                        )
                        GestureZone.ORIENTATION -> Icon(
                            imageVector = Icons.Outlined.ScreenRotation,
                            contentDescription = null,
                            tint = PlayerPurpleBright,
                            modifier = Modifier.size(18.dp),
                        )
                        else -> Unit
                    }
                    Text(
                        text = activeHud.orEmpty(),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color.White,
                    )
                }
            }
        }

        // Top-most floating toast capsule for save / speed / quality feedback
        val activeToast = toastMessage
        androidx.compose.animation.AnimatedVisibility(
            visible = activeToast != null,
            enter = fadeIn(OjoMotion.microEnterFadeSpec()),
            exit = fadeOut(OjoMotion.microExitFadeSpec()),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .stableStatusBarsPadding()
                .padding(top = 20.dp, start = 24.dp, end = 24.dp)
                .zIndex(30f),
        ) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = PlayerGlassBg,
                border = BorderStroke(0.75.dp, PlayerGlassBorder),
                shadowElevation = 6.dp,
            ) {
                Text(
                    text = activeToast.orEmpty(),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                )
            }
        }

        // Minimalist bottom track displayed transiently while blind-swiping with controls hidden
        androidx.compose.animation.AnimatedVisibility(
            visible = isBlindScrubbing && !controlsVisible,
            enter = fadeIn(OjoMotion.microEnterFadeSpec()),
            exit = fadeOut(OjoMotion.microExitFadeSpec()),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 22.dp, vertical = 32.dp)
                .zIndex(14f),
        ) {
            XStyleProgressTrackVisual(
                playedFraction = displayedPlayedFraction,
                bufferedFraction = bufferedFraction,
                originMarkerFraction = originMarkerFraction,
                isScrubbing = true,
                primaryColor = primaryPurple,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(22.dp)
                    .onGloballyPositioned { coords ->
                        blindTrackTopY = coords.positionInRoot().y
                    },
            )
        }

        // Bottom control bar (bubble pickers decoupled to root overlay so Row baseline never shifts)
        androidx.compose.animation.AnimatedVisibility(
            visible = controlsVisible || isPlaybackEnded,
            enter = fadeIn(OjoMotion.microEnterFadeSpec()),
            exit = fadeOut(OjoMotion.microExitFadeSpec()),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .zIndex(6f),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.48f),
                                Color.Black.copy(alpha = 0.78f),
                            ),
                        ),
                    )
                    .navigationBarsPadding()
                    .padding(horizontal = 22.dp, vertical = 16.dp),
            ) {
                // Row above progress bar: left countdown, right mute + download
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = formatDurationMs(remainingMs),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = Color.White,
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = PlayerGlassBg,
                            border = BorderStroke(0.75.dp, PlayerGlassBorder),
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .clickable {
                                    interactionTick++
                                    crownHaptic.rowCross()
                                    OjoPlayerPool.toggleMute()
                                },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (playerState.isMuted) Icons.Outlined.VolumeOff else Icons.Outlined.VolumeUp,
                                    contentDescription = if (playerState.isMuted) "取消静音" else "静音",
                                    tint = Color.White,
                                    modifier = Modifier.size(19.dp),
                                )
                            }
                        }

                        Surface(
                            shape = CircleShape,
                            color = PlayerGlassBg,
                            border = BorderStroke(0.75.dp, PlayerGlassBorder),
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .clickable(enabled = !isDownloading && availableVariants.isNotEmpty()) {
                                    interactionTick++
                                    isDownloading = true
                                    showToast("正在准备下载最高清 MP4…")
                                    scope.launch {
                                        val res = OjoMediaSaveManager.saveVideoToDownloads(
                                            context = context,
                                            videoQualities = availableVariants,
                                            postId = request.postId.removePrefix("rt_"),
                                            okHttpClient = okHttpClient,
                                            onProgress = { pct ->
                                                if (pct % 20 == 0 || pct == 100) {
                                                    showToast("正在下载视频 $pct%…")
                                                }
                                            },
                                        )
                                        isDownloading = false
                                        when (res) {
                                            is MediaSaveResult.Success -> showToast(res.notice ?: "已保存至 Download/OJO/Videos")
                                            is MediaSaveResult.Failure -> showToast(res.reason)
                                        }
                                    }
                                },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                if (isDownloading) {
                                    CircularProgressIndicator(
                                        strokeWidth = 1.8.dp,
                                        color = PlayerPurpleBright,
                                        modifier = Modifier.size(16.dp),
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Outlined.Download,
                                        contentDescription = "下载最高清 MP4",
                                        tint = Color.White,
                                        modifier = Modifier.size(19.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                // X-style minimalist 3-color thin progress bar with crown haptics & live frame preview
                XStyleInteractiveScrubber(
                    playedFraction = displayedPlayedFraction,
                    bufferedFraction = bufferedFraction,
                    originMarkerFraction = originMarkerFraction,
                    isScrubbing = isScrubbing && !isBlindScrubbing,
                    primaryColor = primaryPurple,
                    durationMs = totalDurationMs,
                    currentPosMs = currentPosMs,
                    crownStepPx = crownStepPx,
                    crownHaptic = crownHaptic,
                    onScrubStart = { originMs, targetMs, fraction ->
                        isBlindScrubbing = false
                        isScrubbing = true
                        scrubOriginPosMs = originMs
                        scrubTargetPosMs = targetMs
                        scrubThumbFraction = fraction
                        interactionTick++
                    },
                    onScrubMove = { targetMs, fraction ->
                        scrubTargetPosMs = targetMs
                        scrubThumbFraction = fraction
                        interactionTick++
                    },
                    onScrubEnd = { finalMs ->
                        OjoPlayerPool.seekTo(finalMs)
                        currentPosMs = finalMs
                        lastStablePosMs = finalMs
                        isScrubbing = false
                        interactionTick++
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp)
                        .onGloballyPositioned { coords ->
                            controlsBarTopY = coords.positionInRoot().y
                            controlsBarHorizontalBounds = coords.boundsInRoot()
                        },
                )

                Spacer(modifier = Modifier.height(6.dp))

                // Row below progress bar: left play/pause/replay, right speed / quality / rotate
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = CircleShape,
                        color = PlayerGlassBg,
                        border = BorderStroke(0.75.dp, PlayerGlassBorder),
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable {
                                interactionTick++
                                crownHaptic.rowCross()
                                if (isPlaybackEnded) {
                                    isPlaybackEnded = false
                                    OjoPlayerPool.replay()
                                } else {
                                    OjoPlayerPool.togglePlayPause()
                                }
                            },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = when {
                                    isPlaybackEnded -> Icons.Rounded.Replay
                                    playerState.isPlaying -> Icons.Rounded.Pause
                                    else -> Icons.Rounded.PlayArrow
                                },
                                contentDescription = "播放/暂停",
                                tint = Color.White,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Speed button: tap cycles reliably via rememberUpdatedState; long-press slides upward bubble
                        TapOrHoldSlidePill(
                            label = formatSpeedLabel(playerState.playbackSpeed),
                            enabled = true,
                            options = speedBubbleOptions,
                            currentValueIndex = currentSpeedIndex,
                            cancelHorizontalPx = cancelHorizontalPx,
                            bubbleBoundsInRoot = if (activeBubble == ActiveBubbleType.SPEED) bubbleBoundsInRoot else Rect.Zero,
                            optionYRanges = optionYRanges,
                            onBoundsChanged = { speedPillBounds = it },
                            onSelectValueIndex = onSelectSpeed,
                            onHoldStart = {
                                interactionTick++
                                optionYRanges.clear()
                                bubbleBoundsInRoot = Rect.Zero
                                bubbleSizePx = IntSize.Zero
                                activeBubble = ActiveBubbleType.SPEED
                                bubbleHighlightedRow = -1
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            },
                            onHoldHighlightRowChanged = { row ->
                                if (bubbleHighlightedRow != row) {
                                    bubbleHighlightedRow = row
                                    if (row >= 0) {
                                        crownHaptic.rowCross()
                                    }
                                }
                            },
                            onHoldEnd = {
                                activeBubble = ActiveBubbleType.NONE
                                bubbleHighlightedRow = -1
                                optionYRanges.clear()
                                bubbleBoundsInRoot = Rect.Zero
                                bubbleSizePx = IntSize.Zero
                                interactionTick++
                            },
                        )

                        // Quality button: shows active label; grayed out & non-interactive when <= 1 variant
                        val canSwitchQuality = availableVariants.size > 1
                        TapOrHoldSlidePill(
                            label = activeVariant?.label ?: "标清",
                            enabled = canSwitchQuality,
                            options = qualityBubbleOptions,
                            currentValueIndex = currentQualityIndex,
                            cancelHorizontalPx = cancelHorizontalPx,
                            bubbleBoundsInRoot = if (activeBubble == ActiveBubbleType.QUALITY) bubbleBoundsInRoot else Rect.Zero,
                            optionYRanges = optionYRanges,
                            onBoundsChanged = { qualityPillBounds = it },
                            onSelectValueIndex = onSelectQuality,
                            onHoldStart = {
                                interactionTick++
                                optionYRanges.clear()
                                bubbleBoundsInRoot = Rect.Zero
                                bubbleSizePx = IntSize.Zero
                                activeBubble = ActiveBubbleType.QUALITY
                                bubbleHighlightedRow = -1
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            },
                            onHoldHighlightRowChanged = { row ->
                                if (bubbleHighlightedRow != row) {
                                    bubbleHighlightedRow = row
                                    if (row >= 0) {
                                        crownHaptic.rowCross()
                                    }
                                }
                            },
                            onHoldEnd = {
                                activeBubble = ActiveBubbleType.NONE
                                bubbleHighlightedRow = -1
                                optionYRanges.clear()
                                bubbleBoundsInRoot = Rect.Zero
                                bubbleSizePx = IntSize.Zero
                                interactionTick++
                            },
                        )

                        // Rotate button (landscape/portrait toggle)
                        Surface(
                            shape = CircleShape,
                            color = PlayerGlassBg,
                            border = BorderStroke(0.75.dp, PlayerGlassBorder),
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .clickable {
                                    interactionTick++
                                    toggleOrientation()
                                },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Outlined.ScreenRotation,
                                    contentDescription = "旋转屏幕",
                                    tint = Color.White,
                                    modifier = Modifier.size(19.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Root-level floating real-time video frame preview window above scrubbing thumb
        if (isScrubbing && totalDurationMs > 0L) {
            val previewWidthDp = when {
                isLandscapeVideo -> 160.dp
                resolvedVideoWidth > 0 && resolvedVideoHeight > 0 -> 90.dp
                else -> 144.dp
            }
            val previewHeightDp = when {
                isLandscapeVideo -> 90.dp
                resolvedVideoWidth > 0 && resolvedVideoHeight > 0 -> 144.dp
                else -> 88.dp
            }
            val previewWidthPx = with(density) { previewWidthDp.toPx() }
            val previewHeightPx = with(density) { previewHeightDp.toPx() }
            val edgeMarginPx = with(density) { 14.dp.toPx() }
            val gapAboveBarPx = with(density) { 14.dp.toPx() }
            val rootW = rootSizePx.width.toFloat().coerceAtLeast(1f)
            val rootH = rootSizePx.height.toFloat().coerceAtLeast(1f)

            val trackLeft = if (!isBlindScrubbing && controlsBarHorizontalBounds.width > 0f) {
                controlsBarHorizontalBounds.left
            } else {
                with(density) { 22.dp.toPx() }
            }
            val trackWidth = if (!isBlindScrubbing && controlsBarHorizontalBounds.width > 0f) {
                controlsBarHorizontalBounds.width
            } else {
                (rootW - with(density) { 44.dp.toPx() }).coerceAtLeast(1f)
            }
            val thumbCenterX = trackLeft + scrubThumbFraction * trackWidth
            val previewX = (thumbCenterX - previewWidthPx / 2f)
                .coerceIn(edgeMarginPx, (rootW - previewWidthPx - edgeMarginPx).coerceAtLeast(edgeMarginPx))

            val anchorTopY = when {
                isBlindScrubbing && !controlsVisible && blindTrackTopY > 0f -> blindTrackTopY
                controlsBarTopY > 0f -> controlsBarTopY
                else -> rootH - with(density) { 112.dp.toPx() }
            }
            val previewY = (anchorTopY - previewHeightPx - gapAboveBarPx).coerceAtLeast(edgeMarginPx)

            val deltaMs = scrubTargetPosMs - scrubOriginPosMs
            val sign = if (deltaMs >= 0L) "+" else "-"
            val previewLabel = "${formatDurationMs(scrubTargetPosMs)} ($sign${formatDurationMs(abs(deltaMs))})"

            Surface(
                shape = RoundedCornerShape(10.dp),
                color = Color(0xFF140A19),
                border = BorderStroke(1.dp, PlayerGlassBorderStrong),
                shadowElevation = 10.dp,
                modifier = Modifier
                    .zIndex(22f)
                    .offset { IntOffset(previewX.roundToInt(), previewY.roundToInt()) }
                    .width(previewWidthDp)
                    .height(previewHeightDp),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    // Clear video cover image underneath so fallback/initial state never flashes black
                    if (previewCoverUrl.isNotBlank()) {
                        AsyncImage(
                            model = previewCoverUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    if (!previewFailed) {
                        AndroidView(
                            factory = { ctx ->
                                TextureView(ctx).also { tv ->
                                    previewPlayer.setVideoTextureView(tv)
                                }
                            },
                            update = { tv ->
                                previewPlayer.setVideoTextureView(tv)
                            },
                            onRelease = { tv ->
                                previewPlayer.clearVideoTextureView(tv)
                            },
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer { alpha = if (hasRenderedPreviewFrame) 1f else 0f },
                        )
                    }

                    // Show spinner ONLY before the first preview frame arrives and before timeout/error
                    if (!hasRenderedPreviewFrame && !previewFailed) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.35f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(
                                strokeWidth = 1.6.dp,
                                color = PlayerPurpleBright.copy(alpha = 0.85f),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    if (previewFailed) {
                        // Graceful fallback: clear cover + prominent target timestamp & offset
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.42f))
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = formatDurationMs(scrubTargetPosMs),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                    maxLines = 1,
                                )
                                Text(
                                    text = "($sign${formatDurationMs(abs(deltaMs))})",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = PlayerPurpleBright,
                                    maxLines = 1,
                                )
                            }
                        }
                    } else {
                        // Bottom monospace target time & relative offset overlay on live preview frame
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .background(
                                    Brush.verticalGradient(
                                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f)),
                                    ),
                                )
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = previewLabel,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = Color.White,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }

        // Root-level upward floating glass bubble picker (never shifts bottom bar alignment)
        val bubbleOptions = when (activeBubble) {
            ActiveBubbleType.SPEED -> speedBubbleOptions
            ActiveBubbleType.QUALITY -> if (availableVariants.size > 1) qualityBubbleOptions else emptyList()
            ActiveBubbleType.NONE -> emptyList()
        }
        val activeValueIndexForBubble = when (activeBubble) {
            ActiveBubbleType.SPEED -> currentSpeedIndex
            ActiveBubbleType.QUALITY -> currentQualityIndex
            ActiveBubbleType.NONE -> -1
        }
        val anchorBounds = when (activeBubble) {
            ActiveBubbleType.SPEED -> speedPillBounds
            ActiveBubbleType.QUALITY -> qualityPillBounds
            ActiveBubbleType.NONE -> Rect.Zero
        }

        if (activeBubble != ActiveBubbleType.NONE && bubbleOptions.isNotEmpty() && anchorBounds.width > 0f) {
            val bubbleMarginPx = with(density) { 14.dp.toPx() }
            val bubbleGapPx = with(density) { 10.dp.toPx() }
            val estBubbleW = if (bubbleSizePx.width > 0) bubbleSizePx.width.toFloat() else with(density) { 94.dp.toPx() }
            val estBubbleH = if (bubbleSizePx.height > 0) bubbleSizePx.height.toFloat() else with(density) { (bubbleOptions.size * 34 + 12).dp.toPx() }
            val rootW = rootSizePx.width.toFloat().coerceAtLeast(1f)
            val bubbleX = (anchorBounds.center.x - estBubbleW / 2f)
                .coerceIn(bubbleMarginPx, (rootW - estBubbleW - bubbleMarginPx).coerceAtLeast(bubbleMarginPx))
            val bubbleY = (anchorBounds.top - estBubbleH - bubbleGapPx).coerceAtLeast(bubbleMarginPx)

            Box(
                modifier = Modifier
                    .zIndex(25f)
                    .offset { IntOffset(bubbleX.roundToInt(), bubbleY.roundToInt()) },
            ) {
                androidx.compose.animation.AnimatedVisibility(
                    visible = activeBubble != ActiveBubbleType.NONE,
                    enter = fadeIn(OjoMotion.microEnterFadeSpec()) + scaleIn(
                        initialScale = 0.88f,
                        animationSpec = OjoMotion.microEnterFloatSpec(),
                        transformOrigin = TransformOrigin(0.5f, 1f),
                    ),
                    exit = fadeOut(OjoMotion.microExitFadeSpec()) + scaleOut(
                        targetScale = 0.88f,
                        animationSpec = OjoMotion.microExitFloatSpec(),
                        transformOrigin = TransformOrigin(0.5f, 1f),
                    ),
                ) {
                    AnchorGlassBubblePicker(
                        options = bubbleOptions,
                        activeValueIndex = activeValueIndexForBubble,
                        highlightedRowIndex = bubbleHighlightedRow,
                        primaryColor = primaryPurple,
                        onBubblePositioned = { bounds, size ->
                            bubbleBoundsInRoot = bounds
                            bubbleSizePx = size
                        },
                        onOptionRowPositioned = { rowIdx, yRange ->
                            optionYRanges[rowIdx] = yRange
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun XStyleInteractiveScrubber(
    playedFraction: Float,
    bufferedFraction: Float,
    originMarkerFraction: Float?,
    isScrubbing: Boolean,
    primaryColor: Color,
    durationMs: Long,
    currentPosMs: Long,
    crownStepPx: Float,
    crownHaptic: CrownHapticController,
    onScrubStart: (originMs: Long, targetMs: Long, fraction: Float) -> Unit,
    onScrubMove: (targetMs: Long, fraction: Float) -> Unit,
    onScrubEnd: (finalMs: Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val latestDurationMs by rememberUpdatedState(durationMs)
    val latestCurrentPosMs by rememberUpdatedState(currentPosMs)
    val latestOnScrubStart by rememberUpdatedState(onScrubStart)
    val latestOnScrubMove by rememberUpdatedState(onScrubMove)
    val latestOnScrubEnd by rememberUpdatedState(onScrubEnd)

    Box(
        modifier = modifier.pointerInput(crownStepPx) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                down.consume()
                val dur = latestDurationMs.coerceAtLeast(1L)
                val trackW = size.width.toFloat().coerceAtLeast(1f)
                val originMs = latestCurrentPosMs.coerceIn(0L, dur)
                val startFraction = (down.position.x / trackW).coerceIn(0f, 1f)
                var targetMs = (startFraction * dur).toLong().coerceIn(0L, dur)
                var lastCrownStep = 0
                var lastDeltaMs = targetMs - originMs
                var movedAwayFromOrigin = abs(lastDeltaMs) > 800L
                var edgePulseState = when {
                    targetMs <= 0L -> -1
                    targetMs >= dur -> 1
                    else -> 0
                }
                var cumulativeDx = 0f

                latestOnScrubStart(originMs, targetMs, startFraction)
                crownHaptic.tick()

                while (true) {
                    val event = awaitPointerEvent()
                    val ch = event.changes.firstOrNull { it.id == down.id } ?: break
                    ch.consume()
                    if (!ch.pressed) break

                    val dx = ch.positionChange().x
                    cumulativeDx += dx
                    val fraction = (ch.position.x / trackW).coerceIn(0f, 1f)
                    targetMs = (fraction * dur).toLong().coerceIn(0L, dur)
                    val deltaMs = targetMs - originMs

                    val currentStep = (cumulativeDx / crownStepPx).toInt()
                    val newEdgeState = when {
                        targetMs <= 0L -> -1
                        targetMs >= dur -> 1
                        else -> 0
                    }
                    if (abs(deltaMs) > 800L) {
                        movedAwayFromOrigin = true
                    }
                    val crossedOrigin = movedAwayFromOrigin && (
                        (lastDeltaMs < 0L && deltaMs >= 0L) ||
                            (lastDeltaMs > 0L && deltaMs <= 0L)
                        )
                    when {
                        newEdgeState != 0 && newEdgeState != edgePulseState -> crownHaptic.confirm()
                        crossedOrigin -> crownHaptic.confirm()
                        currentStep != lastCrownStep -> crownHaptic.tick()
                    }
                    lastCrownStep = currentStep
                    lastDeltaMs = deltaMs
                    edgePulseState = newEdgeState

                    latestOnScrubMove(targetMs, fraction)
                }

                latestOnScrubEnd(targetMs)
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        XStyleProgressTrackVisual(
            playedFraction = playedFraction,
            bufferedFraction = bufferedFraction,
            originMarkerFraction = originMarkerFraction,
            isScrubbing = isScrubbing,
            primaryColor = primaryColor,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun XStyleProgressTrackVisual(
    playedFraction: Float,
    bufferedFraction: Float,
    originMarkerFraction: Float?,
    isScrubbing: Boolean,
    primaryColor: Color,
    modifier: Modifier = Modifier,
) {
    val trackHeight by animateDpAsState(
        targetValue = if (isScrubbing) 5.dp else 3.dp,
        animationSpec = tween(durationMillis = 120),
        label = "videoTrackHeight",
    )
    val thumbDiameter by animateDpAsState(
        targetValue = if (isScrubbing) 14.dp else 10.dp,
        animationSpec = tween(durationMillis = 120),
        label = "videoThumbDiameter",
    )

    Canvas(modifier = modifier) {
        val w = size.width
        val centerY = size.height / 2f
        val trackH = trackHeight.toPx()
        val trackTop = centerY - trackH / 2f
        val radius = CornerRadius(trackH / 2f, trackH / 2f)

        // 1) Unbuffered dark gray background rail
        drawRoundRect(
            color = TrackUnbufferedColor,
            topLeft = Offset(0f, trackTop),
            size = Size(w, trackH),
            cornerRadius = radius,
        )

        // 2) Buffered light gray pre-read rail
        val bufW = (w * bufferedFraction.coerceIn(0f, 1f))
        if (bufW > 0f) {
            drawRoundRect(
                color = TrackBufferedColor,
                topLeft = Offset(0f, trackTop),
                size = Size(bufW, trackH),
                cornerRadius = radius,
            )
        }

        // 3) Played dreamy purple rail
        val playedClamped = playedFraction.coerceIn(0f, 1f)
        val playedW = w * playedClamped
        if (playedW > 0f) {
            drawRoundRect(
                color = primaryColor,
                topLeft = Offset(0f, trackTop),
                size = Size(playedW, trackH),
                cornerRadius = radius,
            )
        }

        // 4) Semi-transparent origin jump dot during scrubbing
        if (originMarkerFraction != null) {
            val originX = (w * originMarkerFraction.coerceIn(0f, 1f))
            drawCircle(
                color = Color.White.copy(alpha = 0.58f),
                radius = 3.dp.toPx(),
                center = Offset(originX, centerY),
            )
        }

        // 5) Crisp thumb dot (white with subtle primary ring when dragging)
        val thumbRadius = thumbDiameter.toPx() / 2f
        val thumbX = playedW.coerceIn(0f, w)
        drawCircle(
            color = Color.White,
            radius = thumbRadius,
            center = Offset(thumbX, centerY),
        )
        if (isScrubbing) {
            drawCircle(
                color = primaryColor.copy(alpha = 0.65f),
                radius = thumbRadius + 1.dp.toPx(),
                center = Offset(thumbX, centerY),
                style = Stroke(width = 1.5.dp.toPx()),
            )
        }
    }
}

@Composable
private fun AnchorGlassBubblePicker(
    options: List<BubbleOption>,
    activeValueIndex: Int,
    highlightedRowIndex: Int,
    primaryColor: Color,
    onBubblePositioned: (Rect, IntSize) -> Unit,
    onOptionRowPositioned: (Int, ClosedFloatingPointRange<Float>) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = PlayerGlassBg,
        border = BorderStroke(1.dp, PlayerGlassBorderStrong),
        shadowElevation = 10.dp,
        modifier = Modifier
            .onGloballyPositioned { coords ->
                onBubblePositioned(coords.boundsInRoot(), coords.size)
            },
    ) {
        Column(
            modifier = Modifier
                .width(96.dp)
                .padding(vertical = 6.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            options.forEachIndexed { rowIdx, option ->
                val isHovered = rowIdx == highlightedRowIndex
                val isCurrent = option.valueIndex == activeValueIndex
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onGloballyPositioned { coords ->
                            val topY = coords.positionInRoot().y
                            val bottomY = topY + coords.size.height.toFloat()
                            onOptionRowPositioned(rowIdx, topY..bottomY)
                        }
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            when {
                                isHovered -> primaryColor.copy(alpha = 0.85f)
                                isCurrent -> Color.White.copy(alpha = 0.14f)
                                else -> Color.Transparent
                            },
                        )
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = option.label,
                        fontSize = 12.5.sp,
                        fontWeight = if (isHovered || isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                        color = when {
                            isHovered -> Color.White
                            isCurrent -> PlayerPurpleBright
                            else -> Color.White.copy(alpha = 0.78f)
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun TapOrHoldSlidePill(
    label: String,
    enabled: Boolean,
    options: List<BubbleOption>,
    currentValueIndex: Int,
    cancelHorizontalPx: Float,
    bubbleBoundsInRoot: Rect,
    optionYRanges: Map<Int, ClosedFloatingPointRange<Float>>,
    onBoundsChanged: (Rect) -> Unit,
    onSelectValueIndex: (Int) -> Unit,
    onHoldStart: () -> Unit,
    onHoldHighlightRowChanged: (Int) -> Unit,
    onHoldEnd: () -> Unit,
) {
    // Always read live state inside pointerInput so tap cycling never captures stale closures
    val latestCurrentIndex by rememberUpdatedState(currentValueIndex)
    val latestOptions by rememberUpdatedState(options)
    val latestOnSelect by rememberUpdatedState(onSelectValueIndex)
    val latestOnHoldStart by rememberUpdatedState(onHoldStart)
    val latestOnHoldHighlight by rememberUpdatedState(onHoldHighlightRowChanged)
    val latestOnHoldEnd by rememberUpdatedState(onHoldEnd)
    val latestBubbleBounds by rememberUpdatedState(bubbleBoundsInRoot)
    val latestOptionYRanges by rememberUpdatedState(optionYRanges)

    var localPillBounds by remember { mutableStateOf(Rect.Zero) }
    val latestPillBounds by rememberUpdatedState(localPillBounds)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (enabled) PlayerGlassBg else PlayerGlassBg.copy(alpha = 0.62f),
        border = BorderStroke(
            width = 0.75.dp,
            color = if (enabled) PlayerGlassBorder else PlayerGlassBorder.copy(alpha = 0.16f),
        ),
        modifier = Modifier
            .height(34.dp)
            .onGloballyPositioned { coords ->
                val bounds = coords.boundsInRoot()
                localPillBounds = bounds
                onBoundsChanged(bounds)
            }
            .clip(RoundedCornerShape(16.dp))
            .then(
                if (enabled) {
                    Modifier.pointerInput(cancelHorizontalPx) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            down.consume()

                            // Wait up to 180ms to distinguish short tap vs long-press slide selection
                            val releasedEarly = withTimeoutOrNull(180L) {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val ch = event.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull true
                                    ch.consume()
                                    if (!ch.pressed) return@withTimeoutOrNull true
                                }
                                @Suppress("UNREACHABLE_CODE")
                                true
                            } ?: false

                            if (releasedEarly) {
                                val count = latestOptions.size
                                if (count > 0) {
                                    val nextIdx = (latestCurrentIndex + 1) % count
                                    latestOnSelect(nextIdx)
                                }
                                return@awaitEachGesture
                            }

                            latestOnHoldStart()
                            var currentHitRow = -1

                            while (true) {
                                val event = awaitPointerEvent()
                                val ch = event.changes.firstOrNull { it.id == down.id } ?: break
                                ch.consume()
                                if (!ch.pressed) break

                                val pillRect = latestPillBounds
                                val fingerRootX = pillRect.left + ch.position.x
                                val fingerRootY = pillRect.top + ch.position.y

                                val bRect = latestBubbleBounds
                                val horizontallyCancelled = bRect.width > 0f && (
                                    fingerRootX < bRect.left - cancelHorizontalPx ||
                                        fingerRootX > bRect.right + cancelHorizontalPx
                                    )

                                val nextHitRow = if (horizontallyCancelled) {
                                    -1
                                } else {
                                    latestOptionYRanges.entries
                                        .firstOrNull { (_, range) -> fingerRootY >= range.start && fingerRootY <= range.endInclusive }
                                        ?.key ?: -1
                                }

                                if (nextHitRow != currentHitRow) {
                                    currentHitRow = nextHitRow
                                    latestOnHoldHighlight(nextHitRow)
                                }
                            }

                            if (currentHitRow >= 0) {
                                val chosen = latestOptions.getOrNull(currentHitRow)
                                if (chosen != null) {
                                    latestOnSelect(chosen.valueIndex)
                                }
                            }
                            latestOnHoldEnd()
                        }
                    }
                } else {
                    Modifier
                },
            ),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 13.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = if (enabled) Color.White else PlayerPurpleBright.copy(alpha = 0.42f),
                maxLines = 1,
            )
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
