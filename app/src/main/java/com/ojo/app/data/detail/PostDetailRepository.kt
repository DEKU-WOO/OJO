package com.ojo.app.data.detail

import com.ojo.app.data.db.dao.PostDao
import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.feed.FeedRepository
import com.ojo.app.data.feed.WeiboFeedParser
import com.ojo.app.data.network.PostChangeBus
import com.ojo.app.data.network.PostChangeEvent
import com.ojo.app.data.network.WeiboHttpClient
import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl

class PostDetailRepository(
    private val postDao: PostDao,
    private val httpClient: WeiboHttpClient,
    private val feedRepository: FeedRepository,
    private val postChangeBus: PostChangeBus = httpClient.postChangeBus,
) {

    suspend fun loadPost(postId: String): Result<PostEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val local = postDao.getAnyPostById(postId)
            val basePost = if (local != null) {
                local
            } else {
                fetchRemoteSingleStatus(postId)
                    ?: error("未能获取微博详情")
            }

            // If long text is not yet cached locally, silently fetch `/statuses/extend`
            if (basePost.isLongText && basePost.longText.isNullOrBlank()) {
                val fullText = runCatching {
                    val url = "https://m.weibo.cn/statuses/extend".toHttpUrl().newBuilder()
                        .addQueryParameter("id", basePost.id)
                        .build()
                        .toString()
                    val root = httpClient.getMobileJson(
                        pathOrUrl = url,
                        referer = "https://m.weibo.cn/detail/${basePost.mid.ifBlank { basePost.id }}",
                    )
                    WeiboFeedParser.parseLongText(root)
                }.getOrNull()

                if (fullText != null) {
                    if (local != null) {
                        postDao.updateLongText(basePost.id, fullText.plain, fullText.html)
                    }
                    return@runCatching basePost.copy(
                        longText = fullText.plain,
                        longTextHtml = fullText.html,
                    )
                }
            }
            basePost
        }
    }

    private suspend fun fetchRemoteSingleStatus(postId: String): PostEntity? {
        val mobileAttempt = runCatching {
            val url = "https://m.weibo.cn/statuses/show".toHttpUrl().newBuilder()
                .addQueryParameter("id", postId)
                .build()
                .toString()
            val root = httpClient.getMobileJson(
                pathOrUrl = url,
                referer = "https://m.weibo.cn/detail/$postId",
            )
            WeiboDetailParser.parseSingleStatus(root)
        }.getOrNull()
        if (mobileAttempt != null) return mobileAttempt

        return runCatching {
            val desktopUrl = "https://weibo.com/ajax/statuses/show".toHttpUrl().newBuilder()
                .addQueryParameter("id", postId)
                .build()
                .toString()
            val root = httpClient.getDesktopJson(desktopUrl)
            WeiboDetailParser.parseSingleStatus(root)
        }.getOrNull()
    }

    suspend fun fetchComments(
        postId: String,
        mid: String,
        sortMode: CommentSortMode,
        maxId: Long = 0L,
        maxIdType: Int = 0,
    ): Result<CommentPageResult> = withContext(Dispatchers.IO) {
        runCatching {
            val safeMid = mid.ifBlank { postId }
            val url = "https://m.weibo.cn/comments/hotflow".toHttpUrl().newBuilder()
                .addQueryParameter("id", postId)
                .addQueryParameter("mid", safeMid)
                .addQueryParameter("max_id_type", maxIdType.toString())
                .addQueryParameter("flow", sortMode.flow.toString())
                .apply {
                    if (maxId > 0L) {
                        addQueryParameter("max_id", maxId.toString())
                    }
                }
                .build()
                .toString()
            val root = httpClient.getMobileJson(
                pathOrUrl = url,
                referer = "https://m.weibo.cn/detail/$safeMid",
            )
            WeiboDetailParser.parseHotFlowComments(root)
        }
    }

    suspend fun fetchChildComments(
        rootCommentId: String,
        maxId: Long = 0L,
        maxIdType: Int = 0,
    ): Result<CommentPageResult> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "https://m.weibo.cn/comments/hotFlowChild".toHttpUrl().newBuilder()
                .addQueryParameter("cid", rootCommentId)
                .addQueryParameter("max_id", maxId.toString())
                .addQueryParameter("max_id_type", maxIdType.toString())
                .build()
                .toString()
            val root = httpClient.getMobileJson(pathOrUrl = url)
            WeiboDetailParser.parseHotFlowChildComments(root)
        }
    }

    suspend fun fetchReposts(
        postId: String,
        page: Int = 1,
    ): Result<RepostPageResult> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "https://m.weibo.cn/api/statuses/repostTimeline".toHttpUrl().newBuilder()
                .addQueryParameter("id", postId)
                .addQueryParameter("page", page.toString())
                .build()
                .toString()
            val root = httpClient.getMobileJson(
                pathOrUrl = url,
                referer = "https://m.weibo.cn/detail/$postId",
            )
            WeiboDetailParser.parseRepostTimeline(root, currentPage = page)
        }
    }

    suspend fun createComment(
        post: PostEntity,
        content: String,
    ): Result<WeiboCommentItem?> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = content.trim()
            require(trimmed.isNotBlank()) { "评论内容不能为空" }
            val root = httpClient.createComment(
                postId = post.id,
                content = trimmed,
                mid = post.mid,
            )
            val newCount = post.commentsCount + 1
            postDao.updateCommentsCount(post.id, newCount)
            postChangeBus.emit(
                PostChangeEvent.CommentCountChanged(
                    postId = post.id,
                    delta = 1,
                    latestCount = newCount,
                ),
            )
            OjoAppLogger.i("Comment", "发表评论成功 postId=${post.id}")
            WeiboDetailParser.parseSingleCreatedComment(root)
        }
    }

    suspend fun replyComment(
        post: PostEntity,
        targetCommentId: String,
        content: String,
    ): Result<WeiboCommentItem?> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = content.trim()
            require(trimmed.isNotBlank()) { "回复内容不能为空" }
            val root = httpClient.replyComment(
                postId = post.id,
                cid = targetCommentId,
                content = trimmed,
                mid = post.mid,
            )
            val newCount = post.commentsCount + 1
            postDao.updateCommentsCount(post.id, newCount)
            postChangeBus.emit(
                PostChangeEvent.CommentCountChanged(
                    postId = post.id,
                    delta = 1,
                    latestCount = newCount,
                ),
            )
            OjoAppLogger.i("Comment", "回复评论成功 postId=${post.id}, cid=$targetCommentId")
            WeiboDetailParser.parseSingleCreatedComment(root)
        }
    }

    suspend fun repostPost(
        post: PostEntity,
        content: String,
        dualComment: Boolean,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val finalContent = content.trim().ifBlank { "转发微博" }
            httpClient.repostPost(
                postId = post.id,
                content = finalContent,
                dualComment = dualComment,
                mid = post.mid,
            )
            val newRepostCount = post.repostsCount + 1
            postDao.updateRepostsCount(post.id, newRepostCount)
            postChangeBus.emit(
                PostChangeEvent.RepostCountChanged(
                    postId = post.id,
                    delta = 1,
                    latestCount = newRepostCount,
                ),
            )
            if (dualComment) {
                val newCommentCount = post.commentsCount + 1
                postDao.updateCommentsCount(post.id, newCommentCount)
                postChangeBus.emit(
                    PostChangeEvent.CommentCountChanged(
                        postId = post.id,
                        delta = 1,
                        latestCount = newCommentCount,
                    ),
                )
            }
            OjoAppLogger.i("Repost", "转发微博成功 postId=${post.id}, dualComment=$dualComment")
        }
    }

    suspend fun toggleCommentLike(
        post: PostEntity,
        comment: WeiboCommentItem,
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val targetLiked = !comment.liked
            httpClient.likeComment(
                commentId = comment.id,
                postId = post.id,
                like = targetLiked,
                mid = post.mid,
            )
            OjoAppLogger.i("CommentLike", "${if (targetLiked) "评论点赞" else "取消评论赞"}成功 cid=${comment.id}")
            targetLiked
        }
    }

    suspend fun toggleLike(post: PostEntity): Result<Boolean> = feedRepository.toggleLike(post)

    suspend fun toggleFavorite(post: PostEntity): Result<Boolean> = feedRepository.toggleFavorite(post)

    suspend fun fetchRetweetLongText(rtId: String): Result<String> = feedRepository.fetchLongTextDirect(rtId)
}
