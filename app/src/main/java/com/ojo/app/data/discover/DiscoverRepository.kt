package com.ojo.app.data.discover

import android.os.SystemClock
import com.ojo.app.data.db.BlockFilter
import com.ojo.app.data.db.dao.BlockRuleDao
import com.ojo.app.data.db.entity.FeedGroupEntity
import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.feed.FeedRepository
import com.ojo.app.data.feed.WeiboFeedParser
import com.ojo.app.data.network.WeiboHttpClient
import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.net.URLEncoder

/**
 * Unified repository for discovery, hot search, search & relations:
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
    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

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
            runCatching { feedRepository.removeAuthorFromFollowingGroups(uid) }
            OjoAppLogger.i("Relation", "取消关注成功 uid=$uid")
            Unit
        }.onFailure { t ->
            OjoAppLogger.w("Relation", "取消关注失败 uid=$uid: ${t.message}")
        }
    }

    /**
     * Loads assignable custom groups and exact current membership using Weibo V7 endpoints:
     * - `GET weibo.com/ajax/profile/getGroups?target_uid=$uid&filterType=system&hasRecom=false`
     * - `GET weibo.com/ajax/profile/getGroupList?uid=$uid`
     * - `GET weibo.com/ajax/profile/info?uid=$uid` (for optional `special_follow` indicator)
     *
     * Always prioritizes `idstr` over `id` to prevent Long precision truncation.
     */
    suspend fun fetchAssignableGroups(targetUid: String): Result<AssignableGroupsSnapshot> =
        withContext(Dispatchers.IO) {
            runCatching {
                val safeUid = targetUid.trim()
                require(safeUid.isNotBlank()) { "目标用户 UID 不能为空" }
                val referer = "https://weibo.com/u/$safeUid"

                coroutineScope {
                    val groupsDeferred = async {
                        val url = "https://weibo.com/ajax/profile/getGroups".toHttpUrl().newBuilder()
                            .addQueryParameter("target_uid", safeUid)
                            .addQueryParameter("filterType", "system")
                            .addQueryParameter("hasRecom", "false")
                            .build()
                            .toString()
                        httpClient.getDesktopJson(url, referer = referer)
                    }
                    val groupListDeferred = async {
                        runCatching {
                            val url = "https://weibo.com/ajax/profile/getGroupList".toHttpUrl().newBuilder()
                                .addQueryParameter("uid", safeUid)
                                .build()
                                .toString()
                            httpClient.getDesktopJson(url, referer = referer)
                        }.onFailure { err ->
                            OjoAppLogger.w("Relation", "getGroupList 失败 uid=$safeUid: ${err.message}")
                        }.getOrNull()
                    }
                    val specialInfoDeferred = async {
                        runCatching {
                            val url = "https://weibo.com/ajax/profile/info".toHttpUrl().newBuilder()
                                .addQueryParameter("uid", safeUid)
                                .build()
                                .toString()
                            val infoRoot = httpClient.getDesktopJson(url, referer = referer)
                            val dataNode = (infoRoot as? JsonObject)?.get("data") as? JsonObject
                            val userObj = dataNode?.get("user") as? JsonObject
                            val flagEl = userObj?.get("special_follow")
                                ?: dataNode?.get("special_follow")
                                ?: (infoRoot as? JsonObject)?.get("special_follow")
                            (flagEl as? JsonPrimitive)?.let { p ->
                                p.booleanOrNull == true ||
                                    p.content.trim() == "1" ||
                                    p.content.trim().equals("true", ignoreCase = true)
                            } ?: false
                        }.onFailure { err ->
                            OjoAppLogger.w("Relation", "读取 special_follow 失败 uid=$safeUid: ${err.message}")
                        }.getOrDefault(false)
                    }

                    val specialCountDeferred = async {
                        runCatching {
                            val spGid = feedRepository.getSpecialGroupId() ?: return@runCatching 0
                            val cached = feedRepository.getCachedGroupMemberCount(spGid)
                            if (cached > 0) return@runCatching cached
                            val selfUid = runCatching { httpClient.resolveCurrentUid() }
                                .getOrDefault(httpClient.getCachedUid())
                            if (selfUid.isBlank()) return@runCatching 0
                            val url = "https://weibo.com/ajax/friendships/friends".toHttpUrl().newBuilder()
                                .addQueryParameter("uid", selfUid)
                                .addQueryParameter("list_id", spGid)
                                .addQueryParameter("page", "1")
                                .addQueryParameter("count", "1")
                                .build()
                                .toString()
                            val countRoot = httpClient.getDesktopJson(url, referer = "https://weibo.com/")
                            val dataObj = (countRoot as? JsonObject)?.get("data") as? JsonObject
                            val total = (dataObj?.get("total_number") as? JsonPrimitive)?.intOrNull
                                ?: ((countRoot as? JsonObject)?.get("total_number") as? JsonPrimitive)?.intOrNull
                                ?: 0
                            if (total > 0) {
                                feedRepository.setCachedGroupMemberCount(spGid, total)
                            }
                            total
                        }.getOrDefault(0)
                    }

                    val groupsRoot = groupsDeferred.await()
                    val groupListRoot = groupListDeferred.await()
                    val isSpecialFollowed = specialInfoDeferred.await()
                    val probedSpecialCount = specialCountDeferred.await()

                    val ok = groupsRoot.okField()
                    if (ok != null && ok != 1) {
                        val msg = groupsRoot.msgField().ifBlank { "读取分组列表失败" }
                        OjoAppLogger.w(
                            "Relation",
                            "getGroups 返回异常 uid=$safeUid ok=$ok msg=$msg raw=${groupsRoot.truncatedHead()}",
                        )
                        error(msg)
                    }

                    val dataObj = (groupsRoot as? JsonObject)?.get("data") as? JsonObject
                    val listsArray = (dataObj?.get("lists") as? JsonArray)
                        ?: (dataObj?.get("groups") as? JsonArray)
                        ?: ((groupsRoot as? JsonObject)?.get("lists") as? JsonArray)

                    val customGroups = mutableListOf<AssignableGroupItem>()
                    var specialGroup: AssignableGroupItem? = null
                    val existIds = linkedSetOf<String>()

                    listsArray?.forEach { el ->
                        val item = el as? JsonObject ?: return@forEach
                        val recom = (item["recom"] as? JsonPrimitive)?.let { p ->
                            p.booleanOrNull == true || p.content.trim() == "1"
                        } ?: false
                        val idstr = item.idstrField()
                        val name = item.strField("name", "title").trim()
                        if (recom || idstr.isBlank() || idstr == "0" || name.isBlank()) {
                            return@forEach
                        }
                        val memberCount = (item["member_count"] as? JsonPrimitive)?.let { p ->
                            p.intOrNull ?: p.content.trim().toIntOrNull()
                        } ?: 0
                        val exist = (item["exist"] as? JsonPrimitive)?.let { p ->
                            p.booleanOrNull == true || p.content.trim() == "1"
                        } ?: false

                        val isSpecial = WeiboFeedParser.isSpecialFollowingGroup(name, idstr)
                        val parsedItem = AssignableGroupItem(
                            idstr = idstr,
                            name = name,
                            memberCount = memberCount.coerceAtLeast(0),
                            exist = exist,
                            isSpecial = isSpecial,
                        )
                        if (memberCount > 0) {
                            feedRepository.setCachedGroupMemberCount(idstr, memberCount)
                        }
                        if (isSpecial) {
                            specialGroup = parsedItem.copy(exist = exist || isSpecialFollowed)
                        } else {
                            customGroups += parsedItem
                            if (exist) {
                                existIds += idstr
                            }
                        }
                    }

                    // Extract data[].idstr from getGroupList and union with exist == 1
                    val groupListIds = linkedSetOf<String>()
                    val listData = (groupListRoot as? JsonObject)?.get("data")
                    if (listData is JsonArray) {
                        listData.forEach { el ->
                            when (el) {
                                is JsonObject -> {
                                    val gid = el.idstrField()
                                    if (gid.isNotBlank() && gid != "0") {
                                        groupListIds += gid
                                    }
                                }
                                is JsonPrimitive -> {
                                    val gid = el.content.trim()
                                    if (gid.isNotBlank() && gid != "0" && gid != "null") {
                                        groupListIds += gid
                                    }
                                }
                                else -> Unit
                            }
                        }
                    }

                    val validCustomIdSet = customGroups.mapTo(HashSet()) { it.idstr }
                    val originListIds = linkedSetOf<String>().apply {
                        addAll(existIds.filter { it.isNotBlank() && it != "0" })
                        groupListIds.forEach { gid ->
                            if (gid.isNotBlank() && gid != "0" && gid in validCustomIdSet) add(gid)
                        }
                    }

                    val sp = specialGroup
                    val specialEffective = sp?.copy(
                        exist = sp.exist ||
                            isSpecialFollowed ||
                            (sp.idstr in groupListIds),
                    )
                    val specialMemberCount = when {
                        (specialEffective?.memberCount ?: 0) > 0 -> specialEffective?.memberCount ?: 0
                        probedSpecialCount > 0 -> probedSpecialCount
                        specialEffective != null -> feedRepository.getCachedGroupMemberCount(specialEffective.idstr)
                        else -> 0
                    }

                    OjoAppLogger.i(
                        "Relation",
                        "getGroups 成功 uid=$safeUid 自定义分组=${customGroups.size} 初始已选=${originListIds.size} special=${specialEffective?.exist ?: isSpecialFollowed} specialCount=$specialMemberCount",
                    )
                    AssignableGroupsSnapshot(
                        customGroups = customGroups.distinctBy { it.idstr },
                        originListIds = originListIds,
                        specialGroup = specialEffective,
                        isSpecialFollowed = specialEffective?.exist ?: isSpecialFollowed,
                        specialMemberCount = specialMemberCount,
                    )
                }
            }
        }

    /**
     * Saves custom group membership (`POST /ajax/profile/setGroup`) and/or special follow state
     * (`POST /ajax/friendships/specialAdd` / `specialDestory` with `touid`).
     * Never swallows errors: any failure propagates directly to `RelationGroupSheet`.
     * Immediately migrates cached Room posts for [targetUid] on success.
     */
    suspend fun updateUserGroups(
        targetUid: String,
        selectedListIds: Set<String>,
        originListIds: Set<String>,
        specialFollowChanged: Boolean? = null,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val safeUid = targetUid.trim()
            require(safeUid.isNotBlank()) { "目标用户 UID 不能为空" }
            val nextSet = selectedListIds.map { it.trim() }.filter { it.isNotBlank() && it != "0" }.toSet()
            val originSet = originListIds.map { it.trim() }.filter { it.isNotBlank() && it != "0" }.toSet()

            val customGroupsChanged = nextSet != originSet
            val addedGroupIds = (nextSet - originSet).toMutableSet()
            val removedGroupIds = (originSet - nextSet).toMutableSet()

            // 1) Save custom group membership if modified
            if (customGroupsChanged) {
                val nextJoined = nextSet.joinToString(",")
                val originJoined = if (originSet.isEmpty()) "0,0" else originSet.joinToString(",")

                val root = httpClient.postDesktopForm(
                    pathOrUrl = "https://weibo.com/ajax/profile/setGroup",
                    params = mapOf(
                        "uids" to safeUid,
                        "list_ids" to nextJoined,
                        "origin_list_ids" to originJoined,
                    ),
                    referer = "https://weibo.com/u/$safeUid",
                    requireXsrf = true,
                    allowCaptchaRetry = true,
                )

                val ok = root.okField()
                val msg = root.msgField()
                val dataResult = root.dataResultField()
                if (ok != 1 || dataResult == false) {
                    OjoAppLogger.w(
                        "Relation",
                        "setGroup 失败 uids=$safeUid list_ids=$nextJoined origin_list_ids=$originJoined ok=$ok result=$dataResult msg=$msg raw=${root.truncatedHead(260)}",
                    )
                    error(msg.ifBlank { if (dataResult == false) "微博未接受本次分组修改，请重试" else "保存分组失败，请稍后重试" })
                }

                OjoAppLogger.i(
                    "Relation",
                    "setGroup 成功 uids=$safeUid list_ids=$nextJoined origin_list_ids=$originJoined ok=$ok result=$dataResult",
                )
            }

            // 2) Save special follow state via captured endpoints (strictly propagate failures!)
            if (specialFollowChanged != null) {
                val returnedGroupId = syncSpecialFollow(safeUid, specialFollowChanged).getOrThrow()
                val specialGid = returnedGroupId?.takeIf { it.isNotBlank() && it != "0" }
                    ?: feedRepository.getSpecialGroupId()
                if (!specialGid.isNullOrBlank()) {
                    if (specialFollowChanged) {
                        addedGroupIds += specialGid
                        val cur = feedRepository.getCachedGroupMemberCount(specialGid)
                        if (cur > 0) feedRepository.setCachedGroupMemberCount(specialGid, cur + 1)
                    } else {
                        removedGroupIds += specialGid
                        val cur = feedRepository.getCachedGroupMemberCount(specialGid)
                        if (cur > 0) feedRepository.setCachedGroupMemberCount(specialGid, (cur - 1).coerceAtLeast(0))
                    }
                }
            }

            // 3) Instant Room history migration in single transaction
            if (addedGroupIds.isNotEmpty() || removedGroupIds.isNotEmpty()) {
                runCatching {
                    feedRepository.migrateAuthorPostsAcrossGroups(
                        authorUid = safeUid,
                        addedGroupIds = addedGroupIds,
                        removedGroupIds = removedGroupIds,
                    )
                }.onFailure { err ->
                    OjoAppLogger.w("FeedSync", "本地历史微博迁移异常 uid=$safeUid: ${err.message}")
                }
            }
            Unit
        }
    }

    /**
     * Exact packet-captured Weibo special follow endpoints:
     * - Enable: `POST https://weibo.com/ajax/friendships/specialAdd` (`touid`)
     * - Disable: `POST https://weibo.com/ajax/friendships/specialDestory` (`touid`)
     * Requires `ok == 1 && result == true`.
     */
    private suspend fun syncSpecialFollow(uid: String, enable: Boolean): Result<String?> {
        val endpoint = if (enable) {
            "https://weibo.com/ajax/friendships/specialAdd"
        } else {
            "https://weibo.com/ajax/friendships/specialDestory"
        }
        val actionLabel = if (enable) "设为特别关注" else "取消特别关注"
        return runCatching {
            val root = httpClient.postDesktopForm(
                pathOrUrl = endpoint,
                params = mapOf("touid" to uid),
                referer = "https://weibo.com/u/$uid",
                requireXsrf = true,
                allowCaptchaRetry = true,
            )
            val ok = root.okField()
            val resultFlag = root.resultOrDataResultField()
            val msg = root.msgField()
            if (ok != 1 || resultFlag != true) {
                OjoAppLogger.w(
                    "Relation",
                    "$actionLabel 失败 endpoint=$endpoint touid=$uid ok=$ok result=$resultFlag msg=$msg raw=${root.truncatedHead(260)}",
                )
                error(msg.ifBlank { "${actionLabel}失败，请稍后重试" })
            }
            val groupIdstr = root.extractSpecialGroupIdstr()
            OjoAppLogger.i(
                "Relation",
                "$actionLabel 成功 touid=$uid ok=$ok result=$resultFlag group_idstr=$groupIdstr",
            )
            groupIdstr
        }.onFailure { err ->
            OjoAppLogger.w("Relation", "$actionLabel 异常 endpoint=$endpoint touid=$uid: ${err.message}")
        }
    }

    /**
     * Creates a new custom following group via Weibo V7 endpoint:
     * `POST https://weibo.com/ajax/profile/createGroup` (`application/x-www-form-urlencoded`)
     * Field: `name`. Returns accurate `idstr` and syncs Room groups in background.
     */
    suspend fun createUserGroup(
        name: String,
        refererUid: String? = null,
    ): Result<AssignableGroupItem> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanName = name.trim()
            require(cleanName.isNotBlank()) { "分组名称不能为空" }
            val referer = if (!refererUid.isNullOrBlank()) {
                "https://weibo.com/u/${refererUid.trim()}"
            } else {
                "https://weibo.com/"
            }

            val root = httpClient.postDesktopForm(
                pathOrUrl = "https://weibo.com/ajax/profile/createGroup",
                params = mapOf("name" to cleanName),
                referer = referer,
                requireXsrf = true,
                allowCaptchaRetry = true,
            )
            val ok = root.okField()
            val msg = root.msgField()
            if (ok != 1) {
                OjoAppLogger.w(
                    "Relation",
                    "createGroup 失败 name=$cleanName ok=$ok msg=$msg raw=${root.truncatedHead(260)}",
                )
                error(msg.ifBlank { "创建分组失败，请稍后重试" })
            }

            val dataObj = (root as? JsonObject)?.get("data") as? JsonObject
            val idstr = dataObj?.idstrField().orEmpty().ifBlank {
                (root as? JsonObject)?.idstrField().orEmpty()
            }
            if (idstr.isBlank() || idstr == "0") {
                OjoAppLogger.w(
                    "Relation",
                    "createGroup 返回缺失 idstr name=$cleanName raw=${root.truncatedHead(260)}",
                )
                error("创建分组成功但未返回有效分组 ID，请刷新后重试")
            }
            val resolvedName = dataObj?.strField("name", "title").orEmpty().ifBlank { cleanName }
            OjoAppLogger.i("Relation", "createGroup 成功 name=$resolvedName idstr=$idstr")

            // Refresh Room feed groups in background so the new group appears in Home top bar (isVisible = true)
            backgroundScope.launch {
                runCatching { feedRepository.syncFeedGroups() }
                    .onFailure { err ->
                        OjoAppLogger.w("Relation", "新建分组后后台同步 Room 失败: ${err.message}")
                    }
            }

            AssignableGroupItem(
                idstr = idstr,
                name = resolvedName,
                memberCount = 0,
                exist = false,
                isSpecial = false,
            )
        }
    }

    private fun JsonObject.idstrField(): String {
        val strId = strField("idstr", "gid_str", "list_id_str")
        if (strId.isNotBlank()) return strId
        return strField("list_id", "gid", "id")
    }

    private fun JsonObject.strField(vararg keys: String): String {
        for (key in keys) {
            val p = this[key] as? JsonPrimitive ?: continue
            val v = p.content.trim()
            if (v.isNotEmpty() && v != "null") return v
        }
        return ""
    }

    private fun JsonElement.okField(): Int? =
        ((this as? JsonObject)?.get("ok") as? JsonPrimitive)?.let { p ->
            p.intOrNull ?: p.content.trim().toIntOrNull()
        }

    private fun JsonElement.dataResultField(): Boolean? {
        val dataObj = (this as? JsonObject)?.get("data") as? JsonObject ?: return null
        val p = dataObj["result"] as? JsonPrimitive ?: return null
        p.booleanOrNull?.let { return it }
        return when (p.content.trim().lowercase()) {
            "true", "1" -> true
            "false", "0" -> false
            else -> null
        }
    }

    private fun JsonElement.resultOrDataResultField(): Boolean? {
        val obj = this as? JsonObject ?: return null
        val direct = obj["result"] as? JsonPrimitive
        if (direct != null) {
            direct.booleanOrNull?.let { return it }
            when (direct.content.trim().lowercase()) {
                "true", "1" -> return true
                "false", "0" -> return false
            }
        }
        return dataResultField()
    }

    private fun JsonElement.extractSpecialGroupIdstr(): String? {
        val obj = this as? JsonObject ?: return null
        val dataObj = obj["data"] as? JsonObject
        val candidates = listOf(obj, dataObj)
        for (c in candidates) {
            if (c == null) continue
            val v = c.strField("group_idstr", "group_id", "list_id_str", "list_id")
            if (v.isNotBlank() && v != "0") return v
        }
        return null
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
