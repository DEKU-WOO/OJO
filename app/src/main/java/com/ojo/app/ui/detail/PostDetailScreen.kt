package com.ojo.app.ui.detail

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Favorite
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
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowRgb565
import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.db.model.MediaType
import com.ojo.app.data.db.model.PostMediaItem
import com.ojo.app.data.db.model.RetweetedPostPayload
import com.ojo.app.data.detail.CommentSortMode
import com.ojo.app.data.detail.DetailTab
import com.ojo.app.data.detail.WeiboCommentItem
import com.ojo.app.data.detail.WeiboRepostItem
import com.ojo.app.data.feed.WeiboFeedParser
import com.ojo.app.ui.components.InlineVideoCard
import com.ojo.app.ui.components.OjoDangoAiIcon
import com.ojo.app.ui.components.OjoDangoWaveLoadingIndicator
import com.ojo.app.ui.components.OjoVerifiedBadge
import com.ojo.app.ui.components.PostMediaCard
import com.ojo.app.ui.components.RepostBlock
import com.ojo.app.ui.components.formatCount
import com.ojo.app.ui.components.formatRelativeTime
import com.ojo.app.ui.components.highlightWeiboText
import com.ojo.app.ui.components.rememberDisplayCornerRadius
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

private val DetailJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
}

private const val DUAL_MODE_LONG_PRESS_MS = 280L

@OptIn(ExperimentalSharedTransitionApi::class, ExperimentalMaterial3Api::class)
@Composable
fun PostDetailScreen(
    postId: String,
    viewModel: PostDetailViewModel,
    onBack: () -> Unit,
    onOpenNestedPost: (String) -> Unit,
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: AnimatedVisibilityScope? = null,
    sharedBoundsKey: String? = null,
    boundsTransform: BoundsTransform? = null,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val displayCornerRadius = rememberDisplayCornerRadius()

    fun showMessage(msg: String) {
        scope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(msg)
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.toastEvents.collect { message ->
            showMessage(message)
        }
    }

    val activeCommentBucket = uiState.activeCommentBucket
    val repostsBucket = uiState.repostsBucket

    // Auto-load next page when scrolled near bottom
    val shouldLoadMore by remember(uiState.activeTab, activeCommentBucket, repostsBucket) {
        derivedStateOf {
            val layoutInfo = listState.layoutInfo
            val total = layoutInfo.totalItemsCount
            val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= total - 3
        }
    }
    LaunchedEffect(shouldLoadMore, uiState.activeTab, uiState.commentSortMode) {
        if (shouldLoadMore) {
            viewModel.loadMoreActiveTab()
        }
    }

    val containerModifier = if (
        sharedTransitionScope != null &&
        animatedVisibilityScope != null &&
        sharedBoundsKey != null
    ) {
        with(sharedTransitionScope) {
            if (boundsTransform != null) {
                Modifier.sharedBounds(
                    sharedContentState = rememberSharedContentState(key = sharedBoundsKey),
                    animatedVisibilityScope = animatedVisibilityScope,
                    boundsTransform = boundsTransform,
                )
            } else {
                Modifier.sharedBounds(
                    sharedContentState = rememberSharedContentState(key = sharedBoundsKey),
                    animatedVisibilityScope = animatedVisibilityScope,
                )
            }
        }
    } else {
        Modifier
    }

    Scaffold(
        modifier = containerModifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .imePadding()
                    .navigationBarsPadding(),
            )
        },
        topBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                tonalElevation = 0.dp,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .height(56.dp)
                        .padding(horizontal = 8.dp),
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
        },
    ) { innerPadding ->
        val post = uiState.post
        when {
            uiState.isLoadingPost && post == null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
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
                        .padding(innerPadding)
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
                val postComposerExpanded = activeComposer != null &&
                    !activeComposer.target.inFloorSheet &&
                    (activeComposer.target is InlineComposerTarget.PostComment ||
                        activeComposer.target is InlineComposerTarget.PostRepost)

                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .imePadding()
                        .navigationBarsPadding(),
                    contentPadding = PaddingValues(bottom = 28.dp),
                ) {
                    // Single non-sticky scrollable header: post content + centered 5-button bar + inline post composer + sort capsule
                    item(key = "detail_post_header_${post.id}") {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            DetailPostHeaderBody(
                                post = post,
                                onFetchRetweetLongText = { rtId -> viewModel.fetchRetweetLongText(rtId) },
                                onOpenRetweetPost = { rtId -> onOpenNestedPost(rtId) },
                                onHint = ::showMessage,
                            )

                            DetailPostActionRow(
                                post = post,
                                activeTab = uiState.activeTab,
                                onShortPressRepost = { viewModel.selectTab(DetailTab.REPOSTS) },
                                onLongPressRepost = { viewModel.openPostRepostComposer() },
                                onShortPressComment = { viewModel.selectTab(DetailTab.COMMENTS) },
                                onLongPressComment = { viewModel.openPostCommentComposer() },
                                onLongPressLike = { viewModel.toggleLike() },
                                onToggleFavorite = { viewModel.toggleFavorite() },
                                onLongImageSharePlaceholder = { showMessage("生成长图分享 · Phase 2B 接入") },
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
                                if (activeComposer != null) {
                                    InlineComposerCard(
                                        state = activeComposer,
                                        onTextChange = viewModel::updateComposerText,
                                        onDualCommentChange = viewModel::updateComposerDualComment,
                                        onCancel = viewModel::dismissInlineComposer,
                                        onSubmit = viewModel::submitInlineComposer,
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
                                        onSelectSortMode = viewModel::selectCommentSortMode,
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
                                        DetailLoadingRow("正在加载评论…")
                                    }
                                }

                                activeCommentBucket.errorMessage != null && activeCommentBucket.items.isEmpty() -> {
                                    item(key = "comments_error") {
                                        DetailErrorRetryRow(
                                            message = activeCommentBucket.errorMessage,
                                            onRetry = viewModel::refreshActiveTab,
                                        )
                                    }
                                }

                                activeCommentBucket.items.isEmpty() -> {
                                    item(key = "comments_empty") {
                                        DetailEmptyRow("暂无评论，长按上方「评论」抢沙发")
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
                                        DetailCommentRow(
                                            comment = comment,
                                            showPreviewThread = true,
                                            inlineComposer = if (isCommentInlineExpanded) activeComposer else null,
                                            onOpenFloorThread = { viewModel.openFloorThread(comment) },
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
                                            onComposerTextChange = viewModel::updateComposerText,
                                            onComposerDualCommentChange = viewModel::updateComposerDualComment,
                                            onComposerCancel = viewModel::dismissInlineComposer,
                                            onComposerSubmit = viewModel::submitInlineComposer,
                                            onPreviewImageClick = { showMessage("全屏看图 · Phase 2B 接入") },
                                        )
                                    }
                                    if (activeCommentBucket.isLoadingMore) {
                                        item(key = "comments_loading_more") {
                                            DetailLoadingRow("正在加载更多评论…", compact = true)
                                        }
                                    }
                                }
                            }
                        }

                        DetailTab.REPOSTS -> {
                            when {
                                repostsBucket.isLoading && repostsBucket.items.isEmpty() -> {
                                    item(key = "reposts_loading") {
                                        DetailLoadingRow("正在加载转发记录…")
                                    }
                                }

                                repostsBucket.errorMessage != null && repostsBucket.items.isEmpty() -> {
                                    item(key = "reposts_error") {
                                        DetailErrorRetryRow(
                                            message = repostsBucket.errorMessage,
                                            onRetry = viewModel::refreshActiveTab,
                                        )
                                    }
                                }

                                repostsBucket.items.isEmpty() -> {
                                    item(key = "reposts_empty") {
                                        DetailEmptyRow("暂无转发记录，长按上方「转发」表达态度")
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
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Floor Thread (楼中楼) ModalBottomSheet with skipPartiallyExpanded = true and dynamic physical display corner radius
    val floorSheet = uiState.activeFloorSheet
    if (floorSheet != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = viewModel::dismissFloorThread,
            sheetState = sheetState,
            shape = RoundedCornerShape(topStart = displayCornerRadius, topEnd = displayCornerRadius),
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            FloorThreadSheetContent(
                state = floorSheet,
                inlineComposer = uiState.inlineComposer?.takeIf { it.target.inFloorSheet },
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
                onComposerTextChange = viewModel::updateComposerText,
                onComposerDualCommentChange = viewModel::updateComposerDualComment,
                onComposerCancel = viewModel::dismissInlineComposer,
                onComposerSubmit = viewModel::submitInlineComposer,
                onLoadMore = viewModel::loadMoreFloorReplies,
            )
        }
    }
}

@Composable
private fun DetailPostHeaderBody(
    post: PostEntity,
    onFetchRetweetLongText: suspend (String) -> Result<String>,
    onOpenRetweetPost: (String) -> Unit,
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
    val annotatedBody = remember(displayBody, accentColor) {
        highlightWeiboText(displayBody, accentColor)
    }
    val retweeted = remember(post.retweetedJson) {
        post.retweetedJson?.takeIf { it.isNotBlank() }?.let { raw ->
            runCatching { DetailJson.decodeFromString<RetweetedPostPayload>(raw) }.getOrNull()
        }
    }
    val timeAndSource = remember(post.createdAtMillis, post.createdAtRaw, post.source) {
        val timeText = formatRelativeTime(post.createdAtMillis, post.createdAtRaw)
        if (post.source.isNotBlank()) "$timeText · 来自 ${post.source}" else timeText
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
            AsyncImage(
                model = post.authorAvatarUrl,
                contentDescription = post.authorName,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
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
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (post.authorVerified) {
                        OjoVerifiedBadge(size = 14.dp)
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
                )
            }
            OjoDangoAiIcon(
                onClick = { onHint("团子 AI 摘要 · Phase 4 接入") },
                iconSize = 20.dp,
            )
        }

        if (displayBody.isNotBlank()) {
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = annotatedBody,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontSize = 15.5.sp,
                    lineHeight = 24.sp,
                ),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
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
                )
            }
        }

        if (videoItem != null) {
            Spacer(modifier = Modifier.height(12.dp))
            Box(modifier = Modifier.padding(horizontal = 20.dp)) {
                InlineVideoCard(
                    video = videoItem,
                    onActionClick = onHint,
                )
            }
        }

        if (imageItems.isNotEmpty()) {
            Spacer(modifier = Modifier.height(12.dp))
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val maxContentWidth = (maxWidth - 40.dp).coerceAtLeast(160.dp)
                val maxCardWidth = (maxContentWidth * 0.84f).coerceAtLeast(120.dp)
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(
                        items = imageItems,
                        key = { index, item -> "detail_${post.id}_img_${index}_${item.bmiddleUrl}" },
                    ) { _, media ->
                        PostMediaCard(
                            media = media,
                            galleryHeight = 208.dp,
                            maxCardWidth = maxCardWidth,
                            cornerRadius = 12.dp,
                            onDownloadClick = { onHint("原图下载 · Phase 2B 接入 MediaStore") },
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
        // 1. Repost: short press switches list to reposts, long press opens inline repost composer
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

        // 2. Comment: short press switches list to comments, long press opens inline comment composer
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

        // 3. Like: short press intentionally ignored to prevent accidental touches; long press toggles like
        DetailDualModeActionButton(
            icon = if (post.liked) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
            label = if (post.attitudesCount > 0) formatCount(post.attitudesCount) else "赞",
            tint = if (post.liked) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            onShortClick = null,
            onLongClick = onLongPressLike,
            modifier = Modifier.weight(1f),
        )

        // 4. Favorite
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
            Icon(
                imageVector = if (post.favorited) Icons.Rounded.Bookmark else Icons.Outlined.BookmarkBorder,
                contentDescription = if (post.favorited) "取消收藏" else "收藏",
                tint = if (post.favorited) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(19.5.dp),
            )
        }

        // 5. More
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
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(18.5.dp),
        )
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
    showPreviewThread: Boolean,
    inlineComposer: InlineComposerState?,
    onOpenFloorThread: (() -> Unit)?,
    onLongPressReply: () -> Unit,
    onLongPressRepost: () -> Unit,
    onLongPressCopy: () -> Unit,
    onLongPressLike: () -> Unit,
    onComposerTextChange: (String) -> Unit,
    onComposerDualCommentChange: (Boolean) -> Unit,
    onComposerCancel: () -> Unit,
    onComposerSubmit: () -> Unit,
    onPreviewImageClick: () -> Unit,
) {
    val accentColor = MaterialTheme.colorScheme.primary
    val context = LocalContext.current
    val density = LocalDensity.current
    val imeBottomPx = WindowInsets.ime.getBottom(density)
    val itemBringIntoViewRequester = remember { BringIntoViewRequester() }
    val composerBringIntoViewRequester = remember { BringIntoViewRequester() }

    val annotatedBody = remember(comment.textPlain, accentColor) {
        highlightWeiboText(comment.textPlain, accentColor)
    }
    val metaText = remember(comment.createdAtDisplay, comment.source) {
        if (comment.source.isNotBlank()) "${comment.createdAtDisplay} · ${comment.source}" else comment.createdAtDisplay
    }

    // Keep both the target comment text and the inline composer action buttons visible above IME
    val isExpanded = inlineComposer != null
    LaunchedEffect(isExpanded, inlineComposer?.text?.length, imeBottomPx) {
        if (isExpanded) {
            delay(90)
            runCatching { itemBringIntoViewRequester.bringIntoView() }
            runCatching { composerBringIntoViewRequester.bringIntoView() }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .bringIntoViewRequester(itemBringIntoViewRequester)
            .animateContentSize(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            )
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
            AsyncImage(
                model = comment.authorAvatarUrl,
                contentDescription = comment.authorName,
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
                        text = comment.authorName,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (comment.authorVerified) {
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

        Column(modifier = Modifier.padding(start = 44.dp)) {
            if (comment.textPlain.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = annotatedBody,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 14.sp,
                        lineHeight = 21.sp,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            if (comment.picUrl.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                AsyncImage(
                    model = remember(comment.picUrl, context) {
                        ImageRequest.Builder(context)
                            .data(comment.picUrl)
                            .allowRgb565(false)
                            .build()
                    },
                    contentDescription = "评论配图",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(width = 148.dp, height = 112.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .clickable(onClick = onPreviewImageClick),
                )
            }

            // Compact 4-button long-press-only interaction bar: Reply / Repost / Copy / Like
            Spacer(modifier = Modifier.height(8.dp))
            CommentFourButtonBar(
                likesCount = comment.likesCount,
                liked = comment.liked,
                onLongPressReply = onLongPressReply,
                onLongPressRepost = onLongPressRepost,
                onLongPressCopy = onLongPressCopy,
                onLongPressLike = onLongPressLike,
            )

            // Inline 3-line dynamic composer pushed down in place right under the 4-button bar
            AnimatedVisibility(
                visible = inlineComposer != null,
                enter = expandVertically(expandFrom = Alignment.Top) + fadeIn(),
                exit = shrinkVertically(shrinkTowards = Alignment.Top) + fadeOut(),
            ) {
                if (inlineComposer != null) {
                    InlineComposerCard(
                        state = inlineComposer,
                        onTextChange = onComposerTextChange,
                        onDualCommentChange = onComposerDualCommentChange,
                        onCancel = onComposerCancel,
                        onSubmit = onComposerSubmit,
                        modifier = Modifier
                            .padding(top = 8.dp)
                            .bringIntoViewRequester(composerBringIntoViewRequester),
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
                            val replyAnnotated = remember(reply.authorName, reply.textPlain, accentColor) {
                                highlightWeiboText("${reply.authorName}: ${reply.textPlain}", accentColor)
                            }
                            Text(
                                text = replyAnnotated,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 12.5.sp,
                                    lineHeight = 18.sp,
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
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
            onLongClick = onLongPressReply,
        )
        CommentMiniActionButton(
            icon = Icons.Outlined.Repeat,
            label = "转发",
            tint = muted,
            onLongClick = onLongPressRepost,
        )
        CommentMiniActionButton(
            icon = Icons.Outlined.ContentCopy,
            label = "复制",
            tint = muted,
            onLongClick = onLongPressCopy,
        )
        CommentMiniActionButton(
            icon = if (liked) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
            label = if (likesCount > 0) formatCount(likesCount) else "赞",
            tint = if (liked) accent else muted,
            onLongClick = onLongPressLike,
        )
    }
}

@Composable
private fun CommentMiniActionButton(
    icon: ImageVector,
    label: String,
    tint: Color,
    onLongClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .ojoDualModeGestures(
                onShortClick = null,
                onLongClick = onLongClick,
            )
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(14.5.dp),
        )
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
    onTextChange: (String) -> Unit,
    onDualCommentChange: (Boolean) -> Unit,
    onCancel: () -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val density = LocalDensity.current
    val imeBottomPx = WindowInsets.ime.getBottom(density)
    val selfBringIntoViewRequester = remember { BringIntoViewRequester() }

    val placeholder = when (val t = state.target) {
        is InlineComposerTarget.PostComment -> "友善评论，说说你的看法…"
        is InlineComposerTarget.PostRepost -> "说说分享心得…（留空默认转发微博）"
        is InlineComposerTarget.ReplyComment -> "回复 @${t.replyToUserName}…"
        is InlineComposerTarget.RepostComment -> "转发评论并分享…"
    }
    val showDualCommentCheck = state.target is InlineComposerTarget.PostRepost ||
        state.target is InlineComposerTarget.RepostComment
    val canSubmit = !state.isSubmitting &&
        (showDualCommentCheck || state.text.isNotBlank())

    LaunchedEffect(Unit) {
        delay(60)
        runCatching { focusRequester.requestFocus() }
        keyboardController?.show()
    }

    LaunchedEffect(state.text.length, imeBottomPx) {
        delay(60)
        runCatching { selfBringIntoViewRequester.bringIntoView() }
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
        modifier = modifier
            .fillMaxWidth()
            .bringIntoViewRequester(selfBringIntoViewRequester),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 10.dp, top = 10.dp, bottom = 8.dp),
        ) {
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
                    value = state.text,
                    onValueChange = onTextChange,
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

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                if (showDualCommentCheck) {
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
                            modifier = Modifier.size(32.dp),
                        )
                        Text(
                            text = "同时评论给原博",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.width(1.dp))
                }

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
        }
    }
}

@Composable
private fun DetailRepostRow(repost: WeiboRepostItem) {
    val accentColor = MaterialTheme.colorScheme.primary
    val annotatedBody = remember(repost.textPlain, accentColor) {
        highlightWeiboText(repost.textPlain, accentColor)
    }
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
            text = annotatedBody,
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
    inlineComposer: InlineComposerState?,
    onLongPressReply: (WeiboCommentItem) -> Unit,
    onLongPressRepost: (WeiboCommentItem) -> Unit,
    onLongPressCopy: (WeiboCommentItem) -> Unit,
    onLongPressLike: (WeiboCommentItem) -> Unit,
    onComposerTextChange: (String) -> Unit,
    onComposerDualCommentChange: (Boolean) -> Unit,
    onComposerCancel: () -> Unit,
    onComposerSubmit: () -> Unit,
    onLoadMore: () -> Unit,
) {
    val listState = rememberLazyListState()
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

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight(0.84f)
            .imePadding()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "评论回复 (${maxOf(state.rootComment.totalReplyCount, state.replies.size)})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item(key = "floor_root_${state.rootComment.id}") {
                val rootComposerExpanded = inlineComposer != null && when (val t = inlineComposer.target) {
                    is InlineComposerTarget.ReplyComment -> t.targetCommentId == state.rootComment.id
                    is InlineComposerTarget.RepostComment -> t.comment.id == state.rootComment.id
                    else -> false
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    DetailCommentRow(
                        comment = state.rootComment.copy(previewReplies = emptyList(), totalReplyCount = 0),
                        showPreviewThread = false,
                        inlineComposer = if (rootComposerExpanded) inlineComposer else null,
                        onOpenFloorThread = null,
                        onLongPressReply = { onLongPressReply(state.rootComment) },
                        onLongPressRepost = { onLongPressRepost(state.rootComment) },
                        onLongPressCopy = { onLongPressCopy(state.rootComment) },
                        onLongPressLike = { onLongPressLike(state.rootComment) },
                        onComposerTextChange = onComposerTextChange,
                        onComposerDualCommentChange = onComposerDualCommentChange,
                        onComposerCancel = onComposerCancel,
                        onComposerSubmit = onComposerSubmit,
                        onPreviewImageClick = {},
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
                        items = state.replies,
                        key = { "floor_child_${it.id}" },
                    ) { child ->
                        val childComposerExpanded = inlineComposer != null && when (val t = inlineComposer.target) {
                            is InlineComposerTarget.ReplyComment -> t.targetCommentId == child.id
                            is InlineComposerTarget.RepostComment -> t.comment.id == child.id
                            else -> false
                        }
                        DetailCommentRow(
                            comment = child.copy(previewReplies = emptyList(), totalReplyCount = 0),
                            showPreviewThread = false,
                            inlineComposer = if (childComposerExpanded) inlineComposer else null,
                            onOpenFloorThread = null,
                            onLongPressReply = { onLongPressReply(child) },
                            onLongPressRepost = { onLongPressRepost(child) },
                            onLongPressCopy = { onLongPressCopy(child) },
                            onLongPressLike = { onLongPressLike(child) },
                            onComposerTextChange = onComposerTextChange,
                            onComposerDualCommentChange = onComposerDualCommentChange,
                            onComposerCancel = onComposerCancel,
                            onComposerSubmit = onComposerSubmit,
                            onPreviewImageClick = {},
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
