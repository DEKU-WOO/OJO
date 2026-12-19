package com.ojo.app.data.profile

import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.feed.WeiboFeedParser
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

object WeiboProfileParser {

    private val WEIBO_CREATED_AT_FORMATTER = DateTimeFormatter.ofPattern(
        "EEE MMM dd HH:mm:ss Z yyyy",
        Locale.ENGLISH,
    )
    private val DATE_ONLY_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd")
        .withZone(ZoneId.systemDefault())

    fun parseDesktopProfileInfo(
        root: JsonElement,
        fallbackUid: String,
    ): UserProfileDetail? {
        val rootObj = root as? JsonObject ?: return null
        val dataObj = rootObj["data"] as? JsonObject ?: return null
        val userObj = dataObj["user"] as? JsonObject ?: return null
        return parseUserObject(userObj, fallbackUid)
    }

    fun mergeDesktopProfileDetail(
        root: JsonElement,
        base: UserProfileDetail,
    ): UserProfileDetail {
        val rootObj = root as? JsonObject ?: return base
        val dataObj = rootObj["data"] as? JsonObject ?: return base

        val rawGender = dataObj.str("gender")
        val gender = when (rawGender.lowercase(Locale.US)) {
            "m", "male", "男" -> "男"
            "f", "female", "女" -> "女"
            else -> base.gender
        }
        val birthday = dataObj.str("birthday").ifBlank { base.birthday }
        val location = dataObj.str("location").ifBlank { base.location }
        val ipLocation = dataObj.str("ip_location")
            .removePrefix("IP属地：")
            .removePrefix("IP属地:")
            .trim()
            .ifBlank { base.ipLocation }

        val createdAtRaw = dataObj.str("created_at")
        val createdAt = formatRegisterDate(createdAtRaw).ifBlank { base.createdAt }

        val education = extractEducation(dataObj).ifBlank { base.education }
        val company = extractCompany(dataObj).ifBlank { base.company }
        val sunshineCredit = extractSunshineCredit(dataObj).ifBlank { base.sunshineCredit }

        val description = dataObj.str("description").ifBlank { base.description }
        val verifiedReason = dataObj.str("verified_reason").ifBlank { base.verifiedReason }

        // Some accounts expose follow_me / following or extended label list in detail.desc_text
        val labelIp = if (ipLocation.isBlank()) {
            (dataObj["label_desc"] as? JsonArray)
                ?.mapNotNull { (it as? JsonObject)?.str("name") }
                ?.firstOrNull { it.contains("IP") }
                ?.removePrefix("IP属地：")
                ?.removePrefix("IP属地:")
                ?.trim()
                .orEmpty()
        } else {
            ""
        }

        return base.copy(
            gender = gender,
            birthday = birthday,
            location = location,
            ipLocation = ipLocation.ifBlank { labelIp },
            createdAt = createdAt,
            education = education,
            company = company,
            sunshineCredit = sunshineCredit,
            description = description,
            verifiedReason = verifiedReason,
        )
    }

    fun parseMobileProfile(
        root: JsonElement,
        fallbackUid: String,
    ): UserProfileDetail? {
        val rootObj = root as? JsonObject ?: return null
        val dataObj = rootObj["data"] as? JsonObject ?: return null
        val userObj = dataObj["userInfo"] as? JsonObject ?: return null
        return parseUserObject(userObj, fallbackUid)
    }

    fun parseDesktopTimeline(
        root: JsonElement,
        groupId: String,
        currentPage: Int,
        tab: ProfileTimelineTab,
    ): ProfileTimelinePageResult {
        val rootObj = root as? JsonObject
            ?: return ProfileTimelinePageResult(emptyList(), currentPage, false)
        val dataObj = rootObj["data"] as? JsonObject
            ?: return ProfileTimelinePageResult(emptyList(), currentPage, false)
        val list = dataObj["list"] as? JsonArray ?: JsonArray(emptyList())
        val parsedPosts = list.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            WeiboFeedParser.parsePost(obj, groupId)
        }
        val filtered = filterForTab(parsedPosts, tab)
        val total = dataObj.longValue("total") ?: 0L
        val sinceId = dataObj.str("since_id")
        val hasMore = list.isNotEmpty() && (
            sinceId.isNotBlank() && sinceId != "0" ||
                (total > 0L && (currentPage * 20L) < total) ||
                list.size >= 15
            )
        return ProfileTimelinePageResult(
            posts = filtered.distinctBy { it.id },
            nextPage = currentPage + 1,
            hasMore = hasMore,
        )
    }

    fun parseMobileTimeline(
        root: JsonElement,
        groupId: String,
        currentPage: Int,
        tab: ProfileTimelineTab,
    ): ProfileTimelinePageResult {
        val parsed = WeiboFeedParser.parseFeedPage(root, groupId)
        val filtered = filterForTab(parsed.posts, tab)
        return ProfileTimelinePageResult(
            posts = filtered.distinctBy { it.id },
            nextPage = currentPage + 1,
            hasMore = parsed.posts.isNotEmpty() && (parsed.hasMore || parsed.posts.size >= 8),
        )
    }

    private fun filterForTab(
        posts: List<PostEntity>,
        tab: ProfileTimelineTab,
    ): List<PostEntity> = when (tab) {
        ProfileTimelineTab.ALL -> posts
        ProfileTimelineTab.ORIGINAL -> posts.filter { it.retweetedJson.isNullOrBlank() }
        ProfileTimelineTab.MEDIA -> posts.filter { post ->
            val hasMedia = post.mediaJson.isNotBlank() && post.mediaJson != "[]"
            val hasRetweetMedia = post.retweetedJson?.contains("\"bmiddleUrl\"") == true ||
                post.retweetedJson?.contains("\"videoVariants\"") == true ||
                post.retweetedJson?.contains("\"thumbnailUrl\"") == true
            hasMedia || hasRetweetMedia
        }
    }

    private fun parseUserObject(
        user: JsonObject,
        fallbackUid: String,
    ): UserProfileDetail {
        val uid = user.str("idstr", "id", "uid").ifBlank { fallbackUid }
        val rawGender = user.str("gender")
        val gender = when (rawGender.lowercase(Locale.US)) {
            "m", "male", "男" -> "男"
            "f", "female", "女" -> "女"
            else -> ""
        }
        val ipLocation = user.str("ip_location")
            .removePrefix("IP属地：")
            .removePrefix("IP属地:")
            .trim()
        val coverRaw = user.str("cover_image_phone", "cover_image", "toolbar_bg")
        val verifiedType = user.intValue("verified_type") ?: -1
        val verified = (user.boolValue("verified") == true) || (verifiedType >= 0 && verifiedType != 220)

        return UserProfileDetail(
            uid = uid,
            screenName = user.str("screen_name", "name").ifBlank { "微博用户" },
            avatarUrl = normalizeUrl(
                user.str("avatar_hd", "avatar_large", "profile_image_url", "profile_image_url_https"),
            ),
            coverUrl = normalizeUrl(coverRaw),
            verified = verified,
            verifiedReason = user.str("verified_reason"),
            description = user.str("description"),
            ipLocation = ipLocation,
            followingCount = user.longValue("friends_count", "follow_count", "following_count") ?: 0L,
            followersCount = user.longValue("followers_count") ?: 0L,
            statusesCount = user.longValue("statuses_count") ?: 0L,
            following = user.boolValue("following") == true,
            followMe = user.boolValue("follow_me") == true,
            gender = gender,
            location = user.str("location"),
            createdAt = formatRegisterDate(user.str("created_at")),
            sunshineCredit = extractSunshineCredit(user),
        )
    }

    private fun extractEducation(dataObj: JsonObject): String {
        val eduObj = dataObj["education"] as? JsonObject
        if (eduObj != null) {
            val school = eduObj.str("school", "name")
            if (school.isNotBlank()) return school
        }
        val eduArr = dataObj["education"] as? JsonArray
        if (eduArr != null) {
            return eduArr.mapNotNull { el ->
                (el as? JsonObject)?.str("school", "name")?.takeIf { it.isNotBlank() }
            }.joinToString(" · ")
        }
        return dataObj.str("education")
    }

    private fun extractCompany(dataObj: JsonObject): String {
        val careerObj = dataObj["career"] as? JsonObject
        if (careerObj != null) {
            val company = careerObj.str("company", "name")
            val department = careerObj.str("department", "title")
            return listOf(company, department).filter { it.isNotBlank() }.joinToString(" ")
        }
        val careerArr = dataObj["career"] as? JsonArray
        if (careerArr != null) {
            return careerArr.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                val company = obj.str("company", "name")
                val department = obj.str("department", "title")
                listOf(company, department).filter { it.isNotBlank() }.joinToString(" ").ifBlank { null }
            }.joinToString(" · ")
        }
        return dataObj.str("company")
    }

    private fun extractSunshineCredit(dataObj: JsonObject): String {
        val creditObj = dataObj["sunshine_credit"] as? JsonObject
        if (creditObj != null) {
            val level = creditObj.str("level", "name", "desc")
            if (level.isNotBlank()) return level
        }
        val raw = dataObj.str("sunshine_credit", "credit_score")
        return if (raw.isNotBlank() && raw != "0") raw else ""
    }

    private fun formatRegisterDate(raw: String): String {
        if (raw.isBlank()) return ""
        return runCatching {
            val instant = ZonedDateTime.parse(raw, WEIBO_CREATED_AT_FORMATTER).toInstant()
            DATE_ONLY_FORMATTER.format(instant)
        }.getOrElse {
            raw.take(10)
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
