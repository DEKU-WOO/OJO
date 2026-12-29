package com.ojo.app.data.detail

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.ojo.app.data.db.dao.PostDao
import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.db.model.MediaType
import com.ojo.app.data.db.model.PostMediaItem
import com.ojo.app.data.db.model.RetweetedPostPayload
import com.ojo.app.data.feed.FeedRepository
import com.ojo.app.data.feed.WeiboFeedParser
import com.ojo.app.data.network.PostChangeBus
import com.ojo.app.data.network.PostChangeEvent
import com.ojo.app.data.network.WeiboHttpClient
import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.ByteArrayOutputStream
import java.util.Locale

class PostDetailRepository(
    private val postDao: PostDao,
    private val httpClient: WeiboHttpClient,
    private val feedRepository: FeedRepository,
    private val postChangeBus: PostChangeBus = httpClient.postChangeBus,
) {

    private data class CachedDesktopStatus(
        val statusObj: JsonObject,
        val fetchedAtMillis: Long,
    )

    private val statusFetchMutex = Mutex()
    private val inFlightDesktopStatuses = mutableMapOf<String, CompletableDeferred<JsonObject?>>()
    private val recentDesktopStatuses = LinkedHashMap<String, CachedDesktopStatus>()
    private val recentShowFetchedAt = LinkedHashMap<String, Long>()

    fun getCachedUid(): String = httpClient.getCachedUid()

    suspend fun resolveCurrentUid(): String = runCatching {
        httpClient.resolveCurrentUid()
    }.getOrDefault(httpClient.getCachedUid())

    suspend fun loadPost(postId: String): Result<PostEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val local = postDao.getAnyPostById(postId)
            val basePost = if (local != null) {
                local
            } else {
                fetchRemoteSingleStatus(postId)
                    ?: error("未能获取微博详情")
            }
            val withCompletePics = enrichIncompletePicturesIfNeeded(basePost, updateLocal = local != null)
            enrichLongTextIfNeeded(withCompletePics, updateLocal = local != null)
        }
    }

    suspend fun refreshPostFromNetwork(postId: String): Result<PostEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val local = postDao.getAnyPostById(postId)
            val freshRemote = fetchRemoteSingleStatus(postId, forceRefresh = true)
                ?: error("未能刷新微博详情")
            val merged = if (local != null) {
                val resolvedLongText = local.longText ?: freshRemote.longText
                val resolvedLongHtml = local.longTextHtml ?: freshRemote.longTextHtml
                val resolvedMediaJson = if (freshRemote.mediaJson.isNotBlank() && freshRemote.mediaJson != "[]") {
                    freshRemote.mediaJson
                } else {
                    local.mediaJson
                }
                val resolvedRetweetedJson = mergeRetweetedMediaPreservingLongText(
                    localRetweetedJson = local.retweetedJson,
                    freshRetweetedJson = freshRemote.retweetedJson,
                )
                val resolvedRegionName = freshRemote.regionName.ifBlank { local.regionName }
                val mergedEntity = freshRemote.copy(
                    groupId = local.groupId,
                    insertedAtMillis = local.insertedAtMillis,
                    regionName = resolvedRegionName,
                    longText = resolvedLongText,
                    longTextHtml = resolvedLongHtml,
                    mediaJson = resolvedMediaJson,
                    retweetedJson = resolvedRetweetedJson,
                )
                postDao.updateLikeState(postId, mergedEntity.liked, mergedEntity.attitudesCount)
                postDao.updateFavoriteState(postId, mergedEntity.favorited)
                postDao.updateCommentsCount(postId, mergedEntity.commentsCount)
                postDao.updateRepostsCount(postId, mergedEntity.repostsCount)
                if (resolvedRegionName.isNotBlank() && resolvedRegionName != local.regionName) {
                    postDao.updateRegionName(postId, resolvedRegionName)
                }
                if (resolvedMediaJson != local.mediaJson) {
                    postDao.updateMediaJson(postId, resolvedMediaJson)
                }
                if (resolvedRetweetedJson != null && resolvedRetweetedJson != local.retweetedJson) {
                    postDao.updateRetweetedJson(postId, resolvedRetweetedJson)
                }
                postChangeBus.emit(
                    PostChangeEvent.LikeChanged(postId, mergedEntity.liked, mergedEntity.attitudesCount),
                )
                postChangeBus.emit(
                    PostChangeEvent.FavoriteChanged(postId, mergedEntity.favorited),
                )
                postChangeBus.emit(
                    PostChangeEvent.CommentCountChanged(postId, delta = 0, latestCount = mergedEntity.commentsCount),
                )
                postChangeBus.emit(
                    PostChangeEvent.RepostCountChanged(postId, delta = 0, latestCount = mergedEntity.repostsCount),
                )
                mergedEntity
            } else {
                freshRemote
            }
            enrichLongTextIfNeeded(merged, updateLocal = local != null)
        }
    }

    /**
     * Silently fetches the latest single-status payload (desktop `ajax/statuses/show` first for
     * complete `playback_list` including 1080P, mobile `statuses/show` fallback), persists the
     * refreshed video media JSON back to Room [PostDao], and returns the updated video item.
     */
    suspend fun refreshVideoMediaForPost(
        postId: String,
        forceRefresh: Boolean = false,
    ): PostMediaItem? = withContext(Dispatchers.IO) {
        val isRetweetKey = postId.startsWith("rt_")
        val realStatusId = postId.removePrefix("rt_").trim()
        if (realStatusId.isBlank()) return@withContext null

        val freshRemote = fetchRemoteSingleStatus(realStatusId, forceRefresh = forceRefresh)
            ?: return@withContext null
        val freshMediaList = runCatching {
            mediaJsonCodec.decodeFromString<List<PostMediaItem>>(freshRemote.mediaJson)
        }.getOrDefault(emptyList())

        var freshVideo = freshMediaList.firstOrNull { it.type == MediaType.VIDEO && it.videoVariants.isNotEmpty() }

        if (freshMediaList.isNotEmpty()) {
            // Update direct post rows in Room
            postDao.updateMediaJson(realStatusId, freshRemote.mediaJson)
        }

        // If this was a retweeted video (or embedded inside another post's retweetedJson), update parent rows too
        if (isRetweetKey || freshVideo == null) {
            val parents = runCatching { postDao.findPostsContainingRetweet(realStatusId) }.getOrDefault(emptyList())
            parents.forEach { parent ->
                val rawRt = parent.retweetedJson?.takeIf { it.isNotBlank() } ?: return@forEach
                val rt = runCatching { mediaJsonCodec.decodeFromString<RetweetedPostPayload>(rawRt) }.getOrNull()
                    ?: return@forEach
                if (rt.id == realStatusId && freshMediaList.isNotEmpty()) {
                    val updatedRt = rt.copy(media = freshMediaList)
                    runCatching {
                        postDao.updateRetweetedJson(parent.id, mediaJsonCodec.encodeToString(updatedRt))
                    }
                }
            }
            if (freshVideo == null && !freshRemote.retweetedJson.isNullOrBlank()) {
                val rt = runCatching {
                    mediaJsonCodec.decodeFromString<RetweetedPostPayload>(freshRemote.retweetedJson)
                }.getOrNull()
                freshVideo = rt?.media?.firstOrNull { it.type == MediaType.VIDEO && it.videoVariants.isNotEmpty() }
            }
        }

        if (freshVideo != null) {
            OjoAppLogger.i(
                "VideoRefresh",
                "已静默刷新视频流 postId=$postId, variants=${freshVideo.videoVariants.joinToString { it.label }}",
            )
        } else {
            OjoAppLogger.w(
                "VideoRefresh",
                "静默刷新未提取到有效视频流 postId=$postId, mediaCount=${freshMediaList.size}",
            )
        }
        freshVideo
    }

    /**
     * Refreshes an expired/403 Live Photo companion video URL (including `f.video.weibocdn.com`
     * entries inside `mix_media_info` or `pic_infos`) by querying `statuses/show` and matching
     * by Sina image PID or normalized live-video path.
     */
    suspend fun refreshLivePhotoVideoUrl(
        item: PostMediaItem,
        fallbackPostId: String? = null,
    ): String? = withContext(Dispatchers.IO) {
        val picToken = extractMediaLookupToken(item.largeUrl.ifBlank { item.bmiddleUrl }.ifBlank { item.thumbnailUrl })
        val liveToken = extractMediaLookupToken(item.livePhotoVideoUrl)
        var targetPostId = item.sourcePostId.trim()
            .ifBlank { fallbackPostId?.trim().orEmpty() }
            .removePrefix("rt_")

        if (targetPostId.isBlank() && picToken.isNotBlank()) {
            targetPostId = runCatching { postDao.findPostIdByMediaToken(picToken) }.getOrNull().orEmpty()
        }
        if (targetPostId.isBlank() && liveToken.isNotBlank()) {
            targetPostId = runCatching { postDao.findPostIdByMediaToken(liveToken) }.getOrNull().orEmpty()
        }
        if (targetPostId.isBlank()) {
            OjoAppLogger.w("LiveRefresh", "实况视频刷新缺少关联 postId，跳过 statuses/show 回查")
            return@withContext null
        }

        val freshRemote = fetchRemoteSingleStatus(targetPostId, forceRefresh = true) ?: return@withContext null
        val freshMainMedia = runCatching {
            mediaJsonCodec.decodeFromString<List<PostMediaItem>>(freshRemote.mediaJson)
        }.getOrDefault(emptyList())
        val freshRtMedia = freshRemote.retweetedJson
            ?.takeIf { it.isNotBlank() }
            ?.let { runCatching { mediaJsonCodec.decodeFromString<RetweetedPostPayload>(it) }.getOrNull() }
            ?.media
            .orEmpty()

        val allCandidates = (freshMainMedia + freshRtMedia)
            .filter { it.type == MediaType.LIVE_PHOTO && it.livePhotoVideoUrl.isNotBlank() }
        if (allCandidates.isEmpty()) {
            OjoAppLogger.w("LiveRefresh", "回查 statuses/show 未找到实况伴生视频 postId=$targetPostId")
            return@withContext null
        }

        val matched = allCandidates.firstOrNull { candidate ->
            picToken.isNotBlank() && (
                candidate.largeUrl.contains(picToken, ignoreCase = true) ||
                    candidate.bmiddleUrl.contains(picToken, ignoreCase = true) ||
                    candidate.thumbnailUrl.contains(picToken, ignoreCase = true)
                )
        } ?: allCandidates.firstOrNull { candidate ->
            liveToken.isNotBlank() && candidate.livePhotoVideoUrl.contains(liveToken, ignoreCase = true)
        } ?: allCandidates.first()

        if (freshMainMedia.isNotEmpty()) {
            runCatching { postDao.updateMediaJson(targetPostId, freshRemote.mediaJson) }
        }
        if (!freshRemote.retweetedJson.isNullOrBlank()) {
            runCatching { postDao.updateRetweetedJson(targetPostId, freshRemote.retweetedJson) }
        }
        OjoAppLogger.i("LiveRefresh", "已通过 statuses/show 刷新实况伴生视频 postId=$targetPostId")
        matched.livePhotoVideoUrl
    }

    private fun extractMediaLookupToken(rawUrl: String): String {
        val clean = rawUrl.trim().substringBefore('?').substringBefore('#')
        if (clean.isBlank()) return ""
        val fileName = clean.substringAfterLast('/')
        val stem = fileName.substringBeforeLast('.').trim()
        return if (stem.length >= 12) stem else ""
    }

    private fun mergeRetweetedMediaPreservingLongText(
        localRetweetedJson: String?,
        freshRetweetedJson: String?,
    ): String? {
        if (freshRetweetedJson.isNullOrBlank()) return localRetweetedJson
        if (localRetweetedJson.isNullOrBlank()) return freshRetweetedJson
        return runCatching {
            val localRt = mediaJsonCodec.decodeFromString<RetweetedPostPayload>(localRetweetedJson)
            val freshRt = mediaJsonCodec.decodeFromString<RetweetedPostPayload>(freshRetweetedJson)
            val localImgCount = localRt.media.count { it.type != MediaType.VIDEO }
            val freshImgCount = freshRt.media.count { it.type != MediaType.VIDEO }
            val mergedMedia = when {
                freshRt.media.isEmpty() -> localRt.media
                freshImgCount >= localImgCount -> freshRt.media
                else -> localRt.media
            }
            val mergedExpectedPicCount = when {
                freshImgCount >= freshRt.expectedPicCount && freshImgCount >= localImgCount -> freshImgCount
                else -> maxOf(freshRt.expectedPicCount, localRt.expectedPicCount)
            }
            val mergedRt = freshRt.copy(
                longText = localRt.longText ?: freshRt.longText,
                media = mergedMedia,
                expectedPicCount = mergedExpectedPicCount,
            )
            mediaJsonCodec.encodeToString(mergedRt)
        }.getOrDefault(freshRetweetedJson)
    }

    /**
     * When `pic_num > parsedImages.size` (for either the main post or `retweeted_status`),
     * fetches the desktop `weibo.com/ajax/statuses/show` payload on demand and maps
     * `pic_ids` against `pic_infos` (preferring `largest` / `original` / `large`) to complete
     * the full original image list.
     */
    private suspend fun enrichIncompletePicturesIfNeeded(
        basePost: PostEntity,
        updateLocal: Boolean,
    ): PostEntity {
        if (!WeiboFeedParser.isPostMissingPictures(basePost)) {
            return basePost
        }

        val desktopObj = fetchDesktopStatusJson(basePost.id, forceRefresh = false)
        if (desktopObj == null) {
            return basePost
        }

        var updatedMediaJson = basePost.mediaJson
        var updatedRetweetedJson = basePost.retweetedJson
        var updatedRegionName = basePost.regionName

        if (updatedRegionName.isBlank()) {
            val rawRegion = (desktopObj["region_name"] as? JsonPrimitive)?.content.orEmpty()
                .ifBlank { (desktopObj["regionName"] as? JsonPrimitive)?.content.orEmpty() }
                .ifBlank { (desktopObj["ip_location"] as? JsonPrimitive)?.content.orEmpty() }
            val normalizedRegion = WeiboFeedParser.normalizeRegionName(rawRegion)
            if (normalizedRegion.isNotBlank()) {
                updatedRegionName = normalizedRegion
            }
        }

        val existingMedia = runCatching {
            mediaJsonCodec.decodeFromString<List<PostMediaItem>>(basePost.mediaJson)
        }.getOrDefault(emptyList())
        val existingVideos = existingMedia.filter { it.type == MediaType.VIDEO }
        val existingImgCount = existingMedia.count { it.type != MediaType.VIDEO }
        val desktopMainPics = WeiboFeedParser.parseDesktopPicturesByPicIds(desktopObj, sourcePostId = basePost.id)
        if (desktopMainPics.isNotEmpty() && desktopMainPics.size >= existingImgCount) {
            val mergedMainMedia = desktopMainPics + existingVideos
            updatedMediaJson = mediaJsonCodec.encodeToString(mergedMainMedia)
        }

        val currentRt = basePost.retweetedJson
            ?.takeIf { it.isNotBlank() }
            ?.let { runCatching { mediaJsonCodec.decodeFromString<RetweetedPostPayload>(it) }.getOrNull() }
        if (currentRt != null) {
            val desktopRtObj = desktopObj["retweeted_status"] as? JsonObject
            var completedRtPics = desktopRtObj?.let {
                WeiboFeedParser.parseDesktopPicturesByPicIds(it, sourcePostId = currentRt.id)
            }.orEmpty()
            val rtTargetCount = maxOf(currentRt.expectedPicCount, currentRt.media.count { it.type != MediaType.VIDEO })

            if (currentRt.id.isNotBlank() &&
                (completedRtPics.size < rtTargetCount || (desktopRtObj != null && WeiboFeedParser.needsCompletePictures(desktopRtObj)))
            ) {
                val directRtDesktop = fetchDesktopStatusJson(currentRt.id, forceRefresh = false)
                val directRtPics = directRtDesktop?.let {
                    WeiboFeedParser.parseDesktopPicturesByPicIds(it, sourcePostId = currentRt.id)
                }.orEmpty()
                if (directRtPics.size > completedRtPics.size) {
                    completedRtPics = directRtPics
                }
            }

            val existingRtVideos = currentRt.media.filter { it.type == MediaType.VIDEO }
            val existingRtImgCount = currentRt.media.count { it.type != MediaType.VIDEO }
            if (completedRtPics.isNotEmpty() && completedRtPics.size >= existingRtImgCount) {
                val updatedRt = currentRt.copy(
                    media = completedRtPics + existingRtVideos,
                    expectedPicCount = completedRtPics.size,
                )
                updatedRetweetedJson = mediaJsonCodec.encodeToString(updatedRt)
            }
        }

        WeiboFeedParser.markPostPicturesComplete(basePost.id)

        val mediaChanged = updatedMediaJson != basePost.mediaJson
        val rtChanged = updatedRetweetedJson != basePost.retweetedJson
        val regionChanged = updatedRegionName.isNotBlank() && updatedRegionName != basePost.regionName
        if (mediaChanged || rtChanged || regionChanged) {
            if (updateLocal) {
                if (mediaChanged) postDao.updateMediaJson(basePost.id, updatedMediaJson)
                if (rtChanged && updatedRetweetedJson != null) {
                    postDao.updateRetweetedJson(basePost.id, updatedRetweetedJson)
                }
                if (regionChanged) {
                    postDao.updateRegionName(basePost.id, updatedRegionName)
                }
            }
            OjoAppLogger.i(
                "Detail",
                "已按需补拉桌面端完整原图列表 postId=${basePost.id}, mainChanged=$mediaChanged, rtChanged=$rtChanged",
            )
            return basePost.copy(
                mediaJson = updatedMediaJson,
                retweetedJson = updatedRetweetedJson,
                regionName = updatedRegionName,
            )
        }
        return basePost
    }

    private suspend fun fetchDesktopStatusJson(
        statusId: String,
        forceRefresh: Boolean = false,
    ): JsonObject? {
        val now = System.currentTimeMillis()
        var createdDeferred: CompletableDeferred<JsonObject?>? = null
        val deferredToAwait: CompletableDeferred<JsonObject?>? = statusFetchMutex.withLock {
            if (!forceRefresh) {
                val cached = recentDesktopStatuses[statusId]
                if (cached != null && now - cached.fetchedAtMillis <= SINGLE_STATUS_CACHE_TTL_MS) {
                    return cached.statusObj
                }
            }
            val inFlight = inFlightDesktopStatuses[statusId]
            if (inFlight != null && !inFlight.isCompleted) {
                inFlight
            } else {
                val fresh = CompletableDeferred<JsonObject?>()
                inFlightDesktopStatuses[statusId] = fresh
                createdDeferred = fresh
                null
            }
        }

        if (deferredToAwait != null) {
            return deferredToAwait.await()
        }

        val result = runCatching {
            val desktopUrl = "https://weibo.com/ajax/statuses/show".toHttpUrl().newBuilder()
                .addQueryParameter("id", statusId)
                .addQueryParameter("isGetLongText", "1")
                .build()
                .toString()
            val root = httpClient.getDesktopJson(desktopUrl)
            val rootObj = root as? JsonObject ?: return@runCatching null
            (rootObj["data"] as? JsonObject) ?: rootObj
        }.getOrNull()

        statusFetchMutex.withLock {
            val finishedAt = System.currentTimeMillis()
            recentShowFetchedAt[statusId] = finishedAt
            if (result != null) {
                recentDesktopStatuses[statusId] = CachedDesktopStatus(result, finishedAt)
                if (recentDesktopStatuses.size > 32) {
                    val firstKey = recentDesktopStatuses.keys.firstOrNull()
                    if (firstKey != null) recentDesktopStatuses.remove(firstKey)
                }
            }
            if (inFlightDesktopStatuses[statusId] === createdDeferred) {
                inFlightDesktopStatuses.remove(statusId)
            }
        }
        createdDeferred?.complete(result)
        return result
    }

    private suspend fun completeRetweetPicturesFromDesktop(
        post: PostEntity,
        desktopStatusObj: JsonObject,
    ): PostEntity {
        val desktopRt = desktopStatusObj["retweeted_status"] as? JsonObject ?: return post
        if (!WeiboFeedParser.needsCompletePictures(desktopRt)) return post

        val currentRt = post.retweetedJson
            ?.takeIf { it.isNotBlank() }
            ?.let { runCatching { mediaJsonCodec.decodeFromString<RetweetedPostPayload>(it) }.getOrNull() }
            ?: return post
        if (currentRt.id.isBlank()) return post

        val directRtDesktop = fetchDesktopStatusJson(currentRt.id, forceRefresh = false) ?: return post
        val directRtPics = WeiboFeedParser.parseDesktopPicturesByPicIds(directRtDesktop, sourcePostId = currentRt.id)
        val existingRtImgCount = currentRt.media.count { it.type != MediaType.VIDEO }
        if (directRtPics.size <= existingRtImgCount) return post

        val existingRtVideos = currentRt.media.filter { it.type == MediaType.VIDEO }
        val updatedRt = currentRt.copy(
            media = directRtPics + existingRtVideos,
            expectedPicCount = directRtPics.size,
        )
        WeiboFeedParser.markPostPicturesComplete(post.id)
        OjoAppLogger.i(
            "Detail",
            "转发原博补全桌面端完整原图 postId=${post.id}, rtId=${currentRt.id}, pics=$existingRtImgCount->${directRtPics.size}",
        )
        return post.copy(retweetedJson = mediaJsonCodec.encodeToString(updatedRt))
    }

    private suspend fun enrichLongTextIfNeeded(
        basePost: PostEntity,
        updateLocal: Boolean,
    ): PostEntity {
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
                if (updateLocal) {
                    postDao.updateLongText(basePost.id, fullText.plain, fullText.html)
                }
                return basePost.copy(
                    longText = fullText.plain,
                    longTextHtml = fullText.html,
                )
            }
        }
        return basePost
    }

    /**
     * Fetches single-status `show` payload when detail screen opens with missing `regionName`,
     * updates Room asynchronously if non-empty, and returns the resolved region name.
     */
    suspend fun backfillRegionFromShow(
        postId: String,
        currentRegionName: String,
    ): String? = withContext(Dispatchers.IO) {
        // Avoid firing a duplicate statuses/show if loadPost / video refresh already queried it seconds ago
        val recentlyQueried = statusFetchMutex.withLock {
            val ts = recentShowFetchedAt[postId] ?: 0L
            System.currentTimeMillis() - ts <= REGION_BACKFILL_COOLDOWN_MS
        }
        if (recentlyQueried) return@withContext null

        val freshRemote = fetchRemoteSingleStatus(postId, forceRefresh = false) ?: return@withContext null
        val freshRegion = freshRemote.regionName.trim()
        if (freshRegion.isNotBlank() && freshRegion != currentRegionName) {
            postDao.updateRegionName(postId, freshRegion)
            return@withContext freshRegion
        }
        null
    }

    private suspend fun fetchRemoteSingleStatus(
        postId: String,
        forceRefresh: Boolean = false,
    ): PostEntity? {
        // Prefer desktop ajax endpoint first so playback_list (incl. 1080P), mix_media_info & complete pic_infos are returned
        val desktopObj = fetchDesktopStatusJson(postId, forceRefresh = forceRefresh)
        if (desktopObj != null) {
            val parsed = WeiboDetailParser.parseSingleStatus(desktopObj)
            if (parsed != null && parsed.regionName.isBlank()) {
                logMissingRegionField(postId = postId, endpoint = "desktop/ajax/statuses/show", root = desktopObj)
            }
            if (parsed != null) {
                return completeRetweetPicturesFromDesktop(parsed, desktopObj)
            }
        }

        return runCatching {
            val url = "https://m.weibo.cn/statuses/show".toHttpUrl().newBuilder()
                .addQueryParameter("id", postId)
                .build()
                .toString()
            val root = httpClient.getMobileJson(
                pathOrUrl = url,
                referer = "https://m.weibo.cn/detail/$postId",
            )
            statusFetchMutex.withLock {
                recentShowFetchedAt[postId] = System.currentTimeMillis()
            }
            val parsed = WeiboDetailParser.parseSingleStatus(root)
            if (parsed != null && parsed.regionName.isBlank()) {
                logMissingRegionField(postId = postId, endpoint = "mobile/statuses/show", root = root)
            }
            val mobileObj = ((root as? JsonObject)?.get("data") as? JsonObject) ?: (root as? JsonObject)
            if (parsed != null && mobileObj != null && WeiboFeedParser.needsCompletePictures(mobileObj)) {
                enrichIncompletePicturesIfNeeded(parsed, updateLocal = false)
            } else {
                parsed
            }
        }.getOrNull()
    }

    private fun logMissingRegionField(
        postId: String,
        endpoint: String,
        root: JsonElement,
    ) {
        val rootObj = root as? JsonObject
        val statusObj = (rootObj?.get("data") as? JsonObject) ?: rootObj
        val hasRegionField = statusObj != null && (
            statusObj.containsKey("region_name") ||
                statusObj.containsKey("regionName") ||
                statusObj.containsKey("ip_location")
            )
        OjoAppLogger.d(
            "Detail",
            "statuses/show 未含有效 IP 属地 id=$postId, endpoint=$endpoint, hasRegionField=$hasRegionField",
        )
    }

    suspend fun fetchComments(
        postId: String,
        mid: String,
        sortMode: CommentSortMode,
        maxId: Long = 0L,
        maxIdType: Int = 0,
        page: Int = 1,
    ): Result<CommentPageResult> = withContext(Dispatchers.IO) {
        runCatching {
            val safeMid = mid.ifBlank { postId }

            // Primary: desktop buildComments supports real `flow=0` (HOT) and `flow=1` (TIME)
            val desktopAttempt = runCatching {
                val url = "https://weibo.com/ajax/statuses/buildComments".toHttpUrl().newBuilder()
                    .addQueryParameter("is_reload", "1")
                    .addQueryParameter("id", postId)
                    .addQueryParameter("is_show_bulletin", "2")
                    .addQueryParameter("is_mix", "0")
                    .addQueryParameter("count", "20")
                    .addQueryParameter("flow", sortMode.flow.toString())
                    .apply {
                        if (maxId > 0L) {
                            addQueryParameter("max_id", maxId.toString())
                        }
                    }
                    .build()
                    .toString()
                val root = httpClient.getDesktopJson(
                    pathOrUrl = url,
                    referer = WeiboHttpClient.DESKTOP_ORIGIN_REFERER,
                )
                val parsed = WeiboDetailParser.parseBuildComments(root)
                // If desktop returns empty error payload without ok=1, trigger fallback
                val ok = ((root as? kotlinx.serialization.json.JsonObject)?.get("ok") as? kotlinx.serialization.json.JsonPrimitive)
                    ?.content?.toIntOrNull()
                if (ok != 1 && parsed.items.isEmpty()) {
                    error("desktop buildComments returned ok=$ok")
                }
                parsed
            }
            if (desktopAttempt.isSuccess) {
                return@runCatching desktopAttempt.getOrThrow()
            }

            // Fallback per sort mode
            if (sortMode == CommentSortMode.TIME) {
                val showUrl = "https://m.weibo.cn/api/comments/show".toHttpUrl().newBuilder()
                    .addQueryParameter("id", postId)
                    .addQueryParameter("page", page.coerceAtLeast(1).toString())
                    .build()
                    .toString()
                val root = httpClient.getMobileJson(
                    pathOrUrl = showUrl,
                    referer = "https://m.weibo.cn/detail/$safeMid",
                )
                WeiboDetailParser.parseMobileCommentsShow(root, currentPage = page.coerceAtLeast(1))
            } else {
                val hotflowUrl = "https://m.weibo.cn/comments/hotflow".toHttpUrl().newBuilder()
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
                    pathOrUrl = hotflowUrl,
                    referer = "https://m.weibo.cn/detail/$safeMid",
                )
                WeiboDetailParser.parseHotFlowComments(root)
            }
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

    suspend fun uploadCommentImage(
        context: Context,
        imageUri: Uri,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val rawBytes = context.contentResolver.openInputStream(imageUri)?.use { it.readBytes() }
                ?: error("无法读取所选图片")
            val compressedBytes = compressCommentImageIfNeeded(rawBytes)
            httpClient.uploadCommentPic(compressedBytes)
        }
    }

    private fun compressCommentImageIfNeeded(rawBytes: ByteArray): ByteArray {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width <= 0 || height <= 0) {
            return rawBytes
        }

        val maxSide = maxOf(width, height)
        val needsResize = maxSide > MAX_UPLOAD_IMAGE_SIDE_PX
        val needsShrink = rawBytes.size > MAX_UPLOAD_IMAGE_BYTES
        if (!needsResize && !needsShrink) {
            return rawBytes
        }

        var sampleSize = 1
        while (maxSide / sampleSize > MAX_UPLOAD_IMAGE_SIDE_PX * 2) {
            sampleSize *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
            ?: return rawBytes

        val currentMax = maxOf(decoded.width, decoded.height)
        val scaled = if (currentMax > MAX_UPLOAD_IMAGE_SIDE_PX) {
            val ratio = MAX_UPLOAD_IMAGE_SIDE_PX.toFloat() / currentMax.toFloat()
            val targetW = (decoded.width * ratio).toInt().coerceAtLeast(1)
            val targetH = (decoded.height * ratio).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also {
                if (it !== decoded) decoded.recycle()
            }
        } else {
            decoded
        }

        return try {
            var result = ByteArray(0)
            for (quality in listOf(90, 80, 68, 56)) {
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
                result = out.toByteArray()
                if (result.size <= MAX_UPLOAD_IMAGE_BYTES) break
            }
            result
        } finally {
            scaled.recycle()
        }
    }

    suspend fun createComment(
        post: PostEntity,
        content: String,
        picId: String? = null,
    ): Result<WeiboCommentItem?> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = content.trim()
            val finalContent = if (trimmed.isBlank() && !picId.isNullOrBlank()) "图片评论" else trimmed
            require(finalContent.isNotBlank() || !picId.isNullOrBlank()) { "评论内容不能为空" }
            val root = httpClient.createComment(
                postId = post.id,
                content = finalContent,
                mid = post.mid,
                picId = picId,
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
            OjoAppLogger.i("Comment", "发表评论成功 postId=${post.id}, hasPic=${!picId.isNullOrBlank()}")
            WeiboDetailParser.parseSingleCreatedComment(root)
        }
    }

    suspend fun replyComment(
        post: PostEntity,
        targetCommentId: String,
        content: String,
        picId: String? = null,
    ): Result<WeiboCommentItem?> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = content.trim()
            val finalContent = if (trimmed.isBlank() && !picId.isNullOrBlank()) "图片评论" else trimmed
            require(finalContent.isNotBlank() || !picId.isNullOrBlank()) { "回复内容不能为空" }
            val root = httpClient.replyComment(
                postId = post.id,
                cid = targetCommentId,
                content = finalContent,
                mid = post.mid,
                picId = picId,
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
            OjoAppLogger.i("Comment", "回复评论成功 postId=${post.id}, cid=$targetCommentId, hasPic=${!picId.isNullOrBlank()}")
            WeiboDetailParser.parseSingleCreatedComment(root)
        }
    }

    suspend fun deleteComment(
        post: PostEntity,
        commentId: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        feedRepository.deleteMyComment(commentId).onSuccess {
            val newCount = (post.commentsCount - 1).coerceAtLeast(0)
            postDao.updateCommentsCount(post.id, newCount)
            postChangeBus.emit(
                PostChangeEvent.CommentCountChanged(
                    postId = post.id,
                    delta = -1,
                    latestCount = newCount,
                ),
            )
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

    companion object {
        private const val SINGLE_STATUS_CACHE_TTL_MS = 5_000L
        private const val REGION_BACKFILL_COOLDOWN_MS = 10_000L
        private const val MAX_UPLOAD_IMAGE_BYTES = 4 * 1024 * 1024
        private const val MAX_UPLOAD_IMAGE_SIDE_PX = 2048
        private val mediaJsonCodec = Json {
            ignoreUnknownKeys = true
            encodeDefaults = false
        }
    }
}
