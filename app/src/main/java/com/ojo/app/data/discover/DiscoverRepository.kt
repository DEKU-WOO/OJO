package com.ojo.app.data.discover

import android.os.SystemClock
import com.ojo.app.data.db.BlockFilter
import com.ojo.app.data.db.dao.BlockRuleDao
import com.ojo.app.data.db.entity.FeedGroupEntity
import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.feed.FeedRepository
import com.ojo.app.data.network.WeiboHttpClient
import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.net.URLEncoder

/**
 * Unified repository for Phase 3A:
 * - Multi-channel hot search rankings (total + 6 vertical boards, ad-stripped)
 * - Native multi-dimension search (ALL / REALTIME / USERS / user's own posts)
 * - Forced local BlockRuleEntity pre-filtering on all search post results
 * - Following / follower relationship lists & group membership updates
 */
class DiscoverRepository(
    private val httpClient: WeiboHttpClient,
    private val feedRepository: FeedRepository,
    private val blockRuleDao: BlockRuleDao,
) {
    private val json = Json {
        ignoreUnknownKeys = true
    }

    fun getCachedUid(): String = httpClient.getCachedUid()

    suspend fun resolveCurrentUid(): String = runCatching {
        httpClient.resolveCurrentUid()
    }.getOrDefault(httpClient.getCachedUid())

    fun observeAssignableGroups(): Flow<List<FeedGroupEntity>> =
        feedRepository.observeAllFeedGroups()

    suspend fun fetchHotSearch(category: HotSearchCategory): Result<List<HotSearchItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val startMs = SystemClock.elapsedRealtime()
                val mobileUrl = "https://m.weibo.cn/api/container/getIndex".toHttpUrl().newBuilder()
                    .addQueryParameter(
                        "containerid",
                        "106003type=25&t=3&disable_hot=1&filter_type=${category.filterType}",
                    )
                    .addQueryParameter("luicode", "10000011")
                    .addQueryParameter("lfid", "231583")
                    .build()
                    .toString()

                if (category == HotSearchCategory.REALTIME) {
                    val desktopAttempt = runCatching {
                        val root = httpClient.getDesktopJson(
                            pathOrUrl = "https://weibo.com/ajax/side/hotSearch",
                            referer = "https://weibo.com/",
                        )
                        WeiboDiscoverParser.parseHotSearchDesktop(root, category)
                    }
                    val desktopItems = desktopAttempt.getOrNull().orEmpty()
                    if (desktopItems.isNotEmpty()) {
                        val costMs = SystemClock.elapsedRealtime() - startMs
                        OjoAppLogger.i(
                            "Discover",
                            "热搜总榜命中桌面通道 ${desktopItems.size} 条 (${costMs}ms)",
                        )
                        return@runCatching desktopItems
                    }

                    desktopAttempt.exceptionOrNull()?.let { err ->
                        OjoAppLogger.w("Discover", "热搜总榜桌面通道失败，回退移动端: ${err.message}")
                    }
                    val mobileRoot = httpClient.getMobileJson(
                        pathOrUrl = mobileUrl,
                        referer = "https://s.weibo.com/top/summary?cate=realtimehot",
                    )
                    val mobileItems = WeiboDiscoverParser.parseHotSearchMobile(mobileRoot)
                    val costMs = SystemClock.elapsedRealtime() - startMs
                    if (mobileItems.isEmpty()) {
                        OjoAppLogger.w("Discover", "热搜总榜双通道返回空结果 (${costMs}ms)")
                    } else {
                        OjoAppLogger.i(
                            "Discover",
                            "热搜总榜命中移动兜底通道 ${mobileItems.size} 条 (${costMs}ms)",
                        )
                    }
                    return@runCatching mobileItems
                }

                // Vertical boards: try desktop hot_band first, fallback to mobile filter_type container
                val desktopBandUrl = if (category == HotSearchCategory.ENTERTAINMENT) {
                    "https://weibo.com/ajax/statuses/entertainment"
                } else {
                    "https://weibo.com/ajax/statuses/hot_band".toHttpUrl().newBuilder()
                        .addQueryParameter("category", category.desktopBandKey)
                        .build()
                        .toString()
                }
                val desktopAttempt = runCatching {
                    val root = httpClient.getDesktopJson(
                        pathOrUrl = desktopBandUrl,
                        referer = "https://weibo.com/hot/search",
                    )
                    WeiboDiscoverParser.parseHotSearchDesktop(root, category)
                }
                val desktopItems = desktopAttempt.getOrNull().orEmpty()
                if (desktopItems.isNotEmpty()) {
                    val costMs = SystemClock.elapsedRealtime() - startMs
                    OjoAppLogger.i(
                        "Discover",
                        "分榜[${category.label}]命中桌面通道 ${desktopItems.size} 条 (${costMs}ms)",
                    )
                    return@runCatching desktopItems
                }

                desktopAttempt.exceptionOrNull()?.let { err ->
                    OjoAppLogger.w(
                        "Discover",
                        "分榜[${category.label}]桌面通道不可用，回退移动端: ${err.message}",
                    )
                }
                val mobileAttempt = runCatching {
                    val mobileRoot = httpClient.getMobileJson(
                        pathOrUrl = mobileUrl,
                        referer = "https://s.weibo.com/top/summary?cate=${category.filterType}",
                    )
                    WeiboDiscoverParser.parseHotSearchMobile(mobileRoot)
                }
                val mobileItems = mobileAttempt.getOrNull().orEmpty()
                val costMs = SystemClock.elapsedRealtime() - startMs
                if (mobileItems.isNotEmpty()) {
                    OjoAppLogger.i(
                        "Discover",
                        "分榜[${category.label}]命中移动通道 ${mobileItems.size} 条 (${costMs}ms)",
                    )
                    return@runCatching mobileItems
                }

                OjoAppLogger.w(
                    "Discover",
                    "分榜[${category.label}]双通道返回空或受限 (${costMs}ms): ${mobileAttempt.exceptionOrNull()?.message ?: "empty"}",
                )
                emptyList()
            }
        }

    suspend fun searchPosts(
        query: String,
        tab: SearchTab,
        filter: SearchPostFilter,
        page: Int,
    ): Result<SearchPostsPage> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanQuery = query.trim()
            require(cleanQuery.isNotBlank()) { "请输入搜索关键词" }
            val safePage = page.coerceAtLeast(1)
            val startMs = SystemClock.elapsedRealtime()

            val containerBuilder = StringBuilder("100103type=${tab.containerType}&q=$cleanQuery")
            if (tab == SearchTab.REALTIME) {
                containerBuilder.append("&t=0")
            }
            when (filter) {
                SearchPostFilter.FOLLOWING -> containerBuilder.append("&scope=follow&atten=1")
                SearchPostFilter.IMAGES -> containerBuilder.append("&haspic=1")
                SearchPostFilter.VIDEOS -> containerBuilder.append("&hasvideo=1")
                SearchPostFilter.ALL -> Unit
            }

            val encodedContainer = URLEncoder.encode(containerBuilder.toString(), "UTF-8")
            val urlBuilder = "https://m.weibo.cn/api/container/getIndex".toHttpUrl().newBuilder()
                .addEncodedQueryParameter("containerid", encodedContainer)
                .addQueryParameter("page_type", "searchall")
                .addQueryParameter("page", safePage.toString())
            if (filter == SearchPostFilter.FOLLOWING) {
                urlBuilder.addQueryParameter("scope", "follow")
            } else if (filter == SearchPostFilter.IMAGES) {
                urlBuilder.addQueryParameter("haspic", "1")
            } else if (filter == SearchPostFilter.VIDEOS) {
                urlBuilder.addQueryParameter("hasvideo", "1")
            }

            val refererQuery = URLEncoder.encode(cleanQuery, "UTF-8")
            val root = httpClient.getMobileJson(
                pathOrUrl = urlBuilder.build().toString(),
                referer = "https://m.weibo.cn/p/searchall?containerid=100103type%3D1%26q%3D$refererQuery",
            )
            val groupId = "search_${tab.containerType}"
            val parsedPage = WeiboDiscoverParser.parseSearchPosts(root, groupId, filter, safePage)

            val blockRules = blockRuleDao.getAllRules()
            val afterBlock = BlockFilter.filterPosts(parsedPage.posts, blockRules)
            val blockedCount = (parsedPage.posts.size - afterBlock.size).coerceAtLeast(0)
            val costMs = SystemClock.elapsedRealtime() - startMs

            OjoAppLogger.i(
                "Search",
                "搜微博[${tab.label}/${filter.label}] q=$cleanQuery p=$safePage -> ${afterBlock.size} 条 (屏蔽 $blockedCount, ${costMs}ms)",
            )
            parsedPage.copy(posts = afterBlock)
        }
    }

    suspend fun searchUsers(
        query: String,
        page: Int,
    ): Result<UserListPage> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanQuery = query.trim()
            require(cleanQuery.isNotBlank()) { "请输入要搜索的用户昵称" }
            val safePage = page.coerceAtLeast(1)
            val startMs = SystemClock.elapsedRealtime()

            val url = "https://m.weibo.cn/api/container/getIndex".toHttpUrl().newBuilder()
                .addQueryParameter("containerid", "100103type=3&q=$cleanQuery")
                .addQueryParameter("page_type", "searchall")
                .addQueryParameter("page", safePage.toString())
                .build()
                .toString()

            val refererQuery = URLEncoder.encode(cleanQuery, "UTF-8")
            val root = httpClient.getMobileJson(
                pathOrUrl = url,
                referer = "https://m.weibo.cn/p/searchall?containerid=100103type%3D3%26q%3D$refererQuery",
            )
            val result = WeiboDiscoverParser.parseSearchUsers(root, safePage)
            val costMs = SystemClock.elapsedRealtime() - startMs
            OjoAppLogger.i(
                "Search",
                "找人 q=$cleanQuery p=$safePage -> ${result.users.size} 位用户 (${costMs}ms)",
            )
            result
        }
    }

    suspend fun searchUserPosts(
        uid: String,
        query: String,
        page: Int,
    ): Result<SearchPostsPage> = withContext(Dispatchers.IO) {
        runCatching {
            val safeUid = uid.trim()
            val cleanQuery = query.trim()
            require(safeUid.isNotBlank()) { "用户 UID 不能为空" }
            require(cleanQuery.isNotBlank()) { "请输入搜索关键词" }
            val safePage = page.coerceAtLeast(1)
            val startMs = SystemClock.elapsedRealtime()
            val groupId = "search_user_$safeUid"

            val desktopAttempt = runCatching {
                val url = "https://weibo.com/ajax/statuses/searchProfile".toHttpUrl().newBuilder()
                    .addQueryParameter("uid", safeUid)
                    .addQueryParameter("q", cleanQuery)
                    .addQueryParameter("page", safePage.toString())
                    .build()
                    .toString()
                val root = httpClient.getDesktopJson(
                    pathOrUrl = url,
                    referer = "https://weibo.com/u/$safeUid",
                )
                WeiboDiscoverParser.parseSearchPosts(root, groupId, SearchPostFilter.ALL, safePage)
            }

            val parsedPage = if (desktopAttempt.isSuccess) {
                val pageData = desktopAttempt.getOrThrow()
                if (pageData.posts.isNotEmpty() || safePage > 1) {
                    pageData
                } else {
                    // Fallback to mobile container when desktop returns empty on page 1
                    fetchUserPostsMobileFallback(safeUid, cleanQuery, safePage, groupId) ?: pageData
                }
            } else {
                OjoAppLogger.w(
                    "Search",
                    "搜 TA 的微博桌面通道失败，回退移动端 uid=$safeUid: ${desktopAttempt.exceptionOrNull()?.message}",
                )
                fetchUserPostsMobileFallback(safeUid, cleanQuery, safePage, groupId)
                    ?: throw (desktopAttempt.exceptionOrNull() ?: IllegalStateException("搜索失败，请重试"))
            }

            val blockRules = blockRuleDao.getAllRules()
            val afterBlock = BlockFilter.filterPosts(parsedPage.posts, blockRules)
            val costMs = SystemClock.elapsedRealtime() - startMs
            OjoAppLogger.i(
                "Search",
                "搜 TA 的微博 uid=$safeUid q=$cleanQuery p=$safePage -> ${afterBlock.size} 条 (${costMs}ms)",
            )
            parsedPage.copy(posts = afterBlock)
        }
    }

    private suspend fun fetchUserPostsMobileFallback(
        uid: String,
        query: String,
        page: Int,
        groupId: String,
    ): SearchPostsPage? = runCatching {
        val url = "https://m.weibo.cn/api/container/getIndex".toHttpUrl().newBuilder()
            .addQueryParameter("containerid", "231051_-_search_-_$uid")
            .addQueryParameter("q", query)
            .addQueryParameter("page", page.toString())
            .build()
            .toString()
        val root = httpClient.getMobileJson(
            pathOrUrl = url,
            referer = "https://m.weibo.cn/u/$uid",
        )
        WeiboDiscoverParser.parseSearchPosts(root, groupId, SearchPostFilter.ALL, page)
    }.getOrNull()

    suspend fun fetchRelations(
        uid: String,
        type: RelationType,
        page: Int,
        cursor: String? = null,
    ): Result<UserListPage> = withContext(Dispatchers.IO) {
        runCatching {
            val safeUid = uid.trim()
            require(safeUid.isNotBlank()) { "用户 UID 不能为空" }
            val safePage = page.coerceAtLeast(1)
            val startMs = SystemClock.elapsedRealtime()

            val desktopAttempt = runCatching {
                val urlBuilder = "https://weibo.com/ajax/friendships/friends".toHttpUrl().newBuilder()
                    .addQueryParameter("uid", safeUid)
                    .addQueryParameter("page", safePage.toString())
                    .addQueryParameter("count", "20")
                if (type == RelationType.FOLLOWERS) {
                    urlBuilder.addQueryParameter("relate", "fans")
                }
                if (!cursor.isNullOrBlank()) {
                    urlBuilder.addQueryParameter("cursor", cursor)
                }
                val root = httpClient.getDesktopJson(
                    pathOrUrl = urlBuilder.build().toString(),
                    referer = "https://weibo.com/u/$safeUid",
                )
                WeiboDiscoverParser.parseRelationUsers(root, safePage)
            }
            if (desktopAttempt.isSuccess) {
                val data = desktopAttempt.getOrThrow()
                if (data.users.isNotEmpty() || safePage > 1) {
                    val costMs = SystemClock.elapsedRealtime() - startMs
                    OjoAppLogger.i(
                        "Relation",
                        "${type.label}列表命中桌面通道 uid=$safeUid p=$safePage -> ${data.users.size} 人 (${costMs}ms)",
                    )
                    return@runCatching data
                }
            } else {
                OjoAppLogger.w(
                    "Relation",
                    "${type.label}列表桌面通道失败，回退移动端 uid=$safeUid: ${desktopAttempt.exceptionOrNull()?.message}",
                )
            }

            val container = if (type == RelationType.FOLLOWING) {
                "231051_-_followers_-_$safeUid"
            } else {
                "231051_-_fans_-_$safeUid"
            }
            val mobileUrl = "https://m.weibo.cn/api/container/getIndex".toHttpUrl().newBuilder()
                .addQueryParameter("containerid", container)
                .apply {
                    if (type == RelationType.FOLLOWERS) {
                        addQueryParameter("since_id", cursor?.takeIf { it.isNotBlank() } ?: safePage.toString())
                    } else {
                        addQueryParameter("page", safePage.toString())
                    }
                }
                .addQueryParameter("luicode", "10000011")
                .build()
                .toString()

            val mobileRoot = httpClient.getMobileJson(
                pathOrUrl = mobileUrl,
                referer = "https://m.weibo.cn/u/$safeUid",
            )
            val result = WeiboDiscoverParser.parseRelationUsers(mobileRoot, safePage)
            val costMs = SystemClock.elapsedRealtime() - startMs
            OjoAppLogger.i(
                "Relation",
                "${type.label}列表命中移动通道 uid=$safeUid p=$safePage -> ${result.users.size} 人 (${costMs}ms)",
            )
            result
        }
    }

    suspend fun followUser(uid: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            httpClient.followUser(uid)
            OjoAppLogger.i("Relation", "关注用户成功 uid=$uid")
            Unit
        }.onFailure { t ->
            OjoAppLogger.w("Relation", "关注用户失败 uid=$uid: ${t.message}")
        }
    }

    suspend fun unfollowUser(uid: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            httpClient.unfollowUser(uid)
            OjoAppLogger.i("Relation", "取消关注成功 uid=$uid")
            Unit
        }.onFailure { t ->
            OjoAppLogger.w("Relation", "取消关注失败 uid=$uid: ${t.message}")
        }
    }

    suspend fun fetchUserBelongGroupIds(uid: String): Result<Set<String>> = withContext(Dispatchers.IO) {
        runCatching {
            val safeUid = uid.trim()
            val url = "https://weibo.com/ajax/friendships/groups".toHttpUrl().newBuilder()
                .addQueryParameter("uid", safeUid)
                .build()
                .toString()
            val root = httpClient.getDesktopJson(url, referer = "https://weibo.com/u/$safeUid")
            val out = linkedSetOf<String>()
            val obj = root as? JsonObject
            val data = obj?.get("data")
            when (data) {
                is JsonArray -> data.forEach { el ->
                    val g = el as? JsonObject ?: return@forEach
                    val isMember = (g["is_member"] as? JsonPrimitive)?.content?.trim()
                    if (isMember == "1" || isMember.equals("true", ignoreCase = true)) {
                        (g["gid"] ?: g["id"] ?: g["list_id"])?.let { p ->
                            (p as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotBlank() }?.let(out::add)
                        }
                    }
                }

                is JsonObject -> {
                    val list = (data["groups"] as? JsonArray) ?: (data["list"] as? JsonArray)
                    list?.forEach { el ->
                        val g = el as? JsonObject ?: return@forEach
                        val isMember = (g["is_member"] as? JsonPrimitive)?.content?.trim()
                        if (isMember == null || isMember == "1" || isMember.equals("true", ignoreCase = true)) {
                            (g["gid"] ?: g["id"] ?: g["list_id"])?.let { p ->
                                (p as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotBlank() }?.let(out::add)
                            }
                        }
                    }
                }

                else -> Unit
            }
            out
        }
    }

    suspend fun updateUserGroups(
        uid: String,
        selectedGroupIds: Set<String>,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val safeUid = uid.trim()
            require(safeUid.isNotBlank()) { "目标用户 UID 不能为空" }
            val joined = selectedGroupIds.filter { it.isNotBlank() }.joinToString(",")
            val payload = json.encodeToString(
                mapOf(
                    "friend_uid" to safeUid,
                    "uid" to safeUid,
                    "list_ids" to joined,
                ),
            )

            val desktopAttempt = runCatching {
                val root = httpClient.postDesktopJson(
                    pathOrUrl = "https://weibo.com/ajax/friendships/groups/update",
                    jsonBody = payload,
                    referer = "https://weibo.com/u/$safeUid",
                    requireXsrf = true,
                    allowCaptchaRetry = true,
                )
                val obj = root as? JsonObject ?: error("分组更新未返回结果")
                val ok = (obj["ok"] as? JsonPrimitive)?.intOrNull
                val msg = (obj["msg"] as? JsonPrimitive)?.content?.trim().orEmpty()
                if (ok != null && ok != 1) {
                    error(msg.ifBlank { "分组更新失败" })
                }
            }
            if (desktopAttempt.isSuccess) {
                OjoAppLogger.i("Relation", "更新关注分组成功(桌面) uid=$safeUid gids=$joined")
                return@runCatching Unit
            }

            OjoAppLogger.w(
                "Relation",
                "桌面端更新关注分组失败，回退移动端 uid=$safeUid: ${desktopAttempt.exceptionOrNull()?.message}",
            )
            val mobileRoot = httpClient.postMobileForm(
                pathOrUrl = "https://m.weibo.cn/api/friendships/groups/update",
                params = mapOf(
                    "uid" to safeUid,
                    "list_ids" to joined,
                ),
                referer = "https://m.weibo.cn/u/$safeUid",
                requireWriteToken = true,
                allowCaptchaRetry = true,
            )
            val obj = mobileRoot as? JsonObject
                ?: throw (desktopAttempt.exceptionOrNull() ?: IllegalStateException("分组更新失败"))
            val ok = (obj["ok"] as? JsonPrimitive)?.intOrNull
            val msg = (obj["msg"] as? JsonPrimitive)?.content?.trim().orEmpty()
            if (ok != 1) {
                error(msg.ifBlank { desktopAttempt.exceptionOrNull()?.message ?: "分组更新失败" })
            }
            OjoAppLogger.i("Relation", "更新关注分组成功(移动) uid=$safeUid gids=$joined")
            Unit
        }
    }

    suspend fun toggleLike(post: PostEntity): Result<Boolean> = feedRepository.toggleLike(post)

    suspend fun toggleFavorite(post: PostEntity): Result<Boolean> = feedRepository.toggleFavorite(post)

    suspend fun fetchLongTextDirect(statusId: String): Result<String> =
        feedRepository.fetchLongTextDirect(statusId)
}
