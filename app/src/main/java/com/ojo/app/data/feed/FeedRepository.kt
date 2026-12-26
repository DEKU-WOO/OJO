package com.ojo.app.data.feed

import android.os.SystemClock
import androidx.room.withTransaction
import com.ojo.app.data.cache.CacheConfig
import com.ojo.app.data.db.BlockFilter
import com.ojo.app.data.db.OjoDatabase
import com.ojo.app.data.db.entity.BlockRuleEntity
import com.ojo.app.data.db.entity.FeedGroupEntity
import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.db.entity.ReadingAnchorEntity
import com.ojo.app.data.network.PostChangeEvent
import com.ojo.app.data.network.WeiboHttpClient
import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class FeedRefreshResult(
    val fetchedCount: Int,
    val newInsertedCount: Int,
    val blockedCount: Int,
    val hasGapCreated: Boolean,
    val nextCursor: String?,
)

data class DatabasePruneStats(
    val expiredDeleted: Int,
    val overflowDeleted: Int,
    val remainingPosts: Int,
    val protectedCount: Int = 0,
) {
    val totalDeleted: Int
        get() = expiredDeleted + overflowDeleted
}

/**
 * Single source of truth for Weibo following timelines, custom feed groups,
 * gap detection & gap loading, reading anchors, local block filtering, and Room eviction.
 */
class FeedRepository(
    private val database: OjoDatabase,
    private val httpClient: WeiboHttpClient,
    val longTextPreloader: LongTextPreloader,
    private val repoScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val postDao = database.postDao()
    private val groupDao = database.feedGroupDao()
    private val anchorDao = database.readingAnchorDao()
    private val blockRuleDao = database.blockRuleDao()
    private val groupMemberCountCache = ConcurrentHashMap<String, Int>()
    private val lastMemberSyncAtMs = ConcurrentHashMap<String, Long>()

    init {
        observeGlobalPostChanges()
    }

    suspend fun ensureDefaultGroup() = withContext(Dispatchers.IO) {
        if (groupDao.getById(PostEntity.GROUP_ALL_FOLLOWING) == null) {
            groupDao.upsert(FeedGroupEntity.defaultAllGroup())
        }
        purgePublicDiscoveryChannelsLocked()
    }

    private suspend fun purgePublicDiscoveryChannelsLocked() {
        val staleChannelGids = groupDao.getGroups()
            .filter { !it.isDefault && WeiboFeedParser.isPublicDiscoveryChannel(it) }
            .map { it.gid }
        if (staleChannelGids.isNotEmpty()) {
            val removed = groupDao.deleteByGids(staleChannelGids)
            if (removed > 0) {
                OjoAppLogger.i("FeedGroup", "已自动清理历史遗留的公共发现频道脏数据: $removed 项")
            }
        }
    }

    fun observeFeedGroups(): Flow<List<FeedGroupEntity>> = groupDao.observeVisibleGroups()

    fun observeAllFeedGroups(): Flow<List<FeedGroupEntity>> = groupDao.observeGroups()

    suspend fun getVisibleFeedGroups(): List<FeedGroupEntity> = withContext(Dispatchers.IO) {
        groupDao.getVisibleGroups()
    }

    /**
     * Updates visibility for any feed group (including "全部关注").
     * Enforces the guard rule that at least 1 visible group must remain enabled.
     * @return `true` if updated, `false` if blocked by the last-visible-group guard.
     */
    suspend fun setGroupVisibility(gid: String, isVisible: Boolean): Boolean = withContext(Dispatchers.IO) {
        val updated = database.withTransaction {
            if (!isVisible) {
                val visibleGroups = groupDao.getVisibleGroups()
                if (visibleGroups.size <= 1 && visibleGroups.any { it.gid == gid }) {
                    return@withTransaction false
                }
            }
            groupDao.updateVisibility(gid = gid, isVisible = isVisible)
            true
        }
        if (updated) {
            OjoAppLogger.i("FeedGroup", "更新分组显隐: gid=$gid -> visible=$isVisible")
        } else {
            OjoAppLogger.i("FeedGroup", "阻止关闭最后一个可见分组: gid=$gid")
        }
        updated
    }

    suspend fun destroyUserGroup(gid: String): Result<Unit> = withContext(Dispatchers.IO) {
        val safeGid = gid.trim()
        if (safeGid.isBlank() || safeGid == PostEntity.GROUP_ALL_FOLLOWING) {
            return@withContext Result.failure(IllegalArgumentException("系统分组不支持删除"))
        }
        val group = groupDao.getById(safeGid)
        if (group != null && (group.isDefault || !group.isCustom)) {
            return@withContext Result.failure(IllegalArgumentException("系统分组不支持删除"))
        }
        runCatching {
            httpClient.destroyUserGroup(safeGid)
            val removed = database.withTransaction {
                val count = groupDao.deleteByGids(listOf(safeGid))
                if (groupDao.getVisibleGroups().isEmpty()) {
                    val fallback = groupDao.getGroups().firstOrNull()
                    if (fallback != null) {
                        groupDao.updateVisibility(gid = fallback.gid, isVisible = true)
                    }
                }
                count
            }
            OjoAppLogger.i(
                "FeedGroup",
                "已同步移除本地自定义分组: gid=$safeGid, title=${group?.title.orEmpty()}, removed=$removed",
            )
        }
    }

    suspend fun saveGroupOrder(orderedGroups: List<FeedGroupEntity>) = withContext(Dispatchers.IO) {
        if (orderedGroups.isEmpty()) return@withContext
        val now = System.currentTimeMillis()
        val distinctGroups = orderedGroups.distinctBy { it.gid }
        val hasAnyVisible = distinctGroups.any { it.isVisible }
        val normalized = distinctGroups.mapIndexed { idx, group ->
            group.copy(
                sortOrder = idx,
                isVisible = if (!hasAnyVisible && idx == 0) true else group.isVisible,
                userCustomized = true,
                updatedAtMillis = now,
            )
        }
        groupDao.upsertAll(normalized)
        OjoAppLogger.i("FeedGroup", "已批量持久化拖拽后的分组排序（共 ${normalized.size} 项）")
    }

    /**
     * Observes Room posts for [groupId] with live pre-render [BlockFilter] applied on [Dispatchers.Default].
     */
    fun observeGroupFeed(groupId: String): Flow<List<PostEntity>> =
        combine(
            postDao.observeGroupPosts(groupId),
            blockRuleDao.observeRules(),
        ) { posts, rules ->
            BlockFilter.filterPosts(posts, rules)
        }.flowOn(Dispatchers.Default)

    fun observeReadingAnchor(groupId: String): Flow<ReadingAnchorEntity?> =
        anchorDao.observeAnchor(groupId)

    suspend fun getReadingAnchor(groupId: String): ReadingAnchorEntity? = withContext(Dispatchers.IO) {
        anchorDao.getAnchor(groupId)
    }

    suspend fun saveReadingAnchor(
        groupId: String,
        anchorPostId: String,
        firstVisibleItemIndex: Int,
        firstVisibleItemScrollOffset: Int,
    ) = withContext(Dispatchers.IO) {
        if (anchorPostId.isBlank() || anchorPostId.startsWith(PostEntity.GAP_ID_PREFIX)) return@withContext
        anchorDao.upsert(
            ReadingAnchorEntity(
                groupId = groupId,
                anchorPostId = anchorPostId,
                firstVisibleItemIndex = firstVisibleItemIndex,
                firstVisibleItemScrollOffset = firstVisibleItemScrollOffset,
                updatedAtMillis = System.currentTimeMillis(),
            ),
        )
    }

    fun observeBlockRules(): Flow<List<BlockRuleEntity>> = blockRuleDao.observeRules()

    suspend fun addBlockRule(rule: BlockRuleEntity) = withContext(Dispatchers.IO) {
        blockRuleDao.insert(rule)
        OjoAppLogger.i("BlockRule", "新增本地屏蔽规则: ${rule.type}=${rule.value}")
    }

    suspend fun removeBlockRule(id: Long) = withContext(Dispatchers.IO) {
        blockRuleDao.deleteById(id)
    }

    /**
     * Toggles favorite state via Weibo web AJAX API (`/ajax/statuses/createFavorites` or `/ajax/statuses/destoryFavorites`)
     * with optimistic Room update + [PostChangeBus] broadcast and automatic rollback on failure.
     */
    suspend fun toggleFavorite(post: PostEntity): Result<Boolean> = withContext(Dispatchers.IO) {
        val previous = post.favorited
        val target = !previous

        // Optimistic update + global event broadcast (also protects post from Room eviction)
        postDao.updateFavoriteState(post.id, target)
        httpClient.postChangeBus.emit(PostChangeEvent.FavoriteChanged(post.id, target))

        val endpoint = if (target) {
            "https://weibo.com/ajax/statuses/createFavorites"
        } else {
            "https://weibo.com/ajax/statuses/destoryFavorites"
        }
        val payload = """{"id":"${post.id}"}"""

        val outcome = runCatching {
            val root = httpClient.postDesktopJson(
                pathOrUrl = endpoint,
                jsonBody = payload,
                referer = WeiboHttpClient.DESKTOP_ORIGIN_REFERER,
                requireXsrf = true,
            )
            val obj = root as? JsonObject
            val ok = (obj?.get("ok") as? JsonPrimitive)?.intOrNull
            val msg = ((obj?.get("msg") as? JsonPrimitive)?.content
                ?: (obj?.get("message") as? JsonPrimitive)?.content).orEmpty()

            val alreadyInDesiredState = (target && msg.contains("已收藏")) || (!target && msg.contains("未收藏"))
            if (ok != 1 && !alreadyInDesiredState) {
                error(msg.ifBlank { if (target) "收藏失败，请稍后重试" else "取消收藏失败，请稍后重试" })
            }
            OjoAppLogger.i("Favorite", "${if (target) "收藏" else "取消收藏"}成功 id=${post.id}")
            target
        }

        if (outcome.isFailure) {
            // Rollback optimistic update on failure
            postDao.updateFavoriteState(post.id, previous)
            httpClient.postChangeBus.emit(PostChangeEvent.FavoriteChanged(post.id, previous))
            OjoAppLogger.w(
                "Favorite",
                "${if (target) "收藏" else "取消收藏"}失败已回滚 id=${post.id}: ${outcome.exceptionOrNull()?.message}",
            )
        }
        outcome
    }

    /**
     * Fetches full long text directly from `/statuses/extend` (used on demand for retweeted long posts).
     */
    suspend fun fetchLongTextDirect(statusId: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val id = statusId.trim()
            require(id.isNotBlank()) { "微博 ID 为空" }
            val cached = postDao.getCachedLongText(id)
            if (!cached.isNullOrBlank()) return@runCatching cached

            val url = "https://m.weibo.cn/statuses/extend".toHttpUrl().newBuilder()
                .addQueryParameter("id", id)
                .build()
                .toString()
            val root = httpClient.getMobileJson(url)
            val parsed = WeiboFeedParser.parseLongText(root)
                ?: error("未能获取到完整全文")
            postDao.updateLongText(id, parsed.plain, parsed.html)
            parsed.plain
        }
    }

    /**
     * Fetches "My Comments" via Weibo message center endpoints:
     * 1. Primary: `GET https://m.weibo.cn/message/myCmt?page=$page` (with `Referer: https://m.weibo.cn/message/myCmt`)
     * 2. Fallback: `GET https://weibo.com/ajax/message/myCmt?page=$page` (with `weibo.com` Cookie & `X-XSRF-TOKEN`)
     * Treats `{"ok":0,"data":false}` as a valid empty/end-of-list response.
     */
    suspend fun fetchMyComments(page: Int): Result<List<MyCommentItem>> = withContext(Dispatchers.IO) {
        runCatching {
            var resolved: List<MyCommentItem> = emptyList()
            var lastError: Throwable? = null
            var hadValidEmptyOrEnd = false

            fun isExplicitFalseData(root: JsonElement): Boolean {
                val dataEl = (root as? JsonObject)?.get("data")
                return dataEl is JsonPrimitive && dataEl.booleanOrNull == false
            }

            // Channel 1: Mobile message center myCmt
            runCatching {
                val root = httpClient.getMobileJson(
                    pathOrUrl = "https://m.weibo.cn/message/myCmt?page=$page",
                    referer = "https://m.weibo.cn/message/myCmt",
                )
                val ok = ((root as? JsonObject)?.get("ok") as? JsonPrimitive)?.intOrNull
                val parsed = withContext(Dispatchers.Default) { WeiboFeedParser.parseMyCommentsPage(root) }
                if (parsed.isNotEmpty()) {
                    resolved = parsed
                    OjoAppLogger.i("Interactions", "我的评论拉取成功 (m.weibo.cn/message/myCmt, page=$page, count=${parsed.size})")
                } else if (ok == 1 || isExplicitFalseData(root)) {
                    hadValidEmptyOrEnd = true
                    OjoAppLogger.i("Interactions", "我的评论主通道无更多数据 (m.weibo.cn/message/myCmt, page=$page, ok=$ok)")
                }
            }.onFailure { t ->
                lastError = t
                OjoAppLogger.d("Interactions", "我的评论主通道失败 (m.weibo.cn/message/myCmt): ${t.message}")
            }

            // Channel 2: Desktop AJAX message center myCmt
            if (resolved.isEmpty()) {
                runCatching {
                    val root = httpClient.getDesktopJson(
                        pathOrUrl = "https://weibo.com/ajax/message/myCmt?page=$page",
                        referer = WeiboHttpClient.DESKTOP_ORIGIN_REFERER,
                    )
                    val ok = ((root as? JsonObject)?.get("ok") as? JsonPrimitive)?.intOrNull
                    val parsed = withContext(Dispatchers.Default) { WeiboFeedParser.parseMyCommentsPage(root) }
                    if (parsed.isNotEmpty()) {
                        resolved = parsed
                        OjoAppLogger.i("Interactions", "我的评论拉取成功 (weibo.com/ajax/message/myCmt, page=$page, count=${parsed.size})")
                    } else if (ok == 1 || isExplicitFalseData(root)) {
                        hadValidEmptyOrEnd = true
                        OjoAppLogger.i("Interactions", "我的评论备用通道无更多数据 (weibo.com/ajax/message/myCmt, page=$page, ok=$ok)")
                    }
                }.onFailure { t ->
                    lastError = t
                    OjoAppLogger.d("Interactions", "我的评论备用通道失败 (weibo.com/ajax/message/myCmt): ${t.message}")
                }
            }

            when {
                resolved.isNotEmpty() -> resolved
                hadValidEmptyOrEnd || page > 1 -> emptyList()
                else -> throw lastError ?: IllegalStateException("暂无评论数据")
            }
        }
    }

    /**
     * Deletes a comment posted by current user (desktop `/ajax/comments/destroy` with mobile fallback).
     */
    suspend fun deleteMyComment(commentId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val cid = commentId.trim()
            require(cid.isNotBlank()) { "评论 ID 不能为空" }
            val desktopAttempt = runCatching {
                val root = httpClient.postDesktopJson(
                    pathOrUrl = "https://weibo.com/ajax/comments/destroy",
                    jsonBody = """{"cid":"$cid"}""",
                )
                val obj = root as? JsonObject
                val ok = (obj?.get("ok") as? JsonPrimitive)?.intOrNull
                val msg = ((obj?.get("msg") as? JsonPrimitive)?.content
                    ?: (obj?.get("message") as? JsonPrimitive)?.content).orEmpty()
                if (ok != 1) error(msg.ifBlank { "删除评论失败" })
            }
            if (desktopAttempt.isSuccess) {
                OjoAppLogger.i("Comment", "已删除我的评论 cid=$cid (desktop)")
                return@runCatching
            }
            val mobileRoot = httpClient.postMobileForm(
                pathOrUrl = "https://m.weibo.cn/api/comments/destroy",
                params = mapOf("cid" to cid),
                requireWriteToken = true,
            )
            val obj = mobileRoot as? JsonObject
            val ok = (obj?.get("ok") as? JsonPrimitive)?.intOrNull
            val msg = ((obj?.get("msg") as? JsonPrimitive)?.content
                ?: (obj?.get("message") as? JsonPrimitive)?.content).orEmpty()
            if (ok != 1) {
                error(msg.ifBlank { desktopAttempt.exceptionOrNull()?.message ?: "删除评论失败" })
            }
            OjoAppLogger.i("Comment", "已删除我的评论 cid=$cid (mobile)")
        }
    }

    /**
     * Toggles like state via real Weibo API with immediate Room persistence (`liked = true/false`,
     * protected from automatic cache eviction) and automatic rollback on failure.
     */
    suspend fun toggleLike(post: PostEntity): Result<Boolean> = withContext(Dispatchers.IO) {
        val previousLiked = post.liked
        val previousCount = post.attitudesCount
        val targetLiked = !previousLiked
        val nextCount = (previousCount + if (targetLiked) 1 else -1).coerceAtLeast(0)

        // Optimistic persistence to Room + PostChangeBus broadcast
        postDao.updateLikeState(post.id, liked = targetLiked, attitudesCount = nextCount)
        httpClient.postChangeBus.emit(PostChangeEvent.LikeChanged(post.id, liked = targetLiked, likesCount = nextCount))

        val outcome = runCatching {
            val desktopEndpoint = if (targetLiked) {
                "https://weibo.com/ajax/statuses/setLike"
            } else {
                "https://weibo.com/ajax/statuses/cancelLike"
            }
            val desktopAttempt = runCatching {
                val root = httpClient.postDesktopJson(
                    pathOrUrl = desktopEndpoint,
                    jsonBody = """{"id":"${post.id}"}""",
                )
                val obj = root as? JsonObject
                val ok = (obj?.get("ok") as? JsonPrimitive)?.intOrNull
                val msg = ((obj?.get("msg") as? JsonPrimitive)?.content
                    ?: (obj?.get("message") as? JsonPrimitive)?.content).orEmpty()
                val alreadyDone = (targetLiked && msg.contains("已赞")) || (!targetLiked && msg.contains("未赞"))
                if (ok != 1 && !alreadyDone) {
                    error(msg.ifBlank { if (targetLiked) "点赞失败" else "取消点赞失败" })
                }
            }
            if (desktopAttempt.isFailure) {
                val mobileEndpoint = if (targetLiked) {
                    "https://m.weibo.cn/api/attitudes/create"
                } else {
                    "https://m.weibo.cn/api/attitudes/destroy"
                }
                val mobileRoot = httpClient.postMobileForm(
                    pathOrUrl = mobileEndpoint,
                    params = mapOf("id" to post.id, "attitude" to "heart"),
                    referer = "https://m.weibo.cn/detail/${post.mid.ifBlank { post.id }}",
                    requireWriteToken = true,
                )
                val obj = mobileRoot as? JsonObject
                val ok = (obj?.get("ok") as? JsonPrimitive)?.intOrNull
                val msg = ((obj?.get("msg") as? JsonPrimitive)?.content
                    ?: (obj?.get("message") as? JsonPrimitive)?.content).orEmpty()
                val alreadyDone = (targetLiked && msg.contains("已赞")) || (!targetLiked && msg.contains("未赞"))
                if (ok != 1 && !alreadyDone) {
                    error(msg.ifBlank { desktopAttempt.exceptionOrNull()?.message ?: "点赞操作失败" })
                }
            }
            OjoAppLogger.i("Like", "${if (targetLiked) "点赞" else "取消点赞"}成功并已落库 id=${post.id}")
            targetLiked
        }

        if (outcome.isFailure) {
            postDao.updateLikeState(post.id, liked = previousLiked, attitudesCount = previousCount)
            httpClient.postChangeBus.emit(
                PostChangeEvent.LikeChanged(post.id, liked = previousLiked, likesCount = previousCount),
            )
            OjoAppLogger.w("Like", "点赞操作失败已回滚 id=${post.id}: ${outcome.exceptionOrNull()?.message}")
        }
        outcome
    }

    /**
     * Fetches "My Likes" via 3-channel remote probing + mandatory page-1 merge with Room `liked = 1` posts:
     * 1. Mobile profile like container `230413${uid}_-_WEIBO_SECOND_PROFILE_LIKE_WEIBO`
     * 2. Desktop `https://weibo.com/ajax/statuses/likelist?uid=$uid&page=$page`
     * 3. Mobile legacy `https://m.weibo.cn/api/attitudes/myLike?page=$page`
     */
    suspend fun fetchMyLikes(page: Int): Result<List<PostEntity>> = withContext(Dispatchers.IO) {
        runCatching {
            val uid = httpClient.resolveCurrentUid()
            val localLiked = if (page == 1) {
                runCatching { postDao.getLocallyLikedPosts() }.getOrDefault(emptyList())
            } else {
                emptyList()
            }

            var remotePosts: List<PostEntity> = emptyList()
            var lastError: Throwable? = null
            var hadValidEmptyResponse = false

            // Channel 1: Mobile profile secondary like container
            if (uid.isNotBlank()) {
                runCatching {
                    val url = "https://m.weibo.cn/api/container/getIndex?containerid=230413${uid}_-_WEIBO_SECOND_PROFILE_LIKE_WEIBO&page=$page"
                    val root = httpClient.getMobileJson(url)
                    val ok = ((root as? JsonObject)?.get("ok") as? JsonPrimitive)?.intOrNull
                    val parsed = withContext(Dispatchers.Default) {
                        WeiboFeedParser.parseArchivePostsPage(root, groupId = "archive_likes", markLiked = true)
                    }
                    if (parsed.isNotEmpty()) {
                        remotePosts = parsed
                        OjoAppLogger.i("Interactions", "我的点赞拉取成功 (profile container, uid=$uid, page=$page, remote=${parsed.size}, local=${localLiked.size})")
                    } else if (ok == 1) {
                        hadValidEmptyResponse = true
                    }
                }.onFailure { t ->
                    lastError = t
                    OjoAppLogger.d("Interactions", "我的点赞主页容器通道失败: ${t.message}")
                }
            }

            // Channel 2: Desktop likelist with explicit uid
            if (remotePosts.isEmpty() && uid.isNotBlank()) {
                runCatching {
                    val root = httpClient.getDesktopJson(
                        pathOrUrl = "https://weibo.com/ajax/statuses/likelist?uid=$uid&page=$page",
                        referer = WeiboHttpClient.DESKTOP_ORIGIN_REFERER,
                    )
                    val ok = ((root as? JsonObject)?.get("ok") as? JsonPrimitive)?.intOrNull
                    val parsed = withContext(Dispatchers.Default) {
                        WeiboFeedParser.parseArchivePostsPage(root, groupId = "archive_likes", markLiked = true)
                    }
                    if (parsed.isNotEmpty()) {
                        remotePosts = parsed
                        OjoAppLogger.i("Interactions", "我的点赞拉取成功 (desktop likelist, uid=$uid, page=$page, remote=${parsed.size}, local=${localLiked.size})")
                    } else if (ok == 1) {
                        hadValidEmptyResponse = true
                    }
                }.onFailure { t ->
                    lastError = t
                    OjoAppLogger.d("Interactions", "我的点赞桌面通道失败: ${t.message}")
                }
            }

            // Channel 3: Mobile legacy myLike
            if (remotePosts.isEmpty()) {
                runCatching {
                    val root = httpClient.getMobileJson("https://m.weibo.cn/api/attitudes/myLike?page=$page")
                    val ok = ((root as? JsonObject)?.get("ok") as? JsonPrimitive)?.intOrNull
                    val parsed = withContext(Dispatchers.Default) {
                        WeiboFeedParser.parseArchivePostsPage(root, groupId = "archive_likes", markLiked = true)
                    }
                    if (parsed.isNotEmpty()) {
                        remotePosts = parsed
                        OjoAppLogger.i("Interactions", "我的点赞拉取成功 (mobile myLike, page=$page, remote=${parsed.size}, local=${localLiked.size})")
                    } else if (ok == 1) {
                        hadValidEmptyResponse = true
                    }
                }.onFailure { t ->
                    lastError = t
                    OjoAppLogger.d("Interactions", "我的点赞经典通道失败: ${t.message}")
                }
            }

            if (page == 1 && localLiked.isNotEmpty()) {
                val merged = (localLiked + remotePosts).distinctBy { it.id }
                OjoAppLogger.i(
                    "Interactions",
                    "我的点赞合并完成 (page=1, uid=$uid, remote=${remotePosts.size}, local=${localLiked.size}, merged=${merged.size})",
                )
                return@runCatching merged
            }
            if (remotePosts.isNotEmpty() || hadValidEmptyResponse || page > 1) {
                OjoAppLogger.i("Interactions", "我的点赞探测完成 (page=$page, uid=$uid, count=${remotePosts.size})")
                remotePosts
            } else {
                throw lastError ?: IllegalStateException("暂无点赞数据")
            }
        }
    }

    /**
     * Cancels a like on a post and broadcasts update via [PostChangeBus].
     */
    suspend fun cancelLike(post: PostEntity): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val desktopAttempt = runCatching {
                val root = httpClient.postDesktopJson(
                    pathOrUrl = "https://weibo.com/ajax/statuses/cancelLike",
                    jsonBody = """{"id":"${post.id}"}""",
                )
                val obj = root as? JsonObject
                val ok = (obj?.get("ok") as? JsonPrimitive)?.intOrNull
                val msg = ((obj?.get("msg") as? JsonPrimitive)?.content
                    ?: (obj?.get("message") as? JsonPrimitive)?.content).orEmpty()
                if (ok != 1 && !msg.contains("未赞")) error(msg.ifBlank { "取消点赞失败" })
            }
            if (desktopAttempt.isFailure) {
                val mobileRoot = httpClient.postMobileForm(
                    pathOrUrl = "https://m.weibo.cn/api/attitudes/destroy",
                    params = mapOf("id" to post.id, "attitude" to "heart"),
                    requireWriteToken = true,
                )
                val obj = mobileRoot as? JsonObject
                val ok = (obj?.get("ok") as? JsonPrimitive)?.intOrNull
                val msg = ((obj?.get("msg") as? JsonPrimitive)?.content
                    ?: (obj?.get("message") as? JsonPrimitive)?.content).orEmpty()
                if (ok != 1 && !msg.contains("未赞")) {
                    error(msg.ifBlank { desktopAttempt.exceptionOrNull()?.message ?: "取消点赞失败" })
                }
            }
            val nextCount = (post.attitudesCount - 1).coerceAtLeast(0)
            postDao.updateLikeState(post.id, liked = false, attitudesCount = nextCount)
            httpClient.postChangeBus.emit(PostChangeEvent.LikeChanged(post.id, liked = false, likesCount = nextCount))
            OjoAppLogger.i("Like", "已取消点赞 id=${post.id}")
        }
    }

    /**
     * Fetches "My Favorites" page via desktop `favorites/all_fav` with mobile `api/favorites` fallback.
     */
    suspend fun fetchMyFavorites(page: Int): Result<List<PostEntity>> = withContext(Dispatchers.IO) {
        runCatching {
            val desktopAttempt = runCatching {
                val root = httpClient.getDesktopJson("https://weibo.com/ajax/favorites/all_fav?page=$page")
                withContext(Dispatchers.Default) {
                    WeiboFeedParser.parseArchivePostsPage(root, groupId = "archive_favorites", markFavorited = true)
                }
            }
            if (desktopAttempt.isSuccess && (desktopAttempt.getOrThrow().isNotEmpty() || page > 1)) {
                return@runCatching desktopAttempt.getOrThrow()
            }
            val mobileAttempt = runCatching {
                val root = httpClient.getMobileJson("https://m.weibo.cn/api/favorites?page=$page")
                withContext(Dispatchers.Default) {
                    WeiboFeedParser.parseArchivePostsPage(root, groupId = "archive_favorites", markFavorited = true)
                }
            }
            if (mobileAttempt.isSuccess) {
                mobileAttempt.getOrThrow()
            } else {
                desktopAttempt.getOrThrow()
            }
        }
    }

    /**
     * Syncs custom following groups from Weibo (desktop `allGroups` with mobile fallback)
     * while preserving local user-customized `isVisible` and `sortOrder` settings.
     */
    suspend fun syncFeedGroups(): List<FeedGroupEntity> = withContext(Dispatchers.IO) {
        ensureDefaultGroup()
        val existingByGid = groupDao.getGroups().associateBy { it.gid }
        val maxExistingOrder = existingByGid.values.maxOfOrNull { it.sortOrder } ?: 0

        val parsed = runCatching {
            val desktopRoot = httpClient.getDesktopJson(
                "https://weibo.com/ajax/feed/allGroups?is_new_segment=1&fetch_hot=0",
            )
            WeiboFeedParser.parseFeedGroups(desktopRoot)
        }.getOrElse { desktopErr ->
            OjoAppLogger.d("Feed", "桌面端分组列表不可用，回退移动端路由: ${desktopErr.message}")
            runCatching {
                val mobileRoot = httpClient.getMobileJson(
                    "https://m.weibo.cn/api/container/getIndex?containerid=100803",
                )
                WeiboFeedParser.parseFeedGroups(mobileRoot)
            }.getOrDefault(listOf(FeedGroupEntity.defaultAllGroup()))
        }

        val remoteGroups = if (parsed.isEmpty()) listOf(FeedGroupEntity.defaultAllGroup()) else parsed
        val hasAnyCustomized = existingByGid.values.any { it.userCustomized }
        var nextAppendOrder = maxExistingOrder + 1
        val mergedRaw = remoteGroups.map { remote ->
            val local = existingByGid[remote.gid]
            val baseRemote = if (remote.isDefault) FeedGroupEntity.defaultAllGroup() else remote
            if (local != null && local.userCustomized) {
                baseRemote.copy(
                    isVisible = local.isVisible,
                    sortOrder = local.sortOrder,
                    userCustomized = true,
                )
            } else if (hasAnyCustomized) {
                // Preserve user's custom ordering when appending newly discovered groups
                baseRemote.copy(
                    isVisible = local?.isVisible ?: baseRemote.isVisible,
                    sortOrder = local?.sortOrder ?: nextAppendOrder++,
                    userCustomized = false,
                )
            } else {
                baseRemote.copy(
                    isVisible = local?.isVisible ?: baseRemote.isVisible,
                )
            }
        }
        val merged = if (mergedRaw.none { it.isVisible } && mergedRaw.isNotEmpty()) {
            val firstGid = mergedRaw.minWith(compareBy<FeedGroupEntity> { it.sortOrder }.thenBy { it.gid }).gid
            mergedRaw.map { if (it.gid == firstGid) it.copy(isVisible = true) else it }
        } else {
            mergedRaw
        }

        groupDao.upsertAll(merged)
        val nonDefaultIds = merged.filter { !it.isDefault }.map { it.gid }
        if (nonDefaultIds.isEmpty()) {
            groupDao.deleteAllCustomGroups()
        } else {
            groupDao.deleteCustomGroupsNotIn(nonDefaultIds)
        }
        val visibleCount = merged.count { it.isVisible }
        OjoAppLogger.i("Feed", "已同步关注分组列表，共 ${merged.size} 个（当前显示 $visibleCount 个）")
        merged
    }

    /**
     * Pull-to-refresh for [groupId]:
     * - Fetches latest page from Weibo
     * - Sorts & deduplicates on [Dispatchers.Default]
     * - Applies pre-ingestion [BlockFilter]
     * - Detects time gap against existing local newest post and inserts a clickable gap marker when disjoint
     */
    suspend fun refreshGroupFeed(groupId: String = PostEntity.GROUP_ALL_FOLLOWING): FeedRefreshResult {
        val startMs = SystemClock.elapsedRealtime()
        val localLatest = withContext(Dispatchers.IO) { postDao.getLatestRealPost(groupId) }
        val existingIds = withContext(Dispatchers.IO) { postDao.getGroupRealPostIds(groupId).toHashSet() }
        val rules = withContext(Dispatchers.IO) { blockRuleDao.getAllRules() }

        val page = fetchFeedPageFromNetwork(groupId = groupId, cursor = null)

        val processed = withContext(Dispatchers.Default) {
            val sorted = page.posts
                .distinctBy { it.id }
                .sortedWith(
                    compareByDescending<PostEntity> { it.createdAtMillis }
                        .thenByDescending { it.id },
                )
            val filtered = BlockFilter.filterPosts(sorted, rules)
            val blockedCount = (sorted.size - filtered.size).coerceAtLeast(0)
            val newOnly = filtered.filter { it.id !in existingIds }

            val hasOverlapWithLocal = localLatest != null && sorted.any { it.id in existingIds }
            val oldestFetched = sorted.lastOrNull()
            val shouldCreateGap = localLatest != null &&
                sorted.isNotEmpty() &&
                !hasOverlapWithLocal &&
                !page.nextCursor.isNullOrBlank() &&
                (oldestFetched == null || oldestFetched.createdAtMillis >= localLatest.createdAtMillis)

            val gapMarker = if (shouldCreateGap && oldestFetched != null) {
                buildGapMarker(
                    groupId = groupId,
                    gapMaxId = page.nextCursor!!,
                    boundaryPostId = localLatest!!.id,
                    timestampMillis = (oldestFetched.createdAtMillis - 1L).coerceAtLeast(localLatest.createdAtMillis + 1L),
                )
            } else {
                null
            }

            Triple(filtered, Pair(newOnly.size, blockedCount), gapMarker)
        }

        val (filteredPosts, counts, gapMarker) = processed
        val (newInsertedCount, blockedCount) = counts

        withContext(Dispatchers.IO) {
            val mergedToUpsert = preserveLocalStates(groupId, filteredPosts)
            if (mergedToUpsert.isNotEmpty()) {
                postDao.upsertAll(mergedToUpsert)
            }
            if (gapMarker != null) {
                postDao.upsert(gapMarker)
            }
        }

        val costMs = SystemClock.elapsedRealtime() - startMs
        OjoAppLogger.i(
            "Feed",
            "刷新分组($groupId)完成: 拉取=${page.posts.size}, 新增=$newInsertedCount, 屏蔽=$blockedCount, 断层=${gapMarker != null} (${costMs}ms)",
        )

        return FeedRefreshResult(
            fetchedCount = page.posts.size,
            newInsertedCount = newInsertedCount,
            blockedCount = blockedCount,
            hasGapCreated = gapMarker != null,
            nextCursor = page.nextCursor,
        )
    }

    /**
     * Gap Loading: fetches missing posts starting at [gapPost.gapMaxId] and either closes the gap
     * once it overlaps local cached posts, or shifts the gap marker downward to continue loading.
     */
    suspend fun loadGap(
        groupId: String,
        gapPost: PostEntity,
    ): FeedRefreshResult {
        val cursor = gapPost.gapMaxId
        if (!gapPost.isGapMarker || cursor.isNullOrBlank()) {
            return FeedRefreshResult(0, 0, 0, false, null)
        }

        val startMs = SystemClock.elapsedRealtime()
        val existingIds = withContext(Dispatchers.IO) { postDao.getGroupRealPostIds(groupId).toHashSet() }
        val rules = withContext(Dispatchers.IO) { blockRuleDao.getAllRules() }
        val boundaryPost = gapPost.gapBoundaryPostId?.let { boundaryId ->
            withContext(Dispatchers.IO) { postDao.getPostById(groupId, boundaryId) }
        }

        val page = fetchFeedPageFromNetwork(groupId = groupId, cursor = cursor)

        val processed = withContext(Dispatchers.Default) {
            val sorted = page.posts
                .distinctBy { it.id }
                .sortedWith(
                    compareByDescending<PostEntity> { it.createdAtMillis }
                        .thenByDescending { it.id },
                )
            val filtered = BlockFilter.filterPosts(sorted, rules)
            val blockedCount = (sorted.size - filtered.size).coerceAtLeast(0)
            val newCount = filtered.count { it.id !in existingIds }

            val hitBoundary = sorted.any { it.id in existingIds } ||
                (boundaryPost != null && sorted.any { it.createdAtMillis <= boundaryPost.createdAtMillis })

            val nextGapMarker = if (!hitBoundary && !page.nextCursor.isNullOrBlank() && sorted.isNotEmpty()) {
                val oldestFetched = sorted.last()
                buildGapMarker(
                    groupId = groupId,
                    gapMaxId = page.nextCursor,
                    boundaryPostId = gapPost.gapBoundaryPostId,
                    timestampMillis = oldestFetched.createdAtMillis - 1L,
                )
            } else {
                null
            }

            Triple(filtered, Pair(newCount, blockedCount), nextGapMarker)
        }

        val (filteredPosts, counts, nextGapMarker) = processed
        val (newCount, blockedCount) = counts

        withContext(Dispatchers.IO) {
            postDao.deleteByGroupAndId(groupId, gapPost.id)
            val merged = preserveLocalStates(groupId, filteredPosts)
            if (merged.isNotEmpty()) {
                postDao.upsertAll(merged)
            }
            if (nextGapMarker != null) {
                postDao.upsert(nextGapMarker)
            }
        }

        val costMs = SystemClock.elapsedRealtime() - startMs
        OjoAppLogger.i(
            "Feed",
            "断层补齐($groupId, max_id=$cursor): 拉取=${page.posts.size}, 新增=$newCount, 屏蔽=$blockedCount, 仍有断层=${nextGapMarker != null} (${costMs}ms)",
        )

        return FeedRefreshResult(
            fetchedCount = page.posts.size,
            newInsertedCount = newCount,
            blockedCount = blockedCount,
            hasGapCreated = nextGapMarker != null,
            nextCursor = page.nextCursor,
        )
    }

    /**
     * Loads older posts below the oldest cached post in [groupId].
     */
    suspend fun loadMoreOlder(
        groupId: String = PostEntity.GROUP_ALL_FOLLOWING,
        explicitCursor: String? = null,
    ): FeedRefreshResult {
        val oldestLocal = withContext(Dispatchers.IO) { postDao.getOldestRealPost(groupId) }
        val cursor = explicitCursor?.takeIf { it.isNotBlank() } ?: oldestLocal?.id
        if (cursor.isNullOrBlank()) {
            return refreshGroupFeed(groupId)
        }

        val existingIds = withContext(Dispatchers.IO) { postDao.getGroupRealPostIds(groupId).toHashSet() }
        val rules = withContext(Dispatchers.IO) { blockRuleDao.getAllRules() }
        val page = fetchFeedPageFromNetwork(groupId = groupId, cursor = cursor)

        val (filtered, newCount, blockedCount) = withContext(Dispatchers.Default) {
            val sorted = page.posts
                .distinctBy { it.id }
                .sortedWith(
                    compareByDescending<PostEntity> { it.createdAtMillis }
                        .thenByDescending { it.id },
                )
            val passed = BlockFilter.filterPosts(sorted, rules)
            Triple(passed, passed.count { it.id !in existingIds }, (sorted.size - passed.size).coerceAtLeast(0))
        }

        withContext(Dispatchers.IO) {
            val merged = preserveLocalStates(groupId, filtered)
            if (merged.isNotEmpty()) {
                postDao.upsertAll(merged)
            }
        }

        OjoAppLogger.d(
            "Feed",
            "加载更多历史($groupId, cursor=$cursor): 拉取=${page.posts.size}, 新增=$newCount, 屏蔽=$blockedCount",
        )
        return FeedRefreshResult(
            fetchedCount = page.posts.size,
            newInsertedCount = newCount,
            blockedCount = blockedCount,
            hasGapCreated = false,
            nextCursor = page.nextCursor,
        )
    }

    /**
     * Enforces configured retention days & max item cap while strictly protecting:
     * - Current reading anchors across all groups + +/- 30 surrounding buffer posts
     * - Liked or favorited posts (`liked = 1` / `favorited = 1`)
     */
    suspend fun pruneDatabase(config: CacheConfig): DatabasePruneStats = withContext(Dispatchers.IO) {
        val protectedIds = collectProtectedPostIds()
        val cutoffMillis = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(config.autoCleanDays.days.toLong())

        var expiredDeleted = 0
        var overflowDeleted = 0

        if (protectedIds.size <= SQLITE_SAFE_BIND_LIMIT) {
            val safeProtected = if (protectedIds.isEmpty()) listOf("__ojo_none__") else protectedIds.toList()
            expiredDeleted = postDao.deleteExpiredUnprotected(
                cutoffMillis = cutoffMillis,
                protectedIds = safeProtected,
            )
            val overflowIds = postDao.findOverflowPostIds(
                keepCount = config.timelineMaxCount.count,
                protectedIds = safeProtected,
            )
            if (overflowIds.isNotEmpty()) {
                overflowIds.chunked(400).forEach { batch ->
                    overflowDeleted += postDao.deleteByPostIds(batch)
                }
            }
        } else {
            // Safe fallback when user has many feed groups and >900 protected post IDs
            val candidates = postDao.getUnprotectedRealPostsMeta()
                .filter { it.id !in protectedIds }
            val expiredIds = candidates
                .filter { it.insertedAtMillis < cutoffMillis }
                .map { it.id }
                .distinct()
            expiredIds.chunked(400).forEach { batch ->
                expiredDeleted += postDao.deleteByPostIds(batch)
            }
            val expiredSet = expiredIds.toHashSet()
            val remainingCandidates = candidates.filter { it.id !in expiredSet }
            if (remainingCandidates.size > config.timelineMaxCount.count) {
                val overflowIds = remainingCandidates
                    .drop(config.timelineMaxCount.count)
                    .map { it.id }
                    .distinct()
                overflowIds.chunked(400).forEach { batch ->
                    overflowDeleted += postDao.deleteByPostIds(batch)
                }
            }
        }

        val remaining = postDao.countAllRealPosts()
        if (expiredDeleted > 0 || overflowDeleted > 0) {
            OjoAppLogger.i(
                "Cache",
                "Room 自动淘汰完成: 过期清理=$expiredDeleted, 超额清理=$overflowDeleted, 保护锚点白名单=${protectedIds.size}, 剩余=$remaining",
            )
        }
        DatabasePruneStats(
            expiredDeleted = expiredDeleted,
            overflowDeleted = overflowDeleted,
            remainingPosts = remaining,
            protectedCount = protectedIds.size,
        )
    }

    private suspend fun collectProtectedPostIds(): Set<String> {
        val protected = HashSet<String>()
        val anchors = anchorDao.getAllAnchors()
        anchors.forEach { anchor ->
            protected += anchor.anchorPostId
            val posts = postDao.getGroupPosts(anchor.groupId)
            val idx = posts.indexOfFirst { it.id == anchor.anchorPostId }
            if (idx >= 0) {
                val from = (idx - ANCHOR_PROTECT_BUFFER).coerceAtLeast(0)
                val to = (idx + ANCHOR_PROTECT_BUFFER).coerceAtMost(posts.lastIndex)
                for (i in from..to) {
                    protected += posts[i].id
                }
            }
        }
        return protected
    }

    private suspend fun fetchFeedPageFromNetwork(
        groupId: String,
        cursor: String?,
    ): ParsedFeedPage = withContext(Dispatchers.IO) {
        if (groupId == PostEntity.GROUP_ALL_FOLLOWING) {
            val builder = "https://m.weibo.cn/feed/friends".toHttpUrl().newBuilder()
            if (!cursor.isNullOrBlank()) {
                builder.addQueryParameter("max_id", cursor)
            }
            val root = httpClient.getMobileJson(builder.build().toString())
            val page = withContext(Dispatchers.Default) {
                WeiboFeedParser.parseFeedPage(root, groupId)
            }
            if (page.posts.isNotEmpty() || !cursor.isNullOrBlank()) {
                return@withContext page
            }
            // Fallback for first page when `/feed/friends` returns empty cards
            val legacyRoot = httpClient.getMobileJson("https://m.weibo.cn/index/friends?format=cards")
            return@withContext withContext(Dispatchers.Default) {
                WeiboFeedParser.parseFeedPage(legacyRoot, groupId)
            }
        }

        val group = groupDao.getById(groupId)
        val groupUrl = "https://m.weibo.cn/feed/group".toHttpUrl().newBuilder()
            .addQueryParameter("gid", groupId)
            .apply {
                if (!cursor.isNullOrBlank()) {
                    addQueryParameter("max_id", cursor)
                }
            }
            .build()
            .toString()

        val primaryResult = runCatching {
            val root = httpClient.getMobileJson(groupUrl)
            withContext(Dispatchers.Default) {
                WeiboFeedParser.parseFeedPage(root, groupId)
            }
        }
        if (primaryResult.isSuccess && primaryResult.getOrThrow().posts.isNotEmpty()) {
            return@withContext primaryResult.getOrThrow()
        }

        val containerId = group?.containerId?.takeIf { it.isNotBlank() }
        if (containerId != null) {
            val containerUrl = "https://m.weibo.cn/api/container/getIndex".toHttpUrl().newBuilder()
                .addQueryParameter("containerid", containerId)
                .apply {
                    if (!cursor.isNullOrBlank()) {
                        addQueryParameter("since_id", cursor)
                    }
                }
                .build()
                .toString()
            val containerRoot = httpClient.getMobileJson(containerUrl)
            return@withContext withContext(Dispatchers.Default) {
                WeiboFeedParser.parseFeedPage(containerRoot, groupId)
            }
        }

        primaryResult.getOrThrow()
    }

    /**
     * Preserves cached `longText`, `longTextHtml`, `liked`, and `favorited` flags when refreshing existing posts.
     */
    private suspend fun preserveLocalStates(
        groupId: String,
        incoming: List<PostEntity>,
    ): List<PostEntity> {
        return incoming.map { post ->
            val existing = postDao.getPostById(groupId, post.id) ?: postDao.getAnyPostById(post.id)
            if (existing == null) {
                post
            } else {
                post.copy(
                    regionName = post.regionName.ifBlank { existing.regionName },
                    longText = existing.longText ?: post.longText,
                    longTextHtml = existing.longTextHtml ?: post.longTextHtml,
                    liked = existing.liked || post.liked,
                    favorited = existing.favorited || post.favorited,
                )
            }
        }
    }

    private fun buildGapMarker(
        groupId: String,
        gapMaxId: String,
        boundaryPostId: String?,
        timestampMillis: Long,
    ): PostEntity = PostEntity(
        id = "${PostEntity.GAP_ID_PREFIX}${gapMaxId}",
        mid = gapMaxId,
        groupId = groupId,
        authorId = "",
        authorName = "",
        authorAvatarUrl = "",
        createdAtMillis = timestampMillis,
        textPlain = "还有更多未读微博，点击向下加载",
        isGapMarker = true,
        gapMaxId = gapMaxId,
        gapBoundaryPostId = boundaryPostId,
        insertedAtMillis = System.currentTimeMillis(),
    )

    private fun observeGlobalPostChanges() {
        repoScope.launch {
            httpClient.postChangeBus.postChanges.collect { event ->
                runCatching {
                    when (event) {
                        is PostChangeEvent.LikeChanged -> {
                            postDao.updateLikeState(event.postId, event.liked, event.likesCount)
                        }

                        is PostChangeEvent.FavoriteChanged -> {
                            postDao.updateFavoriteState(event.postId, event.favorited)
                        }

                        is PostChangeEvent.CommentCountChanged -> {
                            val target = event.latestCount
                                ?: postDao.getAnyPostById(event.postId)?.commentsCount?.plus(event.delta)?.coerceAtLeast(0)
                            if (target != null) {
                                postDao.updateCommentsCount(event.postId, target)
                            }
                        }

                        is PostChangeEvent.RepostCountChanged -> {
                            val target = event.latestCount
                                ?: postDao.getAnyPostById(event.postId)?.repostsCount?.plus(event.delta)?.coerceAtLeast(0)
                            if (target != null) {
                                postDao.updateRepostsCount(event.postId, target)
                            }
                        }

                        is PostChangeEvent.PostDeleted -> {
                            postDao.deleteByPostId(event.postId)
                        }

                        is PostChangeEvent.PostCreated -> Unit
                    }
                }
            }
        }
    }

    fun getCachedGroupMemberCount(groupId: String): Int =
        groupMemberCountCache[groupId] ?: 0

    fun setCachedGroupMemberCount(groupId: String, count: Int) {
        if (groupId.isNotBlank() && count >= 0) {
            groupMemberCountCache[groupId] = count
        }
    }

    suspend fun getSpecialGroupId(): String? = withContext(Dispatchers.IO) {
        groupDao.getGroups()
            .firstOrNull { WeiboFeedParser.isSpecialFollowingGroup(it.title, it.gid) }
            ?.gid
    }

    /**
     * Instantly migrates already-cached posts of [authorUid] in a single Room transaction:
     * - For each [addedGroupIds]: clones distinct cached posts (`INSERT OR IGNORE`, preserving text/media/like/favorite)
     * - For each [removedGroupIds]: removes records ONLY from those specific groups (NEVER touches "all")
     */
    suspend fun migrateAuthorPostsAcrossGroups(
        authorUid: String,
        addedGroupIds: Set<String>,
        removedGroupIds: Set<String>,
    ) = withContext(Dispatchers.IO) {
        val safeUid = authorUid.trim()
        val addClean = addedGroupIds.map { it.trim() }
            .filter { it.isNotBlank() && it != "0" && it != PostEntity.GROUP_ALL_FOLLOWING }
            .distinct()
        val removeClean = removedGroupIds.map { it.trim() }
            .filter { it.isNotBlank() && it != "0" && it != PostEntity.GROUP_ALL_FOLLOWING }
            .distinct()
        if (safeUid.isBlank() || (addClean.isEmpty() && removeClean.isEmpty())) return@withContext

        var clonedCount = 0
        var removedCount = 0
        database.withTransaction {
            val cachedDistinct = postDao.getDistinctPostsByAuthor(safeUid)
            if (addClean.isNotEmpty() && cachedDistinct.isNotEmpty()) {
                val clones = addClean.flatMap { targetGid ->
                    cachedDistinct.map { post -> post.copy(groupId = targetGid) }
                }
                postDao.insertAllIgnore(clones)
                clonedCount = cachedDistinct.size
            }
            removeClean.forEach { oldGid ->
                removedCount += postDao.deleteAuthorPostsInGroup(oldGid, safeUid)
            }
        }
        OjoAppLogger.i(
            "FeedSync",
            "已迁移 authorUid=$safeUid 历史微博 $clonedCount 条：新增分组 $addClean，移出分组 $removeClean (清理=$removedCount 条)",
        )
    }

    /**
     * Removes unprotected cached timeline posts of [authorUid] across all following groups after unfollowing.
     * Liked / favorited posts are preserved since there is no separate archive table.
     */
    suspend fun removeAuthorFromFollowingGroups(authorUid: String) = withContext(Dispatchers.IO) {
        val safeUid = authorUid.trim()
        if (safeUid.isBlank()) return@withContext
        val deleted = postDao.deleteUnprotectedAuthorPostsEverywhere(safeUid)
        OjoAppLogger.i(
            "FeedSync",
            "已取关清理 authorUid=$safeUid 未收藏/未点赞缓存 $deleted 条",
        )
    }

    /**
     * Lightweight member-set reconciliation triggered ONLY on manual pull-to-refresh for a custom
     * or special-follow group, protected by a 5-minute per-group cooldown.
     * Hard safety rule: NEVER deletes cached posts unless all pages finished cleanly with zero errors.
     */
    suspend fun reconcileGroupMembersAsync(groupId: String) = withContext(Dispatchers.IO) {
        val safeGroupId = groupId.trim()
        if (safeGroupId.isBlank() || safeGroupId == PostEntity.GROUP_ALL_FOLLOWING) return@withContext

        val nowMs = SystemClock.elapsedRealtime()
        val lastAt = lastMemberSyncAtMs[safeGroupId] ?: 0L
        if (lastAt > 0L && nowMs - lastAt < MEMBER_SYNC_COOLDOWN_MS) {
            return@withContext
        }
        lastMemberSyncAtMs[safeGroupId] = nowMs

        val selfUid = runCatching { httpClient.resolveCurrentUid() }.getOrDefault(httpClient.getCachedUid())
        val fetchedMembers = linkedSetOf<String>()
        var reportedTotal: Int? = null
        var reachedEnd = false
        var failedReason: String? = null

        val useFollowContentFirst = true
        for (page in 1..MAX_MEMBER_SYNC_PAGES) {
            var pageResult: MemberPageResult? = null
            if (useFollowContentFirst) {
                pageResult = runCatching {
                    val url = "https://weibo.com/ajax/profile/followContent".toHttpUrl().newBuilder()
                        .addQueryParameter("page", page.toString())
                        .addQueryParameter("list_id", safeGroupId)
                        .build()
                        .toString()
                    val root = httpClient.getDesktopJson(url, referer = "https://weibo.com/")
                    parseMemberPage(root)
                }.getOrNull()
            }
            if (pageResult == null && selfUid.isNotBlank()) {
                val fallbackAttempt = runCatching {
                    val url = "https://weibo.com/ajax/friendships/friends".toHttpUrl().newBuilder()
                        .addQueryParameter("uid", selfUid)
                        .addQueryParameter("list_id", safeGroupId)
                        .addQueryParameter("page", page.toString())
                        .addQueryParameter("count", "20")
                        .build()
                        .toString()
                    val root = httpClient.getDesktopJson(url, referer = "https://weibo.com/")
                    parseMemberPage(root)
                }
                pageResult = fallbackAttempt.getOrNull()
                if (pageResult == null) {
                    failedReason = fallbackAttempt.exceptionOrNull()?.message ?: "接口受限"
                    break
                }
            }
            if (pageResult == null) {
                failedReason = "无法读取分组成员列表"
                break
            }

            if (pageResult.totalNumber != null && pageResult.totalNumber >= 0) {
                reportedTotal = pageResult.totalNumber
                setCachedGroupMemberCount(safeGroupId, pageResult.totalNumber)
            }

            val prevSize = fetchedMembers.size
            fetchedMembers += pageResult.memberUids
            val addedCount = fetchedMembers.size - prevSize

            val reachedByTotal = reportedTotal != null && fetchedMembers.size >= reportedTotal
            val reachedByCursor = !pageResult.hasMore
            if (reachedByTotal || reachedByCursor || pageResult.memberUids.isEmpty() || addedCount == 0) {
                reachedEnd = true
                break
            }
        }

        if (failedReason != null || !reachedEnd) {
            OjoAppLogger.d(
                "FeedSync",
                "跳过分组成员清理 groupId=$safeGroupId reachedEnd=$reachedEnd count=${fetchedMembers.size} reason=${failedReason ?: "超过保护页数上限"}",
            )
            return@withContext
        }

        val safeToReconcile = fetchedMembers.isNotEmpty() || reportedTotal == 0
        if (!safeToReconcile) {
            OjoAppLogger.d(
                "FeedSync",
                "跳过分组成员清理 groupId=$safeGroupId 成员为空且未明确 total=0",
            )
            return@withContext
        }

        if (reportedTotal == null && fetchedMembers.isNotEmpty()) {
            setCachedGroupMemberCount(safeGroupId, fetchedMembers.size)
        }

        val removed = if (fetchedMembers.isEmpty() && reportedTotal == 0) {
            postDao.deleteAllUnprotectedPostsInGroup(safeGroupId)
        } else {
            postDao.deleteGroupPostsNotInMembers(safeGroupId, fetchedMembers.toList())
        }
        OjoAppLogger.i(
            "FeedSync",
            "分组成员校对完成 groupId=$safeGroupId 成员=${fetchedMembers.size} total=${reportedTotal ?: -1} 清理残留微博=$removed 条",
        )
    }

    private data class MemberPageResult(
        val memberUids: List<String>,
        val totalNumber: Int?,
        val hasMore: Boolean,
    )

    private fun parseMemberPage(root: JsonElement): MemberPageResult? {
        val obj = root as? JsonObject ?: return null
        val ok = (obj["ok"] as? JsonPrimitive)?.intOrNull
        if (ok != null && ok != 1) return null

        val dataObj = obj["data"] as? JsonObject
        val followsObj = dataObj?.get("follows") as? JsonObject
        val usersArray = (followsObj?.get("users") as? JsonArray)
            ?: (dataObj?.get("users") as? JsonArray)
            ?: (obj["users"] as? JsonArray)
            ?: (dataObj?.get("list") as? JsonArray)
            ?: return null

        val uids = usersArray.mapNotNull { el ->
            val u = el as? JsonObject ?: return@mapNotNull null
            val idstr = (u["idstr"] as? JsonPrimitive)?.content?.trim()
                ?.takeIf { it.isNotBlank() && it != "null" }
            idstr ?: (u["id"] as? JsonPrimitive)?.content?.trim()
                ?.takeIf { it.isNotBlank() && it != "null" }
        }
        val total = listOf(followsObj, dataObj, obj).firstNotNullOfOrNull { container ->
            (container?.get("total_number") as? JsonPrimitive)?.intOrNull
                ?: (container?.get("total") as? JsonPrimitive)?.intOrNull
        }
        val nextCursor = listOf(followsObj, dataObj, obj).firstNotNullOfOrNull { container ->
            (container?.get("next_cursor") as? JsonPrimitive)?.content?.trim()
                ?.takeIf { it.isNotBlank() && it != "null" }
        }
        val hasMore = when {
            nextCursor != null -> nextCursor != "0" && nextCursor != "-1"
            else -> usersArray.size >= 15
        }
        return MemberPageResult(
            memberUids = uids,
            totalNumber = total,
            hasMore = hasMore,
        )
    }

    companion object {
        private const val ANCHOR_PROTECT_BUFFER = 30
        private const val SQLITE_SAFE_BIND_LIMIT = 900
        private const val MAX_MEMBER_SYNC_PAGES = 10
        private const val MEMBER_SYNC_COOLDOWN_MS = 5 * 60 * 1_000L
    }
}
