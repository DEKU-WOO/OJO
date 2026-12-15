package com.ojo.app.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.ojo.app.data.db.entity.ReadingAnchorEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ReadingAnchorDao {
    @Query("SELECT * FROM reading_anchors WHERE groupId = :groupId LIMIT 1")
    fun observeAnchor(groupId: String): Flow<ReadingAnchorEntity?>

    @Query("SELECT * FROM reading_anchors WHERE groupId = :groupId LIMIT 1")
    suspend fun getAnchor(groupId: String): ReadingAnchorEntity?

    @Query("SELECT * FROM reading_anchors")
    suspend fun getAllAnchors(): List<ReadingAnchorEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(anchor: ReadingAnchorEntity)

    @Query("DELETE FROM reading_anchors WHERE groupId = :groupId")
    suspend fun deleteAnchor(groupId: String)

    @Query("DELETE FROM reading_anchors")
    suspend fun clearAll()
}
