package com.ojo.app.data.db.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "feed_groups")
data class FeedGroupEntity(
    @PrimaryKey
    val gid: String,
    val title: String,
    val containerId: String = "",
    val sortOrder: Int = 0,
    val isDefault: Boolean = false,
    val isCustom: Boolean = false,
    val isVisible: Boolean = true,
    val userCustomized: Boolean = false,
    val updatedAtMillis: Long = System.currentTimeMillis(),
) {
    companion object {
        fun defaultAllGroup(): FeedGroupEntity = FeedGroupEntity(
            gid = PostEntity.GROUP_ALL_FOLLOWING,
            title = "全部关注",
            containerId = "",
            sortOrder = 0,
            isDefault = true,
            isCustom = false,
            isVisible = true,
            userCustomized = false,
            updatedAtMillis = System.currentTimeMillis(),
        )
    }
}
