package com.ojo.app.data.message

import com.ojo.app.data.db.model.nonVideoImageUrl
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import org.jsoup.Jsoup
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Defensive parser for Weibo mobile message center & direct message JSON payloads.
 *
 * Weibo frequently returns `{"ok":0,"data":false}` (boolean instead of array) when a category
 * is empty or has no more pages. Every parser method inspects [JsonElement] explicitly before
 * casting so empty responses always degrade smoothly to empty lists without throwing.
 */
object WeiboMessageParser {

    private const val DEFAULT_PAGE_SIZE = 10

    private val WEIBO_DATE_PATTERNS = listOf(
        DateTimeFormatter.ofPattern("EEE MMM dd HH:mm:ss Z yyyy", Locale.ENGLISH),
        DateTimeFormatter.ofPattern("EEE MMM dd HH:mm:ss z yyyy", Locale.ENGLISH),
    )
    private val SQL_DATETIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    private val DISPLAY_SAME_DAY = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())
    private val DISPLAY_MONTH_DAY = DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault())
    private val DISPLAY_FULL_DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneId.systemDefault())

    private val SCHEME_UID_REGEX = Regex("""[?&]uid=(\d+)""")
    private val MM_DD_REGEX = Regex("""^(\d{1,2})-(\d{1,2})$""")
    private val MM_DD_TIME_REGEX = Regex("""^(\d{1,2})-(\d{1,2})\s+(\d{1,2}):(\d{2})$""")
    private val HH_MM_REGEX = Regex("""^(\d{1,2}):(\d{2})$""")
    private val MIN_AGO_REGEX = Regex("""^(\d+)\s*分钟前$""")
    private val HOUR_AGO_REGEX = Regex("""^(\d+)\s*小时前$""")
    private val AGGREGATE_COUNT_REGEX = Regex("""等\s*(\d+)\s*人""")

    fun isExplicitEmptyResponse(root: JsonElement): Boolean {
        val obj = root as? JsonObject ?: return false
        val data = obj["data"] ?: return true
        return when (data) {
            is JsonNull -> true
            is JsonPrimitive -> !data.isString && (data.booleanOrNull == false || data.intOrNull == 0)
            is JsonArray -> data.isEmpty()
            is JsonObject -> {
                val arr = (data["list"] as? JsonArray)
                    ?: (data["data"] as? JsonArray)
                    ?: (data["msgs"] as? JsonArray)
                arr != null && arr.isEmpty()
            }
        }
    }

    /**
     * Safely extracts list array from polymorphic Weibo `data` shapes:
     * - `data: [...]`
     * - `data: { list: [...] }`
     * - `data: { data: [...] }`
     * - `data: { msgs: [...] }`
     * - `data: false / null` -> `(null, isExplicitEmpty = true)`
     */
    private fun extractListArray(root: JsonElement): Pair<JsonArray?, Boolean> {
        val rootObj = root as? JsonObject ?: return null to false
        val rawData = rootObj["data"] ?: return null to true
        return when (rawData) {
            is JsonArray -> rawData to rawData.isEmpty()
            is JsonNull -> null to true
            is JsonPrimitive -> {
                if (!rawData.isString) {
                    null to true
                } else {
                    null to false
                }
            }
            is JsonObject -> {
                val nested = (rawData["list"] as? JsonArray)
                    ?: (rawData["data"] as? JsonArray)
                    ?: (rawData["msgs"] as? JsonArray)
                if (nested != null) {
                    nested to nested.isEmpty()
                } else {
                    null to true
                }
            }
        }
    }

    // ------------------------------------------------------------------ 1. Received Comments

    fun parseComments(root: JsonElement, page: Int): MessagePageResult<MessageNotificationItem> {
        val rootObj = root as? JsonObject
            ?: return MessagePageResult(emptyList(), hasMore = false, nextPage = page)
        val (array, explicitEmpty) = extractListArray(root)
        if (array == null) {
            return MessagePageResult(
                items = emptyList(),
                hasMore = false,
                nextPage = page,
                isExplicitEmpty = explicitEmpty,
            )
        }

        val items = array.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            parseCommentItem(obj)
        }
        val hasMore = resolveHasMore(rootObj, array.size, page)
        return MessagePageResult(
            items = items,
            hasMore = hasMore,
            nextPage = if (hasMore) page + 1 else page,
            isExplicitEmpty = items.isEmpty() && explicitEmpty,
        )
    }

    private fun parseCommentItem(obj: JsonObject): MessageNotificationItem? {
        val userObj = obj["user"] as? JsonObject
        val statusObj = obj["status"] as? JsonObject
        val replyCommentObj = obj["reply_comment"] as? JsonObject
        val commentId = obj.str("idstr", "id")
        val cleanedText = stripHtml(obj.str("text"))
        if (commentId.isBlank() && cleanedText.isBlank() && statusObj == null) return null

        val createdAtRaw = obj.str("created_at")
        val createdAtMillis = parseFlexibleTimeMillis(createdAtRaw)
        val actor = parseActor(userObj)
        val replyText = replyCommentObj?.let { rc ->
            val rcUser = (rc["user"] as? JsonObject)?.str("screen_name", "name").orEmpty()
            val rcBody = stripHtml(rc.str("text"))
            when {
                rcUser.isNotBlank() && rcBody.isNotBlank() -> "回复 @$rcUser：$rcBody"
                rcBody.isNotBlank() -> "回复：$rcBody"
                else -> ""
            }
        }.orEmpty()
        val contextText = when {
            replyCommentObj != null -> "回复了你的评论"
            statusObj != null -> "评论了你的微博"
            else -> "评论了你"
        }
        val summary = statusObj?.let { parsePostSummary(it) }
        val stableId = if (commentId.isNotBlank()) {
            "cmt_$commentId"
        } else {
            "cmt_${actor.uid}_${createdAtMillis}_${cleanedText.hashCode()}"
        }

        return MessageNotificationItem(
            id = stableId,
            category = MessageCategory.COMMENT,
            actor = actor,
            contentText = cleanedText.ifBlank { "[图片或表情评论]" },
            contextText = contextText,
            replyContext = replyText,
            createdAtMillis = createdAtMillis,
            createdAtDisplay = formatRelativeTime(createdAtMillis, createdAtRaw),
            targetPost = summary,
            ownPostId = summary?.postId.orEmpty(),
            targetCommentId = commentId,
        )
    }

    // ------------------------------------------------------------------ 2. Received Likes

    fun parseLikes(root: JsonElement, page: Int): MessagePageResult<MessageNotificationItem> {
        val rootObj = root as? JsonObject
            ?: return MessagePageResult(emptyList(), hasMore = false, nextPage = page)
        val (array, explicitEmpty) = extractListArray(root)
        if (array == null) {
            return MessagePageResult(
                items = emptyList(),
                hasMore = false,
                nextPage = page,
                isExplicitEmpty = explicitEmpty,
            )
        }

        val items = array.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            parseLikeItem(obj)
        }
        val hasMore = resolveHasMore(rootObj, array.size, page)
        return MessagePageResult(
            items = items,
            hasMore = hasMore,
            nextPage = if (hasMore) page + 1 else page,
            isExplicitEmpty = items.isEmpty() && explicitEmpty,
        )
    }

    private fun parseLikeItem(obj: JsonObject): MessageNotificationItem? {
        val statusObj = obj["status"] as? JsonObject
        val commentObj = obj["comment"] as? JsonObject
        val userObj = (obj["user"] as? JsonObject)
            ?: ((obj["user_list"] as? JsonArray)?.firstOrNull() as? JsonObject)
            ?: ((obj["users"] as? JsonArray)?.firstOrNull() as? JsonObject)

        val rawText = stripHtml(obj.str("text", "title"))
        val aggregateCount = obj.int("count", "attitudes_count", "total_count", "num")
            ?: (obj["user_list"] as? JsonArray)?.size
            ?: (obj["users"] as? JsonArray)?.size
            ?: AGGREGATE_COUNT_REGEX.find(rawText)?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?: 1

        val commentText = commentObj?.let { c ->
            if (c.str("deleted") == "1") "" else stripHtml(c.str("text"))
        }.orEmpty()
        val summary = statusObj?.let { parsePostSummary(it) }
        val actor = parseActor(userObj, fallbackName = rawText.substringBefore("等").trim().ifBlank { "微博用户" })

        val contextText = when {
            aggregateCount > 1 && commentObj != null -> "等 $aggregateCount 人赞了你的评论"
            aggregateCount > 1 -> "等 $aggregateCount 人赞了你的微博"
            commentObj != null && commentText.isNotBlank() -> "赞了你的评论"
            else -> "赞了你的微博"
        }
        val displayBody = when {
            commentText.isNotBlank() -> commentText
            rawText.isNotBlank() && !rawText.contains("赞了") -> rawText
            else -> ""
        }

        val createdAtRaw = obj.str("created_at")
        val createdAtMillis = parseFlexibleTimeMillis(createdAtRaw)
        val rawId = obj.str("idStr", "idstr", "id")
        val stableId = if (rawId.isNotBlank()) {
            "like_${rawId}_${aggregateCount}"
        } else {
            "like_${actor.uid}_${summary?.postId.orEmpty()}_${aggregateCount}_$createdAtMillis"
        }

        return MessageNotificationItem(
            id = stableId,
            category = MessageCategory.LIKE,
            actor = actor,
            contentText = displayBody,
            contextText = contextText,
            createdAtMillis = createdAtMillis,
            createdAtDisplay = formatRelativeTime(createdAtMillis, createdAtRaw),
            targetPost = summary,
            ownPostId = summary?.postId.orEmpty(),
            targetCommentId = commentObj?.str("idstr", "id").orEmpty(),
            likeCount = aggregateCount.coerceAtLeast(1),
        )
    }

    // ------------------------------------------------------------------ 3. DM Conversations

    fun parseConversations(root: JsonElement, page: Int): MessagePageResult<DirectMessageConversation> {
        val rootObj = root as? JsonObject
            ?: return MessagePageResult(emptyList(), hasMore = false, nextPage = page)
        val (array, explicitEmpty) = extractListArray(root)
        if (array == null) {
            return MessagePageResult(
                items = emptyList(),
                hasMore = false,
                nextPage = page,
                isExplicitEmpty = explicitEmpty,
            )
        }

        val items = array.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            parseConversationItem(obj)
        }
        // `m.weibo.cn/message/msglist` typically returns all recent conversations in one shot
        val hasMore = false
        return MessagePageResult(
            items = items,
            hasMore = hasMore,
            nextPage = page,
            isExplicitEmpty = items.isEmpty() && explicitEmpty,
        )
    }

    private fun parseConversationItem(obj: JsonObject): DirectMessageConversation? {
        val userObj = obj["user"] as? JsonObject
        val scheme = obj.str("scheme")
        val peerUid = userObj?.str("idstr", "id").orEmpty()
            .ifBlank { SCHEME_UID_REGEX.find(scheme)?.groupValues?.getOrNull(1).orEmpty() }
        if (peerUid.isBlank()) return null

        val actor = parseActor(userObj)
        val lastMsgObj = obj["last_msg"] as? JsonObject
        val lastMsgId = obj.str("mid", "idstr", "id", "msg_id", "last_msg_id")
            .ifBlank { lastMsgObj?.str("mid", "idstr", "id").orEmpty() }
        val lastMsg = stripHtml(obj.str("text"))
            .ifBlank { lastMsgObj?.let { stripHtml(it.str("text")) }.orEmpty() }
            .ifBlank { "[多媒体消息]" }
        val createdAtRaw = obj.str("created_at")
            .ifBlank { lastMsgObj?.str("created_at").orEmpty() }
        // STRICT: NEVER fall back to System.currentTimeMillis() for msglist anchors!
        val updatedAtMillis = parseAbsoluteServerTimeMillisOrZero(createdAtRaw)
        val displayTime = if (updatedAtMillis > 0L) {
            formatRelativeTime(updatedAtMillis, createdAtRaw)
        } else {
            createdAtRaw.trim()
        }
        val unread = obj.int("unread", "unread_count") ?: 0

        return DirectMessageConversation(
            peerUid = peerUid,
            peerName = actor.screenName,
            peerAvatarUrl = actor.avatarUrl,
            peerVerified = actor.verified,
            lastMessageText = lastMsg,
            lastMessageId = lastMsgId,
            updatedAtMillis = updatedAtMillis,
            updatedAtDisplay = displayTime,
            unreadCount = unread.coerceAtLeast(0),
        )
    }

    // ------------------------------------------------------------------ 4. @Mentions

    fun parseMentions(root: JsonElement, page: Int): MessagePageResult<MessageNotificationItem> {
        val rootObj = root as? JsonObject
            ?: return MessagePageResult(emptyList(), hasMore = false, nextPage = page)
        val (array, explicitEmpty) = extractListArray(root)
        if (array == null) {
            return MessagePageResult(
                items = emptyList(),
                hasMore = false,
                nextPage = page,
                isExplicitEmpty = explicitEmpty,
            )
        }

        val items = array.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            parseMentionItem(obj)
        }
        val hasMore = resolveHasMore(rootObj, array.size, page)
        return MessagePageResult(
            items = items,
            hasMore = hasMore,
            nextPage = if (hasMore) page + 1 else page,
            isExplicitEmpty = items.isEmpty() && explicitEmpty,
        )
    }

    private fun parseMentionItem(obj: JsonObject): MessageNotificationItem? {
        val userObj = obj["user"] as? JsonObject
        val retweetedObj = obj["retweeted_status"] as? JsonObject
        val nestedStatus = obj["status"] as? JsonObject
        val idStr = obj.str("idstr", "id", "mid")
        val cleanedText = stripHtml(obj.str("text"))
        if (idStr.isBlank() && cleanedText.isBlank() && nestedStatus == null && retweetedObj == null) {
            return null
        }

        val actor = parseActor(userObj)
        val createdAtRaw = obj.str("created_at")
        val createdAtMillis = parseFlexibleTimeMillis(createdAtRaw)

        val nestedStatusId = nestedStatus?.str("idstr", "id", "mid").orEmpty()
        val hasDistinctParentStatus = nestedStatus != null &&
            (idStr.isBlank() || nestedStatusId != idStr)

        // 3 mutually exclusive cases:
        // 1. Repost mentioning me (`retweeted_status` present) -> show original post in reference box
        // 2. Comment mentioning me (distinct `status` present) -> show parent post in reference box
        // 3. Original post directly mentioning me -> NO duplicate reference box (`targetPost = null`)
        val targetSummary: MessagePostSummary?
        val ownPostId: String
        val contextText: String
        val isMentionComment: Boolean
        when {
            retweetedObj != null -> {
                targetSummary = parsePostSummary(retweetedObj)
                ownPostId = idStr
                contextText = "转发并 @ 了你"
                isMentionComment = false
            }
            hasDistinctParentStatus -> {
                targetSummary = nestedStatus?.let { parsePostSummary(it) }
                ownPostId = targetSummary?.postId.orEmpty()
                contextText = "在评论中 @ 了你"
                isMentionComment = true
            }
            else -> {
                targetSummary = null
                ownPostId = idStr
                contextText = "在微博中 @ 了你"
                isMentionComment = false
            }
        }

        val stableId = if (idStr.isNotBlank()) {
            "at_$idStr"
        } else {
            "at_${actor.uid}_${createdAtMillis}_${cleanedText.hashCode()}"
        }

        return MessageNotificationItem(
            id = stableId,
            category = MessageCategory.MENTION,
            actor = actor,
            contentText = cleanedText.ifBlank { "提到了你" },
            contextText = contextText,
            createdAtMillis = createdAtMillis,
            createdAtDisplay = formatRelativeTime(createdAtMillis, createdAtRaw),
            targetPost = targetSummary,
            ownPostId = ownPostId,
            targetCommentId = if (isMentionComment) idStr else "",
        )
    }

    // ------------------------------------------------------------------ 5. Direct Message History & Send

    fun parseChatHistory(
        root: JsonElement,
        selfUid: String,
        requestedCount: Int = 20,
    ): ChatHistoryResult {
        val rootObj = root as? JsonObject
            ?: return ChatHistoryResult(emptyList(), oldestSinceId = null, hasMore = false, peerTitle = "")
        val dataObj = rootObj["data"] as? JsonObject
        if (dataObj == null) {
            return ChatHistoryResult(
                messages = emptyList(),
                oldestSinceId = null,
                hasMore = false,
                peerTitle = "",
                isExplicitEmpty = isExplicitEmptyResponse(root),
            )
        }

        val msgsArr = dataObj["msgs"] as? JsonArray ?: JsonArray(emptyList())
        val usersMap = dataObj["users"] as? JsonObject
        val peerTitle = dataObj.str("title")
        val parsed = msgsArr.mapNotNull { el ->
            (el as? JsonObject)?.let { parseSingleChatMessage(it, selfUid, usersMap) }
        }
        // Sort oldest -> newest so chat renders naturally top-to-bottom
        val sorted = parsed.sortedWith(
            compareBy<DirectMessageItem> { it.createdAtMillis }
                .thenBy { it.id.toLongOrNull() ?: 0L },
        )
        val oldestId = sorted.firstOrNull { it.id.isNotBlank() && !it.id.startsWith("local_") }?.id
            ?: msgsArr.firstOrNull()?.let { (it as? JsonObject)?.str("id", "idstr") }?.takeIf { it.isNotBlank() }

        return ChatHistoryResult(
            messages = sorted,
            oldestSinceId = oldestId,
            hasMore = msgsArr.size >= (requestedCount / 2).coerceAtLeast(5) && !oldestId.isNullOrBlank(),
            peerTitle = peerTitle,
            isExplicitEmpty = sorted.isEmpty(),
        )
    }

    fun parseSentChatMessage(
        root: JsonObject,
        selfUid: String,
        fallbackText: String,
    ): DirectMessageItem {
        val dataObj = root["data"] as? JsonObject
        val echoed = (dataObj?.get("msgs") as? JsonArray)?.firstOrNull() as? JsonObject
            ?: (dataObj?.get("msg") as? JsonObject)
            ?: dataObj?.takeIf { it.str("id", "idstr").isNotBlank() && it["text"] != null }
        if (echoed != null) {
            val parsed = parseSingleChatMessage(echoed, selfUid, dataObj?.get("users") as? JsonObject)
            if (parsed != null) return parsed.copy(isOutgoing = true)
        }
        val now = System.currentTimeMillis()
        return DirectMessageItem(
            id = "local_$now",
            senderUid = selfUid,
            senderName = "我",
            text = fallbackText,
            createdAtMillis = now,
            isOutgoing = true,
        )
    }

    private fun parseSingleChatMessage(
        obj: JsonObject,
        selfUid: String,
        usersMap: JsonObject?,
    ): DirectMessageItem? {
        val id = obj.str("idstr", "id")
        val text = stripHtml(obj.str("text"))
        val senderId = obj.str("sender_id", "from_uid")
        val senderName = obj.str("sender_screen_name")
            .ifBlank { (usersMap?.get(senderId) as? JsonObject)?.str("screen_name").orEmpty() }
        val imageUrl = extractChatImageUrl(obj)

        if (id.isBlank() && text.isBlank() && imageUrl.isBlank()) return null

        val createdAtMillis = parseFlexibleTimeMillis(obj.str("created_at"))
        val isOutgoing = selfUid.isNotBlank() && senderId == selfUid
        val displayText = when {
            text.isNotBlank() -> text
            imageUrl.isNotBlank() -> ""
            else -> "[暂不支持的消息类型]"
        }

        return DirectMessageItem(
            id = id.ifBlank { "local_${createdAtMillis}_${displayText.hashCode()}" },
            senderUid = senderId,
            senderName = senderName,
            text = displayText,
            imageUrl = imageUrl,
            createdAtMillis = createdAtMillis,
            isOutgoing = isOutgoing,
        )
    }

    private fun extractChatImageUrl(obj: JsonObject): String {
        val directCandidates = listOf(
            obj.str("media_url"),
            obj.str("pic_url"),
            obj.str("thumbnail_pic"),
            (obj["pic"] as? JsonObject)?.str("url", "large", "middle", "small").orEmpty(),
            (obj["pic_info"] as? JsonObject)?.str("url", "bmiddle_pic", "thumbnail_pic").orEmpty(),
            ((obj["pics"] as? JsonArray)?.firstOrNull() as? JsonObject)?.str("url", "thumbnail_pic").orEmpty(),
        )
        for (raw in directCandidates) {
            val normalized = nonVideoImageUrl(normalizeMediaUrl(raw))
            if (normalized.isNotBlank()) return normalized
        }
        return ""
    }

    // ------------------------------------------------------------------ Shared helpers

    private fun parseActor(userObj: JsonObject?, fallbackName: String = "微博用户"): MessageActor {
        if (userObj == null) {
            return MessageActor(uid = "", screenName = fallbackName, avatarUrl = "", verified = false)
        }
        val uid = userObj.str("idstr", "id")
        val name = userObj.str("screen_name", "name").ifBlank { fallbackName }
        val avatar = normalizeMediaUrl(
            userObj.str("avatar_large", "profile_image_url", "avatar_hd"),
        )
        val verified = userObj.bool("verified") == true
        return MessageActor(uid = uid, screenName = name, avatarUrl = avatar, verified = verified)
    }

    private val DELETED_HELP_TAIL_REGEX = Regex("""[。\s]*(?:查看帮助[：:]?\s*)?网页链接\s*$""")
    private val DELETED_HELP_INLINE_REGEX = Regex("""查看帮助[：:]?\s*网页链接""")

    private fun parsePostSummary(statusObj: JsonObject): MessagePostSummary? {
        val rawPostId = statusObj.str("idstr", "id", "mid")
        val userObj = statusObj["user"] as? JsonObject
        val authorName = userObj?.str("screen_name", "name").orEmpty()
        val rawSnippet = stripHtml(statusObj.str("text"))
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (rawPostId.isBlank() && rawSnippet.isBlank()) return null

        val (cleanedSnippet, isDeleted) = cleanPostSnippetAndDetectDeleted(
            rawSnippet = rawSnippet,
            postId = rawPostId,
            explicitDeleted = statusObj.bool("deleted") == true || statusObj.int("deleted") == 1,
        )
        val thumb = if (isDeleted) "" else extractFirstPostThumbnail(statusObj)
        return MessagePostSummary(
            postId = if (isDeleted) "" else rawPostId,
            authorName = if (isDeleted && authorName.isBlank()) "" else authorName,
            textSnippet = cleanedSnippet.ifBlank {
                if (isDeleted) "原微博已删除或不可见" else "查看原微博"
            },
            thumbnailUrl = thumb,
            isDeletedOrInvisible = isDeleted,
        )
    }

    private fun cleanPostSnippetAndDetectDeleted(
        rawSnippet: String,
        postId: String,
        explicitDeleted: Boolean,
    ): Pair<String, Boolean> {
        var cleaned = rawSnippet
            .replace(DELETED_HELP_INLINE_REGEX, "")
            .replace(DELETED_HELP_TAIL_REGEX, "")
            .trim()
            .trimEnd('。', ' ')
        val hitKeyword = cleaned.contains("此微博已被删除") ||
            cleaned.contains("此微博已不可见") ||
            cleaned.contains("原微博已不可见") ||
            cleaned.contains("原微博已被删除") ||
            cleaned.contains("该微博已不可见") ||
            cleaned.contains("该微博已被删除") ||
            cleaned.contains("微博已被作者删除") ||
            cleaned.contains("抱歉，此微博")
        val isDeleted = explicitDeleted || hitKeyword || postId.isBlank()
        if (cleaned.isNotBlank() && hitKeyword && !cleaned.endsWith("。")) {
            cleaned = cleaned.trimEnd(':', '：')
        }
        return cleaned.take(80) to isDeleted
    }

    private fun extractFirstPostThumbnail(statusObj: JsonObject): String {
        val directCandidates = mutableListOf(
            statusObj.str("thumbnail_pic"),
            statusObj.str("bmiddle_pic"),
            statusObj.str("original_pic"),
        )
        val pics = statusObj["pics"] as? JsonArray
        val firstPic = pics?.firstOrNull() as? JsonObject
        if (firstPic != null) {
            directCandidates += firstPic.str("url")
            directCandidates += (firstPic["large"] as? JsonObject)?.str("url").orEmpty()
        }
        val picInfo = (statusObj["pic_infos"] as? JsonObject)?.values?.firstOrNull() as? JsonObject
        if (picInfo != null) {
            directCandidates += (picInfo["bmiddle"] as? JsonObject)?.str("url").orEmpty()
            directCandidates += (picInfo["thumbnail"] as? JsonObject)?.str("url").orEmpty()
            directCandidates += (picInfo["large"] as? JsonObject)?.str("url").orEmpty()
        }
        val pagePic = ((statusObj["page_info"] as? JsonObject)?.get("page_pic") as? JsonObject)?.str("url")
        if (!pagePic.isNullOrBlank()) {
            directCandidates += pagePic
        }
        for (raw in directCandidates) {
            val clean = nonVideoImageUrl(normalizeMediaUrl(raw))
            if (clean.isNotBlank()) return clean
        }
        return ""
    }

    private fun resolveHasMore(rootObj: JsonObject, pageSizeReturned: Int, page: Int): Boolean {
        val total = rootObj.int("total_number", "total")
            ?: (rootObj["data"] as? JsonObject)?.int("total_number", "total")
        return when {
            total != null && total >= 0 -> page * DEFAULT_PAGE_SIZE < total && pageSizeReturned > 0
            else -> pageSizeReturned >= DEFAULT_PAGE_SIZE
        }
    }

    private fun stripHtml(raw: String): String {
        if (raw.isBlank()) return ""
        return runCatching {
            Jsoup.parseBodyFragment(raw)
                .apply {
                    select("br").append("\\n")
                }
                .text()
                .replace("\\n", "\n")
                .trim()
        }.getOrElse {
            raw.replace(Regex("""<[^>]+>"""), "").trim()
        }
    }

    private fun normalizeMediaUrl(raw: String): String {
        val trimmed = raw.trim()
        return when {
            trimmed.isBlank() -> ""
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("http://") -> trimmed.replaceFirst("http://", "https://")
            else -> trimmed
        }
    }

    /**
     * Strictly parses absolute server timestamps ONLY.
     * Returns `0L` when the string is blank, relative (e.g. "刚刚" / "5分钟前"), or unparseable —
     * NEVER falls back to `System.currentTimeMillis()`.
     */
    fun parseAbsoluteServerTimeMillisOrZero(raw: String): Long {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return 0L
        trimmed.toLongOrNull()?.let { v ->
            return when {
                v <= 0L -> 0L
                v < 1_000_000_000_000L -> v * 1000L
                else -> v
            }
        }
        for (fmt in WEIBO_DATE_PATTERNS) {
            runCatching { return ZonedDateTime.parse(trimmed, fmt).toInstant().toEpochMilli() }
        }
        runCatching {
            return LocalDateTime.parse(trimmed, SQL_DATETIME_FORMATTER)
                .atZone(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
        }
        return 0L
    }

    fun parseFlexibleTimeMillis(raw: String): Long {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return System.currentTimeMillis()
        trimmed.toLongOrNull()?.let { v ->
            return if (v < 1_000_000_000_000L) v * 1000L else v
        }
        if (trimmed == "刚刚") return System.currentTimeMillis()
        MIN_AGO_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let { mins ->
            return System.currentTimeMillis() - mins * 60_000L
        }
        HOUR_AGO_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let { hours ->
            return System.currentTimeMillis() - hours * 3_600_000L
        }
        if (trimmed.startsWith("昨天")) {
            val timePart = trimmed.removePrefix("昨天").trim()
            val match = HH_MM_REGEX.find(timePart)
            if (match != null) {
                val h = match.groupValues[1].toIntOrNull() ?: 12
                val m = match.groupValues[2].toIntOrNull() ?: 0
                return LocalDate.now().minusDays(1)
                    .atTime(LocalTime.of(h.coerceIn(0, 23), m.coerceIn(0, 59)))
                    .atZone(ZoneId.systemDefault())
                    .toInstant()
                    .toEpochMilli()
            }
        }
        for (fmt in WEIBO_DATE_PATTERNS) {
            runCatching { return ZonedDateTime.parse(trimmed, fmt).toInstant().toEpochMilli() }
        }
        runCatching {
            return LocalDateTime.parse(trimmed, SQL_DATETIME_FORMATTER)
                .atZone(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
        }
        MM_DD_TIME_REGEX.find(trimmed)?.let { m ->
            val month = m.groupValues[1].toIntOrNull() ?: return@let
            val day = m.groupValues[2].toIntOrNull() ?: return@let
            val hour = m.groupValues[3].toIntOrNull() ?: return@let
            val min = m.groupValues[4].toIntOrNull() ?: return@let
            runCatching {
                return LocalDate.now().withMonth(month).withDayOfMonth(day)
                    .atTime(hour.coerceIn(0, 23), min.coerceIn(0, 59))
                    .atZone(ZoneId.systemDefault())
                    .toInstant()
                    .toEpochMilli()
            }
        }
        MM_DD_REGEX.find(trimmed)?.let { m ->
            val month = m.groupValues[1].toIntOrNull() ?: return@let
            val day = m.groupValues[2].toIntOrNull() ?: return@let
            runCatching {
                return LocalDate.now().withMonth(month).withDayOfMonth(day)
                    .atTime(12, 0)
                    .atZone(ZoneId.systemDefault())
                    .toInstant()
                    .toEpochMilli()
            }
        }
        HH_MM_REGEX.find(trimmed)?.let { m ->
            val hour = m.groupValues[1].toIntOrNull() ?: return@let
            val min = m.groupValues[2].toIntOrNull() ?: return@let
            runCatching {
                return LocalDate.now()
                    .atTime(hour.coerceIn(0, 23), min.coerceIn(0, 59))
                    .atZone(ZoneId.systemDefault())
                    .toInstant()
                    .toEpochMilli()
            }
        }
        return System.currentTimeMillis()
    }

    fun formatRelativeTime(timestampMillis: Long, rawFallback: String = ""): String {
        if (timestampMillis <= 0L) return rawFallback
        val now = System.currentTimeMillis()
        val diffMs = (now - timestampMillis).coerceAtLeast(0L)
        return when {
            diffMs < 60_000L -> "刚刚"
            diffMs < 3_600_000L -> "${diffMs / 60_000L} 分钟前"
            diffMs < 86_400_000L -> {
                val targetDate = Instant.ofEpochMilli(timestampMillis).atZone(ZoneId.systemDefault()).toLocalDate()
                val today = LocalDate.now()
                if (targetDate == today) {
                    DISPLAY_SAME_DAY.format(Instant.ofEpochMilli(timestampMillis))
                } else {
                    "昨天 ${DISPLAY_SAME_DAY.format(Instant.ofEpochMilli(timestampMillis))}"
                }
            }
            Instant.ofEpochMilli(timestampMillis).atZone(ZoneId.systemDefault()).year == LocalDate.now().year -> {
                DISPLAY_MONTH_DAY.format(Instant.ofEpochMilli(timestampMillis))
            }
            else -> DISPLAY_FULL_DATE.format(Instant.ofEpochMilli(timestampMillis))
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

    private fun JsonObject.int(vararg keys: String): Int? {
        for (key in keys) {
            val primitive = this[key] as? JsonPrimitive ?: continue
            primitive.intOrNull?.let { return it }
            primitive.content.trim().toIntOrNull()?.let { return it }
        }
        return null
    }

    private fun JsonObject.bool(vararg keys: String): Boolean? {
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
}
