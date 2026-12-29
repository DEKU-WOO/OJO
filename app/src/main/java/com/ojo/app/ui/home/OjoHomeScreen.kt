package com.ojo.app.ui.home

import android.app.Activity
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.FilterAlt
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.ojo.app.data.ai.AiChatEngine
import com.ojo.app.data.ai.AiEngineMode
import com.ojo.app.data.ai.AiHealthChecker
import com.ojo.app.data.ai.AiMediaPreprocessor
import com.ojo.app.data.ai.AiPostContextBuilder
import com.ojo.app.data.ai.AiPreferencesRepository
import com.ojo.app.data.ai.AiPreferencesState
import com.ojo.app.data.ai.SystemAiDispatcherRegistry
import com.ojo.app.data.backup.BackupRepository
import com.ojo.app.data.cache.AutoCleanDays
import com.ojo.app.data.cache.CacheConfig
import com.ojo.app.data.cache.MediaDiskCacheLimit
import com.ojo.app.data.cache.TimelineMaxCount
import com.ojo.app.data.db.entity.BlockRuleEntity
import com.ojo.app.data.db.entity.BlockRuleType
import com.ojo.app.data.db.entity.FeedGroupEntity
import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.db.model.MediaType
import com.ojo.app.data.db.model.PostMediaItem
import com.ojo.app.data.db.model.RetweetedPostPayload
import com.ojo.app.data.detail.CommentSortMode
import com.ojo.app.data.detail.DetailTab
import com.ojo.app.data.detail.PostDetailRepository
import com.ojo.app.data.detail.WeiboCommentItem
import com.ojo.app.data.discover.DiscoverRepository
import com.ojo.app.data.discover.HotSearchCategory
import com.ojo.app.data.discover.RelationType
import com.ojo.app.data.emoji.WeiboEmojiRepository
import com.ojo.app.data.feed.FeedRepository
import com.ojo.app.data.media.FeedImageQualityPolicy
import com.ojo.app.data.media.LocalPreferBmiddleFeedImages
import com.ojo.app.data.media.MediaQualityConfig
import com.ojo.app.data.media.MediaQualityManager
import com.ojo.app.data.media.MediaSaveResult
import com.ojo.app.data.media.OjoMediaSaveManager
import com.ojo.app.data.media.OjoNetworkType
import com.ojo.app.data.media.OjoPlayerPool
import com.ojo.app.data.media.VideoAutoPlayPolicy
import com.ojo.app.data.media.VideoQualityPolicy
import com.ojo.app.data.message.MessageBannerEvent
import com.ojo.app.data.message.MessageCategory
import com.ojo.app.data.message.MessagePollingManager
import com.ojo.app.data.message.MessageRepository
import com.ojo.app.data.message.MessageUnreadSummary
import com.ojo.app.data.network.PostChangeBus
import com.ojo.app.data.preferences.FeedPreferencesRepository
import com.ojo.app.data.preferences.ThemeMode
import com.ojo.app.data.profile.UserProfileRepository
import com.ojo.app.data.session.WeiboSession
import com.ojo.app.data.update.AppUpdateManager
import com.ojo.app.data.update.ReleaseInfo
import com.ojo.app.data.update.UpdateConfig
import com.ojo.app.data.update.UpdateMirrorOption
import com.ojo.app.diagnostics.OjoAppLogger
import com.ojo.app.ui.components.AppUpdateDialog
import com.ojo.app.ui.components.FeedGapItem
import com.ojo.app.ui.ai.AiAssistantBottomSheet
import com.ojo.app.ui.ai.AiQuickCommentSheet
import com.ojo.app.ui.ai.AiSheetSession
import com.ojo.app.ui.ai.DetailCommentPrefillRequest
import com.ojo.app.ui.ai.LocalAiEnabled
import com.ojo.app.ui.ai.LocalAiPostTrigger
import com.ojo.app.ui.ai.LocalAiSelectionAskTrigger
import com.ojo.app.ui.components.FeedPostItem
import com.ojo.app.ui.components.LocalOnOpenWebUrl
import com.ojo.app.ui.components.LocalOnTopicClick
import com.ojo.app.ui.components.LocalWeiboEmojiState
import com.ojo.app.ui.components.LongImageShareSheet
import com.ojo.app.ui.components.OjoDangoWaveLoadingIndicator
import com.ojo.app.ui.components.OjoDialogTokens
import com.ojo.app.ui.components.OjoSnackbarHost
import com.ojo.app.ui.components.OjoDrawerContent
import com.ojo.app.ui.components.OjoModalBottomSheet
import com.ojo.app.ui.components.OjoParallaxDrawerLayout
import com.ojo.app.ui.components.OjoStatusBarScrim
import com.ojo.app.ui.components.isolateHorizontalScroll
import com.ojo.app.ui.components.rememberOjoParallaxDrawerState
import com.ojo.app.ui.components.rememberStableStatusBarHeight
import com.ojo.app.ui.components.smoothScrollToTop
import com.ojo.app.ui.components.stableStatusBarsPadding
import com.ojo.app.ui.detail.PostDetailScreen
import com.ojo.app.ui.detail.PostDetailViewModel
import com.ojo.app.ui.discover.DiscoverHeaderBar
import com.ojo.app.ui.discover.DiscoverScreen
import com.ojo.app.ui.discover.DiscoverUiStateHolder
import com.ojo.app.ui.interactions.MyInteractionsScreen
import com.ojo.app.ui.media.FullscreenImageViewer
import com.ojo.app.ui.media.FullscreenVideoPlayer
import com.ojo.app.ui.media.ImageViewerRequest
import com.ojo.app.ui.media.LocalActiveInlineVideoPostId
import com.ojo.app.ui.media.LocalFullscreenVideoActive
import com.ojo.app.ui.media.LocalDefaultPlaybackSpeed
import com.ojo.app.ui.media.LocalMediaQualityConfig
import com.ojo.app.ui.media.LocalOjoNetworkType
import com.ojo.app.ui.media.LocalOnDownloadVideo
import com.ojo.app.ui.media.LocalOnOpenFullscreenVideo
import com.ojo.app.ui.media.VideoPlayerRequest
import com.ojo.app.ui.message.DirectMessageScreen
import com.ojo.app.ui.message.MessageScreen
import com.ojo.app.ui.message.MessageUiStateHolder
import com.ojo.app.ui.message.UnreadCountBadge
import com.ojo.app.ui.profile.RelationListScreen
import com.ojo.app.ui.profile.UserProfileScreen
import com.ojo.app.ui.profile.UserProfileViewModel
import com.ojo.app.ui.search.SearchMode
import com.ojo.app.ui.search.SearchScreen
import com.ojo.app.ui.settings.OjoSettingsScreen
import com.ojo.app.ui.theme.OjoMotion
import com.ojo.app.ui.web.InAppWebViewScreen
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.exp

private val HomeMediaJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
}

private enum class RefreshRelayPhase {
    IDLE,
    PULLING,
    REFRESHING,
    INDICATOR_EXITING,
    CAPSULE_VISIBLE,
}

private enum class HomeNavTab(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
) {
    FEED("关注", Icons.Rounded.Home, Icons.Outlined.Home),
    DISCOVER("发现", Icons.Rounded.Explore, Icons.Outlined.Explore),
    MESSAGES("消息", Icons.Rounded.Notifications, Icons.Outlined.Notifications),
}

private const val FEED_PAGER_SETTLE_DEBOUNCE_MS = 140L
private const val FEED_GROUP_SWITCH_REFRESH_COOLDOWN_MS = 30_000L

private data class PendingAnchorCompensation(
    val groupId: String,
    val anchorPostId: String,
    val anchorScrollOffset: Int,
)

private sealed interface HomeSubRoute {
    data class Detail(
        val postId: String,
        val initialTab: DetailTab = DetailTab.COMMENTS,
    ) : HomeSubRoute

    data class Profile(
        val uid: String,
    ) : HomeSubRoute

    data class Search(
        val mode: SearchMode,
    ) : HomeSubRoute

    data class Relations(
        val uid: String,
        val screenName: String,
        val initialType: RelationType,
    ) : HomeSubRoute

    data class DirectMessage(
        val peerUid: String,
        val peerName: String,
        val peerAvatarUrl: String = "",
    ) : HomeSubRoute
}

private data class NavStackEntry(
    val id: Long,
    val route: HomeSubRoute,
)

private fun HomeSubRoute.logLabel(): String = when (this) {
    is HomeSubRoute.Detail -> "detail(${postId})"
    is HomeSubRoute.Profile -> "profile(${uid})"
    is HomeSubRoute.Search -> when (val m = mode) {
        SearchMode.FreeSearch -> "search(free)"
        is SearchMode.Topic -> "topic(#${m.cleanTopic}#)"
        is SearchMode.UserPosts -> "searchUser(${m.uid})"
    }
    is HomeSubRoute.Relations -> "relations(${uid},${initialType.name})"
    is HomeSubRoute.DirectMessage -> "dm(${peerUid})"
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun OjoHomeScreen(
    session: WeiboSession,
    feedRepository: FeedRepository,
    postDetailRepository: PostDetailRepository,
    userProfileRepository: UserProfileRepository,
    discoverRepository: DiscoverRepository,
    messageRepository: MessageRepository,
    messagePollingManager: MessagePollingManager,
    backupRepository: BackupRepository,
    okHttpClient: OkHttpClient,
    postChangeBus: PostChangeBus,
    feedPreferences: FeedPreferencesRepository,
    themeMode: ThemeMode,
    useDynamicColor: Boolean,
    hapticsEnabled: Boolean,
    mediaQualityConfig: MediaQualityConfig,
    currentNetworkType: OjoNetworkType,
    cacheConfig: CacheConfig,
    updateConfig: UpdateConfig,
    aiPreferencesState: AiPreferencesState,
    aiPreferences: AiPreferencesRepository,
    aiHealthChecker: AiHealthChecker,
    aiChatEngine: AiChatEngine,
    updateManager: AppUpdateManager,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onSetUseDynamicColor: (Boolean) -> Unit,
    onSetHapticsEnabled: (Boolean) -> Unit,
    onSelectFeedImageQuality: (FeedImageQualityPolicy) -> Unit,
    onSelectVideoQuality: (VideoQualityPolicy) -> Unit,
    onSelectVideoAutoPlay: (VideoAutoPlayPolicy) -> Unit,
    onSelectDefaultPlaybackSpeed: (Float) -> Unit,
    onSelectAutoCleanDays: (AutoCleanDays) -> Unit,
    onSelectTimelineMaxCount: (TimelineMaxCount) -> Unit,
    onSelectMediaDiskCacheLimit: (MediaDiskCacheLimit) -> Unit,
    onSetAutoCheckUpdate: (Boolean) -> Unit,
    onSetUseMirror: (Boolean) -> Unit,
    onSetSelectedMirror: (UpdateMirrorOption) -> Unit,
    onSetCustomMirrorPrefix: (String) -> Unit,
    onSetAiEnabled: (Boolean) -> Unit,
    onSetAiEngineMode: (AiEngineMode) -> Unit,
    onSetAiIncludeTopComments: (Boolean) -> Unit,
    onFullscreenSystemBarStateChange: (active: Boolean, barsHidden: Boolean) -> Unit = { _, _ -> },
    onSignOutSafely: () -> Unit,
) {
    val drawerState = rememberOjoParallaxDrawerState()
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val messageUnreadSummary by messagePollingManager.unreadSummary.collectAsStateWithLifecycle()
    val weiboEmojiState by WeiboEmojiRepository.state.collectAsStateWithLifecycle()
    LaunchedEffect(session.userProfile.uid) {
        WeiboEmojiRepository.refreshIfNeeded()
    }
    var activeMessageBanner by remember { mutableStateOf<MessageBannerEvent?>(null) }
    var requestedMessageTab by remember { mutableStateOf<MessageCategory?>(null) }

    // Home-scoped persistent state holders (survive sub-route push/pop and bottom-bar tab switches)
    val discoverStateHolder = remember { DiscoverUiStateHolder() }
    val messageStateHolder = remember { MessageUiStateHolder() }

    // Bind foreground lightweight message polling strictly to authenticated Home lifecycle
    DisposableEffect(lifecycleOwner, messagePollingManager) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> messagePollingManager.onForegroundResume()
                Lifecycle.Event.ON_STOP -> messagePollingManager.onBackgroundStop()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            messagePollingManager.onForegroundResume()
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            messagePollingManager.onBackgroundStop()
        }
    }

    // Listen to single merged highest-priority floating message banner events
    LaunchedEffect(messagePollingManager) {
        messagePollingManager.bannerEvents.collect { event ->
            activeMessageBanner = event
        }
    }

    // Auto-dismiss floating message banner after 3 seconds
    LaunchedEffect(activeMessageBanner?.id) {
        val currentBanner = activeMessageBanner ?: return@LaunchedEffect
        delay(3_000L)
        if (activeMessageBanner?.id == currentBanner.id) {
            activeMessageBanner = null
        }
    }

    var showSettings by rememberSaveable { mutableStateOf(false) }
    var requestedSettingsRoute by remember { mutableStateOf<String?>(null) }
    var activeAiSession by remember { mutableStateOf<AiSheetSession?>(null) }
    var nextAiSessionId by remember { mutableLongStateOf(1L) }
    var pendingDetailCommentPrefill by remember { mutableStateOf<DetailCommentPrefillRequest?>(null) }
    var quickCommentRequest by remember { mutableStateOf<Pair<PostEntity, String>?>(null) }
    var isSubmittingQuickComment by remember { mutableStateOf(false) }
    var activeInteractionsTab by rememberSaveable { mutableStateOf<Int?>(null) }
    var navStack by remember { mutableStateOf<List<NavStackEntry>>(emptyList()) }
    val latestNavStack by rememberUpdatedState(navStack)
    var nextRouteId by remember { mutableLongStateOf(1L) }
    var lastTopicPushAtMs by remember { mutableLongStateOf(0L) }

    val pushRoute: (HomeSubRoute, String) -> Unit = remember {
        { route, reason ->
            val now = SystemClock.elapsedRealtime()
            val current = latestNavStack
            if (route is HomeSubRoute.Detail && now - lastTopicPushAtMs < 320L) {
                OjoAppLogger.i(
                    "Route",
                    "ignore detail push within topic-tap guard reason=$reason target=${route.logLabel()} depth=${current.size}",
                )
            } else {
                val topRoute = current.lastOrNull()?.route
                val isDuplicateTopic = route is HomeSubRoute.Search &&
                    route.mode is SearchMode.Topic &&
                    topRoute is HomeSubRoute.Search &&
                    topRoute.mode is SearchMode.Topic &&
                    topRoute.mode.cleanTopic == route.mode.cleanTopic
                if (!isDuplicateTopic) {
                    if (route is HomeSubRoute.Search && route.mode is SearchMode.Topic) {
                        lastTopicPushAtMs = now
                    }
                    val entry = NavStackEntry(id = nextRouteId++, route = route)
                    val updated = current + entry
                    navStack = updated
                    OjoAppLogger.i(
                        "Route",
                        "push ${route.logLabel()} id=${entry.id} reason=$reason depth=${updated.size}",
                    )
                }
            }
        }
    }

    val popRoute: (String) -> Unit = remember {
        { reason ->
            val current = latestNavStack
            if (current.isNotEmpty()) {
                val removed = current.last()
                val updated = current.dropLast(1)
                navStack = updated
                OjoAppLogger.i(
                    "Route",
                    "pop ${removed.route.logLabel()} id=${removed.id} reason=$reason depth=${updated.size}",
                )
            }
        }
    }

    var shareLongImagePost by remember { mutableStateOf<PostEntity?>(null) }
    var activeImageViewer by remember { mutableStateOf<ImageViewerRequest?>(null) }
    var activeVideoPlayer by remember { mutableStateOf<VideoPlayerRequest?>(null) }
    var activeInlineVideoPostId by remember { mutableStateOf<String?>(null) }
    // Unified back interception for sub-route stack & My Interactions overlay (zero dead zone)
    BackHandler(
        enabled = (navStack.isNotEmpty() || activeInteractionsTab != null) &&
            !showSettings &&
            shareLongImagePost == null &&
            activeImageViewer == null &&
            activeVideoPlayer == null,
    ) {
        if (navStack.isNotEmpty()) {
            popRoute("system_back")
        } else {
            activeInteractionsTab = null
        }
    }
    var selectedTabIndex by rememberSaveable { mutableIntStateOf(0) }
    val latestSelectedTabIndex by rememberUpdatedState(selectedTabIndex)
    var lastBottomTabTapTimeMs by remember { mutableLongStateOf(0L) }
    var discoverDoubleTapTick by remember { mutableIntStateOf(0) }
    var discoverReselectCategoryTick by remember { mutableIntStateOf(0) }
    var messageDoubleTapTick by remember { mutableIntStateOf(0) }
    var selectedGroupId by rememberSaveable { mutableStateOf(PostEntity.GROUP_ALL_FOLLOWING) }
    var initialGroupLoaded by remember { mutableStateOf(false) }
    var initialGroupBarScrolled by remember { mutableStateOf(false) }

    var isRefreshing by remember { mutableStateOf(false) }
    var isLoadingMore by remember { mutableStateOf(false) }
    var loadingGapId by remember { mutableStateOf<String?>(null) }
    var refreshBannerText by remember { mutableStateOf<String?>(null) }
    var pendingCompensation by remember { mutableStateOf<PendingAnchorCompensation?>(null) }
    var pendingSwitchAutoRefreshGroupId by remember { mutableStateOf<String?>(null) }
    var isSyncingFeedPagerToGroups by remember { mutableStateOf(false) }
    val restoredAnchorGroups = remember { mutableStateMapOf<String, Boolean>() }
    val groupLastRefreshedAtMs = remember { mutableMapOf<String, Long>() }
    val feedGroupListStates = remember { mutableMapOf<String, LazyListState>() }
    fun feedListStateFor(groupId: String): LazyListState =
        feedGroupListStates.getOrPut(groupId) { LazyListState() }

    // Custom pull-to-refresh + symmetric relay state machine
    var relayPhase by remember { mutableStateOf(RefreshRelayPhase.IDLE) }
    var rawPullAccumulatorPx by remember { mutableFloatStateOf(0f) }
    var thresholdHapticFired by remember { mutableStateOf(false) }
    val pullOffsetAnimatable = remember { Animatable(0f) }
    val indicatorSlideAnimatable = remember { Animatable(0f) }
    val capsuleSlideAnimatable = remember { Animatable(0f) }
    val capsuleAlphaAnimatable = remember { Animatable(0f) }
    var relayAnimationJob by remember { mutableStateOf<Job?>(null) }

    val maxPullOffsetPx = remember(density) { with(density) { 96.dp.toPx() } }
    val triggerThresholdPx = remember(density) { with(density) { 64.dp.toPx() } }
    val indicatorHiddenOffsetPx = remember(density) { with(density) { -64.dp.toPx() } }
    val capsuleHiddenOffsetPx = remember(density) { with(density) { -56.dp.toPx() } }

    LaunchedEffect(indicatorHiddenOffsetPx, capsuleHiddenOffsetPx) {
        if (relayPhase == RefreshRelayPhase.IDLE) {
            indicatorSlideAnimatable.snapTo(indicatorHiddenOffsetPx)
            capsuleSlideAnimatable.snapTo(capsuleHiddenOffsetPx)
            capsuleAlphaAnimatable.snapTo(0f)
        }
    }

    var moreSheetPost by remember { mutableStateOf<PostEntity?>(null) }
    var showKeywordBlockDialog by remember { mutableStateOf(false) }
    var keywordBlockInput by remember { mutableStateOf("") }
    var startupUpdateRelease by remember { mutableStateOf<ReleaseInfo?>(null) }
    var startupUpdateChecked by rememberSaveable { mutableStateOf(false) }

    val groupListState = rememberLazyListState()

    val feedGroups by feedRepository.observeFeedGroups().collectAsStateWithLifecycle(
        initialValue = emptyList(),
    )
    val effectiveGroups = remember(feedGroups) {
        if (feedGroups.isEmpty()) listOf(FeedGroupEntity.defaultAllGroup()) else feedGroups
    }

    val feedPagerState = rememberPagerState(
        initialPage = 0,
        pageCount = { effectiveGroups.size },
    )
    val discoverPagerState = rememberPagerState(
        initialPage = HotSearchCategory.entries.indexOf(discoverStateHolder.activeCategory).coerceAtLeast(0),
        pageCount = { HotSearchCategory.entries.size },
    )
    val messagePagerState = rememberPagerState(
        initialPage = messageStateHolder.currentTabIndex.coerceIn(0, MessageCategory.entries.lastIndex),
        pageCount = { MessageCategory.entries.size },
    )

    val activeFeedListState = feedListStateFor(selectedGroupId)
    val posts by remember(selectedGroupId) {
        feedRepository.observeGroupFeed(selectedGroupId)
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val latestPosts by rememberUpdatedState(posts)

    // Unified collapsible top header (status bar space + CenterAlignedTopAppBar + FeedGroupBar / DiscoverHeaderBar)
    var headerHeightPx by remember { mutableFloatStateOf(0f) }
    var headerOffsetPx by remember { mutableFloatStateOf(0f) }

    // Bottom navigation hide-on-scroll state
    var bottomBarVisible by remember { mutableStateOf(true) }
    var bottomBarHeightPx by remember { mutableFloatStateOf(0f) }

    fun launchSwitchGroupAnchoredRefresh(
        targetGroup: String,
        anchorPostId: String?,
        anchorOffset: Int,
    ) {
        relayAnimationJob?.cancel()
        relayAnimationJob = scope.launch {
            isRefreshing = true
            OjoAppLogger.i("Feed", "触发刷新 groupId=$targetGroup, reason=group_switch")
            val outcome = runCatching { feedRepository.refreshGroupFeed(targetGroup) }
            isRefreshing = false
            if (outcome.isSuccess) {
                groupLastRefreshedAtMs[targetGroup] = SystemClock.elapsedRealtime()
            }
            if (selectedGroupId != targetGroup) return@launch

            var bannerMessage: String? = null
            outcome.onSuccess { result ->
                if (result.newInsertedCount > 0 && anchorPostId != null) {
                    pendingCompensation = PendingAnchorCompensation(
                        groupId = targetGroup,
                        anchorPostId = anchorPostId,
                        anchorScrollOffset = anchorOffset,
                    )
                }
                bannerMessage = if (result.newInsertedCount > 0) {
                    "↑ 获取了 ${result.newInsertedCount} 条新微博"
                } else {
                    "已是最新关注动态"
                }
            }.onFailure { t ->
                OjoAppLogger.w("Feed", "切分组自动刷新失败($targetGroup): ${t.message}")
            }

            if (bannerMessage != null && selectedGroupId == targetGroup) {
                refreshBannerText = bannerMessage
                relayPhase = RefreshRelayPhase.CAPSULE_VISIBLE
                capsuleSlideAnimatable.snapTo(capsuleHiddenOffsetPx)
                capsuleAlphaAnimatable.snapTo(0f)
                launch {
                    capsuleAlphaAnimatable.animateTo(1f, OjoMotion.microEnterFadeSpec())
                }
                capsuleSlideAnimatable.animateTo(
                    targetValue = 0f,
                    animationSpec = OjoMotion.microEnterFloatSpec(),
                )
                delay(2_000L)
                launch {
                    capsuleAlphaAnimatable.animateTo(0f, OjoMotion.microExitFadeSpec())
                }
                capsuleSlideAnimatable.animateTo(
                    targetValue = capsuleHiddenOffsetPx,
                    animationSpec = OjoMotion.microExitFloatSpec(),
                )
                refreshBannerText = null
                relayPhase = RefreshRelayPhase.IDLE
            }
        }
    }

    fun commitSwitchFeedGroup(targetGroup: FeedGroupEntity) {
        if (targetGroup.gid == selectedGroupId) return
        val previousGroupId = selectedGroupId
        val previousListState = feedListStateFor(previousGroupId)
        val currentVisiblePosts = latestPosts
        val topIndex = previousListState.firstVisibleItemIndex
        val topOffset = previousListState.firstVisibleItemScrollOffset
        val oldAnchorPost = currentVisiblePosts
            .drop(topIndex)
            .firstOrNull { !it.isGapMarker }

        // Cancel any in-flight refresh/capsule relay from previous group
        relayAnimationJob?.cancel()
        isRefreshing = false
        refreshBannerText = null
        relayPhase = RefreshRelayPhase.IDLE
        pendingCompensation = null

        val nowMs = SystemClock.elapsedRealtime()
        val lastRefreshed = groupLastRefreshedAtMs[targetGroup.gid] ?: 0L
        val withinCooldown = lastRefreshed > 0L &&
            (nowMs - lastRefreshed) < FEED_GROUP_SWITCH_REFRESH_COOLDOWN_MS
        pendingSwitchAutoRefreshGroupId = if (withinCooldown) {
            OjoAppLogger.d(
                "Feed",
                "分组(${targetGroup.gid})处于 30s 刷新冷却期内(${(nowMs - lastRefreshed) / 1000L}s)，仅恢复本地缓存与阅读锚点",
            )
            null
        } else {
            targetGroup.gid
        }

        selectedGroupId = targetGroup.gid
        headerOffsetPx = 0f
        bottomBarVisible = true
        scope.launch {
            if (oldAnchorPost != null) {
                feedRepository.saveReadingAnchor(
                    groupId = previousGroupId,
                    anchorPostId = oldAnchorPost.id,
                    firstVisibleItemIndex = topIndex,
                    firstVisibleItemScrollOffset = topOffset,
                )
            }
            indicatorSlideAnimatable.snapTo(indicatorHiddenOffsetPx)
            capsuleSlideAnimatable.snapTo(capsuleHiddenOffsetPx)
            capsuleAlphaAnimatable.snapTo(0f)
            feedPreferences.setLastSelectedGroupId(targetGroup.gid)
        }
    }

    // Restore persisted lastSelectedGroupId once on startup, falling back safely to visibleGroups.first()
    LaunchedEffect(Unit) {
        feedRepository.ensureDefaultGroup()
        val visible = feedRepository.getVisibleFeedGroups()
        val savedGroupId = runCatching { feedPreferences.getLastSelectedGroupId() }
            .getOrDefault(PostEntity.GROUP_ALL_FOLLOWING)
        val resolvedGroupId = when {
            visible.any { it.gid == savedGroupId } -> savedGroupId
            visible.isNotEmpty() -> visible.first().gid
            else -> PostEntity.GROUP_ALL_FOLLOWING
        }
        selectedGroupId = resolvedGroupId
        if (resolvedGroupId != savedGroupId) {
            feedPreferences.setLastSelectedGroupId(resolvedGroupId)
        }
        initialGroupLoaded = true
        OjoAppLogger.d("FeedGroup", "启动选定关注分组: $resolvedGroupId (saved=$savedGroupId)")
    }

    // Safe fallback to visibleGroups.first() & pager re-alignment whenever groups change (hide/delete/reorder)
    LaunchedEffect(initialGroupLoaded, feedGroups) {
        if (!initialGroupLoaded || feedGroups.isEmpty()) return@LaunchedEffect
        val selectedIndex = feedGroups.indexOfFirst { it.gid == selectedGroupId }
        if (selectedIndex < 0) {
            val fallback = feedGroups.first()
            OjoAppLogger.i(
                "FeedGroup",
                "上次选中的分组($selectedGroupId)已隐藏或不存在，安全回退至首位可见分组: ${fallback.title}(${fallback.gid})",
            )
            isSyncingFeedPagerToGroups = true
            try {
                selectedGroupId = fallback.gid
                feedPreferences.setLastSelectedGroupId(fallback.gid)
                if (feedPagerState.currentPage != 0) {
                    feedPagerState.scrollToPage(0)
                }
                groupListState.scrollToItem(0)
            } finally {
                isSyncingFeedPagerToGroups = false
            }
        } else {
            if (!feedPagerState.isScrollInProgress && feedPagerState.currentPage != selectedIndex) {
                isSyncingFeedPagerToGroups = true
                try {
                    feedPagerState.scrollToPage(selectedIndex)
                } finally {
                    isSyncingFeedPagerToGroups = false
                }
            }
            if (!initialGroupBarScrolled) {
                initialGroupBarScrolled = true
                val visibleInfo = groupListState.layoutInfo
                val targetItem = visibleInfo.visibleItemsInfo.firstOrNull { it.index == selectedIndex }
                val isFullyVisible = targetItem != null &&
                    targetItem.offset >= visibleInfo.viewportStartOffset &&
                    (targetItem.offset + targetItem.size) <= visibleInfo.viewportEndOffset
                if (!isFullyVisible) {
                    groupListState.scrollToItem(selectedIndex)
                }
            }
        }
    }

    // Auto-reveal top group pill whenever user swipes or taps to another page
    LaunchedEffect(initialGroupLoaded, feedPagerState.currentPage, effectiveGroups.size) {
        if (!initialGroupLoaded || effectiveGroups.isEmpty()) return@LaunchedEffect
        val idx = feedPagerState.currentPage.coerceIn(0, effectiveGroups.lastIndex)
        val layoutInfo = groupListState.layoutInfo
        val itemInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.index == idx }
        val fullyVisible = itemInfo != null &&
            itemInfo.offset >= layoutInfo.viewportStartOffset &&
            (itemInfo.offset + itemInfo.size) <= layoutInfo.viewportEndOffset
        if (!fullyVisible) {
            groupListState.animateScrollToItem(idx)
        }
    }

    // Commit group switch only after HorizontalPager settles + light debounce (no requests while swiping past tabs)
    LaunchedEffect(initialGroupLoaded, effectiveGroups) {
        if (!initialGroupLoaded || effectiveGroups.isEmpty()) return@LaunchedEffect
        snapshotFlow { feedPagerState.settledPage to feedPagerState.isScrollInProgress }
            .distinctUntilChanged()
            .collect { (settledIdx, scrolling) ->
                if (scrolling || isSyncingFeedPagerToGroups) return@collect
                val targetGroup = effectiveGroups.getOrNull(settledIdx) ?: return@collect
                if (targetGroup.gid == selectedGroupId) return@collect

                delay(FEED_PAGER_SETTLE_DEBOUNCE_MS)
                if (feedPagerState.isScrollInProgress ||
                    isSyncingFeedPagerToGroups ||
                    feedPagerState.settledPage != settledIdx
                ) {
                    return@collect
                }
                val confirmedGroup = effectiveGroups.getOrNull(settledIdx) ?: return@collect
                if (confirmedGroup.gid != selectedGroupId) {
                    commitSwitchFeedGroup(confirmedGroup)
                }
            }
    }

    // Sync custom following groups in background on startup (preserves user visibility & sortOrder)
    LaunchedEffect(session.userProfile.uid) {
        runCatching { feedRepository.syncFeedGroups() }
            .onFailure { t -> OjoAppLogger.w("Feed", "同步关注分组失败: ${t.message}") }
    }

    // Silent update check 2500ms after entering Home so first-screen network is never contended
    LaunchedEffect(Unit) {
        if (startupUpdateChecked) return@LaunchedEffect
        delay(2_500L)
        startupUpdateChecked = true
        if (!updateConfig.autoCheckUpdate) return@LaunchedEffect
        updateManager.checkLatestRelease(updateConfig)
            .onSuccess { check ->
                if (check.hasNewVersion) {
                    startupUpdateRelease = check.latestRelease
                }
            }
            .onFailure { t ->
                OjoAppLogger.d("Update", "启动静默检查更新未命中: ${t.message}")
            }
    }

    // Silent daily cold-start AI node health check ~2700ms after first-screen feed finishes loading
    LaunchedEffect(initialGroupLoaded, isRefreshing, posts.isNotEmpty()) {
        if (!initialGroupLoaded || isRefreshing) return@LaunchedEffect
        delay(2_700L)
        aiHealthChecker.runDailyColdStartCheckIfNeeded()
    }

    LaunchedEffect(showSettings, activeInteractionsTab, selectedTabIndex, navStack.isEmpty()) {
        if (!showSettings && activeInteractionsTab == null && navStack.isEmpty()) {
            val tabRoute = when (HomeNavTab.entries[selectedTabIndex]) {
                HomeNavTab.FEED -> "home/feed"
                HomeNavTab.DISCOVER -> "home/discover"
                HomeNavTab.MESSAGES -> "home/messages"
            }
            OjoAppLogger.setCurrentRoute(tabRoute)
        }
    }

    // Fetch only if local cache for selected group is empty
    LaunchedEffect(initialGroupLoaded, selectedGroupId) {
        if (!initialGroupLoaded) return@LaunchedEffect
        val cachedPosts = feedRepository.observeGroupFeed(selectedGroupId).first()
        if (cachedPosts.isEmpty() && !isRefreshing) {
            pendingSwitchAutoRefreshGroupId = null
            isRefreshing = true
            OjoAppLogger.i("Feed", "触发刷新 groupId=$selectedGroupId, reason=initial_empty")
            runCatching { feedRepository.refreshGroupFeed(selectedGroupId) }
                .onSuccess {
                    groupLastRefreshedAtMs[selectedGroupId] = SystemClock.elapsedRealtime()
                }
                .onFailure { t ->
                    OjoAppLogger.w("Feed", "首次拉取分组($selectedGroupId)失败: ${t.message}")
                    snackbarHostState.showSnackbar(t.message ?: "刷新失败，请稍后重试")
                }
            isRefreshing = false
        }
    }

    // Restore reading anchor once per group when Room posts first become non-empty, and trigger group-switch refresh when due
    LaunchedEffect(initialGroupLoaded, selectedGroupId, posts.isNotEmpty(), pendingSwitchAutoRefreshGroupId) {
        if (!initialGroupLoaded || posts.isEmpty()) {
            return@LaunchedEffect
        }
        val targetGroup = selectedGroupId
        val targetListState = feedListStateFor(targetGroup)
        val alreadyRestored = restoredAnchorGroups[targetGroup] == true

        if (!alreadyRestored) {
            val anchor = feedRepository.getReadingAnchor(targetGroup)
            val restoredAnchorPostId: String?
            val restoredOffset: Int
            if (anchor != null) {
                val targetIdx = posts.indexOfFirst { it.id == anchor.anchorPostId }
                    .takeIf { it >= 0 }
                    ?: anchor.firstVisibleItemIndex.coerceIn(0, posts.lastIndex)
                targetListState.scrollToItem(targetIdx, anchor.firstVisibleItemScrollOffset)
                restoredAnchorPostId = posts.getOrNull(targetIdx)?.takeIf { !it.isGapMarker }?.id
                restoredOffset = anchor.firstVisibleItemScrollOffset
                OjoAppLogger.i(
                    "Anchor",
                    "已恢复分组($targetGroup)阅读锚点 idx=$targetIdx offset=${anchor.firstVisibleItemScrollOffset} id=${anchor.anchorPostId}",
                )
            } else {
                targetListState.scrollToItem(0, 0)
                restoredAnchorPostId = posts.firstOrNull { !it.isGapMarker }?.id
                restoredOffset = 0
            }
            restoredAnchorGroups[targetGroup] = true

            if (pendingSwitchAutoRefreshGroupId == targetGroup) {
                pendingSwitchAutoRefreshGroupId = null
                launchSwitchGroupAnchoredRefresh(
                    targetGroup = targetGroup,
                    anchorPostId = restoredAnchorPostId,
                    anchorOffset = restoredOffset,
                )
            }
        } else if (pendingSwitchAutoRefreshGroupId == targetGroup) {
            pendingSwitchAutoRefreshGroupId = null
            val currentTopIdx = targetListState.firstVisibleItemIndex
            val currentTopOffset = targetListState.firstVisibleItemScrollOffset
            val currentAnchorId = posts.drop(currentTopIdx).firstOrNull { !it.isGapMarker }?.id
            launchSwitchGroupAnchoredRefresh(
                targetGroup = targetGroup,
                anchorPostId = currentAnchorId,
                anchorOffset = currentTopOffset,
            )
        }
    }

    // In-place anchored refresh compensation: keep exact top visible post locked after new items prepend
    LaunchedEffect(selectedGroupId, posts, pendingCompensation) {
        val comp = pendingCompensation ?: return@LaunchedEffect
        if (comp.groupId != selectedGroupId) return@LaunchedEffect
        val newIndex = posts.indexOfFirst { it.id == comp.anchorPostId }
        if (newIndex >= 0) {
            activeFeedListState.scrollToItem(newIndex, comp.anchorScrollOffset)
            pendingCompensation = null
        }
    }

    // Persist reading anchor & trigger 4-valve LongTextPreloader whenever feed scrolling settles
    LaunchedEffect(selectedGroupId, activeFeedListState) {
        snapshotFlow { activeFeedListState.isScrollInProgress }
            .distinctUntilChanged()
            .filter { !it }
            .collect {
                if (restoredAnchorGroups[selectedGroupId] != true) return@collect
                val visible = activeFeedListState.layoutInfo.visibleItemsInfo
                val currentPosts = latestPosts
                if (visible.isEmpty() || currentPosts.isEmpty()) return@collect

                val firstRealIndex = visible
                    .map { it.index }
                    .firstOrNull { idx -> idx in currentPosts.indices && !currentPosts[idx].isGapMarker }
                if (firstRealIndex != null) {
                    val anchorPost = currentPosts[firstRealIndex]
                    feedRepository.saveReadingAnchor(
                        groupId = selectedGroupId,
                        anchorPostId = anchorPost.id,
                        firstVisibleItemIndex = activeFeedListState.firstVisibleItemIndex,
                        firstVisibleItemScrollOffset = activeFeedListState.firstVisibleItemScrollOffset,
                    )
                }

                val minIdx = (visible.first().index - 1).coerceAtLeast(0)
                val maxIdx = (visible.last().index + 2).coerceAtMost(currentPosts.lastIndex)
                val windowPosts = currentPosts.subList(minIdx, maxIdx + 1)
                feedRepository.longTextPreloader.onVisiblePostsChanged(windowPosts)
            }
    }

    // Load older posts automatically when nearing the bottom of the list
    LaunchedEffect(selectedGroupId, activeFeedListState, posts.size) {
        snapshotFlow {
            val lastVisible = activeFeedListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            lastVisible to posts.size
        }
            .distinctUntilChanged()
            .collect { (lastVisible, total) ->
                if (total >= 6 && lastVisible >= total - 3 && !isLoadingMore && !isRefreshing) {
                    isLoadingMore = true
                    runCatching { feedRepository.loadMoreOlder(selectedGroupId) }
                        .onFailure { t -> OjoAppLogger.w("Feed", "加载历史微博失败: ${t.message}") }
                    isLoadingMore = false
                }
            }
    }

    val backgroundColor = MaterialTheme.colorScheme.background
    val barSurfaceColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)

    val bottomBarTriggerThresholdPx = remember(density) { with(density) { 16.dp.toPx() } }

    // Zero-interception NestedScrollConnection (locked 120Hz)
    val feedChromeScrollConnection = remember(bottomBarTriggerThresholdPx) {
        object : NestedScrollConnection {
            private var accumulatedDy = 0f

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                val dy = consumed.y
                if (dy != 0f) {
                    if (headerHeightPx > 0f && latestSelectedTabIndex != HomeNavTab.MESSAGES.ordinal) {
                        headerOffsetPx = (headerOffsetPx + dy).coerceIn(-headerHeightPx, 0f)
                    }

                    if ((dy > 0f && accumulatedDy < 0f) || (dy < 0f && accumulatedDy > 0f)) {
                        accumulatedDy = dy
                    } else {
                        accumulatedDy += dy
                    }

                    if (accumulatedDy <= -bottomBarTriggerThresholdPx && bottomBarVisible) {
                        bottomBarVisible = false
                        accumulatedDy = 0f
                    } else if (accumulatedDy >= bottomBarTriggerThresholdPx && !bottomBarVisible) {
                        bottomBarVisible = true
                        accumulatedDy = 0f
                    }
                }
                return Offset.Zero
            }
        }
    }

    val bottomBarTranslationY by animateFloatAsState(
        targetValue = if (bottomBarVisible) 0f else bottomBarHeightPx,
        animationSpec = tween(
            durationMillis = if (bottomBarVisible) OjoMotion.MicroEnterMs else OjoMotion.MicroExitMs,
            easing = if (bottomBarVisible) OjoMotion.EnterEasing else OjoMotion.ExitEasing,
        ),
        label = "bottomBarTranslationY",
    )

    val showHint: (String) -> Unit = { message ->
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }

    val hostContext = LocalContext.current
    val saveSingleImage: (PostMediaItem) -> Unit = { media ->
        scope.launch {
            if (media.type == MediaType.LIVE_PHOTO && media.livePhotoVideoUrl.isNotBlank()) {
                showHint("正在封装实况动态照片…")
            }
            when (val result = OjoMediaSaveManager.saveMedia(hostContext, media, okHttpClient)) {
                is MediaSaveResult.Success -> {
                    showHint(
                        result.notice ?: if (result.savedAsMotionPhoto) {
                            "已保存实况动态照片至 Download/OJO/Images"
                        } else {
                            "已保存原图至 Download/OJO/Images"
                        },
                    )
                }
                is MediaSaveResult.Failure -> showHint(result.reason)
            }
        }
    }
    val saveAllPostImages: (PostEntity) -> Unit = { post ->
        val ownImages = runCatching {
            HomeMediaJson.decodeFromString<List<PostMediaItem>>(post.mediaJson)
        }.getOrDefault(emptyList()).filter { it.type != MediaType.VIDEO }
        val targetImages = if (ownImages.isNotEmpty()) {
            ownImages
        } else {
            post.retweetedJson?.takeIf { it.isNotBlank() }?.let { raw ->
                runCatching { HomeMediaJson.decodeFromString<RetweetedPostPayload>(raw) }
                    .getOrNull()
                    ?.media
                    ?.filter { it.type != MediaType.VIDEO }
            }.orEmpty()
        }
        if (targetImages.isEmpty()) {
            showHint("该条微博没有可保存的图片")
        } else {
            scope.launch {
                showHint("正在保存 1/${targetImages.size}…")
                val result = OjoMediaSaveManager.saveAllMediaSequentially(
                    context = hostContext,
                    items = targetImages,
                    okHttpClient = okHttpClient,
                    onProgress = { cur, total ->
                        showHint("正在保存 $cur/$total…")
                    },
                )
                showHint(result.toSummaryMessage())
            }
        }
    }
    val openAiSettingsDirect: () -> Unit = {
        if (activeImageViewer != null || activeVideoPlayer != null) {
            onFullscreenSystemBarStateChange(false, false)
        }
        activeImageViewer = null
        activeVideoPlayer = null
        requestedSettingsRoute = "settings/ai_assistant"
        showSettings = true
    }

    val latestAiState by rememberUpdatedState(aiPreferencesState)
    val triggerAiForPost: (PostEntity, List<WeiboCommentItem>?) -> Unit = remember(scope, hostContext, postDetailRepository) {
        { post, preloadedComments ->
            scope.launch {
                val aiState = latestAiState
                if (!aiState.aiEnabled) return@launch

                if (aiState.aiEngineMode == AiEngineMode.CUSTOM_API) {
                    val enabledNodes = aiState.customApiNodes.filter { it.isEnabled }
                    if (enabledNodes.isEmpty()) {
                        showHint("请先添加并启用至少一个自定义 API 节点")
                        openAiSettingsDirect()
                        return@launch
                    }
                    val mediaItems = AiPostContextBuilder.decodePostMedia(post)
                    val nonVideoCount = mediaItems.count { it.type != MediaType.VIDEO }
                    val hasVideo = mediaItems.any { it.type == MediaType.VIDEO }
                    if (nonVideoCount >= 2) {
                        showHint("正在拼合 $nonVideoCount 张配图并启动 AI…")
                    } else if (hasVideo || nonVideoCount == 1) {
                        showHint("正在准备内容并启动 AI…")
                    }

                    val topComments = if (aiState.includeTopComments) {
                        if (!preloadedComments.isNullOrEmpty()) {
                            preloadedComments
                        } else if (post.commentsCount > 0) {
                            withTimeoutOrNull(2_000L) {
                                postDetailRepository.fetchComments(
                                    postId = post.id,
                                    mid = post.mid,
                                    sortMode = CommentSortMode.HOT,
                                ).getOrNull()?.items.orEmpty()
                            }.orEmpty()
                        } else {
                            emptyList()
                        }
                    } else {
                        emptyList()
                    }

                    val hasVisionNode = enabledNodes.any { it.supportsVision }
                    val preparedMedia = if (mediaItems.isNotEmpty() && hasVisionNode) {
                        AiMediaPreprocessor.prepare(
                            context = hostContext,
                            mediaItems = mediaItems,
                            forceSingleMedia = false,
                        )
                    } else {
                        null
                    }
                    val promptText = AiPostContextBuilder.buildPostPrompt(
                        post = post,
                        preparedMedia = preparedMedia,
                        includeTopComments = aiState.includeTopComments,
                        topComments = topComments,
                    )
                    val commentCountUsed = topComments
                        .filter { it.textPlain.isNotBlank() }
                        .take(5)
                        .size
                    val summary = buildString {
                        when {
                            preparedMedia?.usedVideoCover == true -> append("已附带视频封面")
                            preparedMedia?.isCollage == true -> append("已附带 ${preparedMedia.imageCount} 张拼图")
                            preparedMedia != null -> append("已附带单图")
                            mediaItems.isNotEmpty() && !hasVisionNode -> append("纯文字分析（无多模态节点）")
                            else -> append("纯文字分析")
                        }
                        if (aiState.includeTopComments && commentCountUsed > 0) {
                            append(" · 前 $commentCountUsed 条热评")
                        }
                    }
                    val authorLabel = post.authorName.ifBlank { "微博用户" }
                    activeAiSession = AiSheetSession(
                        id = nextAiSessionId++,
                        targetPost = post,
                        contextSummary = summary,
                        systemPrompt = AiChatEngine.DEFAULT_POST_SYSTEM_PROMPT,
                        initialUserPrompt = promptText,
                        initialDisplayLabel = "分析 @$authorLabel 的微博",
                        imageFile = preparedMedia?.file,
                        requiresVision = preparedMedia != null,
                    )
                    return@launch
                }

                val dispatcher = SystemAiDispatcherRegistry.resolve(hostContext)
                if (dispatcher == null) {
                    showHint("未检测到超级小爱通道，可在设置切换「自定义 API」")
                    return@launch
                }

                val mediaItems = AiPostContextBuilder.decodePostMedia(post)
                val nonVideoCount = mediaItems.count { it.type != MediaType.VIDEO }
                val hasVideo = mediaItems.any { it.type == MediaType.VIDEO }
                if (nonVideoCount >= 2) {
                    showHint("正在为小爱拼合 $nonVideoCount 张配图…")
                } else if (hasVideo || nonVideoCount == 1) {
                    showHint("正在为小爱准备内容…")
                }

                val topComments = if (aiState.includeTopComments) {
                    if (!preloadedComments.isNullOrEmpty()) {
                        preloadedComments
                    } else if (post.commentsCount > 0) {
                        withTimeoutOrNull(2_000L) {
                            postDetailRepository.fetchComments(
                                postId = post.id,
                                mid = post.mid,
                                sortMode = CommentSortMode.HOT,
                            ).getOrNull()?.items.orEmpty()
                        }.orEmpty()
                    } else {
                        emptyList()
                    }
                } else {
                    emptyList()
                }

                val preparedMedia = AiMediaPreprocessor.prepare(
                    context = hostContext,
                    mediaItems = mediaItems,
                    forceSingleMedia = false,
                )
                val promptText = AiPostContextBuilder.buildPostPrompt(
                    post = post,
                    preparedMedia = preparedMedia,
                    includeTopComments = aiState.includeTopComments,
                    topComments = topComments,
                )

                val launched = if (preparedMedia != null) {
                    dispatcher.launchImageWithText(
                        context = hostContext,
                        imageUri = preparedMedia.contentUri,
                        text = promptText,
                    )
                } else {
                    dispatcher.launchText(
                        context = hostContext,
                        text = promptText,
                    )
                }

                if (launched) {
                    if (preparedMedia != null) {
                        showHint("已复制微博正文，可在小爱内直接粘贴追问")
                    }
                } else {
                    showHint("拉起系统 AI 失败，请确认超级小爱已启用")
                }
            }
        }
    }

    val triggerAiForSingleImage: (PostMediaItem, PostEntity?, (String) -> Unit) -> Unit =
        remember(scope, hostContext) {
            { media, sourcePost, viewerToast ->
                scope.launch {
                    val aiState = latestAiState
                    if (!aiState.aiEnabled) return@launch

                    if (aiState.aiEngineMode == AiEngineMode.CUSTOM_API) {
                        val enabledNodes = aiState.customApiNodes.filter { it.isEnabled }
                        if (enabledNodes.isEmpty()) {
                            onFullscreenSystemBarStateChange(false, false)
                            activeImageViewer = null
                            showHint("请先添加并启用至少一个自定义 API 节点")
                            openAiSettingsDirect()
                            return@launch
                        }
                        if (enabledNodes.none { it.supportsVision }) {
                            viewerToast("当前未启用支持识图的多模态节点，请前往 AI 设置配置")
                            return@launch
                        }
                        viewerToast("正在准备当前图片…")
                        val preparedMedia = AiMediaPreprocessor.prepare(
                            context = hostContext,
                            mediaItems = listOf(media),
                            forceSingleMedia = true,
                        )
                        if (preparedMedia == null) {
                            viewerToast("当前图片预处理失败，请稍后重试")
                            return@launch
                        }
                        val promptText = AiPostContextBuilder.buildSingleImagePrompt(
                            sourcePost = sourcePost,
                            preparedMedia = preparedMedia,
                        )
                        onFullscreenSystemBarStateChange(false, false)
                        activeImageViewer = null
                        activeAiSession = AiSheetSession(
                            id = nextAiSessionId++,
                            targetPost = sourcePost,
                            contextSummary = if (preparedMedia.usedGifFrame) "已附带 GIF 首帧" else "已附带单图",
                            systemPrompt = AiChatEngine.DEFAULT_IMAGE_SYSTEM_PROMPT,
                            initialUserPrompt = promptText,
                            initialDisplayLabel = "解读当前图片",
                            imageFile = preparedMedia.file,
                            requiresVision = true,
                        )
                        return@launch
                    }

                    val dispatcher = SystemAiDispatcherRegistry.resolve(hostContext)
                    if (dispatcher == null) {
                        viewerToast("未检测到超级小爱通道，可在设置切换「自定义 API」")
                        return@launch
                    }

                    viewerToast("正在准备当前图片发送给小爱…")
                    val preparedMedia = AiMediaPreprocessor.prepare(
                        context = hostContext,
                        mediaItems = listOf(media),
                        forceSingleMedia = true,
                    )
                    if (preparedMedia == null) {
                        viewerToast("当前图片预处理失败，请稍后重试")
                        return@launch
                    }

                    val promptText = AiPostContextBuilder.buildSingleImagePrompt(
                        sourcePost = sourcePost,
                        preparedMedia = preparedMedia,
                    )
                    val launched = dispatcher.launchImageWithText(
                        context = hostContext,
                        imageUri = preparedMedia.contentUri,
                        text = promptText,
                    )
                    if (launched) {
                        viewerToast("已复制微博正文，可在小爱内直接粘贴追问")
                    } else {
                        viewerToast("拉起系统 AI 失败，请确认超级小爱已启用")
                    }
                }
            }
        }

    val triggerAiForSelection: (String, PostEntity?) -> Unit =
        remember(scope, hostContext) {
            { selectedText, sourcePost ->
                val clean = selectedText.trim()
                if (clean.isEmpty()) return@remember
                scope.launch {
                    val aiState = latestAiState
                    if (!aiState.aiEnabled) return@launch
                    if (aiState.aiEngineMode == AiEngineMode.SYSTEM_AI) {
                        val dispatcher = SystemAiDispatcherRegistry.resolve(hostContext)
                        if (dispatcher == null) {
                            showHint("未检测到超级小爱通道，可在设置切换「自定义 API」")
                            return@launch
                        }
                        val launched = dispatcher.launchText(context = hostContext, text = clean)
                        if (!launched) {
                            showHint("拉起系统 AI 失败，请确认超级小爱已启用")
                        }
                    } else {
                        val enabledNodes = aiState.customApiNodes.filter { it.isEnabled }
                        if (enabledNodes.isEmpty()) {
                            showHint("请先添加并启用至少一个自定义 API 节点")
                            openAiSettingsDirect()
                            return@launch
                        }
                        val promptText = AiPostContextBuilder.buildSelectionPrompt(
                            selectedText = clean,
                            sourcePost = sourcePost,
                        )
                        val briefQuote = if (clean.length > 36) clean.take(36) + "…" else clean
                        activeAiSession = AiSheetSession(
                            id = nextAiSessionId++,
                            targetPost = sourcePost,
                            contextSummary = "划词内容",
                            systemPrompt = AiChatEngine.DEFAULT_SELECTION_SYSTEM_PROMPT,
                            initialUserPrompt = promptText,
                            initialDisplayLabel = "解释：「$briefQuote」",
                            imageFile = null,
                            requiresVision = false,
                        )
                    }
                }
            }
        }

    var activeWebViewUrl by remember { mutableStateOf<String?>(null) }
    val openInAppWebView: (String) -> Unit = remember {
        { targetUrl ->
            if (targetUrl.isNotBlank()) {
                activeWebViewUrl = targetUrl
            }
        }
    }
    val openImageViewer: (List<PostMediaItem>, Int) -> Unit = { images, initialIndex ->
        val filtered = images.filter { it.type != MediaType.VIDEO }
        if (filtered.isNotEmpty()) {
            val activeDetailPostId = (navStack.lastOrNull()?.route as? HomeSubRoute.Detail)?.postId.orEmpty()
            activeImageViewer = ImageViewerRequest(
                images = filtered,
                initialIndex = initialIndex.coerceIn(0, filtered.lastIndex),
                sourcePostId = activeDetailPostId,
            )
        }
    }
    val openFullscreenVideo: (VideoPlayerRequest) -> Unit = { req ->
        activeVideoPlayer = req
    }
    val downloadVideo: (String, PostMediaItem) -> Unit = { postId, video ->
        scope.launch {
            showHint("正在准备下载最高清 MP4…")
            val res = OjoMediaSaveManager.saveVideoToDownloads(
                context = hostContext,
                videoQualities = video.videoVariants,
                postId = postId,
                okHttpClient = okHttpClient,
                onProgress = { pct ->
                    if (pct % 25 == 0 || pct == 100) {
                        showHint("正在下载视频 $pct%…")
                    }
                },
            )
            when (res) {
                is MediaSaveResult.Success -> showHint(res.notice ?: "已保存至 Download/OJO/Videos")
                is MediaSaveResult.Failure -> showHint(res.reason)
            }
        }
    }

    // Track most-centered visible video card (>= 60% visible) once feed scroll settles for 250ms
    val canAutoPlayInline = MediaQualityManager.shouldAutoPlayInlineVideo(
        config = mediaQualityConfig,
        networkType = currentNetworkType,
    )
    val feedTabVisible = selectedTabIndex == 0 &&
        navStack.isEmpty() &&
        !showSettings &&
        activeInteractionsTab == null &&
        activeImageViewer == null &&
        activeVideoPlayer == null &&
        !drawerState.isOpen

    LaunchedEffect(feedTabVisible, canAutoPlayInline, selectedGroupId, activeFeedListState) {
        if (!feedTabVisible || !canAutoPlayInline) {
            activeInlineVideoPostId = null
            if (activeVideoPlayer == null) {
                OjoPlayerPool.pause()
            }
            return@LaunchedEffect
        }
        snapshotFlow {
            Triple(
                activeFeedListState.isScrollInProgress || feedPagerState.isScrollInProgress,
                activeFeedListState.layoutInfo.visibleItemsInfo,
                activeFeedListState.layoutInfo.viewportSize.height,
            )
        }.collect { (scrolling, visibleItems, viewportHeight) ->
            if (scrolling) {
                return@collect
            }
            delay(250L)
            if (activeFeedListState.isScrollInProgress || feedPagerState.isScrollInProgress || viewportHeight <= 0) {
                return@collect
            }

            val viewportCenter = viewportHeight / 2f
            val currentPosts = latestPosts
            var bestVideoKey: String? = null
            var bestDistance = Float.MAX_VALUE

            visibleItems.forEach { info ->
                val post = currentPosts.getOrNull(info.index) ?: return@forEach
                if (post.isGapMarker) return@forEach

                val videoKey = resolvePostInlineVideoKey(post) ?: return@forEach
                val itemTop = info.offset.coerceAtLeast(0)
                val itemBottom = (info.offset + info.size).coerceAtMost(viewportHeight)
                val visibleHeight = (itemBottom - itemTop).coerceAtLeast(0)
                val visibleFraction = if (info.size > 0) visibleHeight.toFloat() / info.size.toFloat() else 0f
                if (visibleFraction >= 0.60f) {
                    val itemCenter = info.offset + info.size / 2f
                    val dist = kotlin.math.abs(itemCenter - viewportCenter)
                    if (dist < bestDistance) {
                        bestDistance = dist
                        bestVideoKey = videoKey
                    }
                }
            }

            if (activeInlineVideoPostId != bestVideoKey) {
                activeInlineVideoPostId = bestVideoKey
                if (bestVideoKey == null && activeVideoPlayer == null) {
                    OjoPlayerPool.pause()
                }
            }
        }
    }

    var lastBackPressElapsed by remember { mutableLongStateOf(0L) }
    val isHomeRootActive = navStack.isEmpty() &&
        !showSettings &&
        activeInteractionsTab == null &&
        !drawerState.isOpen &&
        moreSheetPost == null &&
        shareLongImagePost == null &&
        activeImageViewer == null &&
        activeVideoPlayer == null &&
        !showKeywordBlockDialog &&
        startupUpdateRelease == null
    BackHandler(enabled = isHomeRootActive) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastBackPressElapsed <= 2_000L) {
            (hostContext as? Activity)?.finish()
        } else {
            lastBackPressElapsed = now
            showHint("再按一次退出大眼仔")
        }
    }

    val triggerAnchoredRefresh: (String) -> Unit = { reason ->
        if (!isRefreshing) {
            relayAnimationJob?.cancel()
            isRefreshing = true
            relayPhase = RefreshRelayPhase.REFRESHING
            val refreshGroup = selectedGroupId
            val currentListState = feedListStateFor(refreshGroup)
            val currentTopIndex = currentListState.firstVisibleItemIndex
            val currentTopOffset = currentListState.firstVisibleItemScrollOffset
            val anchorPostBeforeRefresh = latestPosts
                .drop(currentTopIndex)
                .firstOrNull { !it.isGapMarker }

            relayAnimationJob = scope.launch {
                // Spring-rebound list back to 0 while keeping M3 Expressive indicator suspended below top header
                launch {
                    pullOffsetAnimatable.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(
                            durationMillis = OjoMotion.GestureSettleMinMs,
                            easing = OjoMotion.EnterEasing,
                        ),
                    )
                }
                indicatorSlideAnimatable.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = OjoMotion.MicroEnterMs, easing = OjoMotion.EnterEasing),
                )
                capsuleSlideAnimatable.snapTo(capsuleHiddenOffsetPx)
                capsuleAlphaAnimatable.snapTo(0f)

                OjoAppLogger.i("Feed", "触发刷新 groupId=$refreshGroup, reason=$reason")
                val outcome = runCatching {
                    feedRepository.refreshGroupFeed(refreshGroup)
                }
                isRefreshing = false
                if (outcome.isSuccess) {
                    groupLastRefreshedAtMs[refreshGroup] = SystemClock.elapsedRealtime()
                }

                // Lightweight member-set reconciliation ONLY on manual pull-to-refresh (5-min per-group cooldown)
                if (refreshGroup != PostEntity.GROUP_ALL_FOLLOWING) {
                    scope.launch {
                        feedRepository.reconcileGroupMembersAsync(refreshGroup)
                    }
                }

                var bannerMessage: String? = null
                outcome.onSuccess { result ->
                    if (result.newInsertedCount > 0 && anchorPostBeforeRefresh != null) {
                        pendingCompensation = PendingAnchorCompensation(
                            groupId = refreshGroup,
                            anchorPostId = anchorPostBeforeRefresh.id,
                            anchorScrollOffset = currentTopOffset,
                        )
                    }
                    bannerMessage = if (result.newInsertedCount > 0) {
                        "↑ 获取了 ${result.newInsertedCount} 条新微博"
                    } else {
                        "已是最新关注动态"
                    }
                }.onFailure { throwable ->
                    showHint(throwable.message ?: "刷新失败，请检查网络")
                }

                // Step 1 of symmetric relay: retract indicator straight back behind top bar
                relayPhase = RefreshRelayPhase.INDICATOR_EXITING
                indicatorSlideAnimatable.animateTo(
                    targetValue = indicatorHiddenOffsetPx,
                    animationSpec = tween(durationMillis = OjoMotion.MicroExitMs, easing = OjoMotion.ExitEasing),
                )

                // Step 2 of symmetric relay: slide result capsule down from behind top bar, hold 2s, retract up
                if (bannerMessage != null) {
                    refreshBannerText = bannerMessage
                    relayPhase = RefreshRelayPhase.CAPSULE_VISIBLE
                    capsuleSlideAnimatable.snapTo(capsuleHiddenOffsetPx)
                    capsuleAlphaAnimatable.snapTo(0f)
                    launch {
                        capsuleAlphaAnimatable.animateTo(1f, OjoMotion.microEnterFadeSpec())
                    }
                    capsuleSlideAnimatable.animateTo(
                        targetValue = 0f,
                        animationSpec = OjoMotion.microEnterFloatSpec(),
                    )

                    delay(2_000L)

                    launch {
                        capsuleAlphaAnimatable.animateTo(0f, OjoMotion.microExitFadeSpec())
                    }
                    capsuleSlideAnimatable.animateTo(
                        targetValue = capsuleHiddenOffsetPx,
                        animationSpec = OjoMotion.microExitFloatSpec(),
                    )
                    refreshBannerText = null
                }

                relayPhase = RefreshRelayPhase.IDLE
                rawPullAccumulatorPx = 0f
                thresholdHapticFired = false
            }
        }
    }

    // Pull-to-refresh NestedScrollConnection:
    // - Zero interception on normal upward scrolling (dy < 0 when pullOffset == 0)
    // - Pulls list down with damped travel up to 96.dp; NEVER triggers refresh until finger releases
    val pullRefreshScrollConnection = remember(maxPullOffsetPx, triggerThresholdPx, indicatorHiddenOffsetPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (latestNavStack.isNotEmpty()) return Offset.Zero
                if (source == NestedScrollSource.UserInput &&
                    relayPhase == RefreshRelayPhase.PULLING &&
                    available.y < 0f &&
                    pullOffsetAnimatable.value > 0f
                ) {
                    val nextRaw = (rawPullAccumulatorPx + available.y).coerceAtLeast(0f)
                    rawPullAccumulatorPx = nextRaw
                    val damped = if (nextRaw <= 0f) {
                        0f
                    } else {
                        maxPullOffsetPx * (1f - exp((-nextRaw / (maxPullOffsetPx * 1.45f)).toDouble()).toFloat())
                    }
                    if (damped < triggerThresholdPx) {
                        thresholdHapticFired = false
                    }
                    val fraction = (damped / triggerThresholdPx).coerceIn(0f, 1f)
                    scope.launch {
                        pullOffsetAnimatable.snapTo(damped)
                        indicatorSlideAnimatable.snapTo(indicatorHiddenOffsetPx * (1f - fraction))
                    }
                    if (damped <= 0.5f) {
                        relayPhase = RefreshRelayPhase.IDLE
                    }
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (latestNavStack.isNotEmpty()) return Offset.Zero
                if (source == NestedScrollSource.UserInput &&
                    available.y > 0f &&
                    (relayPhase == RefreshRelayPhase.IDLE || relayPhase == RefreshRelayPhase.PULLING) &&
                    !isRefreshing
                ) {
                    if (relayPhase == RefreshRelayPhase.IDLE) {
                        relayPhase = RefreshRelayPhase.PULLING
                        rawPullAccumulatorPx = 0f
                        thresholdHapticFired = false
                    }
                    rawPullAccumulatorPx += available.y
                    val damped = maxPullOffsetPx *
                        (1f - exp((-rawPullAccumulatorPx / (maxPullOffsetPx * 1.45f)).toDouble()).toFloat())
                    if (damped >= triggerThresholdPx && !thresholdHapticFired) {
                        thresholdHapticFired = true
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    val fraction = (damped / triggerThresholdPx).coerceIn(0f, 1f)
                    scope.launch {
                        pullOffsetAnimatable.snapTo(damped)
                        indicatorSlideAnimatable.snapTo(indicatorHiddenOffsetPx * (1f - fraction))
                    }
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (latestNavStack.isNotEmpty()) {
                    rawPullAccumulatorPx = 0f
                    thresholdHapticFired = false
                    if (relayPhase == RefreshRelayPhase.PULLING) {
                        relayPhase = RefreshRelayPhase.IDLE
                    }
                    return Velocity.Zero
                }
                if (relayPhase == RefreshRelayPhase.PULLING && pullOffsetAnimatable.value > 0f) {
                    val shouldTrigger = pullOffsetAnimatable.value >= triggerThresholdPx
                    rawPullAccumulatorPx = 0f
                    thresholdHapticFired = false
                    if (shouldTrigger) {
                        triggerAnchoredRefresh("pull_to_refresh")
                    } else {
                        scope.launch {
                            launch {
                                indicatorSlideAnimatable.animateTo(
                                    targetValue = indicatorHiddenOffsetPx,
                                    animationSpec = OjoMotion.microExitFloatSpec(),
                                )
                            }
                            pullOffsetAnimatable.animateTo(
                                targetValue = 0f,
                                animationSpec = tween(
                                    durationMillis = OjoMotion.GestureSettleMinMs,
                                    easing = OjoMotion.EnterEasing,
                                ),
                            )
                            relayPhase = RefreshRelayPhase.IDLE
                        }
                    }
                    return available
                }
                return Velocity.Zero
            }
        }
    }

    val statusBarTopDp = rememberStableStatusBarHeight()
    val headerHeightDp = with(density) { headerHeightPx.toDp() }
    val bottomBarHeightDp = with(density) { bottomBarHeightPx.toDp() }
    val feedTopPadding = if (headerHeightPx > 0f) headerHeightDp else statusBarTopDp + 104.dp
    val feedBottomPadding = if (bottomBarHeightPx > 0f) bottomBarHeightDp + 12.dp else 88.dp

    val preferBmiddleFeedImages = MediaQualityManager.preferBmiddleForFeed(
        config = mediaQualityConfig,
        networkType = currentNetworkType,
    )

    val openTopic: (String) -> Unit = remember {
        { rawTopic: String ->
            val clean = rawTopic.trim().trim('#')
            if (clean.isNotBlank()) {
                pushRoute(HomeSubRoute.Search(SearchMode.Topic(clean)), "topic_click")
            }
        }
    }

    val pushDetailRoute: (HomeSubRoute.Detail) -> Unit = remember {
        { route ->
            pushRoute(route, "post_click")
        }
    }

    CompositionLocalProvider(
        LocalAiEnabled provides aiPreferencesState.aiEnabled,
        LocalAiPostTrigger provides triggerAiForPost,
        LocalAiSelectionAskTrigger provides triggerAiForSelection,
        LocalPreferBmiddleFeedImages provides preferBmiddleFeedImages,
        LocalMediaQualityConfig provides mediaQualityConfig,
        LocalDefaultPlaybackSpeed provides mediaQualityConfig.defaultPlaybackSpeed,
        LocalOjoNetworkType provides currentNetworkType,
        LocalActiveInlineVideoPostId provides activeInlineVideoPostId,
        LocalFullscreenVideoActive provides (activeVideoPlayer != null),
        LocalOnOpenFullscreenVideo provides openFullscreenVideo,
        LocalOnDownloadVideo provides downloadVideo,
        LocalOnTopicClick provides openTopic,
        LocalOnOpenWebUrl provides openInAppWebView,
        LocalWeiboEmojiState provides weiboEmojiState,
    ) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(backgroundColor),
    ) {
        val isSubRouteOpen = navStack.isNotEmpty()
        val detailBarHideProgress by animateFloatAsState(
            targetValue = if (isSubRouteOpen) 1f else 0f,
            animationSpec = tween(
                durationMillis = if (isSubRouteOpen) OjoMotion.PageEnterMs else OjoMotion.PageExitMs,
                easing = if (isSubRouteOpen) OjoMotion.EnterEasing else OjoMotion.ExitEasing,
            ),
            label = "detailBottomBarRelay",
        )
        // Always clear residual tap/pull state when entering or leaving a sub-route so returning
        // from Detail silently preserves reading position and never misfires scroll-to-top/refresh.
        LaunchedEffect(isSubRouteOpen) {
            lastBottomTabTapTimeMs = 0L
            if (relayPhase == RefreshRelayPhase.PULLING) {
                rawPullAccumulatorPx = 0f
                thresholdHapticFired = false
                pullOffsetAnimatable.snapTo(0f)
                indicatorSlideAnimatable.snapTo(indicatorHiddenOffsetPx)
                relayPhase = RefreshRelayPhase.IDLE
            }
            if (!isSubRouteOpen) {
                bottomBarVisible = true
            }
        }

        Box(modifier = Modifier.fillMaxSize()) {
            // Layer 1 (bottommost): Home main screen (always mounted & opaque for zero-ghosting slide transitions)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(0f),
            ) {
                    val canOpenDrawerBySwipe by remember(
                        selectedTabIndex,
                        feedPagerState,
                        discoverPagerState,
                        messagePagerState,
                    ) {
                        derivedStateOf {
                            val activePager = when (HomeNavTab.entries[selectedTabIndex]) {
                                HomeNavTab.FEED -> feedPagerState
                                HomeNavTab.DISCOVER -> discoverPagerState
                                HomeNavTab.MESSAGES -> messagePagerState
                            }
                            activePager.currentPage == 0 &&
                                activePager.settledPage == 0 &&
                                kotlin.math.abs(activePager.currentPageOffsetFraction) <= 0.001f
                        }
                    }

                    OjoParallaxDrawerLayout(
                        drawerState = drawerState,
                        gesturesEnabled = !showSettings && activeInteractionsTab == null && navStack.isEmpty(),
                        canOpenBySwipe = canOpenDrawerBySwipe,
            drawerContent = {
                OjoDrawerContent(
                    userProfile = session.userProfile,
                    onMenuClick = { msg ->
                        scope.launch { drawerState.close() }
                        showHint(msg)
                    },
                    onOpenMyProfile = {
                        scope.launch { drawerState.close() }
                        val myUid = session.userProfile.uid
                        if (myUid.isNotBlank()) {
                            pushRoute(HomeSubRoute.Profile(myUid), "drawer_profile")
                        }
                    },
                    onOpenMyRelations = { relType ->
                        scope.launch { drawerState.close() }
                        val myUid = session.userProfile.uid
                        if (myUid.isNotBlank()) {
                            pushRoute(
                                HomeSubRoute.Relations(
                                    uid = myUid,
                                    screenName = session.userProfile.screenName,
                                    initialType = relType,
                                ),
                                "drawer_relations",
                            )
                        }
                    },
                    onOpenInteractions = { tabIndex ->
                        activeInteractionsTab = tabIndex
                        scope.launch { drawerState.close() }
                    },
                    onSettingsClick = {
                        showSettings = true
                        scope.launch { drawerState.close() }
                    },
                    onSignOutClick = {
                        scope.launch { drawerState.close() }
                        onSignOutSafely()
                    },
                )
            },
        ) {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                snackbarHost = {
                    OjoSnackbarHost(hostState = snackbarHostState)
                },
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .nestedScroll(feedChromeScrollConnection),
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        when (HomeNavTab.entries[selectedTabIndex]) {
                            HomeNavTab.FEED -> {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .nestedScroll(pullRefreshScrollConnection),
                                ) {
                                    HorizontalPager(
                                        state = feedPagerState,
                                        key = { idx -> effectiveGroups.getOrNull(idx)?.gid ?: "fallback_$idx" },
                                        beyondViewportPageCount = 1,
                                        modifier = Modifier.fillMaxSize(),
                                    ) { pageIndex ->
                                        val pageGroup = effectiveGroups.getOrNull(pageIndex) ?: return@HorizontalPager
                                        val isPageActive = pageGroup.gid == selectedGroupId
                                        FeedGroupPage(
                                            group = pageGroup,
                                            isActivePage = isPageActive,
                                            listState = feedListStateFor(pageGroup.gid),
                                            feedRepository = feedRepository,
                                            anchorAlreadyRestored = restoredAnchorGroups[pageGroup.gid] == true,
                                            onAnchorRestored = { restoredAnchorGroups[pageGroup.gid] = true },
                                            isRefreshing = isPageActive && isRefreshing,
                                            isLoadingMore = isPageActive && isLoadingMore,
                                            loadingGapId = if (isPageActive) loadingGapId else null,
                                            pullOffsetPx = if (isPageActive) pullOffsetAnimatable.value else 0f,
                                            topPadding = feedTopPadding,
                                            bottomPadding = feedBottomPadding,
                                            onRetry = { triggerAnchoredRefresh("manual") },
                                            onLoadGap = { gapPost ->
                                                if (loadingGapId == null) {
                                                    loadingGapId = gapPost.id
                                                    scope.launch {
                                                        runCatching {
                                                            feedRepository.loadGap(pageGroup.gid, gapPost)
                                                        }.onFailure { t ->
                                                            showHint(t.message ?: "补齐断层失败")
                                                        }
                                                        loadingGapId = null
                                                    }
                                                }
                                            },
                                            onPostClick = { post ->
                                                pushDetailRoute(
                                                    HomeSubRoute.Detail(
                                                        postId = post.id,
                                                        initialTab = DetailTab.COMMENTS,
                                                    ),
                                                )
                                            },
                                            onCommentClick = { post ->
                                                pushDetailRoute(
                                                    HomeSubRoute.Detail(
                                                        postId = post.id,
                                                        initialTab = DetailTab.COMMENTS,
                                                    ),
                                                )
                                            },
                                            onRepostClick = { post ->
                                                pushDetailRoute(
                                                    HomeSubRoute.Detail(
                                                        postId = post.id,
                                                        initialTab = DetailTab.REPOSTS,
                                                    ),
                                                )
                                            },
                                            onRetweetClick = { rt ->
                                                if (rt.id.isNotBlank()) {
                                                    pushDetailRoute(
                                                        HomeSubRoute.Detail(
                                                            postId = rt.id,
                                                            initialTab = DetailTab.COMMENTS,
                                                        ),
                                                    )
                                                }
                                            },
                                            onAuthorClick = { authorUid ->
                                                if (authorUid.isNotBlank()) {
                                                    pushRoute(HomeSubRoute.Profile(authorUid), "feed_author")
                                                }
                                            },
                                            onRetweetAuthorClick = { rtUid ->
                                                if (rtUid.isNotBlank()) {
                                                    pushRoute(HomeSubRoute.Profile(rtUid), "feed_rt_author")
                                                }
                                            },
                                            onImageClick = openImageViewer,
                                            onDownloadImageClick = saveSingleImage,
                                            onActionClick = showHint,
                                            onLikeClick = { post ->
                                                scope.launch {
                                                    feedRepository.toggleLike(post)
                                                        .onFailure { t ->
                                                            showHint(t.message ?: "点赞操作失败，已恢复原状态")
                                                        }
                                                }
                                            },
                                            onFavoriteClick = { post ->
                                                scope.launch {
                                                    feedRepository.toggleFavorite(post)
                                                        .onFailure { t ->
                                                            showHint(t.message ?: "收藏操作失败，已恢复原状态")
                                                        }
                                                }
                                            },
                                            onRequestLongText = { postId ->
                                                feedRepository.longTextPreloader.enqueuePostIds(listOf(postId))
                                            },
                                            onFetchRetweetLongText = { rtId ->
                                                feedRepository.fetchLongTextDirect(rtId)
                                            },
                                            onMoreClick = { post -> moreSheetPost = post },
                                        )
                                    }

                                    // Clipped top-bar exit/entry track directly beneath the collapsible header
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = feedTopPadding)
                                            .height(92.dp)
                                            .align(Alignment.TopCenter)
                                            .clipToBounds(),
                                        contentAlignment = Alignment.TopCenter,
                                    ) {
                                        // 1) Pure tray-less 4-dango continuous traveling wave loading indicator
                                        if (
                                            relayPhase == RefreshRelayPhase.PULLING ||
                                            relayPhase == RefreshRelayPhase.REFRESHING ||
                                            relayPhase == RefreshRelayPhase.INDICATOR_EXITING
                                        ) {
                                            val pullProgress = (pullOffsetAnimatable.value / triggerThresholdPx).coerceIn(0f, 1f)
                                            Box(
                                                modifier = Modifier
                                                    .padding(top = 14.dp)
                                                    .graphicsLayer {
                                                        translationY = indicatorSlideAnimatable.value
                                                    },
                                            ) {
                                                if (relayPhase == RefreshRelayPhase.PULLING) {
                                                    OjoDangoWaveLoadingIndicator(progress = pullProgress)
                                                } else {
                                                    OjoDangoWaveLoadingIndicator()
                                                }
                                            }
                                        }

                                        // 2) Incremental result capsule emerging symmetrically after indicator retracts
                                        if (relayPhase == RefreshRelayPhase.CAPSULE_VISIBLE && refreshBannerText != null) {
                                            Surface(
                                                shape = RoundedCornerShape(20.dp),
                                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.96f),
                                                tonalElevation = 2.dp,
                                                modifier = Modifier
                                                    .padding(top = 12.dp)
                                                    .graphicsLayer {
                                                        translationY = capsuleSlideAnimatable.value
                                                        alpha = capsuleAlphaAnimatable.value
                                                    }
                                                    .animateContentSize()
                                                    .clip(RoundedCornerShape(20.dp))
                                                    .clickable {
                                                        relayAnimationJob?.cancel()
                                                        scope.launch {
                                                            capsuleAlphaAnimatable.animateTo(0f, OjoMotion.microExitFadeSpec())
                                                            capsuleSlideAnimatable.snapTo(capsuleHiddenOffsetPx)
                                                            refreshBannerText = null
                                                            relayPhase = RefreshRelayPhase.IDLE
                                                            headerOffsetPx = 0f
                                                            bottomBarVisible = true
                                                            activeFeedListState.animateScrollToItem(0)
                                                        }
                                                    },
                                            ) {
                                                Text(
                                                    text = refreshBannerText.orEmpty(),
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    fontWeight = FontWeight.Medium,
                                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            HomeNavTab.DISCOVER -> {
                                DiscoverScreen(
                                    repository = discoverRepository,
                                    topPadding = feedTopPadding,
                                    bottomPadding = feedBottomPadding,
                                    stateHolder = discoverStateHolder,
                                    pagerState = discoverPagerState,
                                    doubleTapRefreshTick = discoverDoubleTapTick,
                                    reselectCategoryTick = discoverReselectCategoryTick,
                                    onOpenTopic = openTopic,
                                    onMessage = showHint,
                                )
                            }

                            HomeNavTab.MESSAGES -> {
                                MessageScreen(
                                    topPadding = feedTopPadding,
                                    bottomPadding = feedBottomPadding,
                                    repository = messageRepository,
                                    pollingManager = messagePollingManager,
                                    unreadSummary = messageUnreadSummary,
                                    requestedInitialTab = requestedMessageTab,
                                    stateHolder = messageStateHolder,
                                    pagerState = messagePagerState,
                                    doubleTapRefreshTick = messageDoubleTapTick,
                                    onInitialTabConsumed = { requestedMessageTab = null },
                                    onOpenPost = { postId, initialTab ->
                                        pushDetailRoute(
                                            HomeSubRoute.Detail(
                                                postId = postId,
                                                initialTab = initialTab,
                                            ),
                                        )
                                    },
                                    onOpenUserProfile = { uid ->
                                        pushRoute(HomeSubRoute.Profile(uid), "message_profile")
                                    },
                                    onOpenDirectMessage = { peerUid, peerName, peerAvatar ->
                                        pushRoute(
                                            HomeSubRoute.DirectMessage(
                                                peerUid = peerUid,
                                                peerName = peerName,
                                                peerAvatarUrl = peerAvatar,
                                            ),
                                            "message_dm",
                                        )
                                    },
                                    onMessage = showHint,
                                )
                            }
                        }
                    }

                    // Single rigid collapsible top header (statusBarsPadding + 56.dp OJO bar + group bar)
                    Column(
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
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp)
                                .padding(horizontal = 4.dp),
                        ) {
                            IconButton(
                                onClick = { scope.launch { drawerState.open() } },
                                modifier = Modifier.align(Alignment.CenterStart),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primaryContainer),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (session.userProfile.avatarUrl.isNotBlank()) {
                                        AsyncImage(
                                            model = session.userProfile.avatarUrl,
                                            contentDescription = "个人菜单",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    } else {
                                        Text(
                                            text = session.userProfile.screenName.firstOrNull()?.toString() ?: "眼",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                            }

                            val currentTab = HomeNavTab.entries[selectedTabIndex]
                            Text(
                                text = when (currentTab) {
                                    HomeNavTab.FEED -> "OJO"
                                    HomeNavTab.DISCOVER -> "发现"
                                    HomeNavTab.MESSAGES -> "消息"
                                },
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = if (currentTab == HomeNavTab.FEED) {
                                    FontWeight.Bold
                                } else {
                                    FontWeight.SemiBold
                                },
                                letterSpacing = if (currentTab == HomeNavTab.FEED) 1.sp else 0.sp,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.align(Alignment.Center),
                            )
                        }

                        when (HomeNavTab.entries[selectedTabIndex]) {
                            HomeNavTab.FEED -> {
                                val visualSelectedGroupId = effectiveGroups
                                    .getOrNull(feedPagerState.currentPage)
                                    ?.gid
                                    ?: selectedGroupId
                                FeedGroupBar(
                                    groups = effectiveGroups,
                                    selectedGroupId = visualSelectedGroupId,
                                    listState = groupListState,
                                    onSelectGroup = { group, index ->
                                        val safeIdx = index.coerceIn(0, effectiveGroups.lastIndex)
                                        if (group.gid == selectedGroupId && feedPagerState.currentPage == safeIdx) {
                                            scope.launch { activeFeedListState.animateScrollToItem(0) }
                                        } else {
                                            scope.launch { feedPagerState.animateScrollToPage(safeIdx) }
                                        }
                                        // Smoothly reveal selected group pill if partially clipped at viewport edge
                                        val layoutInfo = groupListState.layoutInfo
                                        val itemInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.index == safeIdx }
                                        val fullyVisible = itemInfo != null &&
                                            itemInfo.offset >= layoutInfo.viewportStartOffset &&
                                            (itemInfo.offset + itemInfo.size) <= layoutInfo.viewportEndOffset
                                        if (!fullyVisible) {
                                            scope.launch { groupListState.animateScrollToItem(safeIdx) }
                                        }
                                    },
                                )
                            }

                            HomeNavTab.DISCOVER -> {
                                DiscoverHeaderBar(
                                    pagerState = discoverPagerState,
                                    categoryListState = discoverStateHolder.categoryListState,
                                    onOpenSearch = {
                                        pushRoute(HomeSubRoute.Search(SearchMode.FreeSearch), "discover_search")
                                    },
                                    onSelectCategory = { _, index ->
                                        val safeIdx = index.coerceIn(0, HotSearchCategory.entries.lastIndex)
                                        if (discoverPagerState.currentPage == safeIdx) {
                                            discoverReselectCategoryTick++
                                        } else {
                                            scope.launch { discoverPagerState.animateScrollToPage(safeIdx) }
                                        }
                                    },
                                )
                            }

                            HomeNavTab.MESSAGES -> Unit
                        }
                    }

                    // Persistent top status bar vertical gradient scrim
                    OjoStatusBarScrim(
                        backgroundColor = backgroundColor,
                        modifier = Modifier.align(Alignment.TopCenter),
                    )

                    // Unified translucent bottom navigation bar (top-most layer above feed & synced with detail transition)
                    val fallbackBottomBarHeightPx = with(density) { 80.dp.toPx() }
                    OjoBottomNavigationBar(
                        selectedTabIndex = selectedTabIndex,
                        messageUnreadSummary = messageUnreadSummary,
                        onSelectTab = { index ->
                            if (index != selectedTabIndex) {
                                lastBottomTabTapTimeMs = 0L
                                selectedTabIndex = index
                                headerOffsetPx = 0f
                                bottomBarVisible = true
                            } else {
                                if (latestNavStack.isNotEmpty() || showSettings || activeInteractionsTab != null) {
                                    lastBottomTabTapTimeMs = 0L
                                    return@OjoBottomNavigationBar
                                }
                                val now = SystemClock.elapsedRealtime()
                                if (now - lastBottomTabTapTimeMs <= 350L) {
                                    lastBottomTabTapTimeMs = 0L
                                    when (HomeNavTab.entries[index]) {
                                        HomeNavTab.FEED -> {
                                            headerOffsetPx = 0f
                                            bottomBarVisible = true
                                            scope.launch {
                                                activeFeedListState.smoothScrollToTop()
                                                if (!isRefreshing) {
                                                    triggerAnchoredRefresh("tab_double_tap")
                                                }
                                            }
                                        }
                                        HomeNavTab.DISCOVER -> discoverDoubleTapTick++
                                        HomeNavTab.MESSAGES -> messageDoubleTapTick++
                                    }
                                } else {
                                    lastBottomTabTapTimeMs = now
                                }
                            }
                        },
                        containerColor = barSurfaceColor,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .zIndex(4f)
                            .onSizeChanged { size ->
                                bottomBarHeightPx = size.height.toFloat()
                            }
                            .graphicsLayer {
                                val effectiveBarHeight = if (bottomBarHeightPx > 0f) {
                                    bottomBarHeightPx
                                } else {
                                    fallbackBottomBarHeightPx
                                }
                                val detailHideOffset = (effectiveBarHeight + 48f) * detailBarHideProgress
                                translationY = bottomBarTranslationY + detailHideOffset
                                alpha = (1f - detailBarHideProgress).coerceIn(0f, 1f)
                            },
                    )
                }
            }
        }
                }

                val pageEnterSlideSpec = OjoMotion.pageEnterIntOffsetSpec()
                val pageExitSlideSpec = OjoMotion.pageExitIntOffsetSpec()

                // Layer 2 (middle): My Interactions overlay — strictly visible iff activeInteractionsTab != null
                AnimatedVisibility(
                    visible = activeInteractionsTab != null,
                    enter = slideInHorizontally(animationSpec = pageEnterSlideSpec) { it },
                    exit = slideOutHorizontally(animationSpec = pageExitSlideSpec) { it },
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(1f),
                ) {
                    val initialTab = activeInteractionsTab ?: 0
                    MyInteractionsScreen(
                        initialTabIndex = initialTab,
                        userProfile = session.userProfile,
                        feedRepository = feedRepository,
                        onBack = { activeInteractionsTab = null },
                        isTopVisible = navStack.isEmpty(),
                        onPostClick = { post ->
                            pushDetailRoute(
                                HomeSubRoute.Detail(
                                    postId = post.id,
                                    initialTab = DetailTab.COMMENTS,
                                ),
                            )
                        },
                        onOpenImageViewer = openImageViewer,
                        onDownloadImage = saveSingleImage,
                    )
                }

                // Layer 3 (topmost): Secondary route stack strictly above Layer 1 & Layer 2
                AnimatedContent(
                    targetState = navStack.lastOrNull(),
                    contentKey = { entry -> entry?.id ?: -1L },
                    transitionSpec = {
                        val targetId = targetState?.id ?: -1L
                        val initialId = initialState?.id ?: -1L
                        val isPush = targetId > initialId

                        if (isPush) {
                            ((slideInHorizontally(pageEnterSlideSpec) { it } togetherWith
                                slideOutHorizontally(pageEnterSlideSpec) { -it / 5 }) using null).apply {
                                targetContentZIndex = 1f
                            }
                        } else {
                            ((EnterTransition.None togetherWith
                                slideOutHorizontally(pageExitSlideSpec) { it }) using null).apply {
                                targetContentZIndex = -1f
                            }
                        }
                    },
                    label = "homeDetailTransition",
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(2f),
                ) { activeEntry ->
                    val activeRoute = activeEntry?.route
                    if (activeEntry == null || activeRoute == null) {
                        Spacer(modifier = Modifier.fillMaxSize())
                    } else {
                        when (activeRoute) {
                        is HomeSubRoute.Detail -> {
                            val detailVm: PostDetailViewModel = viewModel(
                                key = "detail_${activeRoute.postId}_${activeEntry.id}",
                                factory = PostDetailViewModel.Factory(
                                    postId = activeRoute.postId,
                                    initialTab = activeRoute.initialTab,
                                    repository = postDetailRepository,
                                    postChangeBus = postChangeBus,
                                ),
                            )
                            PostDetailScreen(
                                postId = activeRoute.postId,
                                viewModel = detailVm,
                                onBack = { popRoute("detail_back") },
                                onOpenNestedPost = { nestedPostId ->
                                    pushRoute(
                                        HomeSubRoute.Detail(
                                            postId = nestedPostId,
                                            initialTab = DetailTab.COMMENTS,
                                        ),
                                        "detail_nested_post",
                                    )
                                },
                                onOpenUserProfile = { targetUid ->
                                    if (targetUid.isNotBlank()) {
                                        pushRoute(HomeSubRoute.Profile(targetUid), "detail_profile")
                                    }
                                },
                                onGenerateLongImage = { targetPost ->
                                    shareLongImagePost = targetPost
                                },
                                onOpenImageViewer = openImageViewer,
                                onDownloadImage = saveSingleImage,
                                aiEngineMode = aiPreferencesState.aiEngineMode,
                                pendingCommentPrefill = pendingDetailCommentPrefill,
                                onConsumeCommentPrefill = { pendingDetailCommentPrefill = null },
                            )
                        }

                        is HomeSubRoute.Profile -> {
                            val profileVm: UserProfileViewModel = viewModel(
                                key = "profile_${activeRoute.uid}_${activeEntry.id}",
                                factory = UserProfileViewModel.Factory(
                                    uid = activeRoute.uid,
                                    repository = userProfileRepository,
                                    postChangeBus = postChangeBus,
                                ),
                            )
                            UserProfileScreen(
                                viewModel = profileVm,
                                discoverRepository = discoverRepository,
                                onBack = { popRoute("profile_back") },
                                onOpenPost = { postId, initialTab ->
                                    pushRoute(
                                        HomeSubRoute.Detail(
                                            postId = postId,
                                            initialTab = initialTab,
                                        ),
                                        "profile_post",
                                    )
                                },
                                onOpenUserProfile = { nextUid ->
                                    if (nextUid.isNotBlank() && nextUid != activeRoute.uid) {
                                        pushRoute(HomeSubRoute.Profile(nextUid), "profile_next")
                                    }
                                },
                                onOpenMyInteractions = {
                                    activeInteractionsTab = 0
                                },
                                onGenerateLongImage = { targetPost ->
                                    shareLongImagePost = targetPost
                                },
                                onSearchUserPostsClick = { targetUid, targetName ->
                                    pushRoute(
                                        HomeSubRoute.Search(
                                            SearchMode.UserPosts(uid = targetUid, screenName = targetName),
                                        ),
                                        "profile_search_posts",
                                    )
                                },
                                onOpenRelations = { targetUid, targetName, relType ->
                                    pushRoute(
                                        HomeSubRoute.Relations(
                                            uid = targetUid,
                                            screenName = targetName,
                                            initialType = relType,
                                        ),
                                        "profile_relations",
                                    )
                                },
                                onOpenDirectMessage = { targetUid, targetName, targetAvatar ->
                                    pushRoute(
                                        HomeSubRoute.DirectMessage(
                                            peerUid = targetUid,
                                            peerName = targetName,
                                            peerAvatarUrl = targetAvatar,
                                        ),
                                        "profile_dm",
                                    )
                                },
                                onOpenImageViewer = openImageViewer,
                                onDownloadImage = saveSingleImage,
                            )
                        }

                        is HomeSubRoute.Search -> {
                            SearchScreen(
                                mode = activeRoute.mode,
                                repository = discoverRepository,
                                feedPreferences = feedPreferences,
                                onBack = { popRoute("search_back") },
                                onOpenPost = { postId, initialTab ->
                                    pushRoute(
                                        HomeSubRoute.Detail(
                                            postId = postId,
                                            initialTab = initialTab,
                                        ),
                                        "search_post",
                                    )
                                },
                                onOpenUserProfile = { targetUid ->
                                    if (targetUid.isNotBlank()) {
                                        pushRoute(HomeSubRoute.Profile(targetUid), "search_profile")
                                    }
                                },
                                onGenerateLongImage = { targetPost ->
                                    shareLongImagePost = targetPost
                                },
                                onOpenImageViewer = openImageViewer,
                                onDownloadImage = saveSingleImage,
                            )
                        }

                        is HomeSubRoute.Relations -> {
                            RelationListScreen(
                                uid = activeRoute.uid,
                                screenName = activeRoute.screenName,
                                initialType = activeRoute.initialType,
                                isSelf = activeRoute.uid == session.userProfile.uid,
                                repository = discoverRepository,
                                onBack = { popRoute("relations_back") },
                                onOpenUserProfile = { targetUid ->
                                    if (targetUid.isNotBlank() && targetUid != activeRoute.uid) {
                                        pushRoute(HomeSubRoute.Profile(targetUid), "relations_profile")
                                    }
                                },
                            )
                        }

                        is HomeSubRoute.DirectMessage -> {
                            DirectMessageScreen(
                                peerUid = activeRoute.peerUid,
                                peerName = activeRoute.peerName,
                                peerAvatarUrl = activeRoute.peerAvatarUrl,
                                repository = messageRepository,
                                pollingManager = messagePollingManager,
                                onBack = { popRoute("dm_back") },
                                onOpenUserProfile = { targetUid ->
                                    if (targetUid.isNotBlank()) {
                                        pushRoute(HomeSubRoute.Profile(targetUid), "dm_profile")
                                    }
                                },
                                onOpenImageViewer = openImageViewer,
                            )
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = showSettings,
            enter = slideInHorizontally(animationSpec = OjoMotion.pageEnterIntOffsetSpec()) { it },
            exit = slideOutHorizontally(animationSpec = OjoMotion.pageExitIntOffsetSpec()) { it },
            modifier = Modifier.zIndex(20f),
        ) {
            OjoSettingsScreen(
                feedRepository = feedRepository,
                backupRepository = backupRepository,
                themeMode = themeMode,
                useDynamicColor = useDynamicColor,
                hapticsEnabled = hapticsEnabled,
                mediaQualityConfig = mediaQualityConfig,
                currentNetworkType = currentNetworkType,
                cacheConfig = cacheConfig,
                updateConfig = updateConfig,
                aiPreferencesState = aiPreferencesState,
                aiPreferences = aiPreferences,
                aiHealthChecker = aiHealthChecker,
                updateManager = updateManager,
                onSelectThemeMode = onSelectThemeMode,
                onSetUseDynamicColor = onSetUseDynamicColor,
                onSetHapticsEnabled = onSetHapticsEnabled,
                onSelectFeedImageQuality = onSelectFeedImageQuality,
                onSelectVideoQuality = onSelectVideoQuality,
                onSelectVideoAutoPlay = onSelectVideoAutoPlay,
                onSelectDefaultPlaybackSpeed = onSelectDefaultPlaybackSpeed,
                onSelectAutoCleanDays = onSelectAutoCleanDays,
                onSelectTimelineMaxCount = onSelectTimelineMaxCount,
                onSelectMediaDiskCacheLimit = onSelectMediaDiskCacheLimit,
                onSetAutoCheckUpdate = onSetAutoCheckUpdate,
                onSetUseMirror = onSetUseMirror,
                onSetSelectedMirror = onSetSelectedMirror,
                onSetCustomMirrorPrefix = onSetCustomMirrorPrefix,
                onSetAiEnabled = onSetAiEnabled,
                onSetAiEngineMode = onSetAiEngineMode,
                onSetAiIncludeTopComments = onSetAiIncludeTopComments,
                initialPageRoute = requestedSettingsRoute,
                onBack = {
                    showSettings = false
                    requestedSettingsRoute = null
                },
            )
        }

        // Top floating translucent MD3 message capsule (3s auto-hide, swipe-up dismiss, tap deep-link)
        AnimatedVisibility(
            visible = activeMessageBanner != null,
            enter = slideInVertically(
                initialOffsetY = { -it },
                animationSpec = OjoMotion.microEnterIntOffsetSpec(),
            ) + fadeIn(OjoMotion.microEnterFadeSpec()),
            exit = slideOutVertically(
                targetOffsetY = { -it },
                animationSpec = OjoMotion.microExitIntOffsetSpec(),
            ) + fadeOut(OjoMotion.microExitFadeSpec()),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .zIndex(12f)
                .stableStatusBarsPadding()
                .padding(top = 10.dp, start = 18.dp, end = 18.dp),
        ) {
            val banner = activeMessageBanner
            if (banner != null) {
                var draggedUpPx by remember(banner.id) { mutableFloatStateOf(0f) }
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
                    tonalElevation = 4.dp,
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .graphicsLayer {
                            translationY = draggedUpPx.coerceAtMost(0f)
                        }
                        .pointerInput(banner.id) {
                            detectVerticalDragGestures(
                                onVerticalDrag = { _, dragAmount ->
                                    if (dragAmount < 0f || draggedUpPx < 0f) {
                                        draggedUpPx = (draggedUpPx + dragAmount).coerceAtMost(0f)
                                    }
                                },
                                onDragEnd = {
                                    if (draggedUpPx <= -36f) {
                                        activeMessageBanner = null
                                    } else {
                                        draggedUpPx = 0f
                                    }
                                },
                                onDragCancel = { draggedUpPx = 0f },
                            )
                        }
                        .clip(RoundedCornerShape(24.dp))
                        .clickable {
                            val target = banner
                            activeMessageBanner = null
                            showSettings = false
                            activeInteractionsTab = null
                            if (target.category == MessageCategory.DM && target.targetPeerUid.isNotBlank()) {
                                pushRoute(
                                    HomeSubRoute.DirectMessage(
                                        peerUid = target.targetPeerUid,
                                        peerName = target.targetPeerName,
                                        peerAvatarUrl = target.targetPeerAvatar,
                                    ),
                                    "banner_dm",
                                )
                            } else {
                                navStack = emptyList()
                                selectedTabIndex = HomeNavTab.MESSAGES.ordinal
                                requestedMessageTab = target.category
                                headerOffsetPx = 0f
                                bottomBarVisible = true
                            }
                        },
                ) {
                    Text(
                        text = banner.text,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                    )
                }
            }
        }

        // Direct opaque fullscreen image viewer overlay (no Dialog window, no fadeIn/fadeOut ghosting)
        val viewerRequest = activeImageViewer
        if (viewerRequest != null) {
            FullscreenImageViewer(
                request = viewerRequest,
                okHttpClient = okHttpClient,
                onDismiss = {
                    onFullscreenSystemBarStateChange(false, false)
                    activeImageViewer = null
                },
                onFullscreenSystemBarStateChange = onFullscreenSystemBarStateChange,
                aiEnabled = aiPreferencesState.aiEnabled,
                onAiAnalyzeSingleImage = triggerAiForSingleImage,
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(50f),
            )
        }

        // Direct opaque fullscreen video player overlay (no Dialog window, no fadeIn/fadeOut ghosting)
        val videoRequest = activeVideoPlayer
        if (videoRequest != null) {
            FullscreenVideoPlayer(
                request = videoRequest,
                okHttpClient = okHttpClient,
                onDismiss = {
                    onFullscreenSystemBarStateChange(false, false)
                    activeVideoPlayer = null
                },
                onFullscreenSystemBarStateChange = onFullscreenSystemBarStateChange,
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .zIndex(50f),
            )
        }
    }
    }

    // Hardware-corner-aligned ModalBottomSheet for post overflow actions
    val activePost = moreSheetPost
    if (activePost != null) {
        OjoModalBottomSheet(
            onDismissRequest = { moreSheetPost = null },
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 16.dp),
            ) {
                Text(
                    text = activePost.authorName,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp),
                )
                SheetActionRow(
                    icon = Icons.Outlined.Image,
                    title = "生成长图分享",
                    subtitle = "离线渲染高清紫调长图，支持保存与系统分享",
                    onClick = {
                        val target = activePost
                        moreSheetPost = null
                        shareLongImagePost = target
                    },
                )
                SheetActionRow(
                    icon = Icons.Outlined.Download,
                    title = "保存全部原图",
                    subtitle = "导出至 Download/OJO/Images",
                    onClick = {
                        val target = activePost
                        moreSheetPost = null
                        saveAllPostImages(target)
                    },
                )
                SheetActionRow(
                    icon = Icons.Outlined.Block,
                    title = "屏蔽博主 @${activePost.authorName}",
                    subtitle = "加入本地用户黑名单，立即从关注流隐藏",
                    onClick = {
                        val targetUid = activePost.authorId
                        val targetName = activePost.authorName
                        moreSheetPost = null
                        scope.launch {
                            if (targetUid.isNotBlank()) {
                                feedRepository.addBlockRule(
                                    BlockRuleEntity(
                                        type = BlockRuleType.USER_UID,
                                        value = targetUid,
                                    ),
                                )
                            } else if (targetName.isNotBlank()) {
                                feedRepository.addBlockRule(
                                    BlockRuleEntity(
                                        type = BlockRuleType.USER_NAME,
                                        value = targetName,
                                    ),
                                )
                            }
                            showHint("已屏蔽 @$targetName")
                        }
                    },
                )
                SheetActionRow(
                    icon = Icons.Outlined.FilterAlt,
                    title = "添加关键词屏蔽",
                    subtitle = "在入库与渲染前前置降噪过滤",
                    onClick = {
                        moreSheetPost = null
                        keywordBlockInput = ""
                        showKeywordBlockDialog = true
                    },
                )
            }
        }
    }

    if (showKeywordBlockDialog) {
        AlertDialog(
            onDismissRequest = { showKeywordBlockDialog = false },
            shape = OjoDialogTokens.DialogShape,
            tonalElevation = OjoDialogTokens.DialogTonalElevation,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            title = { Text("添加本地屏蔽关键词") },
            text = {
                OutlinedTextField(
                    value = keywordBlockInput,
                    onValueChange = { keywordBlockInput = it },
                    label = { Text("关键词") },
                    placeholder = { Text("例如：抽奖、广告词") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = keywordBlockInput.trim().isNotEmpty(),
                    onClick = {
                        val kw = keywordBlockInput.trim()
                        showKeywordBlockDialog = false
                        scope.launch {
                            feedRepository.addBlockRule(
                                BlockRuleEntity(
                                    type = BlockRuleType.KEYWORD,
                                    value = kw,
                                ),
                            )
                            showHint("已添加屏蔽词：$kw")
                        }
                    },
                ) {
                    Text("确定屏蔽")
                }
            },
            dismissButton = {
                TextButton(onClick = { showKeywordBlockDialog = false }) {
                    Text("取消")
                }
            },
        )
    }

    val shareTargetPost = shareLongImagePost
    if (shareTargetPost != null) {
        LongImageShareSheet(
            post = shareTargetPost,
            okHttpClient = okHttpClient,
            fetchFullText = { id -> feedRepository.fetchLongTextDirect(id) },
            onDismiss = { shareLongImagePost = null },
            onMessage = showHint,
        )
    }

    val autoDetectedRelease = startupUpdateRelease
    if (autoDetectedRelease != null) {
        AppUpdateDialog(
            release = autoDetectedRelease,
            updateConfig = updateConfig,
            updateManager = updateManager,
            onDismiss = { startupUpdateRelease = null },
        )
    }

    val webViewUrl = activeWebViewUrl
    if (webViewUrl != null) {
        Dialog(
            onDismissRequest = { activeWebViewUrl = null },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
                dismissOnBackPress = true,
                dismissOnClickOutside = false,
            ),
        ) {
            InAppWebViewScreen(
                url = webViewUrl,
                onDismiss = { activeWebViewUrl = null },
            )
        }
    }

    val currentAiSession = activeAiSession
    if (currentAiSession != null) {
        Dialog(
            onDismissRequest = { activeAiSession = null },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
                dismissOnBackPress = false,
                dismissOnClickOutside = false,
            ),
        ) {
            AiAssistantBottomSheet(
                session = currentAiSession,
                aiPreferencesState = aiPreferencesState,
                aiChatEngine = aiChatEngine,
                onFillComment = { targetPost, commentText ->
                    val activeTopRoute = navStack.lastOrNull()?.route
                    if (activeTopRoute is HomeSubRoute.Detail && activeTopRoute.postId == targetPost.id) {
                        pendingDetailCommentPrefill = DetailCommentPrefillRequest(
                            postId = targetPost.id,
                            text = commentText,
                        )
                    } else {
                        quickCommentRequest = targetPost to commentText
                    }
                },
                onShowHint = showHint,
                onOpenAiSettings = openAiSettingsDirect,
                onDismiss = { activeAiSession = null },
            )
        }
    }

    val quickCommentPair = quickCommentRequest
    if (quickCommentPair != null) {
        val (targetPost, prefillText) = quickCommentPair
        AiQuickCommentSheet(
            post = targetPost,
            prefillText = prefillText,
            isSubmitting = isSubmittingQuickComment,
            onDismiss = {
                if (!isSubmittingQuickComment) {
                    quickCommentRequest = null
                }
            },
            onSubmit = { textToPost ->
                if (!isSubmittingQuickComment) {
                    isSubmittingQuickComment = true
                    scope.launch {
                        postDetailRepository.createComment(
                            post = targetPost,
                            content = textToPost,
                        ).onSuccess {
                            showHint("评论已发出")
                            quickCommentRequest = null
                        }.onFailure { err ->
                            showHint("发送评论失败：${err.message ?: "请稍后重试"}")
                        }
                        isSubmittingQuickComment = false
                    }
                }
            },
        )
    }
}

private fun resolvePostInlineVideoKey(post: PostEntity): String? {
    val ownMedia = runCatching {
        HomeMediaJson.decodeFromString<List<PostMediaItem>>(post.mediaJson)
    }.getOrDefault(emptyList())
    if (ownMedia.any { it.type == MediaType.VIDEO && it.videoVariants.isNotEmpty() }) {
        return post.id
    }
    val rtRaw = post.retweetedJson?.takeIf { it.isNotBlank() } ?: return null
    val rt = runCatching { HomeMediaJson.decodeFromString<RetweetedPostPayload>(rtRaw) }.getOrNull()
        ?: return null
    return if (rt.id.isNotBlank() && rt.media.any { it.type == MediaType.VIDEO && it.videoVariants.isNotEmpty() }) {
        "rt_${rt.id}"
    } else {
        null
    }
}

@Composable
private fun EmptyFeedPlaceholder(
    topPadding: Dp,
    bottomPadding: Dp,
    onRetry: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = topPadding, start = 32.dp, end = 32.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "暂无关注动态",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "下拉或点击下方按钮拉取最新微博关注时间线",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(16.dp))
        TextButton(onClick = onRetry) {
            Text("立即刷新")
        }
    }
}

@Composable
private fun SheetActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = title,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
        )
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun FeedGroupPage(
    group: FeedGroupEntity,
    isActivePage: Boolean,
    listState: LazyListState,
    feedRepository: FeedRepository,
    anchorAlreadyRestored: Boolean,
    onAnchorRestored: () -> Unit,
    isRefreshing: Boolean,
    isLoadingMore: Boolean,
    loadingGapId: String?,
    pullOffsetPx: Float,
    topPadding: Dp,
    bottomPadding: Dp,
    onRetry: () -> Unit,
    onLoadGap: (PostEntity) -> Unit,
    onPostClick: (PostEntity) -> Unit,
    onCommentClick: (PostEntity) -> Unit,
    onRepostClick: (PostEntity) -> Unit,
    onRetweetClick: (RetweetedPostPayload) -> Unit,
    onAuthorClick: (String) -> Unit,
    onRetweetAuthorClick: (String) -> Unit,
    onImageClick: (List<PostMediaItem>, Int) -> Unit,
    onDownloadImageClick: (PostMediaItem) -> Unit,
    onActionClick: (String) -> Unit,
    onLikeClick: (PostEntity) -> Unit,
    onFavoriteClick: (PostEntity) -> Unit,
    onRequestLongText: (String) -> Unit,
    onFetchRetweetLongText: suspend (String) -> Result<String>,
    onMoreClick: (PostEntity) -> Unit,
) {
    val pagePosts by remember(group.gid) {
        feedRepository.observeGroupFeed(group.gid)
    }.collectAsStateWithLifecycle(initialValue = emptyList())

    // Pre-restore adjacent page reading anchor before user swipes onto it to avoid post-settle scroll jump
    LaunchedEffect(group.gid, pagePosts.isNotEmpty(), anchorAlreadyRestored) {
        if (anchorAlreadyRestored || pagePosts.isEmpty()) return@LaunchedEffect
        val anchor = feedRepository.getReadingAnchor(group.gid)
        if (anchor != null) {
            val targetIdx = pagePosts.indexOfFirst { it.id == anchor.anchorPostId }
                .takeIf { it >= 0 }
                ?: anchor.firstVisibleItemIndex.coerceIn(0, pagePosts.lastIndex)
            listState.scrollToItem(targetIdx, anchor.firstVisibleItemScrollOffset)
        }
        onAnchorRestored()
    }

    if (pagePosts.isEmpty() && !isRefreshing) {
        EmptyFeedPlaceholder(
            topPadding = topPadding,
            bottomPadding = bottomPadding,
            onRetry = onRetry,
        )
    } else {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationY = if (isActivePage) pullOffsetPx else 0f
                },
            contentPadding = PaddingValues(
                top = topPadding,
                bottom = bottomPadding,
            ),
        ) {
            items(
                items = pagePosts,
                key = { "${it.groupId}_${it.id}" },
                contentType = { if (it.isGapMarker) "gap" else "post" },
            ) { post ->
                if (post.isGapMarker) {
                    FeedGapItem(
                        isLoading = loadingGapId == post.id,
                        onClick = { onLoadGap(post) },
                    )
                } else {
                    FeedPostItem(
                        post = post,
                        onPostClick = { onPostClick(post) },
                        onCommentClick = { onCommentClick(post) },
                        onRepostClick = { onRepostClick(post) },
                        onRetweetClick = onRetweetClick,
                        onAuthorClick = onAuthorClick,
                        onRetweetAuthorClick = onRetweetAuthorClick,
                        onImageClick = onImageClick,
                        onDownloadImageClick = onDownloadImageClick,
                        onActionClick = onActionClick,
                        onLikeClick = { onLikeClick(post) },
                        onFavoriteClick = { onFavoriteClick(post) },
                        onRequestLongText = onRequestLongText,
                        onFetchRetweetLongText = onFetchRetweetLongText,
                        onMoreClick = { onMoreClick(post) },
                    )
                }
            }

            if (isLoadingMore) {
                item(key = "loading_more_footer_${group.gid}") {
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
                            text = "正在加载更早的关注动态…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FeedGroupBar(
    groups: List<FeedGroupEntity>,
    selectedGroupId: String,
    listState: LazyListState,
    onSelectGroup: (FeedGroupEntity, Int) -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .isolateHorizontalScroll(),
    ) {
        LazyRow(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(groups, key = { _, item -> item.gid }) { index, group ->
                val selected = group.gid == selectedGroupId
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = if (selected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.72f)
                    },
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .clickable { onSelectGroup(group, index) },
                ) {
                    Text(
                        text = group.title,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun OjoBottomNavigationBar(
    selectedTabIndex: Int,
    messageUnreadSummary: MessageUnreadSummary,
    onSelectTab: (Int) -> Unit,
    containerColor: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = containerColor,
        tonalElevation = 0.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .height(58.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HomeNavTab.entries.forEachIndexed { index, tab ->
                val selected = index == selectedTabIndex
                val tint = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onSelectTab(index) }
                        .padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                            contentDescription = tab.label,
                            tint = tint,
                            modifier = Modifier.size(22.dp),
                        )
                        if (tab == HomeNavTab.MESSAGES) {
                            val totalNumeric = messageUnreadSummary.totalNumericUnread
                            if (totalNumeric > 0) {
                                UnreadCountBadge(
                                    count = totalNumeric,
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = 12.dp, y = (-5).dp),
                                )
                            } else if (messageUnreadSummary.hasNewLike) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .offset(x = 4.dp, y = (-2).dp)
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.error),
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = tab.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = tint,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}

@Composable
private fun PlaceholderTabContent(
    title: String,
    subtitle: String,
    topPadding: Dp,
    bottomPadding: Dp,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = topPadding, start = 32.dp, end = 32.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
