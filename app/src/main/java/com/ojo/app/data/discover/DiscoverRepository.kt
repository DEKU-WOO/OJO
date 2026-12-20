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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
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

    suspend fun syncFeedGroups(): List<FeedGroupEntity> = feedRepository.syncFeedGroups()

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
            val diagnostics = mutableListOf<String>()

            // 1) Primary desktop channel: searchProfile (returns posts under data.list)
            val desktopUrl = "https://weibo.com/ajax/statuses/searchProfile".toHttpUrl().newBuilder()
                .addQueryParameter("uid", safeUid)
                .addQueryParameter("page", safePage.toString())
                .addQueryParameter("q", cleanQuery)
                .addQueryParameter("feature", "0")
                .addQueryParameter("hasori", "1")
                .addQueryParameter("hasret", "1")
                .addQueryParameter("hastext", "1")
                .addQueryParameter("haspic", "1")
                .addQueryParameter("hasvideo", "1")
                .addQueryParameter("hasmusic", "1")
                .build()
                .toString()

            var resolvedPage: SearchPostsPage? = null
            var hitChannel = ""
            var lastError: Throwable? = null

            val desktopAttempt = runCatching {
                val root = httpClient.getDesktopJson(
                    pathOrUrl = desktopUrl,
                    referer = "https://weibo.com/u/$safeUid",
                )
                val parsed = WeiboDiscoverParser.parseSearchPosts(root, groupId, SearchPostFilter.ALL, safePage)
                diagnostics += "desktop:searchProfile ok=${root.okField()} count=${parsed.posts.size} head=${root.truncatedHead()}"
                parsed
            }.onFailure { err ->
                lastError = err
                diagnostics += "desktop:searchProfile err=${err.message}"
                OjoAppLogger.w("Search", "搜 TA 的微博桌面主通道失败 uid=$safeUid: ${err.message}")
            }

            if (desktopAttempt.isSuccess) {
                val d = desktopAttempt.getOrThrow()
                if (d.posts.isNotEmpty() || safePage > 1) {
                    resolvedPage = d
                    hitChannel = "desktop:searchProfile"
                }
            }

            // 2) Mobile fallback #1: WEIBO_SECOND_PROFILE_WEIBO
            if (resolvedPage == null) {
                val mobileUrl1 = "https://m.weibo.cn/api/container/getIndex".toHttpUrl().newBuilder()
                    .addQueryParameter("containerid", "230413${safeUid}_-_WEIBO_SECOND_PROFILE_WEIBO")
                    .addQueryParameter("page_type", "03")
                    .addQueryParameter("q", cleanQuery)
                    .addQueryParameter("page", safePage.toString())
                    .build()
                    .toString()
                val mobileAttempt1 = runCatching {
                    val root = httpClient.getMobileJson(
                        pathOrUrl = mobileUrl1,
                        referer = "https://m.weibo.cn/u/$safeUid",
                    )
                    val parsed = WeiboDiscoverParser.parseSearchPosts(root, groupId, SearchPostFilter.ALL, safePage)
                    diagnostics += "mobile:230413 ok=${root.okField()} count=${parsed.posts.size} head=${root.truncatedHead()}"
                    parsed
                }.onFailure { err ->
                    lastError = err
                    diagnostics += "mobile:230413 err=${err.message}"
                }
                if (mobileAttempt1.isSuccess && mobileAttempt1.getOrThrow().posts.isNotEmpty()) {
                    resolvedPage = mobileAttempt1.getOrThrow()
                    hitChannel = "mobile:230413"
                }
            }

            // 3) Mobile fallback #2: 107603 profile container
            if (resolvedPage == null) {
                val mobileUrl2 = "https://m.weibo.cn/api/container/getIndex".toHttpUrl().newBuilder()
                    .addQueryParameter("containerid", "107603$safeUid")
                    .addQueryParameter("q", cleanQuery)
                    .addQueryParameter("page", safePage.toString())
                    .build()
                    .toString()
                val mobileAttempt2 = runCatching {
                    val root = httpClient.getMobileJson(
                        pathOrUrl = mobileUrl2,
                        referer = "https://m.weibo.cn/u/$safeUid",
                    )
                    val parsed = WeiboDiscoverParser.parseSearchPosts(root, groupId, SearchPostFilter.ALL, safePage)
                    diagnostics += "mobile:107603 ok=${root.okField()} count=${parsed.posts.size} head=${root.truncatedHead()}"
                    parsed
                }.onFailure { err ->
                    lastError = err
                    diagnostics += "mobile:107603 err=${err.message}"
                }
                if (mobileAttempt2.isSuccess && mobileAttempt2.getOrThrow().posts.isNotEmpty()) {
                    resolvedPage = mobileAttempt2.getOrThrow()
                    hitChannel = "mobile:107603"
                }
            }

            val finalPage = resolvedPage ?: if (desktopAttempt.isSuccess) {
                desktopAttempt.getOrThrow()
            } else {
                throw (lastError ?: IllegalStateException("搜 TA 的微博失败，请重试"))
            }

            val blockRules = blockRuleDao.getAllRules()
            val afterBlock = BlockFilter.filterPosts(finalPage.posts, blockRules)
            val costMs = SystemClock.elapsedRealtime() - startMs

            if (afterBlock.isEmpty() && safePage == 1) {
                OjoAppLogger.w(
                    "Search",
                    "搜 TA 的微博第1页无结果 uid=$safeUid q=$cleanQuery (${costMs}ms) | ${diagnostics.joinToString(" ; ")}",
                )
            } else {
                OjoAppLogger.i(
                    "Search",
                    "搜 TA 的微博命中[$hitChannel] uid=$safeUid q=$cleanQuery p=$safePage -> ${afterBlock.size} 条 (${costMs}ms)",
                )
            }
            finalPage.copy(posts = afterBlock)
        }
    }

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

    suspend fun fetchUserBelongGroupIds(
        uid: String,
        fallbackGroupIds: Set<String> = emptySet(),
        specialGroupGid: String? = null,
    ): Result<Set<String>> = withContext(Dispatchers.IO) {
        runCatching {
            val safeUid = uid.trim()
            val resolved = linkedSetOf<String>()
            val probeEndpoints = listOf(
                "https://weibo.com/ajax/friendships/getBelongGroup",
                "https://weibo.com/ajax/friendships/getUserGroup",
                "https://weibo.com/ajax/friendships/groups",
            )
            var hitAnySuccess = false
            for (endpoint in probeEndpoints) {
                val url = endpoint.toHttpUrl().newBuilder()
                    .addQueryParameter("uid", safeUid)
                    .build()
                    .toString()
                val attempt = runCatching {
                    val root = httpClient.getDesktopJson(url, referer = "https://weibo.com/")
                    val parsedIds = parseBelongGroupIds(root)
                    if (root.okField() == 1 || parsedIds.isNotEmpty()) {
                        hitAnySuccess = true
                    }
                    parsedIds
                }.onFailure { err ->
                    OjoAppLogger.w("Relation", "探测用户所属分组失败 $endpoint uid=$safeUid: ${err.message}")
                }
                val ids = attempt.getOrNull().orEmpty()
                if (ids.isNotEmpty()) {
                    resolved += ids
                    OjoAppLogger.i("Relation", "命中所属分组接口 $endpoint uid=$safeUid -> $ids")
                    break
                }
            }

            // Detect special_follow flag from desktop profile/info
            if (!specialGroupGid.isNullOrBlank()) {
                runCatching {
                    val infoUrl = "https://weibo.com/ajax/profile/info".toHttpUrl().newBuilder()
                        .addQueryParameter("uid", safeUid)
                        .build()
                        .toString()
                    val infoRoot = httpClient.getDesktopJson(infoUrl, referer = "https://weibo.com/u/$safeUid")
                    val userObj = ((infoRoot as? JsonObject)?.get("data") as? JsonObject)?.get("user") as? JsonObject
                    val specialFlag = (userObj?.get("special_follow") as? JsonPrimitive)?.let { p ->
                        p.booleanOrNull == true || p.content.trim() == "1" || p.content.trim().equals("true", ignoreCase = true)
                    } ?: false
                    if (specialFlag) {
                        resolved += specialGroupGid
                        OjoAppLogger.i("Relation", "检测到特别关注状态 uid=$safeUid -> 自动勾选 $specialGroupGid")
                    }
                }.onFailure { err ->
                    OjoAppLogger.w("Relation", "读取 special_follow 状态失败 uid=$safeUid: ${err.message}")
                }
            }

            if (resolved.isEmpty() && !hitAnySuccess && fallbackGroupIds.isNotEmpty()) {
                resolved += fallbackGroupIds
            }
            resolved
        }
    }

    suspend fun updateUserGroups(
        uid: String,
        selectedGroupIds: Set<String>,
        previousGroupIds: Set<String> = emptySet(),
        specialGroupGid: String? = null,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val safeUid = uid.trim()
            require(safeUid.isNotBlank()) { "目标用户 UID 不能为空" }
            val cleanIds = selectedGroupIds.map { it.trim() }.filter { it.isNotBlank() }
            val joinedGids = cleanIds.joinToString(",")
            val errors = mutableListOf<String>()

            data class WriteAttempt(val label: String, val block: suspend () -> JsonElement)
            val attempts = listOf(
                WriteAttempt("POST weibo.com/ajax/friendships/setGroup (form)") {
                    httpClient.postDesktopForm(
                        pathOrUrl = "https://weibo.com/ajax/friendships/setGroup",
                        params = mapOf(
                            "uid" to safeUid,
                            "gids" to joinedGids,
                        ),
                        referer = "https://weibo.com/",
                        requireXsrf = true,
                        allowCaptchaRetry = true,
                    )
                },
                WriteAttempt("POST weibo.com/ajax/friendships/setGroup (json)") {
                    httpClient.postDesktopJson(
                        pathOrUrl = "https://weibo.com/ajax/friendships/setGroup",
                        jsonBody = json.encodeToString(
                            mapOf(
                                "uid" to safeUid,
                                "gids" to joinedGids,
                            ),
                        ),
                        referer = "https://weibo.com/",
                        requireXsrf = true,
                        allowCaptchaRetry = true,
                    )
                },
                WriteAttempt("POST weibo.com/ajax/friendships/updateUserGroup (json)") {
                    httpClient.postDesktopJson(
                        pathOrUrl = "https://weibo.com/ajax/friendships/updateUserGroup",
                        jsonBody = json.encodeToString(
                            mapOf(
                                "friend_uid" to safeUid,
                                "uid" to safeUid,
                                "list_ids" to joinedGids,
                                "gids" to joinedGids,
                            ),
                        ),
                        referer = "https://weibo.com/",
                        requireXsrf = true,
                        allowCaptchaRetry = true,
                    )
                },
                WriteAttempt("POST weibo.com/ajax/friendships/groups/update (json)") {
                    httpClient.postDesktopJson(
                        pathOrUrl = "https://weibo.com/ajax/friendships/groups/update",
                        jsonBody = json.encodeToString(
                            mapOf(
                                "friend_uid" to safeUid,
                                "list_ids" to joinedGids,
                            ),
                        ),
                        referer = "https://weibo.com/",
                        requireXsrf = true,
                        allowCaptchaRetry = true,
                    )
                },
                WriteAttempt("POST m.weibo.cn/api/friendships/setGroup (form)") {
                    httpClient.postMobileForm(
                        pathOrUrl = "https://m.weibo.cn/api/friendships/setGroup",
                        params = mapOf(
                            "uid" to safeUid,
                            "gids" to joinedGids,
                            "list_ids" to joinedGids,
                        ),
                        referer = "https://m.weibo.cn/u/$safeUid",
                        requireWriteToken = true,
                        allowCaptchaRetry = true,
                    )
                },
            )

            var succeededLabel: String? = null
            for (attempt in attempts) {
                val res = runCatching { attempt.block() }
                val root = res.getOrNull()
                if (res.isSuccess && root != null) {
                    val ok = root.okField()
                    val msg = root.msgField()
                    if (ok == 1) {
                        succeededLabel = attempt.label
                        break
                    }
                    val detail = "${attempt.label} -> ok=$ok msg=${msg.ifBlank { root.truncatedHead() }}"
                    errors += detail
                    OjoAppLogger.w("Relation", "分组保存未成功: $detail")
                } else {
                    val detail = "${attempt.label} -> ${res.exceptionOrNull()?.message ?: "unknown"}"
                    errors += detail
                    OjoAppLogger.w("Relation", "分组保存异常: $detail")
                }
            }

            if (succeededLabel == null) {
                val firstReadableError = errors.firstOrNull { it.contains("msg=") && !it.contains("msg={") }
                    ?.substringAfter("msg=")
                    ?.takeIf { it.isNotBlank() && it.length <= 80 }
                error(firstReadableError ?: "保存分组失败，请检查登录状态或稍后重试")
            }

            // Sync special follow state if toggled
            if (!specialGroupGid.isNullOrBlank()) {
                val wantSpecial = specialGroupGid in cleanIds
                val hadSpecial = specialGroupGid in previousGroupIds
                if (wantSpecial != hadSpecial) {
                    syncSpecialFollow(safeUid, wantSpecial)
                }
            }

            OjoAppLogger.i("Relation", "保存关注分组成功[$succeededLabel] uid=$safeUid gids=$joinedGids")
            Unit
        }
    }

    private suspend fun syncSpecialFollow(uid: String, enable: Boolean) {
        val action = if (enable) "1" else "0"
        val attempt = runCatching {
            val root = httpClient.postDesktopJson(
                pathOrUrl = "https://weibo.com/ajax/friendships/specialFollow",
                jsonBody = json.encodeToString(
                    mapOf(
                        "friend_uid" to uid,
                        "uid" to uid,
                        "action" to action,
                    ),
                ),
                referer = "https://weibo.com/u/$uid",
                requireXsrf = true,
                allowCaptchaRetry = true,
            )
            if (root.okField() != 1) {
                val fb = httpClient.postDesktopForm(
                    pathOrUrl = "https://weibo.com/ajax/friendships/specialFollow",
                    params = mapOf("friend_uid" to uid, "uid" to uid, "action" to action),
                    referer = "https://weibo.com/u/$uid",
                    requireXsrf = true,
                    allowCaptchaRetry = true,
                )
                if (fb.okField() != 1) {
                    OjoAppLogger.w(
                        "Relation",
                        "specialFollow 同步返回非 ok=1 uid=$uid enable=$enable msg=${fb.msgField()}",
                    )
                }
            }
        }
        attempt.onFailure { err ->
            OjoAppLogger.w("Relation", "specialFollow 同步异常 uid=$uid enable=$enable: ${err.message}")
        }
    }

    suspend fun createUserGroup(name: String): Result<FeedGroupEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanName = name.trim()
            require(cleanName.isNotBlank()) { "分组名称不能为空" }
            val errors = mutableListOf<String>()

            data class CreateAttempt(val label: String, val block: suspend () -> JsonElement)
            val attempts = listOf(
                CreateAttempt("POST weibo.com/ajax/friendships/createGroup (json)") {
                    httpClient.postDesktopJson(
                        pathOrUrl = "https://weibo.com/ajax/friendships/createGroup",
                        jsonBody = json.encodeToString(mapOf("name" to cleanName)),
                        referer = "https://weibo.com/",
                        requireXsrf = true,
                        allowCaptchaRetry = true,
                    )
                },
                CreateAttempt("POST weibo.com/ajax/friendships/createGroup (form)") {
                    httpClient.postDesktopForm(
                        pathOrUrl = "https://weibo.com/ajax/friendships/createGroup",
                        params = mapOf("name" to cleanName),
                        referer = "https://weibo.com/",
                        requireXsrf = true,
                        allowCaptchaRetry = true,
                    )
                },
                CreateAttempt("POST weibo.com/ajax/friendships/groups/create (json)") {
                    httpClient.postDesktopJson(
                        pathOrUrl = "https://weibo.com/ajax/friendships/groups/create",
                        jsonBody = json.encodeToString(mapOf("name" to cleanName)),
                        referer = "https://weibo.com/",
                        requireXsrf = true,
                        allowCaptchaRetry = true,
                    )
                },
                CreateAttempt("POST m.weibo.cn/api/friendships/createGroup (form)") {
                    httpClient.postMobileForm(
                        pathOrUrl = "https://m.weibo.cn/api/friendships/createGroup",
                        params = mapOf("name" to cleanName),
                        referer = "https://m.weibo.cn/",
                        requireWriteToken = true,
                        allowCaptchaRetry = true,
                    )
                },
            )

            var createdGid = ""
            var succeededLabel: String? = null
            for (attempt in attempts) {
                val res = runCatching { attempt.block() }
                val root = res.getOrNull()
                if (res.isSuccess && root != null) {
                    val ok = root.okField()
                    val msg = root.msgField()
                    if (ok == 1) {
                        succeededLabel = attempt.label
                        createdGid = extractCreatedGroupId(root)
                        break
                    }
                    val detail = "${attempt.label} -> ok=$ok msg=${msg.ifBlank { root.truncatedHead() }}"
                    errors += detail
                    OjoAppLogger.w("Relation", "新建分组未成功: $detail")
                } else {
                    val detail = "${attempt.label} -> ${res.exceptionOrNull()?.message ?: "unknown"}"
                    errors += detail
                    OjoAppLogger.w("Relation", "新建分组异常: $detail")
                }
            }

            if (succeededLabel == null) {
                val readableMsg = errors.firstOrNull { it.contains("msg=") && !it.contains("msg={") }
                    ?.substringAfter("msg=")
                    ?.takeIf { it.isNotBlank() && it.length <= 80 }
                error(readableMsg ?: "创建分组失败，请稍后重试")
            }

            OjoAppLogger.i("Relation", "创建分组成功[$succeededLabel] name=$cleanName gid=$createdGid")
            val synced = runCatching { feedRepository.syncFeedGroups() }.getOrDefault(emptyList())
            val matched = synced.firstOrNull { createdGid.isNotBlank() && it.gid == createdGid }
                ?: synced.firstOrNull { it.title == cleanName && !it.isDefault }
                ?: FeedGroupEntity(
                    gid = createdGid.ifBlank { "custom_${System.currentTimeMillis()}" },
                    title = cleanName,
                    isCustom = true,
                    isVisible = true,
                    updatedAtMillis = System.currentTimeMillis(),
                )
            matched
        }
    }

    private fun parseBelongGroupIds(root: JsonElement): Set<String> {
        val out = linkedSetOf<String>()
        val obj = root as? JsonObject ?: return out

        fun addId(el: JsonElement?) {
            when (el) {
                is JsonPrimitive -> {
                    val raw = el.content.trim()
                    if (raw.isNotBlank() && raw != "null") {
                        raw.split(',').map { it.trim() }.filter { it.isNotBlank() }.forEach(out::add)
                    }
                }

                is JsonObject -> {
                    val isMember = (el["is_member"] as? JsonPrimitive)?.let { p ->
                        p.booleanOrNull == true || p.content.trim() == "1" || p.content.trim().equals("true", ignoreCase = true)
                    }
                    if (isMember == null || isMember) {
                        val id = listOf("gid", "list_id", "id")
                            .firstNotNullOfOrNull { k -> (el[k] as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotBlank() } }
                        if (!id.isNullOrBlank()) out += id
                    }
                }

                is JsonArray -> el.forEach(::addId)
                JsonNull, null -> Unit
            }
        }

        val data = obj["data"]
        when (data) {
            is JsonArray -> addId(data)
            is JsonObject -> {
                addId(data["gids"])
                addId(data["list_ids"])
                addId(data["group_ids"])
                addId(data["list"])
                addId(data["groups"])
            }
            is JsonPrimitive -> addId(data)
            JsonNull, null -> Unit
        }
        if (out.isEmpty()) {
            addId(obj["gids"])
            addId(obj["list_ids"])
            addId(obj["groups"])
        }
        return out
    }

    private fun extractCreatedGroupId(root: JsonElement): String {
        val obj = root as? JsonObject ?: return ""
        val dataObj = obj["data"] as? JsonObject
        val groupObj = (dataObj?.get("group") as? JsonObject) ?: (obj["group"] as? JsonObject)
        val candidates = listOf(dataObj, groupObj, obj)
        for (c in candidates) {
            if (c == null) continue
            for (k in listOf("gid", "idstr", "list_id", "id")) {
                val v = (c[k] as? JsonPrimitive)?.content?.trim()
                if (!v.isNullOrBlank() && v != "null" && v != "0") return v
            }
        }
        return ""
    }

    private fun JsonElement.okField(): Int? =
        ((this as? JsonObject)?.get("ok") as? JsonPrimitive)?.let { p ->
            p.intOrNull ?: p.content.trim().toIntOrNull()
        }

    private fun JsonElement.msgField(): String {
        val obj = this as? JsonObject ?: return ""
        for (k in listOf("msg", "message", "error")) {
            val v = (obj[k] as? JsonPrimitive)?.content?.trim()
            if (!v.isNullOrBlank() && v != "null") return v
        }
        return ""
    }

    private fun JsonElement.truncatedHead(maxChars: Int = 180): String =
        toString().replace('\n', ' ').take(maxChars)

    suspend fun toggleLike(post: PostEntity): Result<Boolean> = feedRepository.toggleLike(post)

    suspend fun toggleFavorite(post: PostEntity): Result<Boolean> = feedRepository.toggleFavorite(post)

    suspend fun fetchLongTextDirect(statusId: String): Result<String> =
        feedRepository.fetchLongTextDirect(statusId)
}
