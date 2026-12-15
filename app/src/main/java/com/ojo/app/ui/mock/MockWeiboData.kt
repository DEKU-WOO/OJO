package com.ojo.app.ui.mock

import androidx.compose.ui.graphics.Color

data class MockMediaItem(
    val id: String,
    val label: String,
    val accentColor: Color,
    val isLivePhoto: Boolean = false,
    val isLongImage: Boolean = false,
)

data class MockVideoPreview(
    val title: String,
    val durationText: String,
    val accentColor: Color,
)

data class MockRepost(
    val authorName: String,
    val content: String,
    val timeAgo: String,
)

data class MockWeiboPost(
    val id: String,
    val group: String,
    val authorName: String,
    val authorInitial: String,
    val avatarColor: Color,
    val verifiedBadge: String? = null,
    val timeAgo: String,
    val source: String,
    val content: String,
    val isLongText: Boolean = false,
    val mediaItems: List<MockMediaItem> = emptyList(),
    val videoPreview: MockVideoPreview? = null,
    val repost: MockRepost? = null,
    val repostCount: Int,
    val commentCount: Int,
    val likeCount: Int,
    val isLiked: Boolean = false,
)

object MockWeiboData {

    val feedGroups = listOf("全部关注", "科技数码", "摄影日常", "吃瓜资讯")

    val posts: List<MockWeiboPost> = listOf(
        MockWeiboPost(
            id = "mock_01",
            group = "科技数码",
            authorName = "数字尾巴观察",
            authorInitial = "数",
            avatarColor = Color(0xFF7E57C2),
            verifiedBadge = "数码博主",
            timeAgo = "3分钟前",
            source = "Xiaomi 15 Ultra",
            content = "实测了半天澎湃OS 的 120Hz 高刷调度，去掉花哨的卡片入场动画之后，纯文字加无边框留白排版的跟手度简直像换了一台手机。#手机体验# #极简设计#",
            repostCount = 42,
            commentCount = 118,
            likeCount = 635,
            isLiked = true,
        ),
        MockWeiboPost(
            id = "mock_02",
            group = "摄影日常",
            authorName = "林深见鹿摄影志",
            authorInitial = "林",
            avatarColor = Color(0xFF5C6BC0),
            verifiedBadge = "人文摄影师",
            timeAgo = "14分钟前",
            source = "Leica Q3",
            content = "傍晚六点半的西湖边，天色刚好落进一片极浅的薰衣草紫里。横向划开这组原图，左边留白对齐正文、滑出去直接通栏破界的感觉真舒服。#晚霞收藏夹# @城市光影计划",
            mediaItems = listOf(
                MockMediaItem("m2_1", "断桥残雪 · 18:32", Color(0xFF6A4C93)),
                MockMediaItem("m2_2", "紫雾湖面 · LIVE", Color(0xFF5A528C), isLivePhoto = true),
                MockMediaItem("m2_3", "长堤夜色 · 19:05", Color(0xFF433A6B)),
            ),
            repostCount = 89,
            commentCount = 64,
            likeCount = 912,
        ),
        MockWeiboPost(
            id = "mock_03",
            group = "科技数码",
            authorName = "开源观察员",
            authorInitial = "开",
            avatarColor = Color(0xFF8E24AA),
            timeAgo = "28分钟前",
            source = "Android 客户端",
            content = "太赞同这条了！客户端就应该把阅读位置和登录态彻底解耦，Cookie 过期重新登录不丢时间线锚点，这才是信息流工具该有的尊重。@极客工具箱",
            repost = MockRepost(
                authorName = "极客工具箱",
                content = "为什么大家越来越怀念早期按时间顺序排列的社交时间线？因为当你知道“向下划就能把昨天漏掉的动态一条不落地看完”时，刷手机才不会变成无止境的焦虑。",
                timeAgo = "1小时前",
            ),
            repostCount = 156,
            commentCount = 93,
            likeCount = 1204,
        ),
        MockWeiboPost(
            id = "mock_04",
            group = "吃瓜资讯",
            authorName = "周末影评人",
            authorInitial = "影",
            avatarColor = Color(0xFF7B1FA2),
            verifiedBadge = "电影博主",
            timeAgo = "46分钟前",
            source = "微博网页版",
            content = "刚看完点映出来，整理了一份无剧透观影指南和配乐彩蛋拆解。这次导演在暗场调色上非常克制，完全没有廉价的死黑高对比，而是用偏冷的暗紫青色去托起人物情绪，大银幕质感拉满。后面三段详细分析留在了全文里……",
            isLongText = true,
            repostCount = 214,
            commentCount = 307,
            likeCount = 1890,
        ),
        MockWeiboPost(
            id = "mock_05",
            group = "摄影日常",
            authorName = "慢速胶片馆",
            authorInitial = "胶",
            avatarColor = Color(0xFF673AB7),
            timeAgo = "1小时前",
            source = "iPhone 16 Pro",
            content = "雨后咖啡馆窗外的 15 秒实拍，静音自动播放配倒计时就够了，等下点进全屏再开声音听雨声。#雨天白噪音#",
            videoPreview = MockVideoPreview(
                title = "雨滴滑过玻璃窗 · 1080P",
                durationText = "00:15",
                accentColor = Color(0xFF3A2D54),
            ),
            repostCount = 31,
            commentCount = 47,
            likeCount = 428,
        ),
        MockWeiboPost(
            id = "mock_06",
            group = "吃瓜资讯",
            authorName = "设计周刊精选",
            authorInitial = "设",
            avatarColor = Color(0xFF9575CD),
            verifiedBadge = "设计美学",
            timeAgo = "2小时前",
            source = "微博轻享版",
            content = "做了一张关于「暗色模式为什么不该用纯黑 #000000」的视觉对比长图，带色相倾向的暗底（比如微紫、微蓝）在 OLED 屏幕上既能抑制拖影，又能让层次感自然浮现。#UI设计# #Material3#",
            mediaItems = listOf(
                MockMediaItem("m6_1", "OLED 暗色层次对比长图", Color(0xFF4A3B69), isLongImage = true),
            ),
            repostCount = 318,
            commentCount = 142,
            likeCount = 2460,
        ),
        MockWeiboPost(
            id = "mock_07",
            group = "科技数码",
            authorName = "小爱同学实验室",
            authorInitial = "爱",
            avatarColor = Color(0xFF6A1B9A),
            timeAgo = "3小时前",
            source = "Xiaomi HyperOS",
            content = "日常刷到好几张外文截图或者长表格时，直接拼成一张图丢给系统识图总结重点，比一张张保存再切 App 省心太多了。期待 @大眼仔 后续把多图拼图直达也接进来！",
            repostCount = 27,
            commentCount = 58,
            likeCount = 384,
        ),
        MockWeiboPost(
            id = "mock_08",
            group = "吃瓜资讯",
            authorName = "深夜食堂记",
            authorInitial = "食",
            avatarColor = Color(0xFF8E67B3),
            timeAgo = "4小时前",
            source = "iPhone 15",
            content = "降温后的第一顿寿喜锅，配一壶热焙茶。顺便转发一下昨天收藏的家庭版酱汁比例，实测照着调完全不会翻车。#今日晚餐#",
            repost = MockRepost(
                authorName = "厨房研究所",
                content = "万能寿喜锅汤底比例：昆布高汤 200ml + 生抽 40ml + 味淋 40ml + 清酒 20ml + 冰糖 10g，小火煮开即可，涮肥牛和无菌蛋绝配。",
                timeAgo = "昨天 21:15",
            ),
            repostCount = 63,
            commentCount = 29,
            likeCount = 517,
        ),
    )
}
