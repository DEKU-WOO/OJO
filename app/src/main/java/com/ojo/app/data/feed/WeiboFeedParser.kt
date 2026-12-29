package com.ojo.app.data.feed

import com.ojo.app.data.db.entity.FeedGroupEntity
import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.db.model.ExternalLinkCard
import com.ojo.app.data.db.model.MediaType
import com.ojo.app.data.db.model.PostMediaItem
import com.ojo.app.data.db.model.RetweetedPostPayload
import com.ojo.app.data.db.model.isVideoMediaUrl
import com.ojo.app.data.db.model.nonVideoImageUrl
import com.ojo.app.data.db.model.upgradeSinaImageToLarge
import com.ojo.app.data.db.model.upgradeSinaImageToMw1024
import com.ojo.app.data.db.model.VideoQualityVariant
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import org.jsoup.Jsoup
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Collections
import java.util.Locale

data class ParsedFeedPage(
    val posts: List<PostEntity>,
    val nextCursor: String?,
    val hasMore: Boolean,
)

data class ParsedLongText(
    val html: String,
    val plain: String,
)

data class MyCommentItem(
    val id: String,
    val textPlain: String,
    val createdAtMillis: Long,
    val createdAtRaw: String,
    val authorName: String,
    val authorAvatarUrl: String,
    val replyToUserName: String = "",
    val statusId: String = "",
    val statusMid: String = "",
    val statusAuthorName: String = "",
    val statusSummary: String = "",
    val statusFirstImageUrl: String = "",
    val statusWebUrl: String = "",
)

/**
 * Pure parser for Weibo mobile/desktop JSON payloads.
 * Designed to run on [kotlinx.coroutines.Dispatchers.Default] for strict sorting & deduplication.
 */
object WeiboFeedParser {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    private const val MAX_INCOMPLETE_PIC_TRACKED = 1500
    private val incompletePicturePostIds: MutableSet<String> =
        Collections.synchronizedSet(LinkedHashSet())

    private fun recordIncompletePictureState(postId: String, incomplete: Boolean) {
        if (postId.isBlank()) return
        synchronized(incompletePicturePostIds) {
            if (incomplete) {
                incompletePicturePostIds.add(postId)
                if (incompletePicturePostIds.size > MAX_INCOMPLETE_PIC_TRACKED) {
                    val iterator = incompletePicturePostIds.iterator()
                    if (iterator.hasNext()) {
                        iterator.next()
                        iterator.remove()
                    }
                }
            } else {
                incompletePicturePostIds.remove(postId)
            }
        }
    }

    /**
     * Returns true when a raw status JSON declares more pictures (`pic_num`) than currently parsed,
     * checking both the top-level post and any nested `retweeted_status` recursively.
     */
    fun needsCompletePictures(raw: JsonObject): Boolean {
        val picNum = raw.intValue("pic_num") ?: 0
        if (picNum > 0) {
            val parsedImageCount = parseMediaList(raw).count { it.type != MediaType.VIDEO }
            if (picNum > parsedImageCount) return true
        }
        val retweeted = raw["retweeted_status"] as? JsonObject
        if (retweeted != null && needsCompletePictures(retweeted)) {
            return true
        }
        return false
    }

    /**
     * Checks whether a cached/parsed [PostEntity] is known to have truncated images
     * (either on the main post or on its embedded retweeted post).
     */
    fun isPostMissingPictures(post: PostEntity): Boolean {
        if (post.id in incompletePicturePostIds) return true
        val rawRt = post.retweetedJson?.takeIf { it.isNotBlank() } ?: return false
        val rt = runCatching { json.decodeFromString<RetweetedPostPayload>(rawRt) }.getOrNull()
        return rt?.hasIncompletePictures == true
    }

    fun markPostPicturesComplete(postId: String) {
        if (postId.isNotBlank()) {
            incompletePicturePostIds.remove(postId)
        }
    }

    /**
     * Parses complete high-resolution image items from a desktop `ajax/statuses/show` status object
     * by mapping `pic_ids` against `pic_infos` (preferring `largest` -> `original` -> `large`).
     */
    fun parseDesktopPicturesByPicIds(raw: JsonObject, sourcePostId: String = ""): List<PostMediaItem> {
        val picInfos = raw["pic_infos"] as? JsonObject
        val mapped = if (picInfos != null && picInfos.isNotEmpty()) {
            val orderedIds = (raw["pic_ids"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.content?.trim()?.takeIf { s -> s.isNotBlank() && s != "null" } }
                ?.takeIf { it.isNotEmpty() }
                ?: picInfos.keys.toList()
            orderedIds.mapNotNull { pid ->
                val info = picInfos[pid] as? JsonObject ?: return@mapNotNull null
                buildMediaItemFromPicInfo(info, sourcePostId = sourcePostId)
            }
        } else {
            emptyList()
        }
        val mixImages = parseMixMediaItems(raw, sourcePostId = sourcePostId)
            .filter { it.type != MediaType.VIDEO }
        if (mixImages.size > mapped.size) return mixImages
        if (mapped.isNotEmpty()) return mapped
        return parseImageMediaList(raw, sourcePostId = sourcePostId)
    }

    private val weiboDateRegex = Regex("^[A-Za-z]{3}\\s+[A-Za-z]{3}\\s+\\d{1,2}\\s+\\d{2}:\\d{2}:\\d{2}\\s+[+-]\\d{4}\\s+\\d{4}$")

    fun parseFeedPage(
        root: JsonElement,
        groupId: String,
    ): ParsedFeedPage {
        val rawPosts = mutableListOf<PostEntity>()
        var nextCursor: String? = null
        var hasExplicitMore = false

        when (root) {
            is JsonArray -> {
                val envelope = root.firstOrNull() as? JsonObject
                if (envelope != null) {
                    nextCursor = envelope.extractCursor()
                    collectCards(envelope["card_group"], groupId, rawPosts)
                    if (rawPosts.isEmpty()) {
                        collectCards(envelope["cards"], groupId, rawPosts)
                    }
                }
            }

            is JsonObject -> {
                val data = root["data"] as? JsonObject
                val statusArray = (data?.get("statuses") as? JsonArray)
                    ?: (data?.get("list") as? JsonArray)
                    ?: (root["statuses"] as? JsonArray)
                    ?: (root["list"] as? JsonArray)
                if (statusArray != null) {
                    statusArray.forEach { item ->
                        val obj = item as? JsonObject ?: return@forEach
                        val mblog = (obj["mblog"] as? JsonObject) ?: obj
                        parsePost(mblog, groupId)?.let(rawPosts::add)
                    }
                }

                if (rawPosts.isEmpty()) {
                    collectCards(data?.get("cards"), groupId, rawPosts)
                }
                if (rawPosts.isEmpty()) {
                    collectCards(root["cards"], groupId, rawPosts)
                }

                nextCursor = data?.extractCursor()
                    ?: root.extractCursor()
                    ?: (data?.get("cardlistInfo") as? JsonObject)?.extractCursor()
                    ?: (root["cardlistInfo"] as? JsonObject)?.extractCursor()

                hasExplicitMore = data?.boolValue("loadMore")
                    ?: root.boolValue("loadMore")
                    ?: false
            }

            else -> Unit
        }

        val sortedDistinct = rawPosts
            .distinctBy { it.id }
            .sortedWith(
                compareByDescending<PostEntity> { it.createdAtMillis }
                    .thenByDescending { it.id },
            )

        val validCursor = nextCursor?.takeIf { it.isNotBlank() && it != "0" && it != "-1" }
        return ParsedFeedPage(
            posts = sortedDistinct,
            nextCursor = validCursor,
            hasMore = validCursor != null && (sortedDistinct.isNotEmpty() || hasExplicitMore),
        )
    }

    fun parseFeedGroups(root: JsonElement): List<FeedGroupEntity> {
        val result = mutableListOf<FeedGroupEntity>()
        result += FeedGroupEntity.defaultAllGroup()

        val rootObj = root as? JsonObject ?: return result
        val seen = HashSet<String>().apply { add(PostEntity.GROUP_ALL_FOLLOWING) }
        val parsedItems = mutableListOf<FeedGroupEntity>()

        // 1) weibo.com/ajax/feed/allGroups format: { groups: [ { title, group: [ { gid, title, containerid, sysgroup, uid, type } ] } ] }
        val desktopGroups = rootObj["groups"] as? JsonArray
        if (desktopGroups != null) {
            desktopGroups.forEach { sectionEl ->
                val section = sectionEl as? JsonObject ?: return@forEach
                val sectionTitle = section.str("title", "name").trim()
                if (isPublicChannelSection(sectionTitle)) return@forEach

                val items = section["group"] as? JsonArray ?: return@forEach
                items.forEach { groupEl ->
                    val g = groupEl as? JsonObject ?: return@forEach
                    val gid = g.str("gid", "list_id", "id")
                    val title = g.str("title", "name").trim()
                    val containerId = g.str("containerid")
                    val groupType = g.str("type")
                    val sysGroup = g.intValue("sysgroup", "sys_group")
                    val ownerUid = g.str("uid")

                    if (gid.isBlank() || title.isBlank() || !seen.add(gid)) return@forEach
                    if (title == "全部关注" || title == "全部微博") return@forEach

                    // Strictly discard Weibo public discovery channels; never ingest into Room
                    if (
                        isPublicDiscoveryChannel(
                            gid = gid,
                            title = title,
                            containerId = containerId,
                            sectionTitle = sectionTitle,
                            groupType = groupType,
                        )
                    ) {
                        return@forEach
                    }

                    val classification = classifyFollowingGroup(
                        gid = gid,
                        title = title,
                        sectionTitle = sectionTitle,
                        sysGroup = sysGroup,
                        ownerUid = ownerUid,
                    ) ?: return@forEach

                    parsedItems += FeedGroupEntity(
                        gid = gid,
                        title = title,
                        containerId = containerId,
                        sortOrder = 0,
                        isDefault = false,
                        isCustom = classification.isCustom,
                        isVisible = classification.defaultVisible,
                        userCustomized = false,
                        updatedAtMillis = System.currentTimeMillis(),
                    )
                }
            }
        }

        // 2) m.weibo.cn container/getIndex or config group format
        val dataObj = rootObj["data"] as? JsonObject
        val mobileArrays = listOfNotNull(
            dataObj?.get("groups") as? JsonArray,
            dataObj?.get("cards") as? JsonArray,
            dataObj?.get("list") as? JsonArray,
        )
        mobileArrays.forEach { array ->
            array.forEach { el ->
                val obj = el as? JsonObject ?: return@forEach
                val cardGroup = obj["card_group"] as? JsonArray
                if (cardGroup != null) {
                    cardGroup.forEach { subEl ->
                        val sub = subEl as? JsonObject ?: return@forEach
                        extractMobileGroup(sub, seen)?.let(parsedItems::add)
                    }
                } else {
                    extractMobileGroup(obj, seen)?.let(parsedItems::add)
                }
            }
        }

        // Order: 特别关注 -> user custom groups -> system filters & public channels
        val specialGroups = parsedItems.filter { isSpecialFollowingGroup(it.title, it.gid) }
        val customGroups = parsedItems.filter { it.isCustom && !isSpecialFollowingGroup(it.title, it.gid) }
        val systemGroups = parsedItems.filter { !it.isCustom && !isSpecialFollowingGroup(it.title, it.gid) }

        var order = 1
        (specialGroups + customGroups + systemGroups).forEach { group ->
            result += group.copy(sortOrder = order++)
        }

        return result
    }

    private data class GroupClassification(
        val isCustom: Boolean,
        val defaultVisible: Boolean,
    )

    fun isSpecialFollowingGroup(title: String, gid: String): Boolean =
        title == "特别关注" || (gid.endsWith("0003") && title.contains("特别关注"))

    /**
     * Returns true ONLY for groups that a followed user can actually be assigned to:
     * "特别关注" and user-created custom groups (strictly excluding "全部关注" and system filter tabs).
     */
    fun isAssignableFollowingGroup(group: FeedGroupEntity): Boolean {
        if (group.isDefault) return false
        val cleanTitle = group.title.trim()
        if (cleanTitle == "全部关注") return false
        if (isSpecialFollowingGroup(cleanTitle, group.gid)) return true
        if (!group.isCustom) return false
        if (cleanTitle in FOLLOWING_SYSTEM_FILTER_TITLES) return false
        return true
    }

    private fun isPublicChannelSection(sectionTitle: String): Boolean {
        if (sectionTitle.isBlank()) return false
        return sectionTitle.contains("热门") ||
            sectionTitle.contains("发现") ||
            sectionTitle.contains("推荐") ||
            sectionTitle.contains("频道") ||
            sectionTitle.contains("榜单") ||
            sectionTitle.contains("同城")
    }

    /**
     * Identifies Weibo site-wide public discovery channels (热门/好物/历史/科技/同城/榜单 etc.)
     * so they are never ingested into Room and any legacy entries can be purged automatically.
     */
    fun isPublicDiscoveryChannel(group: FeedGroupEntity): Boolean {
        if (group.isDefault) return false
        return isPublicDiscoveryChannel(
            gid = group.gid,
            title = group.title,
            containerId = group.containerId,
            sectionTitle = "",
            groupType = "",
        )
    }

    fun isPublicDiscoveryChannel(
        gid: String,
        title: String,
        containerId: String,
        sectionTitle: String,
        groupType: String,
    ): Boolean {
        val cleanTitle = title.trim()
        if (cleanTitle == "全部关注" || isSpecialFollowingGroup(cleanTitle, gid)) return false
        if (cleanTitle in FOLLOWING_SYSTEM_FILTER_TITLES) return false

        if (isPublicChannelSection(sectionTitle)) return true
        if (containerId.startsWith("102803") || gid.startsWith("102803")) return true
        if (gid.contains("ctg1_", ignoreCase = true) || containerId.contains("ctg1_", ignoreCase = true)) return true
        if (
            groupType.equals("hot", ignoreCase = true) ||
            groupType.equals("channel", ignoreCase = true) ||
            groupType.equals("discover", ignoreCase = true) ||
            groupType.equals("recommend", ignoreCase = true)
        ) {
            return true
        }
        return cleanTitle in PUBLIC_DISCOVERY_CHANNEL_TITLES
    }

    /**
     * Keeps ONLY genuine following-system groups:
     * - "特别关注" (system following group, default visible)
     * - Other following system filters ("最新微博", "互相关注", "原创", "视频", etc., default hidden)
     * - Current account's user-created custom groups (default visible, never hardcoded by name)
     * Returns null for unrecognized non-following entries.
     */
    private fun classifyFollowingGroup(
        gid: String,
        title: String,
        sectionTitle: String,
        sysGroup: Int?,
        ownerUid: String,
    ): GroupClassification? {
        if (isSpecialFollowingGroup(title, gid)) {
            return GroupClassification(isCustom = false, defaultVisible = true)
        }
        if (title in FOLLOWING_SYSTEM_FILTER_TITLES) {
            return GroupClassification(isCustom = false, defaultVisible = false)
        }
        // Reject explicit non-zero sysgroup items outside the following filter whitelist
        if (sysGroup != null && sysGroup != 0) {
            return null
        }
        val isLongUserGid = gid.length >= 14 && gid.all { it.isDigit() }
        val isFollowingSection = sectionTitle.contains("自定义") ||
            sectionTitle.contains("我的分组") ||
            sectionTitle.contains("关注")
        val isCustom = sysGroup == 0 || ownerUid.isNotBlank() || isFollowingSection || isLongUserGid
        return if (isCustom) {
            GroupClassification(isCustom = true, defaultVisible = true)
        } else {
            null
        }
    }

    fun parseLongText(root: JsonElement): ParsedLongText? {
        val obj = root as? JsonObject ?: return null
        val data = obj["data"] as? JsonObject ?: obj
        val rawHtml = data.str("longTextContent", "text", "content")
        if (rawHtml.isBlank()) return null
        val plain = htmlToPlainText(rawHtml)
        if (plain.isBlank()) return null
        return ParsedLongText(
            html = rawHtml,
            plain = plain,
        )
    }

    /**
     * Parses "My Comments" from `m.weibo.cn/message/myCmt` or `weibo.com/ajax/message/myCmt`.
     * Gracefully handles `{"ok":0,"data":false}` empty payloads without throwing.
     */
    fun parseMyCommentsPage(root: JsonElement): List<MyCommentItem> {
        val rootObj = root as? JsonObject ?: return emptyList()
        val dataEl = rootObj["data"]
        // Weibo message center returns `{"ok":0,"data":false}` when there are no more items
        if (dataEl is JsonPrimitive && dataEl.booleanOrNull == false) {
            return emptyList()
        }
        val candidateObjects = mutableListOf<JsonObject>()

        fun collectDirectArray(arr: JsonArray?) {
            arr?.forEach { el ->
                val obj = el as? JsonObject ?: return@forEach
                val nestedComment = obj["comment"] as? JsonObject
                if (nestedComment != null) {
                    candidateObjects += nestedComment
                } else {
                    candidateObjects += obj
                }
            }
        }

        fun collectCardsArray(arr: JsonArray?) {
            arr?.forEach { el ->
                val card = el as? JsonObject ?: return@forEach
                (card["comment"] as? JsonObject)?.let(candidateObjects::add)
                val cardGroup = card["card_group"] as? JsonArray
                if (cardGroup != null) {
                    collectCardsArray(cardGroup)
                } else if (card["status"] is JsonObject || card["text"] != null) {
                    candidateObjects += card
                }
            }
        }

        when (dataEl) {
            is JsonArray -> collectDirectArray(dataEl)
            is JsonObject -> {
                collectDirectArray(dataEl["list"] as? JsonArray)
                collectDirectArray(dataEl["comments"] as? JsonArray)
                collectDirectArray(dataEl["data"] as? JsonArray)
                if (candidateObjects.isEmpty()) {
                    collectCardsArray(dataEl["cards"] as? JsonArray)
                }
            }

            else -> Unit
        }

        if (candidateObjects.isEmpty()) {
            collectDirectArray(rootObj["list"] as? JsonArray)
            collectDirectArray(rootObj["comments"] as? JsonArray)
            collectCardsArray(rootObj["cards"] as? JsonArray)
        }

        val result = mutableListOf<MyCommentItem>()
        candidateObjects.forEach { obj ->
            val id = obj.str("idstr", "id", "cid", "mid")
            val rawHtml = obj.str("text").ifBlank { obj.str("text_raw") }
            val rawPlain = obj.str("text_raw").takeIf { it.isNotBlank() } ?: htmlToPlainText(rawHtml)
            if (id.isBlank() || (rawPlain.isBlank() && obj["status"] !is JsonObject)) return@forEach

            val createdAtRaw = obj.str("created_at", "createdAt")
            val createdAtMillis = parseCreatedAtMillis(createdAtRaw)

            val user = obj["user"] as? JsonObject
            val authorName = user?.str("screen_name", "name").orEmpty()
            val authorAvatar = normalizeUrl(
                user?.str("avatar_hd", "avatar_large", "profile_image_url").orEmpty(),
            )

            val replyComment = obj["reply_comment"] as? JsonObject
            val replyUser = (replyComment?.get("user") as? JsonObject)?.str("screen_name", "name").orEmpty()

            val status = (obj["status"] as? JsonObject) ?: (obj["mblog"] as? JsonObject)
            val statusId = status?.str("idstr", "id", "mid").orEmpty()
            val statusBid = status?.str("mblogid", "bid").orEmpty()
            val statusMid = status?.str("mid", "mblogid", "bid").orEmpty().ifBlank { statusId }
            val statusUser = status?.get("user") as? JsonObject
            val statusAuthorName = statusUser?.str("screen_name", "name").orEmpty().ifBlank { "原微博作者" }
            val statusHtml = status?.str("text").orEmpty()
            val statusPlain = status?.str("text_raw")?.takeIf { it.isNotBlank() }
                ?: htmlToPlainText(statusHtml)
            val statusSummary = stripTrailingFullTextSuffix(statusPlain, false).ifBlank { "查看原微博" }

            val firstPicUrl = status?.let { extractFirstThumbnailUrl(it) }.orEmpty()
            val detailKey = statusBid.ifBlank { statusMid.ifBlank { statusId } }
            val statusWebUrl = status?.str("scheme", "url")
                ?.takeIf { it.startsWith("http") }
                ?: if (detailKey.isNotBlank()) "https://m.weibo.cn/detail/$detailKey" else ""

            result += MyCommentItem(
                id = id,
                textPlain = rawPlain.trim(),
                createdAtMillis = createdAtMillis,
                createdAtRaw = createdAtRaw,
                authorName = authorName,
                authorAvatarUrl = authorAvatar,
                replyToUserName = replyUser,
                statusId = statusId,
                statusMid = statusMid,
                statusAuthorName = statusAuthorName,
                statusSummary = statusSummary,
                statusFirstImageUrl = firstPicUrl,
                statusWebUrl = statusWebUrl,
            )
        }
        return result.distinctBy { it.id }
    }

    /**
     * Parses flat or container-card post lists returned by "My Likes" and "My Favorites" endpoints
     * (supports `data.list`, `data.statuses`, `data.data`, `data.favorites`, and `cards[].card_group[].mblog`).
     */
    fun parseArchivePostsPage(
        root: JsonElement,
        groupId: String,
        markLiked: Boolean = false,
        markFavorited: Boolean = false,
    ): List<PostEntity> {
        val rootObj = root as? JsonObject ?: return emptyList()
        val dataEl = rootObj["data"]
        val posts = mutableListOf<PostEntity>()

        fun ingestPostObject(targetObj: JsonObject) {
            parsePost(targetObj, groupId)?.let { parsed ->
                posts += parsed.copy(
                    liked = if (markLiked) true else parsed.liked,
                    favorited = if (markFavorited) true else parsed.favorited,
                )
            }
        }

        fun ingestArray(arr: JsonArray?) {
            arr?.forEach { el ->
                val obj = el as? JsonObject ?: return@forEach
                val cardGroup = obj["card_group"] as? JsonArray
                if (cardGroup != null) {
                    ingestArray(cardGroup)
                    return@forEach
                }
                val targetObj = (obj["mblog"] as? JsonObject)
                    ?: (obj["status"] as? JsonObject)
                    ?: obj
                ingestPostObject(targetObj)
            }
        }

        when (dataEl) {
            is JsonArray -> ingestArray(dataEl)
            is JsonObject -> {
                ingestArray(dataEl["list"] as? JsonArray)
                if (posts.isEmpty()) ingestArray(dataEl["statuses"] as? JsonArray)
                if (posts.isEmpty()) ingestArray(dataEl["data"] as? JsonArray)
                if (posts.isEmpty()) ingestArray(dataEl["favorites"] as? JsonArray)
                if (posts.isEmpty()) ingestArray(dataEl["cards"] as? JsonArray)
            }

            else -> Unit
        }

        if (posts.isEmpty()) {
            ingestArray(rootObj["list"] as? JsonArray)
            if (posts.isEmpty()) ingestArray(rootObj["statuses"] as? JsonArray)
            if (posts.isEmpty()) ingestArray(rootObj["favorites"] as? JsonArray)
            if (posts.isEmpty()) ingestArray(rootObj["cards"] as? JsonArray)
        }

        return posts.distinctBy { it.id }
    }

    private fun extractFirstThumbnailUrl(status: JsonObject): String {
        val pics = status["pics"] as? JsonArray
        val firstPic = pics?.firstOrNull() as? JsonObject
        if (firstPic != null) {
            val url = normalizeUrl(firstPic.str("url", "bmiddle_pic", "thumbnail_pic"))
            if (url.isNotBlank()) return url
        }
        val picInfos = status["pic_infos"] as? JsonObject
        val firstPicInfo = picInfos?.values?.firstOrNull() as? JsonObject
        if (firstPicInfo != null) {
            val bmiddle = (firstPicInfo["bmiddle"] as? JsonObject)?.str("url").orEmpty()
            val thumb = (firstPicInfo["thumbnail"] as? JsonObject)?.str("url").orEmpty()
            val url = normalizeUrl(bmiddle.ifBlank { thumb })
            if (url.isNotBlank()) return url
        }
        val pageInfo = status["page_info"] as? JsonObject
        val pagePic = normalizeUrl(
            (pageInfo?.get("page_pic") as? JsonObject)?.str("url").orEmpty()
                .ifBlank { pageInfo?.str("page_pic").orEmpty() },
        )
        if (pagePic.isNotBlank()) return pagePic
        return normalizeUrl(status.str("bmiddle_pic", "thumbnail_pic"))
    }

    private fun extractMobileGroup(
        obj: JsonObject,
        seen: MutableSet<String>,
    ): FeedGroupEntity? {
        val gid = obj.str("gid", "list_id", "id")
        val title = obj.str("title", "desc", "name").trim()
        val containerId = obj.str("containerid")
        val groupType = obj.str("type")
        val resolvedId = gid.ifBlank { containerId }
        if (resolvedId.isBlank() || title.isBlank()) return null
        if (title == "全部关注" || title == "全部微博") return null
        if (!seen.add(resolvedId)) return null

        if (
            isPublicDiscoveryChannel(
                gid = resolvedId,
                title = title,
                containerId = containerId,
                sectionTitle = "",
                groupType = groupType,
            )
        ) {
            return null
        }

        val classification = classifyFollowingGroup(
            gid = resolvedId,
            title = title,
            sectionTitle = "",
            sysGroup = obj.intValue("sysgroup", "sys_group"),
            ownerUid = obj.str("uid"),
        ) ?: return null

        return FeedGroupEntity(
            gid = resolvedId,
            title = title,
            containerId = containerId,
            sortOrder = 0,
            isDefault = false,
            isCustom = classification.isCustom,
            isVisible = classification.defaultVisible,
            userCustomized = false,
            updatedAtMillis = System.currentTimeMillis(),
        )
    }

    private val FOLLOWING_SYSTEM_FILTER_TITLES = setOf(
        "特别关注",
        "最新微博",
        "互相关注",
        "好友圈",
        "原创",
        "原创微博",
        "视频",
        "图片",
        "V+微博",
        "群微博",
        "悄悄关注",
    )

    private val PUBLIC_DISCOVERY_CHANNEL_TITLES = setOf(
        "好物",
        "历史",
        "艺术",
        "美妆",
        "法律",
        "设计",
        "健康",
        "音乐",
        "游戏",
        "电视剧",
        "美食",
        "国际",
        "深度",
        "财经",
        "读书",
        "股市",
        "房产",
        "家居",
        "萌宠",
        "科技",
        "科普",
        "热门",
        "热门微博",
        "同城",
        "实时",
        "榜单",
        "热搜",
        "推荐",
        "超话",
        "明星",
        "搞笑",
        "情感",
        "时尚",
        "数码",
        "汽车",
        "体育",
        "电影",
        "动漫",
        "摄影",
        "旅游",
        "星座",
        "育儿",
        "校园",
        "军事",
        "公益",
        "媒体",
        "政务",
        "三农",
        "职场",
        "辟谣",
        "综艺",
        "运动健身",
        "母婴",
        "教育",
        "人文",
        "宗教",
        "财经股票",
        "互联网",
        "电竞",
    )

    private fun collectCards(
        element: JsonElement?,
        groupId: String,
        target: MutableList<PostEntity>,
    ) {
        val array = element as? JsonArray ?: return
        array.forEach { item ->
            val obj = item as? JsonObject ?: return@forEach
            val mblog = obj["mblog"] as? JsonObject
            if (mblog != null) {
                parsePost(mblog, groupId)?.let(target::add)
            }
            val cardGroup = obj["card_group"] as? JsonArray
            if (cardGroup != null) {
                collectCards(cardGroup, groupId, target)
            }
        }
    }

    fun parsePost(
        raw: JsonObject,
        groupId: String,
    ): PostEntity? {
        val id = raw.str("idstr", "id", "mid")
        val mid = raw.str("mid", "bid", "mblogid").ifBlank { id }
        if (id.isBlank()) return null

        val user = raw["user"] as? JsonObject ?: return null
        val authorName = user.str("screen_name", "name").trim()
        if (authorName.isBlank()) return null

        val authorId = user.str("idstr", "id", "uid")
        val authorAvatar = normalizeUrl(
            user.str("avatar_hd", "avatar_large", "profile_image_url", "profile_image_url_https"),
        )
        val verifiedType = user.intValue("verified_type") ?: -1
        val authorVerified = (user.boolValue("verified") == true) ||
            (verifiedType >= 0 && verifiedType != 220)
        val authorVerifiedReason = user.str("verified_reason", "verifiedReason")

        val mediaList = parseMediaList(raw, sourcePostId = id)
        val hasVideo = mediaList.any { it.type == MediaType.VIDEO }
        val parsedImageCount = mediaList.count { it.type != MediaType.VIDEO }
        val declaredPicNum = raw.intValue("pic_num") ?: 0

        val rawTextHtml = raw.str("text").ifBlank { raw.str("text_raw") }
        val textHtml = WeiboWebLinkHelper.enrichHtmlWithUrlStruct(
            rawHtml = rawTextHtml,
            urlStruct = raw["url_struct"] as? JsonArray,
        )
        val rawPlain = raw.str("text_raw")
        val explicitLongText = raw.boolValue("isLongText", "is_long_text") == true
        val (cleanedBody, isLongText) = cleanWeiboBody(
            rawHtml = textHtml,
            rawText = rawPlain,
            explicitLongText = explicitLongText,
        )
        val textPlain = if (hasVideo) stripTrailingVideoLinkSuffix(cleanedBody) else cleanedBody

        val createdAtRaw = raw.str("created_at", "createdAt")
        val createdAtMillis = parseCreatedAtMillis(createdAtRaw)
        val regionName = normalizeRegionName(raw.str("region_name", "regionName", "ip_location"))
        val source = htmlToPlainText(raw.str("source"))

        val retweetedPayload = (raw["retweeted_status"] as? JsonObject)?.let(::parseRetweeted)
        val hasIncompletePics = declaredPicNum > parsedImageCount ||
            (retweetedPayload?.hasIncompletePictures == true)
        recordIncompletePictureState(id, hasIncompletePics)

        val bid = raw.str("bid", "mblogid")
        val webUrl = raw.str("scheme", "url")
            .takeIf { it.startsWith("http") }
            ?: "https://m.weibo.cn/detail/${bid.ifBlank { id }}"

        return PostEntity(
            id = id,
            mid = mid,
            groupId = groupId,
            authorId = authorId,
            authorName = authorName,
            authorAvatarUrl = authorAvatar,
            authorVerified = authorVerified,
            authorVerifiedReason = authorVerifiedReason,
            createdAtMillis = createdAtMillis,
            createdAtRaw = createdAtRaw,
            regionName = regionName,
            source = source,
            textHtml = textHtml,
            textPlain = textPlain,
            isLongText = isLongText,
            longTextHtml = null,
            longText = null,
            retweetedJson = retweetedPayload?.let { json.encodeToString(it) },
            mediaJson = json.encodeToString(mediaList),
            repostsCount = raw.intValue("reposts_count") ?: 0,
            commentsCount = raw.intValue("comments_count") ?: 0,
            attitudesCount = raw.intValue("attitudes_count", "likes_count", "like_counts") ?: 0,
            liked = raw.boolValue("favorited_attitude", "liked") == true,
            favorited = raw.boolValue("favorited") == true,
            webUrl = webUrl,
            isGapMarker = false,
            gapMaxId = null,
            gapBoundaryPostId = null,
            insertedAtMillis = System.currentTimeMillis(),
        )
    }

    private fun parseRetweeted(raw: JsonObject): RetweetedPostPayload? {
        val id = raw.str("idstr", "id", "mid")
        val mid = raw.str("mid", "bid", "mblogid").ifBlank { id }
        val user = raw["user"] as? JsonObject
        val authorName = user?.str("screen_name", "name")?.trim().orEmpty().ifBlank { "原微博作者" }
        val rtMedia = parseMediaList(raw, sourcePostId = id)
        val rtHasVideo = rtMedia.any { it.type == MediaType.VIDEO }
        val rtPicNum = raw.intValue("pic_num") ?: 0
        val rawTextHtml = raw.str("text").ifBlank { raw.str("text_raw") }
        val textHtml = WeiboWebLinkHelper.enrichHtmlWithUrlStruct(
            rawHtml = rawTextHtml,
            urlStruct = raw["url_struct"] as? JsonArray,
        )
        val rawPlain = raw.str("text_raw")
        val explicitLongText = raw.boolValue("isLongText", "is_long_text") == true
        val (rawCleanedPlain, isLongText) = cleanWeiboBody(
            rawHtml = textHtml,
            rawText = rawPlain,
            explicitLongText = explicitLongText,
        )
        val cleanedPlain = if (rtHasVideo) stripTrailingVideoLinkSuffix(rawCleanedPlain) else rawCleanedPlain
        val verifiedType = user?.intValue("verified_type") ?: -1
        val authorVerified = (user?.boolValue("verified") == true) ||
            (verifiedType >= 0 && verifiedType != 220)
        val createdAtRaw = raw.str("created_at", "createdAt")
        val bid = raw.str("bid", "mblogid")
        val webUrl = raw.str("scheme", "url")
            .takeIf { it.startsWith("http") }
            ?: "https://m.weibo.cn/detail/${bid.ifBlank { id }}"

        return RetweetedPostPayload(
            id = id,
            mid = mid,
            authorId = user?.str("idstr", "id", "uid").orEmpty(),
            authorName = authorName,
            authorAvatarUrl = normalizeUrl(
                user?.str("avatar_hd", "avatar_large", "profile_image_url").orEmpty(),
            ),
            authorVerified = authorVerified,
            createdAtMillis = parseCreatedAtMillis(createdAtRaw),
            createdAtRaw = createdAtRaw,
            source = htmlToPlainText(raw.str("source")),
            textHtml = textHtml,
            textPlain = cleanedPlain.ifBlank { "原微博已不可见" },
            isLongText = isLongText,
            longText = null,
            media = rtMedia,
            linkCard = parseExternalLinkCard(raw),
            repostsCount = raw.intValue("reposts_count") ?: 0,
            commentsCount = raw.intValue("comments_count") ?: 0,
            attitudesCount = raw.intValue("attitudes_count", "likes_count") ?: 0,
            webUrl = webUrl,
            expectedPicCount = rtPicNum,
        )
    }

    private fun firstStaticImageUrl(vararg rawCandidates: String): String {
        for (candidate in rawCandidates) {
            val safe = nonVideoImageUrl(normalizeUrl(candidate))
            if (safe.isNotBlank()) return safe
        }
        return ""
    }

    private fun extractSinaPidKey(url: String): String {
        val clean = url.trim().substringBefore('?').substringBefore('#')
        if (clean.isBlank()) return ""
        val fileName = clean.substringAfterLast('/')
        val stem = fileName.substringBeforeLast('.').trim()
        return if (stem.length >= 16 && stem.all { it.isLetterOrDigit() || it == '_' || it == '-' }) {
            stem.lowercase(Locale.US)
        } else {
            clean.lowercase(Locale.US)
        }
    }

    private fun buildMediaItemFromPicInfo(
        info: JsonObject,
        fallbackType: String = "",
        sourcePostId: String = "",
    ): PostMediaItem? {
        val infoLargest = info["largest"] as? JsonObject
        val infoOriginal = info["original"] as? JsonObject
        val infoLarge = info["large"] as? JsonObject
        val infoMw2000 = info["mw2000"] as? JsonObject
        val infoBmiddle = info["bmiddle"] as? JsonObject
        val infoThumb = info["thumbnail"] as? JsonObject

        val rawPicUrl = normalizeUrl(info.str("url", "bmiddle_pic"))
        val rawBmiddle = firstStaticImageUrl(
            infoBmiddle?.str("url").orEmpty(),
            info.str("url", "bmiddle_pic"),
            infoLarge?.str("url").orEmpty(),
            infoOriginal?.str("url").orEmpty(),
            infoLargest?.str("url").orEmpty(),
            infoThumb?.str("url").orEmpty(),
        )
        val large = firstStaticImageUrl(
            infoLargest?.str("url").orEmpty(),
            infoOriginal?.str("url").orEmpty(),
            infoLarge?.str("url").orEmpty(),
            infoMw2000?.str("url").orEmpty(),
            info.str("original_pic"),
        ).ifBlank { upgradeSinaImageToLarge(rawBmiddle) }
        val mw1024Url = upgradeSinaImageToMw1024(rawBmiddle.ifBlank { large })
        val thumb = firstStaticImageUrl(
            infoThumb?.str("url").orEmpty(),
            info.str("thumbnail_pic"),
            rawBmiddle,
        )
        val nestedLive = (info["livephoto"] as? JsonObject) ?: (info["live_photo"] as? JsonObject)
        val liveVideo = normalizeUrl(
            info.str("video", "videoSrc", "video_src", "video_hd", "live_photo_url").ifBlank {
                nestedLive?.str("video", "videoSrc", "url").orEmpty()
            }.ifBlank {
                if (isVideoMediaUrl(rawPicUrl)) rawPicUrl else ""
            },
        )
        val infoType = info.str("type", "pic_type", "object_type").ifBlank { fallbackType }.lowercase(Locale.US)
        val mediaType = when {
            infoType == "gif" || large.lowercase(Locale.US).contains(".gif") -> MediaType.GIF
            liveVideo.isNotBlank() || infoType == "livephoto" || infoType == "live_photo" || infoType == "live" ->
                MediaType.LIVE_PHOTO
            else -> MediaType.IMAGE
        }
        if (rawBmiddle.isBlank() && large.isBlank()) return null

        val sizeSource = infoLargest ?: infoOriginal ?: infoLarge ?: infoBmiddle
        val width = sizeSource?.intValue("width") ?: infoLarge?.intValue("width") ?: infoBmiddle?.intValue("width") ?: 0
        val height = sizeSource?.intValue("height") ?: infoLarge?.intValue("height") ?: infoBmiddle?.intValue("height") ?: 0
        return PostMediaItem(
            type = mediaType,
            thumbnailUrl = thumb,
            bmiddleUrl = mw1024Url.ifBlank { large },
            fallbackBmiddleUrl = rawBmiddle,
            largeUrl = large.ifBlank { rawBmiddle },
            width = width,
            height = height,
            livePhotoVideoUrl = if (mediaType == MediaType.GIF) "" else liveVideo,
            sourcePostId = sourcePostId,
        )
    }

    /**
     * Parses mixed-media posts (`mix_media_info.items[]` on both desktop `ajax/statuses/show`
     * and mobile endpoints), supporting embedded `video`, `livephoto`, `gif`, and `pic` items.
     */
    private fun parseMixMediaItems(
        raw: JsonObject,
        sourcePostId: String = "",
    ): List<PostMediaItem> {
        val mixInfo = raw["mix_media_info"] as? JsonObject ?: return emptyList()
        val mixItems = mixInfo["items"] as? JsonArray ?: return emptyList()
        if (mixItems.isEmpty()) return emptyList()

        val result = mutableListOf<PostMediaItem>()
        mixItems.forEach { elem ->
            val entry = elem as? JsonObject ?: return@forEach
            val entryType = entry.str("type").lowercase(Locale.US)
            val data = (entry["data"] as? JsonObject) ?: entry
            val nestedPageInfo = data["page_info"] as? JsonObject
            val dataObjType = data.str("object_type", "type").lowercase(Locale.US)
            val isVideoEntry = entryType.contains("video") ||
                dataObjType == "video" ||
                data["media_info"] is JsonObject ||
                nestedPageInfo?.get("media_info") is JsonObject

            if (isVideoEntry) {
                val videoTarget = when {
                    data["media_info"] is JsonObject || data["urls"] is JsonObject -> data
                    nestedPageInfo != null -> nestedPageInfo
                    else -> data
                }
                parseVideoFromPageInfo(videoTarget, sourcePostId = sourcePostId)?.let(result::add)
            } else {
                val picData = (data["pic_info"] as? JsonObject) ?: data
                buildMediaItemFromPicInfo(
                    info = picData,
                    fallbackType = entryType,
                    sourcePostId = sourcePostId,
                )?.let(result::add)
            }
        }
        return result
    }

    private fun parseImageMediaList(
        raw: JsonObject,
        sourcePostId: String = "",
    ): List<PostMediaItem> {
        val items = mutableListOf<PostMediaItem>()
        val picInfos = raw["pic_infos"] as? JsonObject
        val seenPids = LinkedHashSet<String>()

        // 1) Images / GIFs / LivePhotos from `pics` (enriched with `pic_infos` preferring largest/original/large)
        val pics = raw["pics"] as? JsonArray
        pics?.forEach { el ->
            val pic = el as? JsonObject ?: return@forEach
            val pid = pic.str("pid", "pic_id")
            if (pid.isNotBlank()) seenPids.add(pid)
            val picInfo = pid.takeIf { it.isNotBlank() }?.let { picInfos?.get(it) as? JsonObject }

            val picLargestObj = pic["largest"] as? JsonObject
            val picOriginalObj = pic["original"] as? JsonObject
            val largeObj = pic["large"] as? JsonObject
            val infoLargestObj = picInfo?.get("largest") as? JsonObject
            val infoOriginalObj = picInfo?.get("original") as? JsonObject
            val infoLargeObj = picInfo?.get("large") as? JsonObject
            val infoMw2000Obj = picInfo?.get("mw2000") as? JsonObject
            val infoBmiddleObj = picInfo?.get("bmiddle") as? JsonObject
            val infoThumbObj = picInfo?.get("thumbnail") as? JsonObject

            val geoObj = largeObj?.get("geo") as? JsonObject
                ?: pic["geo"] as? JsonObject
                ?: infoLargeObj?.get("geo") as? JsonObject
            val width = infoLargestObj?.intValue("width")
                ?: infoOriginalObj?.intValue("width")
                ?: geoObj?.intValue("width")
                ?: infoLargeObj?.intValue("width")
                ?: infoBmiddleObj?.intValue("width")
                ?: 0
            val height = infoLargestObj?.intValue("height")
                ?: infoOriginalObj?.intValue("height")
                ?: geoObj?.intValue("height")
                ?: infoLargeObj?.intValue("height")
                ?: infoBmiddleObj?.intValue("height")
                ?: 0

            val rawPicUrl = normalizeUrl(pic.str("url", "bmiddle_pic"))
            val rawBmiddle = firstStaticImageUrl(
                pic.str("url", "bmiddle_pic"),
                infoBmiddleObj?.str("url").orEmpty(),
                (pic["bmiddle"] as? JsonObject)?.str("url").orEmpty(),
                largeObj?.str("url").orEmpty(),
                infoLargeObj?.str("url").orEmpty(),
                infoOriginalObj?.str("url").orEmpty(),
                infoLargestObj?.str("url").orEmpty(),
                infoThumbObj?.str("url").orEmpty(),
            )
            val large = firstStaticImageUrl(
                infoLargestObj?.str("url").orEmpty(),
                picLargestObj?.str("url").orEmpty(),
                infoOriginalObj?.str("url").orEmpty(),
                picOriginalObj?.str("url").orEmpty(),
                largeObj?.str("url").orEmpty(),
                infoLargeObj?.str("url").orEmpty(),
                infoMw2000Obj?.str("url").orEmpty(),
                pic.str("original_pic"),
            ).ifBlank { upgradeSinaImageToLarge(rawBmiddle) }

            val mw1024Url = upgradeSinaImageToMw1024(rawBmiddle.ifBlank { large })
            val thumb = firstStaticImageUrl(
                pic.str("thumbnail_pic"),
                infoThumbObj?.str("url").orEmpty(),
                rawBmiddle,
            )

            val liveVideo = normalizeUrl(
                pic.str("videoSrc", "video_src", "live_photo_url", "video").ifBlank {
                    picInfo?.str("video", "videoSrc", "video_src").orEmpty()
                }.ifBlank {
                    if (isVideoMediaUrl(rawPicUrl)) rawPicUrl else ""
                },
            )
            val picType = pic.str("type").ifBlank { picInfo?.str("type").orEmpty() }.lowercase(Locale.US)
            val isGif = picType == "gif" ||
                pic.boolValue("is_gif", "gif") == true ||
                large.lowercase(Locale.US).contains(".gif")
            val isLivePhoto = !isGif && (liveVideo.isNotBlank() || picType == "livephoto" || picType == "live_photo")

            val mediaType = when {
                isLivePhoto -> MediaType.LIVE_PHOTO
                isGif -> MediaType.GIF
                else -> MediaType.IMAGE
            }

            if (rawBmiddle.isNotBlank() || large.isNotBlank()) {
                items += PostMediaItem(
                    type = mediaType,
                    thumbnailUrl = thumb,
                    bmiddleUrl = mw1024Url.ifBlank { large },
                    fallbackBmiddleUrl = rawBmiddle,
                    largeUrl = large.ifBlank { rawBmiddle },
                    width = width,
                    height = height,
                    livePhotoVideoUrl = if (isGif) "" else liveVideo,
                    sourcePostId = sourcePostId,
                )
            }
        }

        // 2) Complement or reconstruct from `pic_ids` + `pic_infos` (e.g. when `pics` is truncated or absent)
        if (picInfos != null && picInfos.isNotEmpty()) {
            val picIds = (raw["pic_ids"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.content?.trim()?.takeIf { s -> s.isNotBlank() && s != "null" } }
                ?.takeIf { it.isNotEmpty() }
                ?: picInfos.keys.toList()
            picIds.forEach { pid ->
                if (items.isNotEmpty() && pid in seenPids) return@forEach
                val info = picInfos[pid] as? JsonObject ?: return@forEach
                buildMediaItemFromPicInfo(info, sourcePostId = sourcePostId)?.let {
                    seenPids.add(pid)
                    items += it
                }
            }
        }

        return items
    }

    private fun parseMediaList(
        raw: JsonObject,
        sourcePostId: String = "",
    ): List<PostMediaItem> {
        val mixItems = parseMixMediaItems(raw, sourcePostId = sourcePostId)
        val standardImages = parseImageMediaList(raw, sourcePostId = sourcePostId)
        val pageVideo = (raw["page_info"] as? JsonObject)?.let {
            parseVideoFromPageInfo(it, sourcePostId = sourcePostId)
        }

        if (mixItems.isNotEmpty()) {
            val standardByKey = LinkedHashMap<String, PostMediaItem>()
            standardImages.forEach { img ->
                val key = extractSinaPidKey(img.largeUrl.ifBlank { img.bmiddleUrl })
                if (key.isNotBlank()) standardByKey[key] = img
            }
            val merged = mutableListOf<PostMediaItem>()
            val seenImgKeys = LinkedHashSet<String>()
            var hasMixVideo = false
            mixItems.forEach { item ->
                if (item.type == MediaType.VIDEO) {
                    hasMixVideo = true
                    merged += item
                } else {
                    val key = extractSinaPidKey(item.largeUrl.ifBlank { item.bmiddleUrl })
                    if (key.isNotBlank()) seenImgKeys.add(key)
                    val matchedStd = if (key.isNotBlank()) standardByKey[key] else null
                    val enriched = if (matchedStd != null && item.livePhotoVideoUrl.isBlank() && matchedStd.livePhotoVideoUrl.isNotBlank()) {
                        item.copy(
                            type = MediaType.LIVE_PHOTO,
                            livePhotoVideoUrl = matchedStd.livePhotoVideoUrl,
                        )
                    } else {
                        item
                    }
                    merged += enriched
                }
            }
            standardImages.forEach { img ->
                val key = extractSinaPidKey(img.largeUrl.ifBlank { img.bmiddleUrl })
                if (key.isBlank() || key !in seenImgKeys) {
                    if (key.isNotBlank()) seenImgKeys.add(key)
                    merged += img
                }
            }
            if (!hasMixVideo && pageVideo != null) {
                merged += pageVideo
            }
            return merged
        }

        val items = standardImages.toMutableList()
        if (pageVideo != null) {
            items += pageVideo
        }
        return items
    }

    private val videoExpiresQueryRegex = Regex("""(?i)[?&]expires=(\d+)""")
    private val videoTemplateSizeRegex = Regex("""(?i)[?&]template=(\d{2,5})x(\d{2,5})""")

    /**
     * Checks whether a Weibo video URL is blank or its `Expires` Unix timestamp query parameter
     * has already elapsed.
     */
    fun isVideoUrlExpired(
        url: String,
        nowEpochSeconds: Long = System.currentTimeMillis() / 1000L,
    ): Boolean {
        val trimmed = url.trim()
        if (trimmed.isBlank()) return true
        val match = videoExpiresQueryRegex.find(trimmed) ?: return false
        val rawValue = match.groupValues[1].toLongOrNull() ?: return false
        val expiresSeconds = if (rawValue > 10_000_000_000L) rawValue / 1000L else rawValue
        return expiresSeconds <= nowEpochSeconds
    }

    /**
     * Returns true when [variants] is empty or contains no non-expired video URLs.
     */
    fun isVideoQualitiesMissingOrExpired(
        variants: List<VideoQualityVariant>,
        nowEpochSeconds: Long = System.currentTimeMillis() / 1000L,
    ): Boolean {
        if (variants.isEmpty()) return true
        return variants.none { it.url.isNotBlank() && !isVideoUrlExpired(it.url, nowEpochSeconds) }
    }

    /**
     * Produces a query-free normalized key representing the underlying video resource file
     * so signed duplicates (e.g. `mp4_720p_mp4` vs `mp4_hd_url` pointing to the same file) collapse cleanly.
     */
    fun normalizeVideoDedupeKey(rawUrl: String): String {
        val clean = rawUrl.trim().substringBefore('#').substringBefore('?').lowercase(Locale.US)
        if (clean.isBlank()) return ""
        val withoutScheme = clean.removePrefix("https://").removePrefix("http://")
        val path = withoutScheme.substringAfter('/', missingDelimiterValue = "")
        return if (path.isNotBlank() && (path.endsWith(".mp4") || path.endsWith(".m3u8"))) {
            path.trimStart('/')
        } else {
            withoutScheme.trimEnd('/')
        }
    }

    private data class CanonicalQualityInfo(
        val label: String,
        val rankHeight: Int,
        val actualShortSide: Int,
        val isExplicitPixelLabel: Boolean,
    )

    private fun extractTemplateShortSide(url: String): Int {
        val m = videoTemplateSizeRegex.find(url) ?: return 0
        val w = m.groupValues[1].toIntOrNull() ?: 0
        val h = m.groupValues[2].toIntOrNull() ?: 0
        return if (w > 0 && h > 0) minOf(w, h) else maxOf(w, h)
    }

    private fun resolveCanonicalQuality(
        rawLabel: String,
        url: String,
        width: Int,
        height: Int,
        isHls: Boolean,
    ): CanonicalQualityInfo {
        val paramShortSide = when {
            width > 0 && height > 0 -> minOf(width, height)
            height > 0 -> height
            width > 0 -> width
            else -> 0
        }
        val templateShortSide = extractTemplateShortSide(url)
        val actualShortSide = if (templateShortSide > 0) templateShortSide else paramShortSide

        val trimmedRaw = rawLabel.trim()
        val upperRaw = trimmedRaw.uppercase(Locale.US)

        val explicitFromLabel: String? = when {
            upperRaw.contains("4K") || upperRaw.contains("2160") -> "4K"
            upperRaw.contains("2K") || upperRaw.contains("1440") -> "2K"
            upperRaw.contains("1080") -> "1080P"
            upperRaw.contains("720") -> "720P"
            upperRaw.contains("540") -> "540P"
            upperRaw.contains("480") -> "480P"
            upperRaw.contains("360") -> "360P"
            else -> null
        }
        val inferredFromSize: String? = when {
            actualShortSide >= 2000 -> "4K"
            actualShortSide >= 1300 -> "2K"
            actualShortSide >= 960 -> "1080P"
            actualShortSide >= 640 -> "720P"
            actualShortSide >= 500 -> "540P"
            actualShortSide >= 420 -> "480P"
            actualShortSide >= 280 -> "360P"
            else -> null
        }

        val label = explicitFromLabel ?: inferredFromSize ?: when {
            trimmedRaw == "高清" || upperRaw == "HD" -> "高清"
            trimmedRaw == "标清" || upperRaw == "SD" || upperRaw == "LD" || trimmedRaw == "流畅" -> "标清"
            isHls || upperRaw == "HLS" -> "HLS"
            trimmedRaw.isNotBlank() -> trimmedRaw
            else -> "标清"
        }

        val isExplicitPixel = label in EXPLICIT_QUALITY_LABELS
        val rankHeight = when (label) {
            "4K" -> 2160
            "2K" -> 1440
            "1080P" -> 1080
            "720P" -> 720
            "540P" -> 540
            "480P" -> 480
            "360P" -> 360
            "高清" -> actualShortSide.takeIf { it > 0 } ?: 540
            "标清" -> actualShortSide.takeIf { it > 0 } ?: 400
            "HLS" -> actualShortSide.takeIf { it > 0 } ?: 320
            else -> actualShortSide.takeIf { it > 0 } ?: 300
        }
        return CanonicalQualityInfo(
            label = label,
            rankHeight = rankHeight,
            actualShortSide = actualShortSide,
            isExplicitPixelLabel = isExplicitPixel,
        )
    }

    private fun qualityLabelPriority(label: String): Int = when (label) {
        "4K" -> 100
        "2K" -> 90
        "1080P" -> 80
        "720P" -> 70
        "540P" -> 60
        "480P" -> 50
        "360P" -> 40
        "高清" -> 30
        "标清" -> 20
        "HLS" -> 10
        else -> 15
    }

    private data class VideoVariantCandidate(
        val label: String,
        val url: String,
        val dedupeKey: String,
        val rankHeight: Int,
        val actualShortSide: Int,
        val isHls: Boolean,
        val isExplicitPixelLabel: Boolean,
        val bitrate: Int,
        val fromPlaybackList: Boolean,
    )

    /**
     * Returns true only when [url] points to an actually playable media stream (MP4/M3U8/CDN media)
     * rather than a Weibo HTML player wrapper such as `video.weibo.com/show?fid=...`.
     */
    fun isPlayableVideoStreamUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isBlank()) return false
        val lower = trimmed.lowercase(Locale.US)
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false
        val withoutQuery = lower.substringBefore('?').substringBefore('#')
        if (withoutQuery.contains("video.weibo.com/show") ||
            withoutQuery.contains("weibo.com/tv/show") ||
            withoutQuery.contains("m.weibo.cn/status") ||
            withoutQuery.contains("m.weibo.cn/detail") ||
            withoutQuery.endsWith(".html") ||
            withoutQuery.endsWith(".htm")
        ) {
            return false
        }
        return true
    }

    private fun mergeVideoCandidates(candidates: List<VideoVariantCandidate>): List<VideoQualityVariant> {
        val playable = candidates.filter { isPlayableVideoStreamUrl(it.url) }
        if (playable.isEmpty()) return emptyList()

        // 1) Deduplicate strictly by normalized query-free path / file identity
        val byPath = LinkedHashMap<String, VideoVariantCandidate>()
        for (item in playable) {
            val existing = byPath[item.dedupeKey]
            if (existing == null) {
                byPath[item.dedupeKey] = item
            } else {
                val preferNew = when {
                    existing.isHls && !item.isHls -> true
                    !existing.isHls && item.isHls -> false
                    !existing.fromPlaybackList && item.fromPlaybackList -> true
                    existing.fromPlaybackList && !item.fromPlaybackList -> false
                    !existing.isExplicitPixelLabel && item.isExplicitPixelLabel -> true
                    existing.isExplicitPixelLabel && !item.isExplicitPixelLabel -> false
                    item.rankHeight != existing.rankHeight -> item.rankHeight > existing.rankHeight
                    else -> item.bitrate > existing.bitrate
                }
                byPath[item.dedupeKey] = if (preferNew) item else existing
            }
        }

        val pathUnique = byPath.values.toList()
        val hasPlaybackListMp4 = pathUnique.any { it.fromPlaybackList && !it.isHls }
        // When modern `playback_list` already provides progressive MP4 variants, drop legacy fallback
        // entries (`stream_url`, `h5_url`, `urls.*`) that often carry broken/redirect/duplicate streams.
        val sourceFiltered = if (hasPlaybackListMp4) {
            pathUnique.filter { it.fromPlaybackList && !it.isHls }
        } else {
            pathUnique
        }

        val explicitMp4Candidates = sourceFiltered.filter { it.isExplicitPixelLabel && !it.isHls }
        val hasExplicitMp4 = explicitMp4Candidates.isNotEmpty()
        val explicitResolutions = explicitMp4Candidates.mapNotNull {
            it.actualShortSide.takeIf { s -> s > 0 }
        }.toSet()
        val hasAnyMp4 = sourceFiltered.any { !it.isHls }

        // 2) Drop generic "高清"/"标清"/"HLS" duplicates whenever explicit pixel MP4 variants exist
        val filtered = sourceFiltered.filter { item ->
            if (!item.isExplicitPixelLabel) {
                if ((item.isHls || item.label.equals("HLS", ignoreCase = true)) && hasAnyMp4) return@filter false
                if (hasExplicitMp4 && (item.label == "标清" || item.label == "高清" || item.label == "流畅")) {
                    return@filter false
                }
                if (item.actualShortSide > 0 && item.actualShortSide in explicitResolutions) return@filter false
            }
            true
        }

        val effective = if (filtered.isNotEmpty()) filtered else sourceFiltered

        // 3) Group by canonical label, preferring progressive MP4, playback_list, higher bitrate
        return effective
            .sortedWith(
                compareByDescending<VideoVariantCandidate> { qualityLabelPriority(it.label) }
                    .thenByDescending { it.rankHeight }
                    .thenBy { if (it.isHls) 1 else 0 }
                    .thenByDescending { if (it.fromPlaybackList) 1 else 0 }
                    .thenByDescending { it.bitrate },
            )
            .distinctBy { it.label }
            .map {
                VideoQualityVariant(
                    label = it.label,
                    url = it.url,
                    height = it.rankHeight,
                    isHls = it.isHls,
                )
            }
    }

    /**
     * Deduplicates & canonically sorts an existing [VideoQualityVariant] list (useful for cached Room rows).
     */
    fun dedupeVideoVariants(variants: List<VideoQualityVariant>): List<VideoQualityVariant> {
        if (variants.isEmpty()) return emptyList()
        val candidates = variants.mapNotNull { v ->
            val url = normalizeUrl(v.url)
            val dedupeKey = normalizeVideoDedupeKey(url)
            if (url.isBlank() || dedupeKey.isBlank() || !isPlayableVideoStreamUrl(url)) return@mapNotNull null
            val isHls = v.isHls || url.contains(".m3u8", ignoreCase = true)
            val canonical = resolveCanonicalQuality(
                rawLabel = v.label,
                url = url,
                width = 0,
                height = v.height,
                isHls = isHls,
            )
            VideoVariantCandidate(
                label = canonical.label,
                url = url,
                dedupeKey = dedupeKey,
                rankHeight = canonical.rankHeight,
                actualShortSide = canonical.actualShortSide,
                isHls = isHls,
                isExplicitPixelLabel = canonical.isExplicitPixelLabel,
                bitrate = 0,
                fromPlaybackList = false,
            )
        }
        return mergeVideoCandidates(candidates)
    }

    private val EXPLICIT_QUALITY_LABELS = setOf("4K", "2K", "1080P", "720P", "540P", "480P", "360P")

    private fun parseVideoFromPageInfo(
        pageInfo: JsonObject,
        sourcePostId: String = "",
    ): PostMediaItem? {
        val objectType = pageInfo.str("object_type", "type").lowercase(Locale.US)
        val mediaInfo = pageInfo["media_info"] as? JsonObject
        val urlsObj = pageInfo["urls"] as? JsonObject

        if (mediaInfo == null && urlsObj == null && objectType != "video") {
            return null
        }

        val candidates = mutableListOf<VideoVariantCandidate>()
        var videoWidth = 0
        var videoHeight = 0

        fun recordSize(w: Int, h: Int) {
            if (videoWidth <= 0 && w > 0) videoWidth = w
            if (videoHeight <= 0 && h > 0) videoHeight = h
        }

        fun addCandidate(
            rawLabel: String,
            rawUrl: String?,
            width: Int = 0,
            height: Int = 0,
            bitrate: Int = 0,
            fromPlaybackList: Boolean = false,
            forceHls: Boolean = false,
        ) {
            val url = normalizeUrl(rawUrl.orEmpty())
            val dedupeKey = normalizeVideoDedupeKey(url)
            if (url.isBlank() || dedupeKey.isBlank() || !isPlayableVideoStreamUrl(url)) return
            val isHls = forceHls || url.contains(".m3u8", ignoreCase = true)
            val canonical = resolveCanonicalQuality(
                rawLabel = rawLabel,
                url = url,
                width = width,
                height = height,
                isHls = isHls,
            )
            candidates += VideoVariantCandidate(
                label = canonical.label,
                url = url,
                dedupeKey = dedupeKey,
                rankHeight = canonical.rankHeight,
                actualShortSide = canonical.actualShortSide,
                isHls = isHls,
                isExplicitPixelLabel = canonical.isExplicitPixelLabel,
                bitrate = bitrate,
                fromPlaybackList = fromPlaybackList,
            )
        }

        // 1) Prefer desktop/modern `playback_list`, strictly filtering hidden/DASH/audio-only/non-playable entries
        var playbackListMp4Count = 0
        mediaInfo?.let { m ->
            recordSize(m.intValue("width") ?: 0, m.intValue("height") ?: 0)
            val playbackList = m["playback_list"] as? JsonArray
            playbackList?.forEach { elem ->
                val entryObj = elem as? JsonObject ?: return@forEach
                val metaObj = entryObj["meta"] as? JsonObject
                val playInfo = (entryObj["play_info"] as? JsonObject) ?: entryObj
                val isHidden = entryObj.boolValue("is_hidden") == true ||
                    entryObj.intValue("is_hidden") == 1 ||
                    metaObj?.boolValue("is_hidden") == true ||
                    metaObj?.intValue("is_hidden") == 1 ||
                    playInfo.boolValue("is_hidden") == true ||
                    playInfo.intValue("is_hidden") == 1
                if (isHidden) return@forEach

                val playUrl = playInfo.str("url")
                val mime = playInfo.str("mime").lowercase(Locale.US)
                val protocol = playInfo.str("protocol").lowercase(Locale.US)
                val streamType = playInfo.str("type").lowercase(Locale.US)
                if (playUrl.isBlank() ||
                    mime.contains("audio") ||
                    mime.contains("dash") ||
                    protocol.contains("dash") ||
                    streamType.contains("dash") ||
                    !isPlayableVideoStreamUrl(playUrl)
                ) {
                    return@forEach
                }
                val isHls = playUrl.contains(".m3u8", ignoreCase = true) ||
                    mime.contains("mpegurl") ||
                    protocol.contains("hls")
                if (!isHls && mime.isNotBlank() && !mime.startsWith("video/")) {
                    return@forEach
                }
                val h = playInfo.intValue("height") ?: 0
                val w = playInfo.intValue("width") ?: 0
                val bitrate = playInfo.intValue("bitrate") ?: 0
                recordSize(w, h)
                val qLabel = playInfo.str("quality_label", "quality_desc")
                    .ifBlank { metaObj?.str("quality_label", "quality_desc", "label").orEmpty() }
                val beforeSize = candidates.size
                addCandidate(
                    rawLabel = qLabel,
                    rawUrl = playUrl,
                    width = w,
                    height = h,
                    bitrate = bitrate,
                    fromPlaybackList = true,
                    forceHls = isHls,
                )
                if (!isHls && candidates.size > beforeSize) {
                    playbackListMp4Count++
                }
            }
        }

        // 2) Legacy `urls` & `media_info` direct fields: strictly fallback when `playback_list` lacks progressive MP4s
        if (playbackListMp4Count == 0) {
            urlsObj?.let { u ->
                addCandidate("1080P", u.str("mp4_1080p_mp4"), height = 1080)
                addCandidate("720P", u.str("mp4_720p_mp4"), height = 720)
                addCandidate("高清", u.str("mp4_hd_mp4"))
                addCandidate("标清", u.str("mp4_ld_mp4"))
            }

            mediaInfo?.let { m ->
                addCandidate("1080P", m.str("mp4_1080p_mp4"), height = 1080)
                addCandidate("720P", m.str("mp4_720p_mp4"), height = 720)
                addCandidate("高清", m.str("stream_url_hd", "mp4_hd_url"))
                addCandidate("标清", m.str("stream_url", "mp4_sd_url"))
                val hlsCandidate = m.str("hls_url").ifBlank {
                    m.str("h5_url").takeIf { it.contains(".m3u8", ignoreCase = true) }.orEmpty()
                }
                if (hlsCandidate.isNotBlank()) {
                    addCandidate("HLS", hlsCandidate, forceHls = true)
                }
            }
        }

        val sortedVariants = mergeVideoCandidates(candidates)
        if (sortedVariants.isEmpty()) return null

        val pagePicObj = pageInfo["page_pic"] as? JsonObject
        val picInfo = (pageInfo["pic_info"] as? JsonObject) ?: (mediaInfo?.get("pic_info") as? JsonObject)
        val picBigObj = picInfo?.get("pic_big") as? JsonObject
        recordSize(
            pagePicObj?.intValue("width") ?: 0,
            pagePicObj?.intValue("height") ?: 0,
        )
        recordSize(
            picBigObj?.intValue("width") ?: 0,
            picBigObj?.intValue("height") ?: 0,
        )

        val coverUrl = normalizeUrl(
            pagePicObj?.str("url").orEmpty()
                .ifBlank { pageInfo.str("page_pic") }
                .ifBlank { picBigObj?.str("url").orEmpty() }
                .ifBlank { (picInfo?.get("pic_middle") as? JsonObject)?.str("url").orEmpty() }
                .ifBlank { mediaInfo?.str("big_pic_info").orEmpty() },
        )
        val duration = mediaInfo?.intValue("duration") ?: 0

        return PostMediaItem(
            type = MediaType.VIDEO,
            thumbnailUrl = coverUrl,
            bmiddleUrl = upgradeSinaImageToMw1024(coverUrl),
            fallbackBmiddleUrl = coverUrl,
            largeUrl = coverUrl,
            width = videoWidth,
            height = videoHeight,
            videoDurationSeconds = duration,
            videoVariants = sortedVariants,
            sourcePostId = sourcePostId,
        )
    }

    private fun parseExternalLinkCard(raw: JsonObject): ExternalLinkCard? {
        val pageInfo = raw["page_info"] as? JsonObject
        if (pageInfo != null) {
            val type = pageInfo.str("type", "object_type").lowercase()
            val hasVideo = type == "video" || pageInfo["media_info"] is JsonObject
            if (!hasVideo) {
                val url = normalizeUrl(pageInfo.str("page_url", "scheme", "url"))
                val title = pageInfo.str("page_title", "title", "content1").trim()
                val subtitle = pageInfo.str("content2", "content1", "page_desc")
                    .trim()
                    .takeIf { it != title }
                    .orEmpty()
                val coverUrl = normalizeUrl(
                    (pageInfo["page_pic"] as? JsonObject)?.str("url").orEmpty()
                        .ifBlank { pageInfo.str("page_pic") },
                )
                if (url.startsWith("http") && title.isNotBlank()) {
                    val typeLabel = when {
                        type.contains("article") -> "微博文章"
                        type.contains("topic") -> "微博话题"
                        type.contains("place") -> "地点卡片"
                        else -> "网页链接"
                    }
                    return ExternalLinkCard(
                        title = title,
                        subtitle = subtitle,
                        url = url,
                        coverUrl = coverUrl,
                        typeLabel = typeLabel,
                    )
                }
            }
        }

        // Fallback: parse first valid webpage link from `url_struct`
        val urlStruct = raw["url_struct"] as? JsonArray
        urlStruct?.forEach { el ->
            val obj = el as? JsonObject ?: return@forEach
            val url = normalizeUrl(obj.str("ori_url", "long_url", "short_url"))
            val title = obj.str("url_title").trim()
            if (url.startsWith("http") && title.isNotBlank() && !title.contains("查看图片") && !title.contains("微博视频")) {
                return ExternalLinkCard(
                    title = title,
                    subtitle = url.removePrefix("https://").removePrefix("http://").substringBefore("/"),
                    url = url,
                    coverUrl = normalizeUrl(obj.str("url_type_pic")),
                    typeLabel = "网页链接",
                )
            }
        }
        return null
    }

    private val fullTextAnchorRegex = Regex("(?i)<a[^>]*>\\s*(?:展开)?全文\\s*</a>")
    private val trailingFullTextRegex = Regex("(?:[\\s\\u200B]*(?:\\.{2,}|…+)[\\s\\u200B]*)*(?:展开)?全文[\\s\\u200B]*$")
    private val trailingMultiEllipsisRegex = Regex("(?:[\\s\\u200B]*(?:\\.{3,}|…+))+[\\s\\u200B]*$")
    private val trailingVideoLinkRegex = Regex("[\\s\\u200B]*(?:[^\\s]+的(?:微博|秒拍)视频|微博视频)[\\s\\u200B]*$")

    fun stripTrailingVideoLinkSuffix(text: String): String {
        if (text.isBlank()) return ""
        return trailingVideoLinkRegex.replace(text, "").trimEnd()
    }

    /**
     * Strips Weibo's trailing `<a href="...">全文</a>` / `...全文` suffix and collapses stacked
     * ellipses (`…… ...全文` -> single clean `…`) while accurately preserving long-text flag.
     */
    fun cleanWeiboBody(
        rawHtml: String,
        rawText: String,
        explicitLongText: Boolean,
    ): Pair<String, Boolean> {
        val htmlHadFullTextLink = fullTextAnchorRegex.containsMatchIn(rawHtml)
        val basePlain = if (rawText.isNotBlank()) {
            rawText.trim()
        } else {
            val strippedHtml = fullTextAnchorRegex.replace(rawHtml, "")
            htmlToPlainText(strippedHtml)
        }
        val plainHadFullTextSuffix = trailingFullTextRegex.containsMatchIn(basePlain)
        val isLongText = explicitLongText || htmlHadFullTextLink || plainHadFullTextSuffix

        val cleaned = stripTrailingFullTextSuffix(basePlain, isLongText)
        return cleaned to isLongText
    }

    fun stripTrailingFullTextSuffix(text: String, isLongText: Boolean): String {
        if (text.isBlank()) return ""
        val withoutFullText = trailingFullTextRegex.replace(text, "").trimEnd()
        val hadEllipsis = withoutFullText.length < text.length ||
            trailingMultiEllipsisRegex.containsMatchIn(withoutFullText)
        return if (isLongText && hadEllipsis) {
            val core = trailingMultiEllipsisRegex.replace(withoutFullText, "").trimEnd()
            if (core.isNotEmpty()) "$core…" else ""
        } else {
            trailingMultiEllipsisRegex.replace(withoutFullText, "…").trimEnd()
        }
    }

    fun htmlToPlainText(raw: String): String {
        if (raw.isBlank()) return ""
        val withNewlines = raw
            .replace(Regex("(?i)<br\\s*/?>"), "\n")
            .replace(Regex("(?i)</p>"), "\n")
        return Jsoup.parse(withNewlines).text().trim()
    }

    fun parseCreatedAtMillis(raw: String): Long {
        val text = raw.trim()
        val now = System.currentTimeMillis()
        if (text.isBlank()) return now

        // Standard Weibo RFC822 format: "Tue Dec 15 23:49:37 +0800 2026"
        if (weiboDateRegex.matches(text)) {
            runCatching {
                val sdf = SimpleDateFormat("EEE MMM dd HH:mm:ss Z yyyy", Locale.ENGLISH)
                sdf.parse(text)?.time
            }.getOrNull()?.let { return it }
        }

        if (text == "刚刚") return now
        Regex("^(\\d+)\\s*秒前$").find(text)?.let { m ->
            return now - m.groupValues[1].toLong() * 1_000L
        }
        Regex("^(\\d+)\\s*分钟前$").find(text)?.let { m ->
            return now - m.groupValues[1].toLong() * 60_000L
        }
        Regex("^(\\d+)\\s*小时前$").find(text)?.let { m ->
            return now - m.groupValues[1].toLong() * 3_600_000L
        }

        val zone = ZoneId.systemDefault()
        Regex("^今天\\s*(\\d{2}):(\\d{2})$").find(text)?.let { m ->
            return runCatching {
                val today = LocalDate.now(zone)
                LocalDateTime.of(
                    today.year,
                    today.monthValue,
                    today.dayOfMonth,
                    m.groupValues[1].toInt(),
                    m.groupValues[2].toInt(),
                ).atZone(zone).toInstant().toEpochMilli()
            }.getOrDefault(now)
        }
        Regex("^昨天\\s*(\\d{2}):(\\d{2})$").find(text)?.let { m ->
            return runCatching {
                val yesterday = LocalDate.now(zone).minusDays(1)
                LocalDateTime.of(
                    yesterday.year,
                    yesterday.monthValue,
                    yesterday.dayOfMonth,
                    m.groupValues[1].toInt(),
                    m.groupValues[2].toInt(),
                ).atZone(zone).toInstant().toEpochMilli()
            }.getOrDefault(now)
        }
        Regex("^(\\d{2})-(\\d{2})$").find(text)?.let { m ->
            return runCatching {
                val year = LocalDate.now(zone).year
                LocalDateTime.of(
                    year,
                    m.groupValues[1].toInt(),
                    m.groupValues[2].toInt(),
                    0,
                    0,
                ).atZone(zone).toInstant().toEpochMilli()
            }.getOrDefault(now)
        }
        Regex("^(\\d{4})-(\\d{2})-(\\d{2})$").find(text)?.let {
            return runCatching {
                LocalDate.parse(text, DateTimeFormatter.ISO_LOCAL_DATE)
                    .atStartOfDay(zone)
                    .toInstant()
                    .toEpochMilli()
            }.getOrDefault(now)
        }

        return now
    }

    internal fun normalizeRegionName(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return ""
        return trimmed
            .removePrefix("发布于 ")
            .removePrefix("发布于")
            .trim()
    }

    private fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim()
        return when {
            trimmed.isBlank() -> ""
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("http://") -> trimmed.replaceFirst("http://", "https://")
            else -> trimmed
        }
    }

    private fun JsonObject.extractCursor(): String? {
        val keys = listOf("max_id", "next_cursor", "since_id", "nextCursor")
        for (key in keys) {
            val v = str(key)
            if (v.isNotBlank() && v != "0" && v != "-1") return v
        }
        return null
    }

    private fun JsonObject.str(vararg keys: String): String {
        for (key in keys) {
            val p = this[key] as? JsonPrimitive ?: continue
            val value = p.content.trim()
            if (value.isNotEmpty() && value != "null") return value
        }
        return ""
    }

    private fun JsonObject.intValue(vararg keys: String): Int? {
        for (key in keys) {
            val p = this[key] as? JsonPrimitive ?: continue
            p.intOrNull?.let { return it }
            p.content.trim().toIntOrNull()?.let { return it }
        }
        return null
    }

    private fun JsonObject.boolValue(vararg keys: String): Boolean? {
        for (key in keys) {
            val p = this[key] as? JsonPrimitive ?: continue
            p.booleanOrNull?.let { return it }
            when (p.content.trim().lowercase()) {
                "true", "1" -> return true
                "false", "0" -> return false
            }
        }
        return null
    }
}
