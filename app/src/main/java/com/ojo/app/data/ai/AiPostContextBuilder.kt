package com.ojo.app.data.ai

import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.db.model.MediaType
import com.ojo.app.data.db.model.PostMediaItem
import com.ojo.app.data.db.model.RetweetedPostPayload
import com.ojo.app.data.detail.WeiboCommentItem
import com.ojo.app.data.feed.WeiboFeedParser
import kotlinx.serialization.json.Json

/**
 * Shared prompt & context packer for both System AI (XiaoAI) and future Custom API mode.
 *
 * Packs:
 * 1. Concise Chinese summary + reply comment generation instruction
 * 2. Author nickname & post body (preferring full `longText`)
 * 3. Retweeted original post (if any)
 * 4. Optional top 5 high-like comments when [includeTopComments] is enabled
 * 5. Soft truncation around ~2000 chars for ultra-long repost chains
 */
object AiPostContextBuilder {
    private const val MAX_BODY_CHARS = 2_000
    private const val MAX_TOP_COMMENTS = 5
    private const val MAX_SINGLE_COMMENT_CHARS = 180

    private const val DEFAULT_POST_INSTRUCTION =
        "请帮我快速总结这条微博的核心内容与背景脉络，提炼吃瓜看点/关键信息，并给出 2~3 条自然不油腻的高情商评论候选。"

    private const val DEFAULT_SINGLE_IMAGE_INSTRUCTION =
        "请帮我解读这张图片里的关键信息、文字内容与背景语境，如果有梗或值得吐槽的点也一并说明。"

    private val contextJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun decodePostMedia(post: PostEntity): List<PostMediaItem> {
        val ownMedia = runCatching {
            contextJson.decodeFromString<List<PostMediaItem>>(post.mediaJson)
        }.getOrDefault(emptyList())
        if (ownMedia.isNotEmpty()) return ownMedia

        val rt = decodeRetweet(post)
        return rt?.media.orEmpty()
    }

    fun decodeRetweet(post: PostEntity): RetweetedPostPayload? =
        post.retweetedJson?.takeIf { it.isNotBlank() }?.let { raw ->
            runCatching { contextJson.decodeFromString<RetweetedPostPayload>(raw) }.getOrNull()
        }

    fun buildPostPrompt(
        post: PostEntity,
        preparedMedia: AiPreparedMedia?,
        includeTopComments: Boolean,
        topComments: List<WeiboCommentItem> = emptyList(),
    ): String = buildString {
        appendLine(DEFAULT_POST_INSTRUCTION)
        if (preparedMedia != null) {
            when {
                preparedMedia.usedVideoCover ->
                    appendLine("（注：附带图片为该视频微博的封面截图，非完整视频）")
                preparedMedia.isCollage ->
                    appendLine("（注：附带图片为原博共 ${preparedMedia.imageCount} 张配图按顺序拼接的网格图，左上角有数字序号 1~${preparedMedia.imageCount}）")
                preparedMedia.usedGifFrame ->
                    appendLine("（注：附带图片为动图 GIF 的静态首帧）")
            }
        }
        appendLine()

        val author = post.authorName.ifBlank { "微博用户" }
        appendLine("【博主】@$author")

        val mainText = resolvePostBody(post)
        val rt = decodeRetweet(post)

        val contentBlock = buildString {
            if (mainText.isNotBlank()) {
                appendLine("【正文】")
                appendLine(mainText)
            }
            if (rt != null) {
                val rtAuthor = rt.authorName.ifBlank { "原博主" }
                val rtBody = resolveRetweetBody(rt)
                if (rtBody.isNotBlank() || rt.linkCard != null) {
                    appendLine()
                    appendLine("【转发原博】@$rtAuthor")
                    if (rtBody.isNotBlank()) {
                        appendLine(rtBody)
                    }
                    rt.linkCard?.title?.takeIf { it.isNotBlank() }?.let { cardTitle ->
                        appendLine("（附链接：$cardTitle）")
                    }
                }
            }
        }.trim()

        val safeContent = truncateWithNotice(contentBlock, MAX_BODY_CHARS)
        if (safeContent.isNotBlank()) {
            appendLine(safeContent)
        } else {
            val hasVideo = decodePostMedia(post).any { it.type == MediaType.VIDEO }
            appendLine(if (hasVideo) "（无文字正文，为视频微博）" else "（无文字正文）")
        }

        if (includeTopComments && topComments.isNotEmpty()) {
            val picked = topComments
                .filter { it.textPlain.isNotBlank() }
                .sortedByDescending { it.likesCount }
                .take(MAX_TOP_COMMENTS)
            if (picked.isNotEmpty()) {
                appendLine()
                appendLine("【前 ${picked.size} 条高赞评论】")
                picked.forEachIndexed { idx, comment ->
                    val name = comment.authorName.ifBlank { "网友" }
                    val cleanText = comment.textPlain
                        .replace('\n', ' ')
                        .replace(Regex("""\s+"""), " ")
                        .trim()
                        .let {
                            if (it.length > MAX_SINGLE_COMMENT_CHARS) {
                                it.take(MAX_SINGLE_COMMENT_CHARS) + "…"
                            } else {
                                it
                            }
                        }
                    val likeSuffix = if (comment.likesCount > 0) "（${comment.likesCount}赞）" else ""
                    appendLine("${idx + 1}. $name$likeSuffix：$cleanText")
                }
            }
        }
    }.trim()

    fun buildSingleImagePrompt(
        sourcePost: PostEntity?,
        preparedMedia: AiPreparedMedia?,
    ): String = buildString {
        appendLine(DEFAULT_SINGLE_IMAGE_INSTRUCTION)
        if (preparedMedia?.usedGifFrame == true) {
            appendLine("（注：当前为 GIF 动图静态首帧）")
        }
        if (sourcePost != null) {
            val author = sourcePost.authorName.ifBlank { "微博用户" }
            val body = resolvePostBody(sourcePost)
            appendLine()
            appendLine("【来源微博】@$author")
            if (body.isNotBlank()) {
                appendLine(truncateWithNotice(body, 600))
            }
        }
    }.trim()

    fun buildSelectionPrompt(
        selectedText: String,
        sourcePost: PostEntity?,
    ): String = buildString {
        appendLine("请解释以下选中的文字（含语义、背景语境、出处或网络梗）：")
        appendLine("「${selectedText.trim()}」")
        if (sourcePost != null) {
            val author = sourcePost.authorName.ifBlank { "微博用户" }
            val briefBody = truncateWithNotice(resolvePostBody(sourcePost), 420)
            if (briefBody.isNotBlank()) {
                appendLine()
                appendLine("【所在微博背景】@$author：$briefBody")
            }
        }
    }.trim()

    private fun resolvePostBody(post: PostEntity): String {
        val raw = if (!post.longText.isNullOrBlank()) {
            post.longText
        } else {
            WeiboFeedParser.stripTrailingFullTextSuffix(post.textPlain, post.isLongText)
        }
        return WeiboFeedParser.stripTrailingVideoLinkSuffix(raw).trim()
    }

    private fun resolveRetweetBody(rt: RetweetedPostPayload): String {
        val raw = if (!rt.longText.isNullOrBlank()) {
            rt.longText
        } else {
            WeiboFeedParser.stripTrailingFullTextSuffix(rt.textPlain, rt.isLongText)
        }
        return WeiboFeedParser.stripTrailingVideoLinkSuffix(raw).trim()
    }

    private fun truncateWithNotice(text: String, maxChars: Int): String {
        if (text.length <= maxChars) return text
        return text.take(maxChars).trimEnd() + "\n…（内容较长，已截断）"
    }
}
