package com.ojo.app.data.db.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

@Serializable
enum class MediaType {
    IMAGE,
    GIF,
    LIVE_PHOTO,
    VIDEO,
}

@Immutable
@Serializable
data class VideoQualityVariant(
    val label: String,
    val url: String,
    val height: Int = 0,
    val isHls: Boolean = false,
)

private val SINA_SIZE_SEGMENT_REGEX = Regex("""/(?:orj360|wap360|thumbnail|bmiddle)/""")
private val VIDEO_URL_PATH_REGEX = Regex("""\.(?:mp4|mov|m3u8|webm|flv|avi)$""")

fun isVideoMediaUrl(url: String): Boolean {
    val trimmed = url.trim()
    if (trimmed.isBlank()) return false
    val cleanUrl = trimmed.substringBefore('?').substringBefore('#').lowercase()
    if (VIDEO_URL_PATH_REGEX.containsMatchIn(cleanUrl)) return true
    return cleanUrl.contains("livephoto.us.sinaimg.cn") ||
        cleanUrl.contains("f.video.weibocdn.com") ||
        cleanUrl.contains("video.weibocdn.com")
}

fun nonVideoImageUrl(url: String): String {
    val trimmed = url.trim()
    return if (trimmed.isBlank() || isVideoMediaUrl(trimmed)) "" else trimmed
}

fun upgradeSinaImageToMw1024(url: String): String {
    val safe = nonVideoImageUrl(url)
    if (safe.isBlank()) return ""
    return SINA_SIZE_SEGMENT_REGEX.replace(safe, "/mw1024/")
}

fun upgradeSinaImageToLarge(url: String): String {
    val safe = nonVideoImageUrl(url)
    if (safe.isBlank()) return ""
    return SINA_SIZE_SEGMENT_REGEX.replace(safe, "/large/")
}

@Immutable
@Serializable
data class PostMediaItem(
    val type: MediaType,
    val thumbnailUrl: String = "",
    val bmiddleUrl: String = "",
    val fallbackBmiddleUrl: String = "",
    val largeUrl: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val livePhotoVideoUrl: String = "",
    val videoDurationSeconds: Int = 0,
    val videoVariants: List<VideoQualityVariant> = emptyList(),
    val sourcePostId: String = "",
) {
    val isUltraLongImage: Boolean
        get() = width > 0 && height > 0 && (height.toFloat() / width.toFloat()) >= 3f

    fun feedImageCandidates(preferBmiddle: Boolean = false): List<String> = buildList {
        fun addUnique(candidate: String) {
            val safe = nonVideoImageUrl(candidate)
            if (safe.isNotBlank() && safe !in this) add(safe)
        }
        val baseForMw = nonVideoImageUrl(bmiddleUrl).ifBlank { nonVideoImageUrl(largeUrl) }
        val mwUrl = upgradeSinaImageToMw1024(baseForMw)
        val bmidUrl = nonVideoImageUrl(fallbackBmiddleUrl).ifBlank { nonVideoImageUrl(bmiddleUrl) }
        if (preferBmiddle) {
            addUnique(bmidUrl)
            addUnique(bmiddleUrl)
            addUnique(mwUrl)
            addUnique(largeUrl)
            addUnique(thumbnailUrl)
        } else {
            addUnique(mwUrl)
            addUnique(fallbackBmiddleUrl)
            addUnique(bmiddleUrl)
            addUnique(largeUrl)
            addUnique(thumbnailUrl)
        }
    }

    fun resolvedFeedUrl(): String = feedImageCandidates().firstOrNull().orEmpty()

    fun resolvedFallbackUrl(): String = feedImageCandidates().getOrNull(1).orEmpty()
}

@Immutable
@Serializable
data class ExternalLinkCard(
    val title: String = "",
    val subtitle: String = "",
    val url: String = "",
    val coverUrl: String = "",
    val typeLabel: String = "网页链接",
)

@Immutable
@Serializable
data class RetweetedPostPayload(
    val id: String = "",
    val mid: String = "",
    val authorId: String = "",
    val authorName: String = "",
    val authorAvatarUrl: String = "",
    val authorVerified: Boolean = false,
    val createdAtMillis: Long = 0L,
    val createdAtRaw: String = "",
    val source: String = "",
    val textHtml: String = "",
    val textPlain: String = "",
    val isLongText: Boolean = false,
    val longText: String? = null,
    val media: List<PostMediaItem> = emptyList(),
    val linkCard: ExternalLinkCard? = null,
    val repostsCount: Int = 0,
    val commentsCount: Int = 0,
    val attitudesCount: Int = 0,
    val webUrl: String = "",
    val expectedPicCount: Int = 0,
) {
    val hasIncompletePictures: Boolean
        get() = expectedPicCount > media.count { it.type != MediaType.VIDEO }
}
