package com.ojo.app.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.ojo.app.data.db.entity.FeedGroupEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface FeedGroupDao {
    @Query("SELECT * FROM feed_groups ORDER BY sortOrder ASC, gid ASC")
    fun observeGroups(): Flow<List<FeedGroupEntity>>

    @Query("SELECT * FROM feed_groups ORDER BY sortOrder ASC, gid ASC")
    suspend fun getGroups(): List<FeedGroupEntity>

    @Query("SELECT * FROM feed_groups WHERE gid = :gid LIMIT 1")
    suspend fun getById(gid: String): FeedGroupEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(groups: List<FeedGroupEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(group: FeedGroupEntity)

    @Query("DELETE FROM feed_groups WHERE isDefault = 0 AND gid NOT IN (:keepGids)")
    suspend fun deleteCustomGroupsNotIn(keepGids: List<String>)

    @Query("DELETE FROM feed_groups WHERE isDefault = 0")
    suspend fun deleteAllCustomGroups()
}
