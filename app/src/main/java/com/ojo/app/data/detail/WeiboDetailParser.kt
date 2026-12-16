package com.ojo.app.data.detail

import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.db.model.upgradeSinaImageToMw1024
import com.ojo.app.data.feed.WeiboFeedParser
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import org.jsoup.Jsoup
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

object WeiboDetailParser {

    private val WEIBO_CREATED_AT_FORMATTER = DateTimeFormatter.ofPattern(
        "EEE MMM dd HH:mm:ss Z yyyy",
        Locale.ENGLISH,
    )
    private val DISPLAY_TIME_FORMATTER = DateTimeFormatter.ofPattern("MM-dd HH:mm")
        .withZone(ZoneId.systemDefault())

    fun parseSingleStatus(
        root: JsonElement,
        groupId: String = PostEntity.GROUP_ALL_FOLLOWING,
    ): PostEntity? {
        val rootObj = root as? JsonObject ?: return null
        val dataObj = (rootObj["data"] as? JsonObject) ?: rootObj
        return WeiboFeedParser.parsePost(dataObj, groupId)
    }

    fun parseBuildComments(root: JsonElement): CommentPageResult {
        val rootObj = root as? JsonObject
            ?: return CommentPageResult(emptyList(), 0L, 0, 0, false)
        val rawData = rootObj["data"]
        val array: JsonArray
        val metaObj: JsonObject
        when (rawData) {
            is JsonArray -> {
                array = rawData
                metaObj = rootObj
            }
            is JsonObject -> {
                array = rawData["data"] as? JsonArray ?: JsonArray(emptyList())
                metaObj = rawData
            }
            else -> return CommentPageResult(emptyList(), 0L, 0, 0, false)
        }
        val items = array.mapNotNull { el ->
            (el as? JsonObject)?.let { parseCommentObject(it) }
        }
        val nextMaxId = metaObj.longValue("max_id") ?: rootObj.longValue("max_id") ?: 0L
        val nextMaxIdType = metaObj.intValue("max_id_type") ?: rootObj.intValue("max_id_type") ?: 0
        val totalCount = metaObj.intValue("total_number") ?: rootObj.intValue("total_number") ?: items.size
        return CommentPageResult(
            items = items,
            nextMaxId = nextMaxId,
            nextMaxIdType = nextMaxIdType,
            totalCount = totalCount,
            hasMore = nextMaxId > 0L && items.isNotEmpty(),
        )
    }

    fun parseMobileCommentsShow(root: JsonElement, currentPage: Int): CommentPageResult {
        val rootObj = root as? JsonObject
            ?: return CommentPageResult(emptyList(), 0L, 0, 0, false, currentPage)
        val dataObj = rootObj["data"] as? JsonObject
            ?: return CommentPageResult(emptyList(), 0L, 0, 0, false, currentPage)
        val array = dataObj["data"] as? JsonArray ?: JsonArray(emptyList())
        val items = array.mapNotNull { el ->
            (el as? JsonObject)?.let { parseCommentObject(it) }
        }
        val totalCount = dataObj.intValue("total_number") ?: items.size
        val maxPage = dataObj.intValue("max") ?: currentPage
        return CommentPageResult(
            items = items,
            nextMaxId = 0L,
            nextMaxIdType = 0,
            totalCount = totalCount,
            hasMore = currentPage < maxPage && items.isNotEmpty(),
            nextPage = currentPage + 1,
        )
    }

    fun parseHotFlowComments(root: JsonElement): CommentPageResult {
        val rootObj = root as? JsonObject
            ?: return CommentPageResult(emptyList(), 0L, 0, 0, false)
        val ok = rootObj.intValue("ok")
        val dataObj = rootObj["data"] as? JsonObject
        if (dataObj == null) {
            // Weibo returns ok=0 with "暂无数据" when there are no comments
            if (ok == 0) {
                return CommentPageResult(emptyList(), 0L, 0, 0, false)
            }
            return CommentPageResult(emptyList(), 0L, 0, 0, false)
        }
        val array = dataObj["data"] as? JsonArray ?: JsonArray(emptyList())
        val items = array.mapNotNull { el ->
            (el as? JsonObject)?.let { parseCommentObject(it) }
        }
        val nextMaxId = dataObj.longValue("max_id") ?: 0L
        val nextMaxIdType = dataObj.intValue("max_id_type") ?: 0
        val totalCount = dataObj.intValue("total_number") ?: items.size
        return CommentPageResult(
            items = items,
            nextMaxId = nextMaxId,
            nextMaxIdType = nextMaxIdType,
            totalCount = totalCount,
            hasMore = nextMaxId > 0L && items.isNotEmpty(),
        )
    }

    fun parseHotFlowChildComments(root: JsonElement): CommentPageResult {
        val rootObj = root as? JsonObject
            ?: return CommentPageResult(emptyList(), 0L, 0, 0, false)
        val rawData = rootObj["data"]
        val array: JsonArray
        val metaObj: JsonObject
        when (rawData) {
            is JsonArray -> {
                array = rawData
                metaObj = rootObj
            }
            is JsonObject -> {
                array = rawData["data"] as? JsonArray ?: JsonArray(emptyList())
                metaObj = rawData
            }
            else -> {
                return CommentPageResult(emptyList(), 0L, 0, 0, false)
            }
        }
        val items = array.mapNotNull { el ->
            (el as? JsonObject)?.let { parseCommentObject(it) }
        }
        val nextMaxId = metaObj.longValue("max_id") ?: rootObj.longValue("max_id") ?: 0L
        val nextMaxIdType = metaObj.intValue("max_id_type") ?: rootObj.intValue("max_id_type") ?: 0
        val totalCount = metaObj.intValue("total_number") ?: rootObj.intValue("total_number") ?: items.size
        return CommentPageResult(
            items = items,
            nextMaxId = nextMaxId,
            nextMaxIdType = nextMaxIdType,
            totalCount = totalCount,
            hasMore = nextMaxId > 0L && items.isNotEmpty(),
        )
    }

    fun parseRepostTimeline(root: JsonElement, currentPage: Int): RepostPageResult {
        val rootObj = root as? JsonObject
            ?: return RepostPageResult(emptyList(), currentPage, 0, false)
        val dataObj = rootObj["data"] as? JsonObject
            ?: return RepostPageResult(emptyList(), currentPage, 0, false)
        val array = dataObj["data"] as? JsonArray ?: JsonArray(emptyList())
        val items = array.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj.str("idstr", "id", "mid")
            val user = obj["user"] as? JsonObject ?: return@mapNotNull null
            val authorName = user.str("screen_name", "name").trim()
            if (id.isBlank() || authorName.isBlank()) return@mapNotNull null
            val textHtml = obj.str("text").ifBlank { obj.str("raw_text") }
            val textPlain = htmlToCommentPlainText(textHtml)
            val createdAtRaw = obj.str("created_at")
            WeiboRepostItem(
                id = id,
                authorId = user.str("idstr", "id", "uid"),
                authorName = authorName,
                authorAvatarUrl = normalizeUrl(
                    user.str("avatar_hd", "avatar_large", "profile_image_url", "profile_image_url_https"),
                ),
                authorVerified = isUserVerified(user),
                textHtml = textHtml,
                textPlain = textPlain.ifBlank { "转发微博" },
                createdAtDisplay = formatCreatedAt(createdAtRaw),
                source = htmlToCommentPlainText(obj.str("source")),
            )
        }
        val totalCount = dataObj.intValue("total_number") ?: items.size
        val maxPage = dataObj.intValue("max") ?: currentPage
        return RepostPageResult(
            items = items,
            nextPage = currentPage + 1,
            totalCount = totalCount,
            hasMore = currentPage < maxPage && items.isNotEmpty(),
        )
    }

    fun parseSingleCreatedComment(root: JsonObject): WeiboCommentItem? {
        val dataObj = root["data"] as? JsonObject ?: return null
        return parseCommentObject(dataObj)
    }

    private fun parseCommentObject(obj: JsonObject): WeiboCommentItem? {
        val id = obj.str("idstr", "id")
        val user = obj["user"] as? JsonObject ?: return null
        val authorName = user.str("screen_name", "name").trim()
        if (id.isBlank() || authorName.isBlank()) return null

        val rootCommentId = obj.str("rootidstr", "rootid").ifBlank { id }
        val textHtml = obj.str("text").ifBlank { obj.str("text_raw") }
        val textPlain = htmlToCommentPlainText(textHtml)
        val createdAtDisplay = formatCreatedAt(obj.str("created_at"))
        val rawSource = htmlToCommentPlainText(obj.str("source"))
        val regionSource = obj.str("region_name").removePrefix("发布于").trim()
        val source = rawSource.ifBlank { regionSource }
        val likesCount = obj.intValue("like_count", "like_counts", "attitudes_count") ?: 0
        val liked = obj.boolValue("liked") == true
        val totalReplyCount = obj.intValue("total_number", "comments_count") ?: 0

        val previewReplies = (obj["comments"] as? JsonArray)?.mapNotNull { childEl ->
            (childEl as? JsonObject)?.let { parseCommentObject(it) }
        }.orEmpty()

        val picObj = obj["pic"] as? JsonObject
            ?: (obj["pic_infos"] as? JsonObject)?.values?.firstOrNull() as? JsonObject
        val rawPicUrl = normalizeUrl(
            picObj?.str("url").orEmpty()
                .ifBlank { (picObj?.get("bmiddle") as? JsonObject)?.str("url").orEmpty() },
        )
        val largePicUrl = normalizeUrl(
            (picObj?.get("large") as? JsonObject)?.str("url").orEmpty()
                .ifBlank { (picObj?.get("original") as? JsonObject)?.str("url").orEmpty() }
                .ifBlank { rawPicUrl },
        )
        val displayPicUrl = upgradeSinaImageToMw1024(rawPicUrl.ifBlank { largePicUrl })

        val replyUserName = (obj["reply_comment"] as? JsonObject)
            ?.let { it["user"] as? JsonObject }
            ?.str("screen_name", "name")
            .orEmpty()

        return WeiboCommentItem(
            id = id,
            rootCommentId = rootCommentId,
            authorId = user.str("idstr", "id", "uid"),
            authorName = authorName,
            authorAvatarUrl = normalizeUrl(
                user.str("avatar_hd", "avatar_large", "profile_image_url", "profile_image_url_https"),
            ),
            authorVerified = isUserVerified(user),
            textHtml = textHtml,
            textPlain = textPlain,
            createdAtDisplay = createdAtDisplay,
            source = source,
            likesCount = likesCount,
            liked = liked,
            totalReplyCount = totalReplyCount,
            previewReplies = previewReplies,
            picUrl = displayPicUrl,
            picLargeUrl = largePicUrl,
            replyToUserName = replyUserName,
        )
    }

    private fun isUserVerified(user: JsonObject): Boolean {
        val verifiedType = user.intValue("verified_type") ?: -1
        return (user.boolValue("verified") == true) || (verifiedType >= 0 && verifiedType != 220)
    }

    private fun htmlToCommentPlainText(html: String): String {
        if (html.isBlank()) return ""
        val doc = Jsoup.parseBodyFragment(html)
        doc.select("br").append("\\n")
        doc.select("img[alt]").forEach { img ->
            val alt = img.attr("alt")
            if (alt.isNotBlank()) {
                img.replaceWith(org.jsoup.nodes.TextNode(alt))
            }
        }
        return doc.text().replace("\\n", "\n").trim()
    }

    private fun formatCreatedAt(raw: String): String {
        if (raw.isBlank()) return ""
        return runCatching {
            val instant = ZonedDateTime.parse(raw, WEIBO_CREATED_AT_FORMATTER).toInstant()
            DISPLAY_TIME_FORMATTER.format(instant)
        }.getOrElse {
            raw
        }
    }

    private fun normalizeUrl(url: String): String {
        val trimmed = url.trim()
        if (trimmed.isBlank()) return ""
        return when {
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("http://") -> "https://${trimmed.removePrefix("http://")}"
            else -> trimmed
        }
    }
}

private fun JsonObject.str(vararg keys: String): String {
    for (key in keys) {
        val primitive = this[key] as? JsonPrimitive ?: continue
        val content = primitive.content.trim()
        if (content.isNotEmpty() && content != "null") return content
    }
    return ""
}

private fun JsonObject.intValue(vararg keys: String): Int? {
    for (key in keys) {
        val primitive = this[key] as? JsonPrimitive ?: continue
        primitive.intOrNull?.let { return it }
        primitive.content.trim().toIntOrNull()?.let { return it }
    }
    return null
}

private fun JsonObject.longValue(vararg keys: String): Long? {
    for (key in keys) {
        val primitive = this[key] as? JsonPrimitive ?: continue
        primitive.longOrNull?.let { return it }
        primitive.content.trim().toLongOrNull()?.let { return it }
    }
    return null
}

private fun JsonObject.boolValue(vararg keys: String): Boolean? {
    for (key in keys) {
        val primitive = this[key] as? JsonPrimitive ?: continue
        primitive.booleanOrNull?.let { return it }
        when (primitive.content.trim().lowercase()) {
            "true", "1" -> return true
            "false", "0" -> return false
        }
    }
    return null
}
