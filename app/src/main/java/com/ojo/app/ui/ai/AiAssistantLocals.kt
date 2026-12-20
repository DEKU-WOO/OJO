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
