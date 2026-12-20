package com.ojo.app.data.db.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Persists per-category read anchors and unread counts for the personal message center.
 *
 * Categories strictly follow priority order:
 * - [CATEGORY_COMMENT] (`COMMENT`)
 * - [CATEGORY_LIKE] (`LIKE`) — [unreadCount] is strictly `0` or `1` (dot indicator only)
 * - [CATEGORY_DM] (`DM`)
 * - [CATEGORY_MENTION] (`MENTION`)
 */
@Entity(tableName = "message_read_state")
data class MessageReadStateEntity(
    @PrimaryKey
    val category: String,
    val lastReadItemId: String = "",
    val lastReadTimestamp: Long = 0L,
    val unreadCount: Int = 0,
) {
    companion object {
        const val CATEGORY_COMMENT = "COMMENT"
        const val CATEGORY_LIKE = "LIKE"
        const val CATEGORY_DM = "DM"
        const val CATEGORY_MENTION = "MENTION"
        const val EMPTY_BASELINE_ID = "__empty__"
    }
}
