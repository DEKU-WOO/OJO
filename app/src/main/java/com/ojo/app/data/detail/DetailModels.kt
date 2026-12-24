package com.ojo.app.data.detail

import com.ojo.app.data.db.model.nonVideoImageUrl

enum class CommentSortMode(val flow: Int, val label: String) {
    HOT(flow = 0, label = "按热度"),
    TIME(flow = 1, label = "按时间"),
}

enum class DetailTab(val label: String) {
    COMMENTS("评论"),
    REPOSTS("转发"),
}

data class WeiboCommentItem(
    val id: String,
    val rootCommentId: String = "",
    val authorId: String = "",
    val authorName: String,
    val authorAvatarUrl: String = "",
    val authorVerified: Boolean = false,
    val textHtml: String = "",
    val textPlain: String,
    val createdAtMillis: Long = 0L,
    val createdAtDisplay: String = "",
    val source: String = "",
    val likesCount: Int = 0,
    val liked: Boolean = false,
    val totalReplyCount: Int = 0,
    val previewReplies: List<WeiboCommentItem> = emptyList(),
    val picUrl: String = "",
    val picLargeUrl: String = "",
    val picFallbackUrls: List<String> = emptyList(),
    val picWidth: Int = 0,
    val picHeight: Int = 0,
    val replyToUserName: String = "",
) {
    fun commentImageCandidates(): List<String> = buildList {
        fun addUnique(candidate: String) {
            val safe = nonVideoImageUrl(candidate)
            if (safe.isNotBlank() && safe !in this) add(safe)
        }
        addUnique(picUrl)
        picFallbackUrls.forEach(::addUnique)
        addUnique(picLargeUrl)
    }
}

data class WeiboRepostItem(
    val id: String,
    val authorId: String = "",
    val authorName: String,
    val authorAvatarUrl: String = "",
    val authorVerified: Boolean = false,
    val textHtml: String = "",
    val textPlain: String,
    val createdAtMillis: Long = 0L,
    val createdAtDisplay: String = "",
    val source: String = "",
)

data class CommentPageResult(
    val items: List<WeiboCommentItem>,
    val nextMaxId: Long,
    val nextMaxIdType: Int,
    val totalCount: Int,
    val hasMore: Boolean,
    val nextPage: Int = 1,
)

data class RepostPageResult(
    val items: List<WeiboRepostItem>,
    val nextPage: Int,
    val totalCount: Int,
    val hasMore: Boolean,
)
