package com.ojo.app.data.feed

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.jsoup.Jsoup
import java.net.URLDecoder

data class WeiboWebLink(
    val label: String,
    val url: String,
)

/**
 * Extracts, normalizes, and resolves external web links embedded in Weibo HTML bodies
 * (`<a href="...">网页链接</a>` and `url_struct` mappings) without changing the Room schema.
 */
object WeiboWebLinkHelper {
    private const val TAG = "Link"

    private val INTERNAL_LABEL_SKIP_SET = setOf(
        "全文",
        "展开全文",
        "查看图片",
        "微博视频",
        "秒拍视频",
    )

    /**
     * Resolves Weibo redirect wrappers (such as `https://weibo.cn/sinaurl?u=...`)
     * by URL-decoding the `u` / `toasturl` query parameter.
     * Falls back to the original normalized `https://` URL if decoding fails.
     */
    fun resolveTargetUrl(rawHref: String): String {
        val trimmed = rawHref.trim()
        if (trimmed.isBlank()) return ""
        val normalized = when {
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            else -> return ""
        }

        val parsed = runCatching { Uri.parse(normalized) }.getOrNull() ?: return normalized
        val host = parsed.host?.lowercase().orEmpty()
        val path = parsed.path?.lowercase().orEmpty()
        val isSinaRedirect = (host.contains("weibo.cn") || host.contains("weibo.com")) &&
            (path.contains("sinaurl") || path.contains("redirect"))

        if (isSinaRedirect) {
            val encodedTarget = parsed.getQueryParameter("u")
                ?: parsed.getQueryParameter("toasturl")
            if (!encodedTarget.isNullOrBlank()) {
                val decoded = runCatching {
                    URLDecoder.decode(encodedTarget, "UTF-8")
                }.getOrElse { encodedTarget }.trim()
                if (decoded.startsWith("http://", ignoreCase = true) ||
                    decoded.startsWith("https://", ignoreCase = true)
                ) {
                    return decoded
                }
            }
        }
        return normalized
    }

    /**
     * Enriches raw Weibo HTML using `url_struct` so real decoded target URLs replace
     * redirect/short links directly inside the persisted `textHtml` field.
     */
    fun enrichHtmlWithUrlStruct(
        rawHtml: String,
        urlStruct: JsonArray?,
    ): String {
        if (rawHtml.isBlank() || urlStruct == null || urlStruct.isEmpty()) return rawHtml
        var updated = rawHtml
        urlStruct.forEach { el ->
            val obj = el as? JsonObject ?: return@forEach
            val shortUrl = obj.stringField("short_url")
            val oriUrl = obj.stringField("ori_url")
            val longUrl = obj.stringField("long_url")
            val title = obj.stringField("url_title")
            if (isInternalOrRedundantLabel(title)) return@forEach

            val resolved = resolveTargetUrl(
                oriUrl.ifBlank { longUrl }.ifBlank { shortUrl },
            )
            if (resolved.isBlank()) return@forEach

            if (shortUrl.isNotBlank() && updated.contains(shortUrl)) {
                updated = updated.replace(shortUrl, resolved)
            }
        }
        return updated
    }

    /**
     * Extracts clickable external web links from a Weibo HTML body (`textHtml` / `longTextHtml`).
     * Filters out `@user`, `#topic#`, trailing `全文`, video links, and image placeholders.
     */
    fun extractWebLinks(rawHtml: String?): List<WeiboWebLink> {
        if (rawHtml.isNullOrBlank() || !rawHtml.contains("<a", ignoreCase = true)) {
            return emptyList()
        }
        val doc = runCatching { Jsoup.parseBodyFragment(rawHtml) }.getOrNull() ?: return emptyList()
        val result = ArrayList<WeiboWebLink>()
        val seen = HashSet<String>()

        doc.select("a[href]").forEach { anchor ->
            val label = anchor.text().trim()
            val href = anchor.attr("href").trim()
            if (label.isBlank() || href.isBlank()) return@forEach
            if (isInternalOrRedundantLabel(label)) return@forEach
            if (isInternalOrRedundantHref(href)) return@forEach

            val resolved = resolveTargetUrl(href)
            if (resolved.isBlank()) return@forEach
            if (isInternalOrRedundantHref(resolved)) return@forEach

            val dedupeKey = "$label\u0000$resolved"
            if (seen.add(dedupeKey)) {
                result.add(WeiboWebLink(label = label, url = resolved))
            }
        }
        return result
    }

    /**
     * Opens an external URL in the user's browser (`Intent.ACTION_VIEW`).
     */
    fun openWebUrl(context: Context, rawUrl: String): Boolean {
        val target = resolveTargetUrl(rawUrl)
        if (target.isBlank()) return false
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(target)).apply {
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        return runCatching {
            context.startActivity(intent)
            OjoAppLogger.i(TAG, "打开正文网页链接: $target")
            true
        }.onFailure { err ->
            OjoAppLogger.w(TAG, "打开网页链接失败: ${err.message}")
        }.getOrDefault(false)
    }

    private fun isInternalOrRedundantLabel(label: String): Boolean {
        val clean = label.trim()
        if (clean.isBlank()) return true
        if (clean in INTERNAL_LABEL_SKIP_SET) return true
        if (clean.startsWith("@")) return true
        if (clean.startsWith("#") && clean.endsWith("#") && clean.length > 2) return true
        if (clean.contains("微博视频") || clean.contains("秒拍视频")) return true
        if (clean.contains("查看图片")) return true
        return false
    }

    private fun isInternalOrRedundantHref(href: String): Boolean {
        val lower = href.lowercase()
        if (lower.startsWith("javascript:") || lower.startsWith("#")) return true
        return lower.contains("m.weibo.cn/n/") ||
            lower.contains("weibo.com/n/") ||
            lower.contains("searchall") ||
            lower.contains("huati.weibo.com") ||
            lower.contains("m.weibo.cn/k/") ||
            lower.contains("video.weibo.com") ||
            lower.contains("video.weibocdn.com") ||
            lower.contains("miaopai.com") ||
            lower.contains("sinaimg.cn") ||
            lower.contains("photo.weibo.com")
    }

    private fun JsonObject.stringField(key: String): String =
        (get(key) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
}
