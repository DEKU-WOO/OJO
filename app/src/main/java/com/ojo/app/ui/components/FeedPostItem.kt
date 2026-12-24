package com.ojo.app.ui.components

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material.icons.outlined.VolumeOff
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.allowRgb565
import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.db.model.ExternalLinkCard
import com.ojo.app.data.db.model.MediaType
import com.ojo.app.data.db.model.PostMediaItem
import com.ojo.app.data.db.model.RetweetedPostPayload
import com.ojo.app.data.feed.WeiboFeedParser
import com.ojo.app.data.feed.WeiboWebLink
import com.ojo.app.data.feed.WeiboWebLinkHelper
import com.ojo.app.ui.ai.LocalAiEnabled
import com.ojo.app.ui.ai.LocalAiPostTrigger
import com.ojo.app.data.media.LocalPreferBmiddleFeedImages
import com.ojo.app.data.media.MediaQualityManager
import com.ojo.app.data.media.OjoPlayerPool
import com.ojo.app.ui.media.LocalActiveInlineVideoPostId
import com.ojo.app.ui.media.LocalFullscreenVideoActive
import com.ojo.app.ui.media.LocalMediaQualityConfig
import com.ojo.app.ui.media.LocalOjoNetworkType
import com.ojo.app.ui.media.LocalOnDownloadVideo
import com.ojo.app.ui.media.LocalOnOpenFullscreenVideo
import com.ojo.app.ui.media.VideoPlayerRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

val LocalOnTopicClick = compositionLocalOf<((String) -> Unit)?> { null }
val LocalOnOpenWebUrl = compositionLocalOf<((String) -> Unit)?> { null }

private val HighlightTokenRegex = Regex("(#[^#\\s]+#|@[\\u4e00-\\u9fa5A-Za-z0-9_-]+)")
private val ShortDateTimeFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault())
private val ExactDateTimeFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault())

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
    onFavoriteClick: () -> Unit,
    onRequestLongText: (String) -> Unit,
    onFetchRetweetLongText: suspend (String) -> Result<String>,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLikeClick: (() -> Unit)? = null,
    onCommentClick: (() -> Unit)? = null,
    onRepostClick: (() -> Unit)? = null,
    onRetweetClick: ((RetweetedPostPayload) -> Unit)? = null,
    onAuthorClick: ((String) -> Unit)? = null,
    onRetweetAuthorClick: ((String) -> Unit)? = null,
    onImageClick: ((images: List<PostMediaItem>, initialIndex: Int) -> Unit)? = null,
    onDownloadImageClick: ((media: PostMediaItem) -> Unit)? = null,
    isTextSelectable: Boolean = false,
) {
    val accentColor = MaterialTheme.colorScheme.primary
    val onTopicClick = LocalOnTopicClick.current
    val haptic = LocalHapticFeedback.current
    var isLongTextExpanded by remember(post.id) { mutableStateOf(false) }

    val mediaItems = remember(post.mediaJson) {
        FeedPostRenderCache.decodeMediaList(post.mediaJson)
    }
    val imageItems = remember(mediaItems) {
        mediaItems.filter { it.type != MediaType.VIDEO }
    }
    val videoItem = remember(mediaItems) {
        mediaItems.firstOrNull { it.type == MediaType.VIDEO }
    }

    val displayBody = remember(post.textPlain, post.longText, post.isLongText, isLongTextExpanded, videoItem != null) {
        val base = if (isLongTextExpanded && !post.longText.isNullOrBlank()) {
            post.longText
        } else {
            WeiboFeedParser.stripTrailingFullTextSuffix(post.textPlain, post.isLongText)
        }
        if (videoItem != null) WeiboFeedParser.stripTrailingVideoLinkSuffix(base) else base
    }
    val webLinks = remember(post.textHtml, post.longTextHtml, isLongTextExpanded) {
        val activeHtml = if (isLongTextExpanded && !post.longTextHtml.isNullOrBlank()) {
            post.longTextHtml
        } else {
            post.textHtml
        }
        FeedPostRenderCache.extractWebLinks(activeHtml)
    }
    val retweeted = remember(post.retweetedJson) {
        FeedPostRenderCache.decodeRetweeted(post.retweetedJson)
    }
    val timeAndSource = remember(post.createdAtMillis, post.createdAtRaw, post.regionName, post.source) {
        formatPostMetaLine(
            createdAtMillis = post.createdAtMillis,
            createdAtRaw = post.createdAtRaw,
            regionName = post.regionName,
            source = post.source,
        )
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onPostClick)
                .padding(vertical = 16.dp),
        ) {
        // Header row: 40.dp avatar vertically centered with two-line author/time block, 10.dp horizontal gap
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Avatar (40.dp) loaded via Coil with initial fallback
            val authorClickable = if (onAuthorClick != null && post.authorId.isNotBlank()) {
                Modifier.clickable { onAuthorClick(post.authorId) }
            } else {
                Modifier
            }
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .then(authorClickable),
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

            Spacer(modifier = Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                // Author line (15.sp SemiBold) + 14.dp mooncake verified badge, with Dango AI icon bottom-aligned to author line
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .align(Alignment.Bottom),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text(
                            text = post.authorName,
                            fontSize = 15.sp,
                            lineHeight = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .then(
                                    if (onAuthorClick != null && post.authorId.isNotBlank()) {
                                        Modifier
                                            .clip(RoundedCornerShape(4.dp))
                                            .clickable { onAuthorClick(post.authorId) }
                                    } else {
                                        Modifier
                                    },
                                ),
                        )
                        if (post.authorVerified) {
                            OjoVerifiedBadge(size = 14.dp)
                        }
                    }

                    val aiEnabled = LocalAiEnabled.current
                    val aiPostTrigger = LocalAiPostTrigger.current
                    if (aiEnabled) {
                        Spacer(modifier = Modifier.width(6.dp))

                        OjoDangoAiIcon(
                            onClick = {
                                if (aiPostTrigger != null) {
                                    aiPostTrigger(post, null)
                                } else {
                                    onActionClick("AI 助手暂不可用")
                                }
                            },
                            iconSize = 19.dp,
                            touchTargetSize = 22.dp,
                            modifier = Modifier.align(Alignment.Bottom),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(2.dp))

                Text(
                    text = timeAndSource,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Body, long-text toggle, repost block & inline video aligned to content left edge (70.dp = 20 + 40 + 10)
        // Preserve generous 10.dp vertical spacing between header block and body text
        if (displayBody.isNotBlank() || post.isLongText || retweeted != null || videoItem != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 70.dp, end = 20.dp),
            ) {
                if (displayBody.isNotBlank()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    WeiboBodyText(
                        text = displayBody,
                        accentColor = accentColor,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        webLinks = webLinks,
                        onTopicClick = onTopicClick,
                        onBodyClick = onPostClick,
                    )
                }

                if (post.isLongText) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "查看全文",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(onClick = onPostClick)
                            .padding(vertical = 2.dp, horizontal = 2.dp),
                    )
                }

                if (retweeted != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    RepostBlock(
                        repost = retweeted,
                        onFetchLongText = onFetchRetweetLongText,
                        onActionClick = onActionClick,
                        onClick = if (onRetweetClick != null && retweeted.id.isNotBlank()) {
                            { onRetweetClick(retweeted) }
                        } else {
                            null
                        },
                        onAuthorClick = onRetweetAuthorClick,
                        onImageClick = onImageClick,
                        onDownloadImageClick = onDownloadImageClick,
                    )
                }

                if (videoItem != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    InlineVideoCard(
                        video = videoItem,
                        onActionClick = onActionClick,
                        postId = post.id,
                    )
                }
            }
        }

        // Full-bleed horizontal media gallery aligned to content left edge (70.dp)
        // Unified base width (80% of content column) + 3-tier aspect ratio (4:3 / 1:1 / 3:4)
        // Fixed gallery row height across mixed ratios to prevent vertical jumping during horizontal scroll
        if (imageItems.isNotEmpty()) {
            Spacer(modifier = Modifier.height(10.dp))
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val maxContentWidth = (maxWidth - 70.dp - 20.dp).coerceAtLeast(160.dp)
                val baseWidth = (maxContentWidth * GALLERY_BASE_WIDTH_FRACTION).coerceAtLeast(120.dp)
                val maxItemHeight = FEED_GALLERY_MAX_ITEM_HEIGHT
                val galleryHeight = remember(imageItems, baseWidth) {
                    imageItems.maxOf { resolveGalleryItemHeight(it, baseWidth, maxItemHeight) }
                }
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(galleryHeight),
                    contentPadding = PaddingValues(start = 70.dp, end = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    itemsIndexed(
                        items = imageItems,
                        key = { index, item -> "${post.id}_img_${index}_${item.bmiddleUrl}" },
                    ) { index, media ->
                        val itemHeight = remember(media.width, media.height, baseWidth) {
                            resolveGalleryItemHeight(media, baseWidth, maxItemHeight)
                        }
                        PostMediaCard(
                            media = media,
                            cardWidth = baseWidth,
                            cardHeight = itemHeight,
                            cornerRadius = 12.dp,
                            onClick = if (onImageClick != null) {
                                { onImageClick(imageItems, index) }
                            } else {
                                null
                            },
                            onDownloadClick = {
                                if (onDownloadImageClick != null) {
                                    onDownloadImageClick(media)
                                } else {
                                    onActionClick("原图下载 · 正在准备")
                                }
                            },
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Equal 5-slot bottom action bar aligned with content left edge (70.dp) to right edge
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 64.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                FeedActionButton(
                    icon = Icons.Outlined.Repeat,
                    count = post.repostsCount,
                    contentDescription = "转发",
                    onClick = {
                        if (onRepostClick != null) {
                            onRepostClick()
                        } else {
                            onPostClick()
                        }
                    },
                )
            }
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                FeedActionButton(
                    icon = Icons.Outlined.ChatBubbleOutline,
                    count = post.commentsCount,
                    contentDescription = "评论",
                    onClick = {
                        if (onCommentClick != null) {
                            onCommentClick()
                        } else {
                            onPostClick()
                        }
                    },
                )
            }
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                val likeTint = if (post.liked) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
                FeedActionCustomButton(
                    count = post.attitudesCount,
                    tint = likeTint,
                    onClick = {
                        if (onLikeClick != null) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onLikeClick()
                        } else {
                            Unit
                        }
                    },
                ) {
                    OjoThumbUpIcon(
                        liked = post.liked,
                        size = 18.dp,
                        tint = likeTint,
                    )
                }
            }
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onFavoriteClick()
                        }
                        .padding(6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    OjoFavoriteStarIcon(
                        favorited = post.favorited,
                        size = 18.5.dp,
                    )
                }
            }
            Box(modifier = Modifier.weight(0.75f), contentAlignment = Alignment.CenterEnd) {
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
                        modifier = Modifier.size(18.5.dp),
                    )
                }
            }
        }
        }
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant,
        )
    }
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
                OjoDangoWaveLoadingIndicator(compact = true)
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
internal fun RepostBlock(
    repost: RetweetedPostPayload,
    onFetchLongText: suspend (String) -> Result<String>,
    onActionClick: (String) -> Unit,
    onClick: (() -> Unit)? = null,
    onAuthorClick: ((String) -> Unit)? = null,
    onImageClick: ((images: List<PostMediaItem>, initialIndex: Int) -> Unit)? = null,
    onDownloadImageClick: ((media: PostMediaItem) -> Unit)? = null,
    isTextSelectable: Boolean = false,
) {
    val accentColor = MaterialTheme.colorScheme.primary
    val scope = rememberCoroutineScope()
    var isExpanded by remember(repost.id) { mutableStateOf(false) }
    var isLoadingLongText by remember(repost.id) { mutableStateOf(false) }
    var fetchedLongText by remember(repost.id) { mutableStateOf(repost.longText) }

    val repostImages = remember(repost.media) {
        repost.media.filter { it.type != MediaType.VIDEO }
    }
    val repostVideo = remember(repost.media) {
        repost.media.firstOrNull { it.type == MediaType.VIDEO }
    }
    val cleanedShort = remember(repost.textPlain, repost.isLongText, repostVideo != null) {
        val base = WeiboFeedParser.stripTrailingFullTextSuffix(repost.textPlain, repost.isLongText)
        if (repostVideo != null) WeiboFeedParser.stripTrailingVideoLinkSuffix(base) else base
    }
    val effectiveBody = remember(cleanedShort, fetchedLongText, isExpanded, repostVideo != null) {
        val raw = if (isExpanded && !fetchedLongText.isNullOrBlank()) {
            fetchedLongText.orEmpty()
        } else {
            cleanedShort
        }
        if (repostVideo != null) WeiboFeedParser.stripTrailingVideoLinkSuffix(raw) else raw
    }
    val onTopicClick = LocalOnTopicClick.current
    val context = LocalContext.current
    val repostWebLinks = remember(repost.textHtml) {
        FeedPostRenderCache.extractWebLinks(repost.textHtml)
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) {
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onClick)
                } else {
                    Modifier
                },
            ),
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    text = "@${repost.authorName}",
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = accentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .then(
                            if (onAuthorClick != null && repost.authorId.isNotBlank()) {
                                Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .clickable { onAuthorClick(repost.authorId) }
                            } else {
                                Modifier
                            },
                        ),
                )
                if (repost.authorVerified) {
                    OjoVerifiedBadge(size = 13.dp)
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            if (isTextSelectable) {
                SelectionContainer {
                    WeiboBodyText(
                        text = effectiveBody,
                        accentColor = accentColor,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        webLinks = repostWebLinks,
                        onTopicClick = onTopicClick,
                        onBodyClick = onClick,
                    )
                }
            } else {
                WeiboBodyText(
                    text = effectiveBody,
                    accentColor = accentColor,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    webLinks = repostWebLinks,
                    onTopicClick = onTopicClick,
                    onBodyClick = onClick,
                )
            }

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
                        OjoDangoWaveLoadingIndicator(compact = true)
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

            // Horizontal image gallery inside repost: unified 80% base width + 3-tier ratio + fixed max row height
            if (repostImages.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val baseWidth = (maxWidth * GALLERY_BASE_WIDTH_FRACTION).coerceAtLeast(110.dp)
                    val maxItemHeight = REPOST_GALLERY_MAX_ITEM_HEIGHT
                    val galleryHeight = remember(repostImages, baseWidth) {
                        repostImages.maxOf { resolveGalleryItemHeight(it, baseWidth, maxItemHeight) }
                    }
                    LazyRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(galleryHeight),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        itemsIndexed(
                            items = repostImages,
                            key = { idx, item -> "rt_${repost.id}_${idx}_${item.bmiddleUrl}" },
                        ) { idx, img ->
                            val itemHeight = remember(img.width, img.height, baseWidth) {
                                resolveGalleryItemHeight(img, baseWidth, maxItemHeight)
                            }
                            PostMediaCard(
                                media = img,
                                cardWidth = baseWidth,
                                cardHeight = itemHeight,
                                cornerRadius = 10.dp,
                                onClick = if (onImageClick != null) {
                                    { onImageClick(repostImages, idx) }
                                } else {
                                    null
                                },
                                onDownloadClick = {
                                    if (onDownloadImageClick != null) {
                                        onDownloadImageClick(img)
                                    } else {
                                        onActionClick("原图下载 · 正在准备")
                                    }
                                },
                            )
                        }
                    }
                }
            }

            // Retweeted inline video card
            if (repostVideo != null) {
                Spacer(modifier = Modifier.height(10.dp))
                InlineVideoCard(
                    video = repostVideo,
                    onActionClick = onActionClick,
                    postId = "rt_${repost.id}",
                )
            }

            // Retweeted external webpage / article / topic summary card
            val linkCard = repost.linkCard
            if (linkCard != null && repostVideo == null) {
                Spacer(modifier = Modifier.height(10.dp))
                val cardTopicName = remember(linkCard) { extractTopicNameFromCard(linkCard) }
                ExternalLinkSummaryCard(
                    card = linkCard,
                    onClick = {
                        if (!cardTopicName.isNullOrBlank() && onTopicClick != null) {
                            onTopicClick(cardTopicName)
                        } else if (linkCard.url.isNotBlank()) {
                            val opened = runCatching {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(linkCard.url)).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                context.startActivity(intent)
                            }.isSuccess
                            if (!opened) {
                                onActionClick("无法打开链接：${linkCard.url}")
                            }
                        }
                    },
                )
            }

            if (repost.createdAtMillis > 0L || repost.createdAtRaw.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = formatRelativeTime(repost.createdAtMillis, repost.createdAtRaw),
                    fontSize = 11.5.sp,
                    lineHeight = 15.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ExternalLinkSummaryCard(
    card: ExternalLinkCard,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                if (card.coverUrl.isNotBlank()) {
                    AsyncImage(
                        model = card.coverUrl,
                        contentDescription = card.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        imageVector = Icons.Outlined.Link,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = card.title,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = card.subtitle.ifBlank { card.typeLabel },
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun PostMediaCard(
    media: PostMediaItem,
    cardWidth: Dp,
    cardHeight: Dp,
    cornerRadius: Dp = 12.dp,
    onClick: (() -> Unit)? = null,
    onDownloadClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .width(cardWidth)
            .height(cardHeight)
            .clip(RoundedCornerShape(cornerRadius))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    ) {
        FallbackMediaAsyncImage(
            media = media,
            contentDescription = "微博配图",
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

@OptIn(UnstableApi::class)
@Composable
internal fun InlineVideoCard(
    video: PostMediaItem,
    onActionClick: (String) -> Unit,
    postId: String = "",
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val qualityConfig = LocalMediaQualityConfig.current
    val networkType = LocalOjoNetworkType.current
    val activeInlineVideoId = LocalActiveInlineVideoPostId.current
    val fullscreenVideoActive = LocalFullscreenVideoActive.current
    val onOpenFullscreen = LocalOnOpenFullscreenVideo.current
    val onDownloadVideo = LocalOnDownloadVideo.current

    val playerState by OjoPlayerPool.state.collectAsStateWithLifecycle()
    val dedupedVariants = remember(video.videoVariants) {
        WeiboFeedParser.dedupeVideoVariants(video.videoVariants)
    }
    val preferredVariant = remember(dedupedVariants, qualityConfig, networkType) {
        MediaQualityManager.selectPreferredVideoVariant(dedupedVariants, qualityConfig, networkType)
    }

    val isThisActiveInline = postId.isNotBlank() &&
        postId == activeInlineVideoId &&
        !fullscreenVideoActive &&
        preferredVariant != null

    val isBoundToThisPost = postId.isNotBlank() && playerState.activePostId == postId
    val isEndedHere = isBoundToThisPost && playerState.isEnded
    // Reset local surface-rendered flag whenever returning from fullscreen or entering ended state
    // so an un-rendered SurfaceView never flashes a black box over the cover image.
    var inlineSurfaceRendered by remember(postId, fullscreenVideoActive, isThisActiveInline, isEndedHere) {
        mutableStateOf(false)
    }
    val shouldMountPlayerView = isThisActiveInline && isBoundToThisPost && !isEndedHere
    val showVideoSurface = shouldMountPlayerView && inlineSurfaceRendered

    LaunchedEffect(isThisActiveInline, postId, preferredVariant?.url) {
        if (isThisActiveInline && preferredVariant != null) {
            val shouldMute = if (OjoPlayerPool.state.value.activePostId == postId) {
                OjoPlayerPool.state.value.isMuted
            } else {
                true
            }
            OjoPlayerPool.prepareOrReuse(
                context = context,
                postId = postId,
                variants = dedupedVariants,
                preferredVariant = preferredVariant,
                muted = shouldMute,
                fallbackWidth = video.width,
                fallbackHeight = video.height,
            )
        }
    }

    val activePlayerForListener = if (shouldMountPlayerView) OjoPlayerPool.currentPlayer else null
    DisposableEffect(activePlayerForListener, postId, fullscreenVideoActive, shouldMountPlayerView) {
        val player = activePlayerForListener
        if (player == null) {
            onDispose {}
        } else {
            val listener = object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    inlineSurfaceRendered = true
                }
            }
            player.addListener(listener)
            onDispose {
                player.removeListener(listener)
            }
        }
    }

    // Fallback: if player is already playing & ready after returning from fullscreen without re-emitting
    // onRenderedFirstFrame, reveal the live surface shortly after Surface attachment.
    LaunchedEffect(activePlayerForListener, shouldMountPlayerView, playerState.isPlaying, inlineSurfaceRendered) {
        val player = activePlayerForListener ?: return@LaunchedEffect
        if (shouldMountPlayerView && playerState.isPlaying && !inlineSurfaceRendered) {
            delay(180L)
            if (player.isPlaying && player.playbackState == Player.STATE_READY) {
                inlineSurfaceRendered = true
            }
        }
    }

    // Track real-time remaining countdown while bound and playing
    var remainingSeconds by remember(video.videoDurationSeconds, postId) {
        mutableLongStateOf(video.videoDurationSeconds.coerceAtLeast(0).toLong())
    }
    LaunchedEffect(isThisActiveInline, isBoundToThisPost, playerState.isPlaying, playerState.isEnded) {
        if (isThisActiveInline && isBoundToThisPost) {
            while (true) {
                val player = OjoPlayerPool.currentPlayer
                if (player != null) {
                    val durMs = player.duration.takeIf { it > 0L }
                        ?: (video.videoDurationSeconds * 1000L)
                    val posMs = player.currentPosition.coerceAtLeast(0L)
                    if (durMs > 0L) {
                        remainingSeconds = ((durMs - posMs).coerceAtLeast(0L) + 500L) / 1000L
                    }
                }
                if (!playerState.isPlaying) break
                delay(500L)
            }
        } else {
            remainingSeconds = video.videoDurationSeconds.coerceAtLeast(0).toLong()
        }
    }

    val durationText = remember(remainingSeconds) {
        val total = remainingSeconds.coerceAtLeast(0L)
        val mins = total / 60L
        val secs = total % 60L
        String.format(Locale.US, "%02d:%02d", mins, secs)
    }
    val isMutedDisplay = if (isBoundToThisPost) playerState.isMuted else true
    val displayRatio = remember(video.width, video.height) {
        resolveInlineVideoAspectRatio(video.width, video.height)
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(displayRatio)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable {
                if ((preferredVariant != null || postId.isNotBlank()) && onOpenFullscreen != null) {
                    onOpenFullscreen(
                        VideoPlayerRequest(
                            postId = postId.ifBlank { preferredVariant?.url.orEmpty() },
                            media = video.copy(videoVariants = dedupedVariants),
                        ),
                    )
                } else {
                    onActionClick("暂未获取到可用视频播放地址")
                }
            },
    ) {
        // Permanent cover image underneath for idle & ended states (never pure black)
        if (video.resolvedFeedUrl().isNotBlank()) {
            FallbackMediaAsyncImage(
                media = video,
                contentDescription = "视频封面",
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Attached ExoPlayer surface ONLY while actively playing & not ended;
        // completely unmounted in STATE_ENDED so SurfaceView can never paint a black box.
        if (shouldMountPlayerView) {
            val activePlayer = OjoPlayerPool.currentPlayer
            if (activePlayer != null) {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            useController = false
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                            setBackgroundColor(AndroidColor.TRANSPARENT)
                            setShutterBackgroundColor(AndroidColor.TRANSPARENT)
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            player = activePlayer
                        }
                    },
                    update = { pv ->
                        if (pv.resizeMode != AspectRatioFrameLayout.RESIZE_MODE_ZOOM) {
                            pv.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        }
                        if (pv.player !== activePlayer) {
                            pv.player = activePlayer
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        // Cover veil above SurfaceView until the newly attached inline surface renders its first frame
        if (!showVideoSurface && video.resolvedFeedUrl().isNotBlank()) {
            FallbackMediaAsyncImage(
                media = video,
                contentDescription = "视频封面",
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Center borderless play/replay icon with subtle drop shadow when idle or ended
        if (!showVideoSurface || isEndedHere) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .align(Alignment.Center)
                    .clip(CircleShape)
                    .clickable {
                        if (isEndedHere && isThisActiveInline) {
                            OjoPlayerPool.replay()
                        } else if ((preferredVariant != null || postId.isNotBlank()) && onOpenFullscreen != null) {
                            onOpenFullscreen(
                                VideoPlayerRequest(
                                    postId = postId.ifBlank { preferredVariant?.url.orEmpty() },
                                    media = video.copy(videoVariants = dedupedVariants),
                                ),
                            )
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                BorderlessWhiteIcon(
                    imageVector = if (isEndedHere) Icons.Rounded.Replay else Icons.Rounded.PlayArrow,
                    contentDescription = if (isEndedHere) "重播" else "播放视频",
                    size = 32.dp,
                )
            }
        }

        // Subtle bottom scrim for legibility (Color.Transparent -> 28% black, 36.dp height)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(36.dp)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.28f)),
                    ),
                ),
        )

        // Bottom-left real-time countdown
        Text(
            text = durationText,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = Color.White,
            style = MaterialTheme.typography.labelMedium.copy(
                shadow = Shadow(
                    color = Color.Black.copy(alpha = 0.45f),
                    offset = Offset(0f, 1.5f),
                    blurRadius = 4f,
                ),
            ),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(horizontal = 12.dp, vertical = 10.dp),
        )

        // Bottom-right borderless white icons (mute toggle & highest-quality download) with 36.dp x 36.dp hit targets
        Row(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 6.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        if (isThisActiveInline && isBoundToThisPost) {
                            OjoPlayerPool.toggleMute()
                        } else if (preferredVariant != null) {
                            OjoPlayerPool.prepareOrReuse(
                                context = context,
                                postId = postId.ifBlank { preferredVariant.url },
                                variants = video.videoVariants,
                                preferredVariant = preferredVariant,
                                muted = false,
                                fallbackWidth = video.width,
                                fallbackHeight = video.height,
                            )
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                BorderlessWhiteIcon(
                    imageVector = if (isMutedDisplay) Icons.Outlined.VolumeOff else Icons.Outlined.VolumeUp,
                    contentDescription = if (isMutedDisplay) "解除静音" else "静音",
                    size = 18.dp,
                )
            }
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        if (onDownloadVideo != null) {
                            onDownloadVideo(postId.ifBlank { "video" }, video)
                        } else {
                            onActionClick("最高清视频下载 · Download/OJO/Videos")
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                BorderlessWhiteIcon(
                    imageVector = Icons.Outlined.Download,
                    contentDescription = "下载最高清视频",
                    size = 18.dp,
                )
            }
        }
    }
}

@Composable
private fun BorderlessWhiteIcon(
    imageVector: ImageVector,
    contentDescription: String?,
    size: Dp,
) {
    Box(contentAlignment = Alignment.Center) {
        Icon(
            imageVector = imageVector,
            contentDescription = null,
            tint = Color.Black.copy(alpha = 0.36f),
            modifier = Modifier
                .size(size)
                .graphicsLayer {
                    translationY = 1.dp.toPx()
                },
        )
        Icon(
            imageVector = imageVector,
            contentDescription = contentDescription,
            tint = Color.White,
            modifier = Modifier.size(size),
        )
    }
}

@Composable
private fun FallbackMediaAsyncImage(
    media: PostMediaItem,
    contentDescription: String,
    modifier: Modifier = Modifier,
) {
    val preferBmiddle = LocalPreferBmiddleFeedImages.current
    val candidates = remember(media, preferBmiddle) { media.feedImageCandidates(preferBmiddle) }
    FallbackMediaAsyncImage(
        candidates = candidates,
        contentDescription = contentDescription,
        modifier = modifier,
    )
}

@Composable
internal fun FallbackMediaAsyncImage(
    candidates: List<String>,
    contentDescription: String,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val context = LocalContext.current
    var attemptIndex by remember(candidates) { mutableIntStateOf(0) }
    var retrySeed by remember(candidates) { mutableIntStateOf(0) }
    var allFailed by remember(candidates) { mutableStateOf(candidates.isEmpty()) }
    val activeUrlState = remember(candidates) {
        mutableStateOf(candidates.firstOrNull().orEmpty())
    }
    val currentUrl = activeUrlState.value

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        if (currentUrl.isNotBlank() && !allFailed) {
            key(retrySeed) {
                AsyncImage(
                    model = remember(currentUrl, retrySeed, context) {
                        ImageRequest.Builder(context)
                            .data(currentUrl)
                            .allowRgb565(false)
                            .apply {
                                if (retrySeed > 0) {
                                    memoryCachePolicy(CachePolicy.WRITE_ONLY)
                                    diskCachePolicy(CachePolicy.WRITE_ONLY)
                                }
                            }
                            .build()
                    },
                    contentDescription = contentDescription,
                    contentScale = contentScale,
                    onSuccess = { success ->
                        val img = success.result.image
                        if (img.width <= 2 || img.height <= 2) {
                            val nextIndex = attemptIndex + 1
                            if (nextIndex < candidates.size) {
                                attemptIndex = nextIndex
                                activeUrlState.value = candidates[nextIndex]
                            } else {
                                allFailed = true
                            }
                        }
                    },
                    onError = {
                        val nextIndex = attemptIndex + 1
                        if (nextIndex < candidates.size) {
                            attemptIndex = nextIndex
                            activeUrlState.value = candidates[nextIndex]
                        } else {
                            allFailed = true
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        if (allFailed || currentUrl.isBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable(enabled = candidates.isNotEmpty()) {
                        attemptIndex = 0
                        activeUrlState.value = candidates.firstOrNull().orEmpty()
                        allFailed = false
                        retrySeed += 1
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Refresh,
                    contentDescription = "重新加载图片",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    modifier = Modifier.size(22.dp),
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
    FeedActionCustomButton(
        count = count,
        tint = tint,
        onClick = onClick,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun FeedActionCustomButton(
    count: Int,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    onClick: () -> Unit,
    iconContent: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        iconContent()
        Text(
            text = formatCount(count),
            style = MaterialTheme.typography.labelMedium,
            color = tint,
        )
    }
}

internal const val GALLERY_BASE_WIDTH_FRACTION = 0.80f
internal val FEED_GALLERY_MAX_ITEM_HEIGHT: Dp = 360.dp
internal val REPOST_GALLERY_MAX_ITEM_HEIGHT: Dp = 310.dp

internal fun resolveInlineVideoAspectRatio(width: Int, height: Int): Float {
    val rawRatio = if (width > 0 && height > 0) {
        width.toFloat() / height.toFloat()
    } else {
        16f / 9f
    }
    return rawRatio.coerceIn(3f / 4f, 16f / 9f)
}

internal fun resolveGalleryItemHeight(
    media: PostMediaItem,
    baseWidth: Dp,
    maxItemHeight: Dp,
): Dp {
    val displayRatio = resolveGalleryAspectRatio(media.width, media.height)
    return (baseWidth / displayRatio).coerceAtMost(maxItemHeight)
}

private fun resolveGalleryAspectRatio(width: Int, height: Int): Float {
    val rawRatio = if (width > 0 && height > 0) {
        width.toFloat() / height.toFloat()
    } else {
        1f
    }
    return when {
        rawRatio > 1.15f -> 4f / 3f
        rawRatio < 0.85f -> 3f / 4f
        else -> 1f
    }
}

internal fun formatCount(count: Int): String = when {
    count >= 10_000 -> String.format(Locale.US, "%.1f万", count / 10_000f)
    else -> count.toString()
}

internal fun formatRelativeTime(createdAtMillis: Long, rawFallback: String): String {
    if (createdAtMillis <= 0L) return rawFallback.ifBlank { "刚刚" }
    val diffSec = (System.currentTimeMillis() - createdAtMillis) / 1000L
    return when {
        diffSec < 60L -> "刚刚"
        diffSec < 3_600L -> "${diffSec / 60L}分钟前"
        diffSec < 86_400L -> "${diffSec / 3_600L}小时前"
        else -> ShortDateTimeFormatter.format(Instant.ofEpochMilli(createdAtMillis))
    }
}

internal fun formatExactPostTime(createdAtMillis: Long, rawFallback: String): String {
    if (createdAtMillis <= 0L) return rawFallback.ifBlank { "未知时间" }
    return ExactDateTimeFormatter.format(Instant.ofEpochMilli(createdAtMillis))
}

internal fun formatPostMetaLine(
    createdAtMillis: Long,
    createdAtRaw: String,
    regionName: String,
    source: String,
): String {
    val timeText = formatRelativeTime(createdAtMillis, createdAtRaw)
    val cleanRegion = regionName.removePrefix("发布于").trim()
    val cleanSource = source.trim().let { raw ->
        when {
            raw.isBlank() -> ""
            raw.startsWith("来自") -> raw
            else -> "来自 $raw"
        }
    }
    return listOf(timeText, cleanRegion, cleanSource)
        .filter { it.isNotBlank() }
        .joinToString(" · ")
}

private fun extractTopicNameFromCard(card: ExternalLinkCard): String? {
    val cleanTitle = card.title.trim().trim('#')
    if (card.typeLabel == "微博话题" && cleanTitle.isNotBlank()) {
        return cleanTitle
    }
    if (card.title.trim().startsWith("#") && card.title.trim().endsWith("#") && cleanTitle.isNotBlank()) {
        return cleanTitle
    }
    val url = card.url
    if (url.contains("s.weibo.com/weibo", ignoreCase = true) ||
        url.contains("m.weibo.cn/search", ignoreCase = true) ||
        url.contains("100103type", ignoreCase = true)
    ) {
        val parsedQ = runCatching {
            val uri = Uri.parse(url)
            uri.getQueryParameter("q")?.takeIf { it.isNotBlank() }
                ?: uri.getQueryParameter("containerid")?.let { cid ->
                    Regex("(?:^|&)q=([^&]+)").find(cid)?.groupValues?.getOrNull(1)
                        ?.let { Uri.decode(it) }
                }
        }.getOrNull()?.trim()?.trim('#')
        if (!parsedQ.isNullOrBlank()) return parsedQ
        if (cleanTitle.isNotBlank()) return cleanTitle
    }
    return null
}

private const val INLINE_LINK_ICON_ID = "ojo_inline_link_icon"

private data class TopicSpan(
    val topic: String,
    val start: Int,
    val end: Int,
)

private data class WebLinkSpan(
    val url: String,
    val start: Int,
    val end: Int,
)

private data class LocatedWebLink(
    val start: Int,
    val end: Int,
    val link: WeiboWebLink,
)

internal fun weiboLinkInlineContent(accentColor: Color): Map<String, InlineTextContent> = mapOf(
    INLINE_LINK_ICON_ID to InlineTextContent(
        placeholder = Placeholder(
            width = 1.08.em,
            height = 1.08.em,
            placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter,
        ),
    ) {
        Icon(
            imageVector = Icons.Rounded.Link,
            contentDescription = null,
            tint = accentColor,
            modifier = Modifier.fillMaxSize(),
        )
    },
)

private fun locateWebLinksInText(
    text: String,
    webLinks: List<WeiboWebLink>,
): List<LocatedWebLink> {
    if (text.isBlank() || webLinks.isEmpty()) return emptyList()
    val matches = mutableListOf<LocatedWebLink>()
    val occupied = BooleanArray(text.length)

    webLinks.forEach { link ->
        val label = link.label
        if (label.isBlank()) return@forEach
        var searchFrom = 0
        while (searchFrom < text.length) {
            val foundAt = text.indexOf(label, startIndex = searchFrom)
            if (foundAt < 0) break
            val end = foundAt + label.length
            val overlaps = (foundAt until end).any { occupied[it] }
            if (!overlaps) {
                for (i in foundAt until end) occupied[i] = true
                matches += LocatedWebLink(start = foundAt, end = end, link = link)
                break
            }
            searchFrom = foundAt + 1
        }
    }
    return matches.sortedBy { it.start }
}

/**
 * Body text composable for feed & repost cards that strictly isolates `#topic#` and web link taps
 * from parent card `Modifier.clickable` handlers (zero event bubbling / double trigger).
 * Also checks horizontal line bounds so tapping trailing empty whitespace never triggers a link.
 */
@Composable
private fun WeiboBodyText(
    text: String,
    accentColor: Color,
    style: TextStyle,
    color: Color,
    webLinks: List<WeiboWebLink> = emptyList(),
    onTopicClick: ((String) -> Unit)?,
    onBodyClick: (() -> Unit)?,
) {
    val context = LocalContext.current
    val onOpenWebUrl = LocalOnOpenWebUrl.current
    val (annotatedText, topicSpans, linkSpans) = remember(text, accentColor, webLinks) {
        val topics = mutableListOf<TopicSpan>()
        val links = mutableListOf<WebLinkSpan>()
        val located = locateWebLinksInText(text, webLinks)

        val annotated = buildAnnotatedString {
            var cursor = 0
            fun appendStyledChunk(chunk: String) {
                if (chunk.isEmpty()) return
                val baseOffset = length
                append(chunk)
                HighlightTokenRegex.findAll(chunk).forEach { match ->
                    val token = match.value
                    val start = baseOffset + match.range.first
                    val end = baseOffset + match.range.last + 1
                    addStyle(
                        style = SpanStyle(color = accentColor, fontWeight = FontWeight.Medium),
                        start = start,
                        end = end,
                    )
                    if (token.startsWith("#") && token.endsWith("#") && token.length > 2) {
                        topics += TopicSpan(
                            topic = token.trim('#'),
                            start = start,
                            end = end,
                        )
                    }
                }
            }

            located.forEach { loc ->
                if (loc.start > cursor) {
                    appendStyledChunk(text.substring(cursor, loc.start))
                }
                val linkStart = length
                appendInlineContent(id = INLINE_LINK_ICON_ID, alternateText = " ".ifEmpty { " " })
                val textStart = length
                append(loc.link.label)
                addStyle(
                    style = SpanStyle(color = accentColor, fontWeight = FontWeight.Medium),
                    start = textStart,
                    end = length,
                )
                links += WebLinkSpan(
                    url = loc.link.url,
                    start = linkStart,
                    end = length,
                )
                cursor = loc.end
            }
            if (cursor < text.length) {
                appendStyledChunk(text.substring(cursor))
            }
        }
        Triple(annotated, topics, links)
    }
    var layoutResult by remember(annotatedText) { mutableStateOf<TextLayoutResult?>(null) }

    val hasInteractiveTargets = linkSpans.isNotEmpty() ||
        (onTopicClick != null && topicSpans.isNotEmpty()) ||
        onBodyClick != null

    Text(
        text = annotatedText,
        style = style,
        color = color,
        inlineContent = if (linkSpans.isNotEmpty()) weiboLinkInlineContent(accentColor) else emptyMap(),
        onTextLayout = { layoutResult = it },
        modifier = if (hasInteractiveTargets) {
            Modifier.pointerInput(annotatedText, topicSpans, linkSpans, onTopicClick, onBodyClick) {
                detectTapGestures { tapOffset ->
                    val layout = layoutResult
                    var linkHit: String? = null
                    var topicHit: String? = null

                    if (layout != null && (linkSpans.isNotEmpty() || (onTopicClick != null && topicSpans.isNotEmpty()))) {
                        val line = layout.getLineForVerticalPosition(tapOffset.y)
                        val withinLineBounds = tapOffset.x >= layout.getLineLeft(line) &&
                            tapOffset.x <= layout.getLineRight(line)
                        if (withinLineBounds) {
                            val charIdx = layout.getOffsetForPosition(tapOffset)
                            linkHit = linkSpans.firstOrNull { charIdx >= it.start && charIdx < it.end }?.url
                            if (linkHit == null && onTopicClick != null) {
                                topicHit = topicSpans.firstOrNull { charIdx >= it.start && charIdx < it.end }?.topic
                            }
                        }
                    }

                    when {
                        !linkHit.isNullOrBlank() -> {
                            if (onOpenWebUrl != null) {
                                onOpenWebUrl(linkHit)
                            } else {
                                WeiboWebLinkHelper.openWebUrl(context, linkHit)
                            }
                        }
                        !topicHit.isNullOrBlank() && onTopicClick != null -> onTopicClick(topicHit)
                        else -> onBodyClick?.invoke()
                    }
                }
            }
        } else {
            Modifier
        },
    )
}

internal fun highlightWeiboText(
    text: String,
    accentColor: Color,
    onTopicClick: ((String) -> Unit)? = null,
    webLinks: List<WeiboWebLink> = emptyList(),
    onWebLinkClick: ((String) -> Unit)? = null,
): AnnotatedString =
    buildAnnotatedString {
        val located = locateWebLinksInText(text, webLinks)
        var cursor = 0

        fun appendStyledChunk(chunk: String) {
            if (chunk.isEmpty()) return
            val baseOffset = length
            append(chunk)
            HighlightTokenRegex.findAll(chunk).forEach { match ->
                val token = match.value
                val start = baseOffset + match.range.first
                val end = baseOffset + match.range.last + 1
                val isTopic = token.startsWith("#") && token.endsWith("#") && token.length > 2
                if (isTopic && onTopicClick != null) {
                    val topicName = token.trim('#')
                    addLink(
                        clickable = LinkAnnotation.Clickable(
                            tag = "topic",
                            styles = TextLinkStyles(
                                style = SpanStyle(color = accentColor, fontWeight = FontWeight.Medium),
                            ),
                            linkInteractionListener = { onTopicClick(topicName) },
                        ),
                        start = start,
                        end = end,
                    )
                } else {
                    addStyle(
                        style = SpanStyle(color = accentColor, fontWeight = FontWeight.Medium),
                        start = start,
                        end = end,
                    )
                }
            }
        }

        located.forEach { loc ->
            if (loc.start > cursor) {
                appendStyledChunk(text.substring(cursor, loc.start))
            }
            val linkStart = length
            appendInlineContent(id = INLINE_LINK_ICON_ID, alternateText = " ".ifEmpty { " " })
            append(loc.link.label)
            addLink(
                url = LinkAnnotation.Url(
                    url = loc.link.url,
                    styles = TextLinkStyles(
                        style = SpanStyle(color = accentColor, fontWeight = FontWeight.Medium),
                    ),
                    linkInteractionListener = if (onWebLinkClick != null) {
                        { onWebLinkClick(loc.link.url) }
                    } else {
                        null
                    },
                ),
                start = linkStart,
                end = length,
            )
            cursor = loc.end
        }
        if (cursor < text.length) {
            appendStyledChunk(text.substring(cursor))
        }
    }
