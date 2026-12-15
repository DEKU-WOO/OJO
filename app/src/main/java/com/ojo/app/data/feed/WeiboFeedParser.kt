package com.ojo.app.data.feed

import com.ojo.app.data.db.entity.FeedGroupEntity
import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.db.model.MediaType
import com.ojo.app.data.db.model.PostMediaItem
import com.ojo.app.data.db.model.RetweetedPostPayload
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

/**
 * Pure parser for Weibo mobile/desktop JSON payloads.
 * Designed to run on [kotlinx.coroutines.Dispatchers.Default] for strict sorting & deduplication.
 */
object WeiboFeedParser {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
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
                    ?: (root["statuses"] as? JsonArray)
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
                val items = section["group"] as? JsonArray ?: return@forEach
                items.forEach { groupEl ->
                    val g = groupEl as? JsonObject ?: return@forEach
                    val gid = g.str("gid", "list_id", "id")
                    val title = g.str("title", "name").trim()
                    if (gid.isBlank() || title.isBlank() || !seen.add(gid)) return@forEach
                    if (title == "全部关注" || title == "全部微博") return@forEach

                    val classification = classifyWeiboGroup(
                        gid = gid,
                        title = title,
                        containerId = g.str("containerid"),
                        sectionTitle = sectionTitle,
                        sysGroup = g.intValue("sysgroup", "sys_group"),
                        ownerUid = g.str("uid"),
                        groupType = g.str("type"),
                    )
                    parsedItems += FeedGroupEntity(
                        gid = gid,
                        title = title,
                        containerId = g.str("containerid"),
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

    private fun isSpecialFollowingGroup(title: String, gid: String): Boolean =
        title == "特别关注" || gid.endsWith("0003") && title.contains("特别关注")

    /**
     * Dynamically distinguishes user-created custom groups from Weibo built-in filters & public channels
     * without hardcoding any user group names.
     */
    private fun classifyWeiboGroup(
        gid: String,
        title: String,
        containerId: String,
        sectionTitle: String,
        sysGroup: Int?,
        ownerUid: String,
        groupType: String,
    ): GroupClassification {
        if (isSpecialFollowingGroup(title, gid)) {
            return GroupClassification(isCustom = false, defaultVisible = true)
        }

        val isPublicChannelSection = sectionTitle.contains("热门") ||
            sectionTitle.contains("推荐") ||
            sectionTitle.contains("频道") ||
            sectionTitle.contains("榜单") ||
            sectionTitle.contains("同城")

        val isBuiltInSystemFilter = title in BUILT_IN_HIDDEN_SYSTEM_TITLES ||
            containerId.startsWith("102803") ||
            containerId.contains("_-_") ||
            groupType.equals("hot", ignoreCase = true) ||
            groupType.equals("channel", ignoreCase = true)

        val isExplicitSystem = (sysGroup != null && sysGroup != 0) || isPublicChannelSection || isBuiltInSystemFilter

        // User-created custom groups in Weibo have sysgroup == 0 (or absent), belong to user's own list (uid present or long numeric gid),
        // or sit in the "自定义分组" / "我的分组" section and are not system built-in filters.
        val isLongUserGid = gid.length >= 14 && gid.all { it.isDigit() }
        val isCustomSection = sectionTitle.contains("自定义") || sectionTitle.contains("我的分组")
        val isCustom = !isExplicitSystem && (
            sysGroup == 0 ||
                ownerUid.isNotBlank() ||
                isCustomSection ||
                isLongUserGid
            )

        return GroupClassification(
            isCustom = isCustom,
            defaultVisible = isCustom,
        )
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

    private fun extractMobileGroup(
        obj: JsonObject,
        seen: MutableSet<String>,
    ): FeedGroupEntity? {
        val gid = obj.str("gid", "list_id", "id")
        val title = obj.str("title", "desc", "name").trim()
        val containerId = obj.str("containerid")
        val resolvedId = gid.ifBlank { containerId }
        if (resolvedId.isBlank() || title.isBlank()) return null
        if (title == "全部关注" || title == "全部微博") return null
        if (!seen.add(resolvedId)) return null

        val classification = classifyWeiboGroup(
            gid = resolvedId,
            title = title,
            containerId = containerId,
            sectionTitle = "",
            sysGroup = obj.intValue("sysgroup", "sys_group"),
            ownerUid = obj.str("uid"),
            groupType = obj.str("type"),
        )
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

    private val BUILT_IN_HIDDEN_SYSTEM_TITLES = setOf(
        "最新微博",
        "互相关注",
        "好友圈",
        "原创",
        "原创微博",
        "视频",
        "V+微博",
        "群微博",
        "悄悄关注",
        "热门",
        "热门微博",
        "同城",
        "实时",
        "榜单",
        "热搜",
        "推荐",
        "图片",
        "超话",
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

        val textHtml = raw.str("text").ifBlank { raw.str("text_raw") }
        val textPlain = raw.str("text_raw").takeIf { it.isNotBlank() }
            ?: htmlToPlainText(textHtml)

        val createdAtRaw = raw.str("created_at", "createdAt")
        val createdAtMillis = parseCreatedAtMillis(createdAtRaw)
        val source = htmlToPlainText(raw.str("source"))

        val explicitLongText = raw.boolValue("isLongText", "is_long_text") == true
        val heuristicLongText = textHtml.contains("全文</a>") ||
            (textPlain.length >= 135 && textPlain.endsWith("全文"))
        val isLongText = explicitLongText || heuristicLongText

        val mediaList = parseMediaList(raw)
        val retweetedPayload = (raw["retweeted_status"] as? JsonObject)?.let(::parseRetweeted)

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
        val textHtml = raw.str("text").ifBlank { raw.str("text_raw") }
        val textPlain = raw.str("text_raw").takeIf { it.isNotBlank() }
            ?: htmlToPlainText(textHtml)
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
            authorVerified = user?.boolValue("verified") == true,
            createdAtMillis = parseCreatedAtMillis(createdAtRaw),
            createdAtRaw = createdAtRaw,
            source = htmlToPlainText(raw.str("source")),
            textHtml = textHtml,
            textPlain = textPlain.ifBlank { "原微博已不可见" },
            isLongText = raw.boolValue("isLongText", "is_long_text") == true,
            longText = null,
            media = parseMediaList(raw),
            repostsCount = raw.intValue("reposts_count") ?: 0,
            commentsCount = raw.intValue("comments_count") ?: 0,
            attitudesCount = raw.intValue("attitudes_count", "likes_count") ?: 0,
            webUrl = webUrl,
        )
    }

    private fun parseMediaList(raw: JsonObject): List<PostMediaItem> {
        val items = mutableListOf<PostMediaItem>()

        // 1) Images / GIFs / LivePhotos from `pics`
        val pics = raw["pics"] as? JsonArray
        pics?.forEach { el ->
            val pic = el as? JsonObject ?: return@forEach
            val largeObj = pic["large"] as? JsonObject
            val geoObj = largeObj?.get("geo") as? JsonObject ?: pic["geo"] as? JsonObject
            val width = geoObj?.intValue("width") ?: 0
            val height = geoObj?.intValue("height") ?: 0

            val bmiddle = normalizeUrl(pic.str("url", "bmiddle_pic"))
            val large = normalizeUrl(
                largeObj?.str("url").orEmpty().ifBlank {
                    pic.str("original_pic").ifBlank { bmiddle.replace("/orj360/", "/large/") }
                },
            )
            val thumb = normalizeUrl(pic.str("thumbnail_pic").ifBlank { bmiddle })

            val liveVideo = normalizeUrl(
                pic.str("videoSrc", "video_src", "live_photo_url", "video"),
            )
            val picType = pic.str("type").lowercase()
            val isLivePhoto = liveVideo.isNotBlank() || picType == "livephoto" || picType == "live_photo"
            val isGif = picType == "gif" ||
                pic.boolValue("is_gif", "gif") == true ||
                large.lowercase().contains(".gif")

            val mediaType = when {
                isLivePhoto -> MediaType.LIVE_PHOTO
                isGif -> MediaType.GIF
                else -> MediaType.IMAGE
            }

            if (bmiddle.isNotBlank() || large.isNotBlank()) {
                items += PostMediaItem(
                    type = mediaType,
                    thumbnailUrl = thumb,
                    bmiddleUrl = bmiddle.ifBlank { large },
                    largeUrl = large.ifBlank { bmiddle },
                    width = width,
                    height = height,
                    livePhotoVideoUrl = liveVideo,
                )
            }
        }

        // 2) Video from `page_info`
        val pageInfo = raw["page_info"] as? JsonObject
        if (pageInfo != null) {
            parseVideoFromPageInfo(pageInfo)?.let(items::add)
        }

        return items
    }

    private fun parseVideoFromPageInfo(pageInfo: JsonObject): PostMediaItem? {
        val objectType = pageInfo.str("object_type", "type").lowercase()
        val mediaInfo = pageInfo["media_info"] as? JsonObject
        val urlsObj = pageInfo["urls"] as? JsonObject

        if (mediaInfo == null && urlsObj == null && objectType != "video") {
            return null
        }

        val variants = mutableListOf<VideoQualityVariant>()
        fun addVariant(label: String, rawUrl: String?, height: Int) {
            val url = normalizeUrl(rawUrl.orEmpty())
            if (url.isBlank()) return
            val isHls = url.contains(".m3u8", ignoreCase = true)
            if (variants.none { it.url == url }) {
                variants += VideoQualityVariant(
                    label = label,
                    url = url,
                    height = height,
                    isHls = isHls,
                )
            }
        }

        urlsObj?.let { u ->
            addVariant("1080P", u.str("mp4_1080p_mp4"), 1080)
            addVariant("720P", u.str("mp4_720p_mp4"), 720)
            addVariant("高清", u.str("mp4_hd_mp4"), 540)
            addVariant("标清", u.str("mp4_ld_mp4"), 480)
        }
        mediaInfo?.let { m ->
            addVariant("1080P", m.str("mp4_1080p_mp4"), 1080)
            addVariant("720P", m.str("mp4_720p_mp4"), 720)
            addVariant("高清", m.str("stream_url_hd", "mp4_hd_url"), 540)
            addVariant("标清", m.str("stream_url", "mp4_sd_url"), 480)
            addVariant("HLS", m.str("h5_url", "hls_url"), 480)
        }

        if (variants.isEmpty()) return null

        val sortedVariants = variants.sortedByDescending { it.height }
        val coverUrl = normalizeUrl(
            (pageInfo["page_pic"] as? JsonObject)?.str("url").orEmpty()
                .ifBlank { pageInfo.str("page_pic") },
        )
        val duration = mediaInfo?.intValue("duration") ?: 0

        return PostMediaItem(
            type = MediaType.VIDEO,
            thumbnailUrl = coverUrl,
            bmiddleUrl = coverUrl,
            largeUrl = coverUrl,
            videoDurationSeconds = duration,
            videoVariants = sortedVariants,
        )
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
