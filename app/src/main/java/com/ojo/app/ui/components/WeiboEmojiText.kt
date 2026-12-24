package com.ojo.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import coil3.request.allowRgb565
import com.ojo.app.data.emoji.WeiboEmojiRepository
import com.ojo.app.data.emoji.WeiboEmojiState
import com.ojo.app.data.feed.WeiboWebLink
import com.ojo.app.data.feed.WeiboWebLinkHelper

/**
 * Single root-collected emoji state provided via [OjoHomeScreen] so high-speed 120Hz LazyColumns
 * avoid per-item StateFlow collectors while reacting immediately when cache loads or refreshes.
 */
val LocalWeiboEmojiState = compositionLocalOf { WeiboEmojiState() }

/**
 * Coordinates touch/scroll activity inside [WeiboEmojiPickerPanel] so outer collapsible headers
 * and pull-to-refresh handlers ignore consumed scroll events originating from the emoji grid.
 */
class WeiboEmojiScrollGuard {
    var isEmojiPanelScrolling by mutableStateOf(false)
        internal set
}

val LocalWeiboEmojiScrollGuard = compositionLocalOf<WeiboEmojiScrollGuard?> { null }

private const val INLINE_LINK_ICON_ID = "ojo_inline_link_icon"
private const val INLINE_EMOJI_ID_PREFIX = "ojo_emoji_"
private const val EMOJI_PLACEHOLDER_HEIGHT_EM = 1.14f
private const val EMOJI_PLACEHOLDER_WIDTH_EM = 1.32f

private val HighlightTokenRegex = Regex("(#[^#\\s]+#|@[\\u4e00-\\u9fa5A-Za-z0-9_-]+)")
private val EmojiShortcodeRegex = Regex("\\[[^\\[\\]\\r\\n]{1,20}\\]")

data class WeiboTopicSpan(
    val topic: String,
    val start: Int,
    val end: Int,
)

data class WeiboWebLinkSpan(
    val url: String,
    val start: Int,
    val end: Int,
)

data class WeiboRichTextResult(
    val annotatedText: AnnotatedString,
    val inlineContent: Map<String, InlineTextContent>,
    val topicSpans: List<WeiboTopicSpan>,
    val linkSpans: List<WeiboWebLinkSpan>,
)

private data class LocatedWebLink(
    val start: Int,
    val end: Int,
    val link: WeiboWebLink,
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

private fun emojiInlineId(phrase: String): String = "$INLINE_EMOJI_ID_PREFIX$phrase"

private fun weiboLinkInlineContentEntry(accentColor: Color): InlineTextContent =
    InlineTextContent(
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
    }

private fun weiboEmojiInlineContentEntry(
    phrase: String,
    url: String,
): InlineTextContent = InlineTextContent(
    placeholder = Placeholder(
        width = EMOJI_PLACEHOLDER_WIDTH_EM.em,
        height = EMOJI_PLACEHOLDER_HEIGHT_EM.em,
        placeholderVerticalAlign = PlaceholderVerticalAlign.Center,
    ),
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 1.2.dp),
        contentAlignment = Alignment.Center,
    ) {
        WeiboEmojiInlineImage(
            phrase = phrase,
            url = url,
        )
    }
}

@Composable
private fun WeiboEmojiInlineImage(
    phrase: String,
    url: String,
) {
    val context = LocalContext.current
    val request = remember(url, context) {
        ImageRequest.Builder(context)
            .data(url)
            .httpHeaders(WeiboEmojiRepository.emojiImageHeaders)
            .allowRgb565(false)
            .build()
    }
    AsyncImage(
        model = request,
        contentDescription = phrase,
        contentScale = ContentScale.Fit,
        onSuccess = { success ->
            val img = success.result.image
            if (img.width <= 2 || img.height <= 2) {
                WeiboEmojiRepository.markEmojiFailed(phrase)
            }
        },
        onError = {
            WeiboEmojiRepository.markEmojiFailed(phrase)
        },
        modifier = Modifier.fillMaxSize(),
    )
}

/**
 * Single-pass builder that keeps `[emoji]` inline placeholders, `@user`, `#topic#`, and web links
 * in the exact same [AnnotatedString] coordinate space so span offsets & tap targets never drift.
 */
fun buildWeiboRichText(
    text: String,
    accentColor: Color,
    emojiMap: Map<String, String> = emptyMap(),
    failedEmojiPhrases: Set<String> = emptySet(),
    webLinks: List<WeiboWebLink> = emptyList(),
    replyToUserName: String = "",
    useLinkAnnotations: Boolean = false,
    onTopicClick: ((String) -> Unit)? = null,
    onWebLinkClick: ((String) -> Unit)? = null,
): WeiboRichTextResult {
    val topics = mutableListOf<WeiboTopicSpan>()
    val links = mutableListOf<WeiboWebLinkSpan>()
    val inlineContent = LinkedHashMap<String, InlineTextContent>()
    val located = locateWebLinksInText(text, webLinks)

    val annotated = buildAnnotatedString {
        if (replyToUserName.isNotBlank() && !text.startsWith("回复@")) {
            append("回复 ")
            val mentionStart = length
            append("@$replyToUserName")
            addStyle(
                style = SpanStyle(color = accentColor, fontWeight = FontWeight.Medium),
                start = mentionStart,
                end = length,
            )
            append("：")
        }

        fun appendEmojiAwarePlainText(subChunk: String) {
            if (subChunk.isEmpty()) return
            if (emojiMap.isEmpty() || subChunk.indexOf('[') < 0) {
                append(subChunk)
                return
            }
            var localCursor = 0
            EmojiShortcodeRegex.findAll(subChunk).forEach { match ->
                val matchStart = match.range.first
                val matchEnd = match.range.last + 1
                if (matchStart > localCursor) {
                    append(subChunk.substring(localCursor, matchStart))
                }
                val code = match.value
                val url = emojiMap[code]
                if (!url.isNullOrBlank() && code !in failedEmojiPhrases) {
                    val inlineId = emojiInlineId(code)
                    if (!inlineContent.containsKey(inlineId)) {
                        inlineContent[inlineId] = weiboEmojiInlineContentEntry(phrase = code, url = url)
                    }
                    // alternateText keeps exact shortcode for clipboard copy and span index alignment
                    appendInlineContent(id = inlineId, alternateText = code)
                } else {
                    append(code)
                }
                localCursor = matchEnd
            }
            if (localCursor < subChunk.length) {
                append(subChunk.substring(localCursor))
            }
        }

        fun appendStyledChunk(chunk: String) {
            if (chunk.isEmpty()) return
            var localCursor = 0
            HighlightTokenRegex.findAll(chunk).forEach { match ->
                val matchStart = match.range.first
                val matchEnd = match.range.last + 1
                if (matchStart > localCursor) {
                    appendEmojiAwarePlainText(chunk.substring(localCursor, matchStart))
                }
                val token = match.value
                val spanStart = length
                append(token)
                val spanEnd = length
                val isTopic = token.startsWith("#") && token.endsWith("#") && token.length > 2
                if (isTopic) {
                    val topicName = token.trim('#')
                    topics += WeiboTopicSpan(topic = topicName, start = spanStart, end = spanEnd)
                    if (useLinkAnnotations && onTopicClick != null) {
                        addLink(
                            clickable = LinkAnnotation.Clickable(
                                tag = "topic",
                                styles = TextLinkStyles(
                                    style = SpanStyle(color = accentColor, fontWeight = FontWeight.Medium),
                                ),
                                linkInteractionListener = { onTopicClick(topicName) },
                            ),
                            start = spanStart,
                            end = spanEnd,
                        )
                    } else {
                        addStyle(
                            style = SpanStyle(color = accentColor, fontWeight = FontWeight.Medium),
                            start = spanStart,
                            end = spanEnd,
                        )
                    }
                } else {
                    addStyle(
                        style = SpanStyle(color = accentColor, fontWeight = FontWeight.Medium),
                        start = spanStart,
                        end = spanEnd,
                    )
                }
                localCursor = matchEnd
            }
            if (localCursor < chunk.length) {
                appendEmojiAwarePlainText(chunk.substring(localCursor))
            }
        }

        var cursor = 0
        located.forEach { loc ->
            if (loc.start > cursor) {
                appendStyledChunk(text.substring(cursor, loc.start))
            }
            val linkStart = length
            if (!inlineContent.containsKey(INLINE_LINK_ICON_ID)) {
                inlineContent[INLINE_LINK_ICON_ID] = weiboLinkInlineContentEntry(accentColor)
            }
            appendInlineContent(id = INLINE_LINK_ICON_ID, alternateText = " ")
            val textStart = length
            append(loc.link.label)
            val linkEnd = length
            links += WeiboWebLinkSpan(url = loc.link.url, start = linkStart, end = linkEnd)
            if (useLinkAnnotations) {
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
                    end = linkEnd,
                )
            } else {
                addStyle(
                    style = SpanStyle(color = accentColor, fontWeight = FontWeight.Medium),
                    start = textStart,
                    end = linkEnd,
                )
            }
            cursor = loc.end
        }
        if (cursor < text.length) {
            appendStyledChunk(text.substring(cursor))
        }
    }

    return WeiboRichTextResult(
        annotatedText = annotated,
        inlineContent = inlineContent,
        topicSpans = topics,
        linkSpans = links,
    )
}

@Composable
fun rememberWeiboRichText(
    text: String,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    webLinks: List<WeiboWebLink> = emptyList(),
    replyToUserName: String = "",
    useLinkAnnotations: Boolean = true,
    onTopicClick: ((String) -> Unit)? = null,
    onWebLinkClick: ((String) -> Unit)? = null,
): WeiboRichTextResult {
    val emojiState = LocalWeiboEmojiState.current
    return remember(
        text,
        accentColor,
        webLinks,
        replyToUserName,
        useLinkAnnotations,
        onTopicClick,
        onWebLinkClick,
        emojiState.version,
    ) {
        buildWeiboRichText(
            text = text,
            accentColor = accentColor,
            emojiMap = emojiState.emojiMap,
            failedEmojiPhrases = emojiState.failedPhrases,
            webLinks = webLinks,
            replyToUserName = replyToUserName,
            useLinkAnnotations = useLinkAnnotations,
            onTopicClick = onTopicClick,
            onWebLinkClick = onWebLinkClick,
        )
    }
}

/**
 * Unified rich-text composable rendering Weibo official inline emojis together with
 * `@user`, `#topic#`, and embedded web link highlights.
 *
 * - When [useLinkAnnotations] is `true`, delegates link/topic clicks to Compose `LinkAnnotation`
 *   (ideal inside `SelectionContainer` on detail pages).
 * - When [useLinkAnnotations] is `false`, isolates `#topic#` / web-link taps from parent card
 *   click handlers and ignores trailing empty whitespace past line bounds.
 */
@Composable
fun WeiboEmojiText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    webLinks: List<WeiboWebLink> = emptyList(),
    replyToUserName: String = "",
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    useLinkAnnotations: Boolean = false,
    onTopicClick: ((String) -> Unit)? = null,
    onBodyClick: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val onOpenWebUrl = LocalOnOpenWebUrl.current
    val webLinkHandler: (String) -> Unit = remember(context, onOpenWebUrl) {
        { url: String ->
            if (onOpenWebUrl != null) {
                onOpenWebUrl(url)
            } else {
                WeiboWebLinkHelper.openWebUrl(context, url)
            }
            Unit
        }
    }

    val rich = rememberWeiboRichText(
        text = text,
        accentColor = accentColor,
        webLinks = webLinks,
        replyToUserName = replyToUserName,
        useLinkAnnotations = useLinkAnnotations,
        onTopicClick = onTopicClick,
        onWebLinkClick = webLinkHandler,
    )

    if (useLinkAnnotations) {
        Text(
            text = rich.annotatedText,
            style = style,
            color = color,
            inlineContent = rich.inlineContent,
            maxLines = maxLines,
            overflow = overflow,
            modifier = modifier,
        )
    } else {
        var layoutResult by remember(rich.annotatedText) { mutableStateOf<TextLayoutResult?>(null) }
        val hasInteractiveTargets = rich.linkSpans.isNotEmpty() ||
            (onTopicClick != null && rich.topicSpans.isNotEmpty()) ||
            onBodyClick != null

        Text(
            text = rich.annotatedText,
            style = style,
            color = color,
            inlineContent = rich.inlineContent,
            maxLines = maxLines,
            overflow = overflow,
            onTextLayout = { layoutResult = it },
            modifier = modifier.then(
                if (hasInteractiveTargets) {
                    Modifier.pointerInput(rich.annotatedText, rich.topicSpans, rich.linkSpans, onTopicClick, onBodyClick) {
                        detectTapGestures { tapOffset ->
                            val layout = layoutResult
                            var linkHit: String? = null
                            var topicHit: String? = null

                            if (layout != null && (rich.linkSpans.isNotEmpty() || (onTopicClick != null && rich.topicSpans.isNotEmpty()))) {
                                val line = layout.getLineForVerticalPosition(tapOffset.y)
                                val withinLineBounds = tapOffset.x >= layout.getLineLeft(line) &&
                                    tapOffset.x <= layout.getLineRight(line)
                                if (withinLineBounds) {
                                    val charIdx = layout.getOffsetForPosition(tapOffset)
                                    linkHit = rich.linkSpans.firstOrNull { charIdx >= it.start && charIdx < it.end }?.url
                                    if (linkHit == null && onTopicClick != null) {
                                        topicHit = rich.topicSpans.firstOrNull { charIdx >= it.start && charIdx < it.end }?.topic
                                    }
                                }
                            }

                            when {
                                !linkHit.isNullOrBlank() -> webLinkHandler(linkHit)
                                !topicHit.isNullOrBlank() && onTopicClick != null -> onTopicClick(topicHit)
                                else -> onBodyClick?.invoke()
                            }
                        }
                    }
                } else {
                    Modifier
                },
            ),
        )
    }
}

private fun formatEmojiSectionLabel(raw: String): String {
    val trimmed = raw.trim()
    val stripped = trimmed.replace(Regex("^PC\\s*", RegexOption.IGNORE_CASE), "").trim()
    return stripped.ifEmpty { trimmed }
}

/**
 * Reusable Weibo official image emoji picker backed by [WeiboEmojiRepository].
 * Displays category chips (when multiple sections exist) and a 7-column scrollable grid of official
 * sticker/face images; clicking inserts the shortcode (e.g. `[打call]`) at the current cursor.
 */
@Composable
fun WeiboEmojiPickerPanel(
    enabled: Boolean,
    onInsertEmoji: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val emojiState by WeiboEmojiRepository.state.collectAsStateWithLifecycle()
    val sections = emojiState.sections
    var selectedSectionIndex by remember { mutableIntStateOf(0) }
    val safeIndex = selectedSectionIndex.coerceIn(0, (sections.size - 1).coerceAtLeast(0))
    val activeSection = sections.getOrNull(safeIndex)
    val gridState = rememberLazyGridState()
    val scrollGuard = LocalWeiboEmojiScrollGuard.current
    var isPointerDownInPanel by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (emojiState.sections.isEmpty() && !emojiState.isRefreshing) {
            WeiboEmojiRepository.refreshIfNeeded(force = true)
        }
    }

    LaunchedEffect(safeIndex) {
        gridState.scrollToItem(0)
    }

    LaunchedEffect(scrollGuard, isPointerDownInPanel, gridState.isScrollInProgress) {
        scrollGuard?.isEmojiPanelScrolling = isPointerDownInPanel || gridState.isScrollInProgress
    }

    DisposableEffect(scrollGuard) {
        onDispose {
            isPointerDownInPanel = false
            scrollGuard?.isEmojiPanelScrolling = false
        }
    }

    val scrollBoundaryBlocker = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(
                available: Offset,
                source: NestedScrollSource,
            ): Offset = Offset.Zero

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset = Offset(0f, available.y)

            override suspend fun onPreFling(available: Velocity): Velocity = Velocity.Zero

            override suspend fun onPostFling(
                consumed: Velocity,
                available: Velocity,
            ): Velocity = Velocity(0f, available.y)
        }
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier
            .fillMaxWidth()
            .pointerInput(scrollGuard) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        isPointerDownInPanel = event.changes.any { it.pressed }
                    }
                }
            }
            .nestedScroll(scrollBoundaryBlocker),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (sections.size > 1) {
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, bottom = 2.dp),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    itemsIndexed(
                        items = sections,
                        key = { idx, sec -> "${idx}_${sec.label}" },
                    ) { index, section ->
                        val isSelected = index == safeIndex
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                Color.Transparent
                            },
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable(enabled = enabled) {
                                    selectedSectionIndex = index
                                },
                        ) {
                            Text(
                                text = formatEmojiSectionLabel(section.label),
                                fontSize = 11.5.sp,
                                lineHeight = 15.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }

            when {
                activeSection != null && activeSection.items.isNotEmpty() -> {
                    val context = LocalContext.current
                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Fixed(7),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(168.dp),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                    ) {
                        gridItemsIndexed(
                            items = activeSection.items,
                            key = { idx, item -> "${activeSection.label}_${idx}_${item.phrase}" },
                        ) { _, item ->
                            var loadFailed by remember(item.url) { mutableStateOf(false) }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(40.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(enabled = enabled) {
                                        onInsertEmoji(item.phrase)
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (!loadFailed) {
                                    val req = remember(item.url, context) {
                                        ImageRequest.Builder(context)
                                            .data(item.url)
                                            .httpHeaders(WeiboEmojiRepository.emojiImageHeaders)
                                            .allowRgb565(false)
                                            .build()
                                    }
                                    AsyncImage(
                                        model = req,
                                        contentDescription = item.phrase,
                                        contentScale = ContentScale.Fit,
                                        onSuccess = { success ->
                                            val img = success.result.image
                                            if (img.width <= 2 || img.height <= 2) {
                                                loadFailed = true
                                            }
                                        },
                                        onError = {
                                            loadFailed = true
                                        },
                                        modifier = Modifier.size(26.dp),
                                    )
                                } else {
                                    val shortLabel = item.phrase.trim('[', ']').take(2)
                                    Text(
                                        text = shortLabel,
                                        fontSize = 10.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                        }
                    }
                }

                emojiState.isRefreshing -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OjoDangoWaveLoadingIndicator(compact = true)
                            Text(
                                text = "正在加载微博官方表情…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                else -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp)
                            .clickable(enabled = enabled) {
                                WeiboEmojiRepository.refreshIfNeeded(force = true)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "暂无官方表情缓存，点击重试",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}
