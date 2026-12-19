package com.ojo.app.ui.media

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.zIndex
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.ojo.app.data.db.model.VideoQualityVariant
import com.ojo.app.data.media.MediaQualityManager
import com.ojo.app.data.media.MediaSaveResult
import com.ojo.app.data.media.OjoMediaSaveManager
import com.ojo.app.data.media.OjoPlayerPool
import com.ojo.app.ui.components.OjoDangoWaveLoadingIndicator
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val PlayerBgBlack = Color(0xFF000000)
private val PlayerPurple = Color(0xFFAF52DE)
private val PlayerPurpleBright = Color(0xFFD4B8FF)
private val PlayerGlassBg = Color(0xD91E1228) // ~85% dark dreamy purple glass
private val PlayerGlassBorder = Color(0xFFD4B8FF)

private val PlaybackSpeedOptions = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f)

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

private fun formatSpeedLabel(speed: Float): String =
    if (speed == speed.toInt().toFloat()) {
        "${speed.toInt()}.0x"
    } else {
        val text = String.format(Locale.US, "%.2f", speed).trimEnd('0').trimEnd('.')
        "${text}x"
    }

@OptIn(UnstableApi::class)
@Composable
fun FullscreenVideoPlayer(
    request: VideoPlayerRequest,
    okHttpClient: OkHttpClient,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val activity = remember(context) { context.findActivity() }
    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }

    val qualityConfig = LocalMediaQualityConfig.current
    val networkType = LocalOjoNetworkType.current
    val playerState by OjoPlayerPool.state.collectAsStateWithLifecycle()

    val preferredVariant = remember(request.media.videoVariants, qualityConfig, networkType) {
        MediaQualityManager.selectPreferredVideoVariant(
            request.media.videoVariants,
            qualityConfig,
            networkType,
        ) ?: request.media.videoVariants.firstOrNull()
    }

    // Hand off the exact same ExoPlayer instance seamlessly (unmuting automatically in fullscreen)
    LaunchedEffect(request.postId, preferredVariant?.url) {
        val target = preferredVariant ?: return@LaunchedEffect
        OjoPlayerPool.prepareOrReuse(
            context = context,
            postId = request.postId,
            variants = request.media.videoVariants,
            preferredVariant = target,
            muted = false,
            fallbackWidth = request.media.width,
            fallbackHeight = request.media.height,
        )
    }

    var controlsVisible by remember { mutableStateOf(false) }
    var interactionTick by remember { mutableIntStateOf(0) }
    var isSeekingBySlider by remember { mutableStateOf(false) }
    var sliderProgress by remember { mutableFloatStateOf(0f) }

    var currentPosMs by remember { mutableLongStateOf(0L) }
    var bufferedPosMs by remember { mutableLongStateOf(0L) }
    var totalDurationMs by remember {
        mutableLongStateOf((request.media.videoDurationSeconds * 1000L).coerceAtLeast(0L))
    }

    // Gesture HUD state
    var hudText by remember { mutableStateOf<String?>(null) }
    var hudIconType by remember { mutableStateOf(GestureZone.NONE) }
    var hudSeq by remember { mutableIntStateOf(0) }

    // Toast feedback capsule
    var toastMessage by remember { mutableStateOf<String?>(null) }
    var toastSeq by remember { mutableIntStateOf(0) }
    var isDownloading by remember { mutableStateOf(false) }

    // Long-press bubble picker state
    var activeBubble by remember { mutableStateOf(ActiveBubbleType.NONE) }
    var bubblePreviewIndex by remember { mutableIntStateOf(0) }

    // Orientation tracking
    var isLandscapeMode by remember { mutableStateOf(false) }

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

    // Auto-hide HUD after short pause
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
    LaunchedEffect(controlsVisible, interactionTick, isSeekingBySlider, activeBubble, playerState.isEnded) {
        if (controlsVisible && !isSeekingBySlider && activeBubble == ActiveBubbleType.NONE && !playerState.isEnded) {
            delay(3_000L)
            controlsVisible = false
        }
    }

    // Poll playback position & buffered progress smoothly
    LaunchedEffect(request.postId, playerState.isPlaying, playerState.isEnded, isSeekingBySlider) {
        while (true) {
            val player = OjoPlayerPool.currentPlayer
            if (player != null && !isSeekingBySlider) {
                val pos = player.currentPosition.coerceAtLeast(0L)
                val buf = player.bufferedPosition.coerceAtLeast(0L)
                val dur = player.duration.takeIf { it > 0L }
                    ?: (request.media.videoDurationSeconds * 1000L).coerceAtLeast(0L)
                currentPosMs = pos
                bufferedPosMs = buf
                totalDurationMs = dur
            }
            delay(250L)
        }
    }

    // Manage system bars, cutout mode & restore portrait orientation + system bars on exit
    DisposableEffect(view, activity) {
        val dialogWindow = (view.parent as? DialogWindowProvider)?.window
        val activityWindow = activity?.window
        val targetWindow = dialogWindow ?: activityWindow
        val controller = targetWindow?.let { WindowCompat.getInsetsController(it, view) }
        val activityController = activityWindow?.let { win ->
            WindowCompat.getInsetsController(win, win.decorView)
        }
        val prevLightStatus = activityController?.isAppearanceLightStatusBars
            ?: controller?.isAppearanceLightStatusBars ?: false
        val prevLightNav = activityController?.isAppearanceLightNavigationBars
            ?: controller?.isAppearanceLightNavigationBars ?: false
        val prevBehavior = activityController?.systemBarsBehavior
            ?: controller?.systemBarsBehavior
            ?: WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
        val prevOrientation = activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

        dialogWindow?.let { win ->
            WindowCompat.setDecorFitsSystemWindows(win, false)
            win.setBackgroundDrawable(ColorDrawable(AndroidColor.TRANSPARENT))
            win.setDimAmount(0f)
            win.setLayout(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                win.attributes = win.attributes.apply {
                    layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
        }

        controller?.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.isAppearanceLightStatusBars = false
        controller?.isAppearanceLightNavigationBars = false
        activityController?.isAppearanceLightStatusBars = false
        activityController?.isAppearanceLightNavigationBars = false
        // Default entry hides system bars & chrome completely
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        activityController?.hide(WindowInsetsCompat.Type.systemBars())

        onDispose {
            // Restore portrait / original orientation and re-mute when returning to inline feed
            activity?.requestedOrientation = prevOrientation
            OjoPlayerPool.setMuted(true)
            controller?.systemBarsBehavior = prevBehavior
            controller?.show(WindowInsetsCompat.Type.systemBars())
            controller?.isAppearanceLightStatusBars = prevLightStatus
            controller?.isAppearanceLightNavigationBars = prevLightNav
            activityController?.systemBarsBehavior = prevBehavior
            activityController?.show(WindowInsetsCompat.Type.systemBars())
            activityController?.isAppearanceLightStatusBars = prevLightStatus
            activityController?.isAppearanceLightNavigationBars = prevLightNav
        }
    }

    LaunchedEffect(controlsVisible, view, activity) {
        val dialogWindow = (view.parent as? DialogWindowProvider)?.window
        val activityWindow = activity?.window
        val targetWindow = dialogWindow ?: activityWindow ?: return@LaunchedEffect
        val controller = WindowCompat.getInsetsController(targetWindow, view)
        val activityController = activityWindow?.let { win ->
            WindowCompat.getInsetsController(win, win.decorView)
        }
        if (controlsVisible) {
            controller.show(WindowInsetsCompat.Type.systemBars())
            activityController?.show(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.hide(WindowInsetsCompat.Type.systemBars())
            activityController?.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    val toggleOrientation: () -> Unit = {
        val nextLandscape = !isLandscapeMode
        isLandscapeMode = nextLandscape
        activity?.requestedOrientation = if (nextLandscape) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        showHud(GestureZone.ORIENTATION, if (nextLandscape) "横屏全屏" else "竖屏模式")
    }

    val isLandscapeVideo = remember(
        playerState.videoWidth,
        playerState.videoHeight,
        request.media.width,
        request.media.height,
    ) {
        val w = if (playerState.videoWidth > 0) playerState.videoWidth else request.media.width
        val h = if (playerState.videoHeight > 0) playerState.videoHeight else request.media.height
        w > 0 && h > 0 && w > h
    }

    // Back / system edge swipe closes fullscreen player and restores portrait orientation
    BackHandler(enabled = true) {
        if (activeBubble != ActiveBubbleType.NONE) {
            activeBubble = ActiveBubbleType.NONE
        } else if (isLandscapeMode) {
            isLandscapeMode = false
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            onDismiss()
        }
    }

    val latestIsLandscapeVideo by rememberUpdatedState(isLandscapeVideo)
    val latestToggleOrientation by rememberUpdatedState(toggleOrientation)
    val latestTotalDuration by rememberUpdatedState(totalDurationMs)
    val latestActiveBubble by rememberUpdatedState(activeBubble)

    val edgeGuardPx = remember(density) { with(density) { 24.dp.toPx() } }
    val zoneDividerGapPx = remember(density) { with(density) { 14.dp.toPx() } }
    val dragSlopPx = remember(density) { with(density) { 12.dp.toPx() } }

    val activePlayer = OjoPlayerPool.currentPlayer
    val availableVariants = remember(playerState.variants, request.media.videoVariants) {
        if (playerState.variants.isNotEmpty()) playerState.variants else request.media.videoVariants
    }
    val activeVariant = playerState.activeVariant ?: preferredVariant
    val speedOptions = PlaybackSpeedOptions
    val currentSpeedIndex = remember(playerState.playbackSpeed) {
        speedOptions.indexOfFirst { abs(it - playerState.playbackSpeed) < 0.05f }.coerceAtLeast(1)
    }
    val currentQualityIndex = remember(activeVariant?.url, availableVariants) {
        availableVariants.indexOfFirst { it.url == activeVariant?.url }.coerceAtLeast(0)
    }

    val remainingMs = (totalDurationMs - currentPosMs).coerceAtLeast(0L)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(PlayerBgBlack),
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

        // 4-zone blind gesture layer with edge & inter-zone safety isolation bands
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(edgeGuardPx, zoneDividerGapPx, dragSlopPx) {
                    var lastTapTime = 0L
                    var singleTapJob: kotlinx.coroutines.Job? = null

                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        if (latestActiveBubble != ActiveBubbleType.NONE) return@awaitEachGesture

                        val w = size.width.toFloat()
                        val h = size.height.toFloat()
                        val startX = down.position.x
                        val startY = down.position.y

                        // Edge safety isolation band for system back gestures
                        val inEdgeGuard = startX < edgeGuardPx ||
                            startX > w - edgeGuardPx ||
                            startY < edgeGuardPx ||
                            startY > h - edgeGuardPx

                        val isBottomThird = startY > h * 0.66f + zoneDividerGapPx * 0.5f
                        val isLeftThird = startX < w * 0.33f - zoneDividerGapPx * 0.5f
                        val isRightThird = startX > w * 0.67f + zoneDividerGapPx * 0.5f
                        val isMiddleThird = startX > w * 0.33f + zoneDividerGapPx * 0.5f &&
                            startX < w * 0.67f - zoneDividerGapPx * 0.5f

                        var activeZone = GestureZone.NONE
                        var totalDx = 0f
                        var totalDy = 0f
                        var startBrightness = currentBrightness
                        var startVolume = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
                        val maxVolume = (audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15).coerceAtLeast(1)
                        var seekStartPos = OjoPlayerPool.currentPlayer?.currentPosition?.coerceAtLeast(0L) ?: 0L
                        var seekTargetPos = seekStartPos
                        var orientationTriggered = false

                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                if (activeZone == GestureZone.SEEK) {
                                    OjoPlayerPool.seekTo(seekTargetPos)
                                } else if (activeZone == GestureZone.NONE) {
                                    // Tap vs double-tap detection
                                    val now = System.currentTimeMillis()
                                    if (now - lastTapTime < 260L) {
                                        singleTapJob?.cancel()
                                        lastTapTime = 0L
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        OjoPlayerPool.togglePlayPause()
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
                                if (absX > dragSlopPx || absY > dragSlopPx) {
                                    activeZone = when {
                                        isBottomThird && absX > absY * 1.2f -> GestureZone.SEEK
                                        !isBottomThird && isLeftThird && absY > absX * 1.25f -> GestureZone.BRIGHTNESS
                                        !isBottomThird && isRightThird && absY > absX * 1.25f -> GestureZone.VOLUME
                                        !isBottomThird && isMiddleThird && totalDy > dragSlopPx && absY > absX * 1.4f -> {
                                            // Only landscape videos respond to middle-zone downward swipe!
                                            if (latestIsLandscapeVideo) GestureZone.ORIENTATION else GestureZone.NONE
                                        }
                                        else -> GestureZone.NONE
                                    }
                                    if (activeZone == GestureZone.SEEK) {
                                        seekStartPos = OjoPlayerPool.currentPlayer?.currentPosition?.coerceAtLeast(0L) ?: 0L
                                        seekTargetPos = seekStartPos
                                    } else if (activeZone == GestureZone.BRIGHTNESS) {
                                        startBrightness = currentBrightness
                                    } else if (activeZone == GestureZone.VOLUME) {
                                        startVolume = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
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
                                    val deltaMs = ((totalDx / w) * 90_000f).toLong()
                                    seekTargetPos = (seekStartPos + deltaMs).coerceIn(0L, dur)
                                    val sign = if (deltaMs >= 0L) "+" else "-"
                                    showHud(
                                        GestureZone.SEEK,
                                        "${formatDurationMs(seekTargetPos)} / ${formatDurationMs(dur)} ($sign${formatDurationMs(abs(deltaMs))})",
                                    )
                                }
                                GestureZone.ORIENTATION -> {
                                    change.consume()
                                    if (!orientationTriggered && totalDy > dragSlopPx * 4.2f) {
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

        // Buffering indicator when loading stream
        if (playerState.isBuffering && !playerState.isEnded && playerState.errorMessage == null) {
            OjoDangoWaveLoadingIndicator(
                compact = true,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        // Ended state centered replay button
        if (playerState.isEnded) {
            Surface(
                shape = CircleShape,
                color = PlayerGlassBg,
                border = BorderStroke(1.dp, PlayerGlassBorder.copy(alpha = 0.7f)),
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(64.dp)
                    .clip(CircleShape)
                    .clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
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
                border = BorderStroke(0.75.dp, PlayerGlassBorder.copy(alpha = 0.5f)),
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

        // Soft centered HUD for brightness / volume / seek preview
        val activeHud = hudText
        androidx.compose.animation.AnimatedVisibility(
            visible = activeHud != null,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(180)),
            modifier = Modifier
                .align(Alignment.Center)
                .offset(y = (-64).dp)
                .zIndex(8f),
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = PlayerGlassBg,
                border = BorderStroke(1.dp, PlayerGlassBorder.copy(alpha = 0.65f)),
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

        // Top-most floating toast capsule for save / quality switches
        val activeToast = toastMessage
        androidx.compose.animation.AnimatedVisibility(
            visible = activeToast != null,
            enter = fadeIn(tween(140)),
            exit = fadeOut(tween(180)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 20.dp, start = 24.dp, end = 24.dp)
                .zIndex(12f),
        ) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = PlayerGlassBg,
                border = BorderStroke(0.75.dp, PlayerGlassBorder.copy(alpha = 0.7f)),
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

        // Bottom control bar with generous safe padding & spacing
        androidx.compose.animation.AnimatedVisibility(
            visible = controlsVisible || playerState.isEnded,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(200)),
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
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.12f))
                                .clickable {
                                    interactionTick++
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    OjoPlayerPool.toggleMute()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (playerState.isMuted) Icons.Outlined.VolumeOff else Icons.Outlined.VolumeUp,
                                contentDescription = if (playerState.isMuted) "取消静音" else "静音",
                                tint = Color.White,
                                modifier = Modifier.size(19.dp),
                            )
                        }

                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.12f))
                                .clickable(enabled = !isDownloading) {
                                    interactionTick++
                                    isDownloading = true
                                    showToast("正在准备下载最高清 MP4…")
                                    scope.launch {
                                        val res = OjoMediaSaveManager.saveVideoToDownloads(
                                            context = context,
                                            videoQualities = availableVariants,
                                            postId = request.postId,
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
                            contentAlignment = Alignment.Center,
                        ) {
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

                Spacer(modifier = Modifier.height(6.dp))

                // Double-layer progress bar (buffered track + dreamy purple played track)
                val displayedFraction = if (isSeekingBySlider) {
                    sliderProgress
                } else if (totalDurationMs > 0L) {
                    (currentPosMs.toFloat() / totalDurationMs.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }
                val bufferedFraction = if (totalDurationMs > 0L) {
                    (bufferedPosMs.toFloat() / totalDurationMs.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(28.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    // Buffered secondary track
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color.White.copy(alpha = 0.22f)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(bufferedFraction)
                                .height(3.dp)
                                .background(Color.White.copy(alpha = 0.48f)),
                        )
                    }

                    Slider(
                        value = displayedFraction,
                        onValueChange = { next ->
                            isSeekingBySlider = true
                            sliderProgress = next
                            interactionTick++
                            val targetMs = (next * totalDurationMs).toLong()
                            currentPosMs = targetMs
                        },
                        onValueChangeFinished = {
                            val targetMs = (sliderProgress * totalDurationMs).toLong()
                            OjoPlayerPool.seekTo(targetMs)
                            isSeekingBySlider = false
                            interactionTick++
                        },
                        colors = SliderDefaults.colors(
                            thumbColor = PlayerPurpleBright,
                            activeTrackColor = PlayerPurple,
                            inactiveTrackColor = Color.Transparent,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                // Row below progress bar: left play/pause/replay, right speed / quality / rotate
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.14f))
                            .clickable {
                                interactionTick++
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                OjoPlayerPool.togglePlayPause()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = when {
                                playerState.isEnded -> Icons.Rounded.Replay
                                playerState.isPlaying -> Icons.Rounded.Pause
                                else -> Icons.Rounded.PlayArrow
                            },
                            contentDescription = "播放/暂停",
                            tint = Color.White,
                            modifier = Modifier.size(24.dp),
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        // Speed button: tap to cycle, long-press to slide-select anchored glass bubble
                        Box(contentAlignment = Alignment.BottomCenter) {
                            androidx.compose.animation.AnimatedVisibility(
                                visible = activeBubble == ActiveBubbleType.SPEED,
                                enter = fadeIn(tween(120)) + scaleIn(
                                    initialScale = 0.85f,
                                    transformOrigin = TransformOrigin(0.5f, 1f),
                                ),
                                exit = fadeOut(tween(120)) + scaleOut(
                                    targetScale = 0.85f,
                                    transformOrigin = TransformOrigin(0.5f, 1f),
                                ),
                                modifier = Modifier
                                    .offset(y = (-48).dp)
                                    .zIndex(20f),
                            ) {
                                AnchorGlassBubblePicker(
                                    labels = speedOptions.map(::formatSpeedLabel),
                                    highlightedIndex = bubblePreviewIndex,
                                )
                            }

                            TapOrHoldSlidePill(
                                label = formatSpeedLabel(playerState.playbackSpeed),
                                enabled = true,
                                optionCount = speedOptions.size,
                                currentIndex = currentSpeedIndex,
                                onTap = {
                                    interactionTick++
                                    val nextIdx = (currentSpeedIndex + 1) % speedOptions.size
                                    val nextSpeed = speedOptions[nextIdx]
                                    OjoPlayerPool.setPlaybackSpeed(nextSpeed)
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    showToast("倍速 ${formatSpeedLabel(nextSpeed)}")
                                },
                                onHoldStart = { idx ->
                                    activeBubble = ActiveBubbleType.SPEED
                                    bubblePreviewIndex = idx
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                },
                                onHoldMove = { idx ->
                                    if (bubblePreviewIndex != idx) {
                                        bubblePreviewIndex = idx
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                },
                                onHoldRelease = { idx ->
                                    activeBubble = ActiveBubbleType.NONE
                                    if (idx != null) {
                                        val nextSpeed = speedOptions[idx]
                                        OjoPlayerPool.setPlaybackSpeed(nextSpeed)
                                        showToast("倍速 ${formatSpeedLabel(nextSpeed)}")
                                    }
                                    interactionTick++
                                },
                            )
                        }

                        // Quality button: disabled/grayed out if only 1 variant exists
                        val canSwitchQuality = availableVariants.size > 1
                        Box(contentAlignment = Alignment.BottomCenter) {
                            androidx.compose.animation.AnimatedVisibility(
                                visible = activeBubble == ActiveBubbleType.QUALITY && canSwitchQuality,
                                enter = fadeIn(tween(120)) + scaleIn(
                                    initialScale = 0.85f,
                                    transformOrigin = TransformOrigin(0.5f, 1f),
                                ),
                                exit = fadeOut(tween(120)) + scaleOut(
                                    targetScale = 0.85f,
                                    transformOrigin = TransformOrigin(0.5f, 1f),
                                ),
                                modifier = Modifier
                                    .offset(y = (-48).dp)
                                    .zIndex(20f),
                            ) {
                                AnchorGlassBubblePicker(
                                    labels = availableVariants.map { it.label },
                                    highlightedIndex = bubblePreviewIndex,
                                )
                            }

                            TapOrHoldSlidePill(
                                label = activeVariant?.label ?: "标清",
                                enabled = canSwitchQuality,
                                optionCount = availableVariants.size,
                                currentIndex = currentQualityIndex,
                                onTap = {
                                    interactionTick++
                                    val nextIdx = (currentQualityIndex + 1) % availableVariants.size
                                    val nextVariant = availableVariants[nextIdx]
                                    OjoPlayerPool.switchVariant(nextVariant)
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    showToast("清晰度切换至 ${nextVariant.label}")
                                },
                                onHoldStart = { idx ->
                                    activeBubble = ActiveBubbleType.QUALITY
                                    bubblePreviewIndex = idx
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                },
                                onHoldMove = { idx ->
                                    if (bubblePreviewIndex != idx) {
                                        bubblePreviewIndex = idx
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                },
                                onHoldRelease = { idx ->
                                    activeBubble = ActiveBubbleType.NONE
                                    if (idx != null) {
                                        val nextVariant = availableVariants[idx]
                                        OjoPlayerPool.switchVariant(nextVariant)
                                        showToast("清晰度切换至 ${nextVariant.label}")
                                    }
                                    interactionTick++
                                },
                            )
                        }

                        // Rotate button (landscape/portrait toggle)
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.14f))
                                .clickable {
                                    interactionTick++
                                    toggleOrientation()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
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
}

@Composable
private fun AnchorGlassBubblePicker(
    labels: List<String>,
    highlightedIndex: Int,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = PlayerGlassBg,
        border = BorderStroke(1.dp, PlayerGlassBorder),
        shadowElevation = 10.dp,
    ) {
        Column(
            modifier = Modifier
                .width(90.dp)
                .padding(vertical = 6.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            labels.forEachIndexed { idx, text ->
                val selected = idx == highlightedIndex
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (selected) PlayerPurple.copy(alpha = 0.72f) else Color.Transparent,
                        )
                        .padding(vertical = 7.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = text,
                        fontSize = 12.5.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) Color.White else Color.White.copy(alpha = 0.76f),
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
    optionCount: Int,
    currentIndex: Int,
    onTap: () -> Unit,
    onHoldStart: (Int) -> Unit,
    onHoldMove: (Int) -> Unit,
    onHoldRelease: (Int?) -> Unit,
) {
    val density = LocalDensity.current
    val itemStepPx = remember(density) { with(density) { 30.dp.toPx() } }
    val cancelHorizontalPx = remember(density) { with(density) { 96.dp.toPx() } }
    val latestCurrentIndex by rememberUpdatedState(currentIndex)
    val latestOptionCount by rememberUpdatedState(optionCount)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (enabled) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.06f),
        border = BorderStroke(
            width = 0.75.dp,
            color = if (enabled) Color.White.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.10f),
        ),
        modifier = Modifier
            .height(34.dp)
            .clip(RoundedCornerShape(16.dp))
            .then(
                if (enabled) {
                    Modifier.pointerInput(optionCount, itemStepPx, cancelHorizontalPx) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val holdStartPos = down.position
                            var holdActivated = false
                            var selectedIdx = latestCurrentIndex.coerceIn(0, (latestOptionCount - 1).coerceAtLeast(0))

                            // Wait up to 180ms to distinguish tap vs long-press slide selection
                            val releasedEarly = withTimeoutOrNull(180L) {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val ch = event.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull true
                                    if (!ch.pressed) return@withTimeoutOrNull true
                                }
                                @Suppress("UNREACHABLE_CODE")
                                true
                            } ?: false

                            if (releasedEarly) {
                                onTap()
                                return@awaitEachGesture
                            }

                            holdActivated = true
                            onHoldStart(selectedIdx)
                            var cancelled = false

                            while (true) {
                                val event = awaitPointerEvent()
                                val ch = event.changes.firstOrNull { it.id == down.id } ?: break
                                ch.consume()
                                if (!ch.pressed) break

                                val dx = abs(ch.position.x - holdStartPos.x)
                                if (dx > cancelHorizontalPx) {
                                    cancelled = true
                                } else {
                                    cancelled = false
                                    val dy = ch.position.y - holdStartPos.y
                                    val deltaSteps = (dy / itemStepPx).roundToInt()
                                    val nextIdx = (latestCurrentIndex + deltaSteps)
                                        .coerceIn(0, (latestOptionCount - 1).coerceAtLeast(0))
                                    if (nextIdx != selectedIdx) {
                                        selectedIdx = nextIdx
                                        onHoldMove(nextIdx)
                                    }
                                }
                            }

                            if (holdActivated) {
                                onHoldRelease(if (cancelled) null else selectedIdx)
                            }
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
                color = if (enabled) Color.White else Color.White.copy(alpha = 0.42f),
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
