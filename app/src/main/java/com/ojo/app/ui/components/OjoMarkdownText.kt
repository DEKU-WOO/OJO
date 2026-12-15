package com.ojo.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val HeadingRegex = Regex("^(#{1,4})\\s+(.+)$")
private val UnorderedListRegex = Regex("^[-*•]\\s+(.+)$")
private val OrderedListRegex = Regex("^(\\d+\\.)\\s+(.+)$")
private val InlineTokenRegex = Regex("`([^`]+)`|\\*\\*([^*]+)\\*\\*")

private sealed interface MarkdownBlock {
    data class Heading(val level: Int, val content: String) : MarkdownBlock
    data class BulletItem(val marker: String, val content: String) : MarkdownBlock
    data class Paragraph(val content: String) : MarkdownBlock
}

/**
 * Lightweight zero-dependency Compose Markdown renderer tailored for Dreamy Purple dialogs.
 * Supports headings (#..####), unordered/ordered hanging-indent lists, inline `code` highlights,
 * and **bold** spans without leaking raw Markdown symbols.
 */
@Composable
fun OjoMarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val codeBgColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
    val textColor = MaterialTheme.colorScheme.onSurface
    val mutedColor = MaterialTheme.colorScheme.onSurfaceVariant

    val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        blocks.forEachIndexed { index, block ->
            when (block) {
                is MarkdownBlock.Heading -> {
                    if (index > 0) {
                        Spacer(modifier = Modifier.height(6.dp))
                    }
                    val fontSize = when (block.level) {
                        1 -> 17.sp
                        2 -> 16.sp
                        3 -> 15.5.sp
                        else -> 15.sp
                    }
                    val lineHeight = when (block.level) {
                        1 -> 23.sp
                        2 -> 22.sp
                        else -> 21.sp
                    }
                    Text(
                        text = remember(block.content, primaryColor, codeBgColor) {
                            parseInlineMarkdown(block.content, primaryColor, codeBgColor)
                        },
                        fontSize = fontSize,
                        lineHeight = lineHeight,
                        fontWeight = FontWeight.SemiBold,
                        color = textColor,
                        modifier = Modifier.padding(bottom = 2.dp),
                    )
                }

                is MarkdownBlock.BulletItem -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Text(
                            text = block.marker,
                            fontSize = 13.5.sp,
                            lineHeight = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = primaryColor,
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = remember(block.content, primaryColor, codeBgColor) {
                                parseInlineMarkdown(block.content, primaryColor, codeBgColor)
                            },
                            fontSize = 13.5.sp,
                            lineHeight = 20.sp,
                            color = mutedColor,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                is MarkdownBlock.Paragraph -> {
                    Text(
                        text = remember(block.content, primaryColor, codeBgColor) {
                            parseInlineMarkdown(block.content, primaryColor, codeBgColor)
                        },
                        fontSize = 13.5.sp,
                        lineHeight = 20.sp,
                        color = mutedColor,
                    )
                }
            }
        }
    }
}

private fun parseMarkdownBlocks(raw: String): List<MarkdownBlock> {
    val result = mutableListOf<MarkdownBlock>()
    raw.replace("\r\n", "\n")
        .split('\n')
        .forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty()) return@forEach

            val headingMatch = HeadingRegex.matchEntire(line)
            if (headingMatch != null) {
                result += MarkdownBlock.Heading(
                    level = headingMatch.groupValues[1].length,
                    content = headingMatch.groupValues[2].trim(),
                )
                return@forEach
            }

            val unorderedMatch = UnorderedListRegex.matchEntire(line)
            if (unorderedMatch != null) {
                result += MarkdownBlock.BulletItem(
                    marker = "•",
                    content = unorderedMatch.groupValues[1].trim(),
                )
                return@forEach
            }

            val orderedMatch = OrderedListRegex.matchEntire(line)
            if (orderedMatch != null) {
                result += MarkdownBlock.BulletItem(
                    marker = orderedMatch.groupValues[1],
                    content = orderedMatch.groupValues[2].trim(),
                )
                return@forEach
            }

            result += MarkdownBlock.Paragraph(line)
        }
    return result
}

private fun parseInlineMarkdown(
    text: String,
    primaryColor: Color,
    codeBgColor: Color,
): AnnotatedString = buildAnnotatedString {
    var cursor = 0
    InlineTokenRegex.findAll(text).forEach { match ->
        if (match.range.first > cursor) {
            append(text.substring(cursor, match.range.first))
        }
        val codeGroup = match.groups[1]?.value
        val boldGroup = match.groups[2]?.value
        when {
            codeGroup != null -> {
                pushStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.5.sp,
                        color = primaryColor,
                        background = codeBgColor,
                    ),
                )
                append(" $codeGroup ")
                pop()
            }

            boldGroup != null -> {
                pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                append(boldGroup)
                pop()
            }
        }
        cursor = match.range.last + 1
    }
    if (cursor < text.length) {
        append(text.substring(cursor))
    }
}
