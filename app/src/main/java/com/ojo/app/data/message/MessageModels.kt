package com.ojo.app.data.message

import com.ojo.app.data.db.entity.MessageReadStateEntity

/**
 * Strictly ordered personal message center categories:
 * 1. [COMMENT] (`评论`) — numeric badge + top floating capsule
 * 2. [LIKE] (`赞`) — dot only, never counts toward bottom numeric badge or capsule
 * 3. [DM] (`私信`) — numeric badge + top floating capsule
 * 4. [MENTION] (`@我`) — numeric badge + top floating capsule
 */
enum class MessageCategory(
    val dbKey: String,
    val label: String,
    val priority: Int,
) {
    COMMENT(MessageReadStateEntity.CATEGORY_COMMENT, "评论", 1),
    LIKE(MessageReadStateEntity.CATEGORY_LIKE, "赞", 2),
    DM(MessageReadStateEntity.CATEGORY_DM, "私信", 3),
    MENTION(MessageReadStateEntity.CATEGORY_MENTION, "@我", 4);

    val supportsNumericBadge: Boolean
        get() = this != LIKE
}

data class MessageActor(
    val uid: String,
    val screenName: String,
    val avatarUrl: String,
    val verified: Boolean = false,
)

data class MessagePostSummary(
    val postId: String,
    val authorName: String,
    val textSnippet: String,
    val thumbnailUrl: String = "",
    val isDeletedOrInvisible: Boolean = false,
)

data class MessageNotificationItem(
    val id: String,
    val category: MessageCategory,
    val actor: MessageActor,
    val contentText: String,
    val contextText: String,
    val replyContext: String = "",
    val createdAtMillis: Long,
    val createdAtDisplay: String,
    val targetPost: MessagePostSummary? = null,
    val ownPostId: String = "",
    val targetCommentId: String = "",
    val likeCount: Int = 1,
)

data class DirectMessageConversation(
    val peerUid: String,
    val peerName: String,
    val peerAvatarUrl: String,
    val peerVerified: Boolean = false,
    val lastMessageText: String,
    val lastMessageId: String = "",
    val updatedAtMillis: Long,
    val updatedAtDisplay: String,
    val unreadCount: Int = 0,
) {
    /**
     * Stable fingerprint for this single conversation.
     * NEVER incorporates `System.currentTimeMillis()` or drifting relative time labels.
     */
    val stableItemAnchor: String
        get() = if (lastMessageId.isNotBlank()) {
            "id_${peerUid}_$lastMessageId"
        } else {
            "${peerUid}_${lastMessageText.trim().hashCode()}"
        }
}

/**
 * Computes a deterministic, drift-free anchor for the DM conversation list.
 * Prefers server-side message IDs (`mid`/`id`/`msg_id`/`last_msg_id`), otherwise falls back
 * strictly to `"${top.peerUid}_${top.lastMessageText.trim().hashCode()}"`.
 */
fun computeDmAnchor(conversations: List<DirectMessageConversation>): String {
    val top = conversations.firstOrNull() ?: return ""
    return top.stableItemAnchor
}

data class DirectMessageItem(
    val id: String,
    val senderUid: String,
    val senderName: String,
    val text: String,
    val imageUrl: String = "",
    val createdAtMillis: Long,
    val isOutgoing: Boolean,
    val isSending: Boolean = false,
    val sendFailed: Boolean = false,
)

data class MessagePageResult<T>(
    val items: List<T>,
    val hasMore: Boolean,
    val nextPage: Int,
    val isExplicitEmpty: Boolean = false,
)

data class ChatHistoryResult(
    val messages: List<DirectMessageItem>,
    val oldestSinceId: String?,
    val hasMore: Boolean,
    val peerTitle: String,
    val isExplicitEmpty: Boolean = false,
)

data class MessageUnreadSummary(
    val commentUnread: Int = 0,
    val hasNewLike: Boolean = false,
    val dmUnread: Int = 0,
    val mentionUnread: Int = 0,
) {
    /** Only Comment + DM + Mention contribute to the bottom bar numeric badge. */
    val totalNumericUnread: Int
        get() = (commentUnread.coerceAtLeast(0) + dmUnread.coerceAtLeast(0) + mentionUnread.coerceAtLeast(0))

    fun unreadFor(category: MessageCategory): Int = when (category) {
        MessageCategory.COMMENT -> commentUnread
        MessageCategory.LIKE -> if (hasNewLike) 1 else 0
        MessageCategory.DM -> dmUnread
        MessageCategory.MENTION -> mentionUnread
    }
}

data class MessageBannerEvent(
    val id: Long,
    val category: MessageCategory,
    val text: String,
    val targetPeerUid: String = "",
    val targetPeerName: String = "",
    val targetPeerAvatar: String = "",
)
