package com.ojo.app.data.discover

import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.profile.FollowRelation

enum class HotSearchCategory(
    val label: String,
    val filterType: String,
    val desktopBandKey: String,
) {
    REALTIME("热搜总榜", "realtimehot", "realtime"),
    ENTERTAINMENT("文娱", "fun", "entertainment"),
    TECH("科技", "technologynav", "technology"),
    SOCIAL("社会", "social", "social"),
    SPORTS("体育", "sportnav", "sports"),
    LIFE("生活", "lifenav", "life"),
    GAMES("游戏", "gamenav", "game"),
}

data class HotSearchItem(
    val rank: Int,
    val word: String,
    val hotValue: Long = 0L,
    val label: String = "",
    val scheme: String = "",
)

enum class SearchTab(
    val label: String,
    val containerType: Int,
) {
    ALL("综合", 1),
    REALTIME("实时", 61),
    USERS("找人", 3),
}

enum class SearchPostFilter(
    val label: String,
) {
    ALL("全部"),
    FOLLOWING("仅关注"),
    IMAGES("仅看图"),
    VIDEOS("仅看视频"),
}

data class WeiboUserSummary(
    val uid: String,
    val screenName: String,
    val avatarUrl: String = "",
    val verified: Boolean = false,
    val verifiedReason: String = "",
    val description: String = "",
    val followersCount: Long = 0L,
    val followingCount: Long = 0L,
    val following: Boolean = false,
    val followMe: Boolean = false,
    val groupIds: Set<String> = emptySet(),
) {
    val followRelation: FollowRelation
        get() = when {
            following && followMe -> FollowRelation.MUTUAL
            following -> FollowRelation.FOLLOWING
            else -> FollowRelation.NOT_FOLLOWING
        }
}

enum class RelationType(
    val label: String,
) {
    FOLLOWING("关注"),
    FOLLOWERS("粉丝"),
}

data class SearchPostsPage(
    val posts: List<PostEntity>,
    val page: Int,
    val hasMore: Boolean,
)

data class UserListPage(
    val users: List<WeiboUserSummary>,
    val page: Int,
    val hasMore: Boolean,
    val nextCursor: String? = null,
)

data class AssignableGroupItem(
    val idstr: String,
    val name: String,
    val memberCount: Int = 0,
    val exist: Boolean = false,
    val isSpecial: Boolean = false,
)

data class AssignableGroupsSnapshot(
    val customGroups: List<AssignableGroupItem>,
    val originListIds: Set<String>,
    val specialGroup: AssignableGroupItem? = null,
    val isSpecialFollowed: Boolean = false,
    val specialMemberCount: Int = 0,
)
