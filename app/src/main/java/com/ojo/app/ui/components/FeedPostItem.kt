package com.ojo.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material.icons.outlined.VolumeOff
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.db.model.MediaType
import com.ojo.app.data.db.model.PostMediaItem
import com.ojo.app.data.db.model.RetweetedPostPayload
import com.ojo.app.data.feed.WeiboFeedParser
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val HighlightTokenRegex = Regex("(#[^#\\s]+#|@[\\u4e00-\\u9fa5A-Za-z0-9_-]+)")
private val FeedJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
}
private val ShortDateTimeFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault())

/**
 * Read You borderless airy feed item backed by real Room [PostEntity]:
 * - Horizontal margin: 20.dp
 * - Avatar (40.dp) + gap (14.dp) => content left edge at 74.dp
 * - Vertical padding: 16.dp top & bottom
 * - Zero entrance animations for locked 120Hz scrolling
 */
@Composable
fun FeedPostItem(
    post: PostEntity,
    onPostClick: () -> Unit,
    onActionClick: (String) -> Unit,
    onRequestLongText: (String) -> Unit,
    onFetchRetweetLongText: suspend (String) -> Result<String>,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accentColor = MaterialTheme.colorScheme.primary
    var isLongTextExpanded by remember(post.id) { mutableStateOf(false) }

    val displayBody = remember(post.textPlain, post.longText, post.isLongText, isLongTextExpanded) {
        if (isLongTextExpanded && !post.longText.isNullOrBlank()) {
            post.longText
        } else {
            WeiboFeedParser.stripTrailingFullTextSuffix(post.textPlain, post.isLongText)
        }
    }
    val annotatedBody = remember(displayBody, accentColor) {
        highlightWeiboText(displayBody, accentColor)
    }

    val mediaItems = remember(post.mediaJson) {
        runCatching { FeedJson.decodeFromString<List<PostMediaItem>>(post.mediaJson) }
            .getOrDefault(emptyList())
    }
    val imageItems = remember(mediaItems) {
        mediaItems.filter { it.type != MediaType.VIDEO }
    }
    val videoItem = remember(mediaItems) {
        mediaItems.firstOrNull { it.type == MediaType.VIDEO }
    }
    val retweeted = remember(post.retweetedJson) {
        post.retweetedJson?.takeIf { it.isNotBlank() }?.let { raw ->
            runCatching { FeedJson.decodeFromString<RetweetedPostPayload>(raw) }.getOrNull()
        }
    }
    val timeAndSource = remember(post.createdAtMillis, post.createdAtRaw, post.source) {
        val timeText = formatRelativeTime(post.createdAtMillis, post.createdAtRaw)
        if (post.source.isNotBlank()) "$timeText · ${post.source}" else timeText
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onPostClick)
            .padding(vertical = 16.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.Top,
        ) {
            // Avatar (40.dp) loaded via Coil with initial fallback
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                if (post.authorAvatarUrl.isNotBlank()) {
                    AsyncImage(
                        model = post.authorAvatarUrl,
                        contentDescription = post.authorName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Text(
                        text = post.authorName.firstOrNull()?.toString() ?: "微",
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                // Header row: Author + Verified badge on left, Dango AI icon on top-right
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Text(
                                text = post.authorName,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (post.authorVerified) {
                                OjoVerifiedBadge(size = 15.5.dp)
                            }
                        }

                        Spacer(modifier = Modifier.height(2.dp))

                        Text(
                            text = timeAndSource,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    OjoDangoAiIcon(
                        onClick = { onActionClick("AI 助手功能将在后续版本正式上线") },
                    )
                }

                if (displayBody.isNotBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = annotatedBody,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }

                if (post.isLongText) {
                    Spacer(modifier = Modifier.height(6.dp))
                    val hasCachedLongText = !post.longText.isNullOrBlank()
                    Text(
                        text = when {
                            isLongTextExpanded -> "收起全文"
                            hasCachedLongText -> "查看全文"
                            else -> "查看全文"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable {
                                if (!isLongTextExpanded && !hasCachedLongText) {
                                    onRequestLongText(post.id)
                                    onActionClick("正在拉取完整长文…")
                                }
                                isLongTextExpanded = !isLongTextExpanded
                            }
                            .padding(vertical = 2.dp, horizontal = 2.dp),
                    )
                }

                if (retweeted != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    RepostBlock(
                        repost = retweeted,
                        onFetchLongText = onFetchRetweetLongText,
                        onActionClick = onActionClick,
                    )
                }

                if (videoItem != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    InlineVideoCard(
                        video = videoItem,
                        onActionClick = onActionClick,
                    )
                }
            }
        }

        // Full-bleed horizontal media gallery aligned to content left edge (74.dp)
        if (imageItems.isNotEmpty()) {
            Spacer(modifier = Modifier.height(10.dp))
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(start = 74.dp, end = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(
                    items = imageItems,
                    key = { index, item -> "${post.id}_img_${index}_${item.bmiddleUrl}" },
                ) { _, media ->
                    PostMediaCard(
                        media = media,
                        isSingle = imageItems.size == 1,
                        onDownloadClick = { onActionClick("原图下载 · Phase 2 接入 MediaStore") },
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Bottom action bar aligned with content left edge (74.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 74.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            FeedActionButton(
                icon = Icons.Outlined.Repeat,
                count = post.repostsCount,
                contentDescription = "转发",
                onClick = { onActionClick("转发 · Phase 2 接入") },
            )
            FeedActionButton(
                icon = Icons.Outlined.ChatBubbleOutline,
                count = post.commentsCount,
                contentDescription = "评论",
                onClick = { onActionClick("评论 · Phase 2 接入") },
            )
            FeedActionButton(
                icon = if (post.liked) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
                count = post.attitudesCount,
                tint = if (post.liked) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                contentDescription = "点赞",
                onClick = { onActionClick("点赞 · Phase 2 接入") },
            )
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(onClick = onMoreClick)
                    .padding(6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.MoreVert,
                    contentDescription = "更多",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }

    HorizontalDivider(
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}

/**
 * Clickable timeline gap divider for Gap Loading when pull-to-refresh detects missing posts.
 */
@Composable
fun FeedGapItem(
    isLoading: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 0.dp,
        modifier = modifier
            .fillMaxWidth()
            .clickable(enabled = !isLoading, onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(15.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "正在补齐未读断层微博…",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            } else {
                Icon(
                    imageVector = Icons.Outlined.UnfoldMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "还有更多未读微博，点击向下加载",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
    HorizontalDivider(
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}

@Composable
private fun RepostBlock(
    repost: RetweetedPostPayload,
    onFetchLongText: suspend (String) -> Result<String>,
    onActionClick: (String) -> Unit,
) {
    val accentColor = MaterialTheme.colorScheme.primary
    val scope = rememberCoroutineScope()
    var isExpanded by remember(repost.id) { mutableStateOf(false) }
    var isLoadingLongText by remember(repost.id) { mutableStateOf(false) }
    var fetchedLongText by remember(repost.id) { mutableStateOf(repost.longText) }

    val cleanedShort = remember(repost.textPlain, repost.isLongText) {
        WeiboFeedParser.stripTrailingFullTextSuffix(repost.textPlain, repost.isLongText)
    }
    val effectiveBody = remember(cleanedShort, fetchedLongText, isExpanded) {
        if (isExpanded && !fetchedLongText.isNullOrBlank()) {
            fetchedLongText.orEmpty()
        } else {
            cleanedShort
        }
    }
    val annotatedBody = remember(effectiveBody, accentColor) {
        highlightWeiboText(effectiveBody, accentColor)
    }
    val repostImages = remember(repost.media) {
        repost.media.filter { it.type != MediaType.VIDEO }
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 0.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    text = "@${repost.authorName}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = accentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (repost.authorVerified) {
                    OjoVerifiedBadge(size = 14.5.dp)
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = annotatedBody,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )

            if (repost.isLongText) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(enabled = !isLoadingLongText) {
                            if (isExpanded) {
                                isExpanded = false
                            } else if (!fetchedLongText.isNullOrBlank()) {
                                isExpanded = true
                            } else if (repost.id.isNotBlank()) {
                                isLoadingLongText = true
                                scope.launch {
                                    onFetchLongText(repost.id)
                                        .onSuccess { full ->
                                            fetchedLongText = full
                                            isExpanded = true
                                        }
                                        .onFailure { t ->
                                            onActionClick(t.message ?: "原博全文拉取失败")
                                        }
                                    isLoadingLongText = false
                                }
                            }
                        }
                        .padding(vertical = 2.dp, horizontal = 2.dp),
                ) {
                    if (isLoadingLongText) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(13.dp),
                            strokeWidth = 1.8.dp,
                            color = accentColor,
                        )
                    }
                    Text(
                        text = when {
                            isLoadingLongText -> "正在加载全文…"
                            isExpanded -> "收起全文"
                            else -> "查看全文"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = accentColor,
                    )
                }
            }

            if (repostImages.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    itemsIndexed(
                        items = repostImages.take(4),
                        key = { idx, item -> "rt_${repost.id}_${idx}_${item.bmiddleUrl}" },
                    ) { _, img ->
                        AsyncImage(
                            model = img.bmiddleUrl,
                            contentDescription = "原博配图",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(92.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainer),
                        )
                    }
                }
            }
            if (repost.createdAtMillis > 0L || repost.createdAtRaw.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = formatRelativeTime(repost.createdAtMillis, repost.createdAtRaw),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PostMediaCard(
    media: PostMediaItem,
    isSingle: Boolean,
    onDownloadClick: () -> Unit,
) {
    val cardWidth = if (isSingle) 248.dp else 196.dp
    val cardHeight = if (isSingle) 176.dp else 156.dp

    Box(
        modifier = Modifier
            .width(cardWidth)
            .height(cardHeight)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer),
    ) {
        AsyncImage(
            model = media.bmiddleUrl,
            contentDescription = "微博配图",
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.34f)),
                    ),
                ),
        )

        val badgeLabel = when {
            media.type == MediaType.LIVE_PHOTO -> "LIVE"
            media.type == MediaType.GIF -> "GIF"
            media.isUltraLongImage -> "长图"
            else -> null
        }
        if (badgeLabel != null) {
            Text(
                text = badgeLabel,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(10.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.Black.copy(alpha = 0.42f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }

        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(6.dp)
                .clip(CircleShape)
                .clickable(onClick = onDownloadClick)
                .padding(6.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.Download,
                contentDescription = "下载原图",
                tint = Color.White,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun InlineVideoCard(
    video: PostMediaItem,
    onActionClick: (String) -> Unit,
) {
    val durationText = remember(video.videoDurationSeconds) {
        val total = video.videoDurationSeconds.coerceAtLeast(0)
        val mins = total / 60
        val secs = total % 60
        String.format(Locale.US, "%02d:%02d", mins, secs)
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        if (video.bmiddleUrl.isNotBlank()) {
            AsyncImage(
                model = video.bmiddleUrl,
                contentDescription = "视频封面",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }

        Box(
            modifier = Modifier
                .size(44.dp)
                .align(Alignment.Center)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.36f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = "播放预览",
                tint = Color.White,
                modifier = Modifier.size(28.dp),
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.40f)),
                    ),
                ),
        )

        Text(
            text = durationText,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = Color.White,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        )

        Row(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { onActionClick("内联静音播放 · 下一步接入 Media3") }
                    .padding(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.VolumeOff,
                    contentDescription = "静音切换",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp),
                )
            }
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable { onActionClick("最高清视频下载 · Download/OJO/Videos") }
                    .padding(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Download,
                    contentDescription = "下载视频",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun FeedActionButton(
    icon: ImageVector,
    count: Int,
    contentDescription: String,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(17.dp),
        )
        Text(
            text = formatCount(count),
            style = MaterialTheme.typography.labelMedium,
            color = tint,
        )
    }
}

private fun formatCount(count: Int): String = when {
    count >= 10_000 -> String.format(Locale.US, "%.1f万", count / 10_000f)
    else -> count.toString()
}

private fun formatRelativeTime(createdAtMillis: Long, rawFallback: String): String {
    if (createdAtMillis <= 0L) return rawFallback.ifBlank { "刚刚" }
    val diffSec = (System.currentTimeMillis() - createdAtMillis) / 1000L
    return when {
        diffSec < 60L -> "刚刚"
        diffSec < 3_600L -> "${diffSec / 60L}分钟前"
        diffSec < 86_400L -> "${diffSec / 3_600L}小时前"
        else -> ShortDateTimeFormatter.format(Instant.ofEpochMilli(createdAtMillis))
    }
}

private fun highlightWeiboText(text: String, accentColor: Color): AnnotatedString =
    buildAnnotatedString {
        append(text)
        HighlightTokenRegex.findAll(text).forEach { match ->
            addStyle(
                style = SpanStyle(color = accentColor, fontWeight = FontWeight.Medium),
                start = match.range.first,
                end = match.range.last + 1,
            )
        }
    }
