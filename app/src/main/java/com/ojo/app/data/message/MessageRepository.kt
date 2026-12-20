package com.ojo.app.data.message

import com.ojo.app.data.db.dao.MessageReadStateDao
import com.ojo.app.data.db.entity.MessageReadStateEntity
import com.ojo.app.data.network.WeiboAuthExpiredException
import com.ojo.app.data.network.WeiboCaptchaRequiredException
import com.ojo.app.data.network.WeiboHttpClient
import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * Repository for the personal message center (Comments / Likes / Direct Messages / @Mentions),
 * point-to-point DM history & sending, and Room-persisted read-anchor tracking.
 */
class MessageRepository(
    private val httpClient: WeiboHttpClient,
    private val readStateDao: MessageReadStateDao,
) {
    fun observeReadStates(): Flow<List<MessageReadStateEntity>> = readStateDao.observeAll()

    suspend fun getReadState(category: MessageCategory): MessageReadStateEntity? =
        withContext(Dispatchers.IO) { readStateDao.getByCategory(category.dbKey) }

    suspend fun getAllReadStates(): Map<MessageCategory, MessageReadStateEntity> =
        withContext(Dispatchers.IO) {
            val byKey = readStateDao.getAll().associateBy { it.category }
            buildMap {
                MessageCategory.entries.forEach { cat ->
                    byKey[cat.dbKey]?.let { put(cat, it) }
                }
            }
        }

    suspend fun markCategoryRead(
        category: MessageCategory,
        latestId: String,
        latestTimestamp: Long,
    ) = withContext(Dispatchers.IO) {
        val current = readStateDao.getByCategory(category.dbKey)
        val resolvedId = latestId.ifBlank {
            current?.lastReadItemId?.ifBlank { MessageReadStateEntity.EMPTY_BASELINE_ID }
                ?: MessageReadStateEntity.EMPTY_BASELINE_ID
        }
        val resolvedTs = if (latestTimestamp > 0L) latestTimestamp else (current?.lastReadTimestamp ?: 0L)
        readStateDao.upsert(
            MessageReadStateEntity(
                category = category.dbKey,
                lastReadItemId = resolvedId,
                lastReadTimestamp = resolvedTs,
                unreadCount = 0,
            ),
        )
        OjoAppLogger.i("Message", "已标记已读 category=${category.dbKey} anchor=$resolvedId")
    }

    suspend fun saveReadState(entity: MessageReadStateEntity) = withContext(Dispatchers.IO) {
        readStateDao.upsert(entity)
    }

    suspend fun clearAllReadStates() = withContext(Dispatchers.IO) {
        readStateDao.clearAll()
    }

    suspend fun resolveSelfUid(): String =
        httpClient.getCachedUid().ifBlank { runCatching { httpClient.resolveCurrentUid() }.getOrDefault("") }

    // --------------------------------------------------------- 4-category list fetchers

    suspend fun fetchComments(page: Int = 1): Result<MessagePageResult<MessageNotificationItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val root = httpClient.fetchMessageComments(page)
                val parsed = withContext(Dispatchers.Default) {
                    WeiboMessageParser.parseComments(root, page)
                }
                OjoAppLogger.i(
                    "Message",
                    "收到评论拉取成功 (m.weibo.cn/message/cmt, page=$page, count=${parsed.items.size}, empty=${parsed.isExplicitEmpty})",
                )
                parsed
            }.onFailure { t ->
                if (t is WeiboAuthExpiredException || t is WeiboCaptchaRequiredException) {
                    OjoAppLogger.w("Message", "收到评论中断: ${t.message}")
                } else {
                    OjoAppLogger.w("Message", "收到评论拉取失败 (page=$page): ${t.message}")
                }
            }
        }

    suspend fun fetchLikes(page: Int = 1): Result<MessagePageResult<MessageNotificationItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val root = httpClient.fetchMessageLikes(page)
                val parsed = withContext(Dispatchers.Default) {
                    WeiboMessageParser.parseLikes(root, page)
                }
                OjoAppLogger.i(
                    "Message",
                    "收到赞拉取成功 (m.weibo.cn/message/attitude, page=$page, count=${parsed.items.size}, empty=${parsed.isExplicitEmpty})",
                )
                parsed
            }.onFailure { t ->
                OjoAppLogger.w("Message", "收到赞拉取失败 (page=$page): ${t.message}")
            }
        }

    suspend fun fetchConversations(page: Int = 1): Result<MessagePageResult<DirectMessageConversation>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val root = httpClient.fetchMessageConversations(page)
                val parsed = withContext(Dispatchers.Default) {
                    WeiboMessageParser.parseConversations(root, page)
                }
                OjoAppLogger.i(
                    "Message",
                    "私信会话拉取成功 (m.weibo.cn/message/msglist, page=$page, count=${parsed.items.size}, empty=${parsed.isExplicitEmpty})",
                )
                parsed
            }.onFailure { t ->
                OjoAppLogger.w("Message", "私信会话拉取失败 (page=$page): ${t.message}")
            }
        }

    suspend fun fetchMentions(page: Int = 1): Result<MessagePageResult<MessageNotificationItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val root = httpClient.fetchMessageMentions(page)
                val parsed = withContext(Dispatchers.Default) {
                    WeiboMessageParser.parseMentions(root, page)
                }
                OjoAppLogger.i(
                    "Message",
                    "@我拉取成功 (m.weibo.cn/message/mentionsAt, page=$page, count=${parsed.items.size}, empty=${parsed.isExplicitEmpty})",
                )
                parsed
            }.onFailure { t ->
                OjoAppLogger.w("Message", "@我拉取失败 (page=$page): ${t.message}")
            }
        }

    // --------------------------------------------------------- Direct Message Chat

    suspend fun fetchChatHistory(
        targetUid: String,
        count: Int = 20,
        sinceId: String? = null,
    ): Result<ChatHistoryResult> = withContext(Dispatchers.IO) {
        runCatching {
            val selfUid = resolveSelfUid()
            val root = httpClient.fetchChatHistory(
                targetUid = targetUid,
                count = count,
                sinceId = sinceId,
            )
            val parsed = withContext(Dispatchers.Default) {
                WeiboMessageParser.parseChatHistory(root, selfUid = selfUid, requestedCount = count)
            }
            OjoAppLogger.i(
                "Message",
                "私信历史拉取成功 (uid=$targetUid, since=${sinceId ?: "0"}, count=${parsed.messages.size}, hasMore=${parsed.hasMore})",
            )
            parsed
        }.onFailure { t ->
            OjoAppLogger.w("Message", "私信历史拉取失败 (uid=$targetUid): ${t.message}")
        }
    }

    suspend fun sendDirectMessage(
        targetUid: String,
        content: String,
    ): Result<DirectMessageItem> = withContext(Dispatchers.IO) {
        runCatching {
            val selfUid = resolveSelfUid()
            val obj = httpClient.sendDirectMessage(targetUid = targetUid, content = content)
            val sent = withContext(Dispatchers.Default) {
                WeiboMessageParser.parseSentChatMessage(obj, selfUid = selfUid, fallbackText = content.trim())
            }
            OjoAppLogger.i("Message", "私信发送成功 (uid=$targetUid, msgId=${sent.id})")
            sent
        }.onFailure { t ->
            OjoAppLogger.w("Message", "私信发送失败 (uid=$targetUid): ${t.message}")
        }
    }
}
