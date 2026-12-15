package com.ojo.app.data.network

import com.ojo.app.diagnostics.OjoAppLogger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
}

/**
 * Global risk-control / slider-captcha coordinator inspired by weiboX.
 *
 * When any coroutine hits Weibo risk-control (`ok == -100` with captcha URL or slider redirect),
 * it suspends on [awaitVerification] and emits [pendingChallenge] to the UI layer.
 * Multiple concurrent requests hitting risk-control share the same in-flight verification deferred.
 */
class CaptchaManager {
    private val mutex = Mutex()
    private var activeDeferred: CompletableDeferred<CaptchaResult>? = null

    private val _pendingChallenge = MutableStateFlow<CaptchaChallenge?>(null)
    val pendingChallenge: StateFlow<CaptchaChallenge?> = _pendingChallenge.asStateFlow()

    suspend fun awaitVerification(
        captchaUrl: String,
        triggerUrl: String,
        message: String = "需要完成微博安全验证",
    ): CaptchaResult {
        val deferred = mutex.withLock {
            val existing = activeDeferred
            if (existing != null && !existing.isCompleted) {
                OjoAppLogger.d("Captcha", "复用进行中的风控验证等待队列 (trigger=$triggerUrl)")
                existing
            } else {
                val created = CompletableDeferred<CaptchaResult>()
                activeDeferred = created
                _pendingChallenge.value = CaptchaChallenge(
                    captchaUrl = captchaUrl,
                    triggerUrl = triggerUrl,
                    message = message,
                )
                OjoAppLogger.w("Captcha", "触发全局风控挂起，等待验证完成: url=$captchaUrl")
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
            _pendingChallenge.value = null
            val current = activeDeferred
            activeDeferred = null
            current
        }
        OjoAppLogger.i("Captcha", "风控验证已通过，正在唤醒挂起请求并重试")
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
            _pendingChallenge.value = null
            val current = activeDeferred
            activeDeferred = null
            current
        }
        OjoAppLogger.w("Captcha", "用户取消风控验证，终止挂起请求")
        toComplete?.complete(CaptchaResult.Cancelled)
    }
}
