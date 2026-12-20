package com.ojo.app.ui.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.network.PostChangeBus
import com.ojo.app.data.network.PostChangeEvent
import com.ojo.app.data.profile.ProfileTimelineTab
import com.ojo.app.data.profile.UserProfileDetail
import com.ojo.app.data.profile.UserProfileRepository
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ProfileTimelineBucket(
    val items: List<PostEntity> = emptyList(),
    val nextPage: Int = 1,
    val hasMore: Boolean = true,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val errorMessage: String? = null,
    val initialized: Boolean = false,
)

data class UserProfileUiState(
    val uid: String,
    val currentUid: String = "",
    val profile: UserProfileDetail? = null,
    val isLoadingProfile: Boolean = true,
    val profileError: String? = null,
    val isUpdatingFollow: Boolean = false,
    val isRefreshing: Boolean = false,
    val activeTab: ProfileTimelineTab = ProfileTimelineTab.ALL,
    val buckets: Map<ProfileTimelineTab, ProfileTimelineBucket> =
        ProfileTimelineTab.entries.associateWith { ProfileTimelineBucket() },
) {
    val isSelf: Boolean
        get() = currentUid.isNotBlank() && currentUid == uid

    val activeBucket: ProfileTimelineBucket
        get() = buckets[activeTab] ?: ProfileTimelineBucket()
}

class UserProfileViewModel(
    private val uid: String,
    private val repository: UserProfileRepository,
    private val postChangeBus: PostChangeBus,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        UserProfileUiState(
            uid = uid,
            currentUid = repository.getCachedUid(),
        ),
    )
    val uiState: StateFlow<UserProfileUiState> = _uiState.asStateFlow()

    private val _toastEvents = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val toastEvents: SharedFlow<String> = _toastEvents.asSharedFlow()

    init {
        observePostChanges()
        loadInitial()
    }

    fun emitHint(message: String) {
        _toastEvents.tryEmit(message)
    }

    fun loadInitial() {
        viewModelScope.launch {
            val resolvedUid = repository.resolveCurrentUid()
            if (resolvedUid.isNotBlank()) {
                _uiState.update { it.copy(currentUid = resolvedUid) }
            }
        }
        loadProfile()
        loadTimeline(tab = ProfileTimelineTab.ALL, reset = true)
    }

    fun refresh() {
        if (_uiState.value.isRefreshing) return
        val tab = _uiState.value.activeTab
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshing = true) }
            val profileResult = repository.fetchUserProfile(uid)
            profileResult.onSuccess { detail ->
                _uiState.update { it.copy(profile = detail, profileError = null, isLoadingProfile = false) }
            }.onFailure { t ->
                _toastEvents.tryEmit(t.message ?: "刷新资料失败")
            }
            val timelineResult = repository.fetchTimelinePage(uid, tab, page = 1)
            timelineResult.onSuccess { page ->
                _uiState.update { state ->
                    val updatedBuckets = state.buckets.toMutableMap()
                    updatedBuckets[tab] = ProfileTimelineBucket(
                        items = page.posts,
                        nextPage = page.nextPage,
                        hasMore = page.hasMore,
                        isLoading = false,
                        isLoadingMore = false,
                        errorMessage = null,
                        initialized = true,
                    )
                    state.copy(buckets = updatedBuckets, isRefreshing = false)
                }
            }.onFailure { t ->
                _uiState.update { it.copy(isRefreshing = false) }
                _toastEvents.tryEmit(t.message ?: "刷新动态失败")
            }
        }
    }

    fun selectTab(tab: ProfileTimelineTab) {
        _uiState.update { it.copy(activeTab = tab) }
        val bucket = _uiState.value.buckets[tab] ?: ProfileTimelineBucket()
        if (!bucket.initialized && !bucket.isLoading) {
            loadTimeline(tab = tab, reset = true)
        }
    }

    fun loadMoreActiveTab() {
        val state = _uiState.value
        val tab = state.activeTab
        val bucket = state.buckets[tab] ?: return
        if (!bucket.initialized || bucket.isLoading || bucket.isLoadingMore || !bucket.hasMore) return
        loadTimeline(tab = tab, reset = false)
    }

    fun retryActiveTab() {
        loadTimeline(tab = _uiState.value.activeTab, reset = true)
    }

    fun toggleFollow(onFollowedSuccess: (() -> Unit)? = null) {
        val currentProfile = _uiState.value.profile ?: return
        if (_uiState.value.isSelf || _uiState.value.isUpdatingFollow) return
        val targetFollow = !currentProfile.following
        val previousFollowers = currentProfile.followersCount
        val optimisticFollowers = if (targetFollow) {
            previousFollowers + 1L
        } else {
            (previousFollowers - 1L).coerceAtLeast(0L)
        }
        _uiState.update {
            it.copy(
                isUpdatingFollow = true,
                profile = currentProfile.copy(
                    following = targetFollow,
                    followersCount = optimisticFollowers,
                ),
            )
        }
        viewModelScope.launch {
            repository.setFollowState(uid = currentProfile.uid, follow = targetFollow)
                .onSuccess {
                    _uiState.update { it.copy(isUpdatingFollow = false) }
                    _toastEvents.tryEmit(if (targetFollow) "已关注 @${currentProfile.screenName}" else "已取消关注")
                    if (targetFollow) {
                        onFollowedSuccess?.invoke()
                    }
                }
                .onFailure { t ->
                    _uiState.update {
                        it.copy(
                            isUpdatingFollow = false,
                            profile = currentProfile,
                        )
                    }
                    _toastEvents.tryEmit(t.message ?: "操作失败，已恢复原状态")
                }
        }
    }

    fun toggleLike(post: PostEntity) {
        viewModelScope.launch {
            repository.toggleLike(post)
                .onFailure { t ->
                    _toastEvents.tryEmit(t.message ?: "点赞操作失败，已恢复原状态")
                }
        }
    }

    fun toggleFavorite(post: PostEntity) {
        viewModelScope.launch {
            repository.toggleFavorite(post)
                .onFailure { t ->
                    _toastEvents.tryEmit(t.message ?: "收藏操作失败，已恢复原状态")
                }
        }
    }

    suspend fun fetchLongTextDirect(statusId: String): Result<String> =
        repository.fetchLongTextDirect(statusId)

    private fun loadProfile() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingProfile = true, profileError = null) }
            repository.fetchUserProfile(uid)
                .onSuccess { detail ->
                    _uiState.update {
                        it.copy(
                            profile = detail,
                            isLoadingProfile = false,
                            profileError = null,
                        )
                    }
                }
                .onFailure { t ->
                    _uiState.update {
                        it.copy(
                            isLoadingProfile = false,
                            profileError = t.message ?: "加载用户资料失败",
                        )
                    }
                }
        }
    }

    private fun loadTimeline(tab: ProfileTimelineTab, reset: Boolean) {
        val currentBucket = _uiState.value.buckets[tab] ?: ProfileTimelineBucket()
        val requestPage = if (reset) 1 else currentBucket.nextPage
        updateBucket(tab) {
            if (reset) {
                it.copy(isLoading = true, errorMessage = null)
            } else {
                it.copy(isLoadingMore = true, errorMessage = null)
            }
        }
        viewModelScope.launch {
            repository.fetchTimelinePage(uid, tab, requestPage)
                .onSuccess { page ->
                    updateBucket(tab) { existing ->
                        val merged = if (reset) {
                            page.posts
                        } else {
                            (existing.items + page.posts).distinctBy { it.id }
                        }
                        existing.copy(
                            items = merged,
                            nextPage = page.nextPage,
                            hasMore = page.hasMore,
                            isLoading = false,
                            isLoadingMore = false,
                            errorMessage = null,
                            initialized = true,
                        )
                    }
                }
                .onFailure { t ->
                    updateBucket(tab) { existing ->
                        existing.copy(
                            isLoading = false,
                            isLoadingMore = false,
                            errorMessage = if (existing.items.isEmpty()) t.message ?: "加载动态失败" else null,
                            initialized = existing.initialized || reset,
                        )
                    }
                    if (!reset) {
                        _toastEvents.tryEmit(t.message ?: "加载更多失败")
                    }
                }
        }
    }

    private fun updateBucket(
        tab: ProfileTimelineTab,
        transform: (ProfileTimelineBucket) -> ProfileTimelineBucket,
    ) {
        _uiState.update { state ->
            val map = state.buckets.toMutableMap()
            val current = map[tab] ?: ProfileTimelineBucket()
            map[tab] = transform(current)
            state.copy(buckets = map)
        }
    }

    private fun observePostChanges() {
        viewModelScope.launch {
            postChangeBus.postChanges.collect { event ->
                _uiState.update { state ->
                    val updatedBuckets = state.buckets.mapValues { (_, bucket) ->
                        if (bucket.items.none { it.id == event.postId }) {
                            bucket
                        } else {
                            val updatedItems = bucket.items.map { post ->
                                if (post.id != event.postId) {
                                    post
                                } else {
                                    when (event) {
                                        is PostChangeEvent.LikeChanged -> post.copy(
                                            liked = event.liked,
                                            attitudesCount = event.likesCount ?: post.attitudesCount,
                                        )
                                        is PostChangeEvent.FavoriteChanged -> post.copy(
                                            favorited = event.favorited,
                                        )
                                        is PostChangeEvent.CommentCountChanged -> post.copy(
                                            commentsCount = event.latestCount
                                                ?: (post.commentsCount + event.delta).coerceAtLeast(0),
                                        )
                                        is PostChangeEvent.RepostCountChanged -> post.copy(
                                            repostsCount = event.latestCount
                                                ?: (post.repostsCount + event.delta).coerceAtLeast(0),
                                        )
                                        is PostChangeEvent.PostDeleted -> post
                                        is PostChangeEvent.PostCreated -> post
                                    }
                                }
                            }
                            bucket.copy(items = updatedItems)
                        }
                    }
                    state.copy(buckets = updatedBuckets)
                }
            }
        }
    }

    class Factory(
        private val uid: String,
        private val repository: UserProfileRepository,
        private val postChangeBus: PostChangeBus,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return UserProfileViewModel(
                uid = uid,
                repository = repository,
                postChangeBus = postChangeBus,
            ) as T
        }
    }
}
