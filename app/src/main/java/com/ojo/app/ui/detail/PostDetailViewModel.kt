package com.ojo.app.ui.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.detail.CommentSortMode
import com.ojo.app.data.detail.DetailTab
import com.ojo.app.data.detail.PostDetailRepository
import com.ojo.app.data.detail.WeiboCommentItem
import com.ojo.app.data.detail.WeiboRepostItem
import com.ojo.app.data.network.PostChangeBus
import com.ojo.app.data.network.PostChangeEvent
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CommentBucketState(
    val items: List<WeiboCommentItem> = emptyList(),
    val nextMaxId: Long = 0L,
    val nextMaxIdType: Int = 0,
    val totalCount: Int = 0,
    val hasMore: Boolean = false,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val hasLoadedOnce: Boolean = false,
    val errorMessage: String? = null,
)

data class RepostBucketState(
    val items: List<WeiboRepostItem> = emptyList(),
    val nextPage: Int = 1,
    val totalCount: Int = 0,
    val hasMore: Boolean = false,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val hasLoadedOnce: Boolean = false,
    val errorMessage: String? = null,
)

data class FloorThreadState(
    val rootComment: WeiboCommentItem,
    val replies: List<WeiboCommentItem> = emptyList(),
    val nextMaxId: Long = 0L,
    val nextMaxIdType: Int = 0,
    val hasMore: Boolean = false,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val errorMessage: String? = null,
)

sealed interface InlineComposerTarget {
    val inFloorSheet: Boolean

    data object PostComment : InlineComposerTarget {
        override val inFloorSheet: Boolean = false
    }

    data object PostRepost : InlineComposerTarget {
        override val inFloorSheet: Boolean = false
    }

    data class ReplyComment(
        val rootCommentId: String,
        val targetCommentId: String,
        val replyToUserName: String,
        override val inFloorSheet: Boolean,
    ) : InlineComposerTarget

    data class RepostComment(
        val comment: WeiboCommentItem,
        override val inFloorSheet: Boolean,
    ) : InlineComposerTarget
}

data class InlineComposerState(
    val target: InlineComposerTarget,
    val text: String = "",
    val dualComment: Boolean = false,
    val isSubmitting: Boolean = false,
)

data class PostDetailUiState(
    val post: PostEntity? = null,
    val isLoadingPost: Boolean = true,
    val postError: String? = null,
    val activeTab: DetailTab = DetailTab.COMMENTS,
    val commentSortMode: CommentSortMode = CommentSortMode.HOT,
    val hotCommentsBucket: CommentBucketState = CommentBucketState(),
    val timeCommentsBucket: CommentBucketState = CommentBucketState(),
    val repostsBucket: RepostBucketState = RepostBucketState(),
    val activeFloorSheet: FloorThreadState? = null,
    val inlineComposer: InlineComposerState? = null,
) {
    val activeCommentBucket: CommentBucketState
        get() = when (commentSortMode) {
            CommentSortMode.HOT -> hotCommentsBucket
            CommentSortMode.TIME -> timeCommentsBucket
        }
}

class PostDetailViewModel(
    private val postId: String,
    initialTab: DetailTab,
    private val repository: PostDetailRepository,
    private val postChangeBus: PostChangeBus,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        PostDetailUiState(activeTab = initialTab),
    )
    val uiState: StateFlow<PostDetailUiState> = _uiState.asStateFlow()

    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

    init {
        observePostChanges()
        loadInitial()
    }

    private fun observePostChanges() {
        viewModelScope.launch {
            postChangeBus.postChanges.collect { event ->
                if (event.postId != postId) return@collect
                _uiState.update { state ->
                    val current = state.post ?: return@update state
                    val updated = when (event) {
                        is PostChangeEvent.LikeChanged -> current.copy(
                            liked = event.liked,
                            attitudesCount = event.likesCount ?: current.attitudesCount,
                        )
                        is PostChangeEvent.FavoriteChanged -> current.copy(
                            favorited = event.favorited,
                        )
                        is PostChangeEvent.CommentCountChanged -> current.copy(
                            commentsCount = event.latestCount
                                ?: (current.commentsCount + event.delta).coerceAtLeast(0),
                        )
                        is PostChangeEvent.RepostCountChanged -> current.copy(
                            repostsCount = event.latestCount
                                ?: (current.repostsCount + event.delta).coerceAtLeast(0),
                        )
                        is PostChangeEvent.PostDeleted,
                        is PostChangeEvent.PostCreated,
                        -> current
                    }
                    state.copy(post = updated)
                }
            }
        }
    }

    fun loadInitial() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingPost = true, postError = null) }
            repository.loadPost(postId)
                .onSuccess { loaded ->
                    _uiState.update { it.copy(post = loaded, isLoadingPost = false) }
                    when (_uiState.value.activeTab) {
                        DetailTab.COMMENTS -> ensureCommentsLoaded(_uiState.value.commentSortMode)
                        DetailTab.REPOSTS -> ensureRepostsLoaded()
                    }
                }
                .onFailure { t ->
                    _uiState.update {
                        it.copy(
                            isLoadingPost = false,
                            postError = t.message ?: "微博详情加载失败",
                        )
                    }
                }
        }
    }

    fun selectTab(tab: DetailTab) {
        if (_uiState.value.activeTab == tab) return
        _uiState.update { state ->
            val composer = state.inlineComposer
            val shouldClosePostComposer = composer?.target is InlineComposerTarget.PostComment ||
                composer?.target is InlineComposerTarget.PostRepost
            state.copy(
                activeTab = tab,
                inlineComposer = if (shouldClosePostComposer) null else composer,
            )
        }
        when (tab) {
            DetailTab.COMMENTS -> ensureCommentsLoaded(_uiState.value.commentSortMode)
            DetailTab.REPOSTS -> ensureRepostsLoaded()
        }
    }

    fun selectCommentSortMode(mode: CommentSortMode) {
        if (_uiState.value.commentSortMode == mode) return
        _uiState.update { it.copy(commentSortMode = mode) }
        ensureCommentsLoaded(mode)
    }

    fun refreshActiveTab() {
        when (_uiState.value.activeTab) {
            DetailTab.COMMENTS -> loadCommentsFirstPage(_uiState.value.commentSortMode)
            DetailTab.REPOSTS -> loadRepostsFirstPage()
        }
    }

    fun loadMoreActiveTab() {
        when (_uiState.value.activeTab) {
            DetailTab.COMMENTS -> loadMoreComments(_uiState.value.commentSortMode)
            DetailTab.REPOSTS -> loadMoreReposts()
        }
    }

    private fun ensureCommentsLoaded(mode: CommentSortMode) {
        val bucket = bucketFor(mode)
        if (!bucket.hasLoadedOnce && !bucket.isLoading) {
            loadCommentsFirstPage(mode)
        }
    }

    private fun ensureRepostsLoaded() {
        val bucket = _uiState.value.repostsBucket
        if (!bucket.hasLoadedOnce && !bucket.isLoading) {
            loadRepostsFirstPage()
        }
    }

    fun loadCommentsFirstPage(mode: CommentSortMode) {
        val post = _uiState.value.post ?: return
        val currentBucket = bucketFor(mode)
        if (currentBucket.isLoading) return

        updateCommentBucket(mode) {
            it.copy(isLoading = true, errorMessage = null)
        }
        viewModelScope.launch {
            repository.fetchComments(
                postId = post.id,
                mid = post.mid,
                sortMode = mode,
                maxId = 0L,
                maxIdType = 0,
            ).onSuccess { page ->
                updateCommentBucket(mode) {
                    it.copy(
                        items = page.items,
                        nextMaxId = page.nextMaxId,
                        nextMaxIdType = page.nextMaxIdType,
                        totalCount = page.totalCount,
                        hasMore = page.hasMore,
                        isLoading = false,
                        isLoadingMore = false,
                        hasLoadedOnce = true,
                        errorMessage = null,
                    )
                }
            }.onFailure { t ->
                updateCommentBucket(mode) {
                    it.copy(
                        isLoading = false,
                        errorMessage = t.message ?: "评论加载失败",
                    )
                }
            }
        }
    }

    private fun loadMoreComments(mode: CommentSortMode) {
        val post = _uiState.value.post ?: return
        val bucket = bucketFor(mode)
        if (bucket.isLoading || bucket.isLoadingMore || !bucket.hasMore || bucket.nextMaxId <= 0L) return

        updateCommentBucket(mode) { it.copy(isLoadingMore = true) }
        viewModelScope.launch {
            repository.fetchComments(
                postId = post.id,
                mid = post.mid,
                sortMode = mode,
                maxId = bucket.nextMaxId,
                maxIdType = bucket.nextMaxIdType,
            ).onSuccess { page ->
                updateCommentBucket(mode) { existing ->
                    val existingIds = existing.items.asSequence().map { it.id }.toHashSet()
                    val appended = page.items.filter { it.id !in existingIds }
                    existing.copy(
                        items = existing.items + appended,
                        nextMaxId = page.nextMaxId,
                        nextMaxIdType = page.nextMaxIdType,
                        totalCount = page.totalCount.coerceAtLeast(existing.totalCount),
                        hasMore = page.hasMore && appended.isNotEmpty(),
                        isLoadingMore = false,
                    )
                }
            }.onFailure { t ->
                updateCommentBucket(mode) { it.copy(isLoadingMore = false) }
                _toastEvents.tryEmit(t.message ?: "加载更多评论失败")
            }
        }
    }

    fun loadRepostsFirstPage() {
        val post = _uiState.value.post ?: return
        if (_uiState.value.repostsBucket.isLoading) return

        _uiState.update {
            it.copy(repostsBucket = it.repostsBucket.copy(isLoading = true, errorMessage = null))
        }
        viewModelScope.launch {
            repository.fetchReposts(postId = post.id, page = 1)
                .onSuccess { page ->
                    _uiState.update {
                        it.copy(
                            repostsBucket = RepostBucketState(
                                items = page.items,
                                nextPage = page.nextPage,
                                totalCount = page.totalCount,
                                hasMore = page.hasMore,
                                isLoading = false,
                                isLoadingMore = false,
                                hasLoadedOnce = true,
                                errorMessage = null,
                            ),
                        )
                    }
                }
                .onFailure { t ->
                    _uiState.update {
                        it.copy(
                            repostsBucket = it.repostsBucket.copy(
                                isLoading = false,
                                errorMessage = t.message ?: "转发列表加载失败",
                            ),
                        )
                    }
                }
        }
    }

    private fun loadMoreReposts() {
        val post = _uiState.value.post ?: return
        val bucket = _uiState.value.repostsBucket
        if (bucket.isLoading || bucket.isLoadingMore || !bucket.hasMore) return

        _uiState.update {
            it.copy(repostsBucket = it.repostsBucket.copy(isLoadingMore = true))
        }
        viewModelScope.launch {
            repository.fetchReposts(postId = post.id, page = bucket.nextPage)
                .onSuccess { page ->
                    _uiState.update { state ->
                        val existing = state.repostsBucket
                        val existingIds = existing.items.asSequence().map { it.id }.toHashSet()
                        val appended = page.items.filter { it.id !in existingIds }
                        state.copy(
                            repostsBucket = existing.copy(
                                items = existing.items + appended,
                                nextPage = page.nextPage,
                                totalCount = page.totalCount.coerceAtLeast(existing.totalCount),
                                hasMore = page.hasMore && appended.isNotEmpty(),
                                isLoadingMore = false,
                            ),
                        )
                    }
                }
                .onFailure { t ->
                    _uiState.update {
                        it.copy(repostsBucket = it.repostsBucket.copy(isLoadingMore = false))
                    }
                    _toastEvents.tryEmit(t.message ?: "加载更多转发失败")
                }
        }
    }

    fun openFloorThread(comment: WeiboCommentItem) {
        _uiState.update {
            it.copy(
                activeFloorSheet = FloorThreadState(
                    rootComment = comment,
                    isLoading = true,
                ),
                inlineComposer = null,
            )
        }
        viewModelScope.launch {
            repository.fetchChildComments(rootCommentId = comment.id, maxId = 0L, maxIdType = 0)
                .onSuccess { page ->
                    _uiState.update { state ->
                        val sheet = state.activeFloorSheet ?: return@update state
                        if (sheet.rootComment.id != comment.id) return@update state
                        state.copy(
                            activeFloorSheet = sheet.copy(
                                replies = page.items,
                                nextMaxId = page.nextMaxId,
                                nextMaxIdType = page.nextMaxIdType,
                                hasMore = page.hasMore,
                                isLoading = false,
                                errorMessage = null,
                            ),
                        )
                    }
                }
                .onFailure { t ->
                    _uiState.update { state ->
                        val sheet = state.activeFloorSheet ?: return@update state
                        state.copy(
                            activeFloorSheet = sheet.copy(
                                isLoading = false,
                                errorMessage = t.message ?: "楼中楼加载失败",
                            ),
                        )
                    }
                }
        }
    }

    fun loadMoreFloorReplies() {
        val sheet = _uiState.value.activeFloorSheet ?: return
        if (sheet.isLoading || sheet.isLoadingMore || !sheet.hasMore || sheet.nextMaxId <= 0L) return

        _uiState.update {
            it.copy(activeFloorSheet = sheet.copy(isLoadingMore = true))
        }
        viewModelScope.launch {
            repository.fetchChildComments(
                rootCommentId = sheet.rootComment.id,
                maxId = sheet.nextMaxId,
                maxIdType = sheet.nextMaxIdType,
            ).onSuccess { page ->
                _uiState.update { state ->
                    val current = state.activeFloorSheet ?: return@update state
                    if (current.rootComment.id != sheet.rootComment.id) return@update state
                    val existingIds = current.replies.asSequence().map { it.id }.toHashSet()
                    val appended = page.items.filter { it.id !in existingIds }
                    state.copy(
                        activeFloorSheet = current.copy(
                            replies = current.replies + appended,
                            nextMaxId = page.nextMaxId,
                            nextMaxIdType = page.nextMaxIdType,
                            hasMore = page.hasMore && appended.isNotEmpty(),
                            isLoadingMore = false,
                        ),
                    )
                }
            }.onFailure { t ->
                _uiState.update { state ->
                    val current = state.activeFloorSheet ?: return@update state
                    state.copy(activeFloorSheet = current.copy(isLoadingMore = false))
                }
                _toastEvents.tryEmit(t.message ?: "加载更多回复失败")
            }
        }
    }

    fun dismissFloorThread() {
        _uiState.update { state ->
            val composer = state.inlineComposer
            state.copy(
                activeFloorSheet = null,
                inlineComposer = if (composer?.target?.inFloorSheet == true) null else composer,
            )
        }
    }

    fun openPostCommentComposer() {
        _uiState.update {
            it.copy(inlineComposer = InlineComposerState(target = InlineComposerTarget.PostComment))
        }
    }

    fun openPostRepostComposer() {
        _uiState.update {
            it.copy(inlineComposer = InlineComposerState(target = InlineComposerTarget.PostRepost))
        }
    }

    fun openReplyComposer(
        rootCommentId: String,
        targetCommentId: String,
        replyToUserName: String,
        inFloorSheet: Boolean,
    ) {
        _uiState.update {
            it.copy(
                inlineComposer = InlineComposerState(
                    target = InlineComposerTarget.ReplyComment(
                        rootCommentId = rootCommentId,
                        targetCommentId = targetCommentId,
                        replyToUserName = replyToUserName,
                        inFloorSheet = inFloorSheet,
                    ),
                ),
            )
        }
    }

    fun openCommentRepostComposer(
        comment: WeiboCommentItem,
        inFloorSheet: Boolean,
    ) {
        val defaultQuote = "//@${comment.authorName}:${comment.textPlain}"
        _uiState.update {
            it.copy(
                inlineComposer = InlineComposerState(
                    target = InlineComposerTarget.RepostComment(
                        comment = comment,
                        inFloorSheet = inFloorSheet,
                    ),
                    text = defaultQuote,
                ),
            )
        }
    }

    fun dismissInlineComposer() {
        _uiState.update { it.copy(inlineComposer = null) }
    }

    fun updateComposerText(text: String) {
        _uiState.update { state ->
            val composer = state.inlineComposer ?: return@update state
            state.copy(inlineComposer = composer.copy(text = text))
        }
    }

    fun updateComposerDualComment(checked: Boolean) {
        _uiState.update { state ->
            val composer = state.inlineComposer ?: return@update state
            state.copy(inlineComposer = composer.copy(dualComment = checked))
        }
    }

    fun submitInlineComposer() {
        val state = _uiState.value
        val post = state.post ?: return
        val composer = state.inlineComposer ?: return
        if (composer.isSubmitting) return

        _uiState.update {
            it.copy(inlineComposer = composer.copy(isSubmitting = true))
        }

        viewModelScope.launch {
            when (val target = composer.target) {
                is InlineComposerTarget.PostComment -> {
                    repository.createComment(post, composer.text)
                        .onSuccess { created ->
                            _uiState.update { it.copy(inlineComposer = null) }
                            _toastEvents.tryEmit("评论已发送")
                            if (created != null) {
                                prependCommentToLoadedBuckets(created)
                            } else {
                                loadCommentsFirstPage(_uiState.value.commentSortMode)
                            }
                        }
                        .onFailure { t ->
                            _uiState.update { s ->
                                s.copy(inlineComposer = s.inlineComposer?.copy(isSubmitting = false))
                            }
                            _toastEvents.tryEmit(t.message ?: "评论发送失败")
                        }
                }

                is InlineComposerTarget.ReplyComment -> {
                    repository.replyComment(post, target.targetCommentId, composer.text)
                        .onSuccess { created ->
                            _uiState.update { it.copy(inlineComposer = null) }
                            _toastEvents.tryEmit("回复已发送")
                            val floorSheet = _uiState.value.activeFloorSheet
                            if (floorSheet != null && floorSheet.rootComment.id == target.rootCommentId) {
                                if (created != null) {
                                    _uiState.update { s ->
                                        val sheet = s.activeFloorSheet ?: return@update s
                                        s.copy(
                                            activeFloorSheet = sheet.copy(
                                                replies = listOf(created) + sheet.replies,
                                                rootComment = sheet.rootComment.copy(
                                                    totalReplyCount = sheet.rootComment.totalReplyCount + 1,
                                                ),
                                            ),
                                        )
                                    }
                                } else {
                                    openFloorThread(floorSheet.rootComment)
                                }
                            }
                            incrementCommentReplyCount(target.rootCommentId)
                        }
                        .onFailure { t ->
                            _uiState.update { s ->
                                s.copy(inlineComposer = s.inlineComposer?.copy(isSubmitting = false))
                            }
                            _toastEvents.tryEmit(t.message ?: "回复发送失败")
                        }
                }

                is InlineComposerTarget.PostRepost,
                is InlineComposerTarget.RepostComment,
                -> {
                    repository.repostPost(post, composer.text, composer.dualComment)
                        .onSuccess {
                            _uiState.update { it.copy(inlineComposer = null) }
                            _toastEvents.tryEmit("转发成功")
                            if (_uiState.value.repostsBucket.hasLoadedOnce) {
                                loadRepostsFirstPage()
                            }
                        }
                        .onFailure { t ->
                            _uiState.update { s ->
                                s.copy(inlineComposer = s.inlineComposer?.copy(isSubmitting = false))
                            }
                            _toastEvents.tryEmit(t.message ?: "转发失败")
                        }
                }
            }
        }
    }

    fun toggleCommentLike(comment: WeiboCommentItem) {
        val post = _uiState.value.post ?: return
        val prevLiked = comment.liked
        val prevCount = comment.likesCount
        val targetLiked = !prevLiked
        val targetCount = (prevCount + if (targetLiked) 1 else -1).coerceAtLeast(0)

        applyCommentLikeUpdate(comment.id, targetLiked, targetCount)

        viewModelScope.launch {
            repository.toggleCommentLike(post, comment)
                .onFailure { t ->
                    applyCommentLikeUpdate(comment.id, prevLiked, prevCount)
                    _toastEvents.tryEmit(t.message ?: "评论点赞失败，已恢复")
                }
        }
    }

    fun toggleLike() {
        val post = _uiState.value.post ?: return
        viewModelScope.launch {
            repository.toggleLike(post)
                .onFailure { t ->
                    _toastEvents.tryEmit(t.message ?: "点赞操作失败")
                }
        }
    }

    fun toggleFavorite() {
        val post = _uiState.value.post ?: return
        viewModelScope.launch {
            repository.toggleFavorite(post)
                .onFailure { t ->
                    _toastEvents.tryEmit(t.message ?: "收藏操作失败")
                }
        }
    }

    fun emitHint(message: String) {
        _toastEvents.tryEmit(message)
    }

    suspend fun fetchRetweetLongText(rtId: String): Result<String> = repository.fetchRetweetLongText(rtId)

    private fun applyCommentLikeUpdate(commentId: String, liked: Boolean, likesCount: Int) {
        fun updateList(list: List<WeiboCommentItem>): List<WeiboCommentItem> = list.map { item ->
            val updatedPreview = item.previewReplies.map { reply ->
                if (reply.id == commentId) reply.copy(liked = liked, likesCount = likesCount) else reply
            }
            if (item.id == commentId) {
                item.copy(liked = liked, likesCount = likesCount, previewReplies = updatedPreview)
            } else if (updatedPreview != item.previewReplies) {
                item.copy(previewReplies = updatedPreview)
            } else {
                item
            }
        }

        _uiState.update { state ->
            val sheet = state.activeFloorSheet
            val updatedSheet = sheet?.let { s ->
                val updatedRoot = if (s.rootComment.id == commentId) {
                    s.rootComment.copy(liked = liked, likesCount = likesCount)
                } else {
                    s.rootComment
                }
                s.copy(
                    rootComment = updatedRoot,
                    replies = updateList(s.replies),
                )
            }
            state.copy(
                hotCommentsBucket = state.hotCommentsBucket.copy(items = updateList(state.hotCommentsBucket.items)),
                timeCommentsBucket = state.timeCommentsBucket.copy(items = updateList(state.timeCommentsBucket.items)),
                activeFloorSheet = updatedSheet,
            )
        }
    }

    private fun prependCommentToLoadedBuckets(comment: WeiboCommentItem) {
        _uiState.update { state ->
            state.copy(
                hotCommentsBucket = if (state.hotCommentsBucket.hasLoadedOnce) {
                    state.hotCommentsBucket.copy(
                        items = listOf(comment) + state.hotCommentsBucket.items,
                        totalCount = state.hotCommentsBucket.totalCount + 1,
                    )
                } else {
                    state.hotCommentsBucket
                },
                timeCommentsBucket = if (state.timeCommentsBucket.hasLoadedOnce) {
                    state.timeCommentsBucket.copy(
                        items = listOf(comment) + state.timeCommentsBucket.items,
                        totalCount = state.timeCommentsBucket.totalCount + 1,
                    )
                } else {
                    state.timeCommentsBucket
                },
            )
        }
    }

    private fun incrementCommentReplyCount(rootCommentId: String) {
        fun updateList(list: List<WeiboCommentItem>): List<WeiboCommentItem> = list.map { item ->
            if (item.id == rootCommentId) {
                item.copy(totalReplyCount = item.totalReplyCount + 1)
            } else {
                item
            }
        }
        _uiState.update { state ->
            state.copy(
                hotCommentsBucket = state.hotCommentsBucket.copy(items = updateList(state.hotCommentsBucket.items)),
                timeCommentsBucket = state.timeCommentsBucket.copy(items = updateList(state.timeCommentsBucket.items)),
            )
        }
    }

    private fun bucketFor(mode: CommentSortMode): CommentBucketState = when (mode) {
        CommentSortMode.HOT -> _uiState.value.hotCommentsBucket
        CommentSortMode.TIME -> _uiState.value.timeCommentsBucket
    }

    private fun updateCommentBucket(
        mode: CommentSortMode,
        transform: (CommentBucketState) -> CommentBucketState,
    ) {
        _uiState.update { state ->
            when (mode) {
                CommentSortMode.HOT -> state.copy(hotCommentsBucket = transform(state.hotCommentsBucket))
                CommentSortMode.TIME -> state.copy(timeCommentsBucket = transform(state.timeCommentsBucket))
            }
        }
    }

    class Factory(
        private val postId: String,
        private val initialTab: DetailTab,
        private val repository: PostDetailRepository,
        private val postChangeBus: PostChangeBus,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return PostDetailViewModel(
                postId = postId,
                initialTab = initialTab,
                repository = repository,
                postChangeBus = postChangeBus,
            ) as T
        }
    }
}
