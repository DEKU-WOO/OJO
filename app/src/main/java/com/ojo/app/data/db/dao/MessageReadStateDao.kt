package com.ojo.app.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.ojo.app.data.db.entity.MessageReadStateEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface MessageReadStateDao {

    @Query("SELECT * FROM message_read_state")
    fun observeAll(): Flow<List<MessageReadStateEntity>>

    @Query("SELECT * FROM message_read_state")
    suspend fun getAll(): List<MessageReadStateEntity>

    @Query("SELECT * FROM message_read_state WHERE category = :category LIMIT 1")
    suspend fun getByCategory(category: String): MessageReadStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: MessageReadStateEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<MessageReadStateEntity>)

    @Query("DELETE FROM message_read_state")
    suspend fun clearAll()
}
