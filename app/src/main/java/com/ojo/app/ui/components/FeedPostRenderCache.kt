package com.ojo.app.ui.components

import android.util.LruCache
import com.ojo.app.data.db.model.PostMediaItem
import com.ojo.app.data.db.model.RetweetedPostPayload
import com.ojo.app.data.feed.WeiboWebLink
import com.ojo.app.data.feed.WeiboWebLinkHelper
import kotlinx.serialization.json.Json

/**
 * Bounded process-local LRU cache for expensive feed item parsing (JSON decoding & web-link extraction).
 * Keys combine hash + length to avoid collisions while keeping 120Hz LazyColumn recycling zero-jank.
 */
object FeedPostRenderCache {
    private const val MAX_ENTRIES = 300

    private val feedJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val mediaCache = LruCache<String, List<PostMediaItem>>(MAX_ENTRIES)
    private val retweetCache = LruCache<String, RetweetedPostPayload>(MAX_ENTRIES)
    private val webLinksCache = LruCache<String, List<WeiboWebLink>>(MAX_ENTRIES)

    private fun cacheKey(raw: String): String = "${raw.length}:${raw.hashCode()}"

    fun decodeMediaList(mediaJson: String): List<PostMediaItem> {
        if (mediaJson.isBlank() || mediaJson == "[]") return emptyList()
        val key = cacheKey(mediaJson)
        mediaCache.get(key)?.let { return it }
        val decoded = runCatching {
            feedJson.decodeFromString<List<PostMediaItem>>(mediaJson)
        }.getOrDefault(emptyList())
        mediaCache.put(key, decoded)
        return decoded
    }

    fun decodeRetweeted(retweetedJson: String?): RetweetedPostPayload? {
        if (retweetedJson.isNullOrBlank()) return null
        val key = cacheKey(retweetedJson)
        retweetCache.get(key)?.let { return it }
        val decoded = runCatching {
            feedJson.decodeFromString<RetweetedPostPayload>(retweetedJson)
        }.getOrNull() ?: return null
        retweetCache.put(key, decoded)
        return decoded
    }

    fun extractWebLinks(html: String): List<WeiboWebLink> {
        if (html.isBlank()) return emptyList()
        val key = cacheKey(html)
        webLinksCache.get(key)?.let { return it }
        val extracted = WeiboWebLinkHelper.extractWebLinks(html)
        webLinksCache.put(key, extracted)
        return extracted
    }
}
