package com.ojo.app.data.network

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Global post mutation event stream (`postChanges`) reserved for cross-screen synchronization
 * (like/favorite/comment/repost/future compose & delete modules).
 */
sealed interface PostChangeEvent {
    val postId: String

    data class LikeChanged(
        override val postId: String,
        val liked: Boolean,
        val likesCount: Int? = null,
    ) : PostChangeEvent

    data class FavoriteChanged(
        override val postId: String,
        val favorited: Boolean,
    ) : PostChangeEvent

    data class CommentCountChanged(
        override val postId: String,
        val delta: Int,
        val latestCount: Int? = null,
    ) : PostChangeEvent

    data class RepostCountChanged(
        override val postId: String,
        val delta: Int,
        val latestCount: Int? = null,
    ) : PostChangeEvent

    data class PostDeleted(
        override val postId: String,
    ) : PostChangeEvent

    data class PostCreated(
        override val postId: String,
    ) : PostChangeEvent
}

class PostChangeBus {
    private val _postChanges = MutableSharedFlow<PostChangeEvent>(
        replay = 0,
        extraBufferCapacity = 64,
    )
    val postChanges: SharedFlow<PostChangeEvent> = _postChanges.asSharedFlow()

    suspend fun emit(event: PostChangeEvent) {
        _postChanges.emit(event)
    }

    fun tryEmit(event: PostChangeEvent): Boolean = _postChanges.tryEmit(event)
}
