package com.ojo.app.data.feed

import android.os.SystemClock
import com.ojo.app.data.db.dao.PostDao
import com.ojo.app.data.db.entity.PostEntity
import com.ojo.app.data.network.WeiboAuthExpiredException
import com.ojo.app.data.network.WeiboCaptchaRequiredException
import com.ojo.app.data.network.WeiboHttpClient
import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Silent long-text (>140 chars) preloader protected by 4 safety valves:
 * 1. Scroll-settle debounce (`700ms`): only enqueues candidates after list scrolling settles.
 * 2. Single-channel serial queue (`400ms` pacing): never fires concurrent `/statuses/extend` bursts.
 * 3. Room cache deduplication: checks both in-memory completed set and Room `longText` before requesting.
 * 4. Automatic circuit breaker: trips on auth/captcha error or 3 consecutive failures for a cooldown window.
 */
class LongTextPreloader(
    private val httpClient: WeiboHttpClient,
    private val postDao: PostDao,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val queue = Channel<String>(capacity = Channel.UNLIMITED)
    private val inFlightOrDone = Collections.synchronizedSet(HashSet<String>())
    private val consecutiveFailures = AtomicInteger(0)
    private val circuitOpenUntilElapsedMs = AtomicLong(0L)

    @Volatile
    private var debounceJob: Job? = null

    init {
        startSerialConsumer()
    }

    /**
     * Valve #1: Called when visible items in the feed settle/change.
     * Cancels previous pending debounce and waits [SETTLE_DEBOUNCE_MS] (700ms) before enqueueing.
     */
    fun onVisiblePostsChanged(visiblePosts: List<PostEntity>) {
        debounceJob?.cancel()
        val candidates = visiblePosts
            .asSequence()
            .filter { !it.isGapMarker && it.isLongText && it.longText.isNullOrBlank() }
            .map { it.id }
            .distinct()
            .toList()

        if (candidates.isEmpty()) return

        debounceJob = scope.launch {
            delay(SETTLE_DEBOUNCE_MS)
            enqueuePostIds(candidates)
        }
    }

    fun enqueuePostIds(postIds: List<String>) {
        if (isCircuitOpen()) return
        postIds.forEach { rawId ->
            val id = rawId.trim()
            if (id.isNotEmpty() && inFlightOrDone.add(id)) {
                queue.trySend(id)
            }
        }
    }

    fun resetCircuitBreaker() {
        consecutiveFailures.set(0)
        circuitOpenUntilElapsedMs.set(0L)
        OjoAppLogger.i("LongText", "长文预加载熔断器已手动复位")
    }

    fun isCircuitOpen(): Boolean {
        val until = circuitOpenUntilElapsedMs.get()
        return until > 0L && SystemClock.elapsedRealtime() < until
    }

    private fun startSerialConsumer() {
        scope.launch {
            for (postId in queue) {
                if (isCircuitOpen()) {
                    inFlightOrDone.remove(postId)
                    continue
                }

                // Valve #3: Check Room cache before network request
                val cached = runCatching { postDao.getCachedLongText(postId) }.getOrNull()
                if (!cached.isNullOrBlank()) {
                    continue
                }

                val startMs = SystemClock.elapsedRealtime()
                val outcome = runCatching {
                    val url = "https://m.weibo.cn/statuses/extend".toHttpUrl().newBuilder()
                        .addQueryParameter("id", postId)
                        .build()
                        .toString()
                    val root = httpClient.getMobileJson(
                        pathOrUrl = url,
                        allowCaptchaRetry = false, // Never pop captcha from silent background preloader
                    )
                    WeiboFeedParser.parseLongText(root)
                }

                outcome.onSuccess { parsed ->
                    consecutiveFailures.set(0)
                    if (parsed != null) {
                        runCatching {
                            postDao.updateLongText(
                                postId = postId,
                                longText = parsed.plain,
                                longTextHtml = parsed.html,
                            )
                        }
                        val costMs = SystemClock.elapsedRealtime() - startMs
                        OjoAppLogger.d(
                            "LongText",
                            "静默预加载全文成功 id=$postId (${parsed.plain.length}字, ${costMs}ms)",
                        )
                    } else {
                        OjoAppLogger.d("LongText", "接口未返回全文内容 id=$postId")
                    }
                }.onFailure { throwable ->
                    inFlightOrDone.remove(postId)
                    handleFailure(postId, throwable)
                }

                // Valve #2: Serial pacing delay between requests
                delay(SERIAL_INTERVAL_MS)
            }
        }
    }

    private fun handleFailure(postId: String, throwable: Throwable) {
        when (throwable) {
            is WeiboAuthExpiredException,
            is WeiboCaptchaRequiredException,
            -> {
                tripCircuitBreaker("命中登录失效或风控 (${throwable.javaClass.simpleName})")
            }

            else -> {
                val failures = consecutiveFailures.incrementAndGet()
                OjoAppLogger.w("LongText", "预加载失败 ($failures/$MAX_CONSECUTIVE_FAILURES) id=$postId: ${throwable.message}")
                if (failures >= MAX_CONSECUTIVE_FAILURES) {
                    tripCircuitBreaker("连续失败 $failures 次")
                }
            }
        }
    }

    private fun tripCircuitBreaker(reason: String) {
        circuitOpenUntilElapsedMs.set(SystemClock.elapsedRealtime() + CIRCUIT_COOLDOWN_MS)
        OjoAppLogger.w("LongText", "长文预加载触发自动熔断（暂停 ${CIRCUIT_COOLDOWN_MS / 1000}s）: $reason")
    }

    companion object {
        const val SETTLE_DEBOUNCE_MS = 700L
        const val SERIAL_INTERVAL_MS = 400L
        const val MAX_CONSECUTIVE_FAILURES = 3
        const val CIRCUIT_COOLDOWN_MS = 120_000L
    }
}
