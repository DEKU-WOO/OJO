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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.VolumeOff
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ojo.app.ui.mock.MockMediaItem
import com.ojo.app.ui.mock.MockRepost
import com.ojo.app.ui.mock.MockVideoPreview
import com.ojo.app.ui.mock.MockWeiboPost

private val HighlightTokenRegex = Regex("(#[^#\\s]+#|@[\\u4e00-\\u9fa5A-Za-z0-9_-]+)")

/**
 * Read You borderless airy feed item:
 * - Horizontal margin: 20.dp
 * - Avatar (40.dp) + gap (14.dp) => content left edge at 74.dp
 * - Vertical padding: 16.dp top & bottom
 * - Zero entrance animations for locked 120Hz scrolling
 */
@Composable
fun FeedPostItem(
    post: MockWeiboPost,
    onPostClick: () -> Unit,
    onActionClick: (String) -> Unit,
    onMoreClick: () -> Unit = { onActionClick("更多操作（屏蔽 / 保存全部原图）") },
    modifier: Modifier = Modifier,
) {
    val accentColor = MaterialTheme.colorScheme.primary
    val annotatedBody = remember(post.content, accentColor) {
        highlightWeiboText(post.content, accentColor)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onPostClick)
            .padding(vertical = 16.dp),
    ) {
        // Header + Body row with 20.dp horizontal padding and 14.dp avatar spacing
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.Top,
        ) {
            // Avatar (40.dp)
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(post.avatarColor),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = post.authorInitial,
                    color = Color.White,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                // Author line (top-right intentionally kept clean until Phase 4 AI assistant)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = post.authorName,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (post.verifiedBadge != null) {
                        Text(
                            text = post.verifiedBadge,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(2.dp))

                // Timestamp + Source (13.sp)
                Text(
                    text = "${post.timeAgo} · ${post.source}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                Spacer(modifier = Modifier.height(8.dp))

                // Main body (14.5.sp / 22.sp lineHeight / 0.4.sp letterSpacing)
                Text(
                    text = annotatedBody,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                if (post.isLongText) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "查看全文",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                // Repost block: surfaceContainerLow + 12.dp rounded corners, borderless
                if (post.repost != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    RepostBlock(repost = post.repost)
                }

                // Inline video placeholder
                if (post.videoPreview != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    InlineVideoPlaceholder(
                        video = post.videoPreview,
                        onActionClick = onActionClick,
                    )
                }
            }
        }

        // Full-bleed horizontal media gallery aligned to content left edge (20 + 40 + 14 = 74.dp)
        if (post.mediaItems.isNotEmpty()) {
            Spacer(modifier = Modifier.height(10.dp))
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(start = 74.dp, end = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(items = post.mediaItems, key = { it.id }) { media ->
                    MockMediaCard(
                        media = media,
                        isSingle = post.mediaItems.size == 1,
                        onDownloadClick = { onActionClick("已预留原图下载：${media.label}") },
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Bottom action bar aligned with content left edge (74.dp) and "More" anchored at right
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 74.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            FeedActionButton(
                icon = Icons.Outlined.Repeat,
                count = post.repostCount,
                contentDescription = "转发",
                onClick = { onActionClick("转发 · Phase 2 接入") },
            )
            FeedActionButton(
                icon = Icons.Outlined.ChatBubbleOutline,
                count = post.commentCount,
                contentDescription = "评论",
                onClick = { onActionClick("评论 · Phase 2 接入") },
            )
            FeedActionButton(
                icon = if (post.isLiked) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
                count = post.likeCount,
                tint = if (post.isLiked) {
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

@Composable
private fun RepostBlock(repost: MockRepost) {
    val accentColor = MaterialTheme.colorScheme.primary
    val annotated = remember(repost.authorName, repost.content, accentColor) {
        buildAnnotatedString {
            pushStyle(SpanStyle(color = accentColor, fontWeight = FontWeight.Medium))
            append("@${repost.authorName}")
            pop()
            append("：")
            append(highlightWeiboText(repost.content, accentColor))
        }
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 0.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(
                text = annotated,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = repost.timeAgo,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun MockMediaCard(
    media: MockMediaItem,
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
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        media.accentColor,
                        media.accentColor.copy(alpha = 0.72f),
                    ),
                ),
            ),
    ) {
        Text(
            text = media.label,
            style = MaterialTheme.typography.labelMedium,
            color = Color.White.copy(alpha = 0.92f),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(12.dp),
        )

        // Subtle bottom-right scrim for crisp white icon contrast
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

        if (media.isLivePhoto || media.isLongImage) {
            Text(
                text = if (media.isLivePhoto) "LIVE" else "长图",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(10.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.Black.copy(alpha = 0.38f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }

        // Borderless white linear download icon at bottom-right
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
private fun InlineVideoPlaceholder(
    video: MockVideoPreview,
    onActionClick: (String) -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(12.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        video.accentColor,
                        video.accentColor.copy(alpha = 0.80f),
                    ),
                ),
            ),
    ) {
        Text(
            text = video.title,
            style = MaterialTheme.typography.labelMedium,
            color = Color.White.copy(alpha = 0.88f),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(12.dp),
        )

        Box(
            modifier = Modifier
                .size(44.dp)
                .align(Alignment.Center)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.32f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = "播放预览",
                tint = Color.White,
                modifier = Modifier.size(28.dp),
            )
        }

        // Bottom scrim for countdown + mute + download icons
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.38f)),
                    ),
                ),
        )

        // Monospace countdown at bottom-left
        Text(
            text = video.durationText,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = Color.White,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        )

        // Mute & highest-quality download icons at bottom-right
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
                    .clickable { onActionClick("静音开关 · Phase 1 接入 Media3") }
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
    count >= 10_000 -> String.format(java.util.Locale.US, "%.1f万", count / 10_000f)
    else -> count.toString()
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
