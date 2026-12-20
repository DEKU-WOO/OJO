package com.ojo.app.data.profile

import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.feed.FeedRepository
import com.ojo.app.data.network.WeiboHttpClient
import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl

class UserProfileRepository(
    private val httpClient: WeiboHttpClient,
    private val feedRepository: FeedRepository,
) {
    fun getCachedUid(): String = httpClient.getCachedUid()

    suspend fun resolveCurrentUid(): String = runCatching {
        httpClient.resolveCurrentUid()
    }.getOrDefault(httpClient.getCachedUid())

    suspend fun fetchUserProfile(uid: String): Result<UserProfileDetail> = withContext(Dispatchers.IO) {
        runCatching {
            val safeUid = uid.trim()
            require(safeUid.isNotBlank()) { "用户 UID 不能为空" }
            val referer = "https://weibo.com/u/$safeUid"

            val desktopAttempt = runCatching {
                coroutineScope {
                    val infoDeferred = async {
                        val infoUrl = "https://weibo.com/ajax/profile/info".toHttpUrl().newBuilder()
                            .addQueryParameter("uid", safeUid)
                            .build()
                            .toString()
                        httpClient.getDesktopJson(infoUrl, referer = referer)
                    }
                    val detailDeferred = async {
                        runCatching {
                            val detailUrl = "https://weibo.com/ajax/profile/detail".toHttpUrl().newBuilder()
                                .addQueryParameter("uid", safeUid)
                                .build()
                                .toString()
                            httpClient.getDesktopJson(detailUrl, referer = referer)
                        }.getOrNull()
                    }
                    val base = WeiboProfileParser.parseDesktopProfileInfo(
                        root = infoDeferred.await(),
                        fallbackUid = safeUid,
                    ) ?: error("桌面端用户资料为空")
                    val detailJson = detailDeferred.await()
                    if (detailJson != null) {
                        WeiboProfileParser.mergeDesktopProfileDetail(detailJson, base)
                    } else {
                        base
                    }
                }
            }
            if (desktopAttempt.isSuccess) return@runCatching desktopAttempt.getOrThrow()

            OjoAppLogger.w(
                "Profile",
                "桌面端资料接口失败，回退移动端 uid=$safeUid: ${desktopAttempt.exceptionOrNull()?.message}",
            )
            val mobileUrl = "https://m.weibo.cn/api/container/getIndex".toHttpUrl().newBuilder()
                .addQueryParameter("type", "uid")
                .addQueryParameter("value", safeUid)
                .build()
                .toString()
            val mobileRoot = httpClient.getMobileJson(
                pathOrUrl = mobileUrl,
                referer = "https://m.weibo.cn/u/$safeUid",
            )
            WeiboProfileParser.parseMobileProfile(mobileRoot, fallbackUid = safeUid)
                ?: throw (desktopAttempt.exceptionOrNull() ?: IllegalStateException("未能加载用户资料"))
        }
    }

    suspend fun fetchTimelinePage(
        uid: String,
        tab: ProfileTimelineTab,
        page: Int,
    ): Result<ProfileTimelinePageResult> = withContext(Dispatchers.IO) {
        runCatching {
            val safeUid = uid.trim()
            val safePage = page.coerceAtLeast(1)
            val groupId = "profile_${safeUid}_${tab.name}"
            val referer = "https://weibo.com/u/$safeUid"

            val desktopAttempt = runCatching {
                val url = "https://weibo.com/ajax/statuses/mymblog".toHttpUrl().newBuilder()
                    .addQueryParameter("uid", safeUid)
                    .addQueryParameter("page", safePage.toString())
                    .addQueryParameter("feature", tab.feature.toString())
                    .build()
                    .toString()
                val root = httpClient.getDesktopJson(url, referer = referer)
                WeiboProfileParser.parseDesktopTimeline(root, groupId, safePage, tab)
            }
            if (desktopAttempt.isSuccess) return@runCatching desktopAttempt.getOrThrow()

            OjoAppLogger.w(
                "Profile",
                "桌面端时间线失败，回退移动端 uid=$safeUid tab=${tab.name} page=$safePage: ${desktopAttempt.exceptionOrNull()?.message}",
            )
            val mobileUrl = "https://m.weibo.cn/api/container/getIndex".toHttpUrl().newBuilder()
                .addQueryParameter("containerid", "107603$safeUid")
                .addQueryParameter("page", safePage.toString())
                .build()
                .toString()
            val mobileRoot = httpClient.getMobileJson(
                pathOrUrl = mobileUrl,
                referer = "https://m.weibo.cn/u/$safeUid",
            )
            WeiboProfileParser.parseMobileTimeline(mobileRoot, groupId, safePage, tab)
        }
    }

    suspend fun setFollowState(
        uid: String,
        follow: Boolean,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (follow) {
                httpClient.followUser(uid)
            } else {
                httpClient.unfollowUser(uid)
                runCatching { feedRepository.removeAuthorFromFollowingGroups(uid) }
            }
            Unit
        }
    }

    suspend fun toggleLike(post: PostEntity): Result<Boolean> = feedRepository.toggleLike(post)

    suspend fun toggleFavorite(post: PostEntity): Result<Boolean> = feedRepository.toggleFavorite(post)

    suspend fun fetchLongTextDirect(statusId: String): Result<String> =
        feedRepository.fetchLongTextDirect(statusId)
}
