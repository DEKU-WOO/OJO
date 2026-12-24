package com.ojo.app.data.db.entity

import androidx.room.Entity
import androidx.room.Index

@Entity(
    tableName = "posts",
    primaryKeys = ["groupId", "id"],
    indices = [
        Index(value = ["groupId", "createdAtMillis"]),
        Index(value = ["id"]),
        Index(value = ["insertedAtMillis"]),
    ],
)
data class PostEntity(
    val id: String,
    val mid: String,
    val groupId: String,
    val authorId: String,
    val authorName: String,
    val authorAvatarUrl: String,
    val authorVerified: Boolean = false,
    val authorVerifiedReason: String = "",
    val createdAtMillis: Long,
    val createdAtRaw: String = "",
    val regionName: String = "",
    val source: String = "",
    val textHtml: String = "",
    val textPlain: String = "",
    val isLongText: Boolean = false,
    val longTextHtml: String? = null,
    val longText: String? = null,
    val retweetedJson: String? = null,
    val mediaJson: String = "[]",
    val repostsCount: Int = 0,
    val commentsCount: Int = 0,
    val attitudesCount: Int = 0,
    val liked: Boolean = false,
    val favorited: Boolean = false,
    val webUrl: String = "",
    val isGapMarker: Boolean = false,
    val gapMaxId: String? = null,
    val gapBoundaryPostId: String? = null,
    val insertedAtMillis: Long = System.currentTimeMillis(),
) {
    companion object {
        const val GROUP_ALL_FOLLOWING = "all"
        const val GAP_ID_PREFIX = "gap_"
    }
}
