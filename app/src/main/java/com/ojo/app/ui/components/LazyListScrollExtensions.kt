package com.ojo.app.ui.components

import androidx.compose.foundation.lazy.LazyListState

/**
 * Smoothly scrolls a [LazyListState] to the top without decoding hundreds of intermediate items:
 * - Already at top (`index == 0 && offset == 0`): no-op.
 * - Far down (`index > 12`): silently jump to item 8 first, then animate smoothly to item 0.
 * - Otherwise: animate directly to item 0.
 */
suspend fun LazyListState.smoothScrollToTop() {
    if (firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset == 0) return
    if (firstVisibleItemIndex > 12) {
        scrollToItem(8)
    }
    animateScrollToItem(0)
}
