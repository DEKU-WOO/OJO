package com.ojo.app.data.discover

import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.db.model.MediaType
import com.ojo.app.data.db.model.PostMediaItem
import com.ojo.app.data.db.model.RetweetedPostPayload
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

/**
 * Pure parser for Weibo hot search boards, multi-dimension search results,
 * user cards, and following/follower relationship lists.
 * Strictly strips commercial ads & promoted entries from hot search rankings.
 */
object WeiboDiscoverParser {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val promoLabelTokens = setOf("荐", "商", "推广", "广告", "商单", "置顶")
    private val allowedHotLabels = setOf("热", "新", "爆", "沸", "暖", "独家", "首发", "辟谣", "解读")
    private val realPosRegex = Regex("[?&]realpos=(\\d+)")
    private val numericExtractRegex = Regex("(\\d+(?:\\.\\d+)?)")

    fun parseHotSearchDesktop(
        root: JsonElement,
        category: HotSearchCategory,
    ): List<HotSearchItem> {
        val data = (root as? JsonObject)?.get("data") as? JsonObject ?: return emptyList()
        val array: JsonArray = when (category) {
            HotSearchCategory.REALTIME -> {
                (data["realtime"] as? JsonArray)
                    ?: (data["band_list"] as? JsonArray)
                    ?: (data["hot_list"] as? JsonArray)
            }

            else -> {
                (data["band_list"] as? JsonArray)
                    ?: (data["hot_list"] as? JsonArray)
                    ?: (data["list"] as? JsonArray)
                    ?: (data[category.desktopBandKey] as? JsonArray)
                    ?: (data["realtime"] as? JsonArray)
            }
        } ?: return emptyList()

        val collected = mutableListOf<Pair<Int?, HotSearchItem>>()
        array.forEach { el ->
            val obj = el as? JsonObject ?: return@forEach
            val word = obj.str("word", "note", "desc", "title").trim().trim('#')
            if (word.isBlank()) return@forEach

            if (isDesktopPromotedOrNonRankItem(obj, requireNumericRank = category == HotSearchCategory.REALTIME)) {
                return@forEach
            }

            val rankNum = obj.intValue("realpos", "rank")?.takeIf { it > 0 }
                ?: if (obj.containsKey("rank")) {
                    // Desktop `realtime` uses 0-based `rank` for non-pinned organic items when `realpos` exists;
                    // pinned ad rows usually omit `realpos` or set `is_ad`/`is_top`.
                    obj.intValue("rank")?.let { it + 1 }
                } else {
                    null
                }
            val heat = obj.longValue("num", "raw_hot", "hot_num", "hot")?.coerceAtLeast(0L) ?: 0L
            val label = sanitizeHotLabel(
                obj.str("icon_desc", "label_name", "small_icon_desc", "flag_desc"),
            )
            val scheme = obj.str("scheme", "url")
            collected += rankNum to HotSearchItem(
                rank = rankNum ?: 0,
                word = word,
                hotValue = heat,
                label = label,
                scheme = scheme,
            )
        }

        val sorted = if (collected.any { it.first != null }) {
            collected.sortedWith(compareBy<Pair<Int?, HotSearchItem>> { it.first ?: Int.MAX_VALUE })
        } else {
            collected
        }

        return sorted
            .map { it.second }
            .distinctBy { it.word }
            .mapIndexed { idx, item -> item.copy(rank = idx + 1) }
    }

    fun parseHotSearchMobile(root: JsonElement): List<HotSearchItem> {
        val data = (root as? JsonObject)?.get("data") as? JsonObject ?: return emptyList()
        val cards = data["cards"] as? JsonArray ?: return emptyList()

        val rawItems = mutableListOf<JsonObject>()
        cards.forEach { cardEl ->
            val card = cardEl as? JsonObject ?: return@forEach
            val group = card["card_group"] as? JsonArray
            if (group != null) {
                group.forEach { subEl ->
                    val sub = subEl as? JsonObject ?: return@forEach
                    val cardType = sub.intValue("card_type")
                    if (cardType == 17 || cardType == 42 || cardType == 118) return@forEach
                    rawItems += sub
                }
            } else {
                val cardType = card.intValue("card_type")
                if (cardType != 17 && cardType != 42 && cardType != 118) {
                    if (card.str("desc", "word").isNotBlank()) {
                        rawItems += card
                    }
                }
            }
        }

        val hasRealPosOnBoard = rawItems.any { item ->
            realPosRegex.containsMatchIn(item.str("scheme", "url"))
        }

        val collected = mutableListOf<Pair<Int?, HotSearchItem>>()
        rawItems.forEach { item ->
            val word = item.str("desc", "word", "note").trim().trim('#')
            if (word.isBlank()) return@forEach
            if (word == "查看更多" || word == "实时热点") return@forEach

            val scheme = item.str("scheme", "url")
            val realPos = realPosRegex.find(scheme)?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (isMobilePromotedOrPinnedItem(item, scheme, hasRealPosOnBoard, realPos)) {
                return@forEach
            }

            val heat = parseHotValue(item.str("desc_extr", "num", "raw_hot"))
            val rawLabel = item.str("icon_desc", "label_name", "flag_desc", "small_icon_desc")
            val label = sanitizeHotLabel(rawLabel)
            collected += realPos to HotSearchItem(
                rank = realPos ?: 0,
                word = word,
                hotValue = heat,
                label = label,
                scheme = scheme,
            )
        }

        val sorted = if (hasRealPosOnBoard) {
            collected.sortedWith(compareBy<Pair<Int?, HotSearchItem>> { it.first ?: Int.MAX_VALUE })
        } else {
            collected
        }

        return sorted
            .map { it.second }
            .distinctBy { it.word }
            .mapIndexed { idx, item -> item.copy(rank = idx + 1) }
    }

    fun parseSearchPosts(
        root: JsonElement,
        groupId: String,
        filter: SearchPostFilter,
        page: Int,
    ): SearchPostsPage {
        val parsed = WeiboFeedParser.parseFeedPage(root, groupId = groupId)
        val filtered = when (filter) {
            SearchPostFilter.IMAGES -> parsed.posts.filter { postHasMediaType(it, wantVideo = false) }
            SearchPostFilter.VIDEOS -> parsed.posts.filter { postHasMediaType(it, wantVideo = true) }
            else -> parsed.posts
        }
        val hasMore = parsed.posts.isNotEmpty() || parsed.hasMore
        return SearchPostsPage(
            posts = filtered,
            page = page,
            hasMore = hasMore && parsed.posts.isNotEmpty(),
        )
    }

    fun parseSearchUsers(
        root: JsonElement,
        page: Int,
    ): UserListPage {
        val rootObj = root as? JsonObject ?: return UserListPage(emptyList(), page, false)
        val data = rootObj["data"] as? JsonObject
        val users = mutableListOf<WeiboUserSummary>()

        // Mobile card_group / cards (card_type == 10 or any card carrying a `user` object)
        val cards = (data?.get("cards") as? JsonArray) ?: (rootObj["cards"] as? JsonArray)
        if (cards != null) {
            collectUsersFromCards(cards, users)
        }

        // Desktop fallback formats
        val desktopList = (data?.get("list") as? JsonArray)
            ?: (data?.get("users") as? JsonArray)
            ?: (rootObj["users"] as? JsonArray)
        if (desktopList != null) {
            desktopList.forEach { el ->
                val obj = el as? JsonObject ?: return@forEach
                val userObj = (obj["user"] as? JsonObject) ?: obj
                parseUserSummary(userObj, outerCard = if (obj !== userObj) obj else null)?.let(users::add)
            }
        }

        val distinct = users.distinctBy { it.uid }
        return UserListPage(
            users = distinct,
            page = page,
            hasMore = distinct.isNotEmpty(),
        )
    }

    fun parseRelationUsers(
        root: JsonElement,
        page: Int,
    ): UserListPage {
        val rootObj = root as? JsonObject ?: return UserListPage(emptyList(), page, false)
        val data = rootObj["data"] as? JsonObject
        val users = mutableListOf<WeiboUserSummary>()

        val usersArray = (rootObj["users"] as? JsonArray)
            ?: (data?.get("users") as? JsonArray)
            ?: (data?.get("list") as? JsonArray)
        if (usersArray != null) {
            usersArray.forEach { el ->
                val obj = el as? JsonObject ?: return@forEach
                val userObj = (obj["user"] as? JsonObject) ?: obj
                parseUserSummary(userObj, outerCard = if (obj !== userObj) obj else null)?.let(users::add)
            }
        }

        if (users.isEmpty()) {
            val cards = (data?.get("cards") as? JsonArray) ?: (rootObj["cards"] as? JsonArray)
            if (cards != null) {
                collectUsersFromCards(cards, users)
            }
        }

        val distinct = users.distinctBy { it.uid }
        val nextCursor = (rootObj.str("next_cursor").ifBlank { data?.str("next_cursor").orEmpty() })
            .takeIf { it.isNotBlank() && it != "0" && it != "-1" }
        val hasMore = nextCursor != null || (distinct.isNotEmpty() && usersArray == null) ||
            (rootObj.intValue("next_cursor")?.let { it > 0 } == true)

        return UserListPage(
            users = distinct,
            page = page,
            hasMore = if (usersArray != null) {
                nextCursor != null || distinct.size >= 15
            } else {
                distinct.isNotEmpty()
            },
            nextCursor = nextCursor,
        )
    }

    fun postHasMediaType(
        post: PostEntity,
        wantVideo: Boolean,
    ): Boolean {
        val ownMedia = runCatching {
            json.decodeFromString<List<PostMediaItem>>(post.mediaJson)
        }.getOrDefault(emptyList())
        val ownHit = ownMedia.any { item ->
            if (wantVideo) item.type == MediaType.VIDEO else item.type != MediaType.VIDEO
        }
        if (ownHit) return true

        val rtRaw = post.retweetedJson?.takeIf { it.isNotBlank() } ?: return false
        val rt = runCatching {
            json.decodeFromString<RetweetedPostPayload>(rtRaw)
        }.getOrNull() ?: return false
        return rt.media.any { item ->
            if (wantVideo) item.type == MediaType.VIDEO else item.type != MediaType.VIDEO
        }
    }

    private fun collectUsersFromCards(
        cards: JsonArray,
        out: MutableList<WeiboUserSummary>,
    ) {
        cards.forEach { el ->
            val card = el as? JsonObject ?: return@forEach
            val subCards = card["card_group"] as? JsonArray
            if (subCards != null) {
                collectUsersFromCards(subCards, out)
            }
            val userObj = card["user"] as? JsonObject
            if (userObj != null) {
                parseUserSummary(userObj, outerCard = card)?.let(out::add)
            }
        }
    }

    private fun parseUserSummary(
        user: JsonObject,
        outerCard: JsonObject? = null,
    ): WeiboUserSummary? {
        val uid = user.str("idstr", "id", "uid").trim()
        val screenName = user.str("screen_name", "name").trim()
        if (uid.isBlank() || screenName.isBlank()) return null

        val avatar = normalizeUrl(
            user.str("avatar_hd", "avatar_large", "profile_image_url"),
        )
        val verified = user.boolValue("verified") == true
        val verifiedReason = user.str("verified_reason").trim()
        val rawDesc = user.str("description").ifBlank { outerCard?.str("desc1").orEmpty() }
        val desc = if (rawDesc.contains('<')) Jsoup.parse(rawDesc).text().trim() else rawDesc.trim()

        val followers = user.longValue("followers_count")
            ?: parseCountText(user.str("followers_count_str", "followers_count"))
            ?: parseCountText(outerCard?.str("desc2").orEmpty())
            ?: 0L
        val followingCount = user.longValue("friends_count", "follow_count", "following_count") ?: 0L

        val following = user.boolValue("following") == true ||
            user.intValue("follow_status") == 1 ||
            user.intValue("follow_status") == 3
        val followMe = user.boolValue("follow_me", "followMe") == true ||
            user.intValue("follow_status") == 2 ||
            user.intValue("follow_status") == 3

        val groupIds = extractGroupIds(user)

        return WeiboUserSummary(
            uid = uid,
            screenName = screenName,
            avatarUrl = avatar,
            verified = verified,
            verifiedReason = verifiedReason,
            description = desc,
            followersCount = followers.coerceAtLeast(0L),
            followingCount = followingCount.coerceAtLeast(0L),
            following = following,
            followMe = followMe,
            groupIds = groupIds,
        )
    }

    private fun extractGroupIds(user: JsonObject): Set<String> {
        val out = linkedSetOf<String>()
        listOf("group_ids", "gids", "list_ids", "groups").forEach { key ->
            when (val el = user[key]) {
                is JsonArray -> el.forEach { item ->
                    when (item) {
                        is JsonPrimitive -> item.content.trim().takeIf { it.isNotBlank() }?.let(out::add)
                        is JsonObject -> item.str("gid", "id", "list_id").takeIf { it.isNotBlank() }?.let(out::add)
                        else -> Unit
                    }
                }

                is JsonPrimitive -> {
                    el.content.split(',').map { it.trim() }.filter { it.isNotBlank() }.forEach(out::add)
                }

                else -> Unit
            }
        }
        return out
    }

    private fun isDesktopPromotedOrNonRankItem(
        obj: JsonObject,
        requireNumericRank: Boolean,
    ): Boolean {
        if (obj.boolValue("is_ad") == true || obj.intValue("is_ad") == 1) return true
        if (obj.containsKey("promotion") && obj["promotion"].toString() != "null") return true
        if (obj.containsKey("ad_info") && obj["ad_info"].toString() != "null") return true
        if (obj.str("ad_channel", "adid").isNotBlank()) return true
        if (obj.boolValue("is_top") == true || obj.intValue("is_top") == 1) return true
        if (obj.intValue("topic_ad") == 1) return true

        val iconDesc = obj.str("icon_desc", "small_icon_desc").trim()
        val labelName = obj.str("label_name", "flag_desc").trim()
        if (iconDesc in promoLabelTokens || labelName in promoLabelTokens) return true
        if (iconDesc.contains("商") || labelName.contains("商") || labelName.contains("推广") || iconDesc.contains("荐")) {
            return true
        }

        val scheme = obj.str("scheme", "url")
        if (scheme.contains("is_ad_pos=1") || scheme.contains("adid=")) return true

        if (requireNumericRank) {
            val realPos = obj.intValue("realpos")
            val rank = obj.intValue("rank")
            val hasNum = (realPos != null && realPos > 0) || (rank != null && rank >= 0)
            if (!hasNum) return true
            if (obj.longValue("num", "raw_hot") == null && realPos == null) return true
        }
        return false
    }

    private fun isMobilePromotedOrPinnedItem(
        item: JsonObject,
        scheme: String,
        hasRealPosOnBoard: Boolean,
        realPos: Int?,
    ): Boolean {
        if (item.boolValue("is_ad") == true || item.intValue("is_ad") == 1) return true
        if (item.containsKey("promotion") && item["promotion"].toString() != "null") return true
        if (item.containsKey("ad_info") && item["ad_info"].toString() != "null") return true
        if (scheme.contains("is_ad_pos=1") || scheme.contains("adid=")) return true

        val iconDesc = item.str("icon_desc", "small_icon_desc").trim()
        val labelName = item.str("label_name", "flag_desc").trim()
        if (iconDesc in promoLabelTokens || labelName in promoLabelTokens) return true
        if (iconDesc.contains("商") || labelName.contains("商") || labelName.contains("推广") || iconDesc.contains("荐")) {
            return true
        }

        val pic = item.str("pic", "icon")
        if (pic.contains("hot_top", ignoreCase = true) || pic.contains("search_top", ignoreCase = true)) {
            return true
        }

        // On boards where organic entries carry `realpos=N`, any item without numeric realpos is pinned/promo.
        if (hasRealPosOnBoard && (realPos == null || realPos <= 0)) {
            return true
        }
        return false
    }

    private fun sanitizeHotLabel(raw: String): String {
        val clean = raw.trim()
        if (clean.isBlank()) return ""
        if (clean in promoLabelTokens) return ""
        if (clean in allowedHotLabels) return clean
        return if (clean.length <= 2 && !clean.contains("商") && !clean.contains("荐") && !clean.contains("广")) {
            clean
        } else {
            ""
        }
    }

    private fun parseHotValue(raw: String): Long {
        val clean = raw.trim().replace(",", "").replace(" ", "")
        if (clean.isBlank()) return 0L
        clean.toLongOrNull()?.let { return it }
        val num = numericExtractRegex.find(clean)?.groupValues?.getOrNull(1)?.toDoubleOrNull() ?: return 0L
        return when {
            clean.contains("亿") -> (num * 100_000_000.0).toLong()
            clean.contains("万") -> (num * 10_000.0).toLong()
            else -> num.toLong()
        }
    }

    private fun parseCountText(raw: String): Long? {
        val clean = raw.trim()
        if (clean.isBlank()) return null
        val target = if (clean.contains("粉丝")) {
            clean.substringAfter("粉丝").trim()
        } else {
            clean
        }
        val num = numericExtractRegex.find(target)?.groupValues?.getOrNull(1)?.toDoubleOrNull() ?: return null
        return when {
            target.contains("亿") -> (num * 100_000_000.0).toLong()
            target.contains("万") -> (num * 10_000.0).toLong()
            else -> num.toLong()
        }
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

    private fun JsonObject.longValue(vararg keys: String): Long? {
        for (key in keys) {
            val p = this[key] as? JsonPrimitive ?: continue
            p.longOrNull?.let { return it }
            p.content.trim().toLongOrNull()?.let { return it }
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
