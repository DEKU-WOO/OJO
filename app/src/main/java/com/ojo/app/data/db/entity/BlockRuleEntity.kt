package com.ojo.app.data.db.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

object BlockRuleType {
    const val KEYWORD = "KEYWORD"
    const val USER_UID = "USER_UID"
    const val USER_NAME = "USER_NAME"
}

@Entity(
    tableName = "block_rules",
    indices = [
        Index(value = ["type", "value"], unique = true),
    ],
)
data class BlockRuleEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val type: String,
    val value: String,
    val caseSensitive: Boolean = false,
    val createdAtMillis: Long = System.currentTimeMillis(),
)
