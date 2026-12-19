package com.ojo.app.data.profile

import com.ojo.app.data.db.entity.PostEntity

enum class ProfileTimelineTab(
    val feature: Int,
    val label: String,
) {
    ALL(feature = 0, label = "全部"),
    ORIGINAL(feature = 1, label = "原创"),
    MEDIA(feature = 2, label = "图文视频"),
}

enum class FollowRelation(val label: String) {
    NOT_FOLLOWING("关注"),
    FOLLOWING("已关注"),
    MUTUAL("互相关注"),
}

data class UserProfileDetail(
    val uid: String,
    val screenName: String = "",
    val avatarUrl: String = "",
    val coverUrl: String = "",
    val verified: Boolean = false,
    val verifiedReason: String = "",
    val description: String = "",
    val ipLocation: String = "",
    val followingCount: Long = 0L,
    val followersCount: Long = 0L,
    val statusesCount: Long = 0L,
    val following: Boolean = false,
    val followMe: Boolean = false,
    val gender: String = "",
    val birthday: String = "",
    val location: String = "",
    val createdAt: String = "",
    val education: String = "",
    val company: String = "",
    val sunshineCredit: String = "",
) {
    val followRelation: FollowRelation
        get() = when {
            following && followMe -> FollowRelation.MUTUAL
            following -> FollowRelation.FOLLOWING
            else -> FollowRelation.NOT_FOLLOWING
        }

    val extendedFields: List<Pair<String, String>>
        get() = buildList {
            if (gender.isNotBlank()) add("性别" to gender)
            if (birthday.isNotBlank()) add("生日" to birthday)
            if (location.isNotBlank()) add("所在地" to location)
            if (createdAt.isNotBlank()) add("注册时间" to createdAt)
            if (education.isNotBlank()) add("教育经历" to education)
            if (company.isNotBlank()) add("公司" to company)
            if (sunshineCredit.isNotBlank()) add("阳光信用" to sunshineCredit)
        }

    val hasExtendedInfo: Boolean
        get() = extendedFields.isNotEmpty()
}

data class ProfileTimelinePageResult(
    val posts: List<PostEntity>,
    val nextPage: Int,
    val hasMore: Boolean,
)
