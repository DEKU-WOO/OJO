package com.ojo.app.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.ojo.app.data.db.entity.PostEntity
import kotlinx.coroutines.flow.Flow

data class PostEvictMeta(
    val id: String,
    val createdAtMillis: Long,
    val insertedAtMillis: Long,
)

@Dao
interface PostDao {
    @Query(
        """
        SELECT * FROM posts
        WHERE groupId = :groupId
        ORDER BY createdAtMillis DESC, id DESC
        """,
    )
    fun observeGroupPosts(groupId: String): Flow<List<PostEntity>>

    @Query(
        """
        SELECT * FROM posts
        WHERE groupId = :groupId
        ORDER BY createdAtMillis DESC, id DESC
        """,
    )
    suspend fun getGroupPosts(groupId: String): List<PostEntity>

    @Query(
        """
        SELECT * FROM posts
        WHERE groupId = :groupId AND isGapMarker = 0
        ORDER BY createdAtMillis DESC, id DESC
        LIMIT 1
        """,
    )
    suspend fun getLatestRealPost(groupId: String): PostEntity?

    @Query(
        """
        SELECT * FROM posts
        WHERE groupId = :groupId AND isGapMarker = 0
        ORDER BY createdAtMillis ASC, id ASC
        LIMIT 1
        """,
    )
    suspend fun getOldestRealPost(groupId: String): PostEntity?

    @Query("SELECT * FROM posts WHERE groupId = :groupId AND id = :postId LIMIT 1")
    suspend fun getPostById(groupId: String, postId: String): PostEntity?

    @Query("SELECT * FROM posts WHERE id = :postId LIMIT 1")
    suspend fun getAnyPostById(postId: String): PostEntity?

    @Query(
        """
        SELECT id FROM posts
        WHERE isGapMarker = 0
          AND (mediaJson LIKE '%' || :token || '%' OR retweetedJson LIKE '%' || :token || '%')
        LIMIT 1
        """,
    )
    suspend fun findPostIdByMediaToken(token: String): String?

    @Query("SELECT id FROM posts WHERE groupId = :groupId AND isGapMarker = 0")
    suspend fun getGroupRealPostIds(groupId: String): List<String>

    @Query("SELECT longText FROM posts WHERE id = :postId AND longText IS NOT NULL AND longText != '' LIMIT 1")
    suspend fun getCachedLongText(postId: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(posts: List<PostEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(posts: List<PostEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(post: PostEntity)

    @Query(
        """
        SELECT * FROM posts
        WHERE authorId = :authorUid AND isGapMarker = 0
        GROUP BY id
        ORDER BY createdAtMillis DESC, id DESC
        """,
    )
    suspend fun getDistinctPostsByAuthor(authorUid: String): List<PostEntity>

    @Query("DELETE FROM posts WHERE groupId = :groupId AND authorId = :authorUid AND isGapMarker = 0")
    suspend fun deleteAuthorPostsInGroup(groupId: String, authorUid: String): Int

    @Query(
        """
        DELETE FROM posts
        WHERE authorId = :authorUid
          AND isGapMarker = 0
          AND liked = 0
          AND favorited = 0
        """,
    )
    suspend fun deleteUnprotectedAuthorPostsEverywhere(authorUid: String): Int

    @Query(
        """
        DELETE FROM posts
        WHERE groupId = :groupId
          AND isGapMarker = 0
          AND liked = 0
          AND favorited = 0
          AND authorId NOT IN (:memberUids)
        """,
    )
    suspend fun deleteGroupPostsNotInMembers(groupId: String, memberUids: List<String>): Int

    @Query(
        """
        DELETE FROM posts
        WHERE groupId = :groupId
          AND isGapMarker = 0
          AND liked = 0
          AND favorited = 0
        """,
    )
    suspend fun deleteAllUnprotectedPostsInGroup(groupId: String): Int

    @Query(
        """
        UPDATE posts
        SET longText = :longText, longTextHtml = :longTextHtml
        WHERE id = :postId
        """,
    )
    suspend fun updateLongText(postId: String, longText: String, longTextHtml: String?)

    @Query(
        """
        UPDATE posts
        SET liked = :liked, attitudesCount = COALESCE(:attitudesCount, attitudesCount)
        WHERE id = :postId
        """,
    )
    suspend fun updateLikeState(postId: String, liked: Boolean, attitudesCount: Int?)

    @Query("UPDATE posts SET favorited = :favorited WHERE id = :postId")
    suspend fun updateFavoriteState(postId: String, favorited: Boolean)

    @Query("UPDATE posts SET commentsCount = :commentsCount WHERE id = :postId")
    suspend fun updateCommentsCount(postId: String, commentsCount: Int)

    @Query("UPDATE posts SET repostsCount = :repostsCount WHERE id = :postId")
    suspend fun updateRepostsCount(postId: String, repostsCount: Int)

    @Query("UPDATE posts SET mediaJson = :mediaJson WHERE id = :postId")
    suspend fun updateMediaJson(postId: String, mediaJson: String)

    @Query("UPDATE posts SET regionName = :regionName WHERE id = :postId")
    suspend fun updateRegionName(postId: String, regionName: String)

    @Query("UPDATE posts SET retweetedJson = :retweetedJson WHERE id = :postId")
    suspend fun updateRetweetedJson(postId: String, retweetedJson: String)

    @Query("SELECT * FROM posts WHERE retweetedJson LIKE '%' || :retweetedId || '%'")
    suspend fun findPostsContainingRetweet(retweetedId: String): List<PostEntity>

    @Query("DELETE FROM posts WHERE groupId = :groupId AND id = :postId")
    suspend fun deleteByGroupAndId(groupId: String, postId: String)

    @Query("DELETE FROM posts WHERE id = :postId")
    suspend fun deleteByPostId(postId: String)

    @Query("DELETE FROM posts WHERE groupId = :groupId AND isGapMarker = 1")
    suspend fun deleteGapMarkersForGroup(groupId: String)

    @Query("SELECT COUNT(*) FROM posts WHERE isGapMarker = 0")
    suspend fun countAllRealPosts(): Int

    @Query(
        """
        SELECT * FROM posts
        WHERE isGapMarker = 0 AND liked = 1
        GROUP BY id
        ORDER BY insertedAtMillis DESC, createdAtMillis DESC
        """,
    )
    suspend fun getLocallyLikedPosts(): List<PostEntity>

    @Query("SELECT MIN(createdAtMillis) FROM posts WHERE isGapMarker = 0 AND createdAtMillis > 0")
    suspend fun getOldestTimestampMillis(): Long?

    @Query("SELECT MAX(createdAtMillis) FROM posts WHERE isGapMarker = 0 AND createdAtMillis > 0")
    suspend fun getNewestTimestampMillis(): Long?

    @Query(
        """
        DELETE FROM posts
        WHERE isGapMarker = 0
          AND liked = 0
          AND favorited = 0
          AND insertedAtMillis < :cutoffMillis
          AND id NOT IN (:protectedIds)
        """,
    )
    suspend fun deleteExpiredUnprotected(cutoffMillis: Long, protectedIds: List<String>): Int

    @Query(
        """
        SELECT id FROM posts
        WHERE isGapMarker = 0
          AND liked = 0
          AND favorited = 0
          AND id NOT IN (:protectedIds)
        ORDER BY createdAtMillis DESC, id DESC
        LIMIT -1 OFFSET :keepCount
        """,
    )
    suspend fun findOverflowPostIds(keepCount: Int, protectedIds: List<String>): List<String>

    @Query(
        """
        SELECT id, createdAtMillis, insertedAtMillis FROM posts
        WHERE isGapMarker = 0
          AND liked = 0
          AND favorited = 0
        ORDER BY createdAtMillis DESC, id DESC
        """,
    )
    suspend fun getUnprotectedRealPostsMeta(): List<PostEvictMeta>

    @Query("DELETE FROM posts WHERE id IN (:postIds)")
    suspend fun deleteByPostIds(postIds: List<String>): Int

    @Query("DELETE FROM posts")
    suspend fun clearAllPosts()
}
