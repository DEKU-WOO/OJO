package com.ojo.app.ui.media

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.rounded.MotionPhotosOn
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import com.ojo.app.ui.theme.OjoMotion
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.zIndex
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowRgb565
import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.db.model.MediaType
import com.ojo.app.data.db.model.PostMediaItem
import com.ojo.app.data.db.model.nonVideoImageUrl
import com.ojo.app.data.db.model.upgradeSinaImageToLarge
import com.ojo.app.data.db.model.upgradeSinaImageToMw1024
import com.ojo.app.data.media.MediaSaveResult
import com.ojo.app.data.media.OjoMediaSaveManager
import com.ojo.app.data.network.WeiboHttpClient
import com.ojo.app.ui.components.OjoDangoAiIcon
import com.ojo.app.ui.components.stableStatusBarsPadding
import com.ojo.app.ui.components.OjoDangoWaveLoadingIndicator
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.saket.telephoto.zoomable.ZoomSpec
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage
import me.saket.telephoto.zoomable.rememberZoomableImageState
import me.saket.telephoto.zoomable.rememberZoomableState
import okhttp3.OkHttpClient
import java.io.File
import kotlin.math.abs

data class ImageViewerRequest(
    val images: List<PostMediaItem>,
    val initialIndex: Int = 0,
    val sourcePost: PostEntity? = null,
    val sourcePostId: String = "",
)

private val ViewerBgBlack = Color(0xFF000000)
private val ViewerAccentPurple = Color(0xFFD4B8FF)
private val ViewerAccentDeep = Color(0xFFAF52DE)
private val ViewerSurfaceDark = Color(0xCC21142B)
private val ViewerSurfaceBorder = Color(0x4DD4B8FF)

@Composable
fun FullscreenImageViewer(
    request: ImageViewerRequest,
    okHttpClient: OkHttpClient,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onFullscreenSystemBarStateChange: (active: Boolean, barsHidden: Boolean) -> Unit = { _, _ -> },
    aiEnabled: Boolean = true,
    onAiAnalyzeSingleImage: ((media: PostMediaItem, sourcePost: PostEntity?, showToast: (String) -> Unit) -> Unit)? = null,
) {
    val images = remember(request.images) {
        request.images.filter { it.type != MediaType.VIDEO }
    }
    if (images.isEmpty()) {
        LaunchedEffect(Unit) { onDismiss() }
        return
    }

    val safeInitial = request.initialIndex.coerceIn(0, images.lastIndex)
    val pagerState = rememberPagerState(initialPage = safeInitial, pageCount = { images.size })
    val thumbnailListState = rememberLazyListState()
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val imageLoader = remember(context) { SingletonImageLoader.get(context) }

    var chromeVisible by remember { mutableStateOf(true) }
    var isSavingSingle by remember { mutableStateOf(false) }
    var isSavingAll by remember { mutableStateOf(false) }
    var savingProgressText by remember { mutableStateOf<String?>(null) }
    var toastMessage by remember { mutableStateOf<String?>(null) }
    var toastSeq by remember { mutableIntStateOf(0) }

    val fallbackPostId = remember(request.sourcePost?.id, request.sourcePostId) {
        request.sourcePost?.id?.takeIf { it.isNotBlank() } ?: request.sourcePostId
    }

    // Live photo playback request token: set to page index to play
    var activeLivePlayPage by remember { mutableStateOf<Int?>(null) }
    var livePlayTriggerSeq by remember { mutableIntStateOf(0) }
    val cachedLiveVideos = remember { mutableStateMapOf<String, File>() }

    // Drag-to-dismiss state (downward only, never upward)
    val dragOffsetY = remember { Animatable(0f) }
    var isDraggingDown by remember { mutableStateOf(false) }
    val dismissThresholdPx = remember(density) { with(density) { 140.dp.toPx() } }
    val dragSlopPx = remember(density) { with(density) { 12.dp.toPx() } }

    // Track zoom/scroll state of the currently visible page so downward drag & live photo never conflict
    var currentPageCanDismissDown by remember { mutableStateOf(true) }
    var currentPageIsZoomed by remember { mutableStateOf(false) }

    val showToast: (String) -> Unit = remember {
        { msg ->
            toastMessage = msg
            toastSeq++
        }
    }

    LaunchedEffect(toastSeq) {
        if (toastMessage != null) {
            delay(2_200L)
            toastMessage = null
        }
    }

    // Stop live photo playback immediately when swiping away, zooming in, or dragging down to dismiss
    LaunchedEffect(pagerState.currentPage, currentPageIsZoomed, isDraggingDown) {
        if (activeLivePlayPage != null &&
            (activeLivePlayPage != pagerState.currentPage || currentPageIsZoomed || isDraggingDown)
        ) {
            activeLivePlayPage = null
        }
    }

    // Auto-play the settled live photo once after 120ms (never pre-plays offscreen pages)
    LaunchedEffect(pagerState.settledPage, images) {
        val settled = pagerState.settledPage
        val media = images.getOrNull(settled) ?: return@LaunchedEffect
        if (media.type == MediaType.LIVE_PHOTO &&
            media.livePhotoVideoUrl.isNotBlank() &&
            !currentPageIsZoomed &&
            !isDraggingDown
        ) {
            delay(120L)
            if (pagerState.settledPage == settled && !currentPageIsZoomed && !isDraggingDown) {
                activeLivePlayPage = settled
                livePlayTriggerSeq++
            }
        }
    }

    // Auto-scroll thumbnail strip to keep current item centered
    val screenWidthDp = LocalConfiguration.current.screenWidthDp.dp
    LaunchedEffect(pagerState.currentPage, images.size) {
        if (images.size > 1) {
            val thumbItemWidthPx = with(density) { (44.dp + 8.dp).toPx() }
            val centerOffsetPx = (with(density) { screenWidthDp.toPx() } - thumbItemWidthPx) / 2f
            thumbnailListState.animateScrollToItem(
                index = pagerState.currentPage,
                scrollOffset = -centerOffsetPx.toInt().coerceAtLeast(0),
            )
        }
    }

    var isClosing by remember { mutableStateOf(false) }

    // Single authoritative system bar synchronization delegated to MainActivity (zero multi-writer races)
    DisposableEffect(Unit) {
        onFullscreenSystemBarStateChange(true, !chromeVisible)
        onDispose {
            onFullscreenSystemBarStateChange(false, false)
        }
    }

    LaunchedEffect(chromeVisible, isClosing) {
        if (!isClosing) {
            onFullscreenSystemBarStateChange(true, !chromeVisible)
        }
    }

    val dismissImmediately: () -> Unit = {
        if (!isClosing) {
            isClosing = true
            activeLivePlayPage = null
            // Restore system bars & theme icon contrast synchronously BEFORE removing fullscreen
            onFullscreenSystemBarStateChange(false, false)
            onDismiss()
        }
    }

    // System edge swipe / back button closes viewer crisply with zero ghosting
    BackHandler(enabled = true) {
        dismissImmediately()
    }

    val currentOffsetY = dragOffsetY.value.coerceAtLeast(0f)
    val bgAlpha = (1f - (currentOffsetY / (dismissThresholdPx * 4.2f))).coerceIn(0.22f, 1f)
    val contentScale = (1f - (currentOffsetY / (dismissThresholdPx * 8.5f))).coerceIn(0.72f, 1f)
    val chromeAlphaByDrag = (1f - (currentOffsetY / (dismissThresholdPx * 1.4f))).coerceIn(0f, 1f)

    val latestCanDismiss by rememberUpdatedState(currentPageCanDismissDown)
    val latestDismissAnimated by rememberUpdatedState(dismissImmediately)

    val currentMedia = images[pagerState.currentPage]
    val hasLivePhoto = currentMedia.type == MediaType.LIVE_PHOTO &&
        currentMedia.livePhotoVideoUrl.isNotBlank()
    val isLivePlayingHere = activeLivePlayPage == pagerState.currentPage

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ViewerBgBlack.copy(alpha = bgAlpha))
            .pointerInput(dismissThresholdPx, dragSlopPx) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var draggingVertical = false
                    var totalDy = 0f
                    var totalDx = 0f
                    val velocityTracker = VelocityTracker()
                    velocityTracker.addPosition(down.uptimeMillis, down.position)

                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.changes.size > 1) {
                            // Multi-touch pinch zoom: abort dismiss drag immediately with minimum settle floor
                            if (draggingVertical) {
                                draggingVertical = false
                                isDraggingDown = false
                                val fraction = (dragOffsetY.value / dismissThresholdPx).coerceIn(0f, 1f)
                                val settleMs = OjoMotion.gestureSettleDurationMs(fraction, 0f)
                                    .coerceAtLeast(OjoMotion.GestureSettleMinMs)
                                scope.launch {
                                    dragOffsetY.animateTo(
                                        0f,
                                        tween(durationMillis = settleMs, easing = OjoMotion.EnterEasing),
                                    )
                                }
                            }
                            break
                        }

                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            if (draggingVertical) {
                                isDraggingDown = false
                                val velocityY = velocityTracker.calculateVelocity().y
                                if (dragOffsetY.value >= dismissThresholdPx) {
                                    latestDismissAnimated()
                                } else {
                                    val fraction = (dragOffsetY.value / dismissThresholdPx).coerceIn(0f, 1f)
                                    val settleMs = OjoMotion.gestureSettleDurationMs(fraction, velocityY)
                                        .coerceAtLeast(OjoMotion.GestureSettleMinMs)
                                    scope.launch {
                                        dragOffsetY.animateTo(
                                            0f,
                                            tween(durationMillis = settleMs, easing = OjoMotion.EnterEasing),
                                        )
                                    }
                                }
                            }
                            break
                        }

                        if (!latestCanDismiss && !draggingVertical) {
                            continue
                        }

                        val delta = change.positionChange()
                        velocityTracker.addPosition(change.uptimeMillis, change.position)
                        totalDx += delta.x
                        totalDy += delta.y

                        if (!draggingVertical) {
                            // Only begin dismiss drag on clear downward swipe (never upward!)
                            if (totalDy > dragSlopPx && totalDy > abs(totalDx) * 1.35f) {
                                draggingVertical = true
                                isDraggingDown = true
                            } else if (totalDy < -dragSlopPx || abs(totalDx) > dragSlopPx * 1.4f) {
                                // Upward swipe or horizontal pager swipe -> do not intercept
                                break
                            }
                        }

                        if (draggingVertical) {
                            change.consume()
                            val nextY = (dragOffsetY.value + delta.y).coerceAtLeast(0f)
                            scope.launch { dragOffsetY.snapTo(nextY) }
                        }
                    }
                }
            },
    ) {
        // HorizontalPager for silky multi-image browsing
        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            userScrollEnabled = !isDraggingDown,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationY = currentOffsetY
                    scaleX = contentScale
                    scaleY = contentScale
                },
        ) { pageIndex ->
            val media = images[pageIndex]
            val isCurrentPage = pagerState.currentPage == pageIndex
            val playLiveNow = activeLivePlayPage == pageIndex

            ViewerImagePage(
                media = media,
                imageLoader = imageLoader,
                okHttpClient = okHttpClient,
                fallbackPostId = fallbackPostId,
                cachedLiveVideoFile = cachedLiveVideos[media.livePhotoVideoUrl.trim()],
                onLiveVideoCached = { file ->
                    val key = media.livePhotoVideoUrl.trim()
                    if (key.isNotBlank()) {
                        cachedLiveVideos[key] = file
                    }
                },
                isCurrentPage = isCurrentPage,
                isLivePlaying = playLiveNow,
                livePlayTriggerSeq = if (playLiveNow) livePlayTriggerSeq else 0,
                onCanDismissDownChange = { canDismiss ->
                    if (isCurrentPage) {
                        currentPageCanDismissDown = canDismiss
                    }
                },
                onZoomedChange = { zoomed ->
                    if (isCurrentPage) {
                        currentPageIsZoomed = zoomed
                    }
                },
                onSingleTap = { chromeVisible = !chromeVisible },
                onLongPress = {
                    if (media.type == MediaType.LIVE_PHOTO && media.livePhotoVideoUrl.isNotBlank()) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        activeLivePlayPage = pageIndex
                        livePlayTriggerSeq++
                    }
                },
                onLivePlaybackEnded = {
                    if (activeLivePlayPage == pageIndex) {
                        activeLivePlayPage = null
                    }
                },
            )
        }

        // Bottom control area: LIVE badge, mini thumbnail strip (multi-image), Download All pill & single download button
        androidx.compose.animation.AnimatedVisibility(
            visible = chromeVisible,
            enter = fadeIn(OjoMotion.microEnterFadeSpec()),
            exit = fadeOut(OjoMotion.microExitFadeSpec()),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .graphicsLayer { alpha = chromeAlphaByDrag }
                .zIndex(4f),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.42f),
                                Color.Black.copy(alpha = 0.72f),
                            ),
                        ),
                    )
                    .navigationBarsPadding()
                    .padding(bottom = 14.dp),
            ) {
                // Row above thumbnails: LIVE badge on bottom-left, single download on bottom-right (in single-image mode aligned cleanly)
                if (hasLivePhoto) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.Start,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LivePhotoBadge(
                            isPlaying = isLivePlayingHere,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                if (isLivePlayingHere) {
                                    activeLivePlayPage = null
                                } else {
                                    activeLivePlayPage = pagerState.currentPage
                                    livePlayTriggerSeq++
                                }
                            },
                        )
                    }
                }

                if (images.size > 1) {
                    // Multi-image mode: mini rounded thumbnail strip replacing dots
                    LazyRow(
                        state = thumbnailListState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp, bottom = 10.dp),
                        contentPadding = PaddingValues(horizontal = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        itemsIndexed(
                            items = images,
                            key = { idx, item -> "thumb_${idx}_${item.bmiddleUrl}_${item.largeUrl}" },
                        ) { idx, item ->
                            val selected = idx == pagerState.currentPage
                            val thumbScale by animateFloatAsState(
                                targetValue = if (selected) 1.08f else 0.94f,
                                animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMedium),
                                label = "thumbScale",
                            )
                            val thumbUrl = remember(item) {
                                item.resolvedFeedUrl()
                                    .ifBlank { nonVideoImageUrl(item.thumbnailUrl) }
                                    .ifBlank { nonVideoImageUrl(item.largeUrl) }
                            }

                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .graphicsLayer {
                                        scaleX = thumbScale
                                        scaleY = thumbScale
                                    }
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(0xFF1E1726))
                                    .then(
                                        if (selected) {
                                            Modifier.border(
                                                width = 2.dp,
                                                color = ViewerAccentPurple,
                                                shape = RoundedCornerShape(8.dp),
                                            )
                                        } else {
                                            Modifier.border(
                                                width = 0.75.dp,
                                                color = Color.White.copy(alpha = 0.22f),
                                                shape = RoundedCornerShape(8.dp),
                                            )
                                        },
                                    )
                                    .clickable {
                                        scope.launch { pagerState.animateScrollToPage(idx) }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (thumbUrl.isNotBlank()) {
                                    AsyncImage(
                                        model = remember(thumbUrl, context) {
                                            ImageRequest.Builder(context)
                                                .data(thumbUrl)
                                                .allowRgb565(false)
                                                .build()
                                        },
                                        imageLoader = imageLoader,
                                        contentDescription = "第 ${idx + 1} 张",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .graphicsLayer {
                                                alpha = if (selected) 1f else 0.62f
                                            },
                                    )
                                }
                                if (item.type == MediaType.LIVE_PHOTO) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(3.dp)
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(ViewerAccentPurple),
                                    )
                                }
                            }
                        }
                    }

                    // Bottom row in multi-image mode: [AI]  [下载全部]  [下载当前]
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp),
                    ) {
                        if (aiEnabled && onAiAnalyzeSingleImage != null) {
                            ViewerAiIconButton(
                                onClick = {
                                    onAiAnalyzeSingleImage(
                                        images[pagerState.currentPage],
                                        request.sourcePost,
                                        { msg -> showToast(msg) },
                                    )
                                },
                                modifier = Modifier.align(Alignment.CenterStart),
                            )
                        }

                        Surface(
                            shape = RoundedCornerShape(22.dp),
                            color = ViewerSurfaceDark,
                            border = BorderStroke(0.75.dp, ViewerSurfaceBorder),
                            modifier = Modifier
                                .align(Alignment.Center)
                                .clip(RoundedCornerShape(22.dp))
                                .clickable(enabled = !isSavingAll && !isSavingSingle) {
                                    isSavingAll = true
                                    savingProgressText = "正在保存 1/${images.size}…"
                                    scope.launch {
                                        val result = OjoMediaSaveManager.saveAllMediaSequentially(
                                            context = context,
                                            items = images,
                                            okHttpClient = okHttpClient,
                                            onProgress = { cur, total ->
                                                savingProgressText = "正在保存 $cur/$total…"
                                            },
                                            cachedLiveVideoFiles = cachedLiveVideos.toMap(),
                                            fallbackPostId = fallbackPostId,
                                        )
                                        isSavingAll = false
                                        savingProgressText = null
                                        showToast(result.toSummaryMessage())
                                    }
                                },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (isSavingAll) {
                                    CircularProgressIndicator(
                                        strokeWidth = 1.8.dp,
                                        color = ViewerAccentPurple,
                                        modifier = Modifier.size(14.dp),
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Outlined.Download,
                                        contentDescription = "下载全部",
                                        tint = Color.White,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                                Text(
                                    text = if (isSavingAll) {
                                        savingProgressText ?: "保存中…"
                                    } else {
                                        "下载全部 (${pagerState.currentPage + 1}/${images.size})"
                                    },
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }

                        SingleDownloadIconButton(
                            isSaving = isSavingSingle,
                            enabled = !isSavingSingle && !isSavingAll,
                            onClick = {
                                val target = images[pagerState.currentPage]
                                isSavingSingle = true
                                scope.launch {
                                    if (target.type == MediaType.LIVE_PHOTO && target.livePhotoVideoUrl.isNotBlank()) {
                                        showToast("正在封装实况动态照片…")
                                    }
                                    when (
                                        val result = OjoMediaSaveManager.saveMedia(
                                            context = context,
                                            item = target,
                                            okHttpClient = okHttpClient,
                                            cachedLiveVideoFile = cachedLiveVideos[target.livePhotoVideoUrl.trim()],
                                            fallbackPostId = fallbackPostId,
                                        )
                                    ) {
                                        is MediaSaveResult.Success -> {
                                            showToast(
                                                result.notice ?: if (result.savedAsMotionPhoto) {
                                                    "已保存实况动态照片至 Download/OJO/Images"
                                                } else {
                                                    "已保存原图至 Download/OJO/Images"
                                                },
                                            )
                                        }
                                        is MediaSaveResult.Failure -> showToast(result.reason)
                                    }
                                    isSavingSingle = false
                                }
                            },
                            modifier = Modifier.align(Alignment.CenterEnd),
                        )
                    }
                } else {
                    // Single-image mode: minimal AI button (left) + single download button (right)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 4.dp),
                    ) {
                        if (aiEnabled && onAiAnalyzeSingleImage != null) {
                            ViewerAiIconButton(
                                onClick = {
                                    onAiAnalyzeSingleImage(
                                        images.first(),
                                        request.sourcePost,
                                        { msg -> showToast(msg) },
                                    )
                                },
                                modifier = Modifier.align(Alignment.CenterStart),
                            )
                        }

                        SingleDownloadIconButton(
                            isSaving = isSavingSingle,
                            enabled = !isSavingSingle,
                            onClick = {
                                val target = images.first()
                                isSavingSingle = true
                                scope.launch {
                                    if (target.type == MediaType.LIVE_PHOTO && target.livePhotoVideoUrl.isNotBlank()) {
                                        showToast("正在封装实况动态照片…")
                                    }
                                    when (
                                        val result = OjoMediaSaveManager.saveMedia(
                                            context = context,
                                            item = target,
                                            okHttpClient = okHttpClient,
                                            cachedLiveVideoFile = cachedLiveVideos[target.livePhotoVideoUrl.trim()],
                                            fallbackPostId = fallbackPostId,
                                        )
                                    ) {
                                        is MediaSaveResult.Success -> {
                                            showToast(
                                                result.notice ?: if (result.savedAsMotionPhoto) {
                                                    "已保存实况动态照片至 Download/OJO/Images"
                                                } else {
                                                    "已保存原图至 Download/OJO/Images"
                                                },
                                            )
                                        }
                                        is MediaSaveResult.Failure -> showToast(result.reason)
                                    }
                                    isSavingSingle = false
                                }
                            },
                            modifier = Modifier.align(Alignment.CenterEnd),
                        )
                    }
                }
            }
        }

        // Top-most floating feedback capsule (never occluded by viewer or system chrome)
        val activeToast = toastMessage
        androidx.compose.animation.AnimatedVisibility(
            visible = activeToast != null,
            enter = fadeIn(OjoMotion.microEnterFadeSpec()),
            exit = fadeOut(OjoMotion.microExitFadeSpec()),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .stableStatusBarsPadding()
                .padding(top = 20.dp, start = 24.dp, end = 24.dp)
                .zIndex(10f),
        ) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = ViewerSurfaceDark,
                border = BorderStroke(0.75.dp, ViewerSurfaceBorder),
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
    }
}

@Composable
private fun ViewerImagePage(
    media: PostMediaItem,
    imageLoader: coil3.ImageLoader,
    okHttpClient: OkHttpClient,
    fallbackPostId: String,
    cachedLiveVideoFile: File?,
    onLiveVideoCached: (File) -> Unit,
    isCurrentPage: Boolean,
    isLivePlaying: Boolean,
    livePlayTriggerSeq: Int,
    onCanDismissDownChange: (Boolean) -> Unit,
    onZoomedChange: (Boolean) -> Unit,
    onSingleTap: () -> Unit,
    onLongPress: () -> Unit,
    onLivePlaybackEnded: () -> Unit,
) {
    val context = LocalContext.current
    val isUltraLong = media.isUltraLongImage

    val largeCandidates = remember(media) {
        buildList {
            fun addUnique(url: String) {
                val safe = nonVideoImageUrl(url)
                if (safe.isNotBlank() && safe !in this) add(safe)
            }
            val base = nonVideoImageUrl(media.largeUrl)
                .ifBlank { nonVideoImageUrl(media.bmiddleUrl) }
                .ifBlank { nonVideoImageUrl(media.fallbackBmiddleUrl) }
                .ifBlank { nonVideoImageUrl(media.thumbnailUrl) }
            addUnique(media.largeUrl)
            addUnique(upgradeSinaImageToLarge(base))
            addUnique(upgradeSinaImageToMw1024(base))
            addUnique(media.bmiddleUrl)
            addUnique(media.fallbackBmiddleUrl)
            addUnique(media.thumbnailUrl)
        }
    }
    val placeholderUrl = remember(media) {
        media.resolvedFeedUrl().ifBlank { nonVideoImageUrl(media.thumbnailUrl) }
    }

    var attemptIndex by remember(largeCandidates) { mutableIntStateOf(0) }
    val activeUrl = largeCandidates.getOrNull(attemptIndex).orEmpty()

    val zoomableState = rememberZoomableState(
        zoomSpec = ZoomSpec(maxZoomFactor = 5f),
    )
    val imageState = rememberZoomableImageState(zoomableState)

    // Report whether downward drag may dismiss (never when zoomed or ultra-long image scrolled down)
    val zoomFraction = zoomableState.zoomFraction ?: 0f
    val isZoomed = zoomFraction > 0.02f
    val transform = zoomableState.contentTransformation
    val canDismissDown = if (isUltraLong) {
        !isZoomed && (!transform.isSpecified || transform.offset.y >= -4f)
    } else {
        !isZoomed
    }
    LaunchedEffect(isCurrentPage, canDismissDown) {
        if (isCurrentPage) {
            onCanDismissDownChange(canDismissDown)
        }
    }
    LaunchedEffect(isCurrentPage, isZoomed) {
        if (isCurrentPage) {
            onZoomedChange(isZoomed)
        }
    }

    // Pre-download & validate (ftyp) Live Photo video for the active page so playback & saving reuse it
    LaunchedEffect(isCurrentPage, media.type, media.livePhotoVideoUrl) {
        val liveUrl = media.livePhotoVideoUrl.trim()
        if (isCurrentPage &&
            media.type == MediaType.LIVE_PHOTO &&
            liveUrl.isNotBlank() &&
            (cachedLiveVideoFile == null || !cachedLiveVideoFile.isFile)
        ) {
            val resolved = OjoMediaSaveManager.resolveOrDownloadLiveVideo(
                context = context,
                liveVideoUrl = liveUrl,
                okHttpClient = okHttpClient,
                cachedVideoFile = cachedLiveVideoFile,
                item = media,
                fallbackPostId = fallbackPostId.ifBlank { media.sourcePostId },
            )
            if (resolved != null) {
                onLiveVideoCached(resolved)
            }
        }
    }

    val imageRequest = remember(activeUrl, context, isUltraLong) {
        ImageRequest.Builder(context)
            .data(activeUrl)
            .allowRgb565(false)
            .listener(
                onError = { _, _ ->
                    if (attemptIndex + 1 < largeCandidates.size) {
                        attemptIndex++
                    }
                },
            )
            .build()
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        // Cached mw1024 placeholder for instant 0ms open while full original loads
        if (!imageState.isImageDisplayed && placeholderUrl.isNotBlank()) {
            AsyncImage(
                model = remember(placeholderUrl, context) {
                    ImageRequest.Builder(context)
                        .data(placeholderUrl)
                        .allowRgb565(false)
                        .build()
                },
                imageLoader = imageLoader,
                contentDescription = null,
                contentScale = if (isUltraLong) ContentScale.FillWidth else ContentScale.Fit,
                alignment = if (isUltraLong) Alignment.TopCenter else Alignment.Center,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Main telephoto ZoomableAsyncImage with Coil 3 ImageLoader & automatic sub-sampling for ultra-long images
        if (activeUrl.isNotBlank()) {
            ZoomableAsyncImage(
                model = imageRequest,
                imageLoader = imageLoader,
                state = imageState,
                contentDescription = "全屏原图",
                contentScale = if (isUltraLong) ContentScale.FillWidth else ContentScale.Fit,
                alignment = if (isUltraLong) Alignment.TopCenter else Alignment.Center,
                onClick = { onSingleTap() },
                onLongClick = { onLongPress() },
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Lightweight tray-less 4-dango loading wave while original image is still loading
        if (!imageState.isImageDisplayed && activeUrl.isNotBlank()) {
            OjoDangoWaveLoadingIndicator(
                compact = true,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        // Inline Live Photo ExoPlayer overlay when triggered
        if (isLivePlaying && media.livePhotoVideoUrl.isNotBlank()) {
            LivePhotoVideoOverlay(
                media = media,
                videoUrl = media.livePhotoVideoUrl,
                okHttpClient = okHttpClient,
                fallbackPostId = fallbackPostId.ifBlank { media.sourcePostId },
                cachedVideoFile = cachedLiveVideoFile,
                onVideoCached = onLiveVideoCached,
                triggerSeq = livePlayTriggerSeq,
                onTap = onSingleTap,
                onPlaybackEnded = onLivePlaybackEnded,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun LivePhotoVideoOverlay(
    media: PostMediaItem,
    videoUrl: String,
    okHttpClient: OkHttpClient,
    fallbackPostId: String,
    cachedVideoFile: File?,
    onVideoCached: (File) -> Unit,
    triggerSeq: Int,
    onTap: () -> Unit,
    onPlaybackEnded: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var firstFrameRendered by remember(videoUrl, triggerSeq) { mutableStateOf(false) }
    val latestEnded by rememberUpdatedState(onPlaybackEnded)
    val latestCachedFile by rememberUpdatedState(cachedVideoFile)
    val latestOnVideoCached by rememberUpdatedState(onVideoCached)

    val player = remember(videoUrl) {
        val referer = OjoMediaSaveManager.resolveWeiboMediaReferer(videoUrl)
        val userAgent = if (referer == WeiboHttpClient.DESKTOP_ORIGIN_REFERER) {
            WeiboHttpClient.DESKTOP_USER_AGENT
        } else {
            WeiboHttpClient.MOBILE_USER_AGENT
        }
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(userAgent)
            .setDefaultRequestProperties(
                mapOf("Referer" to referer),
            )
            .setAllowCrossProtocolRedirects(true)
        val dataSourceFactory = DefaultDataSource.Factory(context, httpFactory)

        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .build()
            .apply {
                repeatMode = Player.REPEAT_MODE_OFF
                volume = 1f
            }
    }

    DisposableEffect(player, lifecycleOwner) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                firstFrameRendered = true
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    latestEnded()
                }
            }
        }
        val lifecycleObserver = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                player.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)
        player.addListener(listener)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            player.removeListener(listener)
            player.stop()
            player.release()
        }
    }

    LaunchedEffect(player, videoUrl, triggerSeq) {
        firstFrameRendered = false
        val localFile = latestCachedFile?.takeIf { it.isFile }
            ?: OjoMediaSaveManager.resolveOrDownloadLiveVideo(
                context = context,
                liveVideoUrl = videoUrl,
                okHttpClient = okHttpClient,
                item = media,
                fallbackPostId = fallbackPostId,
            )?.also { latestOnVideoCached(it) }
        val mediaItem = if (localFile != null && localFile.isFile) {
            MediaItem.fromUri(Uri.fromFile(localFile))
        } else {
            MediaItem.fromUri(OjoMediaSaveManager.normalizeLivePlayUrl(videoUrl).ifBlank { videoUrl })
        }
        player.setMediaItem(mediaItem)
        player.prepare()
        player.seekTo(0L)
        player.playWhenReady = true
    }

    val overlayAlpha by animateFloatAsState(
        targetValue = if (firstFrameRendered) 1f else 0f,
        animationSpec = tween(durationMillis = 160),
        label = "liveOverlayAlpha",
    )

    Box(
        modifier = modifier
            .graphicsLayer { alpha = overlayAlpha }
            .clickable(onClick = onTap),
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setBackgroundColor(AndroidColor.TRANSPARENT)
                    setShutterBackgroundColor(AndroidColor.TRANSPARENT)
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    this.player = player
                }
            },
            update = { pv ->
                if (pv.player !== player) {
                    pv.player = player
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun LivePhotoBadge(
    isPlaying: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (isPlaying) ViewerAccentDeep.copy(alpha = 0.85f) else ViewerSurfaceDark,
        border = BorderStroke(
            width = 0.75.dp,
            color = if (isPlaying) ViewerAccentPurple else ViewerSurfaceBorder,
        ),
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = if (isPlaying) Icons.Rounded.MotionPhotosOn else Icons.Rounded.PlayArrow,
                contentDescription = "播放实况动态照片",
                tint = Color.White,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = if (isPlaying) "LIVE 播放中" else "LIVE",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.6.sp,
                color = Color.White,
            )
        }
    }
}

@Composable
private fun ViewerAiIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = CircleShape,
        color = ViewerSurfaceDark,
        border = BorderStroke(0.75.dp, ViewerSurfaceBorder),
        modifier = modifier.size(40.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            OjoDangoAiIcon(
                onClick = onClick,
                iconSize = 20.dp,
                touchTargetSize = 40.dp,
            )
        }
    }
}

@Composable
private fun SingleDownloadIconButton(
    isSaving: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = CircleShape,
        color = ViewerSurfaceDark,
        border = BorderStroke(0.75.dp, ViewerSurfaceBorder),
        modifier = modifier
            .size(40.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (isSaving) {
                CircularProgressIndicator(
                    strokeWidth = 1.8.dp,
                    color = ViewerAccentPurple,
                    modifier = Modifier.size(16.dp),
                )
            } else {
                Icon(
                    imageVector = Icons.Outlined.Download,
                    contentDescription = "下载当前原图",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
