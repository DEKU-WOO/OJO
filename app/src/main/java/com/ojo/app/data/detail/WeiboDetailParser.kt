package com.ojo.app.data.detail

import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.db.model.nonVideoImageUrl
import com.ojo.app.data.db.model.upgradeSinaImageToLarge
import com.ojo.app.data.db.model.upgradeSinaImageToMw1024
import com.ojo.app.data.feed.WeiboFeedParser
import kotlinx.serialization.json.Json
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
        val createdAtRaw = obj.str("created_at")
        val createdAtMillis = parseCreatedAtMillis(createdAtRaw)
        val createdAtDisplay = formatCreatedAt(createdAtRaw)
        val rawSource = htmlToCommentPlainText(obj.str("source"))
        val regionSource = obj.str("region_name").removePrefix("发布于").trim()
        val source = rawSource.ifBlank { regionSource }
        val likesCount = obj.intValue("like_count", "like_counts", "attitudes_count") ?: 0
        val liked = obj.boolValue("liked") == true
        val totalReplyCount = obj.intValue("total_number", "comments_count") ?: 0

        val previewReplies = (obj["comments"] as? JsonArray)?.mapNotNull { childEl ->
            (childEl as? JsonObject)?.let { parseCommentObject(it) }
        }.orEmpty()

        val parsedImage = parseCommentImage(obj)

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
            createdAtMillis = createdAtMillis,
            createdAtDisplay = createdAtDisplay,
            source = source,
            likesCount = likesCount,
            liked = liked,
            totalReplyCount = totalReplyCount,
            previewReplies = previewReplies,
            picUrl = parsedImage.displayUrl,
            picLargeUrl = parsedImage.largeUrl,
            picFallbackUrls = parsedImage.fallbackUrls,
            picWidth = parsedImage.width,
            picHeight = parsedImage.height,
            replyToUserName = replyUserName,
        )
    }

    private data class ParsedCommentImage(
        val displayUrl: String = "",
        val largeUrl: String = "",
        val fallbackUrls: List<String> = emptyList(),
        val width: Int = 0,
        val height: Int = 0,
    )

    private val ACTIONLOG_PID_REGEX = Regex("""(?:pic_id|pid)\s*[:=]\s*"?([A-Za-z0-9]{16,40})"?""")
    private val ACTIONLOG_URL_REGEX = Regex("""https?://wx\d+\.sinaimg\.cn/[^"'\s,}]+""", RegexOption.IGNORE_CASE)
    private val COMMENT_JSON = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun parseCommentImage(obj: JsonObject): ParsedCommentImage {
        var picObj: JsonObject? = obj["pic"] as? JsonObject
        var fallbackPid = obj.str("pic_id", "pid")
        var width = 0
        var height = 0

        if (picObj != null) {
            if (fallbackPid.isBlank()) {
                fallbackPid = picObj.str("pid", "pic_id")
            }
            val geo = picObj["geo"] as? JsonObject
            width = geo?.intValue("width") ?: picObj.intValue("width") ?: 0
            height = geo?.intValue("height") ?: picObj.intValue("height") ?: 0
        }

        // 2) comment.pic_infos dictionary (desktop buildComments & mobile variants)
        if (picObj == null) {
            val picInfos = obj["pic_infos"] as? JsonObject
            if (picInfos != null) {
                val firstEntry = picInfos.entries.firstOrNull { it.value is JsonObject }
                if (firstEntry != null) {
                    picObj = firstEntry.value as JsonObject
                    if (fallbackPid.isBlank()) {
                        fallbackPid = picObj.str("pic_id", "pid").ifBlank { firstEntry.key.trim() }
                    }
                }
            }
        }

        // 3) comment.url_struct entries carrying pic_infos, pic_ids, or actionlog image payloads
        var actionlogImageUrl = ""
        if (picObj == null) {
            val urlStruct = obj["url_struct"] as? JsonArray
            if (urlStruct != null) {
                for (item in urlStruct) {
                    val structObj = item as? JsonObject ?: continue
                    val nestedPicInfos = structObj["pic_infos"] as? JsonObject
                    if (nestedPicInfos != null) {
                        val firstEntry = nestedPicInfos.entries.firstOrNull { it.value is JsonObject }
                        if (firstEntry != null) {
                            picObj = firstEntry.value as JsonObject
                            if (fallbackPid.isBlank()) {
                                fallbackPid = picObj.str("pic_id", "pid").ifBlank { firstEntry.key.trim() }
                            }
                            break
                        }
                    }
                    if (fallbackPid.isBlank()) {
                        val picIds = structObj["pic_ids"] as? JsonArray
                        val firstPid = (picIds?.firstOrNull() as? JsonPrimitive)?.content?.trim().orEmpty()
                        if (firstPid.isNotBlank() && firstPid != "null") {
                            fallbackPid = firstPid
                        }
                    }
                    val actionlogRaw = structObj["actionlog"]
                    val actionlogText = when (actionlogRaw) {
                        is JsonObject -> {
                            if (fallbackPid.isBlank()) {
                                fallbackPid = actionlogRaw.str("pic_id", "pid")
                            }
                            val directUrl = actionlogRaw.str("pic_url", "img_url", "url")
                            if (directUrl.isNotBlank() && nonVideoImageUrl(normalizeUrl(directUrl)).isNotBlank()) {
                                actionlogImageUrl = normalizeUrl(directUrl)
                            }
                            actionlogRaw.str("ext")
                        }
                        is JsonPrimitive -> actionlogRaw.content
                        else -> ""
                    }
                    if (actionlogText.isNotBlank()) {
                        if (fallbackPid.isBlank()) {
                            ACTIONLOG_PID_REGEX.find(actionlogText)?.groupValues?.getOrNull(1)?.let {
                                fallbackPid = it
                            }
                        }
                        if (actionlogImageUrl.isBlank()) {
                            ACTIONLOG_URL_REGEX.find(actionlogText)?.value?.let { found ->
                                val safe = nonVideoImageUrl(normalizeUrl(found))
                                if (safe.isNotBlank()) actionlogImageUrl = safe
                            }
                        }
                        if (fallbackPid.isBlank() && actionlogText.trimStart().startsWith("{")) {
                            runCatching {
                                val extObj = COMMENT_JSON.parseToJsonElement(actionlogText) as? JsonObject
                                extObj?.str("pic_id", "pid")?.takeIf { it.isNotBlank() }?.let { fallbackPid = it }
                            }
                        }
                    }
                    if (picObj != null || actionlogImageUrl.isNotBlank() || fallbackPid.isNotBlank()) {
                        break
                    }
                }
            }
        }

        // Also check top-level comment.pic_ids if still empty
        if (fallbackPid.isBlank()) {
            val topPicIds = obj["pic_ids"] as? JsonArray
            fallbackPid = (topPicIds?.firstOrNull() as? JsonPrimitive)?.content?.trim()
                ?.takeIf { it.isNotBlank() && it != "null" }
                .orEmpty()
        }

        val mw1024Obj = picObj?.get("mw1024") as? JsonObject
        val bmiddleObj = picObj?.get("bmiddle") as? JsonObject
        val largeObj = picObj?.get("large") as? JsonObject
        val originalObj = picObj?.get("original") as? JsonObject
        val mw2000Obj = picObj?.get("mw2000") as? JsonObject
        val thumbObj = picObj?.get("thumbnail") as? JsonObject

        if (picObj != null && (width <= 0 || height <= 0)) {
            val sizeSource = mw1024Obj ?: bmiddleObj ?: largeObj ?: originalObj ?: picObj
            width = sizeSource.intValue("width") ?: picObj.intValue("width") ?: width
            height = sizeSource.intValue("height") ?: picObj.intValue("height") ?: height
        }

        val rawMw1024 = nonVideoImageUrl(normalizeUrl(mw1024Obj?.str("url").orEmpty()))
        val rawBmiddle = nonVideoImageUrl(
            normalizeUrl(bmiddleObj?.str("url").orEmpty().ifBlank { picObj?.str("url").orEmpty() }),
        )
        val rawLarge = nonVideoImageUrl(
            normalizeUrl(
                largeObj?.str("url").orEmpty()
                    .ifBlank { originalObj?.str("url").orEmpty() }
                    .ifBlank { mw2000Obj?.str("url").orEmpty() },
            ),
        )
        val rawThumb = nonVideoImageUrl(normalizeUrl(thumbObj?.str("url").orEmpty()))
        val safeActionlog = nonVideoImageUrl(actionlogImageUrl)

        val pidClean = fallbackPid.trim().substringBefore('.')
        val pidMw1024 = if (pidClean.isNotBlank() && pidClean.matches(Regex("[A-Za-z0-9]{16,40}"))) {
            "https://wx1.sinaimg.cn/mw1024/$pidClean.jpg"
        } else {
            ""
        }
        val pidBmiddle = if (pidMw1024.isNotBlank()) "https://wx1.sinaimg.cn/bmiddle/$pidClean.jpg" else ""
        val pidLarge = if (pidMw1024.isNotBlank()) "https://wx1.sinaimg.cn/large/$pidClean.jpg" else ""

        // Build unified fallback chain: mw1024 -> bmiddle -> large (+ original/thumb tail)
        val candidates = buildList {
            fun addUnique(url: String) {
                val safe = nonVideoImageUrl(url)
                if (safe.isNotBlank() && safe !in this) add(safe)
            }
            val baseForMw = rawMw1024.ifBlank { rawBmiddle }.ifBlank { rawLarge }.ifBlank { safeActionlog }
            addUnique(rawMw1024)
            addUnique(upgradeSinaImageToMw1024(baseForMw))
            addUnique(pidMw1024)
            addUnique(rawBmiddle)
            addUnique(pidBmiddle)
            addUnique(rawLarge)
            addUnique(upgradeSinaImageToLarge(baseForMw))
            addUnique(pidLarge)
            addUnique(safeActionlog)
            addUnique(rawThumb)
        }

        if (candidates.isEmpty()) return ParsedCommentImage()

        val displayUrl = candidates.first()
        val largeUrl = nonVideoImageUrl(rawLarge)
            .ifBlank { pidLarge }
            .ifBlank { upgradeSinaImageToLarge(displayUrl) }
            .ifBlank { displayUrl }

        return ParsedCommentImage(
            displayUrl = displayUrl,
            largeUrl = largeUrl,
            fallbackUrls = candidates.drop(1),
            width = width.coerceAtLeast(0),
            height = height.coerceAtLeast(0),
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

    private fun parseCreatedAtMillis(raw: String): Long {
        if (raw.isBlank()) return 0L
        return runCatching {
            ZonedDateTime.parse(raw, WEIBO_CREATED_AT_FORMATTER).toInstant().toEpochMilli()
        }.getOrElse {
            WeiboFeedParser.parseCreatedAtMillis(raw)
        }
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
