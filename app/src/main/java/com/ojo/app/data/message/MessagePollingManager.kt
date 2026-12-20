package com.ojo.app.data.message

import android.os.SystemClock
import com.ojo.app.data.db.entity.MessageReadStateEntity
import com.ojo.app.data.network.WeiboAuthExpiredException
import com.ojo.app.data.network.WeiboCaptchaRequiredException
import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.random.Random

/**
 * Foreground-only, strictly serial, priority-ordered lightweight message polling engine.
 *
 * Guarantees:
 * - Single coroutine queue polling **COMMENT -> LIKE -> DM -> MENTION** sequentially.
 * - Mandatory random jitter `350L..500L` ms between consecutive requests.
 * - First run without local baseline silently records the latest ID without false unread badges.
 * - `LIKE` only flips a subtle dot flag (`0/1`), never enters the numeric badge or banner capsule.
 * - Emits at most **one** highest-priority floating banner event per round (`COMMENT > DM > MENTION`).
 * - Immediately cancels on `ON_STOP` and releases completely on destroy/sign-out (zero background drain).
 */
class MessagePollingManager(
    private val repository: MessageRepository,
    private val scope: CoroutineScope,
) {
    private val _unreadSummary = MutableStateFlow(MessageUnreadSummary())
    val unreadSummary: StateFlow<MessageUnreadSummary> = _unreadSummary.asStateFlow()

    private val _bannerEvents = MutableSharedFlow<MessageBannerEvent>(extraBufferCapacity = 4)
    val bannerEvents: SharedFlow<MessageBannerEvent> = _bannerEvents.asSharedFlow()

    private val pollMutex = Mutex()
    private var pollingJob: Job? = null
    private var isForeground: Boolean = false
    private var hasCompletedAnyRound: Boolean = false
    private var lastPollElapsedMs: Long = 0L
    private var bannerSequence: Long = 0L

    @Volatile
    private var viewingMessageScreen: Boolean = false

    @Volatile
    private var viewingMessageTab: MessageCategory? = null

    @Volatile
    private var viewingChatPeerUid: String? = null

    private val lastNotifiedTopId = mutableMapOf<MessageCategory, String>()

    @Volatile
    private var clearedDmServerUnreadBaseline: Int = 0

    init {
        // Hydrate persisted badge summary from Room immediately on startup
        scope.launch {
            runCatching {
                val states = repository.getAllReadStates()
                _unreadSummary.value = buildSummaryFromStates(states)
            }
        }
    }

    fun setViewingMessageScreen(active: Boolean, activeTab: MessageCategory?) {
        viewingMessageScreen = active
        viewingMessageTab = if (active) activeTab else null
    }

    fun setViewingChatPeer(peerUid: String?) {
        viewingChatPeerUid = peerUid?.takeIf { it.isNotBlank() }
    }

    /**
     * Call from `MainActivity.onResume` / authenticated Home entry.
     * - Cold start: polls after ~1000ms.
     * - Returning from background after >15s: catches up within ~900ms.
     * - Continues looping every ~50s while staying in foreground.
     */
    fun onForegroundResume() {
        isForeground = true
        if (pollingJob?.isActive == true) return

        val nowElapsed = SystemClock.elapsedRealtime()
        val initialDelayMs = when {
            !hasCompletedAnyRound -> COLD_START_DELAY_MS
            nowElapsed - lastPollElapsedMs > RESUME_STALE_THRESHOLD_MS -> RESUME_CATCHUP_DELAY_MS
            else -> (POLL_INTERVAL_MS - (nowElapsed - lastPollElapsedMs)).coerceAtLeast(2_000L)
        }

        pollingJob = scope.launch {
            delay(initialDelayMs)
            while (isActive && isForeground) {
                runSingleSerialRound()
                delay(Random.nextLong(POLL_INTERVAL_MIN_MS, POLL_INTERVAL_MAX_MS + 1L))
            }
        }
    }

    /**
     * Call from `MainActivity.onStop`. Immediately cancels foreground polling loop.
     */
    fun onBackgroundStop() {
        isForeground = false
        pollingJob?.cancel()
        pollingJob = null
    }

    /**
     * Completely releases polling resources (e.g. activity finish / process teardown).
     */
    fun release() {
        isForeground = false
        pollingJob?.cancel()
        pollingJob = null
    }

    /**
     * Clears in-memory unread badges and stops polling when the user signs out.
     */
    fun resetForSignOut() {
        release()
        hasCompletedAnyRound = false
        lastPollElapsedMs = 0L
        lastNotifiedTopId.clear()
        clearedDmServerUnreadBaseline = 0
        _unreadSummary.value = MessageUnreadSummary()
    }

    /**
     * Marks a category as read in Room and updates reactive badge flows immediately.
     */
    suspend fun markCategoryRead(
        category: MessageCategory,
        latestId: String,
        latestTimestamp: Long,
        dmServerUnreadCount: Int = 0,
    ) {
        if (category == MessageCategory.DM) {
            clearedDmServerUnreadBaseline = dmServerUnreadCount.coerceAtLeast(0)
        }
        repository.markCategoryRead(category, latestId, latestTimestamp)
        if (latestId.isNotBlank()) {
            lastNotifiedTopId[category] = latestId
        }
        val current = _unreadSummary.value
        _unreadSummary.value = when (category) {
            MessageCategory.COMMENT -> current.copy(commentUnread = 0)
            MessageCategory.LIKE -> current.copy(hasNewLike = false)
            MessageCategory.DM -> current.copy(dmUnread = 0)
            MessageCategory.MENTION -> current.copy(mentionUnread = 0)
        }
    }

    /**
     * Synchronizes DM read anchor using the exact same `computeDmAnchor()` algorithm
     * when the user enters or leaves [DirectMessageScreen].
     */
    fun syncDmReadAnchorAsync() {
        scope.launch {
            runCatching {
                val page = repository.fetchConversations(page = 1).getOrNull() ?: return@launch
                val anchor = computeDmAnchor(page.items)
                val topTs = page.items.firstOrNull()?.updatedAtMillis ?: 0L
                val serverUnreadSum = page.items.sumOf { it.unreadCount }
                markCategoryRead(
                    category = MessageCategory.DM,
                    latestId = anchor,
                    latestTimestamp = topTs,
                    dmServerUnreadCount = serverUnreadSum,
                )
            }
        }
    }

    private suspend fun runSingleSerialRound() {
        if (!isForeground) return
        pollMutex.withLock {
            if (!isForeground) return
            val existingStates = runCatching { repository.getAllReadStates() }.getOrDefault(emptyMap())
            var nextCommentUnread = existingStates[MessageCategory.COMMENT]?.unreadCount ?: 0
            var nextHasNewLike = (existingStates[MessageCategory.LIKE]?.unreadCount ?: 0) > 0
            var nextDmUnread = existingStates[MessageCategory.DM]?.unreadCount ?: 0
            var nextMentionUnread = existingStates[MessageCategory.MENTION]?.unreadCount ?: 0

            var bestBannerCandidate: MessageBannerEvent? = null
            var bestPriority = Int.MAX_VALUE
            var abortRound = false

            // 1. COMMENT
            val commentResult = repository.fetchComments(page = 1)
            commentResult.onSuccess { page ->
                val outcome = evaluateNotificationCategory(
                    category = MessageCategory.COMMENT,
                    items = page.items,
                    explicitEmpty = page.isExplicitEmpty,
                    existing = existingStates[MessageCategory.COMMENT],
                )
                nextCommentUnread = outcome.unreadCount
                if (outcome.shouldNotify && outcome.topItem != null) {
                    val suppressed = viewingMessageScreen && viewingMessageTab == MessageCategory.COMMENT
                    if (!suppressed && MessageCategory.COMMENT.priority < bestPriority) {
                        bestPriority = MessageCategory.COMMENT.priority
                        bestBannerCandidate = MessageBannerEvent(
                            id = ++bannerSequence,
                            category = MessageCategory.COMMENT,
                            text = "💬 @${outcome.topItem.actor.screenName} 评论了你的微博 · 点击查看",
                        )
                    }
                }
            }.onFailure { t ->
                if (t is CancellationException) throw t
                if (t is WeiboAuthExpiredException || t is WeiboCaptchaRequiredException) {
                    abortRound = true
                }
            }

            if (abortRound || !isForeground) {
                hasCompletedAnyRound = true
                lastPollElapsedMs = SystemClock.elapsedRealtime()
                return
            }
            interRequestDelay()

            // 2. LIKE (dot indicator only; NEVER emits banner capsule)
            val likeResult = repository.fetchLikes(page = 1)
            likeResult.onSuccess { page ->
                nextHasNewLike = evaluateLikeCategory(
                    items = page.items,
                    explicitEmpty = page.isExplicitEmpty,
                    existing = existingStates[MessageCategory.LIKE],
                )
            }.onFailure { t ->
                if (t is CancellationException) throw t
                if (t is WeiboAuthExpiredException || t is WeiboCaptchaRequiredException) {
                    abortRound = true
                }
            }

            if (abortRound || !isForeground) {
                _unreadSummary.value = MessageUnreadSummary(
                    commentUnread = nextCommentUnread,
                    hasNewLike = nextHasNewLike,
                    dmUnread = nextDmUnread,
                    mentionUnread = nextMentionUnread,
                )
                hasCompletedAnyRound = true
                lastPollElapsedMs = SystemClock.elapsedRealtime()
                return
            }
            interRequestDelay()

            // 3. DM
            val dmResult = repository.fetchConversations(page = 1)
            dmResult.onSuccess { page ->
                val outcome = evaluateDmCategory(
                    items = page.items,
                    explicitEmpty = page.isExplicitEmpty,
                    existing = existingStates[MessageCategory.DM],
                )
                nextDmUnread = outcome.unreadCount
                if (outcome.shouldNotify && outcome.topConversation != null) {
                    val peer = outcome.topConversation
                    val suppressed = (viewingMessageScreen && viewingMessageTab == MessageCategory.DM) ||
                        viewingChatPeerUid == peer.peerUid
                    if (!suppressed && MessageCategory.DM.priority < bestPriority) {
                        bestPriority = MessageCategory.DM.priority
                        bestBannerCandidate = MessageBannerEvent(
                            id = ++bannerSequence,
                            category = MessageCategory.DM,
                            text = "✉️ @${peer.peerName} 发来一条私信 · 点击查看",
                            targetPeerUid = peer.peerUid,
                            targetPeerName = peer.peerName,
                            targetPeerAvatar = peer.peerAvatarUrl,
                        )
                    }
                }
            }.onFailure { t ->
                if (t is CancellationException) throw t
                if (t is WeiboAuthExpiredException || t is WeiboCaptchaRequiredException) {
                    abortRound = true
                }
            }

            if (abortRound || !isForeground) {
                _unreadSummary.value = MessageUnreadSummary(
                    commentUnread = nextCommentUnread,
                    hasNewLike = nextHasNewLike,
                    dmUnread = nextDmUnread,
                    mentionUnread = nextMentionUnread,
                )
                hasCompletedAnyRound = true
                lastPollElapsedMs = SystemClock.elapsedRealtime()
                return
            }
            interRequestDelay()

            // 4. MENTION
            val mentionResult = repository.fetchMentions(page = 1)
            mentionResult.onSuccess { page ->
                val outcome = evaluateNotificationCategory(
                    category = MessageCategory.MENTION,
                    items = page.items,
                    explicitEmpty = page.isExplicitEmpty,
                    existing = existingStates[MessageCategory.MENTION],
                )
                nextMentionUnread = outcome.unreadCount
                if (outcome.shouldNotify && outcome.topItem != null) {
                    val suppressed = viewingMessageScreen && viewingMessageTab == MessageCategory.MENTION
                    if (!suppressed && MessageCategory.MENTION.priority < bestPriority) {
                        bestPriority = MessageCategory.MENTION.priority
                        bestBannerCandidate = MessageBannerEvent(
                            id = ++bannerSequence,
                            category = MessageCategory.MENTION,
                            text = "🔔 @${outcome.topItem.actor.screenName} 提到了你 · 点击查看",
                        )
                    }
                }
            }.onFailure { t ->
                if (t is CancellationException) throw t
            }

            val updatedSummary = MessageUnreadSummary(
                commentUnread = nextCommentUnread,
                hasNewLike = nextHasNewLike,
                dmUnread = nextDmUnread,
                mentionUnread = nextMentionUnread,
            )
            _unreadSummary.value = updatedSummary
            hasCompletedAnyRound = true
            lastPollElapsedMs = SystemClock.elapsedRealtime()

            OjoAppLogger.i(
                "Message",
                "轮询完成 cmt=${updatedSummary.commentUnread} like=${updatedSummary.hasNewLike} dm=${updatedSummary.dmUnread} at=${updatedSummary.mentionUnread}",
            )

            bestBannerCandidate?.let { event ->
                if (isForeground) {
                    _bannerEvents.tryEmit(event)
                }
            }
        }
    }

    private suspend fun interRequestDelay() {
        delay(Random.nextLong(INTER_REQUEST_MIN_DELAY_MS, INTER_REQUEST_MAX_DELAY_MS + 1L))
    }

    private data class NotificationEvalOutcome(
        val unreadCount: Int,
        val shouldNotify: Boolean,
        val topItem: MessageNotificationItem? = null,
    )

    private suspend fun evaluateNotificationCategory(
        category: MessageCategory,
        items: List<MessageNotificationItem>,
        explicitEmpty: Boolean,
        existing: MessageReadStateEntity?,
    ): NotificationEvalOutcome {
        val top = items.firstOrNull()
        val hasBaseline = existing != null &&
            (existing.lastReadItemId.isNotBlank() || existing.lastReadTimestamp > 0L)

        // First cold start without persisted baseline: quietly anchor latest item, zero false unread
        if (!hasBaseline) {
            if (top != null) {
                repository.saveReadState(
                    MessageReadStateEntity(
                        category = category.dbKey,
                        lastReadItemId = top.id,
                        lastReadTimestamp = top.createdAtMillis,
                        unreadCount = 0,
                    ),
                )
                lastNotifiedTopId[category] = top.id
            } else if (explicitEmpty) {
                repository.saveReadState(
                    MessageReadStateEntity(
                        category = category.dbKey,
                        lastReadItemId = MessageReadStateEntity.EMPTY_BASELINE_ID,
                        lastReadTimestamp = 0L,
                        unreadCount = 0,
                    ),
                )
            }
            return NotificationEvalOutcome(unreadCount = 0, shouldNotify = false)
        }

        if (top == null) {
            return NotificationEvalOutcome(unreadCount = existing!!.unreadCount, shouldNotify = false)
        }

        val anchorId = existing!!.lastReadItemId
        val anchorTs = existing.lastReadTimestamp
        val unread = if (anchorId == MessageReadStateEntity.EMPTY_BASELINE_ID) {
            items.size
        } else {
            val idx = items.indexOfFirst { it.id == anchorId }
            when {
                idx >= 0 -> idx
                top.createdAtMillis > anchorTs -> items.count { it.createdAtMillis > anchorTs }.coerceAtLeast(1)
                else -> 0
            }
        }

        val changed = unread != existing.unreadCount
        if (changed) {
            repository.saveReadState(existing.copy(unreadCount = unread))
        }

        val isNewlyArrived = unread > 0 && lastNotifiedTopId[category] != top.id && top.id != anchorId
        if (isNewlyArrived) {
            lastNotifiedTopId[category] = top.id
        }
        return NotificationEvalOutcome(
            unreadCount = unread,
            shouldNotify = isNewlyArrived,
            topItem = top,
        )
    }

    private suspend fun evaluateLikeCategory(
        items: List<MessageNotificationItem>,
        explicitEmpty: Boolean,
        existing: MessageReadStateEntity?,
    ): Boolean {
        val top = items.firstOrNull()
        val hasBaseline = existing != null &&
            (existing.lastReadItemId.isNotBlank() || existing.lastReadTimestamp > 0L)

        if (!hasBaseline) {
            if (top != null) {
                repository.saveReadState(
                    MessageReadStateEntity(
                        category = MessageCategory.LIKE.dbKey,
                        lastReadItemId = top.id,
                        lastReadTimestamp = top.createdAtMillis,
                        unreadCount = 0,
                    ),
                )
            } else if (explicitEmpty) {
                repository.saveReadState(
                    MessageReadStateEntity(
                        category = MessageCategory.LIKE.dbKey,
                        lastReadItemId = MessageReadStateEntity.EMPTY_BASELINE_ID,
                        lastReadTimestamp = 0L,
                        unreadCount = 0,
                    ),
                )
            }
            return false
        }

        if (top == null) return (existing!!.unreadCount > 0)
        val anchorId = existing!!.lastReadItemId
        val anchorTs = existing.lastReadTimestamp
        val hasNew = if (anchorId == MessageReadStateEntity.EMPTY_BASELINE_ID) {
            true
        } else {
            top.id != anchorId && top.createdAtMillis >= anchorTs
        }
        val nextInt = if (hasNew) 1 else 0
        if (nextInt != existing.unreadCount) {
            repository.saveReadState(existing.copy(unreadCount = nextInt))
        }
        return hasNew
    }

    private data class DmEvalOutcome(
        val unreadCount: Int,
        val shouldNotify: Boolean,
        val topConversation: DirectMessageConversation? = null,
    )

    private suspend fun evaluateDmCategory(
        items: List<DirectMessageConversation>,
        explicitEmpty: Boolean,
        existing: MessageReadStateEntity?,
    ): DmEvalOutcome {
        val top = items.firstOrNull()
        val topAnchor = computeDmAnchor(items)
        val hasBaseline = existing != null && existing.lastReadItemId.isNotBlank()

        if (!hasBaseline) {
            if (top != null && topAnchor.isNotBlank()) {
                repository.saveReadState(
                    MessageReadStateEntity(
                        category = MessageCategory.DM.dbKey,
                        lastReadItemId = topAnchor,
                        lastReadTimestamp = top.updatedAtMillis,
                        unreadCount = 0,
                    ),
                )
                lastNotifiedTopId[MessageCategory.DM] = topAnchor
                clearedDmServerUnreadBaseline = items.sumOf { it.unreadCount }
            } else if (explicitEmpty) {
                repository.saveReadState(
                    MessageReadStateEntity(
                        category = MessageCategory.DM.dbKey,
                        lastReadItemId = MessageReadStateEntity.EMPTY_BASELINE_ID,
                        lastReadTimestamp = 0L,
                        unreadCount = 0,
                    ),
                )
            }
            return DmEvalOutcome(unreadCount = 0, shouldNotify = false)
        }

        if (top == null || topAnchor.isBlank()) {
            return DmEvalOutcome(unreadCount = existing!!.unreadCount, shouldNotify = false)
        }

        val anchorId = existing!!.lastReadItemId
        val anchorTs = existing.lastReadTimestamp
        val serverUnreadSum = items.sumOf { it.unreadCount }

        val unread: Int
        val notifyPeer: DirectMessageConversation
        val notifyAnchor: String
        val isNewlyArrived: Boolean

        if (topAnchor == anchorId) {
            // Stable anchor unchanged: NEVER fabricate fake unread badges or re-pop banner
            // unless Weibo reports a strictly higher unread count than what we already read.
            val hasHigherServerUnread = serverUnreadSum > clearedDmServerUnreadBaseline &&
                serverUnreadSum > existing.unreadCount
            unread = if (hasHigherServerUnread) {
                serverUnreadSum
            } else {
                existing.unreadCount
            }
            notifyPeer = items.firstOrNull { it.unreadCount > 0 } ?: top
            notifyAnchor = notifyPeer.stableItemAnchor
            isNewlyArrived = hasHigherServerUnread && unread > 0 && lastNotifiedTopId[MessageCategory.DM] != notifyAnchor
        } else {
            clearedDmServerUnreadBaseline = 0
            val deltaFromAnchor = if (anchorId == MessageReadStateEntity.EMPTY_BASELINE_ID) {
                items.size
            } else {
                val idx = items.indexOfFirst { it.stableItemAnchor == anchorId }
                when {
                    idx >= 0 -> idx
                    anchorTs > 0L && top.updatedAtMillis > anchorTs ->
                        items.count { it.updatedAtMillis > anchorTs }.coerceAtLeast(1)
                    else -> 1
                }
            }
            unread = maxOf(serverUnreadSum, deltaFromAnchor)
            notifyPeer = items.firstOrNull { it.unreadCount > 0 } ?: top
            notifyAnchor = notifyPeer.stableItemAnchor
            isNewlyArrived = unread > 0 && lastNotifiedTopId[MessageCategory.DM] != notifyAnchor
        }

        if (unread != existing.unreadCount) {
            repository.saveReadState(existing.copy(unreadCount = unread))
        }
        if (isNewlyArrived) {
            lastNotifiedTopId[MessageCategory.DM] = notifyAnchor
        }
        return DmEvalOutcome(
            unreadCount = unread,
            shouldNotify = isNewlyArrived,
            topConversation = notifyPeer,
        )
    }

    private fun buildSummaryFromStates(
        states: Map<MessageCategory, MessageReadStateEntity>,
    ): MessageUnreadSummary = MessageUnreadSummary(
        commentUnread = states[MessageCategory.COMMENT]?.unreadCount?.coerceAtLeast(0) ?: 0,
        hasNewLike = (states[MessageCategory.LIKE]?.unreadCount ?: 0) > 0,
        dmUnread = states[MessageCategory.DM]?.unreadCount?.coerceAtLeast(0) ?: 0,
        mentionUnread = states[MessageCategory.MENTION]?.unreadCount?.coerceAtLeast(0) ?: 0,
    )

    companion object {
        private const val COLD_START_DELAY_MS = 1_000L
        private const val RESUME_CATCHUP_DELAY_MS = 850L
        private const val RESUME_STALE_THRESHOLD_MS = 15_000L
        private const val POLL_INTERVAL_MS = 50_000L
        private const val POLL_INTERVAL_MIN_MS = 45_000L
        private const val POLL_INTERVAL_MAX_MS = 60_000L
        private const val INTER_REQUEST_MIN_DELAY_MS = 350L
        private const val INTER_REQUEST_MAX_DELAY_MS = 500L
    }
}
