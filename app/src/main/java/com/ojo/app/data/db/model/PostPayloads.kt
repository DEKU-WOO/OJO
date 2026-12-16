package com.ojo.app.data.db.model

import kotlinx.serialization.Serializable

@Serializable
enum class MediaType {
    IMAGE,
    GIF,
    LIVE_PHOTO,
    VIDEO,
}

@Serializable
data class VideoQualityVariant(
    val label: String,
    val url: String,
    val height: Int = 0,
    val isHls: Boolean = false,
)

private val SINA_SIZE_SEGMENT_REGEX = Regex("""/(?:orj360|wap360|thumbnail|bmiddle)/""")

fun upgradeSinaImageToMw1024(url: String): String {
    if (url.isBlank()) return url
    return SINA_SIZE_SEGMENT_REGEX.replace(url, "/mw1024/")
}

fun upgradeSinaImageToLarge(url: String): String {
    if (url.isBlank()) return url
    return SINA_SIZE_SEGMENT_REGEX.replace(url, "/large/")
}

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
) {
    val isUltraLongImage: Boolean
        get() = width > 0 && height > 0 && (height.toFloat() / width.toFloat()) >= 3f

    fun resolvedFeedUrl(): String = upgradeSinaImageToMw1024(bmiddleUrl.ifBlank { largeUrl })

    fun resolvedFallbackUrl(): String = fallbackBmiddleUrl.ifBlank { bmiddleUrl }
}

@Serializable
data class ExternalLinkCard(
    val title: String = "",
    val subtitle: String = "",
    val url: String = "",
    val coverUrl: String = "",
    val typeLabel: String = "网页链接",
)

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
)
