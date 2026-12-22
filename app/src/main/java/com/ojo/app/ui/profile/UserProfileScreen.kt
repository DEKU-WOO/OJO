package com.ojo.app.ui.profile

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.db.model.MediaType
import com.ojo.app.data.db.model.PostMediaItem
import com.ojo.app.data.detail.DetailTab
import com.ojo.app.data.discover.DiscoverRepository
import com.ojo.app.data.discover.RelationType
import com.ojo.app.data.profile.FollowRelation
import com.ojo.app.data.profile.ProfileTimelineTab
import com.ojo.app.data.profile.UserProfileDetail
import com.ojo.app.ui.components.FeedPostItem
import com.ojo.app.ui.components.OjoDangoWaveLoadingIndicator
import com.ojo.app.ui.components.OjoDialogTokens
import com.ojo.app.ui.components.OjoSnackbarHost
import com.ojo.app.ui.components.OjoVerifiedBadge
import com.ojo.app.ui.components.rememberStableStatusBarHeight
import com.ojo.app.ui.components.stableStatusBarsPadding
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.exp

@Composable
fun UserProfileScreen(
    viewModel: UserProfileViewModel,
    discoverRepository: DiscoverRepository,
    onBack: () -> Unit,
    onOpenPost: (postId: String, initialTab: DetailTab) -> Unit,
    onOpenUserProfile: (uid: String) -> Unit,
    onOpenMyInteractions: () -> Unit,
    onGenerateLongImage: (PostEntity) -> Unit,
    onSearchUserPostsClick: (uid: String, screenName: String) -> Unit = { _, _ -> },
    onOpenRelations: (uid: String, screenName: String, initialType: RelationType) -> Unit = { _, _, _ -> },
    onOpenDirectMessage: (uid: String, screenName: String, avatarUrl: String) -> Unit = { _, _, _ -> },
    onOpenImageViewer: (images: List<PostMediaItem>, initialIndex: Int) -> Unit = { _, _ -> },
    onDownloadImage: (media: PostMediaItem) -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val listState = rememberLazyListState()

    val backgroundColor = MaterialTheme.colorScheme.background
    val statusBarTopDp = rememberStableStatusBarHeight()
    val topBarTotalPx = remember(density, statusBarTopDp) {
        with(density) { (statusBarTopDp + 56.dp).toPx() }
    }
    var extendedExpanded by remember(uiState.uid) { mutableStateOf(false) }
    var showGroupSheet by remember(uiState.uid) { mutableStateOf(false) }
    var showUnfollowConfirm by remember(uiState.uid) { mutableStateOf(false) }

    // Scroll collapse progress (0f expanded -> 1f collapsed into top bar)
    val collapseProgress by remember {
        derivedStateOf {
            when {
                listState.firstVisibleItemIndex > 0 -> 1f
                else -> (listState.firstVisibleItemScrollOffset / (topBarTotalPx * 1.45f)).coerceIn(0f, 1f)
            }
        }
    }

    // Pull-to-refresh state
    val maxPullOffsetPx = remember(density) { with(density) { 88.dp.toPx() } }
    val triggerThresholdPx = remember(density) { with(density) { 60.dp.toPx() } }
    var rawPullAccumulatorPx by remember { mutableFloatStateOf(0f) }
    var thresholdHapticFired by remember { mutableStateOf(false) }
    val pullOffsetAnimatable = remember { Animatable(0f) }

    val pullNestedScrollConnection = remember(listState, maxPullOffsetPx, triggerThresholdPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y < 0f && pullOffsetAnimatable.value > 0f) {
                    val newPull = (rawPullAccumulatorPx + available.y).coerceAtLeast(0f)
                    val consumedY = if (newPull == 0f) -pullOffsetAnimatable.value else available.y
                    rawPullAccumulatorPx = newPull
                    val damped = maxPullOffsetPx * (1f - exp((-newPull / (maxPullOffsetPx * 1.4f)).toDouble()).toFloat())
                    scope.launch { pullOffsetAnimatable.snapTo(damped) }
                    return Offset(0f, consumedY)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                val atTop = listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
                if (source == NestedScrollSource.UserInput && available.y > 0f && atTop && !uiState.isRefreshing) {
                    rawPullAccumulatorPx += available.y
                    val damped = maxPullOffsetPx *
                        (1f - exp((-rawPullAccumulatorPx / (maxPullOffsetPx * 1.4f)).toDouble()).toFloat())
                    if (damped >= triggerThresholdPx && !thresholdHapticFired) {
                        thresholdHapticFired = true
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    } else if (damped < triggerThresholdPx) {
                        thresholdHapticFired = false
                    }
                    scope.launch { pullOffsetAnimatable.snapTo(damped) }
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
                        viewModel.refresh()
                    }
                    pullOffsetAnimatable.animateTo(
                        targetValue = 0f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow,
                        ),
                    )
                    return available
                }
                return Velocity.Zero
            }
        }
    }

    fun showMessage(msg: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg)
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.toastEvents.collect { msg -> showMessage(msg) }
    }

    // Auto load next page when nearing bottom
    val activeBucket = uiState.activeBucket
    val shouldLoadMore by remember(uiState.activeTab, activeBucket.items.size, activeBucket.hasMore) {
        derivedStateOf {
            val info = listState.layoutInfo
            val total = info.totalItemsCount
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && last >= total - 3
        }
    }
    LaunchedEffect(shouldLoadMore, uiState.activeTab) {
        if (shouldLoadMore) {
            viewModel.loadMoreActiveTab()
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(backgroundColor)
            .nestedScroll(pullNestedScrollConnection),
        containerColor = backgroundColor,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = {
            OjoSnackbarHost(hostState = snackbarHostState)
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(backgroundColor),
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationY = pullOffsetAnimatable.value
                    }
                    .navigationBarsPadding(),
                contentPadding = PaddingValues(bottom = 32.dp),
            ) {
                item(key = "profile_header_${uiState.uid}") {
                    ProfileHeaderSection(
                        profile = uiState.profile,
                        isLoading = uiState.isLoadingProfile,
                        errorMessage = uiState.profileError,
                        isSelf = uiState.isSelf,
                        isUpdatingFollow = uiState.isUpdatingFollow,
                        collapseProgress = collapseProgress,
                        extendedExpanded = extendedExpanded,
                        onToggleExtended = { extendedExpanded = !extendedExpanded },
                        onFollowButtonClick = {
                            val current = uiState.profile ?: return@ProfileHeaderSection
                            if (current.following) {
                                showUnfollowConfirm = true
                            } else {
                                viewModel.toggleFollow(
                                    onFollowedSuccess = { showGroupSheet = true },
                                )
                            }
                        },
                        onFollowButtonLongClick = {
                            val current = uiState.profile ?: return@ProfileHeaderSection
                            if (current.following) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                showGroupSheet = true
                            }
                        },
                        onMessageClick = {
                            val current = uiState.profile
                            val targetUid = current?.uid?.ifBlank { uiState.uid } ?: uiState.uid
                            if (targetUid.isNotBlank()) {
                                onOpenDirectMessage(
                                    targetUid,
                                    current?.screenName.orEmpty(),
                                    current?.avatarUrl.orEmpty(),
                                )
                            } else {
                                showMessage("无法获取对方 UID")
                            }
                        },
                        onMyInteractionsClick = onOpenMyInteractions,
                        onOpenRelations = { type ->
                            val targetUid = uiState.profile?.uid?.ifBlank { uiState.uid } ?: uiState.uid
                            if (targetUid.isNotBlank()) {
                                onOpenRelations(targetUid, uiState.profile?.screenName.orEmpty(), type)
                            }
                        },
                        onAvatarClick = { avatarUrl ->
                            if (avatarUrl.isNotBlank()) {
                                val hdCandidate = avatarUrl
                                    .replace(Regex("""/orj(?:180|360|480)/"""), "/large/")
                                    .replace(Regex("""\.(?:180|100|50)(?=\.)"""), ".1080")
                                onOpenImageViewer(
                                    listOf(
                                        PostMediaItem(
                                            type = MediaType.IMAGE,
                                            thumbnailUrl = avatarUrl,
                                            bmiddleUrl = avatarUrl,
                                            largeUrl = hdCandidate.ifBlank { avatarUrl },
                                        ),
                                    ),
                                    0,
                                )
                            }
                        },
                        onRetryProfile = viewModel::loadInitial,
                    )
                }

                item(key = "profile_tabs_${uiState.uid}") {
                    ProfileTimelineTabBar(
                        activeTab = uiState.activeTab,
                        onSelectTab = viewModel::selectTab,
                    )
                }

                when {
                    activeBucket.isLoading && activeBucket.items.isEmpty() -> {
                        item(key = "profile_timeline_loading") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 48.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    OjoDangoWaveLoadingIndicator()
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Text(
                                        text = "正在加载动态…",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    activeBucket.errorMessage != null && activeBucket.items.isEmpty() -> {
                        item(key = "profile_timeline_error") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 48.dp, horizontal = 24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = activeBucket.errorMessage,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                TextButton(onClick = viewModel::retryActiveTab) {
                                    Text("点击重试")
                                }
                            }
                        }
                    }

                    activeBucket.items.isEmpty() && activeBucket.initialized -> {
                        item(key = "profile_timeline_empty") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 52.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = when (uiState.activeTab) {
                                        ProfileTimelineTab.ALL -> "暂无公开微博"
                                        ProfileTimelineTab.ORIGINAL -> "暂无原创微博"
                                        ProfileTimelineTab.MEDIA -> "暂无图文视频内容"
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    else -> {
                        items(
                            items = activeBucket.items,
                            key = { "u_${uiState.uid}_${uiState.activeTab.name}_${it.id}" },
                            contentType = { "post" },
                        ) { post ->
                            FeedPostItem(
                                post = post,
                                onPostClick = { onOpenPost(post.id, DetailTab.COMMENTS) },
                                onCommentClick = { onOpenPost(post.id, DetailTab.COMMENTS) },
                                onRepostClick = { onOpenPost(post.id, DetailTab.REPOSTS) },
                                onRetweetClick = { rt ->
                                    if (rt.id.isNotBlank()) onOpenPost(rt.id, DetailTab.COMMENTS)
                                },
                                onAuthorClick = { authorUid ->
                                    if (authorUid.isNotBlank() && authorUid != uiState.uid) {
                                        onOpenUserProfile(authorUid)
                                    }
                                },
                                onRetweetAuthorClick = { rtUid ->
                                    if (rtUid.isNotBlank() && rtUid != uiState.uid) {
                                        onOpenUserProfile(rtUid)
                                    }
                                },
                                onImageClick = onOpenImageViewer,
                                onDownloadImageClick = onDownloadImage,
                                onActionClick = ::showMessage,
                                onLikeClick = { viewModel.toggleLike(post) },
                                onFavoriteClick = { viewModel.toggleFavorite(post) },
                                onRequestLongText = {},
                                onFetchRetweetLongText = { rtId -> viewModel.fetchLongTextDirect(rtId) },
                                onMoreClick = { onGenerateLongImage(post) },
                            )
                        }

                        if (activeBucket.isLoadingMore) {
                            item(key = "profile_loading_more") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 18.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    OjoDangoWaveLoadingIndicator(compact = true)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "正在加载更多动态…",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Refresh indicator floating below top bar during pull / refresh
            if (uiState.isRefreshing || pullOffsetAnimatable.value > 8f) {
                val pullProgress = (pullOffsetAnimatable.value / triggerThresholdPx).coerceIn(0f, 1f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = statusBarTopDp + 60.dp)
                        .align(Alignment.TopCenter),
                    contentAlignment = Alignment.Center,
                ) {
                    if (uiState.isRefreshing) {
                        OjoDangoWaveLoadingIndicator(compact = true)
                    } else {
                        OjoDangoWaveLoadingIndicator(progress = pullProgress, compact = true)
                    }
                }
            }

            // Overlaid top bar that smoothly fades from transparent cover scrim to solid translucent purple surface
            val barBgColor by animateColorAsState(
                targetValue = backgroundColor.copy(alpha = collapseProgress * 0.94f),
                animationSpec = tween(durationMillis = 120),
                label = "profileTopBarBg",
            )
            val iconTint by animateColorAsState(
                targetValue = if (collapseProgress > 0.55f) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    Color.White
                },
                animationSpec = tween(durationMillis = 140),
                label = "profileTopBarTint",
            )
            val iconContainerBg = if (collapseProgress > 0.55f) {
                Color.Transparent
            } else {
                Color.Black.copy(alpha = 0.28f * (1f - collapseProgress).coerceIn(0f, 1f))
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .background(barBgColor)
                    .stableStatusBarsPadding(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(iconContainerBg),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回",
                            tint = iconTint,
                        )
                    }

                    Spacer(modifier = Modifier.width(10.dp))

                    Text(
                        text = uiState.profile?.screenName.orEmpty(),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .graphicsLayer {
                                alpha = ((collapseProgress - 0.45f) / 0.45f).coerceIn(0f, 1f)
                            },
                    )

                    IconButton(
                        onClick = {
                            val targetUid = uiState.profile?.uid?.ifBlank { uiState.uid } ?: uiState.uid
                            if (targetUid.isNotBlank()) {
                                onSearchUserPostsClick(targetUid, uiState.profile?.screenName.orEmpty())
                            }
                        },
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(iconContainerBg),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = "搜 TA 的微博",
                            tint = iconTint,
                        )
                    }
                }
            }
        }
    }

    val activeProfile = uiState.profile
    if (showUnfollowConfirm && activeProfile != null) {
        AlertDialog(
            onDismissRequest = { showUnfollowConfirm = false },
            shape = OjoDialogTokens.DialogShape,
            tonalElevation = OjoDialogTokens.DialogTonalElevation,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = { Text("确认取消关注？") },
            text = {
                Text(
                    text = "确定不再关注 @${activeProfile.screenName} 吗？",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showUnfollowConfirm = false
                        viewModel.toggleFollow()
                    },
                ) {
                    Text("取消关注")
                }
            },
            dismissButton = {
                TextButton(onClick = { showUnfollowConfirm = false }) {
                    Text("再想想")
                }
            },
        )
    }

    if (showGroupSheet && activeProfile != null) {
        RelationGroupSheet(
            targetUid = activeProfile.uid.ifBlank { uiState.uid },
            targetName = activeProfile.screenName,
            repository = discoverRepository,
            onDismiss = { showGroupSheet = false },
            onSaved = {
                showGroupSheet = false
                showMessage("已保存 @${activeProfile.screenName} 的分组设置")
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProfileHeaderSection(
    profile: UserProfileDetail?,
    isLoading: Boolean,
    errorMessage: String?,
    isSelf: Boolean,
    isUpdatingFollow: Boolean,
    collapseProgress: Float,
    extendedExpanded: Boolean,
    onToggleExtended: () -> Unit,
    onFollowButtonClick: () -> Unit,
    onFollowButtonLongClick: () -> Unit,
    onMessageClick: () -> Unit,
    onMyInteractionsClick: () -> Unit,
    onOpenRelations: (RelationType) -> Unit,
    onAvatarClick: (String) -> Unit,
    onRetryProfile: () -> Unit,
) {
    val backgroundColor = MaterialTheme.colorScheme.background
    val blurRadiusDp = (collapseProgress * 14f).dp
    val coverBlurModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && collapseProgress > 0.05f) {
        Modifier.blur(blurRadiusDp)
    } else {
        Modifier
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(backgroundColor)
            .animateContentSize(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            ),
    ) {
        // 16:9 narrow cover banner with dreamy purple fallback & top/bottom protective gradients
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clipToBounds(),
        ) {
            if (!profile?.coverUrl.isNullOrBlank()) {
                AsyncImage(
                    model = profile?.coverUrl,
                    contentDescription = "用户封面",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .then(coverBlurModifier)
                        .graphicsLayer {
                            val scale = 1f + collapseProgress * 0.08f
                            scaleX = scale
                            scaleY = scale
                            translationY = size.height * 0.16f * collapseProgress
                        },
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.linearGradient(
                                colors = listOf(
                                    Color(0xFF8B5CF6),
                                    Color(0xFFAF52DE),
                                    Color(0xFF6D28D9),
                                ),
                            ),
                        ),
                )
            }
            // Top subtle scrim for white back/search icons
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(84.dp)
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Black.copy(alpha = 0.36f), Color.Transparent),
                        ),
                    ),
            )
            // Soft bottom fade blending into page canvas while collapsing
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(backgroundColor.copy(alpha = (collapseProgress * 0.72f).coerceIn(0f, 0.72f))),
            )
        }

        // Overlapping avatar & right-aligned action buttons
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            val avatarUrl = profile?.avatarUrl.orEmpty()
            Box(
                modifier = Modifier
                    .offset(y = (-34).dp)
                    .size(76.dp)
                    .clip(CircleShape)
                    .background(backgroundColor)
                    .border(3.dp, backgroundColor, CircleShape)
                    .padding(3.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .then(
                        if (avatarUrl.isNotBlank()) {
                            Modifier.clickable { onAvatarClick(avatarUrl) }
                        } else {
                            Modifier
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (!profile?.avatarUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = profile?.avatarUrl,
                        contentDescription = profile?.screenName ?: "用户头像",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Text(
                        text = profile?.screenName?.firstOrNull()?.toString() ?: "眼",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }

            if (profile != null) {
                Row(
                    modifier = Modifier.padding(top = 10.dp, bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isSelf) {
                        OutlinedButton(
                            onClick = onMyInteractionsClick,
                            shape = RoundedCornerShape(20.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Text(
                                text = "我的互动",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    } else {
                        Surface(
                            shape = RoundedCornerShape(17.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier
                                .size(width = 40.dp, height = 34.dp)
                                .clip(RoundedCornerShape(17.dp))
                                .clickable(onClick = onMessageClick),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Outlined.ChatBubbleOutline,
                                    contentDescription = "私信",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }

                        val relation = profile.followRelation
                        val isFollowed = relation != FollowRelation.NOT_FOLLOWING
                        val pillContainerColor = if (isFollowed) {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        } else {
                            MaterialTheme.colorScheme.primary
                        }
                        val pillContentColor = if (isFollowed) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onPrimary
                        }
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = pillContainerColor,
                            modifier = Modifier
                                .height(34.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .combinedClickable(
                                    enabled = !isUpdatingFollow,
                                    onClick = onFollowButtonClick,
                                    onLongClick = if (isFollowed) onFollowButtonLongClick else null,
                                ),
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = if (isUpdatingFollow) "处理中…" else relation.label,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = pillContentColor,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Core identity, bio, IP location, stats, and expandable extended details
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .offset(y = (-22).dp)
                .padding(horizontal = 20.dp),
        ) {
            when {
                isLoading && profile == null -> {
                    Spacer(modifier = Modifier.height(6.dp))
                    OjoDangoWaveLoadingIndicator(compact = true)
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "正在加载用户资料…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                profile == null && errorMessage != null -> {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = onRetryProfile) {
                        Text("重新加载")
                    }
                }

                profile != null -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = profile.screenName,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (profile.verified) {
                            OjoVerifiedBadge(size = 16.dp)
                        }
                    }

                    if (profile.verified && profile.verifiedReason.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = profile.verifiedReason,
                            fontSize = 12.5.sp,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium,
                        )
                    }

                    if (profile.description.isNotBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = profile.description,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }

                    if (profile.ipLocation.isNotBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.LocationOn,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = "IP 属地：${profile.ipLocation}",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        ProfileMetric(
                            count = profile.followingCount,
                            label = "关注",
                            onClick = { onOpenRelations(RelationType.FOLLOWING) },
                        )
                        ProfileMetric(
                            count = profile.followersCount,
                            label = "粉丝",
                            onClick = { onOpenRelations(RelationType.FOLLOWERS) },
                        )
                        ProfileMetric(count = profile.statusesCount, label = "微博")
                    }

                    if (profile.hasExtendedInfo) {
                        Spacer(modifier = Modifier.height(10.dp))
                        val arrowRotation by animateFloatAsState(
                            targetValue = if (extendedExpanded) 180f else 0f,
                            animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
                            label = "profileExtendedArrow",
                        )
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = onToggleExtended)
                                .padding(vertical = 4.dp, horizontal = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (extendedExpanded) "收起更多资料" else "展开更多资料",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .size(16.dp)
                                    .rotate(arrowRotation),
                            )
                        }

                        AnimatedVisibility(
                            visible = extendedExpanded,
                            enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                            exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 6.dp),
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(7.dp),
                                ) {
                                    profile.extendedFields.forEach { (label, value) ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            Text(
                                                text = label,
                                                fontSize = 12.5.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.width(64.dp),
                                            )
                                            Text(
                                                text = value,
                                                fontSize = 12.5.sp,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProfileMetric(
    count: Long,
    label: String,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier = if (onClick != null) {
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onClick)
                .padding(horizontal = 2.dp, vertical = 2.dp)
        } else {
            Modifier
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = formatProfileMetric(count),
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = label,
            fontSize = 12.5.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun formatProfileMetric(value: Long): String = when {
    value >= 100_000_000L -> String.format(Locale.US, "%.1f亿", value / 100_000_000.0)
    value >= 10_000L -> String.format(Locale.US, "%.1f万", value / 10_000.0)
    else -> value.toString()
}

@Composable
private fun ProfileTimelineTabBar(
    activeTab: ProfileTimelineTab,
    onSelectTab: (ProfileTimelineTab) -> Unit,
) {
    val accentColor = MaterialTheme.colorScheme.primary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ProfileTimelineTab.entries.forEach { tab ->
            val selected = tab == activeTab
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onSelectTab(tab) }
                    .padding(horizontal = 4.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = tab.label,
                    fontSize = 14.5.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Box(
                    modifier = Modifier
                        .width(if (selected) 24.dp else 0.dp)
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (selected) accentColor else Color.Transparent)
                        .animateContentSize(
                            animationSpec = spring(
                                dampingRatio = 0.85f,
                                stiffness = 420f,
                            ),
                        ),
                )
            }
        }
    }
}
