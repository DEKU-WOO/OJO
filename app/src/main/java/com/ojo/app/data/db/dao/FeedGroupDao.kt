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

    @Query("SELECT * FROM feed_groups WHERE isVisible = 1 ORDER BY sortOrder ASC, gid ASC")
    fun observeVisibleGroups(): Flow<List<FeedGroupEntity>>

    @Query("SELECT * FROM feed_groups ORDER BY sortOrder ASC, gid ASC")
    suspend fun getGroups(): List<FeedGroupEntity>

    @Query("SELECT * FROM feed_groups WHERE isVisible = 1 ORDER BY sortOrder ASC, gid ASC")
    suspend fun getVisibleGroups(): List<FeedGroupEntity>

    @Query("SELECT * FROM feed_groups WHERE gid = :gid LIMIT 1")
    suspend fun getById(gid: String): FeedGroupEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(groups: List<FeedGroupEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(group: FeedGroupEntity)

    @Query("UPDATE feed_groups SET isVisible = :isVisible, userCustomized = 1 WHERE gid = :gid AND isDefault = 0")
    suspend fun updateVisibility(gid: String, isVisible: Boolean)

    @Query("DELETE FROM feed_groups WHERE isDefault = 0 AND gid IN (:gids)")
    suspend fun deleteByGids(gids: List<String>): Int

    @Query("DELETE FROM feed_groups WHERE isDefault = 0 AND gid NOT IN (:keepGids)")
    suspend fun deleteCustomGroupsNotIn(keepGids: List<String>)

    @Query("DELETE FROM feed_groups WHERE isDefault = 0")
    suspend fun deleteAllCustomGroups()
}
