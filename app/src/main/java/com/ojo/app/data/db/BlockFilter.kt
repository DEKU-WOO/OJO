package com.ojo.app.data.db

import com.ojo.app.data.db.entity.BlockRuleEntity
import com.ojo.app.data.db.entity.BlockRuleType
import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.db.model.RetweetedPostPayload
import kotlinx.serialization.json.Json

/**
 * Local pre-ingestion and pre-render noise filter backed by [BlockRuleEntity].
 * Supports keyword blocking, author UID blacklist, and author screen-name blacklist,
 * matching both main post and embedded retweeted post.
 */
object BlockFilter {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun filterPosts(
        posts: List<PostEntity>,
        rules: List<BlockRuleEntity>,
    ): List<PostEntity> {
        if (posts.isEmpty() || rules.isEmpty()) return posts
        val compiled = CompiledRules.from(rules)
        if (compiled.isEmpty) return posts
        return posts.filter { post ->
            post.isGapMarker || !isBlocked(post, compiled)
        }
    }

    fun isBlocked(
        post: PostEntity,
        rules: List<BlockRuleEntity>,
    ): Boolean {
        if (post.isGapMarker || rules.isEmpty()) return false
        return isBlocked(post, CompiledRules.from(rules))
    }

    private fun isBlocked(
        post: PostEntity,
        rules: CompiledRules,
    ): Boolean {
        if (post.authorId.isNotBlank() && post.authorId in rules.blockedUids) {
            return true
        }
        if (post.authorName.isNotBlank() && matchesName(post.authorName, rules)) {
            return true
        }
        val mainBody = post.longText?.takeIf { it.isNotBlank() } ?: post.textPlain
        if (matchesKeyword(mainBody, rules)) {
            return true
        }

        val retweetJson = post.retweetedJson
        if (!retweetJson.isNullOrBlank()) {
            val retweet = runCatching {
                json.decodeFromString<RetweetedPostPayload>(retweetJson)
            }.getOrNull()
            if (retweet != null) {
                if (retweet.authorId.isNotBlank() && retweet.authorId in rules.blockedUids) {
                    return true
                }
                if (retweet.authorName.isNotBlank() && matchesName(retweet.authorName, rules)) {
                    return true
                }
                val rtBody = retweet.longText?.takeIf { it.isNotBlank() } ?: retweet.textPlain
                if (matchesKeyword(rtBody, rules)) {
                    return true
                }
            }
        }
        return false
    }

    private fun matchesName(name: String, rules: CompiledRules): Boolean {
        if (rules.blockedNamesCaseSensitive.any { name.equals(it, ignoreCase = false) }) return true
        val lower = name.lowercase()
        return lower in rules.blockedNamesLower
    }

    private fun matchesKeyword(text: String, rules: CompiledRules): Boolean {
        if (text.isBlank()) return false
        if (rules.keywordsCaseSensitive.any { text.contains(it, ignoreCase = false) }) return true
        val lower = text.lowercase()
        return rules.keywordsLower.any { lower.contains(it) }
    }

    private class CompiledRules(
        val blockedUids: Set<String>,
        val blockedNamesLower: Set<String>,
        val blockedNamesCaseSensitive: List<String>,
        val keywordsLower: List<String>,
        val keywordsCaseSensitive: List<String>,
    ) {
        val isEmpty: Boolean
            get() = blockedUids.isEmpty() &&
                blockedNamesLower.isEmpty() &&
                blockedNamesCaseSensitive.isEmpty() &&
                keywordsLower.isEmpty() &&
                keywordsCaseSensitive.isEmpty()

        companion object {
            fun from(rules: List<BlockRuleEntity>): CompiledRules {
                val uids = HashSet<String>()
                val namesLower = HashSet<String>()
                val namesCs = ArrayList<String>()
                val kwLower = ArrayList<String>()
                val kwCs = ArrayList<String>()

                rules.forEach { rule ->
                    val v = rule.value.trim()
                    if (v.isEmpty()) return@forEach
                    when (rule.type) {
                        BlockRuleType.USER_UID -> uids += v
                        BlockRuleType.USER_NAME -> {
                            if (rule.caseSensitive) namesCs += v else namesLower += v.lowercase()
                        }

                        BlockRuleType.KEYWORD -> {
                            if (rule.caseSensitive) kwCs += v else kwLower += v.lowercase()
                        }
                    }
                }
                return CompiledRules(
                    blockedUids = uids,
                    blockedNamesLower = namesLower,
                    blockedNamesCaseSensitive = namesCs,
                    keywordsLower = kwLower,
                    keywordsCaseSensitive = kwCs,
                )
            }
        }
    }
}
