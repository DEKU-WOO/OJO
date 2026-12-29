package com.ojo.app.data.network

import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale

data class CaptchaChallenge(
    val captchaUrl: String,
    val triggerUrl: String,
    val message: String,
    val requestedAtMillis: Long = System.currentTimeMillis(),
)

sealed interface CaptchaResult {
    data class Resolved(
        val updatedMobileCookies: String? = null,
        val updatedDesktopCookies: String? = null,
        val updatedXsrfToken: String? = null,
    ) : CaptchaResult

    data object Cancelled : CaptchaResult

    data class RetryLimitExceeded(
        val reason: String = "安全验证后重试仍受限，请稍后再试",
    ) : CaptchaResult
}

/**
 * Global risk-control / slider-captcha coordinator inspired by weiboX & COBO PR #157.
 *
 * When any coroutine hits Weibo risk-control (`ok == -100` with captcha URL or slider redirect),
 * it suspends on [awaitVerification] and emits [pendingChallenge] to the UI layer.
 * Multiple concurrent requests hitting risk-control share the same in-flight verification deferred,
 * and each endpoint is guarded to at most [MAX_AUTO_RETRIES] (1) auto-retry within the guard window
 * to prevent infinite verification loops.
 */
class CaptchaManager {
    private data class ResolutionGuard(
        val resolvedAtMillis: Long,
        val retriesUsed: Int,
    )

    private val mutex = Mutex()
    private var activeDeferred: CompletableDeferred<CaptchaResult>? = null
    private val activeTriggerKeys = LinkedHashSet<String>()
    private val recentResolutions = LinkedHashMap<String, ResolutionGuard>()

    private val _pendingChallenge = MutableStateFlow<CaptchaChallenge?>(null)
    val pendingChallenge: StateFlow<CaptchaChallenge?> = _pendingChallenge.asStateFlow()

    suspend fun awaitVerification(
        captchaUrl: String,
        triggerUrl: String,
        message: String = "需要完成微博安全验证",
    ): CaptchaResult {
        val triggerKey = normalizeTriggerKey(triggerUrl)
        val safeCaptcha = sanitizeUrlForLog(captchaUrl)

        val deferred: CompletableDeferred<CaptchaResult> = mutex.withLock {
            val now = System.currentTimeMillis()
            pruneExpiredGuardsLocked(now)

            val existing = activeDeferred
            if (existing != null && !existing.isCompleted) {
                activeTriggerKeys.add(triggerKey)
                OjoAppLogger.d("Captcha", "复用进行中的风控验证等待队列 (trigger=$triggerKey)")
                existing
            } else {
                val recent = recentResolutions[triggerKey]
                if (recent != null && recent.retriesUsed >= MAX_AUTO_RETRIES) {
                    OjoAppLogger.w(
                        "Captcha",
                        "同一接口验证后已达最大重试上限($MAX_AUTO_RETRIES)，拦截重复弹窗防死循环 (trigger=$triggerKey)",
                    )
                    return CaptchaResult.RetryLimitExceeded()
                }
                val created = CompletableDeferred<CaptchaResult>()
                activeDeferred = created
                activeTriggerKeys.clear()
                activeTriggerKeys.add(triggerKey)
                _pendingChallenge.value = CaptchaChallenge(
                    captchaUrl = captchaUrl,
                    triggerUrl = triggerUrl,
                    message = message,
                )
                OjoAppLogger.w("Captcha", "触发全局风控挂起，等待验证完成: captcha=$safeCaptcha, trigger=$triggerKey")
                created
            }
        }
        return deferred.await()
    }

    suspend fun resolve(
        updatedMobileCookies: String? = null,
        updatedDesktopCookies: String? = null,
        updatedXsrfToken: String? = null,
    ) {
        val toComplete = mutex.withLock {
            val now = System.currentTimeMillis()
            pruneExpiredGuardsLocked(now)
            activeTriggerKeys.forEach { key ->
                val prev = recentResolutions[key]
                recentResolutions[key] = ResolutionGuard(
                    resolvedAtMillis = now,
                    retriesUsed = (prev?.retriesUsed ?: 0) + 1,
                )
            }
            activeTriggerKeys.clear()
            _pendingChallenge.value = null
            val current = activeDeferred
            activeDeferred = null
            current
        }
        OjoAppLogger.i("Captcha", "风控验证已通过，正在唤醒挂起请求并最多重试 $MAX_AUTO_RETRIES 次")
        toComplete?.complete(
            CaptchaResult.Resolved(
                updatedMobileCookies = updatedMobileCookies,
                updatedDesktopCookies = updatedDesktopCookies,
                updatedXsrfToken = updatedXsrfToken,
            ),
        )
    }

    suspend fun cancel() {
        val toComplete = mutex.withLock {
            activeTriggerKeys.clear()
            _pendingChallenge.value = null
            val current = activeDeferred
            activeDeferred = null
            current
        }
        OjoAppLogger.w("Captcha", "用户取消风控验证，终止挂起请求")
        toComplete?.complete(CaptchaResult.Cancelled)
    }

    private fun pruneExpiredGuardsLocked(nowMillis: Long) {
        val iterator = recentResolutions.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (nowMillis - entry.value.resolvedAtMillis >= RETRY_GUARD_WINDOW_MS) {
                iterator.remove()
            }
        }
    }

    private fun normalizeTriggerKey(rawUrl: String): String {
        val clean = rawUrl.trim().substringBefore('?').substringBefore('#')
        val withoutScheme = clean.removePrefix("https://").removePrefix("http://")
        return OjoAppLogger.redact(withoutScheme.lowercase(Locale.ROOT).take(120).ifBlank { "unknown" })
    }

    private fun sanitizeUrlForLog(rawUrl: String): String {
        val clean = rawUrl.trim().substringBefore('?').substringBefore('#')
        return OjoAppLogger.redact(clean.take(120).ifBlank { "unknown" })
    }

    companion object {
        const val MAX_AUTO_RETRIES = 1
        private const val RETRY_GUARD_WINDOW_MS = 15_000L
    }
}
