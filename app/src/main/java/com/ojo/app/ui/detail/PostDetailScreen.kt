package com.ojo.app.ui.detail

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.SentimentSatisfied
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowRgb565
import com.ojo.app.data.ai.AiEngineMode
import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.db.model.MediaType
import com.ojo.app.data.db.model.PostMediaItem
import com.ojo.app.data.db.model.RetweetedPostPayload
import com.ojo.app.data.detail.CommentSortMode
import com.ojo.app.data.detail.DetailTab
import com.ojo.app.data.detail.WeiboCommentItem
import com.ojo.app.data.detail.WeiboRepostItem
import com.ojo.app.data.feed.WeiboFeedParser
import com.ojo.app.data.feed.WeiboWebLinkHelper
import com.ojo.app.ui.components.FallbackMediaAsyncImage
import com.ojo.app.ui.components.InlineVideoCard
import com.ojo.app.ui.ai.DetailCommentPrefillRequest
import com.ojo.app.ui.ai.LocalAiEnabled
import com.ojo.app.ui.ai.LocalAiPostTrigger
import com.ojo.app.ui.ai.LocalAiSelectionAskTrigger
import com.ojo.app.ui.components.OjoDangoAiIcon
import com.ojo.app.ui.components.OjoDangoWaveLoadingIndicator
import com.ojo.app.ui.components.OjoDialogTokens
import com.ojo.app.ui.components.OjoSnackbarHost
import com.ojo.app.ui.components.ojoDropdownMenuBorder
import com.ojo.app.ui.components.OjoSelectionToolbarHost
import com.ojo.app.ui.components.rememberOjoSelectionController
import com.ojo.app.ui.components.OjoStatusBarScrim
import com.ojo.app.ui.components.rememberStableStatusBarHeight
import com.ojo.app.ui.components.stableStatusBarsPadding
import com.ojo.app.ui.components.OjoFavoriteStarIcon
import com.ojo.app.ui.components.OjoThumbUpIcon
import com.ojo.app.ui.components.OjoVerifiedBadge
import com.ojo.app.ui.components.FEED_GALLERY_MAX_ITEM_HEIGHT
import com.ojo.app.ui.components.GALLERY_BASE_WIDTH_FRACTION
import com.ojo.app.ui.components.PostMediaCard
import com.ojo.app.ui.components.RepostBlock
import com.ojo.app.ui.components.resolveGalleryItemHeight
import com.ojo.app.ui.components.formatCount
import com.ojo.app.ui.components.formatExactPostTime
import com.ojo.app.ui.components.formatPostMetaLine
import com.ojo.app.ui.components.LocalOnOpenWebUrl
import com.ojo.app.ui.components.LocalOnTopicClick
import com.ojo.app.ui.components.LocalWeiboEmojiScrollGuard
import com.ojo.app.ui.components.WeiboEmojiPickerPanel
import com.ojo.app.ui.components.WeiboEmojiScrollGuard
import com.ojo.app.ui.components.WeiboEmojiText
import com.ojo.app.ui.components.rememberWeiboRichText
import com.ojo.app.ui.components.rememberDisplayCornerRadius
import com.ojo.app.ui.media.LocalFullscreenVideoActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlin.math.exp
import kotlin.math.roundToInt

private val DetailJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
}

private const val DUAL_MODE_LONG_PRESS_MS = 280L

private data class DetailScrollAnchorSnapshot(
    val firstVisibleItemIndex: Int,
    val firstVisibleItemScrollOffset: Int,
    val headerOffsetPx: Float,
)

private data class WindowVerticalBounds(
    val top: Float,
    val bottom: Float,
) {
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
}

private data class TrackedComposerBounds(
    val target: InlineComposerTarget,
    val bounds: WindowVerticalBounds,
)

private data class ComposerRevealTrigger(
    val imeBottomPx: Int,
    val effectiveViewportBottomPx: Int,
    val composerHeightPx: Int,
    val contentKey: Any?,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PostDetailScreen(
    postId: String,
    viewModel: PostDetailViewModel,
    onBack: () -> Unit,
    onOpenNestedPost: (String) -> Unit,
    onOpenUserProfile: (String) -> Unit = {},
    onGenerateLongImage: ((PostEntity) -> Unit)? = null,
    onOpenImageViewer: (images: List<PostMediaItem>, initialIndex: Int) -> Unit = { _, _ -> },
    onDownloadImage: (media: PostMediaItem) -> Unit = {},
    aiEngineMode: AiEngineMode = AiEngineMode.SYSTEM_AI,
    pendingCommentPrefill: DetailCommentPrefillRequest? = null,
    onConsumeCommentPrefill: (() -> Unit)? = null,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val listState = rememberLazyListState()
    val displayCornerRadius = rememberDisplayCornerRadius()
    val selectionController = rememberOjoSelectionController()
    val aiEnabled = LocalAiEnabled.current
    val aiSelectionAskTrigger = LocalAiSelectionAskTrigger.current

    // Dismiss selection toolbar & clear selection ONLY on real user drag (never on programmatic bringIntoView / auto-scroll).
    // While an inline composer is open without an active text-selection toolbar, never steal focus from its text field.
    val hasDetailInlineComposer by rememberUpdatedState(
        uiState.inlineComposer?.target?.inFloorSheet == false,
    )
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Start) {
                if (selectionController.hasActiveToolbar || !hasDetailInlineComposer) {
                    selectionController.dismissAndClearSelection()
                } else {
                    selectionController.dismissToolbarOnly()
                }
            }
        }
    }

    // Consume AI-generated comment prefill request when this detail screen matches the target post
    LaunchedEffect(pendingCommentPrefill?.nonce, postId) {
        val req = pendingCommentPrefill ?: return@LaunchedEffect
        if (req.postId == postId) {
            viewModel.openPostCommentComposerWithText(req.text)
            onConsumeCommentPrefill?.invoke()
            runCatching { listState.animateScrollToItem(1) }
        }
    }

    // Unified collapsible top header state (matches OjoHomeScreen rigid push & status bar scrim)
    var headerHeightPx by remember { mutableFloatStateOf(0f) }
    var headerOffsetPx by remember { mutableFloatStateOf(0f) }
    val backgroundColor = MaterialTheme.colorScheme.background
    val barSurfaceColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)
    val statusBarTopDp = rememberStableStatusBarHeight()
    val headerHeightDp = with(density) { headerHeightPx.toDp() }
    val listTopPadding = if (headerHeightPx > 0f) headerHeightDp else statusBarTopDp + 56.dp

    // Protect detail list scroll anchor across fullscreen video / landscape orientation transitions
    val isFullscreenVideoActive = LocalFullscreenVideoActive.current
    val currentOrientation = LocalConfiguration.current.orientation
    var savedAnchorBeforeFullscreen by remember(postId) {
        mutableStateOf<DetailScrollAnchorSnapshot?>(null)
    }
    var lastPortraitAnchor by remember(postId) {
        mutableStateOf(DetailScrollAnchorSnapshot(0, 0, 0f))
    }
    var wasFullscreenVideoActive by remember(postId) { mutableStateOf(false) }
    var wasLandscapeOrientation by remember(postId) { mutableStateOf(false) }
    var userDraggedAfterRestore by remember(postId) { mutableStateOf(false) }

    LaunchedEffect(listState, isFullscreenVideoActive, currentOrientation) {
        if (!isFullscreenVideoActive &&
            currentOrientation != Configuration.ORIENTATION_LANDSCAPE &&
            savedAnchorBeforeFullscreen == null
        ) {
            snapshotFlow {
                DetailScrollAnchorSnapshot(
                    firstVisibleItemIndex = listState.firstVisibleItemIndex,
                    firstVisibleItemScrollOffset = listState.firstVisibleItemScrollOffset,
                    headerOffsetPx = headerOffsetPx,
                )
            }.collect { snapshot ->
                lastPortraitAnchor = snapshot
            }
        }
    }

    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Start) {
                userDraggedAfterRestore = true
                savedAnchorBeforeFullscreen = null
            }
        }
    }

    LaunchedEffect(isFullscreenVideoActive, currentOrientation) {
        val enteringFullscreen = isFullscreenVideoActive && !wasFullscreenVideoActive
        val exitingFullscreen = !isFullscreenVideoActive && wasFullscreenVideoActive
        val enteringLandscape = currentOrientation == Configuration.ORIENTATION_LANDSCAPE && !wasLandscapeOrientation
        val exitingLandscape = currentOrientation != Configuration.ORIENTATION_LANDSCAPE && wasLandscapeOrientation

        if (enteringFullscreen || (enteringLandscape && !isFullscreenVideoActive)) {
            if (savedAnchorBeforeFullscreen == null) {
                savedAnchorBeforeFullscreen = if (currentOrientation != Configuration.ORIENTATION_LANDSCAPE) {
                    DetailScrollAnchorSnapshot(
                        firstVisibleItemIndex = listState.firstVisibleItemIndex,
                        firstVisibleItemScrollOffset = listState.firstVisibleItemScrollOffset,
                        headerOffsetPx = headerOffsetPx,
                    )
                } else {
                    lastPortraitAnchor
                }
            }
            userDraggedAfterRestore = false
        }

        wasFullscreenVideoActive = isFullscreenVideoActive
        wasLandscapeOrientation = currentOrientation == Configuration.ORIENTATION_LANDSCAPE

        val pendingAnchor = savedAnchorBeforeFullscreen
        if (!isFullscreenVideoActive &&
            currentOrientation != Configuration.ORIENTATION_LANDSCAPE &&
            pendingAnchor != null &&
            (exitingFullscreen || exitingLandscape || !userDraggedAfterRestore)
        ) {
            repeat(2) { withFrameNanos { } }
            if (!userDraggedAfterRestore && !isFullscreenVideoActive) {
                val totalItems = listState.layoutInfo.totalItemsCount
                if (totalItems > 0) {
                    val safeIndex = pendingAnchor.firstVisibleItemIndex.coerceIn(0, totalItems - 1)
                    val safeOffset = pendingAnchor.firstVisibleItemScrollOffset.coerceAtLeast(0)
                    if (listState.firstVisibleItemIndex != safeIndex ||
                        listState.firstVisibleItemScrollOffset != safeOffset
                    ) {
                        listState.scrollToItem(safeIndex, safeOffset)
                    }
                }
                headerOffsetPx = if (headerHeightPx > 0f) {
                    pendingAnchor.headerOffsetPx.coerceIn(-headerHeightPx, 0f)
                } else {
                    pendingAnchor.headerOffsetPx.coerceAtMost(0f)
                }
            }
            savedAnchorBeforeFullscreen = null
        }
    }

    val emojiScrollGuard = remember { WeiboEmojiScrollGuard() }
    val detailHeaderScrollConnection = remember(emojiScrollGuard) {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (emojiScrollGuard.isEmojiPanelScrolling) {
                    return Offset.Zero
                }
                val dy = consumed.y
                if (dy != 0f && headerHeightPx > 0f) {
                    headerOffsetPx = (headerOffsetPx + dy).coerceIn(-headerHeightPx, 0f)
                }
                return Offset.Zero
            }
        }
    }

    // Ensure leaving detail screen clears active selection & inline composer (saving edited draft in memory only)
    DisposableEffect(postId) {
        onDispose {
            selectionController.dismissAndClearSelection()
            keyboardController?.hide()
            viewModel.dismissInlineComposer(saveDraft = true)
        }
    }

    // System back closes inline composer & soft keyboard first before navigating back
    BackHandler(enabled = uiState.inlineComposer != null) {
        keyboardController?.hide()
        viewModel.dismissInlineComposer(saveDraft = true)
    }

    var shortHintDismissJob by remember { mutableStateOf<Job?>(null) }

    fun showMessage(msg: String) {
        shortHintDismissJob?.cancel()
        shortHintDismissJob = null
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg)
        }
    }

    fun showShortHint(msg: String) {
        shortHintDismissJob?.cancel()
        shortHintDismissJob = scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            val showJob = launch {
                snackbarHostState.showSnackbar(
                    message = msg,
                    duration = SnackbarDuration.Indefinite,
                )
            }
            delay(1_500L)
            snackbarHostState.currentSnackbarData?.dismiss()
            showJob.cancel()
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.toastEvents.collect { message ->
            showMessage(message)
        }
    }

    // Pull-to-refresh state machine clipped directly beneath TopAppBar
    val maxPullOffsetPx = remember(density) { with(density) { 96.dp.toPx() } }
    val triggerThresholdPx = remember(density) { with(density) { 64.dp.toPx() } }
    val indicatorHiddenOffsetPx = remember(density) { with(density) { -60.dp.toPx() } }
    var rawPullAccumulatorPx by remember { mutableFloatStateOf(0f) }
    var thresholdHapticFired by remember { mutableStateOf(false) }
    val pullOffsetAnimatable = remember { Animatable(0f) }
    val indicatorSlideAnimatable = remember { Animatable(indicatorHiddenOffsetPx) }
    var wasRefreshing by remember { mutableStateOf(false) }

    LaunchedEffect(uiState.isRefreshing) {
        if (uiState.isRefreshing) {
            wasRefreshing = true
            indicatorSlideAnimatable.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
            )
        } else if (wasRefreshing) {
            wasRefreshing = false
            indicatorSlideAnimatable.animateTo(
                targetValue = indicatorHiddenOffsetPx,
                animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
            )
        }
    }

    val pullNestedScrollConnection = remember(
        listState,
        maxPullOffsetPx,
        triggerThresholdPx,
        indicatorHiddenOffsetPx,
    ) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (emojiScrollGuard.isEmojiPanelScrolling) {
                    return Offset.Zero
                }
                if (source == NestedScrollSource.UserInput && available.y < 0f && pullOffsetAnimatable.value > 0f) {
                    val newPull = (rawPullAccumulatorPx + available.y).coerceAtLeast(0f)
                    val consumedY = if (newPull == 0f) -pullOffsetAnimatable.value else available.y
                    rawPullAccumulatorPx = newPull
                    val damped = maxPullOffsetPx * (1f - exp((-newPull / (maxPullOffsetPx * 1.4f)).toDouble()).toFloat())
                    scope.launch {
                        pullOffsetAnimatable.snapTo(damped)
                        if (!uiState.isRefreshing) {
                            val progress = (damped / triggerThresholdPx).coerceIn(0f, 1f)
                            indicatorSlideAnimatable.snapTo(indicatorHiddenOffsetPx * (1f - progress))
                        }
                    }
                    return Offset(0f, consumedY)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (emojiScrollGuard.isEmojiPanelScrolling) {
                    return Offset.Zero
                }
                val atListTop = listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
                val topBarExpanded = headerOffsetPx >= -1f
                if (
                    source == NestedScrollSource.UserInput &&
                    available.y > 0f &&
                    atListTop &&
                    topBarExpanded &&
                    !uiState.isRefreshing
                ) {
                    rawPullAccumulatorPx += available.y
                    val damped = maxPullOffsetPx *
                        (1f - exp((-rawPullAccumulatorPx / (maxPullOffsetPx * 1.4f)).toDouble()).toFloat())
                    if (damped >= triggerThresholdPx && !thresholdHapticFired) {
                        thresholdHapticFired = true
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    } else if (damped < triggerThresholdPx) {
                        thresholdHapticFired = false
                    }
                    val progress = (damped / triggerThresholdPx).coerceIn(0f, 1f)
                    scope.launch {
                        pullOffsetAnimatable.snapTo(damped)
                        indicatorSlideAnimatable.snapTo(indicatorHiddenOffsetPx * (1f - progress))
                    }
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (pullOffsetAnimatable.value > 0f) {
                    val shouldTrigger = pullOffsetAnimatable.value >= triggerThresholdPx && !uiState.isRefreshing
                    rawPullAccumulatorPx = 0f
                    thresholdHapticFired = false
                    if (shouldTrigger) {
                        viewModel.refreshDetailPage()
                        pullOffsetAnimatable.animateTo(
                            targetValue = 0f,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMediumLow,
                            ),
                        )
                    } else {
                        scope.launch {
                            indicatorSlideAnimatable.animateTo(
                                targetValue = indicatorHiddenOffsetPx,
                                animationSpec = tween(durationMillis = 160),
                            )
                        }
                        pullOffsetAnimatable.animateTo(
                            targetValue = 0f,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMediumLow,
                            ),
                        )
                    }
                    return available
                }
                return Velocity.Zero
            }
        }
    }

    val activeCommentBucket = uiState.activeCommentBucket
    val repostsBucket = uiState.repostsBucket

    // Auto-load next page only after page 1 has actually rendered in LazyColumn (prevents premature 2nd buildComments)
    val shouldLoadMore by remember(uiState.activeTab, activeCommentBucket, repostsBucket) {
        derivedStateOf {
            val (readyForMore, activeItemCount) = when (uiState.activeTab) {
                DetailTab.COMMENTS -> (
                    activeCommentBucket.hasLoadedOnce &&
                        !activeCommentBucket.isLoading &&
                        !activeCommentBucket.isLoadingMore &&
                        activeCommentBucket.hasMore &&
                        activeCommentBucket.items.isNotEmpty()
                    ) to activeCommentBucket.items.size

                DetailTab.REPOSTS -> (
                    repostsBucket.hasLoadedOnce &&
                        !repostsBucket.isLoading &&
                        !repostsBucket.isLoadingMore &&
                        repostsBucket.hasMore &&
                        repostsBucket.items.isNotEmpty()
                    ) to repostsBucket.items.size
            }
            if (!readyForMore) return@derivedStateOf false
            val layoutInfo = listState.layoutInfo
            val total = layoutInfo.totalItemsCount
            // Require LazyColumn to have laid out body + action bar + loaded items before checking bottom proximity
            if (total < activeItemCount + 2) return@derivedStateOf false
            val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            lastVisible >= total - 3
        }
    }
    LaunchedEffect(shouldLoadMore, uiState.activeTab, uiState.commentSortMode, isFullscreenVideoActive) {
        if (shouldLoadMore && !isFullscreenVideoActive) {
            viewModel.loadMoreActiveTab()
        }
    }

    val containerModifier = Modifier

    // Keep viewport anchored at the 5-button action row (index 1) when switching tab/sort below body
    val switchTabPreservingAnchor: (DetailTab) -> Unit = { tab ->
        if (uiState.activeTab != tab) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            val pastBody = listState.firstVisibleItemIndex >= 2
            viewModel.selectTab(tab)
            if (pastBody) {
                scope.launch { listState.scrollToItem(1) }
            }
        }
    }
    val switchSortPreservingAnchor: (CommentSortMode) -> Unit = { mode ->
        if (uiState.commentSortMode != mode) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            val pastBody = listState.firstVisibleItemIndex >= 2
            viewModel.selectCommentSortMode(mode)
            if (pastBody) {
                scope.launch { listState.scrollToItem(1) }
            }
        }
    }

    CompositionLocalProvider(LocalWeiboEmojiScrollGuard provides emojiScrollGuard) {
    Scaffold(
        modifier = containerModifier
            .fillMaxSize()
            .background(backgroundColor)
            .nestedScroll(detailHeaderScrollConnection)
            .nestedScroll(pullNestedScrollConnection),
        containerColor = backgroundColor,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = {
            OjoSnackbarHost(hostState = snackbarHostState)
        },
    ) { innerPadding ->
        val post = uiState.post
        OjoSelectionToolbarHost(
            controller = selectionController,
            pageScope = scope,
            aiEnabled = aiEnabled,
            aiEngineMode = aiEngineMode,
            onAskAi = { selectedText ->
                aiSelectionAskTrigger?.invoke(selectedText, uiState.post)
            },
            onCopiedHint = { showMessage("已复制选中文字") },
        ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(backgroundColor),
        ) {
            when {
                uiState.isLoadingPost && post == null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .navigationBarsPadding(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            OjoDangoWaveLoadingIndicator()
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "正在加载微博正文…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                post == null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .navigationBarsPadding()
                            .padding(horizontal = 24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = uiState.postError ?: "未能加载微博内容",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Button(onClick = { viewModel.loadInitial() }) {
                                Text("重新加载")
                            }
                        }
                    }
                }

                else -> {
                    val activeComposer = uiState.inlineComposer
                    val activeDetailComposer = activeComposer?.takeIf { !it.target.inFloorSheet }
                    val latestActiveDetailTarget by rememberUpdatedState(activeDetailComposer?.target)
                    val postComposerExpanded = activeDetailComposer != null &&
                        (activeDetailComposer.target is InlineComposerTarget.PostComment ||
                            activeDetailComposer.target is InlineComposerTarget.PostRepost)

                    var detailListBounds by remember { mutableStateOf<WindowVerticalBounds?>(null) }
                    var detailTrackedBounds by remember { mutableStateOf<TrackedComposerBounds?>(null) }

                    val detailImeNavBottomPx = WindowInsets.ime
                        .union(WindowInsets.navigationBars)
                        .getBottom(density)
                    val detailBottomInsetDp = with(density) { detailImeNavBottomPx.toDp() }
                    val fallbackHeaderHeightPx = with(density) { (statusBarTopDp + 56.dp).toPx() }
                    val statusBarTopPx = with(density) { statusBarTopDp.toPx() }

                    InlineComposerAutoRevealEffect(
                        listState = listState,
                        activeTargetKey = activeDetailComposer?.target,
                        contentChangeKey = activeDetailComposer?.let {
                            Triple(it.text.length, it.showEmojiPanel, it.selectedImageUri)
                        },
                        listBoundsProvider = { detailListBounds },
                        composerBoundsProvider = {
                            val currentTarget = latestActiveDetailTarget
                            if (currentTarget == null) {
                                null
                            } else {
                                detailTrackedBounds?.takeIf { it.target == currentTarget }?.bounds
                            }
                        },
                        topOcclusionPxProvider = {
                            val effectiveHeader = if (headerHeightPx > 0f) headerHeightPx else fallbackHeaderHeightPx
                            (effectiveHeader + headerOffsetPx).coerceAtLeast(statusBarTopPx)
                        },
                        bottomMarginDp = 16.dp,
                    )

                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .onGloballyPositioned { coords ->
                                if (coords.isAttached) {
                                    val top = coords.positionInWindow().y
                                    detailListBounds = WindowVerticalBounds(
                                        top = top,
                                        bottom = top + coords.size.height,
                                    )
                                }
                            }
                            .graphicsLayer {
                                translationY = pullOffsetAnimatable.value
                            },
                        contentPadding = PaddingValues(
                            top = listTopPadding,
                            bottom = detailBottomInsetDp + 24.dp,
                        ),
                    ) {
                        // Item 0: Post header & body
                        item(key = "detail_post_body_${post.id}") {
                            DetailPostHeaderBody(
                                post = post,
                                preloadedHotComments = uiState.hotCommentsBucket.items,
                                onFetchRetweetLongText = { rtId -> viewModel.fetchRetweetLongText(rtId) },
                                onOpenRetweetPost = { rtId -> onOpenNestedPost(rtId) },
                                onOpenUserProfile = onOpenUserProfile,
                                onOpenImageViewer = onOpenImageViewer,
                                onDownloadImage = onDownloadImage,
                                onHint = ::showMessage,
                            )
                        }

                        // Item 1: Centered 5-button action row + inline post composer + comment sort capsule
                        item(key = "detail_action_bar_${post.id}") {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                DetailPostActionRow(
                                    post = post,
                                    activeTab = uiState.activeTab,
                                    onShortPressRepost = {
                                        switchTabPreservingAnchor(DetailTab.REPOSTS)
                                        showShortHint("长按进行转发")
                                    },
                                    onLongPressRepost = { viewModel.openPostRepostComposer() },
                                    onShortPressComment = {
                                        switchTabPreservingAnchor(DetailTab.COMMENTS)
                                        showShortHint("长按发表评论")
                                    },
                                    onLongPressComment = { viewModel.openPostCommentComposer() },
                                    onShortPressLike = { showShortHint("长按点赞") },
                                    onLongPressLike = { viewModel.toggleLike() },
                                    onToggleFavorite = { viewModel.toggleFavorite() },
                                    onLongImageSharePlaceholder = {
                                        if (onGenerateLongImage != null) {
                                            onGenerateLongImage(post)
                                        } else {
                                            showMessage("当前场景暂不支持生成长图分享")
                                        }
                                    },
                                    onCopyText = {
                                        val content = post.longText?.takeIf { it.isNotBlank() } ?: post.textPlain
                                        copyToClipboard(context, "微博正文", content)
                                        showMessage("已复制微博正文")
                                    },
                                    onCopyLink = {
                                        copyToClipboard(context, "微博链接", post.webUrl)
                                        showMessage("已复制微博链接")
                                    },
                                )

                                AnimatedVisibility(
                                    visible = postComposerExpanded,
                                    enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                                    exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
                                ) {
                                    if (activeDetailComposer != null) {
                                        InlineComposerCard(
                                            state = activeDetailComposer,
                                            onTextFieldChange = viewModel::updateComposerTextField,
                                            onDualCommentChange = viewModel::updateComposerDualComment,
                                            onImageSelected = viewModel::setComposerImage,
                                            onToggleEmojiPanel = viewModel::toggleEmojiPanel,
                                            onHideEmojiPanel = viewModel::hideEmojiPanel,
                                            onInsertEmoji = viewModel::insertEmoji,
                                            onRestoreDraft = viewModel::restoreLastDraft,
                                            onCancel = {
                                                keyboardController?.hide()
                                                viewModel.dismissInlineComposer(saveDraft = true)
                                            },
                                            onSubmit = { viewModel.submitInlineComposer(context) },
                                            onBoundsInWindowChanged = { bounds ->
                                                if (latestActiveDetailTarget == activeDetailComposer.target) {
                                                    detailTrackedBounds = TrackedComposerBounds(
                                                        target = activeDetailComposer.target,
                                                        bounds = bounds,
                                                    )
                                                }
                                            },
                                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                                        )
                                    }
                                }

                                if (uiState.activeTab == DetailTab.COMMENTS) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 6.dp),
                                        contentAlignment = Alignment.CenterEnd,
                                    ) {
                                        CommentSortCapsule(
                                            sortMode = uiState.commentSortMode,
                                            onSelectSortMode = switchSortPreservingAnchor,
                                        )
                                    }
                                } else {
                                    Spacer(modifier = Modifier.height(6.dp))
                                }
                            }
                        }

                        when (uiState.activeTab) {
                            DetailTab.COMMENTS -> {
                                when {
                                    activeCommentBucket.isLoading && activeCommentBucket.items.isEmpty() -> {
                                        item(key = "comments_loading") {
                                            DetailMinHeightSection {
                                                DetailLoadingRow("正在加载评论…")
                                            }
                                        }
                                    }

                                    activeCommentBucket.errorMessage != null && activeCommentBucket.items.isEmpty() -> {
                                        item(key = "comments_error") {
                                            DetailMinHeightSection {
                                                DetailErrorRetryRow(
                                                    message = activeCommentBucket.errorMessage,
                                                    onRetry = viewModel::refreshActiveTab,
                                                )
                                            }
                                        }
                                    }

                                    activeCommentBucket.items.isEmpty() -> {
                                        item(key = "comments_empty") {
                                            DetailMinHeightSection {
                                                DetailEmptyRow("暂无评论，长按上方「评论」抢沙发")
                                            }
                                        }
                                    }

                                    else -> {
                                        items(
                                            items = activeCommentBucket.items,
                                            key = { "cmt_${uiState.commentSortMode.flow}_${it.id}" },
                                        ) { comment ->
                                            val isCommentInlineExpanded = activeComposer != null &&
                                                !activeComposer.target.inFloorSheet &&
                                                when (val t = activeComposer.target) {
                                                    is InlineComposerTarget.ReplyComment -> t.targetCommentId == comment.id
                                                    is InlineComposerTarget.RepostComment -> t.comment.id == comment.id
                                                    else -> false
                                                }
                                            val canDelete = uiState.currentUid.isNotBlank() &&
                                                comment.authorId == uiState.currentUid
                                            DetailCommentRow(
                                                comment = comment,
                                                postAuthorId = post.authorId,
                                                canDelete = canDelete,
                                                showPreviewThread = true,
                                                inlineComposer = if (isCommentInlineExpanded) activeComposer else null,
                                                onOpenFloorThread = { viewModel.openFloorThread(comment) },
                                                onOpenUserProfile = onOpenUserProfile,
                                                onDeleteClick = { viewModel.requestDeleteComment(comment) },
                                                onShortPressHint = ::showShortHint,
                                                onLongPressReply = {
                                                    viewModel.openReplyComposer(
                                                        rootCommentId = comment.id,
                                                        targetCommentId = comment.id,
                                                        replyToUserName = comment.authorName,
                                                        inFloorSheet = false,
                                                    )
                                                },
                                                onLongPressRepost = {
                                                    viewModel.openCommentRepostComposer(
                                                        comment = comment,
                                                        inFloorSheet = false,
                                                    )
                                                },
                                                onLongPressCopy = {
                                                    copyToClipboard(context, "评论内容", comment.textPlain)
                                                    showMessage("已复制评论内容")
                                                },
                                                onLongPressLike = { viewModel.toggleCommentLike(comment) },
                                                onComposerTextFieldChange = viewModel::updateComposerTextField,
                                                onComposerDualCommentChange = viewModel::updateComposerDualComment,
                                                onComposerImageSelected = viewModel::setComposerImage,
                                                onComposerToggleEmoji = viewModel::toggleEmojiPanel,
                                                onComposerHideEmoji = viewModel::hideEmojiPanel,
                                                onComposerInsertEmoji = viewModel::insertEmoji,
                                                onComposerRestoreDraft = viewModel::restoreLastDraft,
                                                onComposerCancel = {
                                                    keyboardController?.hide()
                                                    viewModel.dismissInlineComposer(saveDraft = true)
                                                },
                                                onComposerSubmit = { viewModel.submitInlineComposer(context) },
                                                onComposerBoundsInWindowChanged = { target, bounds ->
                                                    if (latestActiveDetailTarget == target) {
                                                        detailTrackedBounds = TrackedComposerBounds(
                                                            target = target,
                                                            bounds = bounds,
                                                        )
                                                    }
                                                },
                                                onCommentImageClick = { imageUrl, largeUrl ->
                                                    onOpenImageViewer(
                                                        listOf(
                                                            PostMediaItem(
                                                                type = MediaType.IMAGE,
                                                                thumbnailUrl = imageUrl,
                                                                bmiddleUrl = imageUrl,
                                                                largeUrl = largeUrl.ifBlank { imageUrl },
                                                                width = comment.picWidth,
                                                                height = comment.picHeight,
                                                            ),
                                                        ),
                                                        0,
                                                    )
                                                },
                                            )
                                        }
                                        if (activeCommentBucket.isLoadingMore) {
                                            item(key = "comments_loading_more") {
                                                DetailLoadingRow("正在加载更多评论…", compact = true)
                                            }
                                        } else if (activeCommentBucket.items.size < 4) {
                                            item(key = "comments_tail_spacer") {
                                                Spacer(modifier = Modifier.height(340.dp))
                                            }
                                        }
                                    }
                                }
                            }

                            DetailTab.REPOSTS -> {
                                when {
                                    repostsBucket.isLoading && repostsBucket.items.isEmpty() -> {
                                        item(key = "reposts_loading") {
                                            DetailMinHeightSection {
                                                DetailLoadingRow("正在加载转发记录…")
                                            }
                                        }
                                    }

                                    repostsBucket.errorMessage != null && repostsBucket.items.isEmpty() -> {
                                        item(key = "reposts_error") {
                                            DetailMinHeightSection {
                                                DetailErrorRetryRow(
                                                    message = repostsBucket.errorMessage,
                                                    onRetry = viewModel::refreshActiveTab,
                                                )
                                            }
                                        }
                                    }

                                    repostsBucket.items.isEmpty() -> {
                                        item(key = "reposts_empty") {
                                            DetailMinHeightSection {
                                                DetailEmptyRow("暂无转发记录，长按上方「转发」表达态度")
                                            }
                                        }
                                    }

                                    else -> {
                                        items(
                                            items = repostsBucket.items,
                                            key = { "rp_${it.id}" },
                                        ) { repost ->
                                            DetailRepostRow(repost = repost)
                                        }
                                        if (repostsBucket.isLoadingMore) {
                                            item(key = "reposts_loading_more") {
                                                DetailLoadingRow("正在加载更多转发…", compact = true)
                                            }
                                        } else if (repostsBucket.items.size < 4) {
                                            item(key = "reposts_tail_spacer") {
                                                Spacer(modifier = Modifier.height(340.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Clipped pull-to-refresh 4-dango wave indicator right beneath the rigid header
            val pullProgress = (pullOffsetAnimatable.value / triggerThresholdPx).coerceIn(0f, 1f)
            if (uiState.isRefreshing || pullOffsetAnimatable.value > 2f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = listTopPadding)
                        .graphicsLayer {
                            translationY = headerOffsetPx
                        }
                        .clipToBounds()
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier.graphicsLayer {
                            translationY = indicatorSlideAnimatable.value
                        },
                    ) {
                        if (uiState.isRefreshing) {
                            OjoDangoWaveLoadingIndicator()
                        } else {
                            OjoDangoWaveLoadingIndicator(progress = pullProgress)
                        }
                    }
                }
            }

            // Single rigid collapsible top header ("← 微博正文", statusBarsPadding + 56.dp)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .onSizeChanged { size ->
                        val nextHeight = size.height.toFloat()
                        headerHeightPx = nextHeight
                        headerOffsetPx = headerOffsetPx.coerceIn(-nextHeight, 0f)
                    }
                    .graphicsLayer {
                        translationY = headerOffsetPx
                    }
                    .background(barSurfaceColor)
                    .stableStatusBarsPadding(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "微博正文",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            // Persistent top status bar vertical gradient scrim (1:1 aligned with OjoHomeScreen)
            OjoStatusBarScrim(
                backgroundColor = backgroundColor,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        }
        }
    }

    // Floor Thread (楼中楼) ModalBottomSheet with skipPartiallyExpanded = true and dynamic physical display corner radius
    val floorSheet = uiState.activeFloorSheet
    if (floorSheet != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        var isDismissingFloorSheet by remember(floorSheet.rootComment.id) { mutableStateOf(false) }
        val floorInlineComposer = uiState.inlineComposer?.takeIf { it.target.inFloorSheet }

        fun dismissSubCommentSheet(afterDismiss: (() -> Unit)? = null) {
            if (isDismissingFloorSheet) return
            isDismissingFloorSheet = true
            scope.launch {
                try {
                    sheetState.hide()
                } finally {
                    isDismissingFloorSheet = false
                    viewModel.dismissFloorThread()
                    afterDismiss?.invoke()
                }
            }
        }

        ModalBottomSheet(
            onDismissRequest = { dismissSubCommentSheet() },
            sheetState = sheetState,
            shape = RoundedCornerShape(topStart = displayCornerRadius, topEnd = displayCornerRadius),
            containerColor = MaterialTheme.colorScheme.surface,
            contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
        ) {
            BackHandler(enabled = true) {
                if (floorInlineComposer != null) {
                    keyboardController?.hide()
                    viewModel.dismissInlineComposer(saveDraft = true)
                } else {
                    dismissSubCommentSheet()
                }
            }
            FloorThreadSheetContent(
                state = floorSheet,
                currentUid = uiState.currentUid,
                sourcePost = uiState.post,
                aiEngineMode = aiEngineMode,
                inlineComposer = floorInlineComposer,
                onToggleSortOrder = viewModel::toggleFloorSortOrder,
                onCloseClick = { dismissSubCommentSheet() },
                onDeleteClick = viewModel::requestDeleteComment,
                onOpenUserProfile = { targetUid ->
                    dismissSubCommentSheet {
                        onOpenUserProfile(targetUid)
                    }
                },
                onLongPressReply = { target ->
                    viewModel.openReplyComposer(
                        rootCommentId = floorSheet.rootComment.id,
                        targetCommentId = target.id,
                        replyToUserName = target.authorName,
                        inFloorSheet = true,
                    )
                },
                onLongPressRepost = { target ->
                    viewModel.openCommentRepostComposer(
                        comment = target,
                        inFloorSheet = true,
                    )
                },
                onLongPressCopy = { target ->
                    copyToClipboard(context, "评论内容", target.textPlain)
                    viewModel.emitHint("已复制评论内容")
                },
                onLongPressLike = { target -> viewModel.toggleCommentLike(target) },
                onComposerTextFieldChange = viewModel::updateComposerTextField,
                onComposerDualCommentChange = viewModel::updateComposerDualComment,
                onComposerImageSelected = viewModel::setComposerImage,
                onComposerToggleEmoji = viewModel::toggleEmojiPanel,
                onComposerHideEmoji = viewModel::hideEmojiPanel,
                onComposerInsertEmoji = viewModel::insertEmoji,
                onComposerRestoreDraft = viewModel::restoreLastDraft,
                onComposerCancel = {
                    keyboardController?.hide()
                    viewModel.dismissInlineComposer(saveDraft = true)
                },
                onComposerSubmit = { viewModel.submitInlineComposer(context) },
                onCommentImageClick = { imageUrl, largeUrl ->
                    viewModel.dismissFloorThread()
                    onOpenImageViewer(
                        listOf(
                            PostMediaItem(
                                type = MediaType.IMAGE,
                                thumbnailUrl = imageUrl,
                                bmiddleUrl = imageUrl,
                                largeUrl = largeUrl.ifBlank { imageUrl },
                            ),
                        ),
                        0,
                    )
                },
                onLoadMore = viewModel::loadMoreFloorReplies,
            )
        }
    }

    // Delete comment confirmation AlertDialog
    if (uiState.pendingDeleteComment != null) {
        AlertDialog(
            onDismissRequest = viewModel::dismissDeleteCommentDialog,
            shape = OjoDialogTokens.DialogShape,
            tonalElevation = OjoDialogTokens.DialogTonalElevation,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = { Text("删除评论") },
            text = { Text("确定要删除这条评论吗？此操作无法撤销。") },
            dismissButton = {
                TextButton(
                    onClick = viewModel::dismissDeleteCommentDialog,
                    enabled = !uiState.isDeletingComment,
                ) {
                    Text("取消", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = viewModel::confirmDeleteComment,
                    enabled = !uiState.isDeletingComment,
                ) {
                    Text(
                        text = if (uiState.isDeletingComment) "删除中…" else "删除",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
        )
    }
    }
}

@Composable
private fun DetailMinHeightSection(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 520.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        content()
    }
}

@Composable
private fun DetailPostHeaderBody(
    post: PostEntity,
    preloadedHotComments: List<WeiboCommentItem>,
    onFetchRetweetLongText: suspend (String) -> Result<String>,
    onOpenRetweetPost: (String) -> Unit,
    onOpenUserProfile: (String) -> Unit,
    onOpenImageViewer: (images: List<PostMediaItem>, initialIndex: Int) -> Unit,
    onDownloadImage: (media: PostMediaItem) -> Unit,
    onHint: (String) -> Unit,
) {
    val accentColor = MaterialTheme.colorScheme.primary
    val mediaItems = remember(post.mediaJson) {
        runCatching { DetailJson.decodeFromString<List<PostMediaItem>>(post.mediaJson) }
            .getOrDefault(emptyList())
    }
    val imageItems = remember(mediaItems) { mediaItems.filter { it.type != MediaType.VIDEO } }
    val videoItem = remember(mediaItems) { mediaItems.firstOrNull { it.type == MediaType.VIDEO } }

    val displayBody = remember(post.textPlain, post.longText, post.isLongText, videoItem != null) {
        val base = if (!post.longText.isNullOrBlank()) {
            post.longText
        } else {
            WeiboFeedParser.stripTrailingFullTextSuffix(post.textPlain, post.isLongText)
        }
        if (videoItem != null) WeiboFeedParser.stripTrailingVideoLinkSuffix(base) else base
    }
    val onTopicClick = LocalOnTopicClick.current
    val onOpenWebUrl = LocalOnOpenWebUrl.current
    val context = LocalContext.current
    val activeHtml = remember(post.textHtml, post.longTextHtml) {
        if (!post.longTextHtml.isNullOrBlank()) post.longTextHtml else post.textHtml
    }
    val webLinks = remember(activeHtml) {
        WeiboWebLinkHelper.extractWebLinks(activeHtml)
    }
    val webLinkHandler: (String) -> Unit = remember(context, onOpenWebUrl) {
        { url: String ->
            if (onOpenWebUrl != null) {
                onOpenWebUrl(url)
            } else {
                WeiboWebLinkHelper.openWebUrl(context, url)
            }
            Unit
        }
    }
    val richBody = rememberWeiboRichText(
        text = displayBody,
        accentColor = accentColor,
        webLinks = webLinks,
        useLinkAnnotations = true,
        onTopicClick = onTopicClick,
        onWebLinkClick = webLinkHandler,
    )
    val retweeted = remember(post.retweetedJson) {
        post.retweetedJson?.takeIf { it.isNotBlank() }?.let { raw ->
            runCatching { DetailJson.decodeFromString<RetweetedPostPayload>(raw) }.getOrNull()
        }
    }
    val timeAndSource = remember(post.createdAtMillis, post.createdAtRaw, post.regionName, post.source) {
        formatPostMetaLine(
            createdAtMillis = post.createdAtMillis,
            createdAtRaw = post.createdAtRaw,
            regionName = post.regionName,
            source = post.source,
        )
    }
    val exactTimeText = remember(post.createdAtMillis, post.createdAtRaw) {
        formatExactPostTime(post.createdAtMillis, post.createdAtRaw)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 14.dp, bottom = 10.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val authorClickModifier = if (post.authorId.isNotBlank()) {
                Modifier.clickable { onOpenUserProfile(post.authorId) }
            } else {
                Modifier
            }
            AsyncImage(
                model = post.authorAvatarUrl,
                contentDescription = post.authorName,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .then(authorClickModifier),
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .align(Alignment.Bottom),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text(
                            text = post.authorName,
                            fontSize = 15.5.sp,
                            lineHeight = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .then(
                                    if (post.authorId.isNotBlank()) {
                                        Modifier
                                            .clip(RoundedCornerShape(4.dp))
                                            .clickable { onOpenUserProfile(post.authorId) }
                                    } else {
                                        Modifier
                                    },
                                ),
                        )
                        if (post.authorVerified) {
                            OjoVerifiedBadge(size = 14.dp)
                        }
                    }
                    val aiEnabled = LocalAiEnabled.current
                    val aiPostTrigger = LocalAiPostTrigger.current
                    if (aiEnabled) {
                        OjoDangoAiIcon(
                            onClick = {
                                if (aiPostTrigger != null) {
                                    aiPostTrigger(post, preloadedHotComments)
                                } else {
                                    onHint("AI 助手暂不可用")
                                }
                            },
                            iconSize = 19.dp,
                            touchTargetSize = 26.dp,
                            modifier = Modifier.align(Alignment.Bottom),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = timeAndSource,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .clickable {
                            onHint("发布时间：$exactTimeText")
                        },
                )
            }
        }

        if (displayBody.isNotBlank()) {
            Spacer(modifier = Modifier.height(14.dp))
            SelectionContainer {
                Text(
                    text = richBody.annotatedText,
                    inlineContent = richBody.inlineContent,
                    style = MaterialTheme.typography.bodyLarge.copy(
                        fontSize = 15.5.sp,
                        lineHeight = 24.sp,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
            }
        }

        if (retweeted != null) {
            Spacer(modifier = Modifier.height(12.dp))
            Box(modifier = Modifier.padding(horizontal = 20.dp)) {
                RepostBlock(
                    repost = retweeted,
                    onFetchLongText = onFetchRetweetLongText,
                    onActionClick = onHint,
                    onClick = if (retweeted.id.isNotBlank()) {
                        { onOpenRetweetPost(retweeted.id) }
                    } else {
                        null
                    },
                    onAuthorClick = { rtUid ->
                        if (rtUid.isNotBlank()) onOpenUserProfile(rtUid)
                    },
                    onImageClick = onOpenImageViewer,
                    onDownloadImageClick = onDownloadImage,
                    isTextSelectable = true,
                )
            }
        }

        if (videoItem != null) {
            Spacer(modifier = Modifier.height(12.dp))
            Box(modifier = Modifier.padding(horizontal = 20.dp)) {
                InlineVideoCard(
                    video = videoItem,
                    onActionClick = onHint,
                    postId = post.id,
                )
            }
        }

        if (imageItems.isNotEmpty()) {
            Spacer(modifier = Modifier.height(12.dp))
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val maxContentWidth = (maxWidth - 40.dp).coerceAtLeast(160.dp)
                val baseWidth = (maxContentWidth * GALLERY_BASE_WIDTH_FRACTION).coerceAtLeast(120.dp)
                val maxItemHeight = FEED_GALLERY_MAX_ITEM_HEIGHT
                val galleryHeight = remember(imageItems, baseWidth) {
                    imageItems.maxOf { resolveGalleryItemHeight(it, baseWidth, maxItemHeight) }
                }
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(galleryHeight),
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    itemsIndexed(
                        items = imageItems,
                        key = { index, item -> "detail_${post.id}_img_${index}_${item.bmiddleUrl}" },
                    ) { index, media ->
                        val itemHeight = remember(media.width, media.height, baseWidth) {
                            resolveGalleryItemHeight(media, baseWidth, maxItemHeight)
                        }
                        PostMediaCard(
                            media = media,
                            cardWidth = baseWidth,
                            cardHeight = itemHeight,
                            cornerRadius = 12.dp,
                            onClick = { onOpenImageViewer(imageItems, index) },
                            onDownloadClick = { onDownloadImage(media) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailPostActionRow(
    post: PostEntity,
    activeTab: DetailTab,
    onShortPressRepost: () -> Unit,
    onLongPressRepost: () -> Unit,
    onShortPressComment: () -> Unit,
    onLongPressComment: () -> Unit,
    onShortPressLike: () -> Unit,
    onLongPressLike: () -> Unit,
    onToggleFavorite: () -> Unit,
    onLongImageSharePlaceholder: () -> Unit,
    onCopyText: () -> Unit,
    onCopyLink: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    var showMoreMenu by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DetailDualModeActionButton(
            icon = Icons.Outlined.Repeat,
            label = if (post.repostsCount > 0) formatCount(post.repostsCount) else "转发",
            tint = if (activeTab == DetailTab.REPOSTS) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            onShortClick = onShortPressRepost,
            onLongClick = onLongPressRepost,
            modifier = Modifier.weight(1f),
        )

        DetailDualModeActionButton(
            icon = Icons.Outlined.ChatBubbleOutline,
            label = if (post.commentsCount > 0) formatCount(post.commentsCount) else "评论",
            tint = if (activeTab == DetailTab.COMMENTS) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            onShortClick = onShortPressComment,
            onLongClick = onLongPressComment,
            modifier = Modifier.weight(1f),
        )

        val postLikeTint = if (post.liked) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }
        DetailDualModeActionCustomButton(
            label = if (post.attitudesCount > 0) formatCount(post.attitudesCount) else "赞",
            tint = postLikeTint,
            onShortClick = onShortPressLike,
            onLongClick = onLongPressLike,
            modifier = Modifier.weight(1f),
        ) {
            OjoThumbUpIcon(
                liked = post.liked,
                size = 18.5.dp,
                tint = postLikeTint,
            )
        }

        Box(
            modifier = Modifier
                .weight(0.85f)
                .clip(RoundedCornerShape(12.dp))
                .clickable {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onToggleFavorite()
                }
                .padding(vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            OjoFavoriteStarIcon(
                favorited = post.favorited,
                size = 19.5.dp,
            )
        }

        Box(
            modifier = Modifier.weight(0.75f),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { showMoreMenu = true }
                    .padding(8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.MoreVert,
                    contentDescription = "更多",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(19.5.dp),
                )
            }
            DropdownMenu(
                expanded = showMoreMenu,
                onDismissRequest = { showMoreMenu = false },
                shape = OjoDialogTokens.DropdownMenuShape,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = OjoDialogTokens.DropdownMenuTonalElevation,
                shadowElevation = OjoDialogTokens.DropdownMenuShadowElevation,
                border = ojoDropdownMenuBorder(),
            ) {
                DropdownMenuItem(
                    text = { Text("生成长图分享") },
                    onClick = {
                        showMoreMenu = false
                        onLongImageSharePlaceholder()
                    },
                )
                DropdownMenuItem(
                    text = { Text("复制微博正文") },
                    onClick = {
                        showMoreMenu = false
                        onCopyText()
                    },
                )
                DropdownMenuItem(
                    text = { Text("复制微博链接") },
                    onClick = {
                        showMoreMenu = false
                        onCopyLink()
                    },
                )
            }
        }
    }
}

@Composable
private fun DetailDualModeActionButton(
    icon: ImageVector,
    label: String,
    tint: Color,
    onShortClick: (() -> Unit)?,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    DetailDualModeActionCustomButton(
        label = label,
        tint = tint,
        onShortClick = onShortClick,
        onLongClick = onLongClick,
        modifier = modifier,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(18.5.dp),
        )
    }
}

@Composable
private fun DetailDualModeActionCustomButton(
    label: String,
    tint: Color,
    onShortClick: (() -> Unit)?,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconContent: @Composable () -> Unit,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .ojoDualModeGestures(
                onShortClick = onShortClick,
                onLongClick = onLongClick,
            )
            .padding(vertical = 8.dp, horizontal = 4.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        iconContent()
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = tint,
            maxLines = 1,
        )
    }
}

@Composable
private fun CommentSortCapsule(
    sortMode: CommentSortMode,
    onSelectSortMode: (CommentSortMode) -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CommentSortMode.entries.forEach { mode ->
            val selected = sortMode == mode
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                    )
                    .clickable { onSelectSortMode(mode) }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = mode.label,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
    }
}

@Composable
private fun DetailCommentRow(
    comment: WeiboCommentItem,
    postAuthorId: String,
    canDelete: Boolean,
    showPreviewThread: Boolean,
    inlineComposer: InlineComposerState?,
    onOpenFloorThread: (() -> Unit)?,
    onOpenUserProfile: (String) -> Unit,
    onDeleteClick: () -> Unit,
    onShortPressHint: (String) -> Unit,
    onLongPressReply: () -> Unit,
    onLongPressRepost: () -> Unit,
    onLongPressCopy: () -> Unit,
    onLongPressLike: () -> Unit,
    onComposerTextFieldChange: (TextFieldValue) -> Unit,
    onComposerDualCommentChange: (Boolean) -> Unit,
    onComposerImageSelected: (Uri?) -> Unit,
    onComposerToggleEmoji: () -> Unit,
    onComposerHideEmoji: () -> Unit,
    onComposerInsertEmoji: (String) -> Unit,
    onComposerRestoreDraft: () -> Unit,
    onComposerCancel: () -> Unit,
    onComposerSubmit: () -> Unit,
    onComposerBoundsInWindowChanged: (InlineComposerTarget, WindowVerticalBounds) -> Unit = { _, _ -> },
    onCommentImageClick: (imageUrl: String, largeUrl: String) -> Unit,
) {
    val accentColor = MaterialTheme.colorScheme.primary
    val onTopicClick = LocalOnTopicClick.current
    val richCommentBody = rememberWeiboRichText(
        text = comment.textPlain,
        accentColor = accentColor,
        useLinkAnnotations = true,
        onTopicClick = onTopicClick,
    )
    val metaText = remember(comment.createdAtDisplay, comment.source) {
        if (comment.source.isNotBlank()) "${comment.createdAtDisplay} · ${comment.source}" else comment.createdAtDisplay
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onOpenFloorThread != null) {
                    Modifier.clickable(onClick = onOpenFloorThread)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val commenterClickMod = if (comment.authorId.isNotBlank()) {
                Modifier.clickable { onOpenUserProfile(comment.authorId) }
            } else {
                Modifier
            }
            AsyncImage(
                model = comment.authorAvatarUrl,
                contentDescription = comment.authorName,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .then(commenterClickMod),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = comment.authorName,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .then(
                                if (comment.authorId.isNotBlank()) {
                                    Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .clickable { onOpenUserProfile(comment.authorId) }
                                } else {
                                    Modifier
                                },
                            ),
                    )
                    if (comment.authorVerified) {
                        OjoVerifiedBadge(size = 13.dp)
                    }
                    if (postAuthorId.isNotBlank() && comment.authorId == postAuthorId) {
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                        ) {
                            Text(
                                text = "博主",
                                fontSize = 10.sp,
                                lineHeight = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                            )
                        }
                    }
                }
                if (metaText.isNotBlank()) {
                    Text(
                        text = metaText,
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (canDelete) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(onClick = onDeleteClick)
                        .padding(6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = "删除评论",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }

        Column(modifier = Modifier.padding(start = 44.dp)) {
            if (comment.textPlain.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                SelectionContainer {
                    Text(
                        text = richCommentBody.annotatedText,
                        inlineContent = richCommentBody.inlineContent,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 14.sp,
                            lineHeight = 21.sp,
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            val imageCandidates = remember(comment) { comment.commentImageCandidates() }
            if (imageCandidates.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                val maxHeightDp = 150.dp
                val maxWidthDp = 220.dp
                val sizeModifier = if (comment.picWidth > 0 && comment.picHeight > 0) {
                    val ratio = (comment.picWidth.toFloat() / comment.picHeight.toFloat())
                        .coerceIn(0.65f, 1.85f)
                    val targetWidth = (maxHeightDp * ratio).coerceAtMost(maxWidthDp)
                    val targetHeight = (targetWidth / ratio).coerceAtMost(maxHeightDp)
                    Modifier.size(width = targetWidth, height = targetHeight)
                } else {
                    Modifier
                        .widthIn(min = 96.dp, max = maxWidthDp)
                        .heightIn(max = maxHeightDp)
                        .size(width = 148.dp, height = 112.dp)
                }
                val primaryImageUrl = imageCandidates.first()
                val largeImageUrl = comment.picLargeUrl.ifBlank { primaryImageUrl }
                FallbackMediaAsyncImage(
                    candidates = imageCandidates,
                    contentDescription = "评论配图",
                    contentScale = ContentScale.Crop,
                    modifier = sizeModifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .clickable { onCommentImageClick(primaryImageUrl, largeImageUrl) },
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            CommentFourButtonBar(
                likesCount = comment.likesCount,
                liked = comment.liked,
                onShortPressHint = onShortPressHint,
                onLongPressReply = onLongPressReply,
                onLongPressRepost = onLongPressRepost,
                onLongPressCopy = onLongPressCopy,
                onLongPressLike = onLongPressLike,
            )

            AnimatedVisibility(
                visible = inlineComposer != null,
                enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
            ) {
                if (inlineComposer != null) {
                    InlineComposerCard(
                        state = inlineComposer,
                        onTextFieldChange = onComposerTextFieldChange,
                        onDualCommentChange = onComposerDualCommentChange,
                        onImageSelected = onComposerImageSelected,
                        onToggleEmojiPanel = onComposerToggleEmoji,
                        onHideEmojiPanel = onComposerHideEmoji,
                        onInsertEmoji = onComposerInsertEmoji,
                        onRestoreDraft = onComposerRestoreDraft,
                        onCancel = onComposerCancel,
                        onSubmit = onComposerSubmit,
                        onBoundsInWindowChanged = { bounds ->
                            onComposerBoundsInWindowChanged(inlineComposer.target, bounds)
                        },
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }

            if (showPreviewThread && (comment.previewReplies.isNotEmpty() || comment.totalReplyCount > 0)) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .then(
                            if (onOpenFloorThread != null) {
                                Modifier.clickable(onClick = onOpenFloorThread)
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        comment.previewReplies.take(2).forEach { reply ->
                            WeiboEmojiText(
                                text = "${reply.authorName}: ${reply.textPlain}",
                                accentColor = accentColor,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 12.5.sp,
                                    lineHeight = 18.sp,
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                                useLinkAnnotations = true,
                                onTopicClick = onTopicClick,
                            )
                        }
                        if (comment.totalReplyCount > 0) {
                            Text(
                                text = "查看全部 ${comment.totalReplyCount} 条回复 >",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = accentColor,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CommentFourButtonBar(
    likesCount: Int,
    liked: Boolean,
    onShortPressHint: (String) -> Unit,
    onLongPressReply: () -> Unit,
    onLongPressRepost: () -> Unit,
    onLongPressCopy: () -> Unit,
    onLongPressLike: () -> Unit,
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val accent = MaterialTheme.colorScheme.primary
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CommentMiniActionButton(
            icon = Icons.Outlined.ChatBubbleOutline,
            label = "回复",
            tint = muted,
            onShortClick = { onShortPressHint("长按回复") },
            onLongClick = onLongPressReply,
        )
        CommentMiniActionButton(
            icon = Icons.Outlined.Repeat,
            label = "转发",
            tint = muted,
            onShortClick = { onShortPressHint("长按转发") },
            onLongClick = onLongPressRepost,
        )
        CommentMiniActionButton(
            icon = Icons.Outlined.ContentCopy,
            label = "复制",
            tint = muted,
            onShortClick = { onShortPressHint("长按复制") },
            onLongClick = onLongPressCopy,
        )
        CommentMiniCustomActionButton(
            label = if (likesCount > 0) formatCount(likesCount) else "赞",
            tint = if (liked) accent else muted,
            onShortClick = { onShortPressHint("长按点赞") },
            onLongClick = onLongPressLike,
        ) {
            OjoThumbUpIcon(
                liked = liked,
                size = 14.5.dp,
                tint = if (liked) accent else muted,
            )
        }
    }
}

@Composable
private fun CommentMiniActionButton(
    icon: ImageVector,
    label: String,
    tint: Color,
    onShortClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    CommentMiniCustomActionButton(
        label = label,
        tint = tint,
        onShortClick = onShortClick,
        onLongClick = onLongClick,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(14.5.dp),
        )
    }
}

@Composable
private fun CommentMiniCustomActionButton(
    label: String,
    tint: Color,
    onShortClick: () -> Unit,
    onLongClick: () -> Unit,
    iconContent: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .ojoDualModeGestures(
                onShortClick = onShortClick,
                onLongClick = onLongClick,
            )
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        iconContent()
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            color = tint,
            maxLines = 1,
        )
    }
}

@Composable
private fun InlineComposerCard(
    state: InlineComposerState,
    onTextFieldChange: (TextFieldValue) -> Unit,
    onDualCommentChange: (Boolean) -> Unit,
    onImageSelected: (Uri?) -> Unit,
    onToggleEmojiPanel: () -> Unit,
    onHideEmojiPanel: () -> Unit,
    onInsertEmoji: (String) -> Unit,
    onRestoreDraft: () -> Unit,
    onCancel: () -> Unit,
    onSubmit: () -> Unit,
    onBoundsInWindowChanged: (WindowVerticalBounds) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val latestOnBoundsChanged by rememberUpdatedState(onBoundsInWindowChanged)
    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            onImageSelected(uri)
        }
    }

    val isCommentOrReply = state.target is InlineComposerTarget.PostComment ||
        state.target is InlineComposerTarget.ReplyComment
    val isRepostMode = state.target is InlineComposerTarget.PostRepost ||
        state.target is InlineComposerTarget.RepostComment

    val placeholder = when (val t = state.target) {
        is InlineComposerTarget.PostComment -> "友善评论，说说你的看法…"
        is InlineComposerTarget.PostRepost -> "说说分享心得…（留空默认转发微博）"
        is InlineComposerTarget.ReplyComment -> "回复 @${t.replyToUserName}…"
        is InlineComposerTarget.RepostComment -> "转发评论并分享…"
    }
    val canSubmit = !state.isSubmitting &&
        (isRepostMode || state.text.isNotBlank() || state.selectedImageUri != null)

    var previousShowEmojiPanel by remember(state.target) { mutableStateOf(state.showEmojiPanel) }

    LaunchedEffect(state.target) {
        previousShowEmojiPanel = state.showEmojiPanel
        withFrameNanos { }
        if (!state.showEmojiPanel) {
            runCatching { focusRequester.requestFocus() }
            keyboardController?.show()
        }
    }

    LaunchedEffect(state.showEmojiPanel) {
        if (state.showEmojiPanel == previousShowEmojiPanel) return@LaunchedEffect
        previousShowEmojiPanel = state.showEmojiPanel
        if (state.showEmojiPanel) {
            keyboardController?.hide()
        } else {
            withFrameNanos { }
            runCatching { focusRequester.requestFocus() }
            keyboardController?.show()
        }
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
        modifier = modifier
            .fillMaxWidth()
            .onGloballyPositioned { coords ->
                if (coords.isAttached) {
                    val top = coords.positionInWindow().y
                    latestOnBoundsChanged(
                        WindowVerticalBounds(
                            top = top,
                            bottom = top + coords.size.height,
                        ),
                    )
                }
            },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 8.dp),
        ) {
            if (state.restorableDraft != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = !state.isSubmitting, onClick = onRestoreDraft),
                    ) {
                        Text(
                            text = "恢复上次草稿",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            if (state.selectedImageUri != null) {
                Box(
                    modifier = Modifier
                        .padding(bottom = 8.dp)
                        .size(72.dp),
                ) {
                    AsyncImage(
                        model = state.selectedImageUri,
                        contentDescription = "待上传评论图片",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(3.dp)
                            .size(20.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.56f))
                            .clickable(enabled = !state.isSubmitting) { onImageSelected(null) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "移除图片",
                            tint = Color.White,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
            }

            Box(modifier = Modifier.fillMaxWidth()) {
                if (state.text.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    )
                }
                BasicTextField(
                    value = state.textFieldValue,
                    onValueChange = {
                        if (state.showEmojiPanel) onHideEmojiPanel()
                        onTextFieldChange(it)
                    },
                    enabled = !state.isSubmitting,
                    minLines = 3,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester),
                )
            }

            if (isRepostMode) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = !state.isSubmitting) {
                            onDualCommentChange(!state.dualComment)
                        }
                        .padding(end = 6.dp),
                ) {
                    Checkbox(
                        checked = state.dualComment,
                        onCheckedChange = if (state.isSubmitting) null else onDualCommentChange,
                        modifier = Modifier.size(30.dp),
                    )
                    Text(
                        text = "同时评论给原博",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                // Bottom-left: single image upload (comment/reply only) + Weibo emoji panel toggle
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (isCommentOrReply) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(enabled = !state.isSubmitting) {
                                    imagePickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                    )
                                }
                                .padding(6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Image,
                                contentDescription = "上传图片",
                                tint = if (state.selectedImageUri != null) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(enabled = !state.isSubmitting, onClick = onToggleEmojiPanel)
                            .padding(6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.SentimentSatisfied,
                            contentDescription = "微博表情",
                            tint = if (state.showEmojiPanel) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                // Bottom-right: Cancel + Primary Send pill
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "取消",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(enabled = !state.isSubmitting, onClick = onCancel)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (canSubmit) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.36f)
                        },
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .clickable(enabled = canSubmit, onClick = onSubmit),
                    ) {
                        Text(
                            text = if (state.isSubmitting) "发送中…" else "发送",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = state.showEmojiPanel,
                enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
            ) {
                WeiboEmojiPickerPanel(
                    enabled = !state.isSubmitting,
                    onInsertEmoji = onInsertEmoji,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun DetailRepostRow(repost: WeiboRepostItem) {
    val accentColor = MaterialTheme.colorScheme.primary
    val onTopicClick = LocalOnTopicClick.current
    val richRepostBody = rememberWeiboRichText(
        text = repost.textPlain,
        accentColor = accentColor,
        useLinkAnnotations = true,
        onTopicClick = onTopicClick,
    )
    val metaText = remember(repost.createdAtDisplay, repost.source) {
        if (repost.source.isNotBlank()) "${repost.createdAtDisplay} · ${repost.source}" else repost.createdAtDisplay
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(
                model = repost.authorAvatarUrl,
                contentDescription = repost.authorName,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = repost.authorName,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (repost.authorVerified) {
                        OjoVerifiedBadge(size = 13.dp)
                    }
                }
                if (metaText.isNotBlank()) {
                    Text(
                        text = metaText,
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = richRepostBody.annotatedText,
            inlineContent = richRepostBody.inlineContent,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 14.sp,
                lineHeight = 21.sp,
            ),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(start = 44.dp),
        )
    }
}

@Composable
private fun FloorThreadSheetContent(
    state: FloorThreadState,
    currentUid: String,
    sourcePost: PostEntity?,
    aiEngineMode: AiEngineMode,
    inlineComposer: InlineComposerState?,
    onToggleSortOrder: () -> Unit,
    onCloseClick: () -> Unit,
    onDeleteClick: (WeiboCommentItem) -> Unit,
    onOpenUserProfile: (String) -> Unit,
    onLongPressReply: (WeiboCommentItem) -> Unit,
    onLongPressRepost: (WeiboCommentItem) -> Unit,
    onLongPressCopy: (WeiboCommentItem) -> Unit,
    onLongPressLike: (WeiboCommentItem) -> Unit,
    onComposerTextFieldChange: (TextFieldValue) -> Unit,
    onComposerDualCommentChange: (Boolean) -> Unit,
    onComposerImageSelected: (Uri?) -> Unit,
    onComposerToggleEmoji: () -> Unit,
    onComposerHideEmoji: () -> Unit,
    onComposerInsertEmoji: (String) -> Unit,
    onComposerRestoreDraft: () -> Unit,
    onComposerCancel: () -> Unit,
    onComposerSubmit: () -> Unit,
    onCommentImageClick: (imageUrl: String, largeUrl: String) -> Unit,
    onLoadMore: () -> Unit,
) {
    val listState = rememberLazyListState()
    val floorScope = rememberCoroutineScope()
    val density = LocalDensity.current
    val floorView = LocalView.current
    val floorSelectionController = rememberOjoSelectionController()
    val floorSnackbarHostState = remember { SnackbarHostState() }
    var floorHintJob by remember { mutableStateOf<Job?>(null) }
    val postAuthorId = sourcePost?.authorId.orEmpty()
    val sortedReplies = remember(state.replies, state.sortAscending) { state.sortedReplies }
    val aiEnabled = LocalAiEnabled.current
    val aiSelectionAskTrigger = LocalAiSelectionAskTrigger.current
    val latestFloorComposerTarget by rememberUpdatedState(inlineComposer?.target)
    var floorListBounds by remember { mutableStateOf<WindowVerticalBounds?>(null) }
    var floorTrackedBounds by remember { mutableStateOf<TrackedComposerBounds?>(null) }

    val floorImeNavBottomPx = WindowInsets.ime
        .union(WindowInsets.navigationBars)
        .getBottom(density)
    val floorWindowHeightPx = (floorView.rootView?.height ?: floorView.height).toFloat()
    val floorUnobstructedBottomPx = if (floorWindowHeightPx > 0f) {
        (floorWindowHeightPx - floorImeNavBottomPx).coerceAtLeast(0f)
    } else {
        Float.MAX_VALUE
    }
    val floorListCoveredBottomPx = floorListBounds?.let { bounds ->
        (bounds.bottom - floorUnobstructedBottomPx).coerceAtLeast(0f)
    } ?: floorImeNavBottomPx.toFloat()
    val floorBottomContentPaddingDp = with(density) { floorListCoveredBottomPx.toDp() } + 24.dp

    fun showFloorShortHint(msg: String) {
        floorHintJob?.cancel()
        floorHintJob = floorScope.launch {
            floorSnackbarHostState.currentSnackbarData?.dismiss()
            val showJob = launch {
                floorSnackbarHostState.showSnackbar(
                    message = msg,
                    duration = SnackbarDuration.Indefinite,
                )
            }
            delay(1_500L)
            floorSnackbarHostState.currentSnackbarData?.dismiss()
            showJob.cancel()
        }
    }

    // Dismiss selection toolbar & clear selection ONLY on real user drag (never on programmatic auto-scroll).
    val hasFloorInlineComposer by rememberUpdatedState(inlineComposer != null)
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Start) {
                if (floorSelectionController.hasActiveToolbar || !hasFloorInlineComposer) {
                    floorSelectionController.dismissAndClearSelection()
                } else {
                    floorSelectionController.dismissToolbarOnly()
                }
            }
        }
    }

    InlineComposerAutoRevealEffect(
        listState = listState,
        activeTargetKey = inlineComposer?.target,
        contentChangeKey = inlineComposer?.let {
            Triple(it.text.length, it.showEmojiPanel, it.selectedImageUri)
        },
        listBoundsProvider = { floorListBounds },
        composerBoundsProvider = {
            val currentTarget = latestFloorComposerTarget
            if (currentTarget == null) {
                null
            } else {
                floorTrackedBounds?.takeIf { it.target == currentTarget }?.bounds
            }
        },
        topOcclusionPxProvider = { 0f },
        bottomMarginDp = 16.dp,
    )

    val shouldLoadMore by remember(state.replies, state.hasMore) {
        derivedStateOf {
            val info = listState.layoutInfo
            val total = info.totalItemsCount
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            state.hasMore && total > 0 && last >= total - 2
        }
    }
    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) onLoadMore()
    }

    OjoSelectionToolbarHost(
        controller = floorSelectionController,
        pageScope = floorScope,
        aiEnabled = aiEnabled,
        aiEngineMode = aiEngineMode,
        onAskAi = { selectedText ->
            aiSelectionAskTrigger?.invoke(selectedText, sourcePost)
        },
    ) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight(0.84f),
    ) {
    Column(
        modifier = Modifier.fillMaxSize(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "评论回复 (${maxOf(state.rootComment.totalReplyCount, state.replies.size)})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(onClick = onToggleSortOrder),
                ) {
                    Text(
                        text = if (state.sortAscending) "正序" else "倒序",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                    )
                }
            }
            IconButton(onClick = onCloseClick) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = "关闭评论回复",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .onGloballyPositioned { coords ->
                    if (coords.isAttached) {
                        val top = coords.positionInWindow().y
                        floorListBounds = WindowVerticalBounds(
                            top = top,
                            bottom = top + coords.size.height,
                        )
                    }
                },
            contentPadding = PaddingValues(bottom = floorBottomContentPaddingDp),
        ) {
            item(key = "floor_root_${state.rootComment.id}") {
                val rootComposerExpanded = inlineComposer != null && when (val t = inlineComposer.target) {
                    is InlineComposerTarget.ReplyComment -> t.targetCommentId == state.rootComment.id
                    is InlineComposerTarget.RepostComment -> t.comment.id == state.rootComment.id
                    else -> false
                }
                val canDeleteRoot = currentUid.isNotBlank() && state.rootComment.authorId == currentUid
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    DetailCommentRow(
                        comment = state.rootComment.copy(previewReplies = emptyList(), totalReplyCount = 0),
                        postAuthorId = postAuthorId,
                        canDelete = canDeleteRoot,
                        showPreviewThread = false,
                        inlineComposer = if (rootComposerExpanded) inlineComposer else null,
                        onOpenFloorThread = null,
                        onOpenUserProfile = onOpenUserProfile,
                        onDeleteClick = { onDeleteClick(state.rootComment) },
                        onShortPressHint = ::showFloorShortHint,
                        onLongPressReply = { onLongPressReply(state.rootComment) },
                        onLongPressRepost = { onLongPressRepost(state.rootComment) },
                        onLongPressCopy = { onLongPressCopy(state.rootComment) },
                        onLongPressLike = { onLongPressLike(state.rootComment) },
                        onComposerTextFieldChange = onComposerTextFieldChange,
                        onComposerDualCommentChange = onComposerDualCommentChange,
                        onComposerImageSelected = onComposerImageSelected,
                        onComposerToggleEmoji = onComposerToggleEmoji,
                        onComposerHideEmoji = onComposerHideEmoji,
                        onComposerInsertEmoji = onComposerInsertEmoji,
                        onComposerRestoreDraft = onComposerRestoreDraft,
                        onComposerCancel = onComposerCancel,
                        onComposerSubmit = onComposerSubmit,
                        onComposerBoundsInWindowChanged = { target, bounds ->
                            if (latestFloorComposerTarget == target) {
                                floorTrackedBounds = TrackedComposerBounds(
                                    target = target,
                                    bounds = bounds,
                                )
                            }
                        },
                        onCommentImageClick = onCommentImageClick,
                    )
                }
            }

            when {
                state.isLoading && state.replies.isEmpty() -> {
                    item(key = "floor_loading") {
                        DetailLoadingRow("正在加载楼中楼回复…")
                    }
                }

                state.errorMessage != null && state.replies.isEmpty() -> {
                    item(key = "floor_error") {
                        DetailEmptyRow(state.errorMessage)
                    }
                }

                state.replies.isEmpty() -> {
                    item(key = "floor_empty") {
                        DetailEmptyRow("暂无更多子评论，长按评论「回复」参与讨论")
                    }
                }

                else -> {
                    items(
                        items = sortedReplies,
                        key = { "floor_child_${it.id}" },
                    ) { child ->
                        val childComposerExpanded = inlineComposer != null && when (val t = inlineComposer.target) {
                            is InlineComposerTarget.ReplyComment -> t.targetCommentId == child.id
                            is InlineComposerTarget.RepostComment -> t.comment.id == child.id
                            else -> false
                        }
                        val canDeleteChild = currentUid.isNotBlank() && child.authorId == currentUid
                        DetailCommentRow(
                            comment = child.copy(previewReplies = emptyList(), totalReplyCount = 0),
                            postAuthorId = postAuthorId,
                            canDelete = canDeleteChild,
                            showPreviewThread = false,
                            inlineComposer = if (childComposerExpanded) inlineComposer else null,
                            onOpenFloorThread = null,
                            onOpenUserProfile = onOpenUserProfile,
                            onDeleteClick = { onDeleteClick(child) },
                            onShortPressHint = ::showFloorShortHint,
                            onLongPressReply = { onLongPressReply(child) },
                            onLongPressRepost = { onLongPressRepost(child) },
                            onLongPressCopy = { onLongPressCopy(child) },
                            onLongPressLike = { onLongPressLike(child) },
                            onComposerTextFieldChange = onComposerTextFieldChange,
                            onComposerDualCommentChange = onComposerDualCommentChange,
                            onComposerImageSelected = onComposerImageSelected,
                            onComposerToggleEmoji = onComposerToggleEmoji,
                            onComposerHideEmoji = onComposerHideEmoji,
                            onComposerInsertEmoji = onComposerInsertEmoji,
                            onComposerRestoreDraft = onComposerRestoreDraft,
                            onComposerCancel = onComposerCancel,
                            onComposerSubmit = onComposerSubmit,
                            onComposerBoundsInWindowChanged = { target, bounds ->
                                if (latestFloorComposerTarget == target) {
                                    floorTrackedBounds = TrackedComposerBounds(
                                        target = target,
                                        bounds = bounds,
                                    )
                                }
                            },
                            onCommentImageClick = onCommentImageClick,
                        )
                    }
                    if (state.isLoadingMore) {
                        item(key = "floor_loading_more") {
                            DetailLoadingRow("正在加载更多回复…", compact = true)
                        }
                    }
                }
            }
        }
    }
    Box(
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = 12.dp),
    ) {
        OjoSnackbarHost(hostState = floorSnackbarHostState)
    }
    }
    }
}

/**
 * Keeps the active [InlineComposerCard] (including its bottom action bar and breathing margin)
 * smoothly revealed above the soft keyboard or bottom inset while IME rises, lines wrap,
 * or the emoji panel toggles, without fighting manual user scrolling.
 */
@Composable
private fun InlineComposerAutoRevealEffect(
    listState: LazyListState,
    activeTargetKey: Any?,
    contentChangeKey: Any?,
    listBoundsProvider: () -> WindowVerticalBounds?,
    composerBoundsProvider: () -> WindowVerticalBounds?,
    topOcclusionPxProvider: () -> Float,
    bottomMarginDp: Dp = 16.dp,
) {
    val density = LocalDensity.current
    val view = LocalView.current
    val imeInsets = WindowInsets.ime
    val navInsets = WindowInsets.navigationBars
    val latestContentKey by rememberUpdatedState(contentChangeKey)
    val latestListBoundsProvider by rememberUpdatedState(listBoundsProvider)
    val latestComposerBoundsProvider by rememberUpdatedState(composerBoundsProvider)
    val latestTopOcclusionProvider by rememberUpdatedState(topOcclusionPxProvider)

    var userPausedAutoReveal by remember(activeTargetKey) { mutableStateOf(false) }

    LaunchedEffect(listState, activeTargetKey) {
        if (activeTargetKey == null) return@LaunchedEffect
        listState.interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Start) {
                userPausedAutoReveal = true
            }
        }
    }

    LaunchedEffect(listState, activeTargetKey) {
        if (activeTargetKey == null) return@LaunchedEffect
        val marginPx = with(density) { bottomMarginDp.toPx() }
        val topBufferPx = with(density) { 8.dp.toPx() }
        val instantChaseThresholdPx = with(density) { 48.dp.toPx() }
        var lastImeBottomPx = imeInsets.getBottom(density)
        var lastContentKey: Any? = latestContentKey
        var lastComposerHeightPx = 0

        fun computeScrollDelta(): Float {
            val currentListBounds = latestListBoundsProvider() ?: return 0f
            val currentComposerBounds = latestComposerBoundsProvider() ?: return 0f
            if (currentComposerBounds.height <= 0f || !listState.canScrollForward) return 0f
            val currentImeBottom = imeInsets.getBottom(density)
            val currentNavBottom = navInsets.getBottom(density)
            val currentWindowHeight = (view.rootView?.height ?: view.height).toFloat()
            val currentOcclusionBottom = maxOf(currentImeBottom, currentNavBottom).toFloat()
            val currentUnobstructedBottom = if (currentWindowHeight > 0f) {
                (currentWindowHeight - currentOcclusionBottom).coerceAtLeast(currentListBounds.top)
            } else {
                (currentListBounds.bottom - currentOcclusionBottom).coerceAtLeast(currentListBounds.top)
            }
            val effectiveBottom = minOf(currentListBounds.bottom, currentUnobstructedBottom)
            val desiredBottom = effectiveBottom - marginPx
            val overflowBottom = currentComposerBounds.bottom - desiredBottom
            if (overflowBottom <= 2f) return 0f

            val safeTop = currentListBounds.top +
                latestTopOcclusionProvider().coerceAtLeast(0f) +
                topBufferPx
            val maxUpScroll = (currentComposerBounds.top - safeTop).coerceAtLeast(0f)
            return overflowBottom.coerceAtMost(maxUpScroll)
        }

        snapshotFlow {
            val listBounds = latestListBoundsProvider()
            val composerBounds = latestComposerBoundsProvider()
            val imeBottom = imeInsets.getBottom(density)
            val navBottom = navInsets.getBottom(density)
            val windowHeight = (view.rootView?.height ?: view.height).toFloat()
            val occlusionBottom = maxOf(imeBottom, navBottom).toFloat()
            if (listBounds == null || composerBounds == null || composerBounds.height <= 0f) {
                null
            } else {
                val unobstructedBottom = if (windowHeight > 0f) {
                    (windowHeight - occlusionBottom).coerceAtLeast(listBounds.top)
                } else {
                    (listBounds.bottom - occlusionBottom).coerceAtLeast(listBounds.top)
                }
                val effectiveViewportBottom = minOf(listBounds.bottom, unobstructedBottom)
                ComposerRevealTrigger(
                    imeBottomPx = imeBottom,
                    effectiveViewportBottomPx = effectiveViewportBottom.roundToInt(),
                    composerHeightPx = composerBounds.height.roundToInt(),
                    contentKey = latestContentKey,
                )
            }
        }
            .distinctUntilChanged()
            .collectLatest { trigger ->
                if (trigger == null) return@collectLatest
                val imeGrowing = trigger.imeBottomPx > lastImeBottomPx
                val contentChanged = trigger.contentKey != lastContentKey
                val composerGrew = trigger.composerHeightPx > lastComposerHeightPx + 2
                lastImeBottomPx = trigger.imeBottomPx
                lastContentKey = trigger.contentKey
                lastComposerHeightPx = trigger.composerHeightPx

                if (imeGrowing || contentChanged || composerGrew) {
                    userPausedAutoReveal = false
                }
                if (userPausedAutoReveal) return@collectLatest

                if (imeGrowing) {
                    // Chase 120Hz IME rise synchronously on the same frame without lag
                    val immediateDelta = computeScrollDelta()
                    if (immediateDelta > 2f) {
                        listState.scrollBy(immediateDelta)
                    }
                    // Final settle pass after contentPadding & layout finish updating
                    withFrameNanos { }
                    if (userPausedAutoReveal) return@collectLatest
                    val settleDelta = computeScrollDelta()
                    if (settleDelta > 2f) {
                        if (settleDelta <= instantChaseThresholdPx) {
                            listState.scrollBy(settleDelta)
                        } else {
                            listState.animateScrollBy(
                                value = settleDelta,
                                animationSpec = tween(
                                    durationMillis = 180,
                                    easing = FastOutSlowInEasing,
                                ),
                            )
                        }
                    }
                } else {
                    // Wait one frame for AnimatedVisibility / line wrap / emoji panel layout to settle
                    withFrameNanos { }
                    if (userPausedAutoReveal) return@collectLatest
                    val scrollDelta = computeScrollDelta()
                    if (scrollDelta > 2f) {
                        if (scrollDelta <= instantChaseThresholdPx) {
                            listState.scrollBy(scrollDelta)
                        } else {
                            listState.animateScrollBy(
                                value = scrollDelta,
                                animationSpec = tween(
                                    durationMillis = 180,
                                    easing = FastOutSlowInEasing,
                                ),
                            )
                        }
                    }
                }
            }
    }
}

private fun Modifier.ojoDualModeGestures(
    onShortClick: (() -> Unit)?,
    onLongClick: () -> Unit,
): Modifier = composed {
    val haptic = LocalHapticFeedback.current
    val latestShortClick by rememberUpdatedState(onShortClick)
    val latestLongClick by rememberUpdatedState(onLongClick)
    pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            var longTriggered = false
            val up = try {
                withTimeout(DUAL_MODE_LONG_PRESS_MS) {
                    waitForUpOrCancellation(PointerEventPass.Main)
                }
            } catch (_: PointerEventTimeoutCancellationException) {
                longTriggered = true
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                latestLongClick()
                null
            }
            if (longTriggered) {
                waitForUpOrCancellation(PointerEventPass.Main)?.consume()
            } else if (up != null) {
                up.consume()
                latestShortClick?.invoke()
            }
        }
    }
}

@Composable
private fun DetailLoadingRow(
    text: String,
    compact: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = if (compact) 16.dp else 28.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OjoDangoWaveLoadingIndicator(compact = compact)
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun DetailErrorRetryRow(
    message: String,
    onRetry: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 28.dp, horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(8.dp))
        TextButton(onClick = onRetry) {
            Text("点击重试")
        }
    }
}

@Composable
private fun DetailEmptyRow(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 36.dp, horizontal = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}
