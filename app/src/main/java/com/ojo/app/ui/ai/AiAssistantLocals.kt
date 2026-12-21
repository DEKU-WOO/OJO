package com.ojo.app.ui.ai

import androidx.compose.runtime.staticCompositionLocalOf
import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.detail.WeiboCommentItem

/**
 * Controls visibility of `OjoDangoAiIcon` across feed cards, detail screen,
 * and fullscreen image viewer.
 */
val LocalAiEnabled = staticCompositionLocalOf { true }

/**
 * Top-level persistent AI trigger for a whole post (bound to OjoHomeScreen's
 * screen-level CoroutineScope so item recycling or recomposition never cancels work).
 */
val LocalAiPostTrigger = staticCompositionLocalOf<((post: PostEntity, preloadedComments: List<WeiboCommentItem>?) -> Unit)?> { null }

/**
 * Trigger invoked when the user taps「问 AI」/「问小爱」inside PostDetailScreen's
 * custom text selection popup.
 */
val LocalAiSelectionAskTrigger = staticCompositionLocalOf<((selectedText: String, sourcePost: PostEntity?) -> Unit)?> { null }

/**
 * Cross-screen event delivered from AI BottomSheet to the active PostDetailScreen
 * so clicking「填入评论」expands the inline comment composer prefilled with the selected reply.
 */
data class DetailCommentPrefillRequest(
    val postId: String,
    val text: String,
    val nonce: Long = System.nanoTime(),
)
