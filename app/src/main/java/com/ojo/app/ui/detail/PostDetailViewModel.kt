package com.ojo.app.ui.detail

import android.content.Context
import android.net.Uri
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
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
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * In-memory single-slot composer draft store (never persisted; automatically cleared when App process exits).
 */
data class InlineComposerDraft(
    val targetKey: String,
    val text: String,
    val alsoChecked: Boolean,
)

object InlineComposerDraftStore {
    @Volatile
    var latestDraft: InlineComposerDraft? = null
}

data class CommentBucketState(
    val items: List<WeiboCommentItem> = emptyList(),
    val nextMaxId: Long = 0L,
    val nextMaxIdType: Int = 0,
    val nextPage: Int = 1,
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
    val sortAscending: Boolean = true,
    val nextMaxId: Long = 0L,
    val nextMaxIdType: Int = 0,
    val hasMore: Boolean = false,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val errorMessage: String? = null,
) {
    val sortedReplies: List<WeiboCommentItem>
        get() = if (sortAscending) {
            replies.sortedWith(
                compareBy<WeiboCommentItem> {
                    if (it.createdAtMillis > 0L) it.createdAtMillis else Long.MAX_VALUE
                }.thenBy { it.id.toLongOrNull() ?: Long.MAX_VALUE },
            )
        } else {
            replies.sortedWith(
                compareByDescending<WeiboCommentItem> { it.createdAtMillis }
                    .thenByDescending { it.id.toLongOrNull() ?: 0L },
            )
        }
}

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
    val textFieldValue: TextFieldValue = TextFieldValue(""),
    val dualComment: Boolean = false,
    val selectedImageUri: Uri? = null,
    val showEmojiPanel: Boolean = false,
    val isSubmitting: Boolean = false,
    val hasUserEdited: Boolean = false,
    val restorableDraft: InlineComposerDraft? = null,
) {
    val text: String get() = textFieldValue.text
}

data class PostDetailUiState(
    val currentUid: String = "",
    val post: PostEntity? = null,
    val isLoadingPost: Boolean = true,
    val isRefreshing: Boolean = false,
    val postError: String? = null,
    val activeTab: DetailTab = DetailTab.COMMENTS,
    val commentSortMode: CommentSortMode = CommentSortMode.HOT,
    val hotCommentsBucket: CommentBucketState = CommentBucketState(),
    val timeCommentsBucket: CommentBucketState = CommentBucketState(),
    val repostsBucket: RepostBucketState = RepostBucketState(),
    val activeFloorSheet: FloorThreadState? = null,
    val inlineComposer: InlineComposerState? = null,
    val pendingDeleteComment: WeiboCommentItem? = null,
    val isDeletingComment: Boolean = false,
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
        PostDetailUiState(
            currentUid = repository.getCachedUid(),
            activeTab = initialTab,
        ),
    )
    val uiState: StateFlow<PostDetailUiState> = _uiState.asStateFlow()

    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

    init {
        observePostChanges()
        resolveCurrentUid()
        loadInitial()
    }

    private fun resolveCurrentUid() {
        if (_uiState.value.currentUid.isNotBlank()) return
        viewModelScope.launch {
            val uid = repository.resolveCurrentUid()
            if (uid.isNotBlank()) {
                _uiState.update { it.copy(currentUid = uid) }
            }
        }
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
                    if (loaded.regionName.isBlank()) {
                        viewModelScope.launch {
                            val resolvedRegion = repository.backfillRegionFromShow(
                                postId = loaded.id,
                                currentRegionName = loaded.regionName,
                            )
                            if (!resolvedRegion.isNullOrBlank()) {
                                _uiState.update { state ->
                                    val current = state.post ?: return@update state
                                    if (current.id == loaded.id && current.regionName != resolvedRegion) {
                                        state.copy(post = current.copy(regionName = resolvedRegion))
                                    } else {
                                        state
                                    }
                                }
                            }
                        }
                    }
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

    fun refreshDetailPage() {
        if (_uiState.value.isRefreshing) return
        _uiState.update { it.copy(isRefreshing = true) }

        viewModelScope.launch {
            val currentPost = _uiState.value.post
            val activeTab = _uiState.value.activeTab
            val sortMode = _uiState.value.commentSortMode

            coroutineScope {
                val postDeferred = async { repository.refreshPostFromNetwork(postId) }
                val listDeferred = async {
                    val mid = currentPost?.mid?.ifBlank { postId } ?: postId
                    when (activeTab) {
                        DetailTab.COMMENTS -> repository.fetchComments(
                            postId = postId,
                            mid = mid,
                            sortMode = sortMode,
                            maxId = 0L,
                            maxIdType = 0,
                            page = 1,
                        )
                        DetailTab.REPOSTS -> repository.fetchReposts(
                            postId = postId,
                            page = 1,
                        )
                    }
                }

                postDeferred.await()
                    .onSuccess { refreshedPost ->
                        _uiState.update { it.copy(post = refreshedPost, postError = null) }
                    }
                    .onFailure { t ->
                        _toastEvents.tryEmit(t.message ?: "刷新微博详情失败")
                    }

                val listResult = listDeferred.await()
                when (activeTab) {
                    DetailTab.COMMENTS -> {
                        @Suppress("UNCHECKED_CAST")
                        val cmtResult = listResult as Result<com.ojo.app.data.detail.CommentPageResult>
                        cmtResult.onSuccess { page ->
                            updateCommentBucket(sortMode) {
                                it.copy(
                                    items = page.items,
                                    nextMaxId = page.nextMaxId,
                                    nextMaxIdType = page.nextMaxIdType,
                                    nextPage = page.nextPage,
                                    totalCount = page.totalCount,
                                    hasMore = page.hasMore,
                                    isLoading = false,
                                    isLoadingMore = false,
                                    hasLoadedOnce = true,
                                    errorMessage = null,
                                )
                            }
                        }.onFailure { t ->
                            _toastEvents.tryEmit(t.message ?: "刷新评论失败")
                        }
                    }

                    DetailTab.REPOSTS -> {
                        @Suppress("UNCHECKED_CAST")
                        val rpResult = listResult as Result<com.ojo.app.data.detail.RepostPageResult>
                        rpResult.onSuccess { page ->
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
                        }.onFailure { t ->
                            _toastEvents.tryEmit(t.message ?: "刷新转发失败")
                        }
                    }
                }
            }

            _uiState.update { it.copy(isRefreshing = false) }
        }
    }

    fun selectTab(tab: DetailTab) {
        if (_uiState.value.activeTab == tab) return
        _uiState.update { state ->
            val composer = state.inlineComposer
            val shouldClosePostComposer = composer?.target is InlineComposerTarget.PostComment ||
                composer?.target is InlineComposerTarget.PostRepost
            if (shouldClosePostComposer && composer != null) {
                saveDraftIfNeeded(composer)
            }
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
                page = 1,
            ).onSuccess { page ->
                updateCommentBucket(mode) {
                    it.copy(
                        items = page.items,
                        nextMaxId = page.nextMaxId,
                        nextMaxIdType = page.nextMaxIdType,
                        nextPage = page.nextPage,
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
        if (bucket.isLoading || bucket.isLoadingMore || !bucket.hasMore) return
        if (bucket.nextMaxId <= 0L && bucket.nextPage <= 1) return

        updateCommentBucket(mode) { it.copy(isLoadingMore = true) }
        viewModelScope.launch {
            repository.fetchComments(
                postId = post.id,
                mid = post.mid,
                sortMode = mode,
                maxId = bucket.nextMaxId,
                maxIdType = bucket.nextMaxIdType,
                page = bucket.nextPage,
            ).onSuccess { page ->
                updateCommentBucket(mode) { existing ->
                    val existingIds = existing.items.asSequence().map { it.id }.toHashSet()
                    val appended = page.items.filter { it.id !in existingIds }
                    existing.copy(
                        items = existing.items + appended,
                        nextMaxId = page.nextMaxId,
                        nextMaxIdType = page.nextMaxIdType,
                        nextPage = page.nextPage,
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
        _uiState.value.inlineComposer?.let(::saveDraftIfNeeded)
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

    fun toggleFloorSortOrder() {
        _uiState.update { state ->
            val current = state.activeFloorSheet ?: return@update state
            state.copy(
                activeFloorSheet = current.copy(sortAscending = !current.sortAscending),
            )
        }
    }

    fun dismissFloorThread() {
        _uiState.update { state ->
            val composer = state.inlineComposer
            if (composer?.target?.inFloorSheet == true) {
                saveDraftIfNeeded(composer)
            }
            state.copy(
                activeFloorSheet = null,
                inlineComposer = if (composer?.target?.inFloorSheet == true) null else composer,
            )
        }
    }

    fun openPostCommentComposer() {
        openComposerWithDraft(target = InlineComposerTarget.PostComment, defaultText = "")
    }

    /**
     * Opens the post-level inline comment composer directly prefilled with an AI-generated reply,
     * placing the cursor at the end for instant editing or sending.
     */
    fun openPostCommentComposerWithText(prefillText: String) {
        val clean = prefillText.trim()
        _uiState.update { state ->
            state.copy(
                activeTab = DetailTab.COMMENTS,
                inlineComposer = InlineComposerState(
                    target = InlineComposerTarget.PostComment,
                    textFieldValue = TextFieldValue(
                        text = clean,
                        selection = TextRange(clean.length),
                    ),
                    dualComment = false,
                    hasUserEdited = clean.isNotEmpty(),
                    restorableDraft = null,
                ),
            )
        }
    }

    fun openPostRepostComposer() {
        openComposerWithDraft(target = InlineComposerTarget.PostRepost, defaultText = "")
    }

    fun openReplyComposer(
        rootCommentId: String,
        targetCommentId: String,
        replyToUserName: String,
        inFloorSheet: Boolean,
    ) {
        openComposerWithDraft(
            target = InlineComposerTarget.ReplyComment(
                rootCommentId = rootCommentId,
                targetCommentId = targetCommentId,
                replyToUserName = replyToUserName,
                inFloorSheet = inFloorSheet,
            ),
            defaultText = "",
        )
    }

    fun openCommentRepostComposer(
        comment: WeiboCommentItem,
        inFloorSheet: Boolean,
    ) {
        val defaultQuote = "//@${comment.authorName}:${comment.textPlain}"
        openComposerWithDraft(
            target = InlineComposerTarget.RepostComment(
                comment = comment,
                inFloorSheet = inFloorSheet,
            ),
            defaultText = defaultQuote,
        )
    }

    private fun openComposerWithDraft(
        target: InlineComposerTarget,
        defaultText: String,
    ) {
        _uiState.value.inlineComposer?.let(::saveDraftIfNeeded)
        val key = buildTargetKey(target)
        val draft = InlineComposerDraftStore.latestDraft
        val initialState = if (draft != null && draft.targetKey == key && draft.text.isNotBlank()) {
            InlineComposerState(
                target = target,
                textFieldValue = TextFieldValue(
                    text = draft.text,
                    selection = TextRange(draft.text.length),
                ),
                dualComment = draft.alsoChecked,
                hasUserEdited = true,
                restorableDraft = null,
            )
        } else {
            val restorable = draft?.takeIf { it.targetKey != key && it.text.isNotBlank() }
            InlineComposerState(
                target = target,
                textFieldValue = TextFieldValue(
                    text = defaultText,
                    selection = TextRange(0),
                ),
                dualComment = false,
                hasUserEdited = false,
                restorableDraft = restorable,
            )
        }
        _uiState.update { it.copy(inlineComposer = initialState) }
    }

    fun restoreLastDraft() {
        _uiState.update { state ->
            val composer = state.inlineComposer ?: return@update state
            val draft = composer.restorableDraft ?: return@update state
            state.copy(
                inlineComposer = composer.copy(
                    textFieldValue = TextFieldValue(
                        text = draft.text,
                        selection = TextRange(draft.text.length),
                    ),
                    dualComment = draft.alsoChecked,
                    hasUserEdited = true,
                    restorableDraft = null,
                ),
            )
        }
    }

    fun dismissInlineComposer(saveDraft: Boolean = true) {
        val current = _uiState.value.inlineComposer
        if (saveDraft && current != null) {
            saveDraftIfNeeded(current)
        }
        _uiState.update { it.copy(inlineComposer = null) }
    }

    fun clearInlineComposerWithoutDraft() {
        _uiState.update { it.copy(inlineComposer = null) }
    }

    private fun saveDraftIfNeeded(composer: InlineComposerState) {
        if (composer.hasUserEdited && composer.text.isNotBlank()) {
            InlineComposerDraftStore.latestDraft = InlineComposerDraft(
                targetKey = buildTargetKey(composer.target),
                text = composer.text,
                alsoChecked = composer.dualComment,
            )
        }
    }

    private fun buildTargetKey(target: InlineComposerTarget): String = when (target) {
        is InlineComposerTarget.PostComment -> "post_cmt:$postId"
        is InlineComposerTarget.PostRepost -> "post_rp:$postId"
        is InlineComposerTarget.ReplyComment -> "reply:$postId:${target.targetCommentId}"
        is InlineComposerTarget.RepostComment -> "rp_cmt:$postId:${target.comment.id}"
    }

    fun updateComposerTextField(value: TextFieldValue) {
        _uiState.update { state ->
            val composer = state.inlineComposer ?: return@update state
            val edited = composer.hasUserEdited || value.text != composer.text
            state.copy(
                inlineComposer = composer.copy(
                    textFieldValue = value,
                    hasUserEdited = edited,
                ),
            )
        }
    }

    fun insertEmoji(emojiToken: String) {
        _uiState.update { state ->
            val composer = state.inlineComposer ?: return@update state
            val current = composer.textFieldValue
            val start = current.selection.min.coerceIn(0, current.text.length)
            val end = current.selection.max.coerceIn(start, current.text.length)
            val newText = buildString {
                append(current.text, 0, start)
                append(emojiToken)
                append(current.text, end, current.text.length)
            }
            val newCursor = start + emojiToken.length
            state.copy(
                inlineComposer = composer.copy(
                    textFieldValue = TextFieldValue(
                        text = newText,
                        selection = TextRange(newCursor),
                    ),
                    hasUserEdited = true,
                ),
            )
        }
    }

    fun toggleEmojiPanel() {
        _uiState.update { state ->
            val composer = state.inlineComposer ?: return@update state
            state.copy(inlineComposer = composer.copy(showEmojiPanel = !composer.showEmojiPanel))
        }
    }

    fun hideEmojiPanel() {
        _uiState.update { state ->
            val composer = state.inlineComposer ?: return@update state
            if (!composer.showEmojiPanel) return@update state
            state.copy(inlineComposer = composer.copy(showEmojiPanel = false))
        }
    }

    fun setComposerImage(uri: Uri?) {
        _uiState.update { state ->
            val composer = state.inlineComposer ?: return@update state
            state.copy(inlineComposer = composer.copy(selectedImageUri = uri))
        }
    }

    fun updateComposerDualComment(checked: Boolean) {
        _uiState.update { state ->
            val composer = state.inlineComposer ?: return@update state
            state.copy(
                inlineComposer = composer.copy(
                    dualComment = checked,
                    hasUserEdited = true,
                ),
            )
        }
    }

    fun submitInlineComposer(context: Context) {
        val state = _uiState.value
        val post = state.post ?: return
        val composer = state.inlineComposer ?: return
        if (composer.isSubmitting) return

        _uiState.update {
            it.copy(inlineComposer = composer.copy(isSubmitting = true))
        }

        viewModelScope.launch {
            val uploadedPicId = if (composer.selectedImageUri != null &&
                (composer.target is InlineComposerTarget.PostComment || composer.target is InlineComposerTarget.ReplyComment)
            ) {
                val uploadRes = repository.uploadCommentImage(context, composer.selectedImageUri)
                if (uploadRes.isFailure) {
                    _uiState.update { s ->
                        s.copy(inlineComposer = s.inlineComposer?.copy(isSubmitting = false))
                    }
                    _toastEvents.tryEmit(uploadRes.exceptionOrNull()?.message ?: "评论图片上传失败")
                    return@launch
                }
                uploadRes.getOrNull()
            } else {
                null
            }

            when (val target = composer.target) {
                is InlineComposerTarget.PostComment -> {
                    repository.createComment(post, composer.text, picId = uploadedPicId)
                        .onSuccess { created ->
                            InlineComposerDraftStore.latestDraft = null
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
                    repository.replyComment(post, target.targetCommentId, composer.text, picId = uploadedPicId)
                        .onSuccess { created ->
                            InlineComposerDraftStore.latestDraft = null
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
                            InlineComposerDraftStore.latestDraft = null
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

    fun requestDeleteComment(comment: WeiboCommentItem) {
        _uiState.update { it.copy(pendingDeleteComment = comment) }
    }

    fun dismissDeleteCommentDialog() {
        if (_uiState.value.isDeletingComment) return
        _uiState.update { it.copy(pendingDeleteComment = null) }
    }

    fun confirmDeleteComment() {
        val post = _uiState.value.post ?: return
        val target = _uiState.value.pendingDeleteComment ?: return
        if (_uiState.value.isDeletingComment) return

        _uiState.update { it.copy(isDeletingComment = true) }
        viewModelScope.launch {
            repository.deleteComment(post, target.id)
                .onSuccess {
                    removeCommentFromLists(target.id)
                    _uiState.update {
                        it.copy(
                            pendingDeleteComment = null,
                            isDeletingComment = false,
                        )
                    }
                    _toastEvents.tryEmit("评论已删除")
                }
                .onFailure { t ->
                    _uiState.update {
                        it.copy(
                            pendingDeleteComment = null,
                            isDeletingComment = false,
                        )
                    }
                    _toastEvents.tryEmit(t.message ?: "删除评论失败")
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

    private fun removeCommentFromLists(commentId: String) {
        fun filterList(list: List<WeiboCommentItem>): List<WeiboCommentItem> = list
            .filterNot { it.id == commentId }
            .map { item ->
                val filteredPreview = item.previewReplies.filterNot { it.id == commentId }
                if (filteredPreview.size != item.previewReplies.size) {
                    item.copy(
                        previewReplies = filteredPreview,
                        totalReplyCount = (item.totalReplyCount - 1).coerceAtLeast(0),
                    )
                } else {
                    item
                }
            }

        _uiState.update { state ->
            val currentFloor = state.activeFloorSheet
            val updatedFloor = when {
                currentFloor == null -> null
                currentFloor.rootComment.id == commentId -> null
                else -> {
                    val newReplies = currentFloor.replies.filterNot { it.id == commentId }
                    val removed = newReplies.size != currentFloor.replies.size
                    currentFloor.copy(
                        replies = newReplies,
                        rootComment = if (removed) {
                            currentFloor.rootComment.copy(
                                totalReplyCount = (currentFloor.rootComment.totalReplyCount - 1).coerceAtLeast(0),
                            )
                        } else {
                            currentFloor.rootComment
                        },
                    )
                }
            }
            state.copy(
                hotCommentsBucket = state.hotCommentsBucket.copy(
                    items = filterList(state.hotCommentsBucket.items),
                    totalCount = (state.hotCommentsBucket.totalCount - 1).coerceAtLeast(0),
                ),
                timeCommentsBucket = state.timeCommentsBucket.copy(
                    items = filterList(state.timeCommentsBucket.items),
                    totalCount = (state.timeCommentsBucket.totalCount - 1).coerceAtLeast(0),
                ),
                activeFloorSheet = updatedFloor,
            )
        }
    }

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
