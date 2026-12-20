package com.ojo.app.ui.search

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.db.model.PostMediaItem
import com.ojo.app.data.db.model.RetweetedPostPayload
import com.ojo.app.data.detail.DetailTab
import com.ojo.app.data.discover.DiscoverRepository
import com.ojo.app.data.discover.SearchPostFilter
import com.ojo.app.data.discover.SearchTab
import com.ojo.app.data.discover.WeiboUserSummary
import com.ojo.app.data.preferences.FeedPreferencesRepository
import com.ojo.app.data.profile.FollowRelation
import com.ojo.app.diagnostics.OjoAppLogger
import com.ojo.app.ui.components.FeedPostItem
import com.ojo.app.ui.components.OjoDangoWaveLoadingIndicator
import com.ojo.app.ui.components.OjoVerifiedBadge
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

sealed interface SearchMode {
    data object FreeSearch : SearchMode
    data class Topic(val rawTopic: String) : SearchMode {
        val cleanTopic: String get() = rawTopic.trim().trim('#')
    }
    data class UserPosts(val uid: String, val screenName: String) : SearchMode
}

private data class PostSearchBucket(
    val items: List<PostEntity> = emptyList(),
    val page: Int = 0,
    val hasMore: Boolean = true,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val loadedQuery: String = "",
    val errorMessage: String? = null,
)

private data class UserSearchBucket(
    val items: List<WeiboUserSummary> = emptyList(),
    val page: Int = 0,
    val hasMore: Boolean = true,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val loadedQuery: String = "",
    val errorMessage: String? = null,
)

/**
 * Reusable 3-mode native search page:
 * 1. FreeSearch: editable query + 400ms debounce + 20-item history + 综合/实时/找人 pager + filter pills
 * 2. Topic: clean #topic# header + 综合/实时 pager + filter pills (no official intro/host cards)
 * 3. UserPosts: scoped keyword search inside a specific user's timeline
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
    mode: SearchMode,
    repository: DiscoverRepository,
    feedPreferences: FeedPreferencesRepository,
    onBack: () -> Unit,
    onOpenPost: (postId: String, initialTab: DetailTab) -> Unit,
    onOpenUserProfile: (uid: String) -> Unit,
    onGenerateLongImage: (PostEntity) -> Unit,
    onOpenImageViewer: (images: List<PostMediaItem>, initialIndex: Int) -> Unit = { _, _ -> },
    onDownloadImage: (media: PostMediaItem) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }
    val backgroundColor = MaterialTheme.colorScheme.background

    val searchHistory by feedPreferences.searchHistory.collectAsStateWithLifecycle(
        initialValue = emptyList(),
    )

    val initialQuery = remember(mode) {
        when (mode) {
            is SearchMode.Topic -> mode.cleanTopic
            else -> ""
        }
    }
    var queryInput by remember(mode) { mutableStateOf(initialQuery) }
    var committedQuery by remember(mode) { mutableStateOf(initialQuery) }
    var activeFilter by remember(mode) { mutableStateOf(SearchPostFilter.ALL) }

    val availableTabs = remember(mode) {
        when (mode) {
            SearchMode.FreeSearch -> listOf(SearchTab.ALL, SearchTab.REALTIME, SearchTab.USERS)
            is SearchMode.Topic -> listOf(SearchTab.ALL, SearchTab.REALTIME)
            is SearchMode.UserPosts -> emptyList()
        }
    }
    val pagerState = rememberPagerState(
        initialPage = 0,
        pageCount = { availableTabs.size.coerceAtLeast(1) },
    )

    val postBuckets = remember(mode) { mutableStateMapOf<String, PostSearchBucket>() }
    var userBucket by remember(mode) { mutableStateOf(UserSearchBucket()) }
    var userPostsBucket by remember(mode) { mutableStateOf(PostSearchBucket()) }
    val updatingFollowUids = remember { mutableStateMapOf<String, Boolean>() }

    fun showMessage(msg: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg)
        }
    }

    fun bucketKey(tab: SearchTab, filter: SearchPostFilter): String = "${tab.name}_${filter.name}"

    fun loadPostTab(
        query: String,
        tab: SearchTab,
        filter: SearchPostFilter,
        append: Boolean,
    ) {
        val cleanQ = query.trim()
        if (cleanQ.isBlank()) return
        val key = bucketKey(tab, filter)
        val current = postBuckets[key] ?: PostSearchBucket()
        if (append && (!current.hasMore || current.isLoading || current.isLoadingMore)) return
        if (!append && current.isLoading) return

        val nextPage = if (append) current.page + 1 else 1
        postBuckets[key] = if (append) {
            current.copy(isLoadingMore = true, errorMessage = null)
        } else {
            current.copy(isLoading = true, errorMessage = null)
        }

        scope.launch {
            val apiQuery = if (mode is SearchMode.Topic) "#$cleanQ#" else cleanQ
            repository.searchPosts(
                query = apiQuery,
                tab = tab,
                filter = filter,
                page = nextPage,
            ).onSuccess { result ->
                val merged = if (append) {
                    (current.items + result.posts).distinctBy { it.id }
                } else {
                    result.posts.distinctBy { it.id }
                }
                postBuckets[key] = PostSearchBucket(
                    items = merged,
                    page = nextPage,
                    hasMore = result.hasMore,
                    isLoading = false,
                    isLoadingMore = false,
                    loadedQuery = cleanQ,
                    errorMessage = null,
                )
            }.onFailure { err ->
                val msg = err.message?.takeIf { it.isNotBlank() } ?: "搜索失败，请稍后重试"
                postBuckets[key] = current.copy(
                    isLoading = false,
                    isLoadingMore = false,
                    loadedQuery = cleanQ,
                    errorMessage = if (append) null else msg,
                )
                if (append || current.items.isNotEmpty()) {
                    showMessage(msg)
                }
            }
        }
    }

    fun loadUsersTab(query: String, append: Boolean) {
        val cleanQ = query.trim()
        if (cleanQ.isBlank()) return
        if (append && (!userBucket.hasMore || userBucket.isLoading || userBucket.isLoadingMore)) return
        if (!append && userBucket.isLoading) return

        val nextPage = if (append) userBucket.page + 1 else 1
        userBucket = if (append) {
            userBucket.copy(isLoadingMore = true, errorMessage = null)
        } else {
            userBucket.copy(isLoading = true, errorMessage = null)
        }
        scope.launch {
            repository.searchUsers(query = cleanQ, page = nextPage)
                .onSuccess { result ->
                    val merged = if (append) {
                        (userBucket.items + result.users).distinctBy { it.uid }
                    } else {
                        result.users.distinctBy { it.uid }
                    }
                    userBucket = UserSearchBucket(
                        items = merged,
                        page = nextPage,
                        hasMore = result.hasMore,
                        isLoading = false,
                        isLoadingMore = false,
                        loadedQuery = cleanQ,
                        errorMessage = null,
                    )
                }.onFailure { err ->
                    val msg = err.message?.takeIf { it.isNotBlank() } ?: "找人搜索失败，请稍后重试"
                    userBucket = userBucket.copy(
                        isLoading = false,
                        isLoadingMore = false,
                        loadedQuery = cleanQ,
                        errorMessage = if (append) null else msg,
                    )
                    if (append || userBucket.items.isNotEmpty()) {
                        showMessage(msg)
                    }
                }
        }
    }

    fun loadUserPostsTab(query: String, append: Boolean) {
        val targetMode = mode as? SearchMode.UserPosts ?: return
        val cleanQ = query.trim()
        if (cleanQ.isBlank()) return
        if (append && (!userPostsBucket.hasMore || userPostsBucket.isLoading || userPostsBucket.isLoadingMore)) return
        if (!append && userPostsBucket.isLoading) return

        val nextPage = if (append) userPostsBucket.page + 1 else 1
        userPostsBucket = if (append) {
            userPostsBucket.copy(isLoadingMore = true, errorMessage = null)
        } else {
            userPostsBucket.copy(isLoading = true, errorMessage = null)
        }
        scope.launch {
            repository.searchUserPosts(
                uid = targetMode.uid,
                query = cleanQ,
                page = nextPage,
            ).onSuccess { result ->
                val merged = if (append) {
                    (userPostsBucket.items + result.posts).distinctBy { it.id }
                } else {
                    result.posts.distinctBy { it.id }
                }
                userPostsBucket = PostSearchBucket(
                    items = merged,
                    page = nextPage,
                    hasMore = result.hasMore,
                    isLoading = false,
                    isLoadingMore = false,
                    loadedQuery = cleanQ,
                    errorMessage = null,
                )
            }.onFailure { err ->
                val msg = err.message?.takeIf { it.isNotBlank() } ?: "检索微博失败，请稍后重试"
                userPostsBucket = userPostsBucket.copy(
                    isLoading = false,
                    isLoadingMore = false,
                    loadedQuery = cleanQ,
                    errorMessage = if (append) null else msg,
                )
                if (append || userPostsBucket.items.isNotEmpty()) {
                    showMessage(msg)
                }
            }
        }
    }

    fun submitQuery(raw: String, persistHistory: Boolean = true) {
        val clean = raw.trim()
        if (clean.isBlank()) return
        committedQuery = clean
        if (persistHistory && mode is SearchMode.FreeSearch) {
            scope.launch { feedPreferences.addSearchHistory(clean) }
        }
        when (mode) {
            is SearchMode.UserPosts -> {
                loadUserPostsTab(clean, append = false)
            }

            else -> {
                val activeTab = availableTabs.getOrNull(pagerState.currentPage) ?: SearchTab.ALL
                if (activeTab == SearchTab.USERS) {
                    loadUsersTab(clean, append = false)
                } else {
                    loadPostTab(clean, activeTab, activeFilter, append = false)
                }
            }
        }
    }

    fun updatePostAcrossBuckets(postId: String, transform: (PostEntity) -> PostEntity) {
        if (mode is SearchMode.UserPosts) {
            userPostsBucket = userPostsBucket.copy(
                items = userPostsBucket.items.map { if (it.id == postId) transform(it) else it },
            )
            return
        }
        postBuckets.keys.toList().forEach { key ->
            val b = postBuckets[key] ?: return@forEach
            if (b.items.any { it.id == postId }) {
                postBuckets[key] = b.copy(
                    items = b.items.map { if (it.id == postId) transform(it) else it },
                )
            }
        }
    }

    fun handleToggleLike(post: PostEntity) {
        val nextLiked = !post.isLiked
        val delta = if (nextLiked) 1 else -1
        updatePostAcrossBuckets(post.id) {
            it.copy(
                isLiked = nextLiked,
                attitudesCount = (it.attitudesCount + delta).coerceAtLeast(0),
            )
        }
        scope.launch {
            repository.toggleLike(post).onFailure { err ->
                updatePostAcrossBuckets(post.id) { post }
                showMessage(err.message ?: "点赞失败，已恢复原状态")
            }
        }
    }

    fun handleToggleFavorite(post: PostEntity) {
        val nextFav = !post.isFavorited
        updatePostAcrossBuckets(post.id) { it.copy(isFavorited = nextFav) }
        scope.launch {
            repository.toggleFavorite(post).onFailure { err ->
                updatePostAcrossBuckets(post.id) { post }
                showMessage(err.message ?: "收藏失败，已恢复原状态")
            }
        }
    }

    fun handleToggleFollowUser(user: WeiboUserSummary) {
        if (updatingFollowUids[user.uid] == true) return
        val wantFollow = !user.following
        updatingFollowUids[user.uid] = true
        userBucket = userBucket.copy(
            items = userBucket.items.map {
                if (it.uid == user.uid) it.copy(following = wantFollow) else it
            },
        )
        scope.launch {
            val res = if (wantFollow) repository.followUser(user.uid) else repository.unfollowUser(user.uid)
            updatingFollowUids.remove(user.uid)
            res.onFailure { err ->
                userBucket = userBucket.copy(
                    items = userBucket.items.map {
                        if (it.uid == user.uid) user else it
                    },
                )
                showMessage(err.message ?: if (wantFollow) "关注失败" else "取关失败")
            }
        }
    }

    LaunchedEffect(mode) {
        OjoAppLogger.setCurrentRoute(
            when (mode) {
                SearchMode.FreeSearch -> "discover/search"
                is SearchMode.Topic -> "discover/topic"
                is SearchMode.UserPosts -> "profile/search"
            },
        )
        if (mode is SearchMode.Topic && mode.cleanTopic.isNotBlank()) {
            loadPostTab(mode.cleanTopic, SearchTab.ALL, activeFilter, append = false)
        } else if (mode is SearchMode.FreeSearch || mode is SearchMode.UserPosts) {
            delay(160L)
            runCatching { focusRequester.requestFocus() }
        }
    }

    // 400ms debounce for editable search modes
    LaunchedEffect(queryInput, mode) {
        if (mode is SearchMode.Topic) return@LaunchedEffect
        val clean = queryInput.trim()
        if (clean.isBlank()) {
            committedQuery = ""
            return@LaunchedEffect
        }
        if (clean == committedQuery) return@LaunchedEffect
        delay(400L)
        submitQuery(clean, persistHistory = false)
    }

    // Load newly selected tab or filter lazily when query is committed
    LaunchedEffect(pagerState.currentPage, activeFilter, committedQuery) {
        val cleanQ = committedQuery.trim()
        if (cleanQ.isBlank() || mode is SearchMode.UserPosts) return@LaunchedEffect
        val activeTab = availableTabs.getOrNull(pagerState.currentPage) ?: return@LaunchedEffect
        if (activeTab == SearchTab.USERS) {
            if (userBucket.loadedQuery != cleanQ && !userBucket.isLoading) {
                loadUsersTab(cleanQ, append = false)
            }
        } else {
            val key = bucketKey(activeTab, activeFilter)
            val bucket = postBuckets[key]
            if (bucket == null || (bucket.loadedQuery != cleanQ && !bucket.isLoading)) {
                loadPostTab(cleanQ, activeTab, activeFilter, append = false)
            }
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(backgroundColor),
        containerColor = backgroundColor,
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .navigationBarsPadding()
                    .imePadding(),
            )
        },
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.96f))
                    .statusBarsPadding(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = {
                        keyboardController?.hide()
                        onBack()
                    }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }

                    if (mode is SearchMode.Topic) {
                        Text(
                            text = "#${mode.cleanTopic}#",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 16.dp),
                        )
                    } else {
                        val placeholder = when (mode) {
                            is SearchMode.UserPosts -> "搜索 @${mode.screenName} 的微博"
                            else -> "搜索微博、话题或用户"
                        }
                        Surface(
                            shape = RoundedCornerShape(22.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier
                                .weight(1f)
                                .height(40.dp)
                                .padding(end = 10.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Search,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Box(modifier = Modifier.weight(1f)) {
                                    if (queryInput.isEmpty()) {
                                        Text(
                                            text = placeholder,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    BasicTextField(
                                        value = queryInput,
                                        onValueChange = { queryInput = it },
                                        singleLine = true,
                                        textStyle = TextStyle(
                                            fontSize = 14.5.sp,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        ),
                                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                        keyboardActions = KeyboardActions(
                                            onSearch = {
                                                keyboardController?.hide()
                                                submitQuery(queryInput, persistHistory = true)
                                            },
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .focusRequester(focusRequester),
                                    )
                                }
                                if (queryInput.isNotEmpty()) {
                                    Icon(
                                        imageVector = Icons.Outlined.Close,
                                        contentDescription = "清空",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier
                                            .size(18.dp)
                                            .clip(CircleShape)
                                            .clickable {
                                                queryInput = ""
                                                committedQuery = ""
                                            },
                                    )
                                }
                            }
                        }
                    }
                }

                // Sliding indicator tabs for FreeSearch & Topic when query is committed
                if (availableTabs.isNotEmpty() && committedQuery.isNotBlank()) {
                    SearchSlidingTabBar(
                        tabs = availableTabs.map { it.label },
                        currentPage = pagerState.currentPage,
                        currentPageOffsetFraction = pagerState.currentPageOffsetFraction,
                        onSelectTab = { idx ->
                            scope.launch { pagerState.animateScrollToPage(idx) }
                        },
                    )
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding(),
        ) {
            when {
                mode is SearchMode.FreeSearch && committedQuery.isBlank() -> {
                    // Search history view
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 20.dp, vertical = 16.dp),
                    ) {
                        if (searchHistory.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 72.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "输入关键词搜索微博、#话题# 或用户",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "搜索历史",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            scope.launch { feedPreferences.clearSearchHistory() }
                                        }
                                        .padding(horizontal = 6.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = "清空",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(
                                        text = "清空",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(12.dp))
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                searchHistory.forEach { term ->
                                    Surface(
                                        shape = RoundedCornerShape(16.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(16.dp))
                                            .clickable {
                                                queryInput = term
                                                keyboardController?.hide()
                                                submitQuery(term, persistHistory = true)
                                            },
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(
                                                start = 12.dp,
                                                end = 8.dp,
                                                top = 6.dp,
                                                bottom = 6.dp,
                                            ),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = term,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Icon(
                                                imageVector = Icons.Outlined.Close,
                                                contentDescription = "删除",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                                modifier = Modifier
                                                    .size(14.dp)
                                                    .clip(CircleShape)
                                                    .clickable {
                                                        scope.launch {
                                                            feedPreferences.removeSearchHistory(term)
                                                        }
                                                    },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                mode is SearchMode.UserPosts -> {
                    if (committedQuery.isBlank()) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "输入关键词检索 @${mode.screenName} 的历史微博",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    } else {
                        SearchPostsList(
                            bucket = userPostsBucket,
                            filterBar = null,
                            onRetry = { loadUserPostsTab(committedQuery, append = false) },
                            onLoadMore = { loadUserPostsTab(committedQuery, append = true) },
                            onOpenPost = onOpenPost,
                            onOpenUserProfile = onOpenUserProfile,
                            onGenerateLongImage = onGenerateLongImage,
                            onOpenImageViewer = onOpenImageViewer,
                            onDownloadImage = onDownloadImage,
                            onLikeClick = ::handleToggleLike,
                            onFavoriteClick = ::handleToggleFavorite,
                            onFetchRetweetLongText = { rtId -> repository.fetchLongTextDirect(rtId) },
                            onMessage = ::showMessage,
                        )
                    }
                }

                else -> {
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize(),
                    ) { pageIndex ->
                        val tab = availableTabs[pageIndex]
                        if (tab == SearchTab.USERS) {
                            SearchUsersList(
                                bucket = userBucket,
                                updatingFollowUids = updatingFollowUids,
                                onRetry = { loadUsersTab(committedQuery, append = false) },
                                onLoadMore = { loadUsersTab(committedQuery, append = true) },
                                onUserClick = { user -> onOpenUserProfile(user.uid) },
                                onFollowToggle = ::handleToggleFollowUser,
                            )
                        } else {
                            val key = bucketKey(tab, activeFilter)
                            val bucket = postBuckets[key] ?: PostSearchBucket(isLoading = true)
                            SearchPostsList(
                                bucket = bucket,
                                filterBar = {
                                    SearchFilterPillBar(
                                        activeFilter = activeFilter,
                                        onSelectFilter = { selected ->
                                            if (selected != activeFilter) {
                                                activeFilter = selected
                                            }
                                        },
                                    )
                                },
                                onRetry = { loadPostTab(committedQuery, tab, activeFilter, append = false) },
                                onLoadMore = { loadPostTab(committedQuery, tab, activeFilter, append = true) },
                                onOpenPost = onOpenPost,
                                onOpenUserProfile = onOpenUserProfile,
                                onGenerateLongImage = onGenerateLongImage,
                                onOpenImageViewer = onOpenImageViewer,
                                onDownloadImage = onDownloadImage,
                                onLikeClick = ::handleToggleLike,
                                onFavoriteClick = ::handleToggleFavorite,
                                onFetchRetweetLongText = { rtId -> repository.fetchLongTextDirect(rtId) },
                                onMessage = ::showMessage,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchSlidingTabBar(
    tabs: List<String>,
    currentPage: Int,
    currentPageOffsetFraction: Float,
    onSelectTab: (Int) -> Unit,
) {
    val density = LocalDensity.current
    var rowWidthPx by remember { mutableIntStateOf(0) }
    val indicatorWidthDp = 26.dp
    val indicatorWidthPx = with(density) { indicatorWidthDp.toPx() }
    val tabCount = tabs.size.coerceAtLeast(1)
    val tabWidthPx = rowWidthPx.toFloat() / tabCount
    val visualPosition = (currentPage + currentPageOffsetFraction).coerceIn(0f, (tabCount - 1).toFloat())
    val indicatorOffsetX = (tabWidthPx * visualPosition + (tabWidthPx - indicatorWidthPx) / 2f).roundToInt()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .onSizeChanged { rowWidthPx = it.width },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEachIndexed { idx, label ->
                val selected = idx == currentPage
                val textColor by animateColorAsState(
                    targetValue = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    animationSpec = tween(durationMillis = 150),
                    label = "searchTabColor",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onSelectTab(idx) }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        fontSize = 14.5.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = textColor,
                    )
                }
            }
        }
        if (rowWidthPx > 0) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp),
            ) {
                Box(
                    modifier = Modifier
                        .offset { IntOffset(indicatorOffsetX, 0) }
                        .width(indicatorWidthDp)
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(MaterialTheme.colorScheme.primary),
                )
            }
        }
    }
}

@Composable
private fun SearchFilterPillBar(
    activeFilter: SearchPostFilter,
    onSelectFilter: (SearchPostFilter) -> Unit,
) {
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(SearchPostFilter.entries, key = { it.name }) { filter ->
            val selected = filter == activeFilter
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (selected) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.72f)
                },
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { onSelectFilter(filter) },
            ) {
                Text(
                    text = filter.label,
                    fontSize = 12.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                )
            }
        }
    }
}

@Composable
private fun SearchPostsList(
    bucket: PostSearchBucket,
    filterBar: (@Composable () -> Unit)?,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenPost: (postId: String, initialTab: DetailTab) -> Unit,
    onOpenUserProfile: (uid: String) -> Unit,
    onGenerateLongImage: (PostEntity) -> Unit,
    onOpenImageViewer: (images: List<PostMediaItem>, initialIndex: Int) -> Unit,
    onDownloadImage: (media: PostMediaItem) -> Unit,
    onLikeClick: (PostEntity) -> Unit,
    onFavoriteClick: (PostEntity) -> Unit,
    onFetchRetweetLongText: suspend (String) -> Result<String>,
    onMessage: (String) -> Unit,
) {
    val listState = rememberLazyListState()
    val shouldLoadMore by remember(bucket.items.size, bucket.hasMore, bucket.isLoadingMore) {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total >= 4 && last >= total - 3 && bucket.hasMore && !bucket.isLoadingMore && !bucket.isLoading
        }
    }
    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) onLoadMore()
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 28.dp),
    ) {
        if (filterBar != null) {
            item(key = "search_filter_bar") {
                filterBar()
            }
        }

        when {
            bucket.isLoading && bucket.items.isEmpty() -> {
                item(key = "search_posts_loading") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 76.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        OjoDangoWaveLoadingIndicator()
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "正在检索微博…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            bucket.errorMessage != null && bucket.items.isEmpty() -> {
                item(key = "search_posts_error") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 32.dp, vertical = 72.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = bucket.errorMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        TextButton(onClick = onRetry) {
                            Text("点击重试")
                        }
                    }
                }
            }

            bucket.items.isEmpty() -> {
                item(key = "search_posts_empty") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 76.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "未找到匹配的微博",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            else -> {
                items(
                    items = bucket.items,
                    key = { "${it.groupId}_${it.id}" },
                    contentType = { "post" },
                ) { post ->
                    FeedPostItem(
                        post = post,
                        onPostClick = { onOpenPost(post.id, DetailTab.COMMENTS) },
                        onCommentClick = { onOpenPost(post.id, DetailTab.COMMENTS) },
                        onRepostClick = { onOpenPost(post.id, DetailTab.REPOSTS) },
                        onRetweetClick = { rt: RetweetedPostPayload ->
                            if (rt.id.isNotBlank()) onOpenPost(rt.id, DetailTab.COMMENTS)
                        },
                        onAuthorClick = { uid -> if (uid.isNotBlank()) onOpenUserProfile(uid) },
                        onRetweetAuthorClick = { uid -> if (uid.isNotBlank()) onOpenUserProfile(uid) },
                        onImageClick = onOpenImageViewer,
                        onDownloadImageClick = onDownloadImage,
                        onActionClick = onMessage,
                        onLikeClick = { onLikeClick(post) },
                        onFavoriteClick = { onFavoriteClick(post) },
                        onRequestLongText = {},
                        onFetchRetweetLongText = onFetchRetweetLongText,
                        onMoreClick = { onGenerateLongImage(post) },
                    )
                }
                if (bucket.isLoadingMore) {
                    item(key = "search_posts_loading_more") {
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
                                text = "正在加载更多结果…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchUsersList(
    bucket: UserSearchBucket,
    updatingFollowUids: Map<String, Boolean>,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onUserClick: (WeiboUserSummary) -> Unit,
    onFollowToggle: (WeiboUserSummary) -> Unit,
) {
    val listState = rememberLazyListState()
    val shouldLoadMore by remember(bucket.items.size, bucket.hasMore, bucket.isLoadingMore) {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total >= 6 && last >= total - 3 && bucket.hasMore && !bucket.isLoadingMore && !bucket.isLoading
        }
    }
    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) onLoadMore()
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(vertical = 6.dp),
    ) {
        when {
            bucket.isLoading && bucket.items.isEmpty() -> {
                item(key = "search_users_loading") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 76.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        OjoDangoWaveLoadingIndicator()
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "正在搜索用户…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            bucket.errorMessage != null && bucket.items.isEmpty() -> {
                item(key = "search_users_error") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 32.dp, vertical = 72.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = bucket.errorMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        TextButton(onClick = onRetry) {
                            Text("点击重试")
                        }
                    }
                }
            }

            bucket.items.isEmpty() -> {
                item(key = "search_users_empty") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 76.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "未找到相关用户",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            else -> {
                items(
                    items = bucket.items,
                    key = { "su_${it.uid}" },
                    contentType = { "user_row" },
                ) { user ->
                    UserSummaryRow(
                        user = user,
                        isUpdatingFollow = updatingFollowUids[user.uid] == true,
                        onClick = { onUserClick(user) },
                        onFollowClick = { onFollowToggle(user) },
                    )
                }
                if (bucket.isLoadingMore) {
                    item(key = "search_users_loading_more") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 18.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            OjoDangoWaveLoadingIndicator(compact = true)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Shared user row used by both SearchScreen ("找人" tab) and RelationListScreen ("关注/粉丝").
 */
@Composable
fun UserSummaryRow(
    user: WeiboUserSummary,
    isUpdatingFollow: Boolean,
    onClick: () -> Unit,
    onFollowClick: () -> Unit,
    showGroupButton: Boolean = false,
    onGroupClick: () -> Unit = {},
) {
    val relation = user.followRelation
    val isFollowed = relation != FollowRelation.NOT_FOLLOWING

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            if (user.avatarUrl.isNotBlank()) {
                AsyncImage(
                    model = user.avatarUrl,
                    contentDescription = user.screenName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text(
                    text = user.screenName.firstOrNull()?.toString() ?: "眼",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = user.screenName,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (user.verified) {
                    OjoVerifiedBadge(size = 13.5.dp)
                }
            }
            val subText = user.description.ifBlank { user.verifiedReason }
            if (subText.isNotBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subText,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (user.followersCount > 0L) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "粉丝 ${formatUserCount(user.followersCount)}",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                )
            }
        }

        Spacer(modifier = Modifier.width(8.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (showGroupButton && isFollowed) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier
                        .height(30.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(onClick = onGroupClick),
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "分组",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Button(
                onClick = onFollowClick,
                enabled = !isUpdatingFollow,
                shape = RoundedCornerShape(16.dp),
                colors = if (isFollowed) {
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    )
                } else {
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    )
                },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.height(30.dp),
            ) {
                Text(
                    text = if (isUpdatingFollow) "…" else relation.label,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

private fun formatUserCount(value: Long): String = when {
    value >= 100_000_000L -> String.format(Locale.US, "%.1f亿", value / 100_000_000.0)
    value >= 10_000L -> String.format(Locale.US, "%.1f万", value / 10_000.0)
    else -> value.toString()
}
