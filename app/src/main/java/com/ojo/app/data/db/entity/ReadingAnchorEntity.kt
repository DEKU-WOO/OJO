package com.ojo.app.data.db.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "reading_anchors")
data class ReadingAnchorEntity(
    @PrimaryKey
    val groupId: String,
    val anchorPostId: String,
    val firstVisibleItemIndex: Int = 0,
    val firstVisibleItemScrollOffset: Int = 0,
    val updatedAtMillis: Long = System.currentTimeMillis(),
)
